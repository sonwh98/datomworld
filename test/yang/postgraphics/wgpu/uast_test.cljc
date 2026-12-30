(ns yang.postgraphics.wgpu.uast-test
  "Portable 4-runtime test suite (CLJ, CLJS, CLJD, Jolt) for
   `yang.postgraphics.wgpu.uast` and `yang.postgraphics.wgpu` consolidation
   (docs/design/yang.postgraphics.wgsl.md §5.2, §6, §9, §10 wgsl-3)."
  (:require
    [clojure.string :as str]
    [clojure.test :refer [deftest is testing]]
    [dao.host.float :as hfloat]
    [dao.host.integer :as integer]
    [dao.host.text :as text]
    [dao.postgraphics.uast :as uast]
    [dao.postgraphics.world :as world]
    [yang.postgraphics.wgpu :as gpu]
    [yang.postgraphics.wgpu.shaders.source :as source]
    [yang.postgraphics.wgpu.uast :as wgpu-uast]
    [yang.wgsl :as wgsl]))


;; =============================================================================
;; Portable Helpers & Canonical UAST Fixtures (Self-Contained for 4 Runtimes)
;; =============================================================================

(defn- hex64?
  [s]
  (and (string? s)
       (= 64 (count s))
       (some? (wgpu-uast/hex->bytes s))))


(defn- count-occurrences
  [s sub]
  (let [step (count sub)]
    (loop [from 0
           acc 0]
      (if-let [idx (str/index-of s sub from)]
        (recur (+ idx step) (inc acc))
        acc))))


(def ^:private manifest-v1
  (keyword "hash" (str "sha256-" (world/digest {:manifest :wgpu-uast-gen-v1}))))


(def ^:private policy-v1
  (keyword "hash" (str "blake3-" (world/digest {:policy :local-wgsl-3-v1}))))


(defn- basis-for
  ([admitted] (basis-for admitted {}))
  ([admitted overrides]
   (let [g (:graph admitted)
         addr (get-in admitted [:key :graph])
         manifest (get overrides :manifest manifest-v1)
         base {:manifest manifest
               :approved [addr manifest]
               :binding-realization :packed-uniform-v1
               :entry :shader/main
               :attribute-signature (mapv (juxt :name :type :uniform) (:inputs g))
               :precision :f32
               :features #{}
               :output-transfer :linear
               :alpha-mode :premultiplied}]
     (merge base overrides))))


;; 1. :hash/heat-ramp (mirrors test/fixtures/postgraphics/v11/models/heat_ramp.edn)
(def heat-ramp-def
  {:dao.postgraphics.model/definition :hash/heat-ramp
   :version 1
   :stage :fragment
   :inputs [{:name :sim/heat
             :type :f32
             :range [0 1]
             :uniform false
             :units :kelvin
             :domain :temperature}]
   :outputs [{:name :material/radiance
              :type [:vec :f32 3]
              :range [0 1]
              :units :linear-radiance
              :domain :linear-srgb}]
   :constants [{:name :material/zero :type :f32 :value 0.0}
               {:name :material/one :type :f32 :value 1.0}
               {:name :material/ember :type :f32 :value 0.6}
               {:name :material/cold :type [:vec :f32 3] :value [0.1 0.2 0.5]}
               {:name :material/ember-color :type [:vec :f32 3] :value [1.0 0.4 0.1]}
               {:name :material/peak :type [:vec :f32 3] :value [1.0 1.0 0.6]}]
   :bodies
   {:material/radiance
    {:type :if
     :test {:type :call :op :less
            :args [{:type :param :name :sim/heat}
                   {:type :constant :name :material/ember}]}
     :then {:type :call :op :mix
            :args [{:type :constant :name :material/cold}
                   {:type :constant :name :material/ember-color}
                   {:type :call :op :div
                    :args [{:type :call :op :clamp
                            :args [{:type :param :name :sim/heat}
                                   {:type :constant :name :material/zero}
                                   {:type :constant :name :material/one}]}
                           {:type :constant :name :material/ember}]}]}
     :else {:type :call :op :mix
            :args [{:type :constant :name :material/ember-color}
                   {:type :constant :name :material/peak}
                   {:type :call :op :div
                    :args [{:type :call :op :sub
                            :args [{:type :call :op :clamp
                                    :args [{:type :param :name :sim/heat}
                                           {:type :constant :name :material/zero}
                                           {:type :constant :name :material/one}]}
                                   {:type :constant :name :material/ember}]}
                           {:type :call :op :sub
                            :args [{:type :constant :name :material/one}
                                   {:type :constant :name :material/ember}]}]}]}}}
   :fields []
   :textures []
   :functions {}})


;; 2. :material/velvet (vector normalize zero-guard + dot + pow + uniform params + bounded fold)
(def velvet-def
  {:dao.postgraphics.model/definition :material/velvet
   :version 1
   :stage :fragment
   :inputs [{:name :material/cos-theta
             :type :f32
             :range [0 1]
             :uniform false
             :units :scalar
             :domain :direction}
            {:name :material/normal
             :type [:vec :f32 3]
             :uniform false
             :units :direction
             :domain :geometry}
            {:name :material/view
             :type [:vec :f32 3]
             :uniform false
             :units :direction
             :domain :geometry}
            {:name :material/roughness
             :type :f32
             :range [0 1]
             :uniform true
             :units :scalar
             :domain :material}
            {:name :material/sheen
             :type :f32
             :range [0 4]
             :uniform true
             :units :scalar
             :domain :material}]
   :outputs [{:name :material/brdf
              :type :f32
              :range [0 1]
              :units :scalar
              :domain :linear-srgb}]
   :constants [{:name :material/lobe-count :type :i32 :value 4}
               {:name :material/zero :type :f32 :value 0.0}
               {:name :material/one :type :f32 :value 1.0}]
   :fields [{:name :field/velvet-lobes :type :f32 :length 4}]
   :textures []
   :bodies
   {:material/brdf
    {:type :call :op :mul
     :args [{:type :fold
             :over :field/velvet-lobes
             :count {:type :constant :name :material/lobe-count}
             :init {:type :literal :value 0.0 :value-type :f32}
             :body {:type :call :op :add
                    :args [{:type :fold/acc}
                           {:type :invoke :name :material/lobe
                            :args [{:type :fold/element}
                                   {:type :fold/index}
                                   {:type :param :name :material/cos-theta}]}]}}
            {:type :call :op :mul
             :args [{:type :call :op :clamp
                     :args [{:type :call :op :dot
                             :args [{:type :call :op :normalize
                                     :args [{:type :param :name :material/normal}]}
                                    {:type :call :op :normalize
                                     :args [{:type :param :name :material/view}]}]}
                            {:type :constant :name :material/zero}
                            {:type :constant :name :material/one}]}
                    {:type :call :op :mul
                     :args [{:type :param :name :material/roughness}
                            {:type :param :name :material/sheen}]}]}]}}
   :functions
   {:material/lobe
    {:params [:material/weight :material/order :material/cosine]
     :body {:type :call :op :mul
            :args [{:type :param :name :material/weight}
                   {:type :call :op :pow
                    :args [{:type :param :name :material/cosine}
                           {:type :call :op :f32
                            :args [{:type :param :name :material/order}]}]}]}}}})


;; 3. Visual :hash/advect (full 8-field 32-byte compute.cljc Params ABI + 1D workgroup scaffolding)
(def advect-def
  {:dao.postgraphics.model/definition :hash/advect
   :version 1
   :stage :compute
   :inputs [{:name :sim/pv
             :type [:vec :f32 2]
             :uniform false
             :units :state
             :domain :physics}
            {:name :sim/wind-sample
             :type :f32
             :uniform false
             :units :accel
             :domain :physics}
            {:name :sim/dt
             :type :f32
             :range [0 1]
             :uniform true
             :units :seconds
             :domain :time}
            {:name :sim/drag
             :type :f32
             :range [0 1]
             :uniform true
             :units :scalar
             :domain :physics}
            {:name :sim/wind
             :type :f32
             :uniform true
             :units :accel
             :domain :physics}
            {:name :sim/count
             :type :u32
             :uniform true
             :units :count
             :domain :index}
            {:name :sim/boundary-mode
             :type :u32
             :uniform true
             :units :mode
             :domain :config}
            {:name :sim/wind-mode
             :type :u32
             :uniform true
             :units :mode
             :domain :config}
            {:name :sim/bound-lo
             :type :f32
             :uniform true
             :units :m
             :domain :physics}
            {:name :sim/bound-hi
             :type :f32
             :uniform true
             :units :m
             :domain :physics}]
   :outputs [{:name :sim/next
              :type [:vec :f32 2]
              :units :state
              :domain :physics}]
   :constants [{:name :sim/one :type :f32 :value 1.0}]
   :fields []
   :textures []
   :bodies
   {:sim/next
    {:type :combine
     :of [{:type :call :op :add
           :args [{:type :component :of {:type :param :name :sim/pv} :index 0}
                  {:type :call :op :mul
                   :args [{:type :call :op :add
                           :args [{:type :call :op :mul
                                   :args [{:type :component :of {:type :param :name :sim/pv} :index 1}
                                          {:type :call :op :sub
                                           :args [{:type :constant :name :sim/one}
                                                  {:type :call :op :mul
                                                   :args [{:type :param :name :sim/drag}
                                                          {:type :param :name :sim/dt}]}]}]}
                                  {:type :call :op :mul
                                   :args [{:type :param :name :sim/wind-sample}
                                          {:type :param :name :sim/dt}]}]}
                          {:type :param :name :sim/dt}]}]}
          {:type :call :op :add
           :args [{:type :call :op :mul
                   :args [{:type :component :of {:type :param :name :sim/pv} :index 1}
                          {:type :call :op :sub
                           :args [{:type :constant :name :sim/one}
                                  {:type :call :op :mul
                                   :args [{:type :param :name :sim/drag}
                                          {:type :param :name :sim/dt}]}]}]}
                  {:type :call :op :mul
                   :args [{:type :param :name :sim/wind-sample}
                          {:type :param :name :sim/dt}]}]}]}}
   :functions {}})


;; 4. 2D gradient fill (fragment shader exercising color transfers, alpha modes, input realizations)
(def gradient-fill-def
  {:dao.postgraphics.model/definition :paint/gradient-fill
   :version 1
   :stage :fragment
   :inputs [{:name :paint/uv
             :type [:vec :f32 2]
             :uniform false
             :units :uv
             :domain :geometry}
            {:name :paint/start-color
             :type [:vec :f32 4]
             :uniform true
             :units :color
             :domain :linear-srgb}
            {:name :paint/end-color
             :type [:vec :f32 4]
             :uniform true
             :units :color
             :domain :linear-srgb}]
   :outputs [{:name :paint/color
              :type [:vec :f32 4]
              :units :color
              :domain :linear-srgb}]
   :constants [{:name :paint/zero :type :f32 :value 0.0}
               {:name :paint/one :type :f32 :value 1.0}]
   :fields []
   :textures []
   :bodies
   {:paint/color
    {:type :call :op :mix
     :args [{:type :param :name :paint/start-color}
            {:type :param :name :paint/end-color}
            {:type :call :op :clamp
             :args [{:type :component :of {:type :param :name :paint/uv} :index 0}
                    {:type :constant :name :paint/zero}
                    {:type :constant :name :paint/one}]}]}}
   :functions {}})


;; =============================================================================
;; Pinned Cross-Runtime Expected Digests (Verified Identical Across CLJ/CLJS/CLJD/Jolt)
;; =============================================================================

(def ^:private pinned-digests
  {:heat-ramp-linear
   {:sk-digest "89c14593df40893d48f43a14c47eb47792456e073b8ef6081960a02a9f9af2a9"
    :content-hash "33537d36b9d90804a9053d75ce7fbccb727be6a542223a6cbb257d4f256e4830"}
   :heat-ramp-srgb-unorm
   {:sk-digest "db2eaf2ee445a6dc9b47327f23aea1ddc84c154cee207c3849a1f44bd8d3a2b2"
    :content-hash "893ce56959bc5bb186ba649228e4500b09b62e88450fc0ca41900915e4f255ce"}
   :velvet
   {:sk-digest "e3e7f40cb2a2c08d94662c672fcaadf3f16efc75061d33101591e94cedd56870"
    :content-hash "1e9fb628c4e72e65b9e77e6b55ac61c9f62cfc56234e7913a2ff89f1a8b18b17"}
   :advect-compute-v1
   {:sk-digest "79e998ead05eac6db08f91fdc8db896fd8414a996883b2e74b1a25a2b15f8615"
    :content-hash "0eee83f8b821bba47d362d06487b9d850b7478efed497fab74a4a44832f262ed"}
   :gradient-srgb-unorm
   {:sk-digest "94a207d1ba6b2083941722acb06e98b7cc303891389fbf8809416ee053da5639"
    :content-hash "a061870673b54b59ddc0953cbf86a628afa2c87493cb1c53eaaea67774e9786d"}
   :matrix-if
   {:sk-digest "ba19c5639313caa01ca2a2605888e223310f17d2c521fce33385ac29f9e67c5b"
    :content-hash "bb400e16fa5aaee291c01a8802dab357df4e35593b784049b29398fdc1dbf453"}
   :uniform-array-mat2x2
   {:sk-digest "d2696b6cd742fe38e2d1e38aea93c62cdd431a027c1d4cd0076df4cd1aa0939a"
    :content-hash "d07bb424c232655c47bc515b258404f3f5d2dbdc82043f42d950af5ddc5cd76e"}})


;; =============================================================================
;; 1. :hash/heat-ramp Lowering, Transfer Modes & Pinned Digests
;; =============================================================================

