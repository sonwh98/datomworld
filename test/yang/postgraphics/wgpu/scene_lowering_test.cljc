(ns yang.postgraphics.wgpu.scene-lowering-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [dao.gltf :as gltf]
            [dao.host.bytes :as bytes]
            [dao.nao.wgpu.command :as command]
            [yang.postgraphics.wgpu.scene :as scene]
            #?@(:cljd []
                :clj [[dao.nao.wgpu.mock :as mock]])))


(def ^:private sample-primitive
  {:attributes {:position [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]]
                :normal [[0.0 0.0 1.0] [0.0 0.0 1.0] [0.0 0.0 1.0]]
                :uv/set0 [[0.0 0.0] [1.0 0.0] [0.0 1.0]]
                :skin/indices [[0 0 0 0] [0 0 0 0] [0 0 0 0]]
                :skin/weights [[1.0 0.0 0.0 0.0] [1.0 0.0 0.0 0.0] [1.0 0.0 0.0 0.0]]}
   :indices [0 1 2]
   :morph-targets [{:position [[0.0 0.5 0.0] [0.0 0.5 0.0] [0.0 0.5 0.0]]}]})


(deftest pack-buffers-layout-and-sizes
  (testing "pack-joint-matrices emits 128 bytes per joint (pose + normal)"
    (let [bs (scene/pack-joint-matrices [(scene/identity-mat4)
                                         (scene/mat4-translation [1.0 2.0 3.0])])]
      (is (bytes/bytes? bs))
      (is (= 256 (bytes/length bs)))))

  (testing "pack-instance-transforms emits 64 bytes per instance"
    (let [bs (scene/pack-instance-transforms [(scene/identity-mat4)
                                              {:transform (scene/mat4-translation [3.0 0.0 0.0])}
                                              (scene/mat4-scale [2.0 2.0 2.0])])]
      (is (= 192 (bytes/length bs)))))

  (testing "pack-prototype-mesh emits 56-byte vertex stride, 12-byte morph stride, 4-byte aligned indices"
    (let [packed (scene/pack-prototype-mesh sample-primitive)]
      (is (= (* 3 56) (bytes/length (:vertex-bytes packed))))
      (is (= (* 3 12) (bytes/length (:morph-bytes packed))))
      ;; 3 u16 indices = 6 bytes -> padded to 8 bytes
      (is (= 8 (bytes/length (:index-bytes packed))))
      (is (= :uint16 (:index-format packed)))
      (is (= 3 (:index-count packed))))))


