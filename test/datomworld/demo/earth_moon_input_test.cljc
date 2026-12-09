(ns datomworld.demo.earth-moon-input-test
  (:require [clojure.test :refer [deftest is testing]]
            [datomworld.demo.earth-moon-input :as em-input]
            [datomworld.demo.earth-moon-runner :as runner]))


(defn- pump-events
  [st raw-events]
  (reduce (fn [s raw]
            (em-input/pump! (em-input/admit s (em-input/native-packet raw))))
          st
          raw-events))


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
