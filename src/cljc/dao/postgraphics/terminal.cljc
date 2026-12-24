(ns dao.postgraphics.terminal
  "Shared terminal binding over a DaoStream v2 frame handle.

   The binding is a value, not a listener: `bind` mints a cursor and returns
   it, and the host calls `step` when it chooses — one `next` per call.
   Nothing is registered with the stream and nothing is invoked from inside a
   stream operation; cadence belongs to the host ticker that owns `step`."
  (:require [dao.stream :as stream]
            [dao.postgraphics.math :as math]))


(defn new-generation-id
  []
  #?(:clj (str (java.util.UUID/randomUUID))
     :cljs (str (random-uuid))
     :cljd (str (rand-int 2147483647)
                "-" (rand-int 2147483647)
                "-" (rand-int 2147483647))))


(declare emit-signal! transport-lost!)


(defn rejection-reason
  [e]
  (or (get (ex-data e) :dao.postgraphics/reason) :validation-failure))


(defn reset-signal
  [generation-id]
  {:message/kind :dao.terminal/reset, :generation-id generation-id})


(defn rejection-signal
  [submission-id reason]
  {:message/kind :dao.terminal/rejection,
   :submission-id submission-id,
   :reason reason})


(defn frame-skipped-signal
  [submission-id]
  {:message/kind :dao.terminal/frame-skipped, :submission-id submission-id})


(defn protocol-error-signal
  [error-kind frame-id]
  {:message/kind :dao.terminal/protocol-error,
   :error/kind error-kind,
   :frame-id frame-id})


(defn transport-error-signal
  "Protocol error for a frame stream the terminal can no longer read.
   stream-outcome is the DaoStream `next` outcome that stopped the binding;
   frame-id is the last presented frame's id, or nil if none was presented."
  [stream-outcome frame-id]
  (assoc (protocol-error-signal :dao.terminal/transport-error frame-id)
         :dao.stream/outcome stream-outcome))


(defn put-frame!
  "Append frame to the frame handle and return the append outcome map.
   Wakes nothing; a bound terminal observes the frame on its next `step`."
  [frame-handle frame]
  (stream/append! frame-handle frame))


(defn bind
  "Return a terminal binding value over frame-handle.

   The cursor is minted at :dao.stream/newest, so the terminal presents what
   arrives after it binds. The reset signal is appended to :signal-handle.
   If minting does not answer ok, the binding holds no cursor and its first
   `step` reports :error.

   `:next-submission-id` allocates positive terminal-local submission ids.
   `:submission-id` exposes that next id to async presenters; synchronous
   bindings retain the legacy zero-based ingress count (presented, rejected,
   or skipped). Neither is a stream position.
   `:presented-frame-id` is the id of the last presented frame:
   nil until the first presentation, then 0, 1, ...; rejections and skips do
   not advance it."
  [frame-handle
   {:keys [validate-frame! present-frame! signal-handle generation-id
           generation-id-fn async? ack-timeout-ms max-outbound],
    :or {validate-frame! identity,
         present-frame! (fn [_] nil),
         generation-id-fn new-generation-id}}]
  (when-not (and (math/finite-number? (or ack-timeout-ms 1000))
                 (pos? (or ack-timeout-ms 1000)) (integer? (or max-outbound 64))
                 (>= (or max-outbound 64) 3))
    (throw (ex-info "Positive ack timeout and outbound capacity >= 3 required" {})))
  (let [generation-id (or generation-id (generation-id-fn))
        minted (stream/cursor frame-handle :dao.stream/newest)]
    (emit-signal! {:frame-handle frame-handle,
                   :cursor (when (= :dao.stream/ok (:dao.stream/outcome minted))
                             (:dao.stream/cursor minted)),
                   :generation-id generation-id,
                   :generation-id-fn generation-id-fn,
                   :async? async?, :ack-timeout-ms (or ack-timeout-ms 1000),
                   :max-outbound (or max-outbound 64), :lifecycle :preparation,
                   :outbound-pending [],
                   :submission-id (if async? 1 0), :next-submission-id 1,
                   :presented-frame-id nil,
                   :closed? false,
                   :validate-frame! validate-frame!,
                   :present-frame! present-frame!,
                   :signal-handle signal-handle} (reset-signal generation-id))))


