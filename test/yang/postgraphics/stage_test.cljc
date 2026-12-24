(ns yang.postgraphics.stage-test
  (:require [clojure.test :refer [deftest is]]
            [dao.stream :as stream]
            [dao.stream.flow :as engine]
            [dao.stream.flow :as flow]
            [dao.stream.memory-log :as log]
            [yang.postgraphics.wgpu :as gpu]))


(def pins {:source :root/menu :profile :profile/menu :interpreter :hash/compiler :capabilities :hash/device})
(def member {:generation 7 :id :mesh :kind :asset :dependencies [] :value [1 2 3]})
(def seal {:kind :seal :generation 7 :count 1})
(def complete {:kind :complete :generation 7 :members [member]})


(defn- run-pipe
  [input]
  (gpu/evaluate {:streams {:numbers input}}
                (flow/pipe :numbers (gpu/stage 7 pins) :results)))


(defn- reduce-items
  [items]
  (reduce (fn [result item] (gpu/transform (::engine/state result) item))
          {::engine/state (:init (gpu/stage 7 pins))} items))


(defn- consume
  "Commit only the expected multiset after complete settlement."
  ([result] (consume result (::engine/emit (reduce-items [complete]))))
  ([{out :results ::engine/keys [disposition]} expected]
   (cond
     (not= :complete disposition) {:verdict :partial :commits []}
     (not-any? #(= :artifact (first %)) out) {:verdict :premature-end :commits []}
     (= (frequencies expected) (frequencies out)) {:verdict :complete :commits out}
     :else {:verdict :invalid-output :commits []})))


(deftest lossless-output
  (doseq [items [[complete] [member seal]]]
    (let [baseline (run-pipe items)
          calls (atom 0)
          transform (fn [state item]
                      (swap! calls inc)
                      (gpu/transform state item))
          accepted (atom [])
          attempts (atom [])
          sink (reify stream/IDaoStreamWriter
                 (append!
                   [_ record]
                   (swap! attempts conj [(count @accepted) record])
                   (if (and (= :diagnostic (first record)) (<= (count @attempts) 3))
                     {:dao.stream/outcome :dao.stream/full :dao.stream/retry? true}
                     (do (swap! accepted conj record) {:dao.stream/outcome :dao.stream/ok}))))
          stage (assoc (gpu/stage 7 pins) :fn transform)
          result (gpu/evaluate {:streams {:numbers items :results sink}}
                               (flow/pipe :numbers stage :results))
          [artifact diagnostic] (:results baseline)]
      (is (= :complete (::engine/disposition baseline) (::engine/disposition result)))
      (is (= (count items) @calls))
      (is (= [:artifact :diagnostic] (mapv first @accepted)))
      (is (= [[0 artifact] [1 diagnostic] [1 diagnostic] [1 diagnostic]] @attempts))
      (is (every? #(identical? (second @accepted) (second %)) (rest @attempts)))
      (is (= (:results baseline) @accepted (:results result) (:commits (consume result)))))))


(deftest terminal-full
  (let [baseline (run-pipe [complete])
        [artifact diagnostic] (:results baseline)
        accepted (atom [])
        attempts (atom [])
        sink (reify stream/IDaoStreamWriter
               (append!
                 [_ record]
                 (swap! attempts conj [(count @accepted) record])
                 (if (= :diagnostic (first record))
                   {:dao.stream/outcome :dao.stream/full}
                   (do (swap! accepted conj record) {:dao.stream/outcome :dao.stream/ok}))))
        result (gpu/evaluate {:streams {:numbers [complete] :results sink}}
                             (flow/pipe :numbers (gpu/stage 7 pins) :results))]
    (is (= :partial (::engine/disposition result)))
    (is (= :sink-fault (::engine/reason result)))
    (is (= [artifact] @accepted))
    (is (= [[0 artifact] [1 diagnostic]] @attempts))
    (is (= [complete] (:numbers result)))
    (is (= [artifact diagnostic] (:results result)))
    (is (= {:verdict :partial :commits []} (consume result)))))


(deftest commit-gate
  (let [result (run-pipe [complete])
        [artifact diagnostic] (:results result)]
    (doseq [out [[artifact] [artifact diagnostic diagnostic] [artifact artifact diagnostic]
                 [artifact [:diagnostic {:status :ok :source :wrong}]]
                 [(assoc-in artifact [1 :output] :wrong) diagnostic]]]
      (is (empty? (:commits (consume (assoc result :results out))))))
    (is (= {:verdict :premature-end :commits []} (consume (assoc result :results [diagnostic]))))
    (is (= :complete (:verdict (consume (assoc result :results [diagnostic artifact])))))
    (is (empty? (:commits (consume (assoc result ::engine/disposition :partial)))))))


(defn- fault-reason
  [items]
  (try
    (reduce-items items)
    nil
    (catch #?(:cljd Object :cljs :default :default Exception) e
      (:reason (ex-data e)))))


(deftest finite-tail
  (let [expected (:results (run-pipe [complete]))]
    (doseq [items [[member seal seal] [member seal member] [member seal complete]
                   [complete (assoc member :generation 8)]]]
      (let [published (atom [])
            writer (reify stream/IDaoStreamWriter
                     (append!
                       [_ record]
                       (swap! published conj record)
                       {:dao.stream/outcome :dao.stream/ok}))
            result (gpu/evaluate {:streams {:numbers items :results writer}}
                                 (flow/pipe :numbers (gpu/stage 7 pins) :results))]
        (is (= :after-seal (fault-reason items)))
        (is (= :partial (::engine/disposition result)))
        (is (= :producer-fault (::engine/reason result)))
        (is (= expected @published))
        (is (= items (:numbers result)))
        (is (= expected (:results result)))
        (is (= {:verdict :partial :commits []} (consume result))))))
  (doseq [items [[] [member]]]
    (let [result (run-pipe items)]
      (is (= :complete (::engine/disposition result)))
      (is (= [] (:results result)))
      (is (= {:verdict :premature-end :commits []} (consume result)))))
  (doseq [[items reason] [[[member (assoc seal :count 2)] :seal-count]
                          [[member member (assoc seal :count 2)] :membership]
                          [[member complete] :membership]
                          [[(assoc complete :members nil)] :membership]
                          [[(assoc member :dependencies [:mesh]) seal] :closure]
                          [[(assoc member :generation 8) seal] :generation]
                          [[(assoc member :kind :material) seal] :specialization-pins]]]
    (let [result (run-pipe items)]
      (is (= reason (fault-reason items)))
      (is (= :partial (::engine/disposition result)))
      (is (= :producer-fault (::engine/reason result)))
      (is (= [] (:results result)))
      (is (empty? (:commits (consume result)))))))


(deftest seal-before-close
  ;; Batch evaluation buffers a readable until EOF. Observe provisional
  ;; emission at the reducer and settlement at the batch boundary.
  (let [input (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type}))
        provisional (::engine/emit (reduce-items [member seal]))]
    (doseq [item [member seal]] (stream/append! input item))
    (is (= [:artifact :diagnostic] (mapv first provisional)))
    (let [open (run-pipe input)]
      (is (= :partial (::engine/disposition open)))
      (is (= :interrupted (::engine/reason open)))
      (is (empty? (:commits (consume open)))))
    (stream/close! input)
    (is (= provisional (:commits (consume (run-pipe input)))))))


(deftest lossless-gap
  (let [anchors (atom [])
        reads (atom [])
        gap {:dao.stream/outcome :dao.stream/gap
             :dao.stream/cursor :after-gap
             :dao.stream/oldest :dao.stream/oldest}
        reader (reify stream/IDaoStreamReader
                 (cursor
                   [_ anchor]
                   (swap! anchors conj anchor)
                   {:dao.stream/outcome :dao.stream/ok :dao.stream/cursor anchor})

                 (next
                   [_ cursor]
                   (swap! reads conj cursor)
                   gap))
        result (run-pipe reader)]
    (is (stream/valid-outcome? :next gap))
    (is (= [:dao.stream/oldest] @anchors))
    (is (= [:dao.stream/oldest] @reads))
    (is (= [] (:numbers result)))
    (is (= :partial (::engine/disposition result)))
    (is (= :producer-fault (::engine/reason result)))
    (is (= [] (:results result)))
    (is (= {:verdict :partial :commits []} (consume result)))))


(deftest dependency-closure-before-publication
  (let [payload {:kind :complete :generation 7
                 :members [{:id :indices :kind :indices :dependencies [:mesh] :value [0 1 2]} member]}
        result (run-pipe [payload])
        [[_ artifact] diagnostic] (:commits (consume result (::engine/emit (reduce-items [payload]))))
        artifacts (:artifacts artifact)]
    (is (= :complete (::engine/disposition result)))
    (is (= [1 2 3] (:mesh artifacts)))
    (is (= [:diagnostic {:status :ok :source :root/menu}] diagnostic))
    (is (= (gpu/address (dissoc artifact :output)) (:output artifact)))
    (is (= [:mesh :indices] (vec (keys artifacts))))
    (is (= {:count 3 :format :uint16 :bytes [0 0 1 0 2 0 0 0]} (:indices artifacts)))))


(deftest mixed-plain-and-reducer
  (let [seen (atom [])
        unwrap (fn [item] (swap! seen conj item) (:payload item))
        input [{:payload member} :seal :complete {:payload seal}]
        terminal (gpu/stage 7 pins)]
    (doseq [[named? expr] [[false (flow/pipe :numbers unwrap terminal :results)]
                           [true (flow/pipe :numbers unwrap :members terminal :results)]]]
      (is (empty? @seen))
      (let [result (gpu/evaluate {:streams {:numbers input}} expr)]
        (is (= input (:numbers result)))
        (when named? (is (= [member seal] (:members result))))
        (is (= [{:payload member} {:payload seal}] @seen))
        (is (= :complete (::engine/disposition result)))
        (is (= (:results (run-pipe [complete])) (:commits (consume result)))))
      (reset! seen []))))
