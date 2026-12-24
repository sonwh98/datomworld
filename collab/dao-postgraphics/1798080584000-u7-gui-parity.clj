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
