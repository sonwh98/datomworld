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
            [yin.vm.ucf.holder.kernel :as holder-kernel]))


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
  [{:keys [program project-fn begin-fn peers snapshot-fn step-budget heartbeat-interval units]
    :as config}]
  (when-not (and (map? program)
                 (or (nil? project-fn) (fn? project-fn))
                 (or (nil? begin-fn) (fn? begin-fn))
                 (or (nil? snapshot-fn) (fn? snapshot-fn))
                 (or (nil? peers) (sequential? peers))
                 (every? #(and (map? %) (some? (:peer/id %)) (some? (:egress %))
                               (fn? (:project-fn %))
                               (contains? #{nil :stream :http} (:transport %)))
                         peers)
                 (= (count peers) (count (set (map :peer/id peers)))))
    (throw (ex-info "invalid driver program or projection configuration" {:refused :config})))
  (when (and (some? step-budget) (not (and (integer? step-budget) (pos? step-budget))))
    (throw (ex-info "step-budget must be a positive integer" {:step-budget step-budget})))
  (when (some? heartbeat-interval)
    (when-not (and (dl/duration? heartbeat-interval)
                   (contains? units (first (keys heartbeat-interval))))
      (throw (ex-info "heartbeat-interval must be a duration in :units"
                      {:refused :heartbeat-interval :heartbeat-interval heartbeat-interval :units units}))))
  (lease/check-facts-declaration! (:facts-declaration config))
  (state-medium {:config config
                 :peers (into {} (map (juxt :peer/id identity)) peers)
                 :begin-cursor (lease/oldest-cursor (:begin config))
                 :sessions {}}))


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


(defn retire!
  "Retire the parked record of lineage `s`: the VM result and its media handles.
   The reclaim procedure of the lineage lease; facts are never touched."
  [driver s]
  (update-driver! driver update :sessions dissoc s)
  driver)


;; -----------------------------------------------------------------------------
;; Effects out
;; -----------------------------------------------------------------------------

(defn- emit!
  [config effects]
  (doseq [e effects]
    (stream/append! (:egress config) e)))


(defn- head
  [x type]
  {:http/exchange x :http/effect :http/head :http/status 200
   :http/headers {"content-type" type "cache-control" "no-cache"}})


(defn- chunk-fx
  [x body]
  {:http/exchange x :http/effect :http/chunk :http/body body})


(defn- end
  [x]
  {:http/exchange x :http/effect :http/end})


(defn- semantic-snapshot
  [config lineage {:keys [occurrence model]}]
  (when (seq (:peers config))
    (let [project (:snapshot-fn config)
          value (if project (project lineage occurrence model) model)]
      (when (map? value)
        (:snapshot (ui/snapshot (assoc value :dao.star/lineage lineage
                                       :dao.star/occurrence occurrence)))))))


(defn- projection
  [config peer {:keys [occurrence model]} snapshot]
  (if peer
    (when snapshot ((:project-fn peer) snapshot))
    (when-let [project (:project-fn config)] (project occurrence model))))


(defn- stream-peer?
  [peer]
  (and peer (not= :http (:transport peer))))


(defn- answer!
  "Reply on the selected HTTP exchange or re-project directly to a stream peer."
  [config {:keys [peer exchange]} current snapshot]
  (if (stream-peer? peer)
    (when snapshot
      (stream/append! (:egress peer) ((:project-fn peer) snapshot)))
    (when exchange
      (when-let [payload (projection config peer current snapshot)]
        (emit! (or peer config) [(head exchange "text/event-stream")
                                 (chunk-fx exchange payload)
                                 (end exchange)])))))


(defn- subscription-key
  [{:keys [exchange peer/id]}]
  (if id [id exchange] exchange))


(defn- subscription-route
  [sess k]
  (get-in sess [:sub-routes k] {:exchange k}))


(defn- drop-subscription
  [sess k]
  (-> sess
      (update :subs dissoc k)
      (update :sub-routes dissoc k)
      (update :sub-staged disj k)
      (update :sub-last-write dissoc k)))


