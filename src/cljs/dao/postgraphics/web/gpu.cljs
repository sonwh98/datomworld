(ns dao.postgraphics.web.gpu
  "Browser WebGPU submitter for dao.postgraphics.

   Consumes the lowered frame dao.postgraphics.lowering emits — ordered pass
   segments over the :default surface, offscreen and persistent targets,
   4x MSAA resolves, platform-view under/over layers and XR eye scopes — and
   encodes it onto WebGPU in one command buffer.  The layers below own the
   rest: gpu.device (device, caches, device epoch), gpu.resources (uploads,
   render targets, pipelines), gpu.draw (per-draw encoding), gpu.lifecycle
   (persistent-target and external-texture effects); pure planning is
   dao.postgraphics.web.pipeline and shader text dao.postgraphics.web.wgsl.

   Capability gates answer -8 / :wgpu/unsupported, never a silent
   fallback: block-compressed formats need their adapter feature (v8 §2.2),
   4x MSAA needs a multisample-capable format (v8 §3.1), rgba32f
   blending/filtering needs the float32 optional features."
  (:require [dao.postgraphics.packing :as pack]
            [dao.postgraphics.terminal :as terminal]
            [dao.postgraphics.validation :as v]
            [dao.postgraphics.web.gpu.device :as device]
            [dao.postgraphics.web.gpu.draw :as draw]
            [dao.postgraphics.web.gpu.resources :as res]
            [dao.postgraphics.web.pipeline :as pipeline]
            [dao.postgraphics.wgpu-renderer :as renderer]))


(def capabilities
  "v10 §2.5 capability map for the browser WebGPU backend."
  {:gpu-completion-events true
   :blocking-drain false
   :irrevocable-submit-acceptance true
   :mixed-2d-3d-order true
   :offscreen-target-transitions true
   :stencil-clip true
   :instanced-2d true
   :mesh-2d true
   :msdf-glyph true
   :custom-font-atlas true
   :gpu-font-atlas false
   :write-texture-region true
   :mesh-3d-lit true
   :mesh-3d-light-limit pack/max-packed-lights
   :mesh-3d-shadowed false
   :layout-2-post true
   :stencil-clip-post true
   :lru-eviction true})


(def put-frame! terminal/put-frame!)


(defn gpu-available?
  "True when WebGPU is exposed (navigator.gpu)."
  []
  (device/gpu-available?))


(defn texture-upload-mode
  "How a lowered texture source reaches the GPU (gpu.resources)."
  [texture]
  (res/texture-upload-mode texture))


(defn interleave-vertex-data
  "The (pos, uv, normal, color) vertex buffer of a mesh op (gpu.draw)."
  [op]
  (draw/interleave-vertex-data op))


(defn- backing-size!
  "Canvas backing size in device pixels, resized to its CSS box first.
   Falls back to the current backing size when there is no layout box
   (offscreen canvases, tests)."
  [^js canvas]
  (let [dpr (or (when (exists? js/window) (.-devicePixelRatio js/window)) 1)
        rect (when (and (exists? js/window) (.-getBoundingClientRect canvas))
               (.getBoundingClientRect canvas))]
    (if rect
      (let [w (max 1 (int (* dpr (.-width rect))))
            h (max 1 (int (* dpr (.-height rect))))]
        (when (or (not= (.-width canvas) w) (not= (.-height canvas) h))
          (set! (.-width canvas) w)
          (set! (.-height canvas) h))
        [w h])
      [(max 1 (.-width canvas)) (max 1 (.-height canvas))])))


(defn- canvas-depth!
  "The default depth attachment of a canvas, recreated when it resizes or
   transitions between depth24plus and depth24plus-stencil8."
  [ctx ^js canvas width height depth-format]
  (let [entry (get-in (device/st ctx) [:canvases canvas])]
    (if (and entry
             (= [width height] (:depth-size entry))
             (= depth-format (:depth-format entry)))
      (:depth-view entry)
      (do
        (when (and (:depth-texture entry) (.-destroy ^js (:depth-texture entry)))
          (.destroy ^js (:depth-texture entry)))
        (let [^js depth (res/create-texture! ctx width height depth-format 1
                                             (device/usage pipeline/texture-usage
                                                           [:render-attachment]))
              view (.createView depth)]
          (swap! (:state-atom ctx) update-in [:canvases canvas] merge
                 {:depth-texture depth, :depth-view view,
                  :depth-size [width height], :depth-format depth-format})
          view)))))


