(ns dao.postgraphics.wgpu.terminal
  "Portable terminal adapter for a device command writer and an independent
   facts cursor. A presentation consumes its frozen geometry exactly once."
  (:require [dao.nao.wgpu.word :as word]
            [dao.stream :as stream]))


(defn open
  [facts device milestone]
  (let [out (stream/cursor facts :dao.stream/oldest)]
    {:facts facts :device device :milestone milestone
     :cursor (:dao.stream/cursor out) :outcome (:dao.stream/outcome out)
     :pending {} :presented {} :outdated {} :status :opening}))


(defn track
  "Register a frozen geometry selection before its command can be observed.
   The producer retains the same selection through append full."
  [state command selection]
  (let [{:dao.nao.wgpu/keys [request epoch surface attempt present?]} command
        {:keys [slot generation]} surface
        key [epoch request]
        entry (assoc selection :attempt attempt :slot slot :generation generation)]
    (when-not (and present? (= :ready (:status state)) (= epoch (:epoch state))
                   (= attempt (:attempt-id selection))
                   (= [slot generation] ((juxt :surface :generation) selection))
                   (> generation (get-in state [:outdated slot] 0))
                   (or (= entry (get-in state [:pending key]))
                       (and (not (contains? (:pending state) key))
                            (< (count (filter #(= slot (:slot %)) (vals (:pending state)))) 2)
                            (pos? (word/compare request (get-in state [:presented slot] word/zero))))))
      (throw (ex-info "Invalid or exhausted presentation correlation" {:request request :surface surface})))
    (assoc-in state [:pending key] entry)))


(defn- fence
  [state status]
  (assoc state :status status :pending {}))


(defn interpret
  "Fold one fact into terminal state, returning an optional portable signal."
  [state {device :dao.nao.wgpu/device
          epoch :dao.nao.wgpu/epoch
          request :dao.nao.wgpu/request
          event :dao.nao.wgpu/event
          attempt :dao.nao.wgpu/attempt
          slot :dao.nao.wgpu/surface
          generation :dao.nao.wgpu/generation
          result :dao.nao.wgpu/result
          milestone :dao.nao.wgpu/milestone}]
  (let [key [epoch request]
        pending (get-in state [:pending key])]
    (cond
      (not= (:device state) device) [state nil]
      (and (= event :dao.nao.wgpu/ready) (#{:opening :lost} (:status state))
           (word/u32? epoch) (> epoch (get state :epoch -1)))
      [(assoc state :status :ready :epoch epoch :pending {} :presented {} :outdated {}) nil]
      (and (= event :dao.nao.wgpu/closed)
           (or (= :opening (:status state)) (= (:epoch state) epoch)))
      [(fence state :closed) nil]
      (not= epoch (:epoch state)) [state nil]
      (= event :dao.nao.wgpu/lost) [(fence state :lost) nil]
      (and pending (#{:dao.nao.wgpu/refused :dao.nao.wgpu/execution-failed} event))
      [(update state :pending dissoc key) nil]
      (and pending (= event :dao.nao.wgpu/presented)
           (= [attempt slot generation] ((juxt :attempt :slot :generation) pending)))
      (let [settled (update state :pending dissoc key)]
        (cond
          (= :outdated result)
          [(-> settled
               (update-in [:outdated slot] (fnil max 0) generation)
               (update :pending
                       (fn [requests]
                         (into {} (remove (fn [[_ p]]
                                            (and (= slot (:slot p)) (<= (:generation p) generation))))
                               requests))))
           {:message/kind :dao.terminal/surface-outdated
            :surface slot :generation generation :attempt-id attempt}]
          (and (= :ok result) (= (:milestone state) milestone)
               (pos? (word/compare request (get-in state [:presented slot] word/zero))))
          [(assoc-in settled [:presented slot] request)
           (assoc (select-keys pending [:coordinate-space-id :world-addr])
                  :message/kind :dao.terminal/presented-geometry
                  :attempt-id attempt :surface slot :generation generation
                  :nodes (:geometry-report pending))]
          :else [settled nil]))
      :else [state nil])))


(defn step
  "Read at most one fact. Preserve the cursor on blocked and fence on gaps."
  [{:keys [facts cursor] :as state}]
  (if cursor
    (let [out (stream/next facts cursor)
          outcome (:dao.stream/outcome out)]
      (case outcome
        :dao.stream/ok (interpret (assoc state :cursor (:dao.stream/cursor out)) (:dao.stream/value out))
        :dao.stream/blocked [state nil]
        [(fence (assoc state :outcome outcome :cursor nil) :closed) nil]))
    [state nil]))


(defn dispatch-step
  "Forward one command from an append-only history. A full writer leaves this
   consumer's cursor at the exact command. On transport error the consumer
   retains that cursor for reconciliation."
  [commands cursor writer]
  (let [incoming (stream/next commands cursor)]
    (if (= :dao.stream/ok (:dao.stream/outcome incoming))
      (let [outcome (stream/append! writer (:dao.stream/value incoming))]
        (assoc outcome :dao.stream/cursor (if (= :dao.stream/ok (:dao.stream/outcome outcome))
                                            (:dao.stream/cursor incoming) cursor)))
      incoming)))
