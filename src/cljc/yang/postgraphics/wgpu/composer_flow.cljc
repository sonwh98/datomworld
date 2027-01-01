(ns yang.postgraphics.wgpu.composer-flow
  "Live Flow cadence driver, explicit gap-handling bridge, and single-writer
   device arbitration wrapper for yang.postgraphics.wgpu.composer.

   Uses flow/normalize-live -> flow/boot! -> bounded flow/step! -> flow/close!
   (never finite pipe/evaluate), wiring the three §4.2 channel classes
   separately:
     1. Snapshot channels  (:evicting-snapshot / :adopt)
     2. Static / finite    (:complete / :halt)
     3. Device channels    (:complete / :halt or :evicting-command-with-reconcile / :reconcile)

   Bounded residency is structural:
     - Finite :complete generations are sealed and rotated, carrying the
       reducer checkpoint, once they reach their declared event or byte limit.
     - Session output and diagnostic windows, the gap history and the arbiter
       histories are bounded windows.
   A device gap, a failed or uncertain handoff, or an epoch loss fences the
   composer and the arbiter. Only an explicit :recover event on the strictly
   newer adopted epoch unfreezes the composer, and only confirm-recovery!
   unfreezes the arbiter after that.
   Device commands never run inside a retryable transition: a submission
   reserves the single device slot in one committed transition, executes
   outside every atom, then commits the settlement it observed."
  (:require
    [dao.nao.wgpu.boundary :as boundary]
    [dao.nao.wgpu.ledger :as ledger]
    [dao.nao.wgpu.word :as word]
    [dao.stream :as stream]
    [dao.stream.flow :as flow]
    [dao.stream.literal :as literal]
    [dao.stream.memory-log :as log]
    [dao.stream.ringbuffer :as ring]
    [dao.stream.seq :as stream-seq]
    [yang.postgraphics.wgpu.composer :as composer]))


;; ---------------------------------------------------------------------------
;; Channel taxonomy (§4.2)
;; ---------------------------------------------------------------------------

(def snapshot-channels
  "Snapshot channels: bounded ringbuffers with :evicting-snapshot / :adopt."
  {:world :cadence/world
   :tracking :cadence/tracking
   :observation :cadence/observation
   :surface :cadence/surface
   :telemetry :cadence/telemetry
   :cadence :cadence/cadence})


(def static-channels
  "Static / finite complete-retention channels (:complete / :halt)."
  {:artifacts :cadence/artifacts
   :contribution :cadence/contributions
   :lifecycle :cadence/lifecycle})


(def device-fact-channel
  "Device fact ingress (:complete/:halt or :evicting-command-with-reconcile/:reconcile)."
  :local/wgpu-facts)


(def output-channel
  "Egress channel for composer outputs."
  :cadence/outputs)


