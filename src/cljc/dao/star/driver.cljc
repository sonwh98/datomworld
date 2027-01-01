(ns dao.star.driver
  "The dao.star Mode 1 driver (docs/design/dao.star.md, Flow and Liveness).

   Per session the driver parks a real `yin.vm` continuation through
   `dao.await`: one VM per session, whose program is pure sequential logic
   reading its input medium (`in`) and emitting model values on its view medium
   (`out`).  The driver does all the I/O.  It reads the session's routed
   inputs with its own cursor, steps the parked continuation, drains the view
   medium for the new model, mints the successor occurrence, appends the
   consumption fact, and only after that append answers `ok` projects the
   model to the configured peers.  The program never appends an effect.

   Peers lower a shared dao.star.ui snapshot. Legacy HTTP compositions
   supply `(project-fn occurrence-id model)` and `(begin-fn lineage)`.
   Subscribe and stale requests re-project the stored latest
   `{:occurrence O :model m}` without resuming the VM.

   The driver observes its grants before it consumes or projects, renews the
   lineage lease on each consumed input and on its tick while a subscription is
   open, stops at its bound (an input arriving then is handled as begin), and
   releases on halt."
  (:require [dao.await :as await]
            [dao.lease :as dl]
            [dao.star.facts :as facts]
            [dao.star.lease :as lease]
            [dao.star.lease.holder :as holder]
            [dao.star.signals :as signals]
            [dao.star.ui :as ui]
            [dao.stream :as stream]
            [dao.stream.ringbuffer :as ring]
            [yin.vm :as vm]
            [yin.vm.debruijn-register-effects :as register-effects]
            [yin.vm.debruijn.stack :as stack]
            [yin.vm.engine :as engine]
            [yin.vm.module :as module]
            [yin.vm.semantic.frame :as semantic-frame]
            [yin.vm.ucf.holder.kernel :as holder-kernel]
            [yin.vm.values :as values]))


(defn- ok?
  [r]
  (= :dao.stream/ok (:dao.stream/outcome r)))


(defn- new-ring
  [capacity]
  (let [r (ring/create! {:dao.stream/type ring/transport-type
                         ring/capacity-key capacity})]
    (when-not (ok? r) (throw (ex-info "cannot create a session medium" {:outcome r})))
    (:dao.stream/handle r)))


(defn- driver-state
  [medium]
  (loop [cursor (lease/oldest-cursor medium)]
    (let [r (stream/next medium cursor)]
      (case (:dao.stream/outcome r)
        :dao.stream/ok (:dao.stream/value r)
        :dao.stream/gap (recur (:dao.stream/cursor r))
        (throw (ex-info "cannot read driver state" {:outcome r}))))))


(defn- update-driver!
  [driver f & args]
  (let [r (stream/append! driver (apply f (driver-state driver) args))]
    (when-not (ok? r)
      (throw (ex-info "cannot retain driver state" {:outcome r})))))


(defn- state-medium
  "Retain one driver state on an explicit, local stream. The existing
   single owner serializes writes, including reclaim and driver steps."
  [initial]
  (let [medium (new-ring 1)]
    (stream/append! medium initial)
    (reify
      stream/IDaoStreamReader
      (cursor [_ anchor] (stream/cursor medium anchor))

      (next [_ cursor] (stream/next medium cursor))


      stream/IDaoStreamWriter

      (append! [_ value] (stream/append! medium value))

      #?@(:cljd [IDeref (-deref [_] (driver-state medium))]
          :jolt [clojure.lang.IDeref (deref [_] (driver-state medium))]
          :cljs [IDeref (-deref [_] (driver-state medium))]
          :clj [clojure.lang.IDeref (deref [_] (driver-state medium))]))))


