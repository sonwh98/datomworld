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
    [dao.stream.pipe :as pipe])
  #?(:cljs (:require-macros [dao.stream.pipe])))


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
             (= (frequencies (:results result)) (frequencies expected)))
    (:results result)))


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
  {:fn render-step :reducer true :init {:members [] :sealed? false} :result :control})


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
        happy (pipe/evaluate (pipe/pipe [:a :b :seal] render-stage :results))]
    (is (= :complete (::flow/disposition happy)))
    (is (nil? (::flow/reason happy)))
    (is (= expected (:results happy)))
    (is (nil? (commit-gate (update happy :results conj (first expected)) expected)))
    (is (= {:commit expected} (renderer-verdict happy expected))))
  (doseq [input [[:a :seal :b] [:a :seal :seal]]
          :let [expected [[:artifact [:a]] [:diagnostic {:sealed true}]]
                fault (pipe/evaluate (pipe/pipe input render-stage :results))]]
    (is (= :partial (::flow/disposition fault)))
    (is (= :producer-fault (::flow/reason fault)))
    (is (= [] (:results fault)))
    (is (= {:verdict :rejected} (renderer-verdict fault expected)))
    (is (nil? (commit-gate fault expected))))
  (doseq [input [[:a] []]
          :let [premature (pipe/evaluate (pipe/pipe input render-stage :results))]]
    (is (= :complete (::flow/disposition premature)))
    (is (= [] (:results premature)))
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
  (pipe/pipe :forms check-form {:fn emit-form :result :control} :results))


(deftest compiler-shaped-check-and-emit
  (let [forms [[:def 'x] [:def 'y]]
        expected [[:compiled [:def 'x]] [:diagnostic {:form [:def 'x] :status :ok}]
                  [:compiled [:def 'y]] [:diagnostic {:form [:def 'y] :status :ok}]]
        happy (pipe/evaluate {:streams {:forms forms}} compiler-pipe)]
    (is (= :complete (::flow/disposition happy)))
    (is (nil? (::flow/reason happy)))
    (is (= expected (:results happy)))
    (is (= expected (commit-gate happy expected))))
  (let [expected [[:compiled [:def 'x]] [:diagnostic {:form [:def 'x] :status :ok}]]
        fault (pipe/evaluate {:streams {:forms [[:def 'x] [:bogus]]}} compiler-pipe)]
    (is (= :partial (::flow/disposition fault)))
    (is (= :producer-fault (::flow/reason fault)))
    (is (= [] (:results fault)))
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


               stream/IDaoStreamReader

               (cursor [_ anchor] (stream/cursor handle anchor))

               (next [_ cursor] (stream/next handle cursor))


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
          result (pipe/evaluate {:streams {:results (:writer sink)}}
                                (pipe/pipe forms {:fn emit-one :result :control} :results))]
      (is (= :complete (::flow/disposition result)))
      (is (nil? (::flow/reason result)))
      (is (= records (:results result)))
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


(deftest bare-full-is-terminal
  (let [calls (atom 0)
        stage (fn [v] (swap! calls inc) v)
        output (full-sink {1 {:dao.stream/outcome :dao.stream/full}})
        result (pipe/evaluate {:streams {:results (:writer output)}}
                              (pipe/pipe [1] stage :results))]
    (is (= 1 @calls))
    (is (= [[1 :dao.stream/full]] @(:attempts output)))
    (is (= [] (drain (:handle output))))
    (is (= {::flow/disposition :partial ::flow/reason :producer-fault :results []} result))))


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
        result (pipe/evaluate (pipe/pipe reader inc :results))]
    (is (= :complete (::flow/disposition result)))
    (is (= [2 3 4] (:results result)))
    ;; run never writes to or closes the caller's readable.
    (is (= 0 @closes))))


(defn- assert-refused
  [input]
  (let [calls (atom 0)
        result (pipe/evaluate (pipe/pipe input (fn [v] (swap! calls inc) v) :results))]
    (is (= :partial (::flow/disposition result)))
    (is (= :interrupted (::flow/reason result)))
    (is (= [] (:results result)))
    (is (zero? @calls))))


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
    (let [result (pipe/evaluate (pipe/pipe source identity :results))]
      (is (= :complete (::flow/disposition result)))
      (is (= (range 1024) (:results result))))))


(deftest gap-fault
  (let [reader (reify stream/IDaoStreamReader
                 (cursor [_ _] {:dao.stream/outcome :dao.stream/ok :dao.stream/cursor 0})

                 (next
                   [_ _]
                   {:dao.stream/outcome :dao.stream/gap
                    :dao.stream/cursor 1 :dao.stream/oldest 1}))]
    (is (= {:source [] :results [] ::flow/disposition :partial ::flow/reason :producer-fault}
           (pipe/evaluate {:streams {:source reader}} (pipe/pipe :source inc :results))))))


