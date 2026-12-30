(ns yang.wgsl-test
  (:require
    [clojure.string :as str]
    [clojure.test :refer [deftest is testing]]
    [yang.wgsl :as wgsl]))


;; =============================================================================
;; Test Helpers & Fixtures (§4.1 & §4.2)
;; =============================================================================

(defn- chebyshev-fn
  "Plain-data Chebyshev Clenshaw recurrence builder from yang.postgraphics.wgsl.md §4.1."
  [fn-name series]
  (let [n (dec (count series))]
    (into [:fn fn-name [[:z [:vec3 :f32]]] [:vec3 :f32]
           [:let :w [:* 2.0 :z]]]
          (conj
            (mapv (fn [k]
                    (let [bk (keyword (str "b" k))
                          bk1 (keyword (str "b" (inc k)))
                          bk2 (keyword (str "b" (+ k 2)))
                          ck [:call [:vec3 :f32] [:f32-lit (nth series k)]]]
                      [:let bk
                       (cond
                         (= k n) ck
                         (= k (dec n)) [:+ ck [:* :w bk1]]
                         :else [:- [:+ ck [:* :w bk1]] bk2])]))
                  (range n 0 -1))
            [:return [:- [:+ [:call [:vec3 :f32] [:f32-lit (nth series 0)]] [:* :z :b1]] :b2]]))))


(def ^:private sample-encode-series
  ["0.65849721431732177734375"
   "0.4086759984493255615234375"
   "-0.094305522739887237548828125"
   "0.0413260050117969512939453125"])


(def ^:private sample-decode-series
  ["0.3679719269275665283203125"
   "0.490373790264129638671875"
   "0.134181916713714599609375"])


(def ^:private srgb-library
  {:srgb_encode_hi (chebyshev-fn :srgb_encode_hi sample-encode-series)
   :srgb_decode_hi (chebyshev-fn :srgb_decode_hi sample-decode-series)
   :srgb_encode
   [:fn :srgb_encode [[:rgb [:vec3 :f32]]] [:vec3 :f32]
    [:let :c [:call :clamp :rgb [:call :vec3 0.0] [:call :vec3 1.0]]]
    [:let :z [:* [:- :c [:call [:vec3 :f32] [:f32-lit "0.501565396785736083984375"]]]
              [:call [:vec3 :f32] [:f32-lit "2.006281375885009765625"]]]]
    [:return [:call :select
              [:call :srgb_encode_hi :z]
              [:* 12.92 :c]
              [:<= :c [:call :vec3 0.0031308]]]]]
   :srgb_decode
   [:fn :srgb_decode [[:rgb [:vec3 :f32]]] [:vec3 :f32]
    [:let :c [:call :clamp :rgb [:call :vec3 0.0] [:call :vec3 1.0]]]
    [:let :z [:* [:- :c [:call [:vec3 :f32] [:f32-lit "0.520224988460540771484375"]]]
              [:call [:vec3 :f32] [:f32-lit "2.0843102931976318359375"]]]]
    [:return [:call :select
              [:call :srgb_decode_hi :z]
              [:/ :c 12.92]
              [:<= :c [:call :vec3 0.04045]]]]]
   :linear_rgb
   [:fn :linear_rgb [[:rgb [:vec3 :f32]]] [:vec3 :f32]
    [:return [:call :srgb_decode :rgb]]]
   :unused_helper
   [:fn :unused_helper [[:x :f32]] :f32
    [:return [:* :x 99.0]]]})


(def ^:private mesh-bindings-edn
  [[:struct :Vertex
    [[:position :vec3f {:location 0}]
     [:uv :vec2f {:location 1}]
     [:normal :vec3f {:location 2}]
     [:color :vec4f {:location 3}]]]
   [:struct :Matrices
    [[:mvp :mat4x4f]
     [:model :mat4x4f]
     [:inverse_model :mat4x4f]]]
   [:var {:group 0 :binding 0 :space :uniform} :matrices :Matrices]
   [:var {:group 1 :binding 1} :image_sampler :sampler]])


(defn- mesh-image-edn
  [image]
  (case image
    :linear
    [[:var {:group 1 :binding 0} :image [:texture-2d :f32]]
     [:fn :sample_image [[:uv :vec2f]] :vec4f
      [:return [:call :textureSample :image :image_sampler :uv]]]]
    :depth
    [[:var {:group 1 :binding 0} :image :texture-depth-2d]
     [:fn :sample_image [[:uv :vec2f]] :vec4f
      [:return [:call :vec4 [:call :textureSampleLevel :image :image_sampler :uv [:i32 0]] 0.0 0.0 1.0]]]]))


(defn- output-transfer-edn
  [target]
  [:fn :output_rgb [[:rgb :vec3f]] :vec3f
   (case target
     :linear [:return :rgb]
     :srgb-unorm [:return [:call :srgb_encode :rgb]])])


(defn- mesh-unlit-module
  [{:keys [target image] :or {target :linear image :linear}}]
  [:wgsl/module
   mesh-bindings-edn
   (mesh-image-edn image)
   (output-transfer-edn target)
   [:struct :Fragment
    [[:position :vec4f {:builtin :position}]
     [:uv :vec2f {:location 0}]
     [:color :vec4f {:location 3}]]]
   [:fn :vs_main [[:v :Vertex]] :Fragment {:stage :vertex}
    [:return [:call :Fragment
              [:* [:. :matrices :mvp] [:call :vec4 [:. :v :position] 1.0]]
              [:. :v :uv]
              [:. :v :color]]]]
   [:fn :fs_main [[:f :Fragment]] [:vec4f {:location 0}] {:stage :fragment}
    [:let :texel [:call :sample_image [:. :f :uv]]]
    [:return [:call :vec4
              [:call :output_rgb [:* [:. :texel :rgb] [:call :linear_rgb [:. [:. :f :color] :rgb]]]]
              [:* [:. :texel :a] [:. [:. :f :color] :a]]]]]])


(def ^:private compute-advect-module
  [:wgsl/module
   [:struct :Params
    [[:dt :f32]
     [:drag :f32]
     [:wind :f32]
     [:count :u32]]]
   [:var {:group 0 :binding 0 :space :storage :access :read} :src_field [:array :vec2f]]
   [:var {:group 0 :binding 1 :space :storage :access :read-write} :dst_field [:array :vec2f]]
   [:var {:group 0 :binding 2 :space :uniform} :params :Params]
   [:fn :main [[:gid :vec3u {:builtin :global_invocation_id}]] :void {:stage :compute :workgroup-size [64 1 1]}
    [:let :i [:. :gid :x]]
    [:if [:>= :i [:. :params :count]]
     [[:return]]]
    [:let :pv [:nth :src_field :i]]
    [:let :drag_factor [:- 1.0 [:* [:. :params :drag] [:. :params :dt]]]]
    [:let :v_next [:+ [:* [:. :pv :y] :drag_factor] [:* [:. :params :wind] [:. :params :dt]]]]
    [:let :p_next [:+ [:. :pv :x] [:* :v_next [:. :params :dt]]]]
    [:set! [:nth :dst_field :i] [:call [:vec2 :f32] :p_next :v_next]]]])


(def ^:private edge-float-golden-module
  [:wgsl/module
   [:const :SUBNORMAL_MIN 5e-324]
   [:const :ONE 1.0]
   [:const :ONE_NEXT 1.0000000000000002]
   [:const :SUM_01_02 0.30000000000000004]
   [:const :EXP_LO_POS 1e-4]
   [:const :EXP_LO_SCI 9.999999e-5]
   [:const :EXP_HI_POS 9999999.0]
   [:const :EXP_HI_SCI 1e7]
   [:const :POS_ZERO 0.0]
   [:const :NEG_ZERO -0.0]
   [:const :SRGB_THRESH 0.0031308]
   [:const :SRGB_SLOPE 12.92]
   [:const :EPS 1e-6]
   [:const :F32_TENTH [:f32 0.1]]
   [:const :F32_NEG_ZERO [:f32 -0.0]]
   [:const :F32_SUBNORMAL_MIN [:f32 1.401298464324817e-45]]
   [:const :F32_MAX [:f32 3.4028234663852886e38]]
   [:const :PINNED_C0 [:f32-lit "0.65849721431732177734375"]]])


(defn- diag-codes
  [res]
  (set (map :code (:diagnostics res))))


;; =============================================================================
;; 1. Content Hash & Empty Module
;; =============================================================================

(deftest content-hash-test
  (testing "SHA-256 of empty string matches standard lowercase 64-hex digest"
    (is (= "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
           (wgsl/content-hash ""))))

  (testing "empty module emits empty string with matching content-hash"
    (let [res (wgsl/emit [:wgsl/module])]
      (is (= :ok (:status res)))
      (is (= "" (:wgsl res)))
      (is (= "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
             (:content-hash res)))
      (is (= [] (:bindings res)))
      (is (= [] (:entry-points res)))
      (is (= [] (:diagnostics res))))))


;; =============================================================================
;; 2. Complete Golden Modules with Hard-Coded WGSL Bytes & Hard-Coded SHA-256
;;    (P1-1, P2-9: cross-runtime byte identity across CLJ / CLJS / CLJD / Jolt)
;; =============================================================================

