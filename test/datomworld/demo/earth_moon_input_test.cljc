(ns datomworld.demo.earth-moon-input-test
  (:require [clojure.test :refer [deftest is testing]]
            [datomworld.demo.earth-moon-input :as em-input]
            [datomworld.demo.earth-moon-runner :as runner]
            [datomworld.demo.earth-moon-scene :as scene]))


(defn- pump-events
  [st raw-events]
  (reduce (fn [s raw]
            (em-input/pump! (em-input/admit s (em-input/native-packet raw))))
          st
          raw-events))


(defn- pump-touch
  "Portable touch packets, the shape the Flutter runner hands to em-input/admit."
  [st packets]
  (reduce (fn [s packet]
            (em-input/pump! (em-input/admit s (assoc packet :input/kind :input/pointer))))
          st
          packets))


(defn- pump-key
  "One portable keyboard packet, the shape the Flutter runner hands to em-input/admit."
  [st packet]
  (em-input/pump! (em-input/admit st (assoc packet :input/kind :input/keyboard))))


(defn- touch
  ([phase x y time-us]
   {:phase phase :id 1 :type :touch :buttons 0
    :position {:x (double x) :y (double y)} :pressure 1.0 :time-us time-us}))


(defn- near?
  [expected actual]
  (< (* (- expected actual) (- expected actual)) 1e-18))


(deftest pan-gesture-scrubs-forwards-and-backwards
  (let [metrics {:pixel-width 800 :pixel-height 600 :dpi-scale 1.0}
        st (-> (em-input/initial metrics) em-input/open-runtime! em-input/pump!)]
    (try
      (testing "dragging right scrubs seconds forward through dao.gui.event :pan"
        (let [st1 (pump-events st
                               [{:input/kind :input/pointer :phase :down :id 1 :buttons 1
                                 :keymods 0 :time-us 1000 :position {:x 200.0 :y 300.0}}
                                {:input/kind :input/pointer :phase :move :id 1 :buttons 1
                                 :keymods 0 :time-us 20000 :position {:x 260.0 :y 300.0}}
                                {:input/kind :input/pointer :phase :move :id 1 :buttons 1
                                 :keymods 0 :time-us 40000 :position {:x 360.0 :y 300.0}}])]
          (is (true? (get-in st1 [:playback :scrubbing?])))
          (is (> (get-in st1 [:playback :seconds]) 1.0))
          ;; While scrubbing, advance-playback holds seconds steady
          (is (= (get-in st1 [:playback :seconds])
                 (:seconds (em-input/advance-playback (:playback st1) 100))))
          (testing "dragging left scrubs seconds backward and release ends scrubbing"
            (let [before (get-in st1 [:playback :seconds])
                  st2 (pump-events st1
                                   [{:input/kind :input/pointer :phase :move :id 1 :buttons 1
                                     :keymods 0 :time-us 60000 :position {:x 120.0 :y 300.0}}
                                    {:input/kind :input/pointer :phase :up :id 1 :buttons 0
                                     :keymods 0 :time-us 80000 :position {:x 120.0 :y 300.0}}])]
              (is (< (get-in st2 [:playback :seconds]) before))
              (is (false? (get-in st2 [:playback :scrubbing?])))))))
      (finally (em-input/close-runtime! st)))))


(deftest touch-drag-with-zero-buttons-scrubs-through-runner
  (try
    (runner/start-input! {:pixel-width 600 :pixel-height 600 :dpi-scale 1.0})
    (runner/resize-input! 600 600)
    (runner/pointer-input! {:phase :down :id 10 :type :touch :buttons 0
                            :position {:x 150.0 :y 300.0} :pressure 1.0 :time-us 1000})
    (runner/pointer-input! {:phase :move :id 10 :type :touch :buttons 0
                            :position {:x 210.0 :y 300.0} :pressure 1.0 :time-us 20000})
    (runner/pointer-input! {:phase :move :id 10 :type :touch :buttons 0
                            :position {:x 330.0 :y 300.0} :pressure 1.0 :time-us 40000})
    (is (true? (:scrubbing? @runner/scene-state)))
    (is (> (:seconds @runner/scene-state) 2.0))
    (runner/pointer-input! {:phase :up :id 10 :type :touch :buttons 0
                            :position {:x 330.0 :y 300.0} :pressure 0.0 :time-us 60000})
    (is (false? (:scrubbing? @runner/scene-state)))
    (runner/key-input! {:phase :down :code :arrow-left :logical nil :repeat? false :time-us 80000})
    (let [before (:seconds @runner/scene-state)]
      (runner/tick-playback! 1000)
      (is (< (:seconds @runner/scene-state) before) "tick-playback! animates backwards when rate < 0"))
    (finally
      (runner/stop-input!))))


