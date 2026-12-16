(ns dao.nao.wgpu.schema-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [dao.host.bytes :as bytes]
            [dao.host.hash :as hash]
            [dao.nao.wgpu.schema :as schema]
            [dao.nao.wgpu.word :as word]))


(defn hex
  [s]
  (mapv (fn [pair]
          (reduce (fn [n c] (+ (* n 16) (str/index-of "0123456789abcdef" c))) 0 pair))
        (partition 2 (str/replace s #"\s" ""))))


(def packet-a
  (hex
    "4e574750 01000000 58000000 04000000 00000000 00000000 01000000 00002000 02000000 50000000
40000000 20000000 14000000 00000000 00000000 00000000 00000000 04000000
50000000 08000000 11223344 00000000"))


(def packet-b
  (hex
    "4e574750 01000000 80000000 04000000 02000000 07000000 86030000 00000000 05000000 80000000
20000000 30000000 01000000 01000000 00000000 00000000 01000000 00000000
00000000 00000000 00000000 0000803f
44000000 10000000 01000000 00000000 4f000000 08000000 50000000 08000000 51000000 08000000"))


(def packet-c
  (hex
    "4e574750 01000000 60000000 04000000 00000000 00000000 87030000 00000000 01000000 60000000
63000000 38000000 15000000 00000000 16000000 00000000 00000000 00000000
01000000 02000000 03000000 04000000 00000000 00010000"))


(def packet-d
  (hex
    "4e574750 01000000 30000000 04000000 00000000 00000000 01000000 00000000 01000000 30000000
50000000 07000000"))


(def packet-bad-utf8
  (hex
    "4e574750 01000100 48000000 04000000 00000000 00000000 01000000 00000000 01000000 40000000
8c000000 18000000 00000000 00000000 02000000 00000000 c0af0000 00000000"))


(def packet-e
  (hex
    "4e574750 01000000 98040000 04000000 02000000 07000000 88030000 00000000 0f000000 80030000
05000000 38000000 1e000000 00000000 786384e4 69794afb a51f0daf d03fd064 8d4bdefa d58a6675
19af23cf d4011101 00000000 00010000 04000000 38000000 1f000000 00000000 00000000 02000000
01000000 01000000 01000000 00000000 00000000 00000041 01000000 03000000 03000000 30000000
20000000 00000000 19000000 00000000 00000000 00000000 00000000 01000000 00000000 01000000
03000000 30000000 21000000 00000000 1a000000 00000000 00000000 00000000 00000000 01000000
00000000 01000000 03000000 30000000 22000000 00000000 1b000000 00000000 00000000 00000000
00000000 01000000 00000000 01000000 06000000 40000000 23000000 00000000 02000000 00000000
02000000 03000000 02000000 01000000 03000000 00000000 00000000 00010000 00000000 00000000
07000000 20000000 24000000 00000000 01000000 23000000 00000000 00000000 08000000 30000000
25000000 00000000 08000000 00000000 00000000 01000000 00000000 00000000 00000000 01000000
0a000000 10010000 26000000 00000000 24000000 00000000 00010203 04050607 08090a0b 0c0d0e0f
10111213 14151617 18191a1b 1c1d1e1f 1e000000 00000000 00010000 07000000 00000000 01000000
25000000 00000000 01000000 1e000000 00000000 08010000 07000000 01000000 10010000 05000000
00000040 02000000 00000000 0f000000 01000000 00000000 04000000 05000000 00000000 01000000
05000000 04000000 09000000 00000000 00000000 00000000 00000000 02000000 01000000 09000000
01000000 01000000 03000000 00000000 00000000 02000000 07000000 01000000 03000000 04000000
ff000000 ff000000 feffffff 0000c03f 00000000 04000000 ffffffff 01000000 20000000 80000000
01000000 02000000 03000000 01000000 21000000 00000000 01000000 01000000 0000003f 0000803e
0000003e 0000803f 00000000 01000000 22000000 00000000 01000000 00000000 00000000 00000000
00000000 00000000 20000000 00000000 01000000 01000000 0000803f 01000000 01000000 00000000
44000000 10000000 01000000 00000000 46000000 10000000 26000000 00000000 4f000000 08000000
50000000 08000000 51000000 08000000 6f766572 72696465 20736361 6c653a66 33323b20 73747275
6374204f 7574207b 406c6f63 6174696f 6e283029 20613a76 65633466 2c20406c 6f636174 696f6e28
31292062 3a766563 34667d20 40766572 74657820 666e2076 735f6d61 696e2840 6c6f6361 74696f6e
28302920 703a7665 63326629 202d3e20 40627569 6c74696e 28706f73 6974696f 6e292076 65633466
207b7265 7475726e 20766563 34662870 2a736361 6c652c20 302e2c20 312e293b 7d204066 7261676d
656e7420 666e2066 735f6d61 696e2829 202d3e20 4f757420 7b726574 75726e20 4f757428 76656334
6628312e 2c202e35 2c202e32 352c2031 2e292c20 76656334 66282e35 29293b7d 76735f6d 61696e00
66735f6d 61696e00 7363616c 65000000"))


(def packet-f
  (hex
    "4e574750 01000100 40010000 04000000 02000000 07000000 88030000 00000000 0c000000 40010000
81000000 18000000 05000000 1e000000 00000000 00000000 81000000 18000000 04000000 1f000000
00000000 00000000 81000000 18000000 03000000 20000000 00000000 00000000 81000000 18000000
03000000 21000000 00000000 00000000 81000000 18000000 03000000 22000000 00000000 00000000
81000000 18000000 06000000 23000000 00000000 00000000 81000000 18000000 07000000 24000000
00000000 00000000 81000000 18000000 08000000 25000000 00000000 00000000 81000000 18000000
0a000000 26000000 00000000 00000000 84000000 10000000 01000000 00000000 85000000 20000000
88030000 00000000 00000000 02000000 00000000 00000000 86000000 10000000 01000000 00000000"))


(defn refusal
  [f]
  (try (f) nil
       (catch #?(:cljd Object :cljs :default :default Exception) err
         {:reason (:reason (ex-data err)) :message (ex-message err)})))


(deftest golden-packets
  (let [a (schema/decode packet-a)
        b (schema/decode packet-b {:epoch 4 :surfaces {1 6 2 7}})
        c (schema/decode packet-c)
        e (schema/decode packet-e)
        f (schema/decode packet-f)]
    (doseq [[wire decoded] [[packet-a a] [packet-b b] [packet-c c] [packet-e e] [packet-f f]]]
      (is (= wire (bytes/to-vector (schema/encode decoded)))))
    (is (= {schema/version-key 1 :epoch 4 :request [1 2097152] :generation 0 :queue 0
            :definitions [] :passes [] :commands [[:write-buffer [20 0] [0 0] [0 4]] [:submit]]
            :blobs [[17 34 51 68]] :surface 0} a))
    (is (= [2 7] [(:surface b) (:generation b)]))
    (is (= [[:render-pass 1 [[[:surface] :clear :store [0.0 0.0 0.0 1.0] nil]] nil]] (:passes b)))
    (is (= [[:readback [21 0] [22 0] 0 0 1 2 3 4 :rgba8unorm 256]] (:commands c)))
    (is (= [:shader-module :sampler :view :view :view :bind-group-layout
            :pipeline-layout :vertex-layout :render-pipeline]
           (mapv first (:definitions e))))
    (is (= [:surface] (get-in e [:passes 0 2 0 4])))
    (is (= [:presentation-outcome 4 [904 0] [904 0] 2 7 :success :native-present-return nil]
           (nth (schema/fact-events f) 10)))))


(deftest packet-e-canonical-blake3
  (let [[_ _ digest wgsl] (first (:definitions (schema/decode packet-e)))
        octets (subvec packet-e 896 1152)
        expected (hex "786384e469794afba51f0dafd03fd0648d4bdefad58a667519af23cfd4011101")]
    (is (= 256 (count octets)))
    (is (= octets (schema/utf8 wgsl)))
    (is (= expected digest (subvec packet-e 56 88)))
    (is (= expected (bytes/to-vector (hash/blake3-bytes (bytes/from-vector octets)))))))


(defn patch
  [wire offset replacement]
  (reduce-kv (fn [out i value] (assoc out (+ offset i) value)) wire (hex replacement)))


(deftest documented-rejections
  (doseq [[wire offset replacement error]
          [[packet-a 4 "0200" #"magic or version"]
           [packet-a 6 "0200" #"header fields"]
           [packet-a 32 "ffffffff" #"header fields"]
           [packet-a 36 "48000000" #"Overlapping record header"]
           [packet-a 40 "ffff" #"opcode"]
           [packet-a 42 "0100" #"flags"]
           [packet-a 48 "0000000000000000" #"Null ID"]
           [packet-a 64 "01000000" #"blob span"]
           [packet-a 68 "ffffffff" #"blob span"]
           [packet-a 87 "ff" #"Nonzero padding"]
           [packet-b 20 "06000000" #"Stale surface"]
           [packet-b 56 "00020000" #"mask"]
           [packet-c 92 "0c000000" #"pitch"]
           [packet-e 144 "02000000" #"presence"]
           [packet-e 708 "02000000" #"boolean"]
           [packet-f 6 "0000" #"opcode"]
           [packet-f 296 "01000000" #"Reason"]]]
    (testing (str "Patch at offset " offset)
      (let [bad (patch wire offset replacement)
            result (refusal #(schema/decode bad {:epoch 4 :surfaces {1 6 2 7}}))]
        (is (some? result))
        (is (re-find error (:message result))))))
  (doseq [wire [packet-d packet-bad-utf8 (pop packet-a)
                (patch (into packet-a (repeat 8 0)) 8 "60000000")]]
    (is (some? (refusal #(schema/decode wire))))))


(deftest unsigned-pairs
  (is (= [0 1] (word/add [4294967295 0] [1 0])))
  (is (= [4294967295 0] (word/sub [0 1] [1 0])))
  (is (= [0 1] (word/mul [65536 0] [65536 0])))
  (is (= [1 4294967294] (word/mul [4294967295 0] [4294967295 0])))
  (is (= :capacity (:reason (refusal #(word/add [4294967295 4294967295] [1 0])))))
  (is (= :invalid (:reason (refusal #(word/sub word/zero word/one)))))
  (is (= :capacity (:reason (refusal #(word/mul [0 1] [0 1])))))
  (is (neg? (word/compare [4294967295 0] [0 1]))))


(deftest manifest-shapes
  (let [profile {:dao.postgraphics/profile
                 {:version 1 :requires [:hash/base] :default-color-space :linear-srgb
                  :capabilities #{:scene/multilayer-pbr} :limits {:nodes 100000}
                  :features {:material/coat :optional} :models {:material/pbr :hash/pbr}
                  :contributors [{:domain :scene :schema :hash/schema :module :hash/scene
                                  :exports {:validate :scene/check}}]
                  :fallback {:default :refuse :material/coat [:derive :hash/no-coat]}}}
        manifest {:yang.frontend/id :yang.postgraphics/wgpu :yang.frontend/spi 1
                  :yang.frontend/revision "1" :yang.frontend/language :dao.postgraphics/visual
                  :yang.frontend/grammar {:yang.grammar/package :hash/schema
                                          :yang.grammar/entries {:world :dao.postgraphics/world}
                                          :yang.grammar/export-profile :dao.postgraphics/visual}
                  :yang.frontend/options-schema :hash/options :yang.frontend/lowering-profile :hash/lowering
                  :yang.frontend/runtime-profile :hash/runtime :yang.frontend/support-profile :hash/support}]
    (is (schema/valid-semantic-profile? profile))
    (is (schema/valid-semantic-profile?
          (update-in profile [:dao.postgraphics/profile :requires] (constantly []))))
    (is (not (schema/valid-semantic-profile? (update-in profile [:dao.postgraphics/profile :requires] conj :hash/base))))
    (is (schema/valid-target-manifest? manifest))
    (is (not (schema/valid-target-manifest? (assoc manifest :yang.frontend/revision ""))))
    (is (not (schema/valid-target-manifest? (dissoc manifest :yang.frontend/runtime-profile))))))


(deftest canonical-descriptor-identity
  (let [resolve (fn [id] (vec (repeat 32 (if (contains? #{[4 0] [40 0]} id) 7 8))))
        a [:pipeline-layout [12 0] [[4 0] [5 0]]]
        alias [:pipeline-layout [99 0] [[40 0] [5 0]]]
        reordered [:pipeline-layout [99 0] [[5 0] [40 0]]]
        canonical (schema/descriptor-bytes a resolve)]
    (is (= [1 0 7 0 2 0 0 0] (subvec canonical 0 8)))
    (is (= canonical (schema/descriptor-bytes alias resolve)))
    (is (not= canonical (schema/descriptor-bytes reordered resolve)))
    (is (not= (schema/allocation-bytes :texture 4 [1 0])
              (schema/allocation-bytes :texture 5 [1 0])))))


(deftest canonical-import-preserves-local-tokens
  (let [record [:import [9 0] [2 0] [3 0] [65536 0] 16 16 :rgba8unorm (vec (repeat 32 0))]
        resolve (fn [_] nil)
        canonical (schema/descriptor-bytes record resolve)]
    (is (= [1 0 101 0 2 0 0 0 0 0 0 0 3 0 0 0 0 0 0 0] (subvec canonical 0 20)))
    (is (= canonical (schema/descriptor-bytes (assoc record 1 [99 0]) resolve)))
    (is (not= canonical (schema/descriptor-bytes (assoc record 3 [4 0]) resolve)))))