(defn- canvas-attachments!
  "The current swapchain texture and default depth of the canvas a pass
   presents to.  The over-layer of a platform view is configured
   premultiplied so the host-composited child view shows through."
  ([ctx pass]
   (canvas-attachments! ctx pass false))
  ([ctx pass stencil?]
   (let [over? (= :over-layer (:layer pass))
         canvas (if (and over? (get-in ctx [:opts :over-canvas]))
                  (get-in ctx [:opts :over-canvas])
                  (:canvas ctx))
         mode (if over? "premultiplied" "opaque")
         format (:format (device/st ctx))
         [width height] (backing-size! canvas)
         entry (get-in (device/st ctx) [:canvases canvas])
         entry (if (and entry (= mode (:alpha-mode entry)))
                 entry
                 (let [^js context (or (:context entry) (.getContext canvas "webgpu"))]
                   (.configure context #js {:device (:device ctx),
                                            :format format,
                                            :alphaMode mode})
                   (let [entry (merge entry {:context context, :format format,
                                             :alpha-mode mode})]
                     (swap! (:state-atom ctx) assoc-in [:canvases canvas] entry)
                     entry)))
         depth-format (if stencil? pipeline/stencil-format pipeline/depth-format)
         depth-view (canvas-depth! ctx canvas width height depth-format)
         ^js texture (.getCurrentTexture ^js (:context entry))]
     {:view (.createView texture), :depth-view depth-view,
      :depth-format depth-format,
      :width width, :height height, :sample-count 1,
      :format format, :color-format format, :canvas canvas})))


(defn- eye-attachments!
  "Resolve this pass's XR attachments before any GPU work begins."
  [pass stencil? eye-target]
  (when (and (= :default (:target pass))
             (or (:xr/eye pass) (:xr/multiview-eyes pass) (ifn? eye-target)))
    (when-not (ifn? eye-target)
      (pipeline/unsupported! "XR eye pass without an eye-target provider" {}))
    (mapv (fn [eye]
            (let [target (eye-target eye)
                  depth-fmt (:depth-format target)]
              (when-not target
                (pipeline/unsupported! "XR eye attachment missing" {:xr/eye eye}))
              (when (and stencil? (or (nil? (:depth-view target))
                                      (not= pipeline/stencil-format depth-fmt)))
                (pipeline/unsupported! "XR eye depth attachment lacks stencil aspect"
                                       {:capability :stencil-clip, :xr/eye eye}))
              (when-not (:depth-view target)
                (pipeline/unsupported! "XR eye depth attachment missing" {:xr/eye eye}))
              (when-not (:view target)
                (pipeline/unsupported! "XR eye color attachment missing" {:xr/eye eye}))
              (cond-> (assoc target :eye eye, :depth-format (or depth-fmt pipeline/depth-format))
                (:xr/multiview-eyes pass)
                (assoc :multiview (get (:xr/multiview-eyes pass) eye)))))
          (if-let [eye (:xr/eye pass)] [eye] [:left :right]))))


(defn- target-attachments
  [ctx id stencil?]
  (let [{:keys [color-view depth-view depth-format width height sample-count format]}
        (res/ensure-target! ctx id stencil?)]
    {:view color-view, :depth-view depth-view, :depth-format depth-format,
     :width width, :height height, :sample-count sample-count, :format format,
     :color-format (when-not (= :depth format) format)}))


(defn- pass-targets
  "Attachment sets a pass renders into, in bytecode order.  Ordinarily one;
   an XR surface renders a multiview pass once per eye with that eye's
   matrices, and a monoscopic :default pass into each eye — a WebGPU
   emulation of the two-layer stereo pass with the identical clip math, so
   its output matches the dual-pass eye output."
  [ctx pass stencil? eye-attachments]
  (let [target-id (:target pass)
        target-stencil? (boolean (or stencil? (contains? (:stencil-targets ctx) target-id)))]
    (cond
      (not= :default target-id)
      [(target-attachments ctx target-id target-stencil?)]

      eye-attachments
      (mapv #(merge {:sample-count 1, :color-format (:format (device/st ctx))} %)
            eye-attachments)

      :else
      [(canvas-attachments! ctx pass target-stencil?)])))


