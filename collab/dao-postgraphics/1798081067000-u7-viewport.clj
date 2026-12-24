(require '[dao.gui.compiler :as gui] '[dao.gui.interaction-test :as fixture] '[dao.postgraphics.world :as world])


(let [form (fn [x]
             [:row [:rect {:width 30 :height 20}]
              [:gui/viewport-3d {:width 100 :height 50
                                 :ops [fixture/viewport-camera
                                       {:op/kind :draw3d/lines :vertices [[0 0 -2] [x 0 -2]]}]
                                 :node-id ::fixture/orbit :on-tap true}]
              [:rect {:width 10 :height 20}]])
      compile-pair (fn [f] (mapv #(f (form %) nil {} fixture/capabilities) [1 2]))
      [a b] (compile-pair gui/compile-ui)
      [wa wb] (compile-pair gui/compile-world)
      lines #(filterv (fn [op] (= :draw3d/lines (:op/kind op))) %)]
  (prn :flat (lines a) (lines b) :equal-worlds (= wa wb)
       :portals (filter #(= :view/portal (:op/kind %)) (vals (:nodes wa)))
       :definitions (:definitions wa) :diagnostics (mapv world/structural-diagnostics [wa wb]))
  (assert (not= (lines a) (lines b)))
  (assert (not= wa wb) "Changing inline viewport geometry must affect the scene"))
