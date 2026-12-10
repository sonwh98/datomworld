(ns dao.postgraphics.web.gpu.device
  "WebGPU device lifecycle and per-canvas state of the browser submitter.
   The device, its caches and the device epoch live here; resources and
   targets are dao.postgraphics.web.gpu.resources, and the layers above
   (gpu.draw, gpu) encode with them, so nothing in this namespace loops
   back into encoding."
  (:require [dao.postgraphics.web.pipeline :as pipeline]))


(defn usage
  "OR of usage bits of a WebGPU constant table (pipeline/texture-usage,
   pipeline/buffer-usage)."
  [table keys]
  (reduce (fn [bits k] (bit-or bits (get table k))) 0 keys))


(def uniform-usage (usage pipeline/buffer-usage [:uniform]))
(def vertex-usage (usage pipeline/buffer-usage [:vertex]))
(def index-usage (usage pipeline/buffer-usage [:index]))
(def storage-usage (usage pipeline/buffer-usage [:storage]))


(defn canvas-state
  "Returns (creating if needed) the per-canvas atom holding WebGPU state.
   Keyed off a property on the canvas DOM node so each postgraphics widget
   owns its own device/pipelines and keeps them across React re-renders."
  [^js canvas]
  (or (.-_daoPgWebgpuState canvas)
      (let [s (atom {:state :idle, :device-epoch 0})]
        (set! (.-_daoPgWebgpuState canvas) s)
        s)))


(defn st
  "The current state map behind a context."
  [ctx]
  @(:state-atom ctx))