(def lifecycle-ports
  "Ports routed through the :cadence/lifecycle complete channel."
  #{:grant :release :loss :outcome :latch :admit :candidate :dispatched :recover})


(def ^:private all-ingress-streams
  (vec (concat (vals snapshot-channels)
               (vals static-channels)
               [device-fact-channel])))


(def ^:private snapshot-stream-set
  (set (vals snapshot-channels)))


(def ^:private finite-streams
  "Streams that always belong to the finite :complete generations: static
   inputs, lifecycle and the composer outputs. When :device-retention is
   :complete, :local/wgpu-facts joins them via `finite-stream?`."
  (set (concat (vals static-channels) [output-channel])))


(defn- finite-stream?
  "Whether `sid` belongs to the finite :complete generation for `session`."
  [session sid]
  (or (contains? finite-streams sid)
      (and (= sid device-fact-channel)
           (= :complete (get-in session [:options :device-retention])))))


(def ^:private stream->port
  (merge (into {} (map (fn [[p s]] [s p]) snapshot-channels))
         (into {} (map (fn [[p s]] [s p]) static-channels))
         {device-fact-channel :facts}))


(def ^:private command-stream
  "The canonical command stream of a device: one writer per device."
  :local/wgpu-cmds)


(def ^:private default-snapshot-capacity 4)
(def ^:private default-device-capacity 64)
(def ^:private default-generation-events 4096)
(def ^:private default-generation-bytes 67108864)
(def ^:private default-window-events 64)
(def ^:private default-window-bytes 4194304)
(def ^:private default-history-events 64)
(def ^:private default-history-bytes 1048576)


;; ---------------------------------------------------------------------------
;; Bounded windows
;; ---------------------------------------------------------------------------

(defn- charge
  "Canonical byte size charged for one retained value. A value with no
   canonical form is charged the whole cap: an unmeasurable record must never
   understate its occupancy."
  [v cap]
  (try (composer/canonical-byte-size v)
       (catch #?(:cljd Object :cljs :default :default Exception) _ cap)))


(defn- retained
  "Newest items of one bounded window {:items […] :bytes n} plus `additions`:
   at most `events` items and `bytes-cap` canonical bytes are kept. Any item
   whose charged size alone exceeds `bytes-cap` is never retained, so
   `bytes <= bytes-cap` is a hard invariant. The tail is copied into a fresh
   vector: a bare subvec keeps its parent alive, so an apparently bounded
   window would still pin everything ever appended."
  [{:keys [items bytes]} additions events bytes-cap]
  (let [fitting (into []
                      (keep (fn [item]
                              (let [sz (charge item (inc bytes-cap))]
                                (when (<= sz bytes-cap)
                                  [item sz]))))
                      additions)
        items (into items (map first fitting))
        [kept bytes] (loop [index 0
                            bytes (+ bytes (reduce + 0 (map second fitting)))]
                       (if (and (< index (count items))
                                (or (> (- (count items) index) events) (> bytes bytes-cap)))
                         (recur (inc index) (- bytes (charge (nth items index) (inc bytes-cap))))
                         [index bytes]))]
    {:items (if (pos? kept) (into [] (subvec items kept)) items)
     :bytes bytes}))


;; ---------------------------------------------------------------------------
;; Single-writer device arbitration wrapper (shared by display & physics)
;; ---------------------------------------------------------------------------
;;
;; Every submission is three phases around ONE device slot:
;;   1. reserve!  – a single committed transition checks authority against the
;;                  committed state and claims the slot. Nothing touches the
;;                  device here, so a retried transition claims at most once.
;;   2. hand-off  – the numbered commands run outside every atom.
;;   3. settle!   – a committed transition releases the slot, adopts the device
;;                  value the batch left behind and records what really
;;                  happened, fencing the arbiter when the device did not take
;;                  the batch whole.
;; A submission that finds the slot held is refused :busy with :retry? true:
;; device work is serialized, never repeated and never concurrent.

(def ^:private uncertain-events
  "Device facts that leave the acceptance of a command unresolved."
  #{:dao.nao.wgpu/acceptance-unknown :dao.nao.wgpu/lost :transport-error})


(def ^:private fencing-refusals
  "Refusals that show the device is no longer this writer's to append to."
  #{:stale-authority :device-lost :device-closed :attempt-conflict})


(def ^:private handoff-reasons
  "Freeze reason for a batch the device did not take whole."
  {:refused :command-refused
   :uncertain :uncertain-handoff
   :duplicate :duplicate-request
   :closed :device-closed
   :invalid :invalid-command
   :backpressure :partial-handoff})


(def ^:private device-lost-reason
  "Fence reason for a device that is no longer ready."
  {:closed :device-closed
   :lost :device-lost})


(defn device-lease-cell
  "Create a shared mutable writer-lease cell for one canonical device host.
   Pass the same cell as :lease to `open-arbiter` so independent arbiters
   opened against the same original immutable device value cannot claim
   competing writers."
  []
  (atom nil))


(defn- claim
  "Claim a device value for one writer. The lease names the canonical device
   identity, the fencing epoch and the last request this writer advanced the
   device to. Every append rechecks all three against both the device value
   and the shared host lease cell."
  [device writer-id stream-identity]
  (assoc device
         ::writer {:writer-id writer-id
                   :stream-identity stream-identity
                   :device-id (:device device)
                   :epoch (:epoch device)
                   :fence (:last-request device)}))


(defn- lease-desired
  "Canonical lease coordinates for arbiter state `s`: uses the claimed
   device ::writer descriptor when present, otherwise the arbiter's own
   identity with a nil fence."
  [s]
  (or (::writer (:device s))
      {:writer-id (:writer-id s)
       :stream-identity (:stream-identity s)
       :device-id (:device-id s)
       :epoch (:epoch s)
       :fence nil}))


(defn- acquire-lease!
  "Atomically claim `lease-cell` for `desired` when unclaimed, or verify that
   the current owner matches `desired` on writer, stream, canonical device
   and epoch and is neither closed nor frozen."
  [lease-cell desired]
  (let [[_ next] (swap-vals! lease-cell
                             (fn [current]
                               (if (nil? current)
                                 (assoc desired :in-flight nil :closed? false :frozen? false)
                                 current)))]
    (cond
      (:closed? next)
      {:ok? false :reason :closed :owner (:writer-id next) :lease next}

      (not= (:writer-id desired) (:writer-id next))
      {:ok? false :reason :aliased-writer :owner (:writer-id next) :lease next}

      (not= (:stream-identity desired) (:stream-identity next))
      {:ok? false :reason :unknown-stream :owner (:writer-id next) :lease next}

      (not= (:device-id desired) (:device-id next))
      {:ok? false :reason :stale-authority :owner (:writer-id next) :lease next}

      (not= (:epoch desired) (:epoch next))
      {:ok? false :reason :stale-epoch :owner (:writer-id next)
       :current-epoch (:epoch next) :epoch (:epoch desired) :lease next}

      (:frozen? next)
      {:ok? false :reason :frozen-reconcile-required :freeze-reason (:freeze-reason next)
       :owner (:writer-id next) :lease next}

      :else
      {:ok? true :lease next})))


(defn- reserve-lease!
  "Atomically claim (if unclaimed) and reserve the single shared in-flight
   slot on `lease-cell` for `desired` + `slot`. Checks writer, stream,
   canonical device, epoch, freeze state, request fence and in-flight
   occupancy in one atomic swap-vals! so two independent arbiters with the
   same writer-id and shared lease cannot concurrently reserve or execute
   against the same request fence."
  [lease-cell desired slot]
  (let [[prior next]
        (swap-vals! lease-cell
                    (fn [current]
                      (cond
                        (nil? current)
                        (assoc desired :in-flight slot :closed? false :frozen? false)

                        (or (:closed? current) (:frozen? current) (:in-flight current))
                        current

                        (and (= (:writer-id desired) (:writer-id current))
                             (= (:stream-identity desired) (:stream-identity current))
                             (= (:device-id desired) (:device-id current))
                             (= (:epoch desired) (:epoch current))
                             (= (:fence desired) (:fence current)))
                        (assoc current :in-flight slot)

                        :else
                        current)))]
    (cond
      (and (nil? (:in-flight prior)) (= slot (:in-flight next)))
      {:ok? true :lease next}

      (:closed? next)
      {:ok? false :reason :closed :lease next}

      (:in-flight next)
      {:ok? false :reason :busy :retry? true :lease next}

      (not= (:writer-id desired) (:writer-id next))
      {:ok? false :reason :competing-writer :owner (:writer-id next) :lease next}

      (not= (:stream-identity desired) (:stream-identity next))
      {:ok? false :reason :unknown-stream :owner (:writer-id next) :lease next}

      (not= (:epoch desired) (:epoch next))
      {:ok? false :reason :stale-epoch :owner (:writer-id next)
       :current-epoch (:epoch next) :epoch (:epoch desired) :lease next}

      (:frozen? next)
      {:ok? false :reason :frozen-reconcile-required :freeze-reason (:freeze-reason next)
       :owner (:writer-id next) :lease next}

      :else
      {:ok? false :reason :stale-authority :owner (:writer-id next)
       :lease-epoch (:epoch next) :device-request (:fence desired)
       :fence (:fence next) :lease next})))


(defn- settle-lease!
  "Atomically release the shared in-flight slot on `lease-cell` only while
   it still holds `slot`, advancing or clearing the request fence, optionally
   freezing the shared lease and recording the epoch's latest committed
   display attempt."
  ([lease-cell slot next-fence]
   (settle-lease! lease-cell slot next-fence nil nil nil))
  ([lease-cell slot next-fence fenced attempt-id attempt-identity]
   (when lease-cell
     (swap! lease-cell
            (fn [current]
              (if (= slot (:in-flight current))
                (cond-> (assoc current :in-flight nil :fence next-fence)
                  (and fenced (not (:frozen? current)))
                  (assoc :frozen? true :freeze-reason fenced :fenced-epoch (:epoch current))

                  attempt-id
                  (assoc :last-attempt attempt-id
                         :last-attempt-identity attempt-identity))
                current))))))


(defn- freeze-lease!
  "Fence `lease-cell` for `desired` with `reason` when unclaimed or when
   `lease-cell` is still on the same writer, stream, canonical device and
   epoch (and not closed). Idempotent: preserves an existing freeze reason."
  [lease-cell desired reason]
  (when lease-cell
    (swap! lease-cell
           (fn [current]
             (cond
               (nil? current)
               (assoc desired :in-flight nil :closed? false
                      :frozen? true :freeze-reason reason :fenced-epoch (:epoch desired))

               (and (not (:closed? current))
                    (= (:writer-id desired) (:writer-id current))
                    (= (:stream-identity desired) (:stream-identity current))
                    (= (:device-id desired) (:device-id current))
                    (= (:epoch desired) (:epoch current)))
               (cond-> current
                 (not (:frozen? current))
                 (assoc :frozen? true :freeze-reason reason :fenced-epoch (:epoch current)))

               :else
               current)))))


(defn- confirm-lease-recovery!
  "Lift the recovery fence on `lease-cell` once confirmed on `epoch`."
  [lease-cell desired epoch]
  (if (nil? lease-cell)
    {:ok? true}
    (let [[prior next]
          (swap-vals! lease-cell
                      (fn [current]
                        (cond
                          (nil? current) current
                          (:closed? current) current
                          (not= (:writer-id desired) (:writer-id current)) current
                          (and (= epoch (:epoch current)) (not (:frozen? current))) current
                          (and (= epoch (:recovery current)) (= epoch (:epoch current)))
                          (-> current
                              (assoc :frozen? false)
                              (dissoc :recovery :freeze-reason :fenced-epoch))
                          :else current)))]
      (cond
        (nil? next)
        {:ok? false :reason :recovery-unconfirmed :epoch epoch}

        (:closed? next)
        {:ok? false :reason :closed}

        (not= (:writer-id desired) (:writer-id next))
        {:ok? false :reason :competing-writer :owner (:writer-id next)}

        (and (= epoch (:epoch next)) (not (:frozen? next)))
        {:ok? true :lease next}

        :else
        {:ok? false :reason :recovery-unconfirmed :epoch epoch
         :recovery (:recovery prior) :current-epoch (:epoch next)}))))


(defn- reserve-teardown-lease!
  "Atomically reserve `lease-cell` for device teardown so teardown serializes
   with any in-flight submission on another arbiter sharing the same lease.
   Validates closed state, writer, stream, canonical device, epoch and request
   fence before permitting teardown reservation."
  [lease-cell desired slot]
  (let [[prior next]
        (swap-vals! lease-cell
                    (fn [current]
                      (cond
                        (nil? current)
                        (assoc desired :in-flight slot :closed? false :frozen? false)

                        (or (:closed? current) (:in-flight current))
                        current

                        (and (= (:writer-id desired) (:writer-id current))
                             (= (:stream-identity desired) (:stream-identity current))
                             (= (:device-id desired) (:device-id current))
                             (= (:epoch desired) (:epoch current))
                             (= (:fence desired) (:fence current)))
                        (assoc current :in-flight slot)

                        :else
                        current)))]
    (cond
      (and (nil? (:in-flight prior)) (= slot (:in-flight next)))
      {:ok? true :lease next}

      (:closed? next)
      {:ok? false :reason :closed :lease next}

      (:in-flight next)
      {:ok? false :reason :busy :retry? true :lease next}

      (not= (:writer-id desired) (:writer-id next))
      {:ok? false :reason :competing-writer :owner (:writer-id next) :lease next}

      (not= (:stream-identity desired) (:stream-identity next))
      {:ok? false :reason :unknown-stream :owner (:writer-id next) :lease next}

      (not= (:epoch desired) (:epoch next))
      {:ok? false :reason :stale-epoch :owner (:writer-id next)
       :current-epoch (:epoch next) :epoch (:epoch desired) :lease next}

      :else
      {:ok? false :reason :stale-authority :owner (:writer-id next)
       :lease-epoch (:epoch next) :device-request (:fence desired)
       :fence (:fence next) :lease next})))


(defn- close-lease!
  "Release a teardown reservation on `lease-cell` and permanently mark it
   closed only while `lease-cell` still holds `slot` and matches `desired`
   on writer, stream, canonical device, epoch, fence and open state."
  [lease-cell desired slot]
  (when lease-cell
    (swap! lease-cell
           (fn [current]
             (if (and (= slot (:in-flight current))
                      (not (:closed? current))
                      (= (:writer-id desired) (:writer-id current))
                      (= (:stream-identity desired) (:stream-identity current))
                      (= (:device-id desired) (:device-id current))
                      (= (:epoch desired) (:epoch current))
                      (= (:fence desired) (:fence current)))
               (assoc current :in-flight nil :fence nil :closed? true
                      :frozen? true :freeze-reason :closed)
               current)))))


(defn- advance-lease-epoch!
  "Atomically advance `lease-cell` to a strictly newer epoch when unclaimed
   or owned by `writer-id` with no in-flight reservation. Resets per-epoch
   attempt deduplication state and keeps the new epoch fenced until confirmed."
  [lease-cell desired]
  (let [target (:epoch desired)
        [prior next]
        (swap-vals! lease-cell
                    (fn [current]
                      (cond
                        (nil? current)
                        (assoc desired :in-flight nil :closed? false
                               :frozen? true :freeze-reason :recovery
                               :fenced-epoch target :recovery target
                               :last-attempt nil :last-attempt-identity nil)

                        (or (:closed? current) (:in-flight current))
                        current

                        (and (= (:writer-id desired) (:writer-id current))
                             (= (:device-id desired) (:device-id current))
                             (> target (:epoch current)))
                        (assoc desired :in-flight nil :closed? false
                               :frozen? true :freeze-reason :recovery
                               :fenced-epoch (:epoch current) :recovery target
                               :last-attempt nil :last-attempt-identity nil)

                        :else
                        current)))]
    (cond
      (or (nil? prior)
          (and (nil? (:in-flight prior))
               (not (:closed? prior))
               (= (:writer-id desired) (:writer-id prior))
               (= (:device-id desired) (:device-id prior))
               (> target (:epoch prior))
               (= target (:epoch next))))
      {:ok? true :lease next}

      (:closed? next)
      {:ok? false :reason :closed}

      (:in-flight next)
      {:ok? false :reason :busy :retry? true}

      (not= (:writer-id desired) (:writer-id next))
      {:ok? false :reason :aliased-writer :owner (:writer-id next)
       :attempted (:writer-id desired)}

      (not= (:device-id desired) (:device-id next))
      {:ok? false :reason :device-mismatch :device-id (:device-id desired)
       :current-device (:device-id next)}

      :else
      {:ok? false :reason :stale-epoch :current-epoch (:epoch next) :epoch target})))


(defn- append-command
  "Default host seam: append one command to the boundary value."
  [device command]
  (let [[device out] (boundary/append! device command)]
    [device [out]]))


(defn- remember
  "Append one record to a bounded arbiter history."
  [s key record]
  (update s key retained [record] (:history-events s) (:history-bytes s)))


(defn- refuse
  "Record a refusal in the bounded history. One that shows the device is no
   longer writable also fences the arbiter until a confirmed recovery."
  [s {:keys [reason] :as refusal}]
  (-> s
      (remember :rejected refusal)
      (update-in [:counts :refused] (fnil inc 0))
      (cond-> (contains? fencing-refusals reason)
        (assoc :frozen? true :freeze-reason reason :fenced-epoch (:epoch s)))))


(defn- command-attempt-mismatch
  "For a closed plan supplying :commands, return the first mismatched embedded
   :dao.nao.wgpu/attempt (or ::missing on a present command lacking one), or nil
   when every embedded attempt matches `attempt-id`."
  [plan attempt-id]
  (when (and (map? plan) (contains? plan :commands))
    (let [commands (:commands plan)]
      (if-not (sequential? commands)
        ::invalid
        (some (fn [c]
                (when (map? c)
                  (let [has-attempt? (contains? c :dao.nao.wgpu/attempt)
                        embedded (:dao.nao.wgpu/attempt c)]
                    (cond
                      (and has-attempt? (not= embedded attempt-id))
                      (if (nil? embedded) ::nil embedded)

                      (and (:dao.nao.wgpu/present? c) (not= embedded attempt-id))
                      (or embedded ::missing)

                      :else nil))))
              commands)))))


(defn- attempt-refusal
  "A display attempt-id submits at most once per epoch, and only for the plan
   it is bound to: the id must be a non-nil valid pair matching the plan's own
   selection (and any embedded :dao.nao.wgpu/attempt on supplied commands), a
   resubmission must carry the same plan, and an attempt equal to or older than
   the newest one submitted is refused independently of bounded history
   retention."
  [attempts last-attempt last-attempt-identity attempt-id bound identity command-mismatch]
  (let [prior (some #(when (= attempt-id (:attempt-id %)) %) attempts)]
    (cond
      (or (nil? attempt-id)
          (not (word/pair? attempt-id))
          (nil? identity)
          (not= attempt-id bound)
          (some? command-mismatch))
      (cond-> {:reason :attempt-mismatch :attempt-id attempt-id :plan-attempt bound}
        (some? command-mismatch) (assoc :command-attempt command-mismatch))

      prior
      (if (= identity (:identity prior))
        {:reason :duplicate-attempt :attempt-id attempt-id}
        {:reason :attempt-conflict :attempt-id attempt-id :bound (:identity prior)})

      (and last-attempt (= attempt-id last-attempt))
      (if (= identity last-attempt-identity)
        {:reason :duplicate-attempt :attempt-id attempt-id}
        {:reason :attempt-conflict :attempt-id attempt-id :bound last-attempt-identity})

      (and last-attempt (not (neg? (word/compare last-attempt attempt-id))))
      {:reason :stale-attempt :attempt-id attempt-id :last-attempt last-attempt}

      :else nil)))


(defn- authority
  "Why the committed arbiter state refuses a request, or nil when it may
   proceed. The writer lease, freeze state, attempt high-water mark and request
   fence are checked against both the device value and the shared host lease
   cell, so a device another writer claimed, froze, advanced, re-epoch'd or
   closed fails closed here."
  [{:keys [device device-id attempts last-attempt last-attempt-identity] :as s} request shared-lease]
  (let [{:keys [kind writer-id epoch attempt-id bound identity command-mismatch]} request
        lease (::writer device)
        effective-last-attempt (or (:last-attempt shared-lease) last-attempt)
        effective-last-identity (if (:last-attempt shared-lease)
                                  (:last-attempt-identity shared-lease)
                                  last-attempt-identity)]
    (cond
      (or (:closed? s) (:closed? shared-lease)) {:reason :closed}

      (and shared-lease (not= writer-id (:writer-id shared-lease)))
      {:reason :competing-writer :owner (:writer-id shared-lease) :attempted writer-id}

      (nil? lease) {:reason :stale-authority}

      (or (not= writer-id (:writer-id s)) (not= writer-id (:writer-id lease)))
      {:reason :competing-writer :owner (:writer-id s) :attempted writer-id}

      (:frozen? s) {:reason :frozen-reconcile-required :freeze-reason (:freeze-reason s)}

      (not= epoch (:epoch s))
      {:reason :stale-epoch :current-epoch (:epoch s) :epoch epoch}

      (and shared-lease (not= epoch (:epoch shared-lease)))
      {:reason :stale-epoch :current-epoch (:epoch shared-lease) :epoch epoch}

      (:frozen? shared-lease)
      {:reason :frozen-reconcile-required :freeze-reason (:freeze-reason shared-lease)}

      (or (not= epoch (:epoch lease))
          (not= (:device-id lease) (:device device))
          (not= device-id (:device device)))
      {:reason :stale-authority :lease-epoch (:epoch lease) :device-id (:device-id lease)}

      (and shared-lease
           (or (not= (:stream-identity s) (:stream-identity shared-lease))
               (not= device-id (:device-id shared-lease))
               (not= (:fence shared-lease) (:last-request device))))
      {:reason :stale-authority :lease-epoch (:epoch shared-lease)
       :device-request (:last-request device) :fence (:fence shared-lease)}

      (not= (:fence lease) (:last-request device))
      {:reason :stale-authority :device-request (:last-request device) :fence (:fence lease)}

      (not= :ready (:status device))
      {:reason (device-lost-reason (:status device) :device-lost)}

      (or (= :display kind) (some? attempt-id))
      (attempt-refusal (:items attempts) effective-last-attempt effective-last-identity
                       attempt-id bound identity command-mismatch)

      :else nil)))


(defn open-arbiter
  "Create the single-writer device arbiter shared by display and physics.

   :device is the live boundary state value of the canonical device: epoch
   and device identity are read from it, and an explicit :epoch must agree.
   :writer-id is required. The arbiter claims that device value for the
   writer; a value another writer holds is refused (:aliased-writer), and so
   is a device that is not a boundary state (:invalid-device).

   Host seams, all optional: :execute (fn [device command] [device trace])
   appends one command, :event (fn [device event] [device output]) applies one
   device event, :teardown (fn [device effect]) performs one :teardown effect
   and answers :ok or :failed. Without the first two the arbiter appends to
   and evolves the boundary value directly; nothing then performs the dispatch
   effects, so such a boundary admits one command per batch and answers no
   device evidence. A trace is the vector of boundary outputs a command
   produced, its append outcome first. :history-events and :history-bytes
   bound each retained history.

   Enforces:
     - one authorized writer per canonical device identity, rechecked together
       with its request fence on every append
     - device work never inside a retryable transition: reserve, execute
       outside the atom, then commit the observed settlement
     - freeze on a device gap, a refused, partial or uncertain handoff, or
       device loss, until a recovery confirmed on a strictly newer epoch
     - exactly one submission per display attempt-id per epoch, bound to the
       plan's selection identity
     - unified monotonic request-ID assignment across display and physics
     - bounded submission, attempt and refusal histories"
  [{:keys [epoch device writer-id stream-identity lease execute event teardown history-events history-bytes]
    :or {history-events default-history-events history-bytes default-history-bytes}}]
  (word/check! (and (map? device) (some? (:device device)) (word/u32? (:epoch device))
                    (word/pair? (:last-request device))
                    (contains? #{:ready :lost :closed} (:status device)))
               :invalid-device "Arbiter :device must be a boundary state value")
  (word/check! (or (nil? epoch) (= epoch (:epoch device)))
               :epoch-mismatch "Arbiter :epoch disagrees with its device")
  (word/check! (some? writer-id) :missing-writer "Arbiter requires an explicit :writer-id")
  (word/check! (and (integer? history-events) (pos? history-events)
                    (integer? history-bytes) (pos? history-bytes))
               :invalid-limit "Arbiter history limits must be positive integers")
  (word/check! (or (some? lease)
                   (and (nil? execute) (nil? event) (nil? (::writer device))))
               :missing-lease "Arbiter requires an explicit shared :lease cell for host-backed or already-claimed devices")
  (let [identity (or stream-identity command-stream)
        lease-cell (or lease (device-lease-cell))
        shared @lease-cell
        shared-owner (:writer-id shared)
        _ (word/check! (let [owner (get-in device [::writer :writer-id])]
                         (and (or (nil? owner) (= owner writer-id))
                              (or (nil? shared-owner) (= shared-owner writer-id))))
                       :aliased-writer "Device value is held by another writer")
        _ (word/check! (or (nil? shared)
                           (nil? (:epoch shared))
                           (>= (:epoch device) (:epoch shared)))
                       :stale-epoch "Device epoch is behind the shared writer lease")
        ready? (= :ready (:status device))
        initial-freeze (when-not ready? (device-lost-reason (:status device) :device-lost))]
    (when-not ready?
      (freeze-lease! lease-cell
                     {:writer-id writer-id
                      :stream-identity identity
                      :device-id (:device device)
                      :epoch (:epoch device)
                      :fence (:last-request device)}
                     initial-freeze))
    (atom {:arbiter-id (str (random-uuid))
           :epoch (:epoch device)
           :device-id (:device device)
           :device (claim device writer-id identity)
           :lease lease-cell
           :writer-id writer-id
           :stream-identity identity
           :host {:execute (or execute append-command)
                  :event (or event boundary/event)
                  :teardown teardown}
           :history-events history-events
           :history-bytes history-bytes
           :frozen? (not ready?)
           :freeze-reason initial-freeze
           :fenced-epoch nil
           :recovery nil
           :closed? false
           :in-flight nil
           :reservations 0
           :last-attempt nil
           :last-attempt-identity nil
           :attempts {:items [] :bytes 0}
           :submissions {:items [] :bytes 0}
           :rejected {:items [] :bytes 0}
           :counts {:display 0 :physics 0 :failed 0 :refused 0}})))


(defn- refusals
  "Number of refusals an arbiter state has recorded so far."
  [s]
  (get-in s [:counts :refused] 0))


(defn- newly-refused
  "The committed refusal decision answered to a caller, independent of
   bounded diagnostics history retention, or nil when `decide` committed a
   non-refusal state."
  [prior next decision]
  (when (> (refusals next) (refusals prior))
    (let [shared (some-> (:lease next) deref)
          shared-frozen? (and shared (= (:epoch next) (:epoch shared)) (:frozen? shared))]
      (-> (or decision {:reason :refused})
          (assoc :status :refused :frozen? (boolean (or (:frozen? next) shared-frozen?)))))))


(defn- decide!
  "Run one pure arbiter transition. `decide` answers [state refusal]; the
   refusal is recorded in the bounded history and the exact committed refusal
   decision is answered as a {:status :refused} map independently of whether
   the bounded history retained it. A committed state answers nil."
  [arbiter decide]
  (let [decision (volatile! nil)
        [prior next] (swap-vals! arbiter
                                 (fn [s]
                                   (let [[state refusal] (decide s)]
                                     (vreset! decision refusal)
                                     (if refusal (refuse s refusal) state))))]
    (newly-refused prior next @decision)))


(defn claim-writer!
  "Register the canonical owner on the arbiter's command stream via the shared
   device lease cell. Only one writer may hold the canonical device host: a
   different writer (even on a separate arbiter opened against the same
   original device value) is refused (:aliased-writer), and a different stream
   is refused (:unknown-stream)."
  [arbiter writer-id stream-identity]
  (let [target-stream (or stream-identity command-stream)
        local-refusal
        (decide! arbiter
                 (fn [s]
                   [s (cond
                        (:closed? s) {:reason :closed}

                        (not= writer-id (:writer-id s))
                        {:reason :aliased-writer :stream-identity (:stream-identity s)
                         :owner (:writer-id s) :attempted writer-id}

                        (not= target-stream (:stream-identity s))
                        {:reason :unknown-stream :stream-identity (:stream-identity s)
                         :attempted stream-identity}

                        (:frozen? s)
                        {:reason :frozen-reconcile-required :freeze-reason (:freeze-reason s)})]))]
    (if local-refusal
      local-refusal
      (let [{:keys [lease device device-id epoch]} @arbiter
            desired (or (::writer device)
                        {:writer-id writer-id
                         :stream-identity target-stream
                         :device-id device-id
                         :epoch epoch
                         :fence (:last-request device)})
            acquired (acquire-lease! lease desired)]
        (if (:ok? acquired)
          {:status :ok :writer-id writer-id :stream-identity target-stream}
          (decide! arbiter
                   (fn [s]
                     [s (cond-> {:reason (:reason acquired)
                                 :stream-identity (:stream-identity s)
                                 :owner (:owner acquired)
                                 :attempted writer-id}
                          (:freeze-reason acquired)
                          (assoc :freeze-reason (:freeze-reason acquired))
                          (:current-epoch acquired)
                          (assoc :current-epoch (:current-epoch acquired)
                                 :epoch (:epoch acquired)))])))))))


(defn freeze!
  "Fence all further device submissions across the arbiter and its shared
   device lease until a confirmed recovery. Idempotent: an existing fence keeps
   its original reason and epoch."
  [arbiter reason]
  (let [[_ next]
        (swap-vals! arbiter
                    (fn [s]
                      (cond-> s
                        (not (:frozen? s))
                        (assoc :frozen? true :freeze-reason reason :fenced-epoch (:epoch s)))))
        shared-frozen (freeze-lease! (:lease next) (lease-desired next) reason)
        effective-reason (or (when (and shared-frozen (= (:epoch next) (:epoch shared-frozen)))
                               (:freeze-reason shared-frozen))
                             (:freeze-reason next))]
    {:status :frozen :reason effective-reason}))


(defn- reserve!
  "Phase one, two atomic reservations: first claim the local arbiter slot
   after checking authority against the committed state and shared device
   lease, then atomically reserve the shared lease's single in-flight slot
   fenced by epoch and request cursor. If the shared slot is held by another
   arbiter, release the local slot and answer :busy with :retry? true.
   Nothing here touches the device, so a retried transition claims at most once."
  [arbiter request]
  (let [decision (volatile! nil)
        [prior next] (swap-vals! arbiter
                                 (fn [s]
                                   (if (:in-flight s)
                                     (do (vreset! decision nil) s)
                                     (let [shared (some-> (:lease s) deref)]
                                       (if (:in-flight shared)
                                         (do (vreset! decision :busy) s)
                                         (if-let [refusal (authority s request shared)]
                                           (do (vreset! decision refusal)
                                               (refuse s refusal))
                                           (do (vreset! decision nil)
                                               (-> s
                                                   (update :reservations (fnil inc 0))
                                                   (assoc :in-flight
                                                          (assoc (select-keys request [:kind :epoch :attempt-id :tick])
                                                                 :id (inc (get s :reservations 0))))))))))))]
    (or (when (or (:in-flight prior) (= :busy @decision))
          {:status :refused :reason :busy :retry? true})
        (when-let [refusal (newly-refused prior next @decision)]
          (when (contains? #{:attempt-conflict :device-lost :device-closed} (:reason refusal))
            (freeze-lease! (:lease next) (lease-desired next) (:reason refusal)))
          refusal)
        (let [slot {:owner (:arbiter-id next)
                    :id (:id (:in-flight next))
                    :kind (:kind request)}
              acquired (reserve-lease! (:lease next) (::writer (:device next)) slot)]
          (cond
            (:ok? acquired)
            (assoc next :lease-slot slot)

            (:retry? acquired)
            (do (swap! arbiter
                       (fn [s]
                         (cond-> s
                           (= (:id (:in-flight next)) (get-in s [:in-flight :id]))
                           (dissoc :in-flight))))
                {:status :refused :reason :busy :retry? true})

            :else
            (let [refusal (case (:reason acquired)
                            :competing-writer {:reason :competing-writer
                                               :owner (:owner acquired)
                                               :attempted (:writer-id request)}
                            :unknown-stream {:reason :unknown-stream
                                             :owner (:owner acquired)
                                             :stream-identity (:stream-identity next)}
                            :stale-epoch {:reason :stale-epoch
                                          :current-epoch (:current-epoch acquired)
                                          :epoch (:epoch acquired)}
                            :frozen-reconcile-required {:reason :frozen-reconcile-required
                                                        :freeze-reason (:freeze-reason acquired)}
                            :closed {:reason :closed}
                            {:reason :stale-authority
                             :owner (:owner acquired)
                             :lease-epoch (:lease-epoch acquired)
                             :device-request (:device-request acquired)
                             :fence (:fence acquired)})
                  [p2 n2] (swap-vals! arbiter
                                      (fn [s]
                                        (cond-> s
                                          (= (:id (:in-flight next)) (get-in s [:in-flight :id]))
                                          (-> (dissoc :in-flight)
                                              (refuse refusal)))))]
              (or (newly-refused p2 n2 refusal)
                  (assoc refusal :status :refused :frozen? (:frozen? n2)))))))))


(defn- escaped!
  "Phase two or three left the submission with an exception after its
   reservation. Both the shared lease slot and the local slot are released
   only while they still hold exactly that reservation, so a later
   submission's claim is never cleared; how far the device got is unknown, so
   the shared fence is cleared and both the shared lease and arbiter are fenced."
  [arbiter {:keys [in-flight lease lease-slot]} {:keys [attempt-id tick]} e]
  (let [failure {:reason :uncertain-handoff
                 :verdict :uncertain
                 :detail {:exception (ex-message e)
                          :reason (get (ex-data e) :reason)}
                 :attempt-id attempt-id
                 :tick tick
                 :status :failed
                 :evidence []}]
    (settle-lease! lease lease-slot nil :uncertain-handoff nil nil)
    (swap! arbiter
           (fn [s]
             (cond-> s
               (= (:id in-flight) (get-in s [:in-flight :id]))
               (-> (dissoc :in-flight)
                   (update :device dissoc ::writer)
                   (assoc :frozen? true
                          :freeze-reason :uncertain-handoff
                          :fenced-epoch (:epoch s))
                   (refuse failure)))))
    failure))


(defn- verdict
  "Classify one command's real boundary outcome from its trace. An :ok append
   only means the boundary queued the command: acceptance by the device is
   the separate evidence in the facts, and a refusal is a fact too. A
   duplicate append was already on the boundary before this writer arrived."
  [command trace]
  (let [request (:dao.nao.wgpu/request command)
        outcome (:dao.stream/outcome (first trace))
        facts (vec (mapcat :facts trace))
        mine (filter #(or (nil? (:dao.nao.wgpu/request %))
                          (= request (:dao.nao.wgpu/request %)))
                     facts)
        events (vec (distinct (keep :dao.nao.wgpu/event mine)))
        refused (some #(when (= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %))
                         (:dao.nao.wgpu/reason %))
                      mine)
        uncertain (some uncertain-events events)]
    {:request request
     :events events
     :verdict (cond
                refused :refused
                uncertain :uncertain
                (true? (or (:duplicate? (first trace))
                           (:dao.stream/duplicate? (first trace))))
                :duplicate
                (= :dao.stream/ok outcome) :accepted
                (= :dao.stream/full outcome) :backpressure
                (= :dao.stream/closed outcome) :closed
                (= :dao.stream/invalid-value outcome) :invalid
                :else :uncertain)
     :detail (or refused uncertain outcome)
     :facts facts}))


(defn- hand-off
  "Run numbered commands in order against the reserved device, outside every
   atom. Stops at the first command the device did not accept: the rest of the
   batch never runs and nothing is replayed. An exception from the host seam
   leaves acceptance unknown, so it is an uncertain handoff that carries the
   message."
  [{:keys [execute]} device commands]
  (loop [device device
         results []
         [command & more] commands]
    (if (nil? command)
      [device results true]
      (let [[next results]
            (try
              (let [[next trace] (execute device command)]
                [next (conj results (verdict command trace))])
              (catch #?(:cljd Object :cljs :default :default Exception) e
                [device (conj results {:request (:dao.nao.wgpu/request command)
                                       :events [] :verdict :uncertain
                                       :detail {:exception (ex-message e)
                                                :reason (get (ex-data e) :reason)}})]))]
        (if (= :accepted (:verdict (peek results)))
          (recur next results more)
          [next results false])))))


(defn- fence-after
  "Why the arbiter must fence after a batch, or nil when the device took it
   whole and is still the reserved device."
  [{:keys [device device-id epoch]} after results complete?]
  (let [{lease-device :device-id lease-epoch :epoch} (::writer device)
        expected-device (or lease-device device-id (:device device))
        expected-epoch (or lease-epoch epoch)]
    (cond
      (not complete?)
      (handoff-reasons (:verdict (peek results)) :uncertain-handoff)

      (or (not= expected-device (:device after)) (not= expected-epoch (:epoch after)))
      :device-replaced

      (not= :ready (:status after))
      (device-lost-reason (:status after) :device-lost))))


(defn- delivered
  "The device value a batch leaves behind: re-claimed at its new request fence
   while it is still the reserved device, left unclaimed otherwise."
  [reserved after]
  (if (nil? (fence-after reserved after [] true))
    (claim after (:writer-id reserved) (:stream-identity reserved))
    (dissoc after ::writer)))


(defn- settle!
  "Phase three, one committed transition: release the shared lease slot and
   advance its fence, propagate any freeze and committed display attempt to the
   shared lease atomically, release the local slot, adopt the device value the
   batch left behind, fence when required and record what the device actually did."
  ([arbiter reserved after fenced on-settled]
   (settle! arbiter reserved after fenced nil nil on-settled))
  ([arbiter reserved after fenced attempt-id attempt-identity on-settled]
   (let [next-fence (get-in after [::writer :fence])]
     (settle-lease! (:lease reserved) (:lease-slot reserved) next-fence fenced attempt-id attempt-identity)
     (swap! arbiter
            (fn [s]
              (-> s
                  (dissoc :in-flight)
                  (assoc :device after)
                  (cond-> fenced (assoc :frozen? true :freeze-reason fenced
                                        :fenced-epoch (:epoch reserved)))
                  on-settled))))))


(defn- accepted
  "Phase-three record of a batch the device took whole: one compact receipt in
   the submission history plus whatever the submission kind binds."
  [receipt bind s]
  (-> s
      (remember :submissions receipt)
      (update-in [:counts (:kind receipt)] (fnil inc 0))
      (cond-> bind bind)))


(def ^:private unsubmitted-refusals
  "Refusals after which nothing reached the device: the attempt is released
   rather than reconciled."
  #{:plan-refused :attempt-mismatch :stale-attempt})


(def ^:private untouched-refusals
  "Refusals that changed nothing and need no composer bridge at all."
  #{:busy :duplicate-attempt})


(defn- presented
  "The device's presentation verdict for a display attempt, or nil while the
   device has not answered."
  [attempt-id evidence]
  (if-let [presentation (some #(when (and (= :dao.nao.wgpu/presented (:dao.nao.wgpu/event %))
                                          (= attempt-id (:dao.nao.wgpu/attempt %)))
                                 %)
                              evidence)]
    (:dao.nao.wgpu/result presentation)
    (when (some #(= :dao.nao.wgpu/execution-failed (:dao.nao.wgpu/event %)) evidence)
      :failed)))


(defn- submit!
  "The three-phase submission shared by display and physics. `number` gives
   the batch its request IDs on the reserved device and `settle` folds the
   observed outcomes into the compact receipt and its binding; an exception
   in `number` refuses the request before anything reaches the device. An
   exception anywhere after the reservation releases only this submission's
   own slot and fences the arbiter: how far the device got is unknown."
  [arbiter request number settle]
  (let [reserved (reserve! arbiter request)]
    (if (:status reserved)
      reserved
      (try
        (let [[numbered fault]
              (try [(number reserved) nil]
                   (catch #?(:cljd Object :cljs :default :default Exception) e
                     [nil e]))]
          (if fault
            (let [refusal {:reason :plan-refused :cause (get (ex-data fault) :reason :invalid)}]
              (settle! arbiter reserved (:device reserved) nil #(refuse % refusal))
              (assoc refusal :status :refused))
            (let [[after results complete?] (hand-off (:host reserved) (:device reserved)
                                                      (:commands numbered))
                  evidence (vec (mapcat :facts results))
                  ;; Backpressure before the first command executed nothing at
                  ;; all: nothing to reconcile or record, free to retry.
                  unstarted? (and (not complete?)
                                  (= 1 (count results))
                                  (= :backpressure (:verdict (peek results))))]
              (cond
                unstarted?
                (do (settle! arbiter reserved (delivered reserved after) nil identity)
                    {:status :refused :reason :busy :retry? true})

                complete?
                (let [{:keys [receipt bind attempt-id attempt-identity]} (settle numbered results evidence)
                      held (fence-after reserved after results true)]
                  (settle! arbiter reserved (delivered reserved after) held attempt-id attempt-identity
                           #(accepted receipt bind %))
                  (cond-> {:status :ok :plan numbered :evidence evidence :receipt receipt}
                    held (assoc :frozen? held)))

                :else
                (let [held (fence-after reserved after results false)
                      failure (-> {:reason held
                                   :verdict (:verdict (peek results))
                                   :detail (:detail (peek results))
                                   :attempt-id (:attempt-id request)
                                   :tick (:tick request)}
                                  (assoc :status :failed :evidence evidence))]
                  (settle! arbiter reserved (delivered reserved after) held #(refuse % failure))
                  failure)))))
        (catch #?(:cljd Object :cljs :default :default Exception) e
          (escaped! arbiter reserved request e))))))


(defn- preflight-fail!
  [reason detail]
  (throw (ex-info (str "Display batch preflight refused: " (name reason))
                  (assoc detail :reason reason))))


(defn- preflight-rev
  [v]
  (cond
    (nil? v) nil
    (word/pair? v) v
    (integer? v) (word/from-number v)
    :else v))


(defn- preflight-subresources-overlap?
  [a b]
  (and (map? a) (map? b) (= (:resource a) (:resource b))
       (every? (fn [[k span]]
                 (let [x (get a k 0) y (get b k 0)]
                   (and (< x (+ y (get b span 1))) (< y (+ x (get a span 1))))))
               [[:mip :mips] [:layer :layers]])))


(defn- preflight-mip-extent
  [[width height layers] mip]
  (loop [w width h height n (or mip 0)]
    (if (zero? n)
      [w h layers]
      (recur (max 1 (quot w 2)) (max 1 (quot h 2)) (dec n)))))


(defn- preflight-image-range!
  "Mirror `boundary/image-range` (boundary.cljc:248-274): validate backing
   texture kind, view-format compatibility, mip/layer bounds, block alignment,
   dimension compatibility, and aspect before deriving effective view extent."
  [desc {:keys [mip layer origin aspect dimension]
         size :extent mip-count :mips layer-count :layers view-format :format}]
  (when-not (and (= :texture (:kind desc))
                 (vector? (:extent desc))
                 (= 3 (count (:extent desc)))
                 (some? (:format desc)))
    (preflight-fail! :validation {:reason-detail :invalid-texture-descriptor
                                  :resource (:id desc) :kind (:kind desc)}))
  (let [mip (or mip 0)
        mip-count (or mip-count 1)
        mips (or (:mips desc) 1)]
    (when-not (and (<= 0 mip) (pos? mip-count) (<= (+ mip mip-count) mips))
      (preflight-fail! :validation {:reason-detail :mip-range-out-of-bounds
                                    :resource (:id desc) :mip mip :mips mip-count :max-mips mips}))
    (let [[width height layers] (preflight-mip-extent (:extent desc) mip)
          [x y z] (or origin [0 0 (or layer 0)])
          [w h d] (or size [width height (or layer-count 1)])
          fmt (:format desc)
          [bw bh _bp] (ledger/block fmt)
          view-formats (:view-formats desc)
          creation-dimension (or (:dimension desc)
                                 (if (= 1 (nth (:extent desc) 2 1)) :2d :2d-array))]
      (when-not (and (<= 0 x) (<= 0 y) (<= 0 z)
                     (pos? w) (pos? h) (pos? d)
                     (<= (+ x w) width) (<= (+ y h) height) (<= (+ z d) layers)
                     (zero? (mod x bw)) (zero? (mod y bh))
                     (or (= (+ x w) width) (zero? (mod w bw)))
                     (or (= (+ y h) height) (zero? (mod h bh)))
                     (or (nil? view-format) (= view-format fmt) (contains? view-formats view-format))
                     (case creation-dimension
                       :2d (or (nil? dimension) (= :2d dimension))
                       :2d-array (or (nil? dimension) (#{:2d :2d-array} dimension))
                       :cube (or (nil? dimension) (#{:2d :2d-array :cube} dimension))
                       true)
                     (case dimension
                       :2d (= 1 d)
                       :cube (and (= w h) (= 6 d))
                       :cube-array (and (= w h) (zero? (mod d 6)))
                       true)
                     (case aspect
                       :stencil-only (= :depth24plus-stencil8 fmt)
                       :depth-only (#{:depth32float :depth24plus-stencil8} fmt)
                       true))
        (preflight-fail! :validation {:reason-detail :invalid-image-view
                                      :resource (:id desc) :format fmt :view-format view-format
                                      :origin [x y z] :extent [w h d] :mip-extent [width height layers]
                                      :dimension dimension :creation-dimension creation-dimension
                                      :aspect aspect}))
      {:origin [x y z] :extent [w h d] :mip mip :aspect (or aspect :all)})))


(defn- preflight-bounds-ok?
  [rect [sw sh]]
  (and (vector? rect) (<= 4 (count rect))
       (let [x (double (nth rect 0))
             y (double (nth rect 1))
             w (double (nth rect 2))
             h (double (nth rect 3))]
         (and (<= 0.0 x) (<= 0.0 y)
              (> w 0.0) (> h 0.0)
              (<= (+ x w) (double sw))
              (<= (+ y h) (double sh))))))


(defn- preflight-check-gen!
  [desc ref]
  (when-not (= (:generation ref) (:generation desc))
    (preflight-fail! :stale {:resource (:resource ref)
                             :generation (:generation ref)
                             :current-generation (:generation desc)}))
  (when (:unreadable? desc)
    (preflight-fail! :stale {:resource (:resource ref) :unreadable? true})))


(defn- preflight-check-write-rev!
  [desc ref]
  (preflight-check-gen! desc ref)
  (let [cur (preflight-rev (:revision desc))
        exp (preflight-rev (:dao.nao.wgpu/expected-revision ref))
        nxt (preflight-rev (:dao.nao.wgpu/next-revision ref))]
    (when (nil? nxt)
      (preflight-fail! :validation {:resource (:resource ref) :reason-detail :missing-next-revision}))
    (when-not (and (some? exp) (= exp cur))
      (preflight-fail! :stale {:resource (:resource ref) :expected exp :current cur}))
    (when-not (= nxt (word/add exp word/one))
      (preflight-fail! :stale {:resource (:resource ref) :expected exp :next nxt}))
    nxt))


(defn- preflight-check-read-rev!
  [desc ref]
  (preflight-check-gen! desc ref)
  (when (contains? ref :dao.nao.wgpu/next-revision)
    (preflight-fail! :validation {:resource (:resource ref) :reason-detail :unexpected-next-revision}))
  (let [cur (preflight-rev (:revision desc))
        rev (preflight-rev (:revision ref))]
    (when-not (= rev cur)
      (preflight-fail! :stale {:resource (:resource ref) :revision rev :current cur}))))


(defn- preflight-reference!
  "Mirror `boundary/reference` (boundary.cljc:310-337) against the step-entry
   virtual state `vstate`, tracking intra-step accesses and deferred writes in
   `step-ctx` when scoped to a `:render` or `:compute` step."
  [vstate step-ctx ref usage]
  (let [id (:resource ref)]
    (when (contains? (:evicted vstate) id)
      (preflight-fail! :needs-upload {:resource id}))
    (let [desc (get-in vstate [:resources id])]
      (when-not desc
        (preflight-fail! :missing-dependency {:resource id}))
      (preflight-check-gen! desc ref)
      (if (:busy-writer? desc)
        ;; Live non-waiting-atlas writer claim on device: boundary returns :busy
        ;; before usage/access/revision checks. Never convert live backpressure
        ;; into :plan-refused.
        [step-ctx desc (preflight-rev (:dao.nao.wgpu/next-revision ref))]
        (do
          (when (and (some? usage) (not (contains? (:usage desc) usage)))
            (preflight-fail! :validation {:resource id :usage (:usage desc) :required usage}))
          (let [next-rev (:dao.nao.wgpu/next-revision ref)]
            (when step-ctx
              (let [{:keys [reads write]} (get-in step-ctx [:access id])
                    overlaps? (fn [prior]
                                (or (not= :texture (:kind desc))
                                    (preflight-subresources-overlap? (assoc prior :resource id) ref)))]
                (when-not (if next-rev
                            (and (nil? write) (not-any? overlaps? reads))
                            (or (nil? write) (not (overlaps? write))))
                  (preflight-fail! :validation {:reason-detail :intra-step-hazard :resource id}))))
            (let [nxt (if next-rev
                        (preflight-check-write-rev! desc ref)
                        (do (preflight-check-read-rev! desc ref) nil))
                  step-ctx' (when step-ctx
                              (cond-> step-ctx
                                next-rev (-> (assoc-in [:access id :write] ref)
                                             (assoc-in [:writes id] nxt))
                                (not next-rev) (update-in [:access id :reads] (fnil conj #{}) ref)))]
              [step-ctx' desc nxt])))))))


(defn- preflight-bind-resource!
  "Mirror `boundary/bind-resource` (boundary.cljc:467-515) for one declared
   program binding slot against step-entry `vstate`."
  [vstate step-ctx [slot kind _stages params] binding]
  (if (= :sampler kind)
    (do
      (when-not (and (map? binding) (:sampler binding) (not (contains? binding :resource))
                     (= (= :comparison (:kind params)) (contains? (:sampler binding) :compare)))
        (preflight-fail! :validation {:reason-detail :sampler-binding-mismatch
                                      :slot slot :binding binding :params params}))
      step-ctx)
    (do
      (when-not (and (map? binding) (:resource binding) (not (contains? binding :sampler)))
        (preflight-fail! :validation {:reason-detail :resource-binding-mismatch
                                      :slot slot :kind kind :binding binding}))
      (let [usage (case kind
                    :uniform :uniform
                    (:storage :read-only-storage) :storage
                    :texture :sampled
                    :storage-texture :storage-binding
                    :external nil)
            [step-ctx' desc _] (preflight-reference! vstate step-ctx binding usage)]
        (when-not (:busy-writer? desc)
          (let [change? (contains? binding :dao.nao.wgpu/next-revision)
                writable? (boolean (or (= kind :storage)
                                       (and (= kind :storage-texture)
                                            (not= :read-only (:access params)))))]
            (when-not (= change? writable?)
              (preflight-fail! :validation {:reason-detail :binding-writability-mismatch
                                            :slot slot :kind kind :writable? writable? :change? change?}))
            (case kind
              (:uniform :storage :read-only-storage)
              (when-not (= :buffer (:kind desc))
                (preflight-fail! :validation {:reason-detail :buffer-kind-required
                                              :slot slot :kind (:kind desc)}))

              :external
              (when-not (= :import (:kind desc))
                (preflight-fail! :validation {:reason-detail :import-kind-required
                                              :slot slot :kind (:kind desc)}))

              :texture
              (do
                (when-not (= (:dim params) (get binding :dimension (:dim params)))
                  (preflight-fail! :validation {:reason-detail :texture-dim-mismatch
                                                :slot slot :expected (:dim params) :actual (:dimension binding)}))
                (preflight-image-range! desc (assoc binding :dimension (:dim params)))
                (when-not (= (boolean (:multisampled? params)) (> (or (:samples desc) 1) 1))
                  (preflight-fail! :validation {:reason-detail :texture-multisample-mismatch
                                                :slot slot :samples (:samples desc)}))
                (when (some? (:sample params))
                  (let [actual-sample (case (:format desc)
                                        (:r16uint :r32uint) :uint
                                        (:depth24plus-stencil8 :depth32float) :depth
                                        :rgba16float (if (contains? (get-in vstate [:options :features])
                                                                    :float16-filterable)
                                                       :float :unfilterable-float)
                                        :float)]
                    (when-not (= (:sample params) actual-sample)
                      (preflight-fail! :validation {:reason-detail :texture-sample-kind-mismatch
                                                    :slot slot :expected (:sample params) :actual actual-sample})))))

              :storage-texture
              (do
                (when-not (= (:dim params) (get binding :dimension (:dim params)))
                  (preflight-fail! :validation {:reason-detail :storage-texture-dim-mismatch
                                                :slot slot :expected (:dim params) :actual (:dimension binding)}))
                (preflight-image-range! desc (assoc binding :dimension (:dim params)))
                (when-not (and (= (get binding :format (:format desc)) (:format params))
                               (or (= :write-only (:access params))
                                   (contains? (get-in vstate [:options :features]) :storage-read-write)))
                  (preflight-fail! :unsupported {:reason-detail :storage-texture-unsupported
                                                 :slot slot :format (get binding :format (:format desc))})))

              nil)))
        step-ctx'))))


(defn- preflight-op-bindings!
  [vstate step-ctx program bind]
  (if (some? program)
    (let [prog (get-in vstate [:programs program])]
      (when-not prog
        (preflight-fail! :stale {:program program}))
      (if-let [decls (:bindings prog)]
        (do
          (when-not (= (set (map first decls)) (set (keys bind)))
            (preflight-fail! :validation {:reason-detail :binding-slots-mismatch
                                          :program program
                                          :expected (mapv first decls)
                                          :actual (vec (keys bind))}))
          (reduce (fn [sc [slot :as decl]]
                    (preflight-bind-resource! vstate sc decl (get bind slot)))
                  step-ctx decls))
        (reduce (fn [sc [_ binding]]
                  (if (and (map? binding) (:resource binding))
                    (first (preflight-reference! vstate sc binding nil))
                    sc))
                step-ctx bind)))
    (reduce (fn [sc [_ binding]]
              (if (and (map? binding) (:resource binding))
                (first (preflight-reference! vstate sc binding nil))
                sc))
            step-ctx bind)))


(defn- preflight-target
  [vstate step-ctx surface-config target write?]
  (if (= :surface target)
    (do
      (when-not (and surface-config write?)
        (preflight-fail! :validation {:target :surface :surface surface-config :write? write?}))
      [step-ctx {:format (:format surface-config)
                 :extent (:extent surface-config)
                 :samples 1}])
    (do
      (when-not (= write? (contains? target :dao.nao.wgpu/next-revision))
        (preflight-fail! :validation {:resource (:resource target)
                                      :reason-detail :attachment-writability-mismatch
                                      :write? write?}))
      (let [[step-ctx' desc _] (preflight-reference! vstate step-ctx target :render-attachment)
            img (preflight-image-range! desc target)
            [w h _] (:extent img)]
        [step-ctx' {:format (get target :format (:format desc))
                    :extent [w h]
                    :samples (or (:samples desc) 1)}]))))


(defn- preflight-commit-writes
  [vstate writes]
  (reduce-kv (fn [vs id nxt]
               (assoc-in vs [:resources id :revision] nxt))
             vstate writes))


(defn- preflight-render-step
  [vstate surface-config {:keys [colors depth-stencil ops]}]
  (let [all-targets (cond-> (into [] (mapcat #(keep % [:target :resolve])) colors)
                      depth-stencil (conj (:target depth-stencil)))
        depth-writes? (boolean (and depth-stencil
                                    (or (not (:depth-read-only? depth-stencil))
                                        (and (:stencil-store depth-stencil)
                                             (not (:stencil-read-only? depth-stencil))))))]
    ;; B2: target aliasing (surface twice, overlapping texture subresources, depth alias)
    (doseq [[i target] (map-indexed vector all-targets)
            other (drop (inc i) all-targets)]
      (when (or (and (= :surface target) (= :surface other))
                (preflight-subresources-overlap? target other))
        (preflight-fail! :validation {:reason-detail :aliased-target :target target :other other})))
    ;; Validate targets (view formats, mip/layer ranges, samples, generation, revision)
    (let [[step-ctx color-formats color-samples extents]
          (reduce (fn [[sc fmts smps exts] {:keys [target resolve]}]
                    (let [[sc t-info] (preflight-target vstate sc surface-config target true)
                          [sc r-info] (if resolve
                                        (preflight-target vstate sc surface-config resolve true)
                                        [sc nil])]
                      (when r-info
                        (when (and (:format t-info) (:format r-info)
                                   (not= (:format t-info) (:format r-info)))
                          (preflight-fail! :validation {:reason-detail :resolve-format-mismatch
                                                        :target (:format t-info) :resolve (:format r-info)}))
                        (when-not (= [4 1] [(:samples t-info) (:samples r-info)])
                          (preflight-fail! :validation {:reason-detail :resolve-sample-count-mismatch
                                                        :target (:samples t-info) :resolve (:samples r-info)})))
                      [sc
                       (conj fmts (:format t-info))
                       (conj smps (:samples t-info))
                       (cond-> exts
                         (:extent t-info) (conj (:extent t-info))
                         (and r-info (:extent r-info)) (conj (:extent r-info)))]))
                  [{:access {} :writes {}} [] [] []]
                  colors)
          [step-ctx depth-info] (if depth-stencil
                                  (preflight-target vstate step-ctx surface-config (:target depth-stencil) depth-writes?)
                                  [step-ctx nil])
          depth-format (:format depth-info)
          all-samples (cond-> color-samples depth-info (conj (:samples depth-info)))
          sample-count (or (first all-samples) 1)
          extents (cond-> extents (and depth-info (:extent depth-info)) (conj (:extent depth-info)))
          step-extent (first extents)]
      (when-not (every? #(= sample-count %) all-samples)
        (preflight-fail! :validation {:reason-detail :attachment-sample-count-mismatch :samples all-samples}))
      (when (and depth-format (not (#{:depth24plus-stencil8 :depth32float} depth-format)))
        (preflight-fail! :validation {:reason-detail :invalid-depth-format :format depth-format}))
      (when (and depth-stencil
                 (some #(contains? depth-stencil %)
                       [:stencil-load :stencil-store :stencil-clear :stencil-read-only?])
                 (not= :depth24plus-stencil8 depth-format))
        (preflight-fail! :validation {:reason-detail :stencil-requires-depth24plus-stencil8
                                      :format depth-format}))
      (when (and (seq extents) (some #(not= step-extent %) extents))
        (preflight-fail! :validation {:reason-detail :attachment-extent-mismatch :extents extents}))
      ;; Per-op B2 + B3 checks against step-entry vstate
      (let [step-ctx'
            (reduce
              (fn [sc {:keys [program state bind vertices index scissor viewport]}]
                ;; B2: intra-step write+sample hazard against render targets
                (doseq [[slot binding] bind
                        :when (and (map? binding) (:resource binding))
                        target all-targets]
                  (when (preflight-subresources-overlap? target binding)
                    (preflight-fail! :validation {:reason-detail :write-sample-hazard
                                                  :slot slot :resource (:resource binding)})))
                ;; B2: program binding declarations, sampler/resource kinds, usage, generation, revision, step-access
                (let [sc (preflight-op-bindings! vstate sc program bind)
                      sc (reduce (fn [sc [_ v]]
                                   (if (map? v)
                                     (let [[sc desc _] (preflight-reference! vstate sc v :vertex)]
                                       (when-not (or (:busy-writer? desc) (= :buffer (:kind desc)))
                                         (preflight-fail! :validation {:reason-detail :vertex-buffer-required
                                                                       :resource (:resource v)}))
                                       sc)
                                     sc))
                                 sc vertices)
                      sc (if (map? index)
                           (let [[sc desc _] (preflight-reference! vstate sc index :index)]
                             (when-not (or (:busy-writer? desc) (= :buffer (:kind desc)))
                               (preflight-fail! :validation {:reason-detail :index-buffer-required
                                                             :resource (:resource index)}))
                             sc)
                           sc)]
                  ;; B3: target format & depth-stencil & multisample consistency (when known)
                  (when-let [targets (:targets state)]
                    (when-not (= (count targets) (count color-formats))
                      (preflight-fail! :validation {:reason-detail :target-count-mismatch
                                                    :expected (count color-formats) :actual (count targets)}))
                    (doseq [[expected target-state] (map vector color-formats targets)]
                      (when (and (some? expected) (not= expected (:format target-state)))
                        (preflight-fail! :validation {:reason-detail :target-format-mismatch
                                                      :expected expected :actual (:format target-state)}))))
                  (when-let [ds (:depth-stencil state)]
                    (when-not depth-stencil
                      (preflight-fail! :validation {:reason-detail :depth-stencil-missing}))
                    (when (and (some? depth-format) (not= depth-format (:format ds)))
                      (preflight-fail! :validation {:reason-detail :depth-format-mismatch
                                                    :expected depth-format :actual (:format ds)}))
                    (when (and (:write? ds) (not depth-writes?))
                      (preflight-fail! :validation {:reason-detail :depth-read-only-write}))
                    (when (and (or (:stencil-front ds) (:stencil-back ds))
                               (not= :depth24plus-stencil8 depth-format))
                      (preflight-fail! :validation {:reason-detail :stencil-requires-depth24plus-stencil8
                                                    :format depth-format})))
                  (when (and (seq all-samples)
                             (not= sample-count (get-in state [:multisample :count] 1)))
                    (preflight-fail! :validation {:reason-detail :multisample-count-mismatch
                                                  :expected sample-count
                                                  :actual (get-in state [:multisample :count] 1)}))
                  ;; B3: scissor & viewport extent bounds (when known)
                  (when step-extent
                    (when (some? scissor)
                      (when-not (preflight-bounds-ok? scissor step-extent)
                        (preflight-fail! :extent-out-of-bounds {:scissor scissor :extent step-extent})))
                    (when (some? viewport)
                      (when-not (preflight-bounds-ok? viewport step-extent)
                        (preflight-fail! :extent-out-of-bounds {:viewport viewport :extent step-extent}))))
                  sc))
              step-ctx
              ops)]
        ;; Commit projected writes once at step completion
        (preflight-commit-writes vstate (:writes step-ctx'))))))


(defn- preflight-copy-step
  [vstate {:keys [source destination extent]}]
  (let [[_ src _] (preflight-reference! vstate nil source :copy-src)
        [_ dst nxt] (preflight-reference! vstate nil destination :copy-dst)]
    (when-not (contains? destination :dao.nao.wgpu/next-revision)
      (preflight-fail! :validation {:resource (:resource destination)
                                    :reason-detail :missing-next-revision}))
    (when (and extent (= :texture (:kind src)))
      (preflight-image-range! src (assoc source :extent extent)))
    (when (and extent (= :texture (:kind dst)))
      (preflight-image-range! dst (assoc destination :extent extent)))
    (if nxt
      (assoc-in vstate [:resources (:resource destination) :revision] nxt)
      vstate)))


(defn- preflight-compute-step
  "Mirror `boundary/pass-plan` for `:compute` steps (boundary.cljc:314-337,725-730):
   evaluate ALL ops against the step-entry snapshot, track intra-step accesses,
   and commit projected writes once at step completion."
  [vstate {:keys [ops]}]
  (let [step-ctx (reduce (fn [sc {:keys [program bind]}]
                           (preflight-op-bindings! vstate sc program bind))
                         {:access {} :writes {}}
                         ops)]
    (preflight-commit-writes vstate (:writes step-ctx))))


(defn- preflight-pass
  [vstate {surface :dao.nao.wgpu/surface uploads :dao.nao.wgpu/uploads steps :dao.nao.wgpu/steps}]
  (let [surface-config (when surface
                         (let [cfg (get-in vstate [:surfaces (:slot surface)])]
                           (when-not (and cfg (= (:generation surface) (:generation cfg)))
                             (preflight-fail! :stale {:surface surface :config cfg}))
                           cfg))
        vstate (reduce (fn [vs ref]
                         (let [[_ desc nxt] (preflight-reference! vs nil ref :copy-dst)]
                           (when (and (not (:busy-writer? desc)) (= :texture (:kind desc)))
                             (when-not (= 1 (or (:samples desc) 1))
                               (preflight-fail! :validation {:resource (:resource ref) :samples (:samples desc)}))
                             (preflight-image-range! desc ref))
                           (if nxt
                             (assoc-in vs [:resources (:resource ref) :revision] nxt)
                             vs)))
                       vstate uploads)]
    (reduce (fn [vs step]
              (case (:kind step)
                :render (preflight-render-step vs surface-config step)
                :copy (preflight-copy-step vs step)
                :compute (preflight-compute-step vs step)
                vs))
            vstate steps)))


(defn- preflight-display-batch!
  "Pure virtual projection preflight over `(:commands numbered)` seeded from
   `device`'s committed `:surfaces`, `:resources`/`:backings`, `:programs`,
   `:last-generation`, `:evicted`, and `:waiting-atlas` predecessor chains.
   Enforces submission-time B1/B2/B3 invariants before a single command
   reaches `hand-off`, without mutating `device`, calling `boundary/append!`,
   or rejecting live `:pending` backpressure."
  [device numbered]
  (let [atlas-ids (get-in device [:options :atlas-ids])
        writer-claims (or (:writer-claims device) {})
        pending (or (:pending device) {})
        seed {:surfaces (or (:surfaces device) {})
              :last-generation (or (:last-generation device) 0)
              :evicted (or (:evicted device) {})
              :options (select-keys (:options device) [:atlas-ids :features])
              :resources
              (into {}
                    (keep (fn [[id backing]]
                            (when-let [desc (get-in device [:backings backing])]
                              (let [claim-req (get writer-claims backing)
                                    claim-plan (when claim-req (get pending claim-req))
                                    atlas-pending-rev (when (and (contains? atlas-ids id)
                                                                 claim-plan
                                                                 (= backing (:atlas claim-plan))
                                                                 (= :waiting-atlas (:status claim-plan)))
                                                        (get-in claim-plan [:writes backing]))
                                    busy-writer? (some? claim-req)
                                    extent (:extent desc)
                                    layers (if (vector? extent) (nth extent 2 1) 1)
                                    dim (when (= :texture (:kind desc))
                                          (or (:dimension desc) (if (= 1 layers) :2d :2d-array)))]
                                [id (cond-> (assoc (select-keys desc [:id :kind :format :extent :usage
                                                                      :mips :samples :generation :revision
                                                                      :view-formats :unreadable? :size :digest])
                                                   :layers layers
                                                   :dimension dim)
                                      atlas-pending-rev (assoc :atlas-pending-revision atlas-pending-rev)
                                      busy-writer? (assoc :busy-writer? true))]))))
                    (:resources device))
              :programs (or (:programs device) {})}]
    (reduce
      (fn [vstate {op :dao.nao.wgpu/op :as c}]
        (case op
          :dao.nao.wgpu/resource
          (let [id (:dao.nao.wgpu/id c)
                action (:dao.nao.wgpu/action c)
                old (get-in vstate [:resources id])]
            (case action
              :put
              (let [restore (get-in vstate [:evicted id])
                    exp (preflight-rev (:dao.nao.wgpu/expected-revision c))
                    nxt (preflight-rev (:dao.nao.wgpu/next-revision c))
                    gen (:dao.nao.wgpu/generation c)
                    digest (:dao.nao.wgpu/digest c)
                    kind (:dao.nao.wgpu/kind c)
                    extent (:dao.nao.wgpu/extent c)
                    usage (:dao.nao.wgpu/usage c)
                    mips (or (:dao.nao.wgpu/mips c) 1)
                    samples (or (:dao.nao.wgpu/samples c) 1)
                    view-formats (:dao.nao.wgpu/view-formats c)
                    layers (if (vector? extent) (nth extent 2 1) 1)
                    dim (when (= :texture kind)
                          (or (:dao.nao.wgpu/dimension c) (if (= 1 layers) :2d :2d-array)))
                    owned-version? (and old
                                        (= exp (preflight-rev (:revision old)))
                                        (= gen (:generation old)))]
                (if restore
                  (do
                    (when-not (= [gen nxt digest]
                                 [(:generation restore) (preflight-rev (:revision restore)) (:digest restore)])
                      (preflight-fail! :stale {:resource id :restore true}))
                    (let [restore-layers (if (vector? (:extent restore)) (nth (:extent restore) 2 1) 1)
                          restore-dim (when (= :texture (:kind restore))
                                        (or (:dimension restore) (if (= 1 restore-layers) :2d :2d-array)))
                          cand {:kind kind
                                :size (when-let [sz (:dao.nao.wgpu/size c)]
                                        (if (word/pair? sz) sz (word/from-number sz)))
                                :extent extent :format (:dao.nao.wgpu/format c) :mips mips :samples samples
                                :usage usage :view-formats view-formats :dimension dim}
                          prev (assoc (select-keys restore [:kind :size :extent :format :mips :samples :usage :view-formats])
                                      :dimension restore-dim)]
                      (when-not (and (:dao.nao.wgpu/data c) (= cand prev))
                        (preflight-fail! :validation {:resource id :restore true}))))
                  (do
                    (when-not (if old owned-version? (and (nil? exp) (nil? gen)))
                      (preflight-fail! :stale {:resource id :expected exp :generation gen
                                               :current (:revision old) :current-generation (:generation old)}))
                    (when-not (= nxt (if old (word/add exp word/one) word/one))
                      (preflight-fail! :stale {:resource id :expected exp :next nxt}))))
                (when (= :texture kind)
                  (let [[width height] extent]
                    (when-not (case dim
                                :2d (= 1 layers)
                                :cube (and (= width height) (= 6 layers))
                                :cube-array (and (= width height) (zero? (mod layers 6)))
                                true)
                      (preflight-fail! :validation {:resource id :dimension dim :extent extent}))))
                (when (and (:dao.nao.wgpu/data c) (not (contains? usage :copy-dst)))
                  (preflight-fail! :validation {:resource id :usage usage :required :copy-dst}))
                (let [g (if restore
                          (:generation restore)
                          (let [n (inc (:last-generation vstate))]
                            (when-not (word/u32? n)
                              (preflight-fail! :capacity {:resource id :generation n}))
                            n))
                      desc {:id id
                            :kind kind
                            :dimension dim
                            :size (when-let [sz (:dao.nao.wgpu/size c)]
                                    (if (word/pair? sz) sz (word/from-number sz)))
                            :format (:dao.nao.wgpu/format c)
                            :extent extent
                            :mips mips
                            :layers layers
                            :samples samples
                            :usage usage
                            :view-formats view-formats
                            :generation g
                            :revision nxt
                            :digest digest}]
                  (cond-> (-> vstate
                              (assoc-in [:resources id] desc)
                              (update :evicted dissoc id))
                    (not restore) (assoc :last-generation g))))

              :patch
              (do
                (when-not old (preflight-fail! :stale {:resource id}))
                (when-not (= (:dao.nao.wgpu/kind c) (:kind old))
                  (preflight-fail! :validation {:resource id :kind (:dao.nao.wgpu/kind c) :expected (:kind old)}))
                (let [ref {:resource id
                           :generation (:dao.nao.wgpu/generation c)
                           :dao.nao.wgpu/expected-revision (:dao.nao.wgpu/expected-revision c)
                           :dao.nao.wgpu/next-revision (:dao.nao.wgpu/next-revision c)
                           :mip (:dao.nao.wgpu/mip c)
                           :origin (:dao.nao.wgpu/origin c)
                           :aspect (:dao.nao.wgpu/aspect c)
                           :extent (:dao.nao.wgpu/extent c)}]
                  (if-let [pending-rev (:atlas-pending-revision old)]
                    (let [effective-old (assoc old :revision pending-rev)]
                      (when-not (contains? (:usage effective-old) :copy-dst)
                        (preflight-fail! :validation {:resource id :usage (:usage effective-old) :required :copy-dst}))
                      (let [nxt (preflight-check-write-rev! effective-old ref)]
                        (when (= :texture (:kind effective-old))
                          (when-not (= 1 (or (:samples effective-old) 1))
                            (preflight-fail! :validation {:resource id :samples (:samples effective-old)}))
                          (preflight-image-range! effective-old ref))
                        (assoc-in vstate [:resources id]
                                  (assoc old :atlas-pending-revision nxt))))
                    (if (:busy-writer? old)
                      (do
                        (preflight-check-gen! old ref)
                        vstate)
                      (do
                        (when-not (contains? (:usage old) :copy-dst)
                          (preflight-fail! :validation {:resource id :usage (:usage old) :required :copy-dst}))
                        (let [nxt (preflight-check-write-rev! old ref)]
                          (when (= :texture (:kind old))
                            (when-not (= 1 (or (:samples old) 1))
                              (preflight-fail! :validation {:resource id :samples (:samples old)}))
                            (preflight-image-range! old ref))
                          (assoc-in vstate [:resources id :revision] nxt)))))))

              :release
              (let [exp (preflight-rev (:dao.nao.wgpu/expected-revision c))
                    gen (:dao.nao.wgpu/generation c)
                    owned-version? (and old
                                        (= exp (preflight-rev (:revision old)))
                                        (= gen (:generation old)))]
                (when-not (and old (or (and (nil? exp) (nil? gen)) owned-version?))
                  (preflight-fail! :stale {:resource id :expected exp :generation gen
                                           :current (:revision old) :current-generation (:generation old)}))
                (update vstate :resources dissoc id))

              vstate))

          :dao.nao.wgpu/program
          (let [id (:dao.nao.wgpu/id c)
                desc {:digest (:dao.nao.wgpu/digest c)
                      :bindings (vec (sort-by first (:dao.nao.wgpu/bindings c)))
                      :vertex (:dao.nao.wgpu/vertex c)}]
            (when-let [existing (get-in vstate [:programs id])]
              (when-not (= (select-keys existing [:digest :bindings :vertex]) desc)
                (preflight-fail! :stale {:program id})))
            (assoc-in vstate [:programs id] desc))

          :dao.nao.wgpu/surface
          (let [slot (:dao.nao.wgpu/slot c)]
            (if (= :detach (:dao.nao.wgpu/action c))
              (update vstate :surfaces dissoc slot)
              (assoc-in vstate [:surfaces slot]
                        {:slot slot
                         :generation (:dao.nao.wgpu/generation c)
                         :format (:dao.nao.wgpu/format c)
                         :extent (:dao.nao.wgpu/extent c)})))

          :dao.nao.wgpu/pass
          (preflight-pass vstate c)

          :dao.nao.wgpu/readback
          (let [src (:dao.nao.wgpu/source c)
                [_ desc _] (preflight-reference! vstate nil src :copy-src)]
            (when (and (not (:busy-writer? desc)) (= :texture (:kind desc)))
              (let [[x y w h] (:rect src)]
                (when-not (and (= (:dao.nao.wgpu/format c) (:format desc))
                               (some? (:dao.nao.wgpu/format c))
                               (= 1 (or (:samples desc) 1))
                               (pos? (or w 0)) (pos? (or h 0)))
                  (preflight-fail! :validation {:resource (:resource src) :reason-detail :invalid-readback}))
                (preflight-image-range! desc (assoc src :origin [x y (get src :layer 0)] :extent [w h 1]))))
            vstate)

          vstate))
      seed
      (:commands numbered))
    nil))


(defn submit-display!
  "Submit one display plan through the single-writer arbiter.

   :plan is the authored plan of an admitted attempt; a closed plan is
   re-numbered after verifying every embedded command attempt matches the
   selection. Either way the arbiter assigns the request IDs, so the
   address, correlation and derivation of the returned :plan are final, and
   the plan must carry the selection its :attempt-id names. The receipt's
   :events are the device facts observed for the plan's requests, never an
   assumption: a boundary that has not answered yet yields no :submitted.

   Answers {:status :ok :receipt … :plan … :evidence …}, {:status :failed
   :reason …} once the device was engaged and the arbiter froze, or a
   {:status :refused :reason …} map. A refusal with :retry? true executed
   nothing and may be retried."
  [arbiter {:keys [writer-id epoch attempt-id plan]}]
  (let [identity (composer/plan-identity plan)
        mismatch (command-attempt-mismatch plan attempt-id)]
    (submit! arbiter
             {:kind :display :writer-id writer-id :epoch epoch
              :attempt-id attempt-id :identity identity
              :bound (get-in plan [:selection :attempt-id])
              :command-mismatch mismatch}
             (fn [{:keys [device]}]
               (let [numbered (if (:commands plan)
                                (composer/finalize-plan plan epoch (:last-request device))
                                (composer/link device plan))]
                 (preflight-display-batch! device numbered)
                 numbered))
             (fn [numbered results evidence]
               (let [address (:address numbered)]
                 {:receipt {:kind :display :epoch epoch :attempt-id attempt-id
                            :address address :correlation (:correlation numbered)
                            :requests (mapv :request results)
                            :events (vec (distinct (mapcat :events results)))
                            :result (presented attempt-id evidence)}
                  :attempt-id attempt-id
                  :attempt-identity identity
                  :bind (fn [s]
                          (-> s
                              (assoc :last-attempt attempt-id
                                     :last-attempt-identity identity)
                              (remember :attempts {:attempt-id attempt-id
                                                   :identity identity
                                                   :address address})))})))))


(defn submit-physics!
  "Submit one physics/compute batch through the same single-writer arbiter,
   sharing its monotonic request-ID assignment with display. Answers the same
   status shapes as submit-display!; :events again come from device evidence."
  [arbiter {:keys [writer-id epoch tick commands]}]
  (submit! arbiter
           {:kind :physics :writer-id writer-id :epoch epoch :tick tick}
           (fn [{:keys [device]}]
             (composer/finalize-plan {:commands (vec commands)} epoch (:last-request device)))
           (fn [_numbered results _evidence]
             {:receipt {:kind :physics :epoch epoch :tick tick
                        :requests (mapv :request results)
                        :events (vec (distinct (mapcat :events results)))}})))


(defn reconcile!
  "Advance to a strictly newer epoch on the same canonical device and stay
   fenced. :device is the boundary state value the host re-opened; its epoch
   is read from it when :epoch is omitted and must agree when it is given.
   Repeating the call for an epoch that already awaits confirmation changes
   nothing, so an interrupted recovery resumes."
  [arbiter {:keys [epoch device]}]
  (let [target (or epoch (:epoch device))
        owner (get-in device [::writer :writer-id])
        snapshot @arbiter
        idempotent? (and (not (:closed? snapshot))
                         (not (:in-flight snapshot))
                         (= target (:epoch snapshot))
                         (= target (:recovery snapshot)))]
    (if idempotent?
      {:status :ok :epoch target :frozen? true}
      (let [pre-refusal
            (decide! arbiter
                     (fn [{current :epoch recovery :recovery
                           :keys [writer-id device-id lease] :as s}]
                       (let [shared (some-> lease deref)
                             shared-owner (:writer-id shared)
                             shared-epoch (:epoch shared)]
                         (cond
                           (:closed? s)
                           [s {:reason :closed}]

                           (or (:in-flight s) (:in-flight shared))
                           [s {:reason :busy :retry? true}]

                           (and (= target current) (= target recovery))
                           [s nil]

                           (or (not (map? device)) (not= (:device device) device-id))
                           [s {:reason :device-mismatch :device-id (:device device)
                               :current-device device-id}]

                           (or (not (word/u32? target)) (not= target (:epoch device)))
                           [s {:reason :epoch-mismatch :epoch target :device-epoch (:epoch device)}]

                           (not (> target (max current (or shared-epoch 0))))
                           [s {:reason :stale-epoch :current-epoch (max current (or shared-epoch 0))
                               :epoch target}]

                           (or (and owner (not= owner writer-id))
                               (and shared-owner (not= shared-owner writer-id)))
                           [s {:reason :aliased-writer :owner (or owner shared-owner) :attempted writer-id}]

                           (not= :ready (:status device))
                           [s {:reason :device-unavailable :status (:status device)}]

                           :else [s nil]))))]
        (if pre-refusal
          pre-refusal
          (let [{:keys [lease writer-id stream-identity device-id]} @arbiter
                desired {:writer-id writer-id
                         :stream-identity stream-identity
                         :device-id device-id
                         :epoch target
                         :fence (:last-request device)}
                advanced (advance-lease-epoch! lease desired)]
            (if-not (:ok? advanced)
              (if (:retry? advanced)
                {:status :refused :reason :busy :retry? true}
                (decide! arbiter (fn [s] [s (dissoc advanced :ok?)])))
              (or (decide! arbiter
                           (fn [{current :epoch :as s}]
                             (cond
                               (:closed? s) [s {:reason :closed}]
                               (:in-flight s) [s {:reason :busy :retry? true}]
                               :else
                               [(-> s
                                    (assoc :epoch target
                                           :device (claim device writer-id stream-identity)
                                           :frozen? true :freeze-reason :recovery
                                           :fenced-epoch current :recovery target
                                           :last-attempt nil
                                           :last-attempt-identity nil
                                           :attempts {:items [] :bytes 0}))
                                nil])))
                  {:status :ok :epoch target :frozen? true}))))))))


(defn confirm-recovery!
  "Lift the recovery fence on both the shared device lease and the arbiter once
   the composer is confirmed on the epoch the arbiter advanced to. Any other
   epoch, or an arbiter that never advanced, is refused and stays fenced."
  [arbiter epoch]
  (let [snapshot @arbiter
        shared (some-> (:lease snapshot) deref)
        pre-refusal
        (cond
          (:closed? snapshot) {:reason :closed}
          (and (= epoch (:epoch snapshot)) (not (:frozen? snapshot))
               (not (and shared (= epoch (:epoch shared)) (:frozen? shared))))
          nil
          (not (and (= epoch (:recovery snapshot)) (= epoch (:epoch snapshot))))
          {:reason :recovery-unconfirmed :epoch epoch
           :recovery (:recovery snapshot) :current-epoch (:epoch snapshot)}
          :else nil)]
    (if pre-refusal
      (decide! arbiter (fn [s] [s pre-refusal]))
      (let [lease-res (if (and (= epoch (:epoch snapshot)) (not (:frozen? snapshot)) (nil? shared))
                        {:ok? true}
                        (confirm-lease-recovery! (:lease snapshot) (lease-desired snapshot) epoch))]
        (if-not (:ok? lease-res)
          (decide! arbiter (fn [s] [s (dissoc lease-res :ok? :lease)]))
          (or (decide! arbiter
                       (fn [s]
                         (cond
                           (:closed? s)
                           [s {:reason :closed}]

                           (and (= epoch (:epoch s)) (not (:frozen? s)))
                           [s nil]

                           (and (= epoch (:recovery s)) (= epoch (:epoch s)))
                           [(-> s (assoc :frozen? false) (dissoc :recovery :freeze-reason :fenced-epoch)) nil]

                           :else
                           [s {:reason :recovery-unconfirmed :epoch epoch
                               :recovery (:recovery s) :current-epoch (:epoch s)}])))
              {:status :ok :epoch epoch :frozen? false}))))))


(defn close-arbiter!
  "Permanently fence the arbiter so no late write can land after teardown.
   Also closes the shared lease when unclaimed or still matching this arbiter's
   writer, epoch and fence."
  [arbiter]
  (let [[_ next] (swap-vals! arbiter assoc :closed? true :frozen? true :freeze-reason :closed)
        desired (lease-desired next)]
    (when-let [lease (:lease next)]
      (swap! lease
             (fn [current]
               (cond
                 (nil? current)
                 (assoc desired :in-flight nil :fence nil :closed? true
                        :frozen? true :freeze-reason :closed)

                 (and (nil? (:in-flight current))
                      (not (:closed? current))
                      (= (:writer-id desired) (:writer-id current))
                      (= (:stream-identity desired) (:stream-identity current))
                      (= (:device-id desired) (:device-id current))
                      (= (:epoch desired) (:epoch current))
                      (= (:fence desired) (:fence current)))
                 (assoc current :in-flight nil :fence nil :closed? true
                        :frozen? true :freeze-reason :closed)

                 :else current))))
    {:status :closed}))


(def ^:private teardown-steps 64)


(defn- drive-teardown
  "Deliver :dao.nao.wgpu/closed and perform each :teardown effect the boundary
   issues, in order, returning every result as evidence through the :event
   seam; the boundary answers with the next scope. :halt is nil once it has no
   scope left, :no-host without a seam to perform one, :steps when the bound
   ran out."
  [{:keys [host]} device]
  (let [[device opening]
        (if (= :closed (:status device))
          [device {:facts [] :effects []}]
          ((:event host) device
                         {:dao.nao.wgpu/device (:device device)
                          :dao.nao.wgpu/epoch (:epoch device)
                          :dao.nao.wgpu/event :dao.nao.wgpu/closed}))
        teardowns (fn [effects] (vec (filter #(= :teardown (:effect %)) effects)))]
    (loop [device device
           todo (teardowns (:effects opening))
           facts (vec (:facts opening))
           results {}
           steps teardown-steps]
      (if-let [work (first todo)]
        (cond
          (zero? steps)
          {:device device :facts facts :results results :halt :steps}

          (nil? (:teardown host))
          {:device device :facts facts :results results :halt :no-host}

          :else
          (let [result ((:teardown host) device work)
                [device output] ((:event host) device
                                               (boundary/teardown-evidence device work result))]
            (recur device
                   (into (subvec todo 1) (teardowns (:effects output)))
                   (into facts (:facts output))
                   (assoc results (:scope work) result)
                   (dec steps))))
        {:device device :facts facts :results results :halt nil}))))


(defn teardown-device!
  "Drive the boundary's own teardown protocol before the arbiter closes.
   Submissions are fenced, :dao.nao.wgpu/closed is delivered, each :teardown
   effect is performed through the host seam and its evidence returned, and
   the arbiter ends closed. Nothing is proven on the device's behalf: the
   boundary proves teardown itself, and only once every scope answered :ok.
   If the device slot (local or shared lease) is occupied, the arbiter is
   fenced (:closing) without closing and :teardown :busy is returned so the
   caller can retry once the in-flight submission settles.

   Answers {:teardown :proven | :unproven | :no-host | :busy, :halt …,
   :status …, :torn-down? …, :results {scope outcome}, :ledger …}."
  [arbiter]
  (let [[prior reserved] (swap-vals! arbiter
                                     (fn [s]
                                       (cond
                                         (:closed? s) s
                                         (nil? (:in-flight s))
                                         (-> s
                                             (update :reservations (fnil inc 0))
                                             (assoc :in-flight {:kind :teardown
                                                                :id (inc (get s :reservations 0))}
                                                    :frozen? true :freeze-reason :closed))
                                         :else
                                         (cond-> s
                                           (not (:frozen? s))
                                           (assoc :frozen? true :freeze-reason :closing)))))]
    (cond
      (:closed? prior)
      {:teardown :refused :reason :closed :halt :closed :status (:status (:device reserved))}

      (:in-flight prior)
      {:teardown :busy :halt :busy :retry? true :status (:status (:device reserved))}

      :else
      (let [slot {:owner (:arbiter-id reserved)
                  :id (:id (:in-flight reserved))
                  :kind :teardown}
            desired (lease-desired reserved)
            acquired (reserve-teardown-lease! (:lease reserved) desired slot)]
        (if-not (:ok? acquired)
          (if (:retry? acquired)
            (do (swap! arbiter
                       (fn [s]
                         (cond-> s
                           (= (:id (:in-flight reserved)) (get-in s [:in-flight :id]))
                           (-> (dissoc :in-flight)
                               (assoc :frozen? true :freeze-reason :closing)))))
                {:teardown :busy :halt :busy :retry? true :status (:status (:device reserved))})
            (do (swap! arbiter
                       (fn [s]
                         (cond-> s
                           (= (:id (:in-flight reserved)) (get-in s [:in-flight :id]))
                           (-> (dissoc :in-flight)
                               (assoc :frozen? (boolean (:frozen? prior))
                                      :freeze-reason (:freeze-reason prior))))))
                {:teardown :refused :reason (:reason acquired) :halt (:reason acquired)
                 :status (:status (:device reserved))}))
          (try
            (let [{:keys [device halt results]} (drive-teardown reserved (:device reserved))
                  torn-down? (true? (:torn-down? device))]
              (swap! arbiter assoc :device device)
              {:teardown (cond torn-down? :proven (= :no-host halt) :no-host :else :unproven)
               :halt halt
               :status (:status device)
               :torn-down? torn-down?
               :results results
               :ledger (ledger/summary (:ledger device))})
            (finally
              (close-lease! (:lease reserved) desired slot)
              (swap! arbiter
                     (fn [s]
                       (-> s
                           (dissoc :in-flight)
                           (assoc :closed? true :frozen? true :freeze-reason :closed)))))))))))


;; ---------------------------------------------------------------------------
;; Live Flow reducer + explicit gap-handling bridge
;; ---------------------------------------------------------------------------

(defn- tagged
  [v]
  (literal/stream-literal v))


(defn- normalize-event
  "Decode an ingress event for the composer stage. Returns
   {:port p :pos pos :seq seq-num :value val :snapshot? bool :device-fact? bool}."
  [{:keys [port stream value]}]
  (cond
    (= port :lifecycle)
    (let [[sub-port pos payload] value]
      {:port sub-port :pos pos :seq nil :value payload
       :snapshot? false :device-fact? false :stream stream})

    (and (map? value) (contains? value :pos) (contains? value :value))
    {:port port :pos (:pos value) :seq (:seq value) :value (:value value)
     :snapshot? (contains? snapshot-stream-set stream)
     :device-fact? (= stream device-fact-channel)
     :stream stream}

    :else
    {:port port :pos (first value) :seq nil :value (second value)
     :snapshot? (contains? snapshot-stream-set stream)
     :device-fact? (= stream device-fact-channel)
     :stream stream}))


(def ^:private control-ingress-ports
  "Control and lifecycle ingress ports that must always be able to close an
   open frame, settle/cancel pending work, adopt epoch loss or recover even
   when data-plane generation capacity is exhausted."
  #{:loss :recover :latch :release :outcome :dispatched :admit})


(def ^:private control-output-tags
  "Control and lifecycle output tags carrying gap, fault, freeze, recovery,
   cancellation, settlement, skip, or frame-admission evidence that must never
   be silently discarded by data-plane egress budgets."
  #{:gap :fault :cancel :recovered :skipped :bound :settled
    :selection :authored-plan :closed-plan})


(def ^:private mandatory-handoff-output-tags
  "Single-attempt handoff outputs (O(1) per admitted attempt) that must never
   be silently dropped once the composer commits admission or settlement."
  #{:authored-plan :closed-plan :bound :settled})


(def ^:private min-control-events 8)
(def ^:private min-control-bytes 512)
(def ^:private control-transition-reserve-events 6)
(def ^:private control-transition-reserve-bytes 384)
(def ^:private recovery-reserve-events 4)
(def ^:private recovery-reserve-bytes 256)


(defn- device-gap-fact?
  "Whether `[port value]` is an explicit device gap fact."
  [port value]
  (and (= port :facts)
       (map? value)
       (or (= :gap (:kind value))
           (true? (:gap? value)))))


(defn- reserved-settlement-bytes
  [b]
  (reduce-kv (fn [acc _ {:keys [bytes]}] (+ acc bytes)) 0 (:settlement-reserves b)))


(defn- reserved-settlement-events
  [b]
  (reduce-kv (fn [acc _ {:keys [events]}] (+ acc events)) 0 (:settlement-reserves b)))


(defn- new-generation-budget
  "Create a per-generation occupancy budget shared between finite ingress
   admission and pre-append egress admission on :cadence/outputs. Both
   data-plane and control-plane retention are explicitly bounded."
  [{:keys [generation-events generation-bytes]}]
  (let [max-control-events (max min-control-events generation-events)
        max-control-bytes (max min-control-bytes generation-bytes)
        general-events (max 1 (- max-control-events control-transition-reserve-events))
        general-bytes (max 128 (- max-control-bytes control-transition-reserve-bytes))
        critical-events (max general-events (- max-control-events recovery-reserve-events))
        critical-bytes (max general-bytes (- max-control-bytes recovery-reserve-bytes))]
    (atom {:events 0
           :bytes 0
           :control-events 0
           :control-bytes 0
           :max-control-events max-control-events
           :max-control-bytes max-control-bytes
           :critical-control-events critical-events
           :critical-control-bytes critical-bytes
           :general-control-events general-events
           :general-control-bytes general-bytes
           :egress-events 0
           :egress-bytes 0
           :soft-events generation-events
           :soft-bytes generation-bytes
           :hard-events (* 2 generation-events)
           :hard-bytes (* 2 generation-bytes)
           :settlement-reserves {}
           :dropped-control-ingress 0
           :dropped-outputs 0})))


(def ^:private settlement-essential-keys
  "Essential structural keys preserved when compacting an oversized
   :dispatched / :outcome settlement payload under tight byte limits."
  [:attempt-id :correlation :address :result :epoch :request])


(defn- compact-settlement-value
  "Compact an oversized :dispatched / :outcome settlement payload so its
   ingress + egress retention fits within the bounded generation allowance."
  ([value]
   (compact-settlement-value value false))
  ([value force-truncated-reason?]
   (let [base (select-keys value settlement-essential-keys)]
     (if (contains? value :reason)
       (let [r (:reason value)
             compact-r (if (and (not force-truncated-reason?)
                                (or (keyword? r)
                                    (and (string? r) (<= (count r) 48))))
                         r
                         :truncated-reason)]
         (assoc base :reason compact-r))
       base))))


(def ^:private max-u32 4294967295)
(def ^:private max-word-pair [max-u32 max-u32])
(def ^:private max-cbor-int 9007199254740991)


(defn- barrier-close-cost
  "Minimum event and byte headroom needed to close an open :barrier via
   :admit ingress + [:skipped :admission] egress."
  [budget]
  (if (nil? budget)
    {:events 0 :bytes 0}
    (let [{:keys [hard-bytes max-control-bytes]} @budget
          byte-cap (inc (max hard-bytes max-control-bytes))
          in-bytes (charge [:admit max-cbor-int {:now-us max-word-pair
                                                 :defer-link? true}]
                           byte-cap)
          out-bytes (charge [:skipped :admission] byte-cap)]
      {:events 2
       :bytes (+ in-bytes out-bytes)})))


(defn- tick-close-cost
  "Minimum event and byte headroom needed to close an open :tick via
   :latch ingress + [:skipped :selection] egress."
  [budget]
  (if (nil? budget)
    {:events 0 :bytes 0}
    (let [{:keys [hard-bytes max-control-bytes]} @budget
          byte-cap (inc (max hard-bytes max-control-bytes))
          in-bytes (charge [:latch max-cbor-int {:now-us max-word-pair
                                                 :tracking-tail max-cbor-int}]
                           byte-cap)
          out-bytes (charge [:skipped :selection] byte-cap)]
      {:events 2
       :bytes (+ in-bytes out-bytes)})))


(defn- admit-egress-output!
  "Enforce generation event and byte limits BEFORE a data-plane output is
   emitted to :cadence/outputs. Returns the admitted (possibly compacted)
   output item, or nil when dropped. Mandatory single-attempt handoff outputs
   (:authored-plan, :closed-plan, :bound, :settled) are admitted once
   committed and charged to generation/control occupancy without exceeding
   combined hard + control byte limits for settlement outputs. Other control
   outputs charge normal generation occupancy while within hard limits and
   otherwise charge the explicitly bounded control reserve
   (:max-control-events / :max-control-bytes), dropping redundant overflow past
   that cap. Frame-closing skip outputs ([:skipped :selection] and
   [:skipped :admission]) may also split across remaining combined hard +
   control headroom so reserved closure outputs are never dropped. Optional
   `headroom` ({:events n :bytes m}) requires at least that much combined
   capacity to remain after admitting `item` (used by atomic :latch to ensure
   opening a :barrier always leaves enough capacity to close it). Data-plane
   passthrough/discard outputs (:facts, :discard) are capped at the soft
   generation limit (1x) and hard generation limit (2x)."
  ([budget item]
   (admit-egress-output! budget item true nil))
  ([budget item count-drop?]
   (admit-egress-output! budget item count-drop? nil))
  ([budget item count-drop? headroom]
   (if (nil? budget)
     item
     (let [tag (first item)
           mandatory? (contains? mandatory-handoff-output-tags tag)
           settlement? (contains? #{:bound :settled} tag)
           control? (contains? control-output-tags tag)
           frame-closing-skip? (and (= :skipped tag)
                                    (contains? #{:selection :admission} (second item)))
           data-passthrough? (contains? #{:facts :discard} tag)
           extra-events (or (:events headroom) 0)
           extra-bytes (or (:bytes headroom) 0)
           {:keys [hard-bytes max-control-bytes]} @budget
           byte-cap (inc (max hard-bytes max-control-bytes))
           sz (charge item byte-cap)
           attempt-id (when settlement? (get-in item [1 :attempt-id]))
           admitted-item (volatile! nil)]
       (swap! budget
              (fn [{:keys [events bytes control-events control-bytes
                           max-control-events max-control-bytes
                           egress-events egress-bytes
                           soft-events soft-bytes hard-events hard-bytes] :as b}]
                (let [res-entry (when attempt-id (get-in b [:settlement-reserves attempt-id]))
                      all-res-bytes (reserved-settlement-bytes b)
                      all-res-events (reserved-settlement-events b)
                      other-res-bytes (- all-res-bytes (or (:bytes res-entry) 0))
                      other-res-events (- all-res-events (or (:events res-entry) 0))
                      combined-byte-limit (+ hard-bytes max-control-bytes)
                      combined-event-limit (+ hard-events max-control-events)
                      [item sz]
                      (if (and settlement?
                               (> (+ bytes control-bytes other-res-bytes sz)
                                  combined-byte-limit))
                        (let [ci [tag (compact-settlement-value (second item))]
                              csz (charge ci byte-cap)]
                          (if (> (+ bytes control-bytes other-res-bytes csz)
                                 combined-byte-limit)
                            (let [ci2 [tag (compact-settlement-value (second item) true)]]
                              [ci2 (charge ci2 byte-cap)])
                            [ci csz]))
                        [item sz])
                      release-settlement
                      (fn [b']
                        (if (and settlement? attempt-id (get-in b' [:settlement-reserves attempt-id]))
                          (let [cur (get-in b' [:settlement-reserves attempt-id])
                                rem-b (max 0 (- (:bytes cur 0) sz))
                                rem-e (max 0 (dec (:events cur 0)))]
                            (if (and (zero? rem-b) (zero? rem-e) (not (:pre-reserved? cur)))
                              (update b' :settlement-reserves dissoc attempt-id)
                              (assoc-in b' [:settlement-reserves attempt-id]
                                        (assoc cur :bytes rem-b :events rem-e))))
                          b'))
                      fits-hard? (and (<= (+ events control-events all-res-events 1) hard-events)
                                      (<= (+ bytes control-bytes all-res-bytes sz) hard-bytes))
                      fits-soft? (or (not data-passthrough?)
                                     (and (<= (inc egress-events) soft-events)
                                          (<= (+ egress-bytes sz) soft-bytes)))]
                  (cond
                    mandatory?
                    (cond
                      (and settlement?
                           (> (+ bytes control-bytes other-res-bytes sz)
                              combined-byte-limit))
                      (do (vreset! admitted-item nil)
                          (if count-drop? (update b :dropped-outputs inc) b))

                      (and (not settlement?)
                           (or (> (+ bytes control-bytes all-res-bytes sz)
                                  combined-byte-limit)
                               (> (+ events control-events all-res-events 1)
                                  combined-event-limit)))
                      (do (vreset! admitted-item nil)
                          (if count-drop? (update b :dropped-outputs inc) b))

                      (and (<= (inc events) hard-events)
                           (<= (+ bytes sz) hard-bytes)
                           (<= (+ bytes control-bytes other-res-bytes sz) combined-byte-limit)
                           (or settlement?
                               (<= (+ events control-events other-res-events 1) combined-event-limit)))
                      (do (vreset! admitted-item item)
                          (-> b
                              release-settlement
                              (update :events inc)
                              (update :bytes + sz)
                              (update :egress-events inc)
                              (update :egress-bytes + sz)))

                      (and (<= (inc control-events) max-control-events)
                           (<= (+ control-bytes sz) max-control-bytes)
                           (<= (+ bytes control-bytes other-res-bytes sz) combined-byte-limit)
                           (or settlement?
                               (<= (+ events control-events other-res-events 1) combined-event-limit)))
                      (do (vreset! admitted-item item)
                          (-> b
                              release-settlement
                              (update :control-events inc)
                              (update :control-bytes + sz)))

                      (and (<= (+ bytes control-bytes other-res-bytes sz) combined-byte-limit)
                           (or settlement?
                               (<= (+ events control-events other-res-events 1) combined-event-limit)))
                      (let [room-control (max 0 (- max-control-bytes control-bytes))
                            to-control (min sz room-control)
                            to-hard (- sz to-control)
                            inc-control? (and (<= (inc control-events) max-control-events)
                                              (or (pos? to-control) (>= events hard-events)))]
                        (vreset! admitted-item item)
                        (-> b
                            release-settlement
                            (update :control-events (fn [c] (if inc-control? (inc c) c)))
                            (update :control-bytes + to-control)
                            (update :events (fn [e] (if inc-control? e (inc e))))
                            (update :bytes + to-hard)
                            (update :egress-events inc)
                            (update :egress-bytes + to-hard)))

                      :else
                      (do (vreset! admitted-item item)
                          (-> b
                              release-settlement
                              (update :events inc)
                              (update :bytes + sz)
                              (update :egress-events inc)
                              (update :egress-bytes + sz))))

                    control?
                    (cond
                      (and (<= (inc events) hard-events)
                           (<= (+ bytes sz) hard-bytes)
                           (<= (+ bytes control-bytes all-res-bytes sz extra-bytes) combined-byte-limit)
                           (<= (+ events control-events all-res-events 1 extra-events) combined-event-limit))
                      (do (vreset! admitted-item item)
                          (-> b
                              (update :events inc)
                              (update :bytes + sz)
                              (update :egress-events inc)
                              (update :egress-bytes + sz)))

                      (and (<= (inc control-events) max-control-events)
                           (<= (+ control-bytes sz) max-control-bytes)
                           (<= (+ bytes control-bytes all-res-bytes sz extra-bytes) combined-byte-limit)
                           (<= (+ events control-events all-res-events 1 extra-events) combined-event-limit))
                      (do (vreset! admitted-item item)
                          (-> b
                              (update :control-events inc)
                              (update :control-bytes + sz)))

                      (and frame-closing-skip?
                           (<= (+ bytes control-bytes all-res-bytes sz extra-bytes) combined-byte-limit)
                           (<= (+ events control-events all-res-events 1 extra-events) combined-event-limit))
                      (let [room-control (max 0 (- max-control-bytes control-bytes))
                            to-control (min sz room-control)
                            to-hard (- sz to-control)
                            inc-control? (and (<= (inc control-events) max-control-events)
                                              (or (pos? to-control) (>= events hard-events)))]
                        (vreset! admitted-item item)
                        (-> b
                            (update :control-events (fn [c] (if inc-control? (inc c) c)))
                            (update :control-bytes + to-control)
                            (update :events (fn [e] (if inc-control? e (inc e))))
                            (update :bytes + to-hard)
                            (update :egress-events inc)
                            (update :egress-bytes + to-hard)))

                      :else
                      (do (vreset! admitted-item nil)
                          (if count-drop? (update b :dropped-outputs inc) b)))

                    (and fits-hard? fits-soft?)
                    (do (vreset! admitted-item item)
                        (-> b
                            (update :events inc)
                            (update :bytes + sz)
                            (update :egress-events inc)
                            (update :egress-bytes + sz)))

                    :else
                    (do (vreset! admitted-item nil)
                        (update b :dropped-outputs inc))))))
       @admitted-item))))


(defn- emit
  "One reducer answer: the next stage state and the outputs admitted to
   :cadence/outputs under the generation's pre-append egress budget."
  [budget state outputs]
  (let [admitted (into [] (keep #(admit-egress-output! budget %)) outputs)]
    {::flow/state state
     ::flow/emit {:outputs admitted}}))


(defn- fence
  "Fence the stage unless an earlier fence already holds: an epoch loss never
   replaces the reason a gap set, and never lifts a freeze."
  [state reason]
  (cond-> state
    (not (:frozen? state))
    (assoc :frozen? true
           :freeze-reason reason
           :fenced-epoch (get-in state [:composer :epoch]))))


(defn- note-gap
  "Count a gap and retain it in the bounded gap history."
  [state gap]
  (-> state
      (update-in [:gap-counts (:kind gap)] (fnil inc 0))
      (update :gap-events retained [gap] default-window-events default-window-bytes)))


(defn- composer-stage-step
  "Pure reducer invoked by dao.stream.flow on every tagged ingress event.
   Bridges evicted-cursor sequence gaps and recovery into composer/transition:
     - Snapshot gap (:adopt): wraps the next sample as {:kind :gap :replacement v}
       so composer clears stale ring history and adopts the complete replacement.
     - Device fact gap (:reconcile / :halt): faults with [:fault :gap] and
       fences the stage before any further admission.
     - Epoch loss: composer reopens on the device epoch (or faults when the
       epoch did not advance) and the stage is fenced; a loss alone never
       lifts a fence.
   Only an explicit :recover event unfreezes the stage, and only on the
   strictly newer epoch the composer has already adopted."
  [budget {:keys [composer seen-seq frozen? fenced-epoch] :as state} event]
  (let [{:keys [port pos seq value snapshot? device-fact? stream]} (normalize-event event)
        prev-seq (get seen-seq stream 0)
        seq-gap? (and (integer? seq) (> seq (inc prev-seq)))
        seen (if (integer? seq) (assoc seen-seq stream seq) seen-seq)
        epoch (:epoch composer)]
    (cond
      (and device-fact? (or seq-gap? (device-gap-fact? port value)))
      (if (and frozen? (= :device-gap (:freeze-reason state)))
        (emit budget (assoc state :seen-seq seen) [])
        (let [gap-pos (max pos (inc (get-in composer [:positions :facts] -1)))
              [composer out] (composer/transition composer [:facts gap-pos {:kind :gap}])
              gap {:kind :device-gap :stream stream :epoch epoch
                   :from (inc prev-seq) :to seq :reason (:reason value)}]
          (emit budget
                (-> state
                    (assoc :composer composer :seen-seq seen)
                    (fence :device-gap)
                    (note-gap gap))
                (cond-> [[:gap gap]] out (conj out)))))

      (= port :loss)
      (let [[composer out] (composer/transition composer [:loss pos value])]
        (emit budget (assoc (fence state :recovery) :composer composer) (when out [out])))

      (= port :recover)
      (if (and frozen? (= (:epoch value) epoch) (word/u32? epoch)
               (or (nil? fenced-epoch) (> epoch fenced-epoch)))
        (emit budget
              (-> state
                  (assoc :frozen? false)
                  (dissoc :freeze-reason :fenced-epoch))
              [[:recovered epoch]])
        (emit budget state [[:skipped :recovery-unconfirmed]]))

      (and frozen? (= port :admit))
      (emit budget (assoc state :seen-seq seen) [[:skipped :frozen-reconcile-required]])

      (and snapshot? seq-gap?)
      (let [wrapped (if (= :gap (:kind value)) value {:kind :gap :replacement value})
            [composer out] (composer/transition composer [port pos wrapped])
            gap {:kind :snapshot-gap :port port :stream stream :epoch epoch
                 :from (inc prev-seq) :to seq}]
        (emit budget
              (-> state
                  (assoc :composer composer :seen-seq seen)
                  (note-gap gap))
              (if out [out] [])))

      :else
      (let [[next-composer out] (composer/transition composer [port pos value])]
        (cond
          (and (= port :admit)
               out
               (contains? #{:authored-plan :closed-plan} (first out)))
          (if-let [admitted-plan (admit-egress-output! budget out false)]
            {::flow/state (assoc state :composer next-composer :seen-seq seen)
             ::flow/emit {:outputs [admitted-plan]}}
            (emit budget
                  (assoc state
                         :composer (-> composer
                                       (assoc-in [:positions :admit] pos)
                                       (dissoc :barrier))
                         :seen-seq seen)
                  [[:skipped :admission]]))

          (and (= port :latch)
               out
               (= :selection (first out)))
          (if-let [admitted-selection (admit-egress-output! budget out false (barrier-close-cost budget))]
            {::flow/state (assoc state :composer next-composer :seen-seq seen)
             ::flow/emit {:outputs [admitted-selection]}}
            (emit budget
                  (assoc state
                         :composer (-> composer
                                       (assoc-in [:positions :latch] pos)
                                       (dissoc :tick))
                         :seen-seq seen)
                  [[:skipped :selection]]))

          :else
          (emit budget (assoc state :composer next-composer :seen-seq seen) (if out [out] [])))))))


(defn- stream-spec
  [retention capacity boundary]
  (tagged
    (cond-> (if (= retention :complete)
              {:dao.stream/type :dao.stream/memory-log
               ::flow/retention :complete}
              {:dao.stream/type :dao.stream/ringbuffer
               :dao.stream.ringbuffer/capacity capacity
               ::flow/retention retention})
      boundary (assoc ::flow/boundary boundary))))


(defn- build-surface
  "Construct the live Flow surface document wiring the three §4.2 channel
   classes separately. `checkpoint` is the stage state of the generation this
   one replaces; a session's first generation starts from an empty composer."
  [{:keys [epoch snapshot-capacity device-capacity device-retention snapshot-byte-cap fragment-byte-cap]
    :or {epoch 1
         snapshot-capacity default-snapshot-capacity
         device-capacity default-device-capacity
         device-retention :evicting-command-with-reconcile}}
   checkpoint budget]
  (let [init-state (or checkpoint
                       {:composer (composer/open epoch
                                                 (cond-> {}
                                                   snapshot-byte-cap (assoc :snapshot-byte-cap snapshot-byte-cap)
                                                   fragment-byte-cap (assoc :fragment-byte-cap fragment-byte-cap)))
                        :seen-seq {}
                        :frozen? false
                        :gap-events {:items [] :bytes 0}
                        :gap-counts {}})
        streams (merge
                  ;; Class 1: Snapshot channels (:evicting-snapshot / :adopt)
                  (into {} (for [sid (vals snapshot-channels)]
                             [sid (stream-spec :evicting-snapshot snapshot-capacity :ingress)]))
                  ;; Class 2: Static / finite channels (:complete / :halt)
                  (into {} (for [sid (vals static-channels)]
                             [sid (stream-spec :complete nil :ingress)]))
                  {output-channel (stream-spec :complete nil :egress)}
                  ;; Class 3: Device channels (:complete/:halt or :evicting-command-with-reconcile/:reconcile)
                  {device-fact-channel (stream-spec device-retention device-capacity :ingress)})
        in-ports (mapv (fn [sid]
                         (tagged {::flow/ref sid ::flow/port (get stream->port sid)}))
                       all-ingress-streams)]
    {::flow/version 1
     :streams streams
     :interpreters
     [(apply list '->
             in-ports
             {:id :cadence/composer
              :fn (fn [state event] (composer-stage-step budget state event))
              :reducer true
              :input :event
              :result :control
              :fan-in-order :round-robin
              :max-events-per-tick 64
              :max-appends-per-tick 16
              :init init-state}
             [(tagged {::flow/ref output-channel ::flow/port :outputs})])]}))


(defn- memory-handle
  []
  (:dao.stream/handle (log/create! {:dao.stream/type :dao.stream/memory-log})))


(defn- measure-ring-item
  "Byte size a Flow ring charges one item, by the composer's own rule: the
   canonical CBOR size is the minimum charge, so an oversized payload cannot
   slip through by declaring :bytes 1. nil makes the transport refuse an item
   that has no chargeable form."
  [item]
  (let [payload (if (and (map? item) (contains? item :value)) (:value item) item)]
    (try (composer/charged-bytes payload :snapshot)
         (catch #?(:cljd Object :cljs :default :default Exception) _ nil))))


(defn- build-transports
  [snapshot-byte-cap]
  {:dao.stream/memory-log
   {:retention-classes #{:complete}
    :clean-failure? true
    :durable-identity? false
    :immediately-readable? true
    :requires-remote-evidence? false
    :dao.stream/create log/create!}
   :dao.stream/ringbuffer
   {:retention-classes #{:evicting-snapshot :evicting-command-with-reconcile}
    :clean-failure? true
    :durable-identity? false
    :immediately-readable? true
    :requires-remote-evidence? false
    :dao.stream/create (fn [spec]
                         (ring/create! spec
                                       {:max-retained-bytes snapshot-byte-cap
                                        :measure measure-ring-item}))}})


(def ^:private session-limits
  "Session options that bound residency, each with its default."
  [[:generation-events default-generation-events]
   [:generation-bytes default-generation-bytes]
   [:window-events default-window-events]
   [:window-bytes default-window-bytes]
   [:snapshot-capacity default-snapshot-capacity]
   [:device-capacity default-device-capacity]
   [:snapshot-byte-cap composer/default-snapshot-byte-cap]
   [:fragment-byte-cap composer/default-fragment-byte-cap]])


(defn- options
  "Fill the residency defaults and reject a limit that is not a positive
   integer."
  [opts]
  (let [options (reduce (fn [o [k default]] (update o k #(or % default))) opts session-limits)]
    (doseq [[k _] session-limits]
      (word/check! (and (integer? (k options)) (pos? (k options)))
                   :invalid-limit (str "Expected a positive integer for " k)))
    options))


(defn- boot-generation
  "Boot one live Flow generation. `checkpoint` is the reducer state carried
   over from the generation this one replaces. Publication sequence numbers
   start over with its streams, exactly like the stage's :seen-seq, so a new
   generation can never look like a gap."
  [{:keys [snapshot-byte-cap]
    :or {snapshot-byte-cap composer/default-snapshot-byte-cap}
    :as options}
   checkpoint index arbiter]
  (let [budget (new-generation-budget options)
        surface (build-surface options checkpoint budget)
        normalized (flow/normalize-live surface)]
    (when-not (= ::flow/ok (::flow/outcome normalized))
      (throw (ex-info "Failed to normalize live cadence flow" normalized)))
    (let [settlements (into {} (for [sid all-ingress-streams] [sid (memory-handle)]))
          booted (flow/boot! (:ir normalized)
                             {:fns (:fns normalized)
                              :lifecycle (memory-handle)
                              :transports (build-transports snapshot-byte-cap)
                              :boundary-writers (into {} (for [[sid s] settlements]
                                                           [sid {:settlement-stream s}]))
                              :max-events-per-tick 64
                              :max-appends-per-tick 64
                              :max-control-events-per-tick 16})]
      (when-not (= ::flow/ok (::flow/outcome booted))
        (throw (ex-info "Failed to boot live cadence flow" booted)))
      {:options options
       :generation {:index index :events 0 :bytes 0}
       :generation-budget budget
       :ir (:ir normalized)
       :runtime (:runtime booted)
       :boundary (:boundary booted)
       :settlements settlements
       :arbiter arbiter
       :seq-counters {}
       :next-pos {}
       :release-high-water-pos (max (get checkpoint :release-high-water-pos -1)
                                    (get-in checkpoint [:composer :positions :release] -1))
       :output-cursor (get-in booted [:boundary output-channel :cursor])
       :outputs {:items [] :bytes 0}
       :diagnostics {:items [] :bytes 0}
       :closed? false})))


(defn open
  "Boot a live cadence Flow session using flow/normalize-live -> flow/boot!.
   Options:
     :epoch              initial device epoch (default 1)
     :snapshot-capacity  ringbuffer slot cap for snapshot channels (default 4)
     :device-capacity    ringbuffer slot cap for device channels (default 64)
     :device-retention   :evicting-command-with-reconcile (default) or :complete
     :snapshot-byte-cap  per-ring byte cap (default 64 MiB)
     :fragment-byte-cap  per-barrier fragment byte cap (default 16 MiB)
     :generation-events  items a finite :complete generation holds before it
                         is rotated at the next complete frame boundary
                         (default 4096); it never holds more than twice that
     :generation-bytes   canonical bytes held the same way (default 64 MiB)
     :window-events      composer outputs and Flow diagnostics each retained by
                         the session (default 64)
     :window-bytes       canonical bytes retained the same way (default 4 MiB)
     :arbiter            optional single-writer device arbiter (open-arbiter).
                         With one attached an admission hands its plan over
                         unnumbered, and dispatch! submits it
   A session is a linear value over stateful transports: keep pumping one
   lineage. Pumping two branches of the same session value replays what the
   other branch already appended."
  ([] (open {}))
  ([opts]
   (boot-generation (options (dissoc opts :arbiter)) nil 0 (:arbiter opts))))


(defn composer-state
  "Return the current pure composer reducer state from the live Flow runtime."
  [session]
  (get-in session [:runtime :interpreters :cadence/composer :state :composer]))


(defn stage-state
  "Return the full stage state (composer + gap tracking + fence)."
  [session]
  (get-in session [:runtime :interpreters :cadence/composer :state]))


(defn- next-position
  "Position of a driver event: the one supplied, else the first position after
   everything already published or processed on that port."
  [session port pos]
  (or pos
      (inc (max (get-in (composer-state session) [:positions port] -1)
                (get-in session [:next-pos port] -1)))))


(defn- generation-would-exceed?
  "Whether admitting one item of `incoming-bytes` into the finite generation
   would exceed twice its declared event or byte limit. A frame that crosses
   the limit finishes and the next complete boundary rotates; past twice the
   limit data-plane appends stop BEFORE admitting the payload, so residency is
   hard-bounded while control/lifecycle ports remain unblocked."
  [session incoming-bytes]
  (let [{:keys [events bytes control-events control-bytes] :as b}
        (or (some-> (:generation-budget session) deref)
            (:generation session))
        res-events (if (map? (:settlement-reserves b)) (reserved-settlement-events b) 0)
        res-bytes (if (map? (:settlement-reserves b)) (reserved-settlement-bytes b) 0)
        {:keys [generation-events generation-bytes]} (:options session)
        total-events (+ events (or control-events 0) res-events)
        total-bytes (+ bytes (or control-bytes 0) res-bytes)]
    (or (> (inc total-events) (* 2 generation-events))
        (> (+ total-bytes incoming-bytes) (* 2 generation-bytes)))))


(defn- sync-generation
  "Synchronize the session's :generation occupancy snapshot from its live
   generation budget, including both data-plane and control residency."
  [session]
  (if-let [budget (:generation-budget session)]
    (let [{:keys [events bytes control-events control-bytes]} @budget]
      (update session :generation assoc
              :events (+ events control-events)
              :bytes (+ bytes control-bytes)))
    session))


(defn- account-ingress!
  "Charge one accepted finite data-plane ingress item of `incoming-bytes` to
   the live generation budget and synchronize the session snapshot."
  [session incoming-bytes]
  (when-let [budget (:generation-budget session)]
    (swap! budget
           (fn [b]
             (-> b
                 (update :events inc)
                 (update :bytes + incoming-bytes)))))
  (sync-generation session))


(defn- try-account-control-ingress!
  "Attempt to charge one finite control ingress item of `incoming-bytes` to
   `budget` at `tier` (:settlement, :recovery, :critical, or :general).
   Admits into normal slots while below hard limits, or into the bounded
   control reserve up to the tier's cap. Settlement ingress also reserves
   its paired egress allowance and may split across remaining hard + control
   byte capacity, but NEVER exceeds the combined hard + control byte/event limit."
  ([budget incoming-bytes tier]
   (try-account-control-ingress! budget incoming-bytes tier 0 nil))
  ([budget incoming-bytes tier reserved-egress-bytes attempt-id]
   (if (nil? budget)
     true
     (let [admitted? (volatile! false)]
       (swap! budget
              (fn [{:keys [events bytes control-events control-bytes
                           hard-events hard-bytes
                           max-control-events max-control-bytes
                           critical-control-events critical-control-bytes
                           general-control-events general-control-bytes] :as b}]
                (let [[cap-events cap-bytes]
                      (case tier
                        :settlement [max-control-events max-control-bytes]
                        :recovery [max-control-events max-control-bytes]
                        :critical [critical-control-events critical-control-bytes]
                        [general-control-events general-control-bytes])
                      pre-reserved? (and (some? attempt-id)
                                         (true? (get-in b [:settlement-reserves attempt-id :pre-reserved?])))
                      all-res-bytes (reserved-settlement-bytes b)
                      all-res-events (reserved-settlement-events b)
                      other-res-bytes (if pre-reserved?
                                        (- all-res-bytes (get-in b [:settlement-reserves attempt-id :bytes] 0))
                                        all-res-bytes)
                      other-res-events (if pre-reserved?
                                         (- all-res-events (get-in b [:settlement-reserves attempt-id :events] 0))
                                         all-res-events)
                      settlement-egress? (and (= :settlement tier) (some? attempt-id) (not pre-reserved?))
                      extra-egress-bytes (if settlement-egress? reserved-egress-bytes 0)
                      extra-egress-events (if settlement-egress? 1 0)
                      combined-cap (+ hard-bytes max-control-bytes)
                      combined-event-cap (+ hard-events max-control-events)
                      fits-combined? (and (<= (+ bytes control-bytes other-res-bytes incoming-bytes extra-egress-bytes)
                                              combined-cap)
                                          (<= (+ events control-events other-res-events 1 extra-egress-events)
                                              combined-event-cap))
                      apply-reserve
                      (fn [b']
                        (if-not (and (some? attempt-id) (or (= :settlement tier) pre-reserved?))
                          b'
                          (if pre-reserved?
                            (let [cur (get-in b' [:settlement-reserves attempt-id])
                                  rem-b (max 0 (- (:bytes cur 0) incoming-bytes))
                                  rem-e (max 0 (dec (:events cur 0)))]
                              (assoc-in b' [:settlement-reserves attempt-id]
                                        (assoc cur :bytes rem-b :events rem-e)))
                            (-> b'
                                (update-in [:settlement-reserves attempt-id :bytes] (fnil + 0) reserved-egress-bytes)
                                (update-in [:settlement-reserves attempt-id :events] (fnil + 0) 1)))))]
                  (cond
                    (not fits-combined?)
                    (do (vreset! admitted? false)
                        b)

                    (and (<= (inc events) hard-events)
                         (<= (+ bytes incoming-bytes) hard-bytes))
                    (do (vreset! admitted? true)
                        (-> b
                            apply-reserve
                            (update :events inc)
                            (update :bytes + incoming-bytes)))

                    (and (<= (inc control-events) cap-events)
                         (<= (+ control-bytes incoming-bytes) cap-bytes))
                    (do (vreset! admitted? true)
                        (-> b
                            apply-reserve
                            (update :control-events inc)
                            (update :control-bytes + incoming-bytes)))

                    (contains? #{:settlement :recovery} tier)
                    (let [room-control (max 0 (- max-control-bytes control-bytes))
                          to-control (min incoming-bytes room-control)
                          to-hard (- incoming-bytes to-control)
                          inc-control? (and (<= (inc control-events) max-control-events)
                                            (or (pos? to-control) (>= events hard-events)))]
                      (vreset! admitted? true)
                      (-> b
                          apply-reserve
                          (update :control-events (fn [c] (if inc-control? (inc c) c)))
                          (update :control-bytes + to-control)
                          (update :events (fn [e] (if inc-control? e (inc e))))
                          (update :bytes + to-hard)))

                    :else
                    (do (vreset! admitted? false)
                        b)))))
       @admitted?))))


(defn- already-gap-fenced?
  "Whether the session or stage is already fenced on a device gap."
  [session]
  (or (:gap-fenced? session)
      (let [stage (stage-state session)]
        (and (:frozen? stage)
             (= :device-gap (:freeze-reason stage))))))


(defn- max-release-pos
  "Highest :release position already applied by the composer, coalesced on the
   session, or queued unpumped in the current lifecycle stream."
  [session]
  (max (get-in (composer-state session) [:positions :release] -1)
       (get session :release-high-water-pos -1)
       (get session :max-pending-release-pos -1)))


(defn- stale-release-pos?
  "Whether a :release event at `pos` is stale relative to the composer's
   applied :release cursor, the session's :release-high-water-pos, or an
   already-queued :release in the batch."
  [session pos]
  (and (integer? pos)
       (<= pos (max-release-pos session))))


(defn- active-or-pending-grant?
  "Whether `token` is currently active in the composer's :grants map or has an
   unpumped :grant pending in the lifecycle stream (and not already queued for
   release). When `pos` is provided, a stale :release position (<= applied or
   pending :release cursor) is a no-op and returns false."
  ([session token]
   (active-or-pending-grant? session token nil))
  ([session token pos]
   (let [composer (composer-state session)
         granted? (contains? (:grants composer) token)
         pending-grant? (contains? (:pending-grants session) token)
         pending-release? (contains? (:pending-releases session) token)]
     (and (some? token)
          (not (stale-release-pos? session pos))
          (or pending-grant?
              (and granted? (not pending-release?)))))))


(defn- active-settlement-event?
  "Whether `[port pos value]` is a valid :dispatched or :outcome settlement
   event for an attempt currently pending in the composer."
  [session port pos value]
  (let [composer (composer-state session)
        id (:attempt-id value)
        entry (get-in composer [:pending id])
        fresh-pos? (or (nil? pos) (> pos (get-in composer [:positions port] -1)))]
    (when (and (some? entry) fresh-pos?)
      (case port
        :dispatched
        (and (not (:dispatched? entry))
             (some? (:correlation value))
             (not (contains? (:pending-dispatched session) id)))

        :outcome
        (and (not (contains? (:pending-settled session) id))
             (let [expected-corr (if (contains? (:pending-dispatched session) id)
                                   (get-in session [:pending-dispatched id])
                                   (:correlation entry))
                   actual-corr (:correlation value)]
               (if (some? expected-corr)
                 (= actual-corr expected-corr)
                 (and (nil? actual-corr)
                      (contains? #{:drop :dropped} (:result value))))))

        false))))


(defn- control-tier
  "Classify a control ingress event into its bounded admission tier:
     - :settlement :dispatched or :outcome settling an active pending attempt
     - :recovery   epoch-advancing :loss, freeze-lifting :recover, :latch
                   closing an open tick, or :admit closing an open barrier
     - :critical   first explicit device gap, active-grant :release, or
                   non-advancing :loss
     - :general    all other control ingress events."
  [session port pos value]
  (let [composer (composer-state session)
        stage (stage-state session)]
    (cond
      (active-settlement-event? session port pos value)
      :settlement

      (or (and (= port :loss)
               (word/u32? (:epoch value))
               (> (:epoch value) (:epoch composer)))
          (and (= port :recover)
               (or (:frozen? stage) (:gap-fenced? session)
                   (some? (:pending-recovery-epoch session)))
               (or (= (:epoch value) (:epoch composer))
                   (= (:epoch value) (:pending-recovery-epoch session)))
               (let [fenced (:fenced-epoch stage)]
                 (or (nil? fenced) (> (:epoch value) fenced))))
          (and (= port :latch)
               (or (some? (:tick composer))
                   (true? (:pending-tick? session))))
          (and (= port :admit)
               (some? (:barrier composer))))
      :recovery

      (or (and (device-gap-fact? port value)
               (not (already-gap-fenced? session)))
          (and (= port :release)
               (active-or-pending-grant? session (:token value) pos))
          (= port :loss))
      :critical

      :else :general)))


(defn- note-pending-lifecycle
  "Track unpumped tick/recovery/gap/grant/release/settlement hints on the
   session so critical transitions within a single publish-all! batch are
   never misclassified as redundant."
  [session port pos value]
  (cond
    (= port :cadence) (assoc session :pending-tick? true)
    (= port :latch) (dissoc session :pending-tick?)
    (= port :grant) (if-let [token (:token value)]
                      (let [applied-grant-pos (get-in (composer-state session) [:positions :grant] -1)
                            max-grant-pos (max applied-grant-pos (get session :max-pending-grant-pos -1))]
                        (if (and (integer? pos) (<= pos max-grant-pos))
                          session
                          (-> session
                              (update :pending-grants (fnil conj #{}) token)
                              (update :pending-releases (fnil disj #{}) token)
                              (cond-> (integer? pos) (assoc :max-pending-grant-pos pos)))))
                      session)
    (= port :release) (let [stale? (stale-release-pos? session pos)
                            session (cond-> session
                                      (integer? pos)
                                      (update :release-high-water-pos (fnil max -1) pos))]
                        (if (and (some? (:token value)) (not stale?))
                          (-> session
                              (update :pending-releases (fnil conj #{}) (:token value))
                              (update :pending-grants (fnil disj #{}) (:token value))
                              (cond-> (integer? pos) (assoc :max-pending-release-pos pos)))
                          session))
    (= port :dispatched) (if-let [id (:attempt-id value)]
                           (if (active-settlement-event? session port pos value)
                             (assoc-in session [:pending-dispatched id] (:correlation value))
                             session)
                           session)
    (= port :outcome) (if-let [id (:attempt-id value)]
                        (if (active-settlement-event? session port pos value)
                          (update session :pending-settled (fnil conj #{}) id)
                          session)
                        session)
    (= port :loss) (if (and (word/u32? (:epoch value))
                            (> (:epoch value) (:epoch (composer-state session))))
                     (-> session
                         (dissoc :pending-tick? :pending-grants :pending-releases
                                 :max-pending-grant-pos :max-pending-release-pos
                                 :pending-dispatched :pending-settled)
                         (assoc :pending-recovery-epoch (:epoch value)))
                     (dissoc session :pending-tick?))
    (device-gap-fact? port value) (assoc session :gap-fenced? true)
    :else session))


(defn- target-stream
  [port]
  (cond
    (contains? snapshot-channels port) (get snapshot-channels port)
    (contains? static-channels port) (get static-channels port)
    (= port :facts) device-fact-channel
    (contains? lifecycle-ports port) (:lifecycle static-channels)
    :else (throw (ex-info (str "Unknown cadence port: " port)
                          {:reason :unknown-port :port port}))))


(declare seal-generation! boot-generation window)


(defn- abort-and-rotate-for-loss!
  "Cleanly seal an exhausted or frozen generation, apply an epoch-advancing
   :loss transition directly to its drained checkpoint, and boot a fresh
   generation initialized on the new epoch."
  [session pos value]
  (let [{:keys [session checkpoint outcome]} (seal-generation! session)]
    (when-not (= ::flow/ok outcome)
      (throw (ex-info "Failed to seal cadence generation for recovery rotation"
                      {:reason :recovery-unconfirmed
                       :outcome outcome
                       :epoch (:epoch value)})))
    (let [composer (:composer checkpoint)
          target (:epoch value)
          [next-composer out] (if (< (:epoch composer) target)
                                (composer/transition composer [:loss pos value])
                                [composer nil])
          next-checkpoint (-> (fence checkpoint :recovery)
                              (assoc :composer next-composer :seen-seq {}))
          out-vec (if out [out] [])
          session (-> session
                      (cond-> (seq out-vec) (window :outputs out-vec))
                      (update-in [:next-pos :loss] (fnil max 0) (inc pos)))
          index (inc (:index (:generation session)))
          next (boot-generation (:options session)
                                next-checkpoint
                                index
                                (:arbiter session))]
      {:session (-> (merge next (select-keys session [:outputs :diagnostics :next-pos :release-high-water-pos]))
                    (assoc :pending-recovery-epoch target))
       :outputs out-vec
       :rotated? true})))


(defn- abort-and-rotate-for-recover!
  "Cleanly seal an exhausted frozen generation already on `epoch`, lift its
   freeze when `epoch` is valid for recovery, and boot a fresh generation."
  [session pos value]
  (let [{:keys [session checkpoint outcome]} (seal-generation! session)]
    (when-not (= ::flow/ok outcome)
      (throw (ex-info "Failed to seal cadence generation for recovery confirmation"
                      {:reason :recovery-unconfirmed
                       :outcome outcome
                       :epoch (:epoch value)})))
    (let [composer (:composer checkpoint)
          epoch (:epoch composer)
          fenced-epoch (:fenced-epoch checkpoint)
          recoverable? (and (:frozen? checkpoint)
                            (= (:epoch value) epoch)
                            (word/u32? epoch)
                            (or (nil? fenced-epoch) (> epoch fenced-epoch)))]
      (if-not recoverable?
        (throw (ex-info "Cadence control budget exhausted; cannot drop recovery event"
                        {:reason :control-budget-exhausted
                         :port :recover
                         :generation (:generation session)
                         :epoch (:epoch value)}))
        (let [next-checkpoint (-> checkpoint
                                  (assoc :frozen? false :seen-seq {})
                                  (dissoc :freeze-reason :fenced-epoch))
              out-vec [[:recovered epoch]]
              session (-> session
                          (window :outputs out-vec)
                          (update-in [:next-pos :recover] (fnil max 0) (inc pos)))
              index (inc (:index (:generation session)))
              next (boot-generation (:options session)
                                    next-checkpoint
                                    index
                                    (:arbiter session))]
          {:session (merge next (select-keys session [:outputs :diagnostics :next-pos :release-high-water-pos]))
           :outputs out-vec
           :rotated? true})))))


(defn- append-session-event!
  [session port sid payload pos next-seq value]
  (let [r (stream/append! (get-in session [:boundary sid :writer]) payload)]
    (when-not (= :dao.stream/ok (:dao.stream/outcome r))
      (throw (ex-info "Failed to append cadence event"
                      {:reason :append-refused
                       :port port
                       :stream sid
                       :dao.stream/outcome (:dao.stream/outcome r)})))
    (-> session
        (assoc-in [:seq-counters sid] next-seq)
        (update-in [:next-pos port] (fnil max 0) (inc pos))
        (note-pending-lifecycle port pos value))))


(defn- publish-event!
  "Append one [port pos value] event, returning {:session … :outputs […]
   :rotated? bool}. When an epoch-advancing :loss or freeze-lifting :recover
   cannot fit in the current generation's bounded control reserve, performs a
   bounded abort-and-rotate so recovery never stalls."
  [session event]
  (word/check! (and (vector? event) (= 3 (count event)))
               :invalid-event "A cadence event is a [port position value] triple")
  (let [[port pos value] event
        sid (target-stream port)
        finite? (finite-stream? session sid)
        gap-fact? (device-gap-fact? port value)
        control-event? (or (contains? control-ingress-ports port) gap-fact?)
        value (if (and (= port :admit) (:arbiter session))
                (assoc value :defer-link? true)
                value)
        pos (next-position session port pos)
        next-seq (inc (get-in session [:seq-counters sid] 0))
        payload (if (= sid (:lifecycle static-channels))
                  [port pos value]
                  {:pos pos :seq next-seq :value value})
        byte-cap (inc (* 2 (if control-event?
                             (max min-control-bytes (get-in session [:options :generation-bytes]))
                             (get-in session [:options :generation-bytes]))))
        incoming-bytes (when finite? (charge payload byte-cap))]
    (when gap-fact?
      (when-let [arb (:arbiter session)]
        (freeze! arb :device-gap)))
    (cond
      ;; Redundant explicit device gap while already gap-fenced: coalesce cleanly
      (and gap-fact? (already-gap-fenced? session))
      (do
        (when finite?
          (when-let [budget (:generation-budget session)]
            (swap! budget update :dropped-control-ingress inc)))
        {:session (-> session
                      (update-in [:next-pos port] (fnil max 0) (inc pos))
                      sync-generation)
         :outputs []
         :rotated? false})

      ;; Provably redundant no-op :release whose token is not active/pending
      ;; or whose position is stale: coalesce cleanly
      (and (= port :release)
           (not (active-or-pending-grant? session (:token value) pos)))
      (do
        (when finite?
          (when-let [budget (:generation-budget session)]
            (swap! budget update :dropped-control-ingress inc)))
        {:session (-> session
                      (update-in [:next-pos port] (fnil max 0) (inc pos))
                      (cond-> (integer? pos)
                        (update :release-high-water-pos (fnil max -1) pos))
                      sync-generation)
         :outputs []
         :rotated? false})

      ;; Finite data-plane ingress: enforce 2x hard generation limit
      (and finite?
           (not control-event?)
           (generation-would-exceed? session incoming-bytes))
      (throw (ex-info "Cadence generation exhausted; pump to a complete boundary so it can rotate"
                      {:reason :generation-exhausted
                       :port port
                       :generation (:generation session)
                       :incoming-bytes incoming-bytes}))

      ;; Finite control ingress: enforce bounded control reserve (with compact
      ;; gap / settlement representations preserving hard + control bounds, and
      ;; bounded abort-and-rotate for :loss/:recover under saturation)
      (and finite? control-event?)
      (let [tier (control-tier session port pos value)
            budget (:generation-budget session)
            [payload value admitted?]
            (cond
              gap-fact?
              (let [max-raw-gap-bytes (max 96 (quot (:critical-control-bytes @budget) 2))
                    gap-attempt-id (let [aid (:attempt-id value)]
                                     (when (and aid
                                                (true? (get-in @budget [:settlement-reserves aid :pre-reserved?])))
                                       aid))]
                (if (and (<= incoming-bytes max-raw-gap-bytes)
                         (try-account-control-ingress! budget incoming-bytes :critical))
                  [payload value true]
                  (let [compact {:pos pos :seq next-seq :value {:kind :gap}}
                        compact-bytes (charge compact byte-cap)]
                    [compact value (or (try-account-control-ingress! budget compact-bytes :critical 0 gap-attempt-id)
                                       (try-account-control-ingress! budget compact-bytes :recovery 0 gap-attempt-id)
                                       (when (not (already-gap-fenced? session))
                                         (try-account-control-ingress! budget compact-bytes :settlement 0 gap-attempt-id)))])))

              (= :settlement tier)
              (let [out-tag (if (= port :dispatched) :bound :settled)
                    attempt-id (:attempt-id value)
                    b @budget
                    pre-reserved? (and (some? attempt-id)
                                       (true? (get-in b [:settlement-reserves attempt-id :pre-reserved?])))
                    other-res-bytes (if pre-reserved?
                                      (- (reserved-settlement-bytes b)
                                         (get-in b [:settlement-reserves attempt-id :bytes] 0))
                                      (reserved-settlement-bytes b))
                    remaining-combined (- (+ (:hard-bytes b) (:max-control-bytes b))
                                          (+ (:bytes b) (:control-bytes b) other-res-bytes))
                    out-bytes (charge [out-tag value] byte-cap)
                    [value payload incoming-bytes out-bytes]
                    (if (> (+ incoming-bytes out-bytes) remaining-combined)
                      (let [cv (compact-settlement-value value)
                            cp [port pos cv]
                            cin (charge cp byte-cap)
                            cout (charge [out-tag cv] byte-cap)]
                        (if (and (> (+ cin cout) remaining-combined)
                                 (contains? cv :reason)
                                 (not= :truncated-reason (:reason cv)))
                          (let [cv2 (compact-settlement-value value true)
                                cp2 [port pos cv2]]
                            [cv2 cp2 (charge cp2 byte-cap) (charge [out-tag cv2] byte-cap)])
                          [cv cp cin cout]))
                      [value payload incoming-bytes out-bytes])]
                [payload value (try-account-control-ingress! budget incoming-bytes :settlement out-bytes attempt-id)])

              :else
              [payload value (try-account-control-ingress! budget incoming-bytes tier)])]
        (cond
          admitted?
          {:session (-> (append-session-event! session port sid payload pos next-seq value)
                        sync-generation)
           :outputs []
           :rotated? false}

          (and (= port :loss) (= tier :recovery))
          (abort-and-rotate-for-loss! session pos value)

          (and (= port :recover) (= tier :recovery))
          (abort-and-rotate-for-recover! session pos value)

          :else
          (throw (ex-info "Cadence control budget exhausted; cannot drop non-redundant control event"
                          {:reason :control-budget-exhausted
                           :port port
                           :generation (:generation session)
                           :incoming-bytes incoming-bytes}))))

      :else
      {:session (cond-> (append-session-event! session port sid payload pos next-seq value)
                  finite? (account-ingress! incoming-bytes))
       :outputs []
       :rotated? false})))


(defn publish!
  "Append one tagged event [port position value] to the appropriate §4.2
   channel in the live Flow session and answer the updated session. A nil
   position takes the next free position for the port.

   With an arbiter attached an admission never links its plan: request IDs
   belong to the arbiter, so the attempt is emitted as an authored plan.
   Explicit device gaps on :facts are always classified as mandatory control
   evidence: they freeze the shared arbiter/lease immediately and use a compact
   representation when the raw payload would encroach on the recovery reserve.
   Provably redundant events (repeated device gaps when already fenced, or
   :release for an inactive token) coalesce cleanly without consuming control
   capacity. Non-redundant control events are never silently dropped: epoch-
   advancing :loss and freeze-lifting :recover perform a bounded abort-and-rotate
   when the generation's control reserve is full, and any other non-redundant
   control event past the cap throws ex-info with :reason :control-budget-exhausted.
   Throws ex-info with :reason :invalid-event for a malformed event,
   :generation-exhausted for a data-plane append that would exceed a finite
   generation's hard limit, :control-budget-exhausted when a non-redundant
   non-recovery control event hits the control cap, or :append-refused (with
   the transport's :dao.stream/outcome) when the channel declines the value, for
   example an oversized sample."
  [session event]
  (:session (publish-event! session event)))


(defn publish-all!
  "Append a sequence of [port pos value] events to the live Flow session."
  [session events]
  (reduce publish! session events))


;; ---------------------------------------------------------------------------
;; Session accessors
;; ---------------------------------------------------------------------------

(defn outputs
  "The composer outputs the session retains, oldest first."
  [session]
  (:items (:outputs session)))


(defn diagnostics
  "The Flow diagnostics the session retains, oldest first."
  [session]
  (:items (:diagnostics session)))


(defn gap-events
  "The device and snapshot gaps the stage retained, oldest first."
  [session]
  (:items (:gap-events (stage-state session))))


(defn generation
  "Index and occupancy of the current finite generation."
  [session]
  (:generation session))


(defn submissions
  "Compact receipts of the batches the arbiter handed to the device, oldest
   first. :events are device facts, :result the presentation verdict."
  [arbiter]
  (:items (:submissions @arbiter)))


(defn attempts
  "Display attempts the arbiter submitted on the current epoch, oldest first."
  [arbiter]
  (:items (:attempts @arbiter)))


(defn rejected
  "Refusals the arbiter recorded, oldest first."
  [arbiter]
  (:items (:rejected @arbiter)))


;; ---------------------------------------------------------------------------
;; Bounded turns, generation rotation, gap bridge
;; ---------------------------------------------------------------------------

(defn- window
  "Retain `additions` in one session window under the session's limits."
  [session key additions]
  (let [{:keys [window-events window-bytes]} (:options session)]
    (update session key retained additions window-events window-bytes)))


(defn- drain-outputs
  "Read the outputs the stage appended since the last drain into the session's
   bounded window, synchronizing the session's generation snapshot with the
   pre-append egress budget."
  [session]
  (let [reader (get-in session [:boundary output-channel :reader])]
    (loop [cursor (:output-cursor session)
           out []]
      (let [r (stream/next reader cursor)]
        (if (= :dao.stream/ok (:dao.stream/outcome r))
          (recur (:dao.stream/cursor r) (conj out (:dao.stream/value r)))
          [(sync-generation (window (assoc session :output-cursor cursor) :outputs out)) out])))))


(defn- device-gap?
  "Whether one turn surfaced a device-channel gap: Flow evicted the stage's
   device fact cursor, or the stage bridged one."
  [diagnostics outputs]
  (or (some #(and (= :evicted (::flow/reason %)) (= device-fact-channel (::flow/stream %)))
            diagnostics)
      (some #(and (= :gap (first %)) (= :device-gap (:kind (second %)))) outputs)))


(defn- sync-pending-grants
  [session composer busy?]
  (if-not busy?
    (dissoc session :pending-grants :pending-releases
            :max-pending-grant-pos :max-pending-release-pos
            :pending-dispatched :pending-settled)
    (let [grants (:grants composer)
          applied-grant-pos (get-in composer [:positions :grant] -1)
          applied-release-pos (get-in composer [:positions :release] -1)
          pending (:pending composer)
          pg (into #{} (remove #(contains? grants %)) (:pending-grants session))
          pr (into #{} (filter #(contains? grants %)) (:pending-releases session))
          max-g (:max-pending-grant-pos session)
          max-r (:max-pending-release-pos session)
          pd (into {} (filter (fn [[id _]]
                                (let [e (get pending id)]
                                  (and e (not (:dispatched? e))))))
                   (:pending-dispatched session))
          ps (into #{} (filter #(contains? pending %)) (:pending-settled session))]
      (cond-> (-> (dissoc session :pending-grants :pending-releases
                          :max-pending-grant-pos :max-pending-release-pos
                          :pending-dispatched :pending-settled)
                  (update :release-high-water-pos (fnil max -1) applied-release-pos))
        (seq pg) (assoc :pending-grants pg)
        (seq pr) (assoc :pending-releases pr)
        (and max-g (> max-g applied-grant-pos)) (assoc :max-pending-grant-pos max-g)
        (and max-r (> max-r applied-release-pos)) (assoc :max-pending-release-pos max-r)
        (seq pd) (assoc :pending-dispatched pd)
        (seq ps) (assoc :pending-settled ps)))))


(defn step!
  "Run one bounded Flow scheduling turn and drain the outputs it emitted. A
   device-channel gap the turn surfaced (or an explicit device-gap freeze in the
   stage) is bridged to the arbiter, which is fenced with it. Returns
   {:session … :busy? … :outputs […] :diagnostics […]}."
  [session]
  (let [{:keys [runtime busy? diagnostics]} (flow/step! (:runtime session))
        [session outputs] (drain-outputs (assoc session :runtime runtime))
        session (window session :diagnostics diagnostics)
        stage (stage-state session)
        composer (composer-state session)
        session (-> session
                    (cond->
                      (nil? (:tick composer)) (dissoc :pending-tick?)
                      (not (:frozen? stage)) (dissoc :gap-fenced? :pending-recovery-epoch))
                    (sync-pending-grants composer busy?))]
    {:session (if (and (:arbiter session)
                       (or (device-gap? diagnostics outputs)
                           (and (:frozen? stage)
                                (= :device-gap (:freeze-reason stage)))))
                (do (freeze! (:arbiter session) :device-gap) session)
                session)
     :busy? busy?
     :outputs outputs
     :diagnostics diagnostics}))


(defn- drain!
  "Run bounded Flow turns until idle or `max-steps`. `after-idle`, when given,
   runs at each idle point and may replace the session (generation rotation)."
  [session max-steps after-idle]
  (loop [session session
         steps 0
         outputs []
         diagnostics []]
    (if (>= steps max-steps)
      {:session session :steps steps :outputs outputs :diagnostics diagnostics :busy? true}
      (let [turn (step! session)
            steps (inc steps)
            outputs (into outputs (:outputs turn))
            diagnostics (into diagnostics (:diagnostics turn))]
        (if (:busy? turn)
          (recur (:session turn) steps outputs diagnostics)
          (if-let [{:keys [rotated?] :as result} (and after-idle (after-idle (:session turn)))]
            (if rotated?
              (recur (:session result) steps outputs diagnostics)
              (assoc result :steps steps :outputs outputs :diagnostics diagnostics :busy? false))
            {:session (:session turn) :steps steps :outputs outputs
             :diagnostics diagnostics :busy? false}))))))


(defn- seal-generation!
  "Settle every ingress tail, drain, and close the live Flow runtime of the
   current generation. Answers the session, the reducer checkpoint and the
   Flow outcome."
  [session]
  (let [signal (fn [s [sid settlement]]
                 (stream-seq/signal! settlement sid (get-in s [:boundary sid :writer]) nil)
                 s)
        {:keys [session]} (drain! (reduce signal session (:settlements session)) 128 nil)
        _ (stream/close! (get-in session [:boundary output-channel :reader]))
        [runtime outcome notes]
        (loop [runtime (:runtime session)
               attempts 16
               notes []]
          (let [result (flow/close! runtime)
                notes (into notes (:diagnostics result))]
            (if (and (= ::flow/pending (::flow/outcome result)) (> attempts 1))
              (recur (:runtime result) (dec attempts) notes)
              [(if (= ::flow/ok (::flow/outcome result)) runtime (:runtime result))
               (::flow/outcome result) notes])))
        session (window (assoc session :runtime runtime) :diagnostics notes)]
    {:session session
     :checkpoint (assoc (stage-state session)
                        :release-high-water-pos
                        (max (get session :release-high-water-pos -1)
                             (get-in (composer-state session) [:positions :release] -1)))
     :outcome outcome}))


(defn- frame-boundary?
  "Whether the composer sits between frames: no open barrier, no open tick."
  [session]
  (let [composer (composer-state session)]
    (and (nil? (:barrier composer)) (nil? (:tick composer)))))


(defn- rotation-due?
  [session]
  (let [{:keys [events bytes control-events control-bytes]}
        (or (some-> (:generation-budget session) deref)
            (:generation session))
        {:keys [generation-events generation-bytes]} (:options session)]
    (or (>= (+ events (or control-events 0)) generation-events)
        (>= (+ bytes (or control-bytes 0)) generation-bytes))))


(defn rotate!
  "Seal the current finite generation and boot its successor from the reducer
   checkpoint (composer, fence and gap history). Publication sequence numbers
   restart with the new streams together with the stage's :seen-seq, so a
   rotation can never look like a gap. Legal only at a complete frame boundary
   (no open barrier or tick) on an open session. Queued events are drained
   first so the decision reflects processed state; a frame found in progress
   is left whole and answered :rotated? false with the drained session."
  [session]
  (let [session (:session (drain! session 64 nil))]
    (if (or (:closed? session) (:closing? session) (not (frame-boundary? session)))
      {:session session :rotated? false}
      (let [{:keys [session checkpoint outcome]} (seal-generation! session)]
        (if-not (= ::flow/ok outcome)
          {:session (assoc session :closed? true :outcome outcome)
           :rotated? false
           :outcome outcome}
          (let [index (inc (:index (:generation session)))
                next (boot-generation (:options session)
                                      (assoc checkpoint :seen-seq {})
                                      index
                                      (:arbiter session))]
            {:session (merge next (select-keys session [:outputs :diagnostics :next-pos :release-high-water-pos]))
             :rotated? true
             :outcome outcome}))))))


(defn pump!
  "Run up to max-steps bounded Flow turns until idle (not busy?). A finite
   generation that reached its limit rotates at the first complete frame
   boundary. Returns {:session … :steps n :outputs […] :diagnostics […]
   :busy? …}."
  ([session] (pump! session 64))
  ([session max-steps]
   (drain! session
           max-steps
           (fn [session]
             (if (and (rotation-due? session) (frame-boundary? session))
               (rotate! session)
               {:session session :rotated? false})))))


(defn- frame-close-reserve
  "Minimum event and byte headroom preserved for closing an open tick (:latch)
   or open barrier (:admit) so settlement dispatch! can never exhaust the
   remaining control capacity needed to reach a frame boundary and rotate."
  [session]
  (let [composer (composer-state session)
        open-tick? (or (some? (:tick composer))
                       (true? (:pending-tick? session)))
        open-barrier? (some? (:barrier composer))
        budget (:generation-budget session)]
    (cond
      (and budget open-tick?) (tick-close-cost budget)
      (and budget open-barrier?) (barrier-close-cost budget)
      :else {:events 0 :bytes 0})))


(defn- settlement-sequence-cost
  "Worst-case compact byte and event cost of the complete 4-record settlement
   sequence (:dispatched ingress + :bound egress + :outcome ingress + :settled
   egress), plus the compact device gap fact ingress under :device-retention
   :complete when the stage is not already frozen, before handing off to the
   device. Uses true maximum-width canonical encodings for epoch, request,
   generation, position, and sequence numbers so interleaved physics
   submissions crossing CBOR encoding boundaries can never cause actual
   settlement emissions to exceed the reserved bytes."
  [session attempt-id entry arbiter]
  (let [budget (:generation-budget session)
        {:keys [hard-bytes max-control-bytes]} @budget
        byte-cap (inc (max hard-bytes max-control-bytes))
        plan (or (:authored entry) (:plan entry))
        surface (or (:surface plan) (get-in plan [:selection :surface]))
        slot (or (get-in plan [:correlation 2])
                 (when surface (get-in @arbiter [:device :surfaces surface :slot] surface))
                 max-u32)
        generation (or (get-in plan [:correlation 3])
                       (:generation plan)
                       (get-in plan [:selection :generation])
                       max-u32)
        worst-gen (if (integer? generation) max-u32 generation)
        corr (or (:correlation entry) [max-u32 max-word-pair slot worst-gen])
        addr (or (:address entry) (composer/plan-identity {:selection {:attempt-id attempt-id}}))
        d-val (compact-settlement-value {:attempt-id attempt-id
                                         :correlation corr
                                         :address addr})
        o-val (compact-settlement-value {:attempt-id attempt-id
                                         :correlation corr
                                         :result :outdated})
        in-d (charge [:dispatched max-cbor-int d-val] byte-cap)
        out-b (charge [:bound d-val] byte-cap)
        in-o (charge [:outcome max-cbor-int o-val] byte-cap)
        out-s (charge [:settled o-val] byte-cap)
        gap-needed? (and (= :complete (get-in session [:options :device-retention]))
                         (not (:frozen? (stage-state session))))
        gap-in (if gap-needed?
                 (charge {:pos max-cbor-int :seq max-cbor-int :value {:kind :gap}} byte-cap)
                 0)]
    {:events (+ 4 (if gap-needed? 1 0))
     :bytes (+ in-d out-b in-o out-s gap-in)}))


(defn- reserve-settlement-sequence!
  "Atomically reserve the worst-case 4-record settlement byte and event budget
   on `budget` before executing on the device, while preserving any
   `close-reserve` needed to close an open tick or open barrier. Returns true
   when reserved, false when the combined generation byte/event limit cannot
   accommodate both the full settlement sequence and frame closure."
  ([budget attempt-id cost]
   (reserve-settlement-sequence! budget attempt-id cost {:events 0 :bytes 0}))
  ([budget attempt-id {:keys [bytes events]} close-reserve]
   (if (nil? budget)
     true
     (let [close-bytes (or (:bytes close-reserve) 0)
           close-events (or (:events close-reserve) 0)
           reserved? (volatile! false)]
       (swap! budget
              (fn [{cur-bytes :bytes cur-events :events
                    :keys [control-bytes control-events
                           hard-bytes max-control-bytes
                           hard-events max-control-events] :as b}]
                (let [other-res-bytes (- (reserved-settlement-bytes b)
                                         (get-in b [:settlement-reserves attempt-id :bytes] 0))
                      other-res-events (- (reserved-settlement-events b)
                                          (get-in b [:settlement-reserves attempt-id :events] 0))
                      combined-bytes (+ cur-bytes control-bytes other-res-bytes bytes close-bytes)
                      combined-events (+ cur-events control-events other-res-events events close-events)]
                  (if (and (<= combined-bytes (+ hard-bytes max-control-bytes))
                           (<= combined-events (+ hard-events max-control-events)))
                    (do (vreset! reserved? true)
                        (assoc-in b [:settlement-reserves attempt-id]
                                  {:bytes bytes :events events :pre-reserved? true}))
                    (do (vreset! reserved? false)
                        b)))))
       @reserved?))))


(defn dispatch!
  "Hand one admitted display attempt to the arbiter and bridge the real
   handoff into the composer.
     accepted    [:dispatched …] binds the attempt to the request IDs the
                 arbiter assigned, and presentation evidence the device
                 already gave settles it as [:outcome …].
     busy        nothing ran; nothing is published and the attempt stays
                 pending for a retry.
     refused with nothing handed to the device
                 the attempt is released as a dropped [:outcome …].
     failed or uncertain handoff, or a fenced or diverged arbiter
                 a device gap fences the composer until reconcile-session!.
   Answers {:status … :session … :outcome …}, plus :receipt, :plan and
   :evidence when the arbiter accepted."
  [session attempt-id]
  (let [arbiter (:arbiter session)]
    (if (nil? arbiter)
      {:session session :status :refused :reason :no-arbiter :attempt-id attempt-id}
      (let [{pre-session :session
             pre-outputs :outputs
             pre-diagnostics :diagnostics
             pre-busy? :busy?} (pump! session)
            entry (get-in (composer-state pre-session) [:pending attempt-id])
            refusal (cond
                      pre-busy? :busy
                      (nil? entry) :no-pending-attempt
                      (:dispatched? entry) :already-dispatched)]
        (if refusal
          (cond-> {:session pre-session :status :refused :reason refusal :attempt-id attempt-id}
            (seq pre-outputs) (assoc :outputs pre-outputs)
            (seq pre-diagnostics) (assoc :diagnostics pre-diagnostics))
          (let [arb-frozen? (or (:frozen? @arbiter)
                                (true? (some-> @arbiter :lease deref :frozen?)))
                budget (:generation-budget pre-session)
                reserved? (if (and budget (not arb-frozen?))
                            (reserve-settlement-sequence!
                              budget
                              attempt-id
                              (settlement-sequence-cost pre-session attempt-id entry arbiter)
                              (frame-close-reserve pre-session))
                            true)]
            (if-not reserved?
              (cond-> {:session pre-session
                       :status :refused
                       :reason :control-budget-exhausted
                       :attempt-id attempt-id}
                (seq pre-outputs) (assoc :outputs pre-outputs)
                (seq pre-diagnostics) (assoc :diagnostics pre-diagnostics))
              (try
                (let [{:keys [status reason] :as result}
                      (submit-display! arbiter
                                       {:writer-id (:writer-id @arbiter)
                                        :epoch (:epoch (composer-state pre-session))
                                        :attempt-id attempt-id
                                        :plan (or (:authored entry) (:plan entry))})
                      handed? (= :ok status)
                      outcome (when handed? (presented attempt-id (:evidence result)))
                      dropped? (contains? unsubmitted-refusals reason)
                      ;; An already fenced composer needs no second gap record
                      gap? (and (not (:frozen? (stage-state pre-session)))
                                (or (= :failed status)
                                    (and handed? (some? (:frozen? result)))
                                    (not (or handed? dropped? (contains? untouched-refusals reason)))))
                      plan (:plan result)
                      correlation (:correlation plan)
                      address (:address plan)
                      events (cond-> []
                               handed?
                               (conj [:dispatched nil {:attempt-id attempt-id
                                                       :correlation correlation
                                                       :address address}])

                               (some? outcome)
                               (conj [:outcome nil {:attempt-id attempt-id
                                                    :correlation correlation
                                                    :result outcome}])

                               dropped?
                               (conj [:outcome nil {:attempt-id attempt-id
                                                    :correlation (:correlation entry)
                                                    :result :dropped
                                                    :reason reason}])

                               gap?
                               (conj [:facts nil {:kind :gap :reason reason :attempt-id attempt-id}]))]
                  (when (and budget (not arb-frozen?) (not handed?) (not dropped?))
                    (swap! budget update :settlement-reserves dissoc attempt-id))
                  (cond-> (-> (pump! (publish-all! pre-session events))
                              (update :outputs #(into pre-outputs %))
                              (update :diagnostics #(into pre-diagnostics %)))
                    true (assoc :status status :attempt-id attempt-id)
                    (some? reason) (assoc :reason reason)
                    (some? (:verdict result)) (assoc :verdict (:verdict result))
                    (some? (:cause result)) (assoc :cause (:cause result))
                    (some? outcome) (assoc :outcome outcome)
                    handed? (assoc :receipt (:receipt result) :plan plan :evidence (:evidence result))))
                (finally
                  (when (and budget (not arb-frozen?))
                    (swap! budget update :settlement-reserves dissoc attempt-id)))))))))))


(defn reconcile-session!
  "Recover a session on a strictly newer device epoch, fencing both sides
   until the composer is confirmed there:
     1. the arbiter advances, still fenced;
     2. [:loss …] moves the composer to the epoch and fences the stage;
     3. the finite generation rotates, restarting publication sequence numbers
        together with the stage's :seen-seq, so recovery shows no false gap;
     4. [:recover …] unfreezes the stage only on that adopted epoch;
     5. confirm-recovery! lifts the arbiter's fence last.
   Every step is idempotent, so a recovery interrupted after step 1 or 2
   resumes with the same call."
  [session {:keys [epoch device loss-pos]}]
  (let [arbiter (:arbiter session)
        arbiter-state (some-> arbiter deref)
        composer-epoch (:epoch (composer-state session))
        awaiting? (and arbiter (= epoch (:recovery arbiter-state)))
        ;; In progress: the arbiter awaits confirmation on this epoch, or the
        ;; composer is fenced on it, or the arbiter was left behind on it.
        resumable? (or (and awaiting? (>= epoch composer-epoch))
                       (and (= epoch composer-epoch)
                            (or (:frozen? (stage-state session))
                                (and arbiter (> epoch (:epoch arbiter-state))))))
        newest (max composer-epoch (or (:epoch arbiter-state) 0))]
    (when-not (and (word/u32? epoch) (or (> epoch newest) resumable?))
      (throw (ex-info "Recovery requires a strictly newer epoch"
                      {:reason :stale-epoch :epoch epoch :current-epoch newest})))
    (when (and arbiter (not awaiting?))
      (let [result (reconcile! arbiter {:epoch epoch :device device})]
        (when-not (= :ok (:status result))
          (throw (ex-info "Arbiter reconciliation refused" result)))))
    (let [adopted-pub (if (> epoch composer-epoch)
                        (publish-event! session [:loss loss-pos {:epoch epoch}])
                        {:session session :outputs [] :rotated? false})
          adopted (drain! (:session adopted-pub) 16 nil)
          session (:session adopted)
          adopted-outputs (into (vec (:outputs adopted-pub)) (:outputs adopted))
          [session adopted-outputs adopted-rotated?]
          (if (= epoch (:epoch (composer-state session)))
            [session adopted-outputs (:rotated? adopted-pub)]
            (let [pos (next-position session :loss loss-pos)
                  aborted (abort-and-rotate-for-loss! session pos {:epoch epoch})]
              [(:session aborted)
               (into adopted-outputs (:outputs aborted))
               true]))
          _ (when-not (= epoch (:epoch (composer-state session)))
              (throw (ex-info "Composer did not adopt the recovery epoch"
                              {:reason :recovery-unconfirmed
                               :epoch epoch
                               :composer-epoch (:epoch (composer-state session))})))
          rotated (if (and (not adopted-rotated?) (frame-boundary? session))
                    (rotate! session)
                    {:session session :outputs [] :diagnostics [] :rotated? adopted-rotated?})
          session (:session rotated)
          recovered-pub (if (:frozen? (stage-state session))
                          (publish-event! session [:recover nil {:epoch epoch}])
                          {:session session :outputs [] :rotated? false})
          recovered (drain! (:session recovered-pub) 16 nil)
          session (:session recovered)
          recovered-outputs (into (vec (:outputs recovered-pub)) (:outputs recovered))
          [session recovered-outputs rotated?]
          (if-not (:frozen? (stage-state session))
            [session recovered-outputs (or (:rotated? rotated) (:rotated? recovered-pub))]
            (let [pos (next-position session :recover nil)
                  aborted (abort-and-rotate-for-recover! session pos {:epoch epoch})]
              [(:session aborted)
               (into recovered-outputs (:outputs aborted))
               true]))
          _ (when (:frozen? (stage-state session))
              (throw (ex-info "Composer recovery is unconfirmed on the new epoch"
                              {:reason :recovery-unconfirmed :epoch epoch})))
          arbiter-result (when arbiter (confirm-recovery! arbiter epoch))
          _ (when (and arbiter-result (not= :ok (:status arbiter-result)))
              (throw (ex-info "Arbiter recovery is unconfirmed on the new epoch"
                              arbiter-result)))]
      {:session session
       :outputs (into adopted-outputs (into (vec (:outputs rotated)) recovered-outputs))
       :diagnostics (into (vec (:diagnostics adopted))
                          (into (vec (:diagnostics rotated)) (:diagnostics recovered)))
       :rotated? rotated?
       :arbiter-result arbiter-result})))


(defn close!
  "Settle all ingress tails, drain remaining outputs, close egress readers,
   and close the live Flow runtime cleanly. An attached arbiter is then torn
   down through the boundary's own protocol and closed, so device teardown is
   part of closing rather than the caller's job. If the arbiter's device slot
   is occupied (:teardown :busy), the session stays in a retryable :closing?
   state (never marked :closed? and never reporting ::flow/ok) until a
   subsequent close! completes teardown cleanly. Returns
   {:outcome … :composer-state … :stage-state … :outputs […] :diagnostics […]
   :device … :session …}."
  [session]
  (let [{:keys [session checkpoint outcome]}
        (if (:closing? session)
          {:session session
           :checkpoint (:closing-checkpoint session)
           :outcome (:closing-outcome session)}
          (seal-generation! session))
        device (when-let [arbiter (:arbiter session)] (teardown-device! arbiter))
        busy? (= :busy (:teardown device))
        session (if busy?
                  (assoc session
                         :closed? false
                         :closing? true
                         :closing-checkpoint checkpoint
                         :closing-outcome outcome)
                  (-> session
                      (dissoc :closing? :closing-checkpoint :closing-outcome)
                      (assoc :closed? true)))]
    (cond-> {:outcome (if busy? ::flow/pending outcome)
             :composer-state (:composer checkpoint)
             :stage-state checkpoint
             :outputs (outputs session)
             :diagnostics (diagnostics session)
             :device device
             :session session}
      busy? (assoc :closing? true :retry? true))))


;; ---------------------------------------------------------------------------
;; Residency
;; ---------------------------------------------------------------------------

(def ^:private position-keys
  [:dao.stream.ringbuffer/position :dao.stream.memory-log/position])


(defn- stream-slots
  "Retained elements of every Flow transport, read through the transport's own
   cursors."
  [session]
  (into {}
        (for [[sid {:keys [handle]}] (get-in session [:runtime :streams])
              :let [position (fn [anchor]
                               (some #(% (:dao.stream/cursor (stream/cursor handle anchor)))
                                     position-keys))
                    oldest (position stream/anchor-oldest)
                    newest (position stream/anchor-newest)]
              :when (and oldest newest)]
          [sid (- newest oldest)])))


(def ^:private occupancy
  "Events and canonical bytes one bounded window holds."
  (juxt (comp count :items) :bytes))


(defn limits
  "The declared limit behind every residency metric."
  [session]
  (let [{:keys [generation-events generation-bytes window-events window-bytes
                snapshot-capacity device-capacity snapshot-byte-cap fragment-byte-cap]}
        (:options session)
        {:keys [history-events history-bytes]} (or (some-> (:arbiter session) deref)
                                                   {:history-events 0 :history-bytes 0})]
    {:generation-events generation-events
     :generation-bytes generation-bytes
     :control-events (max min-control-events generation-events)
     :control-bytes (max min-control-bytes generation-bytes)
     :window-events window-events
     :window-bytes window-bytes
     :gap-events default-window-events
     :gap-bytes default-window-bytes
     :snapshot-capacity snapshot-capacity
     :device-capacity device-capacity
     :snapshot-byte-cap snapshot-byte-cap
     :fragment-byte-cap fragment-byte-cap
     :history-events history-events
     :history-bytes history-bytes}))


(defn residency
  "Retained-history occupancy of a live session and its arbiter, beside the
   limits each metric must stay within: the finite generation, the session
   windows, the gap history, every Flow transport, the composer's own byte
   accounting and the arbiter histories."
  [session]
  (let [stage (stage-state session)
        {:keys [submissions attempts rejected counts]} (some-> (:arbiter session) deref)
        [output-events output-bytes] (occupancy (:outputs session))
        [diagnostic-events diagnostic-bytes] (occupancy (:diagnostics session))
        [gap-events gap-bytes] (occupancy (:gap-events stage))]
    {:generation (select-keys (:generation session) [:index :events :bytes])
     :outputs {:events output-events :bytes output-bytes}
     :diagnostics {:events diagnostic-events :bytes diagnostic-bytes}
     :gaps {:events gap-events :bytes gap-bytes :counts (:gap-counts stage)}
     :streams (stream-slots session)
     :composer (composer/resident-bytes (composer-state session))
     :arbiter (when submissions
                {:submissions (count (:items submissions))
                 :attempts (count (:items attempts))
                 :rejected (count (:items rejected))
                 :history-bytes (+ (:bytes submissions) (:bytes attempts) (:bytes rejected))
                 :counts counts})
     :limits (limits session)}))
