(ns yang.postgraphics.wgpu.draw2d-wgsl-test
  (:require
    [clojure.string :as str]
    [clojure.test :refer [deftest is testing]]
    [yang.postgraphics.wgpu.shaders.draw2d :as draw2d]
    [yang.postgraphics.wgpu.shaders.source :as source]
    [yang.wgsl :as wgsl]))


(defn- count-occurrences
  "Portable exact substring occurrence counter (no regex host variance)."
  [s sub]
  (let [step (count sub)]
    (loop [from 0
           acc 0]
      (if-let [idx (str/index-of s sub from)]
        (recur (+ idx step) (inc acc))
        acc))))


(defn- throws?
  [f]
  (try
    (f)
    false
    (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) _
      true)))


(def ^:private pinned-draw2d-hashes
  "Deterministic cross-runtime SHA-256 digests for all 6 {:target :premultiply?}
   combinations of `draw2d` emitted via `yang.wgsl/emit`."
  {[:linear true]
   "4b7db669910f999f10ac93c00272c536d9c7eb037112c587a0b6fe6082fa7b72"
   [:linear false]
   "9e56fca9eaed74d55db99cfed6bf008be0aaf6819943289cc6dda1c6e486e7a8"
   [:srgb-target true]
   "eb3e4ef218dd8366c7262fe28bf2434584d4131d5df5126fbfa9fcaf3ccd1f6b"
   [:srgb-target false]
   "c2913b511d7a1d104f386b631ba971998ae88df262364e4f038ea7f0798d4963"
   [:srgb-unorm true]
   "4b3cfa00c7578e22841ce0402a7f3abec606c07b97e16c4439c80e7d9d5fee4d"
   [:srgb-unorm false]
   "4c0b1ae7526cee38f3ef1f6f933ed980944426261978973a9095938396e7ca77"})


(def ^:private expected-bindings
  [{:group 0 :binding 0 :name :p :space :uniform :type :Parameters}
   {:group 1 :binding 0 :name :atlas :type [:texture-2d :f32]}
   {:group 1 :binding 1 :name :atlas_sampler :type :sampler}
   {:group 2 :binding 0 :name :paints :space :storage :access :read :type :Paints}
   {:group 3 :binding 0 :name :instances :space :storage :access :read :type :Instances}])


(def ^:private expected-entry-points
  [{:name :vs_main :stage :vertex}
   {:name :fs_rrect :stage :fragment}
   {:name :fs_gradient :stage :fragment}
   {:name :fs_paint :stage :fragment}
   {:name :fs_glyph :stage :fragment}
   {:name :fs_msdf :stage :fragment}
   {:name :fs_shadow :stage :fragment}
   {:name :fs_stencil :stage :fragment}
   {:name :fs_fill :stage :fragment}
   {:name :fs_image :stage :fragment}
   {:name :vs_instanced :stage :vertex}
   {:name :fs_blur :stage :fragment}])


(defn- align-up
  [offset align]
  (let [r (rem offset align)]
    (if (zero? r) offset (+ offset (- align r)))))


(defn- wgsl-type-layout
  "Compute W3C WGSL host-shareable {:align N :size N} (with :size nil for
   runtime-sized arrays) for the types used in draw2d buffer structs."
  [t structs]
  (cond
    (keyword? t)
    (case t
      (:f32 :i32 :u32) {:align 4 :size 4}
      (:vec2f :vec2i :vec2u) {:align 8 :size 8}
      (:vec3f :vec3i :vec3u) {:align 16 :size 12}
      (:vec4f :vec4i :vec4u) {:align 16 :size 16}
      :mat4x4f {:align 16 :size 64}
      (if-let [fields (get structs t)]
        (let [{:keys [offset max-align]}
              (reduce (fn [{:keys [offset max-align]} [_ ftype]]
                        (let [{:keys [align size]} (wgsl-type-layout ftype structs)
                              start (align-up offset align)]
                          {:offset (when (and start size) (+ start size))
                           :max-align (max max-align align)}))
                      {:offset 0 :max-align 1}
                      fields)]
          {:align max-align
           :size (when offset (align-up offset max-align))})
        (throw (ex-info "Unknown WGSL struct type in layout check" {:type t}))))

    (and (vector? t) (= :array (first t)))
    (let [{:keys [align size]} (wgsl-type-layout (second t) structs)
          stride (when size (align-up size align))]
      (if (= 3 (count t))
        {:align align :size (when stride (* stride (nth t 2)))}
        {:align align :size nil :stride stride}))

    :else
    (throw (ex-info "Unsupported WGSL type in layout check" {:type t}))))


