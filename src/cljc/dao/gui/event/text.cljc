(ns dao.gui.event.text
  (:require [dao.gui.event.fault :as fault]
            [dao.gui.event.policies :as policies]))


(defn- focused-outputs
  [state event]
  (into [event]
        (keep (fn [id]
                (let [sub (get-in state [:subscriptions id])]
                  (when (and (= (:node-id sub) (:node-id event))
                             (= (:event-kind sub) (:event/kind event)))
                    {:dispatch/kind :dao.gui.event/subscriber,
                     :subscription/id id,
                     :subscriber/id (:subscriber/id sub),
                     :node-id (:node-id sub),
                     :event-kind (:event-kind sub),
                     :event event}))))
        (:subscription-order state)))


(defn cancel-preedit
  [state runtime-seq reason]
  (if-let [preedit (:ime-preedit state)]
    [(dissoc state :ime-preedit)
     (focused-outputs state
                      (assoc preedit
                             :runtime/seq runtime-seq
                             :event/phase :cancel
                             :reason reason))]
    [state []]))


(defn- valid-selection?
  [text {:keys [start length] :as selection}]
  (and (map? selection)
       (nat-int? start)
       (nat-int? length)
       (let [scalar-count #?(:cljd (.-length (.-runes text))
                             :jolt (count text)
                             :clj (.codePointCount ^String text 0 (count text))
                             :cljs (.-length (js/Array.from text)))]
         (and (<= start scalar-count)
              (<= length (- scalar-count start))))))


(defn step-text
  [state runtime-input]
  (let [{:keys [input/kind generation-id input-seq focus-id text selection]
         :as value} (:runtime/value runtime-input)
        preedit? (= :ime-preedit kind)
        focus (:focus state)
        {adopted :state, generation-fault :fault}
        (fault/adopt-or-stale-generation state generation-id)
        expected (:last-text-seq state)
        gap? (and (some? expected) (not= input-seq (inc expected)))
        gap-diagnostic (when gap?
                         (fault/diagnostic :dao.gui.event/input-sequence-gap
                                           :error :input-sequence-gap
                                           :expected-seq (inc expected)
                                           :actual-seq input-seq))]
    (cond
      (or (nil? generation-id)
          (not (integer? input-seq))
          (not (integer? (:time-us value)))
          (not (contains? value :focus-id))
          (not (string? text))
          (and preedit? (not (valid-selection? text selection))))
      {:state state,
       :outputs [(fault/diagnostic :dao.gui.event/malformed-text-event
                                   :error :malformed-text-event)]}

      generation-fault
      {:state state, :outputs [generation-fault]}

      (and (some? focus-id) (not= focus-id (:id focus)))
      {:state (assoc adopted :last-text-seq input-seq),
       :outputs (cond-> []
                  gap-diagnostic (conj gap-diagnostic)
                  true (conj (fault/diagnostic :dao.gui.event/focus-mismatch
                                               :warning :focus-mismatch
                                               :focus-id focus-id)))}

      (nil? focus-id)
      {:state (assoc adopted :last-text-seq input-seq),
       :outputs (cond-> [] gap-diagnostic (conj gap-diagnostic))}

      :else
      (let [focused-node (:node-id focus)
            intercepted? (policies/focused-path-intercepts? adopted focused-node :text)
            trap (policies/active-trap adopted)
            f-path (or (policies/node-path adopted focused-node) [])
            f-meta (or (when-let [r (policies/node-region adopted focused-node)]
                         (policies/region-meta adopted r))
                       (get-in adopted [:geometry :node-metas focused-node])
                       {})
            obscured? (and (some? trap)
                           (not (policies/node-in-trap? adopted focused-node f-path f-meta trap)))]
        (if (or intercepted? obscured?)
          {:state (assoc adopted :last-text-seq input-seq),
           :outputs (cond-> [] gap-diagnostic (conj gap-diagnostic))}
          (let [event (cond-> {:event/kind kind,
                               :event/phase (if preedit? :update :commit),
                               :runtime/seq (:runtime/seq runtime-input),
                               :focus-id focus-id,
                               :node-id focused-node,
                               :time-us (:time-us value),
                               :text text}
                        preedit? (assoc :selection selection))]
            {:state (cond-> (assoc adopted :last-text-seq input-seq)
                      (and preedit? (seq text)) (assoc :ime-preedit event)
                      (or (not preedit?) (empty? text)) (dissoc :ime-preedit)),
             :outputs (into (cond-> [] gap-diagnostic (conj gap-diagnostic))
                            (focused-outputs adopted event))}))))))


(defn step-ime-rect
  [state {:keys [focus/id rect]}]
  (let [focus (:focus state)]
    {:state state,
     :outputs
     [(cond
        (or (nil? id)
            (not (vector? rect))
            (not= 4 (count rect))
            (not (every? fault/finite-number? rect))
            (neg? (nth rect 2))
            (neg? (nth rect 3)))
        (fault/diagnostic :dao.gui.event/malformed-subscription-command
                          :error :malformed-subscription-command)

        (not= id (:id focus))
        (fault/diagnostic :dao.gui.event/focus-mismatch
                          :warning :focus-mismatch
                          :focus-id id)

        :else
        {:effect/kind :dao.gui.event/ime-rect-request,
         :focus-id id,
         :node-id (:node-id focus),
         :generation-id (:generation-id focus),
         :rect rect})]}))
