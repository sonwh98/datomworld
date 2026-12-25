(ns datomworld.demo.earth-moon-web-vm-test
  (:require [cljs.test :refer [deftest is testing]]
            [datomworld.demo.earth-moon :as em-web]
            [yin.vm :as vm]))


(deftest yin-vm-query-parsing-test
  (testing "query string detection for yin.vm mode"
    (is (false? (em-web/yin-vm-query? nil)))
    (is (false? (em-web/yin-vm-query? "")))
    (is (false? (em-web/yin-vm-query? "?foo=bar")))
    (is (false? (em-web/yin-vm-query? "?yin-vm=0")))
    (is (false? (em-web/yin-vm-query? "?driver=host")))
    (is (true? (em-web/yin-vm-query? "?yin-vm=1")))
    (is (true? (em-web/yin-vm-query? "?yin-vm=true")))
    (is (true? (em-web/yin-vm-query? "?yin-vm=yes")))
    (is (true? (em-web/yin-vm-query? "?foo=1&yin-vm=1&bar=2")))
    (is (true? (em-web/yin-vm-query? "?driver=yin-vm")))
    (is (true? (em-web/yin-vm-query? "?a=b&driver=yin-vm")))))


(deftest sanitize-vm-reply-test
  (testing "raw JS textures stay on host side and sanitized metadata is machine-data"
    (let [raw-reply {:status :loaded
                     :texture {:image #js {:tagName "IMG"}
                               :data-bytes (js/Uint8Array. 16)
                               :width 1024
                               :height 512
                               :source-id "/assets/images/earth_land_ocean_ice_1024.jpg"}}
          sanitized (em-web/sanitize-vm-reply raw-reply)]
      (is (= {:status :loaded
              :width 1024
              :height 512
              :source-id "/assets/images/earth_land_ocean_ice_1024.jpg"}
             sanitized))
      (is (not (contains? sanitized :texture)))
      (is (vm/machine-data? sanitized))))
  (testing "failure replies pass through untouched"
    (let [err-reply {:status :failed :message "Texture load failed"}]
      (is (= err-reply (em-web/sanitize-vm-reply err-reply)))
      (is (vm/machine-data? err-reply)))))


