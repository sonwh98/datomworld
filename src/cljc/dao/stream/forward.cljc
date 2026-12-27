(ns dao.stream.forward
  "Host-agnostic, caller-stepped delivery over DaoStream writers.

  `forward-step` copies one stream to another, advancing a source cursor only
  after an append answers ok, using `observe/step` to interpret outcomes.
  `emit-step` delivers an ordered sequence of destination/value pairs to explicit
  writer handles. Standalone publishers and `dao.stream.flow` use that loop
  for pending publications. `emit-step` and `dao.stream.flow` also share
  `append-class` to classify append answers.

  None of these owns a scheduler, callback, registry, or mutable state. A caller
  supplies the cursor or progress map and calls the step again with the returned
  state when its driver chooses."
  (:require [dao.stream :as stream]
            [dao.stream.observe :as observe]))


(def default-options
  "Defaults for `forward-step`: one value per call and terminal gap policy."
  {:batch-budget 1
   :gap-policy :terminate})


(defn initial-state
  "Create the state consumed by `forward-step` from a source cursor."
  [cursor]
  {:cursor cursor})


(defn- result-state
  [cursor status forwarded outcome]
  (cond-> {:cursor cursor
           :status status
           :forwarded forwarded}
    outcome (assoc :outcome outcome)))


(defn- terminal-status
  [side outcome]
  ;; Keep dispatch scalar: ClojureDart cannot compile hashed vector constants
  ;; in `case` expressions.
  (if (= side :source)
    (case outcome
      :dao.stream/end :source-ended
      :dao.stream/gap :source-gap
      :dao.stream/cursor-mismatch :source-cursor-mismatch
      :dao.stream/invalid-cursor :source-invalid-cursor
      :dao.stream/transport-error :source-transport-error
      :transport-error)
    (case outcome
      :dao.stream/closed :destination-closed
      :dao.stream/invalid-value :destination-invalid-value
      :dao.stream/transport-error :destination-transport-error
      :transport-error)))


(defn- gap-action
  [policy gap-result]
  (let [action (if (fn? policy) (policy gap-result) policy)]
    (case action
      :resume :resume
      :terminate :terminate
      :terminate)))


(defn- positive-budget
  [options]
  (let [budget (:batch-budget options)]
    (if (and (integer? budget) (not (neg? budget)))
      budget
      0)))