(defn flush-outbound!
  "Retry retained signals in FIFO order. Returns the updated binding."
  [binding]
  (loop [b binding]
    (if-let [signal (first (:outbound-pending b))]
      (let [result (if-let [h (:signal-handle b)]
                     (stream/append! h signal)
                     {:dao.stream/outcome :dao.stream/ok})]
        (if (= :dao.stream/ok (:dao.stream/outcome result))
          (recur (update b :outbound-pending #(vec (rest %))))
          (let [b (assoc b :signal-outcome result)]
            (if (or (= :dao.stream/full (:dao.stream/outcome result))
                    (:dao.stream/retry? result)
                    (:transport-disconnected? b))
              b
              (transport-lost! b)))))
      b)))


(defn emit-signal!
  "Retain a signal in the binding's bounded FIFO and try delivery. Caller
   retains the returned binding on every outcome, including full/closed."
  [binding signal]
  (when (>= (count (:outbound-pending binding)) (:max-outbound binding 64))
    (throw (ex-info "Terminal outbound queue exhausted" {:signal signal})))
  (flush-outbound! (update binding :outbound-pending (fnil conj []) signal)))


(defn begin-submission!
  "Allocate an ingress id and record a frozen attempt without acknowledging
   presentation. A retry retains that id. Returns a new binding, like step."
  [binding attempt]
  (let [pending (:pending-submission binding)
        submission-id (if pending (:submission-id pending) (:next-submission-id binding))
        _ (when-not (and (integer? submission-id) (<= 1 submission-id 9007199254740991))
            (math/reject! :resource-exhausted "Submission ID exhausted"))
        attempt (assoc (merge pending attempt)
                       :req-id (or (:req-id attempt) (:req/id attempt) (:req-id pending))
                       :submission-id submission-id
                       :generation-id (:generation-id binding))]
    (when-not (and (some? (:req-id attempt)) (some? (:device-epoch attempt)))
      (throw (ex-info "Submission requires request id and device epoch" {})))
    (cond-> (assoc binding :lifecycle :outbound-pending :pending-submission attempt
                   :device-epoch (:device-epoch attempt) :append-accepted? false)
      (nil? pending) (update :submission-id inc)
      (nil? pending) (update :next-submission-id inc))))


(defn submission-accepted!
  "Enter awaiting-ack after append succeeds, using the latest explicit tick.
   With no tick yet, retain acceptance until the first tick arrives."
  ([binding]
   (submission-accepted! binding (:timestamp-ms binding)))
  ([binding timestamp-ms]
   (if (and (:pending-submission binding) (= :outbound-pending (:lifecycle binding)))
     (if (some? timestamp-ms)
       (assoc binding :lifecycle :awaiting-ack :ack-start-ms timestamp-ms
              :append-accepted? false
              :ack-deadline-ms (+ timestamp-ms (:ack-timeout-ms binding 1000)))
       (assoc binding :append-accepted? true))
     binding)))


(defn ack-presentation!
  [binding ack]
  (let [p (:pending-submission binding)]
    (if (and (or (= :awaiting-ack (:lifecycle binding))
                 (and (= :outbound-pending (:lifecycle binding))
                      (:append-accepted? binding)))
             p
             (= (:generation-id binding) (:generation-id ack) (:generation-id p))
             (= (:device-epoch p) (:device-epoch ack))
             (= (:req-id p) (or (:req/id ack) (:req-id ack))))
      (let [frame-id (if-some [id (:presented-frame-id binding)] (inc id) 0)
            b (assoc binding :pending-submission nil :lifecycle :terminal-outcome
                     :presented-frame-id frame-id :ack-deadline-ms nil
                     :append-accepted? false)]
        (if (contains? p :geometry-report)
          (emit-signal! b {:message/kind :dao.terminal/presented-geometry
                           :generation-id (:generation-id b)
                           :coordinate-space-id (:coordinate-space-id p)
                           :frame-id frame-id
                           :nodes (filterv (fn [node]
                                             (if-let [[_ _ w h] (:screen-rect node)]
                                               (and (pos? w) (pos? h)) true))
                                           (:geometry-report p))})
          b))
      binding)))


(defn drop-submission!
  [binding]
  (if-let [p (:pending-submission binding)]
    (emit-signal! (assoc binding :pending-submission nil :lifecycle :terminal-outcome
                         :ack-deadline-ms nil)
                  (frame-skipped-signal (:submission-id p)))
    binding))


(defn transport-lost!
  "Abort in-flight work once. A bumped-epoch ready fact is required to resume."
  [binding]
  (drop-submission! (assoc binding :transport-disconnected? true :resources {})))


(defn handle-event!
  "Advance using explicit GPU facts and surface ticks; never reads a clock."
  [binding event]
  (if (and (:dao.stream/outcome event)
           (not= :dao.stream/ok (:dao.stream/outcome event))
           (not= :dao.stream/blocked (:dao.stream/outcome event)))
    (transport-lost! binding)
    (case (:event event)
      :wgpu/frame-presented (ack-presentation! binding event)
      :wgpu/device-lost
      (if (or (:transport-disconnected? binding)
              (and (:device-epoch event) (not= (:device-epoch event) (:device-epoch binding))))
        binding
        (transport-lost! binding))
      :wgpu/ready
      (if (and (:transport-disconnected? binding)
               (> (:device-epoch event) (:device-epoch binding -1)))
        (let [g ((:generation-id-fn binding))]
          (emit-signal! (assoc binding :generation-id g
                               :device-epoch (:device-epoch event)
                               :transport-disconnected? false
                               :presented-frame-id nil :submission-id (if (:async? binding) 1 0)
                               :next-submission-id 1)
                        (reset-signal g)))
        binding)
      :surface/tick
      (let [b (assoc binding :timestamp-ms (:timestamp-ms event))
            b (if (:append-accepted? b) (submission-accepted! b) b)]
        (if (and (= :awaiting-ack (:lifecycle b))
                 (>= (:timestamp-ms event) (:ack-deadline-ms b)))
          (assoc (drop-submission! b) :transport-disconnected? true :resources {})
          (flush-outbound! b)))
      binding)))


(defn- accept-frame!
  [binding frame]
  (try
    ((:validate-frame! binding) frame)
    (let [attempt ((:present-frame! binding) frame)
          b (begin-submission! (assoc binding :lifecycle :preparation)
                               (if (:async? binding) attempt
                                   (merge (when (map? attempt)
                                            (select-keys attempt [:geometry-report :coordinate-space-id]))
                                          {:req-id (or (when (map? attempt) (or (:req-id attempt) (:req/id attempt)))
                                                       (:next-submission-id binding))
                                           :device-epoch (or (when (map? attempt) (:device-epoch attempt))
                                                             (:device-epoch binding)
                                                             0)})))]
      (if (:async? binding)
        {:binding b :status :outbound-pending}
        (let [b (submission-accepted! b (:timestamp-ms binding 0))
              p (:pending-submission b)]
          {:binding (ack-presentation! b p) :status :presented})))
    (catch #?(:clj Exception :cljs :default :cljd Object) e
      {:binding (emit-signal! (assoc binding :lifecycle :terminal-outcome)
                              (merge (rejection-signal (:submission-id binding) (rejection-reason e))
                                     (select-keys (ex-data e) [:target/id :target/uninitialized?
                                                               :expected-revision :actual-revision
                                                               :surface/id :foreign/id :event :code :budget
                                                               :xr/session-epoch :xr/frame-seq])))
       :status :rejected})))


(defn step
  "Read at most one frame. Async submissions return :outbound-pending;
   synchronous submissions return :presented or :rejected. Retained signals,
   in-flight submissions, and epoch recovery block ingress.

   On a frame-lane gap adopt the recovery cursor and account one skip.
   End or invalid transport outcomes close the binding. The optional second
   argument is a read already obtained at the binding cursor."
  ([binding] (step binding nil))
  ([{:keys [frame-handle cursor closed? submission-id presented-frame-id]
     :as binding} ingress-read]
   (let [binding (flush-outbound! binding)]
     (cond
       closed? {:binding binding :status :closed}
       (or (:pending-submission binding) (seq (:outbound-pending binding))
           (:transport-disconnected? binding))
       {:binding binding :status :blocked}
       :else
       (let [read (or ingress-read
                      (if (some? cursor)
                        (stream/next frame-handle cursor)
                        {:dao.stream/outcome :dao.stream/invalid-cursor}))
             outcome (:dao.stream/outcome read)]
         (case outcome
           :dao.stream/ok
           (let [{b :binding status :status} (accept-frame! binding (:dao.stream/value read))]
             {:binding (assoc b :cursor (:dao.stream/cursor read)
                              :next-submission-id (if (= :rejected status)
                                                    (inc (:next-submission-id binding))
                                                    (:next-submission-id b))
                              :submission-id (if (= :rejected status)
                                               (inc submission-id)
                                               (:submission-id b)))
              :status status})
           :dao.stream/blocked {:binding binding :status :blocked}
           :dao.stream/gap
           {:binding (-> binding
                         (emit-signal! (frame-skipped-signal submission-id))
                         (assoc :cursor (:dao.stream/cursor read)
                                :submission-id (inc submission-id)
                                :next-submission-id (inc (:next-submission-id binding))))
            :status :gap}
           {:binding (-> binding
                         (emit-signal! (transport-error-signal outcome presented-frame-id))
                         (assoc :closed? true))
            :status (if (= :dao.stream/end outcome) :end :error)}))))))


(def ^:private progress-statuses #{:presented :rejected :gap})


(defn step-until-blocked
  "Call `step` until it stops making progress or max-steps calls have run.
   Returns the last {:binding :status}; status :blocked, :end, :error or
   :closed means the binding is idle, a progress status means the bound was
   reached with frames still pending."
  ([binding] (step-until-blocked binding 64))
  ([binding max-steps]
   (loop [binding binding
          n 0]
     (let [{binding' :binding, status :status, :as result} (step binding)]
       (if (and (contains? progress-statuses status) (< (inc n) max-steps))
         (recur binding' (inc n))
         result)))))


(defn close
  "Mark binding closed. Nothing is registered, so nothing is unregistered."
  [binding]
  (assoc binding :closed? true))
