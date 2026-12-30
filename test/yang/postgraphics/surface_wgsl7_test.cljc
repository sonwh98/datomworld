(ns yang.postgraphics.surface-wgsl7-test
  "Comprehensive 4-runtime portable `.cljc` acceptance suite for `wgsl-7`
   (`docs/design/yang.postgraphics.wgsl.md` §7.4, §9, §10 `wgsl-7`;
    `docs/design/dao.star.v3.md` `star3-4`)."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            #?@(:cljd [] :jolt [] :cljs []
                :clj [[clojure.java.io :as io]])
            [dao.host.bytes :as bytes]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.mock :as gpu-mock]
            [dao.postgraphics.math :as math]
            [dao.postgraphics.uast :as uast]
            [dao.stream.base64 :as base64]
            [yang.gui :as gui]
            [yang.html :as html]
            [yang.postgraphics.surface :as surface]))


;; =============================================================================
;; Shared Fixtures & Portable Helpers
;; =============================================================================

(def ^:private lower-hex-chars
  #{"0" "1" "2" "3" "4" "5" "6" "7" "8" "9" "a" "b" "c" "d" "e" "f"})


(defn- hex64?
  [s]
  (and (string? s)
       (= 64 (count s))
       (every? #(contains? lower-hex-chars (subs s % (inc %))) (range 64))))


(defn- reason
  [result]
  (or (:reason result) (get-in result [:diagnostics 0 :reason])))


(defn- commands-valid?
  [commands]
  (and (seq commands)
       (every? command/valid? commands)
       (= commands (mapv command/normalize commands))))


(defn- boundary-replay-ok?
  [epoch commands]
  (let [{:keys [trace]} (gpu-mock/replay (gpu-mock/open epoch) commands)
        facts (vec (mapcat :facts trace))
        bad-events #{:dao.nao.wgpu/refused :dao.nao.wgpu/execution-failed
                     :dao.nao.wgpu/lost :dao.nao.wgpu/readback-failed}
        bad-outcomes (filterv #(and (contains? % :dao.stream/outcome)
                                    (not= :dao.stream/ok (:dao.stream/outcome %)))
                              trace)
        bad-facts (filterv #(contains? bad-events (:dao.nao.wgpu/event %)) facts)]
    (and (empty? bad-outcomes)
         (empty? bad-facts)
         (boolean (some #(= :dao.nao.wgpu/completed (:dao.nao.wgpu/event %)) facts)))))


(def ^:private forbidden-gui-keys
  #{:pixels :rgba :pixel-buffer :encoding :filter :dirty-rects
    :wgsl :wgsl-source :wgsl-edn :wgsl/module
    :shader :shader-source :binding :group :uniform :storage
    :workgroup-size :resource/id :gpu/resource :gpu/handle
    :msdf :atlas :halo
    :html :css :css-selector :dom/node
    :foreign/id :foreign/surface :attachment/generation})


(def ^:private fragment-tree
  [:gui/surface {:node-id :heatmap :surface/kind :app/heatmap
                 :width 200 :height 100 :on-tap true
                 :surface/data {:heat/blue 0.5}
                 :fallback [:gui/text {:value "Heatmap fallback summary"}]}])


(def ^:private compute-tree
  [:gui/surface {:node-id :compute-heatmap :surface/kind :app/compute-heatmap
                 :width 200 :height 100 :on-tap true
                 :surface/data {:heat/width 2 :heat/height 2 :heat/blue 0.5}
                 :fallback [:gui/text {:value "Compute heatmap fallback summary"}]}])


(defn- slot-from
  [compiled surface-kind]
  (first (filter #(= surface-kind (get-in % [:op/meta :surface/kind]))
                 (vals (get-in compiled [:world :nodes])))))


(defn- fragment-slot
  []
  (slot-from (gui/compile fragment-tree nil nil {}) :app/heatmap))


(defn- compute-slot
  ([] (compute-slot {}))
  ([data-override]
   (let [t (if (seq data-override)
             (update-in compute-tree [1 :surface/data] merge data-override)
             compute-tree)]
     (slot-from (gui/compile t nil nil {}) :app/compute-heatmap))))


(def ^:private gpu-context
  {:batch-id :wgsl7-batch :epoch 1 :request-start 10})


;; Fragment shader UAST definition (2x2 UV heat ramp)
(def ^:private fragment-definition
  {:dao.postgraphics.model/definition :hash/wgsl7-frag-heat
   :version 1 :stage :fragment
   :inputs [{:name :heat/uv :type [:vec :f32 2] :range [0 1]
             :domain :surface/uv :units :unitless :uniform false}
            {:name :heat/blue :type :f32 :range [0 1]
             :domain :heat/intensity :units :unitless :uniform true}]
   :outputs [{:name :heat/rgba :type [:vec :f32 4] :range [0 1]
              :domain :linear-srgb :units :unitless}]
   :bodies {:heat/rgba {:type :combine
                        :of [{:type :component :of {:type :param :name :heat/uv} :index 0}
                             {:type :component :of {:type :param :name :heat/uv} :index 1}
                             {:type :param :name :heat/blue}
                             {:type :literal :value-type :f32 :value 0.75}]}}})


;; Derivative-bearing fragment UAST definitions (for pre-flight :derivative-unevaluable refusal)
(def ^:private dpdx-fragment-definition
  {:dao.postgraphics.model/definition :hash/wgsl7-frag-dpdx
   :version 1 :stage :fragment
   :inputs [{:name :heat/uv :type [:vec :f32 2] :range [0 1]
             :domain :surface/uv :units :unitless :uniform false}
            {:name :heat/blue :type :f32 :range [0 1]
             :domain :heat/intensity :units :unitless :uniform true}]
   :outputs [{:name :heat/rgba :type [:vec :f32 4] :range [0 1]
              :domain :linear-srgb :units :unitless}]
   :bodies {:heat/rgba {:type :combine
                        :of [{:type :call :op :clamp
                              :args [{:type :call :op :dpdx
                                      :args [{:type :component :of {:type :param :name :heat/uv} :index 0}]}
                                     {:type :literal :value-type :f32 :value 0.0}
                                     {:type :literal :value-type :f32 :value 1.0}]}
                             {:type :component :of {:type :param :name :heat/uv} :index 1}
                             {:type :param :name :heat/blue}
                             {:type :literal :value-type :f32 :value 1.0}]}}})


(def ^:private implicit-lod-fragment-definition
  {:dao.postgraphics.model/definition :hash/wgsl7-frag-implicit-lod
   :version 1 :stage :fragment
   :inputs [{:name :heat/uv :type [:vec :f32 2] :range [0 1]
             :domain :surface/uv :units :unitless :uniform false}
            {:name :heat/blue :type :f32 :range [0 1]
             :domain :heat/intensity :units :unitless :uniform true}]
   :textures [{:name :heat/tex :kind :texture-2d :format :rgba8unorm
               :components [:vec :f32 4]}]
   :outputs [{:name :heat/rgba :type [:vec :f32 4] :range [0 1]
              :domain :linear-srgb :units :unitless}]
   :bodies {:heat/rgba {:type :sample :texture :heat/tex
                        :at {:type :param :name :heat/uv}}}})


;; Compute UAST definition generating the exact same 2x2 UV heat ramp per pixel index!
;; col = index % width, row = index / width
;; u = (f32(col) + 0.5) / f32(width), v = (f32(row) + 0.5) / f32(height)
(def ^:private compute-definition
  {:dao.postgraphics.model/definition :hash/wgsl7-compute-heat
   :version 1 :stage :compute
   :inputs [{:name :pixel/index :type :u32 :range [0 3]
             :domain :surface/index :units :unitless :uniform false}
            {:name :heat/width :type :u32 :range [1 4096]
             :domain :surface/width :units :px :uniform true}
            {:name :heat/height :type :u32 :range [1 4096]
             :domain :surface/height :units :px :uniform true}
            {:name :heat/blue :type :f32 :range [0 1]
             :domain :heat/intensity :units :unitless :uniform true}]
   :outputs [{:name :heat/rgba :type [:vec :f32 4] :range [0 1]
              :domain :linear-srgb :units :unitless}]
   :bodies {:heat/rgba
            {:type :combine
             :of [{:type :call :op :div
                   :args [{:type :call :op :add
                           :args [{:type :call :op :f32
                                   :args [{:type :call :op :mod
                                           :args [{:type :param :name :pixel/index}
                                                  {:type :param :name :heat/width}]}]}
                                  {:type :literal :value-type :f32 :value 0.5}]}
                          {:type :call :op :f32
                           :args [{:type :param :name :heat/width}]}]}
                  {:type :call :op :div
                   :args [{:type :call :op :add
                           :args [{:type :call :op :f32
                                   :args [{:type :call :op :div
                                           :args [{:type :param :name :pixel/index}
                                                  {:type :param :name :heat/width}]}]}
                                  {:type :literal :value-type :f32 :value 0.5}]}
                          {:type :call :op :f32
                           :args [{:type :param :name :heat/height}]}]}
                  {:type :param :name :heat/blue}
                  {:type :literal :value-type :f32 :value 0.75}]}}})


;; Derivative-bearing compute definition (refused statically at compute admission)
(def ^:private dpdx-compute-definition
  {:dao.postgraphics.model/definition :hash/wgsl7-compute-dpdx
   :version 1 :stage :compute
   :inputs [{:name :pixel/index :type :u32 :range [0 3]
             :domain :surface/index :units :unitless :uniform false}
            {:name :heat/width :type :u32 :range [1 4096]
             :domain :surface/width :units :px :uniform true}
            {:name :heat/height :type :u32 :range [1 4096]
             :domain :surface/height :units :px :uniform true}
            {:name :heat/blue :type :f32 :range [0 1]
             :domain :heat/intensity :units :unitless :uniform true}]
   :outputs [{:name :heat/rgba :type [:vec :f32 4] :range [0 1]
              :domain :linear-srgb :units :unitless}]
   :bodies {:heat/rgba
            {:type :combine
             :of [{:type :call :op :dpdx
                   :args [{:type :param :name :heat/blue}]}
                  {:type :literal :value-type :f32 :value 0.5}
                  {:type :param :name :heat/blue}
                  {:type :literal :value-type :f32 :value 1.0}]}}})


(defn- build-fragment-request
  [role color-space defn-map tick]
  (let [adm (uast/admit defn-map)
        graph-addr (get-in adm [:key :graph])
        semantic {:role :semantic :surface/kind :app/heatmap :meaning "UV heat ramp"
                  :input-schema (:inputs defn-map) :output-color-space color-space
                  :alpha-mode :straight :revision 1}
        semantic-id (surface/manifest-id semantic)
        lowering {:role role :stage :fragment :semantic-id semantic-id :revision 2
                  :coverage (if graph-addr #{graph-addr} #{})}
        base {:slot (fragment-slot) :definition defn-map :pixel-size [2 2] :gpu gpu-context
              :semantic-manifest semantic :lowering-manifest lowering
              :pins {:semantic semantic-id role (surface/manifest-id lowering)}}
        sealed (surface/seal-uast-revision base nil tick)]
    (-> base
        (assoc :revision (:revision sealed))
        (assoc-in [:pins :revision] (get-in sealed [:revision :id])))))


(defn- build-compute-request
  ([role color-space]
   (build-compute-request role color-space {}))
  ([role color-space {:keys [definition field-id owner-id tick previous workgroup-size
                             pixel-size slot-data previous-buffer previous-buffer-seal-id count-param]
                      :or {definition compute-definition
                           field-id :field/compute-heatmap
                           owner-id :compute-heatmap
                           tick 7
                           workgroup-size [64 1 1]
                           pixel-size [2 2]}}]
   (let [adm (uast/admit definition {:stage :compute})
         graph-addr (get-in adm [:key :graph])
         semantic {:role :semantic :stage :compute :surface/kind :app/compute-heatmap
                   :meaning "Compute UV heat ramp"
                   :input-schema (:inputs definition) :output-color-space color-space
                   :alpha-mode :straight :revision 1}
         semantic-id (surface/manifest-id semantic)
         lowering {:role role :stage :compute :semantic-id semantic-id :revision 2
                   :coverage (if graph-addr #{graph-addr} #{})}
         base (cond-> {:field-id field-id
                       :owner-id owner-id
                       :slot (compute-slot slot-data)
                       :definition definition
                       :pixel-size pixel-size
                       :workgroup-size workgroup-size
                       :gpu gpu-context
                       :semantic-manifest semantic
                       :lowering-manifest lowering
                       :pins {:semantic semantic-id role (surface/manifest-id lowering)}}
                (some? previous-buffer) (assoc :previous-buffer previous-buffer)
                (some? previous-buffer-seal-id) (assoc :previous-buffer-seal-id previous-buffer-seal-id)
                (some? count-param) (assoc :count-param count-param))
         sealed (surface/seal-compute-surface-revision base previous tick)]
     (if (= :ok (:status sealed))
       (-> base
           (assoc :revision (:revision sealed))
           (assoc-in [:pins :revision] (get-in sealed [:revision :id])))
       sealed))))


;; =============================================================================
;; 1. Negative-Contract Audit (`dao.gui` + `surface.cljc` Zero Raw WGSL)
;; =============================================================================

(deftest negative-contract-dao-gui-and-surface-wgsl-audit
  (testing "dao.gui :gui/surface admits zero WGSL, pixel, GPU, or foreign-surface fields"
    (let [compiled (gui/compile compute-tree nil nil {})
          world (:world compiled)
          region (slot-from compiled :app/compute-heatmap)]
      (is (empty? (:diagnostics compiled)))
      (is (= :meta/region (:op/kind region)))
      (is (not-any? #(= :view/surface (:op/kind %)) (vals (:nodes world))))
      (is (empty? (filter forbidden-gui-keys (tree-seq coll? seq world)))))
    (doseq [k (sort-by str forbidden-gui-keys)
            bad [(assoc-in compute-tree [1 k] "forbidden")
                 (assoc-in compute-tree [1 :surface/data :nested] [{k 1}])]]
      (let [res (gui/compile bad nil nil {})
            d (first (:diagnostics res))]
        (is (= :dao.gui/invalid-surface-slot (:diagnostic/kind d)))
        (is (= :realization-keys (:reason d)))
        (is (nil? (slot-from res :app/compute-heatmap)))))
    (testing "P1-5 regression: WGSL EDN maps and [:wgsl/module ...] values inside :surface/data are rejected"
      (doseq [bad [(assoc-in compute-tree [1 :surface/data :wgsl-edn] [:wgsl/module])
                   (assoc-in compute-tree [1 :surface/data :payload] [:wgsl/module [:fn :f [] :void]])]]
        (let [res (gui/compile bad nil nil {})
              d (first (:diagnostics res))]
          (is (= :dao.gui/invalid-surface-slot (:diagnostic/kind d)))
          (is (= :realization-keys (:reason d)))
          (is (some #{:wgsl/module} (:keys d)))
          (is (nil? (slot-from res :app/compute-heatmap)))))))

  #?@(:cljd [] :jolt [] :cljs []
      :clj
      [(testing "JVM static audit: ZERO raw WGSL string literals or WGSL `(str ...)` in surface.cljc"
         (let [src (slurp (io/file "src/cljc/yang/postgraphics/surface.cljc"))
               forms (with-open [rdr (java.io.PushbackReader. (java.io.StringReader. src))]
                       (loop [acc []]
                         (let [f (read {:read-cond :allow :features #{:clj} :eof ::eof} rdr)]
                           (if (= ::eof f) acc (recur (conj acc f))))))
               ;; Collect every non-docstring string literal in code positions
               code-strings
               (letfn [(collect
                         [form]
                         (cond
                           (string? form) [form]
                           (and (seq? form)
                                (contains? #{'defn 'defn- 'def 'ns} (first form)))
                           (let [body (drop 2 form)
                                 body' (if (string? (first body)) (rest body) body)]
                             (mapcat collect body'))
                           (coll? form) (mapcat collect form)
                           :else []))]
                 (vec (mapcat collect forms)))
               wgsl-tokens ["@vertex" "@fragment" "@compute" "@group" "@binding"
                            "textureLoad" "vec4<f32>" "vec2<f32>" "vec3<f32>"
                            "var<uniform>" "var<storage" "fn surface_" "struct Surface"
                            "struct BlitDims"]
               str-calls (filter #(and (seq? %) (= 'str (first %)))
                                 (tree-seq coll? seq forms))]
           (doseq [s code-strings
                   tok wgsl-tokens]
             (is (not (str/includes? s tok))
                 (str "Forbidden raw WGSL token " (pr-str tok) " found in string " (pr-str s))))
           (is (every? (fn [call]
                         (= '(str "blake3-" (world/digest manifest)) call))
                       str-calls)
               (str "Unexpected `(str ...)` call in surface.cljc: " (pr-str str-calls)))))]))


;; =============================================================================
;; 2. Fragment-Shader Contributor Path (`dao.nao.wgpu` + `yang.postgraphics.software`)
;; =============================================================================

(deftest fragment-contributor-wgpu-software-provenance-and-parity
  (let [expected-linear [[0.25 0.25 0.5 0.75] [0.75 0.25 0.5 0.75]
                         [0.25 0.75 0.5 0.75] [0.75 0.75 0.5 0.75]]]
    (testing "linear-sRGB fragment path: single yang.wgsl module, Stage-2 provenance, SDR parity"
      (let [gpu-req (build-fragment-request :wgpu :linear-srgb fragment-definition 11)
            sw-req (build-fragment-request :software :linear-srgb fragment-definition 11)
            gpu (surface/lower-uast-wgpu gpu-req)
            sw (surface/evaluate-uast-software sw-req)
            parity (surface/verify-sdr-parity expected-linear (:pixels sw))
            prog (nth (:commands gpu) 2)]
        (is (= :ok (:status gpu)) (pr-str (:diagnostics gpu)))
        (is (= :ok (:status sw)) (pr-str (:diagnostics sw)))
        (is (= :ok (:status parity)) (pr-str parity))
        (is (= expected-linear (:pixels sw)))
        ;; Separate verified semantic & lowering manifests
        (is (not= (:manifest-id gpu) (:manifest-id sw)))
        (is (= (:revision gpu-req) (:revision gpu) (:revision sw)))
        ;; Single combined yang.wgsl module with both vertex & fragment entry points
        (is (str/includes? (:wgsl gpu) "@vertex"))
        (is (str/includes? (:wgsl gpu) "@fragment"))
        (is (str/includes? (:wgsl gpu) "fn surface_vertex("))
        (is (str/includes? (:wgsl gpu) "fn surface_fragment("))
        (is (= (:wgsl gpu) (:dao.nao.wgpu/wgsl prog)))
        (is (hex64? (:content-hash gpu)))
        (is (commands-valid? (:commands gpu)))
        (is (boundary-replay-ok? (:epoch gpu-context) (:commands gpu))
            (pr-str (mapv #(select-keys % [:dao.nao.wgpu/event :dao.nao.wgpu/reason :dao.nao.wgpu/detail])
                          (mapcat :facts (:trace (gpu-mock/replay (gpu-mock/open (:epoch gpu-context)) (:commands gpu)))))))
        ;; Stage-1 + Stage-2 derivation provenance (wgpu WITH :wgsl-hash, software WITHOUT :wgsl-hash)
        (is (uast/derivation-record? (:source-derivation gpu)))
        (is (uast/derivation-record? (:derivation gpu)))
        (is (= :wgpu (:dao.postgraphics.derivation/backend (:derivation gpu))))
        (is (= (:content-hash gpu) (:dao.postgraphics.derivation/wgsl-hash (:derivation gpu))))
        (is (uast/derivation-record? (:source-derivation sw)))
        (is (uast/derivation-record? (:derivation sw)))
        (is (= :software (:dao.postgraphics.derivation/backend (:derivation sw))))
        (is (not (contains? (:derivation sw) :dao.postgraphics.derivation/wgsl-hash)))))

    (testing "sRGB fragment path: Chebyshev sRGB transfer spliced (zero pow), SDR parity"
      (let [gpu (surface/lower-uast-wgpu
                  (build-fragment-request :wgpu :srgb fragment-definition 12))
            sw (surface/evaluate-uast-software
                 (build-fragment-request :software :srgb fragment-definition 12))]
        (is (= :ok (:status gpu)) (pr-str (:diagnostics gpu)))
        (is (= :ok (:status sw)) (pr-str (:diagnostics sw)))
        (is (str/includes? (:wgsl gpu) "fn srgb_encode("))
        (is (not (str/includes? (:wgsl gpu) "pow(")))
        (is (< 0.53 (get-in sw [:pixels 0 0]) 0.54))
        (is (= 0.75 (get-in sw [:pixels 0 3])))
        (is (uast/derivation-record? (:derivation gpu)))
        (is (uast/derivation-record? (:derivation sw)))))

    (testing "Pre-flight :derivative-unevaluable refusal on CPU before pixel evaluation"
      (let [dpdx-req (build-fragment-request :software :linear-srgb dpdx-fragment-definition 13)
            dpdx-res (surface/evaluate-uast-software dpdx-req)
            lod-req (build-fragment-request :software :linear-srgb implicit-lod-fragment-definition 14)
            lod-res (surface/evaluate-uast-software lod-req)]
        (is (= :refused (:status dpdx-res)))
        (is (= :derivative-unevaluable (reason dpdx-res)))
        (is (= :refused (:status lod-res)))
        (is (= :derivative-unevaluable (reason lod-res)))))

    (testing "Fragment rejects untrusted WGSL/EDN and swapped/compute manifests"
      (let [req (build-fragment-request :wgpu :linear-srgb fragment-definition 15)]
        (is (= :untrusted-input (reason (surface/seal-uast-revision (assoc req :definition "@fragment fn f(){}") nil 1))))
        (is (= :untrusted-input (reason (surface/lower-uast-wgpu (assoc req :definition [:wgsl/module])))))
        (is (= :untrusted-input (reason (surface/evaluate-uast-software (assoc req :definition {:wgsl "fn f(){}"})))))
        (is (= :manifest-role (reason (surface/lower-uast-wgpu (assoc-in req [:lowering-manifest :stage] :compute)))))
        (is (= :manifest-role (reason (surface/evaluate-uast-software req))))))

    (testing "P1-3 regression: alpha == 0.0 preserves straight-alpha RGB matching Chrome GPU readback"
      (let [alpha0-def (assoc-in fragment-definition [:bodies :heat/rgba :of 3 :value] 0.0)
            sw-lin (surface/evaluate-uast-software
                     (build-fragment-request :software :linear-srgb alpha0-def 16))
            sw-srgb (surface/evaluate-uast-software
                      (build-fragment-request :software :srgb alpha0-def 17))
            q8 (fn [rgba] (mapv #(long (math/mfloor (+ (* 255.0 %) 0.5))) rgba))]
        (is (= :ok (:status sw-lin)) (pr-str (:diagnostics sw-lin)))
        (is (= [0.25 0.25 0.5 0.0] (first (:pixels sw-lin))))
        (is (= [64 64 128 0] (q8 (first (:pixels sw-lin)))))
        (is (= :ok (:status sw-srgb)) (pr-str (:diagnostics sw-srgb)))
        (is (< 0.53 (get-in sw-srgb [:pixels 0 0]) 0.54))
        (is (= 0.0 (get-in sw-srgb [:pixels 0 3])))))

    (testing "P2-6 regression: fragment semantic manifest declaring :stage :compute is refused on both peers"
      (let [make-bad-stage (fn [role]
                             (let [adm (uast/admit fragment-definition)
                                   bad-sem {:role :semantic :stage :compute :surface/kind :app/heatmap
                                            :meaning "Mismatched stage" :input-schema (:inputs fragment-definition)
                                            :output-color-space :linear-srgb :alpha-mode :straight :revision 1}
                                   sem-id (surface/manifest-id bad-sem)
                                   low {:role role :stage :fragment :semantic-id sem-id :revision 2
                                        :coverage #{(get-in adm [:key :graph])}}
                                   base {:slot (fragment-slot) :definition fragment-definition
                                         :pixel-size [2 2] :gpu gpu-context
                                         :semantic-manifest bad-sem :lowering-manifest low
                                         :pins {:semantic sem-id role (surface/manifest-id low)}}
                                   sealed (surface/seal-uast-revision base nil 18)]
                               (-> base
                                   (assoc :revision (:revision sealed))
                                   (assoc-in [:pins :revision] (get-in sealed [:revision :id])))))]
        (is (= :manifest-role (reason (surface/lower-uast-wgpu (make-bad-stage :wgpu)))))
        (is (= :manifest-role (reason (surface/evaluate-uast-software (make-bad-stage :software)))))))))


;; =============================================================================
;; 3. Compute-Generated `[field-id tick]` Buffer Contributor Path (`wgsl-7`)
;; =============================================================================

;; Pinned cross-runtime SHA-256 of the emitted compute UAST WGSL for `compute-definition`
;; (must be byte-identical across CLJ, CLJS, CLJD, and Jolt).
(def ^:private expected-compute-wgsl-sha256
  "5175642a81c20070a0368f6d607ad488e6f5e40213efe408dc762af809979b2f")


(deftest compute-surface-contributor-wgpu-software-and-parity
  (let [expected-linear [[0.25 0.25 0.5 0.75] [0.75 0.25 0.5 0.75]
                         [0.25 0.75 0.5 0.75] [0.75 0.75 0.5 0.75]]
        frag-sw (surface/evaluate-uast-software
                  (build-fragment-request :software :linear-srgb fragment-definition 20))
        frag-sw-srgb (surface/evaluate-uast-software
                       (build-fragment-request :software :srgb fragment-definition 21))]
    (testing "linear-sRGB compute [field-id tick] contributor on both WGPU & Software peers"
      (let [gpu-req (build-compute-request :wgpu :linear-srgb {:tick 7 :workgroup-size [64 1 1]})
            sw-req (build-compute-request :software :linear-srgb {:tick 7 :workgroup-size [64 1 1]})
            gpu (surface/lower-compute-surface-wgpu gpu-req)
            sw (surface/evaluate-compute-surface-software sw-req)
            parity-ref (surface/verify-sdr-parity expected-linear (:pixels sw))
            parity-frag (surface/verify-sdr-parity (:pixels frag-sw) (:pixels sw))]
        (is (= :ok (:status gpu)) (pr-str (:diagnostics gpu)))
        (is (= :ok (:status sw)) (pr-str (:diagnostics sw)))
        (is (= :ok (:status parity-ref)) (pr-str parity-ref))
        (is (= :ok (:status parity-frag)) (pr-str parity-frag))
        (is (= expected-linear (:pixels sw)))
        ;; Separate verified semantic & lowering manifests
        (is (not= (:manifest-id gpu) (:manifest-id sw)))
        (is (= :field/compute-heatmap (:field-id gpu) (:field-id sw)))
        (is (= 7 (:tick gpu) (:tick sw)))
        (is (= [:field/compute-heatmap 7] (:field-revision gpu) (:field-revision sw)))
        (is (= (:revision gpu-req) (:revision gpu) (:revision sw)))
        ;; Normalized dao.nao.wgpu command batch (zero host ABI changes)
        (is (map? (:batch gpu)))
        (is (commands-valid? (:commands gpu)))
        (is (boundary-replay-ok? (:epoch gpu-context) (:commands gpu))
            (pr-str (mapv #(select-keys % [:dao.nao.wgpu/event :dao.nao.wgpu/reason :dao.nao.wgpu/detail])
                          (mapcat :facts (:trace (gpu-mock/replay (gpu-mock/open (:epoch gpu-context)) (:commands gpu)))))))
        (is (= (:commands gpu) (get-in gpu [:batch :commands])))
        (is (= [0 0 0 63 2 0 0 0 2 0 0 0]
               (bytes/to-vector (base64/decode (:dao.nao.wgpu/data (first (:commands gpu)))))))
        (is (= :dao.nao.wgpu/program (get-in gpu [:program :dao.nao.wgpu/op])))
        (is (= :dao.nao.wgpu/program (get-in gpu [:blit-program :dao.nao.wgpu/op])))
        (is (= [1 1 1] (:dispatch gpu)))
        (let [pass (last (:commands gpu))
              steps (:dao.nao.wgpu/steps pass)]
          (is (= :dao.nao.wgpu/pass (:dao.nao.wgpu/op pass)))
          (is (= 2 (count steps)))
          (is (= :compute (:kind (nth steps 0))))
          (is (= :render (:kind (nth steps 1))))
          (is (= (get-in gpu [:specialization-key :digest])
                 (get-in steps [0 :ops 0 :specialization-digest]))))
        ;; Emitted WGSL & pinned cross-runtime SHA-256 digest
        (is (str/includes? (:wgsl gpu) "@compute"))
        (is (str/includes? (:wgsl gpu) "@workgroup_size(64, 1, 1)"))
        (is (str/includes? (:blit-wgsl gpu) "@vertex"))
        (is (str/includes? (:blit-wgsl gpu) "@fragment"))
        (is (str/includes? (:blit-wgsl gpu) "fn surface_compute_blit("))
        (is (hex64? (:content-hash gpu)))
        (is (= expected-compute-wgsl-sha256 (:content-hash gpu))
            (str "Compute WGSL SHA-256 mismatch; actual=" (:content-hash gpu)))
        ;; Verified Stage-1 + Stage-2 provenance (both peers)
        (is (uast/derivation-record? (:source-derivation gpu)))
        (is (uast/derivation-record? (:derivation gpu)))
        (is (= :wgpu (:dao.postgraphics.derivation/backend (:derivation gpu))))
        (is (= (:content-hash gpu) (:dao.postgraphics.derivation/wgsl-hash (:derivation gpu))))
        (is (uast/derivation-record? (:source-derivation sw)))
        (is (uast/derivation-record? (:derivation sw)))
        (is (= :software (:dao.postgraphics.derivation/backend (:derivation sw))))
        (is (not (contains? (:derivation sw) :dao.postgraphics.derivation/wgsl-hash)))
        ;; Software peer seals resulting [field-id tick] RGBA8 pixel buffer
        (is (= 16 (count (:rgba8-bytes sw))))
        (is (= [64 64 128 191] (subvec (:rgba8-bytes sw) 0 4)))
        (is (= [:field/compute-heatmap 7] (get-in sw [:buffer :revision])))
        (is (= :rgba8unorm (get-in sw [:buffer :encoding])))
        ;; Monotonic tick advancement chains :previous-id cleanly
        (let [sw-req-8 (build-compute-request :software :linear-srgb
                                              {:tick 8
                                               :previous (:revision sw-req)
                                               :slot-data {:heat/blue 1.0}
                                               :previous-buffer (:buffer sw)})
              sw-8 (surface/evaluate-compute-surface-software sw-req-8)]
          (is (= :ok (:status sw-8)) (pr-str (:diagnostics sw-8)))
          (is (= [:field/compute-heatmap 8] (:field-revision sw-8)))
          (is (= (get-in sw [:buffer :id]) (get-in sw-8 [:buffer :previous-id])))
          (is (= [64 64 255 191] (subvec (:rgba8-bytes sw-8) 0 4))))))

    (testing "sRGB compute [field-id tick] contributor passes SDR parity against fragment peer"
      (let [gpu (surface/lower-compute-surface-wgpu
                  (build-compute-request :wgpu :srgb {:tick 9 :workgroup-size [32 1 1]}))
            sw (surface/evaluate-compute-surface-software
                 (build-compute-request :software :srgb {:tick 9 :workgroup-size [32 1 1]}))
            parity (surface/verify-sdr-parity (:pixels frag-sw-srgb) (:pixels sw))]
        (is (= :ok (:status gpu)) (pr-str (:diagnostics gpu)))
        (is (= :ok (:status sw)) (pr-str (:diagnostics sw)))
        (is (= :ok (:status parity)) (pr-str parity))
        (is (str/includes? (:blit-wgsl gpu) "fn srgb_encode("))
        (is (not (str/includes? (:blit-wgsl gpu) "pow(")))
        (is (= :rgba8unorm-srgb (get-in sw [:buffer :encoding])))))))


(deftest compute-surface-contributor-refusals
  (let [valid-gpu-req (build-compute-request :wgpu :linear-srgb {:tick 5})
        valid-sw-req (build-compute-request :software :linear-srgb {:tick 5})
        repin (fn [req m]
                (-> req (assoc :lowering-manifest m)
                    (assoc-in [:pins :wgpu] (surface/manifest-id m))))]
    (testing "Rejects untrusted raw WGSL and yang.wgsl EDN"
      (is (= :untrusted-input
             (reason (surface/seal-compute-surface-revision
                       (assoc valid-gpu-req :definition "@compute fn main(){}") nil 1))))
      (is (= :untrusted-input
             (reason (surface/lower-compute-surface-wgpu
                       (assoc valid-gpu-req :definition [:wgsl/module])))))
      (is (= :untrusted-input
             (reason (surface/evaluate-compute-surface-software
                       (assoc valid-sw-req :definition {:wgsl-edn [:wgsl/module]}))))))

    (testing "Rejects swapped, unpinned, mismatched, or uncovered manifests"
      (is (= :manifest-role (reason (surface/lower-compute-surface-wgpu valid-sw-req))))
      (is (= :manifest-role (reason (surface/evaluate-compute-surface-software valid-gpu-req))))
      (is (= :manifest-role
             (reason (surface/lower-compute-surface-wgpu
                       (repin valid-gpu-req (assoc (:lowering-manifest valid-gpu-req) :stage :fragment))))))
      (is (= :unverified-manifest
             (reason (surface/lower-compute-surface-wgpu
                       (assoc-in valid-gpu-req [:lowering-manifest :revision] 99)))))
      (is (= :manifest-mismatch
             (reason (surface/lower-compute-surface-wgpu
                       (repin valid-gpu-req (assoc (:lowering-manifest valid-gpu-req) :semantic-id :hash/other))))))
      (is (= :uncovered-graph
             (reason (surface/lower-compute-surface-wgpu
                       (repin valid-gpu-req (assoc (:lowering-manifest valid-gpu-req) :coverage #{})))))))

    (testing "Rejects non-monotonic ticks, wrong owner, field mismatch, and tampered seals"
      (is (= :non-monotonic-revision
             (reason (surface/seal-compute-surface-revision valid-gpu-req (:revision valid-gpu-req) 5))))
      (is (= :non-monotonic-revision
             (reason (surface/seal-compute-surface-revision valid-gpu-req (:revision valid-gpu-req) 4))))
      (is (= :wrong-owner
             (reason (surface/seal-compute-surface-revision
                       (assoc valid-gpu-req :owner-id :rogue-owner) (:revision valid-gpu-req) 6))))
      (is (= :field-mismatch
             (reason (surface/seal-compute-surface-revision
                       (assoc valid-gpu-req :field-id :field/other) (:revision valid-gpu-req) 6))))
      (is (= :unverified-revision
             (reason (surface/lower-compute-surface-wgpu
                       (assoc-in valid-gpu-req [:revision :tick] 6)))))
      (is (= :unverified-revision
             (reason (surface/lower-compute-surface-wgpu
                       (assoc-in valid-gpu-req [:pins :revision] :hash/forged))))))

    (testing "Rejects invalid workgroup sizes ([64 2 1], [64 1 2], [0 1 1], [257 1 1])"
      (doseq [bad-wg [[64 2 1] [64 1 2] [0 1 1] [257 1 1] [64 1] [-1 1 1]]]
        (is (= :invalid-workgroup-size
               (reason (surface/seal-compute-surface-revision
                         (assoc valid-gpu-req :workgroup-size bad-wg) nil 1)))
            (str "Expected refusal for workgroup " (pr-str bad-wg)))
        (is (= :invalid-workgroup-size
               (reason (surface/lower-compute-surface-wgpu
                         (assoc valid-gpu-req :workgroup-size bad-wg))))
            (str "Expected lower refusal for workgroup " (pr-str bad-wg)))))

    (testing "Rejects derivative-bearing compute definitions and tampered admitted maps"
      (let [dpdx-gpu (build-compute-request :wgpu :linear-srgb {:definition dpdx-compute-definition :tick 1})
            dpdx-sw (build-compute-request :software :linear-srgb {:definition dpdx-compute-definition :tick 1})
            gpu-res (surface/lower-compute-surface-wgpu dpdx-gpu)
            sw-res (surface/evaluate-compute-surface-software dpdx-sw)
            tampered-req (build-compute-request
                           :wgpu :linear-srgb
                           {:definition {:status :admitted :graph (assoc dpdx-compute-definition :stage :compute)}
                            :tick 2})]
        (is (= :uast-refused (reason gpu-res)))
        (is (= :derivative-stage (get-in gpu-res [:diagnostics 0 :causes 0 :reason])))
        (is (= :uast-refused (reason sw-res)))
        (is (= :uast-refused (reason (surface/lower-compute-surface-wgpu tampered-req))))))

    (testing "P1-1 regression: :count-param mismatch refused on seal and unsealed injection; exact match succeeds"
      (let [narrow-def (assoc-in compute-definition [:inputs 1 :range] [1 4])
            mismatched-seal (build-compute-request :wgpu :linear-srgb
                                                   {:definition narrow-def
                                                    :tick 10
                                                    :count-param :heat/width})
            unsealed-inject (assoc (build-compute-request :wgpu :linear-srgb
                                                          {:definition narrow-def :tick 10})
                                   :count-param :heat/width)
            count-def (update compute-definition :inputs conj
                              {:name :heat/count :type :u32 :range [1 4]
                               :domain :surface/count :units :unitless :uniform true})
            ok-gpu-req (build-compute-request :wgpu :linear-srgb
                                              {:definition count-def
                                               :tick 11
                                               :slot-data {:heat/count 4}
                                               :count-param :heat/count})
            ok-sw-req (build-compute-request :software :linear-srgb
                                             {:definition count-def
                                              :tick 11
                                              :slot-data {:heat/count 4}
                                              :count-param :heat/count})
            ok-gpu (surface/lower-compute-surface-wgpu ok-gpu-req)
            ok-sw (surface/evaluate-compute-surface-software ok-sw-req)]
        (is (= :refused (:status mismatched-seal)))
        (is (= :count-mismatch (reason mismatched-seal)))
        (is (= :unverified-revision (reason (surface/lower-compute-surface-wgpu unsealed-inject))))
        (is (= :ok (:status ok-gpu)) (pr-str (:diagnostics ok-gpu)))
        (is (= :ok (:status ok-sw)) (pr-str (:diagnostics ok-sw)))
        (is (commands-valid? (:commands ok-gpu)))
        (is (boundary-replay-ok? (:epoch gpu-context) (:commands ok-gpu)))
        (is (= 4 (count (:pixels ok-sw))))))

    (testing "P1-2 regression: :previous-buffer substitution across field, owner, size, encoding, or tick continuity refused"
      (let [sw-req-7 (build-compute-request :software :linear-srgb {:field-id :field/compute-heatmap :tick 7})
            sw-7 (surface/evaluate-compute-surface-software sw-req-7)
            buf-7 (:buffer sw-7)
            ;; Field mismatch: pass :field/compute-heatmap tick-7 buffer into :other tick-8
            other-field-req (build-compute-request :software :linear-srgb
                                                   {:field-id :other :tick 8 :previous-buffer buf-7})
            ;; Wrong owner
            wrong-owner-req (build-compute-request :software :linear-srgb
                                                   {:field-id :field/compute-heatmap
                                                    :owner-id :owner/different
                                                    :tick 8
                                                    :previous-buffer buf-7})
            ;; Encoding mismatch (:rgba8unorm buffer passed into :srgb evaluation)
            wrong-enc-req (build-compute-request :software :srgb
                                                 {:field-id :field/compute-heatmap
                                                  :tick 8
                                                  :previous (:revision sw-req-7)
                                                  :previous-buffer buf-7})
            ;; Broken revision continuity (tick-7 buffer passed without chaining :previous)
            broken-chain-req (build-compute-request :software :linear-srgb
                                                    {:field-id :field/compute-heatmap
                                                     :tick 8
                                                     :previous-buffer buf-7})
            ;; Pixel-size mismatch (2x2 buffer passed into 2x1 evaluation)
            wrong-size-req (build-compute-request :software :linear-srgb
                                                  {:field-id :field/compute-heatmap
                                                   :tick 8
                                                   :pixel-size [2 1]
                                                   :slot-data {:heat/width 2 :heat/height 1}
                                                   :previous (:revision sw-req-7)
                                                   :previous-buffer buf-7})]
        (is (= :ok (:status sw-7)))
        (is (= :field-mismatch (reason (surface/evaluate-compute-surface-software other-field-req))))
        (is (= :wrong-owner (reason (surface/evaluate-compute-surface-software wrong-owner-req))))
        (is (= :encoding-mismatch (reason (surface/evaluate-compute-surface-software wrong-enc-req))))
        (is (= :stale-revision (reason (surface/evaluate-compute-surface-software broken-chain-req))))
        (is (= :pixel-size-mismatch (reason (surface/evaluate-compute-surface-software wrong-size-req))))
        ;; R3 P1-2 regression: same-tick substituted buffer with identical metadata but different pixels/seal ID
        (let [valid-req-8 (build-compute-request :software :linear-srgb
                                                 {:field-id :field/compute-heatmap
                                                  :tick 8
                                                  :previous (:revision sw-req-7)
                                                  :previous-buffer buf-7})
              unsealed-req-8 (build-compute-request :software :linear-srgb
                                                    {:field-id :field/compute-heatmap
                                                     :tick 8
                                                     :previous (:revision sw-req-7)})
              forged-buf-7 (:buffer (surface/create-pixel-buffer
                                      {:field-id :field/compute-heatmap
                                       :owner-id :compute-heatmap
                                       :tick 7
                                       :pixel-size [2 2]
                                       :encoding :rgba8unorm
                                       :pixels [1 2 3 4   5 6 7 8
                                                9 10 11 12  13 14 15 16]}))]
          (is (= (:id buf-7) (get-in valid-req-8 [:revision :previous-buffer-seal-id])))
          (is (not= (:id buf-7) (:id forged-buf-7)))
          ;; Substituted buffer without updating explicit seal ID -> refused by verified-compute-revision?
          (is (= :unverified-revision
                 (reason (surface/evaluate-compute-surface-software
                           (assoc valid-req-8 :previous-buffer forged-buf-7)))))
          ;; Substituted buffer keeping explicit :previous-buffer-seal-id from buf-7 -> refused by seal-id equality check!
          (is (= :stale-revision
                 (reason (surface/evaluate-compute-surface-software
                           (assoc valid-req-8
                                  :previous-buffer-seal-id (:id buf-7)
                                  :previous-buffer forged-buf-7)))))
          ;; Unsealed revision (no :previous-buffer-seal-id) cannot accept an injected :previous-buffer
          (is (= :unverified-revision
                 (reason (surface/evaluate-compute-surface-software
                           (assoc unsealed-req-8 :previous-buffer forged-buf-7))))))))

    (testing "P2-7 regression: 1D compute dispatch exceeding WebGPU 65535 limit is refused"
      (let [big-def (assoc-in compute-definition [:inputs 0 :range] [0 65535])
            over-gpu-req (build-compute-request :wgpu :linear-srgb
                                                {:definition big-def
                                                 :tick 12
                                                 :pixel-size [256 256]
                                                 :workgroup-size [1 1 1]
                                                 :slot-data {:heat/width 256 :heat/height 256}})
            over-sw-req (build-compute-request :software :linear-srgb
                                               {:definition big-def
                                                :tick 12
                                                :pixel-size [256 256]
                                                :workgroup-size [1 1 1]
                                                :slot-data {:heat/width 256 :heat/height 256}})
            ok-gpu-req (build-compute-request :wgpu :linear-srgb
                                              {:definition big-def
                                               :tick 12
                                               :pixel-size [256 256]
                                               :workgroup-size [64 1 1]
                                               :slot-data {:heat/width 256 :heat/height 256}})
            ok-gpu (surface/lower-compute-surface-wgpu ok-gpu-req)]
        (is (= :dispatch-limit-exceeded (reason (surface/lower-compute-surface-wgpu over-gpu-req))))
        (is (= :dispatch-limit-exceeded (reason (surface/evaluate-compute-surface-software over-sw-req))))
        (is (= :ok (:status ok-gpu)) (pr-str (:diagnostics ok-gpu)))
        (is (= [1024 1 1] (:dispatch ok-gpu)))))))


;; =============================================================================
;; 4. Lease Retirement, Delayed-Reader Recovery & Presented-Revision Hit-Mapping
;; =============================================================================

(deftest lease-retirement-delayed-reader-recovery-and-presented-hit-mapping
  (let [buf1 (:buffer (surface/create-pixel-buffer
                        {:field-id :field/heatmap :owner-id :owner/a :tick 1
                         :pixel-size [2 2] :encoding :rgba8unorm
                         :pixels [255 0 0 255   0 255 0 255
                                  0 0 255 255   255 255 255 255]}))
        buf2 (:buffer (surface/seal-pixel-buffer-tick
                        buf1 {:owner-id :owner/a :tick 2 :expected-id (:id buf1)
                              :pixels [10 20 30 255   40 50 60 255
                                       70 80 90 255   100 110 120 255]}))
        buf3 (:buffer (surface/seal-pixel-buffer-tick
                        buf2 {:owner-id :owner/a :tick 3 :expected-id (:id buf2)
                              :pixels [0 128 255 255  255 128 0 255
                                       128 0 255 255  0 255 128 255]}))
        slot (fragment-slot)
        c1 (:custody (surface/create-surface-custody buf1 {:slot slot}))]

    (testing "Single-owner sealed-revision custody rejects invalid publications"
      (let [frame (surface/assemble-pixel-buffer-frame buf1 {:slot slot :expected-id (:id buf1) :gpu gpu-context})]
        (is (= :ok (:status frame)))
        (is (commands-valid? (:commands frame)))
        (is (boundary-replay-ok? (:epoch gpu-context) (:commands frame)))
        (is (hex64? (:content-hash frame)))
        (is (str/includes? (:wgsl frame) "@vertex"))
        (is (str/includes? (:wgsl frame) "@fragment")))
      (is (= :wrong-owner
             (reason (surface/publish-surface-revision c1 buf2 {:owner-id :owner/rogue}))))
      (is (= :non-monotonic-revision
             (reason (surface/publish-surface-revision c1 buf1))))
      (is (= :stale-revision
             (reason (surface/publish-surface-revision c1 buf3))))
      (is (= :slot-mismatch
             (reason (surface/publish-surface-revision c1 buf2 {:slot (compute-slot)}))))
      (is (= :unverified-pixel-buffer
             (reason (surface/publish-surface-revision c1 (assoc buf2 :pixels (:pixels buf1)))))))

    (testing "Active lease pins revision during retirement; release enables reclamation; delayed reader recovers"
      (let [;; Reader A pins revision [:field/heatmap 1]
            acq1 (surface/acquire-surface-lease c1 {:lease-id :lease/a :reader-id :reader/a})
            c1-leased (:custody acq1)
            ;; Owner publishes tick 2 and tick 3
            c2 (:custody (surface/publish-surface-revision c1-leased buf2))
            c3 (:custody (surface/publish-surface-revision c2 buf3))
            ;; First retirement: tick 1 is PINNED by :lease/a, tick 2 is RECLAIMED, tick 3 is AUTHORITATIVE
            ret1 (surface/retire-surface-revisions c3)
            c3-ret1 (:custody ret1)]
        (is (= :ok (:status acq1)))
        (is (= :ok (:status ret1)))
        (is (= [[:field/heatmap 2]] (:reclaimed ret1)))
        (is (= [[:field/heatmap 1] [:field/heatmap 3]] (:retained ret1)))

        ;; Reader A still reads pinned tick 1 cleanly with zero tearing
        (let [rd1 (surface/read-surface-revision c3-ret1 {:lease-id :lease/a})]
          (is (= :ok (:status rd1)))
          (is (= [:field/heatmap 1] (:revision rd1)))
          (is (= (:id buf1) (:seal-id rd1)))
          (is (false? (:authoritative? rd1)))
          (is (= (:pixels buf1) (get-in rd1 [:buffer :pixels]))))

        ;; Reader A releases lease -> second retirement reclaims tick 1 while preserving tick 3
        (let [rel (surface/release-surface-lease c3-ret1 :lease/a {:reader-id :reader/a})
              ret2 (surface/retire-surface-revisions (:custody rel))
              c3-ret2 (:custody ret2)]
          (is (= :ok (:status rel)))
          (is (= [[:field/heatmap 1]] (:reclaimed ret2)))
          (is (= [[:field/heatmap 3]] (:retained ret2)))

          ;; Delayed reader requesting retired tick 1 receives structured recovery to authoritative tick 3
          (let [delayed-read (surface/read-surface-revision c3-ret2 {:revision [:field/heatmap 1]})
                delayed-acq (surface/acquire-surface-lease c3-ret2 {:lease-id :lease/late
                                                                    :reader-id :reader/late
                                                                    :revision [:field/heatmap 1]})
                diag0 (first (:diagnostics delayed-read))]
            (is (= :refused (:status delayed-read)))
            (is (= :revision-retired (reason delayed-read)))
            (is (= :delayed-reader-recovery (:recovery diag0)))
            (is (= [:field/heatmap 1] (:requested-revision diag0)))
            (is (= [:field/heatmap 3] (:authoritative-revision diag0)))
            (is (= (:id buf3) (:authoritative-seal-id diag0)))
            (is (= 3 (:authoritative-tick diag0)))
            (is (= :revision-retired (reason delayed-acq)))
            (is (= [:field/heatmap 3] (get-in delayed-acq [:diagnostics 0 :authoritative-revision])))

            ;; Reader recovers cleanly using authoritative revision from recovery diagnostic
            (let [recovered-acq (surface/acquire-surface-lease
                                  c3-ret2 {:lease-id :lease/late
                                           :reader-id :reader/late
                                           :revision (:authoritative-revision diag0)})
                  recovered-read (surface/read-surface-revision
                                   (:custody recovered-acq) {:lease-id :lease/late})]
              (is (= :ok (:status recovered-acq)))
              (is (= :ok (:status recovered-read)))
              (is (true? (:authoritative? recovered-read)))
              (is (= (:id buf3) (:seal-id recovered-read))))))))

    (testing "Lease expiration via :now-tick reclaims expired leases and triggers delayed-reader recovery"
      (let [acq (surface/acquire-surface-lease c1 {:lease-id :lease/exp :reader-id :reader/exp :expires-at 10})
            c2 (:custody (surface/publish-surface-revision (:custody acq) buf2))
            ;; Before expiry (now-tick 9): lease still holds tick 1
            ret-before (surface/retire-surface-revisions c2 {:now-tick 9})
            ;; At expiry (now-tick 10): lease expires and tick 1 is reclaimed
            ret-after (surface/retire-surface-revisions (:custody ret-before) {:now-tick 10})
            delayed (surface/read-surface-revision (:custody ret-after)
                                                   {:lease-id :lease/exp :revision [:field/heatmap 1]})]
        (is (= [] (:reclaimed ret-before)))
        (is (= [] (:expired-leases ret-before)))
        (is (= [:lease/exp] (:expired-leases ret-after)))
        (is (= [[:field/heatmap 1]] (:reclaimed ret-after)))
        (is (= :revision-retired (reason delayed)))
        (is (= [:field/heatmap 2] (get-in delayed [:diagnostics 0 :authoritative-revision])))))

    (testing "Presented-revision correlation & exact texel hit-mapping under full parameter matrix"
      (let [c2 (:custody (surface/publish-surface-revision c1 buf2))
            c2-ret (:custody (surface/retire-surface-revisions c2))
            base-hit {:logical-size [200 100]
                      :local-position [0 0]
                      :presented-revision [:field/heatmap 2]
                      :presented-seal-id (:id buf2)}]
        ;; Exact hit on authoritative presented revision (nearest, top-left)
        (let [hit (surface/correlate-presented-hit c2-ret base-hit)]
          (is (= :ok (:status hit)))
          (is (= [0 0] (:texel hit)))
          (is (= [:field/heatmap 2] (:field-revision hit)))
          (is (= (:id buf2) (:seal-id hit)))
          (is (< (math/mabs (- (/ 10.0 255.0) (get-in hit [:rgba 0]))) 1.0e-6)))
        ;; Bottom-left origin, DPI 1.5, contain fit, crop-rect, linear sampling, affine transform
        (let [bl (surface/correlate-presented-hit c2-ret (assoc base-hit :origin :bottom-left))
              dpi-contain (surface/correlate-presented-hit
                            c2-ret (assoc base-hit :fit :contain :dpi-scale 1.5 :local-position [50 0]))
              crop (surface/correlate-presented-hit
                     c2-ret (assoc base-hit :crop-rect [1 0 1 2]))
              lin (surface/correlate-presented-hit
                    c2-ret (assoc base-hit :sampling :linear :local-position [100 50]))
              xform (surface/correlate-presented-hit
                      c2-ret (assoc base-hit :transform [0 2 -2 0 10 20] :local-position [-40 320]))]
          (is (= [0 1] (:texel bl)))
          (is (= [50.0 0.0 100.0 100.0] (:viewport dpi-contain)))
          (is (= [1 0] (:texel crop)))
          (is (= [0.5 0.5] (:texel-position lin)))
          (is (= [1 0] (:texel xform))))
        ;; Half-open boundary exclusion
        (is (= :out-of-bounds (:status (surface/correlate-presented-hit
                                         c2-ret (assoc base-hit :local-position [200 0])))))
        ;; Degenerate transform refused
        (is (= :degenerate-transform
               (reason (surface/correlate-presented-hit
                         c2-ret (assoc base-hit :transform [1 1 2 2 0 0])))))
        ;; Stale seal ID on current revision refused
        (is (= :stale-revision
               (reason (surface/correlate-presented-hit
                         c2-ret (assoc base-hit :presented-seal-id (:id buf1))))))
        ;; Retired revision refused with delayed-reader recovery pointing to tick 2
        (let [retired-hit (surface/correlate-presented-hit
                            c2-ret (assoc base-hit :presented-revision [:field/heatmap 1]
                                          :presented-seal-id (:id buf1)))]
          (is (= :revision-retired (reason retired-hit)))
          (is (= :delayed-reader-recovery (get-in retired-hit [:diagnostics 0 :recovery])))
          (is (= [:field/heatmap 2] (get-in retired-hit [:diagnostics 0 :authoritative-revision]))))

        ;; P1-4 regression: omitted presentation IDs and stale retained revisions without lease MUST refuse;
        ;; historical retained revision WITH explicit valid active lease succeeds.
        (let [omitted (surface/correlate-presented-hit
                        c2-ret {:logical-size [200 100] :local-position [0 0]})
              acq-1 (surface/acquire-surface-lease c1 {:lease-id :lease/hist :reader-id :reader/hist})
              c2-retained (:custody (surface/publish-surface-revision (:custody acq-1) buf2))
              stale-no-lease (surface/correlate-presented-hit
                               c2-retained {:logical-size [200 100]
                                            :local-position [0 0]
                                            :presented-revision [:field/heatmap 1]
                                            :presented-seal-id (:id buf1)})
              hist-with-lease (surface/correlate-presented-hit
                                c2-retained {:logical-size [200 100]
                                             :local-position [0 0]
                                             :presented-revision [:field/heatmap 1]
                                             :presented-seal-id (:id buf1)
                                             :lease-id :lease/hist})]
          (is (= :stale-revision (reason omitted)))
          (is (= :missing-presentation-identity (get-in omitted [:diagnostics 0 :reason-detail])))
          (is (= :stale-revision (reason stale-no-lease)))
          (is (= [:field/heatmap 2] (get-in stale-no-lease [:diagnostics 0 :authoritative-revision])))
          (is (= :ok (:status hist-with-lease)))
          (is (= [:field/heatmap 1] (:field-revision hist-with-lease)))
          (is (= (:id buf1) (:seal-id hist-with-lease)))
          (is (= [1.0 0.0 0.0 1.0] (:rgba hist-with-lease)))
          ;; R3 P1-4 regression: retained buffer substitution with different seal ID MUST refuse in both read & correlate!
          (let [forged-buf1 (:buffer (surface/create-pixel-buffer
                                       {:field-id :field/heatmap
                                        :owner-id :owner/a
                                        :tick 1
                                        :pixel-size [2 2]
                                        :encoding :rgba8unorm
                                        :pixels [9 9 9 255   9 9 9 255
                                                 9 9 9 255   9 9 9 255]}))
                tampered-custody (assoc-in c2-retained [:revisions [:field/heatmap 1]] forged-buf1)
                tampered-read (surface/read-surface-revision
                                tampered-custody {:lease-id :lease/hist :revision [:field/heatmap 1]})
                tampered-hit (surface/correlate-presented-hit
                               tampered-custody {:logical-size [200 100]
                                                 :local-position [0 0]
                                                 :presented-revision [:field/heatmap 1]
                                                 :presented-seal-id (:id forged-buf1)
                                                 :lease-id :lease/hist})
                corrupted-custody (assoc-in c2-retained [:revisions [:field/heatmap 1] :pixels 0] 0)]
            (is (not= (:id buf1) (:id forged-buf1)))
            (is (= :stale-revision (reason tampered-read)))
            (is (= (:id buf1) (get-in tampered-read [:diagnostics 0 :expected-seal-id])))
            (is (= (:id forged-buf1) (get-in tampered-read [:diagnostics 0 :observed-seal-id])))
            (is (= :stale-revision (reason tampered-hit)))
            (is (= :unverified-pixel-buffer
                   (reason (surface/read-surface-revision
                             corrupted-custody {:lease-id :lease/hist :revision [:field/heatmap 1]}))))))))))


;; =============================================================================
;; 5. `yang.html` Declarative Fallback & Dual-Attach Slot
;; =============================================================================

(deftest yang-html-declarative-fallback-and-dual-attach
  (let [plain-fallback (html/render compute-tree {})
        contrib-fallback (html/render compute-tree
                                      {:surface-contributors
                                       {:app/compute-heatmap
                                        {:mode :hiccup
                                         :hiccup [:gui/text {:value "Declarative compute table"}]}}})
        mounted (html/render compute-tree {:mounted-slots #{:compute-heatmap}})]
    (is (empty? (:diagnostics plain-fallback)))
    (is (empty? (:diagnostics contrib-fallback)))
    (is (empty? (:diagnostics mounted)))
    (is (str/includes? (:html plain-fallback) "Compute heatmap fallback summary"))
    (is (str/includes? (:html contrib-fallback) "Declarative compute table"))
    (is (str/includes? (:html mounted) "data-dao-slot=\"k:compute-heatmap\""))
    (is (str/includes? (:html mounted) "data-dao-surface-mounted=\"true\""))
    (is (not-any? #(= :yang.html/unsupported-gpu-node (:code %))
                  (concat (:diagnostics plain-fallback)
                          (:diagnostics contrib-fallback)
                          (:diagnostics mounted))))))
