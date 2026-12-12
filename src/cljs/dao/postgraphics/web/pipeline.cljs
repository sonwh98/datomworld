(ns dao.postgraphics.web.pipeline
  "Pure WebGPU pipeline planning for lowered dao.postgraphics draws: the
   pipeline family of a draw, its GPURenderPipeline descriptor as data, the
   post-kernel binding order and parameter block, and the v8 capability
   gates (block-compressed texture features, 4x MSAA formats, blendable and
   filterable target formats).  Nothing here touches a WebGPU object;
   dao.postgraphics.web.gpu turns a plan into pipelines, bind groups and
   encoder calls, so the dispatch table and every descriptor shape are
   ordinary data that unit tests compare.

   A descriptor map is also the pipeline-cache key: two draws share a
   GPURenderPipeline exactly when every WebGPU fixed-state input of their
   descriptors is equal (r4 §5.1: format, depth attachment/state, sample
   count, and here also the shader variant)."
  (:require [clojure.string :as str]
            [dao.host.bytes :as bytes]
            [dao.postgraphics.binary :as b]
            [dao.postgraphics.math :as math]
            [dao.postgraphics.raster :as raster]
            [dao.postgraphics.validation :as v]))


;; ---------------------------------------------------------------------------
;; WebGPU fixed constants.  Spelled out so neither the submitter nor its
;; tests depend on the GPU* globals, which Node does not define.
;; ---------------------------------------------------------------------------

(def texture-usage
  "GPUTextureUsage bits."
  {:copy-src 1, :texture-binding 2, :copy-dst 4, :render-attachment 16})


(def buffer-usage
  "GPUBufferUsage bits."
  {:copy-src 1, :copy-dst 4, :index 16, :vertex 32, :uniform 64, :storage 128})


(def shader-stage
  "GPUShaderStageFlags bits."
  {:vertex 1, :fragment 2, :compute 4})


(def packed-vertex-layout
  "The canonical 48-byte Packed12F vertex layout (w3 r5 §4.4)."
  {:arrayStride 48,
   :attributes [{:shaderLocation 0, :offset 0, :format "float32x3"}
                {:shaderLocation 1, :offset 12, :format "float32x2"}
                {:shaderLocation 2, :offset 20, :format "float32x3"}
                {:shaderLocation 3, :offset 32, :format "float32x4"}]})


(def position-vertex-layout
  "A Packed12F buffer read through location 0 alone (post triangles)."
  {:arrayStride 48,
   :attributes [{:shaderLocation 0, :offset 0, :format "float32x3"}]})


(def depth-format
  "The default depth-only format the browser submitter allocates."
  "depth24plus")


(def stencil-format
  "Combined depth/stencil attachment format for stencil-clipped chains."
  "depth24plus-stencil8")


;; ---------------------------------------------------------------------------
;; Target formats and device capabilities
;; ---------------------------------------------------------------------------

(def target-formats
  "Lowered :target/format -> WebGPU.  :code is the r4 wire code the shared
   capability vocabulary (:msaa-4x-formats, :formats) is keyed by.  :encode
   is how lit shaders write into the format (r4 §6.2: sRGB transfer only on
   8-bit UNORM views, linear values on float targets)."
  {:rgba8   {:code 1, :gpu "rgba8unorm",  :bytes-per-pixel 4,
             :kind :color, :encode :srgb,   :blendable? true,  :filterable? true},
   :rgba16f {:code 3, :gpu "rgba16float", :bytes-per-pixel 8,
             :kind :color, :encode :linear, :blendable? true,  :filterable? true},
   :rgba32f {:code 4, :gpu "rgba32float", :bytes-per-pixel 16,
             :kind :color, :encode :linear, :blendable? false, :filterable? false},
   :depth   {:code 5, :gpu depth-format,
             :kind :depth, :encode :none}})


(def canvas-formats
  "The WebGPU surface / swapchain / XR projection color formats."
  {"bgra8unorm"  {:code 2, :gpu "bgra8unorm", :bytes-per-pixel 4,
                  :kind :color, :encode :srgb, :blendable? true, :filterable? true},
   "rgba8unorm"  (assoc (target-formats :rgba8) :gpu "rgba8unorm"),
   "rgba16float" (assoc (target-formats :rgba16f) :gpu "rgba16float"),
   "rgba32float" (assoc (target-formats :rgba32f) :gpu "rgba32float")})


