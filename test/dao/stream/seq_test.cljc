(ns dao.stream.seq-test
  (:require
    [clojure.test :refer [deftest is]]
    [dao.stream :as stream]
    [dao.stream.flow :as flow]
    [dao.stream.pipe :as pipe]
    [dao.stream.seq :as streams]))


(defn- read-all
  [reader]
  (loop [cursor (:dao.stream/cursor (stream/cursor reader stream/anchor-oldest))
         values []]
    (let [r (stream/next reader cursor)]
      (if (= :dao.stream/ok (:dao.stream/outcome r))
        (recur (:dao.stream/cursor r) (conj values (:dao.stream/value r)))
        (do (is (= :dao.stream/end (:dao.stream/outcome r)))
            values)))))


(deftest seq-order-and-settlement
  (doseq [input [nil () [1 nil false 1] '(3 2 1) (map inc (range 5))
                 {:a 1 :b 2} #{:b :c :a}]]
    (let [reader (streams/from-seq input)]
      (is (stream/reader? reader))
      (is (= (vec (seq input)) (read-all reader)))
      (is (= :dao.stream/closed (:dao.stream/outcome (stream/append! reader :late))))
      (is (= (vec (seq input)) (read-all reader))))))


#?(:cljd nil
   :jolt nil
   :clj
   (deftest java-iterable
     (let [input (reify java.lang.Iterable
                   (iterator [_] (.iterator [1 2 3])))]
       (is (= [1 2 3] (read-all (streams/from-seq input)))))))


(defn- refusal
  [input & opts]
  (try
    (apply streams/from-seq input opts)
    nil
    (catch #?(:cljd Object :clj Exception :default :default) e
      (:code (ex-data e)))))


(deftest refusals
  (is (= ::streams/string-input (refusal "abc")))
  (is (= ::streams/not-seqable (refusal 42)))
  (is (= ::streams/invalid-limit (refusal [] :limit nil)))
  (is (= ::streams/invalid-limit (refusal [] :limit -1)))
  (is (= ::streams/invalid-limit (refusal [] :limit 1.5))))


(deftest bounded-realization
  (is (= [] (read-all (streams/from-seq nil :limit 0))))
  (is (= [1 2] (read-all (streams/from-seq [1 2] :limit 2))))
  (is (= ::streams/limit-exceeded (refusal [1] :limit 0)))
  (let [seen (atom [])
        input (map #(do (swap! seen conj %) %) (iterate inc 0))]
    (is (= ::streams/limit-exceeded (refusal input :limit 2)))
    (is (= [0 1 2] @seen))))


(deftest settled-pipe-input
  (let [reader (streams/from-seq [1 2 3])
        result (pipe/evaluate {:input reader :pipe (list '-> inc) :collect true})]
    (is (= :complete (::flow/disposition result)))
    (is (= [2 3 4] (:out result)))
    (is (= [1 2 3] (read-all reader)))))