(defn- sync-stencil-stack!
  [ctx ^js rp attachments active-clips target-clips]
  (if (and (empty? active-clips) (empty? target-clips))
    active-clips
    (let [prefix-len (loop [i 0]
                       (if (and (< i (count active-clips))
                                (< i (count target-clips))
                                (= (:clip/id (nth active-clips i))
                                   (:clip/id (nth target-clips i))))
                         (recur (inc i))
                         i))
          after-pops (loop [cur active-clips]
                       (if (<= (count cur) prefix-len)
                         cur
                         (let [d (count cur)
                               top (peek cur)]
                           (draw/replay-stencil-pop! ctx rp attachments d top)
                           (recur (pop cur)))))]
      (loop [cur after-pops i prefix-len]
        (if (= i (count target-clips))
          cur
          (let [d (count cur)
                clip (nth target-clips i)
                entry (draw/encode-stencil-clip! ctx rp attachments 2 d clip)]
            (recur (conj cur entry) (inc i))))))))


(defn- stencil-chain-plan
  "Mirror v10 §4.3 sequence-planned attachment promotion: any pass chain on a
   target/eye whose depth load preserves prior depth requires
   depth24plus-stencil8 across the entire chain whenever any pass in that
   chain emits :stencil-clips."
  [passes]
  (let [chains (loop [i 0 by-target {} out []]
                 (if (= i (count passes))
                   out
                   (let [p (nth passes i)
                         tkey [(:target p) (:xr/eye p)]
                         cid (if (or (= :clear (get-in p [:depth :load]))
                                     (not (contains? by-target tkey)))
                               i
                               (get by-target tkey))]
                     (recur (inc i) (assoc by-target tkey cid) (conj out cid)))))
        stencil-cids (reduce-kv (fn [s i cid]
                                  (if (some #(and (draw/active-draw? %)
                                                  (seq (:stencil-clips %)))
                                            (:draws (nth passes i)))
                                    (conj s cid)
                                    s))
                                #{} chains)
        pass-flags (mapv #(contains? stencil-cids %) chains)
        target-set (into #{}
                         (keep-indexed (fn [i flag]
                                         (when flag (:target (nth passes i)))))
                         pass-flags)]
    {:pass-stencil? pass-flags
     :stencil-targets target-set}))


(defn- encode-pass!
  "Open the pass on its attachments — clearing, loading or storing colour
   and depth (plus stencil when depth24plus-stencil8) exactly as the
   ordered segment says — encode its draws with sequence-planned stencil
   stack management, and close it."
  [ctx ^js encoder pass attachments resolve-view]
  (let [{:keys [view depth-view depth-format]} attachments
        {:keys [color depth]} pass
        stencil? (= depth-format pipeline/stencil-format)
        [r g b a] (get color :clear-value (if (= :over-layer (:layer pass))
                                            [0 0 0 0] [0 0 0 1]))
        attachment (cond-> {:view view,
                            :clearValue {:r r, :g g, :b b, :a a},
                            :loadOp (name (:load color :clear)),
                            :storeOp (name (:store color :store))}
                     resolve-view (assoc :resolveTarget resolve-view))
        ds-att (cond-> {:view depth-view, :depthClearValue 1.0,
                        :depthLoadOp (name (:load depth :clear)),
                        :depthStoreOp (name (:store depth :store))}
                 stencil?
                 (assoc :stencilClearValue 0
                        :stencilLoadOp (if (= :load (:load depth)) "load" "clear")
                        :stencilStoreOp (name (:store depth :store))))
        ^js rp (.beginRenderPass
                 encoder
                 #js {:colorAttachments (if view
                                          #js [(clj->js attachment)]
                                          #js []),
                      :depthStencilAttachment (clj->js ds-att)})
        active-clips (reduce (fn [clips draw]
                               (if-not (draw/active-draw? draw)
                                 clips
                                 (let [next-clips (sync-stencil-stack! ctx rp attachments clips
                                                                       (or (:stencil-clips draw) []))]
                                   (draw/encode-draw! ctx rp draw attachments)
                                   next-clips)))
                             [] (:draws pass))]
    (when (seq active-clips)
      (sync-stencil-stack! ctx rp attachments active-clips []))
    (.end rp)))