(deftest named-and-anonymous-streams
  (let [expression (pipe/pipe :numbers inc :middle (partial * 2) str :results)
        output (memory-handle)
        result (pipe/evaluate {:streams {:numbers (range 1 4)
                                         :middle {:dao.stream/type log/transport-type}
                                         :results output}}
                              expression)]
    (is (= {:numbers [1 2 3] :middle [2 3 4] :results ["4" "6" "8"]
            ::flow/disposition :complete} result))
    (is (= (:results result) (drain output)))
    (is (= :dao.stream/ok (:dao.stream/outcome (stream/append! output :still-open))))
    (is (= {:numbers [] :middle [] :results [] ::flow/disposition :complete}
           (pipe/evaluate {} expression))))
  (let [boot flow/boot!
        topology (atom nil)]
    (with-redefs [flow/boot! (fn [ir opts] (reset! topology ir) (boot ir opts))]
      (is (= ["4" "6" "8"]
             (:results (pipe/evaluate (pipe/pipe [1 2 3] inc #(* 2 %) str :results))))))
    (is (= 4 (count (:streams @topology))))
    (let [stages (map (:interpreters @topology) (:interpreter-order @topology))]
      (is (= 3 (count stages)))
      (doseq [[left right] (partition 2 1 stages)]
        (is (= (get-in left [:out 0 :stream]) (get-in right [:in 0 :stream]))))))
  (is (= [2 3] (:results (pipe/evaluate {:streams {:results {:dao.stream/type log/transport-type
                                                             ::flow/boundary :egress}}}
                                        (pipe/pipe [1 2] inc :results))))))


(deftest data-and-empty-pipes
  (is (= {::flow/disposition :complete} (pipe/evaluate (pipe/pipe))))
  (is (= [] (:results (pipe/evaluate (pipe/pipe [] inc :results)))))
  (is (= {:results [] ::flow/disposition :partial ::flow/reason :producer-fault}
         (pipe/evaluate {:streams {:results [0]}} (pipe/pipe [1] inc :results))))
  (is (= {:source [1 2] :results [1 2] ::flow/disposition :complete}
         (pipe/evaluate {:streams {:source [1 2]}} (pipe/pipe :source :results))))
  (is (= [[:a 1]] (:results (pipe/evaluate (pipe/pipe {:a 1} :results)))))
  (is (= [2 3 4] (:results (pipe/evaluate (pipe/pipe (range 1 4) inc :results)))))
  (is (= [false 2] (:results (pipe/evaluate (pipe/pipe [false nil 1 2]
                                                       #(when (not= 1 %) %) :results))))))


(deftest plain-and-reducer-stages
  (let [seen (atom [])
        record (fn [v] (swap! seen conj v) (inc v))
        expression (pipe/pipe [1 :seal 2 :complete 3] record :results)]
    (is (empty? @seen))
    (is (= [2 3 4] (:results (pipe/evaluate expression))))
    (is (= [1 2 3] @seen)))
  (let [stage {:fn (fn [n item] {::flow/state (inc n) ::flow/emit [[n item]]})
               :init 0 :reducer true :result :control}]
    (is (= [[0 2] [1 3]]
           (:results (pipe/evaluate (pipe/pipe [1 2] inc stage :results)))))
    (is (= [[0 :complete] [1 :seal]]
           (:results (pipe/evaluate (pipe/pipe [:complete :seal] stage :results))))))
  (is (= [:artifact :diagnostic]
         (:results (pipe/evaluate (pipe/pipe [:a :seal] render-stage first :results)))))
  (is (= :producer-fault (::flow/reason (pipe/evaluate (pipe/pipe [:oops] check-form :results))))))


(deftest bounded-pump-and-close
  (doseq [n [1200 2200]]
    (let [calls (atom 0)
          stage {:fn (fn [state _] (swap! calls inc) (inc state))
                 :reducer true :init 0 :max-events-per-tick 1}
          result (pipe/evaluate (pipe/pipe (range n) stage :results))]
      (is (= :partial (::flow/disposition result)))
      (is (= :interrupted (::flow/reason result)))
      (is (= (min n (+ 1024 (* 16 64))) @calls)))))


(defn- rejection-code
  [opts expr]
  (try (pipe/evaluate opts expr) nil
       (catch #?(:cljd Object :clj Exception :default :default) e (:code (ex-data e)))))


(deftest invalid-pipe-options
  (is (= ::pipe/invalid-pipe (rejection-code {:input [] :collect true} (pipe/pipe [] inc))))
  (is (= ::pipe/invalid-pipe (rejection-code {} (pipe/pipe [] 42 :results))))
  (is (= ::pipe/invalid-pipe (rejection-code {} (pipe/pipe :in inc :in)))))


(deftest failed-boot-closes-host-logs
  (let [boot flow/boot!
        logs (atom [])]
    (with-redefs [flow/boot! (fn [ir opts]
                               (reset! logs [(:lifecycle opts)
                                             (:settlement-stream (first (vals (:boundary-writers opts))))])
                               (boot ir opts))]
      (is (= ::pipe/boot-failed
             (rejection-code {} (pipe/pipe [] {:fn 'app/missing} :results)))))
    (is (= 2 (count @logs)))
    (doseq [handle @logs]
      (is (= :dao.stream/closed (:dao.stream/outcome (stream/append! handle :probe)))))))


#?(:cljd nil
   :clj
   (do
     (defn- captured-stage
       [x]
       (inc x))

     (deftest pipe-expansion-captures-values
       (let [original captured-stage]
         (with-redefs [captured-stage dec]
           (let [expr (pipe/pipe [1] captured-stage #(throw (ex-info "called" {})))]
             (is (identical? original (nth expr 2)))
             (is (fn? (last expr)))))))))
