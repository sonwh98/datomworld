(ns yang.postgraphics.wgpu.media-test
  (:require [clojure.test :refer [deftest is]]
            [dao.jing :as jing]
            [dao.nao.wgpu.boundary :as boundary]
            [dao.nao.wgpu.command :as command]
            [yang.postgraphics.wgpu.shaders.media :as shader]))


(def descriptor
  {:matrix :bt709 :primaries :bt709 :transfer :sdr :range :limited
   :chroma-siting :left :alpha :opaque})


(defn- envelope [id request]
  {:dao.nao.wgpu/epoch 1 :dao.nao.wgpu/id id :dao.nao.wgpu/request [request 0]
   :dao.nao.wgpu/next-revision [1 0]})


(deftest physical-plane-layout
  (is (= {:format :r8unorm :extent [5 3 1] :row-bytes 5}
         (command/plane-layout :nv12 [5 3] :luma)))
  (is (= {:format :rg8unorm :extent [3 2 1] :row-bytes 6}
         (command/plane-layout :nv12 [5 3] :chroma)))
  (is (= {:format :r16uint :extent [5 3 1] :row-bytes 10}
         (command/plane-layout :p010 [5 3] :luma)))
  (is (= {:format :r16uint :extent [6 2 1] :row-bytes 12}
         (command/plane-layout :p010 [5 3] :chroma)))
  (is (= {:format :r16uint :extent [5 3 1] :row-bytes 10}
         (command/plane-layout :p010 [5 3] :alpha)))
  (is (thrown? #?(:cljd Object :cljs cljs.core.ExceptionInfo :default Exception)
               (command/plane-layout :unknown [5 3] :chroma)))
  (is (thrown? #?(:cljd Object :cljs cljs.core.ExceptionInfo :default Exception)
               (command/plane-resource (envelope :chroma 1)
                                       {:storage :p010 :extent [5 3] :role :chroma
                                        :stride 10 :data ""}))))


(defn- settle [s c request]
  (let [[s _] (boundary/append! s c)
        evidence {:dao.nao.wgpu/device :device :dao.nao.wgpu/epoch 1
                  :dao.nao.wgpu/request [request 0] :dao.nao.wgpu/sequence [request 0]}]
    (reduce (fn [s kind]
              (first (boundary/event s (assoc evidence :dao.nao.wgpu/event kind))))
            s [:dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed])))


(deftest plane-upload-and-integer-consumer
  (doseq [storage [:nv12 :p010]]
    (let [dimension [2 2]
          plane (fn [role request]
                  (command/plane-resource (assoc (envelope role request) :dao.nao.wgpu/lease :frame)
                                          {:storage storage :extent dimension :role role
                                           :stride 4 :data "AAAAAAAAAAA="}))
          provider (fn [role] (select-keys (command/plane-layout storage dimension role) [:format :extent]))
          luma (plane :luma 1)
          chroma (plane :chroma 2)
          wgsl (shader/sdr-wgsl storage descriptor)
          bindings (shader/bindings storage :compute false)
          program (assoc (dissoc (envelope :convert 3) :dao.nao.wgpu/next-revision)
                         :dao.nao.wgpu/op :dao.nao.wgpu/program
                         :dao.nao.wgpu/wgsl wgsl :dao.nao.wgpu/digest (jing/blake3 wgsl)
                         :dao.nao.wgpu/bindings bindings :dao.nao.wgpu/vertex [])
          output (assoc (envelope :rgb 4) :dao.nao.wgpu/op :dao.nao.wgpu/resource
                        :dao.nao.wgpu/action :put :dao.nao.wgpu/kind :texture
                        :dao.nao.wgpu/format :rgba8unorm :dao.nao.wgpu/extent [2 2 1]
                        :dao.nao.wgpu/usage #{:storage-binding})
          pass {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1
                :dao.nao.wgpu/request [5 0]
                :dao.nao.wgpu/steps
                [{:kind :compute
                  :ops [{:program :convert :entry "compute_main" :dispatch [1 1 1]
                         :bind {[0 0] {:resource :luma :generation 1 :revision [1 0]}
                                [0 1] {:resource :chroma :generation 2 :revision [1 0]}
                                [0 3] {:resource :rgb :generation 3
                                       :dao.nao.wgpu/expected-revision [1 0]
                                       :dao.nao.wgpu/next-revision [2 0]}}}]}]}
          ready (-> (boundary/open :device 1 {:imports {:frame {:valid? true :bytes [65536 0]
                                                                :planes {:luma (provider :luma)
                                                                         :chroma (provider :chroma)}}}})
                    (settle luma 1) (settle chroma 2) (settle program 3) (settle output 4))
          [pending result] (boundary/append! ready pass)]
      (is (command/valid? luma))
      (is (command/valid? chroma))
      (is (= {:bytes-per-row 4 :rows-per-image 1} (:dao.nao.wgpu/layout chroma)))
      (is (= (if (= storage :p010) :uint :float) (get-in bindings [1 3 :sample])))
      (is (= #{[1 1] [1 2]} (get-in ready [:leases :frame :backings])))
      (is (= [:dispatch] (mapv :effect (:effects result))))
      (is (every? (get-in pending [:pending [5 0] :pins]) [[1 1] [1 2] [1 3]])))))


(deftest shader-stage-bindings
  (is (= [[[0 0] :texture #{:fragment} {:sample :float :dim :2d}]
          [[0 1] :texture #{:fragment} {:sample :float :dim :2d}]
          [[0 2] :texture #{:fragment} {:sample :float :dim :2d}]]
         (shader/bindings :nv12 :fragment true)))
  (is (thrown? #?(:cljd Object :cljs cljs.core.ExceptionInfo :default Exception)
               (shader/sdr-wgsl :p010 (assoc descriptor :transfer :pq)))))