(deftest tap-and-keyboard-control-playback-direction-and-speed
  (let [metrics {:pixel-width 800 :pixel-height 600 :dpi-scale 1.0}
        st (-> (em-input/initial metrics) em-input/open-runtime! em-input/pump!)]
    (try
      (testing "tap toggles play/pause via dao.gui.event :tap"
        (let [paused (pump-events st
                                  [{:input/kind :input/pointer :phase :down :id 1 :buttons 1
                                    :keymods 0 :time-us 1000 :position {:x 400.0 :y 300.0}}
                                   {:input/kind :input/pointer :phase :up :id 1 :buttons 0
                                    :keymods 0 :time-us 50000 :position {:x 400.0 :y 300.0}}])]
          (is (false? (get-in paused [:playback :animating?])))))
      (testing "left arrow reverses playback, right arrow restores forward, up/down scale rate, R resets"
        (let [rev (pump-events st
                               [{:input/kind :input/keyboard :down? true :repeat? false
                                 :scancode 80 :keycode 0 :keymods 0 :time-us 100000}])
              rev-next (em-input/advance-playback (:playback rev) 1000)
              faster (pump-events rev
                                  [{:input/kind :input/keyboard :down? true :repeat? false
                                    :scancode 82 :keycode 0 :keymods 0 :time-us 120000}])
              fwd (pump-events faster
                               [{:input/kind :input/keyboard :down? true :repeat? false
                                 :scancode 79 :keycode 0 :keymods 0 :time-us 140000}])
              fwd-next (em-input/advance-playback (:playback fwd) 1000)
              reset-st (pump-events fwd
                                    [{:input/kind :input/keyboard :down? true :repeat? false
                                      :scancode 21 :keycode 114 :keymods 0 :time-us 160000}])]
          (is (neg? (get-in rev [:playback :rate])))
          (is (< (:seconds rev-next) 0.0) "left arrow animates backwards")
          (is (= -1.5 (get-in faster [:playback :rate])) "up arrow increases speed keeping backward direction")
          (is (= 1.5 (get-in fwd [:playback :rate])) "right arrow flips to forward keeping speed")
          (is (> (:seconds fwd-next) 0.0) "right arrow animates forwards")
          (is (= em-input/initial-playback (:playback reset-st)) "R resets playback")))
      (finally (em-input/close-runtime! st)))))


(def ^:private orbit-metrics
  {:pixel-width 800 :pixel-height 600 :dpi-scale 1.0})


(defn- open-orbit!
  []
  (-> (em-input/initial orbit-metrics {:drag-action :orbit})
      em-input/open-runtime!
      em-input/pump!))


(defn- camera
  [st]
  (get-in st [:playback :camera]))


(defn- with-orbit
  "Runs (f st) on a freshly opened orbit controller and closes its runtime.
   Every block opens its own: the controller's :runtime holds a live input
   stream, so two branches pumped from one fork point would interleave their
   envelopes in that stream and regress its time."
  [f]
  (let [st (open-orbit!)]
    (try
      (f st)
      (finally (em-input/close-runtime! st)))))


(deftest orbit-drag-turns-the-camera-and-keeps-time-animating
  (let [;; The pan accepts at the first packet past its 10 px slop, so these drags
        ;; move 100 logical px past acceptance: an eighth of the 800 px viewport,
        ;; which is an eighth of orbit-radians-per-width.
        eighth (/ em-input/orbit-radians-per-width 8.0)
        drag-right (fn [s]
                     (pump-touch s [(touch :down 200 300 1000)
                                    (touch :move 260 300 20000)
                                    (touch :move 360 300 40000)]))]
    (with-orbit
      (fn [st]
        (is (= {:yaw 0.0 :pitch 0.0} (camera st)) "starts at the base orbit")))
    (testing "dragging right turns the camera to look from the left"
      (with-orbit
        (fn [st]
          (let [st1 (drag-right st)]
            (is (near? (- eighth) (:yaw (camera st1))))
            (is (zero? (:pitch (camera st1))))
            (is (= 0.0 (get-in st1 [:playback :seconds])) "time is not scrubbed")
            (is (false? (get-in st1 [:playback :scrubbing?])))
            (is (true? (get-in st1 [:playback :animating?])) "the animation keeps playing")))))
    (testing "dragging up lowers the camera; each packet adds its own increment"
      (with-orbit
        (fn [st]
          (let [st2 (pump-touch (drag-right st) [(touch :move 360 250 60000)
                                                 (touch :move 360 200 80000)])]
            (is (near? (- eighth) (:yaw (camera st2))) "vertical drag leaves yaw alone")
            (is (near? (- eighth) (:pitch (camera st2))))))))
    (testing "releasing leaves the camera where the drag put it; time still animates"
      (with-orbit
        (fn [st]
          (let [st3 (pump-touch (drag-right st) [(touch :move 360 200 60000)
                                                 (touch :up 360 200 80000)
                                                 (touch :move 360 100 90000)])]
            ;; One 100 px increment was still down; the 100 px after the release
            ;; would have made this -2 eighths.
            (is (near? (- eighth) (:pitch (camera st3)))
                "packets after the release do not turn the camera")
            (is (pos? (:seconds (em-input/advance-playback (:playback st3) 1000)))
                "time still animates after the drag")))))
    (testing "pitch is clamped to orbit-pitch-limit"
      (let [pitch-after (fn [y0 y1 y2]
                          (with-orbit
                            (fn [st]
                              (:pitch (camera (pump-touch st [(touch :down 400 y0 1000)
                                                             (touch :move 400 y1 20000)
                                                             (touch :move 400 y2 40000)]))))))]
        (is (= (- scene/orbit-pitch-limit) (pitch-after 500 400 -9000)))
        (is (= scene/orbit-pitch-limit (pitch-after 100 200 9800)))))
    (testing "yaw accumulates across drags and wraps instead of growing without bound"
      (with-orbit
        (fn [st]
          ;; Three rightward drags of 400 px are three quarter-turns.
          (let [drag (fn [s at]
                       (pump-touch s [(touch :down 100 300 at)
                                      (touch :move 150 300 (+ at 10000))
                                      (touch :move 550 300 (+ at 20000))
                                      (touch :up 550 300 (+ at 30000))]))
                turned (reduce drag st [100000 200000 300000])]
            (is (near? (/ em-input/orbit-radians-per-width 2.0) (:yaw (camera turned))))
            (is (zero? (:pitch (camera turned))))))))))


