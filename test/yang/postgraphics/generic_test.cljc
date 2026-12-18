(ns yang.postgraphics.generic-test
  "Independent queue consumer."
  (:require [clojure.test :refer [deftest is]]
            [dao.jing :as jing]
            [dao.nao.wgpu.mock :as mock]))

(deftest compute-without-visual-compiler
  (let [code "@compute @workgroup_size(1) fn entry() {}"
        program {:dao.nao.wgpu/op :dao.nao.wgpu/program
                 :dao.nao.wgpu/epoch 4 :dao.nao.wgpu/request [1 0]
                 :dao.nao.wgpu/id :compute/field :dao.nao.wgpu/wgsl code
                 :dao.nao.wgpu/digest (jing/blake3 code) :dao.nao.wgpu/bindings []
                 :dao.nao.wgpu/vertex []}
        pass {:dao.nao.wgpu/op :dao.nao.wgpu/pass
              :dao.nao.wgpu/epoch 4 :dao.nao.wgpu/request [2 0]
              :dao.nao.wgpu/steps [{:kind :compute :ops [{:program :compute/field
                                                         :entry "entry" :dispatch [1 1 1]}]}]}
        [m _] (mock/execute (mock/open 4) program)
        [m trace] (mock/execute m pass)
        [m _] (mock/execute m (assoc pass :dao.nao.wgpu/request [3 0]))]
    (is (= [3 0] (:prefix (mock/accounting m))))
    (is (= 2 (:backings (mock/accounting m))))
    (is (some #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %))
              (mapcat :facts trace)))))
