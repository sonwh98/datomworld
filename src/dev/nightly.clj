(ns nightly
  "The nightly suite driver — ONE script for every host.

   The lane assignment is an argument, not a different script: shiva and
   jupiter run the same file from the same commit, so a fix to the harness
   never has to be copied between hosts. (Before 2026-11-01 each host had its
   own hand-written ~/ci/nightly-*.sh; they drifted — jupiter's bypassed mise
   entirely and pinned its PATH to `latest` symlinks, so babashka and flutter
   resolved to different versions on the two hosts.)

   Usage:
     bb src/dev/nightly.clj <clone-dir> <lanes> [parallel] [--node-par N] [--now]
                               [--pin-publish | --pin-read]

     lanes       comma-separated subset of: jvm,node,dart
     parallel    JVM/Dart parallelism (default: 12)
     --node-par N  Node workers (default: 16, capped at available CPUs and 24)

   Per-clone lanes (2026-11-03, kimi-reviewed): when more than one lane is
   requested, the driver fans the lanes out CONCURRENTLY, each in its own
   clone — jvm keeps <clone-dir>, node gets <clone-dir>-node, dart gets
   <clone-dir>-dart. One clone per lane deletes the shared-build-state race
   class (build:yin-repl-peer, npm ci vs readers, gen:antlr vs cljd compile)
   by construction instead of gating lane starts. The SHA is resolved once
   and checked out in every lane clone, and a cache-warm prep pass
   (clojure -P -M:test: ~/.m2 + ~/.gitlibs) runs in the primary before
   fan-out so the lanes never fetch into the shared caches concurrently.
   Per-lane summaries are appended serially after the futures join.
     --list-slow [clone-dir] [--now]  print slow commands; --now also checks
                     clone hygiene before discovery (and cleans generated dirt)
     --list-slow [clone-dir] --weekly  print the weekly manifest
     --list-slow [clone-dir] --replay FILE  replay the nightly plan at 12 workers
     --weekly [clone-dir]  run the pinned fixture on a prepared clean checkout
     --affected-slice [clone-dir]  require a pass on the candidate checkout
                     for PHP arrays, references, unset, or walker/VM allocation
                     and reclamation changes. Both modes emit a SHA receipt.
     NIGHTLY_SLOW_VAR_SHARDS=1 opts in to the measured namespace set; a
                     comma-separated namespace list selects a custom set.
                     Unset or blank keeps whole-namespace scheduling.
     --now       ignore the 04:00 Vietnam window (cron fires hourly)
     --pin-publish   resolve origin/master, publish {run-id, sha, ts} for the
                     other host (the pin authority; shiva)
     --pin-read      check out the pinned SHA, refusing a pin whose Vietnam
                     date is not today (advisory + nonzero exit otherwise)
     --pin-peer H    with --pin-read: the host holding the pin (the authority,
                     e.g. shiva.stigmergy.systems). Without it the pin is read
                     from this host's own file, which only the publisher writes.

   Exit: 0 all lanes green; 1 any red, missing, or infrastructure failure.

   Toolchain: mise owns it. `mise install` runs first so a pin change in
   mise.toml actually reaches the host — the step whose absence let the two
   hosts drift (build-n-test.md documents this order)."
  (:require [babashka.fs :as fs]
            [babashka.process :as p]
            [clojure.java.io :as io]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [cheshire.core :as json]))