(defn- update-session!
  [driver s f & args]
  (update-driver! driver (fn [d]
                           (if (contains? (:sessions d) s)
                             (apply update-in d [:sessions s] f args)
                             d))))


(def ^:private sse-heartbeat ":\n\n")


(defn- patch!
  "Patch each open subscription whose exchange holder is holding. The caller
   has observed the holders' state for this pass and checked the lineage's."
  [driver s snapshot]
  (let [{:keys [config sessions]} (driver-state driver)
        sess (get sessions s)]
    (doseq [[k agent] (:subs sess)
            :when (and (not (contains? (:sub-staged sess) k))
                       (holder/holding? agent))
            :let [{:keys [peer exchange]} (subscription-route sess k)]]
      (when-let [payload (projection config peer (:latest sess) snapshot)]
        (emit! (or peer config) [(chunk-fx exchange payload)])
        (when-let [reading (:reading @agent)]
          (update-session! driver s assoc-in [:sub-last-write k] reading))))))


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


(defn- forget!
  "A gap on a medium the session reads: forget every subscription and renew
   nothing from then on.  The lineage's holder is marked gapped, so it renews
   no lease; the leases lapse by silence."
  [driver s]
  (when-let [sess (get-in (driver-state driver) [:sessions s])]
    (swap! (:agent sess) assoc :gapped? true)
    (update-session! driver s assoc :subs {} :sub-routes {} :sub-staged #{} :sub-last-write {})))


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
      (update-driver! driver assoc-in [:sessions s]
                      {:lineage s :medium medium :cursor (lease/oldest-cursor medium)
                       :vm-in in :vm-out out :out-cursor cursor :result result
                       :latest {:occurrence s :model model} :subs {} :sub-routes {} :sub-staged #{} :sub-last-write {}
                       :begin-pending x
                       :agent (holder/make-agent (lineage-agent-config config s))}))))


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
   holder is holding; drop it if the lease is already past its bound."
  [driver s]
  (let [{:keys [config sessions]} (driver-state driver)
        sess (get sessions s)
        x (:begin-pending sess)]
    (when x
      (cond
        (holder/past-bound? (:agent sess)) (update-session! driver s dissoc :begin-pending)
        (holder/holding? (:agent sess))
        (do (update-session! driver s dissoc :begin-pending)
            (when-let [begin-fn (:begin-fn config)]
              (emit! config [(head x "text/html")
                             (chunk-fx x (begin-fn s))
                             (end x)])))))))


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
        {:keys [successor predecessor model request halted?]} (:unpublished sess)
        agent (:agent sess)]
    (when (and sess (:unpublished sess))
      (cond
        (holder/past-bound? agent)
        (update-session! driver s dissoc :unpublished)

        (not (holder/holding? agent)) nil

        :else
        (let [fact (if halted?
                     (facts/ended s :halted)
                     (facts/consumption s successor predecessor))]
          (when (ok? (stream/append! (:facts config) fact))
            (update-session! driver s
                             (fn [x]
                               (-> x
                                   (dissoc :unpublished)
                                   (cond-> (not halted?)
                                     (assoc :latest {:occurrence successor :model model})))))
            (let [current {:occurrence (if halted? predecessor successor) :model model}
                  snapshot (when-not halted? (semantic-snapshot config s current))
                  peer (:peer request)
                  reply-agent (:reply-agent request)]
              (when-not halted? (observe-subscriptions! driver s))
              (when reply-agent (holder/step! reply-agent))
              (when (and (:exchange request)
                         (not (stream-peer? peer))
                         (or (nil? peer) (holder/holding? agent))
                         (or (nil? reply-agent) (holder/holding? reply-agent)))
                (if (and peer halted?)
                  (let [exchange (:exchange request)]
                    (emit! peer [(head exchange "text/event-stream") (end exchange)]))
                  (answer! config request current snapshot)))
              (if halted?
                (holder/release! agent)
                (when (holder/holding? agent)
                  (when snapshot
                    (doseq [sink (:peers config) :when (stream-peer? sink)]
                      (stream/append! (:egress sink) ((:project-fn sink) snapshot))))
                  (patch! driver s snapshot)
                  (holder/renew! agent))))))))))


