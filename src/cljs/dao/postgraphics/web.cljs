(ns dao.postgraphics.web
  "Frame-stream dispatcher for the browser canvas, foreign views and XR."
  (:require [clojure.string :as str]
            [dao.postgraphics.lowering :as lower]
            [dao.postgraphics.terminal :as terminal]
            [dao.postgraphics.wgpu-renderer :as renderer]
            [dao.postgraphics.web.gpu.device :as device]
            [dao.postgraphics.web.gpu.lifecycle :as lifecycle]
            [dao.postgraphics.web.pipeline :as pipeline]
            [dao.postgraphics.web.platform-view :as platform]
            [dao.postgraphics.web.xr :as xr]
            [dao.stream :as stream]
            [dao.postgraphics.web.canvas :as sw]
            [dao.postgraphics.web.gpu :as gpu]))


(def put-frame! terminal/put-frame!)


(defn gpu-available?
  "True when WebGPU is exposed (navigator.gpu).  Re-exported so callers can
   distinguish the GPU path from the always-available software path."
  []
  (gpu/gpu-available?))


;; ---------------------------------------------------------------------------
;; Canvas sizing (DPR), applied for the software path; the WebGPU submitter
;; resizes its own canvas internally.
;; ---------------------------------------------------------------------------

(defn- resize-canvas!
  [^js canvas]
  (when (and (exists? js/window) (.-getBoundingClientRect canvas))
    (let [dpr (or (.-devicePixelRatio js/window) 1)
          rect (.getBoundingClientRect canvas)
          w (max 1 (int (* dpr (.-width rect))))
          h (max 1 (int (* dpr (.-height rect))))]
      (when (or (not= (.-width canvas) w) (not= (.-height canvas) h))
        (set! (.-width canvas) w)
        (set! (.-height canvas) h)))))


(defn- observe-queue-completion!
  [^js queue gpu-state closed? event-stream fact]
  (-> (.onSubmittedWorkDone queue)
      (.then (fn []
               (when (and event-stream
                          (not @closed?)
                          (= :ready (:state @gpu-state))
                          (= (:device-epoch fact) (:device-epoch @gpu-state)))
                 (stream/append! event-stream (assoc fact :event :wgpu/submission-completed))))
             (fn [_] nil))))


(defn- present-software!
  [^js canvas lowered]
  (resize-canvas! canvas)
  (sw/submit-software! canvas lowered))


(def webgpu-capabilities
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
   :gpu-font-atlas false
   :write-texture-region true
   :mesh-3d-lit true
   :mesh-3d-shadowed true
   :layout-2-post true
   :lru-eviction true})


(def canvas2d-capabilities
  "v10 §2.5 capability map for the browser Canvas2D software fallback."
  {:gpu-completion-events false
   :blocking-drain false
   :irrevocable-submit-acceptance false
   :mixed-2d-3d-order false
   :offscreen-target-transitions false
   :stencil-clip true
   :instanced-2d false
   :mesh-2d false
   :msdf-glyph false
   :custom-font-atlas false
   :write-texture-region false
   :mesh-3d-lit false
   :mesh-3d-shadowed false
   :layout-2-post false
   :lru-eviction false})


(defn- choose-backend
  "Returns {:submit! :supports-render-targets? :supports-image? :capabilities}
   for the active renderer, chosen synchronously from WebGPU availability."
  []
  (if (gpu/gpu-available?)
    {:submit! gpu/submit-webgpu!,
     :supports-render-targets? true,
     :supports-image? true,
     :capabilities webgpu-capabilities}
    {:submit! present-software!,
     :supports-render-targets? false,
     :supports-image? false,
     :capabilities canvas2d-capabilities}))


;; ---------------------------------------------------------------------------
;; Frame-stream binding
;; ---------------------------------------------------------------------------

(defn- default-viewport-size
  [^js canvas]
  [(.-width canvas) (.-height canvas)])


