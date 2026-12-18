(ns dao.nao.wgpu.command-test
  (:require [clojure.test :refer [deftest is]]
            [dao.host.bytes :as bytes]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]))

(def texture
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource
   :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [1 0]
   :dao.nao.wgpu/action :put :dao.nao.wgpu/id :tex/color
   :dao.nao.wgpu/kind :texture :dao.nao.wgpu/extent [1 1 1]
   :dao.nao.wgpu/format :rgba8unorm :dao.nao.wgpu/usage #{:copy-src :copy-dst}
   :dao.nao.wgpu/next-revision [1 0]
   :dao.nao.wgpu/data "AAAAAA=="
   :dao.nao.wgpu/layout {:bytes-per-row 4 :rows-per-image 1}})

(deftest canonical-command-bytes
  (let [payload (bytes/from-vector [0 0 0 0])
        explicit (-> (into {} (reverse (seq texture)))
                     (assoc :dao.nao.wgpu/mips 1 :dao.nao.wgpu/samples 1
                            :dao.nao.wgpu/data payload))
        sealed (command/normalize explicit)]
    (bytes/set! payload 0 255)
    (is (= "AAAAAA==" (:dao.nao.wgpu/data sealed)))
    (is (bytes/equal? (command/canonical-bytes texture)
                     (command/canonical-bytes sealed)))
    (is (= "9c21b2f2e5b01295849f12909a93f95c2a34b9639278a594013e210d84f50105"
           (jing/blake3-bytes (command/canonical-bytes sealed))))))

(deftest closed-envelope
  (is (command/valid? texture))
  (doseq [bad [(assoc texture :passes [])
               (assoc texture :dao.nao.wgpu/request 1)
               (assoc texture :dao.nao.wgpu/epoch 4294967296)
               (assoc texture :dao.nao.wgpu/samples 2)
               (assoc texture :dao.nao.wgpu/data "____")
               (assoc texture :dao.nao.wgpu/usage #{:indirect})]]
    (is (false? (command/valid? bad)))))

(deftest ordered-copy-steps
  (let [ref {:resource :buf/in :generation 1 :revision [1 0]
             :offset [0 0] :size [4 0]}
        dst (-> ref
                (dissoc :revision)
                (assoc :resource :buf/out :dao.nao.wgpu/expected-revision [1 0]
                       :dao.nao.wgpu/next-revision [2 0]))
        copy {:kind :copy :op :buffer-to-buffer :source ref :destination dst}
        c {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [1 0]
           :dao.nao.wgpu/steps [copy]}]
    (is (command/valid? c))
    (is (false? (command/valid? (assoc-in c [:dao.nao.wgpu/steps 0 :op] :indirect))))
    (is (false? (command/valid? (assoc-in c [:dao.nao.wgpu/steps 0 :source :offset] 0))))))

(deftest canonical-render-numbers
  (let [render {:dao.nao.wgpu/op :dao.nao.wgpu/pass
                :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [0 1]
                :dao.nao.wgpu/steps [{:kind :render :ops []
                                     :colors [{:target :surface :load :clear :store :store
                                               :clear [0 0 1 0.5]}]}]}
        alternate (assoc-in render [:dao.nao.wgpu/steps 0 :colors 0 :clear]
                            [-0.0 0.0 1.0 0.5])]
    (is (bytes/equal? (command/canonical-bytes render)
                     (command/canonical-bytes alternate)))))

(def render-golden
  {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 7 :dao.nao.wgpu/request [0 1]
   :dao.nao.wgpu/surface {:slot :main :generation 4} :dao.nao.wgpu/present? true :dao.nao.wgpu/attempt :frame/one
   :dao.nao.wgpu/uploads [{:resource :buf/uniform :generation 2 :dao.nao.wgpu/expected-revision [1 0]
                :dao.nao.wgpu/next-revision [2 0] :offset [256 0] :data "AQIDBA=="}]
   :dao.nao.wgpu/steps [{:kind :render :colors [{:target :surface :load :clear :clear [0 0 0 1] :store :store}]
              :ops [{:program :scene/mesh :entry {:vertex "vs" :fragment "fs"}
                     :state {:topology :triangle-list :multisample {:count 1}}
                     :bind {[0 0] {:resource :buf/uniform :generation 2 :revision [2 0]}}
                     :dao.nao.wgpu/stencil-reference 3 :draw {:count 3}}]}]})

(def golden-commands
  (let [code "@compute @workgroup_size(1) fn main() {}"
        resource {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/epoch 7 :dao.nao.wgpu/request [4294967295 0]
                  :dao.nao.wgpu/action :put :dao.nao.wgpu/id :lease/image :dao.nao.wgpu/kind :import
                  :dao.nao.wgpu/lease [:camera/main 7] :dao.nao.wgpu/extent [26 10 1] :dao.nao.wgpu/format :rgba8unorm
                  :dao.nao.wgpu/next-revision [1 0]}]
    {:import resource
     :program {:dao.nao.wgpu/op :dao.nao.wgpu/program :dao.nao.wgpu/epoch 7 :dao.nao.wgpu/request [1 1]
               :dao.nao.wgpu/id :scene/compute :dao.nao.wgpu/wgsl code :dao.nao.wgpu/digest (jing/blake3 code)
               :dao.nao.wgpu/bindings [] :dao.nao.wgpu/vertex []}
     :pass render-golden
     :readback {:dao.nao.wgpu/op :dao.nao.wgpu/readback :dao.nao.wgpu/epoch 7 :dao.nao.wgpu/request [2 1]
                :dao.nao.wgpu/source {:resource :texture/out :generation 5 :revision [4 0] :rect [0 0 4 2]}
                :dao.nao.wgpu/format :rgba8unorm}
     :surface {:dao.nao.wgpu/op :dao.nao.wgpu/surface :dao.nao.wgpu/epoch 7 :dao.nao.wgpu/request [3 1]
               :dao.nao.wgpu/action :configure :dao.nao.wgpu/slot :main :dao.nao.wgpu/generation 4 :dao.nao.wgpu/extent [640 360]
               :dao.nao.wgpu/format :bgra8unorm :dao.nao.wgpu/alpha :premultiplied :dao.nao.wgpu/transfer :srgb}}))

(deftest command-variant-goldens-and-provider-token
  (doseq [[kind command] golden-commands]
    (is (= (get {:import "25243e77dba9520f928f45c8dddc74a9ffdd2099c1add5e77a56b74f9a54b28d"
                 :program "d17db559e847358a273dd4b0017bb06f8f1b481802c796e36b9cd24152dd053e"
                 :pass "a3d82010bea09fb22cc8d2c4394f6d179e05bdda8751c4769b353ec817a072b4"
                 :readback "915d0d69f568a2a10685f46e89b2a2005bd9fb5874e837d9822ddbd4036cfc04"
                 :surface "5c15600dfd6f6ecdae23a3a35e165f06482bddd787b49dd2ca0f2b08be2ab70c"} kind)
           (jing/blake3-bytes (command/canonical-bytes command))) (name kind)))
  (let [import (:import golden-commands)
        reverse-order (into {} (reverse (seq import)))]
    (is (bytes/equal? (command/canonical-bytes import) (command/canonical-bytes reverse-order)))
    (is (not (bytes/equal? (command/canonical-bytes import)
                          (command/canonical-bytes (assoc import :dao.nao.wgpu/lease [:camera/other 7])))))))