(defn- consume!
  "Resume one input. Keep its exchange with the VM across budget yields,
   then stage and publish the transition once the VM parks or halts."
  [driver s m]
  (let [{:keys [config sessions]} (driver-state driver)
        sess (get sessions s)
        request (or m (:running-request sess))]
    (when m
      (stream/append! (:vm-in sess)
                      (or (:input m) {:signals (signals/decode (:event m))})))
    (let [result (await/resume (:result sess) (select-keys config [:step-budget]))]
      (if (:yielded? result)
        (update-session! driver s assoc :result result :running-request request)
        (let [{:keys [cursor model emitted? gap?]} (last-model (:vm-out sess) (:out-cursor sess))]
          (update-session! driver s
                           (fn [x]
                             (-> x
                                 (dissoc :running-request)
                                 (assoc :result result :out-cursor cursor
                                        :unpublished
                                        {:successor (when (:blocked? result) (str (random-uuid)))
                                         :predecessor (get-in sess [:latest :occurrence])
                                         :model (if emitted? model (get-in sess [:latest :model]))
                                         :request request
                                         :halted? (not (:blocked? result))}))))
          (when gap? (forget! driver s))
          (publish! driver s))))))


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


(defn- flush-subscriptions!
  "Project the current occurrence to each staged subscription whose exchange
   holder is now holding."
  [driver s]
  (let [{:keys [config sessions]} (driver-state driver)
        {:keys [latest agent sub-staged subs] :as sess} (get sessions s)]
    (when (and (seq sub-staged) (holder/holding? agent))
      (let [snapshot (semantic-snapshot config s latest)]
        (doseq [k sub-staged
                :let [a (get subs k)]
                :when (and a (holder/holding? a))
                :let [{:keys [peer exchange]} (subscription-route sess k)]]
          (when-let [payload (projection config peer latest snapshot)]
            (let [reading (:reading @a)]
              (update-session! driver s
                               (fn [sess]
                                 (cond-> (update sess :sub-staged disj k)
                                   (some? reading) (assoc-in [:sub-last-write k] reading))))
              (emit! (or peer config) [(head exchange "text/event-stream")
                                       (chunk-fx exchange payload)]))))))))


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
            (emit! (or peer config) [(chunk-fx exchange sse-heartbeat)])
            (update-session! driver s assoc-in [:sub-last-write k] reading)))))))


(defn- normalize-request
  [s m]
  (let [invocation (if (contains? m :dao.star/input) m (:event m))]
    (if (and (map? invocation) (contains? invocation :dao.star/input))
      (when-let [input (:input (ui/invocation invocation))]
        (when (= s (:dao.star/lineage input))
          (assoc m :kind :input :token (:dao.star/occurrence input) :input input)))
      m)))


(defn- handle!
  "Read a routed request from the session's single ordered ingress. A canonical
   invocation can arrive directly or as :event in a routed :input request.
   :peer/id selects the reply adapter for :input, :subscribe and :stale."
  [driver s message]
  (let [{:keys [config peers sessions]} (driver-state driver)
        {:keys [agent latest] :as sess} (get sessions s)
        {:keys [kind token exchange peer/id] :as m} (normalize-request s message)
        peer (get peers id)
        request (assoc m :peer peer)]
    (cond
      (or (nil? m) (and (some? id) (nil? peer))) :consumed

      (= :terminal kind)
      (let [k (subscription-key request)]
        (update-session! driver s
                         (fn [sess]
                           (-> sess
                               (drop-subscription k)
                               (update :pending-inputs
                                       #(into [] (remove (fn [pending]
                                                           (= k (subscription-key pending)))) %)))))
        :consumed)

      (not (holder/granted? agent)) :wait

      (holder/past-bound? agent)
      (do (when (and (nil? peer) exchange) (begin! driver exchange))
          :consumed)

      (not (holder/holding? agent)) :wait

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
          (and current-input? (contains? #{:exporting :remote} (:mode2-state sess)))
          (do (update-session! driver s update :pending-inputs (fnil conj []) request)
              :consumed)
          current-input?
          (do (consume! driver s request) :consumed)
          :else
          (do (answer! config request latest (when peer (semantic-snapshot config s latest)))
              :consumed))))))