(defn- bind-frame-stream!
  "Binds the terminal to frame-stream (a DaoStream v2 handle) and returns the
   host map. The binding is held in :binding* and advanced only by `tick!`;
   binding starts no timer."
  [canvas frame-stream
   {:keys [viewport-size resource-cache backend signal-stream event-stream], :as opts}]
  (let [{:keys [submit! supports-render-targets? supports-image? capabilities]}
        (or backend (choose-backend))
        gpu? (= submit! gpu/submit-webgpu!)
        backend-caps (or capabilities (if gpu? webgpu-capabilities canvas2d-capabilities))
        platform-host (:platform-host opts)
        xr-frame* (atom nil)
        xr-session* (atom nil)
        xr-epoch (atom 0)
        closed? (atom false)
        gpu-state (when gpu? (device/canvas-state canvas))
        persistent-targets (atom {})
        binding* (atom nil)
        submission-seq (atom 0)
        host {:canvas canvas :device-options (:device-options opts)
              :platform-host platform-host :xr-frame* xr-frame* :gpu-state gpu-state
              :persistent-targets persistent-targets :event-stream event-stream
              :binding* binding* :xr-session* xr-session* :xr-epoch xr-epoch
              :closed? closed? :submit! submit!}
        viewport-size (or viewport-size #(default-viewport-size canvas))
        lower-opts (fn []
                     (let [frame @xr-frame*]
                       (cond-> {:supports-render-targets? supports-render-targets?
                                :supports-image? supports-image?
                                :viewport-size viewport-size
                                :resource-cache resource-cache :host host
                                :persistent-targets @persistent-targets}
                         frame (merge (select-keys frame [:xr/head-pose :xr/environment-blend
                                                          :xr/capabilities :xr/multiview?])
                                      {:surface/kind :xr-stereo
                                       :viewport-size (let [[_ _ w h] (get-in frame [:xr/eyes :left :viewport])]
                                                        [w h])}))))
        frame-ops (fn [frame]
                    (let [active @xr-frame*]
                      (if active
                        (let [keys [:xr/session-epoch :xr/frame-seq]]
                          (when-not (= (select-keys active keys)
                                       (when (map? frame) (select-keys frame keys)))
                            (throw (ex-info "Submission does not match the active XR frame"
                                            (assoc (when (map? frame) (select-keys frame keys))
                                                   :dao.postgraphics/reason :stale-xr-frame)))))
                        (when (and (map? frame)
                                   (or (contains? frame :xr/session-epoch)
                                       (contains? frame :xr/frame-seq)))
                          (throw (ex-info "No active XR frame for XR submission"
                                          (assoc (select-keys frame [:xr/session-epoch :xr/frame-seq])
                                                 :dao.postgraphics/reason :stale-xr-frame))))))
                    (if (map? frame) (:frame frame) frame))
        with-diagnostic (fn [f]
                          (try
                            (f)
                            (catch :default e
                              (when-not signal-stream
                                (js/console.error "Postgraphics frame rejected" e))
                              (throw e))))
        binding (terminal/bind
                  frame-stream
                  (merge
                    opts
                    {:signal-handle signal-stream,
                     :validate-frame!
                     (fn [frame]
                       (with-diagnostic
                         (fn []
                           (lower/validate-frame! (frame-ops frame) (lower-opts))))),
                     :present-frame!
                     (fn [frame]
                       (with-diagnostic
                         (fn []
                           (let [active @xr-frame*
                                 config (lower-opts)
                                 lowered (lower/lower-frame (frame-ops frame) config)
                                 caps (merge backend-caps (when gpu-state (:capabilities @gpu-state)))
                                 support (renderer/frame-supported? caps lowered)
                                 over (:over-canvas platform-host)
                                 split? (seq (:platform-view/splits lowered))
                                 {:keys [width height]} (:viewport lowered)]
                             (when-not (:supported? support)
                               (throw (ex-info (str "[wgpu/unsupported] " (:reason support))
                                               {:dao.postgraphics/reason :wgpu/unsupported
                                                :event :wgpu/unsupported :code -8
                                                :capability (:capability support)
                                                :reason (:reason support)})))
                             (when (and (not gpu?)
                                        (some (fn [p]
                                                (some #(and (#{:draw3d/mesh :draw3d/triangles :draw3d/lines}
                                                             (:op/kind %))
                                                            (seq (:stencil-clips %)))
                                                      (:draws p)))
                                              (:passes lowered)))
                               (throw (ex-info "[wgpu/unsupported] Canvas2D backend does not support stencil clipping on 3D draws"
                                               {:dao.postgraphics/reason :wgpu/unsupported
                                                :event :wgpu/unsupported :code -8
                                                :capability :stencil-clip
                                                :reason "Canvas2D backend does not support stencil clipping on 3D draws"})))
                             (when (and active (seq (:platform-view/bounds lowered)))
                               (xr/unsupported! :platform-view))
                             (cond
                               gpu?
                               (gpu/submit-webgpu! canvas lowered
                                                   {:over-canvas over
                                                    :eye-targets (:eye-targets active)
                                                    :persistent-targets @persistent-targets
                                                    :submit-layers! (:submit-layers! active)
                                                    :on-accepted!
                                                    (let [req-id (:next-submission-id @binding*)
                                                          surface-epoch (or (:surface-epoch @gpu-state) 1)]
                                                      (fn [queue]
                                                        (let [fact {:device-epoch (:device-epoch @gpu-state)
                                                                    :surface-epoch surface-epoch
                                                                    :req/id req-id
                                                                    :submission-seq (swap! submission-seq inc)}]
                                                          (observe-queue-completion!
                                                            queue gpu-state closed? event-stream fact)
                                                          (when event-stream
                                                            (stream/append! event-stream
                                                                            (assoc fact :event :wgpu/frame-submitted))))))})
                               (and over (= submit! present-software!))
                               (let [{upper true lower false} (group-by
                                                                (fn [pass] (= :over-layer (:layer pass)))
                                                                (:passes lowered))]
                                 (submit! canvas (assoc lowered :passes lower))
                                 (submit! over (assoc lowered :passes
                                                      (or upper [{:target :default
                                                                  :color {:load :clear :clear-value [0 0 0 0]}}]))))
                               :else (submit! canvas lowered))
                             (when (and (:persistent-targets lowered)
                                        (or (not gpu?) (= :ready (:state @gpu-state))))
                               (reset! persistent-targets (:persistent-targets lowered)))
                             (when platform-host
                               (platform/layout! platform-host [width height]
                                                 (:platform-view/bounds lowered)))
                             (let [report (when (or active split? platform-host)
                                            (cond-> (select-keys lowered [:geometry-report])
                                              (:coordinate-space-id opts)
                                              (assoc :coordinate-space-id (:coordinate-space-id opts))))]
                               (cond-> report
                                 gpu? (assoc :device-epoch
                                             (or (:device-epoch @gpu-state) 0))))))))}))
        emit-host-event! (fn [event]
                           (when event-stream (stream/append! event-stream event))
                           (when @binding*
                             (swap! binding*
                                    (fn [b]
                                      (let [b' (terminal/handle-event! b event)]
                                        (if (and (= :wgpu/ready (:event event))
                                                 (not (:transport-disconnected? b'))
                                                 (nil? (:device-epoch b')))
                                          (assoc b' :device-epoch (:device-epoch event))
                                          b')))))
                           event)
        loss-payload (fn [raw]
                       (let [r (or (when (map? raw) (:reason raw))
                                   (when (and raw (.-reason ^js raw)) (.-reason ^js raw)))
                             reason (cond
                                      (and (integer? r) (>= r 0)) r
                                      (contains? #{"unknown" :unknown nil} r) 0
                                      (contains? #{"destroyed" :destroyed} r) 1
                                      :else 2)
                             message (str (or (when (map? raw) (:message raw))
                                              (when (and raw (.-message ^js raw)) (.-message ^js raw))
                                              (when (string? r) r)
                                              ""))]
                         {:reason reason, :message message}))
        on-device-lost (fn [lost-epoch]
                         (when-not @closed?
                           (reset! persistent-targets {})
                           (when-let [session @xr-session*]
                             (reset! xr-session* nil)
                             (when-let [detach! (:detach! session)]
                               (detach!)))
                           (emit-host-event!
                             (merge {:event :wgpu/device-lost,
                                     :req/id 0,
                                     :device-epoch lost-epoch,
                                     :surface-epoch 1}
                                    (loss-payload (:lost-reason @gpu-state))))
                           (when (and gpu-state (not @closed?))
                             (device/start-init! gpu-state canvas))))
        on-device-ready (fn [ready-epoch]
                          (when-not @closed?
                            (emit-host-event!
                              {:event :wgpu/ready,
                               :req/id 0,
                               :device-epoch ready-epoch,
                               :surface-epoch 1,
                               :surface-format (or (pipeline/format-code (:format @gpu-state)) 2),
                               :capabilities (merge webgpu-capabilities (:capabilities @gpu-state))})))
        on-device-error (fn [epoch message]
                          (when-not @closed?
                            (let [msg (str (or message "WebGPU device init failed"))
                                  code (if (str/includes? (str/lower-case msg) "no webgpu adapter") -3 -5)]
                              (emit-host-event!
                                {:event :wgpu/error,
                                 :req/id 0,
                                 :device-epoch epoch,
                                 :surface-epoch 1,
                                 :code code,
                                 :message msg}))))]
    (reset! binding* binding)
    (when gpu-state
      (swap! gpu-state assoc :device-options (:device-options opts)
             :on-device-lost on-device-lost
             :on-device-ready on-device-ready
             :on-device-error on-device-error)
      (cond
        (= :ready (:state @gpu-state)) (on-device-ready (:device-epoch @gpu-state))
        (= :idle (:state @gpu-state)) (device/start-init! gpu-state canvas)))
    (assoc host :generation-id (:generation-id @binding*))))


(def ^:private progress-statuses #{:presented :rejected :gap})


(defn- tick!
  "Steps the host's binding one frame per iteration until blocked (or max-steps
   is reached) and returns the last step status. Keeping :binding* updated on
   every step ensures multi-frame ticks correlate each presentation with its
   allocated submission ID. The widget's interval is the only caller outside tests."
  ([host] (tick! host 64))
  ([{:keys [binding*]} max-steps]
   (loop [n 0]
     (let [{:keys [binding status]} (terminal/step @binding*)]
       (reset! binding* binding)
       (if (and (contains? progress-statuses status) (< (inc n) max-steps))
         (recur (inc n))
         status)))))


(defn effect!
  "Realize a browser-local effect on a mounted host. XR attachment must be
   called during user activation. Events and XR inputs go to stream writers
   when provided in opts (falling back to host :event-stream)."
  [{:keys [canvas gpu-state platform-host xr-session* xr-epoch xr-frame*
           generation-id persistent-targets closed? binding*]
    host-event-stream :event-stream}
   request {:keys [event-stream input-stream] :as opts}]
  (let [target-events (or event-stream host-event-stream)
        emit! (fn [event]
                (when target-events (stream/append! target-events event))
                event)
        eff (or (:effect request) (:effect/kind request))]
    (case eff
      :xr/attach-session
      (if @xr-session*
        (js/Promise.resolve
          (emit! (merge (select-keys request [:req/id :surface/id])
                        {:event :wgpu/unsupported :code -8 :reason :active-session})))
        (let [epoch (swap! xr-epoch inc)
              clear-pending! (fn []
                               (when (and (:pending? @xr-session*)
                                          (= epoch (:xr/session-epoch @xr-session*)))
                                 (reset! xr-session* nil)))]
          (reset! xr-session* {:pending? true :xr/session-epoch epoch})
          (try
            (-> (xr/attach!
                  (merge {:device-epoch (or (:device-epoch (some-> gpu-state deref)) 0)
                          :surface-epoch 1} request)
                  (merge {:presenter (xr/native-presenter (:device (some-> gpu-state deref)))}
                         opts
                         {:session-epoch epoch
                          :generation-id (or (:generation-id @binding*) generation-id)
                          :emit! (fn [event]
                                   (when (and (= :xr/session-state (:event event))
                                              (= :lost (:state event))
                                              (= epoch (:xr/session-epoch event)))
                                     (reset! xr-session* nil))
                                   (emit! event))
                          :input! (fn [packet]
                                    (when input-stream (stream/append! input-stream packet)))
                          :on-frame! (fn [frame]
                                       (when-not @closed?
                                         (reset! xr-frame* frame)
                                         (try (tick! {:binding* binding*})
                                              (finally (reset! xr-frame* nil)))))}))
                (.then (fn [session]
                         (if (or @closed? (not= epoch (:xr/session-epoch @xr-session*)))
                           (when session ((:detach! session)))
                           (reset! xr-session* session))
                         session))
                (.catch (fn [e]
                          (clear-pending!)
                          (emit! (merge (select-keys request [:req/id :surface/id])
                                        {:event :wgpu/unsupported :code -8 :reason :session}
                                        (ex-data e)))
                          nil)))
            (catch :default e
              (clear-pending!)
              (js/Promise.resolve
                (emit! (merge (select-keys request [:req/id :surface/id])
                              {:event :wgpu/unsupported :code -8 :reason :session}
                              (ex-data e))))))))
      :xr/detach-session
      (when-let [session @xr-session*]
        (when (= (:xr/session-epoch request) (:xr/session-epoch session))
          (reset! xr-session* nil)
          (when-let [detach! (:detach! session)]
            (detach!))))
      :wgpu/create-persistent-target
      (let [target (lifecycle/create-persistent-target! canvas request)]
        (swap! persistent-targets assoc (:id target) target)
        target)
      :wgpu/destroy-persistent-target
      (do (lifecycle/destroy-persistent-target! canvas request)
          (swap! persistent-targets dissoc (:target/id request)))
      :wgpu/import-external-texture
      (lifecycle/import-external-texture! canvas request)
      (when (and (keyword? eff) (= "foreign-surface" (namespace eff)))
        (cond
          (#{:foreign-surface/input :foreign-surface/ime} eff) nil
          platform-host (when-let [event (platform/effect! platform-host request)]
                          (emit! event))
          :else (emit! (merge (select-keys request [:foreign/id :attachment/gen :req/id])
                              {:event :foreign-surface/unsupported
                               :reason :attachment})))))))


(def ^:private frame-interval-ms 16)


(defn postgraphics-widget
  "Mount the browser renderer. :platform-view? adds the iframe stack and
   overlay canvas. :host-ref exposes the mounted effect host. Use
   :device-options {:adapter {:xrCompatible true}} for native WebXR."
  [frame-stream & {:keys [canvas-attrs canvas-ref host-ref platform-view?] :as opts}]
  (let [handle (atom nil)
        nodes (atom {})
        mount! (fn []
                 (let [{:keys [canvas container over]} @nodes]
                   (when (and (nil? @handle) canvas
                              (or (not platform-view?) (and container over)))
                     (let [h (bind-frame-stream!
                               canvas frame-stream
                               (cond-> opts platform-view?
                                       (assoc :platform-host (platform/host canvas container over))))
                           interval (js/setInterval
                                      #(do
                                         (when-let [gs (:gpu-state h)]
                                           (when (and (= :lost (:state @gs)) (not @(:closed? h)))
                                             (device/start-init! gs (:canvas h))))
                                         (let [xr @(:xr-session* h)]
                                           (when-not (and xr (not (:pending? xr)))
                                             (tick! h))))
                                      frame-interval-ms)]
                       (reset! handle (assoc h :interval-id interval))
                       (when canvas-ref (canvas-ref canvas))
                       (when host-ref (host-ref @handle))))))
        unmount! (fn []
                   (when-let [h @handle]
                     (reset! handle nil)
                     (reset! (:closed? h) true)
                     (js/clearInterval (:interval-id h))
                     (when-let [gs (:gpu-state h)]
                       (swap! gs dissoc :on-device-lost :on-device-ready :on-device-error))
                     (when-let [detach! (:detach! @(:xr-session* h))] (detach!))
                     (when-let [p (:platform-host h)] (platform/close! p))
                     (swap! (:binding* h) terminal/close)
                     (when canvas-ref (canvas-ref nil))
                     (when host-ref (host-ref nil))))
        ref! (fn [key]
               (fn [node]
                 (swap! nodes assoc key node)
                 (if node (mount!) (unmount!))))
        canvas-ref! (ref! :canvas)
        container-ref! (ref! :container)
        over-ref! (ref! :over)]
    (fn []
      (let [base [:canvas (assoc canvas-attrs :ref canvas-ref!)]]
        (if platform-view?
          [:div {:ref container-ref! :style {:position "relative"}}
           base
           [:canvas {:ref over-ref! :style {:position "absolute" :inset 0
                                            :width "100%" :height "100%"
                                            :z-index 2 :pointer-events "none"}}]]
          base)))))
