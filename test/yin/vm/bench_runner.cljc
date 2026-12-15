(ns yin.vm.bench-runner
  "Single-process workload samples on the already-loaded Yin VMs."
  (:require [dao.stream :as stream]
            [yin.vm :as vm]
            [yin.vm.debruijn.register :as register]
            [yin.vm.debruijn.stack :as stack]
            [yin.vm.semantic :as semantic]
            [yin.vm.semantic.derive :as derive]
            [yin.vm.semantic.linearize :as linearize]
            [yin.vm.test-utils :as fixtures])
  #?(:cljd (:import ["dart:core" Stopwatch])))


(defn- lit
  [value]
  {:type :literal :value value})


(defn- ref-to
  [name]
  {:type :variable :name name})


(defn- lambda
  [params body]
  {:type :lambda :params params :body body})


(defn- call
  [operator & operands]
  {:type :application :operator operator :operands (vec operands)})


(defn- tail
  [node]
  (assoc node :tail? true))


(defn- branch
  [test yes no]
  {:type :if :test test :consequent yes :alternate no})


(defn- op
  [name & args]
  (apply call (ref-to name) args))


(defn- bind
  [name value body]
  (call (lambda [name] body) value))


(defn- then
  [first-node next-node]
  (bind '_ first-node next-node))


(defn- define
  [name value]
  (op 'yin/def (lit name) value))


(defn- sum-program
  []
  (let [self (ref-to 'self)
        n (ref-to 'n)
        sum (ref-to 'sum)
        loop-fn (lambda ['self 'n 'sum]
                        (branch (op '< n (lit 1))
                                sum
                                (tail (call self self (op '- n (lit 1)) (op '+ sum n)))))]
    (bind 'loop loop-fn (tail (op 'loop (ref-to 'loop) (lit 100000) (lit 0))))))


(defn- fib-program
  []
  (let [self (ref-to 'self)
        n (ref-to 'n)
        fib (lambda ['self 'n]
                    (branch (op '< n (lit 2)) n
                            (op '+ (call self self (op '- n (lit 1)))
                                (call self self (op '- n (lit 2))))))]
    (bind 'fib fib (tail (op 'fib (ref-to 'fib) (lit 20))))))


(defn- closure-program
  []
  (let [self (ref-to 'self)
        n (ref-to 'n)
        f (ref-to 'f)
        sum (ref-to 'sum)
        loop-fn (lambda ['self 'n 'sum 'f]
                        (branch (op '< n (lit 1))
                                sum
                                (tail (call self self (op '- n (lit 1))
                                            (op '+ sum (call f n)) f))))]
    (bind 'offset (lit 7)
          (bind 'loop loop-fn
                (tail (op 'loop (ref-to 'loop) (lit 5000) (lit 0)
                          (lambda ['x] (op '+ (ref-to 'x) (ref-to 'offset)))))))))


(defn- effects-program
  []
  (let [count-so-far (ref-to 'iterations)
        result (ref-to 'r)]
    (then (define 'iterations (lit 0))
          (bind 'r (call (lambda [] {:type :vm/current-continuation}))
                (then (branch (op '= count-so-far (lit 0))
                              (define 'saved result) (lit nil))
                      (bind 's {:type :stream/make :buffer 4}
                            (bind 'incoming
                                  {:type :stream/next
                                   :source {:type :stream/cursor :source (ref-to 's)}}
                                  (then (define 'iterations (op '+ count-so-far (lit 1)))
                                        (branch (op '< count-so-far (lit 3))
                                                (op 'saved (ref-to 'incoming))
                                                (op 'conj (op 'conj (op 'conj (lit []) result) count-so-far)
                                                    (ref-to 'incoming)))))))))))


(def ^:private opts
  {:make-stream fixtures/make-stream
   :capability-secret fixtures/secret
   :primitives vm/primitives})


(def ^:private load-semantic
  (vm/fresh-code-loader semantic/load-ast vm/ast-contract))


(defn- load-machine
  [machine ast]
  (if (= machine "semantic")
    (load-semantic (semantic/create-vm opts) (vm/ast->datoms ast))
    (let [v (:vector (linearize/project ast))]
      (case machine
        "register" (register/create-vm (derive/register-image v)
                                       (assoc opts :contract vm/register-contract))
        "stack" (stack/create-vm (:image (derive/stack-image v))
                                 (assoc opts :contract vm/stack-contract))))))


(defn- step-slice
  [initial fuel]
  (loop [state initial left fuel]
    (if (or (zero? left) (vm/halted? state) (vm/blocked? state))
      state
      (recur (vm/step state) (dec left)))))


(defn- run-slices
  [slice fuel initial]
  (let [slice (or slice step-slice)]
    (loop [state initial]
      (if (or (vm/halted? state) (vm/blocked? state))
        state
        (recur (slice state fuel))))))


(defn- stepped
  [initial]
  (loop [state (vm/step initial)]
    (if (or (vm/halted? state) (vm/blocked? state))
      state
      (recur (vm/step state)))))


(defn- check!
  [expected actual context]
  (when-not (= expected actual)
    (throw (ex-info "Unexpected benchmark result"
                    {:expected expected :actual actual :context context}))))


(defn- run-effects
  [execute initial]
  ;; One capture per run. Two invocations of the saved continuation return
  ;; to the capture site and produce three independently parked reads.
  (loop [state (execute initial) i 1]
    (if (> i 3)
      (do (check! [true []] [(vm/halted? state) (:wait-set state)] :effect-completion)
          state)
      (let [[entry] (:wait-set state)]
        (check! [true 1 :next] [(vm/blocked? state) (count (:wait-set state))
                                (:reason entry)] :effect-park)
        (stream/append! (get (:resources state) (:stream-id entry)) (* 10 i))
        (recur (execute state) (inc i))))))


(def ^:private workloads
  [["W1" sum-program 5000050000 nil]
   ["W2" fib-program 6765 nil]
   ["W3" closure-program 12537500 nil]
   ["W4-W1-50" sum-program 5000050000 50]
   ["W4-W1-500" sum-program 5000050000 500]
   ["W4-W1-5000" sum-program 5000050000 5000]
   ["W4-W2-50" fib-program 6765 50]
   ["W4-W2-500" fib-program 6765 500]
   ["W4-W2-5000" fib-program 6765 5000]
   ["W5" effects-program [20 3 30] nil]])


(defn- clock
  []
  #?(:cljd (let [watch (Stopwatch.)]
             (.start watch)
             (fn [] (* 1000 (.-elapsedMicroseconds watch))))
     :cljs (fn [] (* 1000000 (.now js/performance)))
     :jolt (fn [] (throw (ex-info "yin.vm.bench-runner: no cljc-callable monotonic clock is wired for the jolt host yet; wire the host's monotonic clock (chez real-time) before running jolt benchmarks" {:host :jolt})))
     :default (fn [] (System/nanoTime))))


(defn- byte-counter
  []
  #?(:jolt (constantly nil)
     :cljd (constantly nil)
     :cljs (fn [] (.-heapUsed (.memoryUsage js/process)))
     :clj (let [bean (java.lang.management.ManagementFactory/getThreadMXBean)]
            (if (and (instance? com.sun.management.ThreadMXBean bean)
                     (.isThreadAllocatedMemoryEnabled ^com.sun.management.ThreadMXBean bean))
              (fn [] (.getCurrentThreadAllocatedBytes ^com.sun.management.ThreadMXBean bean))
              (constantly nil)))))


(def ^:private warmups 8)
(def ^:private repetitions 7)


(defn- sample
  [now bytes execute batch expected context]
  (let [before-bytes (bytes)
        start (now)
        result (loop [remaining batch]
                 (let [state (execute)]
                   (if (= remaining 1)
                     state
                     (do (check! expected (vm/value state) context)
                         (recur (dec remaining))))))
        elapsed (- (now) start)
        after-bytes (bytes)]
    (check! expected (vm/value result) context)
    [(/ elapsed (double batch))
     (when (some? before-bytes) (/ (- after-bytes before-bytes) (double batch)))]))


(defn- benchmark
  [machine slice [id program expected fuel]]
  (let [loaded (load-machine machine (program))
        effects? (= id "W5")
        ;; The baseline de Bruijn kernels expose no native fuel entry point.
        execute (cond effects? #(run-effects vm/run loaded)
                      fuel #(run-slices slice fuel loaded)
                      :else #(vm/run loaded))
        batch (if effects? 12 1)
        context [machine id]
        now (clock)
        bytes (byte-counter)]
    (when effects?
      (check! expected (vm/value (run-effects stepped loaded)) [machine :step-effects]))
    (dotimes [_ warmups]
      (sample now bytes execute batch expected context))
    (dotimes [i repetitions]
      (let [[ns-per-run byte-delta] (sample now bytes execute batch expected context)]
        (println (str "BENCH," machine "," id "," (inc i) "," ns-per-run ","
                      (or byte-delta "") "," warmups "," repetitions "," batch))))))


(defn- transient-probe
  []
  (let [m (reduce (fn [acc n] (assoc! acc n n)) (transient {}) (range 16))
        v (-> (transient [:a :b]) (assoc! 0 :c) (conj! :d) pop!)]
    (check! [15 :c [:c :b] 16]
            [(get m 15) (nth v 0) (persistent! v) (count (persistent! m))]
            :transient-operations)))


(defn- report-transient-selection
  []
  (let [m (reduce (fn [acc n] (assoc! acc n n)) (transient {}) (range 16))
        m (assoc! m :present-nil nil)
        results [(get m 15) (get m :present-nil :missing) (get m :absent :missing)]
        selection (try
                    (select-keys m [15 :present-nil :absent])
                    (catch #?(:cljs :default :cljd Object :default Exception) error
                      [:unsupported (ex-message error)]))]
    (check! [15 nil :missing] results :transient-map-lookup)
    (println "TRANSIENT get" results "select-keys" selection)))


(defn- effects-trace
  [execute loaded]
  (let [seen (volatile! [])]
    (run-effects (fn [state]
                   (let [next (execute state)]
                     (vswap! seen conj (select-keys next
                                                    [:blocked? :halted? :wait-set :parked
                                                     :store :control :pc :window :registers
                                                     :stack :env :frames :k :continuation :value]))
                     next))
                 loaded)
    @seen))


(defn- verify
  [machine slice]
  (let [pure (load-machine machine (fib-program))
        effects (load-machine machine (effects-program))
        closures (load-machine machine (closure-program))
        bounded (or slice step-slice)]
    (check! (stepped pure) (vm/run pure) [machine :pure-step-vs-run])
    (check! (stepped pure) (run-slices bounded 50 pure) [machine :pure-step-vs-fuel])
    (doseq [fuel [1 50 500 5000]]
      (check! (step-slice pure fuel) (bounded pure fuel) [machine :fuel-snapshot fuel]))
    (check! (effects-trace stepped effects) (effects-trace vm/run effects)
            [machine :effect-step-vs-run])
    (loop [state closures]
      (when (> (count (vm/continuation state)) 3)
        (throw (ex-info "Tail loop retained extra return frames" {:vm machine})))
      (if (vm/halted? state)
        (check! 12537500 (vm/value state) [machine :tail-closure-value])
        (recur (bounded state 50))))
    (println (str "VERIFY " machine " step/run/fuel, wait-set and multi-shot parity, bounded tail depth"))))


(defn run-workloads
  "Run selected rows or the untimed parity checks. Supply a candidate's native
   fuel function under its VM name to compare it with step-sliced baseline."
  [slicers machine workload]
  (let [machines ["semantic" "register" "stack"]
        selected (if (or (nil? machine) (= "all" machine)) machines [machine])]
    (when-not (and (every? (set machines) selected)
                   (or (nil? workload) (= "verify" workload)
                       (some #(= workload (first %)) workloads)))
      (throw (ex-info "Unknown VM or workload" {:vm machine :workload workload})))
    (transient-probe)
    (when (= workload "verify") (report-transient-selection))
    (doseq [label selected]
      (let [default-slice (case label
                            "semantic" semantic/run-fuel
                            "register" register/run-fuel
                            "stack" stack/run-fuel
                            nil)
            slice (if (contains? slicers label)
                    (get slicers label)
                    default-slice)]
        (if (= workload "verify")
          (verify label slice)
          (doseq [row workloads :when (or (nil? workload) (= workload (first row)))]
            (benchmark label slice row)))))))


(defn -main
  "Optional arguments select VM and workload. Use all for the VM wildcard."
  [& [machine workload]]
  (run-workloads {} machine workload))


#?(:cljd (defn main
           [machine workload]
           (-main machine workload)))
