(ns dao.gui.event.keyboard
  (:require [dao.gui.event.fault :as fault]
            [dao.gui.event.policies :as policies]
            [dao.gui.event.text :as text]
            [dao.gui.event.trace :as trace]))


(defn- keyboard-sub?
  [sub focus-node phase]
  (and (= (:node-id sub) focus-node)
       (= :keyboard (:event-kind sub))
       (if (nil? (:keyboard/phases sub))
         (or (= phase :down) (= phase :up))
         (contains? (:keyboard/phases sub) phase))))


(defn cancel-held-keys
  "Emits a keyboard :cancel phase and clears :keys-down if keys are held."
  [state runtime-seq reason]
  (let [keys-down (:keys-down state)]
    (if (empty? keys-down)
      [state []]
      (let [focus (:focus state)
            cancel-event {:event/kind :keyboard,
                          :runtime/seq runtime-seq,
                          :event/phase :cancel,
                          :focus-id (:id focus),
                          :node-id (:node-id focus),
                          :reason reason,
                          :released-key-codes (set keys-down)}
            ;; Dispatches
            dispatches
            (into []
                  (keep (fn [sub-id]
                          (let [sub (get-in state [:subscriptions sub-id])]
                            (when (keyboard-sub? sub (:node-id focus) :cancel)
                              {:dispatch/kind :dao.gui.event/subscriber,
                               :subscription/id (:subscription/id sub),
                               :subscriber/id (:subscriber/id sub),
                               :node-id (:node-id sub),
                               :event-kind (:event-kind sub),
                               :event cancel-event}))))
                  (:subscription-order state))]
        [(assoc state :keys-down []) (into [cancel-event] dispatches)]))))


(defn clear-focus-and-keys
  ([state runtime-seq reason]
   (clear-focus-and-keys state runtime-seq reason true))
  ([state runtime-seq reason emit-effect?]
   (let [[st key-outs] (cancel-held-keys state runtime-seq reason)
         [st text-outs] (text/cancel-preedit st runtime-seq reason)
         outputs (into key-outs text-outs)
         effect {:effect/kind :dao.gui.event/focus-request, :operation :clear}]
     [(assoc st :focus {:id nil, :node-id nil, :generation-id nil})
      (if emit-effect? (conj outputs effect) outputs)])))


(defn set-focus
  [state runtime-seq focus-value]
  (let [[st key-outs] (cancel-held-keys state runtime-seq :focus-lost)
        [st text-outs] (text/cancel-preedit st runtime-seq :focus-lost)
        effect {:effect/kind :dao.gui.event/focus-request,
                :operation :set,
                :focus-id (:focus/id focus-value),
                :node-id (:node-id focus-value),
                :generation-id (:generation-id state)}]
    [(assoc st
            :focus {:id (:focus/id focus-value),
                    :node-id (:node-id focus-value),
                    :generation-id (:generation-id state)})
     (conj (into key-outs text-outs) effect)]))


(defn- malformed-keyboard-event?
  [value]
  (let [{:keys [generation-id input-seq time-us phase repeat? modifiers]} value
        key-map (:key value)]
    (or (not (some? generation-id))
        (not (integer? input-seq))
        (not (integer? time-us))
        (not (map? key-map))
        (seq (remove #{:code :logical :location} (keys key-map)))
        (not (keyword? (:code key-map)))
        (not (contains? #{:standard :left :right :numpad :unknown}
                        (:location key-map)))
        (not
          (or
            (nil? (:logical key-map))
            (and
              (string? (:logical key-map))
              (let [s (:logical key-map)
                    len (count s)]
                (if (= 1 len)
                  true
                  (if (= 2 len)
                    #?(:cljd (and (<= 0xD800 (.codeUnitAt ^String s 0) 0xDBFF)
                                  (<= 0xDC00 (.codeUnitAt ^String s 1) 0xDFFF))
                       :cljs (and (<= 0xD800 (.charCodeAt s 0) 0xDBFF)
                                  (<= 0xDC00 (.charCodeAt s 1) 0xDFFF))
                       :clj (and
                              (Character/isHighSurrogate (.charAt ^String s 0))
                              (Character/isLowSurrogate (.charAt ^String s 1)))
                       :default (and
                                  (<= 0xD800 (.codeUnitAt ^String s 0) 0xDBFF)
                                  (<= 0xDC00 (.codeUnitAt ^String s 1) 0xDFFF)))
                    false))))
            (keyword? (:logical key-map))))
        ;; modifiers must be a set, nil is rejected
        (not (set? modifiers))
        (not (every? #{:alt :control :meta :shift :caps-lock :num-lock
                       :scroll-lock}
                     modifiers))
        (not (contains? #{:up :down} phase))
        (not (boolean? repeat?))
        (and (= :up phase) repeat?)
        (not (contains? value :focus-id))
        (seq (remove #{:input/kind :generation-id :input-seq :time-us :phase
                       :focus-id :repeat? :modifiers :key}
                     (keys value))))))


