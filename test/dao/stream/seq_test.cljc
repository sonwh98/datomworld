(ns dao.stream.seq-test
  (:require
    [clojure.test :refer [deftest is]]
    [dao.stream :as stream]
    [dao.stream.flow :as flow]
    [dao.stream.pipe :as pipe]
    [dao.stream.memory-log :as log]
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
  (doseq [input [nil () [] {} #{} [1 nil false 1] '(3 2 1) (map inc (range 5))
                 {:a 1 :b 2} #{:b :c :a}]]
    (let [reader (streams/from-seq input)]
      (is (stream/reader? reader))
      (is (stream/descriptor-identity-consistent? (stream/descriptor reader)))
      (is (= log/transport-type (get-in (stream/descriptor reader)
                                        [:dao.stream/descriptor :dao.stream/type])))
      (let [tail (:dao.stream/cursor (stream/cursor reader :dao.stream/newest))]
        (is (= :dao.stream/end (:dao.stream/outcome (stream/next reader tail)))))
      (is (= (vec (seq input)) (read-all reader)))
      (is (= :dao.stream/closed (:dao.stream/outcome (stream/append! reader :late))))
      (is (= (vec (seq input)) (read-all reader))))))


#?(:cljd nil
   :jolt nil
   :clj
   (deftest java-iterable
     (let [input (reify java.lang.Iterable
                   (iterator [_] (.iterator [1 2 3])))]
       (is (= [2 3 4] (:results (pipe/evaluate (pipe/pipe input inc)))))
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
        result (pipe/evaluate (pipe/pipe reader inc :results))]
    (is (= :complete (::flow/disposition result)))
    (is (= [2 3 4] (:results result)))
    (is (= [1 2 3] (read-all reader)))))


(deftest settlement-record
  (let [writer (streams/from-seq [])]
    (doseq [fault [nil {:code ::x}]]
      (let [control (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type}))]
        (streams/signal! control ::id writer fault)
        (stream/close! control)
        (is (= [(cond-> {::flow/stream ::id
                         :dao.stream/identity (:dao.stream/identity (stream/descriptor writer))
                         ::flow/writer-settled? true}
                  fault (assoc ::flow/fault fault))]
               (read-all control)))))))


(deftest option-refusals
  (doseq [args [[:limt 1] [{:max 2}] [:limit] [5] [nil] [:limit 2 :max]]]
    (is (= ::streams/invalid-options (apply refusal [] args))))
  (is (= [] (read-all (streams/from-seq (lazy-seq nil) {:limit 0}))))
  (is (= ::streams/limit-exceeded (refusal (iterate inc 0) :limit 0)))
  (doseq [x [:kw false (streams/from-seq [])]]
    (is (= ::streams/not-seqable (refusal x)))))


(deftest data-routing
  (doseq [x [nil {} #{1 2} {:foo 3}]]
    (is (= (vec (seq x)) (:results (pipe/evaluate (pipe/pipe x identity))))))
  (doseq [x ["" "abc" 42 false]
          :let [code (if (string? x) ::streams/string-input ::streams/not-seqable)]]
    (is (= code (refusal x)))
    (doseq [[opts expr] [[{} (pipe/pipe x inc)]
                         [{:streams {:in x}} (pipe/pipe :in inc)]]]
      (is (= code (try (pipe/evaluate opts expr) nil
                       (catch #?(:cljd Object :clj Exception :default :default) e
                         (:code (ex-data e)))))))))