(deftest chebyshev-clenshaw-golden-test
  (testing "chebyshev-fn emits exact Clenshaw lines matching srgb_transfer_test.clj patterns"
    (let [res (wgsl/emit [:wgsl/module (chebyshev-fn :srgb_encode_hi sample-encode-series)])
          expected (str "fn srgb_encode_hi(z: vec3<f32>) -> vec3<f32> {\n"
                        "    let w = 2.0 * z;\n"
                        "    let b3 = vec3<f32>(0.0413260050117969512939453125);\n"
                        "    let b2 = vec3<f32>(-0.094305522739887237548828125) + w * b3;\n"
                        "    let b1 = vec3<f32>(0.4086759984493255615234375) + w * b2 - b3;\n"
                        "    return vec3<f32>(0.65849721431732177734375) + z * b1 - b2;\n"
                        "}\n")]
      (is (= :ok (:status res)))
      (is (= expected (:wgsl res)))
      (is (= "42b3d91c85b6e364fbd3d3f3cbc302cacc93e284231184b010180461184c8bb4"
             (:content-hash res))))))


(deftest complete-golden-modules-hardcoded-digest-test
  (testing "P1-1 subnormal minimum 5e-324 has identical WGSL and SHA-256 across all 4 runtimes"
    (let [res (wgsl/emit [:wgsl/module [:const :C 5e-324]])]
      (is (= :ok (:status res)))
      (is (= "const C = 5e-324;\n" (:wgsl res)))
      (is (= "5823af7b064252536d7d6908dbef615263dfdd38495be7bc984193545b39474d"
             (:content-hash res)))))

  (testing "P1-1 + P2-9 edge-float golden module exact bytes and hard-coded SHA-256"
    (let [res (wgsl/emit edge-float-golden-module)
          expected (str "const SUBNORMAL_MIN = 5e-324;\n"
                        "const ONE = 1.0;\n"
                        "const ONE_NEXT = 1.0000000000000002;\n"
                        "const SUM_01_02 = 0.30000000000000004;\n"
                        "const EXP_LO_POS = 0.0001;\n"
                        "const EXP_LO_SCI = 9.999999e-5;\n"
                        "const EXP_HI_POS = 9999999.0;\n"
                        "const EXP_HI_SCI = 1e7;\n"
                        "const POS_ZERO = 0.0;\n"
                        "const NEG_ZERO = -0.0;\n"
                        "const SRGB_THRESH = 0.0031308;\n"
                        "const SRGB_SLOPE = 12.92;\n"
                        "const EPS = 1e-6;\n"
                        "const F32_TENTH = 0.10000000149011612f;\n"
                        "const F32_NEG_ZERO = -0.0f;\n"
                        "const F32_SUBNORMAL_MIN = 1.401298464324817e-45f;\n"
                        "const F32_MAX = 3.4028234663852886e38f;\n"
                        "const PINNED_C0 = 0.65849721431732177734375;\n")]
      (is (= :ok (:status res)))
      (is (= expected (:wgsl res)))
      (is (= "0618eb6b723e4a08b532d50ac5d3fabde499c24f4d7df39f54d9047af7e050e4"
             (:content-hash res)))))

  (testing "P2-9 complete type-correct mesh-unlit vertex+fragment golden bytes and hard-coded SHA-256"
    (let [res (wgsl/emit (mesh-unlit-module {:target :linear :image :linear})
                         {:library srgb-library})
          expected (str "fn srgb_decode_hi(z: vec3<f32>) -> vec3<f32> {\n"
                        "    let w = 2.0 * z;\n"
                        "    let b2 = vec3<f32>(0.134181916713714599609375);\n"
                        "    let b1 = vec3<f32>(0.490373790264129638671875) + w * b2;\n"
                        "    return vec3<f32>(0.3679719269275665283203125) + z * b1 - b2;\n"
                        "}\n"
                        "fn srgb_decode(rgb: vec3<f32>) -> vec3<f32> {\n"
                        "    let c = clamp(rgb, vec3(0.0), vec3(1.0));\n"
                        "    let z = (c - vec3<f32>(0.520224988460540771484375)) * vec3<f32>(2.0843102931976318359375);\n"
                        "    return select(srgb_decode_hi(z), c / 12.92, (c <= vec3(0.04045)));\n"
                        "}\n"
                        "fn linear_rgb(rgb: vec3<f32>) -> vec3<f32> {\n"
                        "    return srgb_decode(rgb);\n"
                        "}\n"
                        "struct Vertex {\n"
                        "    @location(0) position: vec3<f32>,\n"
                        "    @location(1) uv: vec2<f32>,\n"
                        "    @location(2) normal: vec3<f32>,\n"
                        "    @location(3) color: vec4<f32>,\n"
                        "}\n"
                        "struct Matrices {\n"
                        "    mvp: mat4x4<f32>,\n"
                        "    model: mat4x4<f32>,\n"
                        "    inverse_model: mat4x4<f32>,\n"
                        "}\n"
                        "@group(0) @binding(0) var<uniform> matrices: Matrices;\n"
                        "@group(1) @binding(1) var image_sampler: sampler;\n"
                        "@group(1) @binding(0) var image: texture_2d<f32>;\n"
                        "fn sample_image(uv: vec2<f32>) -> vec4<f32> {\n"
                        "    return textureSample(image, image_sampler, uv);\n"
                        "}\n"
                        "fn output_rgb(rgb: vec3<f32>) -> vec3<f32> {\n"
                        "    return rgb;\n"
                        "}\n"
                        "struct Fragment {\n"
                        "    @builtin(position) position: vec4<f32>,\n"
                        "    @location(0) uv: vec2<f32>,\n"
                        "    @location(3) color: vec4<f32>,\n"
                        "}\n"
                        "@vertex fn vs_main(v: Vertex) -> Fragment {\n"
                        "    return Fragment(matrices.mvp * vec4(v.position, 1.0), v.uv, v.color);\n"
                        "}\n"
                        "@fragment fn fs_main(f: Fragment) -> @location(0) vec4<f32> {\n"
                        "    let texel = sample_image(f.uv);\n"
                        "    return vec4(output_rgb(texel.rgb * linear_rgb(f.color.rgb)), texel.a * f.color.a);\n"
                        "}\n")]
      (is (= :ok (:status res)))
      (is (= expected (:wgsl res)))
      (is (= "1054933f234e6032a4bf32e4355408fdd95dfa2fbee012def56c7909c94790b9"
             (:content-hash res)))
      (is (= [{:group 0 :binding 0 :name :matrices :space :uniform :type :Matrices}
              {:group 1 :binding 0 :name :image :type [:texture-2d :f32]}
              {:group 1 :binding 1 :name :image_sampler :type :sampler}]
             (:bindings res)))
      (is (= [{:name :vs_main :stage :vertex}
              {:name :fs_main :stage :fragment}]
             (:entry-points res)))))

  (testing "P2-9 complete type-correct compute golden module exact bytes and hard-coded SHA-256"
    (let [res (wgsl/emit compute-advect-module)
          expected (str "struct Params {\n"
                        "    dt: f32,\n"
                        "    drag: f32,\n"
                        "    wind: f32,\n"
                        "    count: u32,\n"
                        "}\n"
                        "@group(0) @binding(0) var<storage, read> src_field: array<vec2<f32>>;\n"
                        "@group(0) @binding(1) var<storage, read_write> dst_field: array<vec2<f32>>;\n"
                        "@group(0) @binding(2) var<uniform> params: Params;\n"
                        "@compute @workgroup_size(64, 1, 1) fn main(@builtin(global_invocation_id) gid: vec3<u32>) {\n"
                        "    let i = gid.x;\n"
                        "    if (i >= params.count) {\n"
                        "        return;\n"
                        "    }\n"
                        "    let pv = src_field[i];\n"
                        "    let drag_factor = 1.0 - params.drag * params.dt;\n"
                        "    let v_next = pv.y * drag_factor + params.wind * params.dt;\n"
                        "    let p_next = pv.x + v_next * params.dt;\n"
                        "    dst_field[i] = vec2<f32>(p_next, v_next);\n"
                        "}\n")]
      (is (= :ok (:status res)))
      (is (= expected (:wgsl res)))
      (is (= "cbf6ce93f0e41927ba91b02c19d1eeb60127c0ba2ce25877f63833889a93c0cc"
             (:content-hash res)))
      (is (= [{:group 0 :binding 0 :name :src_field :space :storage :access :read :type [:array :vec2f]}
              {:group 0 :binding 1 :name :dst_field :space :storage :access :read-write :type [:array :vec2f]}
              {:group 0 :binding 2 :name :params :space :uniform :type :Params}]
             (:bindings res)))
      (is (= [{:name :main :stage :compute :workgroup-size [64 1 1]}]
             (:entry-points res)))))

  (testing "mesh-unlit-module with :srgb-unorm target splices both encode and decode chains"
    (let [res (wgsl/emit (mesh-unlit-module {:target :srgb-unorm :image :depth})
                         {:library srgb-library})
          code (:wgsl res)]
      (is (= :ok (:status res)))
      (is (str/includes? code "fn srgb_encode_hi("))
      (is (str/includes? code "fn srgb_encode("))
      (is (str/includes? code "fn srgb_decode_hi("))
      (is (str/includes? code "fn srgb_decode("))
      (is (str/includes? code "var image: texture_depth_2d;"))
      (is (str/includes? code "let z = (c - vec3<f32>(0.501565396785736083984375)) * vec3<f32>(2.006281375885009765625);\n"))
      (is (str/includes? code "(c <= vec3(0.0031308))"))
      (is (not (str/includes? code "unused_helper"))))))


