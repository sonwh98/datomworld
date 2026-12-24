(ns node-shard
  "Node lane sharded by namespace groups and individual corpus vars.

   One full shadow-cljs compile (:autorun false), then one
   `node target/node-tests.js --test=ns1,ns2,...` process per shard, up
   to PAR at a time. Selection is RUNTIME: shadow's :ns-regexp compile filter
   does not remove previously cached test namespaces from the bundle.

   Review fixes (gpt-6.1-sol, 2026-10-31) implemented here:
   - R1: reconcile every selected test var against the compiled bundle.
   - R6: per-run immutable out dir (node-shards-$STAMP, -latest symlink);
     expected-vs-completed shard check; nonzero exit on red, missing, or
     unexplained shards; prerequisite and compile failures are fatal.
   - The Dart peer is built (its absence makes peer tests skip).

   Usage: bb src/dev/node_shard.clj <clone-dir> [parallel] [--plan]
   Default: 16 workers, capped at available CPUs and 24 workers.
   --plan uses an existing compiled bundle and prints commands without running tests.
   Exit: 0 all green; 1 any failure (infra, missing, or red)."
  (:require [babashka.fs :as fs]
            [babashka.process :as p]
            [clojure.java.io :as io]
            [clojure.set :as set]
            [clojure.string :as str]))