(defn- resolve-xr-layers!
  [ctx layers]
  (when (seq layers)
    (let [submit-layers! (get-in ctx [:opts :submit-layers!])]
      (when-not (fn? submit-layers!)
        (pipeline/unsupported! "XR compositor layers require a layer presenter"
                               {:layer-count (count layers)}))
      [submit-layers!
       (mapv (fn [layer]
               (let [src (:layer/source layer)
                     resource (if (vector? src)
                                {:resource/kind :external-texture :foreign/id (second src)}
                                {:resource/kind :target-texture :target/id src})]
                 (assoc layer :texture (res/texture-entry! ctx resource))))
             layers)])))


(defn submit-webgpu!
  "WebGPU :submit! for postgraphics-widget.  Lazily acquires the GPU device
   on the first call per canvas (and again after a device loss); later calls
   reuse the cached pipelines, textures and targets.  Each ordered segment
   opens its own pass with independent color/depth load and store
   operations, and one command buffer carries the frame.

   opts:
     :over-canvas        the transparent canvas :over-layer passes present
                         to (see dao.postgraphics.web.platform-view)
     :eye-targets        fn of :left | :right answering one XR eye's
                         attachments {:view :depth-view :depth-format :width :height}.
                         Omitting :depth-format declares depth24plus, which
                         is valid only for passes without stencil clipping.
     :submit-layers!     fn called with resolved XR compositor layers when present
     :persistent-targets the host's persistent-target state {id descriptor};
                         ids named here live across frames, every other
                         target is released after the submit"
  ([canvas lowered]
   (submit-webgpu! canvas lowered nil))
  ([canvas lowered opts]
   (let [support (renderer/frame-supported? capabilities lowered)
         _ (when-not (:supported? support)
             (pipeline/unsupported! (:reason support) (select-keys support [:capability :reason])))
         state-atom (device/canvas-state canvas)]
     (case (:state @state-atom)
       (:idle :lost) (do (device/start-init! state-atom canvas)
                         (if (= :initializing (:state @state-atom))
                           (v/reject! :not-ready "WebGPU device is initializing")
                           (pipeline/unsupported! "WebGPU device unavailable"
                                                  {:state (:state @state-atom)})))
       :initializing (v/reject! :not-ready "WebGPU device is initializing")
       (:unsupported :failed) (pipeline/unsupported! "WebGPU device unavailable"
                                                     {:state (:state @state-atom)})
       :ready
       (let [passes (:passes lowered)
             {:keys [pass-stencil? stencil-targets]} (stencil-chain-plan passes)
             eye-attachments (mapv #(eye-attachments! %1 %2 (:eye-targets opts)) passes pass-stencil?)
             ctx (assoc (device/context state-atom
                                        (:target-registry lowered)
                                        (:persistent-targets opts))
                        :canvas canvas, :opts opts,
                        :stencil-targets stencil-targets)
             ^js encoder (.createCommandEncoder (:device ctx))
             over-drawn? (volatile! false)]
         (try
           (doseq [pass-idx (range (count passes))
                   :let [pass (nth passes pass-idx)
                         stencil? (nth pass-stencil? pass-idx)
                         over? (= :over-layer (:layer pass))]
                   attachments (pass-targets ctx pass stencil? (nth eye-attachments pass-idx))]
             (when over? (vreset! over-drawn? true))
             (encode-pass! ctx encoder pass attachments
                           (when-let [id (:resolve-to pass)]
                             (:color-view (res/ensure-target! ctx id
                                                              (contains? stencil-targets id))))))
           (when (and (get-in ctx [:opts :over-canvas]) (not @over-drawn?))
             ;; nothing was drawn above the child views this frame: the over
             ;; canvas must be transparent, not last frame's overlays
             (encode-pass! ctx encoder
                           {:color {:load :clear}, :depth {:load :clear}, :draws []
                            :layer :over-layer}
                           (canvas-attachments! ctx {:layer :over-layer} false) nil))
           (let [[submit-layers! resolved-layers] (resolve-xr-layers! ctx (:xr/layers lowered))]
             (let [^js queue (:queue ctx)]
               (.submit queue #js [(.finish encoder)])
               (when-let [accepted! (:on-accepted! opts)]
                 (accepted! queue)))
             (when submit-layers!
               (submit-layers! resolved-layers)))
           (finally (res/release-frame! ctx)))
         nil)))))
