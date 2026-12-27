(ns dao.gui.event.foreign
  (:require [dao.gui.event.fault :as fault]))


(def yield-capacity 32)


(defn effect
  [state foreign-id origin kind payload]
  (when-some [gen (get-in state [:foreign-attachments foreign-id])]
    (merge payload {:effect/kind kind, :foreign/id foreign-id,
                    :origin/seq origin, :attachment/gen gen})))


(defn remember
  [state effect region wheel]
  (let [origin (:origin/seq effect)
        ;; Snapshot fallback metadata as well as the path itself.
        path (mapv (fn [entry]
                     (update entry :op/meta
                             #(merge (get-in state [:geometry :node-metas
                                                    (:node-id entry)]) %)))
                   (:interaction/path region))
        order (conj (or (:foreign-yield-order state) []) origin)
        state (assoc-in state [:foreign-yields origin]
                        (assoc (select-keys effect [:foreign/id :attachment/gen])
                               :region (assoc region :interaction/path path)
                               :wheel wheel
                               :regions (filterv (comp (set (map :node-id path)) :node-id)
                                                 (get-in state [:geometry :regions]))))]
    (if (> (count order) yield-capacity)
      (-> state
          (assoc :foreign-yield-order (into [] (subvec order 1)))
          (update :foreign-yields dissoc (first order)))
      (assoc state :foreign-yield-order order))))


(defn correlate
  [state {:keys [origin/seq foreign/id attachment/gen]}]
  (let [pending (get-in state [:foreign-yields seq])
        reason (cond
                 (or (nil? gen)
                     (not= gen (get-in state [:foreign-attachments id]))
                     (and pending
                          (not= [id gen] ((juxt :foreign/id :attachment/gen)
                                          pending))))
                 :stale-attachment-gesture-yield
                 (nil? pending) :late-gesture-yield
                 (:yielded? pending) :duplicate-gesture-yield)]
    (if reason
      {:state state,
       :outputs [(fault/diagnostic (keyword "dao.gui.event" (name reason))
                                   :warning reason :foreign/id id
                                   :origin/seq seq :attachment/gen gen)]}
      {:state (assoc-in state [:foreign-yields seq :yielded?] true),
       :pending pending})))


(defn- foreign-id-for-node
  [state node-id]
  (when (some? node-id)
    (or (get-in state [:geometry :node-metas node-id :foreign/id])
        (some #(when (= node-id (:node-id %)) (get-in % [:op/meta :foreign/id]))
              (get-in state [:geometry :regions])))))


(defn focused-id
  [state]
  (foreign-id-for-node state (get-in state [:focus :node-id])))


(defn focused-effects
  [before after origin outputs]
  (let [old-id (focused-id before)
        new-id (focused-id after)
        blur (effect before old-id origin :foreign-surface/focus {:focused? false})
        focus (effect after new-id origin :foreign-surface/focus {:focused? true})
        changed? (not= (dissoc blur :focused?) (dissoc focus :focused?))
        ;; Action bindings that claimed the keystroke prevent forwarding that
        ;; shortcut to a focused foreign surface.
        action-claimed?
        (boolean (some #(= :dao.gui.event/action (:dispatch/kind %)) outputs))
        forwarded (keep (fn [event]
                          (case (:event/kind event)
                            :keyboard
                            (when (and (:focus-id event) (not action-claimed?))
                              (effect before (foreign-id-for-node before (:node-id event))
                                      origin :foreign-surface/input
                                      {:packet (assoc event :input/kind :keyboard
                                                      :phase (:event/phase event))}))
                            (:ime-preedit :text-commit)
                            (let [phase (:event/phase event)
                                  cancel? (= :cancel phase)]
                              (effect (if cancel? before after)
                                      (if cancel? old-id new-id)
                                      origin :foreign-surface/ime
                                      (assoc (select-keys event [:text :selection])
                                             :phase (if (= :update phase) :preedit phase))))
                            nil))
                        outputs)]
    (into outputs (concat forwarded (when changed? (keep identity [blur focus]))))))
