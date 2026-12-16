(ns yang.postgraphics.stage-test
  (:require [clojure.test :refer [deftest is]]
            [dao.stream :as stream]
            [dao.stream.memory-log :as log]
            [yang.postgraphics.wgpu :as gpu]))


(def pins {:source :root/menu :profile :profile/menu :interpreter :hash/compiler :capabilities :hash/device})
(def member {:generation 7 :id :mesh :kind :asset :dependencies [] :value [1 2 3]})
(def seal {:kind :seal :generation 7 :count 1})
(def complete {:kind :complete :generation 7 :members [member]})


(defn writer
  [values port full?]
  (reify stream/IDaoStreamWriter
    (append!
      [_ value]
      (if @full?
        {:dao.stream/outcome :dao.stream/full}
        (do (swap! values conj [port value]) {:dao.stream/outcome :dao.stream/ok})))))


(defn fixture
  [items blocked? closed?]
  (let [input (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type}))
        full? (atom blocked?)
        values (atom [])
        outputs {:yang.postgraphics/artifact (writer values :artifact (atom false))
                 :yang.postgraphics/diagnostic (writer values :diagnostic full?)}]
    (doseq [item items] (stream/append! input item))
    (when closed? (stream/close! input))
    [(gpu/open-stage input outputs 7 pins) values full?]))


(deftest lossless-output
  (doseq [items [[complete] [member seal]]]
    (let [[run values full?] (fixture items true true)
          [baseline uninterrupted] (fixture items false true)
          stalled (gpu/advance run)
          again (gpu/advance stalled)]
      (is (= :end (:status (gpu/advance baseline))))
      (is (= :full (:status stalled) (:status again)))
      (is (= [:artifact] (mapv first @values)))
      (is (= (:cursor stalled) (:cursor again)))
      (is (identical? (get-in again [:outbox 0 1]) (get-in stalled [:outbox 0 1])))
      (reset! full? false)
      (is (= :end (:status (gpu/advance again))))
      (is (= [:artifact :diagnostic] (mapv first @values)))
      (is (= @uninterrupted @values)))))


(deftest finite-tail
  (doseq [items [[member seal seal] [member seal member] [member] [member (assoc seal :count 2)]
                 [member member (assoc seal :count 2)] [(assoc member :dependencies [:mesh]) seal]
                 [(assoc member :generation 8) seal] [(assoc member :kind :material) seal]]]
    (let [[run values] (fixture items false true)]
      (is (= :fault (:status (gpu/advance run))))
      (is (empty? @values))))
  (let [[run values] (fixture [member seal] false false)
        waiting (gpu/advance run)]
    (is (= :blocked (:status waiting)))
    (is (= waiting (gpu/advance waiting)))
    (is (empty? @values))
    (stream/close! (:in run))
    (is (= :end (:status (gpu/advance waiting))))
    (is (= 2 (count @values)))))


(deftest lossless-gap
  (let [reader (reify stream/IDaoStreamReader
                 (cursor [_ anchor] {:dao.stream/outcome :dao.stream/ok :dao.stream/cursor anchor})

                 (next [_ _] {:dao.stream/outcome :dao.stream/gap}))
        run (gpu/open-stage reader {} 1 pins)]
    (is (= :dao.stream/oldest (:cursor run)))
    (is (= :dao.stream/gap (:reason (gpu/advance run))))))


(deftest dependency-closure-before-publication
  (let [payload {:kind :complete :generation 7
                 :members [{:id :indices :kind :indices :dependencies [:mesh] :value [0 1 2]} member]}
        [run values] (fixture [payload] false true)]
    (is (= :end (:status (gpu/advance run))))
    (is (= {:count 3 :format :uint16 :bytes [0 0 1 0 2 0 0 0]}
           (get-in @values [0 1 :artifacts :indices])))))
