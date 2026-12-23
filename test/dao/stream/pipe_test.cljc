(ns dao.stream.pipe-test
  "Two consumer INSTANCES of the one pipe abstraction (A6/A7/A8): a
   renderer-shaped unary reducer emitting single-stream tagged records (the
   wgpu pattern, no wgpu code), and a compiler-shaped check/emit pipeline.
   The commitment gate lives here in the consumers, never in pipe."
  (:require
    [clojure.test :refer [deftest is]]
    [dao.stream :as stream]
    [dao.stream.flow :as flow]
    [dao.stream.memory-log :as log]
    [dao.stream.pipe :as pipe]))


(defn- memory-handle
  []
  (:dao.stream/handle (log/create! {:dao.stream/type :dao.stream/memory-log})))


(defn- drain
  [handle]
  (loop [cursor (:dao.stream/cursor (stream/cursor handle :dao.stream/oldest)) out []]
    (let [r (stream/next handle cursor)]
      (if (= :dao.stream/ok (:dao.stream/outcome r))
        (recur (:dao.stream/cursor r) (conj out (:dao.stream/value r)))
        out))))


(defn- commit-gate
  "A7: single-stream two-kind gate. Commit only on :complete AND the
   expected record multiset present in :out; any :partial commits nothing."
  [result expected]
  (when (and (= :complete (::flow/disposition result))
             (= (frequencies (:out result)) (frequencies expected)))
    (:out result)))


;; ---------------------------------------------------------------------------
;; Consumer instance 1: renderer-shaped (the wgpu pattern)
;; ---------------------------------------------------------------------------

(defn- render-step
  "Unary reducer (state, item) -> {state, emit}. Members accumulate; the
   :seal item emits the sealed artifact and its diagnostic as tagged records
   on the ONE output stream; a trailing item after seal throws (A8b: no end
   callback exists, so emission happens at seal)."
  [state item]
  (cond
    (= :seal item)
    (if (:sealed? state)
      (throw (ex-info "after-seal" {:code :after-seal}))
      {::flow/state (assoc state :sealed? true)
       ::flow/emit [[:artifact (:members state)] [:diagnostic {:sealed true}]]})

    (:sealed? state)
    (throw (ex-info "after-seal" {:code :after-seal}))

    :else
    {::flow/state (update state :members conj item)}))


