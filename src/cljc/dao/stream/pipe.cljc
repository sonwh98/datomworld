(ns dao.stream.pipe
  "A11 linear batch pipes. Alias this namespace as flow for pipe and evaluate.
   The v1 engine owns scheduling, pending publications and settlement."
  (:require
    [dao.stream :as stream]
    [dao.stream.flow :as flow]
    [dao.stream.literal :as literal]
    [dao.stream.memory-log :as log]
    [dao.stream.ringbuffer :as ring]
    [dao.stream.seq :as streams]))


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


(defn- reject!
  [code data]
  (throw (ex-info (str code) (assoc data :code code))))


(defn- memory-handle
  []
  (:dao.stream/handle (log/create! {:dao.stream/type :dao.stream/memory-log})))


#?(:clj
   (defmacro pipe
     "Build an inert expression. Closed interpreter forms capture their values
      at macro expansion on the JVM. Locals and cross-compiled forms construct
      values on the target. Only evaluate pumps the pipe."
     [& positions]
     (let [target? (or (:ns &env) (:nses &env) *compile-files*)
           capture (fn [form]
                     (if (or target? (keyword? form)
                             (some #(contains? &env %) (tree-seq coll? seq form)))
                       form
                       ;; Arbitrary closures cannot be embedded in JVM bytecode.
                       (let [sym (with-meta (gensym "pipe_stage__") {:private true})]
                         (intern *ns* sym (eval form))
                         sym)))]
       `(list '~'-> ~@(take 1 positions) ~@(mapv capture (rest positions))))))


(defn- lower-stage
  "A9: consume control markers here, outside the unary function."
  [stage]
  (if (and (fn? stage) (not (::flow/reducer (meta stage))))
    {:reducer true :result :control
     :fn (fn [state item]
           (let [v (when-not (contains? #{:seal :complete} item) (stage item))]
             {::flow/state state ::flow/emit (if (some? v) [v] [])}))}
    stage))


(defn- anonymous-id
  []
  (keyword "dao.stream.pipe" (str (gensym "stream"))))


(defn- wire
  "Insert exactly one shared log between adjacent interpreters. Adjacent
   streams copy all values, including reducer control items."
  [source positions]
  (loop [path [source] xs (seq positions)]
    (if xs
      (let [x (first xs)
            stream? (keyword? (peek path))]
        (when-not (or (keyword? x) (fn? x) (map? x))
          (reject! ::invalid-pipe {:position x}))
        (recur (cond-> path
                 (and stream? (keyword? x)) (conj {:fn identity})
                 (and (not stream?) (not (keyword? x))) (conj (anonymous-id))
                 true (conj (lower-stage x)))
               (next xs)))
      (cond
        (= 1 (count path)) (conj path {:fn identity} (anonymous-id))
        (keyword? (peek path)) path
        :else (conj path (anonymous-id))))))


(defn- spec?
  [x]
  (and (map? x) (contains? x :dao.stream/type)))


(defn- declaration
  [id binding boundary]
  (let [spec (cond
               (spec? binding) (dissoc binding ::borrowed)
               (and (not= :ingress boundary) (stream/writer? binding))
               {:dao.stream/type log/transport-type ::borrowed id}
               :else {:dao.stream/type log/transport-type})]
    (when (and (contains? spec ::flow/boundary) (not= boundary (::flow/boundary spec)))
      (reject! ::invalid-boundary {:stream id}))
    (literal/stream-literal (cond-> spec boundary (assoc ::flow/boundary boundary)))))


(defn- surface
  [path bindings]
  {::flow/version 1
   :streams (into {} (for [id (take-nth 2 path)]
                       [id (declaration id (get bindings id)
                                        (cond (= id (first path)) :ingress
                                              (= id (peek path)) :egress))]))
   :interpreters [(apply list '-> (map #(if (keyword? %) (literal/stream-literal %) %) path))]})


(defn- borrow
  "Expose a caller-owned log without its close capability. Flow records
   its tail cursor at settlement and leaves the owner open."
  [handle]
  (when-not (and (stream/reader? handle) (stream/writer? handle) (stream/descriptor? handle))
    (reject! ::invalid-handle {}))
  {:dao.stream/outcome :dao.stream/ok
   :dao.stream/handle
   (reify
     stream/IDaoStreamDescriptor
     (descriptor [_] (stream/descriptor handle))


     stream/IDaoStreamReader

     (cursor [_ anchor] (stream/cursor handle anchor))

     (next [_ cursor] (stream/next handle cursor))


     stream/IDaoStreamWriter

     (append! [_ value] (stream/append! handle value)))})


(defn- transports
  [bindings]
  (let [caps {:clean-failure? true :durable-identity? false
              :immediately-readable? true :requires-remote-evidence? false}]
    {log/transport-type
     (assoc caps :retention-classes #{:complete}
            :dao.stream/create (fn [spec]
                                 (if-let [id (::borrowed spec)]
                                   (borrow (get bindings id))
                                   (log/create! spec))))
     ring/transport-type
     (assoc caps :retention-classes #{:evicting-snapshot :evicting-command-with-reconcile}
            :dao.stream/create ring/create!)}))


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
              :dao.stream/gap ::gap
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


(defn- close-flow!
  [runtime]
  (loop [rt runtime attempts max-close-attempts]
    (let [result (flow/close! rt)]
      (cond
        (= ::flow/ok (::flow/outcome result)) result
        (<= attempts 1) result
        :else (recur (:runtime result) (dec attempts))))))


(defn- observe
  "Read from the boot cursor through the settled tail, including borrowed logs."
  [{:keys [handle disposition]} cursor]
  (let [tail (::flow/tail-cursor disposition)]
    (loop [cursor cursor out []]
      (cond
        (nil? cursor) nil
        (= cursor tail) out
        :else
        (let [r (stream/next handle cursor)]
          (when (stream/valid-outcome? :next r)
            (case (:dao.stream/outcome r)
              :dao.stream/ok (recur (:dao.stream/cursor r) (conj out (:dao.stream/value r)))
              :dao.stream/end (when-not tail out)
              nil)))))))


(defn- run-booted!
  [booted settlement source target ids input]
  (let [runtime (:runtime booted)
        writer (get-in booted [:boundary source :writer])
        reader (get-in booted [:boundary target :reader])
        cursors (into {} (for [id (vals ids)]
                           [id (:dao.stream/cursor
                                 (stream/cursor (get-in runtime [:streams id :handle])
                                                :dao.stream/oldest))]))
        values (read-input! input)
        ready? (vector? values)]
    (when ready? (write-collection! writer values))
    (streams/signal! settlement source writer (when-not ready? {:code ::input-exhausted}))
    (let [[rt pumped?] (pump runtime)
          fault (some #(-> % :disposition ::flow/reason) (vals (:streams rt)))
          records (try
                    (when (and ready? pumped? (nil? fault))
                      (into {} (for [[name id] ids]
                                 [name (observe (get-in rt [:streams id]) (cursors id))])))
                    (catch #?(:cljd Object :clj Exception :default :default) _ nil)
                    (finally (stream/close! reader)))
          closed (close-flow! rt)
          reason (cond
                   (= ::gap values) :producer-fault
                   (not ready?) :interrupted
                   fault fault
                   (not (and pumped? (= ::flow/ok (::flow/outcome closed)))) :interrupted
                   (or (nil? records) (some nil? (vals records))) :producer-fault)]
      (if reason
        (assoc (zipmap (keys ids) (repeat [])) ::flow/disposition :partial ::flow/reason reason)
        (assoc records ::flow/disposition :complete)))))


(defn- bind-stream
  [id source value]
  ;; Seqables are settled even at a downstream position. A producer that
  ;; tries to append to such a binding sees the normal closed-log fault.
  (if (or (= id source) (spec? value) (stream/writer? value))
    value
    (streams/from-seq value)))


(defn evaluate
  "Run a pipe expression to settlement. Bind the source to finite seqable
   data or an ended reader. Stream names can also select creation specs or
   writable logs. Unbound streams default to memory logs. Only named streams
   appear in the result and all their vectors are empty on partial."
  ([expr] (evaluate {} expr))
  ([{:keys [streams] :as opts} expr]
   (when-not (and (map? opts) (every? #{:streams} (keys opts))
                  (or (nil? streams) (map? streams))
                  (list? expr) (= '-> (first expr)))
     (reject! ::invalid-pipe {}))
   (let [[_ head & positions] expr
         input (if (keyword? head) (get streams head) head)
         names (filterv keyword? (rest expr))
         ids (zipmap names (repeatedly anonymous-id))
         source (if (keyword? head) (ids head) (anonymous-id))
         path (wire source (map #(get ids % %) positions))
         bindings (into {} (for [[k v] (select-keys streams names)
                                 :let [id (ids k)]]
                             [id (bind-stream id source v)]))
         normalized (flow/normalize-live (surface path bindings))]
     (when-not (and (not-any? #{::flow/disposition ::flow/reason} names)
                    (= (count names) (count (distinct names)))
                    (= ::flow/ok (::flow/outcome normalized)))
       (reject! ::invalid-pipe {:errors (:errors normalized)}))
     (let [settlement (memory-handle)
           lifecycle (memory-handle)]
       (try
         (let [booted (flow/boot! (:ir normalized)
                                  {:fns (:fns normalized)
                                   :lifecycle lifecycle
                                   :transports (transports bindings)
                                   :boundary-writers {source {:settlement-stream settlement}}})]
           (when-not (= ::flow/ok (::flow/outcome booted))
             (reject! ::boot-failed {:result booted}))
           (run-booted! booted settlement source (peek path) ids
                        (when-not (and (keyword? head) (spec? input)) input)))
         (finally
           (stream/close! lifecycle)
           (stream/close! settlement)))))))
