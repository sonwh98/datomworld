(ns dao.nao.wgpu.word-test
  (:require [clojure.test :refer [deftest is]]
            [dao.nao.wgpu.word :as word]))

(defn- reason
  [f]
  (try
    (f)
    nil
    (catch #?(:cljd Object :cljs :default :default Exception) e
      (:reason (ex-data e)))))

(deftest unsigned-pairs
  (is (= [0 1] (word/add [4294967295 0] [1 0])))
  (is (= [4294967295 0] (word/sub [0 1] [1 0])))
  (is (= [0 1] (word/mul [65536 0] [65536 0])))
  (is (= [1 4294967294] (word/mul [4294967295 0] [4294967295 0])))
  (is (= :capacity (reason #(word/add [4294967295 4294967295] [1 0]))))
  (is (= :invalid (reason #(word/sub word/zero word/one))))
  (is (= :capacity (reason #(word/mul [0 1] [0 1]))))
  (is (neg? (word/compare [4294967295 0] [0 1]))))
