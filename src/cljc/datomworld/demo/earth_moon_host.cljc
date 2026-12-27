(ns datomworld.demo.earth-moon-host
  "Portable Earth/Moon Boundary 1 `dao.stream.flow` host driver and offscreen
   native `dao.nao.wgpu` causal pass & readback state machine."
  (:require #?(:cljd ["dart:convert" :as convert]
               :default [dao.stream.base64 :as base64])
            #?(:cljd ["dart:core" :as core])
            #?(:cljd [datomworld.demo.earth-moon-vm :as em-vm]
               :cljs [datomworld.demo.earth-moon-vm :as em-vm])
            [dao.host.bytes :as bytes]
            [dao.nao.wgpu :as gpu]
            [dao.nao.wgpu.word :as word]
            [dao.stream :as stream]
            [dao.stream.flow :as flow]
            [dao.stream.literal :as literal]
            [dao.stream.memory-log :as log]
            [dao.stream.ringbuffer :as rb]
            [datomworld.demo.earth-moon-batch-core :as batch]
            [datomworld.demo.earth-moon-input :as input]
            [datomworld.demo.earth-moon-session :as session]
            [datomworld.demo.windowed-refusals :as refusals]))


;; =============================================================================
;; Time helpers
;; =============================================================================

(defn now-ms
  "Current wall-clock time in milliseconds."
  []
  #?(:cljd (.-millisecondsSinceEpoch (core/DateTime.now))
     :clj (System/currentTimeMillis)
     :cljs (js/Date.now)
     :default 0))


(defn now-us
  "Current monotonic/high-resolution time in microseconds."
  []
  #?(:cljd (.-microsecondsSinceEpoch (core/DateTime.now))
     :clj (quot (System/nanoTime) 1000)
     :cljs (* 1000 (js/Date.now))
     :default 0))


;; =============================================================================
;; Part A — Shared Boundary 1 dao.stream.flow driver (:session | :yin-vm)
;; =============================================================================

(def ^:private truthy-env-values #{"1" "true" "TRUE" "yes" "YES"})

(def facts-stream-id :earth-moon/facts)
(def commands-stream-id :earth-moon/commands)
(def requests-stream-id :earth-moon/requests)
(def session-stage-id :earth-moon/session)


(defn yin-vm-enabled?
  "True when `--yin-vm` is present in `args` or `env-val` (defaulting to
   `DAO_EARTH_MOON_YIN_VM` on JVM) is a truthy flag string."
  ([args]
   (yin-vm-enabled? args
                    #?(:cljd nil
                       :clj (System/getenv "DAO_EARTH_MOON_YIN_VM")
                       :default nil)))
  ([args env-val]
   (boolean (or (some #{"--yin-vm"} args)
                (contains? truthy-env-values env-val)))))


(defn- vm-fn
  "Resolve a `datomworld.demo.earth-moon-vm` function lazily on JVM so default
   `:driver :session` runs never pay `yin.vm` load or compile cost."
  [sym]
  #?(:cljd (case sym
             make-session-vm em-vm/make-session-vm
             step-vm em-vm/step-vm
             sanitize-fact em-vm/sanitize-fact
             sanitize-and-validate-fact em-vm/sanitize-and-validate-fact
             session-state em-vm/session-state
             drain-requests! em-vm/drain-requests!)
     :clj @(requiring-resolve (symbol "datomworld.demo.earth-moon-vm" (name sym)))
     :cljs (case sym
             make-session-vm em-vm/make-session-vm
             step-vm em-vm/step-vm
             sanitize-fact em-vm/sanitize-fact
             sanitize-and-validate-fact em-vm/sanitize-and-validate-fact
             session-state em-vm/session-state
             drain-requests! em-vm/drain-requests!)))


(defn ring
  "Create a dao.stream.ringbuffer with the given capacity."
  [capacity]
  (:dao.stream/handle (rb/create! {:dao.stream/type rb/transport-type
                                   rb/capacity-key capacity})))


(defn- memory-handle
  []
  (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type})))


(defn yin-vm?
  "True when `host` is backed by the `:yin-vm` Boundary 1 driver."
  [host]
  (= :yin-vm (:driver host)))


