(ns dao.star.lease.holder
  "The holder agent of dao.star Mode 1 (docs/design/dao.star.md, Liveness):
   the `dao.lease` holder half wrapped for a driver's control flow -- one atom
   per lease, threaded through the driver's sessions and subscriptions, its
   tenure answered fail closed, its renewals and releases appended to the
   writer it was wired.

   This half depends on the shared parent `dao.star.lease` (the stream
   reading helper and the attribution the compositions share); the parent
   requires neither half of the split.

   Nothing here reads a clock.  Time is the `:dao.lease/reading` data drained
   from a tick stream the composition feeds, so every lapse is driven by
   appending a tick."
  (:require [dao.lease :as lease]
            [dao.star.lease :as star-lease]
            [dao.stream :as stream]))


(defn- ok?
  [r]
  (= :dao.stream/ok (:dao.stream/outcome r)))


(defn make-agent
  "A holder over `lease/make-holder` plus the cursors its control flow drains.
   `config` is `make-holder`'s, less the cursors (minted here at the oldest
   anchor, so a grant already on the medium is observed).  `:envelope` is merged
   into every fact the agent appends (the lineage lease stamps
   `:dao.star/lineage` here, which is what the judge's resolver attributes by).
   Answers an atom holding the agent state."
  [{:keys [tick fact writer envelope] :as config}]
  (let [wired (lease/make-holder
                (assoc config
                       :tick {:handle tick :cursor (star-lease/oldest-cursor tick)}
                       :fact {:handle (:handle fact)
                              :cursor (star-lease/oldest-cursor (:handle fact))
                              :source (:source fact)
                              :medium (:medium fact)}
                       :writer writer))]
    (atom {:holder (:holder wired)
           :tick (:tick wired)
           :fact (:fact wired)
           :writer (:writer wired)
           :envelope (or envelope {})
           :reading nil
           :lapsed? false
           :gapped? false
           :release nil})))


(defn- lease-id
  [a]
  (get-in a [:holder :grant :dao.lease/lease]))


(defn- usable-reading?
  "True for a reading the holder can observe with: a well-shaped duration in
   the holder's unit table and within its per-unit bound (what `observe-grant`
   itself requires)."
  [holder reading]
  (and (lease/duration? reading)
       (let [k (first (keys reading))
             m (get (:units holder) k)]
         (and (some? m)
              (<= (get reading k) (quot lease/magnitude-limit m))))))


(defn step!
  "One control-flow pass of the holder: drain its own tick cursor for the
   newest reading, then observe its grant (before anything else) and any
   `:lapsed` record for its lease.  The fact cursor advances only once a usable
   reading exists: facts published before it stay unread on the medium, in
   order, until a reading can observe them, so a grant is never skipped and a
   lapse that follows it is never read ahead of it.  A `gap` on either cursor
   marks the agent `:gapped?`: it renews nothing from then on.  Answers the new
   state."
  [agent]
  (swap!
    agent
    (fn [a]
      (let [t (star-lease/drain (get-in a [:tick :handle]) (get-in a [:tick :cursor]))
            reading (or (some-> (filter #(= :dao.lease/tick (:dao.lease/event %))
                                        (:values t))
                                last
                                :dao.lease/reading)
                        (:reading a))
            a (-> a
                  (assoc :reading reading)
                  (assoc-in [:tick :cursor] (:cursor t))
                  (update :gapped? #(or % (:gap? t))))]
        (if-not (usable-reading? (:holder a) reading)
          a
          (let [f (star-lease/drain (get-in a [:fact :handle]) (get-in a [:fact :cursor]))
                a (-> a
                      (assoc-in [:fact :cursor] (:cursor f))
                      (update :gapped? #(or % (:gap? f))))]
            (reduce
              (fn [a v]
                (cond
                  (nil? (get-in a [:holder :grant]))
                  (update a :holder lease/observe-grant (get-in a [:fact :source]) v reading)

                  (and (= :dao.lease/lapsed (:dao.lease/status v))
                       (some? (lease-id a))
                       (= (lease-id a) (:dao.lease/lease v)))
                  (assoc a :lapsed? true)

                  :else a))
              a
              (:values f))))))))


(defn gapped?
  "True once any cursor the agent reads answered `gap`."
  [agent]
  (boolean (:gapped? @agent)))


(defn release-pending?
  "True while a release fact is staged and not yet appended with `ok`."
  [agent]
  (some? (:release @agent)))


(defn holding?
  "May the control flow act: a grant observed, not stopped, not at its bound,
   not lapsed, and no gap seen."
  [agent]
  (let [a @agent]
    (boolean (and (not (:lapsed? a))
                  (not (:gapped? a))
                  (some? (:reading a))
                  (lease/holding? (:holder a) (:reading a))))))


(defn granted?
  [agent]
  (some? (get-in @agent [:holder :grant])))


(defn past-bound?
  "True once the agent has left the lease for good: it lapsed, was released,
   or reached its bound.  A gap is not that: the agent renews nothing after one
   but the lease is not known to be over."
  [agent]
  (let [a @agent]
    (boolean (or (:lapsed? a)
                 (get-in a [:holder :released?])
                 (get-in a [:holder :bound-reached?])
                 (and (some? (:reading a)) (some? (get-in a [:holder :grant]))
                      (lease/at-bound? (:holder a) (:reading a)))))))


(defn- append-renewal!
  [agent]
  (let [a @agent
        fact (merge (lease/renewal (lease-id a)) (:envelope a))
        outcome (stream/append! (get-in a [:writer :handle]) fact)]
    (swap! agent update :holder lease/observe-renewal (:reading a) outcome)
    outcome))


(defn renew-if-due!
  "Renew when the holder's interval has been reached.  Answers true when a
   renewal was appended."
  [agent]
  (let [a @agent]
    (boolean
      (when (and (holding? agent) (lease/due-to-renew? (:holder a) (:reading a)))
        (append-renewal! agent)
        true))))


(defn renew!
  "Renew now, on a consumed input.  A holder that is not holding renews
   nothing."
  [agent]
  (boolean (when (holding? agent) (append-renewal! agent) true)))


(defn release!
  "Release on halt.  The release fact is kept until its append answers ok, so a
   failed append retries the same fact."
  [agent]
  (let [a @agent]
    (when (and (granted? agent) (not (get-in a [:holder :released?])))
      (let [{:keys [holder release]} (lease/stop (:holder a))]
        (swap! agent assoc :holder holder :release (merge release (:envelope a)))))
    (when-let [fact (:release @agent)]
      (when (ok? (stream/append! (get-in @agent [:writer :handle]) fact))
        (swap! agent assoc :release nil :released-sent? true)))
    agent))


;; -----------------------------------------------------------------------------
;; Mode 2 custody coupling
;; -----------------------------------------------------------------------------

(defn step-remote-lineage!
  "While a lineage is parked remotely under custody occurrence `k`, renew
   its lineage lease when `custody-active?` reports a fresh grant or renewal
   on the authoritative arbitration ledger, even without local UI events.
   Returns `{:holding? bool :lapsed? bool}`."
  [lineage-agent custody-active? k]
  (step! lineage-agent)
  (when (and (holding? lineage-agent) (custody-active? k))
    (renew-if-due! lineage-agent))
  {:holding? (holding? lineage-agent)
   :lapsed? (boolean (:lapsed? @lineage-agent))})
