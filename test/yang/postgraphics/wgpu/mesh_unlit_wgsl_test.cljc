(ns yang.postgraphics.wgpu.mesh-unlit-wgsl-test
  (:require
    [clojure.string :as str]
    [clojure.test :refer [deftest is testing]]
    [yang.postgraphics.wgpu.shaders.mesh-unlit :as unlit]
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


(def ^:private pinned-mesh-unlit-hashes
  "Deterministic cross-runtime SHA-256 digests for all 9 {:target :image}
   combinations of `mesh-unlit` emitted via `yang.wgsl/emit`."
  {[:linear :linear]
   "4887522ab3e0b11a5b139daf65494036aa3797eb6ba0780fc73acb31fa8e1886"
   [:linear :srgb-unorm]
   "cfa757c5a43cc86e97b454a51c8319e3b38d6d216eaabdaf90917abb96c60557"
   [:linear :depth]
   "006de3a7538f316346c74fdc41b3bb50b0ee81ac94cb3c94584b2f5e1b844133"
   [:srgb-target :linear]
   "bf6f14b9200879d4f6435e44cb254c0c3d8bbcb8d447204a66ba724095ea3136"
   [:srgb-target :srgb-unorm]
   "e1579ece679b238a7bda4cf3db4cd5ba4c94abbd1f87141c73e808e77c2011b4"
   [:srgb-target :depth]
   "aa02700a1e1f12d40a1c4ac3600206020b823ce222be75da92ad67b719929e89"
   [:srgb-unorm :linear]
   "4ed1f3416bcd215a87dba7231ab2d47fea1f7836c1b73d86ff7760670d6a1c62"
   [:srgb-unorm :srgb-unorm]
   "e8869939a33ad45fafd25ae5720b93580b4089dfab77544acfb1d40c1c251dea"
   [:srgb-unorm :depth]
   "bc181e50fa2bbda3c0f12c4734084aa20c6496deae82589d508ec742a55c7390"})


;; =============================================================================
;; 1. source/content-hash Delegation
;; =============================================================================

(deftest source-content-hash-delegation-test
  (testing "source/content-hash delegates directly to yang.wgsl/content-hash"
    (is (= "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
           (source/content-hash "")))
    (doseq [sample [""
                    "fn f() -> f32 { return 1.0; }\n"
                    source/srgb-functions
                    source/srgb-input
                    source/mesh-bindings
                    (unlit/emit {:target :linear :image :linear})
                    (unlit/emit {:target :srgb-unorm :image :depth})]]
      (is (= (wgsl/content-hash sample) (source/content-hash sample))))))


;; =============================================================================
;; 2. source.cljc EDN & Preserved Public String Exports
;; =============================================================================

(deftest source-edn-and-string-exports-test
  (testing "chebyshev-fn builds pure EDN and rejects series shorter than degree 2"
    (let [decl (source/chebyshev-fn :test_hi ["0.5" "0.25" "-0.125"])
          res (wgsl/emit [:wgsl/module decl])]
      (is (= :fn (first decl)))
      (is (= :test_hi (second decl)))
      (is (= :ok (:status res)))
      (is (= (str "fn test_hi(z: vec3<f32>) -> vec3<f32> {\n"
                  "    let w = 2.0 * z;\n"
                  "    let b2 = vec3<f32>(-0.125);\n"
                  "    let b1 = vec3<f32>(0.25) + w * b2;\n"
                  "    return vec3<f32>(0.5) + z * b1 - b2;\n"
                  "}\n")
             (:wgsl res))))
    (is (throws? #(source/chebyshev-fn :short ["0.5" "0.25"]))))

  (testing "srgb-library exposes all five pure EDN declarations and emits cleanly"
    (is (= #{:srgb_encode_hi :srgb_decode_hi :srgb_encode :srgb_decode :linear_rgb}
           (set (keys source/srgb-library))))
    (doseq [[k decl] source/srgb-library]
      (is (vector? decl) (str k))
      (is (= :fn (first decl)) (str k))
      (is (= k (second decl)) (str k)))
    (let [res (wgsl/emit [:wgsl/module
                          (:srgb_encode_hi source/srgb-library)
                          (:srgb_decode_hi source/srgb-library)
                          (:srgb_encode source/srgb-library)
                          (:srgb_decode source/srgb-library)])]
      (is (= :ok (:status res)))
      (is (= (:wgsl res) source/srgb-functions))
      (is (= "e6f3a1c6604cdda5f4ea1dbdb93376e20c4487167b8895d624124a63928c9d49"
             (:content-hash res)))
      (is (not (str/includes? source/srgb-functions "pow(")))))

  (testing "srgb-input, output-transfer, mesh-bindings, and mesh-image match their EDN builders"
    (let [in-res (wgsl/emit [:wgsl/module (:linear_rgb source/srgb-library)])]
      (is (= :ok (:status in-res)))
      (is (= (:wgsl in-res) source/srgb-input))
      (is (= "d5fa84e108e0ed4c9c0ddb906eb386e1275c9d82e2613de51fad818bfbefb53b"
             (:content-hash in-res))))
    (doseq [target [:linear :srgb-target :srgb-unorm]]
      (let [res (wgsl/emit [:wgsl/module (source/output-transfer-edn target)])]
        (is (= :ok (:status res)) (str target))
        (is (= (:wgsl res) (source/output-transfer target)) (str target))))
    (is (throws? #(source/output-transfer-edn :bogus)))
    (is (throws? #(source/output-transfer :bogus)))

    (let [mb-res (wgsl/emit [:wgsl/module source/mesh-bindings-edn])]
      (is (= :ok (:status mb-res)))
      (is (= (:wgsl mb-res) source/mesh-bindings))
      (is (= "ab1b3ee53133656754643e0647bbed8eb05966de3eafdfefc9caf6b94364be6a"
             (:content-hash mb-res)))
      (is (= [{:group 0 :binding 0 :name :matrices :space :uniform :type :Matrices}
              {:group 1 :binding 1 :name :image_sampler :type :sampler}]
             (:bindings mb-res))))

    (doseq [image [:linear :srgb-unorm :depth]]
      (let [res (wgsl/emit [:wgsl/module (source/mesh-image-edn image)])]
        (is (= :ok (:status res)) (str image))
        (is (= (:wgsl res) (source/mesh-image image)) (str image))))
    (is (throws? #(source/mesh-image-edn :bogus)))
    (is (throws? #(source/mesh-image :bogus)))))


;; =============================================================================
;; 3. All 9 {:target :image} Combinations, Metadata & Cross-Runtime Digests
;; =============================================================================

(deftest mesh-unlit-all-nine-combinations-test
  (testing "all 9 {:target :image} combinations emit valid canonical WGSL with pinned digests and metadata"
    (is (= 9 (count (set (vals pinned-mesh-unlit-hashes))))
        "all 9 combinations have distinct content hashes")
    (doseq [target [:linear :srgb-target :srgb-unorm]
            image [:linear :srgb-unorm :depth]]
      (let [opts {:target target :image image}
            module (unlit/mesh-unlit-module opts)
            res (wgsl/emit module {:library source/srgb-library})
            emitted (unlit/emit opts)
            expected-img-type (if (= :depth image) :texture-depth-2d [:texture-2d :f32])
            expected-hash (get pinned-mesh-unlit-hashes [target image])]
        (is (= :wgsl/module (first module)) (str opts))
        (is (= :ok (:status res)) (str opts))
        (is (= [] (:diagnostics res)) (str opts))
        (is (string? emitted) (str opts))
        (is (= (:wgsl res) emitted) (str opts))
        (is (= expected-hash (:content-hash res)) (str opts))
        (is (= expected-hash (source/content-hash emitted)) (str opts))
        (is (= [{:group 0 :binding 0 :name :matrices :space :uniform :type :Matrices}
                {:group 1 :binding 0 :name :image :type expected-img-type}
                {:group 1 :binding 1 :name :image_sampler :type :sampler}]
               (:bindings res))
            (str opts))
        (is (= [{:name :vs_main :stage :vertex}
                {:name :fs_main :stage :fragment}]
               (:entry-points res))
            (str opts))
        (is (not (str/includes? emitted "pow(")) (str opts))
        (case target
          :linear (is (str/includes? emitted "    return rgb;\n") (str opts))
          :srgb-target (is (str/includes? emitted "    return clamp(rgb, vec3(0.0), vec3(1.0));\n") (str opts))
          :srgb-unorm (is (str/includes? emitted "    return srgb_encode(rgb);\n") (str opts)))
        (case image
          :linear (is (str/includes? emitted "    return textureSample(image, image_sampler, uv);\n") (str opts))
          :srgb-unorm (is (str/includes? emitted "    return vec4(linear_rgb(s.rgb), s.a);\n") (str opts))
          :depth (is (str/includes? emitted "    return vec4(textureSampleLevel(image, image_sampler, uv, 0i), 0.0, 0.0, 1.0);\n") (str opts))))))

  (testing "default options match {:target :linear :image :linear} and unknown options throw"
    (is (= (unlit/emit {:target :linear :image :linear})
           (unlit/emit {})))
    (is (= (unlit/emit {:target :linear :image :linear})
           (unlit/emit nil)))
    (is (throws? #(unlit/emit {:target :unknown})))
    (is (throws? #(unlit/emit {:image :unknown})))))


;; =============================================================================
;; 4. Reachable Helper Pruning & Deterministic Topological Ordering
;; =============================================================================

(deftest reachable-helper-pruning-test
  (testing "mesh-unlit omits unreachable srgb_encode/srgb_encode_hi when :target is :linear or :srgb-target"
    (doseq [target [:linear :srgb-target]
            image [:linear :srgb-unorm :depth]
            :let [wgsl (unlit/emit {:target target :image image})]]
      (is (zero? (count-occurrences wgsl "fn srgb_encode_hi(")) (str [target image]))
      (is (zero? (count-occurrences wgsl "fn srgb_encode(")) (str [target image]))
      (is (= 1 (count-occurrences wgsl "fn srgb_decode_hi(")) (str [target image]))
      (is (= 1 (count-occurrences wgsl "fn srgb_decode(")) (str [target image]))
      (is (= 1 (count-occurrences wgsl "fn linear_rgb(")) (str [target image]))
      (is (< (str/index-of wgsl "fn srgb_decode_hi(")
             (str/index-of wgsl "fn srgb_decode(")
             (str/index-of wgsl "fn linear_rgb("))
          (str "topological decode order for " [target image]))))

  (testing "mesh-unlit splices both encode and decode chains once in topological order when :target is :srgb-unorm"
    (doseq [image [:linear :srgb-unorm :depth]
            :let [wgsl (unlit/emit {:target :srgb-unorm :image image})]]
      (is (= 1 (count-occurrences wgsl "fn srgb_encode_hi(")) (str image))
      (is (= 1 (count-occurrences wgsl "fn srgb_encode(")) (str image))
      (is (= 1 (count-occurrences wgsl "fn srgb_decode_hi(")) (str image))
      (is (= 1 (count-occurrences wgsl "fn srgb_decode(")) (str image))
      (is (= 1 (count-occurrences wgsl "fn linear_rgb(")) (str image))
      (is (< (str/index-of wgsl "fn srgb_decode_hi(")
             (str/index-of wgsl "fn srgb_decode(")
             (str/index-of wgsl "fn linear_rgb("))
          (str "topological decode order for " image))
      (is (< (str/index-of wgsl "fn srgb_encode_hi(")
             (str/index-of wgsl "fn srgb_encode("))
          (str "topological encode order for " image))))

  (testing "a linear-only module using source/srgb-library omits all five sRGB helpers"
    (let [linear-only [:wgsl/module
                       source/mesh-bindings-edn
                       (source/mesh-image-edn :linear)
                       (source/output-transfer-edn :linear)
                       [:fn :fs_main [[:uv :vec2f {:location 0}]] [:vec4f {:location 0}] {:stage :fragment}
                        [:let :t [:call :sample_image :uv]]
                        [:return [:call :vec4 [:call :output_rgb [:. :t :rgb]] [:. :t :a]]]]]
          res (wgsl/emit linear-only {:library source/srgb-library})
          wgsl (:wgsl res)]
      (is (= :ok (:status res)))
      (doseq [fn-decl ["fn srgb_encode_hi(" "fn srgb_encode("
                       "fn srgb_decode_hi(" "fn srgb_decode("
                       "fn linear_rgb("]]
        (is (zero? (count-occurrences wgsl fn-decl)) fn-decl)))))


;; =============================================================================
;; 5. Static Audit: Zero Raw (str ...) WGSL Templates, No Syntax-Quote, Clean Imports
;; =============================================================================

#?(:cljd nil
   :clj
   (deftest zero-raw-wgsl-templates-audit-test
     (let [read-forms (fn [path]
                        (binding [*read-eval* false]
                          (read-string {:read-cond :allow :features #{:clj}}
                                       (str "[" (slurp path) "]"))))
           extract-reqs (fn [ns-form]
                          (let [req-clause (first (filter #(and (seq? %) (= :require (first %))) ns-form))]
                            (set (keep #(when (vector? %) (str (first %))) (rest req-clause)))))
           str-calls (fn [forms]
                       (filter #(and (seq? %) (= 'str (first %)))
                               (tree-seq coll? seq forms)))
           wgsl-snippet? (fn [s]
                           (and (string? s)
                                (some #(str/includes? s %)
                                      ["fn " "struct " "@group(" "@binding("
                                       "@vertex" "@fragment" "var<" "vec3<f32>("
                                       "return " "let "])))
           code-strings (fn [forms]
                          ;; Exclude def/defn docstrings by scanning non-docstring expressions
                          (let [strip-doc (fn [form]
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

                                              :else form))]
                            (filter string?
                                    (tree-seq coll? seq (map strip-doc forms)))))]
       (testing "source.cljc has minimal imports, zero raw (str ...) WGSL templates, and zero syntax-quote"
         (let [path "src/cljc/yang/postgraphics/wgpu/shaders/source.cljc"
               forms (read-forms path)
               qualified-core-syms (filter #(and (symbol? %) (= "clojure.core" (namespace %)))
                                           (tree-seq coll? seq forms))]
           (is (= #{"yang.wgsl"} (extract-reqs (first forms)))
               "source.cljc delegates SHA-256 to yang.wgsl without dao.host.* or clojure.string")
           (is (= '[(str "b" k) (str "b" (inc k)) (str "b" (+ k 2))]
                  (vec (str-calls forms)))
               "only Clenshaw keyword builders (b_k / b_(k+1) / b_(k+2)) use str; zero WGSL templates")
           (is (empty? (filter wgsl-snippet? (code-strings forms)))
               "no raw WGSL string literals in source.cljc code")
           (is (empty? qualified-core-syms)
               "no syntax-quote expansion in source.cljc")))

       (testing "mesh_unlit.cljc has minimal imports, zero (str ...) calls, and zero syntax-quote"
         (let [path "src/cljc/yang/postgraphics/wgpu/shaders/mesh_unlit.cljc"
               forms (read-forms path)
               qualified-core-syms (filter #(and (symbol? %) (= "clojure.core" (namespace %)))
                                           (tree-seq coll? seq forms))]
           (is (= #{"yang.postgraphics.wgpu.shaders.source" "yang.wgsl"}
                  (extract-reqs (first forms))))
           (is (empty? (str-calls forms))
               "zero (str ...) calls in mesh_unlit.cljc")
           (is (empty? (filter wgsl-snippet? (code-strings forms)))
               "no raw WGSL string literals in mesh_unlit.cljc code")
           (is (empty? qualified-core-syms)
               "no syntax-quote expansion in mesh_unlit.cljc"))))))
