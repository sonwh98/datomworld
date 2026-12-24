(require '[dao.gui.compiler :as gui] '[dao.gui.interaction-test :as fixture] '[dao.postgraphics.world :as world])


(let [form [:gui/rich-text {:width 30 :spans [{:text "A" :font-family :sans :italic? true :weight 700}
                                              {:text "漢" :underline? true :color :accent}]}]
      db {:gui/theme {:palette {:accent [1 0 0 1]}}}
      caps (assoc fixture/capabilities :shape-text @#'fixture/fixture-shaper)
      flat (gui/compile-ui form nil db caps)
      w (gui/compile-world form nil db caps)
      paragraphs (filter #(= :text/paragraph (:op/kind %)) (vals (:nodes w)))
      actual (apply str (map :text (mapcat :runs paragraphs)))]
  (prn :flat flat :paragraphs paragraphs :structural (world/structural-diagnostics w))
  (prn :expected "A漢" :actual actual)
  (assert (= "A漢" actual)))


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
  (assert (not= wa wb))
  (doseq [[x flat w] [[1 a wa] [2 b wb]]]
    (let [vertices [[0 0 -2] [x 0 -2]]
          find-node (fn [kind] (first (filter #(= kind (:op/kind %)) (vals (:nodes w)))))
          geometry (find-node :scene/geometry)
          portal (find-node :view/portal)
          [address id :as ref] (:root portal)]
      (assert (= [{:op/kind :draw3d/lines :vertices vertices}] (lines flat)))
      (assert (= :lines (:topology geometry)))
      (assert (= vertices (:vertices geometry)))
      (assert (= address (get w world/world-key)))
      (assert (= :scene/group (get-in w [:nodes id :op/kind])))
      (assert (= ref (first (:children portal))))
      (assert (not-any? #(= "portal" (namespace %)) (:definitions w)))
      (assert (= [] (world/structural-diagnostics w))))))