(def valid-drivers #{:session :yin-vm})


(defn session-state
  "Return the current Boundary 1 session state map for either `:session` or
   `:yin-vm` host connections."
  [{:keys [driver vm* session]}]
  (if (= :yin-vm driver)
    (when-let [svm (some-> vm* deref)]
      (or (:state svm)
          (some-> (:state* svm) deref)))
    (some-> session deref)))


(defn halted?
  "True when the host driver has reached a terminal state (halted `yin.vm` or
   closed/failed session)."
  [{:keys [driver vm*] :as host}]
  (if (= :yin-vm driver)
    (boolean (get-in @vm* [:machine :halted?]))
    (contains? #{:closed :close-failed :failed} (:phase (session-state host)))))


(defn- oldest-request-cursor
  [requests]
  (let [result (stream/cursor requests stream/anchor-oldest)]
    (or (:dao.stream/cursor result)
        (throw (ex-info "Cannot open internal VM request cursor" result)))))


(defn- newest-request-cursor
  "Open a request reader anchored at `stream/anchor-newest` so default migrated
   attachment only consumes newly emitted requests and never replays previously
   dispatched or settled operations."
  [requests]
  (let [result (stream/cursor requests stream/anchor-newest)]
    (or (:dao.stream/cursor result)
        (throw (ex-info "Cannot open request stream cursor" result)))))


(defn- resettable-cursor-holder?
  "True when `holder` supports the `reset!` that `pump!` performs on the
   request cursor (an atom on every host)."
  [holder]
  #?(:cljd (instance? cljd.core/Atom holder)
     :clj (instance? clojure.lang.IAtom holder)
     :cljs (instance? cljs.core/Atom holder)))


(defn- validate-request-cursor!
  "Probe a supplied handoff cursor against `requests` without advancing it.
   Rejects non-resettable holders and invalid, mismatched, or unrecoverable
   cursors before the receiver boots or the predecessor is retired."
  [requests cursor*]
  (when-not (resettable-cursor-holder? cursor*)
    (throw (ex-info "Supplied Earth/Moon request cursor holder must be a resettable atom"
                    {:reason :invalid-request-cursor})))
  (let [outcome (:dao.stream/outcome (stream/next requests @cursor*))]
    (when-not (contains? #{:dao.stream/ok :dao.stream/blocked} outcome)
      (throw (ex-info "Supplied Earth/Moon request cursor is invalid for the request stream"
                      {:reason :invalid-request-cursor
                       :outcome outcome})))))


(defn- make-session-stage-step
  "Build the Boundary 1 `:session` reducer stage for `dao.stream.flow`.
   - `:facts` port: applies a Boundary 1 fact via `session/consume` and drives
     the portable input runtime when `:ready`.
   - `:commands` port: creates a Boundary 1 request via `session/request` and
     emits it onto `:earth-moon/requests`.
   Records any thrown exception in `stage-error*` and rethrows so Flow marks
   the interpreter `:faulted`."
  [stage-error*]
  (fn [state {:keys [port value]}]
    (try
      (case port
        :facts
        (let [next-state (session/consume state value)
              next-state (if (and (= :ready (:phase next-state)) (:input next-state))
                           (update next-state :input
                                   #(input/pump! (if (:runtime %) % (input/open-runtime! %))))
                           next-state)]
          {::flow/state next-state
           ::flow/emit []})

        :commands
        (let [{:keys [op data]} value
              [next-state req] (session/request state op data)]
          {::flow/state next-state
           ::flow/emit [req]})

        {::flow/state state
         ::flow/emit []})
      (catch #?(:cljd Object :cljs :default :default Exception) e
        (when stage-error*
          (vreset! stage-error* e))
        (throw e)))))


(def ^:private session-stage-step
  (make-session-stage-step nil))


(defn- make-vm-stage-step
  "Build the Boundary 1 `:yin-vm` Flow reducer stage callable.
   Steps `vm*` whenever a sanitized fact arrives on `:earth-moon/facts`, drains
   any requests produced by `yin.vm` onto its internal `vm-requests` ringbuffer,
   and returns them via `::flow/emit` so `dao.stream.flow` is the sole writer to
   `:earth-moon/requests`. Records any thrown exception in `stage-error*` and
   rethrows so Flow marks the interpreter `:faulted`."
  [vm* vm-requests vm-req-cursor step-vm-fn vm-state-fn drain-fn stage-error* dispatch-state*]
  (fn [state _event]
    (if (and dispatch-state* (:retired? @dispatch-state*))
      {::flow/state state
       ::flow/emit []}
      (try
        (let [svm (swap! vm* step-vm-fn)
              reqs (drain-fn vm-requests vm-req-cursor)]
          {::flow/state (vm-state-fn svm)
           ::flow/emit reqs})
        (catch #?(:cljd Object :cljs :default :default Exception) e
          (when stage-error*
            (vreset! stage-error* e))
          (throw e))))))


(defn- rebind-vm-requests
  "Replace `old-requests` with an internal `vm-requests` ringbuffer inside
   `session-vm` so `yin.vm` writes only to `vm-requests` and `dao.stream.flow`
   is the sole writer to `:earth-moon/requests`."
  [session-vm old-requests vm-requests]
  (let [rebind-resources (fn [resources]
                           (if (map? resources)
                             (reduce-kv (fn [m k v]
                                          (assoc m k (if (identical? v old-requests)
                                                       vm-requests
                                                       v)))
                                        {}
                                        resources)
                             resources))]
    (cond-> (assoc session-vm :requests vm-requests)
      (map? (:machine session-vm))
      (update-in [:machine :resources] rebind-resources))))


(defn- ring-stream-spec
  [boundary {:keys [capacity descriptor single-writer?]
             :or {capacity 64}}]
  (literal/stream-literal
    (cond-> (or descriptor
                {:dao.stream/type rb/transport-type
                 rb/capacity-key capacity})
      true (assoc ::flow/retention :evicting-command-with-reconcile
                  ::flow/boundary boundary)
      single-writer? (assoc ::flow/single-writer? true))))


(defn earth-moon-flow-surface
  "Build the declarative `dao.stream.flow` surface document for the Earth/Moon
   Boundary 1 pipeline.

   Options:
   - :driver        `:session` (default) or `:yin-vm`
   - :stage-fn      reducer stage callable (defaults to `session-stage-step`)
   - :init-state    initial reducer state (defaults to `(session/initial)`)
   - :capacity      ringbuffer capacity for Boundary 1 streams (default 64)
   - :descriptors   optional map `{stream-id descriptor}` to attach pre-created
                    ringbuffer handles with `::flow/single-writer? true`
   - :facts-anchor  optional `:dao.stream/anchor` for `:earth-moon/facts`"
  ([] (earth-moon-flow-surface {}))
  ([{:keys [driver stage-fn init-state capacity descriptors facts-anchor]
     :or {driver :session
          capacity 64}}]
   (let [vm? (= :yin-vm driver)
         facts-spec (ring-stream-spec :ingress
                                      {:capacity capacity
                                       :descriptor (get descriptors facts-stream-id)
                                       :single-writer? true})
         requests-spec (ring-stream-spec :egress
                                         {:capacity capacity
                                          :descriptor (get descriptors requests-stream-id)
                                          :single-writer? true})
         streams (cond-> {facts-stream-id facts-spec
                          requests-stream-id requests-spec}
                   (not vm?)
                   (assoc commands-stream-id
                          (ring-stream-spec :ingress
                                            {:capacity capacity
                                             :descriptor (get descriptors commands-stream-id)
                                             :single-writer? true})))
         facts-port (literal/stream-literal
                      (cond-> {::flow/ref facts-stream-id
                               ::flow/port :facts}
                        facts-anchor (assoc :dao.stream/anchor facts-anchor)))
         in-ports (if vm?
                    [facts-port]
                    [facts-port
                     (literal/stream-literal {::flow/ref commands-stream-id
                                              ::flow/port :commands})])
         out-port (literal/stream-literal {::flow/ref requests-stream-id
                                           ::flow/port :requests})]
     {::flow/version 1
      :streams streams
      :interpreters
      [(list '->
             in-ports
             (cond-> {:id session-stage-id
                      :fn (or stage-fn session-stage-step)
                      :reducer true
                      :input :event
                      :result :control
                      :max-events-per-tick 64
                      :max-appends-per-tick 64
                      :init (or init-state (session/initial))}
               (not vm?) (assoc :fan-in-order :round-robin))
             out-port)]})))


(defn- stream-descriptor
  "Descriptor of a live, writable `handle`, refused here before Flow acquires
   anything or a `:predecessor` is retired. Two read-only probes: a handle that
   cannot open a cursor (a released ringbuffer attachment), and a ring that has
   ended. A closed owner still mints cursors and drains, so the cursor probe
   alone cannot see it; `next` at the newest cursor answers `:dao.stream/end`
   on an ended ring where a live one answers `:dao.stream/blocked`."
  [handle]
  (let [res (stream/descriptor handle)
        not-live (fn [probe result]
                   (throw (ex-info "Earth/Moon stream handle is not live"
                                   {:reason :stream-not-live
                                    :descriptor (:dao.stream/descriptor res)
                                    :probe probe
                                    :result result})))]
    (when-not (= :dao.stream/ok (:dao.stream/outcome res))
      (throw (ex-info "Cannot inspect Earth/Moon stream descriptor" res)))
    (let [newest (stream/cursor handle stream/anchor-newest)]
      (if-not (= :dao.stream/ok (:dao.stream/outcome newest))
        (not-live :cursor newest)
        (let [tail (stream/next handle (:dao.stream/cursor newest))]
          (when-not (contains? #{:dao.stream/ok :dao.stream/blocked}
                               (:dao.stream/outcome tail))
            (not-live :newest tail)))))
    (:dao.stream/descriptor res)))


(defn- boot-flow!
  "Normalize and boot the Earth/Moon Boundary 1 `dao.stream.flow` pipeline."
  [{:keys [driver facts commands requests stage-fn init-state facts-anchor
           stage-error* dispatch-state*]
    :or {driver :session}}]
  (let [vm? (= :yin-vm driver)
        facts-h (or facts (ring 64))
        requests-h (or requests (ring 64))
        commands-h (when-not vm? (or commands (ring 64)))
        handles (cond-> {facts-stream-id facts-h
                         requests-stream-id requests-h}
                  commands-h (assoc commands-stream-id commands-h))
        descriptors (into {} (map (fn [[sid h]] [sid (stream-descriptor h)])) handles)
        by-identity (into {} (map (fn [[sid h]]
                                    [(:dao.stream/identity (get descriptors sid)) h]))
                          handles)
        surface (earth-moon-flow-surface
                  {:driver driver
                   :stage-fn stage-fn
                   :init-state init-state
                   :descriptors descriptors
                   :facts-anchor facts-anchor})
        normalized (flow/normalize-live surface)]
    (when-not (= ::flow/ok (::flow/outcome normalized))
      (throw (ex-info "Failed to normalize Earth/Moon Boundary 1 flow" normalized)))
    (let [ingress-ids (if vm?
                        [facts-stream-id]
                        [facts-stream-id commands-stream-id])
          settlements (into {} (for [sid ingress-ids] [sid (memory-handle)]))
          lifecycle (memory-handle)
          booted (flow/boot!
                   (:ir normalized)
                   {:fns (:fns normalized)
                    :lifecycle lifecycle
                    :transports {rb/transport-type
                                 {:retention-classes #{:evicting-snapshot
                                                       :evicting-command-with-reconcile}
                                  :clean-failure? true
                                  :durable-identity? false
                                  :immediately-readable? true
                                  :requires-remote-evidence? false
                                  ;; Mint non-owner attachments so flow/boot! rollback
                                  ;; and flow/close! release only Flow's own attachments
                                  ;; and never close borrowed owner ringbuffer handles.
                                  :dao.stream/attach (rb/make-attacher by-identity)
                                  :writers handles}}
                    :boundary-writers (into {} (for [[sid s] settlements]
                                                 [sid {:settlement-stream s}]))
                    :max-events-per-tick 64
                    :max-appends-per-tick 64
                    :max-control-events-per-tick 16})]
      (when-not (= ::flow/ok (::flow/outcome booted))
        (throw (ex-info "Failed to boot Earth/Moon Boundary 1 flow" booted)))
      (cond-> {:flow-surface surface
               :flow-ir (:ir normalized)
               :flow-runtime (atom (:runtime booted))
               :flow-boundary (:boundary booted)
               :flow-lifecycle lifecycle
               :flow-settlements settlements
               :flow-settled* (atom #{})
               :flow-diagnostics (atom [])
               :flow-stage-error* (or stage-error* (volatile! nil))
               :flow-closed?* (atom false)
               :flow-close-outcome (atom nil)
               :dispatch-state* (or dispatch-state* (atom {:retired? false :depth 0}))
               :requests requests-h
               :facts facts-h
               :request-cursor (atom (get-in booted [:boundary requests-stream-id :cursor]))
               :streams-closed?* (atom false)}
        commands-h (assoc :commands commands-h)))))


(defn- retired?
  [{:keys [dispatch-state*]}]
  (boolean (and dispatch-state* (:retired? @dispatch-state*))))


(defn- ensure-not-retired!
  [host]
  (when (retired? host)
    (throw (ex-info "Earth/Moon host connection has been retired"
                    {:reason :connection-retired}))))


(defn retire-connection!
  "Atomically retire a migrated `:yin-vm` sender connection exactly once so it
   can no longer publish facts or drain requests, and subsequent
   `close-connection!` closes only its private resources without replaying
   receiver facts or closing shared streams. Retirement and dispatch depth are
   coordinated in one atom: the transition succeeds only from
   `{:retired? false :depth 0}`, so a connection mid-dispatch can never be
   retired out from under its synchronous reply. Returns true when this call
   claimed the retirement, false when already retired or mid-dispatch."
  [{:keys [dispatch-state*]}]
  (boolean
    (when dispatch-state*
      (loop []
        (let [state @dispatch-state*]
          (cond
            (:retired? state) false
            (pos? (:depth state)) false
            ;; compare-and-set! matches its expected value by identity, never by
            ;; equality, so the CAS must target the exact state object just read;
            ;; an equal map literal would make every retirement fail.
            (compare-and-set! dispatch-state* state (assoc state :retired? true)) true
            :else (recur)))))))


(defn- claim-dispatch!
  "Compete with retirement on the same state before consuming a request or
   publishing a batch that must finish under one owner."
  [dispatch-state*]
  (loop []
    (let [state @dispatch-state*]
      (cond
        (:retired? state) false
        (compare-and-set! dispatch-state* state (update state :depth inc)) true
        :else (recur)))))


(defn- append-ingress!
  [flow-boundary sid value]
  (let [writer (get-in flow-boundary [sid :writer])
        result (stream/append! writer value)]
    (when-not (= :dao.stream/ok (:dao.stream/outcome result))
      (throw (ex-info "Earth/Moon stream rejected payload" result)))))


(defn- check-flow-fault!
  [rt stage-error*]
  (let [stage (get-in rt [:interpreters session-stage-id])
        cause (when stage-error* @stage-error*)]
    (when (or (= :faulted (:status stage)) (some? cause))
      (let [msg (or (when cause (ex-message cause))
                    "Earth/Moon Boundary 1 Flow stage faulted")
            data (cond-> {:status (:status stage)
                          :fault (:fault stage)}
                   cause (assoc :cause cause))]
        (throw (if cause
                 (ex-info msg data cause)
                 (ex-info msg data)))))))


(defn- step-flow!
  "Advance the booted Boundary 1 `dao.stream.flow` runtime until idle (bounded),
   propagate interpreter faults and ringbuffer evictions, and synchronize
   `:session` for `:driver :session`."
  [{:keys [driver flow-runtime flow-diagnostics flow-stage-error*
           flow-closed?* session] :as host}]
  (ensure-not-retired! host)
  (if (and flow-closed?* @flow-closed?*)
    (do
      (check-flow-fault! @flow-runtime flow-stage-error*)
      (session-state host))
    (do
      (check-flow-fault! @flow-runtime flow-stage-error*)
      (let [[rt diags] (loop [rt @flow-runtime
                              steps 64
                              diags []]
                         (if (zero? steps)
                           [rt diags]
                           (let [{next-rt :runtime :keys [busy? diagnostics]} (flow/step! rt)
                                 diags' (if (seq diagnostics)
                                          (into diags diagnostics)
                                          diags)]
                             (if busy?
                               (recur next-rt (dec steps) diags')
                               [next-rt diags']))))
            evictions (filterv #(or (= :evicted (::flow/reason %)) (:evicted? %)) diags)]
        (reset! flow-runtime rt)
        (when (and flow-diagnostics (seq diags))
          (swap! flow-diagnostics into diags))
        (when (and (= :session driver) session)
          (reset! session (get-in rt [:interpreters session-stage-id :state])))
        (when (seq evictions)
          (throw (ex-info "Earth/Moon Boundary 1 stream evicted unread events"
                          {:reason :evicted
                           :evictions evictions
                           :diagnostics diags})))
        (check-flow-fault! rt flow-stage-error*)
        (session-state host)))))


(defn- attach-suppressed!
  "Attach `secondary` cleanup failure to `primary` as a suppressed exception on
   JVM so the original failure is never masked."
  [_primary _secondary]
  #?(:cljd nil
     :clj (when (and (instance? Throwable _primary)
                     (instance? Throwable _secondary)
                     (not (identical? _primary _secondary)))
            (.addSuppressed ^Throwable _primary ^Throwable _secondary))
     :default nil))


(defn- record-error!
  [primary* e]
  (if-let [p @primary*]
    (attach-suppressed! p e)
    (vreset! primary* e)))


(defn- close-private-resources!
  [primary* {:keys [flow-boundary flow-runtime flow-lifecycle flow-settlements vm-requests]}]
  (when-let [reader (get-in flow-boundary [requests-stream-id :reader])]
    (try
      (stream/close! reader)
      (catch #?(:cljd Object :cljs :default :default Exception) e
        (record-error! primary* e))))
  ;; Flow's acquired stream handles are non-owner attachments; closing them
  ;; releases this runtime's custody without touching shared owner rings.
  (doseq [[_sid entry] (some-> flow-runtime deref :streams)]
    (when-let [h (:handle entry)]
      (try
        (stream/close! h)
        (catch #?(:cljd Object :cljs :default :default Exception) e
          (record-error! primary* e)))))
  (when vm-requests
    (try
      (stream/close! vm-requests)
      (catch #?(:cljd Object :cljs :default :default Exception) e
        (record-error! primary* e))))
  (when flow-lifecycle
    (try
      (stream/close! flow-lifecycle)
      (catch #?(:cljd Object :cljs :default :default Exception) e
        (record-error! primary* e))))
  (doseq [[_sid settlement] flow-settlements]
    (try
      (stream/close! settlement)
      (catch #?(:cljd Object :cljs :default :default Exception) e
        (record-error! primary* e)))))


(defn attach-vm-connection
  "Wrap an existing (e.g. UCF-lowered) `earth-moon-vm` session map in a public
   Boundary 1 `:yin-vm` host connection backed by a live `dao.stream.flow`
   runtime so `session-state`, `input!`, `tick!`, `surface!`, `pump!`, and
   `stop!` work immediately.

   Default attachment (when `:request-cursor` is not supplied) attaches at
   `stream/anchor-newest`, so only newly emitted requests are interpreted and
   previously dispatched/settled requests are never replayed. Pass
   `:request-cursor` from the sender to hand off genuinely undispatched
   requests produced after the sender's last drain; outstanding in-flight
   physical operations in `:pending` remain distinct from undispatched requests.

   Pass `:predecessor` with the sender host connection to retire the sender
   atomically once the receiver's Flow runtime has booted. Ownership transfer
   is single-use: an already-retired predecessor throws
   `{:reason :predecessor-already-retired}`, and a predecessor with an
   in-flight dispatch (including nested pumps) throws
   `{:reason :predecessor-busy}` so its synchronous reply can settle first
   (hand off from `:on-reply` instead). A supplied
   `:request-cursor` must be a resettable atom and is validated against
   `requests` without advancing it before boot; a non-resettable holder or an
   invalid or mismatched cursor throws `{:reason :invalid-request-cursor}`
   without retiring the predecessor."
  ([session-vm] (attach-vm-connection session-vm {}))
  ([{:keys [facts requests state*] :as session-vm} opts]
   (let [vm-requests (ring 64)
         vm-req-cursor (atom (oldest-request-cursor vm-requests))
         rebound-vm (rebind-vm-requests session-vm requests vm-requests)
         vm* (atom rebound-vm)
         stage-error* (volatile! nil)
         dispatch-state* (atom {:retired? false :depth 0})
         step-vm-fn (vm-fn 'step-vm)
         vm-state-fn (vm-fn 'session-state)
         drain-fn (vm-fn 'drain-requests!)
         booted* (volatile! nil)]
     (try
       (when-let [pred (:predecessor opts)]
         (when (retired? pred)
           (throw (ex-info "Earth/Moon predecessor connection is already retired"
                           {:reason :predecessor-already-retired})))
         (when (some-> (:dispatch-state* pred) deref :depth pos?)
           (throw (ex-info "Earth/Moon predecessor is mid-dispatch; hand off from :on-reply after settlement"
                           {:reason :predecessor-busy}))))
       (when-let [cursor (:request-cursor opts)]
         (validate-request-cursor! requests cursor))
       (let [req-cursor (or (:request-cursor opts)
                            (atom (newest-request-cursor requests)))
             booted (boot-flow! {:driver :yin-vm
                                 :facts facts
                                 :requests requests
                                 :stage-fn (make-vm-stage-step vm* vm-requests vm-req-cursor
                                                               step-vm-fn vm-state-fn drain-fn
                                                               stage-error* dispatch-state*)
                                 :init-state (vm-state-fn rebound-vm)
                                 :facts-anchor stream/anchor-newest
                                 :stage-error* stage-error*
                                 :dispatch-state* dispatch-state*})]
         (vreset! booted* booted)
         (when-let [pred (:predecessor opts)]
           (when-not (retire-connection! pred)
             (throw (ex-info "Earth/Moon predecessor cannot be retired"
                             {:reason (if (retired? pred)
                                        :predecessor-already-retired
                                        :predecessor-busy)}))))
         (merge (dissoc opts :session-vm :predecessor)
                booted
                {:driver :yin-vm
                 :request-cursor req-cursor
                 :vm* vm*
                 :vm-requests vm-requests
                 :session state*}))
       (catch #?(:cljd Object :cljs :default :default Exception) e
         (let [primary* (volatile! e)]
           (if-let [booted @booted*]
             (close-private-resources! primary* (assoc booted :vm-requests vm-requests))
             (try
               (stream/close! vm-requests)
               (catch #?(:cljd Object :cljs :default :default Exception) close-e
                 (record-error! primary* close-e)))))
         (throw e))))))


(defn open-connection
  "Create a Boundary 1 Earth/Moon host connection wired declaratively via
   `dao.stream.flow` over cap-64 ringbuffers. Pass `:driver :yin-vm` (with
   optional `:vm-config`, `:vm-kernel`, or an existing `:session-vm`) to drive
   the session loop inside linearized `yin.vm`; defaults to `:driver :session`.
   Optional extra keys in `opts` are attached to the returned host map (e.g.
   :interpret!, :on-state, :on-reply, :on-raw-reply, :throw-on-failure?,
   :on-render-failure)."
  ([] (open-connection {}))
  ([{:keys [driver vm-config vm-kernel session-vm] :or {driver :session} :as opts}]
   (when-not (contains? valid-drivers driver)
     (throw (ex-info "Unsupported Earth/Moon host driver"
                     {:driver driver :valid-drivers valid-drivers})))
   (if (and (= :yin-vm driver) (some? session-vm))
     (attach-vm-connection session-vm opts)
     (if (= :yin-vm driver)
       (let [facts (ring 64)
             vm-requests (ring 64)
             requests (ring 64)
             vm-req-cursor (atom (oldest-request-cursor vm-requests))
             make-vm (vm-fn 'make-session-vm)
             step-vm-fn (vm-fn 'step-vm)
             vm-state-fn (vm-fn 'session-state)
             drain-fn (vm-fn 'drain-requests!)
             svm (make-vm {:kernel (or vm-kernel :register)
                           :facts facts
                           :requests vm-requests
                           :config (or vm-config {})})
             vm* (atom svm)
             stage-error* (volatile! nil)
             dispatch-state* (atom {:retired? false :depth 0})
             booted (boot-flow! {:driver :yin-vm
                                 :facts facts
                                 :requests requests
                                 :stage-fn (make-vm-stage-step vm* vm-requests vm-req-cursor
                                                               step-vm-fn vm-state-fn drain-fn
                                                               stage-error* dispatch-state*)
                                 :init-state (vm-state-fn svm)
                                 :stage-error* stage-error*
                                 :dispatch-state* dispatch-state*})
             host (merge opts booted {:driver :yin-vm
                                      :vm* vm*
                                      :vm-requests vm-requests
                                      :session (:state* @vm*)})]
         ;; Flush any initial VM request (e.g. :earth-moon/open) through Flow's
         ;; :earth-moon/requests out-port so Flow is the sole writer to requests.
         (when (= :dao.stream/ok
                  (:dao.stream/outcome (stream/next vm-requests @vm-req-cursor)))
           (append-ingress! (:flow-boundary host) facts-stream-id {:fact :earth-moon/vm-boot})
           (step-flow! host))
         host)
       (let [init-state (session/initial)
             stage-error* (volatile! nil)
             booted (boot-flow! {:driver :session
                                 :stage-fn (make-session-stage-step stage-error*)
                                 :init-state init-state
                                 :stage-error* stage-error*})]
         (merge opts booted {:driver :session
                             :session (atom init-state)}))))))


(defn- signal-settlement!
  [settlement sid handle]
  (let [desc (stream/descriptor handle)
        tail (stream/cursor handle :dao.stream/newest)
        res (stream/append! settlement
                            (cond-> {::flow/stream sid
                                     :dao.stream/identity (:dao.stream/identity desc)
                                     ::flow/writer-settled? true}
                              (= :dao.stream/ok (:dao.stream/outcome tail))
                              (assoc ::flow/tail-cursor (:dao.stream/cursor tail))))]
    (when-not (= :dao.stream/ok (:dao.stream/outcome res))
      (throw (ex-info "Earth/Moon settlement signal failed"
                      {:stream sid :result res})))
    res))


(defn- close-owned-stream!
  [primary* h]
  (when h
    (try
      (stream/close! h)
      (catch #?(:cljd Object :cljs :default :default Exception) e
        (record-error! primary* e)))))


(defn- close-flow!
  "Drain unread facts, settle ingress streams, release the egress reader, and
   close the live `dao.stream.flow` runtime via `flow/close!`. Idempotent once
   `::flow/ok` is reached; remains retryable if settlement or `flow/close!`
   returns `::flow/pending`."
  [{:keys [driver streams-closed?* flow-closed?* flow-runtime flow-boundary
           flow-settlements flow-settled* flow-diagnostics flow-stage-error*
           flow-close-outcome requests facts commands session] :as host}]
  (when-not (and streams-closed?* @streams-closed?*)
    (let [primary* (volatile! nil)]
      (if (retired? host)
        (do
          (close-private-resources! primary* host)
          (when flow-closed?* (reset! flow-closed?* true))
          (when streams-closed?* (reset! streams-closed?* true)))
        (let [rt0 (some-> flow-runtime deref)]
          (when rt0
            ;; Drain any unread queued facts so final session state is preserved
            ;; before flow/close! consumes and drops the runtime on ::flow/ok.
            (when (and (not (and flow-closed?* @flow-closed?*))
                       (not= :faulted (get-in rt0 [:interpreters session-stage-id :status]))
                       (nil? (when flow-stage-error* @flow-stage-error*)))
              (try
                (step-flow! host)
                (catch #?(:cljd Object :cljs :default :default Exception) e
                  (record-error! primary* e))))
            (let [rt1 (some-> flow-runtime deref)]
              (doseq [[sid settlement] flow-settlements]
                (when-not (and flow-settled* (contains? @flow-settled* sid))
                  (try
                    (when-let [h (get-in rt1 [:streams sid :handle])]
                      (signal-settlement! settlement sid h)
                      (when flow-settled*
                        (swap! flow-settled* conj sid)))
                    (catch #?(:cljd Object :cljs :default :default Exception) e
                      (record-error! primary* e)))))
              (when-let [reader (get-in flow-boundary [requests-stream-id :reader])]
                (try
                  (stream/close! reader)
                  (catch #?(:cljd Object :cljs :default :default Exception) e
                    (record-error! primary* e))))
              (let [[final-rt outcome diags]
                    (loop [rt rt1
                           attempts 16
                           diags []]
                      (let [res (flow/close! rt)
                            out (::flow/outcome res)
                            diags' (if (seq (:diagnostics res))
                                     (into diags (:diagnostics res))
                                     diags)]
                        (if (and (= ::flow/pending out) (> attempts 1))
                          (recur (:runtime res) (dec attempts) diags')
                          [(or (:runtime res) rt) out diags'])))]
                (reset! flow-runtime final-rt)
                (when (and flow-diagnostics (seq diags))
                  (swap! flow-diagnostics into diags))
                (when flow-close-outcome
                  (reset! flow-close-outcome outcome))
                (if (= ::flow/ok outcome)
                  (do
                    (when flow-closed?* (reset! flow-closed?* true))
                    (when streams-closed?* (reset! streams-closed?* true))
                    (when (and (= :session driver) session)
                      (swap! session assoc :facts-ended? true))
                    (close-private-resources! primary* host)
                    ;; flow/close! released only Flow's own attachments; an
                    ;; unretired owner connection now closes its owned rings.
                    (close-owned-stream! primary* requests)
                    (close-owned-stream! primary* facts)
                    (close-owned-stream! primary* commands))
                  (record-error! primary*
                                 (ex-info "Earth/Moon Boundary 1 Flow close pending"
                                          {:outcome outcome
                                           :diagnostics diags}))))))))
      (when-let [err @primary*]
        (throw err)))))


(defn close-connection!
  "Close the Boundary 1 `dao.stream.flow` runtime and underlying ringbuffers,
   cleaning up driver state. Guarantees all streams close even if input teardown
   throws, preserving the original exception (secondary cleanup failures are
   attached as suppressed)."
  [{:keys [driver vm*] :as host}]
  (if (= :yin-vm driver)
    (let [primary (try
                    (when-let [close-in (some-> vm* deref :close-input!)]
                      (close-in))
                    nil
                    (catch #?(:cljd Object :cljs :default :default Exception) e
                      e))
          secondary (try
                      (close-flow! host)
                      nil
                      (catch #?(:cljd Object :cljs :default :default Exception) e
                        e))]
      (when (and primary secondary)
        (attach-suppressed! primary secondary))
      (if-let [err (or primary secondary)]
        (throw err)
        (session-state host)))
    (do
      (close-flow! host)
      (session-state host))))


(defn- publish-fact-via-flow!
  [{:keys [driver flow-boundary] :as host} fact]
  (ensure-not-retired! host)
  (let [payload (if (= :yin-vm driver)
                  ((vm-fn 'sanitize-and-validate-fact) fact)
                  fact)]
    (append-ingress! flow-boundary facts-stream-id payload)
    (step-flow! host)))


(defn publish!
  "Emit a fact onto the Boundary 1 `:earth-moon/facts` ingress stream and
   advance the `dao.stream.flow` pipeline via `flow/step!`."
  [{:keys [on-state] :as host} fact]
  (ensure-not-retired! host)
  (let [state (publish-fact-via-flow! host fact)]
    (when on-state
      (on-state state))
    state))


(defn pump!
  "For `:yin-vm` hosts, advance the `dao.stream.flow` pipeline, drain pending
   Boundary 1 requests from `:earth-moon/requests`, invoke `(:interpret! host)`,
   feed sanitized `:earth-moon/reply` facts back through `:earth-moon/facts`
   and `flow/step!`, and deliver raw replies to `:on-reply` / `:on-raw-reply`.
   Retirement is rechecked before every read and dispatch, so a mid-batch UCF
   handoff stops the sender without consuming the receiver's undispatched
   requests. `:dispatch-state*` counts nested dispatches and coordinates
   retirement in one atom, so ownership transfer stays fenced from the
   request-cursor advance until the outermost synchronous reply has been
   published. No-op for `:session` hosts (returns current session state)."
  [{:keys [driver flow-boundary request-cursor dispatch-state* interpret! on-reply
           on-raw-reply on-state on-render-failure throw-on-failure?] :as host}]
  (ensure-not-retired! host)
  (if-not (= :yin-vm driver)
    (session-state host)
    (let [failure* (volatile! nil)
          req-reader (get-in flow-boundary [requests-stream-id :reader])]
      (step-flow! host)
      (loop []
        (when-not (retired? host)
          (let [res (stream/next req-reader @request-cursor)]
            (case (:dao.stream/outcome res)
              :dao.stream/ok
              (when (claim-dispatch! dispatch-state*)
                ;; The dispatch fence covers the request-cursor advance,
                ;; interpretation AND synchronous settlement; depth returns to
                ;; zero only after the reply is published, immediately before
                ;; the :on-reply handoff hook.
                (let [{:keys [id epoch] :as req} (:dao.stream/value res)
                      reply (try
                              (reset! request-cursor (:dao.stream/cursor res))
                              (let [reply (try
                                            (interpret! host req)
                                            (catch #?(:cljd Object :cljs :default :default Exception) e
                                              {:status :failed
                                               :message (or (ex-message e) (str e))
                                               :error e}))]
                                (when (and reply (not (retired? host)))
                                  (publish-fact-via-flow!
                                    host
                                    (assoc reply :fact :earth-moon/reply :id id :epoch epoch)))
                                reply)
                              (finally
                                (swap! dispatch-state* update :depth dec)))]
                  (when (and reply (not (retired? host)))
                    (when on-reply
                      (on-reply host req reply))
                    (when on-raw-reply
                      (on-raw-reply host req reply))
                    (when (and (= :failed (:status reply)) (nil? @failure*))
                      (vreset! failure* [req reply]))))
                (recur))
              (:dao.stream/blocked :dao.stream/end) nil
              (throw (ex-info "Earth/Moon VM request read failed" res))))))
      (let [state (session-state host)]
        (when on-state
          (on-state state))
        (when (halted? host)
          (close-flow! host))
        (when-let [[req reply] @failure*]
          (when (and (= :earth-moon/render (:op req)) on-render-failure)
            (on-render-failure host req reply))
          (when throw-on-failure?
            (throw (ex-info (or (:message reply) "Earth/Moon host operation failed")
                            (cond-> {:operation (:op req) :id (:id req)}
                              (:result reply) (assoc :result (:result reply)))
                            (:error reply)))))
        state))))


(defn reply!
  "Publish an epoch-matched reply for `req` and return the settled reply.
   The reply is settled into the session before raw-reply callbacks run, so a
   throwing `:on-reply` / `:on-raw-reply` handler can never leave the request
   pending. In `:yin-vm` mode, also pumps follow-up requests emitted by `yin.vm`;
   that pump is skipped when a callback handed off ownership and retired this
   connection, so the documented `:on-reply` handoff never throws
   `{:reason :connection-retired}`."
  [{:keys [driver on-reply on-raw-reply] :as host} {:keys [id epoch] :as req} reply]
  (publish! host (assoc reply :fact :earth-moon/reply :id id :epoch epoch))
  (when on-reply
    (on-reply host req reply))
  (when on-raw-reply
    (on-raw-reply host req reply))
  (when (and (= :yin-vm driver) (not (retired? host)))
    (pump! host))
  (:reply (session-state host)))


(defn asset-reply!
  "Publish an asynchronous asset reply only when the session is still ready in
   the originating epoch with `req` still pending."
  [host {:keys [id epoch] :as req} reply]
  (let [state (session-state host)]
    (when (and (= :ready (:phase state))
               (= epoch (:epoch state))
               (= req (get-in state [:pending id])))
      (reply! host req reply))))


(defn exchange!
  "Issue a Boundary 1 request through the `dao.stream.flow` pipeline, read it
   from the `:earth-moon/requests` egress boundary, invoke `interpret!` (or
   `(:interpret! host)`), and settle synchronous replies.
   Async operations return nil from `interpret!` and settle later via `reply!`.
   For `:yin-vm` hosts, pumps pending requests (or emits a manual command in
   `:manual` mode) and returns the latest settled reply."
  ([host op data]
   (exchange! host (:interpret! host) op data))
  ([{:keys [driver flow-runtime flow-stage-error* flow-boundary request-cursor
            throw-on-failure? on-render-failure] :as host}
    interpret! op data]
   (ensure-not-retired! host)
   (if (= :yin-vm driver)
     (let [h (if (identical? interpret! (:interpret! host))
               host
               (assoc host :interpret! interpret!))
           mode (get-in (session-state h) [:vm/config :mode])]
       (cond
         (= :manual mode)
         (do
           (publish! h {:fact :earth-moon/command :op op :args (or data {})})
           ;; :on-state may hand off ownership (retiring h) during publish!.
           (when-not (retired? h)
             (pump! h))
           (when (= op :earth-moon/close)
             (close-connection! h))
           (:reply (session-state h)))

         (= op :earth-moon/close)
         (do
           (when-not (halted? h)
             (let [state (session-state h)]
               (when (= :ready (:phase state))
                 (publish! h {:fact :earth-moon/stop :epoch (:epoch state)})
                 (when-not (retired? h)
                   (pump! h)))))
           (close-connection! h)
           (:reply (session-state h)))

         :else
         (do
           (pump! h)
           (:reply (session-state h)))))
     (do
       (check-flow-fault! @flow-runtime flow-stage-error*)
       ;; Validate request against current session state before ingress admission
       ;; so a refused request (e.g. outside active session) throws cleanly to
       ;; the caller without faulting the Flow interpreter stage.
       (session/request (session-state host) op data)
       (append-ingress! flow-boundary commands-stream-id {:op op :data data})
       (step-flow! host)
       (let [req-reader (get-in flow-boundary [requests-stream-id :reader])
             result (stream/next req-reader @request-cursor)]
         (when-not (= :dao.stream/ok (:dao.stream/outcome result))
           (throw (ex-info "Earth/Moon request read failed" result)))
         (reset! request-cursor (:dao.stream/cursor result))
         (let [req (:dao.stream/value result)
               reply (try
                       (interpret! host req)
                       (catch #?(:cljd Object :cljs :default :default Exception) e
                         {:status :failed
                          :message (or (ex-message e) (str e))
                          :error e}))
               settled (when reply
                         (reply! host req reply))]
           (when (= op :earth-moon/close)
             (close-connection! host))
           (when (and reply (= :failed (:status reply)))
             (when (and (= op :earth-moon/render) on-render-failure)
               (on-render-failure host req reply))
             (when throw-on-failure?
               (throw (ex-info (or (:message reply) "Earth/Moon host operation failed")
                               (cond-> {:operation op :id (:id req)}
                                 (:result reply) (assoc :result (:result reply)))
                               (:error reply)))))
           settled))))))


(defn- publish-vm-surface!
  "The VM needs the old pending reads to schedule replacements. Publish the
   surface first, then settle those reads before any observer can lift the VM.
   Deliver the per-fact snapshots in order until ownership changes."
  [{:keys [dispatch-state* on-state] :as host} surface reads]
  (if-not (claim-dispatch! dispatch-state*)
    (ensure-not-retired! host)
    (let [states (try
                   (reduce (fn [states {:keys [id epoch]}]
                             (conj states (publish-fact-via-flow!
                                            host {:fact :earth-moon/reply
                                                  :id id :epoch epoch
                                                  :status :superseded})))
                           [(publish-fact-via-flow! host surface)]
                           reads)
                   (finally
                     (swap! dispatch-state* update :depth dec)))]
      (when on-state
        (doseq [snapshot states :while (not (retired? host))]
          (on-state snapshot)))
      (if (retired? host)
        (peek states)
        (pump! host)))))


(defn surface!
  "Publish a surface change with an incremented epoch when metrics or
   availability changed. Retires any pending :earth-moon/read-asset requests in
   their originating epoch and reissues them in the new epoch. Returns the new
   session state if a surface change was published, or nil otherwise."
  [{:keys [driver] :as host} new-metrics available?]
  (let [state (session-state host)]
    (when (and (= :ready (:phase state))
               (or (not= new-metrics (:metrics state))
                   (not= available? (:available? state))))
      (let [reads (filterv #(= :earth-moon/read-asset (:op %)) (vals (:pending state)))]
        (if (= :yin-vm driver)
          (publish-vm-surface! host
                               {:fact :earth-moon/surface
                                :epoch (inc (:epoch state))
                                :metrics new-metrics
                                :available? available?}
                               reads)
          (do
            (doseq [req reads]
              (reply! host req {:status :superseded}))
            (let [next-state (publish! host {:fact :earth-moon/surface
                                             :epoch (inc (:epoch state))
                                             :metrics new-metrics
                                             :available? available?})]
              (doseq [{:keys [asset]} reads]
                (exchange! host :earth-moon/read-asset {:asset asset}))
              next-state)))))))


(defn tick!
  "Publish a :earth-moon/tick fact for the current epoch when the session is ready."
  ([host] (tick! host (now-ms)))
  ([{:keys [driver] :as host} time-ms]
   (let [state (session-state host)]
     (when (= :ready (:phase state))
       (let [next-state (publish! host {:fact :earth-moon/tick
                                        :epoch (:epoch state)
                                        :time-ms time-ms})]
         (if (= :yin-vm driver)
           (when-not (retired? host)
             (pump! host))
           next-state))))))


(defn input!
  "Publish a :earth-moon/input fact for the current epoch when the session is ready."
  [{:keys [driver] :as host} packet]
  (let [state (session-state host)]
    (when (= :ready (:phase state))
      (let [next-state (publish! host {:fact :earth-moon/input
                                       :epoch (:epoch state)
                                       :packet packet})]
        (if (= :yin-vm driver)
          (when-not (retired? host)
            (pump! host))
          next-state)))))


(defn stop!
  "Publish a :earth-moon/stop fact for the current epoch when the session is ready."
  [{:keys [driver] :as host}]
  (let [state (session-state host)]
    (when (and (= :ready (:phase state))
               (not (halted? host)))
      (let [next-state (publish! host {:fact :earth-moon/stop
                                       :epoch (:epoch state)})]
        (if (= :yin-vm driver)
          (when-not (retired? host)
            (pump! host))
          next-state)))))


;; =============================================================================
;; Part B — Shared Offscreen dao.nao.wgpu.native causal pass & readback machine
;; =============================================================================

(def facts-admission
  "8 MiB Boundary 2 facts admission override for offscreen RGBA8 readback."
  {:retention :evict-oldest
   :max-entries 64
   :max-fact-bytes (* 8 1024 1024)
   :max-retained-bytes (* 8 1024 1024)
   :max-diagnostic-bytes 4096})


(def ^:private default-poll-window-us 8000)
(def ^:private default-max-pending-ms 5000)
(def ^:private max-diagnostic-facts 16)


(def ^:private terminal-failure-events
  #{:dao.nao.wgpu/lost
    :dao.nao.wgpu/closed
    :dao.nao.wgpu/acceptance-unknown
    :dao.nao.wgpu/execution-failed})


(defn make-offscreen-gpu
  "Wrap an opened batch device context with causal pass/readback tracking.
   Options:
   - :now-us-fn       (fn [] us)
   - :now-ms-fn       (fn [] ms)
   - :sleep-fn        (fn [] ...) backoff between native polls
   - :poll-fn         (fn [device] ...) defaults to gpu/poll!
   - :close-fn        (fn [device] ...) defaults to stream/close!
   - :poll-window-us  per-turn poll budget in microseconds (default 8000)
   - :max-pending-ms  max pending age in milliseconds before failing (default 5000)"
  ([ctx] (make-offscreen-gpu ctx {}))
  ([ctx {:keys [now-us-fn now-ms-fn sleep-fn poll-fn close-fn poll-window-us max-pending-ms]}]
   {:ctx (assoc ctx
                :request* (atom word/zero)
                :last-completed* (atom nil)
                :lost-fact* (atom nil)
                :closed-fact* (atom nil)
                :diagnostics* (atom [])
                :now-us-fn (or now-us-fn now-us)
                :now-ms-fn (or now-ms-fn now-ms)
                :sleep-fn (or sleep-fn (fn [] nil))
                :poll-fn (or poll-fn gpu/poll!)
                :close-fn (or close-fn stream/close!)
                :poll-window-us (or poll-window-us default-poll-window-us)
                :max-pending-ms (or max-pending-ms default-max-pending-ms))
    :state (atom {:next-req 1
                  :offscreen true
                  :pending-pass nil
                  :pending-readback nil})}))


(defn- has-event?
  [events event]
  (boolean (some #(= event (:dao.nao.wgpu/event %)) events)))


(defn- terminal-failure?
  [events]
  (boolean (some #(contains? terminal-failure-events (:dao.nao.wgpu/event %)) events)))


(defn- sweep-non-request-facts!
  [{:keys [facts last-completed* lost-fact* closed-fact* diagnostics*]}]
  (when (some #(nil? (:dao.nao.wgpu/request %)) @facts)
    (let [removed* (volatile! [])]
      (swap! facts
             (fn [fs]
               (let [kept (volatile! [])
                     non-req (volatile! [])]
                 (doseq [f fs]
                   (if (nil? (:dao.nao.wgpu/request f))
                     (vswap! non-req conj f)
                     (vswap! kept conj f)))
                 (vreset! removed* @non-req)
                 @kept)))
      (doseq [f @removed*]
        (case (:dao.nao.wgpu/event f)
          :dao.nao.wgpu/completed
          (when last-completed*
            (reset! last-completed* f))

          :dao.nao.wgpu/lost
          (when lost-fact*
            (reset! lost-fact* f))

          :dao.nao.wgpu/closed
          (when closed-fact*
            (reset! closed-fact* f))

          (when diagnostics*
            (swap! diagnostics*
                   (fn [ds]
                     (let [ds (conj ds f)]
                       (if (> (count ds) max-diagnostic-facts)
                         (into [] (subvec ds (- (count ds) max-diagnostic-facts)))
                         ds))))))))))


(defn- request-events
  [{:keys [facts lost-fact* closed-fact*] :as ctx} request]
  (sweep-non-request-facts! ctx)
  (let [lost (when lost-fact* @lost-fact*)
        closed (when closed-fact* @closed-fact*)
        matching (filterv #(or (= request (:dao.nao.wgpu/request %))
                               (= :dao.nao.wgpu/lost (:dao.nao.wgpu/event %))
                               (= :dao.nao.wgpu/closed (:dao.nao.wgpu/event %)))
                          @facts)
        matching (if (and lost (not (has-event? matching :dao.nao.wgpu/lost)))
                   (conj matching lost)
                   matching)]
    (if (and closed (not (has-event? matching :dao.nao.wgpu/closed)))
      (conj matching closed)
      matching)))


(defn- prune-request-facts!
  [{:keys [facts] :as ctx} request]
  (sweep-non-request-facts! ctx)
  (swap! facts
         (fn [fs]
           (filterv #(not= request (:dao.nao.wgpu/request %)) fs))))


(defn send-sync!
  "Send a synchronous resource/program command and wait for :dao.nao.wgpu/submitted.
   Never clears facts belonging to other in-flight requests."
  ([ctx command] (send-sync! ctx command nil))
  ([{:keys [device request* now-us-fn sleep-fn poll-fn poll-window-us] :as ctx} command
    {:keys [allow-occluded allow-stale]}]
   (let [deadline (+ (now-us-fn) poll-window-us)
         op (:dao.nao.wgpu/op command)
         request (swap! request* word/add word/one)
         result (stream/append! device (assoc command :dao.nao.wgpu/request request))]
     (loop [polled? false]
       (let [events (request-events ctx request)]
         (cond
           (or (and allow-occluded (refusals/occlusion-refusal? events))
               (and allow-stale (refusals/stale-refusal? events)))
           (do (prune-request-facts! ctx request) events)

           (or (not= :dao.stream/ok (:dao.stream/outcome result))
               (has-event? events :dao.nao.wgpu/refused)
               (terminal-failure? events))
           (do
             (prune-request-facts! ctx request)
             (throw (ex-info "GPU command failed" {:op op :result result :facts events})))

           (has-event? events :dao.nao.wgpu/submitted)
           (do (prune-request-facts! ctx request) events)

           (< (now-us-fn) deadline)
           (do
             (when (and polled? (< (+ (now-us-fn) 250) deadline))
               (sleep-fn))
             (poll-fn device)
             (recur true))

           :else
           (do
             (prune-request-facts! ctx request)
             (throw (ex-info "GPU command timed out" {:op op :facts events})))))))))


(defn open-offscreen-device!
  "Open a native offscreen WGPU device with 8 MiB facts admission and install
   the Earth/Moon mesh program. Stores the resulting GPU map in `gpu*`."
  ([gpu*] (open-offscreen-device! gpu* {}))
  ([gpu* opts]
   (let [open-fn (or (:open-device-fn opts)
                     #(batch/open-device! nil {:facts {:admission facts-admission}}))
         gpu (make-offscreen-gpu (open-fn) opts)]
     (reset! gpu* gpu)
     (batch/install-program! send-sync! (:ctx gpu))
     gpu)))


(defn close-device!
  "Close the offscreen native GPU device and inspect the close outcome.
   Retains `gpu*` ownership on failure so callers can inspect or retry.
   Returns {:ok? true ...} on success or {:ok? false :error ... :result ...}
   on transport error or exception."
  ([gpu*] (close-device! gpu* nil))
  ([gpu* close-fn]
   (if-let [{:keys [ctx] :as entry} @gpu*]
     (let [device (:device ctx)
           closer (or close-fn (:close-fn ctx) stream/close!)]
       (try
         (let [res (closer device)
               ok? (or (nil? res)
                       (= :dao.stream/ok (:dao.stream/outcome res)))]
           (if ok?
             (do
               (compare-and-set! gpu* entry nil)
               {:ok? true :result res})
             {:ok? false
              :result res
              :error (ex-info "Native GPU device close failed" {:result res})}))
         (catch #?(:cljd Object :cljs :default :default Exception) e
           {:ok? false
            :error e})))
     {:ok? true})))


(defn configure-offscreen!
  "Configure offscreen depth and RGBA8 color output textures for `target-metrics`."
  [ctx state {:keys [pixel-width pixel-height] :as target-metrics}]
  (let [extent [pixel-width pixel-height 1]]
    (batch/put-depth! send-sync! ctx extent)
    (batch/put! send-sync! ctx :output {:dao.nao.wgpu/kind :texture
                                        :dao.nao.wgpu/format :rgba8unorm
                                        :dao.nao.wgpu/extent extent
                                        :dao.nao.wgpu/usage #{:render-attachment :copy-src}})
    (swap! state assoc :metrics target-metrics :capturable-id nil)))


(defn- noop-configure!
  [_ctx _state _metrics]
  nil)


(defn poll-pass!
  "Poll an outstanding :pending-pass without discarding it on partial poll windows.
   Commits planned resource revisions ONLY upon observing :dao.nao.wgpu/submitted.
   Rolls back cleanly (leaving @(:refs ctx) untouched) on :dao.nao.wgpu/refused.
   Treats terminal failure events and max pending age expiration as failures."
  [{:keys [device now-us-fn now-ms-fn sleep-fn poll-fn poll-window-us max-pending-ms] :as ctx} state]
  (if-let [{:keys [request result prepared origin started-ms]} (:pending-pass @state)]
    (let [deadline (+ (now-us-fn) poll-window-us)
          now-ms-fn (or now-ms-fn now-ms)
          max-age-ms (or max-pending-ms default-max-pending-ms)]
      (loop [polled? false]
        (let [events (request-events ctx request)]
          (cond
            (or (not= :dao.stream/ok (:dao.stream/outcome result))
                (terminal-failure? events))
            (do
              (swap! state assoc :pending-pass nil)
              (prune-request-facts! ctx request)
              (throw (ex-info "GPU pass failed" {:op :dao.nao.wgpu/pass :result result :facts events})))

            (or (refusals/occlusion-refusal? events)
                (refusals/stale-refusal? events))
            (do
              (swap! state assoc :pending-pass nil)
              (prune-request-facts! ctx request)
              (batch/finish-frame! noop-configure! ctx state prepared events)
              {:status :refused :outcome :skipped :origin origin :facts events})

            (has-event? events :dao.nao.wgpu/refused)
            (do
              (swap! state assoc :pending-pass nil)
              (prune-request-facts! ctx request)
              (throw (ex-info "GPU pass refused" {:op :dao.nao.wgpu/pass :result result :facts events})))

            (has-event? events :dao.nao.wgpu/submitted)
            (do
              (swap! state assoc :pending-pass nil)
              (prune-request-facts! ctx request)
              (batch/finish-frame! noop-configure! ctx state prepared events)
              {:status :submitted :origin origin :facts events})

            (< (now-us-fn) deadline)
            (do
              (when (and polled? (< (+ (now-us-fn) 250) deadline))
                (sleep-fn))
              (poll-fn device)
              (recur true))

            (and started-ms (>= (- (now-ms-fn) started-ms) max-age-ms))
            (do
              (swap! state assoc :pending-pass nil)
              (prune-request-facts! ctx request)
              (throw (ex-info "GPU pass timed out"
                              {:op :dao.nao.wgpu/pass
                               :origin origin
                               :elapsed-ms (- (now-ms-fn) started-ms)
                               :max-pending-ms max-age-ms
                               :facts events})))

            :else
            {:status :pending :origin origin}))))
    {:status :idle}))


(defn submit-pass!
  "Submit a prepared pass command, retaining its planned revisions and origin
   metadata until authoritative :submitted or :refused arrives."
  [{:keys [device request* now-ms-fn] :as ctx} state prepared origin]
  (let [request (swap! request* word/add word/one)
        result (stream/append! device (assoc (:command prepared) :dao.nao.wgpu/request request))
        started-ms ((or now-ms-fn now-ms))]
    (swap! state assoc :pending-pass {:request request
                                      :result result
                                      :prepared prepared
                                      :origin origin
                                      :started-ms started-ms})
    (poll-pass! ctx state)))


(defn- decode-readback-pixels
  [fact width height]
  (let [data (:dao.nao.wgpu/data fact)
        padded #?(:cljd (convert/base64Decode data)
                  :default (base64/decode data))
        pitch (* width 4)
        out (bytes/alloc (* height pitch))]
    (dotimes [y height]
      (bytes/copy! padded (* y (:dao.nao.wgpu/stride fact)) out (* y pitch) pitch))
    out))


(defn poll-readback!
  "Poll an outstanding :pending-readback without discarding its originating
   frame metadata on partial poll windows.
   Treats terminal failure events and max pending age expiration as failures."
  [{:keys [device now-us-fn now-ms-fn sleep-fn poll-fn poll-window-us max-pending-ms] :as ctx} state]
  (if-let [{:keys [request result origin started-ms]} (:pending-readback @state)]
    (let [deadline (+ (now-us-fn) poll-window-us)
          now-ms-fn (or now-ms-fn now-ms)
          max-age-ms (or max-pending-ms default-max-pending-ms)]
      (loop [polled? false]
        (let [events (request-events ctx request)]
          (cond
            (or (not= :dao.stream/ok (:dao.stream/outcome result))
                (has-event? events :dao.nao.wgpu/refused)
                (terminal-failure? events))
            (do
              (swap! state assoc :pending-readback nil)
              (prune-request-facts! ctx request)
              (throw (ex-info "GPU readback failed" {:op :dao.nao.wgpu/readback :result result :facts events})))

            (has-event? events :dao.nao.wgpu/readback-ready)
            (do
              (swap! state assoc :pending-readback nil)
              (prune-request-facts! ctx request)
              (let [fact (first (filter :dao.nao.wgpu/data events))
                    pixels (when fact
                             (decode-readback-pixels fact (:width origin) (:height origin)))]
                (if pixels
                  {:status :ready :pixels pixels :origin origin :facts events}
                  {:status :failed :origin origin :facts events})))

            (has-event? events :dao.nao.wgpu/readback-failed)
            (do
              (swap! state assoc :pending-readback nil)
              (prune-request-facts! ctx request)
              {:status :failed :origin origin :facts events})

            (< (now-us-fn) deadline)
            (do
              (when (and polled? (< (+ (now-us-fn) 250) deadline))
                (sleep-fn))
              (poll-fn device)
              (recur true))

            (and started-ms (>= (- (now-ms-fn) started-ms) max-age-ms))
            (do
              (swap! state assoc :pending-readback nil)
              (prune-request-facts! ctx request)
              (throw (ex-info "GPU readback timed out"
                              {:op :dao.nao.wgpu/readback
                               :origin origin
                               :elapsed-ms (- (now-ms-fn) started-ms)
                               :max-pending-ms max-age-ms
                               :facts events})))

            :else
            {:status :pending :origin origin}))))
    {:status :idle}))


(defn start-readback!
  "Start an offscreen RGBA8 readback tagged with originating frame metadata
   {:render-id :frame :epoch :width :height :req}."
  [{:keys [device refs request* now-ms-fn] :as ctx} state {:keys [width height] :as origin}]
  (let [request (swap! request* word/add word/one)
        command {:dao.nao.wgpu/op :dao.nao.wgpu/readback
                 :dao.nao.wgpu/format :rgba8unorm
                 :dao.nao.wgpu/source (assoc (:output @refs) :rect [0 0 width height])
                 :dao.nao.wgpu/request request}
        result (stream/append! device command)
        started-ms ((or now-ms-fn now-ms))]
    (swap! state assoc :pending-readback {:request request
                                          :result result
                                          :origin origin
                                          :started-ms started-ms})
    (poll-readback! ctx state)))


(defn offscreen-busy?
  "Return true when an offscreen GPU has an unsettled pass or readback."
  [gpu]
  (boolean
    (when-let [state (:state gpu)]
      (let [s @state]
        (or (:pending-pass s) (:pending-readback s))))))


(defn- origin-current?
  [origin current-epoch target-metrics]
  (and (= (:epoch origin) current-epoch)
       (= (:width origin) (:pixel-width target-metrics))
       (= (:height origin) (:pixel-height target-metrics))))


(defn advance-window-pending!
  "Advance any in-flight windowed pass or readback. Settles completed/stale
   work against its originating request via `(settle! origin reply)`.
   Catches delayed pass refusals, device loss, and readback transport failures,
   settling the originating request with {:status :failed ...} and invoking
   `(on-render-failure origin reply)` when provided.
   Returns :idle, :pending, :completed, or :failed."
  ([gpu current-epoch target-metrics on-pixels! settle!]
   (advance-window-pending! gpu current-epoch target-metrics on-pixels! settle! nil))
  ([{:keys [ctx state]} current-epoch target-metrics on-pixels! settle! on-render-failure]
   (let [pending-rb (:pending-readback @state)
         pending-pass (:pending-pass @state)
         origin (or (:origin pending-rb) (:origin pending-pass))]
     (if-not origin
       :idle
       (let [outcome
             (try
               (cond
                 pending-rb
                 (let [{:keys [status pixels origin facts]} (poll-readback! ctx state)]
                   (case status
                     :pending :pending
                     :ready (do
                              (if (origin-current? origin current-epoch target-metrics)
                                (do
                                  (on-pixels! pixels (:width origin) (:height origin) origin)
                                  (settle! origin {:status :presented}))
                                (settle! origin {:status :skipped}))
                              :completed)
                     :failed (if (origin-current? origin current-epoch target-metrics)
                               {:failed-origin origin
                                :reply {:status :failed
                                        :message "GPU readback failed"
                                        :facts facts}}
                               (do
                                 (settle! origin {:status :skipped})
                                 :completed))
                     :idle))

                 pending-pass
                 (let [{:keys [status origin]} (poll-pass! ctx state)]
                   (case status
                     :pending :pending
                     :refused (do
                                (settle! origin {:status :skipped})
                                :idle)
                     :submitted (if (origin-current? origin current-epoch target-metrics)
                                  (let [{rb-status :status :keys [pixels facts]}
                                        (start-readback! ctx state origin)]
                                    (case rb-status
                                      :pending :pending
                                      :ready (do
                                               (on-pixels! pixels (:width origin) (:height origin) origin)
                                               (settle! origin {:status :presented})
                                               :completed)
                                      :failed {:failed-origin origin
                                               :reply {:status :failed
                                                       :message "GPU readback failed"
                                                       :facts facts}}))
                                  (do
                                    ;; Pass committed its refs; discard stale frame without readback.
                                    (settle! origin {:status :skipped})
                                    :idle))
                     :idle))

                 :else :idle)
               (catch #?(:cljd Object :cljs :default :default Exception) e
                 {:failed-origin origin
                  :reply {:status :failed
                          :message (or (ex-message e) (str e))
                          :error e}}))]
         (if (map? outcome)
           (let [{:keys [failed-origin reply]} outcome]
             (settle! failed-origin reply)
             (when on-render-failure
               (on-render-failure failed-origin reply))
             :failed)
           outcome))))))


(defn- ensure-textures!
  [ctx state textures assets-fn]
  (when (or (nil? (:cache @state)) (not= textures (:textures @state)))
    (let [assets (if assets-fn (assets-fn textures) textures)]
      (swap! state assoc
             :textures textures
             :cache (batch/textures! send-sync! ctx state assets)))))


(defn render-window!
  "Execute or advance a windowed offscreen GPU render request.
   - If a prior pass or readback is still in-flight, advances it and settles
     against its originating request; returns {:status :skipped} for the new req
     so an earlier GPU frame is never attributed to a later scene request.
   - If the new pass or readback does not finish within the poll window, returns
     nil so the request remains pending in the session until settled later.
   Options map:
   - :target-metrics     clamped {:pixel-width :pixel-height :dpi-scale}
   - :current-epoch      current session epoch
   - :textures           current host texture map
   - :assets-fn          optional (fn [textures] assets-map) for batch/textures!
   - :on-pixels!         (fn [pixels width height origin] ...)
   - :settle!            (fn [origin reply] ...)
   - :on-render-failure  optional (fn [origin reply] ...) for deferred failures"
  [{:keys [ctx state] :as gpu}
   {:keys [id epoch frame] :as req}
   {:keys [target-metrics current-epoch textures assets-fn on-pixels! settle! on-render-failure]}]
  (let [pending-status (if (offscreen-busy? gpu)
                         (advance-window-pending! gpu current-epoch target-metrics on-pixels! settle! on-render-failure)
                         :idle)]
    (if (not= :idle pending-status)
      {:status :skipped}
      (do
        (when (not= target-metrics (:metrics @state))
          (configure-offscreen! ctx state target-metrics))
        (ensure-textures! ctx state textures assets-fn)
        (let [origin {:render-id id
                      :frame frame
                      :epoch epoch
                      :width (:pixel-width target-metrics)
                      :height (:pixel-height target-metrics)
                      :req req}
              prepared (batch/present-frame! send-sync! ctx state (:cache @state) batch/limits frame)
              {:keys [status]} (submit-pass! ctx state prepared origin)]
          (case status
            :pending nil
            :refused {:status :skipped}
            :submitted (if (origin-current? origin current-epoch target-metrics)
                         (let [{rb-status :status :keys [pixels facts]}
                               (start-readback! ctx state origin)]
                           (case rb-status
                             :pending nil
                             :ready (do
                                      (on-pixels! pixels (:width origin) (:height origin) origin)
                                      {:status :presented})
                             :failed {:status :failed
                                      :message "GPU readback failed"
                                      :facts facts}))
                         {:status :skipped})))))))


(defn render-offscreen!
  "Execute a synchronous offscreen render (headless oracle path), polling the
   causal pass until :submitted or :refused within `timeout-ms` (default 5000)."
  ([gpu req textures] (render-offscreen! gpu req textures {}))
  ([{:keys [ctx state]} {:keys [frame metrics id epoch] :as req} textures
    {:keys [assets-fn timeout-ms] :or {timeout-ms 5000}}]
   (let [now-ms-fn (:now-ms-fn ctx)
         deadline (+ (now-ms-fn) timeout-ms)]
     (swap! state assoc :capturable-id nil)
     (when (not= metrics (:metrics @state))
       (configure-offscreen! ctx state metrics))
     (ensure-textures! ctx state textures assets-fn)
     (let [origin {:render-id id
                   :frame frame
                   :epoch epoch
                   :width (:pixel-width metrics)
                   :height (:pixel-height metrics)
                   :req req}
           prepared (batch/present-frame! send-sync! ctx state (:cache @state) batch/limits frame)]
       (loop [res (submit-pass! ctx state prepared origin)]
         (case (:status res)
           :submitted (do
                        (swap! state assoc :capturable-id id)
                        {:status :offscreen-submitted})
           :refused {:status :skipped}
           :pending (if (< (now-ms-fn) deadline)
                      (recur (poll-pass! ctx state))
                      (throw (ex-info "Offscreen pass timed out"
                                      {:render-id id
                                       :width (:pixel-width metrics)
                                       :height (:pixel-height metrics)})))))))))


(defn capture-offscreen!
  "Capture RGBA8 pixels from the most recently submitted offscreen render,
   polling the readback until ready within `timeout-ms` (default 5000)."
  ([gpu req] (capture-offscreen! gpu req {}))
  ([{:keys [ctx state]} {:keys [render-id epoch]} {:keys [timeout-ms] :or {timeout-ms 5000}}]
   (let [{:keys [metrics last-lowered capturable-id]} @state
         {:keys [pixel-width pixel-height]} metrics
         now-ms-fn (:now-ms-fn ctx)
         deadline (+ (now-ms-fn) timeout-ms)]
     (when-not (= render-id capturable-id)
       (throw (ex-info "Offscreen frame is unavailable" {:render-id render-id})))
     (let [origin {:render-id render-id
                   :epoch epoch
                   :width pixel-width
                   :height pixel-height}]
       (loop [res (start-readback! ctx state origin)]
         (case (:status res)
           :ready {:status :captured
                   :width pixel-width
                   :height pixel-height
                   :lowered last-lowered
                   :pixels (:pixels res)}
           :pending (if (< (now-ms-fn) deadline)
                      (recur (poll-readback! ctx state))
                      (throw (ex-info "Offscreen readback timed out"
                                      {:render-id render-id
                                       :width pixel-width
                                       :height pixel-height})))
           (throw (ex-info "Offscreen readback failed"
                           {:render-id render-id
                            :width pixel-width
                            :height pixel-height
                            :facts (:facts res)}))))))))
