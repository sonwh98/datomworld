(ns dao.jing.cbor-differential-test
  "Opt-in old/new byte comparison. Generate cbor-r3-reference from d4efc310
   as described in the r3 findings before adding this namespace to a test run."
  (:require
    [clojure.test :refer [deftest is testing]]
    [dao.host.bytes :as bytes]
    [dao.jing :as jing]
    [dao.jing.cbor :as cbor]
    [dao.jing.cbor-conformance-test :as conformance]
    [dao.jing.cbor-fixtures :as fixtures]
    [dao.jing.cbor-r3-reference :as old]))


(defn- outcome
  [f refusal x]
  (try
    [:ok (f x)]
    (catch #?(:cljs :default :cljd Object :clj Exception) e
      (if-let [cls (refusal e)]
        [:refused cls (:detail (ex-data e))]
        (throw e)))))


(defn- check-value!
  [id v]
  (let [[status a :as baseline] (outcome old/encode old/refusal v)
        [candidate-status b :as candidate] (outcome jing/canonical-bytes cbor/refusal v)]
    (is (if (= :ok status candidate-status)
          (bytes/equal? a b)
          (= baseline candidate))
        (str id))))


(deftest frozen-corpus-differential
  (let [{:keys [entries skips]} (conformance/build-manifest)]
    ;; The conformance test separately asserts the 208 common canonical rows
    ;; against their pinned aggregate and each row against the original hex.
    (doseq [c (fixtures/cases)
            :let [id (get c "id")]
            :when (not (contains? skips id))]
      (case (get c "kind")
        "decode-refusal"
        (let [bs (fixtures/hex->bytes (get c "hex"))]
          (is (= (outcome old/decode old/refusal bs)
                 (outcome cbor/decode cbor/refusal bs)) id))
        (let [[status v] (outcome fixtures/input->value cbor/refusal (get c "input"))]
          (if (= :ok status)
            (check-value! id v)
            (is (= (keyword (get c "refusal")) v) id)))))
    (is (= 372 (+ (count entries) (count skips))))))


;; RFC 8949 Appendix A, Table 6, encoded column. Some rows are outside the
;; Jing profile. Compare their refusal class and diagnostic as well.
(def ^:private rfc-examples
  ["00" "01" "0a" "17" "1818" "1819" "1864" "1903e8" "1a000f4240"
   "1b000000e8d4a51000" "1bffffffffffffffff" "c249010000000000000000"
   "3bffffffffffffffff" "c349010000000000000000" "20" "29" "3863" "3903e7"
   "f90000" "f98000" "f93c00" "fb3ff199999999999a" "f93e00" "f97bff"
   "fa47c35000" "fa7f7fffff" "fb7e37e43c8800759c" "f90001" "f90400"
   "f9c400" "fbc010666666666666" "f97c00" "f97e00" "f9fc00" "fa7f800000"
   "fa7fc00000" "faff800000" "fb7ff0000000000000" "fb7ff8000000000000"
   "fbfff0000000000000" "f4" "f5" "f6" "f7" "f0" "f8ff"
   "c074323031332d30332d32315432303a30343a30305a" "c11a514b67b0"
   "c1fb41d452d9ec200000" "d74401020304" "d818456449455446"
   "d82076687474703a2f2f7777772e6578616d706c652e636f6d"
   "40" "4401020304" "60" "6161" "6449455446" "62225c" "62c3bc" "63e6b0b4"
   "64f0908591" "80" "83010203" "8301820203820405"
   "98190102030405060708090a0b0c0d0e0f101112131415161718181819"
   "a0" "a201020304" "a26161016162820203" "826161a161626163"
   "a56161614161626142616361436164614461656145" "5f42010243030405ff"
   "7f657374726561646d696e67ff" "9fff" "9f018202039f0405ffff"
   "9f01820203820405ff" "83018202039f0405ff" "83019f0203ff820405"
   "9f0102030405060708090a0b0c0d0e0f101112131415161718181819ff"
   "bf61610161629f0203ffff" "826161bf61626163ff" "bf6346756ef563416d7421ff"])


(deftest rfc-cbor-examples-differential
  (doseq [hex rfc-examples]
    (let [bs (fixtures/hex->bytes hex)
          [status x :as baseline] (outcome old/decode old/refusal bs)
          [candidate-status y :as candidate] (outcome cbor/decode cbor/refusal bs)]
      (if (= :ok status candidate-status)
        (do
          (check-value! hex x)
          (is (bytes/equal? bs (jing/canonical-bytes y)) hex))
        (is (= baseline candidate) hex)))))


(defn- next-seed
  [seed]
  (mod (+ (* 48271 seed) 1) 2147483647))


(defn- fuzz-value
  [seed depth]
  (let [[a b c] (rest (take 4 (iterate next-seed seed)))
        n (mod a 17)]
    (if (pos? depth)
      (let [x (fuzz-value a (dec depth))]
        (case (mod b 8)
          0 [x (fuzz-value c (dec depth))]
          1 {(keyword "field" (str n)) x (str "v" n) c}
          2 (hash-map x a (symbol "ns" (str b)) c)
          3 (with-meta (list x c) nil)
          4 (conj #{c (str n)} x)
          5 (with-meta {:nested x} {:line n :keep (symbol "ns" (str c))})
          6 (into {} (map (fn [j] [(str "common/" j) (+ j c)]) (range n)))
          x))
      (case n
        0 nil
        1 true
        2 a
        3 (- b)
        4 (cbor/float64 0.0)
        5 (cbor/float64 -0.0)
        6 (cbor/float64 (double (mod c 91)))
        7 (cbor/float64 (/ a 17.0))
        8 (cbor/float64 ##NaN)
        9 (cbor/decimal (- 0 (mod b 11)) a)
        10 (cbor/ratio a (inc b))
        11 (bytes/from-vector (mapv #(mod % 256) [a b c]))
        12 (str "é/中😀" a)
        13 (keyword "域" (str "m/" c))
        14 (with-meta (symbol nil (str ":n/" b)) {:tag "含"})
        15 (fixtures/input->value {"t" "int" "v" "18446744073709551616"})
        {}))))


(deftest randomized-datoms-differential
  (doseq [[i seed] (map-indexed vector (take 1500 (iterate next-seed 691)))]
    (check-value! [:seed i seed]
                  [(mod seed 101) (keyword "test" (str (mod seed 31)))
                   (fuzz-value seed (mod seed 8)) (+ 1000 i) {:visible true}]))
  (testing "Depth, header widths, collisions and host-specific inputs"
    (doseq [n [123 124 125 126 127 128 129 130]]
      (check-value! [:depth n] (nth (iterate vector {:a (symbol "界" "v")}) n)))
    (doseq [n [23 24 25 255 256 257 65535 65536]]
      (let [s (apply str (repeat n "x"))]
        (check-value! [:text n] {:s s})
        (check-value! [:identifier n] (keyword "n" s))))
    (let [a (bytes/from-vector [27 0 255])
          b (bytes/from-vector [27 0 255])]
      (check-value! :duplicate-byte-key (hash-map a 0 b 1))
      (check-value! :duplicate-byte-element #{a b})
      (check-value! :value-refusal-before-duplicate (hash-map a 0 b identity)))
    (check-value! :integer-above-safe-number #?(:cljs (js/Number "9007199254740992")
                                                :default 9007199254740992))
    (check-value! :unsupported-value identity)))
