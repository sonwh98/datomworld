(ns datomworld.demo.earth-moon
  (:require
    [clojure.string :as str]
    [dao.nao.wgpu :as gpu]
    [dao.nao.wgpu.word :as word]
    [dao.postgraphics.web :as pg]
    [dao.stream :as stream]
    [datomworld.demo.earth-moon-batch-core :as batch]
    [datomworld.demo.earth-moon-host :as host]
    [datomworld.demo.earth-moon-input :as em-input]
    [datomworld.demo.earth-moon-scene :as scene]
    [datomworld.demo.earth-moon-session :as session]
    [datomworld.demo.earth-moon-vm :as em-vm]
    [datomworld.demo.responsive :as responsive]
    [datomworld.demo.windowed-refusals :as refusals]
    [reagent.core :as r]))


(defn yin-vm-query?
  "Return true when URL query string enables the yin.vm driver
   (`?yin-vm=1`, `?yin-vm=true`, `?yin-vm=yes`, or `?driver=yin-vm`)."
  [search]
  (if (or (nil? search) (str/blank? search))
    false
    (let [query (if (str/starts-with? search "?") (subs search 1) search)]
      (boolean
        (some (fn [part]
                (let [[k v] (str/split part #"=" 2)]
                  (or (and (= "yin-vm" k) (contains? #{"1" "true" "yes"} v))
                      (and (= "driver" k) (= "yin-vm" v)))))
              (str/split query #"&"))))))


(defn- url-yin-vm?
  []
  (boolean
    (when (exists? js/window)
      (when-let [loc (.-location js/window)]
        (yin-vm-query? (.-search loc))))))


(def ^:private asset-files
  {:earth "/assets/images/earth_land_ocean_ice_1024.jpg"
   :moon "/assets/images/moon_texture_512.jpg"})


(def ^:private texture-keys {:earth :earth-tex :moon :moon-tex :ring :ring-tex})


(defonce ^:private frame-stream (host/ring 4))
(defonce ^:private connection* (atom nil))
(defonce ^:private canvas* (atom nil))
(defonce ^:private animating?* (r/atom true))
(defonce ^:private yin-vm?* (r/atom (url-yin-vm?)))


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


(defn- current-state
  [h]
  (host/session-state h))


(defn- sync-animating!
  [state]
  (when-let [playback (get-in state [:input :playback])]
    (reset! animating?* (:animating? playback))))


(defn- store-asset-reply!
  [{:keys [textures*]} {:keys [asset]} reply]
  (when (= :loaded (:status reply))
    (swap! textures* assoc (texture-keys asset) (:texture reply)))
  (when (= :failed (:status reply))
    (js/console.error (:message reply))))


(defn sanitize-vm-reply
  "Strip raw host texture payloads (`:texture`) before crossing into `yin.vm`,
   retaining plain machine-data metadata (`:status`, `:width`, `:height`,
   `:source-id`, `:message`)."
  [reply]
  (em-vm/sanitize-fact reply))


(defn- pump-vm!
  [h]
  (host/pump! h)
  (when (host/halted? h)
    (when (identical? h @connection*)
      (reset! connection* nil))))


(defn- reply!
  [h req reply]
  (let [settled (host/reply! h req reply)]
    (when (and (host/yin-vm? h) (host/halted? h) (identical? h @connection*))
      (reset! connection* nil))
    settled))


(defn- asset-reply!
  [h req reply]
  (host/asset-reply! h req (texture-reply h reply)))


(defn- metrics
  [width height]
  {:pixel-width (max 1.0 (double width))
   :pixel-height (max 1.0 (double height))
   :dpi-scale 1.0})


(defn- canvas-metrics
  [^js canvas]
  (metrics (.-clientWidth canvas) (.-clientHeight canvas)))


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
  [h req asset-path]
  (let [img (js/Image.)]
    (set! (.-crossOrigin img) "anonymous")
    (set! (.-onload img)
          (fn []
            (asset-reply! h req {:status :loaded
                                 :texture {:image img
                                           :width (.-naturalWidth img)
                                           :height (.-naturalHeight img)
                                           :source-id asset-path}})))
    (set! (.-onerror img)
          (fn []
            (asset-reply! h req {:status :failed :message (str "Texture load failed: " asset-path)})))
    (set! (.-src img) asset-path)))


(defn- close-host!
  [{:keys [timer* canvas-cleanup* window-cleanup* session gpu* yin-vm?]}]
  (let [[previous _] (reset-vals! gpu* nil)]
    (when-let [device (:device previous)] (stream/close! device)))
  (when-let [id (first (reset-vals! timer* nil))] (js/clearInterval id))
  (when-let [cleanup (first (reset-vals! canvas-cleanup* nil))] (cleanup))
  (when-let [cleanup (first (reset-vals! window-cleanup* nil))] (cleanup))
  (when-not yin-vm?
    (session/close-input! @session)))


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
  [{:keys [gpu*] :as h} facts]
  (if (seq (:commands @gpu*))
    (send! h)
    (let [finish! (:finish! @gpu*)]
      (swap! gpu* dissoc :commands :pending :finish!)
      (finish! facts))))


(defn- run-commands!
  [{:keys [gpu*] :as h} commands finish!]
  (swap! gpu* assoc :commands (seq commands) :finish! finish!)
  (send! h))


(defn- command-fact!
  [{:keys [gpu*] :as h} {event :dao.nao.wgpu/event request :dao.nao.wgpu/request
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
          (command-done! h (conj facts fact))
          (swap! gpu* update :pending assoc :facts (conj facts fact) :presented? true))

        ;; Completion certifies a queue prefix and carries no request id.
        (and (= :dao.nao.wgpu/completed event) issued (word/<=? issued sequence))
        (if (or (not present?) (:presented? pending))
          (command-done! h facts)
          (swap! gpu* assoc-in [:pending :completed?] true))

        (and matching? (= :dao.nao.wgpu/refused event) present?
             (or (refusals/occlusion-refusal? [fact]) (refusals/stale-refusal? [fact])))
        (command-done! h [fact])

        (and matching? (#{:dao.nao.wgpu/refused :dao.nao.wgpu/execution-failed
                          :dao.nao.wgpu/acceptance-unknown} event))
        (throw (ex-info "Earth/Moon WebGPU command failed" fact))

        (and matching? (= :dao.nao.wgpu/diagnostic event))
        (js/console.warn "Earth/Moon WebGPU" (:dao.nao.wgpu/detail fact))))))


(defn- collect-commands
  [commands]
  (fn [_ command] (vswap! commands conj command)))


(defn- gpu-fact!
  [{:keys [gpu*] :as h} canvas open-request fact]
  (when @gpu*
    (try
      (case (:dao.nao.wgpu/event fact)
        :dao.nao.wgpu/ready
        (let [commands (volatile! [])]
          (batch/install-program! (collect-commands commands) (:ctx @gpu*))
          (run-commands! h @commands
                         (fn [_]
                           (reply! h open-request {:status :ready :metrics (:metrics open-request)})
                           (activate! h canvas))))
        (:dao.nao.wgpu/lost :dao.nao.wgpu/closed)
        (throw (ex-info "Earth/Moon WebGPU stream ended" fact))
        (command-fact! h fact))
      (catch :default e
        (js/console.error e)
        (stop!)))))


(defn- open-gpu!
  [{:keys [gpu*] :as h} canvas req]
  (let [facts-writer (reify stream/IDaoStreamWriter
                       (append!
                         [_ fact]
                         ;; Leave the adapter's fact delivery and state update turn first.
                         (js/queueMicrotask #(gpu-fact! h canvas req fact))
                         (stream/outcome-result :dao.stream/ok)))
        device (gpu/open-stream {:identity :earth-moon :facts facts-writer :surfaces {:main canvas}})]
    (reset! gpu* {:device device :request word/zero
                  :ctx {:refs (atom {}) :generation (atom 0)}
                  :state (atom {:next-req 1})})
    nil))


(defn- gpu-busy?
  [gpu*]
  (let [g @gpu*]
    (boolean (or (:pending g) (seq (:commands g))))))


(defn- gpu-render!
  [{:keys [gpu* textures*] :as h} {:keys [frame metrics] :as req}]
  (if (gpu-busy? gpu*)
    {:status :skipped}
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
        (run-commands! h (conj @commands command)
                       (fn [facts]
                         (let [reconfigure (fn [_ state _] (swap! state dissoc :metrics))
                               {:keys [outcome]} (batch/finish-frame! reconfigure ctx state prepared facts)]
                           (reply! h req {:status outcome})))))
      nil)))


(defn- interpret!
  [{:keys [frame-stream webgpu? canvas textures*] :as h} {:keys [op asset frame metrics] :as req}]
  (case op
    :earth-moon/open (if webgpu? (open-gpu! h canvas req) {:status :ready :metrics metrics})
    :earth-moon/read-asset (case asset
                             :ring (texture-reply h {:status :loaded :texture (make-ring-canvas 4 256)})
                             (:earth :moon) (do (load-image! h req (asset-files asset)) nil))
    :earth-moon/render (if webgpu?
                         (gpu-render! h req)
                         (let [canvas-frame (if (host/yin-vm? h)
                                              (session/frame (current-state h) @textures*)
                                              frame)]
                           (pg/put-frame! frame-stream canvas-frame)
                           {:status :presented}))
    :earth-moon/close (do (close-host! h) {:status :closed})))


(defn- connection
  [{:keys [yin-vm? webgpu? canvas initial-metrics interpret-fn]}]
  (host/open-connection
    {:driver (if yin-vm? :yin-vm :session)
     :vm-config {:mode :window
                 :drag-action :scrub
                 :load-assets? true
                 :metrics (or initial-metrics
                              (if canvas
                                (canvas-metrics canvas)
                                (metrics 800 600)))}
     :yin-vm? (boolean yin-vm?)
     :frame-stream frame-stream
     :textures* (atom {})
     :webgpu? (boolean webgpu?)
     :canvas canvas
     :gpu* (atom nil)
     :timer* (atom nil)
     :canvas-cleanup* (atom nil)
     :window-cleanup* (atom nil)
     :active-pointers* (atom #{})
     :pending-inputs* (atom [])
     :interpret! (or interpret-fn interpret!)
     :on-state sync-animating!
     :on-reply store-asset-reply!
     :on-render-failure (fn [{:keys [webgpu?]} _req _reply]
                          (when webgpu?
                            (stop!)))}))


(defn make-vm-connection
  "Create a Web Earth/Moon Boundary 1 host connection driven by linearized
   `yin.vm` (`yin.vm.debruijn.register`)."
  [opts]
  (connection (assoc opts :yin-vm? true)))


(defn- render!
  [{:keys [textures* webgpu? gpu*] :as h}]
  (when-not (host/yin-vm? h)
    (let [state (current-state h)]
      (when (and (= :ready (:phase state)) (:available? state) (not (:stop? state))
                 (nil? (:pending @gpu*)))
        (host/exchange! h :earth-moon/render
                        {:frame (if webgpu? (session/frame state) (session/frame state @textures*))})))))


(defn- surface!
  [h new-metrics available?]
  (when (host/surface! h new-metrics available?)
    (render! h)))


(defn- stop-vm!
  [h]
  (host/stop! h)
  (close-host! h)
  (host/close-connection! h))


(defn stop!
  []
  (when-let [h @connection*]
    (reset! connection* nil)
    (if (host/yin-vm? h)
      (stop-vm! h)
      (do
        (host/stop! h)
        (host/exchange! h :earth-moon/close {}))))
  :stopped)


(defn- enqueue-input!
  [{:keys [pending-inputs*]} packet]
  (when pending-inputs*
    (swap! pending-inputs*
           (fn [q]
             (if (and (seq q)
                      (= :input/pointer (:input/kind (peek q)))
                      (= :move (:phase (peek q)))
                      (= :input/pointer (:input/kind packet))
                      (= :move (:phase packet))
                      (= (:id (peek q)) (:id packet))
                      (not (and (= :mouse (:type packet))
                                (zero? (or (:buttons packet) 0)))))
               (conj (pop q) packet)
               (conj q packet))))))


(defn- flush-pending-inputs!
  [{:keys [pending-inputs*] :as h}]
  (when pending-inputs*
    (let [batch (first (reset-vals! pending-inputs* []))]
      (when (seq batch)
        (let [{:keys [to-send carry-over]}
              (em-vm/bounded-input-batch
                batch [] (get-in (current-state h) [:input :contacts]))]
          (when (seq carry-over)
            (swap! pending-inputs* #(into (vec carry-over) %)))
          (reduce (fn [admitted? pkt]
                    (boolean (or (host/input! h pkt) admitted?)))
                  false
                  to-send))))))


(defn- input!
  [{:keys [pending-inputs*] :as h} packet]
  (if pending-inputs*
    ;; Enqueue at the tail so a discrete event (:up, :cancel, keyboard, ...)
    ;; never jumps ahead of un-flushed overflow moves; flush up to 256 in FIFO
    ;; order and service any remaining backlog on subsequent ticks.
    (do
      (enqueue-input! h packet)
      (when (flush-pending-inputs! h)
        (render! h)))
    (when (host/input! h packet)
      (render! h))))


(defn- tick!
  [h]
  (flush-pending-inputs! h)
  (when (host/tick! h)
    (render! h)))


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
  [h phase]
  (fn [^js e]
    (let [code (em-input/browser-code (.-code e))]
      (when (contains? em-input/handled-codes code)
        (.preventDefault e)
        (input! h (assoc (native-key e phase code) :input/kind :input/keyboard))))))


(defn- window-listeners
  [h]
  {"keydown" (key-handler h :down)
   "keyup" (key-handler h :up)
   "focus" (fn [_] (input! h {:input/kind :input/focus-gained}))
   "blur" (fn [_] (input! h {:input/kind :input/focus-lost}))})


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


(defn forward-pointer?
  "Return true when a pointer packet should be forwarded to the session.
   In `yin.vm` mode, hover `:move` events with no active button/contact are
   suppressed so pointer hover does not flood `yin.vm`."
  [yin-vm? active-pointers* {:keys [phase id buttons]}]
  (if-not yin-vm?
    true
    (case phase
      :down (do (swap! active-pointers* conj id) true)
      (:up :cancel) (do (swap! active-pointers* disj id) true)
      :move (boolean (or (pos? (or buttons 0))
                         (contains? @active-pointers* id)))
      true)))


(defn- install-canvas!
  [{:keys [canvas-cleanup* yin-vm? active-pointers*] :as h} ^js canvas]
  (when-let [cleanup @canvas-cleanup*]
    (cleanup)
    (reset! canvas-cleanup* nil))
  (when active-pointers*
    (reset! active-pointers* #{}))
  (if canvas
    (let [handlers (into {}
                         (map (fn [[kind phase]]
                                [kind
                                 (fn [^js e]
                                   (when (= :down phase)
                                     (.setPointerCapture canvas (.-pointerId e)))
                                   (let [pkt (assoc (native-pointer e phase canvas)
                                                    :input/kind :input/pointer)]
                                     (when (forward-pointer? yin-vm? active-pointers* pkt)
                                       (if (and yin-vm?
                                                (= :move phase)
                                                (not (and (= :mouse (:type pkt))
                                                          (zero? (or (:buttons pkt) 0)))))
                                         (enqueue-input! h pkt)
                                         (input! h pkt)))))]))
                         pointer-phases)
          resize! (fn []
                    (let [m (canvas-metrics canvas)]
                      (surface! h m (and (pos? (.-clientWidth canvas))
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
    (surface! h (:metrics (current-state h)) false)))


(defn- canvas-ref!
  [canvas]
  (reset! canvas* canvas)
  (when-let [h @connection*]
    (install-canvas! h canvas)))


(defn dispose!
  []
  (stop!)
  :disposed)


(defn- activate!
  [{:keys [timer* window-cleanup* yin-vm?] :as h} canvas]
  (let [listeners (window-listeners h)]
    (doseq [[kind handler] listeners]
      (.addEventListener js/window kind handler))
    (reset! window-cleanup* (fn []
                              (doseq [[kind handler] listeners]
                                (.removeEventListener js/window kind handler))))
    (if yin-vm?
      (store-asset-reply! h {:asset :ring}
                          (texture-reply h {:status :loaded :texture (make-ring-canvas 4 256)}))
      (doseq [asset [:earth :moon :ring]]
        (host/exchange! h :earth-moon/read-asset {:asset asset})))
    (reset! timer* (js/setInterval #(tick! h) scene/frame-interval-ms))
    (install-canvas! h canvas)
    (tick! h)))


(defn start!
  ([] (start! {}))
  ([opts]
   (when (contains? opts :yin-vm?)
     (reset! yin-vm?* (boolean (:yin-vm? opts))))
   (when-not @connection*
     (let [canvas @canvas*
           use-vm? @yin-vm?*
           h (connection {:yin-vm? use-vm?
                          :webgpu? (pg/gpu-available?)
                          :canvas canvas})]
       (reset! connection* h)
       (if use-vm?
         (pump-vm! h)
         (host/exchange! h :earth-moon/open {:mode :window :drag-action :scrub
                                             :metrics (if canvas (canvas-metrics canvas) (metrics 800 600))}))
       (case (:phase (current-state h))
         :ready (activate! h canvas)
         :opening nil
         (stop!))))
   :started))


(defn- toggle-driver!
  []
  (let [next-vm? (not @yin-vm?*)]
    (stop!)
    (start! {:yin-vm? next-vm?})))


(defn- button-key!
  [code]
  (when-let [h @connection*]
    (doseq [phase [:down :up]]
      (input! h {:input/kind :input/keyboard :phase phase :code code}))))


(defn- canvas-view
  [opts]
  (r/create-class
    {:display-name "earth-moon-canvas",
     :component-did-mount
     (fn [_] (start! (or opts {}))),
     :component-will-unmount
     (fn [_] (dispose!)),
     :reagent-render
     (fn [_]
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
  ([] (main-view {}))
  ([opts]
   (let [animating? @animating?*
         yin-vm? @yin-vm?*]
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
                   :font-size "12px"}}
          (if yin-vm?
            "dao.postgraphics 3d ops · driver=yin.vm"
            "dao.postgraphics 3d ops")]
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
                   :cursor "pointer"}} "Reset"]
         [:button
          {:on-click toggle-driver!,
           :title "Toggle Boundary 1 session driver between direct host and yin.vm",
           :style {:padding "10px 14px",
                   :border-radius "999px",
                   :border (if yin-vm? "1px solid #8ef0c0" "1px solid #7186c7"),
                   :background (if yin-vm? "#103229" "#111a31"),
                   :color (if yin-vm? "#b8ffe0" "#edf5ff"),
                   :cursor "pointer"}}
          (if yin-vm? "driver=yin.vm" "driver=host")]]]
       [:div
        {:style {:display "grid",
                 :grid-template-columns (responsive/auto-fit-grid 320),
                 :gap "24px",
                 :align-items "start"}} [canvas-view opts]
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
          (if yin-vm?
            [:<> [:code "earth-moon-vm"] " runs the Boundary 1 session loop inside "
             [:code "yin.vm.debruijn.register"] ", consuming facts and emitting requests over "
             [:code "dao.stream"] "."]
            [:<> [:code "earth-moon-session"] " consumes input, surface, tick, and reply facts from "
             [:code "dao.stream"] ". The browser interprets requests to load textures and "
             "submit the scene's frame to the renderer."])]
         [:p {:style {:color "#8391b7", :font-size "13px", :margin "0"}}
          [:code "dao.nao.wgpu"] " submits mesh frames with depth testing and textured fragments through "
          [:code "dao.nao.wgpu.web"] ". The demo uses the Canvas2D widget when WebGPU is unavailable."]]]]])))
