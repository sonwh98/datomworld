(ns cljs-sharded
  "Compile-once/run-many fast Node lane (the runner behind `bb test:cljs-sharded`).

   One shadow-cljs :test compile with autorun disabled, then one
   `node target/node-tests.js --test=ns1,ns2,...` process per shard, at most
   CLJS_WORKERS (default 8) at a time. Selection is RUNTIME: the compiled
   bundle's own --list inventory is the authority on what can run — shadow's
   :ns-regexp compile filter does not remove previously cached test
   namespaces from the bundle, so the plan always partitions the inventory,
   never the test/ directory.

   Closed study 1797648577000 (design A) rules implemented here:
   - static partition of WHOLE namespaces (a namespace is never split across
     shards, keeping its once/each fixtures together), round-robin over the
     sorted inventory, K = min(workers, inventory) shards;
   - the fast lane does NOT force DATOM_SLOW_TESTS (guarded bodies print
     SKIP); the variable is scrubbed from child envs so an inherited value
     cannot turn the slow bodies on;
   - 6 MiB V8 stack: --stack-size=6144 on every node invocation, and the
     :test build's own :prepend re-exec covers the rest;
   - prerequisites once, per the serial test:cljs :depends chain
     (check:node-discovery, build:yin-repl-node which carries deps:npm and
     gen:antlr), then compile, then inventory;
   - per-run immutable out dir target/profile/cljs-sharded-<id>/ holding the
     commit, inventory, plan, per-shard logs/GNU-time files, and summary.edn;
   - reconciliation gate before a green verdict: every shard finished with a
     final Ran/… summary, the executed namespace multiset equals the inventory
     (no dupes, no missing, no extra), aggregate tests/assertions equal the
     serial baseline constant below, zero failures/errors, zero nonzero child
     exits. Any violation fails the lane (rc 1).

   Usage: bb test:cljs-sharded [--workers N] [--list]
   Exit: 0 all green; 1 any failure (infra, gate, or red shard)."
  (:require [babashka.fs :as fs]
            [babashka.process :as p]
            [clojure.java.io :as io]
            [clojure.set :as set]
            [clojure.string :as str]))


(def serial-baseline
  "Matched-baseline parity counts from a serial `bb test:cljs` run on jupiter
   (qualification 2026-12-19, commit af445a25c, wall 12,943 s, rc 0):
   5,782 tests, 316,318 assertions, 339 namespaces, 1 historical missing-
   Chrome failure. Refresh these two numbers whenever a serial run at
   current master reports different totals — a mismatch is the gate's parity
   alarm, so the constant must track master, not lag it."
  {:tests 5782 :assertions 316318})


(defn seconds-since
  [t0]
  (/ (- (System/nanoTime) t0) 1e9))


(defn parse-args
  [args]
  (let [setting (System/getenv "CLJS_WORKERS")
        default-workers (if (nil? setting) 8 (parse-long setting))]
    (when-not (and default-workers (pos? default-workers))
      (throw (ex-info "CLJS_WORKERS needs a positive integer" {:value setting})))
    (loop [opts {:workers default-workers :list? false} [arg & more] args]
      (case arg
        nil opts
        "--list" (recur (assoc opts :list? true) more)
        "--workers" (let [n (parse-long (or (first more) ""))]
                      (when-not (and n (pos? n))
                        (throw (ex-info "--workers needs a positive integer" {})))
                      (recur (assoc opts :workers n) (rest more)))
        (throw (ex-info (str "unknown option: " arg) {}))))))


(defn stage!
  "Run one prerequisite/compile stage into its own log under rd; the returned
   row is recorded in the run summary regardless of rc."
  [rd name cmd]
  (let [t0 (System/nanoTime)
        log (str rd "/" name ".log")
        exit (:exit @(p/process cmd {:out (io/file log) :err :out}))
        row {:stage name :rc exit :seconds (seconds-since t0) :log log}]
    (println (format "stage %s rc=%d %.3fs (log %s)" name exit (:seconds row) log))
    row))


