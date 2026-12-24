(ns dao.nao.wgpu.msaa-resolve-test
  (:require [clojure.test :refer [deftest is]]
            [dao.nao.wgpu.boundary :as boundary]
            [dao.nao.wgpu.flat-codec :as codec]
            [dao.nao.wgpu.mock :as mock]))


(defn- texture
  [request id samples format]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/epoch 1
   :dao.nao.wgpu/request [request 0] :dao.nao.wgpu/id id :dao.nao.wgpu/action :put
   :dao.nao.wgpu/kind :texture :dao.nao.wgpu/next-revision [1 0]
   :dao.nao.wgpu/extent [8 8 1] :dao.nao.wgpu/usage #{:render-attachment :copy-src}
   :dao.nao.wgpu/format format :dao.nao.wgpu/samples samples})


(defn- prepared
  [samples receiver-samples format]
  (let [[m _] (mock/execute (mock/open 1) (texture 1 :scene samples :rgba8unorm))]
    (first (mock/execute m (texture 2 :resolved receiver-samples format)))))


(defn- attachment
  [id generation]
  {:resource id :generation generation :dao.nao.wgpu/expected-revision [1 0]
   :dao.nao.wgpu/next-revision [2 0]})


(def resolve-pass
  {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [3 0]
   :dao.nao.wgpu/uploads [] :dao.nao.wgpu/present? false
   :dao.nao.wgpu/steps [{:kind :render :ops []
                         :colors [{:target (attachment :scene 1) :resolve (attachment :resolved 2)
                                   :load :clear :clear [0 0 0 1] :store :store}]}]})


(deftest resolve-survives-wire-and-commits-both-writes
  (let [m (prepared 4 1 :rgba8unorm)
        decoded (codec/decode (:bytes (codec/encode [resolve-pass])))
        [done _] (mock/execute m (first (:commands decoded)))
        [_ trace] (mock/execute done
                                {:dao.nao.wgpu/op :dao.nao.wgpu/readback :dao.nao.wgpu/epoch 1
                                 :dao.nao.wgpu/request [4 0] :dao.nao.wgpu/format :rgba8unorm
                                 :dao.nao.wgpu/source {:resource :resolved :generation 2
                                                       :revision [2 0] :rect [0 0 8 8]}})]
    (is (= [resolve-pass] (:commands decoded)))
    (is (= [3 0] (:prefix (mock/accounting done))))
    (is (= :dao.nao.wgpu/readback-ready (:dao.nao.wgpu/event (last (mapcat :facts trace)))))
    (is (= [[2 0] [2 0]] (mapv :revision (vals (:backings (:boundary done))))))))


(deftest resolve-requires-matching-format-and-four-to-one-samples
  (doseq [args [[4 1 :bgra8unorm] [4 4 :rgba8unorm] [1 1 :rgba8unorm]]]
    (let [m (apply prepared args)
          before (:boundary m)
          [after reply] (boundary/append! before resolve-pass)]
      (is (= [2 0] (:prefix (mock/accounting m))) (pr-str args))
      (is (= :validation (get-in reply [:facts 0 :dao.nao.wgpu/reason])))
      (is (empty? (:effects reply)))
      (is (empty? (:pending after)))
      (is (= (:backings before) (:backings after)))
      (is (= (:ledger before) (:ledger after))))))
