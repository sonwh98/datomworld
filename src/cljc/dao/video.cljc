(ns dao.video
  "Portable video sample descriptor, local provider lease, and bounded decoder
   pool interface (dao.postgraphics v11 §3.3, P4-R6).

   Design invariants:
   - Sample descriptors are pure semantic metadata keyed by [stream generation pts].
   - Decoded bytes and lease tokens stay strictly local and are NEVER appended
     to semantic logs.
   - Local provider leases carry explicit color-space facts and :completed-steps
     conversion ownership.
   - Decoder pool, frame queue, active leases, and resident bytes are explicitly
     bounded with an authored backpressure policy (:drop-oldest, :drop-newest,
     or :wait-bounded within display deadline). Unbounded allocation is refused.
   - D5: Tier 1/2 pre-tone-map color conversions only; Tier 3 HDR requests
     (tone-map, bloom, iterative/threshold HDR) are refused with :tier3-hdr-blocked."
  (:require [dao.host.bytes :as host-bytes]
            [dao.stream :as stream]))


;; =============================================================================
;; Vocabulary & Schema Constants
;; =============================================================================

(def valid-primaries
  #{:bt709 :bt2020})


(def valid-matrices
  #{:bt709 :bt2020})


(def valid-transfers
  #{:sdr :srgb :linear :pq :hlg})


(def valid-ranges
  #{:limited :full})


(def valid-chroma-sitings
  #{:center :left :top-left})


(def valid-alphas
  #{:opaque :straight :premultiplied})


(def yuv-pixel-formats
  #{:nv12 :p010 :r8-rg8 :r16uint})


(def rgb-pixel-formats
  #{:rgba8unorm :rgba16float})


(def valid-pixel-formats
  (into yuv-pixel-formats rgb-pixel-formats))


(def valid-modes
  #{:live :vod})


(def valid-policies
  #{:drop-oldest :drop-newest :wait-bounded})


(def valid-hdr-tiers
  #{:sdr :tier-1 :tier-2})


(def tier3-tier-values
  #{:tier-3 :tier3 3})


(def valid-delivered-spaces
  #{:bt709 :bt2020 :srgb :linear-bt709 :linear-bt2020 :yuv-bt709 :yuv-bt2020})


(def valid-conversion-owners
  "Closed set of recognized conversion ownership declarations."
  #{:provider :decoder :browser :host :compiler})


(def canonical-steps
  "Ordered conversion steps from native YUV planes to working linear space
   (BT.709 linear premultiplied, 1.0 = 203 nits reference white)."
  [:range-expand
   :chroma-reconstruct
   :matrix-convert
   :transfer-decode
   :luminance-normalize
   :primary-convert
   :premultiply])


(def step-aliases
  "Maps canonical step keywords and short aliases to canonical step names."
  {:range :range-expand
   :range-expand :range-expand
   :chroma-upsample :chroma-reconstruct
   :chroma-reconstruct :chroma-reconstruct
   :matrix :matrix-convert
   :matrix-convert :matrix-convert
   :transfer :transfer-decode
   :eotf :transfer-decode
   :transfer-decode :transfer-decode
   :luminance :luminance-normalize
   :luminance-normalize :luminance-normalize
   :primaries :primary-convert
   :primary-convert :primary-convert
   :premultiply :premultiply
   :encode-srgb :encode-srgb
   :unpremultiply :unpremultiply})


(def tier3-steps
  "Forbidden Tier 3 HDR / post-tone-map operations (blocked by D5)."
  #{:tone-map :bloom :iterative-hdr :iterative-filter :threshold-filter :multipass-hdr})


(def local-only-keys
  "Keys that hold local-only decoded payloads or opaque lease tokens and must
   NEVER enter semantic descriptors or semantic logs."
  #{:bytes :decoded-bytes :planes :plane-bytes :data :buffer :pixel-data
    :local-bytes :lease :lease-token :token :handle :native-handle
    :provider-handle})


(def semantic-descriptor-keys
  [:stream :generation :pts :duration :timescale :clock :mode :extent
   :primaries :matrix :transfer :range :chroma-siting :alpha :pixel-format
   :crop :hdr-tier])


(def source-color-fact-keys
  [:primaries :matrix :transfer :range :chroma-siting :alpha :pixel-format :hdr-tier])


(def delivered-color-fact-keys
  [:delivered-space :delivered-transfer :premultiplied-in])


(def color-fact-keys
  [:primaries :matrix :transfer :range :chroma-siting :alpha :pixel-format
   :delivered-space :delivered-transfer :premultiplied-in :hdr-tier])


(def ^:private source-color-fact-key-set
  (set source-color-fact-keys))


(def ^:private color-fact-key-set
  (set color-fact-keys))


(def allowed-descriptor-keys
  "Closed set of semantic keys permitted in a validated sample descriptor."
  (set (concat semantic-descriptor-keys color-fact-keys [:sample-key])))


;; =============================================================================
;; Helpers & Predicates
;; =============================================================================

(defn- pos-int-val?
  [x]
  (and (integer? x) (pos? x)))


(defn- non-neg-int-val?
  [x]
  (and (integer? x) (not (neg? x))))


(defn- binary-payload?
  [x]
  (or (host-bytes/bytes? x)
      #?(:cljd false
         :cljs (instance? js/ArrayBuffer x)
         :clj false)))


(defn- lease-token-value?
  [x]
  (and (keyword? x)
       (contains? #{"lease" "token"} (namespace x))))


(defn- stream-id?
  [x]
  (and (not (lease-token-value? x))
       (or (keyword? x) (symbol? x) (and (string? x) (pos? (count x))))))


(defn- clock-id?
  [x]
  (stream-id? x))


(defn- valid-extent?
  [extent]
  (and (vector? extent)
       (= 2 (count extent))
       (pos-int-val? (nth extent 0))
       (pos-int-val? (nth extent 1))))


(defn- valid-crop?
  [crop]
  (and (vector? crop)
       (= 4 (count crop))
       (every? number? crop)
       (let [[x y w h] crop]
         (and (<= 0 x 1) (<= 0 y 1)
              (pos? w) (pos? h)
              (<= (+ x w) 1) (<= (+ y h) 1)))))


(defn contains-local-only?
  "Returns true if x (recursively across maps and collections) contains any
   local-only key, binary byte payload, or opaque lease/token identifier."
  [x]
  (cond
    (binary-payload? x) true
    (lease-token-value? x) true

    (map? x)
    (boolean
      (some (fn [[k v]]
              (or (contains? local-only-keys k)
                  (contains-local-only? k)
                  (contains-local-only? v)))
            x))

    (coll? x)
    (boolean (some contains-local-only? x))

    :else false))


(defn local-only-keys-present
  "Returns the set of forbidden local-only keys found anywhere in x."
  [x]
  (cond
    (map? x)
    (reduce-kv (fn [acc k v]
                 (let [acc (if (contains? local-only-keys k) (conj acc k) acc)]
                   (into acc (local-only-keys-present v))))
               #{}
               x)

    (coll? x)
    (reduce (fn [acc elem] (into acc (local-only-keys-present elem))) #{} x)

    :else #{}))


;; =============================================================================
;; D5: Tier 3 HDR Guard (Pre-Tone-Map Tier 1/2 Only)
;; =============================================================================

(defn- enabled-flag?
  [v]
  (and (some? v)
       (not (false? v))
       (not (contains? #{:none :disabled} v))
       (not (and (number? v) (zero? v)))))


(defn tier3-hdr-request?
  "Returns true if x (recursively across nested maps and collections) requests
   any Tier 3 HDR operation (tone-map, bloom, iterative/threshold/multipass HDR),
   which is blocked under D5. Inspects all declarations independently so one
   field cannot mask another."
  [x]
  (cond
    (map? x)
    (let [steps (concat (when (coll? (:completed-steps x)) (:completed-steps x))
                        (when (coll? (:requested-steps x)) (:requested-steps x)))]
      (boolean
        (or (contains? tier3-tier-values (:hdr-tier x))
            (contains? tier3-tier-values (:tier x))
            (enabled-flag? (:tone-map x))
            (enabled-flag? (:bloom x))
            (some #(enabled-flag? (get x %))
                  [:iterative-hdr :iterative-filter :threshold-filter :multipass-hdr])
            (some #(contains? tier3-steps %) steps)
            (some tier3-hdr-request? (vals x)))))

    (coll? x)
    (boolean (some tier3-hdr-request? x))

    :else false))


(defn check-hdr-tier
  "Enforces D5: admits SDR and Tier 1/2 pre-tone-map requests; refuses Tier 3
   HDR requests with {:status :refused :reason :tier3-hdr-blocked ...}."
  [x]
  (if (tier3-hdr-request? x)
    {:status :refused
     :reason :tier3-hdr-blocked
     :detail "Tier 3 HDR (tone-map, bloom, iterative/threshold HDR) is blocked until pinned by amendment (D5)"}
    (let [facts (if (map? (:color-facts x)) (:color-facts x) x)
          explicit-tier (or (:hdr-tier x) (:hdr-tier facts))
          hdr? (or (contains? #{:pq :hlg :linear} (:transfer facts))
                   (= :bt2020 (:primaries facts)))
          resolved (cond
                     (contains? #{:tier-1 :tier-2 :sdr} explicit-tier) explicit-tier
                     hdr? :tier-2
                     :else :sdr)]
      {:status :ok :hdr-tier resolved})))


;; =============================================================================
;; Sample Keys, Color-Space Facts, and Conversion Ownership
;; =============================================================================

(defn sample-key
  "Returns the canonical [stream generation pts] key for a sample descriptor
   or lease, or nil if any component is invalid."
  [{:keys [stream generation pts]}]
  (when (and (stream-id? stream)
             (non-neg-int-val? generation)
             (non-neg-int-val? pts))
    [stream generation pts]))


(defn validate-color-facts
  "Validates explicit color-space facts required for media conversion.
   Fails closed on Tier 3 HDR or missing/invalid color-space facts."
  [facts]
  (if-not (map? facts)
    {:status :refused :reason :invalid-color-facts :detail "Color facts must be a map"}
    (let [tier-check (check-hdr-tier facts)]
      (if (= :refused (:status tier-check))
        tier-check
        (let [primaries (:primaries facts)
              pixel-format (:pixel-format facts)
              yuv? (contains? yuv-pixel-formats pixel-format)
              rgb? (contains? rgb-pixel-formats pixel-format)
              matrix (if (contains? facts :matrix) (:matrix facts) primaries)
              transfer (:transfer facts)
              video-range (if (and rgb? (= :linear transfer) (not (contains? facts :range)))
                            :full
                            (:range facts))
              chroma-siting (:chroma-siting facts)
              alpha (if (contains? facts :alpha) (:alpha facts) :opaque)
              premultiplied-in (:premultiplied-in facts)]
          (cond
            (not (contains? valid-pixel-formats pixel-format))
            {:status :refused :reason :invalid-color-facts :field :pixel-format :value pixel-format}

            (not (contains? valid-primaries primaries))
            {:status :refused :reason :invalid-color-facts :field :primaries :value primaries}

            (not (contains? valid-matrices matrix))
            {:status :refused :reason :invalid-color-facts :field :matrix :value matrix}

            (not (contains? valid-transfers transfer))
            {:status :refused :reason :invalid-color-facts :field :transfer :value transfer}

            (not (contains? valid-ranges video-range))
            {:status :refused :reason :invalid-color-facts :field :range :value video-range}

            (and yuv? (not (contains? valid-chroma-sitings chroma-siting)))
            {:status :refused :reason :invalid-color-facts :field :chroma-siting :value chroma-siting}

            (and (contains? facts :chroma-siting)
                 (not (contains? valid-chroma-sitings chroma-siting)))
            {:status :refused :reason :invalid-color-facts :field :chroma-siting :value chroma-siting}

            (not (contains? valid-alphas alpha))
            {:status :refused :reason :invalid-color-facts :field :alpha :value alpha}

            (and (= :premultiplied alpha)
                 (nil? premultiplied-in))
            {:status :refused
             :reason :invalid-color-facts
             :field :premultiplied-in
             :value premultiplied-in
             :detail ":alpha :premultiplied requires explicit :premultiplied-in (:linear-domain or :encoded-domain)"}

            (and (not= :premultiplied alpha)
                 (contains? facts :premultiplied-in)
                 (some? premultiplied-in))
            {:status :refused
             :reason :invalid-color-facts
             :field :premultiplied-in
             :value premultiplied-in
             :detail ":premultiplied-in is only valid when :alpha is :premultiplied"}

            (and (contains? facts :premultiplied-in)
                 (some? premultiplied-in)
                 (not (contains? #{:linear-domain :encoded-domain} premultiplied-in)))
            {:status :refused :reason :invalid-color-facts :field :premultiplied-in :value premultiplied-in}

            (and (contains? facts :delivered-space)
                 (not (contains? valid-delivered-spaces (:delivered-space facts))))
            {:status :refused :reason :invalid-color-facts :field :delivered-space :value (:delivered-space facts)}

            (and (contains? facts :delivered-transfer)
                 (not (contains? valid-transfers (:delivered-transfer facts))))
            {:status :refused :reason :invalid-color-facts :field :delivered-transfer :value (:delivered-transfer facts)}

            (and (contains? facts :hdr-tier)
                 (some? (:hdr-tier facts))
                 (not (contains? valid-hdr-tiers (:hdr-tier facts))))
            {:status :refused :reason :invalid-color-facts :field :hdr-tier :value (:hdr-tier facts)}

            :else
            {:status :ok
             :hdr-tier (:hdr-tier tier-check)
             :color-facts (cond-> {:primaries primaries
                                   :matrix matrix
                                   :transfer transfer
                                   :range video-range
                                   :alpha alpha
                                   :pixel-format pixel-format
                                   :hdr-tier (:hdr-tier tier-check)}
                            (some? chroma-siting) (assoc :chroma-siting chroma-siting)
                            (some? premultiplied-in) (assoc :premultiplied-in premultiplied-in)
                            (contains? facts :delivered-space)
                            (assoc :delivered-space (:delivered-space facts))
                            (contains? facts :delivered-transfer)
                            (assoc :delivered-transfer (:delivered-transfer facts)))}))))))


(def canonical-step-order
  "Canonical execution order for conversion steps, including optional sRGB
   re-encoding and encoded-domain unpremultiply steps."
  [:range-expand
   :chroma-reconstruct
   :matrix-convert
   :transfer-decode
   :luminance-normalize
   :primary-convert
   :encode-srgb
   :premultiply
   :unpremultiply])


(def ^:private pre-encode-step-order
  [:range-expand
   :chroma-reconstruct
   :matrix-convert
   :unpremultiply
   :transfer-decode
   :luminance-normalize
   :primary-convert
   :encode-srgb
   :premultiply])


(def ^:private canonical-step-rank
  (into {} (map-indexed (fn [idx step] [step idx]) canonical-step-order)))


(defn- first-index
  [coll pred]
  (first (keep-indexed (fn [idx item] (when (pred item) idx)) coll)))


(defn- sequential-step-ranks
  "Returns canonical integer ordering ranks for sequential :completed-steps.
   :unpremultiply sits between :matrix-convert (20) and :transfer-decode (30)
   before :encode-srgb, or after :encode-srgb/:premultiply (80) once
   :encode-srgb has occurred."
  [mapped]
  (let [encode-idx (first-index mapped #(= :encode-srgb %))]
    (mapv (fn [idx step]
            (if (and (= :unpremultiply step)
                     (or (nil? encode-idx) (< idx encode-idx)))
              25
              (* 10 (get canonical-step-rank step))))
          (range)
          mapped)))


(defn- transfers-compatible?
  [t1 t2]
  (or (= t1 t2)
      (= #{:sdr :srgb} #{t1 t2})))


(defn normalize-completed-steps
  "Validates and canonicalizes :completed-steps conversion ownership.
   Fails closed with :unknown-conversion-ownership if ownership is not a
   recognized owner, missing, non-collection, contains unknown steps, or
   declares an out-of-order / duplicate sequential conversion history; fails
   with :tier3-hdr-blocked if any Tier 3 HDR step is present."
  ([completed-steps]
   (normalize-completed-steps completed-steps :provider))
  ([completed-steps ownership]
   (cond
     (not (contains? valid-conversion-owners ownership))
     {:status :refused
      :reason :unknown-conversion-ownership
      :ownership ownership
      :detail "Conversion ownership must be a recognized owner"}

     (nil? completed-steps)
     {:status :refused
      :reason :unknown-conversion-ownership
      :detail "Missing :completed-steps declaration"}

     (not (or (set? completed-steps) (sequential? completed-steps)))
     {:status :refused
      :reason :unknown-conversion-ownership
      :detail ":completed-steps must be a set or sequential collection"}

     (some #(contains? tier3-steps %) completed-steps)
     {:status :refused
      :reason :tier3-hdr-blocked
      :detail "Tier 3 HDR step is blocked under D5"
      :steps (vec (filter #(contains? tier3-steps %) completed-steps))}

     :else
     (let [unknown (vec (remove #(contains? step-aliases %) completed-steps))]
       (if (seq unknown)
         {:status :refused
          :reason :unknown-conversion-ownership
          :detail "Unknown conversion step(s) in :completed-steps"
          :unknown-steps unknown}
         (let [mapped (mapv #(get step-aliases %) completed-steps)
               ranks (sequential-step-ranks mapped)]
           (cond
             (and (sequential? completed-steps)
                  (>= (count ranks) 2)
                  (not (apply < ranks)))
             {:status :refused
              :reason :unknown-conversion-ownership
              :detail "Sequential :completed-steps must be strictly monotonic in canonical conversion order"
              :steps mapped}

             (and (set? completed-steps)
                  (some #{:encode-srgb} mapped)
                  (some #{:unpremultiply} mapped))
             {:status :refused
              :reason :unknown-conversion-ownership
              :detail "Unordered :completed-steps set containing both :encode-srgb and :unpremultiply is ambiguous; pass a sequential collection to disambiguate order"
              :steps mapped}

             :else
             (let [;; Completing :matrix-convert on YUV inherently requires/includes :range-expand.
                   expanded (if (and (some #{:matrix-convert} mapped)
                                     (not (some #{:range-expand} mapped)))
                              (into [:range-expand] mapped)
                              mapped)
                   step-set (set expanded)
                   encode-idx (first-index mapped #(= :encode-srgb %))
                   first-unpremul-idx (first-index mapped #(= :unpremultiply %))
                   last-unpremul-idx (last (keep-indexed (fn [idx item]
                                                           (when (= :unpremultiply item) idx))
                                                         mapped))
                   pre-encode-unpremul? (and (contains? step-set :unpremultiply)
                                             (or (not (contains? step-set :encode-srgb))
                                                 (and (sequential? completed-steps)
                                                      (some? first-unpremul-idx)
                                                      (< first-unpremul-idx encode-idx))))
                   post-encode-unpremul? (and (contains? step-set :unpremultiply)
                                              (contains? step-set :encode-srgb)
                                              (sequential? completed-steps)
                                              (some? last-unpremul-idx)
                                              (> last-unpremul-idx encode-idx))
                   order-vec (if pre-encode-unpremul?
                               pre-encode-step-order
                               canonical-step-order)
                   ordered (cond-> (filterv #(contains? step-set %) order-vec)
                             (and pre-encode-unpremul? post-encode-unpremul?)
                             (conj :unpremultiply))]
               {:status :ok
                :steps ordered
                :step-set step-set}))))))))


(defn validate-conversion-prerequisites
  "Validates that :completed-steps satisfies canonical prerequisite order and
   matches the delivered pixel format and delivered color facts. Fails closed
   with :unknown-conversion-ownership on contradictory or out-of-order claims."
  [color-facts completed-set]
  (let [rgb? (contains? rgb-pixel-formats (:pixel-format color-facts))
        delivered-space (:delivered-space color-facts)
        delivered-transfer (:delivered-transfer color-facts)
        source-transfer (:transfer color-facts)
        transfer-decoded? (contains? completed-set :transfer-decode)
        encoded-srgb? (contains? completed-set :encode-srgb)]
    (cond
      (and rgb? (not (contains? completed-set :matrix-convert)))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "RGB pixel format requires :matrix-convert (and prior YUV steps) to be completed"}

      (and (contains? #{:yuv-bt709 :yuv-bt2020} delivered-space)
           (or rgb? (contains? completed-set :matrix-convert)))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Delivered YUV color space contradicts RGB format or completed :matrix-convert"}

      (and (contains? #{:srgb :linear-bt709 :linear-bt2020} delivered-space)
           (not (contains? completed-set :matrix-convert)))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Delivered RGB/linear color space requires :matrix-convert to be completed"}

      (and (contains? #{:linear-bt709 :linear-bt2020} delivered-space)
           (or (not transfer-decoded?) encoded-srgb?))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Delivered linear color space requires :transfer-decode without :encode-srgb"}

      (and (= :srgb delivered-space)
           transfer-decoded?
           (not encoded-srgb?))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Delivered sRGB color space contradicts completed :transfer-decode without :encode-srgb"}

      (and (= :linear delivered-transfer)
           (or (not transfer-decoded?) encoded-srgb?))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Delivered linear transfer requires :transfer-decode without :encode-srgb"}

      (and (some? delivered-transfer)
           (not= :linear delivered-transfer)
           transfer-decoded?
           (not encoded-srgb?))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Delivered nonlinear transfer contradicts completed :transfer-decode without :encode-srgb"}

      (and (some? delivered-transfer)
           encoded-srgb?
           (not (contains? #{:srgb :sdr} delivered-transfer)))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Delivered transfer after :encode-srgb must be :srgb or :sdr"}

      (and (some? delivered-transfer)
           (not transfer-decoded?)
           (not (transfers-compatible? source-transfer delivered-transfer)))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Delivered transfer contradicts source :transfer when :transfer-decode is not completed"}

      (and (= :srgb delivered-space)
           (some? delivered-transfer)
           (not (contains? #{:srgb :sdr} delivered-transfer)))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Delivered sRGB color space contradicts non-sRGB delivered transfer"}

      (and (= :srgb delivered-space)
           (not transfer-decoded?)
           (not (contains? #{:srgb :sdr} source-transfer)))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Delivered sRGB color space contradicts non-sRGB source transfer when :transfer-decode is not completed"}

      (and (contains? #{:linear-bt709 :linear-bt2020 :linear-srgb} delivered-space)
           (some? delivered-transfer)
           (not= :linear delivered-transfer))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Delivered linear color space contradicts nonlinear delivered transfer"}

      (and (contains? completed-set :chroma-reconstruct)
           (not (contains? completed-set :range-expand)))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Cannot claim :chroma-reconstruct completed without :range-expand"}

      (and (contains? completed-set :matrix-convert)
           (or (not (contains? completed-set :chroma-reconstruct))
               (not (contains? completed-set :range-expand))))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Cannot claim :matrix-convert completed without :range-expand and :chroma-reconstruct"}

      (and (contains? completed-set :transfer-decode)
           (not (contains? completed-set :matrix-convert)))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Cannot claim :transfer-decode completed without :matrix-convert"}

      (and (contains? completed-set :luminance-normalize)
           (not (contains? completed-set :transfer-decode)))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Cannot claim :luminance-normalize completed without :transfer-decode"}

      (and (contains? completed-set :primary-convert)
           (not (contains? completed-set :luminance-normalize)))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Cannot claim :primary-convert completed without :luminance-normalize"}

      (and (contains? completed-set :encode-srgb)
           (not (contains? completed-set :primary-convert)))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Cannot claim :encode-srgb completed without prior :primary-convert"}

      (and (contains? completed-set :premultiply)
           (not (contains? completed-set :primary-convert)))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Cannot claim :premultiply completed without prior :primary-convert"}

      (and (= :premultiplied (:alpha color-facts))
           (= :encoded-domain (:premultiplied-in color-facts))
           transfer-decoded?
           (not encoded-srgb?)
           (not (contains? completed-set :unpremultiply)))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Cannot complete :transfer-decode on :encoded-domain premultiplied pixels without :unpremultiply"}

      (and (contains? completed-set :unpremultiply)
           (not (or (contains? completed-set :encode-srgb)
                    (and (= :premultiplied (:alpha color-facts))
                         (= :encoded-domain (:premultiplied-in color-facts))))))
      {:status :refused
       :reason :unknown-conversion-ownership
       :detail "Cannot claim :unpremultiply completed without :encode-srgb or :encoded-domain premultiplied alpha"}

      :else
      {:status :ok})))


;; =============================================================================
;; Semantic Sample Descriptors (Pure Metadata Only)
;; =============================================================================

(defn validate-descriptor
  "Validates a pure semantic sample descriptor keyed by [stream generation pts]
   against a closed semantic schema. Rejects any local-only fields (decoded
   bytes, byte arrays, lease tokens), unknown keys, invalid fields (including
   :clock), and Tier 3 HDR."
  [desc]
  (cond
    (not (map? desc))
    {:status :refused :reason :invalid-descriptor :detail "Descriptor must be a map"}

    (contains-local-only? desc)
    {:status :refused
     :reason :local-data-in-semantic-descriptor
     :keys (local-only-keys-present desc)
     :detail "Decoded bytes and lease tokens must stay strictly local"}

    :else
    (let [tier-check (check-hdr-tier desc)]
      (if (= :refused (:status tier-check))
        tier-check
        (let [extra-keys (vec (remove #(contains? allowed-descriptor-keys %) (keys desc)))
              k (sample-key desc)
              mode (get desc :mode :live)]
          (cond
            (seq extra-keys)
            {:status :refused
             :reason :invalid-descriptor
             :unknown-keys extra-keys
             :detail "Descriptor contains unrecognized non-semantic keys"}

            (nil? k)
            {:status :refused :reason :invalid-sample-key
             :detail "Descriptor requires valid :stream, non-negative integer :generation, and non-negative integer :pts"}

            (and (contains? desc :sample-key) (not= k (:sample-key desc)))
            {:status :refused :reason :invalid-sample-key :value (:sample-key desc)}

            (not (valid-extent? (:extent desc)))
            {:status :refused :reason :invalid-descriptor :field :extent :value (:extent desc)}

            (not (contains? valid-modes mode))
            {:status :refused :reason :invalid-descriptor :field :mode :value mode}

            (and (contains? desc :duration) (not (pos-int-val? (:duration desc))))
            {:status :refused :reason :invalid-descriptor :field :duration :value (:duration desc)}

            (and (contains? desc :timescale) (not (pos-int-val? (:timescale desc))))
            {:status :refused :reason :invalid-descriptor :field :timescale :value (:timescale desc)}

            (and (contains? desc :clock) (not (clock-id? (:clock desc))))
            {:status :refused :reason :invalid-descriptor :field :clock :value (:clock desc)}

            (and (contains? desc :crop) (not (valid-crop? (:crop desc))))
            {:status :refused :reason :invalid-descriptor :field :crop :value (:crop desc)}

            :else
            (let [cf (validate-color-facts desc)]
              (if (= :refused (:status cf))
                cf
                {:status :ok
                 :key k
                 :descriptor (merge (select-keys desc semantic-descriptor-keys)
                                    (:color-facts cf)
                                    {:mode mode})}))))))))


(defn semantic-descriptor
  "Projects a sample, frame, or lease down to a strictly pure semantic
   descriptor map (stripping all local bytes and lease tokens), then validates
   against the closed semantic schema. Checks D5 Tier 3 HDR before projection."
  [sample-or-lease]
  (if-not (map? sample-or-lease)
    {:status :refused :reason :invalid-descriptor :detail "Input must be a map"}
    (let [tier-check (check-hdr-tier sample-or-lease)]
      (if (= :refused (:status tier-check))
        tier-check
        (let [base (merge (when (map? (:descriptor sample-or-lease))
                            (select-keys (:descriptor sample-or-lease) allowed-descriptor-keys))
                          (when (map? (:color-facts sample-or-lease))
                            (select-keys (:color-facts sample-or-lease) color-fact-keys))
                          (select-keys sample-or-lease semantic-descriptor-keys))
              pure (apply dissoc base local-only-keys)]
          (validate-descriptor pure))))))


(def ^:private append-outcome->refusal-reason
  {:dao.stream/full :stream-full
   :dao.stream/closed :stream-closed
   :dao.stream/invalid-value :stream-invalid-value
   :dao.stream/refused :stream-refused
   :dao.stream/transport-error :stream-transport-error})


(defn publish-descriptor!
  "Appends a pure semantic sample descriptor to a dao.stream handle.
   Fails closed if the payload contains any local-only decoded bytes or lease
   tokens — decoded frames are NEVER appended to semantic logs.
   Returns :status :ok ONLY when (:dao.stream/outcome append-result) is
   :dao.stream/ok; maps all non-ok outcomes to a typed :refused response."
  [stream-handle desc]
  (let [validated (validate-descriptor desc)]
    (if (= :refused (:status validated))
      (if (= :local-data-in-semantic-descriptor (:reason validated))
        (assoc validated :reason :local-data-in-semantic-log)
        validated)
      (let [entry (assoc (:descriptor validated) :sample-key (:key validated))
            res (stream/append! stream-handle entry)
            outcome (:dao.stream/outcome res)]
        (if (= :dao.stream/ok outcome)
          {:status :ok
           :key (:key validated)
           :descriptor entry
           :append-result res}
          {:status :refused
           :reason (get append-outcome->refusal-reason outcome :stream-append-failed)
           :outcome outcome
           :key (:key validated)
           :append-result res})))))


;; =============================================================================
;; Bounded Decoder Pool, Frame Queue, and Local Provider Leases
;; =============================================================================

(defn create-pool
  "Creates a strictly bounded local video decoder pool and lease manager.
   Requires positive integer bounds for :max-decoders, :max-queue, :max-leases,
   and :max-bytes, plus an explicit :policy (:drop-oldest, :drop-newest, or
   :wait-bounded with positive integer :wait-budget-us).
   Refuses unbounded allocation."
  [{:keys [max-decoders max-queue max-leases max-bytes max-retired-leases
           max-aborted-decodes policy wait-budget-us require-reservation?]}]
  (let [retired-cap (if (some? max-retired-leases) max-retired-leases (* 4 (if (pos-int-val? max-leases) max-leases 1)))
        aborted-cap (if (some? max-aborted-decodes) max-aborted-decodes (* 4 (if (pos-int-val? max-decoders) max-decoders 1)))]
    (cond
      (not (pos-int-val? max-decoders))
      {:status :refused :reason :unbounded-allocation :field :max-decoders :value max-decoders}

      (not (pos-int-val? max-queue))
      {:status :refused :reason :unbounded-allocation :field :max-queue :value max-queue}

      (not (pos-int-val? max-leases))
      {:status :refused :reason :unbounded-allocation :field :max-leases :value max-leases}

      (not (pos-int-val? max-bytes))
      {:status :refused :reason :unbounded-allocation :field :max-bytes :value max-bytes}

      (not (pos-int-val? retired-cap))
      {:status :refused :reason :unbounded-allocation :field :max-retired-leases :value max-retired-leases}

      (not (pos-int-val? aborted-cap))
      {:status :refused :reason :unbounded-allocation :field :max-aborted-decodes :value max-aborted-decodes}

      (not (contains? valid-policies policy))
      {:status :refused :reason :invalid-policy :value policy}

      (and (= :wait-bounded policy) (not (pos-int-val? wait-budget-us)))
      {:status :refused :reason :invalid-wait-budget :value wait-budget-us}

      :else
      {:status :ok
       :pool {:bounds {:max-decoders max-decoders
                       :max-queue max-queue
                       :max-leases max-leases
                       :max-bytes max-bytes
                       :max-retired-leases retired-cap
                       :max-aborted-decodes aborted-cap}
              :policy policy
              :wait-budget-us (when (= :wait-bounded policy) wait-budget-us)
              :require-reservation? (boolean require-reservation?)
              :active-decoders 0
              :in-flight []
              :reservations {}
              :next-reservation-id 1
              :aborted-decodes #{}
              :aborted-decode-order []
              :queue []
              :frames {}
              :leases {}
              :retired-leases #{}
              :retired-lease-order []
              :next-lease-id 1
              :used-bytes 0
              :stats {:admitted 0
                      :dropped-oldest 0
                      :dropped-newest 0
                      :waited 0
                      :deadline-refused 0
                      :decodes-cancelled 0
                      :frames-retired 0
                      :leases-acquired 0
                      :leases-released 0
                      :leases-expired 0}}})))


(defn- remove-from-vec
  [v item]
  (filterv #(not= % item) v))


(defn- recompute-used-bytes
  [pool]
  (reduce (fn [acc frame] (+ acc (:byte-size frame)))
          0
          (vals (:frames pool))))


(defn- record-retired-lease
  [pool lease-id]
  (let [cap (get-in pool [:bounds :max-retired-leases])
        order (conj (:retired-lease-order pool) lease-id)]
    (if (> (count order) cap)
      (let [trimmed (into [] (subvec order (- (count order) cap)))]
        (-> pool
            (assoc :retired-lease-order trimmed)
            (assoc :retired-leases (set trimmed))))
      (-> pool
          (assoc :retired-lease-order order)
          (update :retired-leases conj lease-id)))))


(defn- record-aborted-decode
  [pool k]
  (let [cap (get-in pool [:bounds :max-aborted-decodes] 4)
        order (conj (remove-from-vec (:aborted-decode-order pool) k) k)]
    (if (> (count order) cap)
      (let [trimmed (into [] (subvec order (- (count order) cap)))]
        (-> pool
            (assoc :aborted-decode-order trimmed)
            (assoc :aborted-decodes (set trimmed))))
      (-> pool
          (assoc :aborted-decode-order order)
          (assoc :aborted-decodes (set order))))))


(defn- clear-aborted-decode
  [pool k]
  (if (contains? (:aborted-decodes pool) k)
    (let [order (remove-from-vec (:aborted-decode-order pool) k)]
      (-> pool
          (assoc :aborted-decode-order order)
          (assoc :aborted-decodes (set order))))
    pool))


(defn- garbage-collect-frame
  "Removes a frame from :frames and reclaims its bytes if it is neither queued
   nor referenced by any active lease."
  [pool k]
  (let [frame (get-in pool [:frames k])
        queued? (boolean (some #(= % k) (:queue pool)))
        leased? (boolean (seq (:ref-leases frame)))]
    (if (and frame (not queued?) (not leased?))
      (let [p' (update pool :frames dissoc k)]
        (assoc p' :used-bytes (recompute-used-bytes p')))
      pool)))


(defn begin-decode
  "Reserves a bounded decoder slot for sample-key. Refuses upfront if the target
   sample-key is already in-flight or currently referenced by active leases.
   Under decoder saturation, follows the pool's authored policy (:drop-oldest,
   :drop-newest, or :wait-bounded within deadline-us)."
  [pool {:keys [sample-key now-us deadline-us]}]
  (let [max-decoders (get-in pool [:bounds :max-decoders])
        policy (:policy pool)
        now (or now-us 0)
        existing (get-in pool [:frames sample-key])
        in-flight (:in-flight pool)]
    (cond
      (not (and (vector? sample-key) (= 3 (count sample-key))))
      {:status :refused :reason :invalid-sample-key :pool pool}

      (boolean (some #(= % sample-key) in-flight))
      {:status :refused
       :reason :duplicate-in-flight
       :sample-key sample-key
       :detail "Decoder slot already reserved for sample-key"
       :pool pool}

      (and existing (seq (:ref-leases existing)))
      {:status :refused
       :reason :sample-leased
       :sample-key sample-key
       :active-leases (:ref-leases existing)
       :detail "Cannot reserve decoder slot for sample while active leases reference it"
       :pool pool}

      (< (count in-flight) max-decoders)
      (let [new-in-flight (conj in-flight sample-key)
            res-id (keyword "decode-res" (str (:next-reservation-id pool)))]
        {:status :ok
         :sample-key sample-key
         :reservation-id res-id
         :pool (-> pool
                   (clear-aborted-decode sample-key)
                   (assoc :in-flight new-in-flight)
                   (assoc-in [:reservations sample-key] res-id)
                   (update :next-reservation-id inc)
                   (assoc :active-decoders (count new-in-flight)))})

      (= :drop-newest policy)
      {:status :dropped
       :reason :drop-newest
       :sample-key sample-key
       :pool (update-in pool [:stats :dropped-newest] inc)}

      (= :drop-oldest policy)
      (let [evicted (first in-flight)
            rest-in-flight (if (seq in-flight)
                             (into [] (subvec in-flight 1))
                             [])
            new-in-flight (conj rest-in-flight sample-key)
            res-id (keyword "decode-res" (str (:next-reservation-id pool)))]
        {:status :ok
         :sample-key sample-key
         :reservation-id res-id
         :dropped (when evicted [evicted])
         :pool (cond-> (-> pool
                           (clear-aborted-decode sample-key)
                           (assoc :in-flight new-in-flight)
                           (update :reservations #(cond-> %
                                                    evicted (dissoc evicted)
                                                    true (assoc sample-key res-id)))
                           (update :next-reservation-id inc)
                           (assoc :active-decoders (count new-in-flight))
                           (update-in [:stats :dropped-oldest] inc))
                 evicted (record-aborted-decode evicted))})

      (= :wait-bounded policy)
      (let [budget (:wait-budget-us pool)
            wait-until (+ now budget)]
        (if (and (non-neg-int-val? deadline-us)
                 (< now deadline-us)
                 (<= wait-until deadline-us))
          {:status :wait
           :reason :decoder-pool-busy
           :sample-key sample-key
           :wait-until-us wait-until
           :deadline-us deadline-us
           :pool (update-in pool [:stats :waited] inc)}
          {:status :refused
           :reason :deadline-exceeded
           :sample-key sample-key
           :now-us now
           :deadline-us deadline-us
           :wait-budget-us budget
           :pool (update-in pool [:stats :deadline-refused] inc)})))))


(defn cancel-decode
  "Aborts an in-flight decoder reservation for sample-key (or {:sample-key ...
   :reservation-id ...}), immediately freeing the decoder slot for subsequent
   work and recording the key as aborted so any late completion is refused."
  ([pool target]
   (if (map? target)
     (cancel-decode pool (:sample-key target) (:reservation-id target) (contains? target :reservation-id))
     (cancel-decode pool target nil false)))
  ([pool sample-key reservation-id]
   (cancel-decode pool sample-key reservation-id true))
  ([pool sample-key reservation-id has-reservation-id?]
   (let [active-res-id (get-in pool [:reservations sample-key])
         in-flight? (and (some? sample-key) (some #(= % sample-key) (:in-flight pool)))
         match? (and in-flight?
                     (or (not has-reservation-id?)
                         (and (some? reservation-id) (= reservation-id active-res-id))))]
     (if match?
       (let [new-in-flight (remove-from-vec (:in-flight pool) sample-key)]
         (cond-> {:status :ok
                  :cancelled sample-key
                  :pool (-> pool
                            (assoc :in-flight new-in-flight)
                            (update :reservations dissoc sample-key)
                            (assoc :active-decoders (count new-in-flight))
                            (record-aborted-decode sample-key)
                            (update-in [:stats :decodes-cancelled] inc))}
           active-res-id (assoc :reservation-id active-res-id)))
       (cond-> {:status :refused
                :reason :decode-not-found
                :sample-key sample-key
                :pool pool}
         has-reservation-id? (assoc :reservation-id reservation-id))))))


(defn- finish-in-flight
  ([pool k]
   (finish-in-flight pool k nil false))
  ([pool k reservation-id has-reservation-id?]
   (if (and (some? k) (some #(= % k) (:in-flight pool)))
     (let [active-res-id (get-in pool [:reservations k])
           authorized? (if (or (:require-reservation? pool)
                               has-reservation-id?
                               (some? active-res-id))
                         (and (some? reservation-id) (= reservation-id active-res-id))
                         true)]
       (if authorized?
         (let [new-in-flight (remove-from-vec (:in-flight pool) k)]
           (-> pool
               (assoc :in-flight new-in-flight)
               (update :reservations dissoc k)
               (assoc :active-decoders (count new-in-flight))))
         pool))
     pool)))


(defn- valid-sample-key-vec?
  [k]
  (and (vector? k) (= 3 (count k))))


(defn- request-sample-key
  "Best-effort extraction of an identifiable [stream generation pts] sample key
   from an enqueue-frame request or its descriptor, used to retire any reserved
   in-flight decoder slot on early terminal refusals."
  [request]
  (when (map? request)
    (let [descriptor (:descriptor request)]
      (or (when (map? descriptor) (sample-key descriptor))
          (when (and (map? descriptor) (valid-sample-key-vec? (:sample-key descriptor)))
            (:sample-key descriptor))
          (when (valid-sample-key-vec? (:sample-key request))
            (:sample-key request))
          (sample-key request)))))


(defn- frame-fits?
  "Checks whether inserting/replacing sample k of byte-size fits within
   pool's current queue slot and resident byte bounds."
  [pool k byte-size]
  (let [max-queue (get-in pool [:bounds :max-queue])
        max-bytes (get-in pool [:bounds :max-bytes])
        existing (get-in pool [:frames k])
        already-queued? (boolean (some #(= % k) (:queue pool)))
        current-used (recompute-used-bytes pool)
        next-used (+ (- current-used (if existing (:byte-size existing) 0))
                     byte-size)
        slots-ok? (or already-queued? (< (count (:queue pool)) max-queue))
        bytes-ok? (<= next-used max-bytes)]
    (and slots-ok? bytes-ok?)))


(defn- evict-oldest-until-fit
  "Evicts oldest queued frames until sample k of byte-size fits within both
   max-queue and max-bytes, recomputing residency and queue membership after
   each eviction. Returns [pool dropped-keys fit?]."
  [pool k byte-size]
  (loop [p pool
         dropped []]
    (cond
      (frame-fits? p k byte-size)
      [p dropped true]

      (empty? (:queue p))
      [p dropped false]

      :else
      (let [oldest (first (:queue p))
            p' (-> p
                   (assoc :queue (into [] (subvec (:queue p) 1)))
                   (garbage-collect-frame oldest)
                   (update-in [:stats :dropped-oldest] inc))]
        (recur p' (conj dropped oldest))))))


(defn enqueue-frame
  "Admits a decoded local frame into the bounded pool.
   Validates D5 (Tier 3 refusal on full unmerged request), pure descriptor
   metadata, color-space facts, conversion ownership & prerequisites
   (:completed-steps), lease immutability, and byte/slot budgets.
   Local decoded bytes (:local-bytes) are stored strictly in local pool state."
  [pool {:keys [descriptor color-facts completed-steps local-bytes
                byte-size arrival-us start-us end-us now-us deadline-us
                reservation-id]
         :as request}]
  (let [ownership (if (contains? request :ownership) (:ownership request) :provider)
        has-res-id? (contains? request :reservation-id)
        early-k (request-sample-key request)
        tier-check (check-hdr-tier request)]
    (if (= :refused (:status tier-check))
      (assoc tier-check :pool (finish-in-flight pool early-k reservation-id has-res-id?))
      (let [desc-res (validate-descriptor descriptor)]
        (if (= :refused (:status desc-res))
          (assoc desc-res :pool (finish-in-flight pool early-k reservation-id has-res-id?))
          (let [k (:key desc-res)
                desc-map (:descriptor desc-res)
                active-res-id (get-in pool [:reservations k])
                in-flight? (boolean (some #(= % k) (:in-flight pool)))
                aborted? (contains? (:aborted-decodes pool) k)
                decoders-full? (>= (count (:in-flight pool))
                                   (get-in pool [:bounds :max-decoders]))
                reservation-mismatch? (and (or (:require-reservation? pool)
                                               has-res-id?
                                               (some? active-res-id))
                                           (or (not in-flight?)
                                               (nil? reservation-id)
                                               (not= reservation-id active-res-id)))
                unreserved? (or reservation-mismatch?
                                (and (not in-flight?)
                                     (or aborted?
                                         decoders-full?
                                         (:require-reservation? pool))))]
            (if unreserved?
              (cond-> {:status :refused
                       :reason :decode-not-reserved
                       :sample-key k
                       :detail "Sample has no active decoder reservation (evicted, cancelled, drained, or decoder pool at capacity)"
                       :pool pool}
                has-res-id? (assoc :reservation-id reservation-id))
              (let [has-cf? (contains? request :color-facts)
                    cf-map? (map? color-facts)
                    unknown-cf-keys (when (and has-cf? cf-map?)
                                      (vec (remove #(contains? color-fact-key-set %) (keys color-facts))))
                    cf-conflicts (when (and has-cf? cf-map?)
                                   (reduce-kv
                                     (fn [acc fk fv]
                                       (if (and (or (contains? source-color-fact-key-set fk)
                                                    (contains? desc-map fk))
                                                (not= (get desc-map fk) fv))
                                         (assoc acc fk {:descriptor (get desc-map fk)
                                                        :color-facts fv})
                                         acc))
                                     {}
                                     color-facts))]
                (cond
                  (seq unknown-cf-keys)
                  {:status :refused
                   :reason :invalid-color-facts
                   :unknown-keys unknown-cf-keys
                   :detail "Request :color-facts contains unrecognized keys"
                   :pool (finish-in-flight pool k reservation-id has-res-id?)}

                  (seq cf-conflicts)
                  {:status :refused
                   :reason :conflicting-color-facts
                   :conflicts cf-conflicts
                   :detail "Request :color-facts cannot override descriptor source color facts"
                   :pool (finish-in-flight pool k reservation-id has-res-id?)}

                  :else
                  (let [cf-input (cond
                                   (not has-cf?) desc-map
                                   cf-map? (merge desc-map (select-keys color-facts delivered-color-fact-keys))
                                   :else color-facts)
                        cf-res (validate-color-facts cf-input)]
                    (if (= :refused (:status cf-res))
                      (assoc cf-res :pool (finish-in-flight pool k reservation-id has-res-id?))
                      (let [steps-res (normalize-completed-steps completed-steps ownership)]
                        (if (= :refused (:status steps-res))
                          (assoc steps-res :pool (finish-in-flight pool k reservation-id has-res-id?))
                          (let [prereq-res (validate-conversion-prerequisites (:color-facts cf-res) (:step-set steps-res))]
                            (if (= :refused (:status prereq-res))
                              (assoc prereq-res :pool (finish-in-flight pool k reservation-id has-res-id?))
                              (let [max-bytes (get-in pool [:bounds :max-bytes])
                                    policy (:policy pool)
                                    now (or now-us arrival-us 0)
                                    existing (get-in pool [:frames k])]
                                (cond
                                  (not (pos-int-val? byte-size))
                                  {:status :refused :reason :invalid-byte-size :value byte-size
                                   :pool (finish-in-flight pool k reservation-id has-res-id?)}

                                  (> byte-size max-bytes)
                                  {:status :refused :reason :exceeds-byte-budget
                                   :byte-size byte-size :max-bytes max-bytes
                                   :pool (finish-in-flight pool k reservation-id has-res-id?)}

                                  (and existing (seq (:ref-leases existing)))
                                  {:status :refused
                                   :reason :sample-leased
                                   :sample-key k
                                   :active-leases (:ref-leases existing)
                                   :detail "Cannot replace sample while active leases reference it"
                                   :pool (finish-in-flight pool k reservation-id has-res-id?)}

                                  :else
                                  (let [consume-reservation (fn [p]
                                                              (finish-in-flight p k reservation-id has-res-id?))
                                        store-frame (fn [p]
                                                      (let [already-queued-p? (boolean (some #(= % k) (:queue p)))
                                                            frame-entry {:sample-key k
                                                                         :descriptor desc-map
                                                                         :color-facts (:color-facts cf-res)
                                                                         :completed-steps (:steps steps-res)
                                                                         :local-bytes local-bytes
                                                                         :byte-size byte-size
                                                                         :arrival-us (or arrival-us now)
                                                                         :start-us (or start-us 0)
                                                                         :end-us end-us
                                                                         :ref-leases #{}}
                                                            p-stored (-> p
                                                                         (assoc-in [:frames k] frame-entry)
                                                                         (update :queue #(if already-queued-p? % (conj % k)))
                                                                         (update-in [:stats :admitted] inc))]
                                                        (assoc p-stored :used-bytes (recompute-used-bytes p-stored))))]
                                    (if (frame-fits? pool k byte-size)
                                      {:status :ok :sample-key k :pool (-> pool consume-reservation store-frame)}
                                      (case policy
                                        :drop-newest
                                        {:status :dropped
                                         :reason :drop-newest
                                         :sample-key k
                                         :pool (-> pool
                                                   consume-reservation
                                                   (update-in [:stats :dropped-newest] inc))}

                                        :drop-oldest
                                        (let [[p' dropped fit?] (evict-oldest-until-fit pool k byte-size)]
                                          (if fit?
                                            {:status :ok
                                             :sample-key k
                                             :dropped dropped
                                             :pool (-> p' consume-reservation store-frame)}
                                            {:status :refused
                                             :reason :byte-budget-exhausted
                                             :sample-key k
                                             :dropped dropped
                                             :pool (consume-reservation p')}))

                                        :wait-bounded
                                        (let [budget (:wait-budget-us pool)
                                              wait-until (+ now budget)]
                                          (if (and (non-neg-int-val? deadline-us)
                                                   (< now deadline-us)
                                                   (<= wait-until deadline-us))
                                            (cond-> {:status :wait
                                                     :reason :backpressure
                                                     :sample-key k
                                                     :wait-until-us wait-until
                                                     :deadline-us deadline-us
                                                     :pool (update-in pool [:stats :waited] inc)}
                                              active-res-id (assoc :reservation-id active-res-id))
                                            {:status :refused
                                             :reason :deadline-exceeded
                                             :sample-key k
                                             :now-us now
                                             :deadline-us deadline-us
                                             :wait-budget-us budget
                                             :pool (-> pool
                                                       consume-reservation
                                                       (update-in [:stats :deadline-refused] inc))}))))))))))))))))))))))


(defn acquire-lease
  "Acquires a bounded local provider lease for a resident sample [stream generation pts].
   The returned lease carries explicit color-space facts and :completed-steps
   conversion ownership; decoded bytes remain in the local pool."
  [pool sample-key {:keys [now-us ttl-us expires-us]}]
  (let [frame (get-in pool [:frames sample-key])
        max-leases (get-in pool [:bounds :max-leases])
        now (or now-us 0)
        exp (or expires-us (when (non-neg-int-val? ttl-us) (+ now ttl-us)))]
    (cond
      (nil? frame)
      {:status :refused :reason :sample-not-found :sample-key sample-key :pool pool}

      (>= (count (:leases pool)) max-leases)
      {:status :refused :reason :lease-pool-exhausted
       :active-leases (count (:leases pool)) :max-leases max-leases :pool pool}

      (not (and (non-neg-int-val? exp) (<= now exp)))
      {:status :refused :reason :invalid-lease-expiry :now-us now :expires-us exp :pool pool}

      :else
      (let [id-num (:next-lease-id pool)
            lease-id (keyword "lease" (str "video-" id-num))
            token (keyword "token" (str "local-" id-num))
            [stream generation pts] sample-key
            lease {:lease lease-id
                   :token token
                   :sample-key sample-key
                   :stream stream
                   :generation generation
                   :pts pts
                   :color-facts (:color-facts frame)
                   :completed-steps (:completed-steps frame)
                   :issued-us now
                   :expires-us exp
                   :start-us (:start-us frame)
                   :end-us (:end-us frame)
                   :byte-size (:byte-size frame)
                   :state :active}
            pool' (-> pool
                      (assoc-in [:leases lease-id] lease)
                      (update-in [:frames sample-key :ref-leases] (fnil conj #{}) lease-id)
                      (update :next-lease-id inc)
                      (update-in [:stats :leases-acquired] inc))]
        {:status :ok :lease lease :pool pool'}))))


(defn local-bytes
  "Strictly local lookup of decoded plane bytes for an active, unexpired lease."
  ([pool lease-id]
   (local-bytes pool lease-id nil))
  ([pool lease-id now-us]
   (if-let [lease (get-in pool [:leases lease-id])]
     (if (and (some? now-us) (> now-us (:expires-us lease)))
       {:status :refused :reason :lease-expired :lease lease-id}
       {:status :ok
        :lease lease-id
        :sample-key (:sample-key lease)
        :local-bytes (get-in pool [:frames (:sample-key lease) :local-bytes])})
     {:status :refused :reason :unknown-lease :lease lease-id})))


(defn retire-frame
  "Explicitly retires a queued/resident frame that has no active leases,
   removing it from :queue and reclaiming its resident bytes so :drop-newest
   and :wait-bounded pools can make progress."
  [pool sample-key]
  (let [frame (get-in pool [:frames sample-key])]
    (cond
      (nil? frame)
      {:status :refused :reason :sample-not-found :sample-key sample-key :pool pool}

      (seq (:ref-leases frame))
      {:status :refused
       :reason :sample-leased
       :sample-key sample-key
       :active-leases (:ref-leases frame)
       :detail "Cannot retire frame while active leases reference it"
       :pool pool}

      :else
      (let [pool' (-> pool
                      (update :queue remove-from-vec sample-key)
                      (garbage-collect-frame sample-key)
                      (update-in [:stats :frames-retired] inc))]
        {:status :ok :retired sample-key :pool pool'}))))


(defn release-lease
  "Releases an active local provider lease, freeing frame bytes if no longer
   queued or referenced by another active lease. Pass {:retire-frame? true}
   to also dequeue and retire the frame if no other active leases remain."
  ([pool lease-id]
   (release-lease pool lease-id {}))
  ([pool lease-id {:keys [retire-frame?]}]
   (if-let [lease (get-in pool [:leases lease-id])]
     (let [k (:sample-key lease)
           p1 (-> pool
                  (update :leases dissoc lease-id)
                  (record-retired-lease lease-id)
                  (update-in [:frames k :ref-leases] disj lease-id))
           retire? (and retire-frame?
                        (empty? (get-in p1 [:frames k :ref-leases])))
           p2 (if retire?
                (-> p1
                    (update :queue remove-from-vec k)
                    (update-in [:stats :frames-retired] inc))
                p1)
           pool' (-> p2
                     (garbage-collect-frame k)
                     (update-in [:stats :leases-released] inc))]
       (cond-> {:status :ok :released lease-id :pool pool'}
         retire? (assoc :retired-frame k)))
     {:status :refused :reason :unknown-lease :lease lease-id :pool pool})))


(defn retire-expired
  "Retires all active leases whose :expires-us < now-us and dequeues/reclaims
   their frames when no other active leases remain, as well as any unleased
   queued frames whose :end-us < now-us."
  [pool now-us]
  (let [expired-ids (vec (for [[lease-id lease] (:leases pool)
                               :when (> now-us (:expires-us lease))]
                           lease-id))
        [p-after-leases retired-from-leases]
        (reduce (fn [[p retired] lease-id]
                  (let [k (get-in p [:leases lease-id :sample-key])
                        p1 (-> p
                               (update :leases dissoc lease-id)
                               (record-retired-lease lease-id)
                               (update-in [:frames k :ref-leases] disj lease-id)
                               (update-in [:stats :leases-expired] inc))
                        unleased? (empty? (get-in p1 [:frames k :ref-leases]))
                        still-resident? (contains? (:frames p1) k)]
                    (if (and unleased? still-resident?)
                      [(-> p1
                           (update :queue remove-from-vec k)
                           (garbage-collect-frame k)
                           (update-in [:stats :frames-retired] inc))
                       (conj retired k)]
                      [(garbage-collect-frame p1 k) retired])))
                [pool []]
                expired-ids)
        expired-queued-keys
        (vec (for [k (:queue p-after-leases)
                   :let [frame (get-in p-after-leases [:frames k])
                         end-us (:end-us frame)]
                   :when (and (some? end-us)
                              (number? end-us)
                              (> now-us end-us)
                              (empty? (:ref-leases frame)))]
               k))
        p-final (reduce (fn [p k]
                          (-> p
                              (update :queue remove-from-vec k)
                              (garbage-collect-frame k)
                              (update-in [:stats :frames-retired] inc)))
                        p-after-leases
                        expired-queued-keys)
        retired-frames (into retired-from-leases expired-queued-keys)]
    {:status :ok
     :expired expired-ids
     :retired-frames retired-frames
     :pool p-final}))


(defn select-sample
  "Selects the best resident sample for [stream generation] by presentation time
   (PTS <= target-pts), never decode arrival order. Enforces generation match
   (VOD seek increments generation) and optional live :max-age-us converted
   using the sample's declared :timescale (default 1,000,000 ticks/sec).
   Validates the request upfront so JVM and CLJS return identical structured
   refusals on invalid inputs."
  [pool request]
  (if-not (map? request)
    {:status :refused :reason :invalid-select-request :detail "Select request must be a map"}
    (let [{:keys [stream generation target-pts mode max-age-us timescale]
           :or {mode :live}} request]
      (cond
        (not (stream-id? stream))
        {:status :refused :reason :invalid-select-request :field :stream :value stream}

        (not (non-neg-int-val? generation))
        {:status :refused :reason :invalid-select-request :field :generation :value generation}

        (not (non-neg-int-val? target-pts))
        {:status :refused :reason :invalid-select-request :field :target-pts :value target-pts}

        (not (contains? valid-modes mode))
        {:status :refused :reason :invalid-select-request :field :mode :value mode}

        (and (contains? request :max-age-us)
             (some? max-age-us)
             (not (non-neg-int-val? max-age-us)))
        {:status :refused :reason :invalid-select-request :field :max-age-us :value max-age-us}

        (and (contains? request :timescale)
             (some? timescale)
             (not (pos-int-val? timescale)))
        {:status :refused :reason :invalid-select-request :field :timescale :value timescale}

        :else
        (let [candidates (->> (vals (:frames pool))
                              (filter (fn [{[s g p] :sample-key}]
                                        (and (= s stream)
                                             (= g generation)
                                             (<= p target-pts))))
                              (sort-by (fn [{[_ _ p] :sample-key}] p)))]
          (if-let [chosen (last candidates)]
            (let [[_ _ pts] (:sample-key chosen)
                  age-ticks (- target-pts pts)
                  ts (or (when (pos-int-val? timescale) timescale)
                         (get-in chosen [:descriptor :timescale])
                         1000000)
                  age-us (quot (* age-ticks 1000000) ts)
                  stale? (and (= :live mode)
                              (non-neg-int-val? max-age-us)
                              (> (* age-ticks 1000000) (* max-age-us ts)))]
              (if stale?
                {:status :refused
                 :reason :stale-sample
                 :sample-key (:sample-key chosen)
                 :age age-us
                 :age-us age-us
                 :age-ticks age-ticks
                 :timescale ts
                 :max-age-us max-age-us}
                {:status :ok
                 :sample-key (:sample-key chosen)
                 :descriptor (:descriptor chosen)}))
            {:status :refused
             :reason :delayed-sample
             :stream stream
             :generation generation
             :target-pts target-pts}))))))


(defn drain-pool
  "Releases all queued frames, in-flight decodes, and active leases, returning
   a clean zero-residency pool state with cleared retirement history. Records
   drained in-flight decode keys as aborted so late completions are refused."
  [pool]
  (let [active-ids (keys (:leases pool))
        p-aborted (reduce record-aborted-decode pool (:in-flight pool))]
    {:status :ok
     :released (vec active-ids)
     :pool (assoc p-aborted
                  :active-decoders 0
                  :in-flight []
                  :reservations {}
                  :queue []
                  :frames {}
                  :leases {}
                  :retired-leases #{}
                  :retired-lease-order []
                  :used-bytes 0)}))