(deftest orbit-controller-keeps-tap-and-reset
  (testing "tap still toggles play/pause and does not turn the camera"
    (with-orbit
      (fn [st]
        (let [paused (pump-touch st [(touch :down 400 300 1000)
                                     (touch :up 400 300 50000)])]
          (is (false? (get-in paused [:playback :animating?])))
          (is (= {:yaw 0.0 :pitch 0.0} (camera paused)))))))
  (testing "R resets the camera along with the rest of playback"
    (with-orbit
      (fn [st]
        (let [turned (pump-touch st [(touch :down 200 300 1000)
                                     (touch :move 260 300 20000)
                                     (touch :move 360 200 40000)
                                     (touch :up 360 200 60000)])
              reset-st (pump-key turned {:phase :down :code :key-r :logical nil
                                        :repeat? false :time-us 80000})]
          (is (not= {:yaw 0.0 :pitch 0.0} (camera turned)))
          (is (= {:yaw 0.0 :pitch 0.0} (camera reset-st)))
          (is (= em-input/initial-playback (:playback reset-st))))))))


(deftest drag-action-is-validated-and-scrub-stays-the-default
  (is (= :scrub (:drag-action (em-input/initial orbit-metrics))))
  (is (= :orbit (:drag-action (em-input/initial orbit-metrics {:drag-action :orbit}))))
  (is (thrown? #?(:clj clojure.lang.ExceptionInfo :cljs js/Error :cljd Object)
               (em-input/initial orbit-metrics {:drag-action :spin})))
  (let [pan {:gesture/kind :pan :phase :update :payload {:delta {:x 40.0 :y 20.0}}}]
    (testing "the three-argument reduce-gesture still scrubs"
      (is (near? 0.6 (:seconds (em-input/reduce-gesture em-input/initial-playback pan 800))))
      (is (true? (:scrubbing? (em-input/reduce-gesture em-input/initial-playback pan 800)))))
    (testing "under :orbit the same pan turns the camera and scrubs nothing"
      (let [orbited (em-input/reduce-gesture em-input/initial-playback pan 800 :orbit)]
        (is (= 0.0 (:seconds orbited)))
        (is (false? (:scrubbing? orbited)))
        (is (near? (/ em-input/orbit-radians-per-width -20.0) (:yaw (:camera orbited))))
        (is (near? (/ em-input/orbit-radians-per-width -40.0) (:pitch (:camera orbited))))))
    (testing "an unknown drag action refuses instead of guessing"
      (is (thrown? #?(:clj clojure.lang.ExceptionInfo :cljs js/Error :cljd Object)
                   (em-input/reduce-gesture em-input/initial-playback pan 800 :spin))))
    (testing "orbit leaves :start, :end and :cancel alone"
      (doseq [[phase payload] [[:start {:delta {:x 0.0 :y 0.0}}]
                               [:end {:delta {:x 0.0 :y 0.0}}]
                               [:cancel {:delta {:x 0.0 :y 0.0}}]
                               [:end nil]]]
        (is (= em-input/initial-playback
               (em-input/reduce-gesture
                em-input/initial-playback {:gesture/kind :pan :phase phase
                                           :payload payload}
                800 :orbit))
            (pr-str phase))))))
