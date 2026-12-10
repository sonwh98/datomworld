(ns dao.postgraphics.web.gpu.resources
  "GPU resources of the browser submitter: frame transient buffers, texture
   uploads (rgba8, block-compressed, external image sources), samplers,
   render targets and the shader modules / pipelines / bind groups draws
   encode with.  Capability gates answer -8 / :wgpu/unsupported here, at
   the point a resource is realized."
  (:require [dao.postgraphics.binary :as b]
            [dao.postgraphics.font :as font]
            [dao.postgraphics.web.gpu.device :as device]
            [dao.postgraphics.web.pipeline :as pipeline]
            [dao.postgraphics.web.wgsl :as wgsl]
            [dao.postgraphics.validation :as v]))


(defn ->u8
  "A Uint8Array over bytes given as a typed array, an ArrayBuffer or a
   sequence of integers."
  [data]
  (cond (instance? js/Uint8Array data) data
        (instance? js/ArrayBuffer data) (js/Uint8Array. data)
        (and (some? data) (some? (.-buffer data)))
        (js/Uint8Array. (.-buffer data) (.-byteOffset data) (.-byteLength data))
        (some? data) (js/Uint8Array. (into-array data))
        :else (js/Uint8Array. 0)))


(defn f32
  "Float32Array of `floats` (any sequence of numbers)."
  [floats]
  (js/Float32Array. (into-array floats)))


(defn track!
  "Register a resource of the frame being encoded; released after submit."
  [ctx kind resource]
  (swap! (:frame ctx) update kind conj resource)
  resource)


(defn create-buffer!
  "A buffer written once through mappedAtCreation, so an upload costs no
   queue round trip.  The frame owns it."
  [ctx usage-bits data]
  (let [^js bytes (->u8 data)
        ^js buffer (.createBuffer (:device ctx)
                                  #js {:size (.-byteLength bytes),
                                       :usage usage-bits,
                                       :mappedAtCreation true})]
    (.set (js/Uint8Array. (.getMappedRange buffer)) bytes)
    (.unmap buffer)
    (track! ctx :buffers buffer)
    buffer))


(defn create-texture!
  ([ctx width height format sample-count usage-bits]
   (create-texture! ctx width height format sample-count usage-bits 1))
  ([ctx width height format sample-count usage-bits mip-count]
   (.createTexture (:device ctx)
                   #js {:size #js [(int width) (int height) 1],
                        :format format,
                        :mipLevelCount (int mip-count),
                        :sampleCount (int sample-count),
                        :usage usage-bits})))


(defn- pad-rows
  "Rows of `data` at a `src-pitch` byte pitch, re-packed to `pitch`.  WebGPU
   requires a 256-byte-multiple bytesPerRow whenever more than one row is
   copied."
  [data src-pitch pitch rows]
  (if (= src-pitch pitch)
    data
    (let [^js out (js/Uint8Array. (* pitch rows))]
      (dotimes [y rows]
        (.set out (.subarray data (* y src-pitch) (* (inc y) src-pitch)) (* y pitch)))
      out)))


