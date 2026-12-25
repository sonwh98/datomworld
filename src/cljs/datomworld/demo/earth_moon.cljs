(ns datomworld.demo.earth-moon
  (:require
    [dao.nao.wgpu :as gpu]
    [dao.nao.wgpu.word :as word]
    [dao.postgraphics.web :as pg]
    [dao.stream :as stream]
    [dao.stream.ringbuffer :as rb]
    [datomworld.demo.earth-moon-batch-core :as batch]
    [datomworld.demo.earth-moon-input :as em-input]
    [datomworld.demo.earth-moon-scene :as scene]
    [datomworld.demo.earth-moon-session :as session]
    [datomworld.demo.responsive :as responsive]
    [datomworld.demo.windowed-refusals :as refusals]
    [reagent.core :as r]))


(def ^:private asset-files
  {:earth "/assets/images/earth_land_ocean_ice_1024.jpg"
   :moon "/assets/images/moon_texture_512.jpg"})


(def ^:private texture-keys {:earth :earth-tex :moon :moon-tex :ring :ring-tex})


(defn- ring
  [capacity]
  (:dao.stream/handle (rb/create! {:dao.stream/type rb/transport-type
                                   rb/capacity-key capacity})))


(defonce ^:private frame-stream (ring 4))
(defonce ^:private connection* (atom nil))
(defonce ^:private canvas* (atom nil))
(defonce ^:private animating?* (r/atom true))


(defn- connection
  [webgpu? canvas]
  (let [requests (ring 64)
        facts (ring 64)]
    {:requests requests
     :facts facts
     :request-cursor (atom (session/reader requests))
     :frame-stream frame-stream
     :session (atom (assoc (session/initial) :fact-cursor (session/reader facts)))
     :textures* (atom {})
     :webgpu? webgpu?
     :canvas canvas
     :gpu* (atom nil)
     :timer* (atom nil)
     :canvas-cleanup* (atom nil)
     :window-cleanup* (atom nil)}))


(defn- publish!
  [{:keys [facts session]} fact]
  (session/emit! facts fact)
  (let [state (swap! session session/drain! facts)]
    (when-let [playback (get-in state [:input :playback])]
      (reset! animating?* (:animating? playback)))
    state))


(defn- reply!
  [{:keys [textures*] :as host} {:keys [id epoch asset]} reply]
  (when (= :loaded (:status reply))
    (swap! textures* assoc (texture-keys asset) (:texture reply)))
  (publish! host (assoc reply :fact :earth-moon/reply :id id :epoch epoch))
  (when (= :failed (:status reply))
    (js/console.error (:message reply))))


(defn- rgba-texture
  [{:keys [image width height]}]
  (let [^js canvas (.createElement js/document "canvas")
        _ (set! (.-width canvas) width)
        _ (set! (.-height canvas) height)
        ^js ctx (.getContext canvas "2d")
        _ (.drawImage ctx image 0 0)
        ^js pixels (.getImageData ctx 0 0 width height)]
    {:width width :height height :data-bytes (js/Uint8Array. (.-data pixels))}))


(defn- texture-reply
  [{:keys [webgpu?]} {:keys [texture] :as reply}]
  (if (and webgpu? texture)
    (try (assoc reply :texture (rgba-texture texture))
         (catch :default e {:status :failed :message (str e)}))
    reply))


(defn- asset-reply!
  [{:keys [session] :as host} {:keys [id epoch] :as req} reply]
  (let [state @session]
    (when (and (= :ready (:phase state))
               (= epoch (:epoch state))
               (= req (get-in state [:pending id])))
      (reply! host req (texture-reply host reply)))))


(defn- metrics
  [width height]
  {:pixel-width (max 1.0 (double width))
   :pixel-height (max 1.0 (double height))
   :dpi-scale 1.0})


