(ns dao.stream.pipe
  "The v2 pipe shell over dao.stream.flow (docs/design/dao.stream.flow.v2.md,
   RATIFIED-WITH-AMENDMENTS; amendments A1-A10 are binding).

   `evaluate` is the batch form of the unix pipe. It creates the ingress, egress,
   lifecycle and settlement memory logs itself, expands a stage-only
   `(-> stage*)` list into a bootable v1 pipeline with anonymous intermediate
   streams, writes the input, internalizes v1's settlement-stream protocol
   (the ingress boundary writer has no close!), pumps `step!` to the
   termination predicate, drains the single egress stream, and closes the
   flow. Topology-created streams are closed by flow; only the host-owned
   lifecycle and settlement logs are closed here.

   Collect-or-sink per call. Sink delivery is a post-settlement pipe-level
   copy (memory-log has no attach!, so the caller's stream is never a
   topology egress); its failure folds into the returned disposition.

   Pipe knows nothing about payloads or commitment gates: `:out` is
   provisional, and consumers commit only on `:complete` plus the expected
   record multiset (A7). Fan-out, joins, feedback and incremental stepping
   remain boot! territory (A5)."
  (:require
    [dao.stream :as stream]
    [dao.stream.flow :as flow]
    [dao.stream.literal :as literal]
    [dao.stream.memory-log :as log]
    [dao.stream.seq :as streams])
  #?(:cljs (:require-macros [dao.stream.pipe])))


(def ^:private max-drain-reads
  "Bound on owned-readable input draining; exhaustion refuses the evaluation."
  1024)


(def ^:private max-blocked-polls
  "Bound on consecutive blocked reads while draining an owned readable."
  64)


(def ^:private max-pump-steps
  "Bound on the internal step! pump; exhaustion folds into :partial."
  1024)


(def ^:private max-close-attempts
  "Bound on resuming close! from ::flow/pending."
  16)


(def ^:private max-sink-retries
  "Bound on retryable sink refusals per record."
  64)


(defn- reject!
  [code data]
  (throw (ex-info (str code) (assoc data :code code))))


(defn- memory-handle
  []
  (:dao.stream/handle (log/create! {:dao.stream/type :dao.stream/memory-log})))


(defn- transport-caps
  []
  {:retention-classes #{:complete} :clean-failure? true :durable-identity? false
   :immediately-readable? true :requires-remote-evidence? false
   :dao.stream/create log/create!})


(defn stateful
  "Declare a pipe reducer (state, item) -> {::flow/state next-state ::flow/emit records}.
   The reducer receives control items too. Each evaluation starts at inert init."
  [f init]
  (when-not (fn? f)
    (reject! ::invalid-reducer {:fn f}))
  {::stateful-f f ::init init})