(load-file (str (fs/parent (fs/absolutize *file*)) "/lane_timing.clj"))
(require '[lane-timing :as timing])

(def home (System/getProperty "user.home"))
(def results-dir (or (System/getenv "NIGHTLY_RESULTS") (str home "/ci/nightly-results")))
(def pin-file (str home "/ci/nightly-pin.txt"))


(def child-path
  (str home "/.local/share/mise/shims:/usr/local/bin:/usr/bin:/bin:"
       (System/getenv "PATH")))


(defn- psh
  "p/shell with the mise shims on the child PATH (never replaces the env)."
  [opts & cmd]
  (apply p/shell (update opts :extra-env #(merge {"PATH" child-path} %)) cmd))


(defn- run-cmd!
  "Run cmd to a fresh log with stdout/stderr merged; return the exit code."
  [dir out-file cmd]
  (:exit (apply psh {:dir dir
                     :out (io/file out-file)
                     :err :out
                     :continue true}
                cmd)))


(defn- vn-date
  []
  (str/trim (:out (psh {:out :string :extra-env {"TZ" "Asia/Ho_Chi_Minh"}}
                       "date" "+%Y%m%d"))))


(defn- vn-hour
  []
  (str/trim (:out (psh {:out :string :extra-env {"TZ" "Asia/Ho_Chi_Minh"}}
                       "date" "+%H"))))


(defn- git-out
  [dir & args]
  (str/trim (:out (apply psh {:dir dir :out :string :err :string :continue true} "git" args))))


(defn- slow-manifest
  "Load JVM test vars and record slow identities; fail the lane if inventory fails."
  [clone out]
  (let [manifest (str out "/jvm-slow-manifest.edn")
        rc (run-cmd! clone (str out "/jvm-slow-discovery.log")
                     ["clojure" "-Sdeps"
                      "{:aliases {:slow-inventory {:extra-paths [\"src/dev\"] :main-opts [\"-m\" \"slow-inventory\"]}}}"
                      "-M:test:slow-inventory" "--vars" manifest])]
    (when-not (zero? rc)
      (throw (ex-info "JVM slow discovery failed" {:rc rc})))
    (edn/read-string (slurp manifest))))


(def ^:private default-var-shards
  '#{yang.php.antlr.e2e-test yang.typescript.antlr.corpus-test
     yang.php.antlr.include-test yang.python.antlr.e2e-test
     yin.vm.semantic.safepoint-harness-test})


(defn- var-shard-namespaces
  []
  (let [setting (System/getenv "NIGHTLY_SLOW_VAR_SHARDS")]
    (cond
      (or (nil? setting) (str/blank? setting)) #{}
      (= "1" setting) default-var-shards
      :else (set (map (comp symbol str/trim) (str/split setting #","))))))


;; Jupiter run-id 20261203-03, runs-ndjson.txt: job wall seconds.
;; Sharded namespace totals sum job times (including repeated JVM startup).
;; Per-var durations were not recorded: allocate each observed shard equally
;; among its vars as an estimate, not an individual measurement. Red job
;; timings may be shortened; unobserved namespaces/vars retain the 500s fallback.
(def ^:private slow-weights
  {"dao.test-slow" 8 ; absent from this receipt; retain the previous estimate
   "dao.space.dht-test" 51
   "dao.star.driver-test" 12
   "yang.call.exception-contract-test" 990
   "yang.call.exception-source-test" 865
   "yang.call.php-exception-test" 2839
   "yang.call.python-exception-test" 977
   "yang.clojure.stream-eval-test" 34
   "yang.php.antlr.e2e-test" 60672
   "yang.php.antlr.generators-test" 424
   "yang.php.antlr.include-test" 10829
   "yang.python.antlr.c3-gate-parser-test" 1070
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
   "yang.typescript.antlr.class-prelude-test" 129
   "yang.typescript.antlr.corpus-test" 11114
   "yang.typescript.antlr.e2e-test" 2864
   "yang.typescript.antlr.linked-prelude-test" 302
   "yang.typescript.antlr.lower-test" 661
   "yang.typescript.antlr.object-e2e-test" 2254
   "yang.typescript.antlr.prelude-parity-test" 89
   "yang.typescript.antlr.prelude-test" 57
   "yang.typescript.antlr.safepoint-test" 293
   "yang.typescript.antlr.source-call-test" 804
   "yang.typescript.antlr.string-forms-test" 52
   "yin.repl.ast-query-e2e-test" 42
   "yin.repl.dht-head-test" 64
   "yin.repl.dht-process-test" 759
   "yin.repl.dht-test" 105
   "yin.repl.main-test" 122
   "yin.repl.python-antlr-test" 1576
   "yin.repl.query-test" 96
   "yin.vm.linker-test" 90
   "yin.vm.linker.cross-host-transfer-test" 79
   "yin.vm.linker.dht-end-to-end-test" 34
   "yin.vm.semantic.derive-test" 404
   "yin.vm.semantic.safepoint-harness-test" 6193
   "yin.vm.semantic.scan-test" 194
   "yin.vm.ucf.compose-rows-test" 15
   "yin.vm.ucf.holder.driver-test" 23
   "yin.vm.ucf.rows-test" 105
   "yin.vm.ucf.stage-e-process-test" 774
   "yin.vm.ucf.stage-e-rows-test" 57})


(def ^:private slow-var-weights
  {"yang.php.antlr.e2e-test/fixtures-on-every-vm-test" 4206.572
   "yang.php.antlr.e2e-test/phpt-bug40809-stress-test" 4206.572
   "yang.php.antlr.e2e-test/phpt-gc-012-stress-test" 4206.572
   "yang.php.antlr.e2e-test/permutation-corpus-full-test" 7328.669
   "yang.php.antlr.e2e-test/phpt-bug44069-stress-test" 7328.669
   "yang.php.antlr.e2e-test/phpt-gc-013-stress-test" 7328.669
   "yang.php.antlr.e2e-test/phpt-bug39438-stress-test" 980.979
   "yang.php.antlr.e2e-test/phpt-bug63055-stress-test" 980.979
   "yang.php.antlr.e2e-test/phpt-gc-023-stress-test" 980.979
   "yang.php.antlr.e2e-test/phpt-bug40261-stress-test" 7707.710
   "yang.php.antlr.e2e-test/phpt-bug64660-stress-test" 7707.710
   "yang.php.antlr.e2e-test/stage0-enabled-fixtures-on-every-vm-test" 7707.710
   "yang.php.antlr.include-test/constant-admission-linked-test" 652.897
   "yang.php.antlr.include-test/missing-stage-refusals-are-data-test" 652.897
   "yang.php.antlr.include-test/cyclic-init-with-registered-tick-handler-test" 453.808
   "yang.php.antlr.include-test/mutual-include-ticks-on-every-vm-test" 453.808
   "yang.php.antlr.include-test/cyclic-module-initialization-does-not-run-bodies-test" 4102.058
   "yang.php.antlr.include-test/p6-fixtures-linked-on-every-vm-test" 4102.058
   "yang.php.antlr.include-test/linked-profile-matches-bundled-test" 411.937
   "yang.python.antlr.e2e-test/annotated-assignment-test" 63.695
   "yang.python.antlr.e2e-test/builtin-fallback-before-module-binding-test" 63.695
   "yang.python.antlr.e2e-test/classes-test" 63.695
   "yang.python.antlr.e2e-test/escape-restores-handlers-test" 63.695
   "yang.python.antlr.e2e-test/floats-are-tagged-test" 63.695
   "yang.python.antlr.e2e-test/fstring-test" 63.695
   "yang.python.antlr.e2e-test/integer-limits-are-guest-exceptions-test" 63.695
   "yang.python.antlr.e2e-test/lists-alias-and-index-test" 63.695
   "yang.python.antlr.e2e-test/numeric-hash-test" 63.695
   "yang.python.antlr.e2e-test/shadow-then-delete-builtin-test" 63.695
   "yang.python.antlr.e2e-test/try-else-and-reraise-test" 63.695
   "yang.python.antlr.e2e-test/undefined-global-is-name-error-test" 63.695
   "yang.python.antlr.e2e-test/arithmetic-and-print-test" 82.601
   "yang.python.antlr.e2e-test/builtin-lookup-order-test" 82.601
   "yang.python.antlr.e2e-test/closures-and-nonlocal-test" 82.601
   "yang.python.antlr.e2e-test/exact-numeric-keys-test" 82.601
   "yang.python.antlr.e2e-test/for-range-list-else-test" 82.601
   "yang.python.antlr.e2e-test/function-objects-test" 82.601
   "yang.python.antlr.e2e-test/keyboard-interrupt-is-a-builtin-test" 82.601
   "yang.python.antlr.e2e-test/long-loops-test" 82.601
   "yang.python.antlr.e2e-test/recursion-error-is-a-builtin-test" 82.601
   "yang.python.antlr.e2e-test/strings-test" 82.601
   "yang.python.antlr.e2e-test/try-except-raise-test" 82.601
   "yang.python.antlr.e2e-test/unhashable-test" 82.601
   "yang.python.antlr.e2e-test/assert-statement-test" 85.586
   "yang.python.antlr.e2e-test/class-attributes-and-identity-test" 85.586
   "yang.python.antlr.e2e-test/decorator-test" 85.586
   "yang.python.antlr.e2e-test/filtered-range-comprehension-repl-test" 85.586
   "yang.python.antlr.e2e-test/forward-capture-test" 85.586
   "yang.python.antlr.e2e-test/global-declaration-test" 85.586
   "yang.python.antlr.e2e-test/keyboard-interrupt-test" 85.586
   "yang.python.antlr.e2e-test/module-namespace-is-a-dict-test" 85.586
   "yang.python.antlr.e2e-test/recursion-test" 85.586
   "yang.python.antlr.e2e-test/sys-is-refused-test" 85.586
   "yang.python.antlr.e2e-test/unbound-local-test" 85.586
   "yang.python.antlr.e2e-test/while-break-continue-test" 85.586
   "yang.python.antlr.e2e-test/boolean-operators-test" 64.200
   "yang.python.antlr.e2e-test/class-body-reads-class-namespace-then-globals-test" 64.200
   "yang.python.antlr.e2e-test/dict-order-and-key-normalization-test" 64.200
   "yang.python.antlr.e2e-test/filtered-range-comprehension-test" 64.200
   "yang.python.antlr.e2e-test/fstring-spec-test" 64.200
   "yang.python.antlr.e2e-test/integer-is-test" 64.200
   "yang.python.antlr.e2e-test/lambda-test" 64.200
   "yang.python.antlr.e2e-test/named-unicode-escape-test" 64.200
   "yang.python.antlr.e2e-test/recursion-under-real-hooks-test" 64.200
   "yang.python.antlr.e2e-test/too-many-arguments-test" 64.200
   "yang.python.antlr.e2e-test/uncaught-exception-test" 64.200
   "yang.python.antlr.e2e-test/zero-division-test" 64.200
   "yang.typescript.antlr.corpus-test/t1-bundled-matches-node-test" 1113.368
   "yang.typescript.antlr.corpus-test/t3-bundled-matches-node-test" 1113.368
   "yang.typescript.antlr.corpus-test/t1-linked-matches-node-test" 2587.499
   "yang.typescript.antlr.corpus-test/t3-linked-matches-node-test" 2587.499
   "yang.typescript.antlr.corpus-test/t2-bundled-matches-node-test" 1130.495
   "yang.typescript.antlr.corpus-test/t2-linked-matches-node-test" 2581.881
   "yin.vm.semantic.safepoint-harness-test/aligned-boundaries-canonical-equality" 1296.817
   "yin.vm.semantic.safepoint-harness-test/every-row-every-segment-matches-the-reference" 1296.817
   "yin.vm.semantic.safepoint-harness-test/cross-engine-canonical-equality" 32.040
   "yin.vm.semantic.safepoint-harness-test/cross-engine-lowering" 42.733
   "yin.vm.semantic.safepoint-harness-test/every-returned-boundary" 3524.815})


(defn- slow-weight
  [manifest {:keys [ns vars]}]
  (let [whole (get slow-weights ns 500)]
    (if (seq vars)
      (reduce + (map #(get slow-var-weights % (/ whole (get manifest (symbol ns)))) vars))
      whole)))


(def ^:private slow-cadence-exceptions
  {'yang.php.antlr.e2e-test/phpt-bug40261-stress-test
   {:fixture "Zend/tests/bug40261.phpt"
    :cadence :weekly
    :gate :affected-slice}})


(defn- slow-schedule
  [manifest cadence configured]
  (let [discovered (group-by namespace manifest)
        counts (frequencies (map (comp symbol namespace) manifest))
        configured (disj configured 'yang.call.exception-contract-test)]
    (->> discovered
         (mapcat (fn [[n all-vars]]
                   (let [selected (filterv #(= cadence (get-in slow-cadence-exceptions [% :cadence] :nightly))
                                           all-vars)
                         k (if (configured (symbol n))
                             (min (if (= n "yang.php.antlr.e2e-test") 12 4) (count selected))
                             1)]
                     (when (seq selected)
                       (for [i (range k)]
                         (let [vs (mapv str (take-nth k (drop i selected)))]
                           (cond-> {:ns n :manifest-vars vs}
                             (> k 1) (assoc :shard (inc i))
                             (or (> k 1) (not= selected all-vars))
                             (assoc :vars vs))))))))
         (sort-by (fn [{:keys [ns shard] :as item}]
                    [(- (slow-weight counts item)) ns (or shard 0)]))
         vec)))


(defn- slow-plans
  [discovered configured]
  (let [nightly (slow-schedule discovered :nightly configured)
        weekly (slow-schedule discovered :weekly #{})
        identities #(mapcat :manifest-vars %)]
    (when-not (and (= (frequencies (map str discovered))
                      (frequencies (identities (concat nightly weekly))))
                   (= (set (map str (keys slow-cadence-exceptions)))
                      (set (identities weekly))))
      (throw (ex-info "Slow cadence manifests differ from discovery" {})))
    {:nightly nightly :weekly weekly}))


(def ^:private slow-jvm-xmx
  "Per-worker heap cap for slow-tier child JVMs. Without it the JVM default
   (1/4 of 62 GB on jupiter) lets a 12-worker pool outgrow the host: five
   4.8-7.4 GB-RSS jvms were OOM-killed on 2026-12-18 (run 20261218-0455).
   4g x 12 workers fits the box; override with NIGHTLY_SLOW_XMX."
  (or (System/getenv "NIGHTLY_SLOW_XMX") "-Xmx4g"))


(defn- slow-command
  [{:keys [ns vars]}]
  (into ["clojure" (str "-J" slow-jvm-xmx) "-M:test" "-i" :slow "-n" ns]
        (mapcat (fn [v] ["-v" v]) vars)))


(defn- run-pool
  "Run f over items with at most n in flight; return {item exit}."
  [n f items]
  (let [queue (atom (vec items))
        take-one (fn []
                   (locking queue
                     (let [c @queue]
                       (when (seq c)
                         (reset! queue (subvec c 1))
                         (first c)))))
        results (atom {})]
    (->> (range (min n (count items)))
         (mapv (fn [i]
                 (future
                   (loop []
                     (if-let [x (take-one)]
                       (do (swap! results assoc x (f i x)) (recur))
                       i)))))
         (mapv deref))
    @results))


(defn- assigned-subsystems
  "The subsystem subset this host runs, from NIGHTLY_SUBSYSTEMS (comma list).
   nil = run everything (single-host mode)."
  []
  ;; Registry names keep their dots (test:sub:clj matches against
  ;; subsystems.edn's dotted names). Only folder names get dash-normalized.
  (some->> (str/split (or (System/getenv "NIGHTLY_SUBSYSTEMS") "") #",")
           (map str/trim)
           (remove str/blank?)
           seq))


(defn- in-subset?
  "True when a test namespace belongs to one of the assigned subsystem
   prefixes (dots normalized to dashes for comparison)."
  [nss prefixes]
  (some #(str/starts-with? nss %) prefixes))


(defn- log-lane
  [summary msg]
  (println msg)
  (spit summary (str msg "\n") :append true))


(def ^:private generated-dirt-paths
  #{".flutter-plugins-dependencies" "test/yang/call/depth_probe.edn"
    "mem/content.jing" "mem/lock"})


(defn- check-clone-hygiene!
  "Clean only known unstaged generated files; refuse every other tracked
   change and untracked files outside known build-output directories."
  [clone-dir sha log]
  (let [status (fn []
                 (let [result (psh {:dir clone-dir :out :string :err :string :continue true}
                                   "git" "status" "--porcelain=v1" "-z" "--no-renames"
                                   "--untracked-files=all")]
                   (when-not (zero? (:exit result))
                     (throw (ex-info "git status failed" {:clone clone-dir :rc (:exit result)})))
                   (remove str/blank? (str/split (:out result) #"\u0000"))))
        rows (status)
        generated (->> rows
                       (filter #(and (#{" M" " D"} (subs % 0 2))
                                     (generated-dirt-paths (subs % 3))))
                       (mapv #(subs % 3)))]
    (when (seq generated)
      (let [result (apply psh {:dir clone-dir :out :string :err :string :continue true}
                          "git" "restore" "--worktree" "--" generated)]
        (when-not (zero? (:exit result))
          (throw (ex-info "generated dirt cleanup failed" {:clone clone-dir :rc (:exit result)})))
        (log (str "regenerated dirt cleaned in " clone-dir ": " (str/join ", " generated)))))
    (let [dangerous (remove #(and (str/starts-with? % "?? ")
                                  (re-find #"^(?:build/|target[^/]*/|node_modules/|\.clojuredart/|lib/cljd-out/)"
                                           (subs % 3)))
                            (status))
          head (psh {:dir clone-dir :out :string :err :string :continue true}
                    "git" "rev-parse" "HEAD")]
      (when (or (seq dangerous) (not (zero? (:exit head))) (not= sha (str/trim (:out head))))
        (throw (ex-info "clone dirty, status failed, or HEAD mismatched"
                        {:clone clone-dir :status (vec dangerous) :expected sha :head (:out head)}))))))


(defn- ensure-lane-clone!
  "Guarantee clone-dir exists at exactly sha (per-clone lane fan-out).
   A missing clone is created from the primary's origin URL; an existing one
   fetches. The sha is always checked out detached — never trust a previous
   HEAD, and a failed checkout is a failure: a lane on stale HEAD must not
   report ready. Returns the mise-trust exit code; failed git or hygiene
   steps throw before the lane can run."
  [primary clone-dir sha log]
  (when-not (fs/exists? (str clone-dir "/.git"))
    (let [url (git-out primary "remote" "get-url" "origin")
          rc (:exit (psh {:dir home :out :string :err :string :continue true}
                         "git" "clone" "-q" url clone-dir))]
      (if (zero? rc)
        (log (str "lane clone created: " clone-dir))
        (throw (ex-info (str "lane clone failed: " clone-dir) {:rc rc})))))
  ;; Do not discard source changes or untracked user files, even in a reused
  ;; lane clone. Check its current HEAD before checkout and the pinned SHA after.
  (check-clone-hygiene! clone-dir (git-out clone-dir "rev-parse" "HEAD") log)
  (doseq [args [["fetch" "origin"] ["checkout" "-q" "--detach" sha]]]
    (let [rc (:exit (apply psh {:dir clone-dir :continue true} "git" args))]
      (when-not (zero? rc) (throw (ex-info "lane git step failed" {:args args :rc rc})))))
  (check-clone-hygiene! clone-dir sha log)
  (let [trc (if (fs/which "mise")
              (:exit (psh {:dir clone-dir :continue true} "mise" "trust")) 0)]
    trc))


(defn- lane-clones
  "Per-clone lane fan-out map: {lane clone-path}. Single-lane runs always
   keep the primary clone — the fan-out exists to isolate lanes from each
   other, and one lane has nothing to be isolated from. Multi-lane runs
   give each lane its own tree — jvm keeps the primary, node and dart get
   suffixed clones — so their build states never share a directory."
  [primary lanes]
  (if (= 1 (count lanes))
    (zipmap lanes (repeat primary))
    (into {}
          (map (fn [lane]
                 [lane (case lane
                         "jvm" primary
                         (str primary "-" lane))]))
          lanes)))


(defn slow-reconciliation
  "Check each slow child has a summary and the pool ran its manifest count."
  [manifest rows]
  (let [expected (if (map? manifest) (reduce + (vals manifest)) (count manifest))
        missing (mapv :item (filter #(nil? (:tests %)) rows))
        mismatched (mapv :item
                         (filter (fn [{:keys [item tests]}]
                                   (and (:manifest-vars item)
                                        (not= (count (:manifest-vars item)) tests)))
                                 rows))
        actual (reduce + (keep :tests rows))
        deficit (max 0 (- expected actual))]
    {:expected expected :actual actual :deficit deficit :missing missing :mismatched mismatched
     :pass? (and (empty? missing) (empty? mismatched) (= expected actual))}))


(defn- slow-summary
  [text]
  (when-let [[_ tests] (last (re-seq #"(?m)^Ran (\d+) tests containing \d+ assertions\.\r?\n\d+ failures, \d+ errors\." text))]
    (parse-long tests)))


(defn- run-slow-process!
  [clone log cmd]
  (let [timeout-ms (* 60000 (or (some-> (System/getenv "NIGHTLY_SLOW_IDLE_MINUTES") parse-long) 480))
        process (p/process cmd {:dir clone :out (io/file log) :err :out
                                :extra-env {"PATH" child-path}})
        child (:proc process)]
    (loop [size -1 changed (System/currentTimeMillis)]
      (if (.waitFor child 5 java.util.concurrent.TimeUnit/SECONDS)
        {:exit (:exit @process)}
        (let [now (System/currentTimeMillis)
              current (fs/size log)
              changed (if (= size current) changed now)]
          (if (> (- now changed) timeout-ms)
            (do (doseq [descendant (iterator-seq (.iterator (.descendants (.toHandle child))))]
                  (.destroyForcibly descendant))
                (.destroyForcibly child)
                (.waitFor child)
                {:exit (:exit @process) :timeout? true})
            (recur current changed)))))))


(defn- test-failure?
  [text]
  (boolean (re-find #"(?m)^(FAIL|ERROR) in \(|[1-9]\d* failures,|\d+ failures, [1-9]\d* errors\." text)))


(defn run-slow-job!
  [clone out record-lock worker {:keys [ns shard vars] :as item}]
  (loop [attempt 1]
    (let [base (str out "/slow-" ns (when shard (str "-shard-" shard)))
          log (str base (when (> attempt 1) (str "-attempt-" attempt)) ".log")
          start (timing/now)
          result (try (run-slow-process! clone log (slow-command item))
                      (catch Throwable e {:exit 1 :exception (str e)}))
          end (timing/now)
          text (if (fs/exists? log) (slurp log) "")
          tests (slow-summary text)
          infra? (and (nil? tests) (not (test-failure? text)))
          status (cond infra? "INFRA-KILLED" (or (not (zero? (:exit result)))
                                                 (test-failure? text)) "TEST-FAILED"
                       :else "PASS")]
      (timing/append! record-lock (str out "/runs-ndjson.txt")
                      (timing/record {:job-id (str ns (when shard (str "-shard-" shard)))
                                      :namespaces [ns] :vars (or vars [])
                                      :worker-id (str "jvm-" worker) :timing-scope "job"
                                      :attempt attempt :status status :log log
                                      :timeout (boolean (:timeout? result))
                                      :exception (:exception result)}
                                     start end (:exit result)))
      (if (and infra? (= attempt 1))
        (recur 2)
        {:item item :exit (if (and (zero? (:exit result)) (not= status "PASS")) 1 (:exit result))
         :status status :tests tests}))))


(defn- weekly-status
  []
  (let [file (str results-dir "/weekly-phpt.edn")]
    (try
      (let [{:keys [result completed-ms] :as receipt} (edn/read-string (slurp file))]
        (assoc receipt :status
               (cond
                 (not= :pass result) :red
                 (<= 0 (- (System/currentTimeMillis) completed-ms) (* 7 24 60 60 1000)) :green
                 :else :overdue)))
      (catch java.io.FileNotFoundException _ {:status :overdue})
      (catch Exception _ {:status :red :reason :unreadable-receipt}))))


(defn- fixture-passed?
  [fixture rc output]
  (and (zero? rc)
       (= [(str "php-src slow stress " fixture ": 1 entries; pass 1 unsupported 0 fail 0")]
          (filterv #(str/starts-with? % "php-src slow stress ") (str/split-lines output)))
       (= 1 (slow-summary output))
       (not (test-failure? output))))


(defn- run-fixture!
  [clone mode]
  (let [[v {:keys [fixture]}] (first slow-cadence-exceptions)
        sha (git-out clone "rev-parse" "HEAD")
        out (str (fs/create-temp-dir {:dir (fs/create-dirs results-dir) :prefix "phpt-"}))
        log (str out "/fixture.log")
        t0 (System/currentTimeMillis)
        result (try
                 (check-clone-hygiene! clone sha println)
                 (let [selection (edn/read-string (slurp (io/file clone "test/yang/php/antlr/phpt_selection.edn")))
                       entries (filterv #(= fixture (:id %)) (:entries selection))
                       {:keys [weekly]} (slow-plans (slow-manifest clone out) #{})]
                   (when-not (and (= 1 (count entries)) (:slow (first entries)))
                     (throw (ex-info "Pinned slow fixture missing or ambiguous" {:fixture fixture})))
                   (let [rc (run-cmd! clone log (slow-command (first weekly)))]
                     {:rc rc :result (if (and (= sha (git-out clone "rev-parse" "HEAD"))
                                              (fixture-passed? fixture rc (slurp log))) :pass :red)}))
                 (catch Exception e {:result :red :error (ex-message e)}))
        completed (System/currentTimeMillis)
        receipt (merge {:sha sha :fixture fixture :var v :mode mode :log log
                        :completed-ms completed :wall-seconds (/ (- completed t0) 1000.0)}
                       result)
        receipt-file (str out "/receipt.edn")]
    (spit receipt-file (pr-str receipt))
    (when (= mode :weekly)
      (let [staged (str out "/latest.edn")]
        (fs/copy receipt-file staged)
        (fs/move staged (str results-dir "/weekly-phpt.edn") {:replace-existing true :atomic-move true})))
    (prn receipt)
    (if (= :pass (:result receipt)) 0 1)))


(defn- lane-jvm
  [clone par out summary]
  (let [subset (assigned-subsystems)
        ;; prerequisites the bare-metal hosts got from prior rounds: the
        ;; antlr-generated parser classes, the Node REPL, and the Jolt
        ;; toolchain and native libraries for the DHT process tests. A fresh
        ;; checkout has none.
        ;; Fail here with the prerequisite's log rather than letting a child
        ;; REPL exit before the test can communicate with it.
        _ (doseq [[nm cmd] [["gen:antlr" ["bb" "gen:antlr"]]
                            ["build:yin-repl-node" ["bb" "build:yin-repl-node"]]
                            ["bootstrap:jolt" ["bb" "bootstrap:jolt"]]
                            ["build:jolt-native" ["bb" "build:jolt-native"]]]
                  :let [t0 (System/currentTimeMillis)
                        exit (run-cmd! clone (str out "/" nm ".log") cmd)]]
            (log-lane summary (str nm " rc=" exit
                                   " secs=" (quot (- (System/currentTimeMillis) t0) 1000)))
            (when-not (zero? exit) (throw (ex-info (str nm " failed") {}))))
        {:keys [nightly weekly]} (slow-plans (slow-manifest clone out) (var-shard-namespaces))
        schedule (filterv #(or (nil? subset) (in-subset? (:ns %) subset)) nightly)
        selected (mapcat :manifest-vars schedule)
        slow-nss (distinct (map :ns schedule))
        _ (log-lane summary (str "jvm-slow manifest " (pr-str (frequencies (map (comp namespace symbol) selected)))))
        _ (log-lane summary (str "jvm-weekly manifest " (pr-str (mapcat :manifest-vars weekly))))
        _ (log-lane summary (str "jvm-slow schedule " (pr-str schedule)))
        ;; quick tier: subsystem-sharded on the full set; per-subsystem
        ;; test:sub:clj runs pooled when a disjoint subset is assigned
        quick-log (str out "/jvm-quick.log")
        quick (if subset
                (let [results (run-pool par
                                        (fn [_ s]
                                          (run-cmd! clone
                                                    (str out "/jvm-quick-" s ".log")
                                                    ["bb" "test:sub:clj" s]))
                                        subset)]
                  (reduce + (vals results)))
                (run-cmd! clone quick-log
                          ["bb" "test:quick-sharded"]))
        record-lock (Object.)
        slow (run-pool par
                       (fn [worker item] (run-slow-job! clone out record-lock worker item))
                       schedule)
        slow-red (count (remove #(zero? (:exit %)) (vals slow)))
        reconciliation (slow-reconciliation selected (vals slow))
        _ (when-not (:pass? reconciliation)
            (log-lane summary (str "FAIL: jvm-slow test count reconciliation deficit="
                                   (:deficit reconciliation) " expected=" (:expected reconciliation)
                                   " executed=" (:actual reconciliation)
                                   " mismatched jobs=" (pr-str (:mismatched reconciliation))
                                   " missing summaries=" (pr-str (:missing reconciliation))
                                   " INFRA-KILLED=" (pr-str (mapv :item (filter #(= "INFRA-KILLED" (:status %)) (vals slow)))))))]
    (spit summary (str "jvm-quick rc=" quick
                       (when subset (str " (subset: " (str/join "," (sort subset)) ")"))
                       "\njvm-slow namespaces=" (count slow-nss)
                       " red=" slow-red "\n")
          :append true)
    (when-not (zero? quick) (throw (ex-info "jvm quick tier red" {:rc quick})))
    (when (or (pos? slow-red) (not (:pass? reconciliation)))
      (throw (ex-info "jvm slow tier red" {:red slow-red :reconciliation reconciliation})))))


(defn- lane-node
  [clone par out summary]
  (let [rc (run-cmd! clone (str out "/node-shard.log")
                     ["mise" "exec" "--" "bb" "src/dev/node_shard.clj" clone (str par)])]
    (spit summary (str "node-shard rc=" rc "\n") :append true)
    (when-not (zero? rc) (throw (ex-info "node sharded lane red" {:rc rc})))))


(defn- lane-dart
  [clone par out summary]
  (let [rc (run-cmd! clone (str out "/dart-shard.log")
                     ["bb" "src/dev/dart_shard.clj" clone (str par)])]
    (spit summary (str "dart-shard rc=" rc "\n") :append true)
    (when-not (zero? rc) (throw (ex-info "dart sharded lane red" {:rc rc})))))


(defn -main
  [& args]
  ;; NB: never pad args with (repeat nil) — destructuring `& rest` off an
  ;; infinite lazy seq makes (remove nil? rest) loop forever (2026-11-01).
  (let [positional (take-while #(not (str/starts-with? % "--")) args)
        flag-args (drop (count positional) args)
        flags (set (filter #(str/starts-with? % "--") flag-args))
        pin-peer (some (fn [[a b]] (when (= a "--pin-peer") b))
                       (partition 2 1 flag-args))
        pin-sha (some (fn [[a b]] (when (= a "--pin-sha") b))
                      (partition 2 1 flag-args))
        [clone lanes par] positional
        clone (or clone (str home "/ci/datomworld"))
        lanes (set (str/split (or lanes "jvm,node,dart") #","))
        par (or (some->> par parse-long) 12)
        node-par (or (some (fn [[flag value]]
                             (when (= flag "--node-par")
                               (or (parse-long (or value ""))
                                   (throw (ex-info "--node-par requires an integer" {})))))
                           (partition-all 2 1 flag-args))
                     16)
        now? (or (contains? flags "--now") (= "1" (System/getenv "NOW")))
        publish? (contains? flags "--pin-publish")
        read-pin? (contains? flags "--pin-read")
        stamp (.format (java.time.format.DateTimeFormatter/ofPattern "yyyyMMdd-HHmm")
                       (java.time.LocalDateTime/now))
        out (str results-dir "/" stamp)
        summary (str out "/summary.txt")
        rc (atom 0)
        log (fn [s] (println s) (spit summary (str s "\n") :append true))]
    ;; Owner ruling 2026-11-05: the full suite runs once a day, 04:00 Vietnam
    ;; time, as a disjoint lane pair: jupiter the jvm lane, shiva the node and
    ;; dart lanes (shiva publishes the pin, jupiter reads it). Everything else
    ;; (the pre-merge gate) runs the affected tests only.
    (when-not (or now? (= "04" (vn-hour)))
      (println "outside the 04:00 Vietnam window; pass --now to force")
      (System/exit 0))
    (fs/create-dirs out)
    ;; mise owns the toolchain on the hosts; the nightly container ships the
    ;; same pinned tools on PATH instead, so mise steps are conditional.
    (when (fs/which "mise")
      (when-not (= 0 (:exit (psh {:dir clone :continue true} "mise" "trust")))
        (println "mise trust failed"))
      (let [ti (run-cmd! clone (str out "/mise-install.log") ["mise" "install"])]
        (log (str "mise-install rc=" ti))
        (when-not (zero? ti) (log "FAIL: toolchain install"))))
    ;; pin protocol
    (when-not (zero? (:exit (psh {:dir clone :continue true} "git" "fetch" "origin")))
      (log "FAIL: git fetch"))
    ;; Generated files can otherwise prevent checkout when the pinned commit
    ;; changes them. Refuse dangerous dirt before attempting any checkout.
    (try
      (check-clone-hygiene! clone (git-out clone "rev-parse" "HEAD") log)
      (catch Exception e
        (log (str "FAIL: primary clone hygiene: " (ex-message e) " " (pr-str (ex-data e))))
        (log "FAIL: lane preparation failed; refusing fan-out")
        (System/exit 1)))
    (let [sha (or pin-sha (git-out clone "rev-parse" "origin/master"))
          ;; the sha every lane (including the lane clones) must run at; the
          ;; pin-read branch below rebinds it to the validated pin's sha, so
          ;; a multi-lane pin-reader never splits lanes across commits
          run-sha (atom sha)]
      (cond
        publish?
        (let [line (str "run-id=" (vn-date) "-" (vn-hour) " sha=" sha " ts="
                        (str/trim (:out (psh {:out :string} "date" "-u" "+%Y-%m-%dT%H:%M:%SZ"))))]
          (spit (str pin-file ".tmp") line)
          (fs/move (str pin-file ".tmp") pin-file {:replace-existing true})
          (log (str "pin published: " line))
          (psh {:dir clone :continue true} "git" "checkout" "-q" "--detach" sha))
        read-pin?
        (let [;; R4 fix (codex re-review): the reader requires the pin whose
              ;; run-id carries TODAY's VN date AND the window hour it is
              ;; currently inside (04). Yesterday's pin, or the morning
              ;; pin read at a later slot, is refused — no cross-slot pairing.
              slot (vn-hour)
              line (loop [tries 15]
                     (let [l (if pin-peer
                               (str/trim (:out (psh {:out :string :continue true}
                                                    "ssh" "-o" "BatchMode=yes"
                                                    "-o" "ConnectTimeout=8"
                                                    pin-peer "cat" pin-file)))
                               (when (fs/exists? pin-file) (str/trim (slurp pin-file))))
                           prid (some->> l (re-find #"run-id=(\S+)") second)]
                       (if (and l prid (= (subs prid 0 8) (vn-date))
                                (= (subs prid 9 11) slot))
                         l
                         (when (pos? tries)
                           (Thread/sleep 12000)
                           (recur (dec tries))))))]
          (when (nil? line) (log (str "no pin for the " slot ":00 " (vn-date) " slot after 3 min")))
          (let [prid (some->> line (re-find #"run-id=(\S+)") second)
                psha (some->> line (re-find #"sha=([0-9a-f]{7,40})") second)]
            (if (and psha (= (subs prid 0 8) (vn-date))
                     (= (subs prid 9 11) slot)
                     (zero? (:exit (psh {:dir clone :continue true} "git" "cat-file" "-e" psha))))
              (do (psh {:dir clone :continue true} "git" "checkout" "-q" "--detach" psha)
                  (reset! run-sha psha)
                  (log (str "pin read: " psha " (run-id " prid ")")))
              (do (reset! rc 1)
                  (log (str "FAIL: pin absent/stale/unverifiable (" (or prid "none") ") — advisory run at " sha))
                  (psh {:dir clone :continue true} "git" "checkout" "-q" "--detach" sha)))))
        :else (psh {:dir clone :continue true} "git" "checkout" "-q" "--detach" sha))
      (log (str "nightly " stamp " at " (git-out clone "log" "--oneline" "-1")
                " lanes=" (str/join "," (sort lanes)) " par=" par))
      ;; ---- per-clone fan-out ----
      (let [multi? (> (count lanes) 1)
            clones (lane-clones clone lanes)
            lane-summary (fn [lane] (str out "/summary-" lane ".txt"))
            ;; Warm the shared per-host caches (m2, gitlibs) from the primary
            ;; BEFORE the lanes run, across every alias a lane will resolve:
            ;; :test (jvm), :cljs (node/shadow), :clojuredart:cljd (dart). Once
            ;; two clones resolve deps in parallel, a cold shared-cache fetch
            ;; is the one race per-clone cannot remove.
            _ (when multi?
                (let [t0 (System/currentTimeMillis)
                      wrc (run-cmd! clone (str out "/cache-warm.log")
                                    ["clojure" "-P" "-M:test:cljs:clojuredart:cljd"])]
                  (log (str "cache-warm rc=" wrc
                            " secs=" (quot (- (System/currentTimeMillis) t0) 1000)))
                  (when-not (zero? wrc)
                    (reset! rc 1)
                    (log "FAIL: cache-warm"))))
            ;; every lane clone rides the exact sha resolved once above
            _ (doseq [[lane lc] (sort-by key clones) :when (not= lc clone)]
                (try
                  (let [crc (ensure-lane-clone! clone lc @run-sha log)]
                    (log (str "lane-clone " lane " rc=" crc " (" lc " @ " @run-sha ")"))
                    (when-not (zero? crc) (reset! rc 1)))
                  (catch Exception e
                    (reset! rc 1)
                    (log (str "FAIL lane-clone " lane ": [" (some-> e class .getSimpleName)
                              "] " (ex-message e) " " (pr-str (ex-data e)))))))
            _ (try
                (check-clone-hygiene! clone @run-sha log)
                (catch Exception e
                  (reset! rc 1)
                  (log (str "FAIL: primary clone hygiene: " (ex-message e) " " (pr-str (ex-data e))))))
            _ (when-not (zero? @rc)
                (log "FAIL: lane preparation failed; refusing fan-out")
                (System/exit 1))
            run-lane (fn [lane]
                       (let [t0 (System/currentTimeMillis)]
                         (try
                           ((case lane
                              "jvm" lane-jvm
                              "node" lane-node
                              "dart" lane-dart)
                            (clones lane) (if (= lane "node") node-par par) out (lane-summary lane))
                           {:lane lane :lane-rc 0
                            :secs (quot (- (System/currentTimeMillis) t0) 1000)}
                           (catch Throwable e
                             {:lane lane :lane-rc 1
                              :secs (quot (- (System/currentTimeMillis) t0) 1000)
                              :fail (str "[" (some-> e class .getSimpleName) "] "
                                         (ex-message e))}))))
            ordered-lanes (filter clones ["jvm" "node" "dart"])
            results (if multi?
                      (->> ordered-lanes
                           (mapv (fn [l] (future (run-lane l))))
                           (mapv deref))
                      (mapv run-lane ordered-lanes))]
        ;; summary appends are serialized HERE, after the join — concurrent
        ;; spit :append from lane futures is not one atomic syscall
        (doseq [{:keys [lane secs fail]} results]
          (let [ls (lane-summary lane)]
            (when (fs/exists? ls)
              (spit summary (slurp ls) :append true)))
          (if fail
            (do (reset! rc 1)
                (log (str "FAIL " lane ": " fail " secs=" secs)))
            (log (str lane " rc=0 secs=" secs))))
        (when (lanes "jvm")
          (log (str "jvm-weekly receipt " (pr-str (weekly-status)))))
        (log (str "done rc=" @rc))
        (System/exit @rc)))))


(defn- replay
  [schedule discovered path]
  (let [rows (filter #(and (= "PASS" (:status %)) (= "job" (:timing-scope %)))
                     (map #(json/parse-string % true) (str/split-lines (slurp path))))
        var-walls (into {} (for [{:keys [vars wall-seconds]} rows, v vars]
                             [v (/ wall-seconds (count vars))]))
        ns-walls (into {} (for [{:keys [vars namespaces wall-seconds]} rows :when (empty? vars)]
                            [(first namespaces) wall-seconds]))
        counts (frequencies (map (comp symbol namespace) discovered))
        corpus-prefix "yang.php.antlr.e2e-test/permutation-corpus-full"
        corpus-wall (get var-walls (str corpus-prefix "-test"))
        duration (fn [{:keys [ns vars] :as job}]
                   (if (seq vars)
                     (reduce + (for [v vars]
                                 (or (get var-walls v)
                                     (when (and corpus-wall (str/starts-with? v (str corpus-prefix "-shard-")))
                                       (/ corpus-wall 4))
                                     (slow-weight counts (assoc job :vars [v])))))
                     (or (get ns-walls ns) (slow-weight counts job))))]
    (apply max (reduce (fn [workers job]
                         (let [[ready & others] (sort workers)]
                           (conj (vec others) (+ ready (duration job)))))
                       (vec (repeat 12 0)) schedule))))


(when (= *file* (System/getProperty "babashka.file"))
  (let [[mode & args] *command-line-args*]
    (case mode
      "--list-slow"
      (let [[clone & opts] (if (and (first args) (not (str/starts-with? (first args) "--")))
                             args (cons "." args))
            _ (when (some #{"--now"} opts)
                (check-clone-hygiene! clone (git-out clone "rev-parse" "HEAD")
                                      #(binding [*out* *err*] (println %))))
            out (str (fs/create-temp-dir {:prefix "nightly-slow-list-"}))
            discovered (slow-manifest clone out)
            {:keys [nightly weekly]} (slow-plans discovered (var-shard-namespaces))
            path (second (drop-while #(not= "--replay" %) opts))]
        (doseq [item (if (some #{"--weekly"} opts) weekly nightly)]
          (prn (slow-command item)))
        (binding [*out* *err*]
          (println "reconciled identities" {:discovered (count discovered)
                                            :nightly (count (mapcat :manifest-vars nightly))
                                            :weekly (count (mapcat :manifest-vars weekly))})
          (when path
            (println "12-worker replay makespan seconds" (replay nightly discovered path)))))
      "--weekly" (System/exit (run-fixture! (or (first args) ".") :weekly))
      "--affected-slice" (System/exit (run-fixture! (or (first args) ".") :affected-slice))
      (apply -main *command-line-args*))))