(deftest forward-pointer-hover-suppression-test
  (testing "yin.vm mode suppresses hover pointermove when no button or contact is active"
    (let [active* (atom #{})]
      (is (false? (em-web/forward-pointer? true active* {:phase :move :id 1 :buttons 0})))
      (is (true? (em-web/forward-pointer? true active* {:phase :down :id 1 :buttons 1})))
      (is (= #{1} @active*))
      (is (true? (em-web/forward-pointer? true active* {:phase :move :id 1 :buttons 1})))
      ;; Touch/stylus contact with buttons=0 while pointer is still down
      (is (true? (em-web/forward-pointer? true active* {:phase :move :id 1 :buttons 0})))
      (is (true? (em-web/forward-pointer? true active* {:phase :up :id 1 :buttons 0})))
      (is (empty? @active*))
      (is (false? (em-web/forward-pointer? true active* {:phase :move :id 1 :buttons 0})))))
  (testing "default host mode forwards hover pointermove unchanged"
    (let [active* (atom #{})]
      (is (true? (em-web/forward-pointer? false active* {:phase :move :id 1 :buttons 0}))))))


(deftest web-vm-connection-lifecycle-test
  (testing "make-vm-connection drives Boundary 1 open -> read-asset -> tick -> render -> surface -> close"
    (let [ops* (atom [])
          pending-assets* (atom {})
          rendered* (atom 0)
          closed* (atom false)
          h (em-web/make-vm-connection
              {:webgpu? false
               :initial-metrics {:pixel-width 640.0 :pixel-height 480.0 :dpi-scale 1.0}
               :interpret-fn
               (fn [_h {:keys [op asset metrics] :as req}]
                 (swap! ops* conj op)
                 (case op
                   :earth-moon/open
                   {:status :ready :metrics metrics}

                   :earth-moon/read-asset
                   (do
                     (swap! pending-assets* assoc asset req)
                     nil)

                   :earth-moon/render
                   (do
                     (swap! rendered* inc)
                     {:status :presented})

                   :earth-moon/close
                   (do
                     (reset! closed* true)
                     {:status :closed})))})]
      (#'em-web/pump-vm! h)
      (is (= :ready (:phase (#'em-web/current-state h))))
      (is (= #{:earth :moon} (set (keys @pending-assets*))))

      ;; Async image load replies store raw host payload and send machine-data to yin.vm
      (doseq [[asset req] @pending-assets*]
        (#'em-web/asset-reply! h req {:status :loaded
                                      :texture {:image #js {:src (name asset)}
                                                :width 64
                                                :height 32
                                                :source-id (name asset)}}))
      (is (= #{:earth-tex :moon-tex} (set (keys @(:textures* h)))))
      (is (empty? (:pending (#'em-web/current-state h))))

      ;; Tick triggers a render through yin.vm
      (#'em-web/tick! h)
      (is (= 1 @rendered*))
      (is (= 1 (:presented-count (#'em-web/current-state h))))

      ;; Keyboard Space pauses playback inside yin.vm
      (is (true? (get-in (#'em-web/current-state h) [:input :playback :animating?])))
      (#'em-web/input! h {:input/kind :input/keyboard :phase :down :code :space})
      (#'em-web/input! h {:input/kind :input/keyboard :phase :up :code :space})
      (is (false? (get-in (#'em-web/current-state h) [:input :playback :animating?])))

      ;; Surface resize bumps epoch cleanly
      (#'em-web/surface! h {:pixel-width 1024.0 :pixel-height 768.0 :dpi-scale 1.0} true)
      (is (= 1 (:epoch (#'em-web/current-state h))))
      (is (= 1024.0 (get-in (#'em-web/current-state h) [:metrics :pixel-width])))

      ;; Clean shutdown emits :earth-moon/close and halts the VM
      (#'em-web/stop-vm! h)
      (is (true? @closed*))
      (is (true? (get-in @(:vm* h) [:machine :halted?])))
      (is (= :closed (:phase (#'em-web/current-state h)))))))


(deftest web-vm-resize-during-delayed-render-and-queued-moves-test
  (testing "P1.5: resize during delayed async render does not overlap or overwrite WebGPU submission"
    (let [renders* (atom [])
          h (em-web/make-vm-connection
              {:webgpu? true
               :initial-metrics {:pixel-width 640.0 :pixel-height 480.0 :dpi-scale 1.0}
               :interpret-fn
               (fn [_h {:keys [op metrics] :as req}]
                 (case op
                   :earth-moon/open {:status :ready :metrics metrics}
                   :earth-moon/read-asset {:status :missing}
                   :earth-moon/render (do (swap! renders* conj req) nil)
                   :earth-moon/close {:status :closed}))})]
      (#'em-web/pump-vm! h)
      (#'em-web/tick! h)
      (is (= 1 (count @renders*)))
      (let [r1 (first @renders*)]
        ;; Resize while r1 is still in-flight
        (#'em-web/surface! h {:pixel-width 1024.0 :pixel-height 768.0 :dpi-scale 1.0} true)
        (#'em-web/tick! h)
        (is (= 1 (count @renders*))
            "Second render is held until r1 settles")
        ;; Complete r1 (stale epoch 0) -> triggers r2 in epoch 1
        (#'em-web/reply! h r1 {:status :presented})
        (is (= 0 (:presented-count (#'em-web/current-state h))))
        (is (= 2 (count @renders*)))
        (let [r2 (second @renders*)]
          (is (= 1 (:epoch r2)))
          (is (= 1024.0 (get-in r2 [:metrics :pixel-width])))
          (#'em-web/reply! h r2 {:status :presented})
          (is (= 1 (:presented-count (#'em-web/current-state h))))))
      (#'em-web/stop-vm! h)))

  (testing "P1.5: gpu-render! busy guard returns :skipped without overwriting active :pending"
    (let [sentinel-finish (fn [_] :original)
          h (em-web/make-vm-connection {:webgpu? true})]
      (reset! (:gpu* h) {:pending {:present? true :facts []}
                         :commands [:cmd1]
                         :finish! sentinel-finish})
      (is (= {:status :skipped} (#'em-web/gpu-render! h {:frame {} :metrics {}})))
      (is (identical? sentinel-finish (:finish! @(:gpu* h))))
      (is (= [:cmd1] (:commands @(:gpu* h))))))

  (testing "P2.7: queued active pointermove events coalesce per tick"
    (let [h (em-web/make-vm-connection
              {:webgpu? false
               :initial-metrics {:pixel-width 640.0 :pixel-height 480.0 :dpi-scale 1.0}
               :interpret-fn
               (fn [_h {:keys [op metrics]}]
                 (case op
                   :earth-moon/open {:status :ready :metrics metrics}
                   :earth-moon/read-asset {:status :missing}
                   :earth-moon/render {:status :presented}
                   :earth-moon/close {:status :closed}))})]
      (#'em-web/pump-vm! h)
      (#'em-web/input! h {:input/kind :input/pointer :phase :down :id 1 :type :mouse
                          :buttons 1 :position {:x 100 :y 100} :pressure 1.0 :time-us 10000})
      (#'em-web/enqueue-input! h {:input/kind :input/pointer :phase :move :id 1 :type :mouse
                                  :buttons 1 :position {:x 120 :y 100} :pressure 1.0 :time-us 20000})
      (#'em-web/enqueue-input! h {:input/kind :input/pointer :phase :move :id 1 :type :mouse
                                  :buttons 1 :position {:x 220 :y 100} :pressure 1.0 :time-us 30000})
      (is (= 1 (count @(:pending-inputs* h))) "Consecutive drag moves coalesce in queue")
      (#'em-web/tick! h)
      (is (empty? @(:pending-inputs* h)) "Queue drains on tick")
      ;; Pan recognized (:start) on first move past slop; next coalesced move updates :seconds
      (#'em-web/enqueue-input! h {:input/kind :input/pointer :phase :move :id 1 :type :mouse
                                  :buttons 1 :position {:x 260 :y 100} :pressure 1.0 :time-us 40000})
      (#'em-web/enqueue-input! h {:input/kind :input/pointer :phase :move :id 1 :type :mouse
                                  :buttons 1 :position {:x 320 :y 100} :pressure 1.0 :time-us 50000})
      (is (= 1 (count @(:pending-inputs* h))) "Subsequent consecutive drag moves coalesce in queue")
      (#'em-web/tick! h)
      (is (pos? (get-in (#'em-web/current-state h) [:input :playback :seconds]))
          "Coalesced scrub drag advances playback seconds")
      (#'em-web/stop-vm! h))))


(deftest web-vm-input-overflow-ordering-test
  (testing "P2.1: a discrete :up never jumps ahead of un-flushed overflow moves; backlog drains on tick"
    (let [h (em-web/make-vm-connection
              {:webgpu? false
               :initial-metrics {:pixel-width 640.0 :pixel-height 480.0 :dpi-scale 1.0}
               :interpret-fn
               (fn [_h {:keys [op metrics]}]
                 (case op
                   :earth-moon/open {:status :ready :metrics metrics}
                   :earth-moon/read-asset {:status :missing}
                   :earth-moon/render {:status :presented}
                   :earth-moon/close {:status :closed}))})
          contacts (fn [] (get-in (#'em-web/current-state h) [:input :contacts]))]
      (#'em-web/pump-vm! h)
      (#'em-web/input! h {:input/kind :input/pointer :phase :down :id 1 :type :touch
                          :buttons 1 :position {:x 0 :y 100} :pressure 1.0 :time-us 1})
      (#'em-web/input! h {:input/kind :input/pointer :phase :down :id 2 :type :touch
                          :buttons 1 :position {:x 0 :y 200} :pressure 1.0 :time-us 2})
      (is (= #{1 2} (contacts)))
      ;; 300 alternating-id drag moves do not coalesce and overflow the 256 bound.
      (dotimes [i 150]
        (#'em-web/enqueue-input! h {:input/kind :input/pointer :phase :move :id 1 :type :touch
                                    :buttons 1 :position {:x (inc i) :y 100} :pressure 1.0
                                    :time-us (+ 100 i)})
        (#'em-web/enqueue-input! h {:input/kind :input/pointer :phase :move :id 2 :type :touch
                                    :buttons 1 :position {:x (inc i) :y 200} :pressure 1.0
                                    :time-us (+ 100 i)}))
      (is (= 300 (count @(:pending-inputs* h))))
      ;; Discrete :up enqueues at the tail and flushes only 256; the :up stays behind.
      (#'em-web/input! h {:input/kind :input/pointer :phase :up :id 1 :type :touch
                          :buttons 0 :position {:x 999 :y 100} :pressure 0.0 :time-us 999999})
      (is (= 45 (count @(:pending-inputs* h))) "256 flushed, 44 moves + :up carried over")
      (is (= #{1 2} (contacts)) ":up has NOT jumped ahead of the un-flushed overflow moves")
      ;; A subsequent tick services the retained backlog with no new arrivals.
      (#'em-web/tick! h)
      (is (empty? @(:pending-inputs* h)) "backlog fully drained on empty arrival")
      (is (= #{2} (contacts)) ":up admitted only after the older moves")
      (#'em-web/stop-vm! h))))