(defn- stage-list?
  [pipe]
  (and (list? pipe) (nil? (meta pipe)) (= '-> (first pipe)) (<= 2 (count pipe))
       (every? (fn [stage]
                 (or (fn? stage) (and (symbol? stage) (namespace stage)) (map? stage)))
               (rest pipe))))


(defn- lower-stage
  "A9: consume control markers here, outside the unary function."
  [stage]
  (cond
    ;; normalize-live registers each live :fn under its own generated hop
    ;; symbol. Only the symbol and inert init enter the normalized IR.
    (::stateful-f stage)
    {:reducer true :result :control :init (::init stage)
     :fn (::stateful-f stage)}

    (fn? stage)
    {:reducer true :result :control
     :fn (fn [state item]
           (let [v (when-not (contains? #{:seal :complete} item) (stage item))]
             {::flow/state state ::flow/emit (if (some? v) [v] [])}))}
    :else stage))


(defn- surface
  "A1: expand the stage-only list into a v1 surface document. Boundary
   streams are declared; intermediate streams are anonymous inline
   memory-log creation specs shared by adjacent stages."
  [pipe]
  (let [stages (rest pipe)
        ;; interleave is FORBIDDEN here: clojure.core/interleave returns nil
        ;; when ANY seq is empty, so a single-stage pipe (no between-stage
        ;; middles) would drop every stage. Build positions explicitly.
        positions (loop [stages (seq stages)
                         acc [(literal/stream-literal :dao.stream.pipe/in)]]
                    (if (seq stages)
                      (let [acc (conj acc (lower-stage (first stages)))]
                        (if (next stages)
                          (recur (next stages)
                                 (conj acc (literal/stream-literal
                                             {:dao.stream/type :dao.stream/memory-log})))
                          (recur (next stages)
                                 (conj acc (literal/stream-literal :dao.stream.pipe/out)))))
                      acc))]
    {::flow/version 1
     :streams {:dao.stream.pipe/in (literal/stream-literal
                                     {:dao.stream/type :dao.stream/memory-log
                                      ::flow/boundary :ingress})
               :dao.stream.pipe/out (literal/stream-literal
                                      {:dao.stream/type :dao.stream/memory-log
                                       ::flow/boundary :egress})}
     :interpreters [(apply list '-> positions)]}))


(defn- write-collection!
  [writer input]
  (doseq [value input]
    (let [r (stream/append! writer value)]
      (when-not (= :dao.stream/ok (:dao.stream/outcome r))
        (reject! ::input-write-failed {:result r})))))


(defn- drain-input!
  "Return the buffered input only on end. The bound counts values, not EOF."
  [reader limit]
  (let [minted (stream/cursor reader :dao.stream/oldest)]
    (when (and (stream/valid-outcome? :cursor minted)
               (= :dao.stream/ok (:dao.stream/outcome minted)))
      (loop [cursor (:dao.stream/cursor minted) values [] polls 0]
        (let [r (stream/next reader cursor)]
          (when (stream/valid-outcome? :next r)
            (case (:dao.stream/outcome r)
              :dao.stream/ok
              (when (or (nil? limit) (< (count values) limit))
                (recur (:dao.stream/cursor r) (conj values (:dao.stream/value r)) 0))
              :dao.stream/end values
              :dao.stream/blocked
              (when (< (inc polls) max-blocked-polls)
                (recur cursor values (inc polls)))
              nil)))))))


(defn- read-input!
  "Realize caller input before publishing any prefix, including lazy collections."
  [input]
  (try
    (if (stream/reader? input)
      (drain-input! input max-drain-reads)
      (drain-input! (streams/from-seq input) nil))
    (catch #?(:cljd Object :clj Exception :default :default) _ nil)))


(defn- terminal-stage?
  [stage]
  (contains? #{:ended :faulted} (:status stage)))


(defn- settled?
  "A4 termination predicate: every interpreter terminal and every topology
   stream carrying a disposition. Idle alone never proves settlement."
  [rt]
  (and (every? terminal-stage? (vals (:interpreters rt)))
       (every? :disposition (vals (:streams rt)))))


(defn- pump
  [runtime]
  (loop [rt runtime steps max-pump-steps]
    (let [result (flow/step! rt)]
      (cond
        (and (settled? (:runtime result)) (not (:busy? result)))
        [(:runtime result) true]

        (<= steps 1) [(:runtime result) false]

        :else (recur (:runtime result) (dec steps))))))


(defn- drain-egress
  "A4 collect: drain the boundary reader from its boot-minted oldest cursor
   to :dao.stream/end (tail coverage). Answers [records reached-end?]."
  [{:keys [reader cursor]}]
  (loop [cursor cursor out []]
    (let [r (stream/next reader cursor)]
      (case (:dao.stream/outcome r)
        :dao.stream/ok (recur (:dao.stream/cursor r) (conj out (:dao.stream/value r)))
        :dao.stream/end [out true]
        [out false]))))


(defn- close-flow!
  [runtime]
  (loop [rt runtime attempts max-close-attempts]
    (let [result (flow/close! rt)]
      (cond
        (= ::flow/ok (::flow/outcome result)) (assoc result :runtime rt)
        (<= attempts 1) result
        :else (recur (:runtime result) (dec attempts))))))


(defn- deliver!
  "A4 sink: post-settlement pipe-level copy. The cursor latches the accepted
   prefix; a retryable refusal re-offers the identical unaccepted record and
   never repeats an accepted one. Answers nil on full delivery, else the
   terminal failing append result."
  [sink out]
  (loop [cursor 0 retries 0]
    (if (= cursor (count out))
      nil
      (let [value (nth out cursor)
            r (try (stream/append! sink value)
                   (catch #?(:cljd Object :clj Exception :default :default) _
                     {:dao.stream/outcome :dao.stream/transport-error}))
            outcome (:dao.stream/outcome r)]
        (cond
          (= :dao.stream/ok outcome) (recur (inc cursor) 0)

          (and (contains? #{:dao.stream/full :dao.stream/refused :dao.stream/transport-error}
                          outcome)
               (true? (:dao.stream/retry? r))
               (< retries max-sink-retries))
          (recur cursor (inc retries))

          :else r)))))


(defn- run-booted!
  [booted settlement input sink]
  (let [writer (get-in booted [:boundary :dao.stream.pipe/in :writer])
        values (read-input! input)
        ended? (some? values)
        _ (when ended? (write-collection! writer values))
        _ (streams/signal! settlement :dao.stream.pipe/in writer
                           (when-not ended? {:code ::input-exhausted}))
        [rt pumped?] (if ended? (pump (:runtime booted)) [(:runtime booted) false])
        egress (get-in booted [:boundary :dao.stream.pipe/out])
        [out drained?] (if ended? (drain-egress egress) [[] false])
        _ (stream/close! (:reader egress))
        closed (close-flow! rt)
        interrupted? (or (not ended?) (not pumped?)
                         (not= ::flow/ok (::flow/outcome closed)))
        egress-disposition (get-in rt [:streams :dao.stream.pipe/out :disposition])
        flow-complete? (= :complete (::flow/disposition egress-disposition))
        sink-fault (when (and sink (seq out)) (deliver! sink out))
        complete? (and (not interrupted?) flow-complete? drained? (nil? sink-fault))
        reason (cond
                 interrupted? :interrupted
                 (not flow-complete?) (::flow/reason egress-disposition)
                 (not drained?) :interrupted
                 sink-fault :sink-fault
                 :else nil)]
    {::flow/disposition (if complete? :complete :partial)
     ::flow/reason reason
     :out out
     ::flow/outcome (::flow/outcome closed)
     :runtime (:runtime closed)}))


(def ^:private copy-stage
  ;; A9 applies only to user-supplied unary functions.
  {:reducer true :result :control
   :fn (fn [state item] {::flow/state state ::flow/emit [item]})})


(defn- resolve-streams
  "Resolve keyword boundaries and insert copies between adjacent streams."
  [{:keys [input pipe streams sink] :as opts}]
  (when-not (and (list? pipe) (nil? (meta pipe)) (= '-> (first pipe)))
    (reject! ::invalid-pipe {:pipe pipe}))
  (let [stages (vec (rest pipe))
        end (peek stages)
        output? (and (nil? sink) (keyword? end))
        named-sink (when output? (get streams end))
        ;; Adjacent stages already share an anonymous log. Only adjacent
        ;; boundaries need a reducer to move records between them.
        steps (loop [forms (seq (if output? (pop stages) stages)) boundary? true acc []]
                (if forms
                  (let [stage (first forms)]
                    (if (keyword? stage)
                      (do
                        (when (contains? streams stage)
                          (reject! ::interior-stream {:stream stage}))
                        (recur (next forms) true (cond-> acc boundary? (conj copy-stage))))
                      (recur (next forms) false (conj acc stage))))
                  (cond-> acc boundary? (conj copy-stage))))]
    (cond-> (assoc opts :input (if (keyword? input) (or (get streams input) []) input)
                   :pipe (apply list '-> steps))
      (some? named-sink) (assoc :sink named-sink :collect nil))))


(defn evaluate
  "Execute a single linear pipe to settlement (the batch form).

   opts:
     :input   a finite collection (written then settled) or an owned finite
              readable (must reach :dao.stream/end within bounds; an infinite
              or live/blocked readable is refused as :partial :interrupted)
     :pipe    a stage-only list (list '-> stage*), one or more stages
              (unary functions, stateful positions, qualified symbols or stage maps)
     :streams optional boundary bindings. Undeclared names are anonymous.
              Supply {} to allow copy-only pipelines.
     :fns     qualified symbol to callable bindings for the pipe's stages
     :collect true, or :sink a caller writer — exactly one mode per call

   Answers {::flow/disposition :complete|:partial
            ::flow/reason      nil on :complete, else the flow reason or
                               :sink-fault / :interrupted
            :out              the single output stream's collected records
                               (provisional on :partial)
            ::flow/outcome    the close! outcome
            :runtime          post-teardown evidence, not resumable}.

   Invalid opts, a non-lowering pipe, or a failed boot throw ex-info; the
   caller's readable and sink are never closed."
  [{:keys [input pipe] :as opts}]
  (when (and (contains? opts :streams) (not (map? (:streams opts))))
    (reject! ::invalid-options {:options opts}))
  (when-not (contains? opts :input)
    (reject! ::invalid-input {:input nil}))
  (let [references? (or (contains? opts :streams) (keyword? input)
                        (and (list? pipe) (some keyword? (rest pipe))
                             (some (complement keyword?) (rest pipe))))
        {:keys [input pipe fns collect sink]} (if references? (resolve-streams opts) opts)]
    (when-not (stage-list? pipe)
      (reject! ::invalid-pipe {:pipe pipe}))
    (when-not (or (and (true? collect) (nil? sink))
                  (and (nil? collect) (some? sink) (stream/writer? sink)))
      (reject! ::invalid-output-mode {:collect collect :sink sink}))
    (when-not (or (stream/reader? input) (and (seqable? input) (not (string? input))))
      (reject! ::invalid-input {:input input}))
    (let [normalized (flow/normalize-live (surface pipe))]
      (when-not (= ::flow/ok (::flow/outcome normalized))
        (reject! ::invalid-pipe {:errors (:errors normalized)}))
      (let [settlement (memory-handle)
            lifecycle (memory-handle)]
        (try
          (let [booted (flow/boot! (:ir normalized)
                                   {:fns (merge fns (:fns normalized))
                                    :lifecycle lifecycle
                                    :transports {:dao.stream/memory-log (transport-caps)}
                                    :boundary-writers {:dao.stream.pipe/in
                                                       {:settlement-stream settlement}}})]
            (when-not (= ::flow/ok (::flow/outcome booted))
              (reject! ::boot-failed {:result booted}))
            (run-booted! booted settlement input sink))
          (finally
            (stream/close! lifecycle)
            (stream/close! settlement)))))))


#?(:clj
   (defmacro pipe
     "Run (pipe input stage*), optionally ending in :options opts.
      Bind dao.stream.pipe as flow to spell this flow/pipe.

        (pipe [1 2 3] inc #(* 2 %) :results)
        (pipe :in inc :out :options {:streams {:in source :out writer}})

      A leading map is data. Options accept only :streams and :fns maps.
      Declare only boundaries. Missing or nil input bindings start empty.
      An unnamed or undeclared output collects. A final writer can also
      be supplied directly. Interior keywords denote anonymous logs.

      Arguments are evaluated once in order at call time. Only evaluate
      invokes stage bodies, with its usual A9 semantics."
     [input & stages]
     (let [args (vec stages)
           options? (= :options (get args (- (count args) 2)))
           forms (if options? (pop (pop args)) args)]
       (when (some #{:options} forms)
         (throw (ex-info "Expected trailing :options opts" {:code ::invalid-options})))
       ;; Emit the same runtime capture on every target, including JVM AOT.
       `(let [input# ~input
              stages# [~@forms]
              opts# ~(if options? (peek args) {})
              end# (peek stages#)
              writer?# (stream/writer? end#)]
          (when-not (and (map? opts#) (every? #{:streams :fns} (keys opts#))
                         (map? (get opts# :streams {})) (map? (get opts# :fns {})))
            (throw (ex-info "Invalid pipe options" {:code ::invalid-options :options opts#})))
          (evaluate (merge {:input input#
                            :pipe (apply list '~'-> (if writer?# (pop stages#) stages#))
                            :streams (get opts# :streams {})
                            :fns (:fns opts#)}
                           (if writer?# {:sink end#} {:collect true})))))))
