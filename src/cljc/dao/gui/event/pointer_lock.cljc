(ns dao.gui.event.pointer-lock
  (:require [dao.gui.event.fault :as fault]))


(defn- targeted-outputs
  [state event]
  (into [event]
        (keep (fn [id]
                (let [sub (get-in state [:subscriptions id])]
                  (when (and (= (:node-id event) (:node-id sub))
                             (= (:event/kind event) (:event-kind sub)))
                    {:dispatch/kind :dao.gui.event/subscriber,
                     :subscription/id id, :subscriber/id (:subscriber/id sub),
                     :node-id (:node-id event), :event-kind (:event/kind event),
                     :event event}))))
        (:subscription-order state)))


(defn release
  [state reason runtime-seq]
  (if-some [owner (:pointer-lock state)]
    {:state (dissoc state :pointer-lock),
     :outputs (targeted-outputs state {:event/kind :pointer-lock-lost,
                                       :node-id owner, :reason reason, :runtime/seq runtime-seq})}
    {:state state, :outputs []}))


(defn delta
  [state input runtime-seq]
  (let [{:keys [dx dy buttons modifiers time-us generation-id]} input
        owner (:pointer-lock state)
        stale (when (some? generation-id)
                (:fault (fault/adopt-or-stale-generation state generation-id)))]
    (cond
      (not (and (fault/finite-number? dx) (fault/finite-number? dy)
                (integer? buttons) (<= 0 buttons) (set? modifiers) (integer? time-us)))
      {:state state, :outputs [(fault/diagnostic :dao.gui.event/malformed-pointer-delta
                                                 :error :malformed-pointer-delta)]}
      stale {:state state, :outputs [stale]}
      (nil? owner) {:state state, :outputs []}
      :else
      {:state state, :outputs (targeted-outputs
                                state (-> input
                                          (dissoc :input/kind)
                                          (assoc :event/kind :pointer-delta,
                                                 :node-id owner,
                                                 :runtime/seq runtime-seq)))})))