(defn- struct-offsets
  "Return {:fields [[fname offset size] ...] :align N :size N-or-nil} for a
   declared struct in `structs`."
  [sname structs]
  (let [fields (get structs sname)
        {:keys [offset max-align out]}
        (reduce (fn [{:keys [offset max-align out]} [fname ftype]]
                  (let [{:keys [align size]} (wgsl-type-layout ftype structs)
                        start (align-up offset align)]
                    {:offset (when size (+ start size))
                     :max-align (max max-align align)
                     :out (conj out [fname start size])}))
                {:offset 0 :max-align 1 :out []}
                fields)]
    {:fields out
     :align max-align
     :size (when offset (align-up offset max-align))}))


(defn- extract-module-structs
  "Flatten a `[:wgsl/module ...]` decl list and return `{struct-kw fields}`."
  [module-edn]
  (let [flatten-decls
        (fn flatten-decls
          [items]
          (reduce (fn [acc item]
                    (cond
                      (nil? item) acc
                      (and (vector? item) (keyword? (first item))) (conj acc item)
                      (or (vector? item) (seq? item)) (into acc (flatten-decls item))
                      :else (conj acc item)))
                  []
                  items))]
    (into {}
          (keep (fn [decl]
                  (when (and (vector? decl) (= :struct (first decl)))
                    [(nth decl 1) (nth decl 2)])))
          (flatten-decls (subvec module-edn 1)))))


;; =============================================================================
;; 1. All 6 {:target :premultiply?} Variants, Pinned Hashes & API Contract
;; =============================================================================