(defn keyboard-dispatches
  "Subscriber fan-out dispatches for one validated :keyboard event."
  [state event]
  (let [focus-id (:focus-id event)
        node-id (:node-id event)
        phase (:event/phase event)]
    (if (and (some? focus-id) (some? node-id))
      (into []
            (keep (fn [sub-id]
                    (let [sub (get-in state [:subscriptions sub-id])]
                      (when (keyboard-sub? sub node-id phase)
                        {:dispatch/kind :dao.gui.event/subscriber,
                         :subscription/id (:subscription/id sub),
                         :subscriber/id (:subscriber/id sub),
                         :node-id (:node-id sub),
                         :event-kind (:event-kind sub),
                         :event event}))))
            (:subscription-order state))
      [])))


(defn step-keyboard
  ([state runtime-input]
   (step-keyboard state runtime-input nil))
  ([state runtime-input {:keys [defer-down-dispatches?]}]
   (let [value (:runtime/value runtime-input)
         rt-seq (:runtime/seq runtime-input)
         {:keys [generation-id input-seq focus-id phase repeat? modifiers]} value
         key-map (:key value)
         {adopted :state, fault :fault}
         (fault/adopt-or-stale-generation state generation-id)]
     (cond
       (malformed-keyboard-event? value)
       {:state state,
        :outputs [(fault/diagnostic :dao.gui.event/malformed-keyboard-event
                                    :error
                                    :malformed-keyboard-event)]}
       (some? fault) {:state state, :outputs [fault]}
       :else
       (let [expected (:last-keyboard-seq adopted)
             ;; The first keyboard event in a generation must be seq 0.
             gap? (if (nil? expected)
                    (not= input-seq 0)
                    (not= input-seq (inc expected)))
             [adopted gap-outs]
             (if gap?
               (let [[st cancels] (clear-focus-and-keys adopted
                                                        rt-seq
                                                        :input-sequence-gap
                                                        false)
                     diag (fault/diagnostic :dao.gui.event/input-sequence-gap
                                            :error :input-sequence-gap
                                            :expected-seq (if (nil? expected)
                                                            0
                                                            (inc expected))
                                            :actual-seq input-seq)]
                 [st (into [diag] cancels)])
               [adopted []])
             focus (:focus adopted)
             mismatch? (and (some? focus-id) (not= focus-id (:id focus)))
             code (:code key-map)
             keys-down (:keys-down adopted)
             held? (boolean ((set keys-down) code))
             ;; Check diagnostic conditions
             [diag dropped?]
             (cond mismatch? [(fault/diagnostic :dao.gui.event/focus-mismatch
                                                :warning :focus-mismatch
                                                :focus-id focus-id) true]
                   (and (= :down phase) (not repeat?) held?)
                   [(fault/diagnostic :dao.gui.event/duplicate-key-down
                                      :warning :duplicate-key-down
                                      :key-code code) true]
                   (and (= :up phase) (not held?))
                   [(fault/diagnostic :dao.gui.event/orphan-key-up
                                      :warning :orphan-key-up
                                      :key-code code) true]
                   :else [nil false])]
         (if dropped?
           {:state (assoc adopted :last-keyboard-seq input-seq),
            :outputs (cond-> gap-outs diag (conj diag))}
           (let [;; Update keys-down
                 next-keys-down
                 (cond (and (= :down phase) (not held?))
                       (vec (trace/edn-sort (conj keys-down code)))
                       (= :up phase) (filterv #(not= code %) keys-down)
                       :else keys-down)
                 next-state (assoc adopted
                                   :keys-down next-keys-down
                                   :last-keyboard-seq input-seq)
                 ;; Validated focus target for THIS packet: nil when :focus-id is nil
                 focused-node (when (some? focus-id) (:node-id focus))
                 ;; Step 3: capture-phase :event/intercept blocking on focused path
                 intercepted? (and (some? focused-node)
                                   (policies/focused-path-intercepts?
                                     next-state focused-node :keyboard))]
             (if intercepted?
               {:state next-state,
                :outputs (cond-> gap-outs diag (conj diag)),
                :intercepted? true}
               (let [;; Step 4: check whether validated focus target is within active modal trap
                     trap (policies/active-trap next-state)
                     f-path (when (some? focused-node)
                              (or (policies/node-path next-state focused-node) []))
                     f-meta (when (some? focused-node)
                              (or (when-let [r (policies/node-region next-state focused-node)]
                                    (policies/region-meta next-state r))
                                  (get-in next-state [:geometry :node-metas focused-node])
                                  {}))
                     focused-in-trap? (or (nil? trap)
                                          (nil? focused-node)
                                          (policies/node-in-trap? next-state focused-node f-path f-meta trap))
                     ;; Construct raw keyboard observation envelope
                     event {:event/kind :keyboard,
                            :runtime/seq rt-seq,
                            :event/phase phase,
                            :focus-id focus-id,
                            :node-id focused-node,
                            :key key-map,
                            :modifiers modifiers,
                            :repeat? repeat?,
                            :time-us (:time-us value)}
                     emit-dispatches? (and (some? focused-node)
                                           (not mismatch?)
                                           focused-in-trap?
                                           (not (and defer-down-dispatches?
                                                     (= :down phase))))
                     dispatches (if emit-dispatches?
                                  (keyboard-dispatches next-state event)
                                  [])]
                 {:state next-state,
                  :outputs (cond-> gap-outs
                             diag (conj diag)
                             focused-in-trap? (conj event)
                             (seq dispatches) (into dispatches)),
                  :keyboard-event event,
                  :focused-obscured? (not focused-in-trap?)})))))))))
