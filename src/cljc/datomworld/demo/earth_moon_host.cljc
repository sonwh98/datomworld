(ns datomworld.demo.earth-moon-host
  "Portable Earth/Moon Boundary 1 ringbuffer host driver and offscreen native
   dao.nao.wgpu causal pass & readback state machine."
  (:require #?(:cljd ["dart:convert" :as convert]
               :default [dao.stream.base64 :as base64])
            #?(:cljd ["dart:core" :as core])
            [dao.host.bytes :as bytes]
            [dao.nao.wgpu :as gpu]
            [dao.nao.wgpu.word :as word]
            [dao.stream :as stream]
            [dao.stream.ringbuffer :as rb]
            [datomworld.demo.earth-moon-batch-core :as batch]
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
;; Part A — Shared Boundary 1 ringbuffer driver
;; =============================================================================

(defn ring
  "Create a dao.stream.ringbuffer with the given capacity."
  [capacity]
  (:dao.stream/handle (rb/create! {:dao.stream/type rb/transport-type
                                   rb/capacity-key capacity})))


(defn open-connection
  "Create a Boundary 1 Earth/Moon host connection with cap-64 requests/facts
   ringbuffers and a session state atom. Optional extra keys in `opts` are
   attached to the returned host map (e.g. :interpret!, :on-state, :on-reply,
   :throw-on-failure?, :on-render-failure)."
  ([] (open-connection {}))
  ([opts]
   (let [requests (ring 64)
         facts (ring 64)]
     (merge opts
            {:requests requests
             :facts facts
             :request-cursor (atom (session/reader requests))
             :session (atom (assoc (session/initial)
                                   :fact-cursor (session/reader facts)))}))))


(defn publish!
  "Emit a fact onto the Boundary 1 facts ringbuffer and drain into session."
  [{:keys [facts session on-state]} fact]
  (session/emit! facts fact)
  (let [state (swap! session session/drain! facts)]
    (when on-state
      (on-state state))
    state))


(defn reply!
  "Publish an epoch-matched reply for `req` and return the settled reply."
  [{:keys [session on-reply] :as host} {:keys [id epoch] :as req} reply]
  (when on-reply
    (on-reply host req reply))
  (publish! host (assoc reply :fact :earth-moon/reply :id id :epoch epoch))
  (:reply @session))


(defn asset-reply!
  "Publish an asynchronous asset reply only when the session is still ready in
   the originating epoch with `req` still pending."
  [{:keys [session] :as host} {:keys [id epoch] :as req} reply]
  (let [state @session]
    (when (and (= :ready (:phase state))
               (= epoch (:epoch state))
               (= req (get-in state [:pending id])))
      (reply! host req reply))))


(defn close-connection!
  "Close Boundary 1 requests and facts ringbuffers and drain remaining facts."
  [{:keys [requests facts session]}]
  (stream/close! requests)
  (stream/close! facts)
  (swap! session session/drain! facts))


(defn exchange!
  "Issue a Boundary 1 request, read it from the requests ringbuffer, invoke
   `interpret!` (or `(:interpret! host)`), and settle synchronous replies.
   Async operations return nil from `interpret!` and settle later via `reply!`."
  ([host op data]
   (exchange! host (:interpret! host) op data))
  ([{:keys [requests request-cursor session throw-on-failure? on-render-failure] :as host}
    interpret! op data]
   (let [[state request] (session/request @session op data)]
     (session/emit! requests request)
     (reset! session state)
     (let [result (stream/next requests @request-cursor)]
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
         settled)))))


(defn surface!
  "Publish a surface change with an incremented epoch when metrics or
   availability changed. Retires any pending :earth-moon/read-asset requests in
   their originating epoch and reissues them in the new epoch. Returns the new
   session state if a surface change was published, or nil otherwise."
  [{:keys [session] :as host} new-metrics available?]
  (let [state (some-> session deref)]
    (when (and (= :ready (:phase state))
               (or (not= new-metrics (:metrics state))
                   (not= available? (:available? state))))
      (let [reads (filterv #(= :earth-moon/read-asset (:op %)) (vals (:pending state)))]
        (doseq [req reads]
          (reply! host req {:status :superseded}))
        (let [next-state (publish! host {:fact :earth-moon/surface
                                         :epoch (inc (:epoch state))
                                         :metrics new-metrics
                                         :available? available?})]
          (doseq [{:keys [asset]} reads]
            (exchange! host :earth-moon/read-asset {:asset asset}))
          next-state)))))


(defn tick!
  "Publish a :earth-moon/tick fact for the current epoch when the session is ready."
  ([host] (tick! host (now-ms)))
  ([{:keys [session] :as host} time-ms]
   (when (= :ready (:phase (some-> session deref)))
     (publish! host {:fact :earth-moon/tick
                     :epoch (:epoch @session)
                     :time-ms time-ms}))))


(defn input!
  "Publish a :earth-moon/input fact for the current epoch when the session is ready."
  [{:keys [session] :as host} packet]
  (when (= :ready (:phase (some-> session deref)))
    (publish! host {:fact :earth-moon/input
                    :epoch (:epoch @session)
                    :packet packet})))


(defn stop!
  "Publish a :earth-moon/stop fact for the current epoch when the session is ready."
  [{:keys [session] :as host}]
  (when (= :ready (:phase (some-> session deref)))
    (publish! host {:fact :earth-moon/stop
                    :epoch (:epoch @session)})))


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