(defn upload-rgba!
  "Upload width x height RGBA8 bytes as a sampleable texture.  Rows are
   re-pitched to the 256-byte multiple writeTexture requires."
  [ctx width height rgba]
  (let [^js tex (create-texture! ctx width height "rgba8unorm" 1
                                 (device/usage pipeline/texture-usage [:texture-binding :copy-dst]))
        data (->u8 rgba)
        row (* 4 (int width))
        pitch (if (zero? (mod row 256)) row (* 256 (quot (+ row 255) 256)))
        ^js rows (pad-rows data row pitch (int height))]
    (.writeTexture (:queue ctx) #js {:texture tex} rows
                   #js {:bytesPerRow pitch, :rowsPerImage (int height)}
                   #js {:width (int width), :height (int height), :depthOrArrayLayers 1})
    {:texture tex, :view (.createView tex), :width width, :height height,
     :format :rgba8, :byte-size (* (int width) (int height) 4)}))


(defn- destroy-texture!
  [^js texture]
  (when (and texture (.-destroy texture))
    (.destroy texture)))


(defn upload-compressed!
  "v8 §2.2: a pre-encoded mip chain uploads as it is, one writeTexture per
   level; nothing is compressed or decoded here.  The caller has already
   gated the format's device feature and admitted the bytes."
  [ctx {:keys [format width height mips]}]
  (let [{:keys [block-w block-h bytes-per-block]} (b/compressed-texture-formats format)
        gpu-format (get pipeline/compressed-gpu-formats format)
        ^js tex (create-texture! ctx width height gpu-format 1
                                 (device/usage pipeline/texture-usage [:texture-binding :copy-dst])
                                 (count mips))]
    (doseq [[level mip] (map-indexed vector mips)
            :let [[w h] (pipeline/compressed-mip-extent width height level)
                  blocks-x (quot (+ w block-w -1) block-w)
                  blocks-y (quot (+ h block-h -1) block-h)
                  pitch (* blocks-x bytes-per-block)
                  copy-w (* blocks-x block-w)
                  copy-h (* blocks-y block-h)]]
      (.writeTexture (:queue ctx) #js {:texture tex, :mipLevel level} (->u8 mip)
                     #js {:bytesPerRow pitch, :rowsPerImage (int blocks-y)}
                     #js {:width (int copy-w), :height (int copy-h), :depthOrArrayLayers 1}))
    {:texture tex, :view (.createView tex), :width width, :height height,
     :format format, :byte-size (reduce + 0 (map (fn [mip] (.-byteLength (->u8 mip))) mips))}))


(defn copy-external!
  "Copy a browser image source into an existing sampleable RGBA8 texture."
  [ctx ^js texture ^js source width height]
  (.copyExternalImageToTexture (:queue ctx)
                               #js {:source source}
                               #js {:texture texture}
                               #js {:width (int width), :height (int height),
                                    :depthOrArrayLayers 1}))


(defn import-external!
  "Copy a browser image source (HTMLVideoElement, HTMLCanvasElement,
   ImageBitmap, OffscreenCanvas) into a sampleable texture."
  [ctx ^js source width height]
  (let [^js tex (create-texture! ctx width height "rgba8unorm" 1
                                 (device/usage pipeline/texture-usage
                                               [:texture-binding :copy-dst :render-attachment]))]
    (copy-external! ctx tex source width height)
    {:texture tex, :view (.createView tex), :width width, :height height,
     :format :rgba8, :byte-size (* (int width) (int height) 4)}))


(defn texture-upload-mode
  "How a lowered texture source reaches the GPU: the 1x1 white texture, a
   block-compressed mip chain, raw :rgba bytes, or an :image element read
   through an offscreen 2D context."
  [texture]
  (cond (or (nil? texture) (nil? (:width texture)) (nil? (:height texture)))
        :white
        (pipeline/compressed-resource? texture) :compressed
        (:rgba texture) :rgba
        (:image texture) :image
        :else :white))


(defn- image-source->rgba
  [image width height]
  (if (and (exists? js/ImageData) (instance? js/ImageData image))
    (.-data image)
    (let [canvas (.createElement js/document "canvas")
          _ (set! (.-width canvas) width)
          _ (set! (.-height canvas) height)
          ctx (.getContext canvas "2d")]
      (.drawImage ctx image 0 0 width height)
      (.-data (.getImageData ctx 0 0 width height)))))


(defn sampler!
  "The sampler of a wrap/filter pair, created once per device.  A depth
   source is read with a :nearest pair: textureSampleLevel on a depth
   texture requires a non-filtering sampler."
  [ctx wrap filter]
  (let [key [wrap filter]
        address (get {:clamp "clamp-to-edge", :repeat "repeat", :mirror "mirror-repeat"}
                     wrap "clamp-to-edge")]
    (or (get-in (device/st ctx) [:samplers key])
        (let [^js sampler (.createSampler (:device ctx)
                                          #js {:magFilter (name filter),
                                               :minFilter (name filter),
                                               :mipmapFilter (name filter),
                                               :addressModeU address,
                                               :addressModeV address})]
          (swap! (:state-atom ctx) assoc-in [:samplers key] sampler)
          sampler))))


