(ns dao.star.lease.grantor
  "The grantor halves of the dao.star Mode 1 leases (docs/design/dao.star.md,
   Liveness): the exchange lease composed inside the peer holding the HTTP
   boundary, and the lineage lease composed over the complete-history
   session-facts medium.  Each authors grants and drives the judge it was
   assembled with.

   This half depends on the shared parent `dao.star.lease` (the attribution,
   the medium declarations and the stream reading helper the compositions
   share); the parent requires neither half of the split.

   Nothing here reads a clock.  Time is the `:dao.lease/reading` data drained
   from a tick stream the composition feeds, so every lapse is driven by
   appending a tick."
  (:require [clojure.string :as str]
            [dao.lease :as lease]
            [dao.star.facts :as facts]
            [dao.star.lease :as star-lease]))


;; -----------------------------------------------------------------------------
;; Grantor side: exchange lease
;; -----------------------------------------------------------------------------

(defn make-exchange-lease
  "The grantor half of the exchange lease, composed inside the peer holding the
   HTTP boundary.  Config:
     :ingress :egress :lease-medium  the three media (handles)
     :tick                           the judge's tick stream (handle)
     :open-exchanges :close-exchange the boundary's inventory and reclaim
     :units :duration :cadence :tolerance
     :subscription-max               required duration: the `:dao.lease/max` every
                                     subscription exchange's grant carries, the
                                     dead-peer bound on a host that reports
                                     neither close nor failed write
     :capacity                       declared capacity of the egress medium
   The judge reads the egress medium for the responders' renewals and writes
   grants and `:lapsed` to the lease medium.  Policy ends the lease of an
   exchange the inventory no longer holds (peer close, gap reconciliation), and
   reclaim is the boundary's idempotent `close-exchange`, reporting success when
   the exchange is not open afterwards."
  [{:keys [ingress egress lease-medium tick open-exchanges close-exchange
           units duration cadence tolerance capacity subscription-max]}]
  (when-not (lease/duration? subscription-max)
    (throw (ex-info "a subscription exchange needs a :dao.lease/max (:subscription-max, a duration)"
                    {:refused :subscription-cap :subscription-max subscription-max})))
  (let [reclaim (fn [subject]
                  (let [id (:http/exchange subject)]
                    (close-exchange id)
                    (not (contains? (open-exchanges) id))))
        policy (fn [entry _now]
                 (not (contains? (open-exchanges)
                                 (:http/exchange (:subject entry)))))
        made (lease/make-judge
               {:units units :cadence cadence :tolerance tolerance
                :resolver star-lease/resolver :resolver-bindings star-lease/resolver-bindings
                :reclaim reclaim :policy policy
                :writer lease-medium :self star-lease/exchange-grantor
                :ticks [{:handle tick :cursor (star-lease/oldest-cursor tick)}]
                :media [{:handle egress :cursor (star-lease/oldest-cursor egress)
                         :source star-lease/exchange-source
                         :medium (star-lease/medium-declaration capacity :per-author-media)}]})]
    (atom {:judge (:judge made) :step (:step made)
           :ingress ingress :ingress-cursor (star-lease/oldest-cursor ingress)
           :open-exchanges open-exchanges
           :duration duration :subscription-max subscription-max :leased #{}})))


(defn- grant-exchange
  "Grant exchange `id` unsolicited.  A subscription (`/s/…`), and any exchange
   whose kind is unknown (gap reconciliation), carries the tenure cap."
  [x id subscription?]
  (swap! x (fn [s]
             (-> s
                 (update :judge lease/author-grant
                         (lease/grant (lease/mint-lease-id) {:http/exchange id}
                                      :egress (:duration s)
                                      (when subscription?
                                        {:dao.lease/max (:subscription-max s)})))
                 (update :leased conj id))))
  x)


(defn exchange-lease-step!
  "One pass: observe the ingress for each `:http/request` and grant its
   exchange unsolicited; on an ingress gap reconcile against the inventory (an
   open exchange without a lease is granted afresh; a leased exchange absent
   from the inventory is ended by the judge's policy with cause `:policy`);
   then one judge pass.  Answers the atom."
  [x]
  (let [s @x
        r (star-lease/drain (:ingress s) (:ingress-cursor s))
        open ((:open-exchanges s))]
    (swap! x assoc :ingress-cursor (:cursor r))
    (doseq [v (:values r)
            :when (= :http/request (:http/event v))
            :let [id (:http/exchange v)]
            :when (and (contains? open id) (not (contains? (:leased @x) id)))]
      (grant-exchange x id (str/starts-with? (str (:http/path v)) "/s/")))
    (when (:gap? r)
      (doseq [id open :when (not (contains? (:leased @x) id))]
        (grant-exchange x id true)))
    ;; Forget what is closed: its lease is the judge's to end.
    (swap! x update :leased #(into #{} (filter open) %))
    (swap! x (fn [s] (update s :judge (:step s))))
    x))


;; -----------------------------------------------------------------------------
;; Grantor side: lineage lease
;; -----------------------------------------------------------------------------

(defn make-lineage-lease
  "The grantor half of the lineage lease.  Config:
     :facts          the session-facts medium (handle)
     :lease-medium   where grants and `:lapsed` are written (handle)
     :tick           the judge's tick stream (handle)
     :retire!        (fn [lineage]) retiring the parked record
     :units :duration :max :cadence :tolerance
     :facts-declaration  the facts medium's declaration, `:retention :complete`
   Each root fact read grants unsolicited, subject and holder
   `{:dao.star/lineage S}`.  The judge reads the same medium for the drivers'
   renewals and releases, attributed by the `:dao.star/lineage` envelope key."
  [{:keys [lease-medium tick retire! units duration cadence tolerance]
    cap :max session-facts :facts declaration :facts-declaration}]
  (star-lease/check-facts-declaration! declaration)
  (let [made (lease/make-judge
               {:units units :cadence cadence :tolerance tolerance
                :resolver star-lease/resolver :resolver-bindings star-lease/resolver-bindings
                :reclaim (fn [subject]
                           (retire! (:dao.star/lineage subject))
                           true)
                :writer lease-medium :self star-lease/lineage-grantor
                :ticks [{:handle tick :cursor (star-lease/oldest-cursor tick)}]
                :media [{:handle session-facts :cursor (star-lease/oldest-cursor session-facts)
                         :source star-lease/lineage-source
                         :medium (assoc declaration :attribution :envelope-key)}]})]
    (atom {:judge (:judge made) :step (:step made)
           :facts session-facts :facts-cursor (star-lease/oldest-cursor session-facts)
           :duration duration :max cap})))


(defn lineage-lease-step!
  "One pass: grant each newly read root, then one judge pass."
  [x]
  (let [s @x
        r (star-lease/drain (:facts s) (:facts-cursor s))]
    (swap! x assoc :facts-cursor (:cursor r))
    (doseq [v (:values r)
            :when (and (map? v) (= :root (facts/fact-kind v)))
            :let [subject {:dao.star/lineage (:dao.star/lineage v)}]]
      (swap! x update :judge lease/author-grant
             (lease/grant (lease/mint-lease-id) subject subject (:duration s)
                          (when (:max s) {:dao.lease/max (:max s)}))))
    (swap! x (fn [s] (update s :judge (:step s))))
    x))