(defn forward-step
  "Copy at most `:batch-budget` values from source to destination.

  `source` must provide the DaoStream reader surface and `destination` the
  writer surface. `state` is normally produced by `initial-state` or an earlier
  call and contains `:cursor`. Options are ordinary data:

  * `:batch-budget` is a non-negative integer. A zero budget performs no read.
  * `:gap-policy` is `:resume` (continue from the gap result's recovery
    cursor), `:terminate`, or a function receiving the gap result and returning
    one of those keywords. A resume forwards no value, so it is bounded
    separately: at most `:batch-budget` resumes happen in one call, after which
    the step returns `:continue` at the last recovery cursor. A recovery cursor
    equal to the cursor just read is a transport fixed point rather than
    progress, and terminates the step as `:source-gap`.

  The returned map always has `:cursor`, `:status`, and `:forwarded`.  It also
  has `:outcome` whenever the last source/destination operation produced one.
  `:continue` and `:retry` are non-terminal statuses. `:retry` is returned for
  source `blocked` and destination `full`, and neither advances the cursor.
  All other operation outcomes are terminal and are preserved as `:outcome`.
  In particular, `end` only stops this interpreter; it never closes either
  handle."
  ([source destination state]
   (forward-step source destination state default-options))
  ([source destination state options]
   (let [state (if (map? state) state {})
         options (merge default-options (or options {}))
         cursor (:cursor state)
         status (:status state)]
     ;; Terminal state is data owned by the driver. Re-stepping it is a no-op,
     ;; which makes accidental extra driver ticks harmless and idempotent.
     (if (and status (not (contains? #{:continue :retry} status)))
       state
       (loop [cursor cursor
              remaining (positive-budget options)
              resumes (positive-budget options)
              forwarded 0]
         (if (zero? remaining)
           (result-state cursor :continue forwarded nil)
           (let [observed (observe/step source
                                        cursor
                                        (fn [value]
                                          (stream/append! destination value)))
                 outcome (:outcome observed)]
             (case (:status observed)
               ;; The cursor advanced only because the append answered ok;
               ;; `observe/step` owns that ordering.
               :advance
               (recur (:cursor observed) (dec remaining) resumes (inc forwarded))

               ;; Source `blocked` and destination `full` are the same answer
               ;; to this interpreter: no progress, cursor kept, step again.
               :retry
               (result-state cursor :retry forwarded outcome)

               :gap
               (let [recovery (:recovery observed)]
                 (cond
                   ;; A recovery cursor that does not move cannot be observed
                   ;; from, whatever the policy asks for.  Terminating keeps the
                   ;; step total against a defective transport.
                   (or (not= :resume
                             (gap-action (:gap-policy options) (:read observed)))
                       (= recovery cursor))
                   (result-state cursor :source-gap forwarded outcome)

                   (pos? resumes)
                   (recur recovery remaining (dec resumes) forwarded)

                   ;; The resume allowance is spent.  Yield the recovered cursor
                   ;; so the driver keeps this step's progress and decides when
                   ;; to step again.
                   :else (result-state recovery :continue forwarded nil)))

               ;; A destination answer that is neither ok nor full.
               :failed
               (result-state cursor
                             (terminal-status :destination outcome)
                             forwarded
                             outcome)

               ;; end and every source-side failure are terminal. No close is
               ;; implied: the composition decides transport-specific teardown.
               (result-state cursor
                             (terminal-status :source outcome)
                             forwarded
                             outcome)))))))))


(defn- attempt
  "Run an append thunk, marking a thrown host exception as a transport error
   with unknown acceptance."
  [f]
  (try (f)
       (catch #?(:cljd Object :clj Exception :default :default) _
         {:dao.stream/outcome :dao.stream/transport-error
          ::thrown? true})))


(defn append-class
  "Classify one `append!` answer for ordered delivery.

   `clean?` is the destination transport's `:clean-failure?` capability: whether
   a `transport-error` guarantees nothing was appended. Returns one of:

   * `:accepted` — `ok`; the value is in the sequence this handle writes to.
   * `:retry` — `full`, `refused`, or a clean `transport-error` carrying
     `:dao.stream/retry? true`; nothing was appended and asking again is right.
   * `:terminal` — a known, unaccepted, non-retryable refusal (`closed`,
     `invalid-value`, or `full`/`refused`/clean `transport-error` without the
     retry flag).
   * `:uncertain` — a thrown host exception, a malformed or unrecognized answer,
     or a `transport-error` on a transport that does not declare clean failure.
     Whether the value landed is unknown and it must never be replayed automatically.

   A bare `:dao.stream/full` is `:terminal`; only an explicit
   `:dao.stream/retry? true` makes a full retryable. This is the single
   classification shared by `emit-step` and Flow's lifecycle settlement."
  [r clean?]
  (let [outcome (when (map? r) (:dao.stream/outcome r))]
    (cond
      (and (map? r) (true? (::thrown? r))) :uncertain
      (= outcome :dao.stream/ok) :accepted
      (or (not (contains? stream/outcomes-append outcome))
          (and (= outcome :dao.stream/transport-error) (not (true? clean?)))) :uncertain
      (and (#{:dao.stream/full :dao.stream/refused :dao.stream/transport-error} outcome)
           (true? (:dao.stream/retry? r))) :retry
      :else :terminal)))


(def ^:private emit-defaults
  {:write-budget 1})


(defn- write-budget
  [options]
  (let [budget (:write-budget options)]
    (if (and (integer? budget) (not (neg? budget)))
      budget
      0)))


(defn- destination-writer
  [{:keys [writer-handle handle] :as destination} sid accepted]
  (let [writer (if (contains? destination :writer-handle) writer-handle handle)]
    (when-not (stream/writer? writer)
      (throw (ex-info "Expected a destination with a DaoStream writer"
                      {:code :dao.stream.forward/invalid-destination
                       :destination sid :accepted accepted})))
    writer))


(defn emit-step
  "Deliver an ordered prefix of destination/value pairs, caller-stepped.

   This is the shared ordered-append loop: `dao.stream.flow` drives its pending
   publications through it, and a standalone publisher drives a vector of
   payloads to one writer through the same code without booting a flow graph.
   It owns no scheduler, cursor, retry loop, buffer, or mutable state; the
   caller keeps the progress map and decides when to step again.

   `destinations` maps a destination id to `{:handle h :capabilities caps}`,
   where `h` implements the writer surface and `caps` carries the transport's
   `:clean-failure?` capability. Flow may override `:handle` with `:writer-handle`.
   `progress` is `{:items [[dest value] ...] :accepted n}`: a sequential collection
   of pairs and the cumulative count already accepted, from zero through the
   item count. A missing or nil count defaults to zero. Invalid progress
   throws ex-info with code `:dao.stream.forward/invalid-progress`. `options`
   carries `:write-budget`, a non-negative integer counting accepted appends
   only. An omitted budget defaults to one, and an invalid budget allows zero
   writes. A retryable or failed attempt consumes no budget.

   One writer, manifest last:

       (emit-step {:intake {:handle intake :capabilities {:clean-failure? true}}}
                  {:items [[:intake blob-1] [:intake blob-2] [:intake manifest]]
                   :accepted 0}
                  {:write-budget 2})

   Each destination is checked when reached, before attempting the append.
   A missing destination or non-writer throws ex-info with :destination and
   the cumulative :accepted count. Earlier appends remain accepted.

   The returned map always has `:status`, `:accepted` (cumulative prefix), and
   `:forwarded` (accepted this call, i.e. write budget consumed). When the step
   stops at an item it also carries `:item` (that `[dest value]` pair),
   `:outcome` (the raw `:dao.stream/outcome` of the stopping append), and
   `:result` (the raw append answer). Statuses:

   * `:complete` — every item is accepted. Wins over budget exhaustion, and an
     empty `:items` completes even at zero budget.
   * `:continue` — the write budget is spent with items outstanding; no further
     append is made. Resume with the returned `:accepted`.
   * `:retry` — stopped at a retryable, known-unaccepted item. Resume there.
   * `:terminal` — stopped at a known, unaccepted, non-retryable item.
   * `:uncertain` — stopped at an item whose acceptance is unknown.

   The prefix advances only on confirmed acceptance and stops at the first
   unaccepted item. A terminal or uncertain item is never replayed
   automatically; the caller owns that decision. Acceptance establishes enqueue
   progress only — materialization, checkpoint verification, HEAD promotion and
   recovery after process loss belong to the composition, and no exactly-once
   or durability claim is made."
  [destinations progress options]
  (let [{:keys [items accepted]} progress
        accepted (if (nil? accepted) 0 accepted)
        items (if (sequential? items)
                (vec items)
                (throw (ex-info "Expected sequential publication items"
                                {:code ::invalid-progress :items items})))
        n (count items)]
    (when-not (and (integer? accepted) (<= 0 accepted n))
      (throw (ex-info "Expected an accepted count within the publication"
                      {:code ::invalid-progress :accepted accepted :item-count n})))
    (loop [accepted accepted
           remaining (write-budget (merge emit-defaults options))
           forwarded 0]
      (if (= accepted n)
        {:status :complete :accepted accepted :forwarded forwarded}
        (if (zero? remaining)
          {:status :continue :accepted accepted :forwarded forwarded}
          (let [[sid value :as item] (nth items accepted)
                {:keys [capabilities] :as destination} (get destinations sid)
                writer (destination-writer destination sid accepted)
                r (attempt #(stream/append! writer value))
                class (append-class r (:clean-failure? capabilities))]
            (if (= :accepted class)
              (recur (inc accepted) (dec remaining) (inc forwarded))
              {:status class
               :accepted accepted
               :forwarded forwarded
               :item item
               :outcome (when (map? r) (:dao.stream/outcome r))
               :result r})))))))
