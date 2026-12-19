(ns dao.nao.wgpu.flat-codec-test
  (:require [clojure.test :refer [deftest is]]
            [dao.host.bytes :as bytes]
            #?@(:cljd [] :jolt [] :clj [[dao.host.text :as text]])
            [dao.jing :as jing]
            [dao.nao.wgpu.command-test :as commands]
            [dao.nao.wgpu.flat-codec :as codec]
            [dao.nao.wgpu.word :as word]))


(def carry (word/add [4294967295 0] [1 0]))


(def golden
  (let [{:keys [import program pass readback surface]} commands/golden-commands
        ref {:resource :texture/out :generation 5 :revision [4 0]}
        program (assoc program
                       :dao.nao.wgpu/bindings [[[0 0] :uniform #{:vertex :compute} {:min-size [0 1]}]
                                               [[0 1] :texture #{:fragment} {:sample :float :dim :2d}]]
                       :dao.nao.wgpu/vertex [{:stride 16 :step :vertex :attrs [[0 0 :float32x4]]}])
        patch {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/epoch 7
               :dao.nao.wgpu/request (word/sub carry [1 0]) :dao.nao.wgpu/action :patch
               :dao.nao.wgpu/kind :buffer :dao.nao.wgpu/id ["mésh🎨" 3]
               :dao.nao.wgpu/generation 5 :dao.nao.wgpu/expected-revision [4 0]
               :dao.nao.wgpu/next-revision [5 0] :dao.nao.wgpu/offset [4294967295 1]
               :dao.nao.wgpu/data "AP8BAg=="}]
    [import program
     (-> pass
         (assoc :dao.nao.wgpu/request carry)
         (assoc-in [:dao.nao.wgpu/steps 0 :ops 0 :viewport] [0 0 26 10 0.25 1])
         (update :dao.nao.wgpu/steps conj
                 {:kind :copy :op :texture-to-texture :source ref
                  :destination {:resource :texture/destination :generation 8
                                :dao.nao.wgpu/expected-revision [1 0] :dao.nao.wgpu/next-revision [2 0]}
                  :extent [4 2 1]}
                 {:kind :compute :ops [{:program :scene/compute :entry "main" :dispatch [1 1 1]
                                        :constants {"z" {:type :i32 :value -2147483648}
                                                    "a" {:type :f16 :value -0.5}}}]}))
     readback surface
     (assoc commands/texture :dao.nao.wgpu/request [4 1] :dao.nao.wgpu/epoch 7)
     patch]))


(defn changed
  [payload offset octets]
  (let [out (bytes/slice payload 0 (bytes/length payload))]
    (bytes/copy! (bytes/from-vector octets) 0 out offset (count octets))
    out))


(defn negatives
  [payload blob-payload]
  {"truncated" (bytes/slice payload 0 (dec (bytes/length payload)))
   "bad-version" (changed payload 4 [2])
   "bad-enum" (changed payload 32 [255])
   "blob-bounds" (changed blob-payload 60 [1 0 0 2])})


(def blob-command
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/epoch 7
   :dao.nao.wgpu/request [1 0] :dao.nao.wgpu/action :patch
   :dao.nao.wgpu/id "x" :dao.nao.wgpu/kind :buffer
   :dao.nao.wgpu/expected-revision [1 0] :dao.nao.wgpu/next-revision [2 0]
   :dao.nao.wgpu/generation 1 :dao.nao.wgpu/data "AQIDBA=="
   :dao.nao.wgpu/offset [0 0]})


(deftest flat-roundtrips
  (is (= [0 1] carry))
  (is (= [4294967295 0] (word/sub carry [1 0])))
  (doseq [n (range 64)]
    (let [commands (assoc-in golden [2 :dao.nao.wgpu/steps 0 :ops 0 :draw :count] (* n 1024))
          expected (assoc-in commands [5 :dao.nao.wgpu/mips] 1)
          expected (assoc-in expected [5 :dao.nao.wgpu/samples] 1)
          payload (:bytes (codec/encode commands))]
      (is (= expected (:commands (codec/decode payload))))
      (is (bytes/equal? payload (:bytes (codec/encode (:commands (codec/decode payload))))))
      (is (bytes/equal? payload (:bytes (codec/encode (mapv #(into {} (reverse (seq %))) commands)))))))
  (is (= {:commands []} (codec/decode (:bytes (codec/encode []))))))


(deftest malformed-is-atomic
  (let [payload (:bytes (codec/encode golden))
        blob-payload (:bytes (codec/encode [blob-command]))
        cases (negatives payload blob-payload)]
    (doseq [[file reason] {"truncated" :truncated "bad-version" :bad-version
                           "bad-enum" :bad-enum "blob-bounds" :bounds}]
      (is (= {:refusal reason} (codec/decode (get cases file)))))
    (doseq [end (range (bytes/length payload))]
      (is (= {:refusal :truncated} (codec/decode (bytes/slice payload 0 end)))
          (str "Strict prefix ending at " end)))
    ;; The one-byte string ID follows its four-byte length at offset 39.
    (is (= {:refusal :invalid} (codec/decode (changed blob-payload 39 [255]))))
    #?@(:cljd []
        :jolt []
        :clj [(let [bug (ex-info "Injected internal failure" {})]
                (with-redefs [text/utf8-decode (fn [& _] (throw bug))]
                  (is (identical? bug (try (codec/decode blob-payload)
                                           (catch Exception e e)))))
                (with-redefs [text/utf8-encode (fn [& _] (throw bug))]
                  (is (identical? bug (try (codec/encode [blob-command])
                                           (catch Exception e e))))))])
    (is (= {:refusal :bad-header} (codec/decode (changed payload 6 [1]))))
    (is (= {:refusal :bounds} (codec/decode (changed payload 12 [1 16]))))
    (is (= {:refusal :invalid} (codec/decode (changed payload 12 [0]))))))


(deftest jvm-fixture-byte-agreement
  (let [mixed (:bytes (codec/encode golden))
        blob (:bytes (codec/encode [blob-command]))
        payloads (assoc (negatives mixed blob) "mixed" mixed "blob" blob
                        "empty" (:bytes (codec/encode [])))]
    (doseq [[fixture sha] {"bad-enum" "ee1faacc8db5eec9205168de523707da6b6c6882f9d5b1ec281659d4e134d0ed"
                           "bad-version" "63716d9fde1de9c152475cf2f3cc13805ae95d991ba78bcdc5c8f9253497a9ef"
                           "blob" "92b41d62cfce31770517a90c4a4b23daa2e24f9a2adc3beff127a295a03268d3"
                           "blob-bounds" "f656b36f23833413df0d065e730b35b49819670161fc87d482d79fc94b5fffb1"
                           "empty" "cac044b9994aea18e006dcec3efd9d118c68a4e8bf7184a53a7e29d76c2cdf8a"
                           "mixed" "20d174566a67737b13544ee6b92f4bbd9c02d1e2bfddad422f1521bb40a3aa79"
                           "truncated" "c5d603a8309a88c2c55f5f4c202a0262a1ed63a8fe5d71b193eeebe7cf780a24"}]
      (is (= sha (jing/sha256-bytes (get payloads fixture))) fixture))))