(deftest lower-prototype-draw-canonical-commands-and-sharing
  (testing "single instanced draw with skin + morph produces valid canonical commands"
    (let [res (scene/lower-prototype-draw
                {:epoch 1
                 :request-start 1
                 :id-prefix "unit"
                 :primitive sample-primitive
                 :skin-matrices [(scene/identity-mat4)]
                 :morph-weight 0.35
                 :instances [(scene/identity-mat4)
                             (scene/mat4-translation [1.0 0.0 0.0])
                             (scene/mat4-translation [2.0 0.0 0.0])]})
          cmds (:commands res)
          pass (last cmds)
          draw-op (get-in pass [:dao.nao.wgpu/steps 0 :ops 0])]
      (is (= 3 (:instance-count res)))
      (is (= 3 (:index-count res)))
      (is (every? command/valid? cmds))
      (is (= {:indexed? true :count 3 :instances 3} (:draw draw-op)))
      (is (= 3 (count (:vertices draw-op))))))

  (testing "shared-prototype reuses geometry buffers without re-uploading"
    (let [first-draw (scene/lower-prototype-draw
                       {:epoch 1 :request-start 1 :id-prefix "first"
                        :primitive sample-primitive})
          second-draw (scene/lower-prototype-draw
                        {:epoch 1
                         :request-start (:next-request first-draw)
                         :id-prefix "second"
                         :primitive sample-primitive
                         :shared-prototype (:prototype-refs first-draw)
                         :program-id (:program-id first-draw)
                         :emit-program? false
                         :instances [(scene/mat4-translation [5.0 0.0 0.0])]})
          first-puts (filter #(= :dao.nao.wgpu/resource (:dao.nao.wgpu/op %)) (:commands first-draw))
          second-puts (filter #(= :dao.nao.wgpu/resource (:dao.nao.wgpu/op %)) (:commands second-draw))]
      ;; First uploads 6 buffers (vertices, morph, indices, camera, joints, instances);
      ;; Second uploads only 3 per-draw buffers (camera, joints, instances).
      (is (= 6 (count first-puts)))
      (is (= 3 (count second-puts)))
      (is (every? command/valid? (:commands second-draw))))))


(deftest lower-gltf-scene-from-admitted-asset
  (let [doc {:asset {:version "2.0"}
             :nodes [{:name "J0"}
                     {:name "InstA" :mesh 0 :skin 0 :weights [0.25]}
                     {:name "InstB" :mesh 0 :skin 0 :weights [0.75]}]
             :meshes [{:name "Proto"
                       :primitives [{:attributes {:POSITION 0 :NORMAL 1 :JOINTS_0 2 :WEIGHTS_0 3}
                                     :indices 4
                                     :targets [{:POSITION 5}]}]}]
             :skins [{:name "Rig" :joints [0] :inverseBindMatrices 6}]
             :accessors [{:componentType 5126 :type "VEC3" :count 3
                          :data [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]]}
                         {:componentType 5126 :type "VEC3" :count 3
                          :data [[0.0 0.0 1.0] [0.0 0.0 1.0] [0.0 0.0 1.0]]}
                         {:componentType 5123 :type "VEC4" :count 3
                          :data [[0 0 0 0] [0 0 0 0] [0 0 0 0]]}
                         {:componentType 5126 :type "VEC4" :count 3
                          :data [[1.0 0.0 0.0 0.0] [1.0 0.0 0.0 0.0] [1.0 0.0 0.0 0.0]]}
                         {:componentType 5123 :type "SCALAR" :count 3 :data [0 1 2]}
                         {:componentType 5126 :type "VEC3" :count 3
                          :data [[0.0 0.5 0.0] [0.0 0.5 0.0] [0.0 0.5 0.0]]}
                         {:componentType 5126 :type "MAT4" :count 1 :data [gltf/identity-mat4]}]}
        asset (gltf/admit! doc {})
        evaled (gltf/evaluate asset nil {:tick 0})
        lowered (scene/lower-gltf-scene asset evaled {:epoch 1 :request-start 1})
        pass-cmds (filter #(= :dao.nao.wgpu/pass (:dao.nao.wgpu/op %)) (:commands lowered))]
    ;; Prototype 0 is shared across InstA and InstB -> uploaded only once!
    (is (= 1 (:prototypes-uploaded lowered)))
    (is (= 2 (count (:draws lowered))))
    ;; Both draws are batched into a single render pass so earlier geometry is never cleared
    (is (= 1 (count pass-cmds)))
    (is (= 2 (count (get-in (first pass-cmds) [:dao.nao.wgpu/steps 0 :ops]))))
    (is (every? command/valid? (:commands lowered)))))


(deftest lower-gltf-scene-preserves-multi-primitive-and-node-transforms
  (testing "all primitives of a mesh node are lowered and unskinned node transform is used"
    (let [doc {:asset {:version "2.0"}
               :nodes [{:name "Root" :translation [3.0 0.0 0.0] :children [1]}
                       {:name "Multi" :translation [0.0 4.0 0.0] :mesh 0}]
               :meshes [{:name "M"
                         :primitives [{:attributes {:POSITION 0} :indices 1}
                                      {:attributes {:POSITION 2} :indices 1}]}]
               :accessors [{:componentType 5126 :type "VEC3" :count 3
                            :data [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]]}
                           {:componentType 5123 :type "SCALAR" :count 3 :data [0 1 2]}
                           {:componentType 5126 :type "VEC3" :count 3
                            :data [[2.0 0.0 0.0] [3.0 0.0 0.0] [2.0 1.0 0.0]]}]}
          asset (gltf/admit! doc {})
          evaled (gltf/evaluate asset nil {:tick 0})
          lowered (scene/lower-gltf-scene asset evaled {:epoch 1 :request-start 1})
          pass-cmds (filter #(= :dao.nao.wgpu/pass (:dao.nao.wgpu/op %)) (:commands lowered))
          inst-put (first (filter #(= :gltf-n1-p0/instances (:dao.nao.wgpu/id %)) (:commands lowered)))
          inst-bytes (:dao.nao.wgpu/data inst-put)]
      (is (= 2 (:prototypes-uploaded lowered)))
      (is (= 2 (count (:draws lowered))))
      (is (= [0 1] (mapv :primitive-index (:draws lowered))))
      (is (= 1 (count pass-cmds)))
      (is (= 2 (count (get-in (first pass-cmds) [:dao.nao.wgpu/steps 0 :ops]))))
      (is (every? command/valid? (:commands lowered)))
      ;; Column 3 (translation) at byte offsets 48, 52, 56 must be [3.0 4.0 0.0]
      (is (= 3.0 (double (gltf/decode-f32-le inst-bytes 48))))
      (is (= 4.0 (double (gltf/decode-f32-le inst-bytes 52))))
      (is (= 0.0 (double (gltf/decode-f32-le inst-bytes 56))))))

  (testing "primitives exceeding max-morph-targets are explicitly refused"
    (let [two-morph-prim (assoc sample-primitive
                                :morph-targets [{:position [[0.0 0.5 0.0] [0.0 0.5 0.0] [0.0 0.5 0.0]]}
                                                {:position [[0.5 0.0 0.0] [0.5 0.0 0.0] [0.5 0.0 0.0]]}])
          caught (try
                   (scene/pack-prototype-mesh two-morph-prim)
                   nil
                   (catch #?(:cljd Object :cljs :default :default Exception) e e))]
      (is (some? caught))
      (is (= :unsupported-morph-target-count (:dao.postgraphics/reason (ex-data caught))))))

  (testing "lower-prototype-draw supports :load to preserve color/depth across passes"
    (let [res (scene/lower-prototype-draw
                {:epoch 1
                 :request-start 1
                 :id-prefix "preserve"
                 :primitive sample-primitive
                 :color-load :load
                 :depth-target {:resource :scene/depth :generation 1}
                 :depth-load :load})
          pass (last (:commands res))
          step (get-in pass [:dao.nao.wgpu/steps 0])]
      (is (= :load (get-in step [:colors 0 :load])))
      (is (not (contains? (get-in step [:colors 0]) :clear)))
      (is (= :load (get-in step [:depth-stencil :depth-load])))
      (is (not (contains? (:depth-stencil step) :depth-clear)))
      (is (every? command/valid? (:commands res)))))

  (testing "WGSL shader uses inverse-transpose (cofactors) and normalize for instance normals"
    (let [wgsl (scene/skin-morph-instanced-wgsl)]
      (is (str/includes? wgsl "cross(c1, c2)"))
      (is (str/includes? wgsl "inv_t * skinned_n"))
      (is (str/includes? wgsl "normalize(inv_t * skinned_n)")))))


(deftest writable-attachment-targets-strip-read-revision
  (let [color-ref {:resource :test/color :generation 1 :revision [1 0]}
        depth-ref {:resource :test/depth :generation 1 :revision [1 0]}]
    (testing "lower-prototype-draw strips :revision on writable color/depth attachment targets"
      (let [res (scene/lower-prototype-draw
                  {:epoch 1
                   :request-start 1
                   :id-prefix "read-ref-att"
                   :primitive sample-primitive
                   :color-target color-ref
                   :depth-target depth-ref})
            step (get-in (last (:commands res)) [:dao.nao.wgpu/steps 0])
            color-target (get-in step [:colors 0 :target])
            depth-target (get-in step [:depth-stencil :target])]
        (is (every? command/valid? (:commands res)))
        (is (not (contains? color-target :revision)))
        (is (= [1 0] (:dao.nao.wgpu/expected-revision color-target)))
        (is (= [2 0] (:dao.nao.wgpu/next-revision color-target)))
        (is (not (contains? depth-target :revision)))
        (is (= [1 0] (:dao.nao.wgpu/expected-revision depth-target)))
        (is (= [2 0] (:dao.nao.wgpu/next-revision depth-target)))))

    (testing "lower-gltf-scene strips :revision on writable color/depth attachment targets"
      (let [doc {:asset {:version "2.0"}
                 :nodes [{:name "Tri" :mesh 0}]
                 :meshes [{:name "M"
                           :primitives [{:attributes {:POSITION 0} :indices 1}]}]
                 :accessors [{:componentType 5126 :type "VEC3" :count 3
                              :data [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]]}
                             {:componentType 5123 :type "SCALAR" :count 3 :data [0 1 2]}]}
            asset (gltf/admit! doc {})
            evaled (gltf/evaluate asset nil {:tick 0})
            res (scene/lower-gltf-scene
                  asset evaled
                  {:epoch 1
                   :request-start 1
                   :color-target color-ref
                   :depth-target depth-ref})
            step (get-in (last (:commands res)) [:dao.nao.wgpu/steps 0])
            color-target (get-in step [:colors 0 :target])
            depth-target (get-in step [:depth-stencil :target])]
        (is (every? command/valid? (:commands res)))
        (is (not (contains? color-target :revision)))
        (is (= [1 0] (:dao.nao.wgpu/expected-revision color-target)))
        (is (= [2 0] (:dao.nao.wgpu/next-revision color-target)))
        (is (not (contains? depth-target :revision)))
        (is (= [1 0] (:dao.nao.wgpu/expected-revision depth-target)))
        (is (= [2 0] (:dao.nao.wgpu/next-revision depth-target)))))))


(deftest appearance-culling-negative-scale-and-diagnostics
  (let [doc {:asset {:version "2.0"}
             :nodes [{:name "DoubleSided" :mesh 0 :translation [0.0 0.0 0.0]}
                     {:name "Mirrored" :mesh 1 :scale [-1.0 1.0 1.0]}]
             :meshes [{:name "TwoSidedMesh"
                       :primitives [{:attributes {:POSITION 0} :indices 1 :material 0}]}
                      {:name "SingleSidedMesh"
                       :primitives [{:attributes {:POSITION 0} :indices 1 :material 1}]}]
             :materials [{:name "Leaf" :doubleSided true :alphaMode "MASK" :alphaCutoff 0.5
                          :pbrMetallicRoughness {:baseColorFactor [0.2 0.8 0.2 1.0]}}
                         {:name "Armor" :doubleSided false
                          :pbrMetallicRoughness {:baseColorFactor [0.8 0.8 0.8 1.0]
                                                 :metallicFactor 0.9 :roughnessFactor 0.2}}]
             :accessors [{:componentType 5126 :type "VEC3" :count 3
                          :data [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]]}
                         {:componentType 5123 :type "SCALAR" :count 3 :data [0 1 2]}]}
        asset (gltf/admit! doc {})
        evaled (gltf/evaluate asset nil {:tick 0})
        lowered (scene/lower-gltf-scene asset evaled {:epoch 1 :request-start 1})
        pass (last (:commands lowered))
        ops (get-in pass [:dao.nao.wgpu/steps 0 :ops])]
    (is (= :none (get-in ops [0 :state :cull])))
    (is (= :ccw (get-in ops [0 :state :front-face])))
    (is (= :back (get-in ops [1 :state :cull])))
    (is (= :cw (get-in ops [1 :state :front-face])))
    (is (= 2 (count (:diagnostics lowered))))
    (is (every? #(= :material-appearance-approximated (:reason %)) (:diagnostics lowered)))
    (is (= :mask (get-in (:diagnostics lowered) [0 :evidence :alpha-mode])))
    (is (every? command/valid? (:commands lowered))))

  (testing "mixed positive and negative determinant instances emit :mixed-instance-winding diagnostic"
    (let [res (scene/lower-prototype-draw
                {:epoch 1 :request-start 1 :id-prefix "mixed"
                 :primitive sample-primitive
                 :instances [(scene/identity-mat4) (scene/mat4-scale [-1.0 1.0 1.0])]})]
      (is (some #(= :mixed-instance-winding (:reason %)) (:diagnostics res)))
      (is (every? command/valid? (:commands res))))))


#?(:cljd nil
   :clj
   (deftest two-frame-same-device-replay-threads-versions
     (let [doc {:asset {:version "2.0"}
                :nodes [{:name "J0"}
                        {:name "Tri" :mesh 0 :skin 0 :weights [0.2]}]
                :meshes [{:name "M"
                          :primitives [{:attributes {:POSITION 0 :NORMAL 1 :JOINTS_0 2 :WEIGHTS_0 3}
                                        :indices 4
                                        :targets [{:POSITION 5}]}]}]
                :skins [{:name "Rig" :joints [0] :inverseBindMatrices 6}]
                :animations [{:name "Anim"
                              :samplers [{:input 7 :interpolation "LINEAR" :output 8}]
                              :channels [{:sampler 0 :target {:node 0 :path "translation"}}]}]
                :accessors [{:componentType 5126 :type "VEC3" :count 3 :data [[0 0 0] [1 0 0] [0 1 0]]}
                            {:componentType 5126 :type "VEC3" :count 3 :data [[0 0 1] [0 0 1] [0 0 1]]}
                            {:componentType 5123 :type "VEC4" :count 3 :data [[0 0 0 0] [0 0 0 0] [0 0 0 0]]}
                            {:componentType 5126 :type "VEC4" :count 3 :data [[1 0 0 0] [1 0 0 0] [1 0 0 0]]}
                            {:componentType 5123 :type "SCALAR" :count 3 :data [0 1 2]}
                            {:componentType 5126 :type "VEC3" :count 3 :data [[0 0.5 0] [0 0.5 0] [0 0.5 0]]}
                            {:componentType 5126 :type "MAT4" :count 1 :data [gltf/identity-mat4]}
                            {:componentType 5126 :type "SCALAR" :count 2 :data [0.0 1.0]}
                            {:componentType 5126 :type "VEC3" :count 2 :data [[0 0 0] [2 0 0]]}]}
           asset (gltf/admit! doc {})
           eval1 (gltf/evaluate asset :animation/anim {:tick 0 :hz 10})
           eval2 (gltf/evaluate asset :animation/anim {:tick 5 :hz 10})
           color-put {:dao.nao.wgpu/op :dao.nao.wgpu/resource
                      :dao.nao.wgpu/action :put
                      :dao.nao.wgpu/epoch 1
                      :dao.nao.wgpu/request [1 0]
                      :dao.nao.wgpu/id :scene/color
                      :dao.nao.wgpu/kind :texture
                      :dao.nao.wgpu/format :rgba8unorm
                      :dao.nao.wgpu/extent [64 64 1]
                      :dao.nao.wgpu/usage #{:render-attachment :copy-src}
                      :dao.nao.wgpu/next-revision [1 0]}
           depth-put {:dao.nao.wgpu/op :dao.nao.wgpu/resource
                      :dao.nao.wgpu/action :put
                      :dao.nao.wgpu/epoch 1
                      :dao.nao.wgpu/request [2 0]
                      :dao.nao.wgpu/id :scene/depth
                      :dao.nao.wgpu/kind :texture
                      :dao.nao.wgpu/format :depth32float
                      :dao.nao.wgpu/extent [64 64 1]
                      :dao.nao.wgpu/usage #{:render-attachment}
                      :dao.nao.wgpu/next-revision [1 0]}
           f1 (scene/lower-gltf-scene
                asset eval1
                {:epoch 1
                 :request-start 3
                 :generation-start 3
                 :color-target {:resource :scene/color :generation 1}
                 :depth-target {:resource :scene/depth :generation 2}})
           f2 (scene/lower-gltf-scene
                asset eval2
                {:epoch 1
                 :request-start (:next-request f1)
                 :generation-start (:next-generation f1)
                 :resource-versions (:resource-versions f1)
                 :color-target {:resource :scene/color :generation 1}
                 :depth-target {:resource :scene/depth :generation 2}})
           f2-puts (filter #(= :dao.nao.wgpu/resource (:dao.nao.wgpu/op %)) (:commands f2))
           f2-pass (last (:commands f2))
           f2-op (get-in f2-pass [:dao.nao.wgpu/steps 0 :ops 0])
           cmds1 (into [color-put depth-put] (:commands f1))
           r1 (mock/replay (mock/open 1) cmds1)
           r2 (mock/replay (:mock r1) (:commands f2))
           refusals (filter (fn [entry]
                              (some #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %))
                                    (:facts entry)))
                            (into (:trace r1) (:trace r2)))]
       (is (every? command/valid? cmds1))
       (is (every? command/valid? (:commands f2)))
       (is (every? #(= [1 0] (:dao.nao.wgpu/expected-revision %)) f2-puts))
       (is (every? #(= [2 0] (:dao.nao.wgpu/next-revision %)) f2-puts))
       (is (every? #(some? (:dao.nao.wgpu/generation %)) f2-puts))
       (is (= [2 0] (get-in f2-op [:vertices 0 :revision])))
       (is (= [2 0] (get-in f2-op [:bind [0 0] :revision])))
       (is (= [2 0] (get-in f2-pass [:dao.nao.wgpu/steps 0 :colors 0 :target :dao.nao.wgpu/expected-revision])))
       (is (= [3 0] (get-in f2-pass [:dao.nao.wgpu/steps 0 :colors 0 :target :dao.nao.wgpu/next-revision])))
       (is (empty? refusals) (str "unexpected multi-frame refusals: " (pr-str refusals)))
       (is (zero? (:in-flight (:accounting r2))))
       (is (= [(+ (count cmds1) (count (:commands f2))) 0] (:prefix (:accounting r2)))))))
