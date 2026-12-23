(ns yang.postgraphics.stage-test
  (:require [clojure.test :refer [deftest is]]
            [dao.stream :as stream]
            [dao.stream.flow :as flow]
            [dao.stream.memory-log :as log]
            [dao.stream.pipe :as pipe]
            [yang.postgraphics.wgpu :as gpu]))


(def pins {:source :root/menu :profile :profile/menu :interpreter :hash/compiler :capabilities :hash/device})
(def member {:generation 7 :id :mesh :kind :asset :dependencies [] :value [1 2 3]})
(def seal {:kind :seal :generation 7 :count 1})
(def complete {:kind :complete :generation 7 :members [member]})


(defn- run-pipe
  [input & [options]]
  (gpu/evaluate (merge {:input input :generation 7 :pins pins} options)))


(defn- consume
  [{:keys [out] ::flow/keys [disposition]}]
  (let [tags (frequencies (map first out))]
    (cond
      (not= :complete disposition) {:verdict :partial :commits []}
      (not (contains? tags :artifact)) {:verdict :premature-end :commits []}
      (= {:artifact 1 :diagnostic 1} tags) {:verdict :complete :commits out}
      :else {:verdict :invalid-output :commits []})))


(defn- reduce-items
  [items]
  (reduce (fn [result item] (gpu/transform (::flow/state result) item))
          {::flow/state (:init (gpu/stage 7 pins))} items))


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
          ;; gpu/evaluate installs its own transform, so instrument the stage at the pipe boundary.
          result (pipe/evaluate {:input items :pipe (list '-> (gpu/stage 7 pins))
                                 :fns {'yang.postgraphics.wgpu/transform transform}
                                 :sink sink})
          [artifact diagnostic] (:out baseline)]
      (is (= :complete (::flow/disposition baseline) (::flow/disposition result)))
      (is (= (count items) @calls))
      (is (= [:artifact :diagnostic] (mapv first @accepted)))
      (is (= [[0 artifact] [1 diagnostic] [1 diagnostic] [1 diagnostic]] @attempts))
      (is (every? #(identical? (second @accepted) (second %)) (rest @attempts)))
      (is (= (:out baseline) @accepted (:out result) (:commits (consume result)))))))


(deftest terminal-full
  (let [baseline (run-pipe [complete])
        [artifact diagnostic] (:out baseline)
        accepted (atom [])
        attempts (atom [])
        sink (reify stream/IDaoStreamWriter
               (append!
                 [_ record]
                 (swap! attempts conj [(count @accepted) record])
                 (if (= :diagnostic (first record))
                   {:dao.stream/outcome :dao.stream/full}
                   (do (swap! accepted conj record) {:dao.stream/outcome :dao.stream/ok}))))
        result (run-pipe [complete] {:sink sink})]
    (is (= :partial (::flow/disposition result)))
    (is (= :sink-fault (::flow/reason result)))
    (is (= [artifact] @accepted))
    (is (= [[0 artifact] [1 diagnostic]] @attempts))
    (is (= (:out baseline) (:out result)))
    (is (= {:verdict :partial :commits []} (consume result)))))


(deftest commit-gate
  (let [result (run-pipe [complete])
        [artifact diagnostic] (:out result)]
    (doseq [out [[artifact] [artifact diagnostic diagnostic] [artifact artifact diagnostic]]]
      (is (empty? (:commits (consume (assoc result :out out))))))
    (is (= :complete (:verdict (consume (assoc result :out [diagnostic artifact])))))
    (is (empty? (:commits (consume (assoc result ::flow/disposition :partial)))))))


(defn- fault-reason
  [items]
  (try
    (reduce-items items)
    nil
    (catch #?(:cljd Object :cljs :default :default Exception) e
      (:reason (ex-data e)))))


(deftest finite-tail
  (let [expected (:out (run-pipe [complete]))]
    (doseq [items [[member seal seal] [member seal member] [member seal complete]
                   [complete (assoc member :generation 8)]]]
      (let [result (run-pipe items)]
        (is (= :after-seal (fault-reason items)))
        (is (= :partial (::flow/disposition result)))
        (is (= :producer-fault (::flow/reason result)))
        (is (= expected (:out result)))
        (is (= {:verdict :partial :commits []} (consume result))))))
  (doseq [items [[] [member]]]
    (let [result (run-pipe items)]
      (is (= :complete (::flow/disposition result)))
      (is (= [] (:out result)))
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
      (is (= :partial (::flow/disposition result)))
      (is (= :producer-fault (::flow/reason result)))
      (is (= [] (:out result)))
      (is (empty? (:commits (consume result)))))))


(deftest seal-before-close
  ;; Batch evaluation buffers a readable until EOF. Observe provisional
  ;; emission at the reducer and settlement at the batch boundary.
  (let [input (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type}))
        provisional (::flow/emit (reduce-items [member seal]))]
    (doseq [item [member seal]] (stream/append! input item))
    (is (= [:artifact :diagnostic] (mapv first provisional)))
    (let [open (run-pipe input)]
      (is (= :partial (::flow/disposition open)))
      (is (= :interrupted (::flow/reason open)))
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
    (is (= :partial (::flow/disposition result)))
    (is (= :interrupted (::flow/reason result)))
    (is (= [] (:out result)))
    (is (= {:verdict :partial :commits []} (consume result)))))


(deftest dependency-closure-before-publication
  (let [payload {:kind :complete :generation 7
                 :members [{:id :indices :kind :indices :dependencies [:mesh] :value [0 1 2]} member]}
        result (run-pipe [payload])
        [[_ artifact] diagnostic] (:commits (consume result))
        artifacts (:artifacts artifact)]
    (is (= :complete (::flow/disposition result)))
    (is (= [1 2 3] (:mesh artifacts)))
    (is (= [:diagnostic {:status :ok :source :root/menu}] diagnostic))
    (is (= (gpu/address (dissoc artifact :output)) (:output artifact)))
    (is (= [:mesh :indices] (vec (keys artifacts))))
    (is (= {:count 3 :format :uint16 :bytes [0 0 1 0 2 0 0 0]} (:indices artifacts)))))


(deftest mixed-plain-and-reducer
  (let [seen (atom [])
        unwrap (fn [item] (swap! seen conj item) (:payload item))
        input [{:payload member} :seal :complete {:payload seal}]
        result (run-pipe input {:upstream [unwrap]})]
    (is (= [{:payload member} {:payload seal}] @seen))
    (is (= :complete (::flow/disposition result)))
    (is (= (:out (run-pipe [complete])) (:commits (consume result))))))