(def default-texture-cache-budget-bytes
  "Default GPU residency cap for cached/uploaded textures (256 MiB)."
  (* 256 1024 1024))


(defn- texture-budget-bytes
  [ctx]
  (or (get-in ctx [:opts :gpu-texture-budget-bytes])
      (:gpu-texture-budget-bytes ctx)
      default-texture-cache-budget-bytes))


(defn- evict-for-budget!
  [ctx needed-bytes budget]
  (let [used-in-frame (:used-cache-keys @(:frame ctx))
        transient-bytes (or (:transient-bytes @(:frame ctx)) 0)]
    (loop []
      (let [st (device/st ctx)
            cached-bytes (or (:texture-cache-bytes st) 0)
            total (+ cached-bytes transient-bytes)]
        (when (> (+ total needed-bytes) budget)
          (if-let [evict-key (first (remove used-in-frame (:texture-cache-lru st)))]
            (let [entry (get-in st [:texture-cache evict-key])
                  b (or (:byte-size entry) 0)]
              (swap! (:state-atom ctx)
                     (fn [s]
                       (-> s
                           (update :texture-cache dissoc evict-key)
                           (update :texture-cache-lru #(filterv (partial not= evict-key) %))
                           (assoc :texture-cache-bytes (max 0 (- (or (:texture-cache-bytes s) 0) b))))))
              (when (:texture entry)
                (track! ctx :retired-textures (:texture entry)))
              (recur))
            (throw (ex-info "[wgpu/resource-budget-exceeded] Texture residency budget exceeded"
                            {:dao.postgraphics/reason :wgpu/resource-budget-exceeded,
                             :code -7,
                             :gpu-texture-bytes (+ total needed-bytes),
                             :gpu-texture-budget-bytes budget}))))))))


(defn cached-texture!
  "The cached texture entry of `key`, uploaded on first use under the residency
   byte-budget gate.  A nil key uploads as a per-frame transient texture and is
   destroyed when the frame finishes."
  ([ctx key create!] (cached-texture! ctx key 0 create!))
  ([ctx key estimated-bytes create!]
   (if-let [existing (when key (get-in (device/st ctx) [:texture-cache key]))]
     (do (swap! (:state-atom ctx) update :texture-cache-lru
                #(conj (filterv (partial not= key) (or % [])) key))
         (swap! (:frame ctx) update :used-cache-keys conj key)
         existing)
     (do (when-let [budget (texture-budget-bytes ctx)]
           (evict-for-budget! ctx (max 0 (or estimated-bytes 0)) budget))
         (let [entry (create!)
               bytes (or (:byte-size entry) (max 0 (or estimated-bytes 0)))]
           (if key
             (do (swap! (:state-atom ctx)
                        (fn [s]
                          (-> s
                              (assoc-in [:texture-cache key] entry)
                              (update :texture-cache-lru
                                      #(conj (filterv (partial not= key) (or % [])) key))
                              (assoc :texture-cache-bytes (+ (or (:texture-cache-bytes s) 0) bytes)))))
                 (swap! (:frame ctx) update :used-cache-keys conj key))
             (do (when (:texture entry)
                   (track! ctx :textures (:texture entry)))
                 (swap! (:frame ctx) update :transient-bytes + bytes)))
           entry)))))


(defn dummy-depth!
  "A 1x1 depth texture standing in for shadow cascade slots and post inputs
   a draw does not supply."
  [ctx]
  (or (:dummy-depth (device/st ctx))
      (let [^js tex (create-texture! ctx 1 1 pipeline/depth-format 1
                                     (device/usage pipeline/texture-usage [:texture-binding]))
            entry {:texture tex, :view (.createView tex)}]
        (swap! (:state-atom ctx) assoc :dummy-depth entry)
        entry)))


(defn allocate-target!
  "Create the color and depth attachments of one render target.  A :depth
   format target is one depth24plus texture that serves as both the depth
   attachment and the sampled depth source.  When :stencil? is set, allocates
   a combined depth24plus-stencil8 depth attachment.  Gates the extent and
   4x MSAA format (-8) before any texture exists."
  [ctx {:keys [width height format mipmap sample-count depth-format stencil?],
        :or {format :rgba8, sample-count 1}}]
  (when mipmap
    (v/reject! :unsupported-op "Target mip generation is not supported by the WebGPU submitter"))
  (pipeline/check-texture-extent! (:capabilities ctx) width height)
  (when (= 4 sample-count)
    (pipeline/check-msaa! (:capabilities ctx) format))
  (let [color-usage (device/usage pipeline/texture-usage
                                  [:render-attachment :texture-binding :copy-src :copy-dst])
        depth-usage (device/usage pipeline/texture-usage
                                  [:render-attachment :texture-binding :copy-src])
        depth-only? (= :depth format)
        depth-fmt (or depth-format
                      (when stencil? pipeline/stencil-format)
                      pipeline/depth-format)
        color (when-not depth-only?
                (create-texture! ctx width height (:gpu (pipeline/format-spec format))
                                 sample-count color-usage))
        depth (if depth-only?
                color
                (create-texture! ctx width height depth-fmt sample-count depth-usage))]
    {:color color, :color-view (when color (.createView color)),
     :depth depth, :depth-view (when depth (.createView depth)),
     :depth-format (if depth-only? pipeline/depth-format depth-fmt),
     :format format, :width width, :height height, :sample-count sample-count}))


(defn- target-slot
  "Persistent targets are the ids named by the host's persistent-target
   state; every other id is frame-local."
  [ctx id]
  (if (contains? (:persistent ctx) id) :persistent :frame))


(defn ensure-target!
  "The GPU target of a lowered :target/id.  Persistent targets live across
   frames under [:persistent id]; frame-local ones are released after the
   submit.  When `stencil?` is true, newly allocated targets use
   depth24plus-stencil8 and existing targets lacking a stencil aspect fail
   with :wgpu/unsupported."
  ([ctx id]
   (ensure-target! ctx id false))
  ([ctx id stencil?]
   (let [key [(target-slot ctx id) id]
         existing (get-in (device/st ctx) [:targets key])]
     (if existing
       (do (when (and stencil? (not= pipeline/stencil-format (:depth-format existing)))
             (pipeline/unsupported! "Target depth attachment lacks stencil aspect"
                                    {:capability :stencil-clip, :target/id id}))
           existing)
       (let [descriptor (get (:registry ctx) id)]
         (when-not descriptor
           (v/reject! :unsupported-op (str "Render target is not allocated: " id)))
         (let [target (allocate-target! ctx (assoc descriptor :stencil? stencil?))]
           (swap! (:state-atom ctx) assoc-in [:targets key] target)
           (when (= :frame (first key))
             (swap! (:frame ctx) update :targets conj key))
           target))))))


(defn- target-source!
  "Bindable view of a sampled target: the depth texture of a :depth target,
   otherwise its color view.  Sampling through a filtering sampler checks
   :filterable?; unfilterable post reads (textureLoad) skip that gate."
  [ctx id unfilterable?]
  (let [{:keys [format width height sample-count]} (ensure-target! ctx id)
        view-key (if (= :depth format) :depth-view :color-view)]
    (when (> sample-count 1)
      (v/reject! "Cannot sample an unresolved multisampled target"))
    (when (and (not= :depth format) (not unfilterable?))
      (pipeline/check-filterable! (:capabilities ctx) format))
    {:view (view-key (get-in (device/st ctx) [:targets [(target-slot ctx id) id]])),
     :depth? (= :depth format), :format format, :width width, :height height}))


(defn- external-source!
  [ctx id]
  (let [entry (get-in (device/st ctx) [:external-textures id])]
    (when-not (and entry (= (:device-epoch entry) (:device-epoch (device/st ctx))))
      (v/reject! :unsupported-op
                 (str "External texture is not imported in this device epoch: " id)))
    (when (:animated? entry)
      (copy-external! ctx (:texture entry) (:source entry) (:width entry) (:height entry)))
    {:view (:view entry), :format :rgba8, :width (:width entry), :height (:height entry)}))


(defn texture-entry!
  "The GPU texture entry of a lowered image / mesh source: white, an rgba8
   or block-compressed upload, a render target, or an imported external
   texture.  Throws the canonical rejection when a gate refuses."
  [ctx source]
  (cond
    (or (nil? source) (= :placeholder (:resource/kind source)))
    (:white-texture (device/st ctx))

    (= :target-texture (:resource/kind source))
    (target-source! ctx (:target/id source) (:unfilterable? source))

    (= :external-texture (:resource/kind source))
    (external-source! ctx (:foreign/id source))

    (pipeline/compressed-resource? source)
    (do (pipeline/check-compression! (:capabilities ctx) (:format source))
        (let [resource (pipeline/normalize-compressed-resource source)
              bytes (reduce + 0 (map (fn [mip] (.-byteLength (->u8 mip))) (:mips resource)))]
          (cached-texture! ctx (or (:cache-key source) (:source-id source)) bytes
                           #(upload-compressed! ctx resource))))

    (= :white (texture-upload-mode source))
    (:white-texture (device/st ctx))

    :else
    (let [bytes (* (int (:width source)) (int (:height source)) 4)]
      (cached-texture! ctx (or (:cache-key source) (:source-id source)) bytes
                       #(do (pipeline/check-filterable! (:capabilities ctx) :rgba8)
                            (upload-rgba! ctx (:width source) (:height source)
                                          (if (:rgba source)
                                            (:rgba source)
                                            (image-source->rgba (:image source)
                                                                (:width source)
                                                                (:height source)))))))))


(defn font-atlas!
  "Resolve the GPU texture entry for embedded :alpha or custom static
   :font/atlas snapshots, caching uploads per device."
  ([ctx]
   (or (:font-atlas (device/st ctx))
       (let [entry (upload-rgba! ctx 256 256 (font/atlas-rgba-bytes))]
         (swap! (:state-atom ctx) assoc :font-atlas entry)
         entry)))
  ([ctx atlas-snap]
   (let [tex (:atlas/texture atlas-snap)]
     (cond
       (or (nil? tex)
           (= :font-atlas (:cache-key tex))
           (and (= :default/ascii-alpha (:atlas/id atlas-snap))
                (zero? (:atlas/generation atlas-snap 0))))
       (font-atlas! ctx)

       (map? tex)
       (texture-entry! ctx (if (or (:cache-key tex) (:source-id tex))
                             tex
                             (assoc tex :cache-key [:font-atlas (:atlas/id atlas-snap)
                                                    (:atlas/generation atlas-snap 0)])))

       :else
       (v/reject! :unsupported-op "WebGPU browser backend requires static map :atlas/texture on :font/atlas")))))


(defn module!
  "The shader module of a descriptor :module key, compiled once per device."
  [ctx module-key]
  (or (get-in (device/st ctx) [:modules module-key])
      (let [^js module (.createShaderModule (:device ctx)
                                            #js {:code (wgsl/source module-key)})]
        (swap! (:state-atom ctx) assoc-in [:modules module-key] module)
        module)))


(defn- bind-group-layout!
  [ctx entries]
  (.createBindGroupLayout
    (:device ctx)
    #js {:entries
         (into-array
           (map (fn [entry]
                  (clj->js (update entry :visibility #(device/usage pipeline/shader-stage %))))
                entries))}))


(defn post-layout!
  "The explicit bind-group layouts of a post kernel.  Color inputs are
   declared unfilterable-float, which accepts an rgba8 / rgba16f target
   (sample type float) and an rgba32f one (unfilterable without the
   float32-filterable feature) alike; depth inputs are depth textures."
  [ctx kernel]
  (or (get-in (device/st ctx) [:layouts :post kernel])
      (let [textures (map (fn [[binding _role sample-type]]
                            {:binding binding, :visibility [:fragment],
                             :texture {:sampleType sample-type, :viewDimension "2d"}})
                          (pipeline/post-inputs kernel))
            group-0 (bind-group-layout! ctx pipeline/post-uniform-bindings)
            group-1 (bind-group-layout! ctx textures)
            layout (.createPipelineLayout (:device ctx)
                                          #js {:bindGroupLayouts #js [group-0 group-1]})
            entry {:pipeline layout, :group-0 group-0, :group-1 group-1}]
        (swap! (:state-atom ctx) assoc-in [:layouts :post kernel] entry)
        entry)))


(defn pipeline-for!
  "The GPURenderPipeline of a plan on an attachment set, created once and
   cached under its descriptor (pipeline/descriptor)."
  [ctx plan attachments]
  (let [descriptor (pipeline/descriptor
                     plan
                     {:color-format (:color-format attachments),
                      :depth-attachment? (some? (:depth-view attachments)),
                      :depth-format (:depth-format attachments),
                      :sample-count (or (:sample-count attachments) 1),
                      :capabilities (:capabilities ctx)})
        module (module! ctx (get-in descriptor [:vertex :module]))
        post? (= :post (:family plan))
        descriptor-js (-> descriptor
                          (assoc-in [:vertex :module] module)
                          (cond-> (get-in descriptor [:fragment :module])
                            (assoc-in [:fragment :module] module))
                          (assoc :layout
                                 (if post?
                                   (:pipeline (post-layout! ctx (:kernel plan)))
                                   "auto"))
                          (dissoc :label)
                          clj->js)]
    (or (get-in (device/st ctx) [:pipelines descriptor])
        (let [^js pipeline-object (.createRenderPipeline (:device ctx) descriptor-js)]
          (swap! (:state-atom ctx) assoc-in [:pipelines descriptor] pipeline-object)
          pipeline-object))))


(defn uniform-bind-group!
  "A one-buffer uniform bind group at `binding`."
  [ctx ^js pipeline-object binding buffer]
  (.createBindGroup (:device ctx)
                    #js {:layout (.getBindGroupLayout pipeline-object binding),
                         :entries #js [#js {:binding 0,
                                            :resource #js {:buffer buffer}}]}))


(defn texture-bind-group!
  "A texture-plus-sampler bind group at `binding`."
  [ctx ^js pipeline-object binding view sampler]
  (.createBindGroup (:device ctx)
                    #js {:layout (.getBindGroupLayout pipeline-object binding),
                         :entries #js [#js {:binding 0, :resource view},
                                       #js {:binding 1, :resource sampler}]}))


(defn storage-bind-group!
  "A read-only storage buffer slice bind group at `binding`."
  [ctx ^js pipeline-object binding buffer offset size]
  (.createBindGroup (:device ctx)
                    #js {:layout (.getBindGroupLayout pipeline-object binding),
                         :entries #js [#js {:binding 0,
                                            :resource #js {:buffer buffer,
                                                           :offset offset,
                                                           :size size}}]}))


(defn release-frame!
  "Release the frame's transient buffers, unkeyed/evicted textures, and
   frame-local targets.  Called after queue.submit; WebGPU keeps resources
   used by submitted commands alive until the GPU retires them."
  [ctx]
  (let [frame @(:frame ctx)]
    (doseq [^js buffer (:buffers frame)]
      (when (and buffer (.-destroy buffer)) (.destroy buffer)))
    (doseq [^js texture (:textures frame)]
      (destroy-texture! texture))
    (doseq [^js texture (:retired-textures frame)]
      (destroy-texture! texture))
    (doseq [key (:targets frame)]
      (when-let [target (get-in (device/st ctx) [:targets key])]
        (doseq [^js texture (distinct (keep target [:color :depth]))]
          (destroy-texture! texture))
        (swap! (:state-atom ctx) update :targets dissoc key)))))
