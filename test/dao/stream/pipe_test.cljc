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
             (let [have (frequencies (:out result))]
               (every? (fn [[record n]] (<= n (get have record 0)))
                       (frequencies expected))))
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
        happy (pipe/run {:input [:a :b :seal]
                         :pipe (list '-> render-stage)
                         :fns {'app/render render-step}
                         :collect true})]
    (is (= :complete (::flow/disposition happy)))
    (is (nil? (::flow/reason happy)))
    (is (= ::flow/ok (::flow/outcome happy)))
    (is (= expected (:out happy)))
    (is (= {:commit expected} (renderer-verdict happy expected))))
  (let [expected [[:artifact [:a]] [:diagnostic {:sealed true}]]
        fault (pipe/run {:input [:a :seal :b]
                         :pipe (list '-> render-stage)
                         :fns {'app/render render-step}
                         :collect true})]
    (is (= :partial (::flow/disposition fault)))
    (is (= :producer-fault (::flow/reason fault)))
    (is (= ::flow/ok (::flow/outcome fault)))
    (is (= expected (:out fault)))
    (is (= {:verdict :rejected} (renderer-verdict fault expected)))
    (is (nil? (commit-gate fault expected))))
  (let [premature (pipe/run {:input [:a]
                             :pipe (list '-> render-stage)
                             :fns {'app/render render-step}
                             :collect true})]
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
        happy (pipe/run {:input forms :pipe compiler-pipe :fns (compiler-fns) :collect true})]
    (is (= :complete (::flow/disposition happy)))
    (is (nil? (::flow/reason happy)))
    (is (= ::flow/ok (::flow/outcome happy)))
    (is (= expected (:out happy)))
    (is (= expected (commit-gate happy expected))))
  (let [expected [[:compiled [:def 'x]] [:diagnostic {:form [:def 'x] :status :ok}]]
        fault (pipe/run {:input [[:def 'x] [:bogus]]
                         :pipe compiler-pipe :fns (compiler-fns) :collect true})]
    (is (= :partial (::flow/disposition fault)))
    (is (= :producer-fault (::flow/reason fault)))
    (is (= ::flow/ok (::flow/outcome fault)))
    (is (= expected (:out fault)))
    (is (nil? (commit-gate fault expected)))))


(defn- full-sink
  "A sink writer that refuses the first offer of each mapped value with the
   mapped result (backpressure fixtures use :dao.stream/retry? true; bare
   :full is terminal — A8d), recording every offer as [value outcome]."
  [refusals]
  (let [handle (memory-handle)
        pending (atom refusals)
        attempts (atom [])]
    {:handle handle
     :attempts attempts
     :writer (reify
               stream/IDaoStreamDescriptor
               (descriptor [_] (stream/descriptor handle))


               stream/IDaoStreamWriter

               (append!
                 [_ value]
                 (if-let [result (get @pending value)]
                   (do (swap! pending dissoc value)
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
          result (pipe/run {:input forms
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
               [[target :dao.stream/full] [target :dao.stream/ok]]
               [[(first records) :dao.stream/ok]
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
  (let [result (pipe/run {:input [1 2 3]
                          :pipe (list '-> 'app/inc)
                          :fns {'app/inc inc}
                          :collect true})]
    (is (= :complete (::flow/disposition result)))
    (is (nil? (::flow/reason result)))
    (is (= [2 3 4] (:out result)))
    (is (= ::flow/ok (::flow/outcome result)))
    (is (map? (:runtime result))))
  (let [empty (pipe/run {:input [] :pipe (list '-> 'app/inc) :fns {'app/inc inc} :collect true})]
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
        result (pipe/run {:input reader :pipe (list '-> 'app/inc) :fns {'app/inc inc} :collect true})]
    (is (= :complete (::flow/disposition result)))
    (is (= [2 3 4] (:out result)))
    (is (= ::flow/ok (::flow/outcome result)))
    ;; run never writes to or closes the caller's readable.
    (is (= 0 @closes))))


(deftest infinite-readable-is-refused
  (let [closes (atom 0)
        source (memory-handle)
        infinite (reify
                   stream/IDaoStreamDescriptor
                   (descriptor [_] (stream/descriptor source))


                   stream/IDaoStreamReader

                   (cursor [_ _] {:dao.stream/outcome :dao.stream/ok :dao.stream/cursor 0})

                   (next
                     [_ cursor]
                     {:dao.stream/outcome :dao.stream/ok
                      :dao.stream/value :tick
                      :dao.stream/cursor (inc cursor)})


                   stream/IDaoStreamClosable

                   (close! [_] (swap! closes inc) {:dao.stream/outcome :dao.stream/ok}))
        result (pipe/run {:input infinite :pipe (list '-> 'app/inc) :fns {'app/inc identity} :collect true})]
    (is (= :partial (::flow/disposition result)))
    (is (= :interrupted (::flow/reason result)))
    (is (= 0 @closes))))


(deftest sink-output-mode-and-failure-folding
  (let [sink (memory-handle)
        result (pipe/run {:input [1 2] :pipe (list '-> 'app/id) :fns {'app/id identity} :sink sink})]
    (is (= :complete (::flow/disposition result)))
    (is (nil? (::flow/reason result)))
    (is (= [1 2] (:out result)))
    (is (= [1 2] (drain sink)))
    (is (= ::flow/ok (::flow/outcome result)))
    ;; run never closes the caller's sink.
    (is (= :dao.stream/ok (:dao.stream/outcome (stream/append! sink :after)))))
  (let [refusing (reify
                   stream/IDaoStreamDescriptor
                   (descriptor [_] (stream/descriptor (memory-handle)))


                   stream/IDaoStreamWriter

                   (append! [_ _] {:dao.stream/outcome :dao.stream/full}))
        result (pipe/run {:input [1 2] :pipe (list '-> 'app/id) :fns {'app/id identity} :sink refusing})]
    (is (= :partial (::flow/disposition result)))
    (is (= :sink-fault (::flow/reason result)))
    (is (= [1 2] (:out result)))
    (is (= ::flow/ok (::flow/outcome result)))
    (is (nil? (commit-gate result [1 2])))))


(deftest three-stage-pipe-shares-anonymous-streams
  (let [result (pipe/run {:input [1 2 3]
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