(defn format-spec
  "Format table row of a lowered :target/format keyword or a canvas
   format string."
  [format]
  (or (get target-formats format) (get canvas-formats format)))


(def compressed-gpu-formats
  "Lowered compressed format keyword -> W3C WebGPU GPUTextureFormat enum."
  {:bc7-rgba-unorm   "bc7-rgba-unorm",
   :bc7-rgba-srgb    "bc7-rgba-unorm-srgb",
   :bc5-rg-unorm     "bc5-rg-unorm",
   :bc4-r-unorm      "bc4-r-unorm",
   :astc-4x4-unorm   "astc-4x4-unorm",
   :astc-4x4-srgb    "astc-4x4-unorm-srgb",
   :astc-6x6-unorm   "astc-6x6-unorm",
   :astc-6x6-srgb    "astc-6x6-unorm-srgb",
   :etc2-rgba8-unorm "etc2-rgba8unorm",
   :etc2-rgba8-srgb  "etc2-rgba8unorm-srgb"})


(def compression-feature-names
  "WebGPU feature name -> the v8 §2.1 capability keyword binary.cljc gates
   compressed formats by."
  {"texture-compression-bc" :texture-compression-bc,
   "texture-compression-astc" :texture-compression-astc,
   "texture-compression-etc2" :texture-compression-etc2})


(defn compression-required-features
  "The block-compression features to request from an adapter that supports
   `supported` (a sequence of WebGPU feature names).  Requesting a feature
   the adapter lacks makes requestDevice reject, so only supported ones are
   named."
  [supported]
  (vec (filter (set supported) (keys compression-feature-names))))


