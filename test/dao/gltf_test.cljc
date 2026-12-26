(ns dao.gltf-test
  (:require [clojure.test :refer [deftest is testing]]
            [dao.gltf :as gltf]
            [dao.host.bytes :as bytes]
            [yang.postgraphics.wgpu.scene :as scene]
            #?@(:cljd []
                :clj [[clojure.edn :as edn]
                      [clojure.java.io :as io]
                      [dao.nao.wgpu.command :as command]
                      [dao.nao.wgpu.mock :as mock]]))
  #?@(:cljd []
      :clj [(:import [java.nio.file Files])]))


;; =============================================================================
;; Helpers
;; =============================================================================

(defn- close?
  [a b tol]
  (<= (scene/mabs (- (double a) (double b))) (double tol)))


(defn- vec-close?
  [a b tol]
  (and (= (count a) (count b))
       (every? true? (map #(close? %1 %2 tol) a b))))


(defn- make-bytes
  "Concatenate vectors of byte values into a host byte array."
  [& byte-vecs]
  (bytes/from-vector (vec (apply concat byte-vecs))))


(defn- u16-bytes
  [xs]
  (vec (mapcat (fn [v] [(mod v 256) (mod (quot v 256) 256)]) xs)))


(defn- f32-bytes
  [xs]
  (bytes/to-vector (scene/pack-f32-bytes xs)))


(defn- minimal-skinned-doc
  "A valid minimal 1-triangle skinned + morphed + animated glTF 2.0 document
   with inline :data accessors so individual fields can be mutated cleanly
   for admission negative tests."
  []
  {:asset {:version "2.0"}
   :scene 0
   :scenes [{:name "TestScene" :nodes [0 2]}]
   :nodes [{:name "RootJoint"
            :translation [0.0 0.0 0.0]
            :rotation [0.0 0.0 0.0 1.0]
            :scale [1.0 1.0 1.0]
            :children [1]}
           {:name "ChildJoint"
            :translation [0.0 1.0 0.0]
            :rotation [0.0 0.0 0.0 1.0]
            :scale [1.0 1.0 1.0]}
           {:name "TriMesh"
            :mesh 0
            :skin 0
            :weights [0.5]}]
   :meshes [{:name "Tri"
             :primitives [{:attributes {:POSITION 0
                                        :NORMAL 1
                                        :JOINTS_0 2
                                        :WEIGHTS_0 3}
                           :indices 4
                           :material 0
                           :mode 4
                           :targets [{:POSITION 5}]}]}]
   :skins [{:name "TestRig"
            :joints [0 1]
            :inverseBindMatrices 6
            :skeleton 0}]
   :materials [{:name "Mat0"
                :pbrMetallicRoughness {:baseColorFactor [0.8 0.2 0.1 1.0]
                                       :metallicFactor 0.2
                                       :roughnessFactor 0.6}
                :alphaMode "OPAQUE"
                :doubleSided false}]
   :animations [{:name "Move"
                 :samplers [{:input 7 :interpolation "LINEAR" :output 8}
                            {:input 7 :interpolation "STEP" :output 9}]
                 :channels [{:sampler 0 :target {:node 1 :path "translation"}}
                            {:sampler 1 :target {:node 2 :path "weights"}}]}]
   :accessors [;; 0: POSITION (3 verts)
               {:componentType 5126 :type "VEC3" :count 3
                :min [0.0 0.0 0.0] :max [1.0 1.0 0.0]
                :data [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]]}
               ;; 1: NORMAL
               {:componentType 5126 :type "VEC3" :count 3
                :data [[0.0 0.0 1.0] [0.0 0.0 1.0] [0.0 0.0 1.0]]}
               ;; 2: JOINTS_0
               {:componentType 5123 :type "VEC4" :count 3
                :data [[0 1 0 0] [0 1 0 0] [1 0 0 0]]}
               ;; 3: WEIGHTS_0
               {:componentType 5126 :type "VEC4" :count 3
                :data [[0.5 0.5 0.0 0.0] [0.25 0.75 0.0 0.0] [1.0 0.0 0.0 0.0]]}
               ;; 4: INDICES
               {:componentType 5123 :type "SCALAR" :count 3
                :data [0 1 2]}
               ;; 5: MORPH POSITION DELTA
               {:componentType 5126 :type "VEC3" :count 3
                :data [[0.0 1.0 0.0] [0.0 1.0 0.0] [0.0 1.0 0.0]]}
               ;; 6: INVERSE BIND MATRICES (2 joints)
               {:componentType 5126 :type "MAT4" :count 2
                :data [gltf/identity-mat4
                       [1.0 0.0 0.0 0.0
                        0.0 1.0 0.0 0.0
                        0.0 0.0 1.0 0.0
                        0.0 -1.0 0.0 1.0]]}
               ;; 7: ANIM TIMES (2 keys: 0.0s, 1.0s)
               {:componentType 5126 :type "SCALAR" :count 2
                :data [0.0 1.0]}
               ;; 8: ANIM TRANSLATION OUTPUT
               {:componentType 5126 :type "VEC3" :count 2
                :data [[0.0 1.0 0.0] [2.0 1.0 0.0]]}
               ;; 9: ANIM WEIGHTS OUTPUT
               {:componentType 5126 :type "SCALAR" :count 2
                :data [0.0 1.0]}]})


;; =============================================================================
;; Admission positive tests
;; =============================================================================

(deftest admit-valid-minimal-document
  (let [res (gltf/admit (minimal-skinned-doc) {})]
    (is (= :ok (:status res)))
    (let [asset (:asset res)]
      (is (= 3 (count (:nodes asset))))
      (is (= 1 (count (:prototypes asset))))
      (is (= 1 (count (:rigs asset))))
      (is (= 1 (count (:tracks asset))))
      (is (= 1 (count (:materials asset))))
      (is (= :mesh/tri (get-in asset [:prototypes 0 :mesh/id])))
      (is (= :rig/test-rig (get-in asset [:rigs 0 :rig/id])))
      (is (= :animation/move (get-in asset [:tracks 0 :track/id])))
      (is (= :opaque (get-in asset [:materials 0 :alpha-mode])))
      (is (= :scene/group (get-in asset [:world-prototype :roots 0 :op/kind]))))))


(deftest binary-fixture-provider-decoding
  (let [pos-bytes (f32-bytes [0.0 0.0 0.0, 1.0 0.0 0.0, 0.0 1.0 0.0])
        idx-bytes (u16-bytes [0 1 2])
        buf (make-bytes pos-bytes idx-bytes [0 0])
        doc {:asset {:version "2.0"}
             :scene 0
             :scenes [{:nodes [0]}]
             :nodes [{:name "MeshNode" :mesh 0}]
             :meshes [{:name "BinTri"
                       :primitives [{:attributes {:POSITION 0} :indices 1 :mode 4}]}]
             :accessors [{:bufferView 0 :byteOffset 0 :componentType 5126 :type "VEC3" :count 3
                          :min [0.0 0.0 0.0] :max [1.0 1.0 0.0]}
                         {:bufferView 1 :byteOffset 0 :componentType 5123 :type "SCALAR" :count 3}]
             :bufferViews [{:buffer 0 :byteOffset 0 :byteLength 36 :target 34962}
                           {:buffer 0 :byteOffset 36 :byteLength 6 :target 34963}]
             :buffers [{:uri "tri.bin" :byteLength 44}]}
        asset (gltf/admit! doc {"tri.bin" buf})]
    (is (= [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]]
           (get-in asset [:prototypes 0 :primitives 0 :attributes :position])))
    (is (= [0 1 2]
           (get-in asset [:prototypes 0 :primitives 0 :indices])))))


;; =============================================================================
;; Admission negative tests (typed refusals)
;; =============================================================================

(deftest refuse-nonfinite-values
  (testing "NaN in binary f32 buffer"
    ;; Quiet NaN in IEEE-754 f32 little-endian: 00 00 C0 7F
    (let [nan-bytes (make-bytes [0 0 192 127] (f32-bytes [0.0 0.0, 1.0 0.0 0.0, 0.0 1.0 0.0]))
          doc {:asset {:version "2.0"}
               :nodes [{:mesh 0}]
               :meshes [{:primitives [{:attributes {:POSITION 0}}]}]
               :accessors [{:bufferView 0 :byteOffset 0 :componentType 5126 :type "VEC3" :count 3}]
               :bufferViews [{:buffer 0 :byteOffset 0 :byteLength 36}]
               :buffers [{:byteLength 36}]}
          res (gltf/admit doc [nan-bytes])]
      (is (= :refused (:status res)))
      (is (= :nonfinite-value (:reason res)))))

  (testing "+Inf in binary f32 buffer"
    ;; +Inf in IEEE-754 f32 little-endian: 00 00 80 7F
    (let [inf-bytes (make-bytes [0 0 128 127] (f32-bytes [0.0 0.0, 1.0 0.0 0.0, 0.0 1.0 0.0]))
          doc {:asset {:version "2.0"}
               :nodes [{:mesh 0}]
               :meshes [{:primitives [{:attributes {:POSITION 0}}]}]
               :accessors [{:bufferView 0 :byteOffset 0 :componentType 5126 :type "VEC3" :count 3}]
               :bufferViews [{:buffer 0 :byteOffset 0 :byteLength 36}]
               :buffers [{:byteLength 36}]}
          res (gltf/admit doc [inf-bytes])]
      (is (= :refused (:status res)))
      (is (= :nonfinite-value (:reason res)))))

  (testing "NaN in inline node translation"
    (let [doc (assoc-in (minimal-skinned-doc) [:nodes 0 :translation] [##NaN 0.0 0.0])
          res (gltf/admit doc {})]
      (is (= :refused (:status res)))
      (is (= :invalid-translation (:reason res))))))


(deftest refuse-mismatched-morph-vertex-count
  (let [doc (-> (minimal-skinned-doc)
                (assoc-in [:accessors 5 :count] 2)
                (assoc-in [:accessors 5 :data] [[0.0 1.0 0.0] [0.0 1.0 0.0]]))
        res (gltf/admit doc {})]
    (is (= :refused (:status res)))
    (is (= :morph-vertex-count-mismatch (:reason res)))))


(deftest refuse-negative-and-unnormalized-skin-weights
  (testing "negative skin weight"
    (let [doc (assoc-in (minimal-skinned-doc)
                        [:accessors 3 :data 0]
                        [-0.2 1.2 0.0 0.0])
          res (gltf/admit doc {})]
      (is (= :refused (:status res)))
      (is (= :negative-skin-weight (:reason res)))))

  (testing "unnormalized skin weights (sum != 1)"
    (let [doc (assoc-in (minimal-skinned-doc)
                        [:accessors 3 :data 1]
                        [0.5 0.25 0.0 0.0])
          res (gltf/admit doc {})]
      (is (= :refused (:status res)))
      (is (= :unnormalized-skin-weights (:reason res))))))


(deftest refuse-cyclic-and-misordered-joints
  (testing "cyclic joint hierarchy"
    (let [doc (assoc-in (minimal-skinned-doc) [:nodes 1 :children] [0])
          res (gltf/admit doc {})]
      (is (= :refused (:status res)))
      (is (some #{:node-cycle :joint-cycle} (map :reason (:diagnostics res))))))

  (testing "child listed before parent in skin.joints"
    (let [doc (assoc-in (minimal-skinned-doc) [:skins 0 :joints] [1 0])
          res (gltf/admit doc {})]
      (is (= :refused (:status res)))
      (is (= :joint-parent-order (:reason res))))))


(deftest refuse-out-of-range-joint-and-vertex-indices
  (testing "out-of-range joint index in JOINTS_0"
    (let [doc (assoc-in (minimal-skinned-doc) [:accessors 2 :data 0] [0 2 0 0])
          res (gltf/admit doc {})]
      (is (= :refused (:status res)))
      (is (= :joint-index-out-of-range (:reason res)))))

  (testing "out-of-range vertex index in primitive indices"
    (let [doc (assoc-in (minimal-skinned-doc) [:accessors 4 :data] [0 1 5])
          res (gltf/admit doc {})]
      (is (= :refused (:status res)))
      (is (= :index-out-of-range (:reason res)))))

  (testing "admit! throws typed ex-info with refusal-reason"
    (let [doc (assoc-in (minimal-skinned-doc) [:accessors 2 :data 0] [0 9 0 0])
          caught (try
                   (gltf/admit! doc {})
                   nil
                   (catch #?(:cljd Object :cljs :default :default Exception) e e))]
      (is (some? caught))
      (is (= :joint-index-out-of-range (gltf/refusal-reason caught))))))


(deftest refuse-misaligned-accessor-and-bounds-violation
  (testing "misaligned FLOAT accessor at byteOffset 2"
    (let [buf (bytes/alloc 40)
          doc {:asset {:version "2.0"}
               :nodes [{:mesh 0}]
               :meshes [{:primitives [{:attributes {:POSITION 0}}]}]
               :accessors [{:bufferView 0 :byteOffset 2 :componentType 5126 :type "VEC3" :count 3}]
               :bufferViews [{:buffer 0 :byteOffset 0 :byteLength 40}]
               :buffers [{:byteLength 40}]}
          res (gltf/admit doc [buf])]
      (is (= :refused (:status res)))
      (is (= :accessor-misaligned (:reason res)))
      (is (= [:accessors 0 :byteOffset] (:node-path (first (:diagnostics res)))))))

  (testing "accessor bounds violation"
    (let [doc (assoc-in (minimal-skinned-doc) [:accessors 0 :max] [0.5 0.5 0.0])
          res (gltf/admit doc {})]
      (is (= :refused (:status res)))
      (is (= :bounds-violation (:reason res)))))

  (testing "non-monotonic animation key times"
    (let [doc (assoc-in (minimal-skinned-doc) [:accessors 7 :data] [1.0 0.5])
          res (gltf/admit doc {})]
      (is (= :refused (:status res)))
      (is (= :non-monotonic-key-times (:reason res)))))

  (testing "duplicate animation key times are refused"
    (let [doc (assoc-in (minimal-skinned-doc) [:accessors 7 :data] [0.5 0.5])
          res (gltf/admit doc {})]
      (is (= :refused (:status res)))
      (is (= :non-monotonic-key-times (:reason res)))))

  (testing "mismatched animation output cardinality is refused (prevents IndexOutOfBoundsException)"
    (let [doc (-> (minimal-skinned-doc)
                  (assoc-in [:accessors 8 :count] 1)
                  (assoc-in [:accessors 8 :data] [[0.0 1.0 0.0]]))
          res (gltf/admit doc {})]
      (is (= :refused (:status res)))
      (is (= :animation-output-count-mismatch (:reason res)))))

  (testing "mismatched CUBICSPLINE output cardinality is refused"
    (let [doc (-> (minimal-skinned-doc)
                  (assoc-in [:animations 0 :samplers 0 :interpolation] "CUBICSPLINE"))
          res (gltf/admit doc {})]
      (is (= :refused (:status res)))
      (is (= :animation-output-count-mismatch (:reason res)))))

  (testing "strict binary CUBICSPLINE refuses declared 2-element output even when bufferView holds 6 elements"
    (let [pos-bytes (f32-bytes [0.0 0.0 0.0, 1.0 0.0 0.0, 0.0 1.0 0.0])
          time-bytes (f32-bytes [0.0 1.0])
          ;; 6 VEC3 elements = 18 floats = 72 bytes in bufferView, but accessor declares :count 2
          out-bytes (f32-bytes (repeat 18 0.0))
          buf (make-bytes pos-bytes time-bytes out-bytes)
          doc {:asset {:version "2.0"}
               :nodes [{:name "AnimNode" :mesh 0}]
               :meshes [{:name "M" :primitives [{:attributes {:POSITION 0}}]}]
               :animations [{:name "Cubic"
                             :samplers [{:input 1 :interpolation "CUBICSPLINE" :output 2}]
                             :channels [{:sampler 0 :target {:node 0 :path "translation"}}]}]
               :accessors [{:bufferView 0 :byteOffset 0 :componentType 5126 :type "VEC3" :count 3}
                           {:bufferView 1 :byteOffset 0 :componentType 5126 :type "SCALAR" :count 2}
                           {:bufferView 2 :byteOffset 0 :componentType 5126 :type "VEC3" :count 2}]
               :bufferViews [{:buffer 0 :byteOffset 0 :byteLength 36}
                             {:buffer 0 :byteOffset 36 :byteLength 8}
                             {:buffer 0 :byteOffset 44 :byteLength 72}]
               :buffers [{:byteLength 116}]}
          res (gltf/admit doc [buf])]
      (is (= :refused (:status res)))
      (is (= :animation-output-count-mismatch (:reason res))))))


(deftest refuse-declared-buffer-length-overflow-and-bad-accessor-shapes
  (testing "12-byte bufferView against declared 4-byte buffer is refused even if raw bytes are larger"
    (let [raw (bytes/alloc 36)
          doc {:asset {:version "2.0"}
               :nodes [{:mesh 0}]
               :meshes [{:primitives [{:attributes {:POSITION 0}}]}]
               :accessors [{:bufferView 0 :byteOffset 0 :componentType 5126 :type "VEC3" :count 1}]
               :bufferViews [{:buffer 0 :byteOffset 0 :byteLength 12}]
               :buffers [{:byteLength 4}]}
          res (gltf/admit doc [raw])]
      (is (= :refused (:status res)))
      (is (= :buffer-view-out-of-bounds (:reason res)))))

  (testing "POSITION with wrong type (VEC2) is refused"
    (let [doc (-> (minimal-skinned-doc)
                  (assoc-in [:accessors 0] {:componentType 5126 :type "VEC2" :count 3
                                            :data [[0.0 0.0] [1.0 0.0] [0.0 1.0]]}))
          res (gltf/admit doc {})]
      (is (= :refused (:status res)))
      (is (= :invalid-accessor-shape (:reason res)))))

  (testing "JOINTS_0 with FLOAT componentType is refused"
    (let [doc (assoc-in (minimal-skinned-doc) [:accessors 2 :componentType] 5126)
          res (gltf/admit doc {})]
      (is (= :refused (:status res)))
      (is (= :invalid-accessor-shape (:reason res)))))

  (testing "WEIGHTS_0 with VEC3 type is refused"
    (let [doc (-> (minimal-skinned-doc)
                  (assoc-in [:accessors 3] {:componentType 5126 :type "VEC3" :count 3
                                            :data [[0.5 0.5 0.0] [0.5 0.5 0.0] [1.0 0.0 0.0]]}))
          res (gltf/admit doc {})]
      (is (= :refused (:status res)))
      (is (= :invalid-accessor-shape (:reason res)))))

  (testing "indices with FLOAT componentType is refused"
    (let [doc (assoc-in (minimal-skinned-doc) [:accessors 4 :componentType] 5126)
          res (gltf/admit doc {})]
      (is (= :refused (:status res)))
      (is (= :invalid-accessor-shape (:reason res))))))


;; =============================================================================
;; Morph-before-skinning, parent-order joints, and track sampling
;; =============================================================================

(deftest morph-applied-before-skinning-cpu-reference
  ;; Single joint rotating +90 deg around Z and scaling X by 2.
  ;; Base vertex p = [1, 0, 0], morph delta = [0, 2, 0], weight = 0.5 -> morphed = [1, 1, 0].
  ;; Applying skin matrix M = Rz(90) * S(2, 1, 1):
  ;;   M * [1, 1, 0] = Rz(90) * [2, 1, 0] = [-1, 2, 0].
  ;; If morph were wrongly applied AFTER skinning:
  ;;   M * [1, 0, 0] + 0.5 * [0, 2, 0] = [0, 2, 0] + [0, 1, 0] = [0, 3, 0] != [-1, 2, 0].
  (let [s (scene/msqrt 0.5)
        doc {:asset {:version "2.0"}
             :nodes [{:name "Joint0"
                      :translation [0.0 0.0 0.0]
                      :rotation [0.0 0.0 s s]
                      :scale [2.0 1.0 1.0]}
                     {:name "Mesh0" :mesh 0 :skin 0 :weights [0.5]}]
             :meshes [{:name "M"
                       :primitives [{:attributes {:POSITION 0 :NORMAL 1 :JOINTS_0 2 :WEIGHTS_0 3}
                                     :indices 4
                                     :targets [{:POSITION 5}]}]}]
             :skins [{:name "Rig" :joints [0] :inverseBindMatrices 6}]
             :accessors [{:componentType 5126 :type "VEC3" :count 3
                          :data [[1.0 0.0 0.0] [0.0 0.0 0.0] [0.0 0.0 1.0]]}
                         {:componentType 5126 :type "VEC3" :count 3
                          :data [[1.0 0.0 0.0] [0.0 1.0 0.0] [0.0 0.0 1.0]]}
                         {:componentType 5123 :type "VEC4" :count 3
                          :data [[0 0 0 0] [0 0 0 0] [0 0 0 0]]}
                         {:componentType 5126 :type "VEC4" :count 3
                          :data [[1.0 0.0 0.0 0.0] [1.0 0.0 0.0 0.0] [1.0 0.0 0.0 0.0]]}
                         {:componentType 5123 :type "SCALAR" :count 3 :data [0 1 2]}
                         {:componentType 5126 :type "VEC3" :count 3
                          :data [[0.0 2.0 0.0] [0.0 0.0 0.0] [0.0 0.0 0.0]]}
                         {:componentType 5126 :type "MAT4" :count 1 :data [gltf/identity-mat4]}]}
        asset (gltf/admit! doc {})
        evaled (gltf/evaluate asset nil {:tick 0})
        v0 (get-in evaled [:primitives 1 :vertices 0])]
    (is (vec-close? [-1.0 2.0 0.0] (:position v0) 1.0e-6))
    ;; Normal [1, 0, 0] under inverse-transpose of Rz(90)*S(2,1,1) -> [0, 0.5, 0] -> normalized [0, 1, 0]
    (is (vec-close? [0.0 1.0 0.0] (:normal v0) 1.0e-6))))


(deftest parent-order-joint-accumulation-and-track-sampling
  (let [asset (gltf/admit! (minimal-skinned-doc) {})
        ;; At tick 8 of 16 Hz (t = 0.5s):
        ;; - ChildJoint linear translation from [0 1 0] to [2 1 0] -> [1 1 0]
        ;; - TriMesh step weights from [0.0] to [1.0] -> holds [0.0] at t=0.5s
        e-mid (gltf/evaluate asset :animation/move {:tick 8 :hz 16})
        ;; At tick 16 of 16 Hz (t = 1.0s):
        ;; - ChildJoint translation -> [2 1 0], so skin-mat[1] = T(2,1,0) * T(0,-1,0) = T(2,0,0)
        ;; - TriMesh step weights -> [1.0]
        e-end (gltf/evaluate asset :animation/move {:tick 16 :hz 16})
        m1-mid (nth (first (:skin-matrices e-mid)) 1)
        m1-end (nth (first (:skin-matrices e-end)) 1)]
    (is (close? 0.5 (:time e-mid) 1.0e-9))
    (is (vec-close? [1.0 0.0 0.0] [(nth m1-mid 12) (nth m1-mid 13) (nth m1-mid 14)] 1.0e-6))
    (is (= [0.0] (get-in e-mid [:primitives 2 :morph-weights])))
    (is (vec-close? [2.0 0.0 0.0] [(nth m1-end 12) (nth m1-end 13) (nth m1-end 14)] 1.0e-6))
    (is (= [1.0] (get-in e-end [:primitives 2 :morph-weights])))))


(deftest intervening-non-joint-ancestors-and-cubic-rotation-normalization
  (testing "joint accumulation preserves intervening non-joint ancestors"
    ;; Hierarchy: NonJointRoot(T=[10,0,0]) -> Joint0(T=[0,0,0]) -> NonJointMid(T=[0,5,0]) -> Joint1(T=[0,1,0])
    (let [doc {:asset {:version "2.0"}
               :nodes [{:name "NonJointRoot" :translation [10.0 0.0 0.0] :children [1]}
                       {:name "Joint0" :translation [0.0 0.0 0.0] :children [2]}
                       {:name "NonJointMid" :translation [0.0 5.0 0.0] :children [3]}
                       {:name "Joint1" :translation [0.0 1.0 0.0]}
                       {:name "Mesh0" :mesh 0 :skin 0}]
               :meshes [{:name "M"
                         :primitives [{:attributes {:POSITION 0 :JOINTS_0 1 :WEIGHTS_0 2}
                                       :indices 3}]}]
               :skins [{:name "Rig" :joints [1 3] :inverseBindMatrices 4}]
               :accessors [{:componentType 5126 :type "VEC3" :count 3
                            :data [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]]}
                           {:componentType 5123 :type "VEC4" :count 3
                            :data [[0 0 0 0] [1 0 0 0] [1 0 0 0]]}
                           {:componentType 5126 :type "VEC4" :count 3
                            :data [[1.0 0.0 0.0 0.0] [1.0 0.0 0.0 0.0] [1.0 0.0 0.0 0.0]]}
                           {:componentType 5123 :type "SCALAR" :count 3 :data [0 1 2]}
                           {:componentType 5126 :type "MAT4" :count 2
                            :data [gltf/identity-mat4 gltf/identity-mat4]}]}
          asset (gltf/admit! doc {})
          evaled (gltf/evaluate asset nil {:tick 0})
          [m0 m1] (first (:skin-matrices evaled))]
      (is (vec-close? [10.0 0.0 0.0] [(nth m0 12) (nth m0 13) (nth m0 14)] 1.0e-6))
      (is (vec-close? [10.0 6.0 0.0] [(nth m1 12) (nth m1 13) (nth m1 14)] 1.0e-6))))

  (testing "CUBICSPLINE rotation interpolation normalizes output quaternion"
    (let [ch {:path :rotation
              :interpolation :cubic-spline
              :times [0.0 1.0]
              :in-tangents [[0.0 0.0 0.0 0.0] [0.0 0.0 2.0 0.0]]
              :values [[0.0 0.0 0.0 1.0] [0.0 0.0 1.0 0.0]]
              :out-tangents [[0.0 0.0 2.0 0.0] [0.0 0.0 0.0 0.0]]}
          q (gltf/sample-channel ch 0.5)
          qlen (scene/msqrt (reduce + 0.0 (map #(* (double %) (double %)) q)))]
      (is (= 4 (count q)))
      (is (close? 1.0 qlen 1.0e-6)))))


(deftest multi-primitive-evaluation-and-node-transforms-preserved
  (let [doc {:asset {:version "2.0"}
             :nodes [{:name "Parent" :translation [3.0 0.0 0.0] :children [1]}
                     {:name "MultiMeshNode" :translation [0.0 4.0 0.0] :mesh 0}]
             :meshes [{:name "TwoPrims"
                       :primitives [{:attributes {:POSITION 0} :indices 1}
                                    {:attributes {:POSITION 2} :indices 1}]}]
             :accessors [{:componentType 5126 :type "VEC3" :count 3
                          :data [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]]}
                         {:componentType 5123 :type "SCALAR" :count 3 :data [0 1 2]}
                         {:componentType 5126 :type "VEC3" :count 3
                          :data [[2.0 0.0 0.0] [3.0 0.0 0.0] [2.0 1.0 0.0]]}]}
        asset (gltf/admit! doc {})
        evaled (gltf/evaluate asset nil {:tick 0})
        node-eval (get-in evaled [:primitives 1])
        xf (:transform node-eval)]
    (is (= 2 (count (:primitives node-eval))))
    (is (vec-close? [0.0 0.0 0.0] (get-in node-eval [:primitives 0 :vertices 0 :position]) 1.0e-6))
    (is (vec-close? [2.0 0.0 0.0] (get-in node-eval [:primitives 1 :vertices 0 :position]) 1.0e-6))
    (is (vec-close? [3.0 4.0 0.0] [(nth xf 12) (nth xf 13) (nth xf 14)] 1.0e-6))))


(deftest mesh-default-morph-weights-and-overrides
  (let [base-doc {:asset {:version "2.0"}
                  :nodes [{:name "MeshOnlyDefault" :mesh 0}
                          {:name "NodeOverride" :mesh 0 :weights [0.25]}]
                  :meshes [{:name "MorphMesh"
                            :weights [1.0]
                            :primitives [{:attributes {:POSITION 0}
                                          :indices 1
                                          :targets [{:POSITION 2}]}]}]
                  :animations [{:name "AnimWeight"
                                :samplers [{:input 3 :interpolation "STEP" :output 4}]
                                :channels [{:sampler 0 :target {:node 0 :path "weights"}}]}]
                  :accessors [{:componentType 5126 :type "VEC3" :count 3
                               :data [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]]}
                              {:componentType 5123 :type "SCALAR" :count 3 :data [0 1 2]}
                              {:componentType 5126 :type "VEC3" :count 3
                               :data [[0.0 2.0 0.0] [0.0 2.0 0.0] [0.0 2.0 0.0]]}
                              {:componentType 5126 :type "SCALAR" :count 2 :data [0.0 1.0]}
                              {:componentType 5126 :type "SCALAR" :count 2 :data [0.5 0.75]}]}
        asset (gltf/admit! base-doc {})
        rest-eval (gltf/evaluate asset nil {:tick 0})
        anim-eval (gltf/evaluate asset :animation/anim-weight {:tick 0})]
    (testing "mesh-level :weights [1.0] deforms vertices when node has no :weights override"
      (is (= [1.0] (get-in asset [:prototypes 0 :weights])))
      (is (= [1.0] (get-in rest-eval [:primitives 0 :morph-weights])))
      (is (vec-close? [0.0 2.0 0.0] (get-in rest-eval [:primitives 0 :vertices 0 :position]) 1.0e-6)))
    (testing "node-level :weights overrides mesh default"
      (is (= [0.25] (get-in rest-eval [:primitives 1 :morph-weights])))
      (is (vec-close? [0.0 0.5 0.0] (get-in rest-eval [:primitives 1 :vertices 0 :position]) 1.0e-6)))
    (testing "animation :weights channel overrides mesh default"
      (is (= [0.5] (get-in anim-eval [:primitives 0 :morph-weights])))
      (is (vec-close? [0.0 1.0 0.0] (get-in anim-eval [:primitives 0 :vertices 0 :position]) 1.0e-6)))))


(deftest mesh-weights-admission-validation
  (let [base-doc {:asset {:version "2.0"}
                  :nodes [{:name "MorphNode" :mesh 0}]
                  :meshes [{:name "MorphMesh"
                            :primitives [{:attributes {:POSITION 0}
                                          :indices 1
                                          :targets [{:POSITION 2}]}]}]
                  :accessors [{:componentType 5126 :type "VEC3" :count 3
                               :data [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]]}
                              {:componentType 5123 :type "SCALAR" :count 3 :data [0 1 2]}
                              {:componentType 5126 :type "VEC3" :count 3
                               :data [[0.0 2.0 0.0] [0.0 2.0 0.0] [0.0 2.0 0.0]]}]}]
    (doseq [[label bad-weights] [["NaN" [##NaN]]
                                 ["Inf" [##Inf]]
                                 ["non-numeric" ["bad"]]]]
      (testing (str "rejects " label " mesh :weights")
        (let [res (gltf/admit (assoc-in base-doc [:meshes 0 :weights] bad-weights) {})]
          (is (= :refused (:status res)))
          (is (= :invalid-morph-weights (:reason res)))
          (is (= [:meshes 0 :weights] (:node-path (first (:diagnostics res))))))))
    (testing "rejects mesh :weights whose count exceeds morph target count"
      (let [res (gltf/admit (assoc-in base-doc [:meshes 0 :weights] [1 2]) {})]
        (is (= :refused (:status res)))
        (is (= :morph-weights-count-mismatch (:reason res)))
        (is (= [:meshes 0 :weights] (:node-path (first (:diagnostics res)))))))
    (testing "rejects mesh :weights on a mesh with 0 morph targets"
      (let [no-targets-doc (-> base-doc
                               (update-in [:meshes 0 :primitives 0] dissoc :targets)
                               (assoc-in [:meshes 0 :weights] [1.0]))
            res (gltf/admit no-targets-doc {})]
        (is (= :refused (:status res)))
        (is (= :morph-weights-count-mismatch (:reason res)))
        (is (= [:meshes 0 :weights] (:node-path (first (:diagnostics res)))))))
    (testing "rejects primitives with inconsistent morph-target counts [1 0] and mesh :weights [1.0]"
      (let [inconsistent-doc (-> base-doc
                                 (update-in [:meshes 0 :primitives] conj {:attributes {:POSITION 0} :indices 1})
                                 (assoc-in [:meshes 0 :weights] [1.0]))
            res (gltf/admit inconsistent-doc {})]
        (is (= :refused (:status res)))
        (is (= :inconsistent-morph-target-counts (:reason res)))
        (is (= [:meshes 0 :primitives] (:node-path (first (:diagnostics res)))))
        (is (= [1 0] (get-in (first (:diagnostics res)) [:evidence :counts])))))
    (testing "rejects primitives with inconsistent morph-target counts [1 0] even without mesh :weights"
      (let [inconsistent-doc (update-in base-doc [:meshes 0 :primitives] conj {:attributes {:POSITION 0} :indices 1})
            res (gltf/admit inconsistent-doc {})]
        (is (= :refused (:status res)))
        (is (= :inconsistent-morph-target-counts (:reason res)))
        (is (= [:meshes 0 :primitives] (:node-path (first (:diagnostics res)))))
        (is (= [1 0] (get-in (first (:diagnostics res)) [:evidence :counts])))))
    (testing "admits multi-primitive mesh when all primitives share morph-target count and match :weights"
      (let [consistent-doc (-> base-doc
                               (update-in [:meshes 0 :primitives] conj {:attributes {:POSITION 0}
                                                                        :indices 1
                                                                        :targets [{:POSITION 2}]})
                               (assoc-in [:meshes 0 :weights] [1.0]))
            res (gltf/admit consistent-doc {})]
        (is (= :ok (:status res)))))))


(deftest unique-node-ids-disambiguates-colliding-fallbacks
  (let [doc {:asset {:version "2.0"}
             :nodes [{:name "Dup"}
                     {:name "Dup"}
                     {:name "Dup-0"}
                     {:name "Node-0"}]}
        asset (gltf/admit! doc {})
        ids (mapv :id (:nodes asset))]
    (is (= 4 (count ids)))
    (is (= 4 (count (set ids))) (str "expected 4 distinct node IDs, got " (pr-str ids)))
    (is (every? keyword? ids))))


(deftest duplicate-node-names-preserve-unique-evaluation-and-lowering
  (let [doc {:asset {:version "2.0"}
             :nodes [{:name "DupMesh" :mesh 0 :translation [0.0 0.0 0.0]}
                     {:name "DupMesh" :mesh 0 :translation [2.0 0.0 0.0]}]
             :meshes [{:name "Box"
                       :primitives [{:attributes {:POSITION 0} :indices 1}]}]
             :accessors [{:componentType 5126 :type "VEC3" :count 3
                          :data [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]]}
                         {:componentType 5123 :type "SCALAR" :count 3 :data [0 1 2]}]}
        asset (gltf/admit! doc {})
        evaled (gltf/evaluate asset nil {:tick 0})]
    (is (= 2 (count (:primitives evaled))))
    (is (= #{0 1} (set (keys (:primitives evaled)))))
    (is (vec-close? [0.0 0.0 0.0]
                    (let [xf (get-in evaled [:primitives 0 :transform])]
                      [(nth xf 12) (nth xf 13) (nth xf 14)])
                    1.0e-6))
    (is (vec-close? [2.0 0.0 0.0]
                    (let [xf (get-in evaled [:primitives 1 :transform])]
                      [(nth xf 12) (nth xf 13) (nth xf 14)])
                    1.0e-6))
    #?(:cljd nil
       :clj
       (let [color-put {:dao.nao.wgpu/op :dao.nao.wgpu/resource
                        :dao.nao.wgpu/action :put
                        :dao.nao.wgpu/epoch 1
                        :dao.nao.wgpu/request [1 0]
                        :dao.nao.wgpu/id :dup/color
                        :dao.nao.wgpu/kind :texture
                        :dao.nao.wgpu/format :rgba8unorm
                        :dao.nao.wgpu/extent [64 64 1]
                        :dao.nao.wgpu/usage #{:render-attachment :copy-src}
                        :dao.nao.wgpu/next-revision [1 0]}
             lowered (scene/lower-gltf-scene
                       asset evaled
                       {:epoch 1
                        :request-start 2
                        :generation-start 2
                        :color-target {:resource :dup/color :generation 1}})
             cmds (into [color-put] (:commands lowered))
             {:keys [trace accounting]} (mock/replay (mock/open 1) cmds)
             refusals (filter (fn [entry]
                                (some #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %))
                                      (:facts entry)))
                              trace)]
         (is (= 2 (count (:draws lowered))))
         (is (every? command/valid? cmds))
         (is (empty? refusals) (str "unexpected mock replay refusals: " (pr-str refusals)))
         (is (zero? (:in-flight accounting)))
         (is (= [(count cmds) 0] (:prefix accounting)))))))


;; =============================================================================
;; Workload B Fox Fixture Parity (CLJ — reads offline P3 fixture files)
;; =============================================================================

#?(:cljd nil
   :clj
   (defn- read-fixture-bytes
     [rel]
     (Files/readAllBytes (.toPath (io/file "test/fixtures/postgraphics/v11/p3/gltf" rel)))))


#?(:cljd nil
   :clj
   (defn- read-fixture-edn
     [rel]
     (edn/read-string (slurp (io/file "test/fixtures/postgraphics/v11/p3/gltf" rel)))))


#?(:cljd nil
   :clj
   (deftest workload-b-negative-misaligned-fixture
     (let [neg (read-fixture-edn "negative/misaligned-buffer.edn")
           bin (read-fixture-bytes "negative/misaligned-buffer.bin")
           res (gltf/admit (:document neg) {"misaligned-buffer.bin" bin}
                           {:source :asset/misaligned-triangle})]
       (is (= :refused (:status res)))
       (is (= (get-in neg [:expected :reason]) (:reason res)))
       (is (= (get-in neg [:expected :node-path])
              (:node-path (first (:diagnostics res))))))))


#?(:cljd nil
   :clj
   (deftest workload-b-fox-cpu-golden-parity-and-scene-lowering
     (let [doc (read-fixture-edn "asset/fox.gltf.edn")
           bin (read-fixture-bytes "asset/fox.bin")
           golden (read-fixture-edn "golden/pose.edn")
           joints-bin (read-fixture-bytes "golden/joints.bin")
           skin-bin (read-fixture-bytes "golden/skin.bin")
           asset (gltf/admit! doc {"fox.bin" bin} {:source :asset/fox
                                                   :legacy-cubicspline-count? true})
           prim-keys [24 25 26 27 28]
           expected-prim-counts (mapv second (get-in golden [:skin :vertex-order]))
           expected-total-verts (reduce + 0 expected-prim-counts)
           joint-tol (get-in golden [:tolerances :joint-matrix] 1.0e-6)
           pos-tol (get-in golden [:tolerances :position-m] 2.0e-5)
           nrm-tol (get-in golden [:tolerances :normal] 2.0e-5)]
       (is (= 5 (count (:prototypes asset))))
       (is (= 1 (count (:rigs asset))))
       (is (= 24 (count (get-in asset [:rigs 0 :joints]))))
       (is (= 2 (count (:tracks asset))))
       (is (= 6 (count (:entries golden))))

       ;; Verify every golden pose entry (rest + 5 animated ticks across Walk and Run)
       ;; for exact vertex counts, CPU golden parity, and full mock/replay lowering.
       (doseq [{:keys [id clip tick joint-matrices positions normals]} (:entries golden)]
         (testing (str "Workload B golden entry " (name id))
           (let [evaled (gltf/evaluate asset clip {:tick tick :hz 16 :round-f32? true})
                 actual-mats (first (:skin-matrices evaled))
                 j-off (:byte-offset joint-matrices)
                 _ (is (= 24 (count actual-mats)))
                 max-j-err
                 (reduce
                   max
                   0.0
                   (for [ji (range 24)
                         c (range 16)
                         :let [expected (gltf/decode-f64-le joints-bin (+ j-off (* ji 128) (* c 8)))
                               actual (double (nth (nth actual-mats ji) c))]]
                     (scene/mabs (- actual expected))))]
             (is (<= max-j-err joint-tol)
                 (str "joint matrix max error " max-j-err " exceeded " joint-tol))

             (let [per-prim-counts (mapv #(count (get-in evaled [:primitives % :vertices])) prim-keys)
                   actual-verts (vec (mapcat #(get-in evaled [:primitives % :vertices]) prim-keys))
                   expected-pos-verts (quot (:byte-length positions) 12)
                   expected-nrm-verts (quot (:byte-length normals) 12)
                   p-off (:byte-offset positions)
                   n-off (:byte-offset normals)]
               (is (= expected-prim-counts per-prim-counts))
               (is (= expected-total-verts (count actual-verts)))
               (is (= expected-pos-verts (count actual-verts)))
               (is (= expected-nrm-verts (count actual-verts)))
               (let [max-p-err
                     (reduce
                       max
                       0.0
                       (for [vi (range expected-total-verts)
                             c (range 3)
                             :let [expected (gltf/decode-f32-le skin-bin (+ p-off (* vi 12) (* c 4)))
                                   actual (double (nth (:position (nth actual-verts vi)) c))]]
                         (scene/mabs (- actual expected))))
                     max-n-err
                     (reduce
                       max
                       0.0
                       (for [vi (range expected-total-verts)
                             c (range 3)
                             :let [expected (gltf/decode-f32-le skin-bin (+ n-off (* vi 12) (* c 4)))
                                   actual (double (nth (:normal (nth actual-verts vi)) c))]]
                         (scene/mabs (- actual expected))))]
                 (is (<= max-p-err pos-tol)
                     (str "position max error " max-p-err " exceeded " pos-tol))
                 (is (<= max-n-err nrm-tol)
                     (str "normal max error " max-n-err " exceeded " nrm-tol))))

             ;; Lower each of the 6 Fox poses onto canonical dao.nao.wgpu and verify via mock/replay
             (let [color-put {:dao.nao.wgpu/op :dao.nao.wgpu/resource
                              :dao.nao.wgpu/action :put
                              :dao.nao.wgpu/epoch 1
                              :dao.nao.wgpu/request [1 0]
                              :dao.nao.wgpu/id :fox/color
                              :dao.nao.wgpu/kind :texture
                              :dao.nao.wgpu/format :rgba8unorm
                              :dao.nao.wgpu/extent [128 80 1]
                              :dao.nao.wgpu/usage #{:render-attachment :copy-src}
                              :dao.nao.wgpu/next-revision [1 0]}
                   depth-put {:dao.nao.wgpu/op :dao.nao.wgpu/resource
                              :dao.nao.wgpu/action :put
                              :dao.nao.wgpu/epoch 1
                              :dao.nao.wgpu/request [2 0]
                              :dao.nao.wgpu/id :fox/depth
                              :dao.nao.wgpu/kind :texture
                              :dao.nao.wgpu/format :depth32float
                              :dao.nao.wgpu/extent [128 80 1]
                              :dao.nao.wgpu/usage #{:render-attachment}
                              :dao.nao.wgpu/next-revision [1 0]}
                   lowered (scene/lower-gltf-scene
                             asset evaled
                             {:epoch 1
                              :request-start 3
                              :generation-start 3
                              :color-target {:resource :fox/color :generation 1}
                              :depth-target {:resource :fox/depth :generation 2}
                              :placements {0 [(scene/identity-mat4)
                                              (scene/mat4-translation [2.0 0.0 0.0])]}})
                   cmds (into [color-put depth-put] (:commands lowered))
                   pass-cmds (filter #(= :dao.nao.wgpu/pass (:dao.nao.wgpu/op %)) cmds)
                   render-ops (get-in (first pass-cmds) [:dao.nao.wgpu/steps 0 :ops])]
               (is (= 5 (:prototypes-uploaded lowered)))
               (is (= 2 (:instance-count (first (:draws lowered)))))
               ;; All 5 Fox draws are batched into a single render pass so nothing is erased
               (is (= 1 (count pass-cmds)))
               (is (= 5 (count render-ops)))
               (is (every? command/valid? cmds))
               ;; Zero host ABI additions: every op is in the existing canonical set
               (is (every? #(contains? #{:dao.nao.wgpu/resource
                                         :dao.nao.wgpu/program
                                         :dao.nao.wgpu/pass}
                                       (:dao.nao.wgpu/op %))
                           cmds))
               ;; Verify Layer 3 boundary accepts, dispatches, and retires every lowered command via mock/replay
               (let [{:keys [trace accounting]} (mock/replay (mock/open 1) cmds)
                     refusals (filter (fn [entry]
                                        (some #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %))
                                              (:facts entry)))
                                      trace)]
                 (is (empty? refusals) (str "unexpected boundary refusals: " (pr-str refusals)))
                 (is (zero? (:in-flight accounting)))
                 (is (= [(count cmds) 0] (:prefix accounting)))))))))))


;; =============================================================================
;; P4-R5 review regression tests (P1 + P2 fixes)
;; =============================================================================

(deftest material-factor-admission-validation
  (let [base-doc {:asset {:version "2.0"}
                  :nodes [{:name "Tri" :mesh 0}]
                  :meshes [{:name "M" :primitives [{:attributes {:POSITION 0} :indices 1 :material 0}]}]
                  :materials [{:name "Mat"
                               :pbrMetallicRoughness {:baseColorFactor [1.0 1.0 1.0 1.0]
                                                      :metallicFactor 0.5
                                                      :roughnessFactor 0.5}}]
                  :accessors [{:componentType 5126 :type "VEC3" :count 3
                               :data [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]]}
                              {:componentType 5123 :type "SCALAR" :count 3 :data [0 1 2]}]}]
    (doseq [[label path bad-val expected-reason]
            [["emissiveFactor NaN" [:materials 0 :emissiveFactor] [1.0 ##NaN 0.0] :invalid-emissive-factor]
             ["emissiveFactor Inf" [:materials 0 :emissiveFactor] [##Inf 0.0 0.0] :invalid-emissive-factor]
             ["emissiveFactor string" [:materials 0 :emissiveFactor] ["bad" 0.0 0.0] :invalid-emissive-factor]
             ["emissiveFactor arity" [:materials 0 :emissiveFactor] [1.0 0.0] :invalid-emissive-factor]
             ["emissiveFactor > 1" [:materials 0 :emissiveFactor] [1.5 0.0 0.0] :invalid-emissive-factor]
             ["baseColorFactor string" [:materials 0 :pbrMetallicRoughness :baseColorFactor] "bad" :invalid-color-factor]
             ["baseColorFactor > 1" [:materials 0 :pbrMetallicRoughness :baseColorFactor] [1.2 0.0 0.0 1.0] :invalid-color-factor]
             ["metallicFactor NaN" [:materials 0 :pbrMetallicRoughness :metallicFactor] ##NaN :invalid-metallic-factor]
             ["metallicFactor string" [:materials 0 :pbrMetallicRoughness :metallicFactor] "bad" :invalid-metallic-factor]
             ["roughnessFactor string" [:materials 0 :pbrMetallicRoughness :roughnessFactor] "bad" :invalid-roughness-factor]
             ["clearcoatFactor NaN" [:materials 0 :extensions :KHR_materials_clearcoat :clearcoatFactor] ##NaN :invalid-clearcoat-factor]
             ["clearcoatFactor string" [:materials 0 :extensions :KHR_materials_clearcoat :clearcoatFactor] "bad" :invalid-clearcoat-factor]
             ["clearcoatFactor > 1" [:materials 0 :extensions :KHR_materials_clearcoat :clearcoatFactor] 1.5 :invalid-clearcoat-factor]
             ["transmissionFactor NaN" [:materials 0 :extensions :KHR_materials_transmission :transmissionFactor] ##NaN :invalid-transmission-factor]
             ["transmissionFactor string" [:materials 0 :extensions :KHR_materials_transmission :transmissionFactor] "bad" :invalid-transmission-factor]
             ["sheenRoughnessFactor NaN" [:materials 0 :extensions :KHR_materials_sheen :sheenRoughnessFactor] ##NaN :invalid-sheen-factor]
             ["sheenRoughnessFactor string" [:materials 0 :extensions :KHR_materials_sheen :sheenRoughnessFactor] "bad" :invalid-sheen-factor]
             ["emissiveStrength NaN" [:materials 0 :extensions :KHR_materials_emissive_strength :emissiveStrength] ##NaN :invalid-emissive-strength]
             ["emissiveStrength string" [:materials 0 :extensions :KHR_materials_emissive_strength :emissiveStrength] "bad" :invalid-emissive-strength]
             ["emissiveStrength negative" [:materials 0 :extensions :KHR_materials_emissive_strength :emissiveStrength] -0.5 :invalid-emissive-strength]
             ["ior string" [:materials 0 :extensions :KHR_materials_ior :ior] "bad" :invalid-ior]]]
      (testing (str "rejects " label " without throwing")
        (let [res (gltf/admit (assoc-in base-doc path bad-val) {})]
          (is (= :refused (:status res)))
          (is (= expected-reason (:reason res))))))))


(deftest non-indexed-primitive-triangle-arity-validation
  (let [make-doc (fn [verts]
                   {:asset {:version "2.0"}
                    :nodes [{:name "N" :mesh 0}]
                    :meshes [{:name "M" :primitives [{:attributes {:POSITION 0}}]}]
                    :accessors [{:componentType 5126 :type "VEC3" :count (count verts) :data verts}]})]
    (testing "rejects non-indexed triangle list whose vertex count is not divisible by 3"
      (let [res (gltf/admit (make-doc [[0 0 0] [1 0 0] [0 1 0] [1 1 0]]) {})]
        (is (= :refused (:status res)))
        (is (= :vertices-not-triangles (:reason res)))))
    (testing "rejects non-indexed triangle list with 0 vertices"
      (let [res (gltf/admit (make-doc []) {})]
        (is (= :refused (:status res)))
        (is (= :vertices-not-triangles (:reason res)))))
    (testing "admits non-indexed triangle list with 3 vertices"
      (let [res (gltf/admit (make-doc [[0 0 0] [1 0 0] [0 1 0]]) {})]
        (is (= :ok (:status res)))))))


(deftest duplicate-mesh-rig-track-material-ids-disambiguated
  (let [doc {:asset {:version "2.0"}
             :nodes [{:name "J0" :children [1]}
                     {:name "J1"}
                     {:name "MeshA" :mesh 0 :skin 0}
                     {:name "MeshB" :mesh 1 :skin 1}]
             :meshes [{:name "Box" :primitives [{:attributes {:POSITION 0 :JOINTS_0 2 :WEIGHTS_0 3} :indices 1 :material 0}]}
                      {:name "Box" :primitives [{:attributes {:POSITION 0 :JOINTS_0 2 :WEIGHTS_0 3} :indices 1 :material 1}]}]
             :materials [{:name "Mat" :pbrMetallicRoughness {:baseColorFactor [1.0 0.0 0.0 1.0]}}
                         {:name "Mat" :pbrMetallicRoughness {:baseColorFactor [0.0 1.0 0.0 1.0]}}]
             :skins [{:name "Armature" :joints [0 1] :inverseBindMatrices 4}
                     {:name "Armature" :joints [0 1] :inverseBindMatrices 4}]
             :animations [{:name "Walk"
                           :samplers [{:input 5 :interpolation "LINEAR" :output 6}]
                           :channels [{:sampler 0 :target {:node 1 :path "translation"}}]}
                          {:name "Walk"
                           :samplers [{:input 5 :interpolation "LINEAR" :output 7}]
                           :channels [{:sampler 0 :target {:node 1 :path "translation"}}]}]
             :accessors [{:componentType 5126 :type "VEC3" :count 3 :data [[0 0 0] [1 0 0] [0 1 0]]}
                         {:componentType 5123 :type "SCALAR" :count 3 :data [0 1 2]}
                         {:componentType 5123 :type "VEC4" :count 3 :data [[0 0 0 0] [0 0 0 0] [0 0 0 0]]}
                         {:componentType 5126 :type "VEC4" :count 3 :data [[1 0 0 0] [1 0 0 0] [1 0 0 0]]}
                         {:componentType 5126 :type "MAT4" :count 2 :data [gltf/identity-mat4 gltf/identity-mat4]}
                         {:componentType 5126 :type "SCALAR" :count 2 :data [0.0 1.0]}
                         {:componentType 5126 :type "VEC3" :count 2 :data [[0 0 0] [1 0 0]]}
                         {:componentType 5126 :type "VEC3" :count 2 :data [[0 0 0] [0 5 0]]}]}
        asset (gltf/admit! doc {})
        mesh-ids (mapv :mesh/id (:prototypes asset))
        rig-ids (mapv :rig/id (:rigs asset))
        track-ids (mapv :track/id (:tracks asset))
        mat-ids (mapv :material/id (:materials asset))]
    (is (= 2 (count (set mesh-ids))))
    (is (= 2 (count (set rig-ids))))
    (is (= 2 (count (set track-ids))))
    (is (= 2 (count (set mat-ids))))
    (is (not= (gltf/find-track asset (first track-ids))
              (gltf/find-track asset (second track-ids))))))


(deftest node-weights-cardinality-validation
  (let [base-doc {:asset {:version "2.0"}
                  :nodes [{:name "MorphNode" :mesh 0 :weights [0.5]}]
                  :meshes [{:name "MorphMesh"
                            :primitives [{:attributes {:POSITION 0}
                                          :indices 1
                                          :targets [{:POSITION 2}]}]}]
                  :accessors [{:componentType 5126 :type "VEC3" :count 3 :data [[0 0 0] [1 0 0] [0 1 0]]}
                              {:componentType 5123 :type "SCALAR" :count 3 :data [0 1 2]}
                              {:componentType 5126 :type "VEC3" :count 3 :data [[0 1 0] [0 1 0] [0 1 0]]}]}]
    (testing "rejects node :weights with extra weights"
      (let [res (gltf/admit (assoc-in base-doc [:nodes 0 :weights] [0.5 0.25]) {})]
        (is (= :refused (:status res)))
        (is (= :morph-weights-count-mismatch (:reason res)))
        (is (= [:nodes 0 :weights] (:node-path (first (:diagnostics res)))))))
    (testing "rejects node :weights with empty vector when mesh has morph target"
      (let [res (gltf/admit (assoc-in base-doc [:nodes 0 :weights] []) {})]
        (is (= :refused (:status res)))
        (is (= :morph-weights-count-mismatch (:reason res)))))
    (testing "rejects node :weights on a meshless node"
      (let [res (gltf/admit (-> base-doc
                                (update-in [:nodes 0] dissoc :mesh)
                                (assoc-in [:nodes 0 :weights] [0.5]))
                            {})]
        (is (= :refused (:status res)))
        (is (= :morph-weights-count-mismatch (:reason res)))))
    (testing "rejects node :weights with NaN or non-numeric entries"
      (doseq [bad [[##NaN] ["bad"]]]
        (let [res (gltf/admit (assoc-in base-doc [:nodes 0 :weights] bad) {})]
          (is (= :refused (:status res)))
          (is (= :invalid-morph-weights (:reason res))))))))


#?(:cljd nil
   :clj
   (deftest workload-b-fox-two-frame-same-device-replay
     (let [doc (read-fixture-edn "asset/fox.gltf.edn")
           bin (read-fixture-bytes "asset/fox.bin")
           asset (gltf/admit! doc {"fox.bin" bin} {:source :asset/fox
                                                   :legacy-cubicspline-count? true})
           eval-f1 (gltf/evaluate asset :animation/walk {:tick 0 :hz 16 :round-f32? true})
           eval-f2 (gltf/evaluate asset :animation/walk {:tick 8 :hz 16 :round-f32? true})
           color-put {:dao.nao.wgpu/op :dao.nao.wgpu/resource
                      :dao.nao.wgpu/action :put
                      :dao.nao.wgpu/epoch 1
                      :dao.nao.wgpu/request [1 0]
                      :dao.nao.wgpu/id :fox/color
                      :dao.nao.wgpu/kind :texture
                      :dao.nao.wgpu/format :rgba8unorm
                      :dao.nao.wgpu/extent [128 80 1]
                      :dao.nao.wgpu/usage #{:render-attachment :copy-src}
                      :dao.nao.wgpu/next-revision [1 0]}
           depth-put {:dao.nao.wgpu/op :dao.nao.wgpu/resource
                      :dao.nao.wgpu/action :put
                      :dao.nao.wgpu/epoch 1
                      :dao.nao.wgpu/request [2 0]
                      :dao.nao.wgpu/id :fox/depth
                      :dao.nao.wgpu/kind :texture
                      :dao.nao.wgpu/format :depth32float
                      :dao.nao.wgpu/extent [128 80 1]
                      :dao.nao.wgpu/usage #{:render-attachment}
                      :dao.nao.wgpu/next-revision [1 0]}
           f1 (scene/lower-gltf-scene
                asset eval-f1
                {:epoch 1
                 :request-start 3
                 :generation-start 3
                 :color-target {:resource :fox/color :generation 1}
                 :depth-target {:resource :fox/depth :generation 2}})
           f2 (scene/lower-gltf-scene
                asset eval-f2
                {:epoch 1
                 :request-start (:next-request f1)
                 :generation-start (:next-generation f1)
                 :resource-versions (:resource-versions f1)
                 :color-target {:resource :fox/color :generation 1}
                 :depth-target {:resource :fox/depth :generation 2}})
           cmds1 (into [color-put depth-put] (:commands f1))
           {:keys [mock trace accounting]} (mock/replay (mock/open 1) cmds1)
           res2 (mock/replay mock (:commands f2))
           all-refusals (filter (fn [entry]
                                  (some #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %))
                                        (:facts entry)))
                                (into trace (:trace res2)))]
       (is (= :none (get-in (last (:commands f1)) [:dao.nao.wgpu/steps 0 :ops 4 :state :cull])))
       (is (= :back (get-in (last (:commands f1)) [:dao.nao.wgpu/steps 0 :ops 0 :state :cull])))
       (is (= 5 (count (:diagnostics f1))))
       (is (empty? all-refusals) (str "unexpected multi-frame refusals: " (pr-str all-refusals)))
       (is (zero? (:in-flight (:accounting res2))))
       (is (= [(+ (count cmds1) (count (:commands f2))) 0] (:prefix (:accounting res2)))))))