(defn context
  "One submission's working state: the device, the lowered frame's target
   registry and the host's persistent-target state, and the frame's
   transient resources (released after the submit)."
  [state-atom registry persistent-targets]
  (let [s @state-atom]
    {:state-atom state-atom,
     :device (:device s), :queue (:queue s),
     :capabilities (:capabilities s),
     :gpu-texture-budget-bytes (or (:gpu-texture-budget-bytes s)
                                   (:gpu-texture-budget-bytes (:device-options s))),
     :registry registry, :persistent persistent-targets,
     :frame (atom {:buffers [], :targets [], :textures [], :retired-textures [],
                   :used-cache-keys #{}, :transient-bytes 0})}))


(defn gpu-available?
  "Synchronous capability probe, the browser counterpart to
   dao.postgraphics.flutter.gpu/gpu-available?.  The WebGPU spec exposes the
   `gpu` getter on `navigator` only when the browser ships an implementation,
   so a nil-check is enough to detect the unsupported case without going
   async."
  []
  (boolean (and (exists? js/navigator) (.-gpu js/navigator))))


(defn- fail!
  [state-atom message err]
  (when (exists? js/console)
    (js/console.error message err))
  (let [err-msg (or (when (and err (.-message ^js err)) (.-message ^js err))
                    message)
        updated (swap! state-atom assoc :state :failed :failed-reason err-msg)]
    (when-let [notify (:on-device-error updated)]
      (notify (:device-epoch updated 0) err-msg))
    updated))


(defn- features-of
  "Enabled feature names of a GPUSupportedFeatures set-like (or a
   sequence)."
  [supported]
  (cond (nil? supported) []
        (sequential? supported) (vec supported)
        :else (vec (js/Array.from supported))))


(defn- destroy-entry!
  "Destroy every GPU texture an owned entry holds."
  [entry]
  (doseq [^js texture (distinct (keep entry [:color :depth :texture :depth-texture]))]
    (when (and texture (.-destroy texture))
      (.destroy texture))))


(defn- release-resources!
  [state-atom]
  (doseq [entry (concat (vals (:targets @state-atom))
                        (vals (:texture-cache @state-atom))
                        (vals (:external-textures @state-atom))
                        (vals (:canvases @state-atom))
                        (keep @state-atom [:white-texture :font-atlas :dummy-depth]))]
    (destroy-entry! entry)))


(defn lose-device!
  "Device loss invalidates every GPU resource (v7 §2: persistent targets and
   their revisions die with the device).  Drops the caches, advances the
   device epoch and answers :on-device-lost with the epoch that was lost.
   The next submit initializes a fresh device."
  [state-atom info]
  (let [epoch (:device-epoch @state-atom)]
    (release-resources! state-atom)
    (swap! state-atom assoc
           :state :lost, :device nil, :queue nil, :capabilities nil,
           :modules {}, :pipelines {}, :layouts {}, :samplers {}, :targets {},
           :texture-cache {}, :texture-cache-bytes 0, :texture-cache-lru [],
           :external-textures {}, :canvases {},
           :font-atlas nil, :white-texture nil, :dummy-depth nil,
           :lost-reason info, :device-epoch (inc epoch))
    (when-let [notify (:on-device-lost @state-atom)]
      (notify epoch))
    @state-atom))


(def empty-caches
  "A freshly installed (or recovered) device owns no cached resource."
  [:modules {} :pipelines {} :layouts {} :samplers {} :targets {}
   :texture-cache {} :texture-cache-bytes 0 :texture-cache-lru []
   :external-textures {} :canvases {}
   :font-atlas nil :white-texture nil :dummy-depth nil])


(defn install-device!
  "Attach an acquired device to the canvas state with its :capabilities map
   (pipeline/capabilities) and advance the device epoch.  Public so a host
   injects a device — and tests a recording one — without navigator.gpu."
  [state-atom ^js canvas ^js device capabilities format]
  (let [^js queue (.-queue device)
        white-usage (usage pipeline/texture-usage [:texture-binding :copy-dst])
        ^js white (.createTexture device #js {:size #js [1 1 1],
                                              :format "rgba8unorm",
                                              :usage white-usage})]
    (.writeTexture queue
                   #js {:texture white}
                   (js/Uint8Array. #js [255 255 255 255])
                   #js {:bytesPerRow 4, :rowsPerImage 1},
                   #js {:width 1, :height 1, :depthOrArrayLayers 1})
    (when-let [^js lost (.-lost device)]
      (-> lost (.then (fn [info] (lose-device! state-atom info)))))
    (let [updated (swap! state-atom
                         (fn [s]
                           ;; empty the caches first: the fresh white texture must survive them
                           (-> (apply assoc s empty-caches)
                               (assoc :state :ready, :device device, :queue queue, :format format,
                                      :capabilities capabilities, :canvas canvas,
                                      :device-epoch (inc (:device-epoch s 0))
                                      :white-texture {:texture white, :view (.createView white),
                                                      :width 1, :height 1, :format :rgba8}))))]
      (when-let [notify (:on-device-ready updated)]
        (notify (:device-epoch updated)))
      updated)))


(defn start-init!
  "Acquire the adapter and device for canvas.  The device is requested with
   every block-compression feature the adapter supports (v8 §2.2) and none
   it lacks, so the capability set is real rather than assumed."
  [state-atom ^js canvas]
  (let [gpu (when (exists? js/navigator) (.-gpu js/navigator))
        device-options (:device-options @state-atom)
        preferred (or (:format device-options)
                      (when gpu (.getPreferredCanvasFormat gpu))
                      "bgra8unorm")]
    (swap! state-atom assoc :canvas canvas)
    (if-not gpu
      (swap! state-atom assoc :state :unsupported)
      (do
        (swap! state-atom assoc :state :initializing)
        (-> (.requestAdapter gpu (clj->js (:adapter device-options)))
            (.then (fn [^js adapter]
                     (if-not adapter
                       (throw (js/Error. "No WebGPU adapter"))
                       (let [required (pipeline/compression-required-features
                                        (features-of (.-features adapter)))
                             device-opts (:device device-options)
                             features (vec (distinct (into required (:requiredFeatures device-opts))))]
                         (.requestDevice adapter
                                         (clj->js (assoc device-opts :requiredFeatures features)))))))
            (.then (fn [^js device]
                     (let [^js limits (.-limits device)]
                       (install-device! state-atom canvas device
                                        (pipeline/capabilities
                                          {:features (features-of (.-features device))
                                           :max-texture-dimension-2d
                                           (when limits (.-maxTextureDimension2D limits))
                                           :min_uniform_buffer_offset_alignment
                                           (when limits (.-minUniformBufferOffsetAlignment limits))
                                           :min_storage_buffer_offset_alignment
                                           (when limits (.-minStorageBufferOffsetAlignment limits))
                                           :max_storage_buffer_binding_size
                                           (when limits (.-maxStorageBufferBindingSize limits))
                                           :max_bind_groups
                                           (when limits (.-maxBindGroups limits))})
                                        preferred))))
            (.catch (fn [err] (fail! state-atom "WebGPU device init failed" err))))))))
