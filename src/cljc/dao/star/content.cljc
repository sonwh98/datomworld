(ns dao.star.content
  "Gate 3 content service. The assembly serializes service, mirror and binding
   operations and supplies the lease and attributed history watermarks."
  (:require [dao.jing :as jing]
            [dao.jing.content :as content]
            [dao.jing.content.step :as client]
            [dao.star.facts :as facts]
            [dao.stream :as stream]
            [dao.stream.middleware :as middleware]
            [dao.stream.ringbuffer :as ring]
            #?@(:cljd [["dart:math" :as dart-math]
                       ["dart:typed_data" :as dart-td]])))


(defn- ring!
  [capacity]
  (or (:dao.stream/handle
        (ring/create! {:dao.stream/type ring/transport-type
                       ring/capacity-key capacity}))
      (throw (ex-info "Invalid stream capacity" {:capacity capacity}))))


(defn decision-medium
  "Allocate the private, evict-oldest authorization medium."
  []
  (ring! 1))


(defn- manifest-images
  [store address]
  (when-let [bytes ((:get-bytes-fn store) address nil)]
    (try
      (let [manifest (jing/segment-value address bytes)]
        (filter jing/segment-address?
                (cons (:yin.module/tree manifest)
                      (vals (:yin.module/derivations manifest)))))
      (catch #?(:cljd Object :clj Exception :cljs :default) _ nil))))


(defn publish-index!
  "Replay a dense attributed history from position zero through position
   (exclusive). Each row has :position, :lineage (trusted attribution) and
   :value. An incomplete replay publishes a denying snapshot."
  [decision store position history]
  (let [index (when (and (nat-int? position)
                         (= position (count history))
                         (every? true? (map = (range position)
                                            (map :position history))))
                (reduce (fn [index {:keys [lineage value]}]
                          (let [channel (:dao.stream.remote/channel value)
                                generation (:dao.star/generation value)
                                digest (:dao.star/credential-digest value)]
                            (cond-> (update index :addresses facts/export-index-step
                                            lineage value #(manifest-images store %))
                              (and (= lineage (:dao.star/lineage value))
                                   channel (pos-int? generation) (string? digest)
                                   (> generation (get-in index [:bindings lineage :generation] 0)))
                              (assoc-in [:bindings lineage]
                                        {:channel channel :generation generation :digest digest}))))
                        {:addresses {} :bindings {}} history))]
    (stream/append! decision (assoc index :position position))))


(defn visible?
  "True when the gate's snapshot covers the export and admits the address.
   required-position is the current exclusive session-history watermark."
  [snapshot required-position lineage address]
  (and (nat-int? required-position)
       (= required-position (:position snapshot))
       (contains? (get-in snapshot [:addresses lineage]) address)))


(defn- identity-of
  [h]
  (:dao.stream/identity (stream/descriptor h)))


(defn- get-request?
  [v]
  (and (map? v)
       (= #{:jing/request :jing/get} (set (keys v)))
       (some? (:jing/request v))
       (jing/segment-address? (:jing/get v))))


(def ^:private gets-only
  {:dao.stream.middleware/in (fn [_ req] req)
   :dao.stream.middleware/out
   (fn [_ _ outcome]
     (if (and (= :dao.stream/ok (:dao.stream/outcome outcome))
              (contains? outcome :dao.stream/value)
              (not (get-request? (:dao.stream/value outcome))))
       (assoc outcome :dao.stream/value nil)
       outcome))})


(defn- secure-credential
  []
  (jing/bytes->base64
    #?(:cljd (let [rng (dart-math/Random.secure)
                   bytes (dart-td/Uint8List 32)]
               (dotimes [i 32]
                 (aset bytes i (.nextInt rng 256)))
               bytes)
       :clj (let [bytes (byte-array 32)]
              (.nextBytes (java.security.SecureRandom.) bytes)
              bytes)
       :cljs (.getRandomValues
               (or (.-crypto js/globalThis)
                   (.-webcrypto (js/require "node:crypto")))
               (js/Uint8Array. 32)))))


(defn- issue!
  [binding channel]
  (let [secret (secure-credential)]
    (swap! binding (fn [old]
                     {:generation (inc (:generation old 0))
                      :expected-channel channel
                      :digest (jing/sha256 secret)}))
    secret))


(defn- live-gate
  [decision verify]
  (middleware/gate {:dao.stream.middleware/decision decision
                    :dao.stream.middleware/verify verify}))


(defn open!
  "Allocate a lineage service. live? reads the lineage lease, position reads
   the current exclusive history watermark, and private-facts is a writer
   owned by the session. Return the bootstrap credential separately from all
   descriptors. Capacity must cover the maximum outstanding batch; the
   channel assembly sizes transport frames for the Base64 answer envelope.
   Feed recorded private binding facts back through publish-index! before
   serving the newly bound channel. Call rotate! only after authenticating
   the replacement and deliver its result privately on that channel. Remove
   the identities returned by reclaim! from the mirror table on lease lapse."
  [{:keys [lineage store live? position decision private-facts capacity]}]
  (let [requests (ring! capacity)
        service-requests (middleware/wrap requests [gets-only])
        answers (ring! capacity)
        acknowledgments (ring! 1)
        binding (atom {})
        read-store (assoc store
                          :put-bytes-fn (fn [& _]
                                          (throw (ex-info "Write reached the read-only service" {})))
                          :get-bytes-fn (fn [address missing]
                                          (or ((:get-bytes-fn store) address nil) missing)))
        cursor (volatile! (:dao.stream/cursor (stream/cursor requests :dao.stream/oldest)))
        allowed? (fn [snapshot ctx req]
                   (let [{:keys [channel] :as current} @binding]
                     (and (live?) channel
                          (= current (get-in snapshot [:bindings lineage]))
                          (nil? ((middleware/channel-allow-list #{channel})
                                 nil ctx req)))))
        request-gate (live-gate
                       decision
                       (fn [snapshot ctx req]
                         (let [[v] (:dao.stream.remote/args req)]
                           (when-not (and (allowed? snapshot ctx req)
                                          (= :dao.stream/append! (:dao.stream.remote/op req))
                                          (get-request? v)
                                          (visible? snapshot (position) lineage (:jing/get v)))
                             :dao.star/unauthorized))))
        answer-gate (live-gate
                      decision
                      (fn [snapshot ctx req]
                        (when-not (and (allowed? snapshot ctx req)
                                       (= (position) (:position snapshot))
                                       (map? (:addresses snapshot))
                                       (#{:dao.stream/cursor :dao.stream/next}
                                        (:dao.stream.remote/op req)))
                          :dao.star/unauthorized)))
        bind-middleware
        {:dao.stream.middleware/in
         (fn [ctx req]
           (let [{:keys [digest generation expected-channel]} @binding
                 channel (:dao.stream.remote/channel ctx)
                 [secret] (:dao.stream.remote/args req)
                 fact {:dao.star/lineage lineage
                       :dao.stream.remote/channel channel
                       :dao.star/credential-digest digest
                       :dao.star/generation generation}]
             (if (and (live?) (= :dao.stream/append! (:dao.stream.remote/op req))
                      (some? channel) (or (nil? expected-channel) (= expected-channel channel))
                      (nil? (:channel @binding)) digest (string? secret) (= 44 (count secret))
                      (= digest (jing/sha256 secret))
                      (= :dao.stream/ok (:dao.stream/outcome (stream/append! private-facts fact))))
               (do (reset! binding {:generation generation :channel channel :digest digest})
                   (assoc req :dao.stream.remote/args [:dao.star/bound]))
               {:dao.stream/outcome :dao.stream/refused
                :dao.stream.middleware/reason :dao.star/unauthorized})))
         :dao.stream.middleware/out (fn [_ _ outcome] outcome)}
        entries {(identity-of requests)
                 {:handle (middleware/wrap requests [request-gate]) :surface #{:writer}}
                 (identity-of answers)
                 {:handle (middleware/wrap answers [answer-gate]) :surface #{:reader}}
                 (identity-of acknowledgments)
                 {:handle (middleware/wrap acknowledgments [bind-middleware]) :surface #{:writer}}}]
    {:entries entries
     :requests (identity-of requests)
     :answers (identity-of answers)
     :binding (identity-of acknowledgments)
     :binding-acknowledgments acknowledgments
     :bootstrap-credential (issue! binding nil)
     :rotate! (fn [channel]
                (when (and (live?) (some? channel)
                           (not= channel (:expected-channel @binding))
                           (not= channel (:channel @binding)))
                  (issue! binding channel)))
     :revoke! (fn [] (swap! binding select-keys [:generation]))
     :serve! (fn [budget]
               (when (live?)
                 (vswap! cursor
                         #(content/serve-step read-store service-requests % answers budget))))
     :reclaim! (fn []
                 (swap! binding select-keys [:generation])
                 (doseq [h [requests answers acknowledgments]]
                   (stream/close! h))
                 (keys entries))}))


(defn coordinate
  "Build the public coordinate over the supplied channel descriptor."
  [service channel]
  (let [descriptor (fn [identity]
                     {:dao.stream/type :dao.stream/remote
                      :dao.stream/identity identity
                      :dao.stream/channel channel})]
    {:dao.jing/type :dao.jing/remote
     :dao.jing/requests (descriptor (:requests service))
     :dao.jing/answers (descriptor (:answers service))}))


(defn track-appends
  "Wrap the outbound channel writer before attaching. owned? selects the
   content request entry. On accepted sends remember the transport id for r."
  [writer owned? record!]
  (reify
    stream/IDaoStreamDescriptor
    (descriptor [_] (stream/descriptor writer))


    stream/IDaoStreamWriter

    (append!
      [_ wire]
      (let [result (stream/append! writer wire)
            [v] (:dao.stream.remote/args wire)]
        (when (and (= :dao.stream/ok (:dao.stream/outcome result))
                   (= :dao.stream/append! (:dao.stream.remote/op wire))
                   (owned? (:dao.stream/identity wire))
                   (get-request? v))
          (record! (:jing/request v) (:dao.stream.remote/id wire)))
        result))))


(defn fetch-state
  "Set up a single-attempt fetch. Install the events cursor before sending.
   To retry, pass the completed attempt's state to retain its read positions."
  ([state]
   (let [{:keys [requests answers cursor]} (:client state)]
     (-> state
         (dissoc :id :finished?)
         (assoc :client (client/client-state requests answers cursor)))))
  ([requests answers events]
   (let [observed (volatile! nil)
         reader (reify
                  stream/IDaoStreamDescriptor
                  (descriptor [_] (stream/descriptor answers))


                  stream/IDaoStreamReader

                  (cursor [_ anchor] (stream/cursor answers anchor))

                  (next
                    [_ cursor]
                    (let [r (stream/next answers cursor)]
                      (when (or (= :dao.stream/ok (:dao.stream/outcome r))
                                (:dao.stream.remote/reason r))
                        (vswap! observed conj r))
                      r)))]
     {:answers answers
      :observed observed
      :client (client/client-state requests reader :dao.stream/newest)
      :events events
      :event-cursor (:dao.stream/cursor (stream/cursor events :dao.stream/newest))})))


(defn- source-event
  [state wire-id budget]
  (loop [state state, left budget]
    (if (pos? left)
      (let [r (stream/next (:events state) (:event-cursor state))
            state (cond-> state
                    (:dao.stream/cursor r) (assoc :event-cursor (:dao.stream/cursor r)))
            v (:dao.stream/value r)]
        (case (:dao.stream/outcome r)
          :dao.stream/ok (if (and (some? wire-id) (= wire-id (:dao.stream.remote/id v)))
                           [state v]
                           (recur state (dec left)))
          :dao.stream/gap [state {:dao.stream/outcome :dao.stream/gap}]
          [state nil]))
      [state nil])))


(defn fetch-step
  "Advance one get attempt with a bounded poll. wire-id-for reads the mapping
   recorded by track-appends. now/deadline are assembly clock samples. A
   completion carrying :retry may be reissued via fetch-state with a fresh
   id and the completed state after draining transport. Remove the id mapping on completion. A
   cursor-establishment failure has a local id and sends no wire get."
  [state address wire-id-for budget now deadline]
  (if (:finished? state)
    {:state state}
    (let [{:keys [client id]} state
          mint (when-not id
                 (if (= :dao.stream/newest (:cursor client))
                   (stream/cursor (:answers state) :dao.stream/newest)
                   {:dao.stream/outcome :dao.stream/ok
                    :dao.stream/cursor (:cursor client)}))
          issued (when (= :dao.stream/ok (:dao.stream/outcome mint))
                   (client/request-get (assoc client :cursor (:dao.stream/cursor mint)) address))
          id (or id (:id issued))
          _ (vreset! (:observed state) [])
          stepped (when id (client/step (or (:state issued) client) budget))
          state (cond-> (assoc state :id id)
                  stepped (assoc :client (:state stepped)))
          [state event] (source-event state (when id (wire-id-for id)) budget)
          completion (first (:completions stepped))
          observations @(:observed state)
          answer (some (fn [r]
                         (let [value (:dao.stream/value r)]
                           (when (= id (:jing/request value)) value)))
                       observations)
          reason (or (some :dao.stream.remote/reason observations)
                     (:dao.stream.remote/error event)
                     (:dao.stream.remote/reason mint)
                     (:dao.stream.remote/reason event))
          outcome (cond
                    reason {:lost reason}
                    (#{:dao.stream/refused :dao.stream/closed} (:dao.stream/outcome event))
                    {:lost (:dao.stream/outcome event)}
                    (and mint
                         (not (#{:dao.stream/ok :dao.stream/blocked} (:dao.stream/outcome mint)))
                         (not (:dao.stream/retry? mint)))
                    {:lost (:dao.stream/outcome mint)}
                    (#{:dao.stream/full :dao.stream/gap} (:dao.stream/outcome event))
                    {:retry (:dao.stream/outcome event)}
                    (= :dao.stream/gap (:lost completion)) {:retry :dao.stream/gap}
                    completion (cond-> completion
                                 (:found? completion)
                                 (assoc :bytes (jing/base64->bytes (:jing/bytes answer)))
                                 (= client/integrity-failure-code (get-in completion [:error :code]))
                                 (assoc :diagnostic {:dao.star/error :invalid-content
                                                     :dao.star/address address}))
                    (>= now deadline) {:retry :deadline})]
      (if outcome
        {:state (assoc state :finished? true)
         :completion (assoc outcome :id (or id (str (random-uuid))))}
        {:state state}))))
