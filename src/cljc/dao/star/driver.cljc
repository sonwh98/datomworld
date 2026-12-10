(ns dao.star.driver
  "The dao.star Mode 1 driver (docs/design/dao.star.md, Flow and Liveness).

   Per session the driver parks a real `yin.vm` continuation through
   `dao.await`: one VM per session, whose program is pure sequential logic
   reading its input medium (`in`) and emitting model values on its view medium
   (`out`).  The driver does all the I/O.  It reads the session's routed
   inputs with its own cursor, steps the parked continuation, drains the view
   medium for the new model, mints the successor occurrence, appends the
   consumption fact, and only after that append answers `ok` projects the
   model to the egress medium.  The program never appends an effect.

   Projection is the composition's pure `(project-fn occurrence-id model)`,
   answering the complete SSE wire text; the root begin page is a separate
   `(begin-fn lineage)`.  Subscribe and stale requests re-project the stored
   latest `{:occurrence O :model m}` without resuming the VM.

   The driver observes its grants before it consumes or projects, renews the
   lineage lease on each consumed input and on its tick while a subscription is
   open, stops at its bound (an input arriving then is handled as begin), and
   releases on halt."
  (:require [dao.await :as await]
            [dao.lease :as dl]
            [dao.star.facts :as facts]
            [dao.star.lease :as lease]
            [dao.star.signals :as signals]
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


(defn make-driver
  "Assemble the driver.  Config:
     :facts :egress :begin     media handles (the session-facts writer, the
                               egress writer, the begin handler's medium)
     :tick                     the drivers' tick stream (handle)
     :lineage-lease            the lineage-lease medium (handle, read for grants)
     :exchange-lease           the exchange-lease medium (handle, read for grants)
     :program                  a `dao.await` process reading `in`, writing `out`
     :project-fn :begin-fn     the composition's projections
     :units :lineage-renewal-interval :exchange-renewal-interval
     :heartbeat-interval       optional duration for SSE comment keep-alives
                               (`:\n\n`) on idle subscriptions
     :step-budget              optional positive CESK transition budget per resume
     :session-capacity         declared capacity of each session medium
     :facts-declaration        the session-facts medium's declaration; refused
                               (`:refused :session-facts`) unless
                               `:retention :complete`
     :lease-capacity           declared capacity of the lease media"
  [{:keys [program project-fn begin-fn step-budget heartbeat-interval units] :as config}]
  (when-not (and (map? program) (fn? project-fn) (fn? begin-fn))
    (throw (ex-info "the driver needs :program, :project-fn and :begin-fn"
                    {:refused :config})))
  (when (and (some? step-budget) (not (and (integer? step-budget) (pos? step-budget))))
    (throw (ex-info "step-budget must be a positive integer" {:step-budget step-budget})))
  (when (some? heartbeat-interval)
    (when-not (and (dl/duration? heartbeat-interval)
                   (contains? units (first (keys heartbeat-interval))))
      (throw (ex-info "heartbeat-interval must be a duration in :units"
                      {:refused :heartbeat-interval :heartbeat-interval heartbeat-interval :units units}))))
  (lease/check-facts-declaration! (:facts-declaration config))
  (atom {:config config
         :begin-cursor (lease/oldest-cursor (:begin config))
         :sessions {}}))


(defn session-medium
  "The routed-input medium of lineage `s`, or nil: the router's forward target."
  [driver s]
  (get-in @driver [:sessions s :medium]))


(defn sessions
  [driver]
  (set (keys (:sessions @driver))))


(defn latest
  "The session's stored latest `{:occurrence O :model m}`, or nil."
  [driver s]
  (get-in @driver [:sessions s :latest]))


(defn subscriptions
  "The exchange ids the session currently holds open as subscriptions."
  [driver s]
  (set (keys (get-in @driver [:sessions s :subs]))))


(defn lineage-agent
  [driver s]
  (get-in @driver [:sessions s :agent]))


(defn retire!
  "Retire the parked record of lineage `s`: the VM result and its media handles.
   The reclaim procedure of the lineage lease; facts are never touched."
  [driver s]
  (swap! driver update :sessions dissoc s)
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


(defn- answer!
  "Head, one SSE projection, end: the reply to a one-shot exchange."
  [config x occurrence model]
  (emit! config [(head x "text/event-stream")
                 (chunk-fx x ((:project-fn config) occurrence model))
                 (end x)]))


(defn- update-session!
  [driver s f & args]
  (swap! driver (fn [d]
                  (if (contains? (:sessions d) s)
                    (apply update-in d [:sessions s] f args)
                    d))))


(def ^:private sse-heartbeat ":\n\n")


(defn- patch!
  "Patch every open subscription whose exchange holder is holding.  The caller
   has observed the holders' state for this pass and checked the lineage's."
  [driver s]
  (let [{:keys [config]} @driver
        sess (get-in @driver [:sessions s])
        {:keys [occurrence model]} (:latest sess)]
    (doseq [[x a] (:subs sess)
            :when (and (not (contains? (:sub-staged sess) x))
                       (lease/holding? a))]
      (emit! config [(chunk-fx x ((:project-fn config) occurrence model))])
      (when-let [reading (:reading @a)]
        (update-session! driver s assoc-in [:sub-last-write x] reading)))))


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
  (when-let [sess (get-in @driver [:sessions s])]
    (swap! (:agent sess) assoc :gapped? true)
    (update-session! driver s assoc :subs {} :sub-staged #{} :sub-last-write {})))


(defn- begin!
  "Begin a lineage for exchange `x`: a fresh session with its own VM, the root
   fact appended before anything is answered.  The begin page itself is staged
   until the lineage grant has been observed (`flush-begin!`).  A root fact that
   is not accepted starts nothing and answers nothing; the exchange lapses by
   silence."
  [driver x]
  (let [{:keys [program facts] :as config} (:config @driver)
        s (str (random-uuid))
        in (new-ring (:session-capacity config))
        out (new-ring (:session-capacity config))
        medium (new-ring (:session-capacity config))
        result (await/run (update program :env merge {'in in 'out out}))
        {:keys [cursor model]} (last-model out (lease/oldest-cursor out))]
    (when (ok? (stream/append! facts (facts/root s)))
      (swap! driver assoc-in [:sessions s]
             {:lineage s :medium medium :cursor (lease/oldest-cursor medium)
              :vm-in in :vm-out out :out-cursor cursor :result result
              :latest {:occurrence s :model model} :subs {} :sub-staged #{} :sub-last-write {}
              :begin-pending x
              :agent (lease/make-agent (lineage-agent-config config s))}))))


(defn begin-step!
  "Read the begin medium to `blocked`, beginning a lineage per message.  A gap
   on it loses begin requests; every session forgets its subscriptions."
  [driver]
  (let [{:keys [config begin-cursor]} @driver
        r (lease/drain (:begin config) begin-cursor)]
    (swap! driver assoc :begin-cursor (:cursor r))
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
  (let [{:keys [config]} @driver
        sess (get-in @driver [:sessions s])
        x (:begin-pending sess)]
    (when x
      (cond
        (lease/past-bound? (:agent sess)) (update-session! driver s dissoc :begin-pending)
        (lease/holding? (:agent sess))
        (do (update-session! driver s dissoc :begin-pending)
            (emit! config [(head x "text/html")
                           (chunk-fx x ((:begin-fn config) s))
                           (end x)]))))))


(defn- observe-subscriptions!
  "Observe every subscription holder's state against this pass's ticks before
   anything is projected to it.  A gap on an exchange holder's cursor is a gap
   the session reads: every subscription is forgotten and nothing renews.  A
   lapsed holder, or one past its bound, drops its subscription."
  [driver s]
  (doseq [[x a] (get-in @driver [:sessions s :subs])]
    (lease/step! a)
    (cond
      (lease/gapped? a) (forget! driver s)
      (or (:lapsed? @a) (lease/past-bound? a))
      (update-session! driver s (fn [y] (-> y (update :subs dissoc x) (update :sub-staged disj x) (update :sub-last-write dissoc x)))))))


(defn- publish!
  "Append the pending transition's fact; only when it answers `ok` does the new
   occurrence become the latest and any UI carrying its id get projected.  The
   holder's tenure is rechecked first, fail closed: a holder past its bound or
   lapsed drops the staged transition (its exchange is left to lapse and the
   requester sees silence); a holder not holding for any other reason (a gap)
   keeps it staged and publishes nothing."
  [driver s]
  (let [{:keys [config]} @driver
        sess (get-in @driver [:sessions s])
        {:keys [successor predecessor model exchange halted?]} (:unpublished sess)
        agent (:agent sess)]
    (when (and sess (:unpublished sess))
      (cond
        (lease/past-bound? agent)
        (update-session! driver s dissoc :unpublished)

        (not (lease/holding? agent)) nil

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
            (let [occ (if halted? predecessor successor)]
              (answer! config exchange occ model)
              (when-not halted?
                (observe-subscriptions! driver s)
                (patch! driver s))
              (if halted?
                (lease/release! agent)
                (lease/renew! agent)))))))))


(defn- consume!
  "Resume one input. Keep its exchange with the VM across budget yields,
   then stage and publish the transition once the VM parks or halts."
  [driver s m]
  (let [{:keys [config]} @driver
        sess (get-in @driver [:sessions s])
        exchange (if m (:exchange m) (:running-exchange sess))]
    (when m
      (stream/append! (:vm-in sess) {:signals (signals/decode (:event m))}))
    (let [result (await/resume (:result sess) (select-keys config [:step-budget]))]
      (if (:yielded? result)
        (update-session! driver s assoc :result result :running-exchange exchange)
        (let [{:keys [cursor model emitted? gap?]} (last-model (:vm-out sess) (:out-cursor sess))]
          (update-session! driver s
                           (fn [x]
                             (-> x
                                 (dissoc :running-exchange)
                                 (assoc :result result :out-cursor cursor
                                        :unpublished
                                        {:successor (when (:blocked? result) (str (random-uuid)))
                                         :predecessor (get-in sess [:latest :occurrence])
                                         :model (if emitted? model (get-in sess [:latest :model]))
                                         :exchange exchange
                                         :halted? (not (:blocked? result))}))))
          (when gap? (forget! driver s))
          (publish! driver s))))))


(defn- subscribe!
  "Open the subscription: its holder starts observing its exchange grant now,
   and the head and first projection are staged until the grant is observed."
  [driver s m]
  (let [{:keys [config]} @driver
        x (:exchange m)]
    (update-session! driver s
                     (fn [sess]
                       (-> sess
                           (assoc-in [:subs x] (lease/make-agent (exchange-agent-config config x)))
                           (update :sub-staged conj x))))))


(defn- flush-subscriptions!
  "Project the current occurrence to each staged subscription whose exchange
   holder is now holding."
  [driver s]
  (let [{:keys [config]} @driver
        lineage (:agent (get-in @driver [:sessions s]))]
    (doseq [x (:sub-staged (get-in @driver [:sessions s]))
            :let [a (get-in @driver [:sessions s :subs x])]
            :when (and a (lease/holding? a) (lease/holding? lineage))]
      (let [{:keys [occurrence model]} (get-in @driver [:sessions s :latest])
            reading (:reading @a)]
        (update-session! driver s
                         (fn [sess]
                           (cond-> (update sess :sub-staged disj x)
                             (some? reading) (assoc-in [:sub-last-write x] reading))))
        (emit! config [(head x "text/event-stream")
                       (chunk-fx x ((:project-fn config) occurrence model))])))))


(defn- heartbeat-subscriptions!
  "Emit an SSE comment keep-alive on each open, flushed subscription that has
   been idle for at least `:heartbeat-interval`."
  [driver s]
  (let [{:keys [config]} @driver
        hb (:heartbeat-interval config)
        units (:units config)]
    (when hb
      (let [sess (get-in @driver [:sessions s])
            lineage (:agent sess)]
        (when (and sess (lease/holding? lineage))
          (doseq [[x a] (:subs sess)
                  :when (and (not (contains? (:sub-staged sess) x))
                             (lease/holding? a))
                  :let [reading (:reading @a)
                        last-write (get-in sess [:sub-last-write x])]
                  :when (and (some? reading)
                             (some? last-write)
                             (not (neg? (dl/compare-durations
                                          units
                                          (dl/interval units reading last-write)
                                          hb))))]
            (emit! config [(chunk-fx x sse-heartbeat)])
            (update-session! driver s assoc-in [:sub-last-write x] reading)))))))


(defn- handle!
  "Handle one routed message.  Answers :wait when the message must stay unread
   (no grant observed yet, or the holder is not holding for a reason short of
   its bound), :consumed otherwise.  Leased actions are gated on `holding?`,
   which fails closed on a missing or invalid reading and on a gap."
  [driver s m]
  (let [{:keys [config]} @driver
        sess (get-in @driver [:sessions s])
        agent (:agent sess)]
    (cond
      (= :terminal (:kind m))
      (do (update-session! driver s (fn [x]
                                      (-> x
                                          (update :subs dissoc (:exchange m))
                                          (update :sub-staged disj (:exchange m))
                                          (update :sub-last-write dissoc (:exchange m))
                                          (update :pending-inputs
                                                  (fn [pis]
                                                    (vec (remove #(= (:exchange m) (:exchange %))
                                                                 pis)))))))
          :consumed)

      (not (lease/granted? agent)) :wait

      (lease/past-bound? agent)
      (do (begin! driver (:exchange m)) :consumed)

      (not (lease/holding? agent)) :wait

      (= :subscribe (:kind m)) (do (subscribe! driver s m) :consumed)

      (contains? #{:exporting :remote} (:mode2-state sess))
      (if (and (= :input (:kind m))
               (= (:token m) (get-in sess [:latest :occurrence])))
        (do (update-session! driver s update :pending-inputs (fnil conj []) m)
            :consumed)
        (let [{:keys [occurrence model]} (:latest sess)]
          (answer! config (:exchange m) occurrence model)
          :consumed))

      (and (= :input (:kind m))
           (= (:token m) (get-in sess [:latest :occurrence])))
      (do (consume! driver s m) :consumed)

      :else
      (let [{:keys [occurrence model]} (:latest sess)]
        (answer! config (:exchange m) occurrence model)
        :consumed))))


(defn- read-messages!
  [driver s]
  (loop []
    (let [sess (get-in @driver [:sessions s])]
      (when (and sess (not (:unpublished sess)) (not (:running-exchange sess)))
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
  (let [sess (get-in @driver [:sessions s])]
    (observe-subscriptions! driver s)
    (doseq [[_ a] (get-in @driver [:sessions s :subs])]
      (lease/renew-if-due! a))
    (when-not (:running-exchange (get-in @driver [:sessions s]))
      (flush-subscriptions! driver s)
      (heartbeat-subscriptions! driver s))
    (when (seq (:subs (get-in @driver [:sessions s])))
      (lease/renew-if-due! (:agent sess)))))


(defn session-step!
  [driver s]
  (when-let [sess (get-in @driver [:sessions s])]
    (let [agent (:agent sess)]
      (lease/step! agent)
      (when (lease/gapped? agent) (forget! driver s))
      (observe-subscriptions! driver s)
      (flush-begin! driver s)
      (when (lease/release-pending? agent) (lease/release! agent))
      (when (:unpublished sess) (publish! driver s))
      (cond
        (not (:running-exchange sess)) (read-messages! driver s)
        (lease/past-bound? agent)
        (do (update-session! driver s dissoc :running-exchange)
            (read-messages! driver s))
        (lease/holding? agent) (consume! driver s nil))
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
  (when-let [sess (get-in @driver [:sessions s])]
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
  (when-let [sess (get-in @driver [:sessions s])]
    (let [{:keys [config]} @driver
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
      (when (lease/holding? (:agent sess))
        (observe-subscriptions! driver s)
        (patch! driver s))
      (when matching
        (if-let [m (or machine (:machine sess))]
          (do (stream/append! (:vm-in sess) (:event matching))
              (update-session! driver s assoc :machine (holder-kernel/run m nil)))
          (consume! driver s (assoc matching :token successor-token))))))
  driver)
