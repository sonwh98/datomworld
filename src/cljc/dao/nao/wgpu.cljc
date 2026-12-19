(ns dao.nao.wgpu
  "Host-local GPU stream composition.

   Default :local/wgpu-facts admission is evict-oldest with at most 64 entries,
   524288 retained payload bytes, 131072 bytes per fact and 4096 bytes per
   diagnostic. Sizes are canonical CBOR bytes, including the fact envelope.
   An override declares :max-fact-bytes and :max-diagnostic-bytes using the
   same units. The caller owns that stream's retention and any rotation."
  (:require [dao.host.bytes :as bytes]
            [dao.jing :as jing]
            [dao.nao.wgpu.mock :as mock]
            [dao.nao.wgpu.word :as word]
            [dao.stream :as stream]))

(def ^:private default-admission
  {:retention :evict-oldest
   :max-entries 64
   :max-retained-bytes 524288
   :max-fact-bytes 131072
   :max-diagnostic-bytes 4096})

;; Fixed fields in a mock fact fit within this reserve. The remaining bytes
;; cover either padded Base64 or the variable correlation fields.
(def ^:private envelope-bytes 512)

(defn- payload-bytes [value]
  (try
    (bytes/length (jing/canonical-bytes value))
    (catch #?(:cljd Object :cljs :default :default Exception) _ nil)))

(defn- ok? [result]
  (= :dao.stream/ok (:dao.stream/outcome result)))

(defn- bounded-natural? [value]
  (and (integer? value) (<= 0 value 9007199254740991)))

(defn- valid-facts? [facts]
  (and (map? facts)
       (let [{:keys [reader writer admission]} facts]
         (and (stream/reader? reader)
              (stream/writer? writer)
              (map? admission)
              (let [{:keys [max-fact-bytes max-diagnostic-bytes]} admission]
                (and (bounded-natural? max-fact-bytes)
                     (bounded-natural? max-diagnostic-bytes)
                     (<= envelope-bytes max-fact-bytes)
                     (<= 1 max-diagnostic-bytes max-fact-bytes)))))))

(defn- valid-budgets? [budgets]
  (and (map? budgets)
       (every? (fn [[k n]]
                 (case k
                   (:device-bytes :readback-bytes) (or (word/pair? n) (bounded-natural? n))
                   (:max-in-flight :max-resources) (and (word/u32? n) (pos? n))
                   false))
               budgets)))

(defn- valid-selection?
  [{:keys [backend surfaces surface] :as selection}]
  (and (#{:mock :webgpu :wgpu-rs :headless} backend)
       (every? (fn [[k v]]
                 (case k
                   :backend true
                   :power (#{:high-performance :low-power} v)
                   :surface (keyword? v)
                   :surfaces (and (map? v) (every? keyword? (keys v))
                                  (every? some? (vals v)))
                   :features (and (set? v) (every? keyword? v))
                   :limits (and (map? v) (every? keyword? (keys v))
                                (every? bounded-natural? (vals v)))
                   :facts (valid-facts? v)
                   :imports (map? v)
                   :budgets (valid-budgets? v)
                   false))
               selection)
       (if (= :headless backend)
         (and (nil? surface) (empty? surfaces))
         (or (nil? surface) (contains? surfaces surface)))))

(defn- retain
  [{:keys [first tail entries retained-bytes] :as state} fact size]
  (let [{:keys [max-entries max-retained-bytes]} default-admission
        tail (inc tail)]
    (loop [first first entries (assoc entries (dec tail) [fact size])
           retained-bytes (+ retained-bytes size)]
      (if (or (> (- tail first) max-entries) (> retained-bytes max-retained-bytes))
        (recur (inc first) (dissoc entries first) (- retained-bytes (second (get entries first))))
        (assoc state :first first :tail tail :entries entries :retained-bytes retained-bytes)))))

(defn- fact-size [admission fact]
  (let [limit (if (= :dao.nao.wgpu/diagnostic (:dao.nao.wgpu/event fact))
                (:max-diagnostic-bytes admission)
                (:max-fact-bytes admission))
        size (payload-bytes fact)]
    (when (and size (<= size limit)) size)))

(defn- facts-cursor [identity position]
  {:local/wgpu-facts identity :dao.stream/position position})

(defn ^:no-doc create-default-facts!
  "Create the owned facts destination used by open-gpu!."
  []
  (let [identity (str (random-uuid))
        descriptor {:dao.stream/type :local/wgpu-facts :dao.stream/identity identity}
        describe (stream/ok-result {:dao.stream/identity identity :dao.stream/descriptor descriptor})
        state (atom {:first 0 :tail 0 :entries {} :retained-bytes 0 :closed? false})
        reader (reify
                 stream/IDaoStreamDescriptor
                 (descriptor [_] describe)
                 stream/IDaoStreamReader
                 (cursor [_ anchor]
                   (let [{:keys [first tail]} @state]
                     (case anchor
                       :dao.stream/oldest (stream/ok-result {:dao.stream/cursor (facts-cursor identity first)})
                       :dao.stream/newest (stream/ok-result {:dao.stream/cursor (facts-cursor identity tail)})
                       (stream/outcome-result :dao.stream/invalid-anchor))))
                 (next [_ cursor]
                   (let [{:keys [first tail entries closed?]} @state
                         position (:dao.stream/position cursor)]
                     (cond
                       (not (and (map? cursor) (string? (:local/wgpu-facts cursor))
                                 (bounded-natural? position)))
                       (stream/outcome-result :dao.stream/invalid-cursor)
                       (not= identity (:local/wgpu-facts cursor))
                       (stream/outcome-result :dao.stream/cursor-mismatch)
                       (< position first)
                       (stream/outcome-result :dao.stream/gap {:dao.stream/cursor (facts-cursor identity first)})
                       (< position tail)
                       (stream/ok-result {:dao.stream/value (clojure.core/first (get entries position))
                                          :dao.stream/cursor (facts-cursor identity (inc position))})
                       closed? (stream/outcome-result :dao.stream/end)
                       :else (stream/outcome-result :dao.stream/blocked)))))
        writer (reify
                 stream/IDaoStreamDescriptor
                 (descriptor [_] describe)
                 stream/IDaoStreamWriter
                 (append! [_ fact]
                   (let [size (fact-size default-admission fact)]
                     (loop []
                       (let [before @state]
                         (cond
                           (:closed? before) (stream/outcome-result :dao.stream/closed)
                           (nil? size) (stream/outcome-result :dao.stream/invalid-value)
                           (compare-and-set! state before (retain before fact size)) (stream/ok-result)
                           :else (recur))))))
                 stream/IDaoStreamClosable
                 (close! [_]
                   (swap! state assoc :closed? true)
                   (stream/ok-result)))]
    (stream/ok-result {:reader reader :writer writer :admission default-admission})))

(defn- as-word [n]
  (if (word/pair? n) n (word/from-number n)))

(defn- mock-options [{:keys [budgets] :as selection} {:keys [max-fact-bytes]} device]
  (let [{:keys [device-bytes readback-bytes max-in-flight max-resources]} budgets
        ;; The ledger charges staging in rounded blocks. Limiting that charge
        ;; bounds the raw result before dispatch and before Base64 allocation.
        raw-limit (word/from-number (* 3 (quot (- max-fact-bytes envelope-bytes) 4)))
        readback (if (and readback-bytes (word/<=? (as-word readback-bytes) raw-limit))
                   (as-word readback-bytes)
                   raw-limit)]
    (assoc (select-keys selection [:surfaces :imports])
           :device device :max-in-flight max-in-flight :max-resources max-resources
           :budgets (cond-> {:readback readback} device-bytes (assoc :device (as-word device-bytes))))))

(defn- write-fact! [writer fact]
  (try
    (ok? (stream/append! writer fact))
    (catch #?(:cljd Object :cljs :default :default Exception) _ false)))

(defn ^:no-doc deposit!
  "Deposit a fact within the destination's declared admission limits."
  [{:keys [writer admission]} fact]
  (if (fact-size admission fact)
    (write-fact! writer fact)
    (when (= :dao.nao.wgpu/diagnostic (:dao.nao.wgpu/event fact))
      (let [bounded (assoc fact :dao.nao.wgpu/detail :dao.nao.wgpu/detail-omitted)]
        (and (fact-size admission bounded) (write-fact! writer bounded))))))

(defn- finish-mock! [gpu cell destination]
  (let [{:keys [writer owned?] :as facts} @destination
        result (stream/close! gpu)]
    (doseq [fact (:facts result)] (deposit! facts fact))
    ;; Mock execution is synchronous. Once its last operation settles, there
    ;; are no host resources or late deposits left to wait for.
    (reset! cell nil)
    (reset! destination nil)
    (when owned? (stream/close! writer))))

(defn- release-append! [phase gpu cell destination failed?]
  (if (and (not failed?) (compare-and-set! phase :appending :open))
    nil
    (do
      (reset! phase :closed)
      (finish-mock! gpu cell destination))))

(defn- fits-correlation? [admission command]
  (when-let [size (payload-bytes (select-keys command [:dao.nao.wgpu/id :dao.nao.wgpu/attempt
                                                       :dao.nao.wgpu/slot :dao.nao.wgpu/surface]))]
    (<= size (- (:max-fact-bytes admission) envelope-bytes))))

(defn- mock-handle [gpu cell facts]
  (let [phase (atom :open)
        destination (atom facts)
        descriptor (stream/descriptor gpu)]
    (reify
      stream/IDaoStreamDescriptor
      (descriptor [_] descriptor)
      stream/IDaoStreamWriter
      (append! [_ command]
        (loop []
          (case @phase
            :open
            (if (compare-and-set! phase :open :appending)
              (let [failed? (volatile! true)]
                (try
                  (let [facts @destination
                        result (if (and (map? command) (fits-correlation? (:admission facts) command))
                                 (stream/append! gpu command)
                                 (stream/outcome-result :dao.stream/invalid-value))]
                    (vreset! failed? (not (every? #(deposit! facts %) (:facts result))))
                    (if @failed?
                      (stream/outcome-result :dao.stream/transport-error)
                      (dissoc result :facts)))
                  (catch #?(:cljd Object :cljs :default :default Exception) _
                    (stream/outcome-result :dao.stream/transport-error))
                  (finally (release-append! phase gpu cell destination @failed?))))
              (recur))
            :appending (stream/outcome-result :dao.stream/full {:dao.stream/retry? true})
            (stream/outcome-result :dao.stream/closed))))
      stream/IDaoStreamClosable
      (close! [_]
        (loop []
          (case @phase
            :open (if (compare-and-set! phase :open :closed)
                    (finish-mock! gpu cell destination)
                    (recur))
            :appending (when-not (compare-and-set! phase :appending :closing) (recur))
            nil))
        (stream/ok-result)))))

(defn- create-mock! [selection {:keys [admission] :as facts}]
  (let [device (str (random-uuid))
        options (mock-options selection admission device)
        cell (atom (mock/open 1 options))
        gpu (mock/stream-handle cell)
        ready {:dao.nao.wgpu/event :dao.nao.wgpu/ready
               :dao.nao.wgpu/device device :dao.nao.wgpu/epoch 1
               :dao.nao.wgpu/limits (:limits selection {})
               :dao.nao.wgpu/features (:features selection #{})
               :dao.nao.wgpu/budget-bytes (get-in (mock/accounting @cell) [:budgets :device])
               :dao.nao.wgpu/milestone :none}]
    (cond
      (nil? (fact-size admission ready)) (stream/outcome-result :dao.stream/invalid-spec)
      (write-fact! (:writer facts) ready) (stream/ok-result {:dao.stream/handle (mock-handle gpu cell facts)})
      :else (do
              (finish-mock! gpu cell (atom (dissoc facts :owned?)))
              (stream/outcome-result :dao.stream/transport-error)))))

(defn ^:no-doc open-with!
  "Compose the selected constructor with facts creation and the initial cursor."
  [selection create-facts! create-gpu!]
  (let [override (:facts selection)
        facts (if override (stream/ok-result override) (create-facts!))]
    (if-not (ok? facts)
      facts
      (let [{:keys [reader writer admission]} facts
            minted (stream/cursor reader :dao.stream/newest)
            result (if (ok? minted)
                     (create-gpu! selection {:writer writer :admission admission :owned? (nil? override)})
                     minted)]
        (if (ok? result)
          (stream/ok-result {:gpu (:dao.stream/handle result) :facts reader :cursor (:dao.stream/cursor minted)})
          (do
            (when-not override (stream/close! writer))
            result))))))

(defn open-gpu!
  "Open a fresh logical GPU and return its writer/closable, facts reader and startup cursor.

   This slice compiles in :mock on every target. Wire :webgpu and :wgpu-rs
   directly to their owning constructors when available on the target.
   :headless uses the compiled-in real constructor with no surface bindings
   and keeps :headless in its descriptor."
  [selection]
  (if-not (and (map? selection) (valid-selection? selection))
    (stream/outcome-result :dao.stream/invalid-spec)
    (case (:backend selection)
      :mock (open-with! selection create-default-facts! create-mock!)
      (:webgpu :wgpu-rs :headless) (stream/outcome-result :dao.stream/not-found))))
