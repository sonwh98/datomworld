(ns yang.postgraphics.software
  "A coverage decision precedes publication of any paint operation.")


(defn- covered?
  [{:keys [node unsupported]} {:keys [kinds effects shaped-runs]}]
  (and (not unsupported) (contains? kinds (:op/kind node))
       (every? #(or (not (contains? node %)) (contains? effects %))
               [:mask :opacity :backdrop :shadow :outline :stroke :blur :blend :clip])
       (case (:op/kind node)
         :ui/group true
         :meta/region true
         :vector/shape (and (contains? kinds (first (:shape node)))
                            (or (vector? (:fill node)) (contains? effects (get-in node [:fill :kind]))))
         :text/paragraph (some? (get shaped-runs (:id node)))
         false)))


(defn project
  [world {:keys [occurrences output-space max-ops] :as context}]
  (let [unsupported (mapv :occurrence (remove #(covered? % context) occurrences))
        ops (filterv #(not (#{:meta/region :ui/group} (get-in % [:node :op/kind]))) occurrences)
        coverage {:unsupported unsupported :output-space output-space :count (count ops)}]
    (if (or (seq unsupported) (empty? ops) (> (count ops) (or max-ops 0))
            (not= output-space (get-in world [:space :color-space] :linear-srgb)))
      {:status :refused :reason :whole-frame-coverage :coverage coverage}
      {:status :ok :coverage coverage
       :paint (mapv (fn [{:keys [node] :as op}]
                      (cond-> op (= :text/paragraph (:op/kind node))
                              (assoc :shaped-run (get-in context [:shaped-runs (:id node)]))))
                    ops)})))