(deftest draw2d-all-six-variants-test
  (testing "all 6 {:target :premultiply?} variants emit valid canonical WGSL with pinned digests"
    (is (= 6 (count (set (vals pinned-draw2d-hashes))))
        "all 6 variants have distinct SHA-256 content hashes")
    (doseq [target [:linear :srgb-target :srgb-unorm]
            premul? [true false]]
      (let [opts {:target target :premultiply? premul?}
            module (draw2d/draw2d-module opts)
            res (wgsl/emit module {:library source/srgb-library})
            emitted (draw2d/emit opts)
            expected-hash (get pinned-draw2d-hashes [target premul?])]
        (is (= :wgsl/module (first module)) (str opts))
        (is (= :ok (:status res)) (str opts))
        (is (= [] (:diagnostics res)) (str opts))
        (is (string? emitted) (str opts))
        (is (= (:wgsl res) emitted) (str opts))
        (is (= expected-hash (:content-hash res)) (str opts))
        (is (= expected-hash (wgsl/content-hash emitted)) (str opts))
        (is (= expected-hash (source/content-hash emitted)) (str opts))
        (is (= expected-bindings (:bindings res)) (str opts))
        (is (= expected-entry-points (:entry-points res)) (str opts))
        (is (str/includes? emitted (str "const UI_PREMULTIPLY = " (if premul? "true" "false") ";\n"))
            (str opts))
        (case target
          :linear (is (str/includes? emitted "fn output_rgb(rgb: vec3<f32>) -> vec3<f32> {\n    return rgb;\n}\n")
                      (str opts))
          :srgb-target (is (str/includes? emitted "fn output_rgb(rgb: vec3<f32>) -> vec3<f32> {\n    return clamp(rgb, vec3(0.0), vec3(1.0));\n}\n")
                           (str opts))
          :srgb-unorm (is (str/includes? emitted "fn output_rgb(rgb: vec3<f32>) -> vec3<f32> {\n    return srgb_encode(rgb);\n}\n")
                          (str opts))))))

  (testing "default options match {:target :linear :premultiply? true} and invalid target throws"
    (is (= (draw2d/emit {:target :linear :premultiply? true})
           (draw2d/emit {})))
    (is (= (draw2d/emit {:target :linear :premultiply? true})
           (draw2d/emit nil)))
    (is (= (draw2d/emit {:target :linear :premultiply? false})
           (draw2d/emit {:premultiply? false})))
    (is (throws? #(draw2d/draw2d-module {:target :unknown})))
    (is (throws? #(draw2d/emit {:target :unknown})))))


;; =============================================================================
;; 2. Struct ABI Layout, Inter-Stage Interfaces & Bindings
;; =============================================================================

(deftest draw2d-struct-abi-layout-test
  (let [structs (extract-module-structs (draw2d/draw2d-module {}))]
    (testing "all 8 draw2d structs exist with exact WGSL host-shareable sizes and offsets"
      (is (= #{:Parameters :Stop :Paint :Paints :Vertex :Fragment :Instance :Instances}
             (set (keys structs))))

      (let [params (struct-offsets :Parameters structs)]
        (is (= 192 (:size params)))
        (is (= 16 (:align params)))
        (is (= [[:transform 0 64]
                [:rect 64 16]
                [:radii 80 16]
                [:fill 96 16]
                [:stroke 112 16]
                [:effects 128 16]
                [:shadow 144 16]
                [:clip_rect 160 16]
                [:clip_radii 176 16]]
               (:fields params))))

      (let [stop (struct-offsets :Stop structs)]
        (is (= 32 (:size stop)))
        (is (= [[:color 0 16] [:offset 16 16]] (:fields stop))))

      (let [paint (struct-offsets :Paint structs)]
        (is (= 560 (:size paint)))
        (is (= 16 (:align paint)))
        (is (= [[:geometry 0 16]
                [:mode 16 16]
                [:padding 32 16]
                [:stops 48 512]]
               (:fields paint))))

      (let [paints (struct-offsets :Paints structs)]
        (is (= 1120 (:size paints)))
        (is (= [[:entries 0 1120]] (:fields paints))))

      (let [inst (struct-offsets :Instance structs)]
        (is (= 48 (:size inst)))
        (is (= 16 (:align inst)))
        (is (= [[:position_scale 0 16]
                [:uv_rect 16 16]
                [:rotation 32 4]
                [:color 36 4]
                [:padding 40 8]]
               (:fields inst))))

      (let [insts (struct-offsets :Instances structs)]
        (is (nil? (:size insts)) "Instances ends with runtime-sized array<Instance>")
        (is (= 16 (:align insts)))
        (is (= [[:count 0 16]
                [:padding 16 32]
                [:entries 48 nil]]
               (:fields insts))
            "Instances header is exactly 48 bytes before runtime-sized entries")))

    (testing "Vertex and Fragment inter-stage attributes match Packed12F ABI"
      (is (= [[:position :vec3f {:location 0}]
              [:uv :vec2f {:location 1}]
              [:color :vec4f {:location 3}]]
             (get structs :Vertex)))
      (is (= [[:position :vec4f {:builtin :position}]
              [:uv :vec2f {:location 0}]
              [:local :vec2f {:location 1}]
              [:color :vec4f {:location 2}]]
             (get structs :Fragment))))))


;; =============================================================================
;; 3. Chebyshev sRGB Splicing, Dead-Helper Pruning & Zero pow()
;; =============================================================================

(deftest draw2d-srgb-splicing-and-no-pow-test
  (testing "every variant splices Chebyshev srgb encode/decode once in topological order, prunes linear_rgb, and has zero pow()"
    (doseq [target [:linear :srgb-target :srgb-unorm]
            premul? [true false]
            :let [wgsl (draw2d/emit {:target target :premultiply? premul?})]]
      (is (zero? (count-occurrences wgsl "pow(")) (str [target premul?]))
      (is (= 1 (count-occurrences wgsl "fn srgb_decode_hi(")) (str [target premul?]))
      (is (= 1 (count-occurrences wgsl "fn srgb_decode(")) (str [target premul?]))
      (is (= 1 (count-occurrences wgsl "fn srgb_encode_hi(")) (str [target premul?]))
      (is (= 1 (count-occurrences wgsl "fn srgb_encode(")) (str [target premul?]))
      (is (zero? (count-occurrences wgsl "fn linear_rgb("))
          (str "unused linear_rgb pruned for " [target premul?]))
      (is (< (str/index-of wgsl "fn srgb_decode_hi(")
             (str/index-of wgsl "fn srgb_decode("))
          (str "topological decode order for " [target premul?]))
      (is (< (str/index-of wgsl "fn srgb_encode_hi(")
             (str/index-of wgsl "fn srgb_encode("))
          (str "topological encode order for " [target premul?])))))


;; =============================================================================
;; 4. Helpers, Entry Points, Formulas & Constants Preservation
;; =============================================================================

(deftest draw2d-helpers-formulas-and-bindings-contract-test
  (let [wgsl (draw2d/emit {})]
    (testing "all 5 bindings, 8 internal helpers, and 12 entry points appear verbatim"
      (doseq [token ["@group(0) @binding(0) var<uniform> p: Parameters;"
                     "@group(1) @binding(0) var atlas: texture_2d<f32>;"
                     "@group(1) @binding(1) var atlas_sampler: sampler;"
                     "@group(2) @binding(0) var<storage, read> paints: Paints;"
                     "@group(3) @binding(0) var<storage, read> instances: Instances;"
                     "fn rounded_distance(point: vec2<f32>, rect: vec4<f32>, radii: vec4<f32>) -> f32 {"
                     "fn coverage(distance: f32) -> f32 {"
                     "fn clipped(f: Fragment) -> f32 {"
                     "fn gradient(point: vec2<f32>, paint: u32, solid: vec4<f32>) -> vec4<f32> {"
                     "fn output_color(color: vec4<f32>) -> vec4<f32> {"
                     "fn rectangle(f: Fragment, fill: vec4<f32>, stroke: vec4<f32>) -> vec4<f32> {"
                     "fn glyph(f: Fragment, technique: f32) -> vec4<f32> {"
                     "fn normal_cdf(x: f32) -> f32 {"
                     "@vertex fn vs_main(v: Vertex) -> Fragment {"
                     "@vertex fn vs_instanced(v: Vertex, @builtin(instance_index) i: u32) -> Fragment {"
                     "@fragment fn fs_rrect(f: Fragment) -> @location(0) vec4<f32> {"
                     "@fragment fn fs_gradient(f: Fragment) -> @location(0) vec4<f32> {"
                     "@fragment fn fs_paint(f: Fragment) -> @location(0) vec4<f32> {"
                     "@fragment fn fs_glyph(f: Fragment) -> @location(0) vec4<f32> {"
                     "@fragment fn fs_msdf(f: Fragment) -> @location(0) vec4<f32> {"
                     "@fragment fn fs_shadow(f: Fragment) -> @location(0) vec4<f32> {"
                     "@fragment fn fs_stencil() -> @location(0) vec4<f32> {"
                     "@fragment fn fs_fill(f: Fragment) -> @location(0) vec4<f32> {"
                     "@fragment fn fs_image(f: Fragment) -> @location(0) vec4<f32> {"
                     "@fragment fn fs_blur(f: Fragment) -> @location(0) vec4<f32> {"]]
        (is (str/includes? wgsl token) token)))

    (testing "exact numerical constants, Abramowitz-Stegun normal_cdf, gradient control flow, instancing & blur"
      (doseq [token ["6.283185307"
                     "0.2316419"
                     "0.31938153"
                     "-0.356563782"
                     "1.781477937"
                     "-1.821255978"
                     "1.330274429"
                     "0.39894228"
                     "1e-6"
                     "} else if (paints.entries[paint].mode.y == 2u) {"
                     "if (paints.entries[paint].mode.z == 1u) {\n                return color;"
                     "srgb_decode(mix(srgb_encode(previous.color.rgb), srgb_encode(next.color.rgb), amount))"
                     "output_rgb(color.rgb * color.a)"
                     "min(instances.count.x, arrayLength(&instances.entries))"
                     "v.color * unpack4x8unorm(item.color)"
                     "clamp(i32(ceil(3.0 * sigma)), 0i, 32i)"
                     "textureSampleLevel(atlas, atlas_sampler, f.uv + f32(i) * axis, 0.0)"
                     "sum += weight * vec4(tap.rgb * tap.a, tap.a);"]]
        (is (str/includes? wgsl token) token)))))


;; =============================================================================
;; 5. Static Audit (JVM): Zero Raw (str ...) WGSL Templates, No Syntax-Quote
;; =============================================================================

#?(:cljd nil
   :clj
   (deftest zero-raw-wgsl-templates-audit-test
     (let [path "src/cljc/yang/postgraphics/wgpu/shaders/draw2d.cljc"
           forms (binding [*read-eval* false]
                   (read-string {:read-cond :allow :features #{:clj}}
                                (str "[" (slurp path) "]")))
           extract-reqs (fn [ns-form]
                          (let [req-clause (first (filter #(and (seq? %) (= :require (first %))) ns-form))]
                            (set (keep #(when (vector? %) (str (first %))) (rest req-clause)))))
           str-calls (filter #(and (seq? %) (= 'str (first %)))
                             (tree-seq coll? seq forms))
           qualified-core-syms (filter #(and (symbol? %) (= "clojure.core" (namespace %)))
                                       (tree-seq coll? seq forms))
           wgsl-snippet? (fn [s]
                           (and (string? s)
                                (some #(str/includes? s %)
                                      ["fn " "struct " "@group(" "@binding("
                                       "@vertex" "@fragment" "var<" "vec4<f32>"
                                       "vec3<f32>" "return " "let "])))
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

                         :else form))
           code-strings (filter string? (tree-seq coll? seq (map strip-doc forms)))]
       (testing "shaders/draw2d.cljc has minimal imports, zero (str ...) calls, zero raw WGSL strings, and zero syntax-quote"
         (is (= #{"yang.postgraphics.wgpu.shaders.source" "yang.wgsl"}
                (extract-reqs (first forms))))
         (is (empty? str-calls)
             "zero (str ...) calls in shaders/draw2d.cljc")
         (is (empty? (filter wgsl-snippet? code-strings))
             "no raw WGSL string literals in shaders/draw2d.cljc code")
         (is (empty? qualified-core-syms)
             "no syntax-quote expansion in shaders/draw2d.cljc")))))