(deftest heat-ramp-lowering-and-digests-test
  (let [admitted (uast/admit heat-ramp-def)]
    (is (= :admitted (:status admitted)))
    (testing "linear output-transfer lowers cleanly with structured :if (branches have :div) and zero srgb helpers"
      (let [res (wgpu-uast/compile-wgsl admitted (basis-for admitted {:output-transfer :linear}))
            wgsl (:wgsl res)]
        (is (= :ok (:status res)))
        (is (= [] (:diagnostics res)))
        (is (= (wgsl/content-hash wgsl) (:content-hash res)))
        (is (= (source/content-hash wgsl) (:content-hash res)))
        (is (hex64? (get-in res [:specialization-key :digest])))
        (is (= (:sk-digest (:heat-ramp-linear pinned-digests))
               (get-in res [:specialization-key :digest])))
        (is (= (:content-hash (:heat-ramp-linear pinned-digests))
               (:content-hash res)))
        (is (str/includes? wgsl "if (")
            "heat-ramp branches contain :div so :if lowers to structured var-decl + if, not select")
        (is (not (str/includes? wgsl "select(")))
        (is (not (str/includes? wgsl "fn srgb_encode(")))
        (is (not (str/includes? wgsl "pow(")))
        (is (uast/derivation-record? (:derivation res)))
        (is (= :wgpu (get-in res [:derivation :dao.postgraphics.derivation/backend])))
        (is (= (:content-hash res)
               (get-in res [:derivation :dao.postgraphics.derivation/wgsl-hash])))))

    (testing ":srgb-unorm splices Chebyshev srgb_encode once, zero pow(), distinct specialization-key & content-hash"
      (let [lin (wgpu-uast/compile-wgsl admitted (basis-for admitted {:output-transfer :linear}))
            tgt (wgpu-uast/compile-wgsl admitted (basis-for admitted {:output-transfer :srgb-target}))
            srgb (wgpu-uast/compile-wgsl admitted (basis-for admitted {:output-transfer :srgb-unorm}))
            wgsl (:wgsl srgb)]
        (is (= :ok (:status tgt)))
        (is (= :ok (:status srgb)))
        (is (= (:sk-digest (:heat-ramp-srgb-unorm pinned-digests))
               (get-in srgb [:specialization-key :digest])))
        (is (= (:content-hash (:heat-ramp-srgb-unorm pinned-digests))
               (:content-hash srgb)))
        (is (= 3 (count (set (map #(get-in % [:specialization-key :digest]) [lin tgt srgb])))))
        (is (= 3 (count (set (map :content-hash [lin tgt srgb])))))
        (is (= 1 (count-occurrences wgsl "fn srgb_encode_hi(")))
        (is (= 1 (count-occurrences wgsl "fn srgb_encode(")))
        (is (zero? (count-occurrences wgsl "fn srgb_decode(")))
        (is (not (str/includes? wgsl "pow(")))))))


;; =============================================================================
;; 2. :material/velvet — Normalize Guard, Bounded Fold, Uniform Layout & Host Packing
;; =============================================================================

(deftest velvet-lowering-uniform-layout-and-packing-test
  (let [admitted (uast/admit velvet-def)
        res (wgpu-uast/compile-wgsl admitted (basis-for admitted))
        wgsl (:wgsl res)
        ul (get-in res [:layout :uniforms])]
    (is (= :admitted (:status admitted)))
    (is (= :ok (:status res)))
    (is (= (:sk-digest (:velvet pinned-digests))
           (get-in res [:specialization-key :digest])))
    (is (= (:content-hash (:velvet pinned-digests))
           (:content-hash res)))
    (testing "uniform struct packed at [0 0] followed by storage field at [0 1]"
      (is (= 2 (count (:bindings res))))
      (is (= :uniform (:kind (nth (:bindings res) 0))))
      (is (= [0 0] [(:group (nth (:bindings res) 0)) (:binding (nth (:bindings res) 0))]))
      (is (= :read-only-storage (:kind (nth (:bindings res) 1))))
      (is (= [0 1] [(:group (nth (:bindings res) 1)) (:binding (nth (:bindings res) 1))]))
      (is (str/includes? wgsl "var<uniform> params: UniformParams;"))
      (is (str/includes? wgsl "var<storage, read> field_0_field_velvet_lobes: array<f32, 4>;")))

    (testing ":normalize emits zero-length guard select(v, normalize(v), dot(v, v) > 0.0f)"
      (is (str/includes? wgsl "normalize("))
      (is (str/includes? wgsl "dot("))
      (is (str/includes? wgsl "> 0.0f"))
      (is (str/includes? wgsl "select("))
      (is (str/includes? wgsl "for (var "))
      (is (str/includes? wgsl "< 4i;")))

    (testing "uniform-layout offsets & pack-uniforms exact little-endian bytes and contract enforcement"
      (is (= 8 (:size ul)))
      (is (= 4 (:align ul)))
      (is (= [:material/roughness :material/sheen] (mapv :name (:members ul))))
      (is (= [0 4] (mapv :offset (:members ul))))
      ;; IEEE-754 binary32: 0.5f = 0x3f000000 -> [0 0 0 63], 2.0f = 0x40000000 -> [0 0 0 64]
      (let [packed (wgpu-uast/pack-uniforms res {:material/roughness 0.5 :material/sheen 2.0})]
        (is (= :ok (:status packed)))
        (is (= 8 (:size packed)))
        (is (= [0 0 0 63 0 0 0 64] (:bytes packed))))
      ;; Range and type contract enforcement mirrors uast/evaluate
      (is (= :param-out-of-range
             (:reason (wgpu-uast/pack-uniforms res {:material/roughness 1.5 :material/sheen 2.0}))))
      (is (= :input-missing
             (:reason (wgpu-uast/pack-uniforms res {:material/roughness 0.5}))))
      (is (= :param-type-mismatch
             (:reason (wgpu-uast/pack-uniforms res {:material/roughness "bad" :material/sheen 2.0})))))))


;; =============================================================================
;; 3. Visual :hash/advect — Compute Scaffolding, :advect-compute-v1 & Refusals
;; =============================================================================

(deftest advect-compute-scaffolding-and-refusals-test
  (let [admitted (uast/admit advect-def)]
    (is (= :admitted (:status admitted)))
    (testing ":advect-compute-v1 matches compute.cljc [0 0]..[0 3] runtime-sized storage + uniform layout"
      (let [res (wgpu-uast/compile-wgsl
                  admitted
                  (basis-for admitted {:binding-realization :advect-compute-v1
                                       :entry :main
                                       :workgroup-size [64 1 1]
                                       :count-param :sim/count}))
            wgsl (:wgsl res)]
        (is (= :ok (:status res)))
        (is (= (:sk-digest (:advect-compute-v1 pinned-digests))
               (get-in res [:specialization-key :digest])))
        (is (= (:content-hash (:advect-compute-v1 pinned-digests))
               (:content-hash res)))
        (is (= [[0 0 :src_field :read-only-storage]
                [0 1 :dst_field :storage]
                [0 2 :params :uniform]
                [0 3 :wind_field :read-only-storage]]
               (mapv (juxt :group :binding :name :kind) (:bindings res))))
        (is (str/includes? wgsl "@group(0) @binding(0) var<storage, read> src_field: array<vec2<f32>>;"))
        (is (str/includes? wgsl "@group(0) @binding(1) var<storage, read_write> dst_field: array<vec2<f32>>;"))
        (is (str/includes? wgsl "@group(0) @binding(2) var<uniform> params: Params;"))
        (is (str/includes? wgsl "@group(0) @binding(3) var<storage, read> wind_field: array<f32>;"))
        (is (str/includes? wgsl "@compute @workgroup_size(64, 1, 1)"))
        (is (str/includes? wgsl "@builtin(global_invocation_id) gid: vec3<u32>"))
        (is (str/includes? wgsl "let i: u32 = gid.x;"))
        (is (str/includes? wgsl "if (i >= params."))
        (is (str/includes? wgsl "return;"))
        (is (str/includes? wgsl "dst_field[i] = "))
        (is (uast/derivation-record? (:derivation res)))))

    (testing ":packed-uniform-v1 also supports compute with :output-length bound"
      (let [res (wgpu-uast/compile-wgsl
                  admitted
                  (basis-for admitted {:binding-realization :packed-uniform-v1
                                       :entry :main
                                       :workgroup-size [32 1 1]
                                       :output-length 256}))]
        (is (= :ok (:status res)))
        (is (str/includes? (:wgsl res) "@compute @workgroup_size(32, 1, 1)"))
        (is (str/includes? (:wgsl res) "if (i >= 256u)"))
        (is (str/includes? (:wgsl res) "dst_field: array<vec2<f32>, 256>;"))))

    (testing "compute refuses non-1D workgroups, out-of-range X (>256, 65536, 4294967296), and missing bound"
      (is (= :ok (:status (wgpu-uast/lower-wgsl
                            admitted
                            (basis-for admitted {:binding-realization :advect-compute-v1
                                                 :entry :main
                                                 :workgroup-size [256 1 1]
                                                 :count-param :sim/count})))))
      (doseq [bad-wg [[64 2 1] [64 1 2] [64 2 2] [0 1 1] [-8 1 1]
                      [257 1 1] [65536 1 1] [4294967296 1 1] [64 1] nil]]
        (let [r (wgpu-uast/lower-wgsl
                  admitted
                  (basis-for admitted {:binding-realization :advect-compute-v1
                                       :entry :main
                                       :workgroup-size bad-wg
                                       :count-param :sim/count}))]
          (is (= :refused (:status r)) (str "bad workgroup " bad-wg))
          (is (= :invalid-workgroup-size (:reason r)) (str "bad workgroup " bad-wg))))

      (let [no-bound (wgpu-uast/lower-wgsl
                       admitted
                       (basis-for admitted {:binding-realization :advect-compute-v1
                                            :entry :main
                                            :workgroup-size [64 1 1]}))]
        (is (= :refused (:status no-bound)))
        (is (= :missing-compute-bound (:reason no-bound))))

      (let [bad-count-param (wgpu-uast/lower-wgsl
                              admitted
                              (basis-for admitted {:binding-realization :advect-compute-v1
                                                   :entry :main
                                                   :workgroup-size [64 1 1]
                                                   :count-param :sim/dt}))]
        (is (= :refused (:status bad-count-param)))
        (is (= :missing-compute-bound (:reason bad-count-param)))))))


;; =============================================================================
;; 4. 2D Gradient Fill — Color-Space Transfer, Alpha Mode & Input Realizations
;; =============================================================================

(deftest gradient-fill-color-space-and-alpha-test
  (let [admitted (uast/admit gradient-fill-def)]
    (is (= :admitted (:status admitted)))
    (testing ":srgb-unorm vs :linear output transfer and Chebyshev splicing with zero pow()"
      (let [lin (wgpu-uast/compile-wgsl admitted (basis-for admitted {:output-transfer :linear}))
            srgb (wgpu-uast/compile-wgsl admitted (basis-for admitted {:output-transfer :srgb-unorm}))
            straight (wgpu-uast/compile-wgsl admitted (basis-for admitted {:output-transfer :srgb-unorm
                                                                           :alpha-mode :straight}))]
        (is (= :ok (:status lin)))
        (is (= :ok (:status srgb)))
        (is (= :ok (:status straight)))
        (is (= (:sk-digest (:gradient-srgb-unorm pinned-digests))
               (get-in srgb [:specialization-key :digest])))
        (is (= (:content-hash (:gradient-srgb-unorm pinned-digests))
               (:content-hash srgb)))
        (is (not= (get-in lin [:specialization-key :digest])
                  (get-in srgb [:specialization-key :digest])))
        (is (not= (get-in srgb [:specialization-key :digest])
                  (get-in straight [:specialization-key :digest])))
        (is (zero? (count-occurrences (:wgsl lin) "fn srgb_encode(")))
        (is (= 1 (count-occurrences (:wgsl srgb) "fn srgb_encode(")))
        (is (= 1 (count-occurrences (:wgsl srgb) "fn srgb_encode_hi(")))
        (is (not (str/includes? (:wgsl srgb) "pow(")))
        (is (str/includes? (:wgsl srgb) ".rgb * ")
            "premultiplied alpha mode multiplies rgb by alpha before output_rgb")
        (is (not (str/includes? (:wgsl straight) ".rgb * "))
            "straight alpha mode preserves straight rgb into output_rgb")))

    (testing ":input-realizations inserts linear_rgb ONLY on :encoded-srgb-unorm inputs (never :hardware-srgb)"
      (let [enc (wgpu-uast/compile-wgsl
                  admitted
                  (basis-for admitted {:output-transfer :linear
                                       :input-realizations {:paint/start-color :encoded-srgb-unorm
                                                            :paint/end-color :hardware-srgb}}))
            hw (wgpu-uast/compile-wgsl
                 admitted
                 (basis-for admitted {:output-transfer :linear
                                      :input-realizations {:paint/start-color :hardware-srgb
                                                           :paint/end-color :linear}}))]
        (is (= :ok (:status enc)))
        (is (= :ok (:status hw)))
        (is (= 1 (count-occurrences (:wgsl enc) "fn linear_rgb(")))
        (is (= 1 (count-occurrences (:wgsl enc) "fn srgb_decode(")))
        (is (= 2 (count-occurrences (:wgsl enc) "linear_rgb("))
            "1 declaration + 1 call site for :encoded-srgb-unorm input; :hardware-srgb is not double-decoded")
        (is (zero? (count-occurrences (:wgsl hw) "linear_rgb(")))
        (is (zero? (count-occurrences (:wgsl hw) "fn srgb_decode(")))
        (is (not (str/includes? (:wgsl enc) "pow(")))))))


;; =============================================================================
;; 5. Layout Alignment, Matrix :if, Operator Parity, Textures & Bool Refusals
;; =============================================================================

(deftest uniform-alignment-and-host-packing-test
  (testing "vec3<f32> and mat4x4<f32> align to 16 bytes; vec2 to 8 bytes; trailing size rounded"
    (let [l1 (wgpu-uast/uniform-layout
               [{:name :u/a :type :f32}
                {:name :u/b :type [:vec :f32 3]}
                {:name :u/c :type :f32}])
          l2 (wgpu-uast/uniform-layout
               [{:name :u/s :type :f32}
                {:name :u/m :type [:mat :f32 4]}])
          l3 (wgpu-uast/uniform-layout
               [{:name :u/v2 :type [:vec :f32 2]}
                {:name :u/m3 :type [:mat :f32 3]}])]
      (is (= :ok (:status l1)))
      (is (= [0 16 28] (mapv :offset (:members l1))))
      (is (= [4 12 4] (mapv :size (:members l1))))
      (is (= 16 (:align l1)))
      (is (= 32 (:size l1)))

      (is (= :ok (:status l2)))
      (is (= [0 16] (mapv :offset (:members l2))))
      (is (= [4 64] (mapv :size (:members l2))))
      (is (= 16 (:align l2)))
      (is (= 80 (:size l2)))

      (is (= :ok (:status l3)))
      (is (= [0 16] (mapv :offset (:members l3))))
      (is (= [8 48] (mapv :size (:members l3))))
      (is (= 64 (:size l3)))

      ;; Pack l1 and verify exact byte positions (1.0f = [0 0 128 63], 2.0f = [0 0 0 64])
      (let [p1 (wgpu-uast/pack-uniforms l1 {:u/a 1.0 :u/b [1.0 2.0 1.0] :u/c 2.0})]
        (is (= :ok (:status p1)))
        (is (= 32 (:size p1)))
        (is (= [0 0 128 63] (subvec (:bytes p1) 0 4)))
        (is (= (vec (repeat 12 0)) (subvec (:bytes p1) 4 16)) "12-byte alignment padding before vec3")
        (is (= [0 0 128 63 0 0 0 64 0 0 128 63] (subvec (:bytes p1) 16 28)))
        (is (= [0 0 0 64] (subvec (:bytes p1) 28 32))))

      ;; Pack l3 mat3x3<f32> (3 columns of vec3, each padded to 16 bytes)
      (let [p3 (wgpu-uast/pack-uniforms l3 {:u/v2 [1.0 2.0]
                                            :u/m3 [1.0 0.0 0.0
                                                   0.0 1.0 0.0
                                                   0.0 0.0 1.0]})]
        (is (= :ok (:status p3)))
        (is (= 64 (:size p3)))
        ;; col 0 starts at 16, col 1 at 32 (element [1,1] at 36), col 2 at 48 (element [2,2] at 56)
        (is (= [0 0 128 63] (subvec (:bytes p3) 16 20)))
        (is (= [0 0 128 63] (subvec (:bytes p3) 36 40)))
        (is (= [0 0 128 63] (subvec (:bytes p3) 56 60))))))

  (testing "uniform-layout refuses bool, vec-bool, and non-16-byte-strided uniform arrays"
    (is (= :non-host-shareable-type
           (:reason (wgpu-uast/uniform-layout [{:name :u/flag :type :bool}]))))
    (is (= :non-host-shareable-type
           (:reason (wgpu-uast/uniform-layout [{:name :u/flags :type [:vec :bool 3]}]))))
    (is (= :invalid-uniform-array-stride
           (:reason (wgpu-uast/uniform-layout [{:name :u/arr :type [:array :f32 4]}]))))
    (is (= :ok
           (:status (wgpu-uast/uniform-layout [{:name :u/arr4 :type [:array [:vec :f32 4] 2]}]))))))


(deftest matrix-if-and-scalar-select-lowering-test
  (testing "matrix-typed :if lowers to [:var-decl] + [:if] (NEVER select)"
    (let [mat-if-def
          {:dao.postgraphics.model/definition :test/mat-if
           :version 1
           :stage :fragment
           :inputs [{:name :m/flag :type :f32 :uniform true :units :scalar :domain :test}
                    {:name :m/pos :type [:vec :f32 4] :uniform false :units :pos :domain :geometry}
                    {:name :m/a :type [:mat :f32 4] :uniform true :units :mat :domain :geometry}
                    {:name :m/b :type [:mat :f32 4] :uniform true :units :mat :domain :geometry}]
           :outputs [{:name :m/out :type [:vec :f32 4] :units :pos :domain :geometry}]
           :constants [{:name :m/half :type :f32 :value 0.5}]
           :fields []
           :textures []
           :bodies
           {:m/out
            {:type :call :op :mat-vec
             :args [{:type :if
                     :test {:type :call :op :greater
                            :args [{:type :param :name :m/flag}
                                   {:type :constant :name :m/half}]}
                     :then {:type :param :name :m/a}
                     :else {:type :param :name :m/b}}
                    {:type :param :name :m/pos}]}}
           :functions {}}
          admitted (uast/admit mat-if-def)
          res (wgpu-uast/compile-wgsl admitted (basis-for admitted))
          wgsl (:wgsl res)]
      (is (= :admitted (:status admitted)))
      (is (= :ok (:status res)))
      (is (= (:sk-digest (:matrix-if pinned-digests))
             (get-in res [:specialization-key :digest])))
      (is (= (:content-hash (:matrix-if pinned-digests))
             (:content-hash res)))
      (is (str/includes? wgsl "var r"))
      (is (str/includes? wgsl ": mat4x4<f32>;"))
      (is (str/includes? wgsl "if ("))
      (is (not (str/includes? wgsl "select(")))
      ;; Verify 16-byte alignment of mat4x4<f32> after f32 in UniformParams
      (let [members (get-in res [:layout :uniforms :members])]
        (is (= [:m/a :m/b :m/flag] (mapv :name members)))
        (is (= [0 64 128] (mapv :offset members)))
        (is (= 144 (get-in res [:layout :uniforms :size]))))))

  (testing "pure eager-safe scalar :if lowers to WGSL select()"
    (let [select-def
          {:dao.postgraphics.model/definition :test/scalar-select
           :version 1
           :stage :fragment
           :inputs [{:name :s/x :type :f32 :uniform false :units :scalar :domain :test}]
           :outputs [{:name :s/out :type :f32 :units :scalar :domain :test}]
           :constants [{:name :s/zero :type :f32 :value 0.0}
                       {:name :s/one :type :f32 :value 1.0}]
           :fields []
           :textures []
           :bodies
           {:s/out
            {:type :if
             :test {:type :call :op :greater
                    :args [{:type :param :name :s/x}
                           {:type :constant :name :s/zero}]}
             :then {:type :constant :name :s/one}
             :else {:type :constant :name :s/zero}}}
           :functions {}}
          admitted (uast/admit select-def)
          res (wgpu-uast/compile-wgsl admitted (basis-for admitted))]
      (is (= :admitted (:status admitted)))
      (is (= :ok (:status res)))
      (is (str/includes? (:wgsl res) "select("))
      (is (not (str/includes? (:wgsl res) "if ("))))))


(deftest operator-parity-and-textures-test
  (testing "integer :mod (floor-mod), :div, :i32/:u32 cast clamping, :round, :rsqrt, :u32 :neg, vec-bool cmp, and :sample"
    (let [ops-def
          {:dao.postgraphics.model/definition :test/op-parity
           :version 1
           :stage :fragment
           :inputs [{:name :p/x :type :f32 :range [0 7] :uniform false :units :scalar :domain :test}
                    {:name :p/uv :type [:vec :f32 2] :uniform false :units :uv :domain :geometry}
                    {:name :p/ia :type :i32 :range [-100 100] :uniform true :units :scalar :domain :test}
                    {:name :p/ib :type :i32 :range [1 10] :uniform true :units :scalar :domain :test}
                    {:name :p/ua :type :u32 :range [0 100] :uniform true :units :scalar :domain :test}
                    {:name :p/v3 :type [:vec :f32 3] :uniform true :units :vec :domain :geometry}]
           :outputs [{:name :p/out :type [:vec :f32 4] :units :color :domain :linear-srgb}]
           :constants [{:name :p/three :type :u32 :value 3}
                       {:name :p/lod :type :f32 :value 1.0}]
           :fields [{:name :field/lut :type :f32 :length 8}]
           :textures [{:name :tex/albedo :kind :texture-2d :format :rgba8unorm :components [:vec :f32 4]}]
           :bodies
           {:p/out
            {:type :combine
             :of [;; Channel R: i32 floor-mod + i32 div + float->i32 clamp + field read
                  {:type :call :op :add
                   :args [{:type :call :op :f32
                           :args [{:type :call :op :add
                                   :args [{:type :call :op :mod
                                           :args [{:type :param :name :p/ia}
                                                  {:type :param :name :p/ib}]}
                                          {:type :call :op :div
                                           :args [{:type :param :name :p/ia}
                                                  {:type :param :name :p/ib}]}]}]}
                          {:type :read
                           :field :field/lut
                           :index {:type :call :op :clamp
                                   :args [{:type :call :op :i32 :args [{:type :param :name :p/x}]}
                                          {:type :literal :value 0 :value-type :i32}
                                          {:type :literal :value 7 :value-type :i32}]}}]}
                  ;; Channel G: float->u32 clamp + u32 neg + u32 mod + float mod + round + rsqrt
                  {:type :call :op :add
                   :args [{:type :call :op :f32
                           :args [{:type :call :op :mod
                                   :args [{:type :call :op :neg
                                           :args [{:type :call :op :u32 :args [{:type :param :name :p/x}]}]}
                                          {:type :constant :name :p/three}]}]}
                          {:type :call :op :add
                           :args [{:type :call :op :mod
                                   :args [{:type :call :op :round :args [{:type :param :name :p/x}]}
                                          {:type :literal :value 2.0 :value-type :f32}]}
                                  {:type :call :op :rsqrt
                                   :args [{:type :call :op :max
                                           :args [{:type :param :name :p/x}
                                                  {:type :literal :value 1.0 :value-type :f32}]}]}]}]}
                  ;; Channel B: vector-bool comparison -> component extraction -> select
                  {:type :if
                   :test {:type :component
                          :of {:type :call :op :less
                               :args [{:type :param :name :p/v3}
                                      {:type :literal :value [1.0 1.0 1.0] :value-type [:vec :f32 3]}]}
                          :index 0}
                   :then {:type :literal :value 1.0 :value-type :f32}
                   :else {:type :literal :value 0.0 :value-type :f32}}
                  ;; Channel A: explicit-LOD textureSampleLevel
                  {:type :component
                   :of {:type :sample
                        :texture :tex/albedo
                        :at {:type :param :name :p/uv}
                        :lod {:type :constant :name :p/lod}}
                   :index 3}]}}
           :functions {}}
          admitted (uast/admit ops-def)
          res (wgpu-uast/compile-wgsl admitted (basis-for admitted))
          wgsl (:wgsl res)]
      (is (= :admitted (:status admitted)))
      (is (= :ok (:status res)) (pr-str (:diagnostics res)))
      ;; Fields are ALWAYS var<storage, read>
      (is (str/includes? wgsl "var<storage, read> field_0_field_lut: array<f32, 8>;"))
      ;; Textures emit texture_2d<f32> + sampler pair and textureSampleLevel
      (is (str/includes? wgsl "texture_2d<f32>;"))
      (is (str/includes? wgsl "sampler;"))
      (is (str/includes? wgsl "textureSampleLevel("))
      ;; Integer floor-mod emits % + sign correction
      (is (str/includes? wgsl " % "))
      ;; Unsigned neg emits 0u - x (valid WGSL)
      (is (str/includes? wgsl "0u - "))
      ;; Float mod emits x - y * floor(x / y)
      (is (str/includes? wgsl "floor("))
      ;; Cast clamping emits exact binary32 bounds (canonical scientific notation for >= 1e7)
      (is (str/includes? wgsl "2.14748352e9f"))
      (is (str/includes? wgsl "2.147483648e9f"))
      (is (str/includes? wgsl "4.29496704e9f"))
      (is (str/includes? wgsl "4.294967296e9f"))
      ;; rsqrt -> inverseSqrt, round -> round
      (is (str/includes? wgsl "inverseSqrt("))
      (is (str/includes? wgsl "round("))
      ;; Vector comparison preserves vec3<bool>
      (is (str/includes? wgsl ": vec3<bool> = "))))

  (testing "implicit-LOD :sample in uniform fragment control emits textureSample and respects :encoded-srgb-unorm"
    (let [sample-def
          {:dao.postgraphics.model/definition :test/implicit-lod
           :version 1
           :stage :fragment
           :inputs [{:name :s/uv :type [:vec :f32 2] :uniform false :units :uv :domain :geometry}]
           :outputs [{:name :s/out :type [:vec :f32 4] :units :color :domain :linear-srgb}]
           :constants []
           :fields []
           :textures [{:name :tex/color :kind :texture-2d :format :rgba8unorm :components [:vec :f32 4]}]
           :bodies {:s/out {:type :sample :texture :tex/color :at {:type :param :name :s/uv}}}
           :functions {}}
          admitted (uast/admit sample-def)
          lin (wgpu-uast/compile-wgsl admitted (basis-for admitted))
          enc (wgpu-uast/compile-wgsl
                admitted
                (basis-for admitted {:input-realizations {:tex/color :encoded-srgb-unorm}}))]
      (is (= :admitted (:status admitted)))
      (is (= :ok (:status lin)))
      (is (= :ok (:status enc)))
      (is (str/includes? (:wgsl lin) "textureSample(tex_0_tex_color, samp_0_tex_color, "))
      (is (not (str/includes? (:wgsl lin) "textureSampleLevel(")))
      (is (zero? (count-occurrences (:wgsl lin) "linear_rgb(")))
      (is (= 1 (count-occurrences (:wgsl enc) "fn linear_rgb(")))
      (is (= 2 (count-occurrences (:wgsl enc) "linear_rgb(")))))

  (testing "topological SSA deduplicates shared subexpressions on a diamond DAG"
    (let [dag-body (loop [i 0
                          expr {:type :param :name :d/x}]
                     (if (= i 10)
                       expr
                       (recur (inc i) {:type :call :op :add :args [expr expr]})))
          dag-def {:dao.postgraphics.model/definition :test/diamond-dag
                   :version 1
                   :stage :fragment
                   :inputs [{:name :d/x :type :f32 :uniform false :units :scalar :domain :test}]
                   :outputs [{:name :d/out :type :f32 :units :scalar :domain :test}]
                   :constants []
                   :fields []
                   :textures []
                   :bodies {:d/out dag-body}
                   :functions {}}
          admitted (uast/admit dag-def)
          res (wgpu-uast/compile-wgsl admitted (basis-for admitted))]
      (is (= :admitted (:status admitted)))
      (is (= :ok (:status res)))
      (is (= 11 (count-occurrences (:wgsl res) "    let v"))
          "10-deep diamond DAG lowers to 11 SSA let bindings instead of 2047"))))


(deftest bool-interface-refusal-test
  (testing "host-shareable bool and vec<bool> interfaces are refused cleanly"
    (let [bool-out-def
          {:dao.postgraphics.model/definition :test/bool-out
           :version 1
           :stage :compute
           :inputs [{:name :b/x :type :f32 :uniform true :units :scalar :domain :test}
                    {:name :b/count :type :u32 :uniform true :units :count :domain :index}]
           :outputs [{:name :b/out :type :bool :units :bool :domain :test}]
           :constants []
           :fields []
           :textures []
           :bodies {:b/out {:type :call :op :greater
                            :args [{:type :param :name :b/x}
                                   {:type :literal :value 0.0 :value-type :f32}]}}
           :functions {}}
          admitted (uast/admit bool-out-def)
          res (wgpu-uast/lower-wgsl admitted
                                    (basis-for admitted {:workgroup-size [64 1 1]
                                                         :count-param :b/count}))]
      (is (= :admitted (:status admitted)))
      (is (= :refused (:status res)))
      (is (= :non-host-shareable-type (:reason res))))

    (let [vbool-out-def
          {:dao.postgraphics.model/definition :test/vbool-out
           :version 1
           :stage :fragment
           :inputs [{:name :b/v :type [:vec :f32 3] :uniform false :units :vec :domain :test}]
           :outputs [{:name :b/out :type [:vec :bool 3] :units :bool :domain :test}]
           :constants []
           :fields []
           :textures []
           :bodies {:b/out {:type :call :op :less
                            :args [{:type :param :name :b/v}
                                   {:type :literal :value [1.0 1.0 1.0] :value-type [:vec :f32 3]}]}}
           :functions {}}
          admitted (uast/admit vbool-out-def)
          res (wgpu-uast/lower-wgsl admitted (basis-for admitted))]
      (is (= :admitted (:status admitted)))
      (is (= :refused (:status res)))
      (is (= :non-host-shareable-type (:reason res))))))


;; =============================================================================
;; 6. Governance, Tampered Admission, Untrusted EDN & Provenance Derivation Tests
;; =============================================================================

(deftest governance-refusals-and-provenance-test
  (let [admitted (uast/admit heat-ramp-def)
        addr (get-in admitted [:key :graph])]
    (testing "stale specialization and mismatched approval manifest are refused"
      (let [wrong-manifest (wgpu-uast/compile-wgsl
                             admitted
                             (assoc (basis-for admitted)
                                    :approved [addr :hash/other-manifest]))
            wrong-graph (wgpu-uast/compile-wgsl
                          admitted
                          (assoc (basis-for admitted)
                                 :approved [(world/address {:stale true}) manifest-v1]))]
        (is (= :refused (:status wrong-manifest)))
        (is (= :unapproved-specialization (:reason wrong-manifest)))
        (is (= :refused (:status wrong-graph)))
        (is (= :unapproved-specialization (:reason wrong-graph)))))

    (testing "peer-supplied / tampered {:status :admitted ...} is rejected via local re-admission"
      ;; Forged graph address
      (let [forged-addr (assoc-in admitted [:key :graph] (world/address {:forged true}))
            r1 (wgpu-uast/lower-wgsl forged-addr (basis-for forged-addr))]
        (is (= :refused (:status r1)))
        (is (= :unverified-admission (:reason r1))))

      ;; Tampered uniformity proof (claiming :uniform when :sim/heat is :varying)
      (let [tampered-unif (assoc-in admitted [:key :uniformity :material/radiance] :uniform)
            r2 (wgpu-uast/lower-wgsl tampered-unif (basis-for tampered-unif))]
        (is (= :refused (:status r2)))
        (is (= :unverified-admission (:reason r2))))

      ;; Un-admissible graph containing :effect even with self-consistent address & approval
      (let [bad-graph (assoc-in (:graph admitted) [:bodies :material/radiance] {:type :effect})
            bad-addr (world/address bad-graph)
            peer-admitted {:status :admitted
                           :graph bad-graph
                           :key {:graph bad-addr
                                 :stage :fragment
                                 :uniformity {:material/radiance :uniform}
                                 :constants (uast/constants-of (:constants bad-graph))}}
            r3 (wgpu-uast/lower-wgsl peer-admitted (basis-for peer-admitted))]
        (is (= :refused (:status r3)))
        (is (= :unverified-admission (:reason r3)))
        (is (= :effect (:admission-reason r3)))))

    (testing "untrusted raw yang.wgsl EDN and raw WGSL strings are refused"
      (doseq [untrusted [[:wgsl/module [:fn :fs_main [] [:f32 {:location 0}] {:stage :fragment} [:return 1.0]]]
                         "@fragment fn fs_main() -> @location(0) f32 { return 1.0; }\n"
                         {:status :admitted :wgsl-edn [:wgsl/module]}
                         nil]]
        (let [r (wgpu-uast/compile-wgsl untrusted (basis-for admitted))]
          (is (= :refused (:status r)))
          (is (= :untrusted-input (:reason r))))))

    (testing "two-stage derivation provenance record validates through uast/derivation-record?"
      (let [source-ast (world/address {:yin/uast :heat-ramp-source})
            src-rec (uast/source-admission-record
                      {:source-ast source-ast
                       :frontend {:id :yang.clojure :revision "r1"}
                       :restricted addr
                       :policy policy-v1})
            res (wgpu-uast/compile-wgsl
                  admitted
                  (basis-for admitted {:source-derivation src-rec
                                       :lowering manifest-v1}))
            deriv (:derivation res)]
        (is (uast/derivation-record? src-rec))
        (is (= :ok (:status res)))
        (is (uast/derivation-record? deriv))
        (is (= :target-lowering (:dao.postgraphics.derivation/kind deriv)))
        (is (= (world/address src-rec) (:dao.postgraphics.derivation/parent deriv)))
        (is (= :wgpu (:dao.postgraphics.derivation/backend deriv)))
        (is (= manifest-v1 (:dao.postgraphics.derivation/lowering deriv)))
        (is (= (get-in res [:specialization-key :address])
               (:dao.postgraphics.derivation/specialization deriv)))
        (is (= (:content-hash res) (:dao.postgraphics.derivation/wgsl-hash deriv))))

      ;; Invalid :parent or mismatched :source-derivation is refused
      (let [bad-parent (wgpu-uast/lower-wgsl admitted (basis-for admitted {:parent :not-a-segment}))
            wrong-src (uast/source-admission-record
                        {:source-ast (world/address {:other 1})
                         :frontend {:id :direct-edn}
                         :restricted (world/address {:other 2})
                         :policy policy-v1})
            bad-src (wgpu-uast/lower-wgsl admitted (basis-for admitted {:source-derivation wrong-src}))]
        (is (= :invalid-derivation-parent (:reason bad-parent)))
        (is (= :invalid-source-derivation (:reason bad-src)))))))


;; =============================================================================
;; 7. R2 Adversarial Regressions (P0-02, P1-01..P1-07, P2-01..P2-06)
;; =============================================================================

(deftest specialization-key-isolation-p0-02-test
  (testing ":input-realizations changes specialization key; default :linear and {} normalize identically"
    (let [admitted (uast/admit gradient-fill-def)
          r-default (wgpu-uast/compile-wgsl admitted (basis-for admitted))
          r-empty (wgpu-uast/compile-wgsl admitted (basis-for admitted {:input-realizations {}}))
          r-lin (wgpu-uast/compile-wgsl admitted (basis-for admitted {:input-realizations {:paint/start-color :linear}}))
          r-hw (wgpu-uast/compile-wgsl admitted (basis-for admitted {:input-realizations {:paint/start-color :hardware-srgb}}))
          r-enc (wgpu-uast/compile-wgsl admitted (basis-for admitted {:input-realizations {:paint/start-color :encoded-srgb-unorm}}))]
      (is (= (get-in r-default [:specialization-key :digest])
             (get-in r-empty [:specialization-key :digest])
             (get-in r-lin [:specialization-key :digest])))
      (is (= 3 (count (set (map #(get-in % [:specialization-key :digest]) [r-default r-hw r-enc])))))
      (is (not= (:content-hash r-default) (:content-hash r-enc)))))

  (testing "compute :output-length, :count-param, and :index-param each isolate specialization keys"
    (let [admitted (uast/admit advect-def)
          r-len2 (wgpu-uast/compile-wgsl admitted (basis-for admitted {:entry :main :workgroup-size [64 1 1] :output-length 2}))
          r-len3 (wgpu-uast/compile-wgsl admitted (basis-for admitted {:entry :main :workgroup-size [64 1 1] :output-length 3}))
          r-cnt (wgpu-uast/compile-wgsl admitted (basis-for admitted {:entry :main :workgroup-size [64 1 1] :count-param :sim/count}))
          both-err (wgpu-uast/lower-wgsl admitted (basis-for admitted {:entry :main :workgroup-size [64 1 1] :count-param :sim/count :output-length 4}))]
      (is (= :ok (:status r-len2)))
      (is (= :ok (:status r-len3)))
      (is (= :ok (:status r-cnt)))
      (is (= 3 (count (set (map #(get-in % [:specialization-key :digest]) [r-len2 r-len3 r-cnt])))))
      (is (= 3 (count (set (map :content-hash [r-len2 r-len3 r-cnt])))))
      (is (= :incompatible-compute-bound (:reason both-err))))

    (let [idx-def {:dao.postgraphics.model/definition :test/idx-sk
                   :version 1
                   :stage :compute
                   :inputs [{:name :c/idx :type :u32 :range [0 3] :uniform false :units :idx :domain :index}]
                   :outputs [{:name :c/out :type :u32 :units :idx :domain :index}]
                   :constants [] :fields [] :textures [] :functions {}
                   :bodies {:c/out {:type :param :name :c/idx}}}
          admitted (uast/admit idx-def)
          r-buf (wgpu-uast/compile-wgsl admitted (basis-for admitted {:entry :main :workgroup-size [64 1 1] :output-length 4}))
          r-idx (wgpu-uast/compile-wgsl admitted (basis-for admitted {:entry :main :workgroup-size [64 1 1] :output-length 4 :index-param :c/idx}))]
      (is (= :ok (:status r-buf)))
      (is (= :ok (:status r-idx)))
      (is (not= (get-in r-buf [:specialization-key :digest])
                (get-in r-idx [:specialization-key :digest]))))

    (let [hot (uast/admit heat-ramp-def)
          bad (wgpu-uast/lower-wgsl hot (basis-for hot {:output-length 4}))]
      (is (= :invalid-compute-option (:reason bad))))))


(deftest canonical-lowering-and-closed-key-p1-01-test
  (testing "noncanonical literal -0.0 vs 0 emits byte-identical WGSL and identical hashes"
    (let [zero-def {:dao.postgraphics.model/definition :test/signed-zero
                    :version 1 :stage :fragment :inputs []
                    :outputs [{:name :z/out :type :f32 :units :scalar :domain :test}]
                    :constants [] :fields [] :textures [] :functions {}
                    :bodies {:z/out {:type :literal :value 0 :value-type :f32}}}
          admitted (uast/admit zero-def)
          neg-zero-peer (assoc-in admitted [:graph :bodies :z/out :value] -0.0)
          r1 (wgpu-uast/compile-wgsl admitted (basis-for admitted))
          r2 (wgpu-uast/compile-wgsl neg-zero-peer (basis-for admitted))]
      (is (= :ok (:status r1)))
      (is (= :ok (:status r2)))
      (is (= (:wgsl r1) (:wgsl r2)))
      (is (= (:content-hash r1) (:content-hash r2)))
      (is (= (:specialization-key r1) (:specialization-key r2)))
      (is (str/includes? (:wgsl r2) "0.0f"))
      (is (not (str/includes? (:wgsl r2) "-0.0f")))))

  (testing "unknown extra fields on (:key admitted) are refused"
    (let [admitted (uast/admit heat-ramp-def)
          tampered (assoc-in admitted [:key :extra] :bad)
          res (wgpu-uast/lower-wgsl tampered (basis-for admitted))]
      (is (= :refused (:status res)))
      (is (= :unverified-admission (:reason res))))))


(deftest compute-index-param-bounds-p1-02-test
  (let [base-def {:dao.postgraphics.model/definition :test/index-bounds
                  :version 1 :stage :compute
                  :inputs [{:name :p/x :type :u32 :range [0 0] :uniform false :units :scalar :domain :test}
                           {:name :p/n-unbounded :type :u32 :uniform true :units :count :domain :index}
                           {:name :p/n-ok :type :u32 :range [0 1] :uniform true :units :count :domain :index}
                           {:name :p/n-too-big :type :u32 :range [0 2] :uniform true :units :count :domain :index}]
                  :outputs [{:name :p/y :type :u32 :units :scalar :domain :test}]
                  :constants [] :fields [{:name :p/f :type :u32 :length 1}]
                  :textures [] :functions {}
                  :bodies {:p/y {:type :read :field :p/f :index {:type :param :name :p/x}}}}
        admitted (uast/admit base-def)]
    (is (= :admitted (:status admitted)))
    ;; Codex P1-02 counterexample: range [0 0] with :output-length 2 must refuse!
    (is (= :index-range-exceeded
           (:reason (wgpu-uast/lower-wgsl admitted (basis-for admitted {:entry :main :workgroup-size [64 1 1] :index-param :p/x :output-length 2})))))
    ;; Static :output-length 1 fits [0 0] -> accepted
    (is (= :ok
           (:status (wgpu-uast/compile-wgsl admitted (basis-for admitted {:entry :main :workgroup-size [64 1 1] :index-param :p/x :output-length 1})))))
    ;; Dynamic count without declared :range -> refused
    (is (= :unproven-index-range
           (:reason (wgpu-uast/lower-wgsl admitted (basis-for admitted {:entry :main :workgroup-size [64 1 1] :index-param :p/x :count-param :p/n-unbounded})))))
    ;; Dynamic count with :range [0 2] (max idx 1 > 0) -> refused
    (is (= :index-range-exceeded
           (:reason (wgpu-uast/lower-wgsl admitted (basis-for admitted {:entry :main :workgroup-size [64 1 1] :index-param :p/x :count-param :p/n-too-big})))))
    ;; Dynamic count with :range [0 1] (max idx 0 <= 0) -> accepted
    (is (= :ok
           (:status (wgpu-uast/compile-wgsl admitted (basis-for admitted {:entry :main :workgroup-size [64 1 1] :index-param :p/x :count-param :p/n-ok})))))))


(deftest stage-interface-validation-p1-04-test
  (testing "integer fragment input refused (:unsupported-integer-interpolation)"
    (let [int-frag {:dao.postgraphics.model/definition :test/int-frag
                    :version 1 :stage :fragment
                    :inputs [{:name :p/x :type :i32 :uniform false :units :scalar :domain :test}]
                    :outputs [{:name :p/y :type :i32 :units :scalar :domain :test}]
                    :constants [] :fields [] :textures [] :functions {}
                    :bodies {:p/y {:type :param :name :p/x}}}
          admitted (uast/admit int-frag)]
      (is (= :admitted (:status admitted)))
      (is (= :unsupported-integer-interpolation
             (:reason (wgpu-uast/lower-wgsl admitted (basis-for admitted)))))))

  (testing "matrix @location fragment input refused (:invalid-stage-interface)"
    (let [mat-frag {:dao.postgraphics.model/definition :test/mat-frag
                    :version 1 :stage :fragment
                    :inputs [{:name :p/m :type [:mat :f32 2] :uniform false :units :mat :domain :test}]
                    :outputs [{:name :p/y :type [:vec :f32 2] :units :vec :domain :test}]
                    :constants [] :fields [] :textures [] :functions {}
                    :bodies {:p/y {:type :call :op :mat-vec
                                   :args [{:type :param :name :p/m}
                                          {:type :literal :value [1.0 0.0] :value-type [:vec :f32 2]}]}}}
          admitted (uast/admit mat-frag)]
      (is (= :admitted (:status admitted)))
      (is (= :invalid-stage-interface
             (:reason (wgpu-uast/lower-wgsl admitted (basis-for admitted)))))))

  (testing "vertex output without vec4<f32> position refused; valid vertex position accepted"
    (let [bad-vs {:dao.postgraphics.model/definition :test/bad-vs
                  :version 1 :stage :vertex
                  :inputs [{:name :v/x :type :f32 :uniform false :units :scalar :domain :test}]
                  :outputs [{:name :v/out :type :f32 :units :scalar :domain :test}]
                  :constants [] :fields [] :textures [] :functions {}
                  :bodies {:v/out {:type :param :name :v/x}}}
          bad-int-vs {:dao.postgraphics.model/definition :test/bad-int-vs
                      :version 1 :stage :vertex
                      :inputs [{:name :v/p :type [:vec :f32 4] :uniform false :units :pos :domain :geometry}
                               {:name :v/id :type :i32 :uniform false :units :idx :domain :index}]
                      :outputs [{:name :v/pos :type [:vec :f32 4] :units :pos :domain :geometry}
                                {:name :v/out-id :type :i32 :units :idx :domain :index}]
                      :constants [] :fields [] :textures [] :functions {}
                      :bodies {:v/pos {:type :param :name :v/p}
                               :v/out-id {:type :param :name :v/id}}}
          good-vs {:dao.postgraphics.model/definition :test/good-vs
                   :version 1 :stage :vertex
                   :inputs [{:name :v/p :type [:vec :f32 4] :uniform false :units :pos :domain :geometry}]
                   :outputs [{:name :v/pos :type [:vec :f32 4] :units :pos :domain :geometry}]
                   :constants [] :fields [] :textures [] :functions {}
                   :bodies {:v/pos {:type :param :name :v/p}}}
          a-bad (uast/admit bad-vs)
          a-int (uast/admit bad-int-vs)
          a-good (uast/admit good-vs)
          r-good (wgpu-uast/compile-wgsl a-good (basis-for a-good))]
      (is (= :missing-vertex-position (:reason (wgpu-uast/lower-wgsl a-bad (basis-for a-bad)))))
      (is (= :unsupported-integer-interpolation (:reason (wgpu-uast/lower-wgsl a-int (basis-for a-int)))))
      (is (= :ok (:status r-good)))
      (is (str/includes? (:wgsl r-good) "@builtin(position) vec4<f32>")))))


(deftest uniform-array-mat2x2-padding-and-packing-p1-05-test
  (testing "[:f32, [:array [:mat :f32 2] 2]] emits explicit pad_0..pad_2 so WGSL offset equals host offset 16"
    (let [arr-def {:dao.postgraphics.model/definition :test/mat2-arr
                   :version 1 :stage :fragment
                   :inputs [{:name :p/x :type :f32 :uniform true :units :scalar :domain :test}
                            {:name :p/y :type [:array [:mat :f32 2] 2] :uniform true :units :mat :domain :geometry}]
                   :outputs [{:name :p/out :type :f32 :units :scalar :domain :test}]
                   :constants [] :fields [] :textures [] :functions {}
                   :bodies {:p/out {:type :param :name :p/x}}}
          admitted (uast/admit arr-def)
          res (wgpu-uast/compile-wgsl admitted (basis-for admitted))
          wgsl (:wgsl res)
          ul (get-in res [:layout :uniforms])]
      (is (= :admitted (:status admitted)))
      (is (= :ok (:status res)))
      (is (= (:sk-digest (:uniform-array-mat2x2 pinned-digests))
             (get-in res [:specialization-key :digest])))
      (is (= (:content-hash (:uniform-array-mat2x2 pinned-digests))
             (:content-hash res)))
      (is (= [0 16] (mapv :offset (:members ul))))
      (is (= 48 (:size ul)))
      (is (str/includes? wgsl "pad_0: u32,"))
      (is (str/includes? wgsl "pad_1: u32,"))
      (is (str/includes? wgsl "pad_2: u32,"))
      (is (str/includes? wgsl "u_1_p_y: array<mat2x2<f32>, 2>,"))
      (let [packed (wgpu-uast/pack-uniforms res {:p/x 1.0 :p/y [[1.0 0.0 0.0 1.0] [2.0 0.0 0.0 2.0]]})]
        (is (= :ok (:status packed)))
        (is (= 48 (:size packed)))
        (is (= [0 0 128 63] (subvec (:bytes packed) 0 4)))
        (is (= (vec (repeat 12 0)) (subvec (:bytes packed) 4 16)))
        (is (= [0 0 128 63] (subvec (:bytes packed) 16 20)))
        (is (= [0 0 0 64] (subvec (:bytes packed) 32 36)))))

    (testing "nested 16-byte-strided uniform arrays succeed"
      (let [ul (wgpu-uast/uniform-layout [{:name :a/nested :type [:array [:array [:vec :f32 4] 2] 2]}])]
        (is (= :ok (:status ul)))
        (is (= 64 (:size ul)))))))


(deftest input-realizations-validation-p1-07-test
  (testing "encoded-srgb-unorm on scalar f32, unknown names, r8unorm texture, and advect are refused"
    (let [hot (uast/admit heat-ramp-def)
          r8-def {:dao.postgraphics.model/definition :test/r8-tex
                  :version 1 :stage :fragment
                  :inputs [{:name :t/uv :type [:vec :f32 2] :uniform false :units :uv :domain :geometry}]
                  :outputs [{:name :t/out :type [:vec :f32 4] :units :color :domain :linear-srgb}]
                  :constants [] :fields []
                  :textures [{:name :tex/mask :kind :texture-2d :format :r8unorm :components [:vec :f32 4]}]
                  :functions {}
                  :bodies {:t/out {:type :sample :texture :tex/mask :at {:type :param :name :t/uv}}}}
          a-r8 (uast/admit r8-def)]
      ;; Codex P1-07 R1 counterexample: scalar :f32 with :encoded-srgb-unorm
      (is (= :invalid-input-realizations
             (:reason (wgpu-uast/lower-wgsl hot (basis-for hot {:input-realizations {:sim/heat :encoded-srgb-unorm}})))))
      ;; Codex P1-07 R2 counterexample: non-color semantic domain (:geometry) on vec3<f32> normal
      (let [velvet-adm (uast/admit velvet-def)]
        (is (= :invalid-input-realizations
               (:reason (wgpu-uast/lower-wgsl velvet-adm
                                              (basis-for velvet-adm {:input-realizations {:material/normal :encoded-srgb-unorm}}))))))
      ;; Unknown name
      (is (= :invalid-input-realizations
             (:reason (wgpu-uast/lower-wgsl hot (basis-for hot {:input-realizations {:no/such :encoded-srgb-unorm}})))))
      ;; Non-rgba8unorm texture format
      (is (= :invalid-input-realizations
             (:reason (wgpu-uast/lower-wgsl a-r8 (basis-for a-r8 {:input-realizations {:tex/mask :encoded-srgb-unorm}})))))
      ;; Advect compute refuses non-linear input realizations
      (let [adv-vec3-def (assoc-in advect-def [:inputs 0 :type] [:vec :f32 3])
            adv-vec3-def (assoc-in adv-vec3-def [:bodies :sim/next]
                                   {:type :combine :of [{:type :component :of {:type :param :name :sim/pv} :index 0}
                                                        {:type :component :of {:type :param :name :sim/pv} :index 1}]})
            a-adv3 (uast/admit adv-vec3-def)]
        (is (= :invalid-input-realizations
               (:reason (wgpu-uast/lower-wgsl
                          a-adv3
                          (basis-for a-adv3 {:binding-realization :advect-compute-v1
                                             :entry :main :workgroup-size [64 1 1]
                                             :count-param :sim/count
                                             :input-realizations {:sim/pv :encoded-srgb-unorm}})))))))))


(deftest provenance-integrity-and-stage1-retention-p2-01-test
  (let [admitted (uast/admit heat-ramp-def)
        addr (get-in admitted [:key :graph])
        valid-src (uast/source-admission-record
                    {:source-ast (world/address {:yin/uast :src})
                     :frontend {:id :yang.clojure :revision "r1"}
                     :restricted addr
                     :policy policy-v1})]
    ;; Codex P2-01 R2 counterexample: unverified :parent without :source-derivation MUST refuse!
    (is (= :unverified-parent-provenance
           (:reason (wgpu-uast/lower-wgsl admitted (basis-for admitted {:parent (world/address {})})))))
    ;; Codex P2-01 R1 counterexample: valid :parent must NOT suppress invalid :source-derivation
    (is (= :invalid-source-derivation
           (:reason (wgpu-uast/lower-wgsl admitted (basis-for admitted {:parent (world/address {})
                                                                        :source-derivation {}})))))
    ;; Conflicting :parent and valid :source-derivation refused
    (is (= :conflicting-derivation-parent
           (:reason (wgpu-uast/lower-wgsl admitted (basis-for admitted {:parent (world/address {:other 1})
                                                                        :source-derivation valid-src})))))
    ;; Mismatched :lowering digest refused
    (let [other-lowering (keyword "hash" (str "sha256-" (world/digest {:manifest :different})))]
      (is (= :mismatched-lowering-digest
             (:reason (wgpu-uast/lower-wgsl admitted (basis-for admitted {:lowering other-lowering}))))))
    ;; Direct-EDN compilation retains stage-1 :source-derivation matching target :parent
    (let [res (wgpu-uast/compile-wgsl admitted (basis-for admitted))
          s1 (:source-derivation res)
          s2 (:derivation res)]
      (is (= :ok (:status res)))
      (is (uast/derivation-record? s1))
      (is (= :source-admission (:dao.postgraphics.derivation/kind s1)))
      (is (= (world/address s1) (:dao.postgraphics.derivation/parent s2))))))


(deftest advect-abi-and-resource-completeness-p2-02-test
  (testing "full 8-field compute.cljc Params ABI preserves exact 32-byte offsets and packed bytes"
    (let [full-advect-def
          {:dao.postgraphics.model/definition :hash/advect-full-abi
           :version 1 :stage :compute
           :inputs [{:name :sim/pv :type [:vec :f32 2] :uniform false :units :state :domain :physics}
                    {:name :sim/wind-sample :type :f32 :uniform false :units :accel :domain :physics}
                    {:name :sim/bound-hi :type :f32 :uniform true :units :m :domain :physics}
                    {:name :sim/bound-lo :type :f32 :uniform true :units :m :domain :physics}
                    {:name :sim/wind-mode :type :u32 :uniform true :units :mode :domain :config}
                    {:name :sim/boundary-mode :type :u32 :uniform true :units :mode :domain :config}
                    {:name :sim/count :type :u32 :uniform true :units :count :domain :index}
                    {:name :sim/wind :type :f32 :uniform true :units :accel :domain :physics}
                    {:name :sim/drag :type :f32 :uniform true :units :scalar :domain :physics}
                    {:name :sim/dt :type :f32 :uniform true :units :seconds :domain :time}]
           :outputs [{:name :sim/next :type [:vec :f32 2] :units :state :domain :physics}]
           :constants [] :fields [] :textures [] :functions {}
           :bodies {:sim/next {:type :param :name :sim/pv}}}
          admitted (uast/admit full-advect-def)
          res (wgpu-uast/compile-wgsl
                admitted
                (basis-for admitted {:binding-realization :advect-compute-v1
                                     :entry :main :workgroup-size [64 1 1]
                                     :count-param :sim/count}))
          ul (get-in res [:layout :uniforms])]
      (is (= :ok (:status res)))
      (is (= 32 (:size ul)))
      (is (= [:sim/dt :sim/drag :sim/wind :sim/count
              :sim/boundary-mode :sim/wind-mode :sim/bound-lo :sim/bound-hi]
             (mapv :name (:members ul))))
      (is (= [0 4 8 12 16 20 24 28] (mapv :offset (:members ul))))
      (let [packed (wgpu-uast/pack-uniforms
                     res
                     {:sim/dt 0.5 :sim/drag 0.25 :sim/wind 1.0 :sim/count 64
                      :sim/boundary-mode 1 :sim/wind-mode 0 :sim/bound-lo 0.0 :sim/bound-hi 2.0})]
        (is (= :ok (:status packed)))
        (is (= 32 (:size packed)))
        (is (= [0 0 0 63] (subvec (:bytes packed) 0 4)))
        (is (= [64 0 0 0] (subvec (:bytes packed) 12 16)))
        (is (= [1 0 0 0] (subvec (:bytes packed) 16 20)))
        (is (= [0 0 0 64] (subvec (:bytes packed) 28 32))))))

  (testing "partial 3-param compute shader is refused under :advect-compute-v1 (P2-02) but works under :packed-uniform-v1"
    (let [partial-def {:dao.postgraphics.model/definition :hash/advect-partial
                       :version 1 :stage :compute
                       :inputs [{:name :sim/pv :type [:vec :f32 2] :uniform false :units :state :domain :physics}
                                {:name :sim/dt :type :f32 :uniform true :units :s :domain :time}
                                {:name :sim/drag :type :f32 :uniform true :units :s :domain :physics}
                                {:name :sim/count :type :u32 :uniform true :units :n :domain :index}]
                       :outputs [{:name :sim/next :type [:vec :f32 2] :units :state :domain :physics}]
                       :constants [] :fields [] :textures [] :functions {}
                       :bodies {:sim/next {:type :param :name :sim/pv}}}
          admitted (uast/admit partial-def)]
      (is (= :interface
             (:reason (wgpu-uast/lower-wgsl
                        admitted
                        (basis-for admitted {:binding-realization :advect-compute-v1
                                             :entry :main :workgroup-size [64 1 1]
                                             :count-param :sim/count})))))
      (is (= :ok
             (:status (wgpu-uast/compile-wgsl
                        admitted
                        (basis-for admitted {:binding-realization :packed-uniform-v1
                                             :entry :main :workgroup-size [64 1 1]
                                             :count-param :sim/count})))))))

  (testing "bonus advect check: :count-param must name canonical `count` member (refuses :sim/boundary-mode)"
    (let [admitted (uast/admit advect-def)
          r-bad-count (wgpu-uast/lower-wgsl
                        admitted
                        (basis-for admitted {:binding-realization :advect-compute-v1
                                             :entry :main :workgroup-size [64 1 1]
                                             :count-param :sim/boundary-mode}))
          r-bad-wind (wgpu-uast/lower-wgsl
                       admitted
                       (basis-for admitted {:binding-realization :advect-compute-v1
                                            :entry :main :workgroup-size [64 1 1]
                                            :count-param :sim/wind-mode}))]
      (is (= :refused (:status r-bad-count)))
      (is (= :interface (:reason r-bad-count)))
      (is (= :refused (:status r-bad-wind)))
      (is (= :interface (:reason r-bad-wind)))))

  (testing "excess fields (>2 read sources) in :advect-compute-v1 are refused (never silently dropped)"
    (let [excess-def {:dao.postgraphics.model/definition :hash/advect-excess
                      :version 1 :stage :compute
                      :inputs [{:name :sim/dt :type :f32 :uniform true :units :s :domain :time}
                               {:name :sim/drag :type :f32 :uniform true :units :s :domain :physics}
                               {:name :sim/wind :type :f32 :uniform true :units :accel :domain :physics}
                               {:name :sim/count :type :u32 :uniform true :units :n :domain :index}
                               {:name :sim/boundary-mode :type :u32 :uniform true :units :mode :domain :config}
                               {:name :sim/wind-mode :type :u32 :uniform true :units :mode :domain :config}
                               {:name :sim/bound-lo :type :f32 :uniform true :units :m :domain :physics}
                               {:name :sim/bound-hi :type :f32 :uniform true :units :m :domain :physics}]
                      :outputs [{:name :sim/next :type :f32 :units :s :domain :physics}]
                      :constants []
                      :fields [{:name :f/a :type :f32 :length 4}
                               {:name :f/b :type :f32 :length 4}
                               {:name :f/c :type :f32 :length 4}]
                      :textures [] :functions {}
                      :bodies {:sim/next {:type :param :name :sim/dt}}}
          admitted (uast/admit excess-def)]
      (is (= :interface
             (:reason (wgpu-uast/lower-wgsl
                        admitted
                        (basis-for admitted {:binding-realization :advect-compute-v1
                                             :entry :main :workgroup-size [64 1 1]
                                             :count-param :sim/count}))))))))


(deftest malformed-peer-data-total-refusal-p2-04-test
  (testing "malformed peer containers and excessive nesting return :refused without throwing"
    ;; Codex P2-04 counterexample
    (let [r1 (wgpu-uast/lower-wgsl {:status :admitted :key {} :graph {:constants 1}} {})]
      (is (= :refused (:status r1))))
    (doseq [bad-graph [{:stage :fragment :inputs 1 :outputs [] :bodies {}}
                       {:stage :fragment :inputs [] :outputs 1 :bodies {}}
                       {:stage :fragment :inputs [] :outputs [{:name :a/b :type :f32}] :bodies 1}
                       {:stage :fragment :inputs [] :outputs [{:name :a/b :type :f32}] :bodies {} :fields 1}
                       {:stage :fragment :inputs [] :outputs [{:name :a/b :type :f32}] :bodies {} :functions 1}
                       {:stage :fragment :inputs [] :outputs [{:name :a/b :type :f32}] :bodies {} :constants [1]}]]
      (let [r (wgpu-uast/lower-wgsl {:status :admitted :key {} :graph bad-graph} {})]
        (is (= :refused (:status r)) (pr-str bad-graph))))
    ;; Deeply nested legacy AST (>48 depth) refused cleanly without stack overflow
    (let [deep-body (reduce (fn [acc _] {:type :call :op :neg :args [acc]})
                            {:type :literal :value 1.0 :value-type :f32}
                            (range 55))
          deep-graph {:stage :fragment :inputs [] :outputs [{:name :out :type :f32}]
                      :bodies {:out deep-body} :constants [] :fields [] :textures [] :functions {}}
          a (world/address deep-graph)
          r (wgpu-uast/lower-wgsl
              {:status :admitted :graph deep-graph
               :key {:graph a :stage :fragment :uniformity {:out :uniform} :constants {}}}
              {:manifest manifest-v1 :approved [a manifest-v1]
               :binding-realization :legacy-material-v1 :entry :material
               :attribute-signature [] :precision :f32 :features #{} :layout []})
          very-deep-body (reduce (fn [acc _] {:type :call :op :neg :args [acc]})
                                 {:type :literal :value 1.0 :value-type :f32}
                                 (range 150))
          very-deep-graph (assoc deep-graph :bodies {:out very-deep-body})
          r-very-deep (wgpu-uast/lower-wgsl
                        {:status :admitted :graph very-deep-graph
                         :key {:graph a :stage :fragment :uniformity {:out :uniform} :constants {}}}
                        {:manifest manifest-v1 :approved [a manifest-v1]
                         :binding-realization :legacy-material-v1 :entry :material
                         :attribute-signature [] :precision :f32 :features #{} :layout []})]
      (is (= :refused (:status r)))
      (is (= :refused (:status r-very-deep)))))

  (testing "P2-04 R2: malformed basis values (##NaN features, duplicate #{1 1.0}, ##Inf manifest) return :refused cleanly"
    (let [hot (uast/admit heat-ramp-def)
          addr (get-in hot [:key :graph])
          r-nan (wgpu-uast/lower-wgsl hot (basis-for hot {:features #{##NaN}}))
          r-dup (wgpu-uast/lower-wgsl hot (basis-for hot {:features #{1 1.0}}))
          r-inf (wgpu-uast/lower-wgsl hot (assoc (basis-for hot)
                                                 :manifest ##Inf
                                                 :approved [addr ##Inf]))]
      (is (= :refused (:status r-nan)))
      (is (= :refused (:status r-dup)))
      (is (= :refused (:status r-inf)))))

  (testing "P2-04 R3: 150-deep :domain, 150-deep legacy expr, and sorted-map inputs refuse cleanly with zero world/address calls"
    (let [hot (uast/admit heat-ramp-def)
          deep-domain (reduce (fn [acc _] {:nested acc}) :test (range 150))
          deep-domain-graph {:stage :fragment
                             :inputs [{:name :p/x :type :f32 :uniform false :units :s :domain deep-domain}]
                             :outputs [{:name :p/out :type :f32 :units :s :domain :test}]
                             :constants [] :fields [] :textures [] :functions {}
                             :bodies {:p/out {:type :param :name :p/x}}}
          deep-domain-adm {:status :admitted
                           :graph deep-domain-graph
                           :key {:graph (world/address {:placeholder :domain})
                                 :stage :fragment :uniformity {:p/out :varying} :constants {}}}
          deep-domain-opts {:manifest manifest-v1
                            :approved [(world/address {:placeholder :domain}) manifest-v1]
                            :binding-realization :legacy-material-v1 :entry :material
                            :attribute-signature [[:p/x :f32 false]] :precision :f32
                            :features #{} :layout []}
          deep-legacy-body (reduce (fn [acc _] {:type :call :op :neg :args [acc]})
                                   {:type :literal :value 1.0 :value-type :f32}
                                   (range 150))
          deep-legacy-graph {:stage :fragment :inputs [] :outputs [{:name :out :type :f32}]
                             :bodies {:out deep-legacy-body}
                             :constants [] :fields [] :textures [] :functions {}}
          deep-legacy-adm {:status :admitted
                           :graph deep-legacy-graph
                           :key {:graph (world/address {:placeholder :legacy})
                                 :stage :fragment :uniformity {:out :uniform} :constants {}}}
          deep-legacy-opts {:manifest manifest-v1
                            :approved [(world/address {:placeholder :legacy}) manifest-v1]
                            :binding-realization :legacy-material-v1 :entry :material
                            :attribute-signature [] :precision :f32 :features #{} :layout []}
          catch-reason (fn [f]
                         (try (f) nil
                              (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) e
                                (:reason (ex-data e)))))]
      ;; 150-deep :domain refused across lower-wgsl, wgpu/specialization-key, wgpu/specialize
      (is (= :refused (:status (wgpu-uast/lower-wgsl deep-domain-adm deep-domain-opts))))
      (is (= :specialization-pins (catch-reason #(gpu/specialization-key deep-domain-adm deep-domain-opts))))
      (is (= :specialization-pins (catch-reason #(gpu/specialize deep-domain-adm deep-domain-opts))))
      ;; 150-deep legacy expr refused across lower-wgsl, wgpu/specialization-key, wgpu/specialize
      (is (= :refused (:status (wgpu-uast/lower-wgsl deep-legacy-adm deep-legacy-opts))))
      (is (= :specialization-pins (catch-reason #(gpu/specialization-key deep-legacy-adm deep-legacy-opts))))
      (is (= :specialization-pins (catch-reason #(gpu/specialize deep-legacy-adm deep-legacy-opts))))
      ;; sorted-map inputs never throw ClassCastException
      (is (= :refused (:status (wgpu-uast/lower-wgsl (sorted-map 1 1) {}))))
      (is (= :refused (:status (wgpu-uast/lower-wgsl hot (sorted-map 1 1)))))
      (is (= :refused (:status (wgpu-uast/lower-wgsl hot (basis-for hot {:source-derivation (sorted-map 1 1)})))))
      (is (= :specialization-pins (catch-reason #(gpu/specialization-key (sorted-map 1 1) {}))))
      (is (= :specialization-pins (catch-reason #(gpu/specialize (sorted-map 1 1) {}))))
      (is (= :specialization-pins (catch-reason #(gpu/specialization-key hot (sorted-map 1 1)))))
      ;; CLJ instrumentation: prove world/address is NEVER called before refusal on 150-deep inputs
      ;; including PersistentQueue (which satisfies coll?/list? but not seq?)
      #?(:cljd nil
         :clj
         (let [calls (atom 0)
               orig world/address
               queue-domain (conj clojure.lang.PersistentQueue/EMPTY (nth (iterate vector :x) 150))
               queue-domain-adm (assoc-in deep-domain-adm [:graph :inputs 0 :domain] queue-domain)]
           (with-redefs [world/address (fn [x] (swap! calls inc) (orig x))]
             (is (= :refused (:status (wgpu-uast/lower-wgsl deep-domain-adm deep-domain-opts))))
             (is (= :refused (:status (wgpu-uast/lower-wgsl deep-legacy-adm deep-legacy-opts))))
             (is (= :refused (:status (wgpu-uast/lower-wgsl queue-domain-adm deep-domain-opts))))
             (is (= :specialization-pins (catch-reason #(gpu/specialization-key deep-domain-adm deep-domain-opts))))
             (is (= :specialization-pins (catch-reason #(gpu/specialization-key deep-legacy-adm deep-legacy-opts))))
             (is (= :specialization-pins (catch-reason #(gpu/specialization-key queue-domain-adm deep-domain-opts))))
             (is (= :specialization-pins (catch-reason #(gpu/specialize deep-domain-adm deep-domain-opts))))
             (is (= :specialization-pins (catch-reason #(gpu/specialize deep-legacy-adm deep-legacy-opts))))
             (is (= :specialization-pins (catch-reason #(gpu/specialize queue-domain-adm deep-domain-opts))))
             (is (= 0 @calls) "world/address must not be called before bounded structural validation")))))))


(deftest pack-uniforms-binary32-overflow-and-boundaries-p2-05-test
  (let [l-scalar (wgpu-uast/uniform-layout [{:name :a :type :f32}])
        l-vec (wgpu-uast/uniform-layout [{:name :v :type [:vec :f32 2]}])
        l-mat (wgpu-uast/uniform-layout [{:name :m :type [:mat :f32 2]}])
        l-arr (wgpu-uast/uniform-layout [{:name :arr :type [:array [:vec :f32 4] 1]}])
        l-ranged (wgpu-uast/uniform-layout [{:name :r :type :f32 :range [0.0 1.0]}])]
    ;; Codex P2-05 counterexample: 1e40 overflows binary32 to +Inf -> refused!
    (is (= :f32-overflow (:reason (wgpu-uast/pack-uniforms l-scalar {:a 1e40}))))
    (is (= :f32-overflow (:reason (wgpu-uast/pack-uniforms l-scalar {:a -1e40}))))
    (is (= :f32-overflow (:reason (wgpu-uast/pack-uniforms l-scalar {:a 3.4028235677973366e38}))))
    (is (= :f32-overflow (:reason (wgpu-uast/pack-uniforms l-vec {:v [1.0 1e40]}))))
    (is (= :f32-overflow (:reason (wgpu-uast/pack-uniforms l-mat {:m [1.0 0.0 0.0 1e40]}))))
    (is (= :f32-overflow (:reason (wgpu-uast/pack-uniforms l-arr {:arr [[1.0 0.0 0.0 -1e40]]}))))
    ;; Max finite binary32: (2 - 2^-23) * 2^127 = 0x7f7fffff -> [255 255 127 127]
    (let [max-f32 (wgpu-uast/pack-uniforms l-scalar {:a 3.4028234663852886e38})]
      (is (= :ok (:status max-f32)))
      (is (= [255 255 127 127] (:bytes max-f32))))
    ;; Min positive binary32 subnormal: 2^-149 = 0x00000001 -> [1 0 0 0]
    (let [min-sub (wgpu-uast/pack-uniforms l-scalar {:a 1.401298464324817e-45})]
      (is (= :ok (:status min-sub)))
      (is (= [1 0 0 0] (:bytes min-sub))))
    ;; Represented binary32 range enforcement
    (is (= :ok (:status (wgpu-uast/pack-uniforms l-ranged {:r 1.0}))))
    (is (= :param-out-of-range (:reason (wgpu-uast/pack-uniforms l-ranged {:r 1.0000001}))))))


;; =============================================================================
;; Pure 4-Runtime Portable WGSL SSA Expression Evaluator (P2-06)
;; =============================================================================

(defn- ws-code?
  [c]
  (or (= c 32) (= c 9) (= c 10) (= c 13)))


(defn- digit-code?
  [c]
  (<= 48 c 57))


(defn- ident-start?
  [c]
  (or (<= 65 c 90) (<= 97 c 122) (= c 95)))


(defn- ident-part?
  [c]
  (or (ident-start? c) (digit-code? c)))


(defn- parse-dec-int
  [s]
  (let [n (text/unit-count s)
        neg? (and (pos? n) (= 45 (text/code-unit s 0)))
        start (if neg? 1 0)
        mag (loop [i start acc 0]
              (if (= i n)
                acc
                (recur (inc i) (+ (* acc 10) (- (text/code-unit s i) 48)))))]
    (if neg? (- mag) mag)))


(defn- parse-wgsl-float
  [s]
  (let [n (text/unit-count s)
        neg? (and (pos? n) (= 45 (text/code-unit s 0)))
        start (if neg? 1 0)
        e-idx (loop [i start]
                (cond
                  (= i n) nil
                  (or (= 101 (text/code-unit s i)) (= 69 (text/code-unit s i))) i
                  :else (recur (inc i))))
        mant-end (or e-idx n)
        exp-part (if e-idx (parse-dec-int (subs s (inc e-idx) n)) 0)
        [digits frac-cnt]
        (loop [i start seen-dot? false ds [] fc 0]
          (if (= i mant-end)
            [ds fc]
            (let [c (text/code-unit s i)]
              (if (= c 46)
                (recur (inc i) true ds fc)
                (recur (inc i) seen-dot? (conj ds (- c 48)) (if seen-dot? (inc fc) fc))))))
        val (hfloat/decimal->float digits (- exp-part frac-cnt))]
    (hfloat/signed neg? val)))


(defn- wgsl-tokenize
  [s]
  (let [n (text/unit-count s)]
    (loop [i 0 toks []]
      (if (>= i n)
        toks
        (let [c (text/code-unit s i)]
          (cond
            (ws-code? c) (recur (inc i) toks)

            (digit-code? c)
            (let [j (loop [k i]
                      (if (< k n)
                        (let [ck (text/code-unit s k)]
                          (cond
                            (or (digit-code? ck) (= ck 46)) (recur (inc k))
                            (or (= ck 101) (= ck 69))
                            (let [k1 (inc k)
                                  k2 (if (and (< k1 n)
                                              (or (= 43 (text/code-unit s k1))
                                                  (= 45 (text/code-unit s k1))))
                                       (inc k1) k1)]
                              (recur k2))
                            :else k))
                        k))
                  suf (when (< j n) (text/code-unit s j))]
              (cond
                (= suf 105) (recur (inc j) (conj toks [:i32 (parse-dec-int (subs s i j))]))
                (= suf 117) (recur (inc j) (conj toks [:u32 (parse-dec-int (subs s i j))]))
                (= suf 102) (recur (inc j) (conj toks [:f32 (parse-wgsl-float (subs s i j))]))
                :else (recur j (conj toks [:num (parse-dec-int (subs s i j))]))))

            (ident-start? c)
            (let [j (loop [k (inc i)]
                      (if (and (< k n) (ident-part? (text/code-unit s k)))
                        (recur (inc k))
                        k))
                  w (subs s i j)]
              ;; Handle parameterized vector constructors like vec2<i32>, vec3<f32>
              (if (and (< j n) (= 60 (text/code-unit s j))
                       (or (= w "vec2") (= w "vec3") (= w "vec4")))
                (let [gt (loop [k (inc j)]
                           (if (and (< k n) (not= 62 (text/code-unit s k)))
                             (recur (inc k))
                             k))]
                  (recur (inc gt) (conj toks [:ident (subs s i (inc gt))])))
                (recur j (conj toks [:ident w]))))

            :else
            (let [c2 (when (< (inc i) n) (text/code-unit s (inc i)))
                  two (when c2 (subs s i (+ i 2)))]
              (if (contains? #{"<=" ">=" "==" "!="} two)
                (recur (+ i 2) (conj toks [:op two]))
                (recur (inc i) (conj toks [:op (subs s i (inc i))]))))))))))


(defn- wgsl-wrap-i32
  [n]
  (let [m (mod n 4294967296)]
    (if (>= m 2147483648) (- m 4294967296) m)))


(defn- wgsl-wrap-u32
  [n]
  (mod n 4294967296))


(defn- wgsl-floor-d
  [x]
  (let [xd (* 1.0 x)
        t (integer/trunc-native xd)]
    (if (and (neg? xd) (not= xd (* 1.0 t)))
      (* 1.0 (dec t))
      (* 1.0 t))))


(defn- wgsl-round-even
  [x]
  (let [xd (* 1.0 x)
        below (wgsl-floor-d xd)
        frac (- xd below)
        r (cond
            (> frac 0.5) (+ below 1.0)
            (< frac 0.5) below
            (even? (integer/trunc-native below)) below
            :else (+ below 1.0))]
    (* 1.0 r)))


(defn- wgsl-sqrt
  [x]
  (let [xd (* 1.0 x)]
    (if (<= xd 0.0)
      0.0
      (loop [g (if (> xd 1.0) xd 1.0) k 0]
        (if (= k 30)
          g
          (recur (* 0.5 (+ g (/ xd g))) (inc k)))))))


(defn- wgsl-lift
  [f & xs]
  (if (some vector? xs)
    (let [w (count (first (filter vector? xs)))]
      (mapv (fn [i] (apply f (map #(if (vector? %) (nth % i) %) xs))) (range w)))
    (apply f xs)))


(defn- wgsl-apply-binop
  [op [t1 v1] [_t2 v2]]
  (let [int-k (cond (= t1 :i32) :i32 (= t1 :u32) :u32 :else nil)
        wrap (if (= int-k :i32) wgsl-wrap-i32 wgsl-wrap-u32)]
    (cond
      (= op "+") [t1 (if int-k (wgsl-lift #(wrap (+ %1 %2)) v1 v2) (wgsl-lift + v1 v2))]
      (= op "-") [t1 (if int-k (wgsl-lift #(wrap (- %1 %2)) v1 v2) (wgsl-lift - v1 v2))]
      (= op "*") [t1 (if int-k (wgsl-lift #(wrap (* %1 %2)) v1 v2) (wgsl-lift * v1 v2))]
      (= op "/") [t1 (if int-k (wgsl-lift #(wrap (quot %1 %2)) v1 v2) (wgsl-lift / v1 v2))]
      (= op "%") [t1 (wgsl-lift #(wrap (rem %1 %2)) v1 v2)]
      (= op "<") [:bool (wgsl-lift < v1 v2)]
      (= op "<=") [:bool (wgsl-lift <= v1 v2)]
      (= op ">") [:bool (wgsl-lift > v1 v2)]
      (= op ">=") [:bool (wgsl-lift >= v1 v2)]
      (= op "==") [:bool (wgsl-lift = v1 v2)]
      (= op "!=") [:bool (wgsl-lift not= v1 v2)]
      (= op "&") [:bool (wgsl-lift #(and %1 %2) v1 v2)]
      :else (throw (ex-info "Unsupported WGSL eval op" {:op op})))))


(defn- wgsl-apply-call
  [fname args]
  (let [vals (mapv second args)
        [t0 v0] (first args)]
    (cond
      (= fname "vec2<i32>") [:i32 (if (= 1 (count vals)) [v0 v0] vals)]
      (= fname "vec3<f32>") [:f32 (if (= 1 (count vals)) [v0 v0 v0] vals)]
      (= fname "i32") [:i32 (wgsl-wrap-i32 (integer/trunc-native v0))]
      (= fname "u32") [:u32 (wgsl-wrap-u32 (integer/trunc-native v0))]
      (= fname "f32") [:f32 (* 1.0 v0)]
      (= fname "floor") [:f32 (wgsl-lift wgsl-floor-d v0)]
      (= fname "round") [:f32 (wgsl-lift wgsl-round-even v0)]
      (= fname "inverseSqrt") [:f32 (wgsl-lift #(/ 1.0 (wgsl-sqrt %)) v0)]
      (= fname "clamp") [t0 (wgsl-lift (fn [x lo hi] (min (max x lo) hi)) (nth vals 0) (nth vals 1) (nth vals 2))]
      (= fname "dot") [:f32 (reduce + (map * (nth vals 0) (nth vals 1)))]
      (= fname "normalize") [:f32 (let [len (wgsl-sqrt (reduce + (map * v0 v0)))]
                                    ;; Match WGSL `v / length(v)` where 0/0 produces NaN, so zero-vector
                                    ;; parity genuinely depends on the emitted `select` guard (P2-06).
                                    (if (zero? len)
                                      (mapv (constantly ##NaN) v0)
                                      (mapv #(/ % len) v0)))]
      (= fname "output_rgb") [t0 v0]
      (= fname "output_rgba") [t0 v0]
      (= fname "select")
      (let [[fv tv cv] vals]
        [t0 (if (vector? cv)
              (mapv (fn [f t c] (if c t f)) fv tv cv)
              (if cv tv fv))])
      :else (throw (ex-info "Unsupported WGSL eval call" {:fn fname})))))


(declare wgsl-parse-bitand)


(defn- wgsl-parse-primary
  [toks env]
  (let [[kind v] (first toks)
        rest-t (subvec toks 1)]
    (cond
      (= kind :i32) [[:i32 v] rest-t]
      (= kind :u32) [[:u32 v] rest-t]
      (= kind :f32) [[:f32 v] rest-t]
      (= kind :num) [[:i32 v] rest-t]
      (and (= kind :op) (= v "-"))
      (let [[[tk vv] r] (wgsl-parse-primary rest-t env)]
        [[tk (if (= tk :i32) (wgsl-wrap-i32 (- vv)) (- vv))] r])

      (and (= kind :op) (= v "("))
      (let [[res r] (wgsl-parse-bitand rest-t env)]
        [res (subvec r 1)])

      (= kind :ident)
      (cond
        (= v "true") [[:bool true] rest-t]
        (= v "false") [[:bool false] rest-t]
        (and (seq rest-t) (= [:op "("] (first rest-t)))
        (loop [r (subvec rest-t 1) args []]
          (if (= [:op ")"] (first r))
            [(wgsl-apply-call v args) (subvec r 1)]
            (let [[a r1] (wgsl-parse-bitand r env)
                  r2 (if (= [:op ","] (first r1)) (subvec r1 1) r1)]
              (recur r2 (conj args a)))))
        :else [(get env v) rest-t])

      :else (throw (ex-info "Unexpected WGSL token" {:tok (first toks)})))))


(defn- wgsl-parse-bin-level
  [toks env sub-fn ops]
  (let [[lhs r] (sub-fn toks env)]
    (loop [acc lhs rem-t r]
      (if (and (seq rem-t) (= :op (ffirst rem-t)) (contains? ops (second (first rem-t))))
        (let [op (second (first rem-t))
              [rhs r2] (sub-fn (subvec rem-t 1) env)]
          (recur (wgsl-apply-binop op acc rhs) r2))
        [acc rem-t]))))


(defn- wgsl-parse-mul
  [toks env]
  (wgsl-parse-bin-level toks env wgsl-parse-primary #{"*" "/" "%"}))


(defn- wgsl-parse-add
  [toks env]
  (wgsl-parse-bin-level toks env wgsl-parse-mul #{"+" "-"}))


(defn- wgsl-parse-cmp
  [toks env]
  (wgsl-parse-bin-level toks env wgsl-parse-add #{"<" "<=" ">" ">=" "==" "!="}))


(defn- wgsl-parse-bitand
  [toks env]
  (wgsl-parse-bin-level toks env wgsl-parse-cmp #{"&"}))


(defn- eval-wgsl-ssa-module
  "Execute the straight-line SSA `let vN: T = <expr>;` statements and `return`
   of a compiled WGSL fragment shader entry point, returning the computed value."
  [wgsl]
  (let [lines (str/split-lines wgsl)
        entry-lines (loop [rem-lines lines in-entry? false]
                      (if (empty? rem-lines)
                        []
                        (let [l (str/trim (first rem-lines))]
                          (if in-entry?
                            rem-lines
                            (recur (rest rem-lines)
                                   (or (str/starts-with? l "@fragment")
                                       (str/starts-with? l "fn fs_main(")))))))]
    (reduce
      (fn [env raw-line]
        (let [line (str/trim raw-line)]
          (cond
            (str/starts-with? line "let ")
            (let [colon (str/index-of line ":")
                  eq (str/index-of line " = ")
                  semi (str/last-index-of line ";")
                  vname (str/trim (subs line 4 colon))
                  rhs (subs line (+ eq 3) semi)
                  [typed-val _] (wgsl-parse-bitand (wgsl-tokenize rhs) env)]
              (assoc env vname typed-val))

            (str/starts-with? line "return ")
            (let [semi (str/last-index-of line ";")
                  rhs (subs line 7 semi)
                  [[_ val] _] (wgsl-parse-bitand (wgsl-tokenize rhs) env)]
              (reduced val))

            :else env)))
      {}
      entry-lines)))


(defn- approx=
  [a b tol]
  (if (vector? a)
    (and (vector? b) (= (count a) (count b))
         (every? true? (map #(approx= %1 %2 tol) a b)))
    (if (and (number? a) (number? b))
      (let [d (- a b)]
        (<= (if (neg? d) (- d) d) tol))
      (= a b))))


(deftest ssa-dominance-and-cpu-semantic-parity-p2-06-test
  (testing "identical nested expressions in both branches and after structured :if never leak branch-local SSA names"
    (let [shared-expr {:type :call :op :add
                       :args [{:type :param :name :s/x}
                              {:type :literal :value 2.0 :value-type :f32}]}
          dom-def {:dao.postgraphics.model/definition :test/ssa-dominance
                   :version 1 :stage :fragment
                   :inputs [{:name :s/x :type :f32 :range [1 10] :uniform false :units :s :domain :test}]
                   :outputs [{:name :s/out :type :f32 :units :s :domain :test}]
                   :constants [] :fields [] :textures [] :functions {}
                   :bodies
                   {:s/out
                    {:type :call :op :add
                     :args [{:type :if
                             :test {:type :call :op :greater
                                    :args [{:type :param :name :s/x}
                                           {:type :literal :value 5.0 :value-type :f32}]}
                             :then {:type :call :op :div
                                    :args [shared-expr {:type :literal :value 2.0 :value-type :f32}]}
                             :else {:type :call :op :div
                                    :args [shared-expr {:type :literal :value 4.0 :value-type :f32}]}}
                            shared-expr]}}}
          admitted (uast/admit dom-def)
          res (wgpu-uast/compile-wgsl admitted (basis-for admitted))
          wgsl (:wgsl res)]
      (is (= :ok (:status res)))
      ;; shared-expr appears once in then, once in else, once after if, plus outer add = 4 distinct `+` ops
      (is (= 4 (count-occurrences wgsl " + ")))))

  (testing "repeated :invoke inside and outside :fold emits independent SSA scopes"
    (let [fold-inv-def {:dao.postgraphics.model/definition :test/fold-invoke-ssa
                        :version 1 :stage :fragment
                        :inputs [{:name :s/x :type :f32 :uniform false :units :s :domain :test}]
                        :outputs [{:name :s/out :type :f32 :units :s :domain :test}]
                        :constants []
                        :fields [{:name :f/w :type :f32 :length 2}]
                        :textures []
                        :functions {:fn/dbl {:params [:fn/v]
                                             :body {:type :call :op :add
                                                    :args [{:type :param :name :fn/v}
                                                           {:type :param :name :fn/v}]}}}
                        :bodies
                        {:s/out
                         {:type :call :op :add
                          :args [{:type :invoke :name :fn/dbl :args [{:type :param :name :s/x}]}
                                 {:type :fold :over :f/w
                                  :count {:type :literal :value 2 :value-type :i32}
                                  :init {:type :literal :value 0.0 :value-type :f32}
                                  :body {:type :call :op :add
                                         :args [{:type :fold/acc}
                                                {:type :invoke :name :fn/dbl
                                                 :args [{:type :fold/element}]}]}}]}}}
          admitted (uast/admit fold-inv-def)
          res (wgpu-uast/compile-wgsl admitted (basis-for admitted))]
      (is (= :ok (:status res)))
      (is (= {:s/out 5.0}
             (:outputs (uast/evaluate admitted {:params {:s/x 1.0} :fields {:f/w [0.5 1.0]}}))))))

  (testing "table-driven WGSL SSA execution matches dao.postgraphics.uast/evaluate numerically (P2-06)"
    (doseq [[label out-t body expected]
            [[:i32-div-pos :i32 {:type :call :op :div :args [{:type :literal :value 7 :value-type :i32}
                                                             {:type :literal :value 2 :value-type :i32}]} 3]
             [:i32-div-neg :i32 {:type :call :op :div :args [{:type :literal :value -7 :value-type :i32}
                                                             {:type :literal :value 2 :value-type :i32}]} -3]
             [:i32-mod-neg-div :i32 {:type :call :op :mod :args [{:type :literal :value 7 :value-type :i32}
                                                                 {:type :literal :value -3 :value-type :i32}]} -2]
             [:vec-i32-mod [:vec :i32 2] {:type :call :op :mod
                                          :args [{:type :literal :value [-7 7] :value-type [:vec :i32 2]}
                                                 {:type :literal :value [3 -2] :value-type [:vec :i32 2]}]} [2 -1]]
             [:u32-div :u32 {:type :call :op :div :args [{:type :literal :value 17 :value-type :u32}
                                                         {:type :literal :value 5 :value-type :u32}]} 3]
             [:u32-mod :u32 {:type :call :op :mod :args [{:type :literal :value 17 :value-type :u32}
                                                         {:type :literal :value 5 :value-type :u32}]} 2]
             [:u32-neg :u32 {:type :call :op :neg :args [{:type :literal :value 1 :value-type :u32}]} 4294967295]
             [:f32-round-even :f32 {:type :call :op :round :args [{:type :literal :value 2.5 :value-type :f32}]} 2.0]
             [:f32-mod :f32 {:type :call :op :mod :args [{:type :literal :value -1.5 :value-type :f32}
                                                         {:type :literal :value 2.0 :value-type :f32}]} 0.5]
             [:f32-rsqrt :f32 {:type :call :op :rsqrt :args [{:type :literal :value 4.0 :value-type :f32}]} 0.5]
             [:f32-norm-zero [:vec :f32 3] {:type :call :op :normalize
                                            :args [{:type :literal :value [0.0 0.0 0.0] :value-type [:vec :f32 3]}]} [0.0 0.0 0.0]]
             [:f32-norm-unit [:vec :f32 3] {:type :call :op :normalize
                                            :args [{:type :literal :value [3.0 4.0 0.0] :value-type [:vec :f32 3]}]} [0.6 0.8 0.0]]
             [:i32-cast-clamp :i32 {:type :call :op :i32 :args [{:type :literal :value 3.0e9 :value-type :f32}]} 2147483647]
             [:i32-cast-neg-clamp :i32 {:type :call :op :i32 :args [{:type :literal :value -3.0e9 :value-type :f32}]} -2147483648]
             [:u32-cast-clamp :u32 {:type :call :op :u32 :args [{:type :literal :value -5.0 :value-type :f32}]} 0]
             [:u32-cast-hi-clamp :u32 {:type :call :op :u32 :args [{:type :literal :value 5.0e9 :value-type :f32}]} 4294967295]]]
      (let [d {:dao.postgraphics.model/definition (keyword "test" (name label))
               :version 1 :stage :fragment :inputs []
               :outputs [{:name :t/out :type out-t :units :scalar :domain :test}]
               :constants [] :fields [] :textures [] :functions {}
               :bodies {:t/out body}}
            a (uast/admit d)
            ev (get-in (uast/evaluate a {:params {} :fields {}}) [:outputs :t/out])
            res (wgpu-uast/compile-wgsl a (basis-for a))
            wgsl-val (eval-wgsl-ssa-module (:wgsl res))]
        (is (= :admitted (:status a)) (name label))
        (is (approx= expected ev 1e-6) (str (name label) " CPU oracle"))
        (is (= :ok (:status res)) (name label))
        (is (approx= ev wgsl-val 1e-6)
            (str (name label) " WGSL SSA evaluation " wgsl-val " must match CPU " ev)))))

  (testing "P2-06 mutation check: removing the emitted select guard makes zero-vector normalize evaluate to NaN"
    (let [norm-zero-def {:dao.postgraphics.model/definition :test/norm-zero-mut
                         :version 1 :stage :fragment :inputs []
                         :outputs [{:name :t/out :type [:vec :f32 3] :units :vec :domain :test}]
                         :constants [] :fields [] :textures [] :functions {}
                         :bodies {:t/out {:type :call :op :normalize
                                          :args [{:type :literal :value [0.0 0.0 0.0] :value-type [:vec :f32 3]}]}}}
          a (uast/admit norm-zero-def)
          res (wgpu-uast/compile-wgsl a (basis-for a))
          guard "select(v0, normalize(v0), (dot(v0, v0) > 0.0f))"
          mutated-wgsl (str/replace (:wgsl res) guard "normalize(v0)")
          mutated-val (eval-wgsl-ssa-module mutated-wgsl)]
      (is (str/includes? (:wgsl res) guard))
      (is (not= (:wgsl res) mutated-wgsl))
      (is (= 3 (count mutated-val)))
      (is (every? #(not (<= % %)) mutated-val)
          (str "Unguarded normalize([0 0 0]) must yield NaN components, got: " mutated-val))
      (is (not (approx= [0.0 0.0 0.0] mutated-val 1e-6)))))

  (testing "R2-P0 & P1-06: invalid vector range read and invalid integer vector div/mod refused before lowering"
    (let [bad-vec-read {:dao.postgraphics.model/definition :test/bad-vec-read
                        :version 1 :stage :fragment
                        :inputs [{:name :p/d :type [:vec :i32 2] :range [0 1]
                                  :uniform true :units :n :domain :test}]
                        :outputs [{:name :t/out :type :i32 :units :n :domain :test}]
                        :constants []
                        :fields [{:name :p/f :type :i32 :length 1}]
                        :textures [] :functions {}
                        :bodies {:t/out {:type :read :field :p/f
                                         :index {:type :component :of {:type :param :name :p/d} :index 0}}}}
          bad-vec-ranged-div {:dao.postgraphics.model/definition :test/bad-vec-ranged-div
                              :version 1 :stage :fragment
                              :inputs [{:name :p/d :type [:vec :i32 2] :range [-2 2]
                                        :uniform true :units :n :domain :test}]
                              :outputs [{:name :t/out :type [:vec :i32 2] :units :vec :domain :test}]
                              :constants [] :fields [] :textures [] :functions {}
                              :bodies {:t/out {:type :call :op :div
                                               :args [{:type :literal :value [7 8] :value-type [:vec :i32 2]}
                                                      {:type :param :name :p/d}]}}}
          bad-vec-div {:dao.postgraphics.model/definition :test/bad-vec-div
                       :version 1 :stage :fragment :inputs []
                       :outputs [{:name :t/out :type [:vec :i32 2] :units :vec :domain :test}]
                       :constants [] :fields [] :textures [] :functions {}
                       :bodies {:t/out {:type :call :op :div
                                        :args [{:type :literal :value [7 8] :value-type [:vec :i32 2]}
                                               {:type :literal :value [0 2] :value-type [:vec :i32 2]}]}}}]
      (doseq [bad [bad-vec-read bad-vec-ranged-div bad-vec-div]]
        (let [admitted (uast/admit bad)]
          (is (= :refused (:status admitted)) (str (:dao.postgraphics.model/definition bad)))
          (is (= :not-admitted (:reason (wgpu-uast/lower-wgsl admitted {})))))))))


;; =============================================================================
;; 8. Hex <-> Byte-Vector Digest Round-Trip & wgpu.cljc Consolidation
;; =============================================================================

(deftest hex-bytes-round-trip-and-wgpu-consolidation-test
  (let [admitted (uast/admit heat-ramp-def)
        basis (basis-for admitted {:entry :material
                                   :binding-realization :legacy-material-v1
                                   :layout []})
        wgpu-key (gpu/specialization-key admitted basis)
        uast-key (uast/specialization-key admitted basis)
        hex (:digest uast-key)
        bs (:digest wgpu-key)]
    (is (= 64 (count hex)))
    (is (= 32 (count bs)))
    (is (= bs (wgpu-uast/hex->bytes hex)))
    (is (= hex (wgpu-uast/bytes->hex bs)))
    (is (= (:address uast-key) (:address wgpu-key)))
    (is (nil? (wgpu-uast/hex->bytes "not-hex")))
    (is (nil? (wgpu-uast/hex->bytes "ABC")))
    (is (nil? (wgpu-uast/bytes->hex [256])))
    (is (nil? (wgpu-uast/bytes->hex [-1])))))


;; =============================================================================
;; 8. Static Audit (CLJ): Zero Raw (str ...) WGSL Templates in uast.cljc & wgpu.cljc
;; =============================================================================

#?(:cljd nil
   :clj
   (deftest zero-raw-wgsl-templates-audit-test
     (let [read-forms (fn [path ns-sym]
                        (binding [*read-eval* false
                                  *ns* (the-ns ns-sym)]
                          (read-string {:read-cond :allow :features #{:clj}}
                                       (str "[" (slurp path) "]"))))
           wgsl-snippet? (fn [s]
                           (and (string? s)
                                (some #(str/includes? s %)
                                      ["fn " "struct " "@group(" "@binding("
                                       "@vertex" "@fragment" "@compute" "@workgroup_size"
                                       "var<" "vec2<f32>(" "vec3<f32>(" "vec4<f32>("
                                       "return " "let " "array<"])))
           strip-doc (fn [form]
                       (cond
                         (and (seq? form)
                              (contains? #{'def 'defonce} (first form))
                              (= 4 (count form))
                              (string? (nth form 2)))
                         (list (first form) (second form) (nth form 3))

                         (and (seq? form)
                              (contains? #{'defn 'defn-} (first form))
                              (>= (count form) 4)
                              (string? (nth form 2)))
                         (concat (list (first form) (second form)) (drop 3 form))

                         (and (seq? form)
                              (= 'ns (first form))
                              (>= (count form) 3)
                              (string? (nth form 2)))
                         (concat (list 'ns (second form)) (drop 3 form))

                         :else form))
           code-strings (fn [forms]
                          (filter string?
                                  (tree-seq coll? seq (map strip-doc forms))))
           str-calls (fn [forms]
                       (filter #(and (seq? %) (= 'str (first %)))
                               (tree-seq coll? seq (map strip-doc forms))))]
       (doseq [[path ns-sym] [["src/cljc/yang/postgraphics/wgpu/uast.cljc" 'yang.postgraphics.wgpu.uast]
                              ["src/cljc/yang/postgraphics/wgpu.cljc" 'yang.postgraphics.wgpu]]]
         (testing (str "zero raw WGSL templates or snippets in " path)
           (let [forms (read-forms path ns-sym)
                 bad-strings (vec (filter wgsl-snippet? (code-strings forms)))
                 bad-str-calls (vec (filter (fn [call]
                                              (some wgsl-snippet? (tree-seq coll? seq call)))
                                            (str-calls forms)))]
             (is (empty? bad-strings) (str "Found raw WGSL string literal: " bad-strings))
             (is (empty? bad-str-calls) (str "Found raw WGSL (str ...) template: " bad-str-calls))))))))