(defn- make-ring-canvas
  [width height]
  (let [canvas (.createElement js/document "canvas")
        _ (set! (.-width canvas) width)
        _ (set! (.-height canvas) height)
        ctx (.getContext canvas "2d")
        image-data (.createImageData ctx width height)
        data (.-data image-data)]
    (dotimes [y height]
      (let [v (/ y (max 1 (dec height)))
            b (scene/ring-darkness v)
            r (int (* 255 0.92 b))
            g (int (* 255 0.84 b))
            blue (int (* 255 0.66 b))]
        (dotimes [x width]
          (let [offset (* 4 (+ (* y width) x))]
            (aset data offset r)
            (aset data (+ offset 1) g)
            (aset data (+ offset 2) blue)
            (aset data (+ offset 3) 255)))))
    (.putImageData ctx image-data 0 0)
    {:image canvas, :width width, :height height, :source-id :ring-texture}))


(defn- load-image!
  [host req asset-path]
  (let [img (js/Image.)]
    (set! (.-crossOrigin img) "anonymous")
    (set! (.-onload img)
          (fn []
            (asset-reply! host req {:status :loaded
                                    :texture {:image img
                                              :width (.-naturalWidth img)
                                              :height (.-naturalHeight img)
                                              :source-id asset-path}})))
    (set! (.-onerror img)
          (fn []
            (asset-reply! host req {:status :failed :message (str "Texture load failed: " asset-path)})))
    (set! (.-src img) asset-path)))


(defn- close-host!
  [{:keys [timer* canvas-cleanup* window-cleanup* session gpu*]}]
  (let [[previous _] (reset-vals! gpu* nil)]
    (when-let [device (:device previous)] (stream/close! device)))
  (when-let [id @timer*] (js/clearInterval id))
  (when-let [cleanup @canvas-cleanup*] (cleanup))
  (when-let [cleanup @window-cleanup*] (cleanup))
  (session/close-input! @session))


(declare activate! stop!)


(defn- send!
  [{:keys [gpu*]}]
  (let [{:keys [device request commands]} @gpu*
        command (first commands)
        request (word/add request word/one)]
    (swap! gpu* assoc :request request :commands (next commands)
           :pending {:present? (:dao.nao.wgpu/present? command) :facts []})
    (let [result (stream/append! device (assoc command :dao.nao.wgpu/request request))]
      (when-not (= :dao.stream/ok (:dao.stream/outcome result))
        (throw (ex-info "Earth/Moon WebGPU command rejected"
                        {:op (:dao.nao.wgpu/op command) :result result}))))))


(defn- command-done!
  [{:keys [gpu*] :as host} facts]
  (if (seq (:commands @gpu*))
    (send! host)
    (let [finish! (:finish! @gpu*)]
      (swap! gpu* dissoc :commands :pending :finish!)
      (finish! facts))))


(defn- run-commands!
  [{:keys [gpu*] :as host} commands finish!]
  (swap! gpu* assoc :commands (seq commands) :finish! finish!)
  (send! host))


(defn- command-fact!
  [{:keys [gpu*] :as host} {event :dao.nao.wgpu/event request :dao.nao.wgpu/request
                            sequence :dao.nao.wgpu/sequence :as fact}]
  (let [{current-request :request :keys [pending]} @gpu*
        {issued :sequence :keys [facts present?]} pending
        matching? (= current-request request)]
    (when pending
      (cond
        (and matching? (= :dao.nao.wgpu/dispatched event))
        (swap! gpu* assoc-in [:pending :sequence] sequence)

        (and matching? (= :dao.nao.wgpu/submitted event))
        (swap! gpu* update-in [:pending :facts] conj fact)

        (and matching? (= :dao.nao.wgpu/presented event))
        (if (or (:completed? pending) (and (= :outdated (:dao.nao.wgpu/result fact)) (empty? facts)))
          (command-done! host (conj facts fact))
          (swap! gpu* update :pending assoc :facts (conj facts fact) :presented? true))

        ;; Completion certifies a queue prefix and carries no request id.
        (and (= :dao.nao.wgpu/completed event) issued (word/<=? issued sequence))
        (if (or (not present?) (:presented? pending))
          (command-done! host facts)
          (swap! gpu* assoc-in [:pending :completed?] true))

        (and matching? (= :dao.nao.wgpu/refused event) present?
             (or (refusals/occlusion-refusal? [fact]) (refusals/stale-refusal? [fact])))
        (command-done! host [fact])

        (and matching? (#{:dao.nao.wgpu/refused :dao.nao.wgpu/execution-failed
                          :dao.nao.wgpu/acceptance-unknown} event))
        (throw (ex-info "Earth/Moon WebGPU command failed" fact))

        (and matching? (= :dao.nao.wgpu/diagnostic event))
        (js/console.warn "Earth/Moon WebGPU" (:dao.nao.wgpu/detail fact))))))


