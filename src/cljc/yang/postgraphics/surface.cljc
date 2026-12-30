(ns yang.postgraphics.surface
  "Pure contributors for semantic `:gui/surface` regions (`dao.star.v3.md`
   `star3-4`, `yang.postgraphics.wgsl.md` §7.4 & §10 `wgsl-7`).

   The caller owns trusted pins, the current seal per field or slot, lease
   custody state, and submission to the GPU boundary.

   All WGSL emitted by this namespace flows strictly through `yang.wgsl/emit`
   from closed v1 EDN (zero raw WGSL strings or string concatenation)."
  (:require [dao.host.bytes :as bytes]
            [dao.host.float :as float]
            [dao.host.integer :as integer]
            [dao.host.text :as text]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.word :as word]
            [dao.postgraphics.math :as math]
            [dao.postgraphics.raster :as raster]
            [dao.postgraphics.uast :as uast]
            [dao.postgraphics.world :as world]
            [yang.postgraphics.shade :as shade]
            [yang.postgraphics.software :as software]
            [yang.postgraphics.wgpu.shaders.source :as source]
            [yang.postgraphics.wgpu.uast :as wgpu-uast]
            [yang.wgsl :as wgsl]))


(defn- refuse
  [reason & [evidence]]
  {:status :refused
   :reason reason
   :diagnostics [(merge {:diagnostic/kind :yang.postgraphics.surface/refused
                         :reason reason}
                        evidence)]})


(defn- finite?
  [x]
  (and (number? x) (float/finite? (double x))))


(defn- tuple?
  [n pred x]
  (and (vector? x) (= n (count x)) (every? pred x)))


(defn- positive-u32?
  [x]
  (and (word/u32? x) (pos? x)))


(defn- pixel-size?
  [size]
  (and (tuple? 2 positive-u32? size)
       (let [[w h] size]
         (<= w (quot (quot command/blob-max 4) h)))))


(defn- compute-pixel-size?
  "Compute pixel buffers store vec4<f32> (16 bytes per pixel)."
  [size]
  (and (pixel-size? size)
       (let [[w h] size]
         (<= w (quot (quot command/blob-max 16) h)))))


(defn- portable-id?
  [x]
  (or (keyword? x) (and (string? x) (<= 1 (count x) 256))))


(def ^:private default-compute-workgroup-size [64 1 1])
(def ^:private max-compute-workgroup-x 256)
(def ^:private max-compute-dispatch-x 65535)


(defn- valid-workgroup-size?
  [wg]
  (and (vector? wg)
       (= 3 (count wg))
       (every? integer/exact-integer? wg)
       (<= 1 (nth wg 0) max-compute-workgroup-x)
       (= 1 (nth wg 1))
       (= 1 (nth wg 2))))


(defn- untrusted-wgsl-input?
  [x]
  (or (string? x)
      (and (vector? x) (seq x) (= :wgsl/module (first x)))
      (and (map? x) (or (contains? x :wgsl) (contains? x :wgsl-edn)))))


(defn- u32->le-bytes
  [u]
  [(mod u 256)
   (mod (quot u 256) 256)
   (mod (quot u 65536) 256)
   (mod (quot u 16777216) 256)])


(defn manifest-id
  "Content identity for a portable semantic or lowering manifest. Supply pins
   from the caller's resolved catalog, including a separate pin for each role."
  [manifest]
  (keyword "hash" (str "blake3-" (world/digest manifest))))


(defn- address
  [value]
  (try
    (world/address value)
    (catch #?(:cljd Object :jolt Exception :cljs :default :clj Exception) _
      nil)))


(defn- pinned-manifest?
  [manifest pin]
  (and (some? pin)
       (try
         (= pin (manifest-id manifest))
         (catch #?(:cljd Object :jolt Exception :cljs :default :clj Exception) _
           false))))


(defn- slot?
  [{:keys [op/kind op/meta rect]}]
  (and (= :meta/region kind)
       (portable-id? (:node-id meta))
       (keyword? (:surface/kind meta))
       (tuple? 4 finite? rect)
       (every? pos? (drop 2 rect))))


(defn- seal-id
  [seal]
  (address (dissoc seal :id)))


(defn- verified-seal?
  [seal]
  (and (map? seal) (positive-u32? (:tick seal))
       (some? (:id seal)) (= (:id seal) (seal-id seal))))


;; =============================================================================
;; Pure Closed v1 `yang.wgsl` EDN Shader Modules (Zero Raw WGSL Strings)
;; =============================================================================

(def ^:private surface-position-edn
  [:fn :surface_position [[:i :u32]] [:vec2 :f32]
   [:return [:call [:vec2 :f32]
             [:call :f32 [:bit-and [:shl :i [:u32 1]] [:u32 2]]]
             [:call :f32 [:bit-and :i [:u32 2]]]]]])


(defn- vertex-decls-edn
  [uv?]
  (if uv?
    [surface-position-edn
     [:struct :SurfaceVertex
      [[:position [:vec4 :f32] {:builtin :position}]
       [:uv [:vec2 :f32] {:location 0}]]]
     [:fn :surface_vertex [[:i :u32 {:builtin :vertex_index}]] :SurfaceVertex {:stage :vertex}
      [:let :uv [:call :surface_position :i]]
      [:return [:call :SurfaceVertex
                [:call [:vec4 :f32]
                 [:+ [:* :uv [:call [:vec2 :f32] 2.0 -2.0]]
                  [:call [:vec2 :f32] -1.0 1.0]]
                 0.0 1.0]
                :uv]]]]
    [surface-position-edn
     [:fn :surface_vertex [[:i :u32 {:builtin :vertex_index}]]
      [[:vec4 :f32] {:builtin :position}] {:stage :vertex}
      [:let :uv [:call :surface_position :i]]
      [:return [:call [:vec4 :f32]
                [:+ [:* :uv [:call [:vec2 :f32] 2.0 -2.0]]
                 [:call [:vec2 :f32] -1.0 1.0]]
                0.0 1.0]]]]))


(def ^:private pixel-fragment-decls-edn
  [[:var {:group 0 :binding 0} :surface_pixels [:texture-2d :f32]]
   [:fn :surface_fragment [[:position [:vec4 :f32] {:builtin :position}]]
    [[:vec4 :f32] {:location 0}] {:stage :fragment}
    [:return [:call :textureLoad :surface_pixels
              [:call [:vec2 :i32] [:. :position :xy]]
              [:i32 0]]]]])


(def ^:private pixel-blit-module-edn
  (into [:wgsl/module]
        (concat (vertex-decls-edn false)
                pixel-fragment-decls-edn)))


(defn- compute-blit-module-edn
  [output-transfer]
  (into [:wgsl/module
         [:struct :BlitDims
          [[:width :u32]
           [:height :u32]
           [:pad_0 :u32]
           [:pad_1 :u32]]]
         [:var {:group 0 :binding 0 :space :storage :access :read}
          :compute_pixels [:array [:vec4 :f32]]]
         [:var {:group 0 :binding 1 :space :uniform}
          :blit_dims :BlitDims]
         (source/output-transfer-edn output-transfer)]
        (concat (vertex-decls-edn false)
                [[:fn :surface_compute_blit
                  [[:position [:vec4 :f32] {:builtin :position}]]
                  [[:vec4 :f32] {:location 0}] {:stage :fragment}
                  [:let :px :u32 [:call :u32 [:. :position :x]]]
                  [:let :py :u32 [:call :u32 [:. :position :y]]]
                  [:let :idx :u32 [:+ [:* :py [:. :blit_dims :width]] :px]]
                  [:let :rgba [:vec4 :f32] [:nth :compute_pixels :idx]]
                  [:return [:call [:vec4 :f32]
                            [:call :output_rgb [:. :rgba :rgb]]
                            [:. :rgba :a]]]]])))


(defn- emit-wgsl-module
  [module-edn]
  (wgsl/emit module-edn {:library source/srgb-library}))


;; =============================================================================
;; Shared Local Re-Admission & GPU Command Builders
;; =============================================================================

(defn- readmit
  ([definition]
   (readmit definition {}))
  ([definition opts]
   (if (= :admitted (:status definition))
     (let [graph (:graph definition)]
       (uast/admit (when (map? graph)
                     (assoc graph :dao.postgraphics.model/definition (address graph)
                            :version uast/version))
                   opts))
     (uast/admit definition opts))))


(defn- program
  [id source bindings]
  {:dao.nao.wgpu/op :dao.nao.wgpu/program :dao.nao.wgpu/id id
   :dao.nao.wgpu/wgsl source :dao.nao.wgpu/digest (jing/blake3-bytes (text/utf8-encode source))
   :dao.nao.wgpu/bindings bindings :dao.nao.wgpu/vertex []})


(defn- texture
  [id [w h] format usage revision]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :put
   :dao.nao.wgpu/id id :dao.nao.wgpu/kind :texture :dao.nao.wgpu/extent [w h 1]
   :dao.nao.wgpu/format format :dao.nao.wgpu/usage usage :dao.nao.wgpu/next-revision revision})


