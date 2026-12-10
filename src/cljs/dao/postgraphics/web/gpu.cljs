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
  (:require [dao.postgraphics.terminal :as terminal]
            [dao.postgraphics.validation :as v]
            [dao.postgraphics.web.gpu.device :as device]
            [dao.postgraphics.web.gpu.draw :as draw]
            [dao.postgraphics.web.gpu.resources :as res]
            [dao.postgraphics.web.pipeline :as pipeline]))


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
  "The default depth attachment of a canvas, recreated when it resizes."
  [ctx ^js canvas width height]
  (let [entry (get-in (device/st ctx) [:canvases canvas])]
    (if (and entry (= [width height] (:depth-size entry)))
      (:depth-view entry)
      (do
        (when (and (:depth-texture entry) (.-destroy ^js (:depth-texture entry)))
          (.destroy ^js (:depth-texture entry)))
        (let [^js depth (res/create-texture! ctx width height pipeline/depth-format 1
                                             (device/usage pipeline/texture-usage
                                                           [:render-attachment]))
              view (.createView depth)]
          (swap! (:state-atom ctx) update-in [:canvases canvas] merge
                 {:depth-texture depth, :depth-view view,
                  :depth-size [width height]})
          view)))))


(defn- canvas-attachments!
  "The current swapchain texture and default depth of the canvas a pass
   presents to.  The over-layer of a platform view is configured
   premultiplied so the host-composited child view shows through."
  [ctx pass]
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
        depth-view (canvas-depth! ctx canvas width height)
        ^js texture (.getCurrentTexture ^js (:context entry))]
    {:view (.createView texture), :depth-view depth-view,
     :width width, :height height, :sample-count 1,
     :format format, :color-format format, :canvas canvas}))


(defn- eye-target!
  "The attachments of one XR eye, answered by the frame's eye-target
   provider (opts :eye-targets, a fn of the eye keyword)."
  [ctx eye]
  (when-not (ifn? (get-in ctx [:opts :eye-targets]))
    (pipeline/unsupported! "XR eye pass without an eye-target provider" {}))
  (let [target ((get-in ctx [:opts :eye-targets]) eye)]
    (when-not target (pipeline/unsupported! "XR eye attachment missing" {:xr/eye eye}))
    (merge {:sample-count 1, :color-format (:format (device/st ctx)), :eye eye}
           target)))


(defn- target-attachments
  [ctx id]
  (let [{:keys [color-view depth-view width height sample-count format]}
        (res/ensure-target! ctx id)]
    {:view color-view, :depth-view depth-view, :width width, :height height,
     :sample-count sample-count, :format format,
     :color-format (when-not (= :depth format) format)}))


(defn- pass-targets
  "Attachment sets a pass renders into, in bytecode order.  Ordinarily one;
   an XR surface renders a multiview pass once per eye with that eye's
   matrices, and a monoscopic :default pass into each eye — a WebGPU
   emulation of the two-layer stereo pass with the identical clip math, so
   its output matches the dual-pass eye output."
  [ctx pass]
  (cond
    (not= :default (:target pass))
    [(target-attachments ctx (:target pass))]

    (some? (:xr/eye pass))
    (->> (:xr/eye pass) (eye-target! ctx) vector (remove nil?))

    (some? (:xr/multiview-eyes pass))
    (for [eye [:left :right]
          :let [target (eye-target! ctx eye)]
          :when target]
      (assoc target :multiview (get (:xr/multiview-eyes pass) eye)))

    (ifn? (get-in ctx [:opts :eye-targets]))
    (for [eye [:left :right]
          :let [target (eye-target! ctx eye)]
          :when target]
      target)

    :else
    [(canvas-attachments! ctx pass)]))


(defn- encode-pass!
  "Open the pass on its attachments — clearing, loading or storing colour
   and depth exactly as the ordered segment says — encode its draws, and
   close it.  A :depth format target has no colour attachment; a 4x MSAA
   pass resolves into its single-sample :resolve-to target."
  [ctx ^js encoder pass attachments resolve-view]
  (let [{:keys [view depth-view]} attachments
        {:keys [color depth]} pass
        [r g b a] (get color :clear-value (if (= :over-layer (:layer pass))
                                            [0 0 0 0] [0 0 0 1]))
        attachment (cond-> {:view view,
                            :clearValue {:r r, :g g, :b b, :a a},
                            :loadOp (name (:load color :clear)),
                            :storeOp (name (:store color :store))}
                     resolve-view (assoc :resolveTarget resolve-view))
        ^js rp (.beginRenderPass
                 encoder
                 #js {:colorAttachments (if view
                                          #js [(clj->js attachment)]
                                          #js []),
                      :depthStencilAttachment
                      #js {:view depth-view, :depthClearValue 1.0,
                           :depthLoadOp (name (:load depth :clear)),
                           :depthStoreOp (name (:store depth :store))}})]
    (doseq [draw (:draws pass)]
      (draw/encode-draw! ctx rp draw attachments))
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
                         attachments {:view :depth-view :width :height}
     :submit-layers!     fn called with resolved XR compositor layers when present
     :persistent-targets the host's persistent-target state {id descriptor};
                         ids named here live across frames, every other
                         target is released after the submit"
  ([canvas lowered]
   (submit-webgpu! canvas lowered nil))
  ([canvas lowered opts]
   (let [state-atom (device/canvas-state canvas)]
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
       (let [ctx (assoc (device/context state-atom
                                        (:target-registry lowered)
                                        (:persistent-targets opts))
                        :canvas canvas, :opts opts)
             ^js encoder (.createCommandEncoder (:device ctx))
             over-drawn? (volatile! false)]
         (try
           (doseq [pass (:passes lowered)
                   :let [over? (= :over-layer (:layer pass))]
                   attachments (pass-targets ctx pass)]
             (when over? (vreset! over-drawn? true))
             (encode-pass! ctx encoder pass attachments
                           (when-let [id (:resolve-to pass)]
                             (:color-view (res/ensure-target! ctx id)))))
           (when (and (get-in ctx [:opts :over-canvas]) (not @over-drawn?))
             ;; nothing was drawn above the child views this frame: the over
             ;; canvas must be transparent, not last frame's overlays
             (encode-pass! ctx encoder
                           {:color {:load :clear}, :depth {:load :clear}, :draws []
                            :layer :over-layer}
                           (canvas-attachments! ctx {:layer :over-layer}) nil))
           (let [[submit-layers! resolved-layers] (resolve-xr-layers! ctx (:xr/layers lowered))]
             (let [^js queue (:queue ctx)]
               (.submit queue #js [(.finish encoder)])
               (when-let [accepted! (:on-accepted! opts)]
                 (accepted! queue)))
             (when submit-layers!
               (submit-layers! resolved-layers)))
           (finally (res/release-frame! ctx)))
         nil)))))
