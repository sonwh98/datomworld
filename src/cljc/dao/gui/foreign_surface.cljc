(ns dao.gui.foreign-surface)


(defn step
  "Reconciles a complete compiled frame with explicit lifecycle state.
   Feed :runtime-input values into the :foreign-surface runtime source;
   the multiplexer assigns their sequence and time. Start with nil state."
  [{:keys [attachments next-gen] :or {attachments {} next-gen 0}} frame]
  (let [surfaces (into []
                       (keep (fn [{:keys [rect] :as op}]
                               (let [{:keys [foreign/id foreign/surface]} (:op/meta op)]
                                 (when (and (= :meta/region (:op/kind op)) surface)
                                   (let [{:keys [width height]} (:local-size op)
                                         [_ _ width height] (or rect [0 0 width height])]
                                     (when (and (number? width) (pos? width)
                                                (number? height) (pos? height))
                                       [id (assoc surface :width width :height height)]))))))
                       frame)
        desired (into {} surfaces)
        _ (when-not (= (count desired) (count surfaces))
            (throw (ex-info "Duplicate foreign surface ID in frame" {:surfaces (mapv first surfaces)})))
        config #(select-keys % [:mode :target/kind :config])
        retiring (->> (keys attachments)
                      (filter #(or (not (contains? desired %))
                                   (not= (config (attachments %)) (config (desired %)))))
                      (sort-by pr-str))
        emit (fn [result effect-kind input-kind id data]
               (let [data (assoc data :foreign/id id)]
                 (cond-> (update result :effects conj (assoc data :effect/kind effect-kind))
                   input-kind (update :runtime-input conj
                                      (assoc (select-keys data [:foreign/id :attachment/gen])
                                             :input/kind input-kind)))))
        result (reduce (fn [result id]
                         (emit result :foreign-surface/detach :foreign-surface/detached
                               id (select-keys (attachments id) [:attachment/gen])))
                       {:state {:attachments (apply dissoc attachments retiring) :next-gen next-gen}
                        :effects [] :runtime-input []}
                       retiring)]
    (reduce (fn [result [id surface]]
              (let [previous (get-in result [:state :attachments id])
                    size #(select-keys % [:width :height :scale])]
                (cond
                  (nil? previous)
                  (let [gen (inc (get-in result [:state :next-gen]))
                        attachment (assoc surface :attachment/gen gen)]
                    (-> result
                        (assoc-in [:state :next-gen] gen)
                        (assoc-in [:state :attachments id] attachment)
                        (emit :foreign-surface/attach :foreign-surface/attached id attachment)))

                  (not= (size previous) (size surface))
                  (let [dimensions (size surface)]
                    (-> result
                        (update-in [:state :attachments id] merge dimensions)
                        (emit :foreign-surface/resize nil id
                              (assoc dimensions :attachment/gen (:attachment/gen previous)))))

                  :else result)))
            result surfaces)))
