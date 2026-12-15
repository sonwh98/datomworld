(ns yin.vm.debruijn.transient-boundary-test
  "Invariants and boundary parity tests for the transient hot loops and
   O(1) effect boundaries in `yin.vm.debruijn.register` and
   `yin.vm.debruijn.stack` (M1, M2, M3 + §3 invariants)."
  (:require [clojure.test :refer [deftest is testing]]
            [dao.stream :as stream]
            [yin.vm :as vm]
            [yin.vm.debruijn.register :as register]
            [yin.vm.debruijn.stack :as stack]
            [yin.vm.ffi :as ffi]
            [yin.vm.module :as module]
            [yin.vm.semantic.derive :as derive]
            [yin.vm.semantic.linearize :as linearize]
            [yin.vm.test-utils :as tu]
            [yin.vm.values :as values]))


(defn- lit
  [v]
  {:type :literal, :value v})


(defn- ref-to
  [sym]
  {:type :variable, :name sym})


(defn- lam
  [params body]
  {:type :lambda, :params params, :body body})


(defn- app
  [operator & operands]
  {:type :application, :operator operator, :operands (vec operands)})


(defn- tail
  [node]
  (assoc node :tail? true))


(defn- branch
  [test-node yes no]
  {:type :if, :test test-node, :consequent yes, :alternate no})


(defn- op
  [sym & args]
  (apply app (ref-to sym) args))


(defn- bind
  [sym val-node body]
  (app (lam [sym] body) val-node))