;; =============================================================================
;; 3. Full Closed v1 Grammar Coverage (P1-5: Legal Stage/Builtin Separation)
;; =============================================================================

(deftest all-v1-types-and-decls-test
  (testing "all v1 scalar, shorthand/parameterized vec/mat, bool vec, array, storage texture, and legal vertex+compute entry points"
    (let [mod [:wgsl/module
               [:const :UI_PREMULTIPLY true]
               [:const :MAX_STEPS :u32 [:u32 64]]
               ;; Forward reference to Buf is valid after library splicing
               [:var {:group 0 :binding 0 :space :storage :access :read-write} :buf :Buf]
               [:struct :Buf
                [[:m2 :mat2x2f]
                 [:m3 [:mat3x3 :f32]]
                 [:m4 :mat4x4f]
                 [:v2u :vec2u]
                 [:v3i :vec3i]
                 [:v4f :vec4f]
                 [:fixed [:array :f32 4]]
                 [:tail [:array :vec2f]]]]
               [:var {:group 0 :binding 1 :space :storage :access :read} :raw_arr [:array :f32]]
               [:var {:group 0 :binding 2} :out_tex [:texture-storage-2d :rgba8unorm :write]]
               [:fn :noop [] :void]
               [:fn :empty_compute [] nil {:stage :compute :workgroup-size [1 1 1]}]
               [:fn :bool_helper [[:a [:vec :bool 3]] [:b [:vec4 :bool]]] [:vec2 :bool]
                [:var-decl :tmp [:vec2 :bool]]
                [:set! :tmp [:call [:vec :bool 2] [:. :a :x] [:. :b :w]]]
                [:return :tmp]]
               [:fn :vs_indices [[:vidx :u32 {:builtin :vertex_index}]
                                 [:iidx :u32 {:builtin :instance_index}]]
                [:vec4f {:builtin :position}] {:stage :vertex}
                [:return [:call :vec4 [:call :f32 :vidx] [:call :f32 :iidx] 0.0 1.0]]]
               [:fn :main [[:gid :vec3u {:builtin :global_invocation_id}]]
                :void {:stage :compute :workgroup-size [64 1 1]}
                [:let :arr [:array :f32 3] [:call [:array :f32 3] 1.0 2.0 3.0]]
                [:let :v [:vec3 :f32] [:call :vec3 1.0 2.0 3.0]]
                [:let :v2 [:vec2 :i32] [:call :vec2i [:i32 -1] [:i32 2]]]
                [:let :n :u32 [:call :arrayLength [:& [:. :buf :tail]]]]
                [:expr [:call :textureStore :out_tex [:call :vec2 [:i32 0] [:i32 0]] [:call :vec4 :v 1.0]]]
                [:if [:>= [:. :gid :x] :n]
                 [[:return]]]]]
          res (wgsl/emit mod)
          code (:wgsl res)]
      (is (= :ok (:status res)))
      (is (str/includes? code "const UI_PREMULTIPLY = true;\n"))
      (is (str/includes? code "const MAX_STEPS: u32 = 64u;\n"))
      (is (str/includes? code "m2: mat2x2<f32>,\n"))
      (is (str/includes? code "m3: mat3x3<f32>,\n"))
      (is (str/includes? code "m4: mat4x4<f32>,\n"))
      (is (str/includes? code "v2u: vec2<u32>,\n"))
      (is (str/includes? code "v3i: vec3<i32>,\n"))
      (is (str/includes? code "v4f: vec4<f32>,\n"))
      (is (str/includes? code "fixed: array<f32, 4>,\n"))
      (is (str/includes? code "tail: array<vec2<f32>>,\n"))
      (is (str/includes? code "@group(0) @binding(0) var<storage, read_write> buf: Buf;\n"))
      (is (str/includes? code "@group(0) @binding(1) var<storage, read> raw_arr: array<f32>;\n"))
      (is (str/includes? code "@group(0) @binding(2) var out_tex: texture_storage_2d<rgba8unorm, write>;\n"))
      (is (str/includes? code "fn noop() {\n}\n"))
      (is (str/includes? code "@compute @workgroup_size(1, 1, 1) fn empty_compute() {\n}\n"))
      (is (str/includes? code "fn bool_helper(a: vec3<bool>, b: vec4<bool>) -> vec2<bool> {\n"))
      (is (str/includes? code "    var tmp: vec2<bool>;\n"))
      (is (str/includes? code "    tmp = vec2<bool>(a.x, b.w);\n"))
      (is (str/includes? code "@vertex fn vs_indices(@builtin(vertex_index) vidx: u32, @builtin(instance_index) iidx: u32) -> @builtin(position) vec4<f32> {\n"))
      (is (str/includes? code "@compute @workgroup_size(64, 1, 1) fn main(@builtin(global_invocation_id) gid: vec3<u32>) {\n"))
      (is (str/includes? code "array<f32, 3>(1.0, 2.0, 3.0)"))
      (is (str/includes? code "vec3(1.0, 2.0, 3.0)"))
      (is (str/includes? code "vec2<i32>(-1i, 2i)"))
      (is (str/includes? code "arrayLength(&buf.tail)"))
      (is (= [{:name :empty_compute :stage :compute :workgroup-size [1 1 1]}
              {:name :vs_indices :stage :vertex}
              {:name :main :stage :compute :workgroup-size [64 1 1]}]
             (:entry-points res))))))


(deftest all-v1-statements-and-control-flow-test
  (testing "let, var, var-decl, assignments, inc/dec, if/else-if/else, for, while, switch, break, continue, discard, return"
    (let [mod [:wgsl/module
               [:fn :ctrl [[:mode :u32] [:x :f32]] :f32
                [:var :acc :f32 [:f32 0.0]]
                [:var-decl :step :f32]
                [:set! :step 1.0]
                [:+= :acc :step]
                [:-= :acc 0.5]
                [:*= :acc 2.0]
                [(keyword "/=") :acc 2.0]
                [:div= :acc 1.0]
                [:for [:var :i :u32 [:u32 0]] [:< :i [:u32 10]] [:++ :i]
                 [:if [:== :i [:u32 3]]
                  [[:continue]]
                  [:if [:== :i [:u32 8]]
                   [[:break]]
                   [[:+= :acc 1.0]]]]]
                [:var :k :i32 [:i32 5]]
                [:while [:> :k [:i32 0]]
                 [:-- :k]]
                [:switch :mode
                 [[:u32 0] [:return :acc]]
                 [[[:u32 1] [:u32 2]] [:return [:+ :acc :x]]]
                 [:default [:return 0.0]]]]
               [:fn :fs_disc [[:v :f32 {:location 0}]] [:vec4f {:location 0}] {:stage :fragment}
                [:if [:< :v 0.0]
                 [[:discard]]]
                [:return [:call :vec4 :v 0.0 0.0 1.0]]]]
          res (wgsl/emit mod)
          code (:wgsl res)]
      (is (= :ok (:status res)))
      (is (str/includes? code "var acc: f32 = 0.0f;\n"))
      (is (str/includes? code "var step: f32;\n"))
      (is (str/includes? code "acc += step;\n"))
      (is (str/includes? code "acc -= 0.5;\n"))
      (is (str/includes? code "acc *= 2.0;\n"))
      (is (str/includes? code "acc /= 2.0;\n"))
      (is (str/includes? code "for (var i: u32 = 0u; i < 10u; i++) {\n"))
      (is (str/includes? code "} else if (i == 8u) {\n"))
      (is (str/includes? code "continue;\n"))
      (is (str/includes? code "break;\n"))
      (is (str/includes? code "while (k > 0i) {\n"))
      (is (str/includes? code "k--;\n"))
      (is (str/includes? code "switch (mode) {\n"))
      (is (str/includes? code "case 0u: {\n"))
      (is (str/includes? code "case 1u, 2u: {\n"))
      (is (str/includes? code "default: {\n"))
      (is (str/includes? code "discard;\n")))))


;; =============================================================================
;; 4. Tree-Preserving Parenthesization & WGSL Template-List Protection (P1-2)
;; =============================================================================