(load-file (str (fs/parent (fs/absolutize *file*)) "/lane_timing.clj"))
(require '[lane-timing :as timing])

(def all-subs
  ["yang.python" "yin.repl" "yin.vm" "yin.vm.ucf" "dao.stream"
   "dao.jing" "dao.gui" "dao.space" "demo" "dao.data"
   "dao.postgraphics" "yang.base" "dao.base"])


(def subsystems
  "The subsystems THIS host runs. Override with NIGHTLY_SUBSYSTEMS (comma
   list) for a disjoint two-host split; the uncovered residual shard still
   enumerates against the FULL registry, so no namespace can silently drop
   when two hosts split the registry between them."
  (or (some->> (str/split (or (System/getenv "NIGHTLY_SUBSYSTEMS") "") #",")
               (map str/trim)
               (remove str/blank?)
               seq)
      all-subs))


(def run-uncovered?
  "The uncovered residual shard runs only on the designated host
   (set NIGHTLY_SKIP_UNCOVERED=1 on the other host), so the residual is executed exactly once across a
   two-host split."
  (not= "1" (System/getenv "NIGHTLY_SKIP_UNCOVERED")))


(defn cljs-namespaces
  "The cljs test namespaces `bb test:sub:list <s>` reports for subsystem s."
  [clone s]
  (let [{:keys [out]} (p/shell {:dir clone :out :string}
                               "bb" "test:sub:list" s)
        section (->> (str/split-lines out)
                     (drop-while #(not (str/starts-with? % "cljs:")))
                     (rest)
                     (take-while #(re-matches #"^\s+\S.*$" %))
                     (map str/trim)
                     (remove str/blank?))]
    (vec section)))


(def group-seconds
  {"yin.vm" 24432 "yang.python" 21603 "yin.repl" 7946
   "yang.base" 4307 "dao.space" 1940 "yin.vm.ucf" 1576
   "dao.stream" 228 "dao.jing" 73 "dao.data" 65 "demo" 55
   "dao.gui" 52 "dao.base" 49 "dao.postgraphics" 1808})

;; JVM process walls from Jupiter 20261203-03 are relative cost proxies.
;; Scale each subsystem's proxies to its 20261218-0454 node process wall.
(def namespace-proxies
  {"yang.python.antlr.c3-gate-parser-test" 1070
   "yang.python.antlr.c3-gate-test" 1072
   "yang.python.antlr.dht-import-test" 551
   "yang.python.antlr.e2e-c1-test" 837
   "yang.python.antlr.e2e-c2-test" 1941
   "yang.python.antlr.e2e-test" 3553
   "yang.python.antlr.exception-call-test" 1015
   "yang.python.antlr.float-address-test" 50
   "yang.python.antlr.float-text-test" 9
   "yang.python.antlr.import-test" 1266
   "yang.python.antlr.int-contract-test" 46
   "yang.python.antlr.int-conv-test" 919
   "yang.python.antlr.int-heap-test" 68
   "yang.python.antlr.int-literal-test" 29
   "yang.python.antlr.int-ops-parser-test" 813
   "yang.python.antlr.int-ops-test" 804
   "yang.python.antlr.linked-prelude-test" 361
   "yang.python.antlr.linked-safepoint-test" 489
   "yang.python.antlr.prelude-parity-test" 153
   "yang.python.antlr.publication-test" 200
   "yang.python.antlr.safepoint-test" 903
   "yang.python.antlr.siteset-test" 384
   "yin.vm.linker-test" 90
   "yin.vm.linker.cross-host-transfer-test" 79
   "yin.vm.linker.dht-end-to-end-test" 34
   "yin.vm.semantic.derive-test" 404
   "yin.vm.semantic.safepoint-harness-test" 6193
   "yin.vm.semantic.scan-test" 194})

(def corpus-ns "yang.typescript.antlr.corpus-test")
(def corpus-proxies
  {"t1-bundled-matches-node-test" 1113
   "t2-bundled-matches-node-test" 1130
   "t3-bundled-matches-node-test" 1113
   "t1-linked-matches-node-test" 2587
   "t2-linked-matches-node-test" 2582
   "t3-linked-matches-node-test" 2587})

(defn- resolve-node [clone]
  (let [run (fn [& cmd]
              (str/trim (:out (apply p/shell {:dir clone :out :string} cmd))))
        node (run "mise" "which" "node")
        install (run "mise" "where" "node")
        version (run node "--version")
        pin (second (re-find #"(?m)^node\s*=\s*\"([^\"]+)\"" (slurp (str clone "/mise.toml"))))]
    (when-not (and pin (= version (str "v" pin))
                   (= (fs/real-path node) (fs/real-path (fs/path install "bin" "node"))))
      (throw (ex-info "mise node does not match the repo pin"
                      {:node node :install install :version version :pin pin})))
    {:node node :version version}))

(defn- inventory [clone node]
  (let [{:keys [out]} (p/shell {:dir clone :out :string} node "target/node-tests.js" "--list")
        vars (re-seq #"(?m)^  ([^\s/]+/[^\s/]+)$" out)
        nss (set (map second (re-seq #"(?m)^Namespace: (\S+)$" out)))
        bundle (group-by #(first (str/split % #"/")) (map second vars))]
    (when-not (and (seq bundle) (= nss (set (keys bundle)))
                   (= (count vars) (count (set (map second vars)))))
      (throw (ex-info "Invalid Shadow test inventory" {:namespaces (count nss)})))
    bundle))

(defn- namespace-groups [group nss]
  (let [proxy #(get namespace-proxies % (if (= group "yin.vm") 300 150))
        scale (/ (get group-seconds group) (reduce + (map proxy nss)))
        bins (reduce (fn [bins n]
                       (let [i (first (apply min-key second (map-indexed vector (map :weight bins))))]
                         (-> bins
                             (update-in [i :nss] conj n)
                             (update-in [i :weight] + (proxy n)))))
                     (vec (repeat (min 4 (count nss)) {:nss [] :weight 0}))
                     (sort-by (juxt (comp - proxy) identity) nss))]
    (map-indexed (fn [i bin]
                   (assoc bin :id (str group "." (inc i))
                          :weight (long (* scale (:weight bin)))))
                 bins)))

(defn schedule [sel bundle]
  (let [selected (mapcat val sel)
        overlapping (keep (fn [[n count]] (when (> count 1) n)) (frequencies selected))
        _ (when (seq overlapping)
            (throw (ex-info "Node shard manifest does not reconcile: duplicate namespaces"
                            {:duplicates (sort overlapping)})))
        corpus? (some #{corpus-ns} selected)
        heavy (into {} (map (fn [[v w]] [(str corpus-ns "/" v) w])) corpus-proxies)
        discovered (get bundle corpus-ns)
        missing (set/difference (set (keys heavy)) (set discovered))
        _ (when (and corpus? (seq missing))
            (throw (ex-info "Missing node corpus vars" {:missing missing})))
        base (mapcat (fn [[group nss]]
                       (let [nss (vec (remove #{corpus-ns} nss))]
                         (cond
                           (empty? nss) []
                           (= group "uncovered")
                           (map (fn [n] {:id (str group "." n) :nss [n]
                                         :weight (if (= n "yang.typescript.antlr.source-call-test") 5300 500)})
                                nss)
                           (#{"yin.vm" "yang.python"} group) (namespace-groups group nss)
                           :else [{:id group :nss nss :weight (get group-seconds group 1)}])))
                     sel)
        corpus (when corpus?
                 (let [prefix (str "uncovered." corpus-ns)
                       residual (vec (remove heavy discovered))]
                   (cond-> (mapv (fn [[v w]]
                                   {:id (str prefix "." (last (str/split v #"/")))
                                    :vars [v] :nss [corpus-ns]
                                    :weight (long (* 34619 (/ w (reduce + (vals heavy)))))})
                                 heavy)
                     (seq residual) (conj {:id (str prefix ".residual") :vars residual
                                           :nss [corpus-ns] :weight 30}))))
        jobs (vec (sort-by (juxt (comp - :weight) :id) (concat base corpus)))
        expected (set (mapcat bundle selected))
        actual (frequencies (mapcat #(or (:vars %) (mapcat bundle (:nss %))) jobs))]
    (when-not (and (= expected (set (keys actual)))
                   (every? #{1} (vals actual))
                   (= (count jobs) (count (set (map :id jobs)))))
      (throw (ex-info "Node shard manifest does not reconcile with discovery"
                      {:missing (set/difference expected (set (keys actual)))
                       :unexpected (set/difference (set (keys actual)) expected)
                       :duplicates (into {} (filter (fn [[_ n]] (> n 1))) actual)})))
    jobs))

(defn- job-command [node {:keys [nss vars]}]
  [node "target/node-tests.js" (str "--test=" (str/join "," (or vars nss)))])

(defn- plan [clone node log out]
  (let [unknown (set/difference (set subsystems) (set all-subs))
        _ (when (seq unknown)
            (throw (ex-info "Unknown NIGHTLY_SUBSYSTEMS entries" {:unknown unknown})))
        bundle (inventory clone node)
        registry (into {} (map (fn [s] [s (cljs-namespaces clone s)])) all-subs)
        uncovered (set/difference (set (keys bundle)) (set (mapcat val registry)))
        lists (cond-> (select-keys registry subsystems)
                run-uncovered? (assoc "uncovered" (sort uncovered)))
        sel (into {} (map (fn [[s nss]] [s (filterv bundle nss)])) lists)]
    (when out
      (doseq [[s nss] lists]
        (spit (str out "/ns-" s ".txt") (str/join "\n" nss))))
    (doseq [[s nss] (sort lists)
            :let [excluded (remove bundle nss)]
            :when (seq excluded)]
      (log (str "lane-excluded " s ": " (str/join "," (sort excluded)))))
    (schedule sel bundle)))

(defn run-job!
  [clone out record-lock runs fail! worker node {:keys [id nss vars] :as job}]
  (let [start (timing/now)
        t0 (System/currentTimeMillis)
        logfile (str out "/" id ".log")
        ;; Use the identical executable for the version probe and the test.
        {:keys [exit]} (apply p/shell {:dir clone
                                      :out (io/file logfile)
                                      :err (io/file (str out "/" id ".err.log"))
                                      :extra-env {"DATOM_SLOW_TESTS" "1"}
                                      :continue true}
                                     "sh" "-c" "\"$1\" --version && exec \"$@\""
                                     "node-shard" (job-command node job))
        end (timing/now)
        secs (quot (- (System/currentTimeMillis) t0) 1000)]
    (timing/append! record-lock (str out "/runs-ndjson.txt")
                    (timing/record {:job-id id :namespaces nss :vars (or vars [])
                                    :worker-id (str "node-" worker) :timing-scope "job"}
                                   start end exit))
    (let [logtxt (try (slurp logfile)
                      (catch Exception _ ""))
          suspicious (or (str/includes? logtxt "Unknown arg")
                         (str/includes? logtxt "Ran 0 tests"))]
      (when suspicious
        (fail! (str "shard " id " ran nothing (selection not applied)")))
      (swap! runs assoc id {:rc exit :secs secs}))
    (spit (str out "/runs.txt") (str id " rc=" exit " secs=" secs "\n") :append true)))


(defn -main
  [& args]
  (let [clone (or (first args) (System/getProperty "user.dir"))
        plan? (some #{"--plan"} args)
        requested-par (or (some->> (second args) parse-long) 16)
        {:keys [node version]} (resolve-node clone)
        par   (max 1 (min requested-par 24 (.availableProcessors (Runtime/getRuntime))))
        stamp (.format (java.time.format.DateTimeFormatter/ofPattern "yyyyMMdd-HHmm")
                       (java.time.LocalDateTime/now))
        out   (str clone "/target-ci/node-shards-" stamp)
        rc    (atom 0)
        summary (str out "/summary.txt")
        fail! (fn [msg]
                (reset! rc 1)
                (println "FAIL:" msg)
                (spit summary (str "FAIL: " msg "\n") :append true))
        log   (fn [msg] (println msg) (spit summary (str msg "\n") :append true))
        sh    (fn [out-file cmd]
                ;; Each command owns a fresh log. File redirects need no
                ;; caller-owned buffer; :err :out avoids two file offsets
                ;; overwriting the same path.
                (let [{:keys [exit]} (apply p/shell {:dir clone, :out (io/file out-file), :err :out,
                                                 :continue true}
                                            cmd)]
                  exit))]
    (when plan?
      (println "workers=" par "node=" node "node --version=" version)
      (doseq [job (plan clone node println nil)]
        (println (:id job) "weight=" (:weight job) (pr-str (job-command node job))))
      (System/exit 0))
    (fs/create-dirs out)
    (fs/delete-if-exists (str clone "/target-ci/node-shards-latest"))
    (fs/create-sym-link (str clone "/target-ci/node-shards-latest")
                        (str "node-shards-" stamp))
    (log (str "start " stamp " requested-par=" requested-par " par=" par))
    ;; prerequisites — fatal on failure
    ;; npm always through mise exec: mise's npm wrapper execs `node` by bare
    ;; name, which fails under any caller PATH that lacks the mise node bin
    ;; (mise exec supplies it). The repo's mise.toml pins the node version.
    (let [exit (sh (str out "/npm-ci.log") ["mise" "exec" "--" "npm" "ci" "--silent"])]
      (log (str "npm-ci rc=" exit))
      (when-not (zero? exit)
        (fail! "npm ci failed")
        (System/exit @rc)))
    (doseq [[nm cmd] [["build-yin-repl-node" ["bb" "build:yin-repl-node"]]
                      ["build-yin-repl-peer" ["bb" "build:yin-repl-peer"]]
                      ["gen-antlr" ["bb" "gen:antlr"]]]]
      (let [exit (sh (str out "/" nm ".log") cmd)]
        (log (str nm " rc=" exit))
        (when-not (zero? exit)
          (fail! (str nm " failed"))
          (System/exit @rc))))
    ;; one full compile, no autorun
    (let [t0 (System/currentTimeMillis)
          exit (sh (str out "/compile.log")
                   ["clj" "-M:cljs" "-m" "shadow.cljs.devtools.cli"
                    "compile" "test" "--config-merge" "{:autorun false}"])]
      (log (str "compile-all rc=" exit
                " secs=" (quot (- (System/currentTimeMillis) t0) 1000)))
      (when-not (zero? exit)
        (fail! "compile failed")
        (System/exit @rc)))
    (let [t0 (System/currentTimeMillis)
          shards (plan clone node log out)
          _ (spit (str out "/schedule.txt")
                  (str/join "\n" (cons (str node " --version => " version)
                                       (map #(str (:id %) " weight=" (:weight %) " "
                                                  (pr-str (job-command node %))) shards))))
          runs (atom {})
          record-lock (Object.)
          run-one (fn [worker job] (run-job! clone out record-lock runs fail! worker node job))]
      ;; Workers take the next longest estimated job as soon as a slot opens.
      (let [queue (atom shards)
            take-one (fn []
                       (locking queue
                         (let [cur @queue]
                           (when (seq cur)
                             (reset! queue (subvec cur 1))
                             (first cur)))))]
        (->> (range (min par (count shards)))
             (mapv (fn [i]
                     (future
                       (loop []
                         (if-let [s (take-one)]
                           (do (run-one i s) (recur))
                           i)))))
             (mapv deref)))
      (let [expected (count shards)
            done (count @runs)
            red (count (filter #(not= 0 (:rc %)) (vals @runs)))
            wall (quot (- (System/currentTimeMillis) t0) 1000)]
        (doseq [[s r] (sort @runs)]
          (log (str s " rc=" (:rc r) " secs=" (:secs r))))
        (log (str "node-sharded lanes=" done " red-lanes=" red
                  " wall=" wall "s"))
        (when-not (= expected done)
          (fail! (str "expected " expected " shards, completed " done)))
        (when (pos? red)
          (fail! (str red " red shards")))))
    (log (str "done rc=" @rc))
    (System/exit @rc)))


(when (= *file* (System/getProperty "babashka.file"))
  (apply -main *command-line-args*))
