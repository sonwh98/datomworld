(ns dao.star.local
  "One browser-local VM and its stream-backed controller."
  (:require [dao.await :as await]
            [dao.jing :as jing]
            [dao.star.lease :as lease]
            [dao.stream :as stream]))

(defn- remote-descriptor?
  [d]
  (and (stream/valid-descriptor? d)
       (= :dao.stream/remote (:dao.stream/type d))
       (some? (:dao.stream/identity d))
       (stream/valid-descriptor? (:dao.stream/channel d))))

(defn valid-notice?
  [notice]
  (let [{:dao.star/keys [address arbitration content]} notice
        {:dao.jing/keys [requests answers]} content]
    (and (map? notice)
         (= #{:dao.star/address :dao.star/arbitration :dao.star/content}
            (set (keys notice)))
         (jing/segment-address? address)
         (remote-descriptor? arbitration)
         (map? content)
         (= #{:dao.jing/type :dao.jing/requests :dao.jing/answers}
            (set (keys content)))
         (= :dao.jing/remote (:dao.jing/type content))
         (remote-descriptor? requests)
         (remote-descriptor? answers)
         (not= (:dao.stream/identity requests) (:dao.stream/identity answers)))))

(defn invalid-notice!
  [errors]
  (stream/append! errors {:dao.star/error :invalid-notice}))

(defn input-loss!
  [errors occurrence]
  (stream/append! errors {:dao.star/error :input-loss
                          :dao.star/occurrence occurrence}))

(defn- ok?
  [result]
  (= :dao.stream/ok (:dao.stream/outcome result)))

(defn- projection
  [{:keys [exchange project-fn]} {:keys [occurrence model]}]
  {:http/effect :http/chunk :http/exchange exchange
   :http/body (project-fn occurrence model)})

(defn- stage
  [state park]
  (assoc state :pending {:park park :effect (projection state park)}))

(defn controller
  "Assemble from an already parked await result, its initial view model and
   occurrence, VM input/output handles and output cursor, and the tab's
   tick/input/notice/projection/error handles and reader cursors. project-fn
   takes occurrence and model. mint-occurrence supplies fresh tokens."
  [{:keys [occurrence model step-budget] :as config}]
  (assert (and (integer? step-budget) (pos? step-budget)))
  (stage config {:occurrence occurrence :model model}))

(defn- observe-notices
  [{:keys [notice notice-cursor errors] :as state}]
  (let [{:keys [cursor values]} (lease/drain notice notice-cursor)]
    (reduce (fn [s {:dao.star/keys [arbitration address] :as value}]
              (if (valid-notice? value)
                (let [id [(:dao.stream/identity arbitration) address]]
                  (if (contains? (:notices s) id)
                    s
                    (assoc-in s [:notices id] value)))
                (do (invalid-notice! errors) s)))
            (assoc state :notice-cursor cursor)
            values)))

(defn- publish
  [{:keys [pending projection park input input-cursor] :as state}]
  (if (and pending (ok? (stream/append! projection (:effect pending))))
    (let [next-park (:park pending)
          state (-> state (assoc :park next-park) (dissoc :pending))]
      (if (and park (not= (:occurrence park) (:occurrence next-park)))
        ;; Gestures queued while this token was already consumed belong to
        ;; that transition. Gestures arriving after publication are stale.
        (let [tail (:dao.stream/cursor (stream/cursor input stream/anchor-newest))]
          (cond-> (dissoc state :consumed-window)
            (and tail (not= input-cursor tail))
            (assoc :consumed-window {:occurrence (:occurrence park) :tail tail})))
        state))
    state))

(defn- advance
  [{:keys [result step-budget vm-out vm-out-cursor park mint-occurrence]
    :as state}]
  (let [result (await/resume result {:step-budget step-budget})
        state (assoc state :result result)]
    (if (:yielded? result)
      state
      (let [{:keys [cursor values]} (lease/drain vm-out vm-out-cursor)
            halted? (not (:blocked? result))]
        (-> state
            (assoc :vm-out-cursor cursor :halted? halted?)
            (dissoc :running?)
            (stage {:occurrence (if halted? (:occurrence park) (mint-occurrence))
                    :model (if (seq values) (last values) (:model park))})
            publish)))))

(defn- recover
  [{:keys [input projection recovery] :as state}]
  (let [cursor (stream/cursor input stream/anchor-newest)]
    (if (and (ok? cursor) (ok? (stream/append! projection recovery)))
      (-> state
          (assoc :input-cursor (:dao.stream/cursor cursor))
          (dissoc :recovery :consumed-window))
      ;; Keep the committed park and any independently staged successor.
      state)))

(defn- read-input
  [{:keys [input input-cursor vm-in errors park consumed-window] :as state}]
  (let [r (stream/next input input-cursor)
        value (:dao.stream/value r)
        occurrence (:occurrence park)]
    (case (:dao.stream/outcome r)
      :dao.stream/gap
      (do (input-loss! errors occurrence)
          (recover (assoc state :recovery (projection state park))))

      :dao.stream/ok
      (let [cursor (:dao.stream/cursor r)
            next-state (cond-> (assoc state :input-cursor cursor)
                         (= cursor (:tail consumed-window)) (dissoc :consumed-window))
            token (:dao.star/occurrence value)]
        (cond
          (= occurrence token)
          (if (ok? (stream/append! vm-in (:dao.star/input value)))
            (advance (assoc next-state :running? true))
            state)

          (and consumed-window (= token (:occurrence consumed-window)))
          next-state

          :else (publish (stage next-state park))))

      state)))

(defn step!
  "Drain ticks first, then notices, then perform at most one budgeted VM
   run. input-lost? is the host's overflow observation since the last pass."
  [{:keys [tick tick-cursor park] :as state} input-lost?]
  (let [{:keys [cursor values]} (lease/drain tick tick-cursor)
        state (cond-> (assoc state :tick-cursor cursor)
                (seq values) (assoc :now (last values)))
        state (cond-> (observe-notices state)
                input-lost? (assoc :input-lost? true))]
    (cond
      (:recovery state) (recover (dissoc state :input-lost?))
      (and (:input-lost? state) park)
      (recover (assoc (dissoc state :input-lost?)
                      :recovery (projection state park)))
      (:pending state) (publish state)
      (:running? state) (advance state)
      (:halted? state) state
      :else (read-input state))))