(defn- reconcile-facts-history
  "Fold readable `:facts` from `:dao.stream/oldest` to `:dao.stream/blocked`
   or `:dao.stream/end`. Fails closed (`[false #{}]`) on cursor failure,
   `:gap`, `:transport-error`, `:refused`, `:invalid-cursor`, or any other
   non-terminal read outcome."
  [facts-handle]
  (let [c-res (stream/cursor facts-handle stream/anchor-oldest)]
    (if-not (ok? c-res)
      [false #{}]
      (loop [cursor (:dao.stream/cursor c-res)
             idx facts/empty-index]
        (let [r (stream/next facts-handle cursor)]
          (case (:dao.stream/outcome r)
            :dao.stream/ok
            (recur (:dao.stream/cursor r) (facts/index-step idx (:dao.stream/value r)))

            (:dao.stream/blocked :dao.stream/end)
            [true (set (keys (:occurrence idx)))]

            [false #{}]))))))


(defn make-driver
  "Assemble the driver.  Config:
     :facts :egress :begin     media handles (the session-facts writer, the
                               egress writer, the begin handler's medium)
     :tick                     the drivers' tick stream (handle)
     :lineage-lease            the lineage-lease medium (handle, read for grants)
     :exchange-lease           the exchange-lease medium (handle, read for grants)
     :program                  a `dao.await` process reading `in`, writing `out`
     :begin-fn                 optional legacy begin page, (fn [lineage] ...)
     :project-fn               optional legacy (fn [occurrence model] sse)
     :peers                    sequence of {:peer/id id :egress stream
                                            :project-fn (fn [snapshot] payload)}
                               Stream peers receive one value per successor.
                               With :transport :http, payload is SSE and is
                               written to leased subscription/response exchanges.
                               HTTP peers may supply their own :exchange-lease.
     :snapshot-fn              optional (fn [lineage occurrence model] snapshot).
                               Defaults to a model already shaped as a snapshot.
                               Driver stamps lineage and occurrence, then admits
                               it through dao.star.ui/snapshot.
     :units :lineage-renewal-interval :exchange-renewal-interval
     :heartbeat-interval       optional duration for SSE comment keep-alives
                               (`:\n\n`) on idle subscriptions
     :step-budget              optional positive CESK transition budget per resume
     :session-capacity         declared capacity of each session medium
     :facts-declaration        the session-facts medium's declaration; refused
                               (`:refused :session-facts`) unless
                               `:retention :complete`
     :lease-capacity           declared capacity of the lease media"
  [{:keys [program project-fn begin-fn subscribe-expired-fn peers snapshot-fn step-budget heartbeat-interval
           pending-input-max-age max-diagnostics max-pending-inputs max-pending-egress
           max-pending-exchanges on-diagnostic verify-custody-proof units]
    :as config}]
  (when-not (and (map? program)
                 (or (nil? project-fn) (fn? project-fn))
                 (or (nil? begin-fn) (fn? begin-fn))
                 (or (nil? subscribe-expired-fn) (fn? subscribe-expired-fn))
                 (or (nil? snapshot-fn) (fn? snapshot-fn))
                 (or (nil? on-diagnostic) (fn? on-diagnostic))
                 (or (nil? verify-custody-proof) (fn? verify-custody-proof))
                 (or (nil? peers) (sequential? peers))
                 (every? #(and (map? %) (some? (:peer/id %)) (some? (:egress %))
                               (fn? (:project-fn %))
                               (contains? #{nil :stream :http} (:transport %)))
                         peers)
                 (= (count peers) (count (set (map :peer/id peers)))))
    (throw (ex-info "invalid driver program or projection configuration" {:refused :config})))
  (when (and (some? step-budget) (not (and (integer? step-budget) (pos? step-budget))))
    (throw (ex-info "step-budget must be a positive integer" {:step-budget step-budget})))
  (when (and (some? max-diagnostics) (not (and (integer? max-diagnostics) (pos? max-diagnostics))))
    (throw (ex-info "max-diagnostics must be a positive integer" {:max-diagnostics max-diagnostics})))
  (when (and (some? max-pending-inputs) (not (and (integer? max-pending-inputs) (pos? max-pending-inputs))))
    (throw (ex-info "max-pending-inputs must be a positive integer" {:max-pending-inputs max-pending-inputs})))
  (when (and (some? max-pending-egress) (not (and (integer? max-pending-egress) (>= max-pending-egress 3))))
    (throw (ex-info "max-pending-egress must be an integer >= 3 to preserve one-shot HTTP framing"
                    {:refused :max-pending-egress :max-pending-egress max-pending-egress})))
  (when (and (some? max-pending-exchanges) (not (and (integer? max-pending-exchanges) (pos? max-pending-exchanges))))
    (throw (ex-info "max-pending-exchanges must be a positive integer"
                    {:refused :max-pending-exchanges :max-pending-exchanges max-pending-exchanges})))
  (when (some? heartbeat-interval)
    (when-not (and (dl/duration? heartbeat-interval)
                   (contains? units (first (keys heartbeat-interval))))
      (throw (ex-info "heartbeat-interval must be a duration in :units"
                      {:refused :heartbeat-interval :heartbeat-interval heartbeat-interval :units units}))))
  (when (some? pending-input-max-age)
    (when-not (and (dl/duration? pending-input-max-age)
                   (contains? units (first (keys pending-input-max-age))))
      (throw (ex-info "pending-input-max-age must be a duration in :units"
                      {:refused :pending-input-max-age
                       :pending-input-max-age pending-input-max-age :units units}))))
  (lease/check-facts-declaration! (:facts-declaration config))
  (let [facts-handle (:facts config)
        [history-reconciled? restored-occurrences]
        (if (satisfies? stream/IDaoStreamReader facts-handle)
          (reconcile-facts-history facts-handle)
          [(boolean (and (coll? (:seen-occurrences config))
                         (coll? (:used-custody-grants config))))
           #{}])
        initial-occurrences (into restored-occurrences (:seen-occurrences config))
        initial-grants (into #{} (:used-custody-grants config))]
    (state-medium {:config config
                   :peers (into {} (map (juxt :peer/id identity)) peers)
                   :begin-cursor (lease/oldest-cursor (:begin config))
                   :history-reconciled? history-reconciled?
                   :seen-occurrences initial-occurrences
                   :used-custody-grants initial-grants
                   :sessions {}})))


(defn session-medium
  "The routed-input medium of lineage `s`, or nil: the router's forward target."
  [driver s]
  (get-in (driver-state driver) [:sessions s :medium]))


(defn sessions
  [driver]
  (set (keys (:sessions (driver-state driver)))))


(defn latest
  "The session's stored latest `{:occurrence O :model m}`, or nil."
  [driver s]
  (get-in (driver-state driver) [:sessions s :latest]))


(defn subscriptions
  "The exchange ids the session currently holds open as subscriptions."
  [driver s]
  (into #{} (map :exchange) (vals (get-in (driver-state driver) [:sessions s :sub-routes]))))


(defn lineage-agent
  [driver s]
  (get-in (driver-state driver) [:sessions s :agent]))


(defn diagnostics
  "Observable diagnostics recorded for lineage `s` (e.g. snapshot admission
   rejections, refused Mode 2 custody transitions, or disposed pending inputs)."
  [driver s]
  (get-in (driver-state driver) [:sessions s :diagnostics] []))


(defn retire!
  "Retire the parked record of lineage `s`: the VM result and its media handles.
   The reclaim procedure of the lineage lease; facts are never touched."
  [driver s]
  (update-driver! driver update :sessions dissoc s)
  driver)


;; -----------------------------------------------------------------------------
;; Effects out
;; -----------------------------------------------------------------------------

(def ^:private default-max-diagnostics 64)
(def ^:private default-max-pending-inputs 16)
(def ^:private default-max-pending-egress 16)
(def ^:private default-max-pending-exchanges 16)


(defn- emit-checked!
  [config effects]
  (loop [remaining (vec effects)]
    (if (seq remaining)
      (let [e (first remaining)
            r (stream/append! (:egress config) e)]
        (if (ok? r)
          (recur (subvec remaining 1))
          {:ok? false :outcome r :effect e :remaining remaining}))
      {:ok? true :remaining []})))


(defn- emit-tagged-checked!
  [egress tagged-effects]
  (loop [remaining (vec tagged-effects)
         wrote? false]
    (if (seq remaining)
      (let [item (first remaining)
            r (stream/append! egress (:effect item))]
        (if (ok? r)
          (recur (vec (subvec remaining 1)) true)
          {:ok? false :wrote-any? wrote? :outcome r :effect (:effect item) :remaining remaining}))
      {:ok? true :wrote-any? wrote? :remaining []})))


(defn- head
  ([x type] (head x type 200))
  ([x type status]
   {:http/exchange x :http/effect :http/head :http/status status
    :http/headers {"content-type" type "cache-control" "no-cache"}}))


(defn- chunk-fx
  [x body]
  {:http/exchange x :http/effect :http/chunk :http/body body})


(defn- end
  [x]
  {:http/exchange x :http/effect :http/end})


(defn- update-session!
  [driver s f & args]
  (update-driver! driver (fn [d]
                           (if (contains? (:sessions d) s)
                             (apply update-in d [:sessions s] f args)
                             d))))


(defn- record-diagnostic!
  [driver s entry]
  (let [config (:config (driver-state driver))
        max-d (or (:max-diagnostics config) default-max-diagnostics)
        diag (assoc entry :lineage s)]
    (update-session! driver s
                     (fn [sess]
                       (let [next-diags (conj (or (:diagnostics sess) []) diag)
                             bounded (if (> (count next-diags) max-d)
                                       (into [] (subvec next-diags (- (count next-diags) max-d)))
                                       next-diags)]
                         (assoc sess :diagnostics bounded))))
    (when-let [cb (:on-diagnostic config)]
      (try
        (cb diag)
        (catch #?(:cljd Object :clj Throwable :cljs :default) _
          nil)))
    diag))


(defn- subscription-key
  [{:keys [exchange peer/id]}]
  (if id [id exchange] exchange))


(defn- merge-pending-effects
  "Append tagged effects to an exchange queue while coalescing subscription
   snapshots/heartbeats, preserving `:http/end` even at minimum capacity (3),
   and bounding total queued entries."
  [existing incoming max-q]
  (reduce
    (fn [q item]
      (case (:coalesce item)
        :snapshot
        (let [without-stale (into [] (remove #(contains? #{:snapshot :heartbeat} (:coalesce %))) q)]
          (if (< (count without-stale) max-q)
            (conj without-stale item)
            without-stale))

        :heartbeat
        (if (or (some #(contains? #{:snapshot :heartbeat} (:coalesce %)) q)
                (>= (count q) max-q))
          q
          (conj q item))

        (cond
          (< (count q) max-q)
          (conj q item)

          (= :http/end (get-in item [:effect :http/effect]))
          (let [without-stale (into [] (remove #(contains? #{:snapshot :heartbeat} (:coalesce %))) q)]
            (if (< (count without-stale) max-q)
              (conj without-stale item)
              q))

          :else q)))
    (vec existing)
    incoming))


(defn- can-queue-exchange?
  [driver s exchange-key]
  (let [{:keys [config sessions]} (driver-state driver)
        sess (get sessions s)
        max-ex (or (:max-pending-exchanges config) default-max-pending-exchanges)
        pending (:pending-egress sess)]
    (or (contains? pending exchange-key)
        (< (count pending) max-ex))))


(defn- enqueue-exchange-effects!
  [driver s exchange-key {:keys [egress reply-agent begin-agent sub-key partial-head-sent?]} tagged-effects outcome]
  (when (seq tagged-effects)
    (let [{:keys [config sessions]} (driver-state driver)
          sess (get sessions s)
          max-q (or (:max-pending-egress config) default-max-pending-egress)
          max-ex (or (:max-pending-exchanges config) default-max-pending-exchanges)
          pending (:pending-egress sess)
          already-queued? (contains? pending exchange-key)]
      (if (and (not already-queued?) (not partial-head-sent?) (>= (count pending) max-ex))
        (record-diagnostic! driver s {:kind :pending-egress-overflow
                                      :exchange exchange-key
                                      :max max-ex
                                      :outcome outcome})
        (do
          (update-session! driver s
                           (fn [curr]
                             (let [prev (get-in curr [:pending-egress exchange-key])
                                   merged (merge-pending-effects (:effects prev) tagged-effects max-q)]
                               (assoc-in curr [:pending-egress exchange-key]
                                         {:egress (or (:egress prev) egress)
                                          :reply-agent (or (:reply-agent prev) reply-agent)
                                          :begin-agent (or (:begin-agent prev) begin-agent)
                                          :sub-key (or (:sub-key prev) sub-key)
                                          :effects merged}))))
          (record-diagnostic! driver s {:kind :egress-backpressure
                                        :exchange exchange-key
                                        :remaining (count tagged-effects)
                                        :outcome outcome}))))))


(defn- emit-or-queue-exchange!
  "Emit tagged effects for `exchange-key` in strict per-exchange FIFO order.
   Never bypasses an already-queued head or chunk for that exchange, and never
   abandons a partially emitted HTTP frame on aggregate overflow."
  [driver s exchange-key target tagged-effects]
  (let [sess (get-in (driver-state driver) [:sessions s])
        existing (get-in sess [:pending-egress exchange-key])]
    (if (seq (:effects existing))
      (do (enqueue-exchange-effects! driver s exchange-key target tagged-effects
                                     {:dao.stream/outcome :dao.stream/full})
          {:ok? false :wrote-any? false :queued? true})
      (let [res (emit-tagged-checked! (:egress target) tagged-effects)]
        (when-not (:ok? res)
          (enqueue-exchange-effects! driver s exchange-key
                                     (assoc target :partial-head-sent? (true? (:wrote-any? res)))
                                     (:remaining res) (:outcome res)))
        res))))



(def ^:private snapshot-fn-failed-marker ::snapshot-fn-failed)


(defn- snapshot-fn-failed?
  [v]
  (= snapshot-fn-failed-marker v))


(defn- semantic-snapshot!
  "Admit a snapshot for configured peers via `dao.star.ui/snapshot`.
   Records an observable diagnostic on rejection or callback failure instead
   of silently dropping or terminating the lineage. Returns
   `snapshot-fn-failed-marker` on transient `:snapshot-fn` exceptions so live
   HTTP settlements and resyncs can recover, and `nil` on permanent schema
   rejection."
  [driver config lineage {:keys [occurrence model]}]
  (when (seq (:peers config))
    (let [project (:snapshot-fn config)
          [ok-fn? value err-msg]
          (if project
            (try
              [true (project lineage occurrence model) nil]
              (catch #?(:cljd Object :clj Throwable :cljs :default) e
                [false nil (ex-message e)]))
            [true model nil])]
      (cond
        (not ok-fn?)
        (do (when driver
              (record-diagnostic! driver lineage
                                  {:kind :snapshot-rejected
                                   :occurrence occurrence
                                   :status :refused
                                   :diagnostics [{:severity :error
                                                  :reason :snapshot-fn-failed
                                                  :message err-msg
                                                  :path []}]}))
            snapshot-fn-failed-marker)

        (map? value)
        (let [res (ui/snapshot (assoc value :dao.star/lineage lineage
                                      :dao.star/occurrence occurrence))]
          (if (= :ok (:status res))
            (do (when driver
                  (update-session! driver lineage dissoc :rejected-snapshot-occ))
                (:snapshot res))
            (do (when driver
                  (update-session! driver lineage assoc :rejected-snapshot-occ occurrence)
                  (record-diagnostic! driver lineage
                                      {:kind :snapshot-rejected
                                       :occurrence occurrence
                                       :status (:status res)
                                       :diagnostics (:diagnostics res)}))
                nil)))

        :else
        (do (when driver
              (update-session! driver lineage assoc :rejected-snapshot-occ occurrence)
              (record-diagnostic! driver lineage
                                  {:kind :snapshot-rejected
                                   :occurrence occurrence
                                   :status :refused
                                   :diagnostics [{:severity :error
                                                  :reason :invalid-snapshot
                                                  :path []}]}))
            nil)))))


(defn- project-checked
  "Evaluate peer or legacy `:project-fn`, returning `{:ok? true :payload p}`
   or `{:ok? false :reason r :message m}` without letting callback exceptions
   escape."
  [config peer {:keys [occurrence model]} snapshot]
  (if (and peer (snapshot-fn-failed? snapshot))
    {:ok? false :reason :snapshot-fn-failed :message "snapshot-fn failed"}
    (try
      {:ok? true
       :payload (if peer
                  (when snapshot ((:project-fn peer) snapshot))
                  (when-let [project (:project-fn config)] (project occurrence model)))}
      (catch #?(:cljd Object :clj Throwable :cljs :default) e
        {:ok? false :reason :project-fn-failed :message (ex-message e)}))))


(defn- stream-peer?
  [peer]
  (and peer (not= :http (:transport peer))))


(defn answer!
  "Reply on the selected HTTP exchange or re-project directly to a stream peer.
   Determines HTTP status (409 for `:stale-head`, 200 for `:ok`) before emitting
   `:http/head`, and returns an explicit outcome map with `:status` in
   `#{:ok :stale-head :rejected}`."
  [config {:keys [peer exchange reply-agent kind token stale? committed-reply?]} current snapshot]
  (let [stale-head? (and (not committed-reply?)
                         (or stale?
                             (= :stale kind)
                             (and (= :input kind)
                                  (some? token)
                                  (not= token (:occurrence current)))))
        ok-status (if stale-head? :stale-head :ok)
        http-status (if stale-head? 409 200)]
    (cond
      (and reply-agent (not (holder/holding? reply-agent)))
      {:status :rejected :reason :exchange-lease-not-held :exchange exchange}

      (stream-peer? peer)
      (cond
        (snapshot-fn-failed? snapshot)
        {:status :rejected :reason :snapshot-fn-failed :peer/id (:peer/id peer)}

        (not snapshot)
        {:status :rejected :reason :missing-snapshot}

        :else
        (let [pr (project-checked config peer current snapshot)]
          (cond
            (not (:ok? pr))
            {:status :rejected :reason :peer-projection-failed
             :peer/id (:peer/id peer) :message (:message pr)}

            (some? (:payload pr))
            (let [r (stream/append! (:egress peer) (:payload pr))]
              (if (ok? r)
                {:status ok-status :occurrence (:occurrence current) :transport :stream}
                {:status :rejected :reason :egress-append-failed :outcome r :peer/id (:peer/id peer)}))

            :else
            {:status :rejected :reason :missing-projection})))

      (nil? exchange)
      {:status :rejected :reason :missing-exchange}

      :else
      (let [pr (project-checked config peer current snapshot)]
        (cond
          (not (:ok? pr))
          {:status :rejected
           :reason (if (= :snapshot-fn-failed (:reason pr)) :snapshot-fn-failed :projection-failed)
           :peer/id (:peer/id peer) :exchange exchange :message (:message pr)}

          (some? (:payload pr))
          (let [res (emit-checked! (or peer config) [(head exchange "text/event-stream" http-status)
                                                     (chunk-fx exchange (:payload pr))
                                                     (end exchange)])]
            (if (:ok? res)
              {:status ok-status :http/status http-status
               :occurrence (:occurrence current) :transport :http :exchange exchange}
              {:status :rejected :reason :egress-append-failed :http/status http-status
               :outcome (:outcome res) :remaining (:remaining res) :exchange exchange}))

          :else
          {:status :rejected :reason :missing-projection :exchange exchange})))))


(defn- retain-deferred-reply!
  "Retain `request` in bounded `:deferred-replies`, returning `true` when
   already present or successfully stored, and `false` when full."
  [driver s config k request]
  (let [max-deferred (or (:max-pending-inputs config) default-max-pending-inputs)
        sess (get-in (driver-state driver) [:sessions s])
        deferred (or (:deferred-replies sess) [])
        already? (some #(= k (subscription-key %)) deferred)]
    (cond
      (nil? sess) false
      already? true
      (>= (count deferred) max-deferred) false
      :else
      (do (update-session! driver s
                           (fn [curr]
                             (let [d (or (:deferred-replies curr) [])]
                               (if (or (some #(= k (subscription-key %)) d)
                                       (>= (count d) max-deferred))
                                 curr
                                 (assoc curr :deferred-replies (conj d request))))))
          true))))


(defn- answer-checked!
  "Invoke `answer!` and retain per-exchange pending-egress, deferred-replies,
   or stream resync state on backpressure or projection/snapshot failure.
   Checks aggregate pending-exchange capacity before starting a new HTTP
   response so an already-emitted `:http/head` is never orphaned on overflow
   and live replies recover once capacity or callbacks recover."
  [driver s config request current snapshot]
  (let [peer (:peer request)
        k (subscription-key request)]
    (if (and (not (stream-peer? peer))
             (some? (:exchange request))
             (not (can-queue-exchange? driver s k)))
      (let [max-ex (or (:max-pending-exchanges config) default-max-pending-exchanges)
            retained? (retain-deferred-reply! driver s config k request)]
        (record-diagnostic! driver s {:kind :pending-egress-overflow
                                      :exchange k
                                      :max max-ex
                                      :outcome {:dao.stream/outcome :dao.stream/full}})
        {:status :rejected :reason :pending-egress-overflow :retained? retained? :exchange (:exchange request)})
      (let [res (answer! config request current snapshot)]
        (if (= :rejected (:status res))
          (case (:reason res)
            :egress-append-failed
            (do (if (stream-peer? peer)
                  (do (update-session! driver s update :peer-resync (fnil conj #{}) (:peer/id peer))
                      (record-diagnostic! driver s {:kind :peer-egress-full
                                                    :peer/id (:peer/id peer)
                                                    :outcome (:outcome res)}))
                  (let [remaining (:remaining res)
                        partial-head? (< (count remaining) 3)
                        target {:egress (:egress (or peer config))
                                :reply-agent (:reply-agent request)
                                :partial-head-sent? partial-head?}
                        tagged (mapv (fn [e] {:effect e}) remaining)]
                    (enqueue-exchange-effects! driver s k target tagged (:outcome res))))
                res)

            :peer-projection-failed
            (do (update-session! driver s update :peer-resync (fnil conj #{}) (:peer/id peer))
                (record-diagnostic! driver s {:kind :peer-projection-failed
                                              :peer/id (:peer/id peer)
                                              :message (:message res)})
                res)

            :snapshot-fn-failed
            (if (stream-peer? peer)
              (do (update-session! driver s update :peer-resync (fnil conj #{}) (:peer/id peer))
                  res)
              (assoc res :retained? (retain-deferred-reply! driver s config k request)))

            :projection-failed
            (let [retained? (retain-deferred-reply! driver s config k request)]
              (record-diagnostic! driver s {:kind :peer-projection-failed
                                            :peer/id (:peer/id peer)
                                            :exchange k
                                            :message (:message res)})
              (assoc res :retained? retained?))

            res)
          res)))))


(declare observe-ingress-terminals!)


(defn- deliver-stream-peers!
  "Project `snapshot` to all configured stream peers through one checked path,
   re-verifying ingress gap and lineage holding before each peer and retaining
   `:peer-resync` markers when a peer projection or snapshot callback throws
   or egress returns non-ok."
  [driver s config snapshot]
  (cond
    (snapshot-fn-failed? snapshot)
    (doseq [sink (:peers config) :when (stream-peer? sink)]
      (update-session! driver s update :peer-resync (fnil conj #{}) (:peer/id sink)))

    snapshot
    (doseq [sink (:peers config) :when (stream-peer? sink)]
      (when-not (= :gapped (observe-ingress-terminals! driver s))
        (let [fresh (get-in (driver-state driver) [:sessions s])]
          (when (and fresh (holder/holding? (:agent fresh)))
            (let [[ok-proj? payload err-msg]
                  (try
                    [true ((:project-fn sink) snapshot) nil]
                    (catch #?(:cljd Object :clj Throwable :cljs :default) e
                      [false nil (ex-message e)]))]
              (cond
                (not ok-proj?)
                (do (update-session! driver s update :peer-resync (fnil conj #{}) (:peer/id sink))
                    (record-diagnostic! driver s {:kind :peer-projection-failed
                                                  :peer/id (:peer/id sink)
                                                  :message err-msg}))

                (some? payload)
                (let [r (stream/append! (:egress sink) payload)]
                  (if (ok? r)
                    (update-session! driver s update :peer-resync (fnil disj #{}) (:peer/id sink))
                    (do (update-session! driver s update :peer-resync (fnil conj #{}) (:peer/id sink))
                        (record-diagnostic! driver s {:kind :peer-egress-full
                                                      :peer/id (:peer/id sink)
                                                      :outcome r}))))))))))))


(defn- exchange-authority-valid?
  "Re-verify exchange or subscription lease authority before retrying queued
   HTTP egress effects."
  [sess {:keys [reply-agent begin-agent sub-key]}]
  (cond
    (some? sub-key)
    (if-let [sub-agent (get-in sess [:subs sub-key])]
      (do (holder/step! sub-agent)
          (and (not (holder/gapped? sub-agent))
               (not (:lapsed? @sub-agent))
               (not (holder/past-bound? sub-agent))
               (holder/holding? sub-agent)))
      false)

    (some? reply-agent)
    (do (holder/step! reply-agent)
        (and (not (holder/gapped? reply-agent))
             (not (:lapsed? @reply-agent))
             (not (holder/past-bound? reply-agent))
             (holder/holding? reply-agent)))

    (some? begin-agent)
    (do (holder/step! begin-agent)
        (cond
          (or (holder/gapped? begin-agent)
              (:lapsed? @begin-agent)
              (holder/past-bound? begin-agent))
          false

          (holder/granted? begin-agent)
          (holder/holding? begin-agent)

          :else true))

    :else true))


(declare forget!)


(defn- subscription-route
  [sess k]
  (get-in sess [:sub-routes k] {:exchange k}))


(defn- drop-subscription
  [sess k]
  (-> sess
      (update :subs dissoc k)
      (update :sub-routes dissoc k)
      (update :sub-staged disj k)
      (update :sub-last-write dissoc k)
      (update :sub-resync (fnil disj #{}) k)
      (update :pending-egress dissoc k)))


(defn- observe-ingress-terminals!
  "Peek pending ingress from `(:cursor sess)` for ring-buffer gaps and
   `:terminal` messages before retrying queued egress, replaying held inputs,
   or settling staged replies. A detected gap immediately fences the session
   via `forget!` and returns `:gapped`; otherwise drops terminated
   subscriptions and strips matching terminated exchanges from
   `:pending-inputs`, `:staged-superseded`, and `:deferred-replies`, returning
   the set of terminated keys."
  [driver s]
  (if-let [sess (get-in (driver-state driver) [:sessions s])]
    (let [r (lease/drain (:medium sess) (:cursor sess))]
      (if (:gap? r)
        (do (forget! driver s)
            :gapped)
        (let [term-keys (into #{}
                              (keep (fn [m]
                                      (when (and (map? m) (= :terminal (:kind m)))
                                        (subscription-key m))))
                              (:values r))]
          (when (seq term-keys)
            (update-session! driver s
                             (fn [curr]
                               (-> (reduce drop-subscription curr term-keys)
                                   (update :pending-inputs
                                           #(into [] (remove (fn [pending]
                                                               (contains? term-keys (subscription-key pending)))) %))
                                   (update :staged-superseded
                                           #(into [] (remove (fn [item]
                                                               (contains? term-keys (subscription-key item)))) %))
                                   (update :deferred-replies
                                           #(into [] (remove (fn [item]
                                                               (contains? term-keys (subscription-key item)))) %))))))
          term-keys)))
    #{}))


(defn- settle-exchange!
  "Single authoritative settlement gate for direct, deferred, and hand-back
   one-shot replies. Observes ingress gaps and `:terminal` events immediately
   before emitting, re-verifies exchange lease authority, and routes through
   bounded halted-reply or `answer-checked!` framing."
  [driver s config request current snapshot]
  (let [term-res (observe-ingress-terminals! driver s)]
    (if (= :gapped term-res)
      {:status :rejected :reason :gapped}
      (let [term-keys (if (set? term-res) term-res #{})
            k (subscription-key request)
            peer (:peer request)
            reply-agent (:reply-agent request)
            fresh (get-in (driver-state driver) [:sessions s])]
        (cond
          (nil? fresh)
          {:status :rejected :reason :missing-session}

          (and (some? (:exchange request)) (contains? term-keys k))
          {:status :rejected :reason :terminated :exchange (:exchange request)}

          (and reply-agent (not (exchange-authority-valid? fresh {:reply-agent reply-agent})))
          {:status :rejected :reason :exchange-lease-not-held :exchange (:exchange request)}

          (or (:halted-reply? request) (:halted-subscribe? request) (:halted-open-subscribe? request))
          (let [exchange (:exchange request)
                status (if (:halted-subscribe? request) 200 (or (:http/status request) 200))
                max-ex (or (:max-pending-exchanges config) default-max-pending-exchanges)
                expired-fn (:subscribe-expired-fn config)
                [ok-exp? expired-body exp-err]
                (if (and (or (:halted-subscribe? request) (:halted-open-subscribe? request))
                         (fn? expired-fn))
                  (try
                    [true (expired-fn) nil]
                    (catch #?(:cljd Object :clj Throwable :cljs :default) e
                      [false nil (ex-message e)]))
                  [true nil nil])]
            (cond
              (not ok-exp?)
              (let [retained? (retain-deferred-reply! driver s config k request)]
                (record-diagnostic! driver s {:kind :subscribe-expired-failed
                                              :exchange k
                                              :message exp-err})
                {:status :rejected :reason :subscribe-expired-failed :retained? retained? :exchange exchange})

              (can-queue-exchange? driver s k)
              (let [effects (cond-> []
                              (not (:halted-open-subscribe? request))
                              (conj {:effect (head exchange "text/event-stream" status)})
                              (some? expired-body) (conj {:effect (chunk-fx exchange expired-body)
                                                          :coalesce :snapshot})
                              true (conj {:effect (end exchange)}))]
                (emit-or-queue-exchange! driver s k
                                         {:egress (:egress (or peer config))
                                          :reply-agent reply-agent}
                                         effects))

              :else
              (let [retained? (retain-deferred-reply! driver s config k request)]
                (record-diagnostic! driver s {:kind :pending-egress-overflow
                                              :exchange k
                                              :max max-ex
                                              :outcome {:dao.stream/outcome :dao.stream/full}})
                {:status :rejected :reason :pending-egress-overflow :retained? retained? :exchange exchange})))

          :else
          (answer-checked! driver s config request current snapshot))))))


(defn- drain-pending-egress!
  "Drain queued per-exchange HTTP effects (refreshing ingress terminals and
   re-verifying exchange/subscription authority before each exchange, including
   authorized final responses after lineage halt), deferred overflow HTTP
   replies, overflowed open-subscription resyncs, and stream-peer resync
   markers."
  [driver s]
  (when-not (= :gapped (observe-ingress-terminals! driver s))
    (let [{:keys [config peers sessions]} (driver-state driver)
          sess (get sessions s)
          holding? (and sess (holder/holding? (:agent sess)))]
      (when (and sess (or holding? (true? (:halted? sess))))
        (doseq [k (vec (keys (:pending-egress sess)))]
          (when-not (= :gapped (observe-ingress-terminals! driver s))
            (let [fresh (get-in (driver-state driver) [:sessions s])]
              (when-let [{:keys [egress sub-key effects] :as entry} (get-in fresh [:pending-egress k])]
                (if-not (exchange-authority-valid? fresh entry)
                  (update-session! driver s update :pending-egress dissoc k)
                  (let [res (emit-tagged-checked! egress effects)]
                    (update-session! driver s
                                     (fn [curr]
                                       (if-not (contains? (:pending-egress curr) k)
                                         curr
                                         (if (:ok? res)
                                           (let [next-curr (update curr :pending-egress dissoc k)]
                                             (if-let [reading (and (some? sub-key)
                                                                   (some-> (get-in next-curr [:subs sub-key]) deref :reading))]
                                               (assoc-in next-curr [:sub-last-write sub-key] reading)
                                               next-curr))
                                           (assoc-in curr [:pending-egress k :effects] (:remaining res))))))))))))
        (loop [visited #{}]
          (when-not (= :gapped (observe-ingress-terminals! driver s))
            (let [fresh (get-in (driver-state driver) [:sessions s])
                  deferred (:deferred-replies fresh)]
              (when-let [req (first (remove #(contains? visited (subscription-key %)) deferred))]
                (let [k (subscription-key req)]
                  (cond
                    (not (exchange-authority-valid? fresh {:reply-agent (:reply-agent req)}))
                    (do (update-session! driver s update :deferred-replies
                                         #(into [] (remove (fn [item] (= k (subscription-key item)))) %))
                        (recur visited))

                    (not (can-queue-exchange? driver s k))
                    nil

                    :else
                    (let [latest (:latest fresh)
                          snapshot (when-not (or (:halted-reply? req) (:halted-subscribe? req) (:halted-open-subscribe? req))
                                     (semantic-snapshot! driver config s latest))]
                      (update-session! driver s update :deferred-replies
                                       #(into [] (remove (fn [item] (= k (subscription-key item)))) %))
                      (settle-exchange! driver s config req latest snapshot)
                      (recur (conj visited k)))))))))
        (when holding?
          (let [curr (get-in (driver-state driver) [:sessions s])
                sub-resync (:sub-resync curr)]
            (when (seq sub-resync)
              (doseq [k (vec sub-resync)]
                (when-not (= :gapped (observe-ingress-terminals! driver s))
                  (let [fresh (get-in (driver-state driver) [:sessions s])
                        agent (get-in fresh [:subs k])
                        latest (:latest fresh)
                        {:keys [peer exchange]} (subscription-route fresh k)]
                    (cond
                      (or (nil? agent)
                          (contains? (:sub-staged fresh) k)
                          (not (exchange-authority-valid? fresh {:sub-key k})))
                      (update-session! driver s update :sub-resync (fnil disj #{}) k)

                      (and peer (= (:occurrence latest) (:rejected-snapshot-occ fresh)))
                      (update-session! driver s update :sub-resync (fnil disj #{}) k)

                      (can-queue-exchange? driver s k)
                      (let [snapshot (semantic-snapshot! driver config s latest)]
                        (if (and peer (nil? snapshot))
                          (update-session! driver s update :sub-resync (fnil disj #{}) k)
                          (let [pr (project-checked config peer latest snapshot)]
                            (cond
                              (not (:ok? pr))
                              (when-not (= :snapshot-fn-failed (:reason pr))
                                (record-diagnostic! driver s {:kind :peer-projection-failed
                                                              :peer/id (:peer/id peer)
                                                              :exchange k
                                                              :message (:message pr)}))

                              (some? (:payload pr))
                              (do (update-session! driver s update :sub-resync (fnil disj #{}) k)
                                  (let [res (emit-or-queue-exchange! driver s k
                                                                     {:egress (:egress (or peer config))
                                                                      :sub-key k}
                                                                     [{:effect (chunk-fx exchange (:payload pr))
                                                                       :coalesce :snapshot}])]
                                    (when (and (:ok? res) (some? (:reading @agent)))
                                      (update-session! driver s assoc-in [:sub-last-write k] (:reading @agent)))))))))))))))
          (let [curr (get-in (driver-state driver) [:sessions s])]
            (when-let [resync-ids (seq (:peer-resync curr))]
              (if (= (:occurrence (:latest curr)) (:rejected-snapshot-occ curr))
                (update-session! driver s assoc :peer-resync #{})
                (let [snapshot (semantic-snapshot! driver config s (:latest curr))]
                  (cond
                    (nil? snapshot)
                    (update-session! driver s assoc :peer-resync #{})

                    (not (snapshot-fn-failed? snapshot))
                    (doseq [pid resync-ids
                            :let [sink (get peers pid)]
                            :when (stream-peer? sink)]
                      (when-not (= :gapped (observe-ingress-terminals! driver s))
                        (let [fresh (get-in (driver-state driver) [:sessions s])]
                          (when (and fresh (holder/holding? (:agent fresh)))
                            (let [[ok-proj? payload err-msg]
                                  (try
                                    [true ((:project-fn sink) snapshot) nil]
                                    (catch #?(:cljd Object :clj Throwable :cljs :default) e
                                      [false nil (ex-message e)]))]
                              (cond
                                (not ok-proj?)
                                (record-diagnostic! driver s {:kind :peer-projection-failed
                                                              :peer/id pid
                                                              :message err-msg})

                                (some? payload)
                                (when (ok? (stream/append! (:egress sink) payload))
                                  (update-session! driver s update :peer-resync (fnil disj #{}) pid))))))))))))))))))


(def ^:private sse-heartbeat ":\n\n")


(defn- patch!
  "Patch each open subscription whose exchange holder is holding. Re-observes
   ingress terminals and re-reads session state before each emission so a
   mid-delivery `:terminal` or ring-buffer gap suppresses subsequent writes."
  [driver s snapshot]
  (let [{:keys [config sessions]} (driver-state driver)
        sess (get sessions s)
        max-ex (or (:max-pending-exchanges config) default-max-pending-exchanges)]
    (when sess
      (doseq [k (vec (keys (:subs sess)))]
        (when-not (= :gapped (observe-ingress-terminals! driver s))
          (let [fresh (get-in (driver-state driver) [:sessions s])
                agent (get-in fresh [:subs k])]
            (when (and fresh
                       agent
                       (holder/holding? (:agent fresh))
                       (not (contains? (:sub-staged fresh) k))
                       (exchange-authority-valid? fresh {:sub-key k}))
              (let [{:keys [peer exchange]} (subscription-route fresh k)
                    pr (project-checked config peer (:latest fresh) snapshot)]
                (cond
                  (not (:ok? pr))
                  (do (update-session! driver s update :sub-resync (fnil conj #{}) k)
                      (when-not (= :snapshot-fn-failed (:reason pr))
                        (record-diagnostic! driver s {:kind :peer-projection-failed
                                                      :peer/id (:peer/id peer)
                                                      :exchange k
                                                      :message (:message pr)})))

                  (some? (:payload pr))
                  (if-not (can-queue-exchange? driver s k)
                    (do (update-session! driver s update :sub-resync (fnil conj #{}) k)
                        (record-diagnostic! driver s {:kind :pending-egress-overflow
                                                      :exchange k
                                                      :max max-ex
                                                      :outcome {:dao.stream/outcome :dao.stream/full}}))
                    (let [res (emit-or-queue-exchange! driver s k
                                                       {:egress (:egress (or peer config))
                                                        :sub-key k}
                                                       [{:effect (chunk-fx exchange (:payload pr))
                                                         :coalesce :snapshot}])]
                      (when (:ok? res)
                        (update-session! driver s
                                         (fn [curr]
                                           (cond-> (update curr :sub-resync (fnil disj #{}) k)
                                             (some? (:reading @agent))
                                             (assoc-in [:sub-last-write k] (:reading @agent)))))))))))))))))


;; -----------------------------------------------------------------------------
;; Session construction
;; -----------------------------------------------------------------------------

(defn- decl
  [capacity attribution]
  (lease/medium-declaration capacity attribution))


(defn- lineage-agent-config
  [{:keys [tick lineage-lease facts units lineage-renewal-interval lease-capacity
           facts-declaration]} s]
  (let [subject {:dao.star/lineage s}]
    {:self subject :grantor lease/lineage-grantor :subject subject
     :units units :renewal-interval lineage-renewal-interval
     :resolver lease/resolver :resolver-bindings lease/resolver-bindings
     :tick tick
     :fact {:handle lineage-lease :source lease/lineage-lease-source
            :medium (decl lease-capacity :per-author-media)}
     :writer {:handle facts :medium (assoc facts-declaration :attribution :envelope-key)}
     :envelope {:dao.star/lineage s}}))


(defn- exchange-agent-config
  [{:keys [tick exchange-lease egress units exchange-renewal-interval lease-capacity]} x]
  {:self :egress :grantor lease/exchange-grantor :subject {:http/exchange x}
   :units units :renewal-interval exchange-renewal-interval
   :resolver lease/resolver :resolver-bindings lease/resolver-bindings
   :tick tick
   :fact {:handle exchange-lease :source lease/exchange-lease-source
          :medium (decl lease-capacity :per-author-media)}
   :writer {:handle egress :medium (decl lease-capacity :per-author-media)}})


(defn- last-model
  "Drain the view medium: the newest model emitted, the advanced cursor, and
   whether the cursor answered a gap."
  [handle cursor]
  (let [r (lease/drain handle cursor)]
    {:cursor (:cursor r) :model (last (:values r)) :emitted? (seq (:values r))
     :gap? (:gap? r)}))


(defn- mode2-active?
  [sess]
  (contains? #{:exporting :remote} (:mode2-state sess)))


(defn- machine-yielded?
  [m]
  (boolean
    (and (map? m)
         (or (:yielded? m)
             (and (not (:blocked? m))
                  (not (:halted? m))
                  (holder-kernel/running? m))))))


(defn- resolve-stream-binding
  [resources v]
  (cond
    (and (map? v) (= :stream-ref (:type v)) (some? (:id v))) (get resources (:id v))
    :else v))


(def ^:private fixed-resource-keys
  #{vm/call-in-stream-key
    vm/call-out-stream-key
    vm/call-out-cursor-key
    module/link-request-resource
    module/link-response-resource})


(def ^:private ast-walker-continuation-types
  #{:eval-operator
    :eval-operand
    :eval-test
    :dao.stream.apply/eval-operand
    :eval-stream-put-target
    :eval-stream-put-val
    :eval-stream-close-source
    :eval-stream-cursor-source
    :eval-stream-next-cursor
    :dao.stream.apply/request-sent
    :dao.stream.apply/eval-call
    :eval-define
    :eval-resume-val})


(defn- stream-handle?
  [v]
  (boolean
    (and (some? v)
         (or (satisfies? stream/IDaoStreamReader v)
             (satisfies? stream/IDaoStreamWriter v)))))


(declare valid-ast-walker-k?)


(defn- valid-ast-node?
  [node depth]
  (boolean
    (and (< depth 256)
         (map? node)
         (case (:type node)
           :literal (contains? node :value)
           :variable (and (symbol? (:name node)) (not (vm/reserved-name? (:name node))))
           :lambda (and (sequential? (:params node))
                        (every? #(and (symbol? %) (not (vm/reserved-name? %))) (:params node))
                        (valid-ast-node? (:body node) (inc depth)))
           :application (if (vm/definition? node)
                          (and (= 2 (count (:operands node)))
                               (symbol? (vm/definition-name node))
                               (not (vm/reserved-name? (vm/definition-name node)))
                               (valid-ast-node? (second (:operands node)) (inc depth)))
                          (and (valid-ast-node? (:operator node) (inc depth))
                               (sequential? (:operands node))
                               (every? #(valid-ast-node? % (inc depth)) (:operands node))))
           :if (and (valid-ast-node? (:test node) (inc depth))
                    (valid-ast-node? (:consequent node) (inc depth))
                    (valid-ast-node? (:alternate node) (inc depth)))
           :dao.stream.apply/call (and (keyword? (:op node))
                                       (let [ops (:operands node)]
                                         (or (nil? ops)
                                             (and (sequential? ops)
                                                  (every? #(valid-ast-node? % (inc depth)) ops)))))
           :vm/gensym (or (nil? (:prefix node)) (string? (:prefix node)))
           :vm/store-get (and (some? (:key node)) (not (vm/reserved-name? (:key node))))
           :vm/store-put (and (some? (:key node)) (not (vm/reserved-name? (:key node))))
           :vm/store-update (and (some? (:key node))
                                 (not (vm/reserved-name? (:key node)))
                                 (fn? (:fn node))
                                 (sequential? (:args node)))
           (:vm/current-continuation :vm/park) true
           :vm/resume (and (some? (:parked-id node))
                           (valid-ast-node? (:val node) (inc depth)))
           :stream/make (or (nil? (:buffer node)) (pos-int? (:buffer node)))
           :stream/put (and (valid-ast-node? (:target node) (inc depth))
                            (valid-ast-node? (:val node) (inc depth)))
           (:stream/cursor :stream/next :stream/close)
           (valid-ast-node? (:source node) (inc depth))
           false))))


(defn- valid-ast-walker-callable?
  [vm-state f depth]
  (boolean
    (and (< depth 256)
         (cond
           (fn? f) true
           (values/host-typed? f)
           (and (values/owned-by? f (:owner vm-state))
                (cond
                  (values/closure? f)
                  (let [p (values/payload f)]
                    (and (map? p)
                         (sequential? (:params p))
                         (every? #(and (symbol? %) (not (vm/reserved-name? %))) (:params p))
                         (map? (:env p))
                         (valid-ast-node? (:body p) (inc depth))))
                  (values/continuation? f)
                  (let [p (values/payload f)]
                    (and (map? p)
                         (or (nil? (:env p)) (map? (:env p)))
                         (valid-ast-walker-k? vm-state (:k p) (inc depth))))
                  :else false))
           :else false))))


(defn- valid-ast-walker-k-node?
  [vm-state node depth]
  (let [t (:type node)
        frame (:frame node)]
    (boolean
      (and (< depth 256)
           (map? node)
           (contains? ast-walker-continuation-types t)
           (or (nil? (:env node)) (map? (:env node)))
           (case t
             :eval-operator
             (and (map? frame)
                  (sequential? (:operands frame))
                  (every? #(valid-ast-node? % (inc depth)) (:operands frame)))

             :eval-operand
             (and (map? frame)
                  (valid-ast-walker-callable? vm-state (:fn frame) (inc depth))
                  (sequential? (:operands frame))
                  (every? #(valid-ast-node? % (inc depth)) (:operands frame))
                  (let [ev (:evaluated frame)]
                    (or (nil? ev)
                        (and (vector? ev) (< (count ev) (count (:operands frame)))))))

             :eval-test
             (and (map? frame)
                  (valid-ast-node? (:consequent frame) (inc depth))
                  (valid-ast-node? (:alternate frame) (inc depth)))

             :dao.stream.apply/eval-operand
             (and (map? frame)
                  (keyword? (:op frame))
                  (sequential? (:operands frame))
                  (every? #(valid-ast-node? % (inc depth)) (:operands frame))
                  (let [ev (:evaluated frame)]
                    (or (nil? ev)
                        (and (vector? ev) (< (count ev) (count (:operands frame)))))))

             :dao.stream.apply/request-sent
             (and (some? (:parked-id node))
                  (keyword? (:op node))
                  (map? (:env node)))

             :dao.stream.apply/eval-call
             (some? (:call-id node))

             :eval-stream-put-target
             (and (map? frame) (valid-ast-node? (:val frame) (inc depth)))

             :eval-stream-put-val
             (let [sref (:stream-ref node)]
               (and (map? sref)
                    (= :stream-ref (:type sref))
                    (if (some? (:capability-secret vm-state))
                      (engine/authentic-ref? vm-state :stream-ref sref)
                      (some? (get (:resources vm-state) (:id sref))))))

             (:eval-stream-close-source :eval-stream-cursor-source :eval-stream-next-cursor)
             (map? frame)

             :eval-define
             (and (symbol? (:name node)) (not (vm/reserved-name? (:name node))))

             :eval-resume-val
             (and (some? (:parked-id node))
                  (contains? (:parked vm-state) (:parked-id node)))

             false)))))


(defn- valid-ast-walker-k?
  ([vm-state k] (valid-ast-walker-k? vm-state k 0))
  ([vm-state k depth]
   (loop [node k
          steps 0]
     (cond
       (nil? node) true
       (or (> steps 4096) (>= depth 256)) false
       (valid-ast-walker-k-node? vm-state node depth) (recur (:next node) (inc steps))
       :else false))))


(defn- semantic-env->canonical
  [env]
  (when (map? env)
    (let [store-of (engine/env-store-of env)
          bindings (engine/without-store-of env)]
      (cond-> {:yin.k/bindings bindings}
        (some? store-of) (assoc :yin.k/store-of store-of)))))


(defn- semantic-return->canonical
  [f]
  (when (map? f)
    {:yin.k/frame-type (:type f)
     :yin.k/segment (:segment f)
     :yin.k/pc (:pc f)
     :yin.k/env (semantic-env->canonical (:env f))
     :yin.k/window (:window f)
     :yin.k/rd (:rd f)}))


(defn- semantic-wait-entry->canonical
  [entry]
  (let [deliver (:deliver entry)
        d-kind (when (map? deliver) (:deliver deliver))
        k (cond
            (nil? (:k entry)) []
            (vector? (:k entry)) (mapv semantic-return->canonical (:k entry))
            :else nil)
        pending {:yin.k/reason (:reason entry)}]
    (case d-kind
      :rd
      {:yin.k/state :act
       :yin.k/segment (:segment entry)
       :yin.k/pc (:pc entry)
       :yin.k/env (semantic-env->canonical (:env entry))
       :yin.k/window (:window entry)
       :yin.k/deliver (cond-> {:yin.k/deliver :rd}
                        (contains? deliver :rd) (assoc :yin.k/rd (:rd deliver)))
       :yin.k/k k
       :yin.k/pending pending}

      :return
      {:yin.k/state :tail
       :yin.k/segment (:segment entry)
       :yin.k/site (:site entry)
       :yin.k/deliver {:yin.k/deliver :return}
       :yin.k/k k
       :yin.k/pending pending}

      nil)))


(defn- valid-semantic-wait-entry?
  [vm-state entry]
  (let [code-map (when (map? (:code vm-state))
                   (into {} (keep (fn [[seg img]]
                                    (when (and (map? img) (vector? (:vector img)))
                                      [seg (:vector img)]))) (:code vm-state)))
        canonical (semantic-wait-entry->canonical entry)
        task {:free-env (:free-env vm-state)
              :parked-key nil
              :ffi-call-ids #{}}]
    (boolean
      (and (map? code-map)
           (seq code-map)
           (some? canonical)
           (nil? (semantic-frame/task-defect task))
           (nil? (semantic-frame/defect canonical code-map :wait task))))))


(defn- valid-cursor-binding?
  [vm-state resources entry sess]
  (let [vm-in (:vm-in sess)
        exported-cursor (:exported-vm-in-cursor sess)
        cursor-ref (:cursor-ref entry)
        sid (:stream-id entry)
        cid (when (and (map? cursor-ref) (= :cursor-ref (:type cursor-ref))) (:id cursor-ref))
        cell (when (some? cid) (get resources cid))
        cell-sid (when (map? cell) (:stream-id cell))
        target (when (some? cell-sid) (get resources cell-sid))
        cur (when (map? cell) (:cursor cell))
        newest-res (when (some? vm-in) (stream/cursor vm-in stream/anchor-newest))
        probe-res (when (and (some? vm-in) (some? cur)) (stream/next vm-in cur))]
    (boolean
      (and (map? cursor-ref)
           (= :cursor-ref (:type cursor-ref))
           (some? cid)
           (if (some? (:capability-secret vm-state))
             (engine/authentic-ref? vm-state :cursor-ref cursor-ref)
             true)
           (map? cell)
           (some? cell-sid)
           (= sid cell-sid)
           (some? cur)
           (not (:yin.k/unminted cell))
           (identical? vm-in target)
           (ok? newest-res)
           (= cur (:dao.stream/cursor newest-res))
           (or (nil? exported-cursor) (= cur exported-cursor))
           (= :dao.stream/blocked (:dao.stream/outcome probe-res))
           (or (nil? (:stream entry)) (identical? vm-in (:stream entry)))))))


(defn- valid-wait-set?
  [ws resources sess vm-state mode]
  (let [vm-in (:vm-in sess)
        vm-out (:vm-out sess)]
    (boolean
      (and (sequential? ws)
           (= 1 (count ws))
           (map? resources)
           (some? vm-in)
           (some? vm-out)
           (not (identical? vm-in vm-out))
           (let [entry (first ws)]
             (and (map? entry)
                  (= :next (:reason entry))
                  (case mode
                    :register (nil? (register-effects/continuation-defect entry))
                    :stack (nil? (stack/continuation-defect
                                   (cond-> entry
                                     (nil? (:images entry)) (assoc :images (:images vm-state)))
                                   stack/boundary-ops))
                    :semantic (valid-semantic-wait-entry? vm-state entry)
                    :await (valid-ast-walker-k? vm-state (:k entry))
                    false)
                  (valid-cursor-binding? vm-state resources entry sess)))))))


(defn- idle-parked-vm?
  "True when a returning VM state is strictly idle-parked under this driver's
   single-input published-park contract: blocked, not halted/yielded/active,
   nil `:control` and `:k`, empty vector `:ready-queue`, empty `:installs`,
   empty `:parked`, and no custody gate blocking local execution."
  [vm-state]
  (boolean
    (and (map? vm-state)
         (satisfies? vm/IVM vm-state)
         (true? (:blocked? vm-state))
         (not (:halted? vm-state))
         (not (:yielded? vm-state))
         (not (engine/active-continuation? vm-state))
         (nil? (:control vm-state))
         (nil? (:k vm-state))
         (let [rq (:ready-queue vm-state)]
           (and (vector? rq) (empty? rq)))
         (let [ins (:installs vm-state)]
           (or (nil? ins) (and (coll? ins) (empty? ins))))
         (let [pk (:parked vm-state)]
           (or (nil? pk) (and (coll? pk) (empty? pk))))
         (nil? (vm/gate-mode vm-state))
         (map? (:store vm-state)))))


(defn- binds-session-streams?
  [resources envs sess]
  (let [vm-in (:vm-in sess)
        vm-out (:vm-out sess)]
    (boolean
      (and (map? resources)
           (some? vm-in)
           (some? vm-out)
           (not (identical? vm-in vm-out))
           (some #(identical? vm-in %) (vals resources))
           (some #(identical? vm-out %) (vals resources))
           (every? (fn [[rk rv]]
                     (if (and (not (contains? fixed-resource-keys rk))
                              (stream-handle? rv))
                       (or (identical? rv vm-in)
                           (identical? rv vm-out))
                       true))
                   resources)
           (every? (fn [env]
                     (if-not (map? env)
                       true
                       (and (if (contains? env 'in)
                              (identical? vm-in (resolve-stream-binding resources (get env 'in)))
                              true)
                            (if (contains? env 'out)
                              (identical? vm-out (resolve-stream-binding resources (get env 'out)))
                              true)
                            (every? (fn [v]
                                      (let [resolved (resolve-stream-binding resources v)]
                                        (if (stream-handle? resolved)
                                          (or (identical? resolved vm-in)
                                              (identical? resolved vm-out))
                                          true)))
                                    (vals env)))))
                   envs)))))


(defn- kernel-format
  [m]
  (when (satisfies? module/IModuleKernel m)
    (:format (module/link-format m))))


(defn- parked-ucf-machine?
  [m sess]
  (let [fmt (kernel-format m)
        native? (contains? #{:yin.debruijn.code :yin.debruijn.register} fmt)
        mode (case fmt
               :yin.debruijn.register :register
               :yin.debruijn.code :stack
               :semantic)
        template (::holder-kernel/template m)]
    (boolean
      (and (idle-parked-vm? m)
           (not (machine-yielded? m))
           (valid-wait-set? (:wait-set m) (:resources m) sess m mode)
           (binds-session-streams? (:resources m) [(:env m) (:free-env m)] sess)
           (if native?
             (and (map? template)
                  (some? (:yin.vm.semantic.layout/space m)))
             (and (nil? template)
                  (map? (:code m))))))))


(defn- parked-await-result?
  [r sess]
  (let [vm-state (:vm r)]
    (boolean
      (and (map? r)
           (= :dao.await/result (:type r))
           (true? (:blocked? r))
           (not (:halted? r))
           (not (:yielded? r))
           (idle-parked-vm? vm-state)
           (valid-wait-set? (:wait-set vm-state) (:resources vm-state) sess vm-state :await)
           (binds-session-streams? (:resources vm-state)
                                   [(:env vm-state) (get-in r [:proc :env])]
                                   sess)))))


(defn- validate-handoff-continuation
  [sess {:keys [machine result]}]
  (try
    (cond
      (and (some? machine) (some? result))
      {:ok? false :reason :ambiguous-continuation}

      (and (nil? machine) (nil? result))
      {:ok? false :reason :missing-continuation}

      (some? machine)
      (cond
        (not (map? machine)) {:ok? false :reason :invalid-continuation}
        (or (not (true? (:blocked? machine)))
            (:halted? machine)
            (:yielded? machine)
            (machine-yielded? machine))
        {:ok? false :reason :not-parked}
        (not (parked-ucf-machine? machine sess)) {:ok? false :reason :invalid-continuation}
        :else {:ok? true :kind :machine})

      :else
      (cond
        (not (map? result)) {:ok? false :reason :invalid-continuation}
        (or (not (true? (:blocked? result)))
            (:halted? result)
            (:yielded? result))
        {:ok? false :reason :not-parked}
        (not (parked-await-result? result sess)) {:ok? false :reason :invalid-continuation}
        :else {:ok? true :kind :result}))
    (catch #?(:cljd Object :clj Throwable :cljs :default) _
      {:ok? false :reason :invalid-continuation})))


(defn- validate-custody-proof
  [config s custody-occurrence used-grants proof]
  (cond
    (nil? proof)
    {:ok? false :reason :missing-custody-proof}

    (not (and (map? proof)
              (= s (:dao.star/lineage proof))
              (= custody-occurrence (:yin.k/occurrence proof))
              (some? (:dao.lease/lease proof))
              (some? (:dao.lease/holder proof))
              (contains? #{:return :recovery} (:yin.k/kind proof))))
    {:ok? false :reason :invalid-custody-proof}

    (and (some? (:authorized-holder config))
         (not= (:authorized-holder config) (:dao.lease/holder proof)))
    {:ok? false :reason :invalid-custody-proof}

    (contains? used-grants (:dao.lease/lease proof))
    {:ok? false :reason :replayed-custody-proof}

    (not (fn? (:verify-custody-proof config)))
    {:ok? false :reason :custody-verifier-unavailable}

    (not (try
           (true? ((:verify-custody-proof config) proof))
           (catch #?(:cljd Object :clj Throwable :cljs :default) _
             false)))
    {:ok? false :reason :invalid-custody-proof}

    :else {:ok? true}))


(defn- session-parked?
  [sess]
  (and (some? sess)
       (nil? (:unpublished sess))
       (nil? (:running-request sess))
       (not (get-in sess [:result :yielded?]))
       (not (machine-yielded? (:machine sess)))
       (or (true? (get-in sess [:result :blocked?]))
           (true? (get-in sess [:machine :blocked?])))))


(defn- vm-input-payload
  "Preserve canonical `:input` payloads across normal and held delivery."
  [m]
  (or (:input m) {:signals (signals/decode (:event m))}))


(defn- dispose-pending!
  [driver s pending reason]
  (when (seq pending)
    (record-diagnostic! driver s {:kind :pending-inputs-disposed
                                  :reason reason
                                  :count (count pending)})))


(defn- forget!
  "A gap on a medium the session reads: forget every subscription and renew
   nothing from then on.  The lineage's holder is marked gapped, so it renews
   no lease; the leases lapse by silence."
  [driver s]
  (when-let [sess (get-in (driver-state driver) [:sessions s])]
    (swap! (:agent sess) assoc :gapped? true)
    (dispose-pending! driver s (:pending-inputs sess) :gap)
    (update-session! driver s
                     (fn [x]
                       (-> x
                           (dissoc :mode2-state :custody-occurrence :exported-vm-in-cursor :pending-inputs :staged-superseded)
                           (assoc :subs {} :sub-routes {} :sub-staged #{} :sub-last-write {}
                                  :sub-resync #{} :deferred-replies []
                                  :pending-egress {}))))))


(defn- begin!
  "Begin a lineage for exchange `x`: a fresh session with its own VM, the root
   fact appended before anything is answered.  The begin page itself is staged
   until the lineage grant has been observed (`flush-begin!`).  A root fact that
   is not accepted starts nothing and answers nothing; the exchange lapses by
   silence."
  [driver x]
  (let [{:keys [program facts] :as config} (:config (driver-state driver))
        s (str (random-uuid))
        in (new-ring (:session-capacity config))
        out (new-ring (:session-capacity config))
        medium (new-ring (:session-capacity config))
        result (await/run (update program :env merge {'in in 'out out}))
        {:keys [cursor model]} (last-model out (lease/oldest-cursor out))]
    (when (ok? (stream/append! facts (facts/root s)))
      (update-driver! driver
                      (fn [d]
                        (-> d
                            (update :seen-occurrences (fnil conj #{}) s)
                            (assoc-in [:sessions s]
                                      {:lineage s :medium medium :cursor (lease/oldest-cursor medium)
                                       :vm-in in :vm-out out :out-cursor cursor :result result
                                       :latest {:occurrence s :model model}
                                       :subs {} :sub-routes {} :sub-staged #{} :sub-last-write {}
                                       :sub-resync #{} :deferred-replies []
                                       :pending-egress {}
                                       :begin-pending x
                                       :agent (holder/make-agent (lineage-agent-config config s))})))))))


(defn begin-step!
  "Read the begin medium to `blocked`, beginning a lineage per message.  A gap
   on it loses begin requests; every session forgets its subscriptions."
  [driver]
  (let [{:keys [config begin-cursor]} (driver-state driver)
        r (lease/drain (:begin config) begin-cursor)]
    (update-driver! driver assoc :begin-cursor (:cursor r))
    (when (:gap? r)
      (doseq [s (sessions driver)] (forget! driver s)))
    (doseq [m (:values r)
            :when (and (map? m) (= :begin (:kind m)) (:exchange m))]
      (begin! driver (:exchange m)))
    driver))


;; -----------------------------------------------------------------------------
;; One session
;; -----------------------------------------------------------------------------

(defn- flush-begin!
  "Answer the staged begin page once the lineage grant is observed and the
   holder is holding; drop it if the lease is already past its bound. Retains
   exchange authority for retries when `:exchange-lease` is configured."
  [driver s]
  (let [{:keys [config sessions]} (driver-state driver)
        sess (get sessions s)
        x (:begin-pending sess)]
    (when x
      (cond
        (holder/past-bound? (:agent sess)) (update-session! driver s dissoc :begin-pending)
        (holder/holding? (:agent sess))
        (let [begin-agent (when (:exchange-lease config)
                            (holder/make-agent (exchange-agent-config config x)))]
          (when begin-agent (holder/step! begin-agent))
          (cond
            (and begin-agent (or (holder/gapped? begin-agent)
                                 (:lapsed? @begin-agent)
                                 (holder/past-bound? begin-agent)))
            (update-session! driver s dissoc :begin-pending)

            (not (can-queue-exchange? driver s x))
            (record-diagnostic! driver s {:kind :pending-egress-overflow
                                          :exchange x
                                          :max (or (:max-pending-exchanges config) default-max-pending-exchanges)
                                          :outcome {:dao.stream/outcome :dao.stream/full}})

            :else
            (do (update-session! driver s dissoc :begin-pending)
                (when-let [begin-fn (:begin-fn config)]
                  (emit-or-queue-exchange! driver s x
                                           {:egress (:egress config)
                                            :begin-agent begin-agent}
                                           [{:effect (head x "text/html")}
                                            {:effect (chunk-fx x (begin-fn s))}
                                            {:effect (end x)}])))))))))


(defn- observe-subscriptions!
  "Observe every subscription holder's state against this pass's ticks before
   anything is projected to it.  A gap on an exchange holder's cursor is a gap
   the session reads: every subscription is forgotten and nothing renews.  A
   lapsed holder, or one past its bound, drops its subscription."
  [driver s]
  (doseq [[x a] (get-in (driver-state driver) [:sessions s :subs])]
    (holder/step! a)
    (cond
      (holder/gapped? a) (forget! driver s)
      (or (:lapsed? @a) (holder/past-bound? a))
      (update-session! driver s drop-subscription x))))


(declare flush-subscriptions!)


(defn- halted-drain-pending?
  "True when a halted session still has outstanding HTTP or subscription
   settlements (queued egress, deferred replies, staged subscriptions, or
   unread ingress messages waiting at `:cursor`) that must drain before
   releasing the lineage lease."
  [sess]
  (boolean
    (and sess
         (or (seq (:pending-egress sess))
             (seq (:deferred-replies sess))
             (seq (:sub-staged sess))
             (seq (:subs sess))
             (= :dao.stream/ok (:dao.stream/outcome (stream/next (:medium sess) (:cursor sess))))))))


(defn- publish!
  "Append the pending transition's fact; only when it answers `ok` does the new
   occurrence become the latest and any UI carrying its id get projected.  The
   holder's tenure is rechecked first, fail closed: a holder past its bound or
   lapsed drops the staged transition (its exchange is left to lapse and the
   requester sees silence); a holder not holding for any other reason (a gap)
   keeps it staged and publishes nothing."
  [driver s]
  (let [{:keys [config sessions]} (driver-state driver)
        sess (get sessions s)
        {:keys [successor predecessor model request halted? end-reason]} (:unpublished sess)
        staged-superseded (:staged-superseded sess)
        agent (:agent sess)]
    (when (and sess (:unpublished sess))
      (cond
        (holder/past-bound? agent)
        (update-session! driver s dissoc :unpublished :staged-superseded)

        (not (holder/holding? agent)) nil

        :else
        (let [fact (if halted?
                     (facts/ended s (or end-reason :halted))
                     (facts/consumption s successor predecessor))]
          (when (ok? (stream/append! (:facts config) fact))
            (update-driver! driver
                            (fn [d]
                              (-> d
                                  (cond-> (not halted?)
                                    (update :seen-occurrences (fnil conj #{}) successor))
                                  (update-in [:sessions s]
                                             (fn [x]
                                               (-> x
                                                   (dissoc :unpublished :staged-superseded)
                                                   (cond-> halted? (assoc :halted? true))
                                                   (cond-> (not halted?)
                                                     (-> (dissoc :rejected-snapshot-occ)
                                                         (assoc :latest {:occurrence successor :model model})))))))))
            (when-not (= :gapped (observe-ingress-terminals! driver s))
              (let [current {:occurrence (if halted? predecessor successor) :model model}
                    snapshot (when-not halted? (semantic-snapshot! driver config s current))
                    peer (:peer request)]
                (observe-subscriptions! driver s)
                (when (and (:exchange request)
                           (not (stream-peer? peer))
                           (or (nil? peer) (holder/holding? agent)))
                  (settle-exchange! driver s config
                                    (if (and peer halted?)
                                      (assoc request :halted-reply? true :http/status 200)
                                      (assoc request :committed-reply? true))
                                    current snapshot))
                (when (seq staged-superseded)
                  (doseq [item staged-superseded
                          :when (or (:exchange item) (stream-peer? (:peer item)))]
                    (let [req (if (and halted? (not (stream-peer? (:peer item))))
                                (assoc item :halted-reply? true :http/status 409)
                                (assoc item :stale? true))]
                      (settle-exchange! driver s config req current snapshot))))
                (if halted?
                  (do (flush-subscriptions! driver s)
                      (let [fresh (get-in (driver-state driver) [:sessions s])]
                        (if (halted-drain-pending? fresh)
                          (update-session! driver s assoc :release-deferred? true)
                          (holder/release! agent))))
                  (when (and (not= :gapped (observe-ingress-terminals! driver s))
                             (holder/holding? agent))
                    (deliver-stream-peers! driver s config snapshot)
                    (when (and (not= :gapped (observe-ingress-terminals! driver s))
                               (holder/holding? agent))
                      (patch! driver s snapshot)
                      (when (and (not= :gapped (observe-ingress-terminals! driver s))
                                 (holder/holding? agent))
                        (holder/renew! agent)))))))))))))


(defn- consume!
  "Resume one input on the session's single active continuation (`:machine` after
   Mode 2 hand-back, or `:result` in Mode 1). Keep its exchange with the VM
   across budget yields, then stage and publish the transition once the VM parks
   or halts. Exceptions from the continuation are contained to this lineage:
   recorded as `:vm-failed` and ended with `(facts/ended s :vm-failed)`."
  [driver s m]
  (let [{:keys [config sessions]} (driver-state driver)
        sess (get sessions s)]
    (when (and sess (not (mode2-active? sess)))
      (let [request (or m (:running-request sess))]
        (when m
          (stream/append! (:vm-in sess) (vm-input-payload m)))
        (let [publish?
              (try
                (if-let [machine (:machine sess)]
                  (let [m1 (holder-kernel/run machine (:step-budget config))
                        next-machine (if (and (nil? (::holder-kernel/template machine))
                                              (nil? (:control machine))
                                              (some? (:control m1))
                                              (not (:blocked? m1))
                                              (not (:halted? m1)))
                                       (holder-kernel/run m1 (:step-budget config))
                                       m1)]
                    (if (machine-yielded? next-machine)
                      (do (update-session! driver s assoc :machine next-machine :running-request request)
                          false)
                      (let [{:keys [cursor model emitted? gap?]} (last-model (:vm-out sess) (:out-cursor sess))]
                        (update-session! driver s
                                         (fn [x]
                                           (-> x
                                               (dissoc :running-request :result)
                                               (assoc :machine next-machine :out-cursor cursor
                                                      :unpublished
                                                      {:successor (when (:blocked? next-machine) (str (random-uuid)))
                                                       :predecessor (get-in sess [:latest :occurrence])
                                                       :model (if emitted? model (get-in sess [:latest :model]))
                                                       :request request
                                                       :halted? (not (:blocked? next-machine))}))))
                        (when gap? (forget! driver s))
                        true)))
                  (let [result (await/resume (:result sess) (select-keys config [:step-budget]))]
                    (if (:yielded? result)
                      (do (update-session! driver s assoc :result result :running-request request)
                          false)
                      (let [{:keys [cursor model emitted? gap?]} (last-model (:vm-out sess) (:out-cursor sess))]
                        (update-session! driver s
                                         (fn [x]
                                           (-> x
                                               (dissoc :running-request :machine)
                                               (assoc :result result :out-cursor cursor
                                                      :unpublished
                                                      {:successor (when (:blocked? result) (str (random-uuid)))
                                                       :predecessor (get-in sess [:latest :occurrence])
                                                       :model (if emitted? model (get-in sess [:latest :model]))
                                                       :request request
                                                       :halted? (not (:blocked? result))}))))
                        (when gap? (forget! driver s))
                        true))))
                (catch #?(:cljd Object :clj Throwable :cljs :default) e
                  (record-diagnostic! driver s {:kind :vm-failed
                                                :message (ex-message e)})
                  (update-session! driver s
                                   (fn [x]
                                     (-> x
                                         (dissoc :running-request)
                                         (assoc :unpublished
                                                {:predecessor (get-in sess [:latest :occurrence])
                                                 :model (get-in sess [:latest :model])
                                                 :request request
                                                 :halted? true
                                                 :end-reason :vm-failed}))))
                  true))]
          (when publish?
            (publish! driver s)))))))


(defn- exchange-config
  [config peer]
  (merge config (select-keys peer [:egress :exchange-lease])))


(defn- subscribe!
  "Open a leased HTTP subscription. Its first projection is staged until
   the exchange grant is observed."
  [driver s {:keys [peer exchange] :as request}]
  (let [{:keys [config]} (driver-state driver)
        k (subscription-key request)
        agent (holder/make-agent (exchange-agent-config (exchange-config config peer) exchange))]
    (update-session! driver s
                     (fn [sess]
                       (-> sess
                           (assoc-in [:subs k] agent)
                           (assoc-in [:sub-routes k] {:peer peer :exchange exchange})
                           (update :sub-staged conj k))))))


(declare has-deferred-capacity?)


(defn- flush-subscriptions!
  "Project the current occurrence to each staged subscription whose exchange
   holder is now holding. Keeps a subscription staged if aggregate pending
   egress capacity is full so an initial `:http/head` is never discarded.
   When the session is halted, settles staged subscriptions via the expired
   SSE path (200 text/event-stream + optional expired chunk + :http/end)."
  [driver s]
  (let [{:keys [config sessions]} (driver-state driver)
        {:keys [latest agent sub-staged subs halted?] :as sess} (get sessions s)]
    (when (or (and (seq sub-staged) (holder/holding? agent))
              (and (true? halted?) (or (seq sub-staged) (seq subs))))
      (if halted?
        (doseq [k (vec (keys subs))]
          (when-not (= :gapped (observe-ingress-terminals! driver s))
            (let [fresh (get-in (driver-state driver) [:sessions s])
                  a (get-in fresh [:subs k])
                  staged? (contains? (:sub-staged fresh) k)
                  {:keys [peer exchange]} (subscription-route fresh k)
                  can-retain? (if (fn? (:subscribe-expired-fn config))
                                (has-deferred-capacity? driver s k)
                                (or (can-queue-exchange? driver s k)
                                    (has-deferred-capacity? driver s k)))]
              (when (and fresh a (holder/holding? a) can-retain?)
                (update-session! driver s
                                 (fn [curr]
                                   (-> curr
                                       (update :subs dissoc k)
                                       (update :sub-routes dissoc k)
                                       (update :sub-staged disj k)
                                       (update :sub-last-write dissoc k)
                                       (update :sub-resync (fnil disj #{}) k)
                                       (cond-> (contains? (:pending-egress curr) k)
                                         (update-in [:pending-egress k]
                                                    #(-> % (dissoc :sub-key) (assoc :reply-agent a)))))))
                (settle-exchange! driver s config
                                  (cond-> {:peer peer :exchange exchange :reply-agent a
                                           :kind :subscribe :http/status 200}
                                    (:peer/id peer) (assoc :peer/id (:peer/id peer))
                                    staged? (assoc :halted-subscribe? true)
                                    (not staged?) (assoc :halted-open-subscribe? true))
                                  (:latest fresh) nil)))))
        (let [rejected? (and (seq (:peers config))
                             (= (:occurrence latest) (:rejected-snapshot-occ sess)))
              snapshot (if rejected? nil (semantic-snapshot! driver config s latest))
              max-ex (or (:max-pending-exchanges config) default-max-pending-exchanges)]
          (doseq [k (vec sub-staged)
                  :let [a (get subs k)]
                  :when (and a (holder/holding? a))
                  :let [{:keys [peer exchange]} (subscription-route sess k)]
                  :when (not (and peer rejected?))]
            (let [pr (project-checked config peer latest snapshot)]
              (cond
                (not (:ok? pr))
                (when-not (= :snapshot-fn-failed (:reason pr))
                  (record-diagnostic! driver s {:kind :peer-projection-failed
                                                :peer/id (:peer/id peer)
                                                :exchange k
                                                :message (:message pr)}))

                (some? (:payload pr))
                (if-not (can-queue-exchange? driver s k)
                  (record-diagnostic! driver s {:kind :pending-egress-overflow
                                                :exchange k
                                                :max max-ex
                                                :outcome {:dao.stream/outcome :dao.stream/full}})
                  (let [reading (:reading @a)]
                    (update-session! driver s update :sub-staged disj k)
                    (let [res (emit-or-queue-exchange! driver s k
                                                       {:egress (:egress (or peer config))
                                                        :sub-key k}
                                                       [{:effect (head exchange "text/event-stream")}
                                                        {:effect (chunk-fx exchange (:payload pr))
                                                         :coalesce :snapshot}])]
                      (when (and (:ok? res) (some? reading))
                        (update-session! driver s assoc-in [:sub-last-write k] reading)))))))))))))


(defn- heartbeat-subscriptions!
  "Emit an SSE comment keep-alive on each open, flushed subscription that has
   been idle for at least `:heartbeat-interval`."
  [driver s]
  (let [{:keys [config]} (driver-state driver)
        hb (:heartbeat-interval config)
        units (:units config)]
    (when hb
      (let [sess (get-in (driver-state driver) [:sessions s])
            lineage (:agent sess)]
        (when (and sess (holder/holding? lineage))
          (doseq [[k a] (:subs sess)
                  :when (and (not (contains? (:sub-staged sess) k))
                             (holder/holding? a))
                  :let [reading (:reading @a)
                        last-write (get-in sess [:sub-last-write k])
                        {:keys [peer exchange]} (subscription-route sess k)]
                  :when (and (some? reading)
                             (some? last-write)
                             (not (neg? (dl/compare-durations
                                          units
                                          (dl/interval units reading last-write)
                                          hb))))]
            (let [res (emit-or-queue-exchange! driver s k
                                               {:egress (:egress (or peer config))
                                                :sub-key k}
                                               [{:effect (chunk-fx exchange sse-heartbeat)
                                                 :coalesce :heartbeat}])]
              (when (:ok? res)
                (update-session! driver s assoc-in [:sub-last-write k] reading)))))))))


(defn- normalize-request
  [s m]
  (let [invocation (if (contains? m :dao.star/input) m (:event m))]
    (if (and (map? invocation) (contains? invocation :dao.star/input))
      (when-let [input (:input (ui/invocation invocation))]
        (when (= s (:dao.star/lineage input))
          (assoc m :kind :input :token (:dao.star/occurrence input) :input input)))
      m)))


(defn- http-reply-request?
  [request]
  (and (map? request)
       (not (stream-peer? (:peer request)))
       (some? (:exchange request))))


(defn- reserved-deferred-count
  [sess]
  (+ (count (or (:deferred-replies sess) []))
     (count (filter http-reply-request? (:pending-inputs sess)))
     (count (filter http-reply-request? (:staged-superseded sess)))))


(defn- has-deferred-capacity?
  [driver s k]
  (let [{:keys [config sessions]} (driver-state driver)
        sess (get sessions s)
        deferred (or (:deferred-replies sess) [])
        max-deferred (or (:max-pending-inputs config) default-max-pending-inputs)]
    (boolean (and sess
                  (or (some #(= k (subscription-key %)) deferred)
                      (< (reserved-deferred-count sess) max-deferred))))))


(defn- can-accept-http-reply?
  "True when a one-shot HTTP reply has a bounded recovery slot available in
   `:deferred-replies` (accounting for deferred, held, and staged-superseded
   HTTP replies) so egress overflow or projection/snapshot callback failures
   never silently discard a live settlement."
  [driver s request]
  (if-not (http-reply-request? request)
    true
    (has-deferred-capacity? driver s (subscription-key request))))


(defn- can-hold-http-input?
  "True when a Mode 2 held HTTP input fits within both `:max-pending-inputs`
   and the bounded deferred-reply reservation budget so later cancellation or
   hand-back never overflows `:deferred-replies`."
  [driver s request]
  (if-not (http-reply-request? request)
    true
    (let [{:keys [config sessions]} (driver-state driver)
          sess (get sessions s)
          k (subscription-key request)
          curr-pending (or (:pending-inputs sess) [])
          max-p (or (:max-pending-inputs config) default-max-pending-inputs)
          already? (some #(= k (subscription-key %)) curr-pending)]
      (boolean (and (< (count curr-pending) max-p)
                    (or already? (< (reserved-deferred-count sess) max-p)))))))


(defn- handle!
  "Read a routed request from the session's single ordered ingress. A canonical
   invocation can arrive directly or as :event in a routed :input request.
   :peer/id selects the reply adapter for :input, :subscribe and :stale."
  ([driver s message]
   (handle! driver s message #{}))
  ([driver s message term-keys]
   (let [{:keys [config peers sessions]} (driver-state driver)
         {:keys [agent latest] :as sess} (get sessions s)
         {:keys [kind token exchange peer/id] :as m} (normalize-request s message)
         peer (get peers id)
         request (assoc m :peer peer)
         terminated? (and (not= :terminal kind)
                          (some? exchange)
                          (contains? term-keys (subscription-key request)))]
     (cond
       (or (nil? m) (and (some? id) (nil? peer))) :consumed

       (= :terminal kind)
       (let [k (subscription-key request)]
         (update-session! driver s
                          (fn [sess]
                            (-> sess
                                (drop-subscription k)
                                (update :pending-egress dissoc k)
                                (update :pending-inputs
                                        #(into [] (remove (fn [pending]
                                                            (= k (subscription-key pending)))) %))
                                (update :deferred-replies
                                        #(into [] (remove (fn [item]
                                                            (= k (subscription-key item)))) %)))))
         :consumed)

       (and (:halted? sess) (not (stream-peer? peer)) (some? exchange)
            (or (some? peer) (= :subscribe kind)))
       (if terminated?
         :consumed
         (let [reply-agent (when (or (= :http (:transport peer))
                                     (and (= :subscribe kind) (:exchange-lease config)))
                             (holder/make-agent
                               (exchange-agent-config (exchange-config config peer) exchange)))
               request (cond-> request reply-agent (assoc :reply-agent reply-agent))]
           (when reply-agent (holder/step! reply-agent))
           (cond
             (and reply-agent (or (holder/gapped? reply-agent)
                                  (:lapsed? @reply-agent)
                                  (holder/past-bound? reply-agent)))
             :consumed

             (and reply-agent (not (holder/holding? reply-agent)))
             :wait

             (not (can-accept-http-reply? driver s request))
             :wait

             (= :subscribe kind)
             (do (settle-exchange! driver s config
                                   (assoc request :halted-subscribe? true :http/status 200)
                                   latest nil)
                 :consumed)

             :else
             (do (settle-exchange! driver s config
                                   (assoc request :halted-reply? true :http/status 409)
                                   latest nil)
                 :consumed))))

       (:halted? sess)
       :consumed

       (not (holder/granted? agent)) :wait

       (holder/past-bound? agent)
       (do (when (and (nil? peer) exchange) (begin! driver exchange))
           :consumed)

       (not (holder/holding? agent)) :wait

       terminated?
       :consumed

       (and (= :subscribe kind) (not (stream-peer? peer)))
       (do (when exchange (subscribe! driver s request))
           :consumed)

       :else
       (let [reply-agent (when (and (= :http (:transport peer)) exchange)
                           (holder/make-agent
                             (exchange-agent-config (exchange-config config peer) exchange)))
             current-input? (and (= :input kind) (= token (:occurrence latest)))
             request (cond-> request reply-agent (assoc :reply-agent reply-agent))]
         (when reply-agent (holder/step! reply-agent))
         (cond
           (and reply-agent (holder/past-bound? reply-agent)) :consumed
           (and reply-agent (not (holder/holding? reply-agent))) :wait
           (and current-input? (mode2-active? sess))
           (if (and (http-reply-request? request) (not (can-hold-http-input? driver s request)))
             :wait
             (let [max-p (or (:max-pending-inputs config) default-max-pending-inputs)
                   curr-pending (or (:pending-inputs sess) [])]
               (if (>= (count curr-pending) max-p)
                 (record-diagnostic! driver s {:kind :pending-inputs-overflow
                                               :max max-p
                                               :occurrence (:occurrence latest)})
                 (update-session! driver s update :pending-inputs (fnil conj [])
                                  (assoc request
                                         :held-occurrence (:occurrence latest)
                                         :held-custody (:custody-occurrence sess)
                                         :held-reading (:reading @agent))))
               :consumed))
           (and current-input? (not (can-accept-http-reply? driver s request)))
           :wait
           current-input?
           (do (consume! driver s request) :consumed)
           (not (can-accept-http-reply? driver s request))
           :wait
           :else
           (do (settle-exchange! driver s config request latest
                                 (when peer (semantic-snapshot! driver config s latest)))
               :consumed)))))))


(defn- read-messages!
  [driver s]
  (loop []
    (let [term-res (observe-ingress-terminals! driver s)]
      (when-not (= :gapped term-res)
        (let [term-keys (if (set? term-res) term-res #{})
              sess (get-in (driver-state driver) [:sessions s])]
          (when (and sess (not (:unpublished sess)) (not (:running-request sess)))
            (let [r (stream/next (:medium sess) (:cursor sess))]
              (case (:dao.stream/outcome r)
                :dao.stream/ok
                (when (= :consumed (handle! driver s (:dao.stream/value r) term-keys))
                  (update-session! driver s assoc :cursor (:dao.stream/cursor r))
                  (recur))

                :dao.stream/gap
                (do (update-session! driver s assoc :cursor (:dao.stream/cursor r))
                    (forget! driver s)
                    (recur))

                nil))))))))


(defn- tick-subscriptions!
  "On the tick: each subscription's holder observes its grant and any lapse,
   and renews when due; a lapsed or gapped exchange is dropped.  Idle
   subscriptions receive SSE comment keep-alives when `:heartbeat-interval` is
   configured."
  [driver s]
  (let [sess (get-in (driver-state driver) [:sessions s])]
    (observe-subscriptions! driver s)
    (doseq [[_ a] (get-in (driver-state driver) [:sessions s :subs])]
      (holder/renew-if-due! a))
    (when-not (:running-request (get-in (driver-state driver) [:sessions s]))
      (flush-subscriptions! driver s)
      (heartbeat-subscriptions! driver s))
    (when (seq (:subs (get-in (driver-state driver) [:sessions s])))
      (holder/renew-if-due! (:agent sess)))))


(defn- pending-input-expired?
  [config agent pending]
  (let [max-age (:pending-input-max-age config)
        units (:units config)
        held-reading (:held-reading pending)
        current-reading (:reading @agent)]
    (boolean
      (and max-age units (some? held-reading) (some? current-reading)
           (not (neg? (dl/compare-durations
                        units
                        (dl/interval units current-reading held-reading)
                        max-age)))))))


(defn- expire-pending-inputs!
  "Periodically prune expired held pending inputs during Mode 2."
  [driver s]
  (let [{:keys [config sessions]} (driver-state driver)
        sess (get sessions s)
        pending (:pending-inputs sess)]
    (when (and sess (mode2-active? sess) (seq pending))
      (let [agent (:agent sess)
            {expired true alive false}
            (group-by #(pending-input-expired? config agent %) pending)]
        (when (seq expired)
          (update-session! driver s assoc :pending-inputs (vec (or alive [])))
          (record-diagnostic! driver s {:kind :pending-inputs-disposed
                                        :count (count expired)
                                        :reasons (vec (repeat (count expired) :expired))}))))))


(defn session-step!
  [driver s]
  (when-let [sess (get-in (driver-state driver) [:sessions s])]
    (let [agent (:agent sess)]
      (holder/step! agent)
      (when (holder/gapped? agent) (forget! driver s))
      (observe-subscriptions! driver s)
      (flush-begin! driver s)
      (drain-pending-egress! driver s)
      (when (holder/release-pending? agent) (holder/release! agent))
      (when (or (holder/past-bound? agent) (:lapsed? @agent))
        (let [curr (get-in (driver-state driver) [:sessions s])]
          (when (or (seq (:pending-inputs curr)) (mode2-active? curr))
            (dispose-pending! driver s (:pending-inputs curr)
                              (if (holder/past-bound? agent) :past-bound :lapsed))
            (update-session! driver s dissoc :mode2-state :custody-occurrence :exported-vm-in-cursor :pending-inputs))))
      (expire-pending-inputs! driver s)
      (when (:unpublished (get-in (driver-state driver) [:sessions s]))
        (publish! driver s))
      (let [fresh (get-in (driver-state driver) [:sessions s])]
        (when fresh
          (cond
            (not (:running-request fresh)) (read-messages! driver s)
            (holder/past-bound? agent)
            (do (update-session! driver s dissoc :running-request)
                (read-messages! driver s))
            (mode2-active? fresh) nil
            (holder/holding? agent) (consume! driver s nil))))
      (tick-subscriptions! driver s)
      (let [post (get-in (driver-state driver) [:sessions s])]
        (when (and post (:halted? post) (:release-deferred? post)
                   (not (halted-drain-pending? post)))
          (update-session! driver s dissoc :release-deferred?)
          (holder/release! (:agent post))))))
  driver)


(defn driver-step!
  "One pass: begin handler, then every session.  Answers the driver."
  [driver]
  (begin-step! driver)
  (doseq [s (sessions driver)]
    (session-step! driver s))
  driver)


;; -----------------------------------------------------------------------------
;; Mode 2 custody transitions
;; -----------------------------------------------------------------------------

(defn- refresh-custody-lease!
  "Refresh lineage lease observations before any custody transition."
  [driver s sess]
  (let [agent (:agent sess)]
    (holder/step! agent)
    (cond
      (holder/gapped? agent)
      (do (forget! driver s)
          {:ok? false :reason :gapped})

      (or (holder/past-bound? agent)
          (:lapsed? @agent)
          (not (holder/holding? agent)))
      {:ok? false :reason :lease-not-held}

      :else {:ok? true})))


(defn- validate-pending-input
  [config sess pending expected-occ]
  (let [agent (:agent sess)
        reply-agent (:reply-agent pending)
        canonical-occ (get-in pending [:input :dao.star/occurrence])]
    (when reply-agent (holder/step! reply-agent))
    (cond
      (or (not= expected-occ (:token pending))
          (and (some? canonical-occ) (not= expected-occ canonical-occ))
          (and (some? (:held-occurrence pending))
               (not= expected-occ (:held-occurrence pending))))
      {:valid? false :reason :stale-occurrence}

      (and (some? (:held-custody pending))
           (some? (:custody-occurrence sess))
           (not= (:custody-occurrence sess) (:held-custody pending)))
      {:valid? false :reason :custody-mismatch}

      (pending-input-expired? config agent pending)
      {:valid? false :reason :expired}

      (and reply-agent
           (or (holder/past-bound? reply-agent)
               (:lapsed? @reply-agent)
               (holder/gapped? reply-agent)
               (not (holder/holding? reply-agent))))
      {:valid? false :reason :exchange-not-held}

      :else {:valid? true})))


(defn- select-replayable-pending!
  "Revalidate held pending inputs against public occurrence, custody grant,
   lineage lease, expiry, and exchange lifetime. Returns `{:selected item
   :disposed [{:reason r :item i}]}` and records observable diagnostics for
   disposed entries."
  [driver config s sess expected-occ]
  (let [pending (:pending-inputs sess)
        agent (:agent sess)]
    (cond
      (empty? pending) {:selected nil :disposed []}

      (or (holder/past-bound? agent)
          (:lapsed? @agent)
          (holder/gapped? agent)
          (not (holder/holding? agent)))
      (do (dispose-pending! driver s pending :lease-not-held)
          {:selected nil :disposed (mapv (fn [item] {:reason :lease-not-held :item item}) pending)})

      :else
      (loop [remaining (seq pending)
             selected nil
             disposed []]
        (if-let [item (first remaining)]
          (if selected
            (recur (next remaining) selected (conj disposed {:reason :superseded :item item}))
            (let [{:keys [valid? reason]} (validate-pending-input config sess item expected-occ)]
              (if valid?
                (recur (next remaining) item disposed)
                (recur (next remaining) nil (conj disposed {:reason reason :item item})))))
          (do (when (seq disposed)
                (record-diagnostic! driver s
                                    {:kind :pending-inputs-disposed
                                     :count (count disposed)
                                     :reasons (mapv :reason disposed)}))
              {:selected selected :disposed disposed}))))))


(defn begin-export-checked!
  "Enter Mode 2 exporting for lineage `s` only from a verified, published,
   parked state with a freshly observed active lineage lease. Never marks
   `:exporting` if `publish!` fails or `:unpublished` facts remain.
   Returns `{:status :ok ...}` or `{:status :rejected :reason ...}`."
  [driver s k]
  (let [sess (get-in (driver-state driver) [:sessions s])]
    (cond
      (nil? k)
      {:status :rejected :reason :invalid-custody-occurrence :lineage s :driver driver}

      (nil? sess)
      {:status :rejected :reason :missing-session :lineage s :custody-occurrence k :driver driver}

      (= :exporting (:mode2-state sess))
      {:status :rejected :reason :already-exporting :lineage s :custody-occurrence k :driver driver}

      (= :remote (:mode2-state sess))
      {:status :rejected :reason :already-remote :lineage s :custody-occurrence k :driver driver}

      :else
      (let [lease-check (refresh-custody-lease! driver s sess)]
        (cond
          (not (:ok? lease-check))
          {:status :rejected :reason (:reason lease-check) :lineage s :custody-occurrence k :driver driver}

          (or (:running-request sess)
              (get-in sess [:result :yielded?])
              (machine-yielded? (:machine sess)))
          {:status :rejected :reason :not-parked :lineage s :custody-occurrence k :driver driver}

          :else
          (do
            (when (:unpublished sess) (publish! driver s))
            (let [fresh (get-in (driver-state driver) [:sessions s])]
              (cond
                (nil? fresh)
                {:status :rejected :reason :missing-session :lineage s :custody-occurrence k :driver driver}

                (:unpublished fresh)
                {:status :rejected :reason :unpublished-facts-remain :lineage s :custody-occurrence k :driver driver}

                (not (:ok? (refresh-custody-lease! driver s fresh)))
                {:status :rejected :reason :lease-not-held :lineage s :custody-occurrence k :driver driver}

                (not (session-parked? fresh))
                {:status :rejected :reason :not-parked :lineage s :custody-occurrence k :driver driver}

                :else
                (let [cur-res (stream/cursor (:vm-in fresh) stream/anchor-newest)]
                  (update-session! driver s assoc
                                   :mode2-state :exporting
                                   :custody-occurrence k
                                   :exported-vm-in-cursor (when (ok? cur-res) (:dao.stream/cursor cur-res))
                                   :pending-inputs (or (:pending-inputs fresh) []))
                  {:status :ok :lineage s :custody-occurrence k
                   :occurrence (get-in fresh [:latest :occurrence]) :driver driver})))))))))


(defn begin-export!
  "Enter Mode 2 exporting for lineage `s`: flush pending publication, record
   custody occurrence `k`, and hold matching routed inputs in `:pending-inputs`
   without resuming the Mode 1 VM. Preserves driver return compatibility while
   enforcing publication fencing via `begin-export-checked!`."
  [driver s k]
  (begin-export-checked! driver s k)
  driver)


(defn mark-remote!
  "Mark lineage `s` as remotely held under custody occurrence `k` after
   refreshing the lineage lease."
  [driver s k]
  (when-let [sess (get-in (driver-state driver) [:sessions s])]
    (let [lease-check (refresh-custody-lease! driver s sess)]
      (if (and (:ok? lease-check)
               (some? k)
               (= :exporting (:mode2-state sess))
               (= k (:custody-occurrence sess))
               (nil? (:unpublished sess)))
        (update-session! driver s assoc
                         :mode2-state :remote
                         :custody-occurrence k)
        (record-diagnostic! driver s {:kind :mark-remote-rejected
                                      :reason (cond
                                                (not (:ok? lease-check)) (:reason lease-check)
                                                (not= :exporting (:mode2-state sess)) :not-exporting
                                                (not= k (:custody-occurrence sess)) :custody-mismatch
                                                (:unpublished sess) :unpublished-facts-remain
                                                :else :invalid-custody-occurrence)}))))
  driver)


(defn cancel-export-checked!
  "Restore ordinary Mode 1 dispatch for `s` ONLY from `:exporting` (never
   `:remote`) with matching non-nil custody identity `k` and an active lineage
   lease. Revalidates held pending inputs against the unchanged public
   occurrence and replays at most one valid held input if parked."
  [driver s k]
  (let [sess (get-in (driver-state driver) [:sessions s])]
    (cond
      (nil? sess)
      {:status :rejected :reason :missing-session :lineage s :custody-occurrence k :driver driver}

      (nil? k)
      (do (record-diagnostic! driver s {:kind :cancel-export-rejected :reason :invalid-custody-occurrence})
          {:status :rejected :reason :invalid-custody-occurrence :lineage s :driver driver})

      (= :remote (:mode2-state sess))
      (do (record-diagnostic! driver s {:kind :cancel-export-rejected :reason :already-remote})
          {:status :rejected :reason :already-remote :lineage s :custody-occurrence k :driver driver})

      (not= :exporting (:mode2-state sess))
      (do (record-diagnostic! driver s {:kind :cancel-export-rejected :reason :not-exporting})
          {:status :rejected :reason :not-exporting :lineage s :custody-occurrence k :driver driver})

      (not= k (:custody-occurrence sess))
      (do (record-diagnostic! driver s {:kind :cancel-export-rejected
                                        :reason :custody-mismatch
                                        :expected (:custody-occurrence sess)
                                        :actual k})
          {:status :rejected :reason :custody-mismatch :lineage s :custody-occurrence k :driver driver})

      :else
      (let [lease-check (refresh-custody-lease! driver s sess)
            term-res (when (:ok? lease-check) (observe-ingress-terminals! driver s))]
        (cond
          (not (:ok? lease-check))
          (do (record-diagnostic! driver s {:kind :cancel-export-rejected :reason (:reason lease-check)})
              {:status :rejected :reason (:reason lease-check) :lineage s :custody-occurrence k :driver driver})

          (= :gapped term-res)
          (do (record-diagnostic! driver s {:kind :cancel-export-rejected :reason :gapped})
              {:status :rejected :reason :gapped :lineage s :custody-occurrence k :driver driver})

          :else
          (let [{:keys [config sessions]} (driver-state driver)
                fresh-sess (get sessions s)
                expected (get-in fresh-sess [:latest :occurrence])
                {:keys [selected disposed]} (select-replayable-pending! driver config s fresh-sess expected)
                superseded (mapv :item (filter #(= :superseded (:reason %)) disposed))]
            (update-session! driver s
                             (fn [x]
                               (-> x
                                   (dissoc :mode2-state :custody-occurrence :exported-vm-in-cursor :pending-inputs)
                                   (cond-> (and selected (seq superseded))
                                     (assoc :staged-superseded superseded)))))
            (let [fresh (get-in (driver-state driver) [:sessions s])]
              (when (and selected (session-parked? fresh) (holder/holding? (:agent fresh)))
                (consume! driver s selected)))
            {:status :ok :lineage s :custody-occurrence k :occurrence expected :driver driver}))))))


(defn cancel-export!
  "Restore ordinary Mode 1 dispatch for `s` after a refused handoff.
   Fenced to `:exporting` only (never `:remote`), requires an explicit non-nil
   custody identity `k` and an active lease. The 2-arity form fails closed
   (`:invalid-custody-occurrence`) rather than deriving `k` from session state."
  ([driver s]
   (cancel-export-checked! driver s nil)
   driver)
  ([driver s k]
   (cancel-export-checked! driver s k)
   driver))


(defn admit-successor!
  "Admit a returning Mode 2 successor for `s`:
   1. Refresh lineage lease unconditionally and verify `:remote` Mode 2 custody
      with matching non-nil `:custody-occurrence`, authoritative `:custody-proof`
      (fail closed without verifier; anti-replay across driver), and exactly
      one verified, parked, session-stream-bound continuation (`:machine` XOR
      `:result`).
   2. Validate consumption fact grammar (`facts/fact-kind` == `:consumption`)
      and global occurrence freshness (`:seen-occurrences` across all lineages,
      including retired sessions) BEFORE appending to `:facts`.
   3. Append the authoritative consumption fact `(facts/consumption s
      successor-token expected)` to `:facts` BEFORE mutating `:latest` or
      projecting to peers.
   4. Atomically install `:latest`, `:seen-occurrences`, `:used-custody-grants`,
      and the single active continuation BEFORE any fallible diagnostics or
      peer projection.
   5. Never silently relabel held inputs whose token was the already-consumed
      pre-export occurrence: dispose them with `:stale-occurrence` and answer
      live reply peers/exchanges with `:stale-head` (HTTP 409 / stream resync)."
  [driver s {:keys [successor-token model result machine custody-occurrence custody-proof]}]
  (let [d0 (driver-state driver)
        sess0 (get-in d0 [:sessions s])]
    (when sess0
      (let [lease-check (refresh-custody-lease! driver s sess0)
            term-res (when (:ok? lease-check) (observe-ingress-terminals! driver s))
            d (driver-state driver)
            sess (get-in d [:sessions s])
            config (:config d)
            agent (:agent sess)
            expected (get-in sess [:latest :occurrence])
            fact (facts/consumption s successor-token expected)
            proof-check (validate-custody-proof config s custody-occurrence
                                                (:used-custody-grants d) custody-proof)
            cont-check (validate-handoff-continuation sess {:machine machine :result result})]
        (cond
          (not (:ok? lease-check))
          (record-diagnostic! driver s {:kind :admit-successor-rejected :reason (:reason lease-check)})

          (= :gapped term-res)
          (record-diagnostic! driver s {:kind :admit-successor-rejected :reason :gapped})

          (nil? (:mode2-state sess))
          (record-diagnostic! driver s {:kind :admit-successor-rejected :reason :not-in-mode2})

          (not= :remote (:mode2-state sess))
          (record-diagnostic! driver s {:kind :admit-successor-rejected :reason :not-remote})

          (:unpublished sess)
          (record-diagnostic! driver s {:kind :admit-successor-rejected :reason :unpublished-facts-remain})

          (nil? custody-occurrence)
          (record-diagnostic! driver s {:kind :admit-successor-rejected :reason :missing-custody-occurrence})

          (not= custody-occurrence (:custody-occurrence sess))
          (record-diagnostic! driver s {:kind :admit-successor-rejected
                                        :reason :custody-mismatch
                                        :expected (:custody-occurrence sess)
                                        :actual custody-occurrence})

          (not (:ok? proof-check))
          (record-diagnostic! driver s {:kind :admit-successor-rejected :reason (:reason proof-check)})

          (nil? (:step-budget config))
          (record-diagnostic! driver s {:kind :admit-successor-rejected :reason :missing-step-budget})

          (not (:ok? cont-check))
          (record-diagnostic! driver s {:kind :admit-successor-rejected :reason (:reason cont-check)})

          (not= :consumption (facts/fact-kind fact))
          (record-diagnostic! driver s {:kind :admit-successor-rejected :reason :invalid-successor-token})

          (not (:history-reconciled? d))
          (record-diagnostic! driver s {:kind :admit-successor-rejected :reason :unreconciled-history})

          (contains? (:seen-occurrences d) successor-token)
          (record-diagnostic! driver s {:kind :admit-successor-rejected :reason :reused-successor-token})

          :else
          (let [append-res (stream/append! (:facts config) fact)]
            (if-not (ok? append-res)
              (record-diagnostic! driver s {:kind :admit-successor-rejected
                                            :reason :facts-append-failed
                                            :outcome append-res})
              (let [next-latest {:occurrence successor-token :model model}]
                ;; Commit authoritative state atomically BEFORE any diagnostics or peer projection
                (update-driver! driver
                                (fn [st]
                                  (-> st
                                      (update :seen-occurrences (fnil conj #{}) successor-token)
                                      (update :used-custody-grants (fnil conj #{}) (:dao.lease/lease custody-proof))
                                      (update-in [:sessions s]
                                                 (fn [x]
                                                   (-> x
                                                       (dissoc :mode2-state :custody-occurrence :exported-vm-in-cursor :pending-inputs :rejected-snapshot-occ)
                                                       (assoc :latest next-latest)
                                                       (cond-> (some? machine) (-> (assoc :machine machine) (dissoc :result)))
                                                       (cond-> (and (nil? machine) (some? result)) (-> (assoc :result result) (dissoc :machine)))))))))
                (let [{:keys [selected disposed]} (select-replayable-pending! driver config s sess successor-token)
                      snapshot (semantic-snapshot! driver config s next-latest)]
                  (observe-subscriptions! driver s)
                  (when (and (not= :gapped (observe-ingress-terminals! driver s))
                             (holder/holding? agent))
                    (deliver-stream-peers! driver s config snapshot)
                    (when (and (not= :gapped (observe-ingress-terminals! driver s))
                               (holder/holding? agent))
                      (patch! driver s snapshot)
                      (when (and (not= :gapped (observe-ingress-terminals! driver s))
                                 (holder/holding? agent))
                        (holder/renew! agent))))
                  (doseq [{:keys [reason item]} disposed
                          :when (= :stale-occurrence reason)
                          :when (or (:exchange item) (stream-peer? (:peer item)))]
                    (settle-exchange! driver s config (assoc item :stale? true) next-latest snapshot))
                  (when selected
                    (let [fresh (get-in (driver-state driver) [:sessions s])]
                      (when (and (session-parked? fresh) (holder/holding? (:agent fresh)))
                        (consume! driver s selected))))))))))))
  driver)