(defn inventory-nses
  "The compiled bundle's own --list output is the selection authority.
   Returns the sorted distinct namespace names; writes the raw listing as
   evidence; nonzero exit is fatal."
  [rd dir]
  (let [t0 (System/nanoTime)
        {:keys [exit out]} @(p/process ["node" "--stack-size=6144"
                                        "target/node-tests.js" "--list"]
                                       {:dir dir :out :string :err :out
                                        :continue true})
        secs (seconds-since t0)]
    (spit (str rd "/inventory.log") out)
    (println (format "stage inventory rc=%d %.3fs (log %s/inventory.log)" exit secs rd))
    (when-not (zero? exit)
      (throw (ex-info "bundle inventory failed (node --list)" {:exit exit})))
    (->> (str/split-lines out)
         (keep #(second (re-matches #"Namespace: (\S+)\s*" %)))
         distinct
         sort
         vec)))


(defn partition-whole-nses
  "Static round-robin partition of whole namespaces into K shards, where
   K = min(workers, inventory size): each shard is one node process and no
   namespace is ever split. Returns [[id nses] ...]."
  [nses workers]
  (let [k (max 1 (min workers (count nses)))]
    (->> (reduce (fn [acc [i ns]] (update acc (mod i k) conj ns))
                 (vec (repeat k []))
                 (map-indexed vector nses))
         (map-indexed vector))))


(defn coverage
  [inventory shards]
  (let [assigned (mapcat second shards)]
    {:inventory (count inventory)
     :covered (count (set assigned))
     :uncovered (vec (sort (set/difference (set inventory) (set assigned))))
     :unexpected (vec (sort (set/difference (set assigned) (set inventory))))
     :duplicates (vec (sort (keep (fn [[n c]] (when (> c 1) n))
                                  (frequencies assigned))))}))


(defn node-summary
  "Only a complete final runner summary counts; a child exit 0 alone is
   insufficient. Mirrors the serial runner's closing lines."
  [text]
  (when-let [[_ tests assertions failures errors]
             (last (re-seq #"(?m)^Ran (\d+) tests containing (\d+) assertions\.\r?\n(\d+) failures, (\d+) errors\."
                           text))]
    (zipmap [:tests :assertions :failures :errors]
            (map parse-long [tests assertions failures errors]))))


(defn executed-nses
  [text]
  (->> (re-seq #"(?m)^Testing (\S+)\s*$" text) (map second) vec))


(defn skip-counts
  "Guard SKIPs and prerequisite-dependent SKIPs are recorded, not gated."
  [text]
  (let [lines (str/split-lines text)
        guard? #(str/includes? % "SKIP slow test")
        skip? #(and (str/starts-with? (str/trim %) "SKIP") (not (guard? %)))]
    {:guard-skips (count (filter guard? lines))
     :other-skips (count (filter skip? lines))}))


(defn run-shard!
  "One node process over the shared compiled bundle for the shard's
   namespace list (shadow requires a single --test=<list> argument)."
  [rd dir [id nses]]
  (let [t0 (System/nanoTime)
        log (str rd "/shard-" id ".log")
        gnu-time? (and (str/starts-with? (System/getProperty "os.name") "Linux")
                       (fs/exists? "/usr/bin/time"))
        time-args (when gnu-time?
                    ["/usr/bin/time" "-v" "-o" (str rd "/shard-" id ".time")])
        cmd (concat time-args
                    ["node" "--stack-size=6144" "target/node-tests.js"
                     (str "--test=" (str/join "," nses))])
        env (into {} (remove (fn [[k _]] (= k "DATOM_SLOW_TESTS"))
                             (System/getenv)))
        exit (:exit @(p/process cmd {:dir dir :out (io/file log) :err :out
                                     :env env}))
        logtxt (slurp log)
        rss (when gnu-time?
              (some->> (str/split-lines (slurp (str rd "/shard-" id ".time")))
                       (keep #(second (re-matches #".*Maximum resident set size \(kbytes\): (\d+)" %)))
                       first
                       parse-long))
        row (merge {:shard (str "shard-" id) :namespaces (count nses)
                    :exit exit :seconds (seconds-since t0) :max-rss-kb rss}
                   (node-summary logtxt)
                   (skip-counts logtxt)
                   {:executed (executed-nses logtxt)})]
    (println (format "%s: exit=%d ran=%s failures=%s errors=%s %.3fs (log %s)"
                     (:shard row) exit (:tests row) (:failures row) (:errors row)
                     (:seconds row) log))
    row))


(defn reconcile
  "Compare completed shard rows against the inventory and the serial
   baseline. The verdict needs every summary, exact namespace coverage,
   count parity, and a clean failure/exit slate."
  [inventory rows]
  (let [missing-summaries (mapv :shard (filter #(nil? (:tests %)) rows))
        nonzero-exits (mapv :shard (filter #(not= 0 (:exit %)) rows))
        tests (reduce + (keep :tests rows))
        assertions (reduce + (keep :assertions rows))
        failures (reduce + (keep :failures rows))
        errors (reduce + (keep :errors rows))
        executed (mapcat :executed rows)
        freq (frequencies executed)
        dupes (vec (sort (keep (fn [[n c]] (when (> c 1) n)) freq)))
        notrun (vec (sort (set/difference (set inventory) (set executed))))
        extra (vec (sort (set/difference (set executed) (set inventory))))
        expected (:tests serial-baseline)]
    {:expected-tests expected :expected-assertions (:assertions serial-baseline)
     :tests tests :assertions assertions :failures failures :errors errors
     :delta-tests (- tests expected)
     :delta-assertions (- assertions (:assertions serial-baseline))
     :guard-skips (reduce + (keep :guard-skips rows))
     :other-skips (reduce + (keep :other-skips rows))
     :missing-summaries missing-summaries :nonzero-exits nonzero-exits
     :dupes dupes :notrun notrun :extra extra
     :pass? (and (seq rows) (empty? missing-summaries) (empty? nonzero-exits)
                 (zero? failures) (zero? errors)
                 (empty? dupes) (empty? notrun) (empty? extra)
                 (= tests expected)
                 (= assertions (:assertions serial-baseline)))}))


(defn repo-root!
  "Fail unless the process cwd is the repo root (the target/ and shadow
   paths are relative to it)."
  []
  (let [root (str/trim (:out (p/shell {:out :string}
                                      "git" "rev-parse" "--show-toplevel")))]
    (when-not (= root (str (fs/canonicalize ".")))
      (throw (ex-info "run from the repo root" {})))
    root))


(defn- execute!
  [{:keys [workers list?]}]
  (let [start (System/nanoTime)
        dir (repo-root!)
        commit (str/trim (:out (p/shell {:dir dir :out :string}
                                        "git" "rev-parse" "HEAD")))
        rd (str "target/profile/cljs-sharded-" (System/currentTimeMillis)
                "-" (subs (str (random-uuid)) 0 8))
        _ (fs/create-dirs rd)
        stages (atom [])
        fatal! (fn [msg] (throw (ex-info msg {:out rd})))
        stage (fn [name cmd]
                (let [row (stage! rd name cmd)]
                  (swap! stages conj row)
                  row))]
    (spit (str rd "/info.txt")
          (str "commit=" commit "\nworkers=" workers "\nlist=" list? "\n"
               "start=" (java.time.Instant/now) "\n"))
    (println (format "cljs-sharded workers=%d commit=%s logs=%s" workers commit rd))
    ;; prerequisites once, per the serial test:cljs :depends chain; a failed
    ;; prerequisite or compile is fatal
    (let [rows [(stage "discovery" ["bb" "check:node-discovery"])
                (stage "repl" ["bb" "build:yin-repl-node"])]]
      (when (some #(not= 0 (:rc %)) rows) (fatal! "prerequisites failed")))
    (let [c (stage "compile" ["clj" "-M:cljs" "-m" "shadow.cljs.devtools.cli"
                              "compile" "test" "--config-merge" "{:autorun false}"])]
      (when-not (zero? (:rc c)) (fatal! "compile failed")))
    (let [nses (inventory-nses rd dir)]
      (when (empty? nses) (fatal! "REFUSED: empty bundle inventory"))
      (let [shards (partition-whole-nses nses workers)
            cov (coverage nses shards)]
        (doseq [[id shard] shards]
          (spit (str rd "/ns-" id ".txt") (str/join "\n" shard)))
        (println (format "plan: %d namespaces into %d shards (workers=%d)"
                         (count nses) (count shards) workers))
        (doseq [[id shard] shards]
          (println (format "shard-%d: %d namespaces (%s ...)"
                           id (count shard) (first shard))))
        (println (format "coverage: inventory=%d covered=%d uncovered=%d unexpected=%d duplicates=%d"
                         (:inventory cov) (:covered cov) (count (:uncovered cov))
                         (count (:unexpected cov)) (count (:duplicates cov))))
        (when (some seq [(:uncovered cov) (:unexpected cov) (:duplicates cov)])
          (fatal! (str "FAIL: static plan coverage mismatch " (pr-str cov))))
        (if list?
          (let [summary {:runner :cljs-sharded :commit commit :workers workers
                         :list? true :out rd :inventory nses
                         :shards (mapv (fn [[id shard]] {:id id :namespaces shard})
                                       shards)
                         :coverage cov :stages @stages}]
            (spit (str rd "/summary.edn") (pr-str summary))
            (println "List only; no node shards executed.")
            0)
          (let [lane-start (System/nanoTime)
                rows (->> shards
                          (mapv (fn [item]
                                  (future (run-shard! rd dir item))))
                          (mapv deref))
                lane-secs (seconds-since lane-start)
                rec (reconcile nses rows)
                _ (when-not (:pass? rec)
                    (println (str "FAIL: reconciliation "
                                  (pr-str (dissoc rec :executed)))))
                summary {:runner :cljs-sharded :commit commit :workers workers
                         :list? false :out rd :inventory-count (count nses)
                         :shards (mapv #(dissoc % :executed) rows)
                         :reconciliation rec
                         :stages @stages
                         :lane-seconds lane-secs
                         :total-seconds (seconds-since start)
                         :pass? (:pass? rec)}
                _ (spit (str rd "/summary.edn") (pr-str summary))
                rc (if (:pass? rec) 0 1)]
            (println (format "TOTAL: tests=%d assertions=%d failures=%d errors=%d lane=%.1fs total=%.1fs %s"
                             (:tests rec) (:assertions rec) (:failures rec)
                             (:errors rec) lane-secs (:total-seconds summary)
                             (if (:pass? rec) "pass"
                                 "FAIL (see summary.edn and shard logs)")))
            rc))))))


(defn run-cljs!
  [opts]
  (execute! opts))


(defn -main
  [& args]
  (try (System/exit (run-cljs! (parse-args args)))
       (catch Exception ex
         (binding [*out* *err*] (println (ex-message ex)))
         (System/exit 1))))


(when (= *file* (System/getProperty "babashka.file"))
  (apply -main *command-line-args*))
