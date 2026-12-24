(ns datomworld.demo.window-resize-test
  (:require [clojure.test :refer [deftest is]]
            [datomworld.demo.payload :as b]
            [dao.sdl3.events :as events]
            [datomworld.demo.window-resize :as resize]
            [datomworld.demo.earth-moon-scene :as earth]
            [dao.postgraphics.canvas :as plan]
            [datomworld.demo.earth-moon-mac :as mac]))


(def old {:pixel-width 800 :pixel-height 600 :dpi-scale 1.0})
(def large {:pixel-width 1200 :pixel-height 800 :dpi-scale 2.0})


(deftest window-event-layout-and-physical-metrics
  (doseq [[kind unit] [[518 :window] [519 :pixel]]]
    (let [blob (b/frozen (concat (b/u32 kind) (b/u32 528) (b/uint 8 123456000)
                                 (b/u32 7) (b/u32 600) (b/u32 400) (repeat 100 0)))
          event (events/decode-input blob large 0 0)]
      (is (= :input/resize (:input/kind event)))
      (is (= [600 400 unit] [(:width event) (:height event) (:size-unit event)]))
      (is (= [7 123456] [(:sdl/window-id event) (:time-us event)]))
      (is (= large (resize/event-metrics old event)))
      (is (false? (events/exit-requested? blob)))))
  (is (= old (resize/event-metrics old {:metrics (assoc old :pixel-height 0)}))))


(deftest resize-flag-validation
  (is (nil? (resize/resize-at ["--frames" "20"])))
  (is (= [3 1200 800] (resize/resize-at ["--resize-at" "3" "1200" "800"])))
  (doseq [args [["--resize-at"] ["--resize-at" "-1" "12" "12"]
                ["--resize-at" "1" "0" "12"] ["--resize-at" "x" "12" "12"]]]
    (is (thrown? Exception (resize/resize-at args)))))


(deftest live-extent-controls-centering-and-camera
  (let [scene (resize/overlay-scene large)
        rect (:rect (second scene))]
    (is (= [400 250 400 300] rect))
    (is (= [600 730] (:position (nth scene 4))))
    (is (= [1200 800] (:viewport-size (resize/config large {})))))
  (let [frame (earth/frame-from-seconds 0 {})
        a (plan/project frame (resize/config old {}))
        b (plan/project frame (mac/viewport-config large {}))
        draw #(first (filter :mvp (mapcat :draws (:passes %))))]
    (is (not= (:mvp (draw a)) (:mvp (draw b))))))


(binding [*ns* *ns*] (load-file "demo/postgraphics_input.cljc"))
(alias 'input 'demo.postgraphics-input)


(deftest coordinate-space-and-geometry-precede-resized-pointer
  (let [st (assoc (input/initial old) :pending [])
        resized (input/presented st large)
        pointer {:input/kind :input/pointer :phase :hover :id 0 :type :mouse
                 :buttons 0 :position {:x 900.0 :y 100.0}}
        st (input/admit resized pointer)
        blocked (input/flush! st (constantly {:dao.stream/outcome :dao.stream/full}))
        [coordinate geometry packet] (map :runtime/value (:pending blocked))]
    (is (= [:terminal :geometry :pointer] (mapv :runtime/source (:pending blocked))))
    (is (= :dao.terminal/coordinate-space-change (:message/kind coordinate)))
    (is (= 1 (:old-coordinate-space-id coordinate)))
    (is (= {:width 600.0 :height 400.0} (:viewport coordinate)))
    (is (= 2 (:coordinate-space-id coordinate) (:coordinate-space-id geometry) (:coordinate-space-id packet))))
  (let [st (-> (input/initial old) (assoc :pending []) (input/presented large)
               (input/admit {:input/kind :input/pointer :phase :hover :id 0 :type :mouse
                             :buttons 0 :position {:x 900.0 :y 100.0}}))
        packet (:runtime/value (last (:pending st)))]
    (is (= {:x 450.0 :y 350.0} (get-in packet [:samples 0 :position])))))


(deftest failed-resize-defers-pointer-until-presentation
  (let [base (assoc (input/initial old) :pending [] :next-req 10
                    :host {:exit-requested? (constantly false) :delay-ms (fn [_])})
        raw {:input/kind :input/pointer :phase :hover :id 0 :buttons 0 :keymods 0
             :position {:x 900.0 :y 100.0} :metrics large}
        calls (atom [])
        ctx {:configure! #(swap! calls conj %) :submit! (fn [& _] (throw (ex-info "Occluded" {:code -13})))}]
    (with-redefs [input/max-retry-attempts 0 input/pump! identity]
      (let [st (input/native-input! ctx base raw)]
        (is (= [large] @calls))
        (is (= old (:metrics st)))
        (is (= large (:pending-metrics st)))
        (is (= [raw] (:deferred-input st)))
        (is (empty? (:pending st)))
        (let [shown (input/native-input! (assoc ctx :submit! (constantly nil)) (assoc st :deferred-input []) raw)]
          (is (= large (:metrics shown)))
          (is (nil? (:pending-metrics shown)))
          (is (= [:terminal :geometry :pointer] (mapv :runtime/source (:pending shown)))))))))


(deftest retry-drain-retains-resize-and-button-state
  (let [raw {:input/kind :input/resize :metrics large}
        st (assoc (input/initial old) :pending [] :next-req 1
                  :host {:retry-drain! (fn [_] {:events [raw] :button-masks {7 1} :polls 2})})]
    (let [st (input/present! {:submit! (fn [& _] (throw (ex-info "Occluded" {:code -13})))} st)]
      (is (= :skipped (:last-outcome st)))
      (is (= [raw] (get-in st [:retry-drained :events])))
      (is (= {7 1} (get-in st [:retry-drained :button-masks])))
      (is (= old (:metrics st))))))


(deftest scripted-input-resize-uses-live-viewport-once
  (let [metrics (atom old) queued (atom []) sizes (atom []) viewports (atom [])
        host {:surface-kind 1 :headless? false
              :metrics #(deref metrics) :ticks (constantly 0) :delay-ms (fn [_])
              :resize-window! (fn [w h]
                                (swap! sizes conj [w h]) (reset! metrics large)
                                (reset! queued [{:input/kind :input/resize :metrics large}]))
              :drain-input! (fn [masks]
                              (let [events @queued] (reset! queued [])
                                   {:events events :button-masks masks :polls 1}))}
        ctx {:configure! identity :submit! (fn [_ _ metrics] (swap! viewports conj metrics))}
        initial (assoc (input/open-runtime! (input/initial old)) :next-req 1 :host host)]
    (try
      (let [[st rendered] (input/drive-frames! ctx host initial 3 false [1 600 400])]
        (is (= 3 rendered))
        (is (= [[600 400]] @sizes))
        (is (= large (:metrics st)))
        (is (= 2 (get-in st [:ids :coordinate-space-id])))
        (is (= large (last @viewports)))
        (is (= old (first @viewports))))
      (finally (input/close-runtime! initial)))))