(deftest tree-preserving-parenthesization-and-template-protection-test
  (testing "right-nested equal-precedence float trees preserve explicit parens; left-nested stay flat"
    (let [emit-f32 (fn [e]
                     (let [res (wgsl/emit [:wgsl/module [:fn :f [[:a :f32] [:b :f32] [:c :f32]] :f32
                                                         [:return e]]])]
                       (is (= :ok (:status res)) (pr-str res))
                       (second (re-find #"return (.*);" (:wgsl res)))))
          emit-u32 (fn [e]
                     (let [res (wgsl/emit [:wgsl/module [:fn :f [[:a :u32] [:b :u32] [:c :u32]] :u32
                                                         [:return e]]])]
                       (is (= :ok (:status res)) (pr-str res))
                       (second (re-find #"return (.*);" (:wgsl res)))))
          emit-bool (fn [e]
                      (let [res (wgsl/emit [:wgsl/module [:fn :f [[:a :bool] [:b :bool] [:c :bool]
                                                                  [:x :f32] [:y :f32] [:z :f32]] :bool
                                                          [:return e]]])]
                        (is (= :ok (:status res)) (pr-str res))
                        (second (re-find #"return (.*);" (:wgsl res)))))]
      ;; Right-nested float arithmetic preserves evaluation order
      (is (= "a + (b + c)" (emit-f32 [:+ :a [:+ :b :c]])))
      (is (= "a * (b * c)" (emit-f32 [:* :a [:* :b :c]])))
      (is (= "a + (b - c)" (emit-f32 [:+ :a [:- :b :c]])))
      (is (= "a - (b + c)" (emit-f32 [:- :a [:+ :b :c]])))
      (is (= "a - (b - c)" (emit-f32 [:- :a [:- :b :c]])))
      (is (= "a / (b * c)" (emit-f32 [:/ :a [:* :b :c]])))
      (is (= "a * (b / c)" (emit-f32 [:* :a [:/ :b :c]])))
      ;; Left-nested stays flat (Clenshaw pattern)
      (is (= "a + b + c" (emit-f32 [:+ [:+ :a :b] :c])))
      (is (= "a + b + c" (emit-f32 [:+ :a :b :c])))
      (is (= "a + b - c" (emit-f32 [:- [:+ :a :b] :c])))
      (is (= "a * b * c" (emit-f32 [:* [:* :a :b] :c])))
      (is (= "a * b * c" (emit-f32 [:* :a :b :c])))
      ;; Standard precedence
      (is (= "a + b * c" (emit-f32 [:+ :a [:* :b :c]])))
      (is (= "(a + b) * c" (emit-f32 [:* [:+ :a :b] :c])))
      ;; Unary & negative literal safety (never emits --)
      (is (= "-(-a)" (emit-f32 [:neg [:neg :a]])))
      (is (= "-(-1.0)" (emit-f32 [:neg -1.0])))
      (is (= "-(a + b)" (emit-f32 [:neg [:+ :a :b]])))
      (is (= "(a + b).x" (emit-f32 [:. [:+ :a :b] :x])))
      ;; Type-correct integer bitwise & shift precedence (WGSL strict non-mixing)
      (is (= "~a" (emit-u32 [:bit-not :a])))
      (is (= "(a & b) | c" (emit-u32 [:bit-or [:bit-and :a :b] :c])))
      (is (= "(a ^ b) & c" (emit-u32 [:bit-and [:bit-xor :a :b] :c])))
      (is (= "(a + b) << c" (emit-u32 [:shl [:+ :a :b] :c])))
      (is (= "a << (b + c)" (emit-u32 [:shl :a [:+ :b :c]])))
      (is (= "(a << b) >> c" (emit-u32 [:shr [:shl :a :b] :c])))
      (is (= "a % b" (emit-u32 [:% :a :b])))
      ;; Type-correct boolean / comparison precedence
      (is (= "!a" (emit-bool [:! :a])))
      (is (= "(a && b) || c" (emit-bool [:|| [:&& :a :b] :c])))
      (is (= "x < y || y > z" (emit-bool [:|| [:< :x :y] [:> :y :z]])))
      (is (= "(x < y) == c" (emit-bool [:== [:< :x :y] :c])))))

  (testing "P1-2: WGSL template-list discovery ambiguity parenthesizes comparisons & shifts in call arguments"
    (let [res1 (wgsl/emit [:wgsl/module
                           [:fn :cmp_args [[:a :f32] [:b :f32]] [:vec2 :bool]
                            [:return [:call :vec2 [:< :a :b] [:> :a :b]]]]])
          res2 (wgsl/emit [:wgsl/module
                           [:fn :shift_args [[:a :u32] [:b :u32]] :vec2u
                            [:return [:call :vec2 [:shl :a [:u32 1]] [:shr :b [:u32 1]]]]]])
          res3 (wgsl/emit [:wgsl/module
                           [:fn :nested_cmp_args [[:x :bool] [:y :bool] [:a :f32] [:b :f32]] [:vec2 :bool]
                            [:return [:call :vec2 [:&& :x [:< :a :b]] [:|| :y [:>= :a :b]]]]]])]
      (is (= :ok (:status res1)))
      (is (str/includes? (:wgsl res1) "return vec2((a < b), (a > b));\n"))
      (is (= :ok (:status res2)))
      (is (str/includes? (:wgsl res2) "return vec2((a << 1u), (b >> 1u));\n"))
      (is (= :ok (:status res3)))
      (is (str/includes? (:wgsl res3) "return vec2((x && a < b), (y || a >= b));\n")))))


;; =============================================================================
;; 5. Host-Independent Edge Numeric Formatting & Pure f32-round Parity
;; =============================================================================

(deftest edge-float-and-int-formatting-test
  (testing "AbstractFloat, [:f32 n], [:f32-lit s], [:i32 n], and [:u32 n] formatting"
    (let [emit-const (fn [expr]
                       (let [res (wgsl/emit [:wgsl/module [:const :C expr]])]
                         (is (= :ok (:status res)) (pr-str res))
                         (second (re-find #"const C = (.*);" (:wgsl res)))))]
      ;; AbstractFloat pinned thresholds (scientific strictly when 0 < |x| < 1e-4 or |x| >= 1e7)
      (is (= "1.0" (emit-const 1.0)))
      (is (= "1.0" (emit-const 1)))
      (is (= "0.0" (emit-const 0.0)))
      (is (= "-0.0" (emit-const -0.0)))
      (is (= "5e-324" (emit-const 5e-324)))
      (is (= "1e-6" (emit-const 1e-6)))
      (is (= "0.0001" (emit-const 1e-4)))
      (is (= "9e-5" (emit-const 9e-5)))
      (is (= "0.0031308" (emit-const 0.0031308)))
      (is (= "12.92" (emit-const 12.92)))
      (is (= "9999999.0" (emit-const 9999999.0)))
      (is (= "1e7" (emit-const 1e7)))
      (is (= "1.5e7" (emit-const 1.5e7)))
      (is (= "-1e-6" (emit-const -1e-6)))
      ;; Binary32 rounded [:f32 n] (pure IEEE-754 over dao.host.float)
      (is (= "2.0f" (emit-const [:f32 2.0])))
      (is (= "0.0f" (emit-const [:f32 0.0])))
      (is (= "-0.0f" (emit-const [:f32 -0.0])))
      (is (= "0.5f" (emit-const [:f32 0.5])))
      (is (= "0.10000000149011612f" (emit-const [:f32 0.1])))
      (is (= "1.401298464324817e-45f" (emit-const [:f32 1.401298464324817e-45])))
      (is (= "0.0f" (emit-const [:f32 7.006492321624085e-46])))
      (is (= "1.1754943508222875e-38f" (emit-const [:f32 1.1754942807573643e-38])))
      (is (= "3.4028234663852886e38f" (emit-const [:f32 3.4028234663852886e38])))
      ;; Bit-pinned [:f32-lit s] (including valid W3C WGSL decimal productions)
      (is (= "0.65849721431732177734375" (emit-const [:f32-lit "0.65849721431732177734375"])))
      (is (= "-0.094305522739887237548828125" (emit-const [:f32-lit "-0.094305522739887237548828125"])))
      (is (= "0f" (emit-const [:f32-lit "0f"])))
      (is (= "0.0f" (emit-const [:f32-lit "0.0f"])))
      (is (= "10f" (emit-const [:f32-lit "10f"])))
      (is (= "1e-6" (emit-const [:f32-lit "1e-6"])))
      ;; R2-P1: long-mantissa :f32-lit equal to 1.0 must be accepted without exponent saturation
      (let [long-one (str "1" (apply str (repeat 10040 "0")) "e-10040f")]
        (is (= long-one (emit-const [:f32-lit long-one]))))
      ;; Integer boundary literals
      (is (= "0i" (emit-const [:i32 0])))
      (is (= "2147483647i" (emit-const [:i32 2147483647])))
      (is (= "i32(-2147483648)" (emit-const [:i32 -2147483648])))
      (is (= "0u" (emit-const [:u32 0])))
      (is (= "4294967295u" (emit-const [:u32 4294967295]))))))


;; =============================================================================
;; 6. Context-Sensitive Hiccup Flattening, Determinism & Diamond Struct DAG (P2-6)
;; =============================================================================

(deftest hiccup-flattening-and-determinism-test
  (testing "flattens nested seqs/vectors and elides nil in decl lists and statement blocks"
    (let [mod [:wgsl/module
               nil
               (list [:const :A 1.0] nil [[:const :B 2.0]])
               (for [k (range 2)]
                 [:const (keyword (str "K" k)) (double k)])
               [:fn :f [[:x :f32]] :f32
                nil
                (list [:let :y [:+ :x :A]] nil)
                [[:let :z [:+ :y :B]]]
                (when false [:return 0.0])
                [:if [:> :z 0.0]
                 [nil (list [:return :z])]
                 nil]
                [:return :K1]]]
          res (wgsl/emit mod)]
      (is (= :ok (:status res)))
      (is (str/includes? (:wgsl res) "const A = 1.0;\nconst B = 2.0;\nconst K0 = 0.0;\nconst K1 = 1.0;\n"))
      (is (str/includes? (:wgsl res) "    let y = x + A;\n    let z = y + B;\n"))))

  (testing "randomized map construction order produces byte-identical WGSL and identical content-hash"
    (let [lib-entries [[:h_c [:fn :h_c [[:x :f32]] :f32 [:return [:+ :x 1.0]]]]
                       [:h_a [:fn :h_a [[:x :f32]] :f32 [:return [:+ :x 2.0]]]]
                       [:h_b [:fn :h_b [[:x :f32]] :f32 [:return [:+ [:call :h_c :x] [:call :h_a :x]]]]]
                       [:h_unused [:fn :h_unused [] :f32 [:return 0.0]]]]
          make-mod (fn [var-opts fn-opts]
                     [:wgsl/module
                      [:var var-opts :buf [:array :f32]]
                      [:fn :entry [[:gid :vec3u {:builtin :global_invocation_id}]] :void fn-opts
                       [:let :v [:call :h_b [:nth :buf [:. :gid :x]]]]
                       [:set! [:nth :buf [:. :gid :x]] :v]]])
          m1 (make-mod (into {} [[:group 0] [:binding 0] [:space :storage] [:access :read-write]])
                       (into {} [[:stage :compute] [:workgroup-size [64 1 1]]]))
          m2 (make-mod (into {} [[:access :read-write] [:space :storage] [:binding 0] [:group 0]])
                       (into {} [[:workgroup-size [64 1 1]] [:stage :compute]]))
          lib1 (into {} lib-entries)
          lib2 (into {} (reverse lib-entries))
          r1 (wgsl/emit m1 {:library lib1})
          r2 (wgsl/emit m2 {:library lib2})]
      (is (= :ok (:status r1)))
      (is (= :ok (:status r2)))
      (is (= (:wgsl r1) (:wgsl r2)))
      (is (= (:content-hash r1) (:content-hash r2)))
      (is (< (str/index-of (:wgsl r1) "fn h_a(")
             (str/index-of (:wgsl r1) "fn h_c(")
             (str/index-of (:wgsl r1) "fn h_b(")))
      (is (not (str/includes? (:wgsl r1) "h_unused")))))

  (testing "P2-6: 25-level diamond struct DAG validates in linear O(V+E) time (both valid and bool-rejected)"
    (let [make-dag (fn [leaf-type]
                     (into [:wgsl/module [:struct :S0 [[:x leaf-type]]]]
                           (conj
                             (mapv (fn [k]
                                     (let [prev (keyword (str "S" (dec k)))]
                                       [:struct (keyword (str "S" k))
                                        [[:a prev] [:b prev]]]))
                                   (range 1 26))
                             [:var {:group 0 :binding 0 :space :storage :access :read} :buf :S25])))
          ok-res (wgsl/emit (make-dag :f32))
          bad-res (wgsl/emit (make-dag :bool))]
      (is (= :ok (:status ok-res)))
      (is (str/includes? (:wgsl ok-res) "var<storage, read> buf: S25;"))
      (is (= :error (:status bad-res)))
      (is (contains? (diag-codes bad-res) :yang.wgsl/non-host-shareable-type)))))


;; =============================================================================
;; 7. Reachable Helper Pruning & Shadowing
;; =============================================================================

(deftest reachable-helper-pruning-test
  (testing "unreferenced helpers omitted, transitive deps emitted once, local shadowing respected"
    (let [lib {:shared_const [:const :shared_const 42.0]
               :leaf_b [:fn :leaf_b [[:x :f32]] :f32 [:return [:+ :x :shared_const]]]
               :leaf_a [:fn :leaf_a [[:x :f32]] :f32 [:return [:* :x 2.0]]]
               :mid [:fn :mid [[:x :f32]] :f32 [:return [:+ [:call :leaf_b :x] [:call :leaf_a :x]]]]
               :shadowed [:const :shadowed 999.0]
               :dead [:fn :dead [] :f32 [:return 0.0]]}
          mod [:wgsl/module
               [:fn :main_fn [[:x :f32]] :f32
                [:let :shadowed 1.0]
                [:return [:+ [:call :mid :x] [:+ [:call :leaf_a :x] :shadowed]]]]]
          res (wgsl/emit mod {:library lib})
          code (:wgsl res)]
      (is (= :ok (:status res)))
      (is (not (str/includes? code "fn dead(")))
      (is (not (str/includes? code "const shadowed")))
      (is (= 1 (count (re-seq #"fn leaf_a\(" code))))
      (is (= 1 (count (re-seq #"fn leaf_b\(" code))))
      (is (= 1 (count (re-seq #"fn mid\(" code))))
      (is (= 1 (count (re-seq #"const shared_const " code))))
      (is (< (str/index-of code "const shared_const")
             (str/index-of code "fn leaf_b(")
             (str/index-of code "fn mid(")))
      (is (< (str/index-of code "fn leaf_a(")
             (str/index-of code "fn mid(")))))

  (testing "module-defined helper takes precedence over same-named library helper"
    (let [lib {:helper [:fn :helper [] :f32 [:return 99.0]]}
          mod [:wgsl/module
               [:fn :helper [] :f32 [:return 1.0]]
               [:fn :caller [] :f32 [:return [:call :helper]]]]
          res (wgsl/emit mod {:library lib})]
      (is (= :ok (:status res)))
      (is (str/includes? (:wgsl res) "return 1.0;"))
      (is (not (str/includes? (:wgsl res) "99.0")))))

  (testing "R3-P2-1: module-defined and :library-supplied :fn shadowing predeclared builtin allowed in :expr"
    (let [res-mod (wgsl/emit [:wgsl/module
                              [:fn :run [] nil [:expr [:call :abs]]]
                              [:fn :abs [] nil]])
          res-lib (wgsl/emit [:wgsl/module
                              [:fn :run [] nil [:expr [:call :abs]]]]
                             {:library {:abs [:fn :abs [] nil]}})]
      (is (= :ok (:status res-mod)))
      (is (str/includes? (:wgsl res-mod) "    abs();\n"))
      (is (= :ok (:status res-lib)))
      (is (str/includes? (:wgsl res-lib) "fn abs() {\n}\n"))
      (is (str/includes? (:wgsl res-lib) "    abs();\n")))))


;; =============================================================================
;; 8. Negative Refusal Fixtures (All R1 + R2 Regressions, Never Throws)
;; =============================================================================

(deftest negative-refusals-test
  (let [assert-refused! (fn [label expected-code form & [opts]]
                          (let [res (if opts (wgsl/emit form opts) (wgsl/emit form))]
                            (is (= :error (:status res)) (str label " -> " (pr-str res)))
                            (is (nil? (:wgsl res)) label)
                            (is (nil? (:content-hash res)) label)
                            (is (= [] (:bindings res)) label)
                            (is (= [] (:entry-points res)) label)
                            (is (seq (:diagnostics res)) label)
                            (is (contains? (diag-codes res) expected-code)
                                (str label " expected " expected-code " got " (pr-str (:diagnostics res))))))]

    (testing "malformed module envelopes never throw"
      (doseq [bad [nil 42 "fn main() {}" {} [] [:other/module]]]
        (assert-refused! (str "bad module " (pr-str bad)) :yang.wgsl/unknown-form bad)))

    (testing "malformed identifiers and injection attempts"
      (doseq [bad-id [:_ :__reserved :foo-bar :123abc :ns/name (keyword "a;b") (keyword "a\nb") "str" 42]]
        (assert-refused! (str "bad ident " (pr-str bad-id))
                         :yang.wgsl/invalid-identifier
                         [:wgsl/module [:const bad-id 1.0]])))

    (testing "WGSL keywords and reserved words refused"
      (doseq [kw [:fn :struct :return :let :var :target :mod :class :yield :discard :switch :override]]
        (assert-refused! (str "reserved " kw)
                         :yang.wgsl/invalid-identifier
                         [:wgsl/module [:const kw 1.0]])))

    (testing "raw escape strings and deferred v2+ constructs/synchronization primitives refused (P1-4)"
      (assert-refused! "wgsl/raw decl" :yang.wgsl/unknown-form
                       [:wgsl/module [:wgsl/raw "fn hacked() {}"]])
      (assert-refused! "wgsl/raw stmt" :yang.wgsl/unknown-form
                       [:wgsl/module [:fn :f [] :void [:wgsl/raw "discard;"]]])
      (assert-refused! "wgsl/raw expr" :yang.wgsl/unknown-form
                       [:wgsl/module [:fn :f [] :f32 [:return [:wgsl/raw "1.0"]]]])
      (assert-refused! "atomic type" :yang.wgsl/unknown-form
                       [:wgsl/module [:struct :S [[:c [:atomic :u32]]]]])
      (assert-refused! "workgroup memory" :yang.wgsl/unknown-form
                       [:wgsl/module [:var {:group 0 :binding 0 :space :workgroup} :w :f32]])
      (assert-refused! "workgroupBarrier" :yang.wgsl/unknown-form
                       [:wgsl/module [:fn :f [] :void [:expr [:call :workgroupBarrier]]]])
      (assert-refused! "storageBarrier" :yang.wgsl/unknown-form
                       [:wgsl/module [:fn :f [] :void [:expr [:call :storageBarrier]]]])
      (assert-refused! "textureBarrier" :yang.wgsl/unknown-form
                       [:wgsl/module [:fn :f [] :void [:expr [:call :textureBarrier]]]])
      (assert-refused! "workgroupUniformLoad" :yang.wgsl/unknown-form
                       [:wgsl/module [:fn :f [] nil [:let :x [:call :workgroupUniformLoad [:& :a]]]]])
      (assert-refused! "atomicAdd" :yang.wgsl/unknown-form
                       [:wgsl/module [:fn :f [[:p :u32]] :void [:expr [:call :atomicAdd :p [:u32 1]]]]])
      (assert-refused! "bitcast call" :yang.wgsl/unknown-form
                       [:wgsl/module [:fn :f [[:x :u32]] :f32 [:return [:call :bitcast :x]]]])
      (assert-refused! "bitcast form" :yang.wgsl/unknown-form
                       [:wgsl/module [:fn :f [[:x :u32]] :f32 [:return [:bitcast :f32 :x]]]]))

    (testing "P2-8: deferred v2+ attributes & builtins return :yang.wgsl/unknown-form; ordinary bad attrs return :yang.wgsl/invalid-attribute"
      (assert-refused! "@align" :yang.wgsl/unknown-form
                       [:wgsl/module [:struct :S [[:x :f32 {:align 16}]]]])
      (assert-refused! "@size" :yang.wgsl/unknown-form
                       [:wgsl/module [:struct :S [[:x :f32 {:size 16}]]]])
      (assert-refused! "@interpolate" :yang.wgsl/unknown-form
                       [:wgsl/module [:struct :S [[:x :f32 {:location 0 :interpolate :flat}]]]])
      (assert-refused! "@invariant" :yang.wgsl/unknown-form
                       [:wgsl/module [:struct :S [[:p :vec4f {:builtin :position :invariant true}]]]])
      (assert-refused! "@builtin(frag_depth)" :yang.wgsl/unknown-form
                       [:wgsl/module [:fn :fs [] [:f32 {:builtin :frag_depth}] {:stage :fragment} [:return 0.0]]])
      (assert-refused! "ordinary unknown attr key" :yang.wgsl/invalid-attribute
                       [:wgsl/module [:struct :S [[:x :f32 {:bogus 1}]]]])
      (assert-refused! "ordinary unknown builtin" :yang.wgsl/invalid-attribute
                       [:wgsl/module [:fn :vs [[:x :u32 {:builtin :bogus}]] :void {:stage :vertex}]])
      (assert-refused! "workgroup-size on vertex" :yang.wgsl/invalid-attribute
                       [:wgsl/module [:fn :vs [] :void {:stage :vertex :workgroup-size [1 1 1]}]])
      (assert-refused! "compute missing workgroup-size" :yang.wgsl/invalid-attribute
                       [:wgsl/module [:fn :cs [] :void {:stage :compute}]])
      (assert-refused! "param attr on non-entry fn" :yang.wgsl/invalid-attribute
                       [:wgsl/module [:fn :helper [[:x :f32 {:location 0}]] :f32 [:return :x]]])
      (assert-refused! "return attr on non-entry fn" :yang.wgsl/invalid-attribute
                       [:wgsl/module [:fn :helper [] [:vec4f {:location 0}] [:return [:call :vec4 0.0]]]]))

    (testing "P1-5: stage/builtin compatibility checks"
      (assert-refused! "vertex_index on compute" :yang.wgsl/invalid-attribute
                       [:wgsl/module
                        [:fn :cs [[:v :u32 {:builtin :vertex_index}]] :void {:stage :compute :workgroup-size [1 1 1]}]])
      (assert-refused! "instance_index on fragment" :yang.wgsl/invalid-attribute
                       [:wgsl/module
                        [:fn :fs [[:i :u32 {:builtin :instance_index}]] [:vec4f {:location 0}] {:stage :fragment}
                         [:return [:call :vec4 0.0]]]])
      (assert-refused! "global_invocation_id on vertex" :yang.wgsl/invalid-attribute
                       [:wgsl/module
                        [:fn :vs [[:gid :vec3u {:builtin :global_invocation_id}]] [:vec4f {:builtin :position}] {:stage :vertex}
                         [:return [:call :vec4 0.0]]]])
      (assert-refused! "position on vertex input" :yang.wgsl/invalid-attribute
                       [:wgsl/module
                        [:fn :vs [[:p :vec4f {:builtin :position}]] [:vec4f {:builtin :position}] {:stage :vertex}
                         [:return :p]]])
      ;; R2-P2-1: empty return-attribute map on struct still validates stage builtins; non-empty outer attr rejected
      (assert-refused! "R2-P2-1: empty attr map on fragment output struct with position" :yang.wgsl/invalid-attribute
                       [:wgsl/module
                        [:struct :S [[:p :vec4f {:builtin :position}]]]
                        [:fn :f [] [:S {}] {:stage :fragment}
                         [:return [:call :S]]]])
      (assert-refused! "R2-P2-1: outer attr on struct return descriptor" :yang.wgsl/invalid-attribute
                       [:wgsl/module
                        [:struct :S [[:c :vec4f {:location 0}]]]
                        [:fn :f [] [:S {:location 1}] {:stage :fragment}
                         [:return [:call :S [:call :vec4 0.0]]]]])
      ;; R2-P2-2: duplicate builtins & compute @location interfaces
      (assert-refused! "R2-P2-2: duplicate compute global_invocation_id builtin" :yang.wgsl/duplicate-builtin
                       [:wgsl/module
                        [:fn :f [[:a :vec3u {:builtin :global_invocation_id}]
                                 [:b :vec3u {:builtin :global_invocation_id}]]
                         nil {:stage :compute :workgroup-size [1 1 1]}]])
      (assert-refused! "R2-P2-2: duplicate builtin across struct params" :yang.wgsl/duplicate-builtin
                       [:wgsl/module
                        [:struct :G [[:g :vec3u {:builtin :global_invocation_id}]]]
                        [:fn :f [[:a :G] [:b :G]]
                         nil {:stage :compute :workgroup-size [1 1 1]}]])
      (assert-refused! "R2-P2-2: @location input on compute entry point" :yang.wgsl/invalid-attribute
                       [:wgsl/module
                        [:fn :f [[:a :f32 {:location 0}]]
                         nil {:stage :compute :workgroup-size [1 1 1]}]])
      (assert-refused! "R2-P2-2: struct @location input on compute entry point" :yang.wgsl/invalid-attribute
                       [:wgsl/module
                        [:struct :In [[:a :f32 {:location 0}]]]
                        [:fn :f [[:in :In]]
                         nil {:stage :compute :workgroup-size [1 1 1]}]]))

    (testing "P2-4: flattened nil/nested body maps are never promoted into :fn options"
      (assert-refused! "nil before body map" :yang.wgsl/unknown-form
                       [:wgsl/module
                        [:fn :f [] nil nil {:stage :compute :workgroup-size [1 1 1]}]])
      (assert-refused! "nested empty map in body" :yang.wgsl/unknown-form
                       [:wgsl/module
                        [:fn :f [] nil [{}]]]))

    (testing "P2-5: unknown named types and deferred half-precision types refused"
      (assert-refused! "unknown type in var-decl" :yang.wgsl/unknown-type
                       [:wgsl/module [:fn :f [] nil [:var-decl :x :Missing]]])
      (assert-refused! "unknown type in var" :yang.wgsl/unknown-type
                       [:wgsl/module [:var {:group 0 :binding 0 :space :uniform} :u :Missing]])
      (assert-refused! "unknown type in fn param" :yang.wgsl/unknown-type
                       [:wgsl/module [:fn :f [[:x :Missing]] :void]])
      (assert-refused! "unknown type in array constructor" :yang.wgsl/unknown-type
                       [:wgsl/module [:fn :f [] :void [:let :a [:call [:array :Missing 2]]]]])
      (assert-refused! "deferred f16 / vec2h type & constructor" :yang.wgsl/unknown-form
                       [:wgsl/module [:const :x :vec2h [:call :vec2h]]]))

    (testing "P2-2 & R2-P2-3: [:expr ...] requires statement-capable [:call ...] (rejects non-calls, constructors, structs, and @must_use builtins)"
      (assert-refused! "non-call :expr stmt" :yang.wgsl/invalid-statement
                       [:wgsl/module [:fn :f [] nil [:expr 1.0]]])
      (assert-refused! "non-call :expr in :for init" :yang.wgsl/invalid-statement
                       [:wgsl/module [:fn :f [] nil [:for [:expr 1.0] nil nil]]])
      (assert-refused! "non-call :expr in :for step" :yang.wgsl/invalid-statement
                       [:wgsl/module [:fn :f [] nil [:for nil nil [:expr :x]]]])
      (assert-refused! "R2-P2-3: component-less vec2 constructor in :expr" :yang.wgsl/invalid-statement
                       [:wgsl/module [:fn :f [] nil [:expr [:call :vec2 1.0 2.0]]]])
      (assert-refused! "R2-P2-3: parameterized vec2<f32> constructor in :expr" :yang.wgsl/invalid-statement
                       [:wgsl/module [:fn :f [] nil [:expr [:call [:vec2 :f32] 1.0 2.0]]]])
      (assert-refused! "R2-P2-3: @must_use builtin abs in :expr" :yang.wgsl/invalid-statement
                       [:wgsl/module [:fn :f [] nil [:expr [:call :abs 1.0]]]])
      (assert-refused! "R2-P2-3: struct constructor in :expr" :yang.wgsl/invalid-statement
                       [:wgsl/module
                        [:struct :S [[:x :f32]]]
                        [:fn :f [] nil [:expr [:call :S 1.0]]]])
      (assert-refused! "R2-P2-3: @must_use builtin in :for step" :yang.wgsl/invalid-statement
                       [:wgsl/module [:fn :f [] nil [:for nil nil [:expr [:call :abs 1.0]]]]])
      (assert-refused! "R3-P2-2: inferred mat2x2 constructor in :expr" :yang.wgsl/invalid-statement
                       [:wgsl/module [:fn :f [] nil [:expr [:call :mat2x2 1.0 2.0 3.0 4.0]]]])
      (assert-refused! "R3-P2-2: inferred mat3x4 constructor in :expr" :yang.wgsl/invalid-statement
                       [:wgsl/module [:fn :f [] nil [:expr [:call :mat3x4]]]])
      (assert-refused! "R3-P2-2: inferred array constructor in :expr" :yang.wgsl/invalid-statement
                       [:wgsl/module [:fn :f [] nil [:expr [:call :array 1.0 2.0]]]])
      (assert-refused! "R3-P2-2: inferred mat2x2 constructor in :for init" :yang.wgsl/invalid-statement
                       [:wgsl/module [:fn :f [] nil [:for [:expr [:call :mat2x2 1.0 2.0 3.0 4.0]] nil nil]]])
      (assert-refused! "R3-P2-2: inferred array constructor in :for step" :yang.wgsl/invalid-statement
                       [:wgsl/module [:fn :f [] nil [:for nil nil [:expr [:call :array 1.0 2.0]]]]]))

    (testing "P2-3: [:switch] requires exactly one :default and rejects duplicate cases"
      (assert-refused! "switch missing default" :yang.wgsl/invalid-statement
                       [:wgsl/module [:fn :f [[:x :i32]] nil [:switch :x [[:i32 1] [:return]]]]])
      (assert-refused! "switch duplicate default in same selector vec" :yang.wgsl/invalid-statement
                       [:wgsl/module [:fn :f [[:x :i32]] nil [:switch :x [[:default :default] [:return]]]]])
      (assert-refused! "switch two default clauses" :yang.wgsl/invalid-statement
                       [:wgsl/module [:fn :f [[:x :i32]] nil
                                      [:switch :x [:default [:return]] [:default [:return]]]]])
      (assert-refused! "switch duplicate literal case across clauses" :yang.wgsl/duplicate-case
                       [:wgsl/module [:fn :f [[:x :i32]] nil
                                      [:switch :x
                                       [[:i32 1] [:return]]
                                       [[:i32 1] [:return]]
                                       [:default [:return]]]]])
      (assert-refused! "switch duplicate literal case within same clause" :yang.wgsl/duplicate-case
                       [:wgsl/module [:fn :f [[:x :u32]] nil
                                      [:switch :x
                                       [[[:u32 2] [:u32 2]] [:return]]
                                       [:default [:return]]]]]))

    (testing "expression-position nested seqs and nil rejected structurally"
      (assert-refused! "nil operand" :yang.wgsl/unknown-form
                       [:wgsl/module [:const :C [:+ 1.0 nil]]])
      (assert-refused! "seq in + operands" :yang.wgsl/unknown-form
                       [:wgsl/module [:const :C [:+ 1.0 (list 2.0 3.0)]]])
      (assert-refused! "vector in call args" :yang.wgsl/unknown-form
                       [:wgsl/module [:fn :f [] :vec2f [:return [:call :vec2 [1.0 2.0]]]]])
      (assert-refused! "nil in call args" :yang.wgsl/unknown-form
                       [:wgsl/module [:fn :f [] :vec2f [:return [:call :vec2 1.0 nil]]]])
      (assert-refused! "seq in return" :yang.wgsl/unknown-form
                       [:wgsl/module [:fn :f [] :f32 [:return (list 1.0)]]]))

    (testing "strict arity checks"
      (assert-refused! "ternary dot" :yang.wgsl/invalid-arity
                       [:wgsl/module [:fn :f [[:v :vec4f]] :f32 [:return [:. :v :x :y]]]])
      (assert-refused! "unary -" :yang.wgsl/invalid-arity
                       [:wgsl/module [:const :C [:- 1.0]]])
      (assert-refused! "ternary -" :yang.wgsl/invalid-arity
                       [:wgsl/module [:const :C [:- 1.0 2.0 3.0]]])
      (assert-refused! "empty struct" :yang.wgsl/invalid-arity
                       [:wgsl/module [:struct :Empty []]])
      (assert-refused! "empty body non-void fn" :yang.wgsl/invalid-arity
                       [:wgsl/module [:fn :f [] :f32]]))

    (testing "boolean and boolean vectors refused in host-shareable uniform/storage interfaces"
      (assert-refused! "bool in uniform struct" :yang.wgsl/non-host-shareable-type
                       [:wgsl/module
                        [:struct :Bad [[:flag :bool]]]
                        [:var {:group 0 :binding 0 :space :uniform} :u :Bad]])
      (assert-refused! "vec3<bool> in storage struct" :yang.wgsl/non-host-shareable-type
                       [:wgsl/module
                        [:struct :Bad [[:mask [:vec :bool 3]]]]
                        [:var {:group 0 :binding 0 :space :storage :access :read} :s :Bad]])
      (assert-refused! "transitive nested vec2<bool> in storage" :yang.wgsl/non-host-shareable-type
                       [:wgsl/module
                        [:struct :Inner [[:m [:vec2 :bool]]]]
                        [:struct :Outer [[:xs [:array :Inner 2]]]]
                        [:var {:group 0 :binding 0 :space :storage :access :read} :s :Outer]])
      (assert-refused! "direct array<vec4<bool>> in storage" :yang.wgsl/non-host-shareable-type
                       [:wgsl/module
                        [:var {:group 0 :binding 0 :space :storage :access :read} :s [:array [:vec :bool 4]]]]))

    (testing "duplicates: top-level names, [group binding], and @location"
      (assert-refused! "duplicate top-level name" :yang.wgsl/duplicate-name
                       [:wgsl/module [:const :X 1.0] [:const :X 2.0]])
      (assert-refused! "duplicate struct field" :yang.wgsl/duplicate-name
                       [:wgsl/module [:struct :S [[:a :f32] [:a :f32]]]])
      (assert-refused! "duplicate [group binding]" :yang.wgsl/duplicate-binding
                       [:wgsl/module
                        [:var {:group 0 :binding 1 :space :uniform} :a :f32]
                        [:var {:group 0 :binding 1 :space :uniform} :b :f32]])
      (assert-refused! "duplicate @location in struct" :yang.wgsl/duplicate-location
                       [:wgsl/module
                        [:struct :V [[:a :vec2f {:location 0}] [:b :vec2f {:location 0}]]]])
      (assert-refused! "duplicate @location across entry-point params + struct" :yang.wgsl/duplicate-location
                       [:wgsl/module
                        [:struct :V [[:a :vec2f {:location 0}]]]
                        [:fn :vs [[:v :V] [:extra :vec2f {:location 0}]] [:vec4f {:builtin :position}] {:stage :vertex}
                         [:return [:call :vec4 0.0]]]]))

    (testing "invalid runtime-sized array placement (including P1-3 :const initializer construction)"
      (assert-refused! "non-final struct member" :yang.wgsl/invalid-runtime-array
                       [:wgsl/module
                        [:struct :Bad [[:data [:array :f32]] [:tail :u32]]]
                        [:var {:group 0 :binding 0 :space :storage :access :read} :b :Bad]])
      (assert-refused! "uniform var direct" :yang.wgsl/invalid-runtime-array
                       [:wgsl/module
                        [:var {:group 0 :binding 0 :space :uniform} :u [:array :f32]]])
      (assert-refused! "uniform var via struct" :yang.wgsl/invalid-runtime-array
                       [:wgsl/module
                        [:struct :Buf [[:data [:array :f32]]]]
                        [:var {:group 0 :binding 0 :space :uniform} :u :Buf]])
      (assert-refused! "unbound runtime-array struct" :yang.wgsl/invalid-runtime-array
                       [:wgsl/module
                        [:struct :Buf [[:data [:array :f32]]]]])
      (assert-refused! "runtime-array struct nested in another struct" :yang.wgsl/invalid-runtime-array
                       [:wgsl/module
                        [:struct :Inner [[:data [:array :f32]]]]
                        [:struct :Outer [[:in :Inner]]]
                        [:var {:group 0 :binding 0 :space :storage :access :read} :b :Inner]])
      (assert-refused! "runtime-array in local var-decl" :yang.wgsl/invalid-runtime-array
                       [:wgsl/module [:fn :f [] :void [:var-decl :x [:array :f32]]]])
      (assert-refused! "runtime-array in constructor" :yang.wgsl/invalid-runtime-array
                       [:wgsl/module [:fn :f [] :void [:let :x [:call [:array :f32] 1.0]]]])
      (assert-refused! "P1-3: runtime-array struct constructed in inferred :const" :yang.wgsl/invalid-runtime-array
                       [:wgsl/module
                        [:struct :S [[:xs [:array :u32]]]]
                        [:var {:group 0 :binding 0 :space :storage} :buf :S]
                        [:const :C [:call :S]]])
      (assert-refused! "P1-3: nested runtime-array struct constructor in typed :const" :yang.wgsl/invalid-runtime-array
                       [:wgsl/module
                        [:struct :S [[:xs [:array :u32]]]]
                        [:var {:group 0 :binding 0 :space :storage} :buf :S]
                        [:const :C :u32 [:call :helper [:call :S]]]]))

    (testing "library helper cycles and cyclic structs"
      (assert-refused! "direct self-cycle in library" :yang.wgsl/cyclic-library
                       [:wgsl/module [:fn :entry [] :f32 [:return [:call :rec 1.0]]]]
                       {:library {:rec [:fn :rec [[:x :f32]] :f32 [:return [:call :rec :x]]]}})
      (assert-refused! "mutual cycle in library" :yang.wgsl/cyclic-library
                       [:wgsl/module [:fn :entry [] :f32 [:return [:call :a 1.0]]]]
                       {:library {:a [:fn :a [[:x :f32]] :f32 [:return [:call :b :x]]]
                                  :b [:fn :b [[:x :f32]] :f32 [:return [:call :a :x]]]}})
      (assert-refused! "cyclic struct" :yang.wgsl/cyclic-struct
                       [:wgsl/module
                        [:struct :A [[:b :B]]]
                        [:struct :B [[:a :A]]]]))

    (testing "non-finite, out-of-range, and malformed literals (including P2-1 :f32-lit leading zeros)"
      (assert-refused! "NaN" :yang.wgsl/invalid-literal [:wgsl/module [:const :C ##NaN]])
      (assert-refused! "+Inf" :yang.wgsl/invalid-literal [:wgsl/module [:const :C ##Inf]])
      (assert-refused! "-Inf" :yang.wgsl/invalid-literal [:wgsl/module [:const :C ##-Inf]])
      (assert-refused! "i32 below min" :yang.wgsl/invalid-literal [:wgsl/module [:const :C [:i32 -2147483649]]])
      (assert-refused! "i32 above max" :yang.wgsl/invalid-literal [:wgsl/module [:const :C [:i32 2147483648]]])
      (assert-refused! "i32 float" :yang.wgsl/invalid-literal [:wgsl/module [:const :C [:i32 1.5]]])
      (assert-refused! "u32 negative" :yang.wgsl/invalid-literal [:wgsl/module [:const :C [:u32 -1]]])
      (assert-refused! "u32 above max" :yang.wgsl/invalid-literal [:wgsl/module [:const :C [:u32 4294967296]]])
      (assert-refused! "f32 overflow" :yang.wgsl/invalid-literal [:wgsl/module [:const :C [:f32 1e39]]])
      (assert-refused! "f32 midpoint overflow" :yang.wgsl/invalid-literal [:wgsl/module [:const :C [:f32 3.4028235677973366e38]]])
      (assert-refused! "f32 NaN" :yang.wgsl/invalid-literal [:wgsl/module [:const :C [:f32 ##NaN]]])
      (assert-refused! "f32-lit integer" :yang.wgsl/invalid-literal [:wgsl/module [:const :C [:f32-lit "1"]]])
      (assert-refused! "P2-1: f32-lit 01f" :yang.wgsl/invalid-literal [:wgsl/module [:const :C [:f32-lit "01f"]]])
      (assert-refused! "P2-1: f32-lit 00f" :yang.wgsl/invalid-literal [:wgsl/module [:const :C [:f32-lit "00f"]]])
      (assert-refused! "P2-1: f32-lit -01f" :yang.wgsl/invalid-literal [:wgsl/module [:const :C [:f32-lit "-01f"]]])
      (assert-refused! "P2-1: f32-lit half suffix" :yang.wgsl/invalid-literal [:wgsl/module [:const :C [:f32-lit "1.0h"]]])
      (assert-refused! "f32-lit injection" :yang.wgsl/invalid-literal [:wgsl/module [:const :C [:f32-lit "1.0; drop"]]])
      (assert-refused! "f32-lit newline" :yang.wgsl/invalid-literal [:wgsl/module [:const :C [:f32-lit "1.0\n"]]])
      (assert-refused! "f32-lit huge exp" :yang.wgsl/invalid-literal [:wgsl/module [:const :C [:f32-lit "1e999"]]])
      (assert-refused! "f32-lit f32 overflow" :yang.wgsl/invalid-literal [:wgsl/module [:const :C [:f32-lit "1e50f"]]])
      ;; R2-P1: long-mantissa :f32-lit overflowing f32/f64 (= 1e399) must be refused
      (assert-refused! "R2-P1: long-mantissa f32-lit overflow 1e399" :yang.wgsl/invalid-literal
                       [:wgsl/module [:const :C [:f32-lit (str "0." (apply str (repeat 10000 "0")) "1e10400f")]]]))

    (testing "malformed emit options & P3-1 malformed library decl name refused cleanly without internal-error"
      (assert-refused! "non-map opts" :yang.wgsl/invalid-options [:wgsl/module] :bad)
      (assert-refused! "unknown opt key" :yang.wgsl/invalid-options [:wgsl/module] {:bogus true})
      (assert-refused! "non-map library" :yang.wgsl/invalid-options [:wgsl/module] {:library []})
      (assert-refused! "mismatched library decl name" :yang.wgsl/invalid-options
                       [:wgsl/module [:fn :entry [] :f32 [:return [:call :a]]]]
                       {:library {:a [:fn :b [] :f32 [:return 1.0]]}})
      (assert-refused! "P3-1: non-keyword library decl name" :yang.wgsl/invalid-identifier
                       [:wgsl/module [:const :C :x]]
                       {:library {:x [:const 42 1.0]}}))))


;; =============================================================================
;; 9. Strict Exact Namespace Allowlist & Portability Audit (#?(:clj ...)) (P2-7)
;; =============================================================================

#?(:cljd nil
   :clj
   (deftest namespace-allowlist-and-portability-test
     (testing "src/cljc/yang/wgsl.cljc imports ONLY clojure.string and Layer 0 dao.host.{bytes,float,hash,text} identically across all 4 runtimes (zero host imports)"
       (let [src (slurp "src/cljc/yang/wgsl.cljc")
             exact-allowed #{"clojure.string" "dao.host.bytes" "dao.host.float" "dao.host.hash" "dao.host.text"}
             read-for (fn [feature]
                        (binding [*read-eval* false]
                          (read-string {:read-cond :allow :features #{feature}}
                                       (str "[" src "]"))))
             extract-reqs (fn [ns-form]
                            (let [req-clause (first (filter #(and (seq? %) (= :require (first %))) ns-form))]
                              (set (keep #(when (vector? %) (str (first %))) (rest req-clause)))))
             extract-imports (fn [ns-form]
                               (let [imp-clause (first (filter #(and (seq? %) (= :import (first %))) ns-form))]
                                 (set (keep #(when (vector? %) (str (first %))) (rest imp-clause)))))]
         ;; Exact identical allowlist and zero :import on ALL 4 features
         (doseq [feat [:clj :cljs :cljd :jolt]]
           (let [ns-form (first (read-for feat))]
             (is (= exact-allowed (extract-reqs ns-form)) (str "feature " feat))
             (is (= #{} (extract-imports ns-form)) (str "no :import on " feat))))
         ;; Check loaded runtime ns aliases
         (let [aliases (set (map (comp str ns-name val) (ns-aliases (the-ns 'yang.wgsl))))]
           (is (= exact-allowed aliases))
           (is (not-any? #(or (str/starts-with? % "yang.postgraphics")
                              (str/starts-with? % "dao.postgraphics")
                              (str/starts-with? % "dao.gui")
                              (str/starts-with? % "dao.nao"))
                         aliases)))
         ;; Portability hygiene: zero array-map, zero Java inline regex flags, zero clojure.core/name
         (let [clj-forms (read-for :clj)
               all-syms (into #{}
                              (comp (filter symbol?) (map str))
                              (tree-seq coll? seq clj-forms))]
           (is (not (contains? all-syms "array-map")))
           (is (not (contains? all-syms "clojure.core/array-map")))
           (is (not (contains? all-syms "clojure.core/name")))
           (is (not (re-find #"#\"[^\"]*\(\?[ismuxd-]+" src))))))))
