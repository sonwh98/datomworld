(ns dao.postgraphics.web.xr
  "v9 WebXR adapter for the browser terminal: the navigator.xr session
   lifecycle, the :xr/frame-begin and :xr/session-state events the shared
   renderer consumes, the -8 capability gates of an attach request, and
   6-DoF input normalized to :runtime/source :xr packets for
   dao.gui.event.

   Pure normalization comes first — poses, rays, eyes, capabilities, attach
   refusals and input packets are plain data in, plain data out, so tests
   drive them without a headset.  The navigator.xr binding below only
   translates WebXR objects into those functions' inputs and appends their
   outputs to streams.  Pixels reach a headset through an injected
   presenter port; without one an attach refuses explicitly (-8) rather than
   silently falling back."
  (:require [dao.postgraphics.math :as math]))


;; ---------------------------------------------------------------------------
;; Capabilities and the attach gate
;; ---------------------------------------------------------------------------

(def session-modes
  "WebXR session mode -> the :xr/mode keyword."
  {"immersive-vr" :immersive-vr, "immersive-ar" :immersive-ar})


(def blend-modes
  "WebXR environment blend mode -> the :xr/environment-blend keyword."
  {"opaque" :opaque, "alpha-blend" :alpha-blend, "additive" :additive})


(defn capabilities
  "The :xr/capabilities map (v9 §2.1) of a session's observed facts, in the
   shape mock-wgpu answers :xr/ready with.  WebXR lets an application
   observe the blend mode but not request one, so `:environment-blend` is
   the one mode the session runs; foveation and multiview are what the
   presenter port reports (none by default); compositor layers need the
   \"layers\" feature."
  [{:keys [modes environment-blend foveation-levels multiview? max-quad-layers
           eye-width eye-height]}]
  {:modes (into #{} (keep session-modes) (or modes [])),
   :environment-blends (into #{} (keep blend-modes) (or environment-blend [])),
   :foveation-levels (set (or foveation-levels [:none])),
   :multiview? (boolean multiview?),
   :max-quad-layers (or max-quad-layers 0),
   :eye-width (or eye-width 0), :eye-height (or eye-height 0)})


(defn session-init
  "The XRSessionInit of an attach request, as data.  The reference space
   (local-floor), compositor layers and hand tracking are optional
   features: a session without them still starts, and each capability is
   then simply absent."
  [{:keys [xr/mode]}]
  {:mode (name mode),
   :optionalFeatures ["local-floor" "layers" "hand-tracking"]})


(defn attach-refusal
  "Why an :xr/attach-session request cannot be realized on a session with
   `capabilities` — :mode, :environment-blend, :foveation or :multiview — or
   nil when it can.  Mirrors mock-wgpu's session gate: an unsupported blend,
   foveation or multiview mode refuses explicitly, never silently degrades."
  [capabilities {:keys [xr/mode xr/environment-blend xr/foveation xr/multiview?]
                 :or {environment-blend :opaque, foveation :none}}]
  (cond
    (not (contains? (:modes capabilities) mode)) :mode
    (not (contains? (:environment-blends capabilities) environment-blend)) :environment-blend
    (not (contains? (:foveation-levels capabilities) foveation)) :foveation
    (and multiview? (not (:multiview? capabilities))) :multiview
    :else nil))


;; ---------------------------------------------------------------------------
;; Poses, rays and eyes
;; ---------------------------------------------------------------------------

(defn forward
  "The -Z axis of a unit quaternion [x y z w]: WebXR's view and pointer
   forward.  Rotating (0 0 -1) gives (-2(wy + zx), 2(wx - zy), 2(x²+y²) - 1)."
  [[x y z w]]
  [(* -2.0 (+ (* w y) (* z x))),
   (* 2.0 (- (* w x) (* z y))),
   (- (* 2.0 (+ (* x x) (* y y))) 1.0)])


(defn pose
  "An XRRigidTransform's position and orientation as a dao pose."
  [{:keys [position orientation]}]
  {:position (mapv double position), :orientation (mapv double orientation)})


(defn ray
  "The targeting ray of a pose: its origin and its forward direction (a
   unit vector, as dao.gui.event's envelope requires)."
  [{:keys [position orientation]}]
  {:origin (mapv double position), :direction (forward orientation)})


(defn gl-proj->wgpu
  "Convert an OpenGL / WebXR [-w, w] column-major projection matrix into
   WebGPU / dao.postgraphics [0, w] clip space: z' = 0.5 * (z + w)."
  [m]
  (let [orig (mapv double m)]
    (reduce (fn [out i]
              (assoc out i (* 0.5 (+ (nth orig i) (nth orig (inc i))))))
            orig [2 6 10 14])))


(defn eye
  "One eye of :xr/frame-begin: the inverse of the view transform's
   column-major matrix as the view matrix, the asymmetric WebXR projection
   matrix converted from OpenGL [-w, w] to WebGPU [0, w], the eye position
   and its viewport."
  [{:keys [matrix projection-matrix position]} viewport]
  {:view-matrix (math/mat4-invert (mapv double matrix)),
   :projection-matrix (gl-proj->wgpu projection-matrix),
   :position (mapv double position), :viewport viewport})


(defn frame-begin
  [{:keys [xr/session-epoch xr/frame-seq predicted-display-time-us should-render?
           head-pose eyes]}]
  {:event :xr/frame-begin, :xr/session-epoch session-epoch, :xr/frame-seq frame-seq,
   :xr/predicted-display-time-us predicted-display-time-us,
   :xr/should-render? should-render?, :xr/head-pose head-pose, :xr/eyes eyes})


(defn session-state
  [session-epoch state]
  {:event :xr/session-state, :xr/session-epoch session-epoch, :state state})


;; ---------------------------------------------------------------------------
;; 6-DoF input (v9 §4.2)
;; ---------------------------------------------------------------------------

(defn- input-packet
  [base source-id tracking-state phase]
  (let [packet (assoc base :xr/source-id source-id, :xr/tracking-state tracking-state,
                      :phase phase)]
    (cond-> (if (nil? (:grip-pose packet))
              (dissoc packet :grip-pose)
              packet)
      (= :lost tracking-state) (dissoc :ray :grip-pose :select-value :squeeze-value))))


(defn input-packets
  "[state packets] of one XR frame's input sources.

   `inputs` are normalized sources — {:xr/source-id :ray {:origin :direction}
   :grip-pose :select-value :squeeze-value}, each already in stage space —
   and `state` is {:tracking {source-id {:down? :tracked?}} :input-seq n}.
   Packets come out in canonical source order with gapless :input-seq, as
   dao.gui.event's reducer requires.  A source whose pose is absent, or
   that vanished from the frame, emits one :phase :cancel under
   :xr/tracking-state :lost — never a synthesized :up (v9 §4.3)."
  [{:keys [tracking input-seq] :or {tracking {} input-seq 0}} base inputs]
  (let [order (fn [xs] (sort-by pr-str xs))
        emit (fn [[tracking seq packets] source-id input phase tracking-state]
               (let [seq (inc seq)]
                 [(if (= :lost tracking-state)
                    (dissoc tracking source-id)
                    (assoc tracking source-id
                           {:down? (pos? (or (:select-value input) 0.0)), :tracked? true}))
                  seq
                  (conj packets
                        (input-packet (merge (dissoc input :xr/source-id)
                                             base
                                             {:input-seq seq})
                                      source-id tracking-state phase))]))
        present (into #{} (map :xr/source-id) inputs)
        ;; a tracked source that vanished from the frame is a lost contact
        [tracking seq packets]
        (reduce (fn [acc source-id] (emit acc source-id nil :cancel :lost))
                [tracking input-seq []]
                (order (remove present (keys tracking))))
        [tracking seq packets]
        (reduce (fn [acc input]
                  (let [source-id (:xr/source-id input)
                        previous (get (first acc) source-id)
                        down? (pos? (or (:select-value input) 0.0))]
                    (cond
                      (nil? (:ray input))
                      (if (:tracked? previous)
                        (emit acc source-id nil :cancel :lost)
                        acc)

                      :else
                      (emit acc source-id input
                            (cond
                              (or (nil? previous) (not (:tracked? previous)))
                              (if down? :down :hover)
                              (and down? (not (:down? previous))) :down
                              (and (not down?) (:down? previous)) :up
                              down? :move
                              :else :hover)
                            :tracked))))
                [tracking seq packets]
                (order inputs))]
    [{:tracking tracking, :input-seq seq} packets]))


(defn unsupported!
  [reason]
  (throw (ex-info (str "WebXR unsupported: " (name reason))
                  {:event :wgpu/unsupported :code -8 :reason reason
                   :dao.postgraphics/reason :wgpu/unsupported})))


(defn- transform-pose
  [^js transform]
  (let [^js p (.-position transform)
        ^js q (.-orientation transform)]
    (pose {:position [(.-x p) (.-y p) (.-z p)]
           :orientation [(.-x q) (.-y q) (.-z q) (.-w q)]})))


(defn- assign-source-id!
  [^js ids ^js source]
  (or (.get ids source)
      (let [used (set (js/Array.from (.values ids)))
            preferred (case (.-handedness source)
                        "left" :left-hand
                        "right" :right-hand
                        (when (= "gaze" (.-targetRayMode source)) :gaze))
            id (if (and preferred (not (contains? used preferred)))
                 preferred
                 (keyword (str "controller-" (.-size ids))))]
        (.set ids source id)
        id)))


(defn- source-input
  [^js frame space ids buttons ^js source]
  (let [source-id (assign-source-id! ids source)
        ^js target (.getPose frame (.-targetRaySpace source) space)
        ^js grip (when-let [grip-space (.-gripSpace source)]
                   (.getPose frame grip-space space))]
    (cond-> {:xr/source-id source-id
             :ray (when target (ray (transform-pose (.-transform target))))
             :select-value (if (contains? (:select buttons) source) 1.0 0.0)
             :squeeze-value (if (contains? (:squeeze buttons) source) 1.0 0.0)}
      grip (assoc :grip-pose (transform-pose (.-transform grip))))))


(defn native-presenter
  "Projection-layer presenter for an XR-compatible GPU device."
  [^js device]
  (when (and device (exists? js/XRGPUBinding))
    (fn [^js session]
      (let [^js binding (js/XRGPUBinding. session device)
            format (.getPreferredColorFormat binding)
            ^js layer (.createProjectionLayer
                        binding #js {:colorFormat format :depthStencilFormat "depth24plus-stencil8"})]
        (.updateRenderState session #js {:layers #js [layer]})
        {:capabilities {:eye-width (.-textureWidth layer)
                        :eye-height (.-textureHeight layer)}
         :eye-target
         (fn [^js view]
           (let [^js image (.getViewSubImage binding layer view)
                 descriptor (.getViewDescriptor image)
                 ^js color (.-colorTexture image)
                 ^js depth (.-depthStencilTexture image)
                 ^js vp (.-viewport image)]
             {:view (.createView color descriptor)
              :depth-view (when depth (.createView depth descriptor))
              :depth-format (when depth (.-format depth))
              :color-format format
              :width (.-width color) :height (.-height color)
              :viewport [(.-x vp) (.-y vp) (.-width vp) (.-height vp)]}))}))))


(defn attach!
  "Request a session from a user gesture. Emit host events and normalized
   input through the supplied local sinks. on-frame! runs inside XR RAF
   while the eye attachments are valid. Returns a promise of an attachment."
  [request {:keys [xr-system presenter session-epoch generation-id emit! input!
                   on-frame! next-runtime-seq!]
            :or {session-epoch 1 emit! (fn [_]) input! (fn [_])
                 on-frame! (fn [_])}}]
  (let [^js system (or xr-system (when (exists? js/navigator) (.-xr js/navigator)))
        session* (atom nil)
        finish* (atom nil)
        report! (fn [error]
                  (emit! (merge (select-keys request [:req/id :surface/id])
                                {:event :wgpu/unsupported :code -8 :reason :session}
                                (ex-data error)))
                  nil)]
    (if-not (and system presenter (some #{(:xr/mode request)} (vals session-modes)))
      (js/Promise.resolve
        (report! (ex-info "XR presenter or mode unavailable"
                          {:reason (cond
                                     (not presenter) :presenter
                                     (not system) :session
                                     :else :mode)})))
      (let [init (session-init request)]
        (-> (.requestSession system (:mode init)
                             (clj->js (assoc (dissoc init :mode)
                                             :requiredFeatures ["webgpu"])))
            (.then
              (fn [^js session]
                (reset! session* session)
                (let [{:keys [eye-target submit-layers!]
                       facts :capabilities} (presenter session)
                      caps (capabilities
                             (cond-> (assoc facts :modes [(:mode init)]
                                            :environment-blend [(or (.-environmentBlendMode session) "opaque")])
                               (not submit-layers!) (assoc :max-quad-layers 0)))]
                  (when-not eye-target (unsupported! :presenter))
                  (when-let [reason (attach-refusal caps request)] (unsupported! reason))
                  (-> (.requestReferenceSpace session "local-floor")
                      (.catch (fn [_] (.requestReferenceSpace session "local")))
                      (.then
                        (fn [space]
                          (let [active? (atom true)
                                frame-seq (atom 0)
                                first-time (atom nil)
                                buttons (atom {})
                                ids (js/Map.)
                                tracking (atom {})
                                last-base (atom nil)
                                raf (atom nil)
                                listeners (atom {})
                                listen! (fn [kind f]
                                          (swap! listeners assoc kind f)
                                          (.addEventListener session kind f))
                                visibility! (fn []
                                              (emit! (session-state
                                                       session-epoch
                                                       (case (.-visibilityState session)
                                                         "visible" :focused
                                                         "visible-blurred" :visible
                                                         :synchronized))))
                                inputs! (fn [base inputs]
                                          (let [[state packets] (input-packets @tracking base inputs)]
                                            (reset! tracking state)
                                            (doseq [packet packets]
                                              (input! {:runtime/source :xr
                                                       :runtime/seq (if next-runtime-seq!
                                                                      (next-runtime-seq!)
                                                                      (:input-seq packet))
                                                       :runtime/time-us (:time-us packet)
                                                       :runtime/value packet}))))
                                finish! (fn [state]
                                          (when (compare-and-set! active? true false)
                                            (when-let [id @raf] (.cancelAnimationFrame session id))
                                            (doseq [[kind f] @listeners]
                                              (.removeEventListener session kind f))
                                            (when-let [base @last-base] (inputs! base []))
                                            (emit! (session-state session-epoch state))))]
                            (reset! finish* finish!)
                            (listen! "end" #(finish! :lost))
                            (listen! "visibilitychange" visibility!)
                            (doseq [[kind field down?] [["selectstart" :select true]
                                                        ["selectend" :select false]
                                                        ["squeezestart" :squeeze true]
                                                        ["squeezeend" :squeeze false]]]
                              (listen! kind (fn [^js event]
                                              (swap! buttons update field
                                                     (fnil (if down? conj disj) #{})
                                                     (.-inputSource event)))))
                            (emit! (merge (select-keys request [:req/id :surface/id
                                                                :device-epoch :surface-epoch])
                                          {:event :xr/ready :xr/session-epoch session-epoch
                                           :xr/capabilities caps}))
                            (visibility!)
                            (letfn [(frame!
                                      [time ^js frame]
                                      (when @active?
                                        (reset! raf (.requestAnimationFrame session frame!))
                                        (compare-and-set! first-time nil time)
                                        (let [seq (swap! frame-seq inc)
                                              us (js/Math.round (* 1000 (- time @first-time)))
                                              ^js head (.getViewerPose frame space)
                                              views (when head (array-seq (.-views head)))
                                              stereo (into {}
                                                           (for [^js view views
                                                                 :let [id (keyword (.-eye view))]
                                                                 :when (#{:left :right} id)]
                                                             [id (eye-target view)]))
                                              eyes (into {}
                                                         (for [^js view views
                                                               :let [id (keyword (.-eye view))
                                                                     ^js t (.-transform view)]
                                                               :when (contains? stereo id)]
                                                           [id (eye {:matrix (vec (js/Array.from (.-matrix t)))
                                                                     :projection-matrix (vec (js/Array.from (.-projectionMatrix view)))
                                                                     :position (:position (transform-pose t))}
                                                                    (get-in stereo [id :viewport]))]))
                                              event (frame-begin
                                                      {:xr/session-epoch session-epoch :xr/frame-seq seq
                                                       :predicted-display-time-us us
                                                       :should-render? (= 2 (count eyes))
                                                       :head-pose (when head (transform-pose (.-transform head)))
                                                       :eyes eyes})
                                              base (cond-> {:input/kind :xr-pointer
                                                            :xr/session-epoch session-epoch :xr/frame-seq seq
                                                            :time-us us}
                                                     generation-id (assoc :generation-id generation-id))]
                                          (reset! last-base base)
                                          (emit! event)
                                          (inputs! base (mapv #(source-input frame space ids @buttons %)
                                                              (array-seq (or (.-inputSources session) #js []))))
                                          (when (:xr/should-render? event)
                                            (on-frame! (assoc event :eye-targets stereo
                                                              :xr/capabilities caps
                                                              :xr/environment-blend (:xr/environment-blend request :opaque)
                                                              :xr/multiview? (:xr/multiview? request)
                                                              :submit-layers! submit-layers!))))))]
                              (reset! raf (.requestAnimationFrame session frame!)))
                            {:xr/session-epoch session-epoch
                             :detach! (fn []
                                        (when @active?
                                          (finish! :stopping)
                                          (-> (js/Promise.resolve (.end session))
                                              (.then #(emit! (session-state session-epoch :idle))))))})))))))
            (.catch (fn [error]
                      (when-let [finish! @finish*] (finish! :lost))
                      (when-let [^js session @session*]
                        (.catch (js/Promise.resolve (.end session)) (fn [_] nil)))
                      (report! error))))))))