(def ^:private render-stage
  {:fn 'app/render :reducer true :init {:members [] :sealed? false} :result :control})


(defn- renderer-verdict
  "The consumer's domain verdicts: commit on the gate; :premature-end is
   derived from :complete with no sealed artifact, never from a flow fault
   (A7/A8c); any :partial rejects."
  [result expected]
  (if-let [committed (commit-gate result expected)]
    {:commit committed}
    (if (= :complete (::flow/disposition result))
      {:verdict :premature-end}
      {:verdict :rejected})))


(deftest renderer-shaped-consumer-gate
  (let [expected [[:artifact [:a :b]] [:diagnostic {:sealed true}]]
        happy (pipe/evaluate {:input [:a :b :seal]
                              :pipe (list '-> render-stage)
                              :fns {'app/render render-step}
                              :collect true})]
    (is (= :complete (::flow/disposition happy)))
    (is (nil? (::flow/reason happy)))
    (is (= ::flow/ok (::flow/outcome happy)))
    (is (= expected (:out happy)))
    (is (nil? (commit-gate (update happy :out conj (first expected)) expected)))
    (is (= {:commit expected} (renderer-verdict happy expected))))
  (doseq [input [[:a :seal :b] [:a :seal :seal]]
          :let [expected [[:artifact [:a]] [:diagnostic {:sealed true}]]
                fault (pipe/evaluate {:input input
                                      :pipe (list '-> render-stage)
                                      :fns {'app/render render-step}
                                      :collect true})]]
    (is (= :partial (::flow/disposition fault)))
    (is (= :producer-fault (::flow/reason fault)))
    (is (= ::flow/ok (::flow/outcome fault)))
    (is (= expected (:out fault)))
    (is (= {:verdict :rejected} (renderer-verdict fault expected)))
    (is (nil? (commit-gate fault expected))))
  (doseq [input [[:a] []]
          :let [premature (pipe/evaluate {:input input
                                          :pipe (list '-> render-stage)
                                          :fns {'app/render render-step}
                                          :collect true})]]
    (is (= :complete (::flow/disposition premature)))
    (is (= [] (:out premature)))
    (is (= {:verdict :premature-end}
           (renderer-verdict premature [[:artifact [:a]] [:diagnostic {:sealed true}]])))))


;; ---------------------------------------------------------------------------
;; Consumer instance 2: compiler-shaped (forms -> check -> emit)
;; ---------------------------------------------------------------------------

(defn- check-form
  [form]
  (if (and (vector? form) (= :def (first form)))
    form
    (throw (ex-info "bad form" {:code :bad-form}))))


(defn- emit-form
  [form]
  {::flow/emit [[:compiled form] [:diagnostic {:form form :status :ok}]]})


(def ^:private compiler-pipe
  (list '-> 'app/check {:fn 'app/emit :result :control}))


(defn- compiler-fns
  []
  {'app/check check-form 'app/emit emit-form})


(deftest compiler-shaped-check-and-emit
  (let [forms [[:def 'x] [:def 'y]]
        expected [[:compiled [:def 'x]] [:diagnostic {:form [:def 'x] :status :ok}]
                  [:compiled [:def 'y]] [:diagnostic {:form [:def 'y] :status :ok}]]
        happy (pipe/evaluate {:input forms :pipe compiler-pipe :fns (compiler-fns) :collect true})]
    (is (= :complete (::flow/disposition happy)))
    (is (nil? (::flow/reason happy)))
    (is (= ::flow/ok (::flow/outcome happy)))
    (is (= expected (:out happy)))
    (is (= expected (commit-gate happy expected))))
  (let [expected [[:compiled [:def 'x]] [:diagnostic {:form [:def 'x] :status :ok}]]
        fault (pipe/evaluate {:input [[:def 'x] [:bogus]]
                              :pipe compiler-pipe :fns (compiler-fns) :collect true})]
    (is (= :partial (::flow/disposition fault)))
    (is (= :producer-fault (::flow/reason fault)))
    (is (= ::flow/ok (::flow/outcome fault)))
    (is (= expected (:out fault)))
    (is (nil? (commit-gate fault expected)))))


(defn- full-sink
  "A sink writer that refuses the first two offers of each mapped value with the
   mapped result (backpressure fixtures use :dao.stream/retry? true; bare
   :full is terminal — A8d), recording every offer as [value outcome]."
  [refusals]
  (let [handle (memory-handle)
        remaining (atom (zipmap (keys refusals) (repeat 2)))
        attempts (atom [])]
    {:handle handle
     :attempts attempts
     :writer (reify
               stream/IDaoStreamDescriptor
               (descriptor [_] (stream/descriptor handle))


               stream/IDaoStreamWriter

               (append!
                 [_ value]
                 (if (pos? (get @remaining value 0))
                   (let [result (get refusals value)]
                     (swap! remaining update value dec)
                     (swap! attempts conj [value (:dao.stream/outcome result)])
                     result)
                   (do (swap! attempts conj [value :dao.stream/ok])
                       (stream/append! handle value))))


               stream/IDaoStreamClosable

               (close! [_] (stream/close! handle)))}))


(deftest compiler-backpressure-retry-latches-prefix
  (doseq [scenario [:single :prefix]]
    (let [calls (atom 0)
          emit-one (fn [form] (swap! calls inc) {::flow/emit [[:compiled form]]})
          forms (if (= :single scenario) [[:def 'x]] [[:def 'x] [:def 'y]])
          records (mapv (fn [form] [:compiled form]) forms)
          target (last records)
          sink (full-sink {target {:dao.stream/outcome :dao.stream/full
                                   :dao.stream/retry? true}})
          result (pipe/evaluate {:input forms
                                 :pipe (list '-> {:fn 'app/emit :result :control})
                                 :fns {'app/emit emit-one}
                                 :sink (:writer sink)})]
      (is (= :complete (::flow/disposition result)))
      (is (nil? (::flow/reason result)))
      (is (= ::flow/ok (::flow/outcome result)))
      (is (= records (:out result)))
      ;; Reducer invocation count via the host binding: delivery retry never
      ;; re-invokes the stage.
      (is (= (count forms) @calls))
      ;; Exactly the collected records, each accepted once.
      (is (= records (drain (:handle sink))))
      (is (= (if (= :single scenario)
               [[target :dao.stream/full] [target :dao.stream/full] [target :dao.stream/ok]]
               [[(first records) :dao.stream/ok]
                [target :dao.stream/full]
                [target :dao.stream/full]
                [target :dao.stream/ok]])
             @(:attempts sink)))
      ;; Identical pending emit: the retried offer is the same record.
      (is (= (first (last @(:attempts sink))) (first (second (reverse @(:attempts sink))))))
      ;; One accepted item for the refused record; the accepted prefix is
      ;; never re-offered (stable cursor).
      (is (= 1 (count (filter #(and (= target (first %)) (= :dao.stream/ok (second %)))
                              @(:attempts sink)))))
      (when (= :prefix scenario)
        (is (= 1 (count (filter #(= (first records) (first %)) @(:attempts sink)))))))))


;; ---------------------------------------------------------------------------
;; Input forms, output modes, topology, teardown
;; ---------------------------------------------------------------------------

(deftest collection-input-shorthand
  (let [result (pipe/evaluate {:input [1 2 3]
                               :pipe (list '-> 'app/inc)
                               :fns {'app/inc inc}
                               :collect true})]
    (is (= :complete (::flow/disposition result)))
    (is (nil? (::flow/reason result)))
    (is (= [2 3 4] (:out result)))
    (is (= ::flow/ok (::flow/outcome result)))
    (is (map? (:runtime result))))
  (let [empty (pipe/evaluate {:input [] :pipe (list '-> 'app/inc) :fns {'app/inc inc} :collect true})]
    (is (= :complete (::flow/disposition empty)))
    (is (= [] (:out empty)))
    (is (= ::flow/ok (::flow/outcome empty)))))


(deftest owned-finite-readable-input
  (let [source (memory-handle)
        closes (atom 0)
        _ (doseq [v [1 2 3]] (stream/append! source v))
        _ (stream/close! source)
        reader (reify
                 stream/IDaoStreamDescriptor
                 (descriptor [_] (stream/descriptor source))


                 stream/IDaoStreamReader

                 (cursor [_ anchor] (stream/cursor source anchor))

                 (next [_ cursor] (stream/next source cursor))


                 stream/IDaoStreamClosable

                 (close! [_] (swap! closes inc) (stream/close! source)))
        result (pipe/evaluate {:input reader :pipe (list '-> 'app/inc) :fns {'app/inc inc} :collect true})]
    (is (= :complete (::flow/disposition result)))
    (is (= [2 3 4] (:out result)))
    (is (= ::flow/ok (::flow/outcome result)))
    ;; run never writes to or closes the caller's readable.
    (is (= 0 @closes))))


(defn- assert-refused
  [input]
  (let [calls (atom 0)
        sink (full-sink {})
        result (pipe/evaluate {:input input :pipe (list '-> (fn [v] (swap! calls inc) v))
                               :sink (:writer sink)})
        rt (:runtime result)]
    (is (= :partial (::flow/disposition result)))
    (is (= :interrupted (::flow/reason result)))
    (is (= ::flow/ok (::flow/outcome result)))
    (is (= [] (:out result)))
    (is (zero? @calls))
    (is (empty? @(:attempts sink)))
    (doseq [handle [(:lifecycle rt) (get-in rt [:streams :dao.stream.pipe/in :settlement-stream])]]
      (is (= :dao.stream/closed (:dao.stream/outcome (stream/append! handle :probe)))))))


(deftest refused-input-never-publishes-a-prefix
  (let [source (memory-handle)
        closes (atom 0)
        fail (fn [] (throw (ex-info "reader failed" {})))]
    (stream/append! source :prefix)
    (assert-refused source)
    (is (= :dao.stream/ok (:dao.stream/outcome (stream/append! source :still-open))))
    (doseq [mode [:infinite :bad-cursor :throw-cursor :throw-next :missing-value :missing-cursor]]
      (assert-refused
        (reify
          stream/IDaoStreamDescriptor
          (descriptor [_] (stream/descriptor source))


          stream/IDaoStreamReader

          (cursor
            [_ _]
            (case mode
              :bad-cursor {:dao.stream/outcome :dao.stream/transport-error}
              :throw-cursor (fail)
              {:dao.stream/outcome :dao.stream/ok :dao.stream/cursor 0}))

          (next
            [_ cursor]
            (if (or (= :infinite mode) (= 0 cursor))
              (case mode
                :throw-next (fail)
                :missing-value {:dao.stream/outcome :dao.stream/ok :dao.stream/cursor 1}
                :missing-cursor {:dao.stream/outcome :dao.stream/ok :dao.stream/value :tick}
                {:dao.stream/outcome :dao.stream/ok :dao.stream/value :tick
                 :dao.stream/cursor (inc cursor)})
              {:dao.stream/outcome :dao.stream/end}))


          stream/IDaoStreamClosable

          (close! [_] (swap! closes inc) {:dao.stream/outcome :dao.stream/ok}))))
    (is (zero? @closes))
    (assert-refused (cons :prefix (lazy-seq (fail))))))


(deftest finite-readable-at-bound
  (let [source (memory-handle)]
    (doseq [v (range 1024)] (stream/append! source v))
    (stream/close! source)
    (let [result (pipe/evaluate {:input source :pipe (list '-> identity) :collect true})]
      (is (= :complete (::flow/disposition result)))
      (is (= (range 1024) (:out result))))))


(deftest sink-output-mode-and-failure-folding
  (let [sink (memory-handle)
        result (pipe/evaluate {:input [1 2] :pipe (list '-> 'app/id) :fns {'app/id identity} :sink sink})]
    (is (= :complete (::flow/disposition result)))
    (is (nil? (::flow/reason result)))
    (is (= [1 2] (:out result)))
    (is (= [1 2] (drain sink)))
    (is (= ::flow/ok (::flow/outcome result)))
    ;; run never closes the caller's sink.
    (is (= :dao.stream/ok (:dao.stream/outcome (stream/append! sink :after)))))
  (doseq [mode [:bare :exhaust :throw]]
    (let [accepted (memory-handle)
          attempts (atom [])
          refusing (reify
                     stream/IDaoStreamDescriptor
                     (descriptor [_] (stream/descriptor accepted))


                     stream/IDaoStreamWriter

                     (append!
                       [_ v]
                       (swap! attempts conj v)
                       (if (= 1 v)
                         (stream/append! accepted v)
                         (case mode
                           :bare {:dao.stream/outcome :dao.stream/full}
                           :exhaust {:dao.stream/outcome :dao.stream/full :dao.stream/retry? true}
                           :throw (throw (ex-info "sink failed" {}))))))
          result (pipe/evaluate {:input [1 2 3] :pipe (list '-> identity) :sink refusing})]
      (is (= :partial (::flow/disposition result)))
      (is (= :sink-fault (::flow/reason result)))
      (is (= [1 2 3] (:out result)))
      (is (= [1] (drain accepted)))
      (is (= (cons 1 (repeat (if (= :exhaust mode) 65 1) 2)) @attempts))
      (is (= ::flow/ok (::flow/outcome result)))
      (is (nil? (commit-gate result [1 2 3]))))))


(deftest three-stage-pipe-shares-anonymous-streams
  (let [result (pipe/evaluate {:input [1 2 3]
                               :pipe (list '-> 'app/inc 'app/double 'app/str)
                               :fns {'app/inc inc 'app/double #(* % 2) 'app/str str}
                               :collect true})
        streams (:streams (:runtime result))]
    (is (= :complete (::flow/disposition result)))
    (is (= ["4" "6" "8"] (:out result)))
    (is (= ::flow/ok (::flow/outcome result)))
    (is (= :complete (get-in streams [:dao.stream.flow/anon-0 :disposition ::flow/disposition])))
    (is (= :complete (get-in streams [:dao.stream.flow/anon-1 :disposition ::flow/disposition])))
    (is (= :complete (get-in streams [:dao.stream.pipe/in :disposition ::flow/disposition])))
    (is (= :complete (get-in streams [:dao.stream.pipe/out :disposition ::flow/disposition])))))


(deftest plain-stage-mapping-and-filtering
  (let [seen (atom [])
        record (fn [v] (swap! seen conj v) (inc v))
        result (pipe/evaluate {:input [1 :seal 2 :complete 3] :pipe (list '-> record) :collect true})]
    (is (= :complete (::flow/disposition result)))
    (is (= [1 2 3] @seen))
    (is (= [2 3 4] (:out result))))
  (is (= [false 2] (:out (pipe/evaluate {:input [false nil 1 2]
                                         :pipe (list '-> #(when (not= 1 %) %))
                                         :collect true}))))
  (is (= :producer-fault (::flow/reason (pipe/evaluate {:input [:oops] :pipe (list '-> check-form)
                                                        :collect true})))))


(deftest mixed-reducer-and-plain-stages
  (let [result (pipe/evaluate {:input [:a :seal] :pipe (list '-> render-stage first)
                               :fns {'app/render render-step} :collect true})]
    (is (= :complete (::flow/disposition result)))
    (is (= [:artifact :diagnostic] (:out result)))))


(deftest bounded-pump-and-close
  (doseq [[n outcome] [[1200 ::flow/ok] [2200 ::flow/pending]]]
    (let [stage {:fn 'app/count :reducer true :init 0 :max-events-per-tick 1}
          result (pipe/evaluate {:input (vec (range n)) :pipe (list '-> stage)
                                 :fns {'app/count (fn [state _] (inc state))} :collect true})]
      (is (= :partial (::flow/disposition result)))
      (is (= :interrupted (::flow/reason result)))
      (is (= outcome (::flow/outcome result)))
      (when (= outcome ::flow/pending)
        (is (= (+ 1024 (* 16 64)) (:state (first (vals (:interpreters (:runtime result)))))))))))


(defn- rejection-code
  [opts]
  (try (pipe/evaluate opts) nil
       (catch #?(:cljd Object :clj Exception :default :default) e (:code (ex-data e)))))


(deftest invalid-pipe-options
  (let [opts {:input [] :pipe (list '-> inc) :collect true}]
    (doseq [pipeline [(list '->) (list '-> :bad) (with-meta (list '-> inc) {:bad true})
                      (list '-> (assoc render-stage :init (with-meta {} {:bad true})))]]
      (is (= ::pipe/invalid-pipe (rejection-code (assoc opts :pipe pipeline)))))
    (is (= ::pipe/invalid-output-mode (rejection-code (dissoc opts :collect))))
    (is (= ::pipe/invalid-output-mode (rejection-code (assoc opts :sink (memory-handle)))))
    (is (= ::pipe/invalid-input (rejection-code (assoc opts :input 1))))
    (is (= ::pipe/boot-failed (rejection-code (assoc opts :pipe (list '-> 'app/missing)))))))


;; Dart has no with-redefs to observe the internal handles on failed boot.
#?(:cljd nil
   :default
   (deftest failed-boot-closes-host-logs
     (let [boot flow/boot!
           logs (atom [])]
       (with-redefs [flow/boot! (fn [ir opts]
                                  (reset! logs [(:lifecycle opts)
                                                (get-in opts [:boundary-writers :dao.stream.pipe/in
                                                              :settlement-stream])])
                                  (boot ir opts))]
         (is (= ::pipe/boot-failed
                (rejection-code {:input [] :pipe (list '-> 'app/missing) :collect true}))))
       (is (= 2 (count @logs)))
       (doseq [handle @logs]
         (is (= :dao.stream/closed (:dao.stream/outcome (stream/append! handle :probe))))))))


(deftest pipe-data-and-unary-stages
  (is (= [4 6 8] (commit-gate (pipe/pipe [1 2 3] inc #(* 2 %) :results) [4 6 8])))
  (is (= [6] (:out (pipe/pipe [1 :seal 2 :complete 3]
                              #(when (even? %) %)
                              (partial * 3)))))
  (let [source (memory-handle)]
    (stream/append! source 7)
    (stream/close! source)
    (is (= [8] (:out (pipe/pipe source inc))))))


(deftest pipe-stream-references
  (is (= [] (commit-gate (pipe/pipe :numbers inc :results) [])))
  (is (= [4] (:out (pipe/pipe [1] inc :middle #(* 2 %) :results))))
  (let [sink (memory-handle)
        names {:numbers [1 2] :results sink}
        result (pipe/pipe :numbers inc :results :options {:streams names})]
    (is (= :complete (::flow/disposition result)))
    (is (= [2 3] (drain sink)))
    (pipe/pipe [4] inc sink)
    (is (= [2 3 5] (drain sink)))
    (stream/close! sink)))


(deftest pipe-mixed-reducer
  (is (= [[:artifact [:a]] [:diagnostic {:sealed true}]]
         (:out (pipe/pipe [:a :seal] render-stage identity
                          :options {:fns {'app/render render-step}}))))
  (is (= [4 6]
         (:out (pipe/pipe [1 2] inc
                          {:reducer true :result :control
                           :fn (fn [state item]
                                 {::flow/state state ::flow/emit [(* 2 item)]})}
                          :out)))))


#?(:cljd nil
   :clj
   (do
     (defn- captured-stage
       [x]
       (inc x))

     (deftest pipe-call-resolves-values
       (let [original captured-stage]
         (with-redefs [captured-stage dec
                       pipe/evaluate identity]
           (let [opts (pipe/pipe [1] captured-stage #(throw (ex-info "called" {})))
                 stages (:pipe opts)]
             (is (= [1] (:input opts)))
             (is (list? stages))
             (is (= '-> (first stages)))
             (is (nil? (meta stages)))
             (is (not (identical? original (second stages))))
             (is (identical? dec (second stages)))
             (is (fn? (last stages)))))))))


(deftest pipe-readable-boundaries
  (let [source (memory-handle)
        sink (memory-handle)
        opts {:streams {:numbers source :results sink}}
        refused (pipe/pipe source inc)]
    (is (= :partial (::flow/disposition refused)))
    (is (= :interrupted (::flow/reason refused)))
    (is (= [] (:out refused)))
    (stream/append! source 7)
    (stream/close! source)
    (is (= :complete (::flow/disposition (pipe/pipe :numbers inc :results :options opts))))
    (is (= [8] (drain sink)))
    (is (= [8] (:out (pipe/pipe :numbers inc :results
                                :options {:streams {:numbers source}}))))
    (stream/close! sink)))


(deftest pipe-options-and-data
  (is (= #{:streams :fns} (set (:out (pipe/pipe {:streams :a :fns :b} key)))))
  (is (= [] (commit-gate (pipe/pipe :in :out :options {:streams {:in nil}}) [])))
  (doseq [[opts code] [[{:stream {}} ::pipe/invalid-options]
                       [{:fns nil} ::pipe/invalid-options]
                       [{:streams {:mid []}} ::pipe/interior-stream]]]
    (is (= code (try (pipe/pipe [1] inc :mid inc :options opts) nil
                     (catch #?(:cljd Object :clj Exception :default :default) e
                       (:code (ex-data e))))))))


(deftest pipe-copy-preserves-records
  (let [identity 42
        items [:a :seal nil :complete :b]
        sink (memory-handle)]
    (is (= items (:out (pipe/pipe items))))
    (is (= items (:out (pipe/pipe items :out))))
    (is (= items (:out (pipe/pipe items :a :b :out))))
    (is (= :complete (::flow/disposition (pipe/pipe items sink))))
    (is (= items (drain sink)))
    (stream/close! sink))
  (is (= [[:artifact [:a]] [:diagnostic {:sealed true}]]
         (:out (pipe/pipe [:a :seal] :raw render-stage :out
                          :options {:fns {'app/render render-step}})))))


(deftest pipe-runtime-arguments
  (let [k 3
        order (atom [])
        mark (fn [tag value] (swap! order conj tag) value)
        sink (memory-handle)]
    (pipe/pipe (mark :input [1 2]) (mark :stage #(* k %)) (mark :sink sink)
               :options (mark :options {}))
    (is (= [:input :stage :sink :options] @order))
    (is (= [3 6] (drain sink)))
    (stream/close! sink))
  #?(:cljd (is (= [4 6] (:out (pipe/pipe [1 2] inc #(* 2 %) :out))))
     :default
     (let [opts (with-redefs [pipe/evaluate identity]
                  (pipe/pipe [1 2] inc #(* 2 %)))]
       (is (nil? (meta (:pipe opts))))
       (is (every? fn? (rest (:pipe opts))))
       (is (= [4 6] (:out (pipe/evaluate opts)))))))


#?(:cljd nil
   :clj
   (do
     (declare forward-stage)
     (def ^:dynamic *scale* 1)
     (defn- scaled
       [xs]
       (pipe/pipe xs forward-stage (partial * *scale*)))
     (defn- forward-stage
       [x]
       (inc x))

     (defn- fresh-writer
       []
       (pipe/pipe [1] inc (memory-handle)))

     (deftest pipe-runtime-factories
       (is (= [20 30] (binding [*scale* 10] (:out (scaled [1 2])))))
       (with-redefs [pipe/evaluate identity]
         (let [a (:sink (fresh-writer))
               b (:sink (fresh-writer))]
           (is (stream/writer? a))
           (is (stream/writer? b))
           (is (not (identical? a b)))
           (stream/close! a)
           (stream/close! b))))))


(deftest stateful-escape-hatch
  (let [step (fn [total item]
               (case item
                 :seal {::flow/state 0 ::flow/emit [total]}
                 :complete {::flow/state total ::flow/emit [total :done]}
                 {::flow/state (+ total item) ::flow/emit []}))
        position (pipe/stateful step 10)
        items [1 2 :seal 4 :complete]]
    (doseq [result [(pipe/pipe items (pipe/stateful step 10))
                    (pipe/pipe items position)
                    (pipe/evaluate {:input items :pipe (list '-> position) :collect true})]]
      (is (= :complete (::flow/disposition result)))
      (is (= [13 4 :done] (:out result))))
    (doseq [init [inc (with-meta {} {:bad true})]]
      (is (= ::pipe/invalid-pipe
             (rejection-code {:input [] :pipe (list '-> (pipe/stateful step init))
                              :collect true}))))))


(deftest mixed-plain-and-stateful
  (let [running (fn [s x] {::flow/state (+ s x) ::flow/emit [(+ s x)]})
        sum (pipe/stateful running 0)
        opts {:streams {:in [1 :seal 2 :complete 3]} :fns {'app/dec dec}}
        sink (memory-handle)
        named (assoc-in opts [:streams :out] sink)]
    (doseq [bindings [opts named]
            result [(pipe/pipe :in inc :mid sum #(* 2 %) 'app/dec :out :options bindings)
                    (pipe/evaluate (assoc bindings :input :in :collect true
                                          :pipe (list '-> inc :mid sum #(* 2 %) 'app/dec :out)))]]
      (is (= :complete (::flow/disposition result)))
      (is (= [3 9 17] (:out result))))
    (is (= [3 9 17 3 9 17] (drain sink)))
    (is (= [2 5] (:out (pipe/evaluate {:input [1 2] :collect true
                                       :pipe (list '-> inc :mid sum :out)}))))
    (is (= [] (:out (pipe/evaluate {:input :missing :collect true
                                    :pipe (list '-> sum :out)}))))
    (stream/close! sink)
    (is (= [12 15] (:out (pipe/pipe [1 2] sum (pipe/stateful running 11)))))))


(deftest stateful-refuses-non-fn
  (doseq [v [nil :keyword {} 'app/reducer]]
    (is (= ::pipe/invalid-reducer
           (try (pipe/stateful v 0) nil
                (catch #?(:cljd Object :clj Exception :default :default) e
                  (:code (ex-data e))))))))
