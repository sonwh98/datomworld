(ns dao.nao.wgpu.remote
  "Remote WGPU session fencing over dao.stream.remote (postgraphics v11 §6, §8 P4, §9).

   Enforces five invariants with zero host ABI additions and zero Layer 1/2 dependencies:
   1. Negotiation-before-compile handshake over dao.stream.remote (contract version,
      limits, features, surface slots, provider bindings); unmet capabilities return
      typed refusals with no silent downgrade, and the negotiated contract is enforced
      on every command before it executes.
   2. Executing-device epoch authority: the executing device owns the monotone u32
      fencing epoch; stale-epoch writes are rejected atomically with :stale-epoch.
   3. No physical IDs across epochs: resource/program/surface handles minted in epoch E
      are invalid in epoch E+1; fresh logical re-binding is required after reconnect.
   4. No retry of uncertain submissions: commands entering :acceptance-unknown cannot be
      retried (:uncertain-submission-no-retry); caller must advance epoch / reconcile.
      Uncertainty is scoped to the device epoch it belongs to, and only a handshake
      that negotiates a strictly newer epoch clears it.
   5. Canonical command parity: local dao.nao.wgpu.mock and remote dao.stream.remote
      execute the exact same canonical dao.nao.wgpu.command maps."
  (:require [dao.host.bytes :as bytes]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.ledger :as ledger]
            [dao.nao.wgpu.mock :as mock]
            [dao.nao.wgpu.word :as word]
            [dao.stream :as stream]
            [dao.stream.base64 :as base64]
            [dao.stream.remote :as stream-remote]
            [dao.stream.ringbuffer :as ring]))


(def contract-version
  "Active dao.nao.wgpu command contract version."
  command/version)