(defn- then
  [a b]
  (bind '_ a b))


(defn- define
  [sym val-node]
  (op 'yin/def (lit sym) val-node))


(defn- transient-coll?
  [x]
  #?(:cljd (satisfies? cljd.core/ITransientCollection x)
     :cljs (satisfies? ITransientCollection x)
     :clj (instance? clojure.lang.ITransientCollection x)))


(defn- editable-coll?
  [x]
  #?(:cljd (satisfies? cljd.core/IEditableCollection x)
     :cljs (satisfies? IEditableCollection x)
     :clj (instance? clojure.lang.IEditableCollection x)))


(defn- assert-no-escaping-transients!
  "Walk `root` (including reified closure/continuation payloads) and assert
   zero transient collections escape anywhere, and (when `check-editable?` is
   true, i.e. for `vm/run` and `run-fuel`) every vector container is
   IEditableCollection (never a SubVec)."
  ([root context] (assert-no-escaping-transients! root context true))
  ([root context check-editable?]
   (loop [work (list root), seen #{}]
     (when (seq work)
       (let [x (first work)
             rest-work (rest work)]
         (is (not (transient-coll? x))
             (str "Transient escaped at " context))
         (when (and check-editable? (vector? x))
           (is (editable-coll? x)
               (str "Non-editable vector (SubVec) escaped at " context)))
         (cond
           (or (nil? x) (number? x) (keyword? x) (symbol? x) (string? x)
               (boolean? x) (fn? x))
           (recur rest-work seen)

           (values/host-typed? x)
           (let [p (values/payload x)]
             (if (contains? seen p)
               (recur rest-work seen)
               (recur (conj rest-work p) (conj seen p))))

           (map? x)
           ;; Skip walking host stream handles under :resources directly;
           ;; engine/resume-from-run-queue slices :ready-queue with subvec,
           ;; so check :ready-queue itself is non-transient and walk all its
           ;; entries with full editable-coll? checking.
           (let [rq (when (contains? x :ready-queue)
                      (is (not (transient-coll? (:ready-queue x)))
                          (str "Transient :ready-queue at " context))
                      (seq (:ready-queue x)))
                 m (if (contains? x :segment)
                     (dissoc x :segment :resources :ready-queue)
                     x)]
             (recur (into rest-work (concat rq (keys m) (vals m))) seen))

           (coll? x)
           (recur (into rest-work x) seen)

           :else
           (recur rest-work seen)))))))


(defn- base-opts
  [extra]
  (merge {:make-stream tu/make-stream,
          :capability-secret tu/secret,
          :primitives vm/primitives,
          :modules (-> (module/default-registry)
                       (module/register-stream-module)
                       (module/register-cell-module))}
         extra))


(defn- load-vm
  [kind ast extra-opts]
  (let [v (:vector (linearize/project ast))]
    (case kind
      :register (register/create-vm
                  (derive/register-image v)
                  (assoc (base-opts extra-opts) :contract vm/register-contract))
      :stack (stack/create-vm
               (:image (derive/stack-image v))
               (assoc (base-opts extra-opts) :contract vm/stack-contract)))))


(defn- stepped
  [initial]
  (loop [s (vm/step initial)]
    (if (or (vm/halted? s) (vm/blocked? s))
      s
      (recur (vm/step s)))))


(defn- fuel-runner
  [kind]
  (case kind
    :register register/run-fuel
    :stack stack/run-fuel))


(defn- run-with-fuel
  [kind fuel initial]
  (let [rf (fuel-runner kind)
        first-s (rf initial fuel)]
    (assert-no-escaping-transients! first-s [kind :fuel-slice fuel])
    (loop [s first-s]
      (if (or (vm/halted? s) (vm/blocked? s))
        s
        (let [next-s (rf s fuel)]
          (assert-no-escaping-transients! next-s [kind :fuel-slice fuel])
          (recur next-s))))))


(defn- snapshot-keys
  [s]
  (select-keys s [:blocked? :halted? :wait-set :parked :store :pc
                  :registers :stack :frames :continuation :value :heap]))


(deftest multi-shot-callcc-with-deep-stack-and-nonblocking-effects-test
  (let [;; Exercises non-empty call stack (non-tail caller frames around
        ;; call/cc), :define, :gensym, non-blocking stream make/put/cursor/
        ;; next/close, blocking stream/next parks, and 3 invocations of the
        ;; SAME captured continuation.
        program
        (then (define 'trips (lit 0))
              (then (define 'acc (lit []))
                    (bind 'outer-pad (lit 100)
                          (bind 'add-pad (lam ['x] (op '+ (ref-to 'outer-pad) (ref-to 'x)))
                                (app (ref-to 'add-pad)
                                     (bind 'v (app (lam [] {:type :vm/current-continuation}))
                                           (then (branch (op '= (ref-to 'trips) (lit 0))
                                                         (define 'k (ref-to 'v))
                                                         (lit nil))
                                                 (bind 'local-buf {:type :stream/make, :buffer 4}
                                                       (then {:type :stream/put,
                                                              :target (ref-to 'local-buf),
                                                              :val (op '+ (ref-to 'trips) (lit 1))}
                                                             (bind 'c {:type :stream/cursor,
                                                                       :source (ref-to 'local-buf)}
                                                                   (bind 'imm {:type :stream/next,
                                                                               :source (ref-to 'c)}
                                                                         (then {:type :stream/close,
                                                                                :source (ref-to 'local-buf)}
                                                                               (bind 'park-s {:type :stream/make, :buffer 2}
                                                                                     (bind 'woken
                                                                                           {:type :stream/next,
                                                                                            :source {:type :stream/cursor,
                                                                                                     :source (ref-to 'park-s)}}
                                                                                           (then (define 'trips (op '+ (ref-to 'trips) (lit 1)))
                                                                                                 (then (define 'acc (op 'conj (ref-to 'acc)
                                                                                                                        (op '+ (ref-to 'imm) (ref-to 'woken))))
                                                                                                       (branch (op '< (ref-to 'trips) (lit 4))
                                                                                                               (op 'k (ref-to 'woken))
                                                                                                               (op '+ (ref-to 'v)
                                                                                                                   (ref-to 'trips)))))))))))))))))))]
    (doseq [kind [:register :stack]]
      (testing (str "step vs run vs fuel parity on " kind)
        (let [drive (fn [exec check-editable?]
                      (loop [s (exec (load-vm kind program {}))
                             round 1
                             trace [(snapshot-keys s)]]
                        (assert-no-escaping-transients! s [kind :round round]
                                                        check-editable?)
                        (if (> round 4)
                          {:final s, :trace trace}
                          (let [[entry] (:wait-set s)]
                            (is (vm/blocked? s))
                            (is (= 1 (count (:wait-set s))))
                            (stream/append! (get (:resources s) (:stream-id entry))
                                            (* 10 round))
                            (let [s' (exec s)]
                              (recur s' (inc round) (conj trace (snapshot-keys s'))))))))
              by-step (drive stepped false)
              by-run (drive vm/run true)
              by-fuel-3 (drive #(run-with-fuel kind 3 %) true)]
          (is (= 134 (vm/value (:final by-run))))
          (is (= '[11 22 33 44] (get (vm/store (:final by-run)) 'acc)))
          (is (= (:trace by-step) (:trace by-run)))
          (is (= (:trace by-step) (:trace by-fuel-3))))))))


(deftest cell-effects-and-gc-threshold-preserve-live-transient-roots-test
  ;; Exercises :host-fn effects (cell/new, cell/get, cell/set!) across
  ;; repeated stop-the-world heap collections (:gc-threshold 2) while a live
  ;; cell-ref sits ONLY in the active transient registers / operand stack
  ;; and continuation frames (not in :store).
  (let [program
        (bind 'keep (op 'cell/new (lit 10))
              (bind 'loop-fn
                    (lam ['self 'n]
                         (branch (op '< (ref-to 'n) (lit 1))
                                 (lit :done)
                                 (then (op 'cell/new (ref-to 'n))
                                       (tail (app (ref-to 'self)
                                                  (ref-to 'self)
                                                  (op '- (ref-to 'n) (lit 1)))))))
                    (then (app (ref-to 'loop-fn) (ref-to 'loop-fn) (lit 12))
                          (then (op 'cell/set! (ref-to 'keep)
                                    (op '+ (op 'cell/get (ref-to 'keep)) (lit 32)))
                                (op 'cell/get (ref-to 'keep))))))]
    (doseq [kind [:register :stack]]
      (testing (str "GC during hot loop preserves live cell-ref on " kind)
        (let [vm0 (load-vm kind program {:gc-threshold 2})
              res-step (stepped vm0)
              res-run (vm/run vm0)
              res-fuel (run-with-fuel kind 5 vm0)]
          (assert-no-escaping-transients! res-run [kind :cell-gc])
          (is (= 42 (vm/value res-run)))
          (is (= (snapshot-keys res-step) (snapshot-keys res-run)))
          (is (= (snapshot-keys res-step) (snapshot-keys res-fuel))))))))


(deftest step-subvec-to-hot-run-interop-test
  ;; Stepping `stack` via immutable `IVM/step` through a `:call` produces a
  ;; persistent SubVec on `:stack`; handing that state to `vm/run` or
  ;; `stack/run-fuel` must convert cleanly and match pure stepping.
  (let [program (bind 'f (lam ['x 'y] (op '+ (ref-to 'x) (ref-to 'y)))
                      (op '+ (lit 100) (app (ref-to 'f) (lit 20) (lit 3))))
        vm0 (load-vm :stack program {})
        partially-stepped (-> vm0 vm/step vm/step vm/step vm/step)
        expected (stepped vm0)
        via-run (vm/run partially-stepped)
        via-fuel (run-with-fuel :stack 2 partially-stepped)]
    (assert-no-escaping-transients! via-run [:stack :subvec-interop-run])
    (assert-no-escaping-transients! via-fuel [:stack :subvec-interop-fuel])
    (is (= 123 (vm/value via-run)))
    (is (= (snapshot-keys expected) (snapshot-keys via-run)))
    (is (= (snapshot-keys expected) (snapshot-keys via-fuel)))))


(defn- step-slice
  [state fuel]
  (loop [s state, left fuel]
    (if (or (zero? left) (vm/halted? s) (vm/blocked? s))
      s
      (recur (vm/step s) (dec left)))))


(deftest per-fuel-snapshot-equality-test
  ;; Lockstep slice-by-slice snapshot equality against single-stepped
  ;; `step-slice` at fuel 1, 2, 3, and 50 across both non-tail recursion and
  ;; effectful/defining programs.
  (let [fib-prog
        (let [self (ref-to 'self)
              n (ref-to 'n)
              fib (lam ['self 'n]
                       (branch (op '< n (lit 2))
                               n
                               (op '+
                                   (app self self (op '- n (lit 1)))
                                   (app self self (op '- n (lit 2))))))]
          (bind 'fib fib (tail (app (ref-to 'fib) (ref-to 'fib) (lit 6)))))
        eff-prog
        (then (define 'counter (lit 10))
              (bind 'cc (app (lam [] {:type :vm/current-continuation}))
                    (bind 's {:type :stream/make, :buffer 4}
                          (then {:type :stream/put,
                                 :target (ref-to 's),
                                 :val (ref-to 'counter)}
                                (bind 'c {:type :stream/cursor,
                                          :source (ref-to 's)}
                                      (bind 'x {:type :stream/next,
                                                :source (ref-to 'c)}
                                            (op '+ (ref-to 'x) (lit 5))))))))]
    (doseq [kind [:register :stack]
            [label prog expected] [[:fib fib-prog 8]
                                   [:effects eff-prog 15]]
            fuel [1 2 3 50]]
      (testing (str "per-fuel lockstep snapshot equality " [kind label fuel])
        (let [rf (fuel-runner kind)
              vm0 (load-vm kind prog {})]
          (loop [s-step vm0, s-fuel vm0, slice-idx 0]
            (if (or (vm/halted? s-step) (vm/blocked? s-step))
              (do (is (= expected (vm/value s-fuel)))
                  (is (= (snapshot-keys s-step) (snapshot-keys s-fuel))))
              (let [next-step (step-slice s-step fuel)
                    next-fuel (rf s-fuel fuel)]
                (assert-no-escaping-transients!
                  next-fuel [kind label fuel slice-idx] true)
                (is (= (snapshot-keys next-step) (snapshot-keys next-fuel))
                    (str "Mismatch at " [kind label fuel slice-idx]))
                (recur next-step next-fuel (inc slice-idx))))))))))


(deftest park-to-resume-opcode-roundtrip-test
  ;; Exercises explicit `:park` inside a non-tail closure frame followed by
  ;; `:resume :parked-0` on the reset VM, comparing `stepped`, `vm/run`, and
  ;; `run-fuel` at both the park snapshot and the resumed completion.
  (let [program
        (branch {:type :vm/store-get, :key :ran?}
                {:type :vm/resume, :parked-id :parked-0, :val (lit 32)}
                (then {:type :vm/store-put, :key :ran?, :val true}
                      (bind 'f (lam ['base]
                                    (bind 'v {:type :vm/park}
                                          (op '+ (ref-to 'base) (ref-to 'v))))
                            (app (ref-to 'f) (lit 10)))))]
    (doseq [kind [:register :stack]]
      (testing (str ":park -> :resume round-trip on " kind)
        (let [parked-step (stepped (load-vm kind program {}))
              parked-run (vm/run (load-vm kind program {}))
              parked-fuel (run-with-fuel kind 2 (load-vm kind program {}))]
          (assert-no-escaping-transients! parked-run [kind :park-run] true)
          (assert-no-escaping-transients! parked-fuel [kind :park-fuel] true)
          (is (vm/halted? parked-run))
          (is (= :parked-0 (get-in parked-run [:value :id])))
          (is (= (snapshot-keys parked-step) (snapshot-keys parked-run)))
          (is (= (snapshot-keys parked-step) (snapshot-keys parked-fuel)))
          (let [done-step (stepped (vm/reset parked-step))
                done-run (vm/run (vm/reset parked-run))
                done-fuel (run-with-fuel kind 2 (vm/reset parked-fuel))]
            (assert-no-escaping-transients! done-run [kind :resume-run] true)
            (assert-no-escaping-transients! done-fuel [kind :resume-fuel] true)
            (is (vm/halted? done-run))
            (is (= 42 (vm/value done-run)))
            (is (empty? (:parked done-run)))
            (is (= (snapshot-keys done-step) (snapshot-keys done-run)))
            (is (= (snapshot-keys done-step) (snapshot-keys done-fuel)))))))))


(deftest tail-host-fn-return-result-park-resume-test
  ;; Exercises a tail `:call` to an effectful `:host-fn` (`stream/next!`)
  ;; inside a non-tail guest closure call so parking produces a
  ;; `:resume-mode :return-result` wait entry and resumption returns directly
  ;; into the outer caller frame.
  (let [program
        (bind 's {:type :stream/make, :buffer 4}
              (bind 'c {:type :stream/cursor, :source (ref-to 's)}
                    (bind 'reader (lam ['cur]
                                       (tail (op 'stream/next! (ref-to 'cur))))
                          (bind 'got (app (ref-to 'reader) (ref-to 'c))
                                (op '+ (lit 100) (ref-to 'got))))))]
    (doseq [kind [:register :stack]]
      (testing (str "tail host-fn :return-result park/resume on " kind)
        (let [drive (fn [exec check-editable?]
                      (let [p (exec (load-vm kind program {}))
                            entry (first (:wait-set p))]
                        (assert-no-escaping-transients!
                          p [kind :tail-host-park] check-editable?)
                        (is (vm/blocked? p))
                        (is (= :return-result (:resume-mode entry)))
                        (stream/append! (get (:resources p) (:stream-id entry)) 23)
                        (let [done (exec p)]
                          (assert-no-escaping-transients!
                            done [kind :tail-host-done] check-editable?)
                          {:parked (snapshot-keys p),
                           :done (snapshot-keys done),
                           :value (vm/value done)})))
              by-step (drive stepped false)
              by-run (drive vm/run true)
              by-fuel (drive #(run-with-fuel kind 2 %) true)]
          (is (= 123 (:value by-run)))
          (is (= by-step by-run))
          (is (= by-step by-fuel)))))))


(defn- gated-stream
  "A stream handle whose first `@gate-atom` appends answer `:dao.stream/full`
   before delegating to `delegate`."
  [delegate gate-atom]
  (reify
    stream/IDaoStreamReader
    (cursor [_ anchor] (stream/cursor delegate anchor))

    (next [_ cursor] (stream/next delegate cursor))


    stream/IDaoStreamWriter

    (append!
      [_ v]
      (if (pos? @gate-atom)
        (do (swap! gate-atom dec)
            {:dao.stream/outcome :dao.stream/full})
        (stream/append! delegate v)))))


(deftest ffi-two-step-park-repark-and-resume-test
  ;; Exercises `:ffi-call` across the full FFI two-step:
  ;; 1. `call-in` full -> parks `:request-sent true` writer entry;
  ;; 2. `call-in` opens -> writer wakes and restore re-parks as `:call-id`
  ;;    response reader (VM remains blocked);
  ;; 3. `ffi/bridge-step` answers -> reader wakes, clears `:parked`, and
  ;;    delivers result to caller frame.
  (let [program
        (bind 'pad (lit 100)
              (bind 'ans {:type :dao.stream.apply/call,
                          :op :math/add,
                          :operands [(lit 17) (lit 25)]}
                    (op '+ (ref-to 'pad) (ref-to 'ans))))]
    (doseq [kind [:register :stack]]
      (testing (str "FFI two-step writer -> reader -> answer on " kind)
        (let [drive
              (fn [exec check-editable?]
                (let [gate (atom 2)
                      in-delegate (tu/new-stream 8)
                      out-stream (tu/new-stream 8)
                      vm0 (load-vm kind program
                                   {:call-in (gated-stream in-delegate gate),
                                    :call-out out-stream,
                                    :call-out-cursor (vm/mint-oldest
                                                       out-stream :test)})
                      ;; Step 1: call-in answers :full twice (initial + 1 poll)
                      ;; so VM parks with :request-sent writer in :wait-set.
                      s1 (exec vm0)
                      w1 (first (:wait-set s1))
                      _ (do (assert-no-escaping-transients!
                              s1 [kind :ffi-step1] check-editable?)
                            (is (vm/blocked? s1))
                            (is (true? (:request-sent w1)))
                            (is (= :put (:reason w1))))
                      ;; Step 2: open gate -> retry sends request and restore
                      ;; re-parks as response reader.
                      _ (reset! gate 0)
                      s2 (exec s1)
                      r2 (first (:wait-set s2))
                      _ (do (assert-no-escaping-transients!
                              s2 [kind :ffi-step2] check-editable?)
                            (is (vm/blocked? s2))
                            (is (= :next (:reason r2)))
                            (is (not (contains? r2 :request-sent))))
                      ;; Step 3: bridge answers -> resume completes with 142.
                      {:keys [handled? vm]}
                      (ffi/bridge-step (ffi/attach s2 {:math/add +}))
                      _ (is (true? handled?))
                      s3 (exec vm)]
                  (assert-no-escaping-transients!
                    s3 [kind :ffi-step3] check-editable?)
                  (is (vm/halted? s3))
                  (is (empty? (:parked s3)))
                  {:s1 (snapshot-keys s1),
                   :s2 (snapshot-keys s2),
                   :s3 (snapshot-keys s3),
                   :val (vm/value s3)}))
              by-step (drive stepped false)
              by-run (drive vm/run true)
              by-fuel (drive #(run-with-fuel kind 2 %) true)]
          (is (= 142 (:val by-run)))
          (is (= by-step by-run))
          (is (= by-step by-fuel)))))))


(deftest require-parks-through-lazy-builder-test
  ;; Exercises `(require 'missing.mod)` (:host-fn -> :module/require effect)
  ;; parking through `hot-run-effect`'s lazy `:module/require` builder (both
  ;; when link-request is full -> `:link-request` and when open ->
  ;; `:link-response`).
  (let [program
        (bind 'saved (lit 77)
              (then (op 'require (lit 'missing.mod))
                    (ref-to 'saved)))]
    (doseq [kind [:register :stack]
            full-link? [true false]]
      (testing (str "require lazy-builder park on " [kind full-link?])
        (let [resp-stream (tu/new-stream 8)
              drive
              (fn [exec check-editable?]
                (let [gate (atom (if full-link? 2 0))
                      req-stream (gated-stream (tu/new-stream 8) gate)
                      vm0 (load-vm kind program
                                   {:link-request req-stream,
                                    :link-response resp-stream})
                      parked (exec vm0)
                      entry (first (:wait-set parked))]
                  (assert-no-escaping-transients!
                    parked [kind :require-park full-link?] check-editable?)
                  (is (vm/blocked? parked))
                  (is (= (if full-link? :link-request :link-response)
                         (:reason entry)))
                  (is (= 'missing.mod (:name entry)))
                  (snapshot-keys parked)))
              by-step (drive stepped false)
              by-run (drive vm/run true)
              by-fuel (drive #(run-with-fuel kind 2 %) true)]
          (is (= by-step by-run))
          (is (= by-step by-fuel)))))))


(deftest transient-continuation-pop-through-tail-boundary-and-unit-gc-test
  ;; Regression for ClojureDart `TransientVector.-pop!` (`tv-editable-array-for`
  ;; nil-`VectorNode` cast at `33 -> 32` / `65 -> 64` tail boundaries and
  ;; unit-vector pops): drives a heap-reclamation-style non-tail cell-allocating
  ;; continuation at `:gc-threshold 1` on both `:register` and `:stack` so
  ;; `:continuation` (and `:stack`) grows past 65 frames and unwinds all the
  ;; way down through `65 -> 64`, `33 -> 32`, and `1 -> 0`. Asserts equality
  ;; against `IVM/step` (`step1`) at every single step as well as full `vm/run`
  ;; and multi-step `run-fuel`.
  (let [discard (fn [node] (app (lam [] (then node (lit nil)))))
        spin-prog
        (then (define 'spin
                (lam ['n]
                     (branch (op '= (ref-to 'n) (lit 0))
                             (lit :done)
                             (then (discard (op 'cell/new (ref-to 'n)))
                                   (app (ref-to 'spin)
                                        (op '- (ref-to 'n) (lit 1)))))))
              (app (ref-to 'spin) (lit 36)))]
    (doseq [kind [:register :stack]]
      (testing (str "heap-reclamation pop down through 65->64, 33->32, and 1->0 on " kind)
        (let [rf (fuel-runner kind)
              vm0 (load-vm kind spin-prog {:gc-threshold 1})
              res-run (vm/run vm0)
              res-fuel-7 (run-with-fuel kind 7 vm0)]
          (assert-no-escaping-transients! res-run [kind :pop-boundary-run] true)
          (is (= :done (vm/value res-run)))
          (is (<= 36 (:id-counter res-run)))
          (is (<= (count (:heap res-run)) 2))
          (loop [s-step vm0
                 s-fuel vm0
                 step-idx 0
                 seen-depths #{}]
            (if (or (vm/halted? s-step) (vm/blocked? s-step))
              (do (is (= :done (vm/value s-fuel)))
                  (is (contains? seen-depths 65))
                  (is (contains? seen-depths 64))
                  (is (contains? seen-depths 33))
                  (is (contains? seen-depths 32))
                  (is (contains? seen-depths 1))
                  (is (contains? seen-depths 0))
                  (is (= (snapshot-keys s-step) (snapshot-keys s-fuel)))
                  (is (= (snapshot-keys s-step) (snapshot-keys res-run)))
                  (is (= (snapshot-keys s-step) (snapshot-keys res-fuel-7))))
              (let [next-step (vm/step s-step)
                    next-fuel (rf s-fuel 1)
                    k-depth (count (:continuation next-fuel))]
                (assert-no-escaping-transients!
                  next-fuel [kind :pop-step step-idx] true)
                (is (= (snapshot-keys next-step) (snapshot-keys next-fuel))
                    (str "Mismatch against step1 at " [kind step-idx k-depth]))
                (recur next-step
                       next-fuel
                       (inc step-idx)
                       (conj seen-depths k-depth))))))))))