(defn- read-messages!
  [driver s]
  (loop []
    (let [sess (get-in (driver-state driver) [:sessions s])]
      (when (and sess (not (:unpublished sess)) (not (:running-request sess)))
        (let [r (stream/next (:medium sess) (:cursor sess))]
          (case (:dao.stream/outcome r)
            :dao.stream/ok
            (when (= :consumed (handle! driver s (:dao.stream/value r)))
              (update-session! driver s assoc :cursor (:dao.stream/cursor r))
              (recur))

            :dao.stream/gap
            (do (update-session! driver s assoc :cursor (:dao.stream/cursor r))
                (forget! driver s)
                (recur))

            nil))))))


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


(defn session-step!
  [driver s]
  (when-let [sess (get-in (driver-state driver) [:sessions s])]
    (let [agent (:agent sess)]
      (holder/step! agent)
      (when (holder/gapped? agent) (forget! driver s))
      (observe-subscriptions! driver s)
      (flush-begin! driver s)
      (when (holder/release-pending? agent) (holder/release! agent))
      (when (:unpublished sess) (publish! driver s))
      (cond
        (not (:running-request sess)) (read-messages! driver s)
        (holder/past-bound? agent)
        (do (update-session! driver s dissoc :running-request)
            (read-messages! driver s))
        (holder/holding? agent) (consume! driver s nil))
      (tick-subscriptions! driver s)))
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

(defn begin-export!
  "Enter Mode 2 exporting for lineage `s`: flush pending publication, record
   custody occurrence `k`, and hold matching routed inputs in `:pending-inputs`
   without resuming the Mode 1 VM."
  [driver s k]
  (when-let [sess (get-in (driver-state driver) [:sessions s])]
    (when (:unpublished sess) (publish! driver s))
    (update-session! driver s assoc
                     :mode2-state :exporting
                     :custody-occurrence k
                     :pending-inputs (or (:pending-inputs sess) [])))
  driver)


(defn mark-remote!
  "Mark lineage `s` as remotely held under custody occurrence `k`."
  [driver s k]
  (update-session! driver s assoc
                   :mode2-state :remote
                   :custody-occurrence k)
  driver)


(defn cancel-export!
  "Restore ordinary Mode 1 dispatch for `s` after a refused handoff."
  [driver s]
  (update-session! driver s dissoc :mode2-state :custody-occurrence)
  driver)


(defn admit-successor!
  "Admit a returning Mode 2 successor for `s`: install fresh public token
   `successor-token`, updated `model`, and optional `result`/`machine`; publish
   the projection; and deliver at most one held pending input matching the token
   whose exchange has not closed."
  [driver s {:keys [successor-token model result machine]}]
  (when-let [sess (get-in (driver-state driver) [:sessions s])]
    (let [{:keys [config]} (driver-state driver)
          pending (:pending-inputs sess)
          expected (get-in sess [:latest :occurrence])
          matching (first (filter #(= expected (:token %)) pending))]
      (update-session! driver s
                       (fn [x]
                         (-> x
                             (dissoc :mode2-state :custody-occurrence :pending-inputs)
                             (assoc :latest {:occurrence successor-token :model model})
                             (cond-> (some? result) (assoc :result result))
                             (cond-> (some? machine) (assoc :machine machine)))))
      (when (holder/holding? (:agent sess))
        (observe-subscriptions! driver s)
        (patch! driver s nil))
      (when matching
        (if-let [m (or machine (:machine sess))]
          (do (stream/append! (:vm-in sess) (:event matching))
              (update-session! driver s assoc :machine (holder-kernel/run m nil)))
          (consume! driver s (assoc matching :token successor-token))))))
  driver)
