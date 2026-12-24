(ns yang.postgraphics.a11y)


(defn project
  [world {:keys [confirmed selection]}]
  (if (and (= :dao.terminal/presented-geometry (:message/kind confirmed))
           (some? (:frame-id confirmed)) (:attempt-id selection)
           (= (:dao.postgraphics/world world) (:world-addr selection))
           (= (:profile selection) (:dao.postgraphics/profile world))
           (every? #(= (:world-addr selection) (first (:occurrence %))) (:nodes confirmed))
           (= (:attempt-id selection) (:attempt-id confirmed))
           (= (:generation selection) (:generation-id confirmed))
           (= (:coordinate-space-id selection) (:coordinate-space-id confirmed)))
    {:status :ok :frame-id (:frame-id confirmed)
     :nodes (into [] (keep (fn [{:keys [regions occurrence node-id]}]
                             (let [meta (get-in world [:nodes (last occurrence) :op/meta])]
                               (when (and (some #(contains? meta %)
                                                [:a11y/role :a11y/label :a11y/value :a11y/states :a11y/actions]) (seq regions) (= node-id (:node-id meta)))
                                 (assoc (select-keys meta [:node-id :a11y/role :a11y/value :a11y/label :a11y/states :a11y/actions])
                                        :regions regions :occurrence occurrence)))))
                  (:nodes confirmed))}
    {:status :refused :reason :unconfirmed-geometry}))