(def default-capabilities
  "Default capabilities advertised by an executing device when not overridden."
  {:dao.nao.wgpu/contract-version contract-version
   :dao.nao.wgpu/limits {:max-buffer-size 268435456
                         :max-texture-dimension-2d 8192
                         :max-bind-groups 4
                         :max-in-flight 16
                         :max-resources 4096}
   :dao.nao.wgpu/features #{}
   :dao.nao.wgpu/surface-slots #{}
   :dao.nao.wgpu/provider-bindings #{}})


;; =============================================================================
;; Pure capability negotiation (no silent downgrade)
;; =============================================================================

(defn- non-neg-int?
  [x]
  (and (integer? x) (not (neg? x))))


(defn- normalize-set
  [x]
  (cond
    (nil? x) #{}
    (set? x) x
    :else nil))


(defn- merge-capabilities
  [base overrides]
  (let [overrides (or overrides {})]
    (cond-> (merge base overrides)
      (and (map? (:dao.nao.wgpu/limits base))
           (map? (:dao.nao.wgpu/limits overrides)))
      (assoc :dao.nao.wgpu/limits
             (merge (:dao.nao.wgpu/limits base)
                    (:dao.nao.wgpu/limits overrides))))))


(defn negotiate-capabilities
  "Compare `requested` capabilities against `offered` executing-device capabilities.
   Returns a negotiated contract map on full coverage, or a typed :capability-refused
   refusal map with exact evidence. Never silently downgrades."
  [offered requested]
  (let [offered (merge-capabilities default-capabilities offered)
        requested (if (map? requested) requested {})
        off-ver (:dao.nao.wgpu/contract-version offered)
        req-ver (get requested :dao.nao.wgpu/contract-version off-ver)
        off-limits (or (:dao.nao.wgpu/limits offered) {})
        req-limits (get requested :dao.nao.wgpu/limits {})
        off-features (or (normalize-set (:dao.nao.wgpu/features offered)) #{})
        req-features (normalize-set (:dao.nao.wgpu/features requested))
        off-slots (or (normalize-set (:dao.nao.wgpu/surface-slots offered)) #{})
        req-slots (normalize-set (:dao.nao.wgpu/surface-slots requested))
        off-providers (or (normalize-set (:dao.nao.wgpu/provider-bindings offered)) #{})
        req-providers (normalize-set (:dao.nao.wgpu/provider-bindings requested))
        ver-failure (when (not= req-ver off-ver)
                      {:requested req-ver :offered off-ver})
        limit-failures
        (cond
          (not (map? req-limits))
          {:invalid-limits req-limits}

          :else
          (reduce-kv
            (fn [acc k req-val]
              (let [off-val (get off-limits k)]
                (if (and (non-neg-int? req-val)
                         (non-neg-int? off-val)
                         (<= req-val off-val))
                  acc
                  (assoc acc k {:requested req-val :offered off-val}))))
            {}
            req-limits))
        missing-features
        (if (nil? req-features)
          :invalid-features
          (into #{} (remove off-features) req-features))
        missing-slots
        (if (nil? req-slots)
          :invalid-surface-slots
          (into #{} (remove off-slots) req-slots))
        missing-providers
        (if (nil? req-providers)
          :invalid-provider-bindings
          (into #{} (remove off-providers) req-providers))
        failures (cond-> {}
                   ver-failure (assoc :contract-version ver-failure)
                   (seq limit-failures) (assoc :exceeded-limits limit-failures)
                   (or (keyword? missing-features) (seq missing-features))
                   (assoc :missing-features missing-features)
                   (or (keyword? missing-slots) (seq missing-slots))
                   (assoc :missing-surface-slots missing-slots)
                   (or (keyword? missing-providers) (seq missing-providers))
                   (assoc :missing-provider-bindings missing-providers))]
    (if (seq failures)
      {:dao.nao.wgpu.remote/status :refused
       :dao.nao.wgpu/event :dao.nao.wgpu/refused
       :dao.nao.wgpu/reason :capability-refused
       :dao.nao.wgpu/detail failures}
      {:dao.nao.wgpu.remote/status :negotiated
       :dao.nao.wgpu/contract-version off-ver
       :dao.nao.wgpu/limits (merge off-limits req-limits)
       :dao.nao.wgpu/features req-features
       :dao.nao.wgpu/surface-slots req-slots
       :dao.nao.wgpu/provider-bindings req-providers})))


;; =============================================================================
;; Negotiated capability enforcement (command validation against contract)
;; =============================================================================

(defn- size->pair
  [x]
  (cond
    (word/pair? x) x
    (word/u32? x) [x 0]
    (and (integer? x) (not (neg? x)) (<= x 9007199254740991)) (word/from-number x)
    :else nil))


(defn- exceeds-limit?
  "True when the u64 `val-size` is greater than `limit-int`; nil when either is
   not a size this layer can compare, leaving that refusal to command validation."
  [val-size limit-int]
  (when (and (some? val-size) (non-neg-int? limit-int))
    (let [vp (size->pair val-size)
          lp (size->pair limit-int)]
      (when (and vp lp)
        (pos? (word/compare vp lp))))))


(defn- data-bytes
  "Byte length of command write data, a byte array or strict padded Base64 text;
   nil when it is neither."
  [data]
  (cond
    (bytes/bytes? data) (bytes/length data)
    (string? data)
    (if (base64/text? data)
      (let [pad (count (take-while #(= \= %) (reverse data)))]
        (- (* 3 (quot (count data) 4)) pad))
      nil)
    :else nil))


(defn- add-u64-or-overflow
  "Add two u64 pairs; returns the sum pair or :overflow on u64 overflow."
  [a b]
  (try
    (word/add a b)
    (catch #?(:cljd Object :cljs :default :default Exception) _
      :overflow)))


(defn- mul-u64-or-overflow
  "Multiply two u64 pairs; returns the product pair or :overflow on u64 overflow."
  [a b]
  (try
    (word/mul a b)
    (catch #?(:cljd Object :cljs :default :default Exception) _
      :overflow)))


(defn- larger-u64-size
  "Return the larger of two optional u64 sizes (or :overflow if either overflowed)."
  [a b]
  (cond
    (or (= :overflow a) (= :overflow b)) :overflow
    (nil? a) b
    (nil? b) a
    :else
    (let [ap (size->pair a)
          bp (size->pair b)]
      (cond
        (and ap bp) (if (pos? (word/compare ap bp)) ap bp)
        ap ap
        :else bp))))


(defn- positive-int?
  [x]
  (and (integer? x) (pos? x)))


(defn- mip-extent
  [[w h layers] mip]
  (loop [n (if (non-neg-int? mip) mip 0) w w h h]
    (if (<= n 0)
      [w h layers]
      (recur (dec n) (max 1 (quot w 2)) (max 1 (quot h 2))))))


(defn- resolve-copy-extent
  [step tex-ref tex-meta]
  (let [step-ext (:extent step)]
    (cond
      (and (vector? step-ext) (= 3 (count step-ext)) (every? positive-int? step-ext))
      step-ext

      (and (map? tex-meta)
           (vector? (:extent tex-meta))
           (= 3 (count (:extent tex-meta)))
           (every? positive-int? (:extent tex-meta)))
      (let [[mw mh _] (mip-extent (:extent tex-meta) (when (map? tex-ref) (:mip tex-ref)))
            layers (if (and (map? tex-ref) (positive-int? (:layers tex-ref)))
                     (:layers tex-ref)
                     1)]
        [mw mh layers])

      :else nil)))


(defn- pitched-copy-bytes
  "Compute the u64 pitched buffer transfer size (or :overflow / nil) for a
   :buffer-to-texture or :texture-to-buffer copy step from layout
   :bytes-per-row, :rows-per-image, texture :extent [w h d], and format
   block size (last-row exact bytes + (total-rows - 1) * bytes-per-row)."
  [step tex-ref tex-meta]
  (let [layout (:layout step)
        extent (resolve-copy-extent step tex-ref tex-meta)]
    (when (and (map? layout) extent)
      (let [bpr (:bytes-per-row layout)
            rpi (:rows-per-image layout)
            [w h d] extent
            fmt (or (:format tex-meta)
                    (when (map? tex-ref) (:format tex-ref)))
            [bw bh bp] (if (some? fmt)
                         (ledger/block fmt)
                         [1 1 1])]
        (when (positive-int? bpr)
          (let [row-blocks (ledger/ceil-div w bw)
                rows (ledger/ceil-div h bh)
                row-bytes (mul-u64-or-overflow (size->pair row-blocks) (size->pair bp))
                extra-image-rows
                (cond
                  (<= d 1) [0 0]
                  (positive-int? rpi)
                  (mul-u64-or-overflow (size->pair (dec d)) (size->pair rpi))
                  :else
                  (mul-u64-or-overflow (size->pair (dec d)) (size->pair rows)))
                full-rows (if (= :overflow extra-image-rows)
                            :overflow
                            (add-u64-or-overflow (size->pair (dec rows)) extra-image-rows))
                pitched-prefix (if (= :overflow full-rows)
                                 :overflow
                                 (mul-u64-or-overflow (size->pair bpr) full-rows))]
            (if (or (= :overflow row-bytes) (= :overflow pitched-prefix))
              :overflow
              (add-u64-or-overflow pitched-prefix row-bytes))))))))


(defn- range-exceeds-limit?
  "True when the u64 byte range `[offset, offset + length)` ends beyond
   `limit-int` or overflows u64. Accepts u64 pairs or non-negative safe integers
   for `offset` and `length`; nil `offset` defaults to 0."
  [offset length limit-int]
  (when (non-neg-int? limit-int)
    (let [lp (size->pair limit-int)
          op (size->pair (if (nil? offset) 0 offset))
          sp (size->pair length)]
      (boolean
        (and lp
             (or (and op (pos? (word/compare op lp)))
                 (and sp (pos? (word/compare sp lp)))
                 (and op sp
                      (let [end (add-u64-or-overflow op sp)]
                        (or (= :overflow end)
                            (pos? (word/compare end lp)))))))))))


(defn- copy-buffer-range-exceeds?
  "True when a buffer copy endpoint's u64 range `(ref-offset + layout-offset) + copy-size`
   (or `ref-offset + ref-size` when `:size` is present on `ref`) ends beyond
   `limit-int` or overflows u64."
  [ref layout-offset copy-size limit-int]
  (boolean
    (and (non-neg-int? limit-int)
         (let [ref-offset (when (map? ref) (:offset ref))
               ref-size (when (map? ref) (:size ref))
               op (size->pair (if (nil? ref-offset) 0 ref-offset))
               lo (size->pair (if (nil? layout-offset) 0 layout-offset))
               combined-offset (if (and op lo)
                                 (add-u64-or-overflow op lo)
                                 op)]
           (or (= :overflow copy-size)
               (= :overflow combined-offset)
               (range-exceeds-limit? combined-offset copy-size limit-int)
               (and (some? ref-size)
                    (range-exceeds-limit? combined-offset ref-size limit-int)))))))


(def ^:private image-upload-fields
  "Upload fields that mark an image (texel) write; a buffer upload has none."
  #{:mip :mips :layer :layers :origin :extent :dimension :format :aspect :layout})


(def ^:private bc-formats
  "Texture formats that need the :texture-compression-bc feature."
  #{:bc1-rgba-unorm :bc3-rgba-unorm})


(defn- capability-set
  "A negotiated capability set, or empty when the contract states none."
  [x]
  (if (set? x) x #{}))


(defn- capability-violations
  "Validate `cmd` against the negotiated `contract` and, on the executing device,
   its `state`. Returns a vector of violation maps, empty when compliant: buffer
   byte ranges against :max-buffer-size, image extents against
   :max-texture-dimension-2d, bind groups against :max-bind-groups, residency
   against :max-resources, surface slots and provider bindings against the
   negotiated sets, and every feature a command needs against the negotiated
   features. Total over malformed commands, whose refusal is command validation's."
  ([contract cmd] (capability-violations contract cmd nil))
  ([contract cmd state]
   (if-not (map? contract)
     [{:kind :missing-contract}]
     (let [limits (or (:dao.nao.wgpu/limits contract) {})
           features (capability-set (:dao.nao.wgpu/features contract))
           surface-slots (capability-set (:dao.nao.wgpu/surface-slots contract))
           provider-bindings (capability-set (:dao.nao.wgpu/provider-bindings contract))
           max-buf (:max-buffer-size limits)
           max-tex-2d (:max-texture-dimension-2d limits)
           max-bg (:max-bind-groups limits)
           max-in-flight (:max-in-flight limits)
           max-res (:max-resources limits)
           in-flight-count (:in-flight-count state)
           op (:dao.nao.wgpu/op cmd)
           action (:dao.nao.wgpu/action cmd)
           kind (:dao.nao.wgpu/kind cmd)
           extent (:dao.nao.wgpu/extent cmd)
           in-flight-violation
           (when (and (non-neg-int? in-flight-count)
                      (non-neg-int? max-in-flight)
                      (>= in-flight-count max-in-flight))
             {:kind :max-in-flight
              :current in-flight-count
              :limit max-in-flight})
           over-size?
           (fn [size]
             (exceeds-limit? size max-buf))
           over-range?
           (fn [offset data]
             (range-exceeds-limit? offset (data-bytes data) max-buf))
           over-dimension?
           (fn [ext]
             (and (vector? ext) (<= 2 (count ext))
                  (every? non-neg-int? (take 2 ext))
                  (non-neg-int? max-tex-2d)
                  (or (> (nth ext 0) max-tex-2d)
                      (> (nth ext 1) max-tex-2d))))
           bad-group?
           (fn [g]
             (when (and (integer? g) (non-neg-int? max-bg) (>= g max-bg))
               g))
           missing-feature
           (fn [feature]
             {:kind :missing-feature
              :feature feature
              :negotiated features})
           declared
           (reduce (fn [acc f]
                     (if (contains? features f)
                       acc
                       (conj acc (missing-feature f))))
                   []
                   (cond-> #{}
                     (set? (:dao.nao.wgpu/features cmd))
                     (into (:dao.nao.wgpu/features cmd))
                     (set? (:dao.nao.wgpu/required-features cmd))
                     (into (:dao.nao.wgpu/required-features cmd))))
           slot
           (case op
             :dao.nao.wgpu/surface (:dao.nao.wgpu/slot cmd)
             :dao.nao.wgpu/pass (get-in cmd [:dao.nao.wgpu/surface :slot])
             nil)
           dimension-violation
           (when (over-dimension? extent)
             {:kind :max-texture-dimension-2d
              :extent extent
              :limit max-tex-2d})
           slot-violation
           (when (and (some? slot) (not (contains? surface-slots slot)))
             {:kind :missing-surface-slot
              :slot slot
              :negotiated surface-slots})
           resource-violations
           (when (= :dao.nao.wgpu/resource op)
             (let [id (:dao.nao.wgpu/id cmd)
                   lease (:dao.nao.wgpu/lease cmd)
                   view-formats (:dao.nao.wgpu/view-formats cmd)
                   bound (:bound-resources state)]
               (cond-> []
                 (and (= :put action) (= :buffer kind)
                      (over-size? (:dao.nao.wgpu/size cmd)))
                 (conj {:kind :max-buffer-size
                        :size (:dao.nao.wgpu/size cmd)
                        :limit max-buf})

                 (and (= :patch action) (= :buffer kind)
                      (over-range? (:dao.nao.wgpu/offset cmd) (:dao.nao.wgpu/data cmd)))
                 (conj {:kind :max-buffer-size
                        :offset (:dao.nao.wgpu/offset cmd)
                        :bytes (data-bytes (:dao.nao.wgpu/data cmd))
                        :limit max-buf})

                 (and (= :put action) (#{:texture :import} kind) dimension-violation)
                 (conj dimension-violation)

                 (and (= :put action) (some? state) (non-neg-int? max-res)
                      (not (contains? bound id))
                      (>= (count bound) max-res))
                 (conj {:kind :max-resources
                        :current (count bound)
                        :limit max-res})

                 (and (some? lease) (not (contains? provider-bindings lease)))
                 (conj {:kind :missing-provider-binding
                        :lease lease
                        :negotiated provider-bindings})

                 (and (not (contains? features :texture-compression-bc))
                      (or (contains? bc-formats (:dao.nao.wgpu/format cmd))
                          (and (set? view-formats) (some bc-formats view-formats))))
                 (conj (missing-feature :texture-compression-bc)))))
           program-violations
           (when (= :dao.nao.wgpu/program op)
             (let [bindings (:dao.nao.wgpu/bindings cmd)
                   groups (when (coll? bindings)
                            (into []
                                  (comp (filter vector?)
                                        (map first)
                                        (filter vector?)
                                        (map first)
                                        (keep bad-group?))
                                  bindings))]
               (cond-> []
                 (seq groups)
                 (conj {:kind :max-bind-groups
                        :groups groups
                        :limit max-bg}))))
           pass-violations
           (when (= :dao.nao.wgpu/pass op)
             (let [raw-steps (:dao.nao.wgpu/steps cmd)
                   steps (when (coll? raw-steps)
                           (into [] (filter map?) raw-steps))
                   op-entries
                   (into []
                         (comp (map #(get % :ops))
                               (filter coll?)
                               (mapcat identity)
                               (filter map?))
                         steps)
                   groups
                   (into []
                         (comp (map #(get % :bind))
                               (filter map?)
                               (mapcat keys)
                               (filter vector?)
                               (map first)
                               (keep bad-group?))
                         op-entries)
                   f16?
                   (some (fn [constant]
                           (= :f16 (:type constant)))
                         (into []
                               (comp (map #(get % :constants))
                                     (filter map?)
                                     (mapcat vals))
                               op-entries))
                   raw-uploads (:dao.nao.wgpu/uploads cmd)
                   buffer-upload?
                   (fn [upload]
                     (and (map? upload)
                          (not-any? #(contains? upload %) image-upload-fields)))
                   oversize-uploads
                   (into []
                         (keep (fn [upload]
                                 (when (and (buffer-upload? upload)
                                            (over-range? (or (:offset upload) 0) (:data upload)))
                                   {:kind :max-buffer-size
                                    :resource (:resource upload)
                                    :offset (:offset upload)
                                    :bytes (data-bytes (:data upload))
                                    :limit max-buf})))
                         (if (coll? raw-uploads) raw-uploads []))
                   oversize-copies
                   (into []
                         (keep (fn [step]
                                 (when (= :copy (:kind step))
                                   (let [copy-op (:op step)
                                         copy-size (:size step)
                                         layout-offset (when (map? (:layout step))
                                                         (:offset (:layout step)))
                                         buf-src? (#{:buffer-to-buffer :buffer-to-texture} copy-op)
                                         buf-dst? (#{:buffer-to-buffer :texture-to-buffer} copy-op)
                                         tex-ref (case copy-op
                                                   :buffer-to-texture (:destination step)
                                                   :texture-to-buffer (:source step)
                                                   nil)
                                         tex-meta (when (map? tex-ref)
                                                    (get-in state [:resource-meta (:resource tex-ref)]))
                                         pitched-size (when (#{:buffer-to-texture :texture-to-buffer} copy-op)
                                                        (pitched-copy-bytes step tex-ref tex-meta))
                                         effective-size (larger-u64-size copy-size pitched-size)
                                         src-over? (and buf-src?
                                                        (copy-buffer-range-exceeds?
                                                          (:source step)
                                                          (when (= :buffer-to-texture copy-op) layout-offset)
                                                          effective-size
                                                          max-buf))
                                         dst-over? (and buf-dst?
                                                        (copy-buffer-range-exceeds?
                                                          (:destination step)
                                                          (when (= :texture-to-buffer copy-op) layout-offset)
                                                          effective-size
                                                          max-buf))]
                                     (when (or src-over? dst-over?)
                                       {:kind :max-buffer-size
                                        :op copy-op
                                        :size effective-size
                                        :limit max-buf})))))
                         steps)]
               (cond-> (into oversize-copies oversize-uploads)
                 slot-violation
                 (conj slot-violation)

                 (seq groups)
                 (conj {:kind :max-bind-groups
                        :groups groups
                        :limit max-bg})

                 (and f16? (not (contains? features :shader-f16)))
                 (conj (missing-feature :shader-f16)))))
           surface-violations
           (when (= :dao.nao.wgpu/surface op)
             (cond-> []
               slot-violation
               (conj slot-violation)

               (and (= :configure action) dimension-violation)
               (conj dimension-violation)))
           readback-violations
           (when (= :dao.nao.wgpu/readback op)
             (let [src (:dao.nao.wgpu/source cmd)
                   offset (when (map? src) (:offset src))
                   size (when (map? src) (:size src))]
               (cond-> []
                 (range-exceeds-limit? offset size max-buf)
                 (conj {:kind :max-buffer-size
                        :offset offset
                        :size size
                        :limit max-buf}))))]
       (cond-> (into declared
                     (case op
                       :dao.nao.wgpu/resource resource-violations
                       :dao.nao.wgpu/program program-violations
                       :dao.nao.wgpu/pass pass-violations
                       :dao.nao.wgpu/surface surface-violations
                       :dao.nao.wgpu/readback readback-violations
                       nil))
         in-flight-violation
         (conj in-flight-violation))))))


;; =============================================================================
;; Epoch-scoped physical handles & cross-epoch validation
;; =============================================================================

(def physical-handle-tag
  "Reserved tag led by every epoch-scoped physical-ID vector. A logical ID never
   starts with it, so a physical identifier is recognizable in any epoch."
  :dao.nao.wgpu/physical-handle)


(def ^:private handle-fields
  "Map keys that only a physical handle record carries."
  [:dao.nao.wgpu/physical-handle? :dao.nao.wgpu/handle-epoch
   :dao.nao.wgpu/handle-kind :dao.nao.wgpu/physical-id])


(defn physical-handle
  "Construct a distinguishable epoch-scoped physical handle record minted by the
   executing device. Physical handles and tagged physical-ID vectors are never valid
   as logical IDs, in any epoch."
  [epoch kind id generation]
  {:dao.nao.wgpu/physical-handle? true
   :dao.nao.wgpu/handle-epoch epoch
   :dao.nao.wgpu/handle-kind kind
   :dao.nao.wgpu/id id
   :dao.nao.wgpu/generation generation
   :dao.nao.wgpu/physical-id [physical-handle-tag epoch kind id generation]})


(defn- physical-id-vector?
  "True for any vector led by the reserved tag: a physical-ID vector, whole,
   truncated or otherwise mangled, is never a logical ID."
  [v]
  (and (vector? v) (= physical-handle-tag (first v))))


(defn- explicit-handle-violations
  "Walk `x` and collect every embedded physical identifier: a handle record, a
   tagged physical-ID vector, or an identifier this device minted in an earlier
   epoch (`prior-physical-ids`). Physical identifiers are never command operands,
   so each is a violation whichever epoch it names; :prior-epoch? marks one that
   belongs to an epoch other than `active-epoch`."
  ([active-epoch x] (explicit-handle-violations active-epoch #{} x))
  ([active-epoch prior-physical-ids x]
   (letfn [(walk
             [v acc]
             (cond
               (map? v)
               (let [handle? (boolean (some #(contains? v %) handle-fields))]
                 (reduce-kv (fn [a k val] (walk val (walk k a)))
                            (cond-> acc
                              handle?
                              (conj {:kind :physical-handle
                                     :handle-epoch (:dao.nao.wgpu/handle-epoch v)
                                     :active-epoch active-epoch
                                     :id (:dao.nao.wgpu/id v)
                                     :prior-epoch? (not= active-epoch (:dao.nao.wgpu/handle-epoch v))}))
                            v))

               (physical-id-vector? v)
               (conj acc
                     (cond-> {:kind :physical-id
                              :physical-id v
                              :handle-epoch (second v)
                              :active-epoch active-epoch
                              :prior-epoch? (not= active-epoch (second v))}
                       (contains? prior-physical-ids v)
                       (assoc :kind :prior-physical-id)))

               (or (vector? v) (set? v) (seq? v))
               (reduce (fn [a elem] (walk elem a)) acc v)

               :else acc))]
     (walk x []))))


(defn- maps-in
  "The maps among the elements of `x`; none when `x` is no collection."
  [x]
  (if (coll? x)
    (into [] (filter map?) x)
    []))


(defn- map-vals
  "The values of `m` when it is a map, else nil."
  [m]
  (when (map? m)
    (vals m)))


(defn- bind-resources
  "The logical resources `op` binds."
  [op]
  (into []
        (comp (map #(get % :bind))
              (filter map?)
              (mapcat vals)
              (filter map?)
              (keep :resource))
        [op]))


(defn- pass-references
  "Extract logical resource, program, and surface slot references from a :pass
   command. Total over a malformed command, which command validation refuses."
  [cmd]
  (let [surface-slot (get-in cmd [:dao.nao.wgpu/surface :slot])
        upload-res (keep :resource (maps-in (:dao.nao.wgpu/uploads cmd)))
        step-refs
        (reduce
          (fn [acc step]
            (case (:kind step)
              :copy
              (-> acc
                  (update :resources conj (get-in step [:source :resource]))
                  (update :resources conj (get-in step [:destination :resource])))

              :compute
              (reduce
                (fn [a op]
                  (-> a
                      (update :programs conj (:program op))
                      (update :resources into (bind-resources op))))
                acc
                (maps-in (:ops step)))

              :render
              (let [color-res (keep (fn [c]
                                      (when (map? (:target c))
                                        (get-in c [:target :resource])))
                                    (maps-in (:colors step)))
                    resolve-res (keep (fn [c]
                                        (when (map? (:resolve c))
                                          (get-in c [:resolve :resource])))
                                      (maps-in (:colors step)))
                    depth-res (when-let [t (get-in step [:depth-stencil :target])]
                                (when (map? t) [(:resource t)]))]
                (reduce
                  (fn [a op]
                    (-> a
                        (update :programs conj (:program op))
                        (update :resources into (bind-resources op))
                        (update :resources into (keep :resource (map-vals (:vertices op))))
                        (update :resources into (when-let [idx (:index op)]
                                                  [(:resource idx)]))))
                  (update acc :resources into (concat color-res resolve-res depth-res))
                  (maps-in (:ops step))))

              acc))
          {:resources (into #{} (remove nil?) upload-res)
           :programs #{}
           :surfaces (if surface-slot #{surface-slot} #{})}
          (maps-in (:dao.nao.wgpu/steps cmd)))]
    (update step-refs :resources #(into #{} (remove nil?) %))))


(defn- cross-epoch-logical-violations
  "Detect references to logical resources/programs/surfaces minted in a prior epoch
   that have not been freshly re-bound in the active epoch."
  [{:keys [prior-epoch-resources prior-epoch-programs prior-epoch-surfaces
           bound-resources bound-programs bound-surfaces]}
   cmd]
  (let [stale-res? (fn [id]
                     (and (contains? prior-epoch-resources id)
                          (not (contains? bound-resources id))))
        stale-prog? (fn [id]
                      (and (contains? prior-epoch-programs id)
                           (not (contains? bound-programs id))))
        stale-surf? (fn [slot]
                      (and (contains? prior-epoch-surfaces slot)
                           (not (contains? bound-surfaces slot))))]
    (case (:dao.nao.wgpu/op cmd)
      :dao.nao.wgpu/resource
      (let [id (:dao.nao.wgpu/id cmd)
            action (:dao.nao.wgpu/action cmd)]
        (cond
          (and (#{:patch :release} action) (stale-res? id))
          [{:kind :resource :id id :action action}]

          (and (= :put action)
               (contains? cmd :dao.nao.wgpu/generation)
               (stale-res? id))
          [{:kind :resource :id id :action :put
            :generation (:dao.nao.wgpu/generation cmd)}]

          :else []))

      :dao.nao.wgpu/readback
      (let [id (get-in cmd [:dao.nao.wgpu/source :resource])]
        (if (stale-res? id)
          [{:kind :resource :id id :op :dao.nao.wgpu/readback}]
          []))

      :dao.nao.wgpu/surface
      (let [slot (:dao.nao.wgpu/slot cmd)
            action (:dao.nao.wgpu/action cmd)]
        (if (and (= :detach action) (stale-surf? slot))
          [{:kind :surface :slot slot :action :detach}]
          []))

      :dao.nao.wgpu/pass
      (let [{:keys [resources programs surfaces]} (pass-references cmd)]
        (into []
              (concat
                (map (fn [id] {:kind :resource :id id}) (filter stale-res? resources))
                (map (fn [id] {:kind :program :id id}) (filter stale-prog? programs))
                (map (fn [slot] {:kind :surface :slot slot}) (filter stale-surf? surfaces)))))

      [])))


(defn- command-digest
  "Stable content digest of a command for uncertain-submission tracking."
  [cmd]
  (try
    (jing/blake3-bytes (command/canonical-bytes cmd))
    (catch #?(:cljd Object :cljs :default :default Exception) _
      (try
        (jing/blake3-bytes (jing/canonical-bytes cmd))
        (catch #?(:cljd Object :cljs :default :default Exception) _
          (pr-str cmd))))))


;; =============================================================================
;; Executing-device session (server side, epoch authority)
;; =============================================================================

(defn- make-ring
  [capacity]
  (:dao.stream/handle
    (ring/create! {:dao.stream/type ring/transport-type
                   ring/capacity-key capacity})))


(defn- refusal-fact
  [device epoch request reason detail]
  (cond-> {:dao.nao.wgpu/device device
           :dao.nao.wgpu/epoch epoch
           :dao.nao.wgpu/event :dao.nao.wgpu/refused
           :dao.nao.wgpu/reason reason}
    request (assoc :dao.nao.wgpu/request request)
    detail (assoc :dao.nao.wgpu/detail detail)))


(defn- deposit-facts!
  [facts-writer facts]
  (doseq [f facts]
    (stream/append! facts-writer f)))


(defn- mint-handle
  "Record a physical handle minted in the active epoch and retain its physical ID
   for the rest of the device's life, so a later epoch still recognizes it after
   the resource itself is gone."
  [state kind id handle]
  (-> state
      (assoc-in [:handles kind id] handle)
      (update :epoch-physical-ids conj (:dao.nao.wgpu/physical-id handle))))


(defn- record-bound-handles
  [state cmd facts]
  (let [submitted? (some #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %)) facts)
        epoch (:epoch state)]
    (if-not submitted?
      state
      (case (:dao.nao.wgpu/op cmd)
        :dao.nao.wgpu/resource
        (let [id (:dao.nao.wgpu/id cmd)
              action (:dao.nao.wgpu/action cmd)]
          (case action
            :put
            (let [backing (get-in state [:mock :boundary :resources id])
                  gen (get-in state [:mock :boundary :backings backing :generation])]
              (-> state
                  (update :bound-resources conj id)
                  (mint-handle :resources id (physical-handle epoch :resource id gen))))
            :release
            (-> state
                (update :bound-resources disj id)
                (update-in [:handles :resources] dissoc id))
            state))

        :dao.nao.wgpu/program
        (let [id (:dao.nao.wgpu/id cmd)]
          (-> state
              (update :bound-programs conj id)
              (mint-handle :programs id (physical-handle epoch :program id 1))))

        :dao.nao.wgpu/surface
        (let [slot (:dao.nao.wgpu/slot cmd)
              gen (:dao.nao.wgpu/generation cmd)]
          (case (:dao.nao.wgpu/action cmd)
            :configure
            (-> state
                (update :bound-surfaces conj slot)
                (mint-handle :surfaces slot (physical-handle epoch :surface slot gen)))
            :detach
            (-> state
                (update :bound-surfaces disj slot)
                (update-in [:handles :surfaces] dissoc slot))
            state))

        state))))


(defn- record-uncertain-facts
  [state cmd digest facts]
  (let [unknown? (some #(= :dao.nao.wgpu/acceptance-unknown (:dao.nao.wgpu/event %)) facts)
        epoch (:epoch state)
        req (:dao.nao.wgpu/request cmd)]
    (if unknown?
      (-> state
          (assoc-in [:uncertain-requests [epoch req]] {:digest digest :epoch epoch :request req})
          (update :uncertain-digests conj [epoch digest])
          (assoc :uncertain-epoch? true))
      state)))


(defn- policy-data?
  "True when `x` is declarative data all the way down: nothing callable in it.
   Keywords and symbols name things and are data."
  [x]
  (cond
    (map? x) (every? (fn [[k v]] (and (policy-data? k) (policy-data? v))) x)
    (coll? x) (every? policy-data? x)
    (or (keyword? x) (symbol? x)) true
    :else (not (ifn? x))))


(defn- declarative-submit-policy?
  "True when `policy` is nil or declarative evidence data: an options map whose
   :default entry is an options map and whose :by-op and :by-request entries map
   command ops and request pairs to options maps, holding nothing callable
   anywhere. Evidence policy is interpreted from this data; nothing in it runs."
  [policy]
  (and (or (nil? policy) (map? policy))
       (policy-data? policy)
       (every? (fn [[k v]]
                 (case k
                   :default (map? v)
                   :by-op (and (map? v) (every? map? (vals v)))
                   :by-request (and (map? v) (every? map? (vals v)))
                   true))
               (or policy {}))))


(defn- check-submit-policy!
  "Refuse a submit-policy that is not declarative evidence data."
  [submit-policy]
  (word/check! (declarative-submit-policy? submit-policy)
               :invalid
               "submit-policy must be declarative evidence data"))


(defn- resolve-submit-policy
  "Resolve the declarative `policy` into the evidence options for `cmd`, executing
   nothing: the :default options, narrowed by the policy's own entries, then
   :by-op, then :by-request."
  [policy cmd]
  (if-not (map? policy)
    {}
    (merge (:default policy)
           (dissoc policy :default :by-op :by-request)
           (get-in policy [:by-op (:dao.nao.wgpu/op cmd)])
           (get-in policy [:by-request (:dao.nao.wgpu/request cmd)]))))


(defn- device-resource-meta
  "Build a logical-id -> resource metadata map from the executing device's
   current boundary residency table for texture-copy range validation."
  [state]
  (let [boundary (get-in state [:mock :boundary])
        resources (:resources boundary)
        backings (:backings boundary)]
    (reduce-kv (fn [acc id backing]
                 (if-let [desc (get backings backing)]
                   (assoc acc id (select-keys desc [:kind :format :extent :mips]))
                   acc))
               {}
               resources)))


(defn- execute-fenced-command!
  [state-atom cmd]
  (if-not (map? cmd)
    {:dao.stream/outcome :dao.stream/invalid-value}
    (loop []
      (let [before @state-atom
            {:keys [device epoch negotiated-epoch negotiated-contract facts-writer submit-policy
                    prior-epoch-physical-ids uncertain-requests uncertain-digests uncertain-epoch?]}
            before
            cmd-epoch (:dao.nao.wgpu/epoch cmd)
            req (:dao.nao.wgpu/request cmd)
            digest (command-digest cmd)
            explicit-bad (explicit-handle-violations epoch prior-epoch-physical-ids cmd)
            logical-bad (cross-epoch-logical-violations before cmd)
            handle-bad (into explicit-bad logical-bad)
            uncertain-retry? (or (contains? uncertain-requests [epoch req])
                                 (contains? uncertain-digests [epoch digest])
                                 uncertain-epoch?)
            cap-bad (when (= negotiated-epoch epoch)
                      (capability-violations
                        negotiated-contract
                        cmd
                        (cond-> (assoc before
                                       :in-flight-count (count (get-in before [:mock :boundary :pending])))
                          (= :dao.nao.wgpu/pass (:dao.nao.wgpu/op cmd))
                          (assoc :resource-meta (device-resource-meta before)))))
            refusal
            (cond
              (not= negotiated-epoch epoch)
              {:reason :not-negotiated
               :detail {:active-epoch epoch
                        :negotiated-epoch negotiated-epoch
                        :command-epoch cmd-epoch}}

              (or (not (word/u32? cmd-epoch)) (not= cmd-epoch epoch))
              {:reason :stale-epoch
               :detail {:command-epoch cmd-epoch :active-epoch epoch}}

              uncertain-retry?
              {:reason :uncertain-submission-no-retry
               :detail {:active-epoch epoch :request req}}

              (seq handle-bad)
              {:reason :cross-epoch-handle
               :detail {:active-epoch epoch :violations handle-bad}}

              (seq cap-bad)
              {:reason :capability-refused
               :detail {:active-epoch epoch :violations cap-bad}}

              :else nil)]
        (if refusal
          (let [fact (refusal-fact device epoch req (:reason refusal) (:detail refusal))]
            (deposit-facts! facts-writer [fact])
            {:dao.stream/outcome :dao.stream/refused
             :dao.nao.wgpu/event :dao.nao.wgpu/refused
             :dao.nao.wgpu/device device
             :dao.nao.wgpu/epoch epoch
             :dao.nao.wgpu/request req
             :dao.nao.wgpu/reason (:reason refusal)
             :dao.nao.wgpu/detail (:detail refusal)})
          (let [s (get-in before [:mock :boundary])
                norm-cmd (cond-> cmd
                           (not (contains? cmd :dao.nao.wgpu/request))
                           (assoc :dao.nao.wgpu/request
                                  (word/add (:last-request s) word/one)))
                exec-opts (resolve-submit-policy submit-policy norm-cmd)
                [next-mock trace] (mock/execute (:mock before) norm-cmd exec-opts)
                facts (into [] (mapcat :facts) trace)
                first-outcome (or (:dao.stream/outcome (first trace)) :dao.stream/ok)
                after (-> before
                          (assoc :mock next-mock)
                          (record-bound-handles norm-cmd facts)
                          (record-uncertain-facts norm-cmd digest facts))]
            (if (compare-and-set! state-atom before after)
              (do
                (deposit-facts! facts-writer facts)
                (cond-> {:dao.stream/outcome first-outcome
                         :dao.nao.wgpu/device device
                         :dao.nao.wgpu/epoch epoch
                         :dao.nao.wgpu/request (:dao.nao.wgpu/request norm-cmd)}
                  (:duplicate? (first trace)) (assoc :duplicate? true)))
              (recur))))))))


(defn- quarantined-epochs
  "The device epochs this executing device currently holds uncertain."
  [{:keys [epoch uncertain-requests uncertain-digests uncertain-epoch?]}]
  (-> (into #{} (comp (map first) (map first)) uncertain-requests)
      (into (map first) uncertain-digests)
      (cond-> uncertain-epoch? (conj epoch))))


(defn- handle-control-message!
  [state-atom msg]
  (if-not (and (map? msg) (= :dao.nao.wgpu.remote/negotiate (:dao.nao.wgpu.remote/op msg)))
    {:dao.stream/outcome :dao.stream/invalid-value}
    (loop []
      (let [before @state-atom
            {:keys [device epoch capabilities control-replies-writer]} before
            result (negotiate-capabilities capabilities
                                           (:dao.nao.wgpu.remote/capabilities msg))
            negotiated? (= :negotiated (:dao.nao.wgpu.remote/status result))
            ;; The reply states the device's quarantine beside its epoch. A
            ;; renegotiation never clears that quarantine; the client reads it
            ;; here, before any fact carrying it could arrive.
            reply (cond-> (assoc result
                                 :dao.nao.wgpu.remote/handshake-id (:dao.nao.wgpu.remote/handshake-id msg)
                                 :dao.nao.wgpu/device device
                                 :dao.nao.wgpu/epoch epoch)
                    negotiated?
                    (assoc :dao.nao.wgpu.remote/quarantined-epochs (quarantined-epochs before)))
            after (if negotiated?
                    (assoc before
                           :negotiated-epoch epoch
                           :negotiated-contract result)
                    before)]
        (if (compare-and-set! state-atom before after)
          (do
            (stream/append! control-replies-writer reply)
            {:dao.stream/outcome :dao.stream/ok
             :dao.nao.wgpu.remote/status (:dao.nao.wgpu.remote/status result)
             :dao.nao.wgpu/epoch epoch})
          (recur))))))


(defn- control-writer-handle
  [id state-atom]
  (let [desc {:dao.stream/type :dao.nao.wgpu.remote/control
              :dao.stream/identity id}]
    (reify
      stream/IDaoStreamDescriptor
      (descriptor
        [_]
        {:dao.stream/outcome :dao.stream/ok
         :dao.stream/identity id
         :dao.stream/descriptor desc})


      stream/IDaoStreamWriter

      (append!
        [_ msg]
        (handle-control-message! state-atom msg))


      stream/IDaoStreamClosable

      (close!
        [_]
        (stream/ok-result)))))


(defn- command-writer-handle
  [id state-atom]
  (let [desc {:dao.stream/type :dao.stream/wgpu
              :dao.stream/identity id
              :dao.nao.wgpu/backend :remote}]
    (reify
      stream/IDaoStreamDescriptor
      (descriptor
        [_]
        {:dao.stream/outcome :dao.stream/ok
         :dao.stream/identity id
         :dao.stream/descriptor desc})


      stream/IDaoStreamWriter

      (append!
        [_ cmd]
        (execute-fenced-command! state-atom cmd))


      stream/IDaoStreamClosable

      (close!
        [_]
        (let [{:keys [device epoch facts-writer]} @state-atom]
          (deposit-facts! facts-writer
                          [{:dao.nao.wgpu/device device
                            :dao.nao.wgpu/epoch epoch
                            :dao.nao.wgpu/event :dao.nao.wgpu/closed}]))
        (stream/ok-result)))))


(defn open-device
  "Open an executing-device remote session. Owns the monotone fencing epoch,
   negotiated capability contract, epoch-scoped handles, and mock/boundary custody.
   Exposes a dao.stream.remote mirror :table for control, commands, and facts.
   `submit-policy` is declarative evidence data for the mock executor -- options
   narrowed through :default, :by-op and :by-request -- and is validated as data:
   nothing in it is ever executed."
  ([] (open-device {}))
  ([{:keys [device epoch capabilities mock-options facts-capacity control-capacity submit-policy]
     :or {epoch 1 facts-capacity 256 control-capacity 64}}]
   (word/check! (and (word/u32? epoch) (pos? epoch)) :invalid "Invalid executing-device epoch")
   (check-submit-policy! submit-policy)
   (let [device-id (or device (str (random-uuid)))
         caps (merge-capabilities default-capabilities capabilities)
         mock-opts (assoc (or mock-options {}) :device device-id)
         facts-ring (make-ring facts-capacity)
         replies-ring (make-ring control-capacity)
         control-id [device-id :control]
         replies-id (:dao.stream/identity (stream/descriptor replies-ring))
         cmds-id [device-id :cmds]
         facts-id (:dao.stream/identity (stream/descriptor facts-ring))
         state-atom (atom {:device device-id
                           :epoch epoch
                           :capabilities caps
                           :mock-options mock-opts
                           :submit-policy submit-policy
                           :negotiated-epoch nil
                           :negotiated-contract nil
                           :mock (mock/open epoch mock-opts)
                           :bound-resources #{}
                           :bound-programs #{}
                           :bound-surfaces #{}
                           :prior-epoch-resources #{}
                           :prior-epoch-programs #{}
                           :prior-epoch-surfaces #{}
                           :prior-epoch-physical-ids #{}
                           :epoch-physical-ids #{}
                           :handles {:resources {} :programs {} :surfaces {}}
                           :uncertain-requests {}
                           :uncertain-digests #{}
                           :uncertain-epoch? false
                           :facts-writer facts-ring
                           :control-replies-writer replies-ring})
         control-handle (control-writer-handle control-id state-atom)
         cmds-handle (command-writer-handle cmds-id state-atom)
         table {control-id {:handle control-handle :surface #{:writer}}
                replies-id {:handle replies-ring :surface #{:reader}}
                cmds-id {:handle cmds-handle :surface #{:writer}}
                facts-id {:handle facts-ring :surface #{:reader}}}]
     (deposit-facts! facts-ring
                     [{:dao.nao.wgpu/device device-id
                       :dao.nao.wgpu/epoch epoch
                       :dao.nao.wgpu/event :dao.nao.wgpu/ready
                       :dao.nao.wgpu/limits (:dao.nao.wgpu/limits caps)
                       :dao.nao.wgpu/features (:dao.nao.wgpu/features caps)}])
     {:state state-atom
      :device device-id
      :table table
      :streams {:control control-handle
                :control-replies replies-ring
                :cmds cmds-handle
                :facts facts-ring}
      :identities {:control control-id
                   :control-replies replies-id
                   :cmds cmds-id
                   :facts facts-id}})))


(defn device-epoch
  "Return the executing device's authoritative current epoch."
  [server]
  (:epoch @(:state server)))


(defn device-accounting
  "Return the executing device's current residency accounting."
  [server]
  (mock/accounting (:mock @(:state server))))


(defn device-handles
  "Return the epoch-scoped physical handles minted in the current epoch."
  [server]
  (:handles @(:state server)))


(defn reconnect!
  "Advance the executing device's authoritative fencing epoch on reconnect/reset.
   Invalidates all handles from previous epochs, clears negotiation (requiring fresh
   handshake in the new epoch), clears uncertain-epoch quarantine, and opens fresh
   boundary custody at the new epoch. Deposits :lost for the old epoch and :ready
   for the new one. Returns the new epoch."
  ([server] (reconnect! server {}))
  ([server {:keys [capabilities mock-options submit-policy]}]
   (check-submit-policy! submit-policy)
   (let [state-atom (:state server)]
     (loop []
       (let [before @state-atom
             old-epoch (:epoch before)
             new-epoch (inc old-epoch)
             _ (word/check! (word/u32? new-epoch) :capacity "Epoch overflow")
             caps (if capabilities
                    (merge-capabilities (:capabilities before) capabilities)
                    (:capabilities before))
             mopts (if mock-options
                     (assoc (merge (:mock-options before) mock-options) :device (:device before))
                     (:mock-options before))
             sp (if (some? submit-policy) submit-policy (:submit-policy before))
             after (-> before
                       (assoc :epoch new-epoch
                              :capabilities caps
                              :mock-options mopts
                              :submit-policy sp
                              :negotiated-epoch nil
                              :negotiated-contract nil
                              :mock (mock/open new-epoch mopts)
                              :bound-resources #{}
                              :bound-programs #{}
                              :bound-surfaces #{}
                              :handles {:resources {} :programs {} :surfaces {}}
                              :uncertain-requests {}
                              :uncertain-digests #{}
                              :uncertain-epoch? false)
                       (update :prior-epoch-resources into (:bound-resources before))
                       (update :prior-epoch-programs into (:bound-programs before))
                       (update :prior-epoch-surfaces into (:bound-surfaces before))
                       (update :prior-epoch-physical-ids into (:epoch-physical-ids before))
                       (assoc :epoch-physical-ids #{}))]
         (if (compare-and-set! state-atom before after)
           (do
             (deposit-facts! (:facts-writer after)
                             [{:dao.nao.wgpu/device (:device after)
                               :dao.nao.wgpu/epoch old-epoch
                               :dao.nao.wgpu/event :dao.nao.wgpu/lost
                               :dao.nao.wgpu/reason :reconnect}
                              {:dao.nao.wgpu/device (:device after)
                               :dao.nao.wgpu/epoch new-epoch
                               :dao.nao.wgpu/event :dao.nao.wgpu/ready
                               :dao.nao.wgpu/limits (:dao.nao.wgpu/limits caps)
                               :dao.nao.wgpu/features (:dao.nao.wgpu/features caps)}])
             new-epoch)
           (recur)))))))


(defn serve-step!
  "Pump one dao.stream.remote mirror step on the executing device's table."
  [server chan-reader cursor chan-writer]
  (stream-remote/mirror-step (:table server) chan-reader cursor chan-writer))


;; =============================================================================
;; Client session (remote caller side over dao.stream.remote)
;; =============================================================================

(defn- attach-reflections
  [channel end identities remote-opts events-ring]
  (let [link-set (stream-remote/links
                   (merge {:dao.stream.remote/channels {channel end}
                           :dao.stream.remote/events events-ring}
                          remote-opts))
        attach! (:attach link-set)
        make-refl (fn [id]
                    (:dao.stream/handle
                      (attach! {:dao.stream/type :dao.stream/remote
                                :dao.stream/identity id
                                :dao.stream/channel channel})))]
    {:links link-set
     :control (make-refl (:control identities))
     :control-replies (make-refl (:control-replies identities))
     :cmds (make-refl (:cmds identities))
     :facts (make-refl (:facts identities))}))


(defn open-client
  "Open a remote client session attached to an executing device over dao.stream.remote.
   The session owns its negotiation, consumed only from the reply to the handshake
   it requested itself; the device epochs it has observed, which are monotone; and
   its uncertainty quarantine, scoped to the device epoch each uncertain submission
   belongs to."
  [{:keys [channel end identities remote-opts events-capacity]
    :or {events-capacity 128}}]
  (let [events-ring (make-ring events-capacity)
        events-cursor (:dao.stream/cursor (stream/cursor events-ring :dao.stream/oldest))
        refls (attach-reflections channel end identities remote-opts events-ring)]
    {:state (atom {:channel channel
                   :identities identities
                   :remote-opts remote-opts
                   :events-ring events-ring
                   :events-cursor events-cursor
                   :links (:links refls)
                   :control (:control refls)
                   :control-replies (:control-replies refls)
                   :cmds (:cmds refls)
                   :facts (:facts refls)
                   :control-cursor nil
                   :facts-cursor nil
                   :status :unnegotiated
                   :epoch nil
                   :device nil
                   :device-epoch nil
                   :contract nil
                   :refusal nil
                   :lost nil
                   :advertised nil
                   :discarded-reply nil
                   :transport-disconnected? false
                   :instance-id (str (random-uuid))
                   :next-handshake-id 1
                   :pending-handshake nil
                   :reply-gaps []
                   :facts-gaps []
                   :in-flight []
                   :pending-submissions #{}
                   :device-pending {}
                   :settled-resources #{}
                   :settled-resource-meta {}
                   :bound-resources #{}
                   :resource-meta {}
                   :pending-resource-ops []
                   :last-request word/zero
                   :device-last-request word/zero
                   :uncertain-requests {}
                   :uncertain-digests #{}
                   :uncertain-epochs {}
                   :uncertain-epoch? false})}))


(defn client-state
  "Snapshot of client session state: the negotiation (:status, :epoch, :device,
   :contract, :refusal and the :pending-handshake it awaits); the device epochs
   observed, :device-epoch being the highest; the last :lost and :advertised
   facts; and the uncertainty quarantine scoped to device epochs, with every
   :facts-gaps record."
  [client]
  (select-keys @(:state client)
               [:status :epoch :device :device-epoch :contract :refusal :pending-handshake
                :lost :advertised :discarded-reply :uncertain-requests :uncertain-digests
                :uncertain-epochs :uncertain-epoch? :facts-gaps :reply-gaps
                :transport-disconnected?]))


;; =============================================================================
;; Uncertainty quarantine, scoped to the device epoch it belongs to
;; =============================================================================

(defn- quarantined?
  "True when uncertainty is on record for `active-epoch` or a later epoch."
  [{:keys [uncertain-requests uncertain-digests uncertain-epochs]} active-epoch]
  (boolean
    (and (word/u32? active-epoch)
         (or (some #(and (word/u32? %) (>= % active-epoch)) (keys uncertain-epochs))
             (some #(and (word/u32? (first %)) (>= (first %) active-epoch)) (keys uncertain-requests))
             (some #(and (word/u32? (first %)) (>= (first %) active-epoch)) uncertain-digests)))))


(defn- reconcile-uncertainty
  "Derive :uncertain-epoch? from the recorded uncertainty and the negotiated epoch."
  [s]
  (assoc s :uncertain-epoch? (quarantined? s (:epoch s))))


(defn- mark-request-uncertain
  "Record one submission of device `epoch` as uncertain for `reason`, and
   quarantine that epoch."
  [s epoch request digest reason]
  (let [record (cond-> {:epoch epoch :reason reason}
                 request (assoc :request request)
                 digest (assoc :digest digest))]
    (-> s
        (cond->
          request (assoc-in [:uncertain-requests [epoch request]] record)
          digest (update :uncertain-digests conj [epoch digest]))
        (update :uncertain-epochs update epoch (fnil conj #{}) reason)
        reconcile-uncertainty)))


(defn- mark-epoch-uncertain
  "Quarantine every submission of device `epoch` for `reason`."
  [s epoch reason]
  (-> s
      (update :uncertain-epochs update epoch (fnil conj #{}) reason)
      reconcile-uncertainty))


(defn- recover-uncertainty
  "Retire quarantine recorded for epochs strictly older than `new-epoch`. Only the
   device advancing past an epoch resolves its uncertainty; uncertainty on the
   same or a later epoch is kept."
  [s new-epoch]
  (let [older? (fn [epoch] (and (word/u32? epoch) (< epoch new-epoch)))]
    (-> s
        (update :uncertain-requests
                (fn [requests]
                  (into {} (remove (fn [[[epoch] _]] (older? epoch))) requests)))
        (update :uncertain-digests #(into #{} (remove (fn [[epoch]] (older? epoch))) %))
        (update :uncertain-epochs #(into {} (remove (fn [[epoch]] (older? epoch))) %))
        reconcile-uncertainty)))


(defn- observe-device-epoch
  "Record that the executing device has reached `epoch`. Epochs are a monotone u32,
   so the highest one seen is the lowest the device can still be at."
  [s epoch]
  (cond-> s
    (word/u32? epoch)
    (update :device-epoch (fn [seen]
                            (if (or (nil? seen) (> epoch seen)) epoch seen)))))


(defn- advance-last-request
  "Advance the client's monotonic request watermark when `req` is a strictly
   greater u64 word pair."
  [s req]
  (if (and (word/pair? req)
           (pos? (word/compare req (or (:last-request s) word/zero))))
    (assoc s :last-request req)
    s))


(defn- advance-device-last-request
  "Advance the highest request ID observed as accepted by the executing device
   in the active epoch."
  [s req]
  (if (and (word/pair? req)
           (pos? (word/compare req (or (:device-last-request s) word/zero))))
    (assoc s :device-last-request req)
    s))


(defn- settled-request?
  "True when `req` is at or below the highest request ID already accepted by the
   executing device in the active epoch, so a duplicate replay will not emit new
   dispatch facts."
  [s req]
  (and (word/pair? req)
       (word/<=? req (or (:device-last-request s) word/zero))))


(defn- fact-command-epoch
  "The originating command epoch of a device fact or append outcome. When
   [:dao.nao.wgpu/detail :command-epoch] is present (for example on :stale-epoch
   or :not-negotiated refusals), the executing device reports its own active
   epoch in :dao.nao.wgpu/epoch and the refused command's epoch in
   [:dao.nao.wgpu/detail :command-epoch]."
  [m]
  (if (and (map? (:dao.nao.wgpu/detail m))
           (contains? (:dao.nao.wgpu/detail m) :command-epoch))
    (get-in m [:dao.nao.wgpu/detail :command-epoch])
    (:dao.nao.wgpu/epoch m)))


(defn- remove-first
  "Return vector `v` without the first element satisfying `pred`, or `v` if none."
  [v pred]
  (let [n (count v)]
    (loop [i 0]
      (cond
        (>= i n) v
        (pred (nth v i)) (into (subvec v 0 i) (subvec v (inc i)))
        :else (recur (inc i))))))


(defn- reconcile-resources
  "Derive client `:bound-resources` and `:resource-meta` from authoritative
   device-settled residency plus any still-pending resource ops for the active
   epoch in request order."
  [{:keys [epoch settled-resources settled-resource-meta pending-resource-ops] :as s}]
  (let [[bound meta-map]
        (reduce (fn [[b m] {:keys [action id meta] op-epoch :epoch}]
                  (if (and (= epoch op-epoch) (= :put action) (some? id))
                    [(conj b id)
                     (if (some? meta)
                       (assoc m id meta)
                       (dissoc m id))]
                    [b m]))
                [(or settled-resources #{}) (or settled-resource-meta {})]
                pending-resource-ops)]
    (assoc s
           :bound-resources bound
           :resource-meta meta-map)))


(defn- settle-pending-resource-op
  "Apply a device-confirmed (:submitted) resource op for `[op-epoch req]` to
   authoritative settled residency, retire it from `:pending-resource-ops`, and
   reconcile derived client residency."
  [s op-epoch req]
  (let [match? (fn [op] (and (= op-epoch (:epoch op)) (= req (:request op))))]
    (if-let [pending-op (when (and (some? op-epoch) (some? req))
                          (first (filter match? (:pending-resource-ops s))))]
      (let [{:keys [action id meta]} pending-op
            s' (update s :pending-resource-ops #(filterv (complement match?) %))]
        (-> (case action
              :put
              (cond-> (update s' :settled-resources conj id)
                (some? meta) (assoc-in [:settled-resource-meta id] meta)
                (nil? meta) (update :settled-resource-meta dissoc id))

              :release
              (-> s'
                  (update :settled-resources disj id)
                  (update :settled-resource-meta dissoc id))

              s')
            reconcile-resources))
      s)))


(defn- rollback-pending-resource-op
  "Retire a failed/refused/lost pending resource op for `[op-epoch req]` and
   reconcile derived client residency from settled state plus remaining pending
   ops."
  [s op-epoch req]
  (let [match? (fn [op] (and (= op-epoch (:epoch op)) (= req (:request op))))]
    (if (and (some? op-epoch)
             (some? req)
             (some match? (:pending-resource-ops s)))
      (-> s
          (update :pending-resource-ops #(filterv (complement match?) %))
          reconcile-resources)
      s)))


(defn- lose-negotiation
  "Void the negotiated session: its contract is gone and nothing but a fresh
   handshake re-establishes one. Preserves epoch-scoped residency and request
   watermarks under `:epoch` so same-epoch transport recovery does not forget
   device residency or duplicate request IDs; `apply-handshake-reply` clears them
   when a strictly newer device epoch is negotiated. Records which epoch was
   lost and why, keeping the device's own `cause` when a :lost fact carried one;
   the device epoch that superseded it is read from :device-epoch when reported."
  [s reason cause]
  (if (= :negotiated (:status s))
    (assoc s
           :status :lost
           :contract nil
           :refusal nil
           :lost (cond-> {:dao.nao.wgpu/epoch (:epoch s)
                          :dao.nao.wgpu/reason reason}
                   cause (assoc :dao.nao.wgpu/cause cause)))
    s))


(defn- terminal-stream-loss-reason
  "Return a loss reason keyword when stream outcome `r` represents terminal
   stream loss (:dao.stream/end, :dao.stream/closed, or non-retryable
   :dao.stream/transport-error), or nil otherwise."
  [r]
  (let [outcome (:dao.stream/outcome r)]
    (cond
      (contains? #{:dao.stream/end :dao.stream/closed} outcome)
      outcome

      (and (= :dao.stream/transport-error outcome)
           (not (true? (:dao.stream/retry? r))))
      (or (:dao.stream.remote/reason r) outcome)

      :else nil)))


(defn- handle-transport-loss!
  "Record transport loss on the client. Any in-flight submissions are marked
   uncertain under their own epochs, any outstanding handshake is invalidated,
   and the transport is marked disconnected until rebound to a healthy channel;
   if no active-epoch uncertainty now blocks the negotiated session (for example
   when nothing was in flight), void the negotiation as :transport-disconnected
   so compile and submit gates refuse."
  [state-atom reason]
  (swap! state-atom
         (fn [{:keys [in-flight] :as s}]
           (let [s' (reduce (fn [acc {:keys [epoch request digest]}]
                              (mark-request-uncertain acc epoch request digest reason))
                            (assoc s
                                   :in-flight []
                                   :pending-handshake nil
                                   :transport-disconnected? true)
                            in-flight)]
             (if (:uncertain-epoch? s')
               s'
               (lose-negotiation s' :transport-disconnected reason))))))


(defn drain-events!
  "Drain dao.stream.remote link events on the client, settling acknowledged appends
   and marking any append-unknown / channel-expired in-flight submissions as
   :acceptance-unknown (or voiding the negotiated session when nothing in the
   active epoch was in flight). Acknowledged appends keep their :pending-submissions
   reservation continuously until a device-side terminal fact retires them."
  [client]
  (let [state-atom (:state client)
        {:keys [events-ring]} @state-atom]
    (loop [collected []]
      (let [cur (:events-cursor @state-atom)
            r (stream/next events-ring cur)]
        (case (:dao.stream/outcome r)
          :dao.stream/ok
          (let [ev (:dao.stream/value r)]
            (swap! state-atom assoc :events-cursor (:dao.stream/cursor r))
            (cond
              (contains? #{:dao.stream.remote/append-unknown
                           :dao.stream.remote/channel-expired}
                         (:dao.stream.remote/event ev))
              (handle-transport-loss! state-atom (:dao.stream.remote/event ev))

              (and (= (:dao.stream/identity ev) (get-in @state-atom [:identities :cmds]))
                   (contains? ev :dao.stream/outcome)
                   (not (contains? ev :dao.stream/descriptor)))
              (let [req (:dao.nao.wgpu/request ev)
                    has-req? (contains? ev :dao.nao.wgpu/request)
                    ev-epoch (fact-command-epoch ev)
                    has-epoch? (or (and (map? (:dao.nao.wgpu/detail ev))
                                        (contains? (:dao.nao.wgpu/detail ev) :command-epoch))
                                   (contains? ev :dao.nao.wgpu/epoch))
                    failed? (not= :dao.stream/ok (:dao.stream/outcome ev))]
                (swap! state-atom
                       (fn [st]
                         (let [q (:in-flight st)
                               match-entry? (cond
                                              (and has-req? has-epoch?)
                                              #(and (= ev-epoch (:epoch %)) (= req (:request %)))

                                              has-req?
                                              #(= req (:request %))

                                              has-epoch?
                                              #(= ev-epoch (:epoch %))

                                              :else nil)
                               matched (if match-entry?
                                         (first (filter match-entry? q))
                                         (first q))
                               matched-epoch (if has-epoch? ev-epoch (:epoch matched))
                               matched-req (if has-req? req (:request matched))
                               q' (if match-entry?
                                    (remove-first q match-entry?)
                                    (if (seq q) (subvec q 1) q))]
                           (cond-> (assoc st :in-flight q')
                             (and (some? matched-epoch)
                                  (some? matched-req)
                                  (or failed?
                                      (and (= matched-epoch (:epoch st))
                                           (settled-request? st matched-req))))
                             (update :pending-submissions disj [matched-epoch matched-req])

                             (and failed? (some? matched-epoch) (some? matched-req))
                             (rollback-pending-resource-op matched-epoch matched-req)))))))
            (recur (conj collected ev)))

          :dao.stream/gap
          (do
            (swap! state-atom assoc :events-cursor (:dao.stream/cursor r))
            (handle-transport-loss! state-atom :events-gap)
            (recur collected))

          (do
            (when-let [loss-reason (terminal-stream-loss-reason r)]
              (handle-transport-loss! state-atom loss-reason))
            collected))))))


;; =============================================================================
;; Negotiation-before-compile: handshakes are consumed only by correlation
;; =============================================================================

(def ^:private handshake-reply-statuses
  "The statuses a handshake reply can settle a handshake with."
  #{:negotiated :refused})


(defn- transport-disconnected-refusal
  "The typed refusal when attempting to negotiate over a transport that has
   suffered terminal loss and has not yet been rebound via `rebind-channel!`."
  [{:keys [epoch device-epoch lost]}]
  (cond-> {:dao.stream/outcome :dao.stream/refused
           :dao.nao.wgpu/event :dao.nao.wgpu/refused
           :dao.nao.wgpu/reason :transport-disconnected
           :dao.nao.wgpu/epoch epoch}
    lost (assoc :dao.nao.wgpu/detail
                (assoc lost :dao.nao.wgpu/device-epoch device-epoch))))


(defn request-negotiation!
  "Send a negotiation-before-compile handshake request over dao.stream.remote.
   The request carries this client's next handshake id, [instance n], and
   becomes the one pending handshake: only a reply matching that id is consumed.
   Refuses with :transport-disconnected when the current transport has suffered
   terminal loss and has not yet been rebound via `rebind-channel!`.
   A request the channel refuses never crossed and stays pending for nothing."
  [client requested-capabilities]
  (drain-events! client)
  (let [state-atom (:state client)
        attempt (volatile! nil)]
    (swap! state-atom
           (fn [s]
             (if (:transport-disconnected? s)
               (do
                 (vreset! attempt {:refusal (transport-disconnected-refusal s)})
                 s)
               (let [id [(:instance-id s) (:next-handshake-id s)]]
                 (vreset! attempt {:id id})
                 (-> s
                     (update :next-handshake-id inc)
                     (assoc :pending-handshake {:id id}))))))
    (if-let [refusal (:refusal @attempt)]
      refusal
      (let [id (:id @attempt)
            r (stream/append! (:control @state-atom)
                              {:dao.nao.wgpu.remote/op :dao.nao.wgpu.remote/negotiate
                               :dao.nao.wgpu.remote/handshake-id id
                               :dao.nao.wgpu.remote/capabilities (or requested-capabilities {})})]
        (when (not= :dao.stream/ok (:dao.stream/outcome r))
          (swap! state-atom
                 (fn [s]
                   (if (= id (get-in s [:pending-handshake :id]))
                     (dissoc s :pending-handshake)
                     s)))
          (when-let [loss-reason (terminal-stream-loss-reason r)]
            (handle-transport-loss! state-atom loss-reason)))
        r))))


(defn- stale-reply?
  "A reply naming an epoch below one already observed from the device cannot
   state the device's current epoch."
  [s reply]
  (let [epoch (:dao.nao.wgpu/epoch reply)]
    (and (word/u32? epoch)
         (some? (:device-epoch s))
         (< epoch (:device-epoch s)))))


(defn- apply-handshake-reply
  "Apply the device's reply to this client's own handshake. Negotiation adopts
   the device's epoch, contract and quarantined epochs; only an epoch strictly
   older than the negotiated one then leaves quarantine, so renegotiating in the
   same epoch never clears it. A refusal records the typed refusal and touches
   neither epoch nor quarantine. Never reopens a terminally disconnected
   transport."
  [s reply]
  (let [epoch (:dao.nao.wgpu/epoch reply)]
    (if (= :negotiated (:dao.nao.wgpu.remote/status reply))
      (if (:transport-disconnected? s)
        (-> s
            (assoc :refusal (transport-disconnected-refusal s)
                   :discarded-reply reply)
            (cond-> (not= :lost (:status s))
              (assoc :status :refused)))
        (let [quarantined (:dao.nao.wgpu.remote/quarantined-epochs reply)
              new-epoch? (not= (:epoch s) epoch)
              adopted (reduce (fn [acc q] (mark-epoch-uncertain acc q :device-quarantine))
                              s
                              (if (coll? quarantined) (filter word/u32? quarantined) []))]
          (-> adopted
              (assoc :status :negotiated
                     :epoch epoch
                     :device (:dao.nao.wgpu/device reply)
                     :contract (select-keys reply
                                            [:dao.nao.wgpu/contract-version
                                             :dao.nao.wgpu/limits
                                             :dao.nao.wgpu/features
                                             :dao.nao.wgpu/surface-slots
                                             :dao.nao.wgpu/provider-bindings])
                     :refusal nil
                     :lost nil)
              (cond-> new-epoch?
                (-> (update :in-flight
                            (fn [q]
                              (filterv #(and (word/u32? (:epoch %))
                                             (>= (:epoch %) epoch))
                                       q)))
                    (assoc :pending-submissions #{}
                           :device-pending {}
                           :settled-resources #{}
                           :settled-resource-meta {}
                           :bound-resources #{}
                           :resource-meta {}
                           :pending-resource-ops []
                           :last-request word/zero
                           :device-last-request word/zero)))
              (recover-uncertainty epoch))))
      (assoc s
             :status :refused
             :refusal reply))))


(defn- consume-handshake-reply
  "Pure transition for one value read off the control-replies stream. The cursor
   advances past every reply; session state changes only for the reply to this
   client's pending handshake, and not even for that one when it is malformed,
   names an epoch the device has already moved past, or arrives on a terminally
   disconnected transport. Historical and foreign replies are drained, never
   consumed. Returns [state outcome], the outcome being :applied, :ignored or
   :discarded."
  [s cursor reply]
  (let [base (assoc s :control-cursor cursor)
        pending (:pending-handshake s)]
    (if-not (and (map? reply)
                 (some? pending)
                 (= (:id pending) (:dao.nao.wgpu.remote/handshake-id reply)))
      [base :ignored]
      (let [settled (dissoc base :pending-handshake)
            status (:dao.nao.wgpu.remote/status reply)]
        (if (or (:transport-disconnected? settled)
                (not (contains? handshake-reply-statuses status))
                (and (= :negotiated status)
                     (not (word/u32? (:dao.nao.wgpu/epoch reply))))
                (stale-reply? settled reply))
          [(assoc settled :discarded-reply reply) :discarded]
          [(-> settled
               (observe-device-epoch (:dao.nao.wgpu/epoch reply))
               (apply-handshake-reply reply))
           :applied])))))


(defn poll-negotiation!
  "Poll the remote control-replies stream for the reply to the client's pending
   handshake. Only that reply is consumed: replies to earlier handshakes, other
   clients' handshakes and replies naming an epoch older than one already
   observed are drained untouched. Returns the consumed reply, a typed blocked
   result naming a discarded reply, a terminal stream loss outcome, or
   :dao.stream/blocked."
  [client]
  (drain-events! client)
  (let [state-atom (:state client)
        refl (:control-replies @state-atom)
        cursor-err (volatile! nil)]
    (when (nil? (:control-cursor @state-atom))
      (let [c (stream/cursor refl :dao.stream/oldest)]
        (if (= :dao.stream/ok (:dao.stream/outcome c))
          (swap! state-atom assoc :control-cursor (:dao.stream/cursor c))
          (when-let [loss-reason (terminal-stream-loss-reason c)]
            (handle-transport-loss! state-atom loss-reason)
            (vreset! cursor-err c)))))
    (cond
      @cursor-err
      @cursor-err

      (:control-cursor @state-atom)
      (loop [cursor (:control-cursor @state-atom)
             settled nil]
        (let [r (stream/next refl cursor)
              next-cursor (:dao.stream/cursor r)]
          (case (:dao.stream/outcome r)
            :dao.stream/ok
            (let [verdict (volatile! :ignored)]
              (swap! state-atom
                     (fn [s]
                       (let [[next-state outcome]
                             (consume-handshake-reply s next-cursor (:dao.stream/value r))]
                         (vreset! verdict outcome)
                         next-state)))
              (recur next-cursor
                     (or settled
                         (case @verdict
                           :applied (:dao.stream/value r)
                           :discarded
                           (let [{:keys [device-epoch discarded-reply]} @state-atom]
                             {:dao.stream/outcome :dao.stream/blocked
                              :dao.nao.wgpu.remote/status :discarded-reply
                              :dao.nao.wgpu/epoch device-epoch
                              :dao.nao.wgpu/detail discarded-reply})
                           nil))))

            :dao.stream/gap
            (do
              (swap! state-atom
                     (fn [s]
                       (-> s
                           (assoc :control-cursor next-cursor)
                           (update :reply-gaps conj
                                   {:from-cursor cursor
                                    :resume-cursor next-cursor}))))
              (recur next-cursor settled))

            (if-let [loss-reason (terminal-stream-loss-reason r)]
              (do
                (handle-transport-loss! state-atom loss-reason)
                r)
              (or settled {:dao.stream/outcome (:dao.stream/outcome r)})))))

      :else
      {:dao.stream/outcome :dao.stream/blocked})))


(defn- not-negotiated-refusal
  "The typed refusal of a session without a live negotiation, carrying the
   refusal or loss that voided it when one did."
  [{:keys [status epoch device-epoch refusal lost]} request]
  (cond-> {:dao.stream/outcome :dao.stream/refused
           :dao.nao.wgpu/event :dao.nao.wgpu/refused
           :dao.nao.wgpu/reason :not-negotiated
           :dao.nao.wgpu/epoch epoch}
    request (assoc :dao.nao.wgpu/request request)
    (= :refused status) (assoc :dao.nao.wgpu/detail refusal)
    (= :lost status) (assoc :dao.nao.wgpu/detail
                            (assoc lost :dao.nao.wgpu/device-epoch device-epoch))))


(defn- uncertain-refusal
  "The typed refusal of a session whose negotiated epoch is quarantined, naming
   the uncertain epochs and the reasons."
  [{:keys [device epoch uncertain-epochs]} request]
  (cond-> {:dao.stream/outcome :dao.stream/refused
           :dao.nao.wgpu/event :dao.nao.wgpu/refused
           :dao.nao.wgpu/reason :uncertain-submission-no-retry
           :dao.nao.wgpu/device device
           :dao.nao.wgpu/epoch epoch
           :dao.nao.wgpu/detail {:active-epoch epoch
                                 :uncertain-epochs uncertain-epochs}}
    request (assoc :dao.nao.wgpu/request request)))


(defn admit-compile!
  "Gate compilation on an active negotiated session whose epoch holds no
   unresolved uncertainty. Returns {:dao.stream/outcome :dao.stream/ok ...} or a
   typed refusal: :not-negotiated when no live session exists, otherwise
   :uncertain-submission-no-retry."
  [client]
  (drain-events! client)
  (let [{:keys [status epoch device contract uncertain-epoch?] :as s} @(:state client)]
    (cond
      (not= :negotiated status)
      (not-negotiated-refusal s nil)

      uncertain-epoch?
      (uncertain-refusal s nil)

      :else
      {:dao.stream/outcome :dao.stream/ok
       :dao.nao.wgpu/device device
       :dao.nao.wgpu/epoch epoch
       :dao.nao.wgpu/contract contract})))


(defn- client-in-flight-count
  "Count outstanding submissions on the client: unacknowledged transport appends,
   acknowledged submissions awaiting device facts, and submissions dispatched on
   the executing device that have not yet completed, deduplicated by
   `[epoch request]`."
  [{:keys [epoch in-flight pending-submissions device-pending]}]
  (let [tracked-keys (into (set pending-submissions)
                           (comp (remove nil?) (map (fn [req] [epoch req])))
                           (vals device-pending))
        untracked (count (remove (fn [{in-epoch :epoch req :request}]
                                   (and (some? req)
                                        (contains? tracked-keys [in-epoch req])))
                                 in-flight))
        nil-req-device-pending (count (filter (comp nil? val) device-pending))]
    (+ untracked (count tracked-keys) nil-req-device-pending)))


(defn submit!
  "Submit a canonical dao.nao.wgpu command over the remote command stream.
   Refuses before wire transmission, in this order, when:
   - the command is not a map (:dao.stream/invalid-value)
   - no live negotiated session exists (:not-negotiated)
   - the negotiated epoch holds unresolved uncertainty (:uncertain-submission-no-retry)
   - the command embeds a physical identifier (:cross-epoch-handle)
   - the command violates the negotiated contract (:capability-refused)
   Otherwise forwards the command, assigning the active epoch and a monotonic
   request word when omitted so client residency and in-flight reservations
   correlate deterministically with device facts. The executing device re-checks
   epoch, handles and contract, validates the command's shape, and owns the
   authoritative refusal."
  [client cmd]
  (drain-events! client)
  (if-not (map? cmd)
    {:dao.stream/outcome :dao.stream/invalid-value}
    (let [state-atom (:state client)
          {:keys [status epoch device cmds uncertain-requests uncertain-digests]
           :as s}
          @state-atom
          req (:dao.nao.wgpu/request cmd)
          cmd-epoch (get cmd :dao.nao.wgpu/epoch epoch)
          digest (command-digest cmd)
          explicit-bad (when (and (= :negotiated status) (some? epoch))
                         (explicit-handle-violations epoch cmd))
          cap-bad (when (and (= :negotiated status) (empty? explicit-bad))
                    (capability-violations
                      (:contract s)
                      cmd
                      {:bound-resources (:bound-resources s)
                       :resource-meta (:resource-meta s)
                       :in-flight-count (client-in-flight-count s)}))]
      (cond
        (not= :negotiated status)
        (not-negotiated-refusal s req)

        (or (:uncertain-epoch? s)
            (contains? uncertain-requests [cmd-epoch req])
            (contains? uncertain-digests [cmd-epoch digest]))
        (uncertain-refusal s req)

        (seq explicit-bad)
        {:dao.stream/outcome :dao.stream/refused
         :dao.nao.wgpu/event :dao.nao.wgpu/refused
         :dao.nao.wgpu/reason :cross-epoch-handle
         :dao.nao.wgpu/device device
         :dao.nao.wgpu/epoch epoch
         :dao.nao.wgpu/request req
         :dao.nao.wgpu/detail {:active-epoch epoch :violations explicit-bad}}

        (seq cap-bad)
        {:dao.stream/outcome :dao.stream/refused
         :dao.nao.wgpu/event :dao.nao.wgpu/refused
         :dao.nao.wgpu/reason :capability-refused
         :dao.nao.wgpu/device device
         :dao.nao.wgpu/epoch epoch
         :dao.nao.wgpu/request req
         :dao.nao.wgpu/detail {:active-epoch epoch :violations cap-bad}}

        :else
        (let [wired-req (if (contains? cmd :dao.nao.wgpu/request)
                          req
                          (word/add (or (:last-request s) word/zero) word/one))
              wired-cmd (cond-> cmd
                          (not (contains? cmd :dao.nao.wgpu/epoch))
                          (assoc :dao.nao.wgpu/epoch epoch)

                          (not (contains? cmd :dao.nao.wgpu/request))
                          (assoc :dao.nao.wgpu/request wired-req))
              r (stream/append! cmds wired-cmd)]
          (when (not= :dao.stream/ok (:dao.stream/outcome r))
            (when-let [loss-reason (terminal-stream-loss-reason r)]
              (handle-transport-loss! state-atom loss-reason)))
          (when (= :dao.stream/ok (:dao.stream/outcome r))
            (let [submitted-epoch (:dao.nao.wgpu/epoch wired-cmd)
                  res-op? (= :dao.nao.wgpu/resource (:dao.nao.wgpu/op wired-cmd))
                  res-action (when res-op? (:dao.nao.wgpu/action wired-cmd))
                  res-kind (when res-op? (:dao.nao.wgpu/kind wired-cmd))
                  res-id (when res-op? (:dao.nao.wgpu/id wired-cmd))
                  valid-req? (word/pair? wired-req)
                  tex-meta (when (and (= :put res-action) (#{:texture :import} res-kind))
                             {:kind res-kind
                              :format (:dao.nao.wgpu/format wired-cmd)
                              :extent (:dao.nao.wgpu/extent wired-cmd)
                              :mips (or (:dao.nao.wgpu/mips wired-cmd) 1)})]
              (swap! state-atom
                     (fn [st]
                       (let [active-epoch? (= submitted-epoch (:epoch st))
                             settled? (and active-epoch? (settled-request? st wired-req))]
                         (-> st
                             (cond-> active-epoch?
                               (advance-last-request wired-req))
                             (update :in-flight conj
                                     {:epoch submitted-epoch
                                      :request wired-req
                                      :digest digest})
                             (cond->
                               (and active-epoch? (some? wired-req) (not settled?))
                               (update :pending-submissions conj [submitted-epoch wired-req])

                               (and active-epoch? valid-req? (not settled?) (#{:put :release} res-action) (some? res-id))
                               (-> (update :pending-resource-ops conj
                                           (cond-> {:epoch submitted-epoch
                                                    :request wired-req
                                                    :action res-action
                                                    :id res-id}
                                             (= :put res-action) (assoc :meta tex-meta)))
                                   reconcile-resources))))))))
          r)))))


;; =============================================================================
;; Device facts: every fact is scoped to the epoch it carries
;; =============================================================================

(defn- session-lost?
  "A :lost fact with no request correlation is the device declaring its whole
   epoch lost; one carrying a request reports that request's own loss."
  [fact]
  (and (= :dao.nao.wgpu/lost (:dao.nao.wgpu/event fact))
       (not (contains? fact :dao.nao.wgpu/request))))


(defn- consume-fact
  "Pure transition for one device fact read at `cursor`. The fact's epoch scopes
   it: uncertainty is recorded under that epoch and quarantines only an epoch
   still negotiated there or later; a session-scoped :lost for the negotiated
   epoch, or a :ready for a newer one, voids the negotiation. Facts of older
   epochs, replayed after a rebind or delivered late, never touch a newer session."
  [s cursor fact]
  (if-not (map? fact)
    (assoc s :facts-cursor cursor)
    (let [epoch (:dao.nao.wgpu/epoch fact)
          cmd-epoch (fact-command-epoch fact)
          active (:epoch s)
          event (:dao.nao.wgpu/event fact)
          scoped (word/u32? epoch)
          base (-> s
                   (assoc :facts-cursor cursor)
                   (observe-device-epoch epoch)
                   (cond-> (= cmd-epoch active)
                     (advance-last-request (:dao.nao.wgpu/request fact))))]
      (cond
        (= :dao.nao.wgpu/acceptance-unknown event)
        (if (or scoped (some? active))
          (mark-request-uncertain base
                                  (or epoch active)
                                  (:dao.nao.wgpu/request fact)
                                  nil
                                  :acceptance-unknown)
          base)

        (session-lost? fact)
        (if-not scoped
          base
          (let [recorded (update base
                                 :lost
                                 (fn [prev]
                                   (if (or (nil? prev) (>= epoch (:dao.nao.wgpu/epoch prev)))
                                     {:dao.nao.wgpu/epoch epoch
                                      :dao.nao.wgpu/reason (:dao.nao.wgpu/reason fact)}
                                     prev)))]
            (if (or (nil? active) (>= epoch active))
              (lose-negotiation recorded :lost (:dao.nao.wgpu/reason fact))
              recorded)))

        (= :dao.nao.wgpu/ready event)
        (if-not scoped
          base
          (let [recorded (update base
                                 :advertised
                                 (fn [prev]
                                   (if (or (nil? prev) (>= epoch (:dao.nao.wgpu/epoch prev)))
                                     (select-keys fact [:dao.nao.wgpu/epoch
                                                        :dao.nao.wgpu/limits
                                                        :dao.nao.wgpu/features])
                                     prev)))]
            (if (and (some? active) (> epoch active))
              (lose-negotiation recorded :epoch-advanced nil)
              recorded)))

        (= :dao.nao.wgpu/dispatched event)
        (if (and (= epoch active) (some? (:dao.nao.wgpu/sequence fact)))
          (let [req (:dao.nao.wgpu/request fact)]
            (-> base
                (assoc-in [:device-pending (:dao.nao.wgpu/sequence fact)] req)
                (advance-device-last-request req)
                (cond-> (some? req)
                  (update :pending-submissions disj [epoch req]))))
          base)

        (= :dao.nao.wgpu/submitted event)
        (if (= epoch active)
          (let [req (:dao.nao.wgpu/request fact)]
            (-> base
                (advance-device-last-request req)
                (settle-pending-resource-op epoch req)))
          base)

        (contains? #{:dao.nao.wgpu/refused :dao.nao.wgpu/execution-failed} event)
        (if (= epoch active)
          (let [req (:dao.nao.wgpu/request fact)]
            (cond-> (rollback-pending-resource-op base cmd-epoch req)
              (and (= :dao.nao.wgpu/execution-failed event)
                   (= cmd-epoch active))
              (advance-device-last-request req)

              (and (some? cmd-epoch) (some? req))
              (update :pending-submissions disj [cmd-epoch req])))
          base)

        (= :dao.nao.wgpu/lost event)
        (if (and (= epoch active) (some? (:dao.nao.wgpu/request fact)))
          (let [req (:dao.nao.wgpu/request fact)]
            (-> (rollback-pending-resource-op base epoch req)
                (update :pending-submissions disj [epoch req])
                (update :device-pending
                        (fn [dp]
                          (into {} (remove #(= req (val %))) dp)))))
          base)

        (= :dao.nao.wgpu/completed event)
        (if (and (= epoch active) (word/pair? (:dao.nao.wgpu/sequence fact)))
          (let [done-seq (:dao.nao.wgpu/sequence fact)]
            (update base :device-pending
                    (fn [dp]
                      (into {}
                            (remove (fn [[sq _]]
                                      (and (word/pair? sq)
                                           (word/<=? sq done-seq))))
                            dp))))
          base)

        :else
        base))))


(defn- consume-facts-gap
  "Pure transition for a facts gap: the ring evicted device evidence before it was
   read, which is epoch loss for the negotiated epoch. Submissions freeze under
   quarantine and the gap is recorded for reconciliation; nothing resumes past it
   as though nothing were lost."
  [s cursor gap]
  (let [resume (:dao.stream/cursor gap)
        recorded (-> s
                     (assoc :facts-cursor resume)
                     (update :facts-gaps conj
                             {:reason :facts-gap
                              :dao.nao.wgpu/epoch (:epoch s)
                              :dao.nao.wgpu/device-epoch (:device-epoch s)
                              :from-cursor cursor
                              :resume-cursor resume}))]
    (if (some? (:epoch s))
      (mark-epoch-uncertain recorded (:epoch s) :facts-gap)
      recorded)))


(defn poll-facts!
  "Poll the remote facts stream over dao.stream.remote, returning a vector of
   newly observed device facts. Interprets each by the epoch it carries: an
   :acceptance-unknown fact quarantines its own epoch so nothing in it is
   retried; a session-scoped :lost for the negotiated epoch, or a :ready for a
   newer one, voids the negotiation; and a gap, evidence overwritten before it
   was read, freezes the negotiated epoch under quarantine and is recorded in
   :facts-gaps instead of being resumed past."
  [client]
  (drain-events! client)
  (let [state-atom (:state client)
        refl (:facts @state-atom)]
    (when (nil? (:facts-cursor @state-atom))
      (let [c (stream/cursor refl :dao.stream/oldest)]
        (if (= :dao.stream/ok (:dao.stream/outcome c))
          (swap! state-atom assoc :facts-cursor (:dao.stream/cursor c))
          (when-let [loss-reason (terminal-stream-loss-reason c)]
            (handle-transport-loss! state-atom loss-reason)))))
    (if-let [cursor (:facts-cursor @state-atom)]
      (loop [cursor cursor
             out []]
        (let [r (stream/next refl cursor)]
          (case (:dao.stream/outcome r)
            :dao.stream/ok
            (do
              (swap! state-atom consume-fact (:dao.stream/cursor r) (:dao.stream/value r))
              (recur (:dao.stream/cursor r) (conj out (:dao.stream/value r))))

            :dao.stream/gap
            (do
              (swap! state-atom consume-facts-gap cursor r)
              (recur (:dao.stream/cursor r) out))

            (do
              (when-let [loss-reason (terminal-stream-loss-reason r)]
                (handle-transport-loss! state-atom loss-reason))
              out))))
      [])))


(defn step-link!
  "Advance the dao.stream.remote link clock to `now` (for timeout/expiry handling)
   and drain any resulting append-unknown / channel-expired events."
  [client now]
  (let [{:keys [links channel]} @(:state client)
        res ((:step links) channel now)]
    (drain-events! client)
    res))


(defn rebind-channel!
  "Attach the client to a fresh dao.stream.remote channel after disconnect/reconnect.
   Resets negotiation state to :unnegotiated so a fresh handshake is required, clears
   :transport-disconnected? so negotiation can proceed on the replacement transport,
   and drops any handshake still pending: it was requested over the channel just closed.
   Replies retained from earlier handshakes are drained, never consumed. The device
   epochs and quarantine already observed carry over, so only a handshake that
   negotiates a strictly newer epoch resolves them."
  [client new-channel new-end]
  (let [state-atom (:state client)
        {:keys [identities remote-opts events-ring control control-replies cmds facts]} @state-atom]
    (doseq [h [control control-replies cmds facts]]
      (when h (stream/close! h)))
    (drain-events! client)
    (let [refls (attach-reflections new-channel new-end identities remote-opts events-ring)]
      (swap! state-atom assoc
             :channel new-channel
             :links (:links refls)
             :control (:control refls)
             :control-replies (:control-replies refls)
             :cmds (:cmds refls)
             :facts (:facts refls)
             :control-cursor nil
             :facts-cursor nil
             :status :unnegotiated
             :transport-disconnected? false
             :contract nil
             :refusal nil
             :pending-handshake nil
             :in-flight [])
      {:dao.stream/outcome :dao.stream/ok})))


(defn close-client!
  "Close all remote reflection handles held by `client`."
  [client]
  (let [{:keys [control control-replies cmds facts events-ring]} @(:state client)]
    (doseq [h [control control-replies cmds facts events-ring]]
      (when h (stream/close! h)))
    (stream/ok-result)))


;; =============================================================================
;; In-process channel & synchronous pump helpers (portable across all runtimes)
;; =============================================================================

(defn make-channel
  "Create an in-process bidirectional dao.stream.ringbuffer channel pair for
   dao.stream.remote tests and local/remote differential harnesses."
  ([] (make-channel 128))
  ([capacity]
   (let [ab (make-ring capacity)
         ba (make-ring capacity)
         cd {:dao.stream/type :dao.nao.wgpu.remote/channel
             :dao.stream/identity (str (random-uuid))}
         mirror-cur (:dao.stream/cursor (stream/cursor ab :dao.stream/oldest))]
     {:channel cd
      :ab ab
      :ba ba
      :client-end {:reader ba :writer ab}
      :server-end {:reader ab :writer ba}
      :mirror-cursor (atom mirror-cur)})))


(defn pump!
  "Drive bounded mirror + client poll rounds over an in-process channel pair until
   quiescent (or `max-rounds` reached).
   Returns {:facts [...] :negotiation reply-or-nil :events [...]}."
  ([server client chan] (pump! server client chan 64))
  ([server client {:keys [server-end mirror-cursor]} max-rounds]
   (loop [n max-rounds idle 0 facts [] events [] neg nil]
     (if (or (zero? n) (>= idle 2))
       {:facts facts :events events :negotiation neg}
       (let [cur-before @mirror-cursor
             cur-after (swap! mirror-cursor
                              #(serve-step! server (:reader server-end) % (:writer server-end)))
             ev (drain-events! client)
             ng (poll-negotiation! client)
             fs (poll-facts! client)
             has-neg? (contains? ng :dao.nao.wgpu.remote/status)
             ng' (if has-neg? ng neg)
             progressed? (or (not= cur-before cur-after)
                             (seq ev)
                             has-neg?
                             (seq fs))]
         (recur (dec n)
                (if progressed? 0 (inc idle))
                (into facts fs)
                (into events ev)
                ng'))))))


(defn negotiate!
  "Perform a complete synchronous negotiation-before-compile handshake over `chan`
   without draining the device facts stream. Returns the device's reply to this
   handshake: a negotiated or refused one, a typed :transport-disconnected refusal
   when the transport is terminally disconnected, or a reply stating that the
   handshake was discarded (:dao.nao.wgpu.remote/status :discarded-reply). Returns
   :dao.stream/blocked when no reply arrives in time."
  [server client {:keys [server-end mirror-cursor]} requested-capabilities]
  (let [req (request-negotiation! client requested-capabilities)]
    (if (= :dao.stream/refused (:dao.stream/outcome req))
      req
      (loop [n 32]
        (if (zero? n)
          {:dao.stream/outcome :dao.stream/blocked}
          (do
            (swap! mirror-cursor
                   #(serve-step! server (:reader server-end) % (:writer server-end)))
            (drain-events! client)
            (let [ng (poll-negotiation! client)]
              (if (or (contains? ng :dao.nao.wgpu.remote/status)
                      (terminal-stream-loss-reason ng))
                ng
                (recur (dec n))))))))))
