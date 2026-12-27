(ns dao.stream.pipe
  "Finite linear pipelines built on DaoStream Flow."
  (:require
    [dao.stream :as stream]
    [dao.stream.flow :as flow]
    [dao.stream.literal :as literal]
    [dao.stream.memory-log :as log]
    [dao.stream.seq :as streams])
  #?(:cljs (:require-macros [dao.stream.pipe :refer [pipe]])))


(defn- callable?
  [value]
  (and (ifn? value)
       (not (or (coll? value) (keyword? value) (symbol? value)))))


(defn- attempt
  [f]
  (try (f)
       (catch #?(:cljd Object :clj Exception :default :default) _
         {:dao.stream/outcome :dao.stream/transport-error})))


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


(defn- reject-pipe!
  [code data]
  (throw (ex-info (str code) (assoc data :code code))))


(defn- memory-handle
  []
  (:dao.stream/handle (log/create! {:dao.stream/type :dao.stream/memory-log})))


#?(:clj
   (defmacro pipe
     "Capture positions once in caller order. Only evaluate runs the stages."
     [& positions]
     `(list '~'-> ~@positions)))


(defn stateful
  "Build an explicit control reducer with per-evaluation initial state."
  [reducer init]
  (when-not (callable? reducer) (reject-pipe! ::flow/invalid-pipe {}))
  {:fn reducer :reducer true :result :control :init init})


(defn- lower-stage
  "A9: consume control markers here, outside the unary function."
  [stage]
  (if (and (callable? stage) (not (::flow/reducer (meta stage))))
    {:reducer true :result :control
     :fn (fn [state item]
           (let [v (when-not (contains? #{:seal :complete} item) (stage item))]
             {::flow/state state ::flow/emit (if (some? v) [v] [])}))}
    stage))


(defn- internal-id
  [name]
  (keyword "dao.stream.flow.internal" name))


(defn- wire
  "Insert exactly one shared log between adjacent interpreters. Adjacent
   streams copy all values, including reducer control items."
  [source positions]
  (loop [path [source] xs (seq positions)]
    (if xs
      (let [x (first xs)
            stream? (keyword? (peek path))]
        (when-not (or (keyword? x) (callable? x) (map? x))
          (reject-pipe! ::flow/invalid-pipe {:position x}))
        (recur (cond-> path
                 (and stream? (keyword? x)) (conj {:fn identity})
                 (and (not stream?) (not (keyword? x))) (conj (internal-id (str "stream-" (count path))))
                 true (conj (lower-stage x)))
               (next xs)))
      path)))


(defn- handle?
  [x]
  (or (stream/reader? x) (stream/writer? x)
      (stream/descriptor? x) (stream/closable? x)))


(defn- creation-spec
  [value]
  (when (and (map? value) (= 1 (count value)) (contains? value ::literal/value))
    (let [spec (::literal/value value)]
      (when-not (and (literal/stream-literal? value)
                     (= :creation-spec (literal/classify value))
                     (= log/transport-type (:dao.stream/type spec))
                     (= :complete (get spec ::flow/retention :complete)))
        (reject-pipe! ::flow/invalid-pipe {}))
      spec)))


(defn- declaration
  [id binding boundary]
  (let [spec (or binding {:dao.stream/type log/transport-type})]
    (when (and (contains? spec ::flow/boundary) (not= boundary (::flow/boundary spec)))
      (reject-pipe! ::flow/invalid-boundary {:stream id}))
    (literal/stream-literal (cond-> spec boundary (assoc ::flow/boundary boundary)))))


(defn- surface
  [path bindings]
  {::flow/version 1
   :streams (into {} (for [id (take-nth 2 path)]
                       [id (declaration id (get bindings id)
                                        (cond (= id (first path)) :ingress
                                              (= id (peek path)) :egress))]))
   :interpreters [(apply list '-> (map #(if (keyword? %) (literal/stream-literal %) %) path))]})


(def ^:private pipe-transports
  {log/transport-type
   {:clean-failure? true :durable-identity? false
    :immediately-readable? true :requires-remote-evidence? false
    :retention-classes #{:complete} :dao.stream/create log/create!}})


(defn- deliver!
  [sink records]
  (every? (fn [item]
            (loop [remaining 64]
              (let [result (attempt #(stream/append! sink item))
                    outcome (:dao.stream/outcome result)]
                (cond
                  (= :dao.stream/ok outcome) true
                  (and (> remaining 1)
                       (#{:dao.stream/full :dao.stream/refused} outcome)
                       (true? (:dao.stream/retry? result))) (recur (dec remaining))
                  :else false))))
          records))


(defn- publish-input!
  [settlement source writer values]
  (let [fault (cond
                (not (vector? values)) {:code ::flow/input-exhausted}
                (not (every? (fn [value]
                              (= :dao.stream/ok
                                 (:dao.stream/outcome (attempt #(stream/append! writer value)))))
                            values))
                {:code ::flow/input-write-failed})]
    (streams/signal! settlement source writer fault)))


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
  "Realize caller input before publishing any prefix, including lazy
   collections. From-seq A10 type refusals (::streams/string-input, ::streams/not-seqable)
   propagate as explicit refusals — invalid ingress must not silently become
   a :partial :interrupted run (A10)."
  [input]
  (try
    (if (stream/reader? input)
      (drain-input! input max-drain-reads)
      (drain-input! (streams/from-seq input) nil))
    (catch #?(:cljd Object :clj Exception :default :default) e
      (let [code (some-> (ex-data e) :code)]
        (if (#{::streams/string-input ::streams/not-seqable} code)
          (throw e)
          nil)))))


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
  [runtime step-fn]
  (loop [rt runtime steps max-pump-steps]
    (let [result (attempt #(step-fn rt))]
      (cond
        (nil? (:runtime result)) [rt false]

        (and (settled? (:runtime result)) (not (:busy? result)))
        [(:runtime result) true]

        (<= steps 1) [(:runtime result) false]

        :else (recur (:runtime result) (dec steps))))))


(defn- close-flow!
  [runtime]
  (loop [rt runtime attempts max-close-attempts notes []]
    (let [result (flow/close! rt)
          notes (into notes (:diagnostics result))]
      (if (and (= ::flow/pending (::flow/outcome result)) (> attempts 1))
        (recur (:runtime result) (dec attempts) notes)
        (assoc result :diagnostics notes)))))


(defn- observe
  "Owned memory logs retain their complete history through close. A pending
   close can leave an open tail, so stop at blocked as well as end."
  [handle]
  (let [minted (attempt #(stream/cursor handle :dao.stream/oldest))]
    (loop [cursor (:dao.stream/cursor minted) out []]
      (if (nil? cursor)
        {:records out :failed? true}
        (let [r (attempt #(stream/next handle cursor))]
          (case (:dao.stream/outcome r)
            :dao.stream/ok (recur (:dao.stream/cursor r) (conj out (:dao.stream/value r)))
            :dao.stream/end {:records out}
            :dao.stream/blocked {:records out :open? true}
            {:records out :failed? true}))))))


(defn- batch-result
  [rt closed pumped? values ids target sink]
  (let [pending? (= ::flow/pending (::flow/outcome closed))
        runtime (:runtime closed rt)
        observations (into {} (for [[name id] ids]
                                [name (observe (get-in runtime [:streams id :handle]))]))
        records (into {} (for [[name observation] observations]
                           [name (:records observation)]))
        ;; Lifecycle includes dispositions published during the last close!
        ;; turn, even when v1 returns ::flow/ok without a successor runtime.
        lifecycle (observe (:lifecycle runtime))
        reasons (into (set (map ::flow/reason (:records lifecycle)))
                      (map #(get-in % [:disposition ::flow/reason]))
                      (vals (:streams runtime)))
        failed? (or (:failed? lifecycle) (some :failed? (vals observations)))
        reason (cond
                 (= ::gap values) :producer-fault
                 (not (vector? values)) :interrupted
                 (or failed? (seq (:diagnostics closed)) (contains? reasons :producer-fault)) :producer-fault
                 (contains? reasons :evicted) :evicted
                 (or pending? (not pumped?) (some :open? (vals observations))
                     (contains? reasons :interrupted)) :interrupted
                 (contains? reasons :upstream-warning) :upstream-warning)
        sink-failed? (and sink (not pending?) (not failed?)
                          (not (:open? (observations target)))
                          (not (deliver! sink (records target))))
        reason (if sink-failed? :sink-fault reason)]
    (cond-> (assoc records :runtime runtime ::flow/disposition (if reason :partial :complete))
      reason (assoc ::flow/reason reason)
      pending? (assoc ::flow/outcome ::flow/pending))))


(defn- run-booted!
  [booted settlement source ids target sink input step-fn]
  (let [runtime (:runtime booted)
        writer (get-in booted [:boundary source :writer])
        reader (get-in booted [:boundary (ids target) :reader])
        values (read-input! input)
        [rt pumped?] (try
                       (publish-input! settlement source writer values)
                       (pump runtime step-fn)
                       (catch #?(:cljd Object :clj Exception :default :default) _
                         [runtime false])
                       (finally (stream/close! reader)))
        closed (close-flow! rt)]
    (batch-result rt closed pumped? values ids target sink)))


(defn- same-stream?
  [reader writer]
  (or (identical? reader writer)
      (and (stream/descriptor? reader) (stream/descriptor? writer)
           (let [id (:dao.stream/identity (stream/descriptor reader))]
             (and (some? id) (= id (:dao.stream/identity (stream/descriptor writer))))))))


(defn- pipe-plan
  [streams [_ head & positions]]
  (let [last-pos (last positions)
        direct? (stream/writer? last-pos)
        target (if (keyword? last-pos) last-pos :results)
        positions (cond
                    direct? (conj (pop (vec positions)) target)
                    (keyword? last-pos) positions
                    :else (conj (vec positions) target))
        names (filterv keyword? (cons head positions))
        ids (zipmap names (map-indexed (fn [index _] (internal-id (str "named-" index))) names))
        source (if (keyword? head) (ids head) (internal-id "stream-0"))]
    (when (or (not= (count names) (count ids))
              (some #(or (= :runtime %)
                         (contains? #{"dao.stream.flow" "dao.stream.flow.local"
                                      "dao.stream.flow.internal" "dao.stream.pipe"}
                                    (namespace %))) names)
              (and direct? (contains? streams target))
              (some handle? positions))
      (reject-pipe! ::flow/invalid-pipe {}))
    (let [streams (if direct? (assoc streams target last-pos) streams)
          bindings (into {}
                         (for [[name value] (select-keys streams names)
                               :let [id (ids name)
                                     spec (when-not (handle? value) (creation-spec value))]]
                           (do
                             (when-not (or spec (= id source)
                                           (and (= name target) (stream/writer? value)))
                               (reject-pipe! ::flow/invalid-pipe {:stream name}))
                             [id spec])))
          input (if (keyword? head) (when-not (bindings source) (get streams head)) head)
          sink (when (stream/writer? (get streams target)) (get streams target))
          path (wire source (map #(if (keyword? %) (ids %) %) positions))]
      (cond
        (stream/reader? input)
        (when (and sink (same-stream? input sink))
          (reject-pipe! ::flow/invalid-pipe {}))
        (handle? input) (reject-pipe! ::flow/invalid-handle {})
        :else (streams/validate-input! input))
      (let [normalized (flow/normalize-live (surface path bindings))]
        (when-not (= ::flow/ok (::flow/outcome normalized))
          (reject-pipe! ::flow/invalid-pipe {:errors (:errors normalized)}))
        (assoc normalized :source source :ids ids :input input :target target :sink sink)))))


(defn evaluate
  "Evaluate finite data or an ended reader. Named vectors retain observed
   prefixes on partial. Final writers receive a provisional copy after settlement.
   On ::flow/pending resume flow/close! with :runtime and release ::flow/controls after ::flow/ok."
  ([expr] (evaluate {} expr))
  ([{:keys [streams boot-fn step-fn] :as opts} expr]
   (when-not (and (map? opts) (every? #{:streams :boot-fn :step-fn} (keys opts))
                  (or (nil? streams) (map? streams))
                  (list? expr) (= '-> (first expr)) (<= 3 (count expr)))
     (reject-pipe! ::flow/invalid-pipe {}))
   (let [{:keys [ir fns source ids input target sink]} (pipe-plan streams expr)
         settlement (memory-handle)
         lifecycle (memory-handle)
         controls [lifecycle settlement]
         pending? (atom false)]
     (try
       (let [booted ((or boot-fn flow/boot!)
                     ir {:fns fns :lifecycle lifecycle
                         :transports pipe-transports
                         :boundary-writers {source {:settlement-stream settlement}}})]
         (when-not (= ::flow/ok (::flow/outcome booted))
           (reject-pipe! ::flow/boot-failed {:result booted}))
         (let [result (run-booted! booted settlement source ids target sink input (or step-fn flow/step!))]
           (if (= ::flow/pending (::flow/outcome result))
             (do (reset! pending? true) (assoc result ::flow/controls controls))
             result)))
       (finally
         (when-not @pending?
           (doseq [control controls] (stream/close! control))))))))