(defn- render-batch
  "Allocate one offscreen target and publish its exact read reference with the
   normalized commands. The caller supplies a fresh batch ID and request span."
  [{:keys [epoch request-start batch-id generation-start] :or {generation-start 1}}
   size format setup shader fragment bind specialization]
  (if-not (and (word/u32? epoch) (positive-u32? request-start)
               (word/u32? (+ request-start (count setup) 2))
               (positive-u32? generation-start)
               (word/u32? (+ generation-start (count setup)))
               (portable-id? batch-id))
    (refuse :invalid-command-context)
    (let [target [batch-id :output]
          generation (+ generation-start (count setup))
          program-id (:dao.nao.wgpu/id shader)
          draw (cond-> {:program program-id :entry {:vertex "surface_vertex" :fragment fragment}
                        :state {:targets [{:format format}]}
                        :draw {:count 3} :dao.nao.wgpu/stencil-reference 0}
                 (seq bind) (assoc :bind bind)
                 specialization (assoc :specialization-digest specialization))
          pass {:dao.nao.wgpu/op :dao.nao.wgpu/pass
                :dao.nao.wgpu/steps
                [{:kind :render :ops [draw]
                  :colors [{:target {:resource target :generation generation
                                     :dao.nao.wgpu/expected-revision [1 0]
                                     :dao.nao.wgpu/next-revision [2 0]}
                            :load :clear :clear [0 0 0 0] :store :store}]}]}
          commands (mapv (fn [i c]
                           (assoc c :dao.nao.wgpu/epoch epoch
                                  :dao.nao.wgpu/request [(+ request-start i) 0]))
                         (range) (into setup [(texture target size format #{:render-attachment :copy-src} [1 0])
                                              shader pass]))]
      (if (every? command/valid? commands)
        {:status :ok :commands (mapv command/normalize commands)
         :output {:resource target :generation generation :revision [2 0]} :format format}
        (refuse :invalid-command-batch)))))


;; =============================================================================
;; Fragment-Shader `:gui/surface` Contributor Path
;; =============================================================================

(defn- uast-payload
  [{:keys [slot definition pixel-size pins]}]
  {:slot (select-keys (:op/meta slot) [:node-id :surface/kind :surface/data])
   :rect (:rect slot) :definition definition :pixel-size pixel-size
   :semantic (:semantic pins)})


(defn seal-uast-revision
  "Seal a semantic input snapshot for both peers. Pass the authoritative previous
   seal for this slot (nil at creation), and a positive, strictly increasing tick.
   The owner publishes the returned seal ID as the trusted presentation pin."
  [request previous tick]
  (let [payload (uast-payload request)
        identity (select-keys (:slot payload) [:node-id :surface/kind])
        basis (address payload)]
    (cond
      (untrusted-wgsl-input? (:definition request))
      (refuse :untrusted-input)

      (not (and (slot? (:slot request)) (pixel-size? (:pixel-size request)) basis))
      (refuse :invalid-snapshot)

      (and (some? previous)
           (not (and (verified-seal? previous) (= identity (:slot previous)))))
      (refuse :unverified-revision)

      (not (and (positive-u32? tick) (> tick (get previous :tick 0))))
      (refuse :non-monotonic-revision)

      :else
      (let [seal {:slot identity :tick tick :basis basis
                  :previous-id (:id previous) :previous-tick (get previous :tick 0)}]
        {:status :ok :revision (assoc seal :id (seal-id seal))}))))


(defn- verified-uast-revision?
  [{:keys [revision pins] :as request}]
  (and (verified-seal? revision)
       (= (:id revision) (:revision pins))
       (= (:slot revision) (select-keys (:op/meta (:slot request)) [:node-id :surface/kind]))
       (= (:basis revision) (address (uast-payload request)))
       (word/u32? (:previous-tick revision))
       (< (:previous-tick revision) (:tick revision))))


(defn- prepare-uast
  [role {:keys [slot semantic-manifest lowering-manifest definition pixel-size pins] :as request}]
  (cond
    (untrusted-wgsl-input? definition)
    (refuse :untrusted-input)

    (not (and (slot? slot) (pixel-size? pixel-size)))
    (refuse :invalid-slot)

    (not (and (= :semantic (:role semantic-manifest))
              (or (not (contains? semantic-manifest :stage))
                  (= :fragment (:stage semantic-manifest)))
              (= role (:role lowering-manifest))
              (or (not (contains? lowering-manifest :stage))
                  (= :fragment (:stage lowering-manifest)))))
    (refuse :manifest-role)

    (not (and (pinned-manifest? semantic-manifest (:semantic pins))
              (pinned-manifest? lowering-manifest (get pins role))))
    (refuse :unverified-manifest)

    (not (and (= (:surface/kind semantic-manifest) (get-in slot [:op/meta :surface/kind]))
              (= (:semantic pins) (:semantic-id lowering-manifest))))
    (refuse :manifest-mismatch)

    (not (and (string? (:meaning semantic-manifest))
              (seq (:meaning semantic-manifest))
              (positive-u32? (:revision semantic-manifest))
              (positive-u32? (:revision lowering-manifest))
              (#{:linear-srgb :srgb} (:output-color-space semantic-manifest))
              (= :straight (:alpha-mode semantic-manifest))))
    (refuse :manifest-schema)

    (not (verified-uast-revision? request))
    (refuse :unverified-revision)

    :else
    (let [{:keys [status graph key diagnostics] :as admitted} (readmit definition)
          {:keys [inputs outputs fields textures]} graph
          uniforms (filterv :uniform inputs)
          varying (vec (remove :uniform inputs))
          params (get-in slot [:op/meta :surface/data] {})
          output (first outputs)
          deriv-diag (when (and (= :admitted status) (= :software role))
                       (software/derivative-diagnostic graph))]
      (cond
        (not= :admitted status) (refuse :uast-refused {:causes diagnostics})

        (some? deriv-diag)
        (refuse :derivative-unevaluable {:causes [deriv-diag]})

        (not= (address inputs) (address (:input-schema semantic-manifest)))
        (refuse :input-schema-mismatch)

        (not (and (set? (:coverage lowering-manifest))
                  (contains? (:coverage lowering-manifest) (:graph key))
                  (= :fragment (:stage graph))
                  (empty? fields) (empty? textures)
                  (= 1 (count outputs))
                  (= [:vec :f32 4] (:type output))
                  (= :linear-srgb (:domain output))
                  (= [0 1] (:range output))
                  (or (empty? varying)
                      (and (= 1 (count varying))
                           (= [:vec :f32 2] (:type (first varying)))
                           (= :surface/uv (:domain (first varying)))
                           (= [0 1] (:range (first varying)))))
                  (nil? (software/derivative-diagnostic graph))))
        (refuse :uncovered-graph)

        (not (and (map? params) (= (set (keys params)) (set (map :name uniforms)))))
        (refuse :invalid-domain-inputs)

        :else
        {:status :ok :admitted admitted :params params :uv-name (:name (first varying))
         :output-name (:name output) :output-color-space (:output-color-space semantic-manifest)}))))


(defn lower-uast-wgpu
  "Lower a pinned fragment using packed uniforms and optional interpolated
   top-left UVs. Composes the lowered fragment `yang.wgsl` EDN with the
   vertex entry-point EDN into a single `[:wgsl/module ...]` and emits once
   via `yang.wgsl/emit` (zero raw WGSL strings). GPU context supplies :epoch,
   :request-start, a fresh :batch-id, and the next resource :generation-start
   (defaults to 1 for a fresh device)."
  [{:keys [pins revision pixel-size gpu] :as request}]
  (let [{:keys [status admitted params uv-name output-color-space] :as prepared}
        (prepare-uast :wgpu request)]
    (if (not= :ok status)
      prepared
      (let [manifest (:wgpu pins)
            lowered (wgpu-uast/lower-wgsl
                      admitted {:manifest manifest
                                :approved [(get-in admitted [:key :graph]) manifest]
                                :entry :surface_fragment :precision :f32 :features #{}
                                :attribute-signature (mapv (juxt :name :type :uniform)
                                                           (get-in admitted [:graph :inputs]))
                                :output-transfer (if (= :srgb output-color-space) :srgb-unorm :linear)
                                :alpha-mode :straight})]
        (if (not= :ok (:status lowered))
          (refuse :wgsl-refused {:causes (:diagnostics lowered)})
          (let [combined-edn (into [:wgsl/module]
                                   (concat (rest (:wgsl-edn lowered))
                                           (vertex-decls-edn (some? uv-name))))
                emitted (emit-wgsl-module combined-edn)]
            (if (not= :ok (:status emitted))
              (refuse :wgsl-refused {:causes (:diagnostics emitted)})
              (let [target-deriv (uast/target-lowering-record
                                   (assoc (:derivation lowered)
                                          :wgsl-hash (:content-hash emitted)))]
                (if-not (uast/derivation-record? target-deriv)
                  (refuse :invalid-derivation-record)
                  (let [packed (wgpu-uast/pack-uniforms lowered params)]
                    (if (not= :ok (:status packed))
                      (refuse :uniforms-refused {:causes (:diagnostics packed)})
                      (let [{:keys [batch-id generation-start] :or {generation-start 1}} gpu
                            size (:size packed)
                            uniform? (pos? size)
                            uniform [batch-id :uniform]
                            setup (if uniform?
                                    [{:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :put
                                      :dao.nao.wgpu/id uniform :dao.nao.wgpu/kind :buffer
                                      :dao.nao.wgpu/size size :dao.nao.wgpu/usage #{:uniform :copy-dst}
                                      :dao.nao.wgpu/next-revision [1 0]
                                      :dao.nao.wgpu/data (bytes/from-vector (:bytes packed))}]
                                    [])
                            source (:wgsl emitted)
                            shader (program [batch-id :program] source
                                            (if uniform? [[[0 0] :uniform #{:fragment} {:min-size size}]] []))
                            bind (when uniform? {[0 0] {:resource uniform :generation generation-start :revision [1 0]}})
                            result (render-batch gpu pixel-size :rgba8unorm setup shader "surface_fragment"
                                                 bind (get-in lowered [:specialization-key :digest]))]
                        (if (= :ok (:status result))
                          (cond-> (merge {:wgsl source
                                          :content-hash (:content-hash emitted)
                                          :wgsl-edn combined-edn
                                          :specialization-key (:specialization-key lowered)
                                          :layout (:layout lowered)
                                          :bindings (:bindings lowered)
                                          :emitted-bindings (:bindings emitted)
                                          :entry-points (:entry-points emitted)
                                          :derivation target-deriv
                                          :diagnostics []}
                                         result
                                         {:revision revision :manifest-id manifest
                                          :output-color-space output-color-space :alpha-mode :straight})
                            (:source-derivation lowered)
                            (assoc :source-derivation (:source-derivation lowered)))
                          result)))))))))))))


(defn evaluate-uast-software
  "Independently evaluate at top-left, row-major pixel centers via
   `yang.postgraphics.software` (`prepare-visual-program` +
   `evaluate-visual-pixel`). Preserves straight-alpha RGB even when alpha is
   0.0 (matching GPU direct fragment output without source-over compositing
   loss). Refuses derivative-bearing and implicit-LOD shaders statically with
   `:derivative-unevaluable` before any pixel evaluation, and attaches verified
   Stage-1 + Stage-2 software derivation provenance (`:backend :software`,
   omitting `:wgsl-hash`)."
  [{:keys [pins revision pixel-size] :as request}]
  (let [{:keys [status admitted params uv-name output-name output-color-space] :as prepared}
        (prepare-uast :software request)]
    (if (not= :ok status)
      prepared
      (let [[w h] pixel-size
            manifest (:software pins)
            graph-addr (get-in admitted [:key :graph])
            output-transfer (if (= :srgb output-color-space) :srgb-unorm :linear)
            sw-opts {:manifest manifest
                     :lowering manifest
                     :approved [graph-addr manifest]
                     :entry :surface_fragment
                     :expected-stage :fragment
                     :output-transfer output-transfer
                     :alpha-mode :straight}
            prep (software/prepare-visual-program admitted sw-opts)]
        (cond
          (and (not= :ok (:status prep)) (= :derivative-unevaluable (:reason prep)))
          (refuse :derivative-unevaluable {:causes (:diagnostics prep)})

          (not= :ok (:status prep))
          (refuse :software-evaluation-refused {:cause (:reason prep) :causes (:diagnostics prep)})

          :else
          (let [n (* w h)
                eval-res
                (loop [i 0
                       acc []]
                  (if (= i n)
                    {:status :ok :pixels acc}
                    (let [uv [(/ (+ (double (mod i w)) 0.5) (double w))
                              (/ (+ (double (quot i w)) 0.5) (double h))]
                          p (cond-> params uv-name (assoc uv-name uv))
                          px (software/evaluate-visual-pixel prep {:params p} sw-opts)]
                      (if (not= :ok (:status px))
                        px
                        (recur (inc i) (conj acc (get-in px [:outputs output-name])))))))]
            (if (not= :ok (:status eval-res))
              (if (= :derivative-unevaluable (:reason eval-res))
                (refuse :derivative-unevaluable {:causes (:diagnostics eval-res)})
                (refuse :software-evaluation-refused {:cause (:reason eval-res)
                                                      :causes (:diagnostics eval-res)}))
              {:status :ok
               :pixels (:pixels eval-res)
               :revision revision
               :pixel-size pixel-size
               :manifest-id manifest
               :output-color-space output-color-space
               :alpha-mode :straight
               :specialization-key (:specialization-key prep)
               :source-derivation (:source-derivation prep)
               :derivation (:derivation prep)})))))))


(defn verify-sdr-parity
  "Strict v11 §9 frame probe, using normalized SDR RGBA inputs with matched
   transfer and straight alpha. Permit two encoded RGB code values and require
   identical encoded alpha. Return the max delta in code values and SDR units."
  [reference oracle]
  (let [sdr? #(and (finite? %) (<= 0 % 1))
        tier :sdr-strict
        valid? (and (vector? reference) (vector? oracle) (seq reference)
                    (= (count reference) (count oracle))
                    (every? #(tuple? 4 sdr? %) reference)
                    (every? #(tuple? 4 sdr? %) oracle))]
    (if-not valid?
      (merge (refuse :invalid-sdr-samples) {:tier tier :max-channel-delta nil})
      (let [quantize #(math/mfloor (+ (* 255 %) 0.5))
            [max-delta max-alpha]
            (reduce (fn [[rgb-max alpha-max] [a b]]
                      (let [[r g blue alpha] (mapv #(math/mabs (- (quantize %1) (quantize %2))) a b)]
                        [(max rgb-max r g blue) (max alpha-max alpha)]))
                    [0 0] (map vector reference oracle))
            report {:tier tier :max-channel-delta (/ (double (max max-delta max-alpha)) 255.0)
                    :max-rgb-8bit-delta max-delta :max-alpha-8bit-delta max-alpha}]
        (merge report (if (and (<= max-delta 2) (zero? max-alpha))
                        {:status :ok}
                        (refuse :sdr-parity)))))))


;; =============================================================================
;; Sealed `[field-id tick]` Pixel Buffer Assembly
;; =============================================================================

(def ^:private encodings #{:rgba8unorm :rgba8unorm-srgb})


(defn- pixel-bytes?
  [data expected]
  (and (vector? data) (= expected (count data))
       (every? #(and (word/u32? %) (<= % 255)) data)))


(defn- byte-count
  [[w h]]
  (* 4 w h))


(defn- buffer-seal-id
  [{:keys [pixels] :as buffer}]
  (address (-> buffer
               (dissoc :pixels :id)
               (assoc :pixel-digest (jing/blake3-bytes (bytes/from-vector pixels))))))


(defn- sealed-buffer?
  [{:keys [id field-id owner-id tick revision pixel-size encoding pixels] :as buffer}]
  (and (map? buffer)
       (portable-id? field-id) (portable-id? owner-id) (positive-u32? tick)
       (= revision [field-id tick]) (pixel-size? pixel-size) (encodings encoding)
       (pixel-bytes? pixels (byte-count pixel-size))
       (some? id) (= id (buffer-seal-id buffer))))


(defn- seal-buffer
  [buffer]
  {:status :ok :buffer (assoc buffer :id (buffer-seal-id buffer))})


(defn create-pixel-buffer
  "Create the first immutable seal for an owner and field. Pixels are a vector
   of unsigned RGBA bytes in row order. The field tick tracks the sealed
   snapshot independently of a GPU texture's resource revision."
  [{:keys [field-id owner-id tick pixel-size encoding pixels]}]
  (cond
    (not (and (portable-id? field-id) (portable-id? owner-id) (positive-u32? tick)
              (pixel-size? pixel-size) (encodings encoding)))
    (refuse :invalid-pixel-buffer)

    (not (pixel-bytes? pixels (byte-count pixel-size)))
    (refuse :invalid-pixel-bytes)

    :else
    (seal-buffer {:field-id field-id :owner-id owner-id :tick tick :revision [field-id tick]
                  :previous-id nil :pixel-size pixel-size :encoding encoding :pixels pixels})))


(defn- rect-within?
  [[w h] rect]
  (and (tuple? 4 word/u32? rect)
       (let [[x y rw rh] rect]
         (and (pos? rw) (pos? rh) (<= (+ x rw) w) (<= (+ y rh) h)))))


(defn- pixel-offset
  [width x y]
  (* 4 (+ x (* width y))))


(defn- apply-dirty-rect
  [width buffer {:keys [rect pixels]}]
  (let [[x y rw rh] rect]
    (reduce (fn [result row]
              (let [dst (pixel-offset width x (+ y row))
                    src (pixel-offset rw 0 row)]
                (reduce (fn [data i] (assoc data (+ dst i) (nth pixels (+ src i))))
                        result (range (* 4 rw)))))
            buffer (range rh))))


(defn seal-pixel-buffer-tick
  "Advance the caller-owned current head. Supply :owner-id, :tick, and
   :expected-id from that head, plus either full :pixels or a vector of
   :dirty-rects ({:rect [x y width height] :pixels bytes}). Later patches
   win on overlaps. All patches are validated before assembly."
  [{:keys [field-id pixel-size] :as buffer}
   {:keys [owner-id tick expected-id pixels dirty-rects] :as update-request}]
  (cond
    (not (sealed-buffer? buffer)) (refuse :unverified-pixel-buffer)
    (not= owner-id (:owner-id buffer)) (refuse :wrong-owner)
    (not= expected-id (:id buffer)) (refuse :stale-revision)
    (not (and (positive-u32? tick) (> tick (:tick buffer)))) (refuse :non-monotonic-revision)

    (= (contains? update-request :pixels) (contains? update-request :dirty-rects))
    (refuse :invalid-pixel-update)

    (and (contains? update-request :pixels) (not (pixel-bytes? pixels (byte-count pixel-size))))
    (refuse :invalid-pixel-bytes)

    (and (contains? update-request :dirty-rects)
         (not (and (vector? dirty-rects)
                   (every? (fn [{:keys [rect pixels]}]
                             (and (rect-within? pixel-size rect)
                                  (pixel-bytes? pixels (byte-count (subvec rect 2)))))
                           dirty-rects))))
    (refuse :invalid-dirty-rects)

    :else
    (seal-buffer (assoc buffer :tick tick :revision [field-id tick] :previous-id (:id buffer)
                        :pixels (or pixels (reduce (partial apply-dirty-rect (first pixel-size))
                                                   (:pixels buffer) dirty-rects))))))


(defn- texel-rgba
  [{:keys [pixels pixel-size encoding]} x y]
  (let [offset (pixel-offset (first pixel-size) x y)
        rgba (mapv #(/ % 255.0) (subvec pixels offset (+ offset 4)))]
    (if (= :rgba8unorm-srgb encoding)
      (raster/srgb->linear rgba)
      rgba)))


(defn assemble-pixel-buffer-frame
  "Assemble one sealed revision for a compiled slot. The GPU batch uploads
   a complete texture snapshot and copies it through a native-size draw using
   a `yang.wgsl`-emitted blit shader (zero raw WGSL strings).
   Software pixels are independent, straight, linear RGBA texel reads."
  [{:keys [pixel-size pixels encoding revision id] :as buffer}
   {:keys [slot expected-id gpu]}]
  (cond
    (not (slot? slot)) (refuse :invalid-slot)
    (not (sealed-buffer? buffer)) (refuse :unverified-pixel-buffer)
    (not= expected-id id) (refuse :stale-revision)
    :else
    (let [emitted (emit-wgsl-module pixel-blit-module-edn)]
      (if (not= :ok (:status emitted))
        (refuse :wgsl-refused {:causes (:diagnostics emitted)})
        (let [[w h] pixel-size
              texture-id [(:batch-id gpu) :pixels]
              upload (assoc (texture texture-id pixel-size encoding #{:sampled :copy-dst} [1 0])
                            :dao.nao.wgpu/layout {:bytes-per-row (* 4 w) :rows-per-image h}
                            :dao.nao.wgpu/data (bytes/from-vector pixels))
              shader (program [(:batch-id gpu) :program] (:wgsl emitted)
                              [[[0 0] :texture #{:fragment} {:sample :float :dim :2d}]])
              bind {[0 0] {:resource texture-id :generation (get gpu :generation-start 1) :revision [1 0]}}
              batch (render-batch gpu pixel-size encoding [upload] shader "surface_fragment" bind nil)]
          (if (= :ok (:status batch))
            (assoc batch :revision revision :seal-id id :node-id (get-in slot [:op/meta :node-id])
                   :pixel-size pixel-size
                   :wgsl (:wgsl emitted)
                   :content-hash (:content-hash emitted)
                   :software-pixels (mapv #(texel-rgba buffer (mod % w) (quot % w)) (range (* w h))))
            batch))))))


;; =============================================================================
;; Compute-Generated `[field-id tick]` Buffer Contributor Path (`wgsl-7`)
;; =============================================================================

(defn- compute-owner-id
  [{:keys [owner-id slot]}]
  (or owner-id (get-in slot [:op/meta :node-id])))


(defn- compute-workgroup-size
  [{:keys [workgroup-size]}]
  (if (some? workgroup-size) workgroup-size default-compute-workgroup-size))


(defn- request-previous-buffer-seal-id
  [{:keys [previous-buffer-seal-id previous-buffer]}]
  (or previous-buffer-seal-id
      (when (map? previous-buffer) (:id previous-buffer))))


(defn- compute-payload
  [{:keys [field-id slot definition pixel-size pins count-param] :as request}]
  (let [prev-buf-seal-id (request-previous-buffer-seal-id request)]
    (cond-> {:field-id field-id
             :owner-id (compute-owner-id request)
             :slot (select-keys (:op/meta slot) [:node-id :surface/kind :surface/data])
             :rect (:rect slot)
             :definition definition
             :pixel-size pixel-size
             :workgroup-size (compute-workgroup-size request)
             :semantic (:semantic pins)}
      (some? count-param) (assoc :count-param count-param)
      (some? prev-buf-seal-id) (assoc :previous-buffer-seal-id prev-buf-seal-id))))


(defn- compute-dispatch-x
  [[w h] workgroup-size]
  (let [n (* w h)
        wg-x (nth workgroup-size 0)]
    (quot (+ n (dec wg-x)) wg-x)))


(defn seal-compute-surface-revision
  "Seal a `[field-id tick]` compute-generated surface snapshot for both peers.
   Binds `:field-id`, single-owner `:owner-id` (defaults to slot `:node-id`),
   strictly monotonic `:tick`, `:slot`, `:pixel-size`, `:definition`,
   `:semantic` pin, optional `:count-param` (must match `(* w h)`), optional
   `:previous-buffer-seal-id` (from `:previous-buffer-seal-id` or `:previous-buffer`),
   and `:workgroup-size` (default `[64 1 1]`).
   Rejects untrusted raw WGSL/EDN, mismatched `[field-id slot owner-id]`,
   unverified previous seals/buffers, invalid workgroup bounds, count mismatches,
   and non-monotonic ticks."
  [request previous tick]
  (let [field-id (:field-id request)
        owner-id (compute-owner-id request)
        wg (compute-workgroup-size request)
        count-param (:count-param request)
        pixel-size (:pixel-size request)
        prev-buf (:previous-buffer request)
        explicit-prev-seal (:previous-buffer-seal-id request)
        prev-buf-seal-id (request-previous-buffer-seal-id request)
        payload (compute-payload request)
        identity (select-keys (:slot payload) [:node-id :surface/kind])
        basis (address payload)]
    (cond
      (untrusted-wgsl-input? (:definition request))
      (refuse :untrusted-input)

      (not (valid-workgroup-size? wg))
      (refuse :invalid-workgroup-size {:workgroup-size wg})

      (not (and (portable-id? field-id) (portable-id? owner-id)
                (slot? (:slot request)) (compute-pixel-size? pixel-size)
                basis))
      (refuse :invalid-snapshot)

      (and (some? prev-buf) (not (sealed-buffer? prev-buf)))
      (refuse :unverified-pixel-buffer)

      (and (some? prev-buf) (some? explicit-prev-seal)
           (not= explicit-prev-seal (:id prev-buf)))
      (refuse :stale-revision {:expected-previous-buffer-seal-id explicit-prev-seal
                               :observed-previous-buffer-seal-id (:id prev-buf)})

      (and (some? prev-buf-seal-id) (not (world/content-address? prev-buf-seal-id)))
      (refuse :unverified-pixel-buffer {:previous-buffer-seal-id prev-buf-seal-id})

      (and (some? count-param)
           (let [expected (* (first pixel-size) (second pixel-size))
                 observed (get-in (:slot request) [:op/meta :surface/data count-param])]
             (not (and (keyword? count-param)
                       (integer/exact-integer? observed)
                       (= expected observed)))))
      (refuse :count-mismatch {:count-param count-param
                               :expected (* (first pixel-size) (second pixel-size))
                               :observed (get-in (:slot request) [:op/meta :surface/data count-param])})

      (and (some? previous)
           (not (and (verified-seal? previous)
                     (= :compute-surface (:kind previous)))))
      (refuse :unverified-revision)

      (and (some? previous) (not= owner-id (:owner-id previous)))
      (refuse :wrong-owner)

      (and (some? previous)
           (or (not= field-id (:field-id previous))
               (not= identity (:slot previous))))
      (refuse :field-mismatch)

      (not (and (positive-u32? tick) (> tick (get previous :tick 0))))
      (refuse :non-monotonic-revision)

      :else
      (let [seal (cond-> {:kind :compute-surface
                          :field-id field-id
                          :owner-id owner-id
                          :slot identity
                          :tick tick
                          :revision [field-id tick]
                          :workgroup-size wg
                          :basis basis
                          :previous-id (:id previous)
                          :previous-tick (get previous :tick 0)}
                   (some? prev-buf-seal-id)
                   (assoc :previous-buffer-seal-id prev-buf-seal-id))]
        {:status :ok :revision (assoc seal :id (seal-id seal))}))))


(defn- verified-compute-revision?
  [{:keys [field-id revision pins] :as request}]
  (and (verified-seal? revision)
       (= :compute-surface (:kind revision))
       (= (:id revision) (:revision pins))
       (= (:field-id revision) field-id)
       (= (:owner-id revision) (compute-owner-id request))
       (= (:revision revision) [field-id (:tick revision)])
       (= (:slot revision) (select-keys (:op/meta (:slot request)) [:node-id :surface/kind]))
       (= (:workgroup-size revision) (compute-workgroup-size request))
       (= (:previous-buffer-seal-id revision) (request-previous-buffer-seal-id request))
       (= (:basis revision) (address (compute-payload request)))
       (word/u32? (:previous-tick revision))
       (< (:previous-tick revision) (:tick revision))))


(defn- compute-manifest-role-ok?
  [role lowering-manifest]
  (let [mrole (:role lowering-manifest)
        mstage (:stage lowering-manifest)]
    (and (case role
           :wgpu (contains? #{:wgpu :compute-wgpu} mrole)
           :software (contains? #{:software :compute-software} mrole)
           false)
         (or (nil? mstage) (= :compute mstage)))))


(defn- compute-pin-for-role
  [role pins]
  (case role
    :wgpu (or (:wgpu pins) (:compute-wgpu pins))
    :software (or (:software pins) (:compute-software pins))
    nil))


(defn- prepare-compute-surface
  [role {:keys [field-id slot semantic-manifest lowering-manifest definition pixel-size pins count-param] :as request}]
  (let [wg (compute-workgroup-size request)
        manifest-pin (compute-pin-for-role role pins)]
    (cond
      (untrusted-wgsl-input? definition)
      (refuse :untrusted-input)

      (not (valid-workgroup-size? wg))
      (refuse :invalid-workgroup-size {:workgroup-size wg})

      (not (and (portable-id? field-id) (portable-id? (compute-owner-id request))
                (slot? slot) (compute-pixel-size? pixel-size)))
      (refuse :invalid-slot)

      (> (compute-dispatch-x pixel-size wg) max-compute-dispatch-x)
      (refuse :dispatch-limit-exceeded {:dispatch-x (compute-dispatch-x pixel-size wg)
                                        :limit max-compute-dispatch-x})

      (not (and (= :semantic (:role semantic-manifest))
                (or (not (contains? semantic-manifest :stage))
                    (= :compute (:stage semantic-manifest)))
                (compute-manifest-role-ok? role lowering-manifest)))
      (refuse :manifest-role)

      (not (and (pinned-manifest? semantic-manifest (:semantic pins))
                (pinned-manifest? lowering-manifest manifest-pin)))
      (refuse :unverified-manifest)

      (not (and (= (:surface/kind semantic-manifest) (get-in slot [:op/meta :surface/kind]))
                (= (:semantic pins) (:semantic-id lowering-manifest))))
      (refuse :manifest-mismatch)

      (not (and (string? (:meaning semantic-manifest))
                (seq (:meaning semantic-manifest))
                (positive-u32? (:revision semantic-manifest))
                (positive-u32? (:revision lowering-manifest))
                (#{:linear-srgb :srgb} (:output-color-space semantic-manifest))
                (= :straight (:alpha-mode semantic-manifest))))
      (refuse :manifest-schema)

      (not (verified-compute-revision? request))
      (refuse :unverified-revision)

      :else
      (let [{:keys [status graph key diagnostics] :as admitted} (readmit definition {:stage :compute})
            {:keys [inputs outputs fields textures]} graph
            uniforms (filterv :uniform inputs)
            non-uniform (vec (remove :uniform inputs))
            params (get-in slot [:op/meta :surface/data] {})
            output (first outputs)
            index-input (first non-uniform)
            pixel-count (* (first pixel-size) (second pixel-size))
            count-input (when (some? count-param)
                          (first (filter #(= count-param (:name %)) uniforms)))]
        (cond
          (not= :admitted status) (refuse :uast-refused {:causes diagnostics})

          (not= (address inputs) (address (:input-schema semantic-manifest)))
          (refuse :input-schema-mismatch)

          (not (and (set? (:coverage lowering-manifest))
                    (contains? (:coverage lowering-manifest) (:graph key))
                    (= :compute (:stage graph))
                    (empty? fields) (empty? textures)
                    (= 1 (count outputs))
                    (= [:vec :f32 4] (:type output))
                    (= :linear-srgb (:domain output))
                    (= [0 1] (:range output))
                    (or (empty? non-uniform)
                        (and (= 1 (count non-uniform))
                             (contains? #{:u32 :i32} (:type index-input))))
                    (nil? (software/derivative-diagnostic graph))))
          (refuse :uncovered-graph)

          (not (and (map? params) (= (set (keys params)) (set (map :name uniforms)))))
          (refuse :invalid-domain-inputs)

          (and (some? count-param)
               (not (and (some? count-input)
                         (contains? #{:u32 :i32} (:type count-input))
                         (integer/exact-integer? (get params count-param))
                         (= pixel-count (get params count-param)))))
          (refuse :count-mismatch {:count-param count-param
                                   :expected pixel-count
                                   :observed (get params count-param)})

          :else
          {:status :ok
           :admitted admitted
           :params params
           :index-name (:name index-input)
           :output-name (:name output)
           :output-color-space (:output-color-space semantic-manifest)
           :workgroup-size wg
           :manifest-pin manifest-pin
           :field-id field-id
           :owner-id (compute-owner-id request)})))))


(defn- compute-render-batch
  "Build normalized `dao.nao.wgpu` commands (zero host ABI changes) that:
   1. Allocate optional compute uniform buffer, compute pixel storage buffer,
      blit dimensions uniform buffer, and `:rgba8unorm` surface target texture.
   2. Install the `wgpu-uast` compute program and `yang.wgsl`-emitted blit
      program.
   3. Submit a single normalized `:dao.nao.wgpu/pass` with a `:compute` step
      writing `[batch-id :compute-pixels]` (`[1 0]` -> `[2 0]`) followed by a
      `:render` step blitting `[2 0]` onto `[batch-id :output]` (`[1 0]` -> `[2 0]`)."
  [{:keys [epoch request-start batch-id generation-start] :or {generation-start 1}}
   [w h :as size]
   {:keys [compiled packed blit-emitted workgroup-size]}]
  (let [n (* w h)
        dispatch-x (compute-dispatch-x size workgroup-size)
        dispatch [dispatch-x 1 1]
        uniform-size (:size packed)
        uniform? (pos? uniform-size)
        pixel-buf-size (* 16 n)
        num-resources (if uniform? 4 3)
        num-commands (+ num-resources 3)]
    (cond
      (> dispatch-x max-compute-dispatch-x)
      (refuse :dispatch-limit-exceeded {:dispatch-x dispatch-x :limit max-compute-dispatch-x})

      (not (and (word/u32? epoch)
                (positive-u32? request-start)
                (word/u32? (+ request-start num-commands))
                (positive-u32? generation-start)
                (word/u32? (+ generation-start num-resources))
                (portable-id? batch-id)))
      (refuse :invalid-command-context)

      :else
      (let [uniform-id [batch-id :uniform]
            compute-buf-id [batch-id :compute-pixels]
            blit-dims-id [batch-id :blit-dims]
            target-id [batch-id :output]
            g-uniform (when uniform? generation-start)
            g-buf (+ generation-start (if uniform? 1 0))
            g-dims (+ g-buf 1)
            g-target (+ g-dims 1)
            dims-bytes (into (u32->le-bytes w)
                             (into (u32->le-bytes h)
                                   [0 0 0 0 0 0 0 0]))
            resources
            (cond-> []
              uniform?
              (conj {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :put
                     :dao.nao.wgpu/id uniform-id :dao.nao.wgpu/kind :buffer
                     :dao.nao.wgpu/size uniform-size :dao.nao.wgpu/usage #{:uniform :copy-dst}
                     :dao.nao.wgpu/next-revision [1 0]
                     :dao.nao.wgpu/data (bytes/from-vector (:bytes packed))})
              true
              (conj {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :put
                     :dao.nao.wgpu/id compute-buf-id :dao.nao.wgpu/kind :buffer
                     :dao.nao.wgpu/size pixel-buf-size :dao.nao.wgpu/usage #{:storage :copy-src}
                     :dao.nao.wgpu/next-revision [1 0]}
                    {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :put
                     :dao.nao.wgpu/id blit-dims-id :dao.nao.wgpu/kind :buffer
                     :dao.nao.wgpu/size 16 :dao.nao.wgpu/usage #{:uniform :copy-dst}
                     :dao.nao.wgpu/next-revision [1 0]
                     :dao.nao.wgpu/data (bytes/from-vector dims-bytes)}
                    (texture target-id size :rgba8unorm #{:render-attachment :copy-src} [1 0])))
            comp-bindings
            (mapv (fn [{:keys [group binding kind]}]
                    (case kind
                      :uniform [[group binding] :uniform #{:compute} {:min-size uniform-size}]
                      :storage [[group binding] :storage #{:compute} {:min-size pixel-buf-size}]
                      [[group binding] kind #{:compute} {}]))
                  (:bindings compiled))
            comp-bind-map
            (reduce (fn [m {:keys [group binding kind]}]
                      (case kind
                        :uniform
                        (assoc m [group binding]
                               {:resource uniform-id :generation g-uniform :revision [1 0]})
                        :storage
                        (assoc m [group binding]
                               {:resource compute-buf-id :generation g-buf
                                :dao.nao.wgpu/expected-revision [1 0]
                                :dao.nao.wgpu/next-revision [2 0]})
                        m))
                    {}
                    (:bindings compiled))
            comp-prog (program [batch-id :compute-program] (:wgsl compiled) comp-bindings)
            blit-prog (program [batch-id :blit-program] (:wgsl blit-emitted)
                               [[[0 0] :read-only-storage #{:fragment} {}]
                                [[0 1] :uniform #{:fragment} {:min-size 16}]])
            compute-op {:program (:dao.nao.wgpu/id comp-prog)
                        :entry "surface_compute"
                        :dispatch dispatch
                        :bind comp-bind-map
                        :specialization-digest (get-in compiled [:specialization-key :digest])}
            blit-draw {:program (:dao.nao.wgpu/id blit-prog)
                       :entry {:vertex "surface_vertex" :fragment "surface_compute_blit"}
                       :state {:targets [{:format :rgba8unorm}]}
                       :draw {:count 3}
                       :dao.nao.wgpu/stencil-reference 0
                       :bind {[0 0] {:resource compute-buf-id :generation g-buf :revision [2 0]}
                              [0 1] {:resource blit-dims-id :generation g-dims :revision [1 0]}}}
            pass {:dao.nao.wgpu/op :dao.nao.wgpu/pass
                  :dao.nao.wgpu/steps
                  [{:kind :compute :ops [compute-op]}
                   {:kind :render :ops [blit-draw]
                    :colors [{:target {:resource target-id :generation g-target
                                       :dao.nao.wgpu/expected-revision [1 0]
                                       :dao.nao.wgpu/next-revision [2 0]}
                              :load :clear :clear [0 0 0 0] :store :store}]}]}
            raw-commands (conj resources comp-prog blit-prog pass)
            commands (mapv (fn [i c]
                             (assoc c :dao.nao.wgpu/epoch epoch
                                    :dao.nao.wgpu/request [(+ request-start i) 0]))
                           (range) raw-commands)]
        (if (every? command/valid? commands)
          (let [normalized (mapv command/normalize commands)
                norm-comp-prog (nth normalized num-resources)
                norm-blit-prog (nth normalized (inc num-resources))
                output {:resource target-id :generation g-target :revision [2 0]}
                compute-buffer {:resource compute-buf-id :generation g-buf :revision [2 0]}]
            {:status :ok
             :commands normalized
             :batch {:commands normalized
                     :output output
                     :compute-buffer compute-buffer
                     :format :rgba8unorm
                     :dispatch dispatch}
             :program norm-comp-prog
             :blit-program norm-blit-prog
             :output output
             :compute-buffer compute-buffer
             :format :rgba8unorm
             :dispatch dispatch})
          (refuse :invalid-command-batch))))))


(defn lower-compute-surface-wgpu
  "Lower a pinned compute-generated `[field-id tick]` `:gui/surface` contributor
   through `wgpu-uast/compile-wgsl` (`:stage :compute`, 1D workgroup `[X 1 1]`
   with `1 <= X <= 256`) and emit a normalized `dao.nao.wgpu` command batch
   (zero host ABI changes) that runs the compute kernel and blits the generated
   pixel buffer onto the `:gui/surface` target via a `yang.wgsl`-emitted blit
   shader."
  [{:keys [revision pixel-size gpu count-param] :as request}]
  (let [{:keys [status admitted params index-name output-color-space
                workgroup-size manifest-pin field-id] :as prepared}
        (prepare-compute-surface :wgpu request)]
    (if (not= :ok status)
      prepared
      (let [[w h] pixel-size
            n (* w h)
            basis (cond-> {:manifest manifest-pin
                           :approved [(get-in admitted [:key :graph]) manifest-pin]
                           :entry :surface_compute
                           :stage :compute
                           :precision :f32
                           :features #{}
                           :attribute-signature (mapv (juxt :name :type :uniform)
                                                      (get-in admitted [:graph :inputs]))
                           :binding-realization :packed-uniform-v1
                           :workgroup-size workgroup-size}
                    (some? index-name) (assoc :index-param index-name)
                    (some? count-param) (assoc :count-param count-param)
                    (nil? count-param) (assoc :output-length n))
            compiled (wgpu-uast/compile-wgsl admitted basis)]
        (if (not= :ok (:status compiled))
          (refuse :wgsl-refused {:causes (:diagnostics compiled)})
          (let [packed (wgpu-uast/pack-uniforms compiled params)]
            (if (not= :ok (:status packed))
              (refuse :uniforms-refused {:causes (:diagnostics packed)})
              (let [output-transfer (if (= :srgb output-color-space) :srgb-unorm :linear)
                    blit-emitted (emit-wgsl-module (compute-blit-module-edn output-transfer))]
                (if (not= :ok (:status blit-emitted))
                  (refuse :wgsl-refused {:causes (:diagnostics blit-emitted)})
                  (let [batch-res (compute-render-batch gpu pixel-size
                                                        {:compiled compiled
                                                         :packed packed
                                                         :blit-emitted blit-emitted
                                                         :workgroup-size workgroup-size})]
                    (if (not= :ok (:status batch-res))
                      batch-res
                      (cond-> (merge {:status :ok
                                      :wgsl (:wgsl compiled)
                                      :content-hash (:content-hash compiled)
                                      :blit-wgsl (:wgsl blit-emitted)
                                      :blit-content-hash (:content-hash blit-emitted)
                                      :specialization-key (:specialization-key compiled)
                                      :layout (:layout compiled)
                                      :bindings (:bindings compiled)
                                      :derivation (:derivation compiled)
                                      :revision revision
                                      :field-id field-id
                                      :tick (:tick revision)
                                      :field-revision [field-id (:tick revision)]
                                      :pixel-size pixel-size
                                      :workgroup-size workgroup-size
                                      :manifest-id manifest-pin
                                      :output-color-space output-color-space
                                      :alpha-mode :straight}
                                     batch-res)
                        (:source-derivation compiled)
                        (assoc :source-derivation (:source-derivation compiled))))))))))))))


(defn- rgba-floats->u8-bytes
  [pixels]
  (let [quantize (fn [c]
                   (let [q (math/mfloor (+ (* 255.0 (shade/clamp01 c)) 0.5))]
                     (max 0 (min 255 q))))]
    (reduce (fn [acc rgba]
              (-> acc
                  (conj (quantize (nth rgba 0)))
                  (conj (quantize (nth rgba 1)))
                  (conj (quantize (nth rgba 2)))
                  (conj (quantize (nth rgba 3)))))
            []
            pixels)))


(defn- validate-previous-compute-buffer
  [previous-buffer {:keys [field-id owner-id pixel-size encoding revision]}]
  (let [expected-seal-id (:previous-buffer-seal-id revision)]
    (cond
      (not (sealed-buffer? previous-buffer))
      (refuse :unverified-pixel-buffer)

      (or (nil? expected-seal-id)
          (not= expected-seal-id (:id previous-buffer)))
      (refuse :stale-revision {:expected-previous-buffer-seal-id expected-seal-id
                               :observed-previous-buffer-seal-id (:id previous-buffer)})

      (not= field-id (:field-id previous-buffer))
      (refuse :field-mismatch {:expected field-id :observed (:field-id previous-buffer)})

      (not= owner-id (:owner-id previous-buffer))
      (refuse :wrong-owner {:expected owner-id :observed (:owner-id previous-buffer)})

      (not= pixel-size (:pixel-size previous-buffer))
      (refuse :pixel-size-mismatch {:expected pixel-size :observed (:pixel-size previous-buffer)})

      (not= encoding (:encoding previous-buffer))
      (refuse :encoding-mismatch {:expected encoding :observed (:encoding previous-buffer)})

      (not (> (:tick revision) (:tick previous-buffer)))
      (refuse :non-monotonic-revision)

      (not= (:previous-tick revision) (:tick previous-buffer))
      (refuse :stale-revision {:expected-previous-tick (:previous-tick revision)
                               :observed-previous-tick (:tick previous-buffer)})

      :else {:status :ok})))


(defn evaluate-compute-surface-software
  "Independently evaluate a compute-generated `[field-id tick]` `:gui/surface`
   definition via `yang.postgraphics.software/evaluate-visual-compute` across
   all `(* w h)` elements, applying the declared output transfer, quantizing
   to RGBA8 bytes, sealing the resulting `[field-id tick]` pixel buffer (advancing
   `:previous-buffer` if provided after verifying field, owner, pixel-size,
   encoding, and revision continuity), and attaching verified Stage-1 + Stage-2
   software derivation provenance (`:backend :software`, omitting `:wgsl-hash`)."
  [{:keys [revision pixel-size previous-buffer] :as request}]
  (let [{:keys [status admitted params index-name output-name output-color-space
                workgroup-size manifest-pin field-id owner-id] :as prepared}
        (prepare-compute-surface :software request)]
    (if (not= :ok status)
      prepared
      (let [encoding (if (= :srgb output-color-space) :rgba8unorm-srgb :rgba8unorm)
            prev-check (when (some? previous-buffer)
                         (validate-previous-compute-buffer
                           previous-buffer {:field-id field-id
                                            :owner-id owner-id
                                            :pixel-size pixel-size
                                            :encoding encoding
                                            :revision revision}))]
        (if (and prev-check (not= :ok (:status prev-check)))
          prev-check
          (let [[w h] pixel-size
                n (* w h)
                output-transfer (if (= :srgb output-color-space) :srgb-unorm :linear)
                dispatch (cond-> {:count n :params params}
                           (some? index-name) (assoc :index-param index-name))
                sw-opts {:manifest manifest-pin
                         :lowering manifest-pin
                         :approved [(get-in admitted [:key :graph]) manifest-pin]
                         :entry :surface_compute
                         :expected-stage :compute
                         :output-transfer output-transfer
                         :alpha-mode :straight}
                computed (software/evaluate-visual-compute admitted dispatch sw-opts)]
            (if (not= :ok (:status computed))
              (if (= :derivative-unevaluable (:reason computed))
                (refuse :derivative-unevaluable {:causes (:diagnostics computed)})
                (refuse :software-evaluation-refused {:cause (:reason computed)
                                                      :causes (:diagnostics computed)}))
              (let [raw-pixels (get-in computed [:outputs output-name])
                    pixels (if (= :srgb output-color-space)
                             (mapv #(shade/apply-output-transfer % :srgb-unorm :straight) raw-pixels)
                             raw-pixels)
                    rgba8-bytes (rgba-floats->u8-bytes pixels)
                    sealed-buf (if (some? previous-buffer)
                                 (seal-pixel-buffer-tick previous-buffer
                                                         {:owner-id owner-id
                                                          :tick (:tick revision)
                                                          :expected-id (:id previous-buffer)
                                                          :pixels rgba8-bytes})
                                 (create-pixel-buffer {:field-id field-id
                                                       :owner-id owner-id
                                                       :tick (:tick revision)
                                                       :pixel-size pixel-size
                                                       :encoding encoding
                                                       :pixels rgba8-bytes}))]
                (if (not= :ok (:status sealed-buf))
                  sealed-buf
                  {:status :ok
                   :pixels pixels
                   :rgba8-bytes rgba8-bytes
                   :buffer (:buffer sealed-buf)
                   :revision revision
                   :field-id field-id
                   :tick (:tick revision)
                   :field-revision [field-id (:tick revision)]
                   :pixel-size pixel-size
                   :workgroup-size workgroup-size
                   :manifest-id manifest-pin
                   :output-color-space output-color-space
                   :alpha-mode :straight
                   :specialization-key (:specialization-key computed)
                   :source-derivation (:source-derivation computed)
                   :derivation (:derivation computed)})))))))))


;; =============================================================================
;; Pure Surface Revision Custody, Lease Retirement & Delayed-Reader Recovery
;; =============================================================================

(defn- valid-custody?
  [custody]
  (and (map? custody)
       (portable-id? (:field-id custody))
       (portable-id? (:owner-id custody))
       (positive-u32? (:current-tick custody))
       (= (:current-revision custody) [(:field-id custody) (:current-tick custody)])
       (map? (:revisions custody))
       (map? (:leases custody))
       (set? (:retired custody))
       (let [cur (get (:revisions custody) (:current-revision custody))]
         (and (sealed-buffer? cur)
              (= (:id cur) (:current-id custody))
              (= (:field-id cur) (:field-id custody))
              (= (:owner-id cur) (:owner-id custody))))))


(defn- delayed-reader-refusal
  [custody reason requested-revision extra]
  (refuse reason
          (merge {:recovery :delayed-reader-recovery
                  :requested-revision requested-revision
                  :authoritative-revision (:current-revision custody)
                  :authoritative-seal-id (:current-id custody)
                  :authoritative-tick (:current-tick custody)}
                 extra)))


(defn create-surface-custody
  "Initialize pure single-owner custody for a sealed `[field-id tick]` surface
   pixel buffer (from `create-pixel-buffer`, `seal-pixel-buffer-tick`, or
   `evaluate-compute-surface-software`). Optional `{:slot slot}` pins the
   authoritative `:gui/surface` slot identity."
  ([sealed-buffer]
   (create-surface-custody sealed-buffer {}))
  ([sealed-buffer {:keys [slot]}]
   (cond
     (not (sealed-buffer? sealed-buffer))
     (refuse :unverified-pixel-buffer)

     (and (some? slot) (not (slot? slot)))
     (refuse :invalid-slot)

     :else
     {:status :ok
      :custody {:field-id (:field-id sealed-buffer)
                :owner-id (:owner-id sealed-buffer)
                :slot-id (when slot (get-in slot [:op/meta :node-id]))
                :current-revision (:revision sealed-buffer)
                :current-id (:id sealed-buffer)
                :current-tick (:tick sealed-buffer)
                :revisions {(:revision sealed-buffer) sealed-buffer}
                :leases {}
                :retired #{}}})))


(defn publish-surface-revision
  "Publish a strictly newer single-owner sealed `[field-id tick]` revision
   into custody, making it the current authoritative presented revision while
   retaining older revisions until leases retire."
  ([custody next-buffer]
   (publish-surface-revision custody next-buffer {}))
  ([custody next-buffer {:keys [owner-id slot]}]
   (cond
     (not (valid-custody? custody))
     (refuse :invalid-custody)

     (not (sealed-buffer? next-buffer))
     (refuse :unverified-pixel-buffer)

     (and (some? slot)
          (or (not (slot? slot))
              (and (some? (:slot-id custody))
                   (not= (:slot-id custody) (get-in slot [:op/meta :node-id])))))
     (refuse :slot-mismatch)

     (not= (:field-id custody) (:field-id next-buffer))
     (refuse :field-mismatch)

     (or (not= (:owner-id custody) (:owner-id next-buffer))
         (and (some? owner-id) (not= owner-id (:owner-id custody))))
     (refuse :wrong-owner)

     (not (> (:tick next-buffer) (:current-tick custody)))
     (refuse :non-monotonic-revision)

     (not= (:previous-id next-buffer) (:current-id custody))
     (refuse :stale-revision)

     :else
     (let [rev (:revision next-buffer)
           custody' (-> custody
                        (assoc :current-revision rev
                               :current-id (:id next-buffer)
                               :current-tick (:tick next-buffer))
                        (assoc-in [:revisions rev] next-buffer))]
       {:status :ok
        :custody custody'
        :revision rev
        :seal-id (:id next-buffer)}))))


(defn acquire-surface-lease
  "Acquire a pure reader lease pinning a `[field-id tick]` revision (defaults
   to the current authoritative revision) so `retire-surface-revisions` never
   reclaims it while the lease is active. Refuses retired revisions with a
   structured `:revision-retired` / `:delayed-reader-recovery` diagnostic
   pointing to the current authoritative presented revision."
  [custody {:keys [lease-id reader-id revision expires-at]}]
  (cond
    (not (valid-custody? custody))
    (refuse :invalid-custody)

    (not (and (portable-id? lease-id) (portable-id? reader-id)))
    (refuse :invalid-lease)

    (contains? (:leases custody) lease-id)
    (refuse :duplicate-lease {:lease-id lease-id})

    (and (some? expires-at) (not (positive-u32? expires-at)))
    (refuse :invalid-lease {:expires-at expires-at})

    :else
    (let [target-rev (or revision (:current-revision custody))]
      (cond
        (contains? (:retired custody) target-rev)
        (delayed-reader-refusal custody :revision-retired target-rev {})

        (not (contains? (:revisions custody) target-rev))
        (delayed-reader-refusal custody :unknown-revision target-rev {})

        :else
        (let [buf (get (:revisions custody) target-rev)
              lease (cond-> {:lease-id lease-id
                             :reader-id reader-id
                             :revision target-rev
                             :seal-id (:id buf)}
                      (some? expires-at) (assoc :expires-at expires-at))]
          {:status :ok
           :custody (assoc-in custody [:leases lease-id] lease)
           :lease lease})))))


(defn release-surface-lease
  "Release an active reader lease so older unpinned revisions become eligible
   for retirement."
  ([custody lease-id]
   (release-surface-lease custody lease-id {}))
  ([custody lease-id {:keys [reader-id]}]
   (cond
     (not (valid-custody? custody))
     (refuse :invalid-custody)

     (not (contains? (:leases custody) lease-id))
     (refuse :unknown-lease {:lease-id lease-id})

     (and (some? reader-id)
          (not= reader-id (get-in custody [:leases lease-id :reader-id])))
     (refuse :wrong-reader {:lease-id lease-id})

     :else
     (let [released (get-in custody [:leases lease-id])]
       {:status :ok
        :custody (update custody :leases dissoc lease-id)
        :released released}))))


(defn retire-surface-revisions
  "Retire and reclaim unpinned older `[field-id tick]` revisions while:
   - ALWAYS retaining the current authoritative presented revision,
   - NEVER reclaiming any revision held by an active (non-expired) lease,
   - Optionally expiring leases with `:expires-at <= now-tick` when `:now-tick`
     is supplied."
  ([custody]
   (retire-surface-revisions custody {}))
  ([custody {:keys [now-tick]}]
   (cond
     (not (valid-custody? custody))
     (refuse :invalid-custody)

     (and (some? now-tick) (not (positive-u32? now-tick)))
     (refuse :invalid-tick {:now-tick now-tick})

     :else
     (let [expired-ids
           (if (some? now-tick)
             (vec (sort-by pr-str
                           (keep (fn [[lid {:keys [expires-at]}]]
                                   (when (and (some? expires-at) (<= expires-at now-tick))
                                     lid))
                                 (:leases custody))))
             [])
           active-leases (apply dissoc (:leases custody) expired-ids)
           pinned (into #{(:current-revision custody)}
                        (map :revision)
                        (vals active-leases))
           reclaimed (vec (sort-by second
                                   (remove pinned (keys (:revisions custody)))))
           remaining (apply dissoc (:revisions custody) reclaimed)
           custody' (-> custody
                        (assoc :leases active-leases
                               :revisions remaining)
                        (update :retired into reclaimed))]
       {:status :ok
        :custody custody'
        :reclaimed reclaimed
        :retained (vec (sort-by second (keys remaining)))
        :expired-leases expired-ids}))))


(defn read-surface-revision
  "Read a `[field-id tick]` revision from custody, either by active `:lease-id`
   or by `:revision` (defaulting to the current authoritative revision).
   If a delayed reader requests a retired revision or presents an expired/unknown
   lease after retirement, refuses cleanly with `:revision-retired` and a
   `:delayed-reader-recovery` payload carrying the current authoritative
   presented `[field-id tick]` seal."
  [custody {:keys [revision lease-id now-tick]}]
  (cond
    (not (valid-custody? custody))
    (refuse :invalid-custody)

    (and (some? now-tick) (not (positive-u32? now-tick)))
    (refuse :invalid-tick {:now-tick now-tick})

    (some? lease-id)
    (let [lease (get-in custody [:leases lease-id])]
      (cond
        (nil? lease)
        (if (and (some? revision) (contains? (:retired custody) revision))
          (delayed-reader-refusal custody :revision-retired revision {:lease-id lease-id})
          (delayed-reader-refusal custody :lease-expired (or revision (:current-revision custody))
                                  {:lease-id lease-id}))

        (and (some? revision) (not= revision (:revision lease)))
        (refuse :lease-revision-mismatch {:lease-id lease-id
                                          :requested-revision revision
                                          :leased-revision (:revision lease)})

        (and (some? now-tick) (some? (:expires-at lease)) (<= (:expires-at lease) now-tick))
        (delayed-reader-refusal custody :revision-retired (:revision lease)
                                {:lease-id lease-id :expired? true})

        :else
        (let [buf (get (:revisions custody) (:revision lease))]
          (cond
            (nil? buf)
            (delayed-reader-refusal custody :revision-retired (:revision lease)
                                    {:lease-id lease-id})

            (not (and (sealed-buffer? buf)
                      (= (:revision buf) (:revision lease))))
            (refuse :unverified-pixel-buffer {:lease-id lease-id
                                              :revision (:revision lease)})

            (not= (:id buf) (:seal-id lease))
            (refuse :stale-revision {:lease-id lease-id
                                     :revision (:revision lease)
                                     :expected-seal-id (:seal-id lease)
                                     :observed-seal-id (:id buf)})

            :else
            {:status :ok
             :buffer buf
             :revision (:revision buf)
             :seal-id (:id buf)
             :lease lease
             :authoritative? (= (:revision buf) (:current-revision custody))}))))

    :else
    (let [target-rev (or revision (:current-revision custody))]
      (cond
        (contains? (:revisions custody) target-rev)
        (let [buf (get (:revisions custody) target-rev)]
          (if-not (and (sealed-buffer? buf) (= (:revision buf) target-rev))
            (refuse :unverified-pixel-buffer {:revision target-rev})
            {:status :ok
             :buffer buf
             :revision (:revision buf)
             :seal-id (:id buf)
             :authoritative? (= target-rev (:current-revision custody))}))

        (contains? (:retired custody) target-rev)
        (delayed-reader-refusal custody :revision-retired target-rev {})

        :else
        (delayed-reader-refusal custody :unknown-revision target-rev {})))))


;; =============================================================================
;; Presented-Revision Correlation & Exact Texel Hit-Mapping
;; =============================================================================

(defn- positive-finite?
  [x]
  (and (finite? x) (pos? x)))


(defn- inverse-position
  "Affine matrix [a b c d tx ty] maps surface-local logical coordinates to
   the supplied position's coordinate space."
  [[a b c d tx ty] [x y]]
  (let [det (- (* (double a) d) (* (double b) c))
        dx (- (double x) tx)
        dy (- (double y) ty)]
    (when (and (finite? det) (not (zero? det)))
      [(/ (- (* d dx) (* c dy)) det)
       (/ (- (* a dy) (* b dx)) det)])))


(defn- viewport
  [[w h] [_ _ cw ch] fit]
  (let [sx (/ w cw)
        sy (/ h ch)
        [vw vh] (case fit
                  :fill [w h]
                  :crop [cw ch]
                  (if ((if (= :contain fit) <= >=) sx sy)
                    [w (* ch sx)]
                    [(* cw sy) h]))]
    [(/ (- w vw) 2.0) (/ (- h vh) 2.0) vw vh]))


(defn- clamp
  [x lo hi]
  (max lo (min hi x)))


(defn- bilinear
  [[fx fy] [cx cy cw ch]]
  (let [ix (math/mfloor fx)
        iy (math/mfloor fy)
        dx (- fx ix)
        dy (- fy iy)
        x0 (clamp ix cx (+ cx cw -1))
        x1 (clamp (inc ix) cx (+ cx cw -1))
        y0 (clamp iy cy (+ cy ch -1))
        y1 (clamp (inc iy) cy (+ cy ch -1))]
    [[x0 y0 (* (- 1.0 dx) (- 1.0 dy))]
     [x1 y0 (* dx (- 1.0 dy))]
     [x0 y1 (* (- 1.0 dx) dy)]
     [x1 y1 (* dx dy)]]))


(defn local-position->texel
  "Apply the inverse affine transform, then DPI. Fit the top-left source crop
   (integer texel rect) into the device-pixel box, centered. :crop uses one
   device pixel per texel. Hit the half-open intersection of box and viewport.
   UV is relative to the full texture, in the declared origin. Linear
   coordinates are texel-center based and taps clamp to the source crop.
   When a buffer is supplied the expected revision is its content seal ID.
   Sampled RGBA is straight and linear."
  [{:keys [local-position logical-size pixel-size origin dpi-scale fit crop-rect
           sampling transform presented-revision expected-revision buffer]
    :or {origin :top-left dpi-scale 1.0 fit :fill sampling :nearest
         transform [1.0 0.0 0.0 1.0 0.0 0.0]}}]
  (cond
    (not (and (some? expected-revision) (= presented-revision expected-revision)))
    (refuse :stale-revision)

    (not (and (tuple? 2 finite? local-position) (tuple? 2 positive-finite? logical-size)
              (pixel-size? pixel-size) (positive-finite? dpi-scale)
              (#{:top-left :bottom-left} origin) (#{:fill :contain :cover :crop} fit)
              (#{:nearest :linear} sampling)))
    (refuse :invalid-geometry)

    (not (tuple? 6 finite? transform)) (refuse :invalid-transform)

    (and (some? crop-rect) (not (rect-within? pixel-size crop-rect))) (refuse :invalid-crop)

    (and (some? buffer)
         (not (and (sealed-buffer? buffer) (= pixel-size (:pixel-size buffer))
                   (= expected-revision (:id buffer)))))
    (refuse :unverified-pixel-buffer)

    :else
    (if-let [position (inverse-position transform local-position)]
      (let [[w h :as device-size] (mapv #(* (double %) dpi-scale) logical-size)
            [x y :as device-position] (mapv #(* % dpi-scale) position)
            [pw ph] pixel-size
            [cx cy cw ch :as source] (or crop-rect [0 0 pw ph])
            [vx vy vw vh :as fitted] (when (every? positive-finite? device-size)
                                       (viewport device-size source fit))
            right (when fitted (+ vx vw))
            bottom (when fitted (+ vy vh))]
        (cond
          (not (and fitted (every? finite? (into fitted [right bottom]))
                    (pos? vw) (pos? vh) (every? finite? device-position)))
          (refuse :invalid-geometry)

          (not (and (<= (max 0.0 vx) x) (< x (min w right))
                    (<= (max 0.0 vy) y) (< y (min h bottom))))
          {:status :out-of-bounds}

          :else
          (let [sx (+ cx (* cw (/ (- x vx) vw)))
                sy (+ cy (* ch (/ (- y vy) vh)))
                bottom-left? (= :bottom-left origin)
                sy-origin (if bottom-left? (- ph sy) sy)
                uv [(/ sx pw) (/ sy-origin ph)]
                base {:status :ok :uv uv :revision presented-revision
                      :viewport (mapv #(/ (double %) dpi-scale) fitted)}]
            (if (= :nearest sampling)
              (let [tx (clamp (math/mfloor sx) cx (+ cx cw -1))
                    top-y (clamp (math/mfloor sy) cy (+ cy ch -1))
                    ty (if bottom-left? (- ph top-y 1) top-y)]
                (cond-> (assoc base :texel [tx ty])
                  buffer (assoc :rgba (texel-rgba buffer tx ty))))
              (let [continuous [(- sx 0.5) (- sy-origin 0.5)]
                    crop (if bottom-left? [cx (- ph cy ch) cw ch] source)
                    taps (bilinear continuous crop)]
                (cond-> (assoc base :texel-position continuous :taps taps)
                  buffer (assoc :rgba (reduce (fn [rgba [tx ty weight]]
                                                (mapv + rgba (mapv #(* weight %) (texel-rgba buffer tx ty))))
                                              [0.0 0.0 0.0 0.0] taps))))))))
      (refuse :degenerate-transform))))


(defn correlate-presented-hit
  "Correlate a `:local-position` texel hit strictly against the presented
   revision held in `custody`. Requires explicit presentation identity
   (`:presented-revision` or `:presented-seal-id`). Without an explicit active
   `:lease-id`, hits MUST match custody's current authoritative presented
   revision (stale retained revisions are refused with `:stale-revision`, and
   retired revisions with `:revision-retired` / `:delayed-reader-recovery`).
   Historical retained revisions may be hit ONLY through an explicitly
   validated active `:lease-id`."
  [custody {:keys [presented-revision presented-seal-id lease-id now-tick] :as hit-request}]
  (cond
    (not (valid-custody? custody))
    (refuse :invalid-custody)

    (and (nil? presented-revision) (nil? presented-seal-id))
    (refuse :stale-revision {:reason-detail :missing-presentation-identity
                             :authoritative-revision (:current-revision custody)
                             :authoritative-seal-id (:current-id custody)})

    (some? lease-id)
    (let [read-res (read-surface-revision custody {:revision presented-revision
                                                   :lease-id lease-id
                                                   :now-tick now-tick})]
      (if (not= :ok (:status read-res))
        read-res
        (let [buf (:buffer read-res)
              lease-seal-id (get-in read-res [:lease :seal-id])
              expected-seal (:id buf)]
          (cond
            (not (and (sealed-buffer? buf) (= expected-seal lease-seal-id)))
            (refuse :stale-revision {:lease-id lease-id
                                     :expected-seal-id lease-seal-id
                                     :observed-seal-id expected-seal
                                     :authoritative-revision (:current-revision custody)
                                     :authoritative-seal-id (:current-id custody)})

            (and (some? presented-seal-id) (not= presented-seal-id expected-seal))
            (refuse :stale-revision {:expected-seal-id expected-seal
                                     :presented-seal-id presented-seal-id
                                     :authoritative-revision (:current-revision custody)
                                     :authoritative-seal-id (:current-id custody)})

            :else
            (let [hit (local-position->texel
                        (-> hit-request
                            (dissoc :presented-seal-id :lease-id :now-tick)
                            (assoc :pixel-size (or (:pixel-size hit-request) (:pixel-size buf))
                                   :presented-revision expected-seal
                                   :expected-revision expected-seal
                                   :buffer buf)))]
              (if (= :ok (:status hit))
                (assoc hit :field-revision (:revision buf) :seal-id expected-seal)
                hit))))))

    :else
    (let [auth-rev (:current-revision custody)
          auth-seal (:current-id custody)]
      (cond
        (and (some? presented-revision) (contains? (:retired custody) presented-revision))
        (delayed-reader-refusal custody :revision-retired presented-revision {})

        (and (some? presented-revision) (not= presented-revision auth-rev))
        (refuse :stale-revision {:requested-revision presented-revision
                                 :authoritative-revision auth-rev
                                 :authoritative-seal-id auth-seal})

        (and (some? presented-seal-id) (not= presented-seal-id auth-seal))
        (refuse :stale-revision {:expected-seal-id auth-seal
                                 :presented-seal-id presented-seal-id
                                 :authoritative-revision auth-rev
                                 :authoritative-seal-id auth-seal})

        :else
        (let [buf (get (:revisions custody) auth-rev)
              hit (local-position->texel
                    (-> hit-request
                        (dissoc :presented-seal-id :lease-id :now-tick)
                        (assoc :pixel-size (or (:pixel-size hit-request) (:pixel-size buf))
                               :presented-revision auth-seal
                               :expected-revision auth-seal
                               :buffer buf)))]
          (if (= :ok (:status hit))
            (assoc hit :field-revision auth-rev :seal-id auth-seal)
            hit))))))
