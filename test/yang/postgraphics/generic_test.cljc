(ns yang.postgraphics.generic-test
  "Independent queue consumer. No visual compiler dependency."
  (:require [clojure.test :refer [deftest is]]
            [dao.host.bytes :as bytes]
            [dao.host.hash :as hash]
            [dao.nao.wgpu.mock :as mock]
            [dao.nao.wgpu.schema :as schema]))


(defn digest
  [octets]
  (bytes/to-vector (hash/blake3-bytes (bytes/from-vector octets))))


(deftest compute-without-visual-compiler
  (let [code "@compute @workgroup_size(1) fn entry() {}"
        module [:shader-module [1 0] (digest (schema/utf8 code)) code]
        layout [:pipeline-layout [2 0] []]
        pipeline [:compute-pipeline [3 0] [2 0] (nth module 2) [1 0] "entry" []]
        key-of (fn [r] (digest (schema/descriptor-bytes r (constantly nil))))
        dependencies {[1 0] (key-of module) [2 0] (key-of layout)}
        key (digest (schema/descriptor-bytes pipeline #(dependencies %)))
        batch {schema/version-key 1 :epoch 4 :queue 0 :request [1 0] :surface 0 :generation 0
               :definitions [module layout pipeline] :passes [[:compute-pass 1]] :blobs []
               :commands [[:begin-compute-pass 1] [:set-pipeline [3 0]] [:dispatch 1 1 1] [:end-pass] [:submit]]}
        proof {:bindings {:m [1 0] :l [2 0] :p [3 0]}
               :requirements [[:m (key-of module) nil nil 1 2 nil]
                              [:l (key-of layout) nil nil 1 2 nil] [:p key nil nil 1 2 nil]]}
        [m trace] (mock/execute (mock/open 4) batch proof)]
    (is (= [1 0] (:sequence m)))
    (is (some #{[:wgpu/frame-submitted [1 0]]} (:facts (peek trace))))))
