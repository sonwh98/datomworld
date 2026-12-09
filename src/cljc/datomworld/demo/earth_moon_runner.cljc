(ns datomworld.demo.earth-moon-runner
  "Shared runtime state, dao.gui.event input wiring, and per-tick logic for
   the Earth/Moon demo. The Flutter (CLJD), browser (CLJS), and Jolt desktop
   wrappers own only their platform-specific texture loading, timer/loop,
   and native event extraction; the frame stream, dao.gui.event playback
   controller, texture atoms, and simulated-seconds math live here."
  (:require [dao.postgraphics.terminal :as terminal]
            [dao.stream.ringbuffer :as rb]
            [datomworld.demo.earth-moon-input :as em-input]
            [datomworld.demo.earth-moon-scene :as scene]
            #?(:cljs [reagent.core :as r])))


(defonce frame-stream
  (:dao.stream/handle (rb/create! {:dao.stream/type rb/transport-type,
                                   rb/capacity-key 4})))


;; scene-state must be a Reagent atom in CLJS so the Pause/Animate button
;; label re-renders on toggle; in CLJD/JVM/Jolt a plain atom suffices.
(defonce scene-state
  #?(:cljs (r/atom em-input/initial-playback)
     :default (atom em-input/initial-playback)))


(defonce started-at-ms* (atom nil))
(defonce ^:private input-state* (atom nil))
(defonce ^:private viewport-metrics*
  (atom {:pixel-width 800, :pixel-height 600, :dpi-scale 1.0}))


(defonce ^:private earth-texture* (atom nil))
(defonce ^:private moon-texture* (atom nil))
(defonce ^:private ring-texture* (atom nil))


(defn set-earth-texture!
  [tex]
  (reset! earth-texture* tex))


(defn set-moon-texture!
  [tex]
  (reset! moon-texture* tex))


(defn set-ring-texture!
  [tex]
  (reset! ring-texture* tex))


(defn current-textures
  []
  {:earth-tex @earth-texture*,
   :moon-tex @moon-texture*,
   :ring-tex @ring-texture*})


(defn- abs-d
  [x]
  (let [x (double x)] (if (< x 0.0) (- x) x)))


(defn ring-darkness
  "Radial brightness profile across the ring (v: 0 inner edge → 1 outer).
   Smooth tan body with three darker gap bands suggestive of Saturn's
   Cassini-style divisions, plus a parabolic fade toward the edges."
  [v]
  (let [v (double v)
        edge-fade (* 4.0 v (- 1.0 v))
        body (+ 0.55 (* 0.45 edge-fade))
        gap (cond (< (abs-d (- v 0.18)) 0.025) 0.45
                  (< (abs-d (- v 0.50)) 0.035) 0.30
                  (< (abs-d (- v 0.78)) 0.020) 0.55
                  :else 1.0)]
    (* body gap)))


(defn- publish-seconds!
  [seconds]
  (terminal/put-frame! frame-stream
                       (scene/frame-from-seconds seconds (current-textures))))


(defn- sync-playback!
  [st]
  (when st
    (reset! scene-state (:playback st)))
  st)


(defn stop-input!
  "Tears down and closes the shared dao.gui.event runtime. Idempotent."
  []
  (when-let [st @input-state*]
    (reset! input-state* nil)
    (try (em-input/teardown! st) (catch #?(:cljs :default :cljd Object :default Exception) _ nil))
    (em-input/close-runtime! st))
  :stopped)


(defn start-input!
  "Opens a fresh dao.gui.event runtime using the latest known viewport metrics."
  ([] (start-input! @viewport-metrics*))
  ([metrics]
   (stop-input!)
   (reset! viewport-metrics* metrics)
   (let [st (-> (em-input/initial metrics)
                em-input/open-runtime!
                em-input/pump!)]
     (reset! input-state* st)
     (sync-playback! st))
   :started))


(defn resize-input!
  "Updates viewport geometry in dao.gui.event when the canvas/widget resizes."
  [width height]
  (let [w (max 1.0 (double width))
        h (max 1.0 (double height))
        metrics {:pixel-width w, :pixel-height h, :dpi-scale 1.0}]
    (when (not= metrics @viewport-metrics*)
      (reset! viewport-metrics* metrics)
      (when-let [st @input-state*]
        (let [st' (-> st (em-input/presented metrics) em-input/pump!)]
          (reset! input-state* st')
          (sync-playback! st'))))))


(defn pointer-input!
  "Feeds one portable pointer packet into dao.gui.event. Scrubbing publishes
   the updated frame immediately so drags respond even while paused."
  [packet]
  (when-let [st @input-state*]
    (let [prev-seconds (get-in st [:playback :seconds])
          st' (-> st
                  (em-input/admit (assoc packet :input/kind :input/pointer))
                  em-input/pump!)]
      (reset! input-state* st')
      (sync-playback! st')
      (when (not= prev-seconds (get-in st' [:playback :seconds]))
        (publish-seconds! (get-in st' [:playback :seconds]))))))


(defn key-input!
  "Feeds one portable keyboard packet into dao.gui.event."
  [packet]
  (when-let [st @input-state*]
    (let [prev-seconds (get-in st [:playback :seconds])
          st' (-> st
                  (em-input/admit (assoc packet :input/kind :input/keyboard))
                  em-input/pump!)]
      (reset! input-state* st')
      (sync-playback! st')
      (when (not= prev-seconds (get-in st' [:playback :seconds]))
        (publish-seconds! (get-in st' [:playback :seconds]))))))


(defn focus-input!
  "Notifies dao.gui.event when the surface gains or loses keyboard focus."
  [focused?]
  (when-let [st @input-state*]
    (let [st' (-> st
                  (em-input/admit {:input/kind (if focused? :input/focus-gained :input/focus-lost)})
                  em-input/pump!)]
      (reset! input-state* st')
      (sync-playback! st'))))


(defn tick-playback!
  "Advances shared dao.gui.event playback by dt-ms and pushes a frame onto
   frame-stream."
  [dt-ms]
  (let [seconds (if-let [st @input-state*]
                  (let [st' (update st :playback em-input/advance-playback dt-ms)]
                    (reset! input-state* st')
                    (sync-playback! st')
                    (get-in st' [:playback :seconds]))
                  (let [pb (em-input/advance-playback @scene-state dt-ms)]
                    (reset! scene-state pb)
                    (:seconds pb)))]
    (publish-seconds! seconds)))


(defn tick!
  "Advances simulated time and pushes a frame onto frame-stream. now-ms is
   the caller's wall-clock millisecond timestamp; when paused, :seconds is
   held flat so newly-loaded textures still propagate without resuming."
  [now-ms]
  (let [last-start @started-at-ms*
        seconds (if (:animating? @scene-state)
                  (let [elapsed-ms (- now-ms (or last-start now-ms))]
                    (* (/ scene/frame-step-seconds scene/frame-interval-ms)
                       elapsed-ms))
                  (:seconds @scene-state))]
    (swap! scene-state assoc :seconds seconds)
    (publish-seconds! seconds)))


(defn toggle-animation!
  "Pauses or resumes animation. Updates both dao.gui.event playback state (when
   active) and legacy started-at-ms*."
  [now-ms]
  (if-let [st @input-state*]
    (let [st' (update-in st [:playback :animating?] not)]
      (reset! input-state* st')
      (sync-playback! st'))
    (let [animating? (:animating? @scene-state)]
      (swap! scene-state update :animating? not)
      (when-not animating?
        (let [seconds (:seconds @scene-state)
              elapsed-ms (* seconds
                            (/ scene/frame-interval-ms scene/frame-step-seconds))]
          (reset! started-at-ms* (- now-ms elapsed-ms)))))))


(defn reset-scene!
  "Resets to t=0, 1.0x forward, playing, and emits an initial frame."
  [now-ms]
  (reset! started-at-ms* now-ms)
  (when-let [st @input-state*]
    (reset! input-state* (assoc st :playback em-input/initial-playback)))
  (reset! scene-state em-input/initial-playback)
  (publish-seconds! 0.0))