(defn- collect-commands
  [commands]
  (fn [_ command] (vswap! commands conj command)))


(defn- gpu-fact!
  [{:keys [gpu*] :as host} canvas open-request fact]
  (when @gpu*
    (try
      (case (:dao.nao.wgpu/event fact)
        :dao.nao.wgpu/ready
        (let [commands (volatile! [])]
          (batch/install-program! (collect-commands commands) (:ctx @gpu*))
          (run-commands! host @commands
                         (fn [_]
                           (reply! host open-request {:status :ready :metrics (:metrics open-request)})
                           (activate! host canvas))))
        (:dao.nao.wgpu/lost :dao.nao.wgpu/closed)
        (throw (ex-info "Earth/Moon WebGPU stream ended" fact))
        (command-fact! host fact))
      (catch :default e
        (js/console.error e)
        (stop!)))))


(defn- open-gpu!
  [{:keys [gpu*] :as host} canvas req]
  (let [facts-writer (reify stream/IDaoStreamWriter
                       (append!
                         [_ fact]
                         ;; Leave the adapter's fact delivery and state update turn first.
                         (js/queueMicrotask #(gpu-fact! host canvas req fact))
                         (stream/outcome-result :dao.stream/ok)))
        device (gpu/open-stream {:identity :earth-moon :facts facts-writer :surfaces {:main canvas}})]
    (reset! gpu* {:device device :request word/zero
                  :ctx {:refs (atom {}) :generation (atom 0)}
                  :state (atom {:next-req 1})})
    nil))


(defn- gpu-render!
  [{:keys [gpu* textures*] :as host} {:keys [frame metrics] :as req}]
  (let [{:keys [ctx state]} @gpu*
        commands (volatile! [])
        collect! (collect-commands commands)
        textures @textures*]
    (when (not= metrics (:metrics @state))
      ;; configure! also installs depth at the new extent.
      (batch/configure! collect! ctx state metrics))
    (when (not= textures (:textures @state))
      (let [assets (into {} (keep (fn [[kind key]]
                                    (when-let [texture (get textures key)]
                                      [kind (assoc texture :key kind :resource/kind :rgba)])))
                         texture-keys)
            cache (batch/textures! collect! ctx state assets)]
        (swap! state assoc :textures textures :cache cache)))
    (let [{:keys [command] :as prepared} (batch/present-frame! collect! ctx state (:cache @state) batch/limits frame)]
      (run-commands! host (conj @commands command)
                     (fn [facts]
                       (let [reconfigure (fn [_ state _] (swap! state dissoc :metrics))
                             {:keys [outcome]} (batch/finish-frame! reconfigure ctx state prepared facts)]
                         (reply! host req {:status outcome})))))
    nil))


(defn- interpret!
  [{:keys [frame-stream webgpu? canvas] :as host} {:keys [op asset frame metrics] :as req}]
  (case op
    :earth-moon/open (if webgpu? (open-gpu! host canvas req) {:status :ready :metrics metrics})
    :earth-moon/read-asset (case asset
                             :ring (texture-reply host {:status :loaded :texture (make-ring-canvas 4 256)})
                             (:earth :moon) (do (load-image! host req (asset-files asset)) nil))
    :earth-moon/render (if webgpu?
                         (gpu-render! host req)
                         (do (pg/put-frame! frame-stream frame) {:status :presented}))
    :earth-moon/close (do (close-host! host) {:status :closed})))


(defn- exchange!
  [{:keys [requests facts request-cursor session webgpu?] :as host} op data]
  (let [[state request] (session/request @session op data)]
    (session/emit! requests request)
    (reset! session state)
    (let [result (stream/next requests @request-cursor)]
      (when-not (= :dao.stream/ok (:dao.stream/outcome result))
        (throw (ex-info "Earth/Moon request read failed" result)))
      (reset! request-cursor (:dao.stream/cursor result))
      (let [req (:dao.stream/value result)
            reply (try (interpret! host req)
                       (catch :default e {:status :failed :message (str e)}))]
        (when reply
          (reply! host req reply)
          (when (and webgpu? (= :earth-moon/render op) (= :failed (:status reply)))
            (stop!)))
        (when (= op :earth-moon/close)
          (stream/close! requests)
          (stream/close! facts)
          (swap! session session/drain! facts))))))


(defn- render!
  [{:keys [session textures* webgpu? gpu*] :as host}]
  (let [state @session]
    (when (and (= :ready (:phase state)) (:available? state) (not (:stop? state))
               (nil? (:pending @gpu*)))
      (exchange! host :earth-moon/render
                 {:frame (if webgpu? (session/frame state) (session/frame state @textures*))}))))


(defn- surface!
  [{:keys [session] :as host} metrics available?]
  (let [state @session]
    (when (and (= :ready (:phase state))
               (or (not= metrics (:metrics state))
                   (not= available? (:available? state))))
      (let [reads (filter #(= :earth-moon/read-asset (:op %)) (vals (:pending state)))]
        ;; Retire pending reads in their own epoch and reissue after the surface changes.
        (doseq [req reads] (reply! host req {:status :superseded}))
        (publish! host {:fact :earth-moon/surface :epoch (inc (:epoch state))
                        :metrics metrics :available? available?})
        (doseq [{:keys [asset]} reads]
          (exchange! host :earth-moon/read-asset {:asset asset})))
      (render! host))))


(defn stop!
  []
  (when-let [{:keys [session] :as host} @connection*]
    (reset! connection* nil)
    (when (= :ready (:phase @session))
      (publish! host {:fact :earth-moon/stop :epoch (:epoch @session)}))
    (exchange! host :earth-moon/close {}))
  :stopped)


(defn- input!
  [{:keys [session] :as host} packet]
  (when (= :ready (:phase @session))
    (publish! host {:fact :earth-moon/input :epoch (:epoch @session) :packet packet})
    (render! host)))


(defn- tick!
  [{:keys [session] :as host}]
  (when (= :ready (:phase @session))
    (publish! host {:fact :earth-moon/tick :epoch (:epoch @session) :time-ms (js/Date.now)})
    (render! host)))


(def ^:private locations {1 :left, 2 :right, 3 :numpad})


(defn- native-key
  [^js e phase code]
  {:phase phase,
   :code code,
   :logical (em-input/logical-key (.-key e)),
   :location (get locations (.-location e) :standard),
   :modifiers (cond-> #{}
                (.-altKey e) (conj :alt)
                (.-ctrlKey e) (conj :control)
                (.-metaKey e) (conj :meta)
                (.-shiftKey e) (conj :shift)),
   :repeat? (.-repeat e),
   :time-us (js/Math.floor (* 1000 (.-timeStamp e)))})


(defn- key-handler
  [host phase]
  (fn [^js e]
    (let [code (em-input/browser-code (.-code e))]
      (when (contains? em-input/handled-codes code)
        (.preventDefault e)
        (input! host (assoc (native-key e phase code) :input/kind :input/keyboard))))))


(defn- window-listeners
  [host]
  {"keydown" (key-handler host :down)
   "keyup" (key-handler host :up)
   "focus" (fn [_] (input! host {:input/kind :input/focus-gained}))
   "blur" (fn [_] (input! host {:input/kind :input/focus-lost}))})


(def ^:private pointer-phases
  {"pointerdown" :down,
   "pointermove" :move,
   "pointerup" :up,
   "pointercancel" :cancel,
   "lostpointercapture" :cancel})


(defn- pointer-type
  [^js e]
  (case (.-pointerType e)
    "touch" :touch
    "pen" :stylus
    :mouse))


(defn- native-pointer
  [^js e phase ^js canvas]
  (let [rect (.getBoundingClientRect canvas)]
    {:phase phase,
     :id (.-pointerId e),
     :type (pointer-type e),
     :buttons (.-buttons e),
     :position {:x (- (.-clientX e) (.-left rect)),
                :y (- (.-clientY e) (.-top rect))},
     :pressure (.-pressure e),
     :time-us (js/Math.floor (* 1000 (.-timeStamp e)))}))


(defn- canvas-metrics
  [^js canvas]
  (metrics (.-clientWidth canvas) (.-clientHeight canvas)))


(defn- install-canvas!
  [{:keys [session canvas-cleanup*] :as host} ^js canvas]
  (when-let [cleanup @canvas-cleanup*]
    (cleanup)
    (reset! canvas-cleanup* nil))
  (if canvas
    (let [handlers (into {}
                         (map (fn [[kind phase]]
                                [kind
                                 (fn [^js e]
                                   (when (= :down phase)
                                     (.setPointerCapture canvas (.-pointerId e)))
                                   (input! host (assoc (native-pointer e phase canvas)
                                                       :input/kind :input/pointer)))]))
                         pointer-phases)
          resize! (fn []
                    (let [m (canvas-metrics canvas)]
                      (surface! host m (and (pos? (.-clientWidth canvas))
                                            (pos? (.-clientHeight canvas))))))
          observer (when (exists? js/ResizeObserver)
                     (doto (js/ResizeObserver. (fn [_] (resize!)))
                       (.observe canvas)))]
      (set! (.. canvas -style -touchAction) "none")
      (doseq [[kind handler] handlers]
        (.addEventListener canvas kind handler))
      (reset! canvas-cleanup*
              (fn []
                (doseq [[kind handler] handlers]
                  (.removeEventListener canvas kind handler))
                (when observer (.disconnect observer))))
      (resize!))
    (surface! host (:metrics @session) false)))


(defn- canvas-ref!
  [canvas]
  (reset! canvas* canvas)
  (when-let [host @connection*]
    (install-canvas! host canvas)))


(defn dispose!
  []
  (stop!)
  :disposed)


(defn- activate!
  [{:keys [timer* window-cleanup*] :as host} canvas]
  (let [listeners (window-listeners host)]
    (doseq [[kind handler] listeners]
      (.addEventListener js/window kind handler))
    (reset! window-cleanup* (fn []
                              (doseq [[kind handler] listeners]
                                (.removeEventListener js/window kind handler))))
    (doseq [asset [:earth :moon :ring]]
      (exchange! host :earth-moon/read-asset {:asset asset}))
    (reset! timer* (js/setInterval #(tick! host) scene/frame-interval-ms))
    (install-canvas! host canvas)
    (tick! host)))


(defn start!
  []
  (when-not @connection*
    (let [canvas @canvas*
          {:keys [session] :as host} (connection (pg/gpu-available?) canvas)]
      (reset! connection* host)
      (exchange! host :earth-moon/open {:mode :window :drag-action :scrub
                                        :metrics (if canvas (canvas-metrics canvas) (metrics 800 600))})
      (case (:phase @session)
        :ready (activate! host canvas)
        :opening nil
        (stop!))))
  :started)


(defn- button-key!
  [code]
  (when-let [host @connection*]
    (doseq [phase [:down :up]]
      (input! host {:input/kind :input/keyboard :phase phase :code code}))))


(defn- canvas-view
  []
  (r/create-class
    {:display-name "earth-moon-canvas",
     :component-did-mount
     (fn [_] (start!)),
     :component-will-unmount
     (fn [_] (dispose!)),
     :reagent-render
     (fn []
       (let [attrs {:style (assoc (responsive/canvas-frame-style
                                    {:max-width 860,
                                     :min-height 300,
                                     :height-vh 60,
                                     :max-height 720,
                                     :border-color "rgba(210,220,255,0.24)",
                                     :border-radius 22,
                                     :background "#040612",
                                     :box-shadow "0 30px 100px rgba(0,0,0,0.55)"})
                                  :cursor "grab")}]
         (if (pg/gpu-available?)
           [:canvas (assoc attrs :ref canvas-ref!)]
           [pg/postgraphics-widget frame-stream :canvas-attrs attrs
            :canvas-ref canvas-ref!
            :resolve-resource (fn [source _state] source)])))}))


(defn main-view
  []
  (let [animating? @animating?*]
    [:div
     {:style
      {:min-height "100vh",
       :padding "84px 28px 32px",
       :background
       "radial-gradient(circle at 70% 18%, #2a234d 0, #091123 38%, #03050d 100%)",
       :color "#edf5ff",
       :font-family "Avenir Next, ui-sans-serif, sans-serif"}}
     [:div {:style {:max-width "1160px", :margin "0 auto"}}
      [:div
       {:style {:display "flex",
                :justify-content "space-between",
                :gap "24px",
                :align-items "end",
                :flex-wrap "wrap",
                :margin-bottom "22px"}}
       [:div
        [:div
         {:style {:letter-spacing "0.18em",
                  :text-transform "uppercase",
                  :color "#b6c7ff",
                  :font-size "12px"}} "dao.postgraphics 3d ops"]
        [:h1
         {:style {:font-size "clamp(34px, 5vw, 64px)",
                  :line-height "0.95",
                  :margin "8px 0 0"}} "Earth and Moon"]]
       [:div {:style {:display "flex", :gap "10px", :flex-wrap "wrap"}}
        [:button
         {:on-click #(button-key! :space),
          :style {:padding "10px 14px",
                  :border-radius "999px",
                  :border "1px solid #7186c7",
                  :background (if animating? "#e3e9ff" "#111a31"),
                  :color (if animating? "#081020" "#edf5ff"),
                  :cursor "pointer"}} (if animating? "Pause" "Animate")]
        [:button
         {:on-click #(button-key! :key-r),
          :style {:padding "10px 14px",
                  :border-radius "999px",
                  :border "1px solid #7186c7",
                  :background "#111a31",
                  :color "#edf5ff",
                  :cursor "pointer"}} "Reset"]]]
      [:div
       {:style {:display "grid",
                :grid-template-columns (responsive/auto-fit-grid 320),
                :gap "24px",
                :align-items "start"}} [canvas-view]
       [:aside
        {:style {:padding "18px",
                 :border "1px solid rgba(210,220,255,0.22)",
                 :border-radius "16px",
                 :background "rgba(7, 12, 28, 0.74)",
                 :line-height "1.55"}}
        [:h2 {:style {:margin "0 0 10px", :font-size "18px"}} "Controls"]
        [:ul {:style {:margin "0 0 14px", :padding-left "20px", :color "#c2cee8"}}
         [:li [:strong "Drag left / right"] " scrubs forwards and backwards"]
         [:li [:strong "Tap / click"] " or " [:strong "Space"] " pauses or resumes"]
         [:li [:strong "Left / Right arrows"] " play backwards or forwards"]
         [:li [:strong "Up / Down arrows"] " adjust speed (0.25x–4x); " [:strong "R"] " resets"]]
        [:h2 {:style {:margin "0 0 10px", :font-size "18px"}}
         "Postgraphics Program"]
        [:p {:style {:color "#c2cee8", :margin "0 0 12px"}}
         [:code "earth-moon-session"] " consumes input, surface, tick, and reply facts from "
         [:code "dao.stream"] ". The browser interprets requests to load textures and "
         "submit the scene's frame to the renderer."]
        [:p {:style {:color "#8391b7", :font-size "13px", :margin "0"}}
         [:code "dao.nao.wgpu"] " submits mesh frames with depth testing and textured fragments through "
         [:code "dao.nao.wgpu.web"] ". The demo uses the Canvas2D widget when WebGPU is unavailable."]]]]]))
