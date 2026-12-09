(ns datomworld.demo.earth-moon
  (:require
    [dao.postgraphics.web :as pg]
    [datomworld.demo.earth-moon-input :as em-input]
    [datomworld.demo.earth-moon-runner :as runner]
    [datomworld.demo.earth-moon-scene :as scene]
    [datomworld.demo.responsive :as responsive]
    [reagent.core :as r]))


(defonce ^:private interval-id (atom nil))
(defonce ^:private last-tick-ms* (atom nil))
(defonce ^:private canvas-cleanup* (atom nil))


(defn- load-image-texture!
  [setter! asset-path]
  (let [img (js/Image.)]
    (set! (.-crossOrigin img) "anonymous")
    (set! (.-onload img)
          (fn []
            (setter! {:image img,
                      :width (.-naturalWidth img),
                      :height (.-naturalHeight img),
                      :source-id asset-path})))
    (set! (.-src img) asset-path)))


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
            b (runner/ring-darkness v)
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


(defn- load-ring-texture!
  []
  (runner/set-ring-texture! (make-ring-canvas 4 256)))


;; --- keyboard & pointer -> shared dao.gui.event ---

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
  [phase]
  (fn [^js e]
    (let [code (em-input/browser-code (.-code e))]
      (when (contains? em-input/handled-codes code)
        (.preventDefault e)
        (runner/key-input! (native-key e phase code))))))


(def ^:private window-listeners
  {"keydown" (key-handler :down),
   "keyup" (key-handler :up),
   "focus" (fn [_] (runner/focus-input! true)),
   "blur" (fn [_] (runner/focus-input! false))})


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


(defn- install-canvas!
  [^js canvas]
  (when-let [cleanup @canvas-cleanup*]
    (cleanup)
    (reset! canvas-cleanup* nil))
  (when canvas
    (let [handlers (into {}
                         (map (fn [[kind phase]]
                                [kind
                                 (fn [^js e]
                                   (when (= :down phase)
                                     (.setPointerCapture canvas (.-pointerId e)))
                                   (runner/pointer-input!
                                     (native-pointer e phase canvas)))]))
                         pointer-phases)
          resize! (fn []
                    (runner/resize-input! (.-clientWidth canvas)
                                          (.-clientHeight canvas)))
          observer (when (exists? js/ResizeObserver)
                     (doto (js/ResizeObserver. (fn [_] (resize!)))
                       (.observe canvas)))]
      (set! (.. canvas -style -touchAction) "none")
      (resize!)
      (doseq [[kind handler] handlers]
        (.addEventListener canvas kind handler))
      (reset! canvas-cleanup*
              (fn []
                (doseq [[kind handler] handlers]
                  (.removeEventListener canvas kind handler))
                (when observer (.disconnect observer)))))))


;; --- tick loop ---

(defn- tick!
  []
  (let [now (js/Date.now)
        last @last-tick-ms*
        dt-ms (if last (- now last) scene/frame-interval-ms)]
    (reset! last-tick-ms* now)
    (runner/tick-playback! dt-ms)))


(defn stop!
  []
  (when-let [id @interval-id]
    (js/clearInterval id)
    (reset! interval-id nil))
  (runner/stop-input!)
  :stopped)


(defn dispose!
  []
  (stop!) :disposed)


(defn start!
  []
  (load-image-texture! runner/set-earth-texture!
                       "/assets/images/earth_land_ocean_ice_1024.jpg")
  (load-image-texture! runner/set-moon-texture!
                       "/assets/images/moon_texture_512.jpg")
  (load-ring-texture!)
  (when-not @interval-id
    (runner/start-input!)
    (runner/reset-scene! (js/Date.now))
    (reset! last-tick-ms* (js/Date.now))
    (reset! interval-id (js/setInterval tick! scene/frame-interval-ms)))
  :started)


(defn- toggle-animation!
  []
  (runner/toggle-animation! (js/Date.now)))


(defn- reset-scene!
  []
  (runner/reset-scene! (js/Date.now)))


(defn- canvas-view
  []
  (r/create-class
    {:display-name "earth-moon-postgraphics-widget",
     :component-did-mount
     (fn [_]
       (start!)
       (doseq [[kind handler] window-listeners]
         (.addEventListener js/window kind handler))),
     :component-will-unmount
     (fn [_]
       (doseq [[kind handler] window-listeners]
         (.removeEventListener js/window kind handler))
       (dispose!)),
     :reagent-render
     (fn []
       [pg/postgraphics-widget runner/frame-stream :canvas-attrs
        {:style (assoc (responsive/canvas-frame-style
                         {:max-width 860,
                          :min-height 300,
                          :height-vh 60,
                          :max-height 720,
                          :border-color "rgba(210,220,255,0.24)",
                          :border-radius 22,
                          :background "#040612",
                          :box-shadow "0 30px 100px rgba(0,0,0,0.55)"})
                       :cursor "grab")}
        :canvas-ref install-canvas!
        :resolve-resource (fn [source _state] source)])}))


(defn main-view
  []
  (let [{:keys [animating?]} @runner/scene-state]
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
         {:on-click toggle-animation!,
          :style {:padding "10px 14px",
                  :border-radius "999px",
                  :border "1px solid #7186c7",
                  :background (if animating? "#e3e9ff" "#111a31"),
                  :color (if animating? "#081020" "#edf5ff"),
                  :cursor "pointer"}} (if animating? "Pause" "Animate")]
        [:button
         {:on-click reset-scene!,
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
         "Each tick emits a complete frame with " [:code ":camera3d/set"]
         ", lighting state, and two " [:code ":draw3d/mesh"]
         " spheres from shared " [:code "datomworld.demo.earth-moon-runner"]
         ", " [:code "earth-moon-input"] " (" [:code "dao.gui.event"]
         "), and " [:code "earth-moon-scene"] "."]
        [:p {:style {:color "#8391b7", :font-size "13px", :margin "0"}}
         "The browser renderer submits the lowered mesh frame through WebGPU "
         "with depth testing and textured fragments."]]]]]))