(def default-msaa-4x-formats
  "Wire codes admitting 4x MSAA.  WebGPU makes every renderable target
   format multisample-capable (spec, texture format capabilities), so a
   device reports the full set — the same shape mock-wgpu reports — and
   :msaa-4x-formats stays data a device or test can narrow."
  #{1 2 3 4 5})


(defn capabilities
  "The :capabilities map of a WebGPU device in the r4 §3.3 schema shared
   with dao.postgraphics.wgpu-renderer and mock-wgpu:

     :version                             1
     :enabled-features                    [lo-u32 hi-u32]
     :compression/features                enabled block-compression features
     :msaa-4x-formats                     wire codes admitting 4x MSAA
     :formats                             {code {:renderable? :blendable? :filterable?}}
     :min_uniform_buffer_offset_alignment u32
     :min_storage_buffer_offset_alignment u32
     :max_texture_dimension_2d            u32
     :max_storage_buffer_binding_size     u32
     :max_bind_groups                     u32

   `features` is a sequence of enabled feature names; rgba32f is blendable
   and filterable only under the float32-blendable / float32-filterable
   optional features."
  [{:keys [features max-texture-dimension-2d max_texture_dimension_2d msaa-4x-formats
           min_uniform_buffer_offset_alignment min_storage_buffer_offset_alignment
           max_storage_buffer_binding_size max_bind_groups]}]
  (let [features (set (or features []))
        comp-features (into #{} (keep compression-feature-names) features)
        bits (b/features->compression-bits comp-features)
        float32-blendable? (contains? features "float32-blendable")
        float32-filterable? (contains? features "float32-filterable")
        max-dim (or max-texture-dimension-2d max_texture_dimension_2d)]
    (cond-> {:version 1,
             :enabled-features [bits 0],
             :compression/features comp-features,
             :msaa-4x-formats (or msaa-4x-formats default-msaa-4x-formats),
             :formats (into {} (for [code [1 2 3 4 5]]
                                 [code {:renderable? true,
                                        :blendable? (or float32-blendable? (not= 4 code)),
                                        :filterable? (or float32-filterable? (not= 4 code))}])),
             :min_uniform_buffer_offset_alignment (or min_uniform_buffer_offset_alignment 256),
             :min_storage_buffer_offset_alignment (or min_storage_buffer_offset_alignment 256),
             :max_texture_dimension_2d (or max-dim 8192),
             :max_storage_buffer_binding_size (or max_storage_buffer_binding_size 134217728),
             :max_bind_groups (or max_bind_groups 4)}
      max-dim (assoc :max-texture-dimension-2d max-dim))))


(defn unsupported!
  [message data]
  (throw (ex-info (str "[wgpu/unsupported] " message)
                  (merge {:dao.postgraphics/reason :wgpu/unsupported,
                          :event :wgpu/unsupported, :code -8}
                         data))))


(defn format-code
  [format]
  (get-in (format-spec format) [:code]))


(defn- device-format-property
  "A device-reported format property, or the format table's when the
   capabilities carry no row for the format."
  [capabilities format property]
  (let [row (get-in capabilities [:formats (format-code format)])]
    (if (contains? row property)
      (get row property)
      (property (format-spec format)))))


(defn blendable?
  "True when source-over blending is realizable on `format`."
  [capabilities format]
  (device-format-property capabilities format :blendable?))


(defn filterable?
  "True when a filtering sampler may read `format`."
  [capabilities format]
  (device-format-property capabilities format :filterable?))


(defn check-blendable!
  "Refuse a blending draw on a non-blendable target (-8)."
  [capabilities format]
  (when-not (blendable? capabilities format)
    (unsupported! "Color format is not blendable on this device"
                  {:format format}))
  nil)


(defn check-filterable!
  "Refuse sampling a source the device cannot filter (-8)."
  [capabilities format]
  (when-not (filterable? capabilities format)
    (unsupported! "Texture format is not filterable on this device"
                  {:format format}))
  nil)


(defn check-msaa!
  "v8 §3.1: a 4x multisampled target needs its format in the device's
   :msaa-4x-formats; fail closed when the capability is absent."
  [capabilities format]
  (when-not (contains? (or (:msaa-4x-formats capabilities) #{}) (format-code format))
    (unsupported! "Format does not support 4x MSAA"
                  {:format format, :sample-count 4}))
  nil)


(defn check-compression!
  "v8 §2.2 capability gating: a block-compressed format needs its platform
   feature enabled.  Never a silent RGBA8 decode."
  [capabilities format]
  (let [feature (:feature (b/compressed-texture-formats format))]
    (when-not (contains? (b/capabilities-compression-features capabilities) feature)
      (unsupported! "Compressed texture format requires an enabled device feature"
                    {:format format, :feature feature})))
  nil)


(defn check-texture-extent!
  [capabilities width height]
  (let [limit (or (:max-texture-dimension-2d capabilities)
                  (:max_texture_dimension_2d capabilities))]
    (when (and (integer? limit) (or (> width limit) (> height limit)))
      (unsupported! "Target exceeds the device texture limit"
                    {:width width, :height height, :max-texture-dimension-2d limit})))
  nil)


(defn compressed-resource?
  [resource]
  (contains? b/compressed-texture-formats (:format resource)))


(defn compressed-mip-extent
  "[width height] of mip level `level` of a block-compressed base extent."
  [width height level]
  (loop [i level, w width, h height]
    (if (zero? i)
      [w h]
      (recur (dec i) (max 1 (quot w 2)) (max 1 (quot h 2))))))


(defn normalize-compressed-resource
  "v8 §2.2 / §5 admission of a pre-encoded block-compressed resource:
   positive block-aligned base dimensions, realized mip bytes of the exact
   per-level length, and a complete chain under :texture/mipmap.  Returns
   the resource with :mips normalized to a vector."
  [{:keys [format width height] mipmap? :texture/mipmap, :as resource}]
  (let [{:keys [block-w block-h]} (b/compressed-texture-formats format)
        mips (cond
               (contains? resource :mips) (when (vector? (:mips resource)) (:mips resource))
               (bytes/bytes? (:bytes resource)) [(:bytes resource)]
               :else nil)]
    (when-not (and (integer? width) (pos? width) (integer? height) (pos? height)
                   (zero? (mod width block-w)) (zero? (mod height block-h)))
      (v/reject! (str "Compressed texture " format " requires positive block-aligned dimensions "
                      "(multiples of " block-w "x" block-h ")")))
    (when-not (and mips (pos? (count mips))
                   (<= (count mips) (b/expected-mip-count width height))
                   (every? bytes/bytes? mips))
      (v/reject! "Compressed texture requires realized pre-encoded mip bytevectors (at most the full chain)"))
    (doseq [level (range (count mips))]
      (when-not (= (bytes/length (nth mips level))
                   (b/compressed-mip-byte-length format width height level))
        (v/reject! (str "Compressed texture " format " mip " level " byte length mismatch"))))
    (when (and mipmap? (not= (count mips) (b/expected-mip-count width height)))
      (v/reject! ":texture/mipmap requires the complete pre-encoded mip chain"))
    (assoc resource :mips mips)))


;; ---------------------------------------------------------------------------
;; Fixed state
;; ---------------------------------------------------------------------------

(def source-over
  "v1 straight-alpha sRGB source-over on a non-sRGB UNORM view (r4 §6.2):
   the alpha source factor is One, never SrcAlpha."
  {:color {:srcFactor "src-alpha", :dstFactor "one-minus-src-alpha", :operation "add"},
   :alpha {:srcFactor "one", :dstFactor "one-minus-src-alpha", :operation "add"}})


(def depth-states
  "r4 §5.1 depth_state -> the WebGPU depthStencil state of a pipeline used
   inside a pass that has a depth attachment.  Bit 0 tests, bit 1 writes."
  {0 {:format depth-format, :depthCompare "always", :depthWriteEnabled false},
   1 {:format depth-format, :depthCompare "less", :depthWriteEnabled false},
   2 {:format depth-format, :depthCompare "always", :depthWriteEnabled true},
   3 {:format depth-format, :depthCompare "less", :depthWriteEnabled true}})


(defn- stencil-face-state
  [mode]
  {:compare "equal",
   :failOp "keep",
   :depthFailOp "keep",
   :passOp (case mode
             2 "increment-clamp"
             3 "decrement-clamp"
             "keep")})


(defn depth-stencil-state
  "WebGPU depthStencil descriptor state for `depth-state`, optional
   `stencil-mode` (0 off, 1 equal/keep, 2 push inc, 3 pop dec), and `format`."
  [depth-state stencil-mode format]
  (let [fmt (or format depth-format)
        base (assoc (get depth-states (or depth-state 0)) :format fmt)]
    (if (and (= fmt stencil-format) (pos? (or stencil-mode 0)))
      (let [face (stencil-face-state stencil-mode)]
        (assoc base
               :stencilFront face
               :stencilBack face
               :stencilReadMask 255
               :stencilWriteMask (if (> stencil-mode 1) 255 0)))
      base)))


(def post-kernels
  "The revisioned post kernels dao.postgraphics.lowering admits, each with
   a browser entry point."
  #{:ssao-r1 :ssao-bilateral-blur-r1 :bloom-extract-r1 :blur5-x-r1 :blur5-y-r1
    :tonemap-reinhard-r1 :tonemap-reinhard-bloom-r1 :taa-resolve-r1})


(def post-inputs
  "Per kernel, in bind-group order: [binding role sample-type] of every
   texture the kernel reads.  `role` names the :post/inputs slot and
   `binding` matches the @group(1) @binding(n) declaration in wgsl/post."
  {:ssao-r1 [[3 :depth "depth"]],
   :ssao-bilateral-blur-r1 [[0 :color "unfilterable-float"] [3 :depth "depth"]],
   :bloom-extract-r1 [[0 :color "unfilterable-float"]],
   :blur5-x-r1 [[0 :color "unfilterable-float"]],
   :blur5-y-r1 [[0 :color "unfilterable-float"]],
   :tonemap-reinhard-r1 [[0 :color "unfilterable-float"]],
   :tonemap-reinhard-bloom-r1 [[0 :color "unfilterable-float"] [1 :bloom "unfilterable-float"]],
   :taa-resolve-r1 [[0 :color "unfilterable-float"] [1 :velocity "unfilterable-float"]
                    [2 :history "unfilterable-float"]]})


(def post-uniform-bindings
  "Group 0 of every post pipeline: the 192-byte matrix block the post
   triangle reads, then the 160-byte parameter block."
  [{:binding 0, :visibility [:vertex :fragment], :buffer {:type "uniform"}},
   {:binding 1, :visibility [:fragment], :buffer {:type "uniform"}}])


(defn post-entry
  "Fragment entry point of a kernel (WGSL identifiers have no dashes)."
  [kernel]
  (str "fs_" (str/replace (name kernel) "-" "_")))


(defn post-texture-inputs
  "The lowered :post/inputs of a draw resolved onto a kernel's bindings:
   [[binding resource sample-type] ...].  The bilateral blur's colour input
   is the :color or the :ssao slot; a TAA history that is absent or :none
   leaves its binding nil (the submitter binds a placeholder)."
  [kernel inputs history?]
  (mapv (fn [[binding role sample-type]]
          [binding (cond
                     (and (= :color role) (= :ssao-bilateral-blur-r1 kernel))
                     (or (inputs :color) (inputs :ssao))
                     (= :history role) (when history? (inputs :history))
                     :else (or (inputs role) (when (= :color role) (inputs :ssao))))
           sample-type])
        (post-inputs kernel)))


(defn post-params
  "The 160-byte post parameter block of one :draw/post as 40 doubles:
   p0 kernel scalars, p1 destination extent in pixels, m0 the inverse
   projection and m1 the projection (ssao-r1; both identity otherwise).
   Scalars the op omits take the documented host default: the values the
   raster.cljc reference evaluators default to, exposure 1.0, threshold 0.0
   and bloom-strength 1.0."
  ([kernel params width height] (post-params kernel params false width height))
  ([kernel params history? width height]
   (let [p0 (fn [& xs] (into (mapv double xs) (repeat (- 4 (count xs)) 0.0)))
         extent [(double width) (double height) 0.0 0.0]
         zeros (vec (repeat 32 0.0))
         head (case kernel
                :ssao-r1 (p0 (:radius params 0.5) (:bias params 0.02))
                :ssao-bilateral-blur-r1 (p0 (:spatial-sigma params 1.2)
                                            (:depth-sigma params 0.02))
                :bloom-extract-r1 (p0 (:threshold params 0.0))
                :tonemap-reinhard-r1 (p0 (:exposure params 1.0))
                :tonemap-reinhard-bloom-r1 (p0 (:exposure params 1.0)
                                               (:bloom-strength params 1.0))
                :taa-resolve-r1 (p0 (:blend-factor params raster/taa-blend-factor-default-r1)
                                    (if history? 1.0 0.0))
                (p0))]
     (if (= :ssao-r1 kernel)
       (let [inverse (mapv double (:inv-projection params))]
         (into head (concat extent inverse (math/mat4-invert inverse))))
       (into head (concat extent zeros))))))


;; ---------------------------------------------------------------------------
;; Dispatch
;; ---------------------------------------------------------------------------

(defn depth-state
  "r4 §5.1 depth_state of a lowered 3D draw from its :depth-test and
   :depth-write flags."
  [draw]
  (+ (if (:depth-test draw) 1 0) (if (:depth-write draw) 2 0)))


(defn dispatch
  "Lowered draw -> pipeline plan.  :family selects the shader and vertex
   path, :depth-state the fixed depth state, and :shadow? / :kernel /
   :stencil-mode the shader and stencil-state variant."
  [draw]
  (let [op-kind (:op/kind draw)
        stencil? (boolean (seq (:stencil-clips draw)))
        plan (case (:pipeline draw)
               :draw-2d
               (let [instanced? (boolean (seq (get-in draw [:op :instances])))
                     textured? (or (= :draw/image op-kind)
                                   (and (= :draw/mesh-2d op-kind)
                                        (some? (get-in draw [:op :resource]))))]
                 {:family (cond
                            instanced? :instanced-2d
                            textured? :image-2d
                            :else :fill-2d),
                  :depth-state 0,
                  :op-kind op-kind})
               :text {:family :glyph-2d, :depth-state 0, :op-kind op-kind}
               :draw-post {:family :post, :depth-state 0, :kernel (:kernel draw), :op-kind op-kind}
               (:mesh-3d :mesh-textured-3d :draw-3d)
               {:family :mesh, :depth-state (depth-state draw),
                :shadow? (boolean (get-in draw [:op :shadow/source])), :op-kind op-kind}
               :line-3d {:family :line-3d, :depth-state (depth-state draw), :op-kind op-kind}
               (v/reject! :unsupported-op (str "Unsupported lowered pipeline: " (:pipeline draw))))]
    (cond-> plan
      stencil? (assoc :stencil-mode 1))))


(defn- blending-family?
  [family]
  (contains? #{:fill-2d :image-2d :instanced-2d :glyph-2d} family))


(defn- color-targets
  [family format capabilities]
  (cond
    (= :stencil-2d family)
    [{:format (:gpu (format-spec format)), :writeMask 0}]

    (blending-family? family)
    (do (check-blendable! capabilities format)
        [{:format (:gpu (format-spec format)), :blend source-over}])

    :else
    [{:format (:gpu (format-spec format))}]))


(defn descriptor
  "GPURenderPipeline descriptor as data for one plan on one attachment set.

     color-format          lowered :target/format keyword, or the canvas
                           format string; nil for a depth-only pass
     depth-attachment?     the pass has a depth attachment
     depth-format          pass depth texture format (defaults to depth24plus)
     sample-count          pass sample count (1 or 4)
     capabilities          device capabilities (blendability of rgba32f)

   :vertex and :fragment carry a :module key rather than a shader object;
   :layout is \"auto\" or the :post marker (post kernels bind through the
   explicit layout post-uniform-bindings / post-inputs describe).  A
   depth-only pass has no :fragment.  The returned map is the cache key."
  [plan {:keys [color-format depth-attachment? depth-format sample-count capabilities]}]
  (let [{:keys [family kernel stencil-mode]} plan
        stencil-mode (or stencil-mode 0)
        resolved-depth-fmt (or depth-format
                               (when (pos? stencil-mode) stencil-format)
                               dao.postgraphics.web.pipeline/depth-format)
        sample-count (or sample-count 1)
        encode (if color-format (:encode (format-spec color-format)) :linear)
        post? (= :post family)
        fragment (cond
                   (nil? color-format) nil
                   post? {:module :post, :entryPoint (post-entry kernel),
                          :targets (color-targets family color-format capabilities)}
                   (= :fill-2d family)
                   {:module :fill-2d,
                    :entryPoint "fs_main",
                    :targets (color-targets family color-format capabilities)}
                   (= :image-2d family)
                   {:module (if (:depth-source? plan) :image-depth-2d :image-2d),
                    :entryPoint "fs_main",
                    :targets (color-targets family color-format capabilities)}
                   (= :glyph-2d family)
                   {:module :glyph-2d,
                    :entryPoint "fs_glyph",
                    :targets (color-targets family color-format capabilities)}
                   (= :instanced-2d family)
                   {:module :instanced-2d,
                    :entryPoint "fs_main",
                    :targets (color-targets family color-format capabilities)}
                   (= :stencil-2d family)
                   {:module :stencil-2d,
                    :entryPoint "fs_stencil",
                    :targets (color-targets family color-format capabilities)}
                   :else {:module [:mesh encode (boolean (:shadow? plan))
                                   (boolean (:depth-source? plan))],
                          :entryPoint "fs_main",
                          :targets (color-targets family color-format capabilities)})
        vertex {:module (:module (or fragment {:module [:mesh :linear (boolean (:shadow? plan)) false]})),
                :entryPoint (if post? "vs_post" "vs_main"),
                :buffers [(if post? position-vertex-layout packed-vertex-layout)]}]
    (cond-> {:label (str "dao.postgraphics/" (name family)),
             :layout (if post? :post "auto"),
             :vertex vertex,
             :primitive {:topology (if (= :line-3d family) "line-list" "triangle-list"),
                         :cullMode "none"}}
      color-format (assoc :fragment fragment)
      depth-attachment? (assoc :depthStencil (depth-stencil-state (:depth-state plan)
                                                                  stencil-mode
                                                                  resolved-depth-fmt))
      (> sample-count 1) (assoc :multisample {:count sample-count}))))
