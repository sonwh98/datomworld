(ns datomworld.demo.window-resize
  "Pure extent policy shared by the SDL demo interpreters.")


(defn valid-metrics?
  [{:keys [pixel-width pixel-height dpi-scale]}]
  (and (number? pixel-width) (pos? pixel-width)
       (number? pixel-height) (pos? pixel-height)
       (number? dpi-scale) (pos? dpi-scale)))


(defn event-metrics
  "SDL's queried physical extent is authoritative. WINDOW_RESIZED data1/2
   are window coordinates; never pass them directly to wgpu. Zero extents
   during minimization retain the last drawable extent."
  [previous event]
  (if (valid-metrics? (:metrics event)) (:metrics event) previous))


(defn resize-at
  "Optional --resize-at N W H: zero-based loop frame, size in SDL window
   coordinates. Each driver carries its own once-only execution flag."
  [args]
  (when-let [tail (seq (drop-while #(not= "--resize-at" %) args))]
    (let [values (vec (take 3 (rest tail)))
          _ (when-not (and (= 3 (count values)) (every? #(re-matches #"[0-9]+" %) values))
              (throw (ex-info "Expected --resize-at N W H" {:values values})))
          [n w h :as result] (mapv #?(:clj #(Long/parseLong %) :cljs #(js/parseInt % 10)
                                      :cljd #(int/parse %)) values)]
      (when-not (and (<= 0 n) (<= 1 w 2147483647) (<= 1 h 2147483647))
        (throw (ex-info "Invalid --resize-at frame/size" {:values result})))
      result)))


(defn config
  [{:keys [pixel-width pixel-height]} base]
  (assoc base :viewport-size [pixel-width pixel-height]
         :viewport-width pixel-width :viewport-height pixel-height))


(defn overlay-scene
  [{:keys [pixel-width pixel-height]}]
  [{:op/kind :frame/clear :color [0.1 0.2 0.3 1]}
   {:op/kind :draw/fill-rect :rect [(- (/ pixel-width 2) 200) (- (/ pixel-height 2) 150) 400 300]
    :color [0.8 0.4 0.2 1]}
   {:op/kind :draw/path
    :segments [[:move-to 80 80] [:line-to 180 180] [:line-to 80 180]
               [:line-to 180 80] [:quad-to 130 40 80 80] [:close]]
    :fill [0.2 0.8 0.4 1] :stroke [0.2 0.4 1 1] :stroke-width 4}
   {:op/kind :draw/text :text "DAO postgraphics" :position [40 (- pixel-height 70)] :font-size 20 :align :start}
   {:op/kind :draw/text :text "DAO" :position [(/ pixel-width 2) (- pixel-height 70)] :font-size 20 :align :center}
   {:op/kind :draw/text :text "DAO" :position [(- pixel-width 40) (- pixel-height 70)] :font-size 20 :align :end}])
