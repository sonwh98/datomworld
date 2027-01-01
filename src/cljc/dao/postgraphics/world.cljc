(ns dao.postgraphics.world
  "Layer 1 World roots (docs/design/dao.postgraphics.v11.md §2.1, §3.1):
   canonical values and identity, clocks, scoped nodes, the Merkle DAG, local
   publication, single-owner assembly and the four-stage admission pipeline.

   A World is plain data. Layer 1 imports no target compiler, device API,
   shader language or host window type: this namespace requires dao.jing,
   dao.host and the profile leaf, nothing else. There is no hidden state; the
   intern store, the Merkle state, the pin ledger and the assembly builder
   are values the caller owns and threads explicitly.

   * Canonical values. `normalize` maps a value into the one form every host
     encodes alike: -0.0 to +0.0, integral floats to exact integers, unsafe
     magnitudes, nonfinite numbers, duplicate normalized keys, writable
     values and tunneled metadata refused (v11:73). Identity is
     `dao.jing/canonical-bytes` and BLAKE3-256 only.
   * Scoped nodes. Children are one ordered vector of scoped references
     `[root-addr node-id]`; occurrence identity is root, ordered instance
     path and node ID (v11:56, :71).
   * Merkle. Nodes are interned bottom-up, local facts plus ordered child
     addresses; a digest hit from different bytes fails closed. Given a
     change set only dirty subtrees and ancestor paths are rehashed, and
     reusing verified child digests yields exactly the root of a full
     rebuild (v11:75-77).
   * Ephemeral publication. A producer publishes a sealed World under a
     producer-generation-scoped revision reference, never a content hash;
     pins are bounded and released on settlement; the address is
     materialized before any authoritative use (v11:79).
   * Single-owner assembly. One producer tick batches structural changes in
     transients and writes owner-local typed f32 scratch; `seal` finalizes
     with `persistent!` and copies scratch into immutable storage, so no
     transient or writable handle crosses the publication boundary (v11:81).
   * Admission. Four stages answer a value or a diagnostic with stage,
     source, node path, requirement, reason and evidence (v11:83-88)."
  (:require [clojure.set :as set]
            [dao.host.float :as float]
            [dao.host.integer :as integer]
            [dao.host.number :as number]
            [dao.jing :as jing]
            [dao.jing.cbor :as cbor]
            [dao.postgraphics.profile :as profile]
            #?@(:cljd [["dart:core" :as dart]
                       ["dart:math" :as math]
                       ["dart:typed_data" :as typed]])))


;; =============================================================================
;; Refusals
;; =============================================================================

(def safe-integer-max
  "2^53 - 1: outside this magnitude an integer is not admitted (v11:73)."
  9007199254740991)


(def ^:private max-safe-big (integer/from-native safe-integer-max))


(def ^:private min-safe-big (integer/sub (integer/from-native 0) max-safe-big))


(def ^:private zero-big (integer/from-native 0))


(def ^:private one-big (integer/from-native 1))


(def ^:private safe-integer-max-float 9007199254740991.0)


(defn refusal-reason
  "The refusal class of an exception a dao.postgraphics namespace threw
   (`:unsafe-integer`, `:digest-collision`, ...), or nil."
  [e]
  (get (ex-data e) :dao.postgraphics/refusal))


(defn- reject
  ([reason value]
   (reject reason value nil))
  ([reason value path]
   (throw (ex-info (str "dao.postgraphics.world refused: " (name reason))
                   (cond-> {:dao.postgraphics/refusal reason :value value}
                     path (assoc :path path))))))


;; =============================================================================
;; Canonical values (v11:73)
;; =============================================================================

(defn- safe-integer
  [b raw path]
  (if (and (not (neg? (integer/compare-big b min-safe-big)))
           (not (pos? (integer/compare-big b max-safe-big))))
    (integer/demote b)
    (reject :unsafe-integer raw path)))


(defn- fraction
  "num/den in canonical form: an exact integer when den divides num, else
   the binary64 nearest the quotient; nonfinite results are refused."
  [num den raw path]
  (let [den (if (neg? (integer/compare-big den zero-big))
              (integer/sub zero-big den)
              den)]
    (when (zero? (integer/compare-big den zero-big))
      (reject :nonfinite raw path))
    (if (zero? (integer/compare-big (integer/rem-trunc num den) zero-big))
      (safe-integer (integer/quot-trunc num den) raw path)
      (let [negative? (neg? (integer/compare-big num zero-big))
            absolute (if negative? (integer/sub zero-big num) num)
            nearest (float/ratio->float absolute den negative?)]
        (if (keyword? nearest)
          (reject :nonfinite raw path)
          nearest)))))


(defn- normalize-double
  [d raw path]
  (cond
    (not (float/finite? d)) (reject :nonfinite raw path)

    (float/integral? d)
    (if (<= (if (neg? d) (- d) d) safe-integer-max-float)
      (integer/trunc-native d)
      (reject :unsafe-integer raw path))

    :else d))


(defn- number*
  [x path]
  (cond
    (integer/exact-integer? x)
    (safe-integer (integer/promote x) x path)

    (or (integer/host-float? x) (cbor/float64? x))
    (normalize-double (number/float-value x) x path)

    (cbor/ratio? x)
    (fraction (integer/promote (cbor/ratio-numerator x))
              (integer/promote (cbor/ratio-denominator x)) x path)

    (cbor/decimal? x)
    (let [e (cbor/decimal-exponent x)
          m (cbor/decimal-mantissa x)]
      (fraction (if (neg? e) m (integer/mul m (float/pow10 e)))
                (if (neg? e) (float/pow10 (- e)) one-big)
                x path))

    :else (reject :unsupported-number x path)))


(defn normalize-number
  "The canonical form of one number on every host.

   An exact integer keeps its value when its magnitude is at most 2^53 - 1
   and is refused `:unsafe-integer` above it. A binary64 value is refused
   `:nonfinite` when it is not finite; an integral one becomes the exact
   integer of its value (so -0.0, 0.0 and 0 are one value, and 1.0 is 1) or
   is refused `:unsafe-integer` beyond the safe magnitude; every other one
   stays binary64. An exact fraction (a JVM ratio or decimal, or a host
   decimal/rational carrier) takes the same road through its exact value."
  [x]
  (number* x nil))


(def ^:private position-keys
  "Reader source-position metadata: the only metadata that is not content."
  [:line :column :end-line :end-column])


(defn- check-meta
  [x path]
  (let [m (meta x)]
    (when (and (map? m) (seq (reduce dissoc m position-keys)))
      (reject :metadata x path))
    x))


(declare norm)


(defn- norm-seq
  [xs path]
  (into [] (map-indexed (fn [i x] (norm x (when path (conj path i)))) xs)))


(defn- norm-map
  [m path]
  (check-meta m path)
  (loop [entries (seq m)
         acc {}]
    (if-let [e (first entries)]
      (let [k (key e)
            k' (norm k (when path (conj path k)))
            v' (norm (val e) (when path (conj path k)))]
        (if (contains? acc k')
          (reject :duplicate-key k' path)
          (recur (next entries) (assoc acc k' v'))))
      acc)))


(defn- norm-set
  [s path]
  (check-meta s path)
  (loop [items (seq s)
         acc #{}]
    (if-let [x (first items)]
      (let [x' (norm x (when path (conj path x)))]
        (if (contains? acc x')
          (reject :duplicate-element x' path)
          (recur (next items) (conj acc x'))))
      acc)))


(defn- norm
  [x path]
  (cond
    (nil? x) nil
    (boolean? x) x
    (keyword? x) x
    (string? x) x
    (vector? x) (do (check-meta x path) (norm-seq x path))
    (set? x) (norm-set x path)
    (record? x) (reject :unsupported-value x path)
    (map? x) (norm-map x path)
    (or (list? x) (seq? x)) (norm-seq x path)
    (symbol? x) (reject :unsupported-value x path)
    (fn? x) (reject :unsupported-value x path)
    (cbor/byte-payload? x) (reject :writable-value x path)
    :else (number* x path)))


(defn normalize
  "v with every number, key, set member and collection in canonical form,
   the one form `dao.jing/canonical-bytes` encodes alike on every host.

   Collections are rebuilt (lists become vectors, metadata other than reader
   position keys is refused `:metadata`), so the answer shares no mutable or
   lazy structure with v. Refused, with an `ex-info` whose data carries
   `:dao.postgraphics/refusal` and the `:path` of the offender:
   `:unsafe-integer`, `:nonfinite`, `:unsupported-number`,
   `:duplicate-key`, `:duplicate-element`, `:metadata`, `:writable-value`
   (a host byte array), `:unsupported-value` (a symbol, function or record)."
  [v]
  (try
    (norm v nil)
    (catch #?(:cljd Object :clj Throwable :cljs :default) e
      (if (and (refusal-reason e) (nil? (:path (ex-data e))))
        (norm v [])
        (throw e)))))


(defn canonical-bytes
  "The canonical CBOR bytes of v after normalization: the exact bytes
   content hashing digests."
  [v]
  (jing/canonical-bytes (norm v nil)))


(defn digest
  "The BLAKE3-256 lowercase hex digest of v's canonical bytes."
  [v]
  (jing/blake3-bytes (canonical-bytes v)))


(defn address
  "The content address of v: `:segment/blake3-<hex>`, minted from
   `dao.jing/canonical-bytes` with the registry's default algorithm."
  [v]
  (jing/segment-key (norm v nil)))


(defn content-address?
  "True for a BLAKE3 segment address: the only persistent identity Layer 1
   mints."
  [x]
  (and (jing/segment-address? x) (= :blake3 (jing/segment-algorithm x))))


;; =============================================================================
;; Intern store: Merkle interning with canonical-equality verification
;; =============================================================================

(defn intern-store
  "An empty intern store: `{address {:bytes canonical-bytes}}`. A value the
   caller owns; nothing here is registered anywhere."
  []
  {::entries {}})


(defn- intern-bytes
  "Intern canonical bytes. Answers [store' address digest-hit?]. A digest hit
   is verified byte for byte against the stored entry and fails closed with
   `:digest-collision` when the bytes differ (v11:75)."
  [store bytes]
  (let [digest' (jing/blake3-bytes bytes)
        address' (keyword "segment" (str (:address-id (jing/registry :blake3)) "-" digest'))
        entry (get-in store [::entries address'])]
    (if entry
      (if (cbor/bytes= (::bytes entry) bytes)
        [store address' true]
        (throw (ex-info "digest hit with unequal canonical bytes"
                        {:dao.postgraphics/refusal :digest-collision
                         :address address'})))
      [(update store ::entries assoc address' {::bytes bytes}) address' false])))


(defn intern-value
  "Intern value into store. Answers `{:store store' :address a :hit
  digest-hit?}`."
  [store value]
  (let [[store' address' hit] (intern-bytes store (canonical-bytes value))]
    {:store store' :address address' :hit hit}))


;; =============================================================================
;; Chunk trees: wide vectors as bounded branching trees (v11:75)
;; =============================================================================

(def chunk-fanout
  "The branching factor of a chunk tree, in rows per leaf and children per
   node. Part of the address definition: the same rows always build the same
   tree."
  64)


(defn- chunk-tree-address
  "Intern the tree over leaf addresses (already interned, in order) and
   answer [store' address nodes-interned]. One leaf is the field's own
   address; otherwise each node holds at most chunk-fanout children."
  [store leaves]
  (if (= 1 (count leaves))
    [store (first leaves) 0]
    (loop [store store
           level leaves
           interned 0]
      (let [groups (vec (partition-all chunk-fanout level))
            [store' nodes] (reduce (fn [[st acc] group]
                                     (let [[st' a _] (intern-bytes st (canonical-bytes
                                                                        [::node (count group) group]))]
                                       [st' (conj acc a)]))
                                   [store []]
                                   groups)]
        (if (= 1 (count nodes))
          [store' (first nodes) (+ interned (count groups))]
          (recur store' nodes (+ interned (count groups))))))))


(defn chunk-address
  "Intern the chunk tree of rows (a vector of row vectors) and answer
   `{:store store' :address a :leaves [leaf addresses] :rehashed n
   :reused m}`: n counts the leaves and nodes interned, m the leaves reused.

   Each leaf holds at most chunk-fanout rows and its address covers only
   those rows; each node above holds its ordered child addresses. A leaf is
   reused, never rehashed, when every one of its rows is the very same
   persistent value as in previous (the entry an earlier call answered for
   the same field); when every leaf is reused the previous address is
   reused whole. Because the tree's shape follows the row count alone, a
   full rebuild and a rebuild from reused leaves reach the same root."
  ([store rows]
   (chunk-address store rows nil))
  ([store rows previous]
   (let [old-rows (:rows previous)
         same-count? (= (count old-rows) (count rows))
         old-leaves (:leaves previous [])]
     (if (and previous same-count? (not= [] old-leaves)
              (every? (fn [[r old]] (identical? r old)) (map vector rows old-rows)))
       {:store store :address (:address previous) :leaves old-leaves
        :rehashed 0 :reused (count old-leaves)}
       (loop [store store
              leaves []
              rehashed 0
              reused 0
              index 0]
         (if (< (* index chunk-fanout) (count rows))
           (let [bound (min (count rows) (* (inc index) chunk-fanout))
                 old-address (get old-leaves index)
                 reusable (and same-count? (some? old-address)
                               (loop [r (* index chunk-fanout)]
                                 (or (>= r bound)
                                     (and (identical? (nth rows r) (nth old-rows r))
                                          (recur (inc r))))))
                 [store' leaf-address] (if reusable
                                         [store old-address]
                                         (let [[st a _]
                                               (intern-bytes store
                                                             (canonical-bytes
                                                               [::leaf (subvec rows (* index chunk-fanout)
                                                                               bound)]))]
                                           [st a]))]
             (recur store'
                    (conj leaves leaf-address)
                    (if reusable rehashed (inc rehashed))
                    (if reusable (inc reused) reused)
                    (inc index)))
           (if (and previous (= leaves old-leaves))
             {:store store :address (:address previous) :leaves leaves
              :rehashed 0 :reused reused}
             (let [[store' address' nodes] (chunk-tree-address store leaves)]
               {:store store' :address address' :leaves leaves
                :rehashed (+ rehashed nodes) :reused reused}))))))))


;; =============================================================================
;; Clocks (v11:60-69)
;; =============================================================================

(def clock-keys
  "The keys of the clocks map that are not clocks."
  #{:master :anchor-us})


(def clock-entry-keys
  "The closed key set of one clock reading."
  #{:tick :hz :alpha :rate :generation})


(defn clock-names
  "The clocks of a clocks map, in map order."
  [clocks]
  (vec (remove clock-keys (keys clocks))))


(defn clock
  "The reading of clock c in clocks."
  [clocks c]
  (get clocks c))


(defn- rate-valid?
  [rate]
  (and (vector? rate) (= 2 (count rate))
       (every? #(and (integer/exact-integer? %) (<= 1 % safe-integer-max)) rate)))


(defn- check-clock
  "Diagnostics of a clocks map through fail (path requirement reason
   evidence)."
  [fail path clocks]
  (if-not (map? clocks)
    [(fail path :clocks :map-required clocks)]
    (vec
      (concat
        (when-not (some #(= (:master clocks) %) (clock-names clocks))
          [(fail (conj path :master) :master :master-unknown (:master clocks))])
        (when-not (and (integer/exact-integer? (:anchor-us clocks))
                       (<= 0 (:anchor-us clocks) safe-integer-max))
          [(fail (conj path :anchor-us) :anchor-us :tick-required (:anchor-us clocks))])
        (mapcat (fn [c]
                  (let [reading (get clocks c)
                        at (conj path c)]
                    (if-not (map? reading)
                      [(fail at c :clock-required reading)]
                      (concat
                        (when-not (every? clock-entry-keys (keys reading))
                          [(fail at c :clock-key-unknown
                                 (vec (remove clock-entry-keys (keys reading))))])
                        (when-not (and (integer/exact-integer? (:tick reading))
                                       (<= 0 (:tick reading) safe-integer-max))
                          [(fail (conj at :tick) c :tick-required (:tick reading))])
                        (when-not (and (integer/exact-integer? (:hz reading))
                                       (<= 1 (:hz reading) safe-integer-max))
                          [(fail (conj at :hz) c :hz-required (:hz reading))])
                        (when (and (contains? reading :alpha)
                                   (not (and (number? (:alpha reading))
                                             (float/finite? (double (:alpha reading)))
                                             (<= 0 (:alpha reading))
                                             (< (:alpha reading) 1))))
                          [(fail (conj at :alpha) c :alpha-required (:alpha reading))])
                        (when (and (contains? reading :rate)
                                   (not (rate-valid? (:rate reading))))
                          [(fail (conj at :rate) c :rate-required (:rate reading))])
                        (when (and (contains? reading :generation)
                                   (not (and (integer/exact-integer? (:generation reading))
                                             (<= 0 (:generation reading) safe-integer-max))))
                          [(fail (conj at :generation) c :generation-required
                                 (:generation reading))])))))
                (clock-names clocks))))))


(defn validate-clocks
  "Diagnostics (stage :structural) of a clocks map."
  [clocks]
  (check-clock (fn [path requirement reason evidence]
                 (profile/diagnostic :structural :dao.postgraphics/clocks path requirement reason {:value evidence}))
               []
               clocks))


(defn- elapsed-us
  [clocks now-us]
  (- now-us (:anchor-us clocks)))


(defn- rate-of
  [reading]
  (let [[n d] (:rate reading [1 1])]
    [(integer/from-native n) (integer/from-native d)]))


(defn advance
  "The clocks at master time now-us. Each clock advances by elapsed master
   seconds x Hz x its rational rate from the common anchor, in exact integer
   arithmetic, and the anchor moves to now-us: at that anchor every reading
   is again simultaneous (v11:69). now-us before the anchor is refused
   `:clock-went-backwards` (a seek re-anchors instead: `re-anchor`)."
  [clocks now-us]
  (when (< now-us (:anchor-us clocks))
    (reject :clock-went-backwards {:anchor-us (:anchor-us clocks) :now-us now-us}))
  (let [delta (integer/from-native (elapsed-us clocks now-us))
        million (integer/from-native 1000000)]
    (reduce (fn [acc c]
              (let [{:keys [tick hz] :as reading} (get clocks c)
                    [n d] (rate-of reading)
                    steps (integer/quot-trunc (integer/mul (integer/mul delta (integer/from-native hz)) n)
                                              (integer/mul million d))]
                (assoc acc c (assoc reading :tick (integer/demote (integer/add (integer/from-native tick) steps))))))
            (assoc clocks :anchor-us now-us)
            (clock-names clocks))))


(defn re-anchor
  "Re-anchor every clock at now-us with the given readings ({clock tick}):
   what a seek, a pause or a rate change does (v11:69). Readings left out
   keep their tick."
  ([clocks now-us]
   (assoc clocks :anchor-us now-us))
  ([clocks now-us ticks]
   (reduce (fn [acc c]
             (assoc acc c (assoc (get acc c) :tick (get ticks c (:tick (get acc c))))))
           (assoc clocks :anchor-us now-us)
           (clock-names clocks))))


(defn set-rate
  "Advance to now-us, then give clock c the rational rate [n d] and a new
   generation: a rate change re-anchors (v11:69)."
  [clocks c rate now-us]
  (let [advanced (advance clocks now-us)]
    (-> advanced
        (update c assoc :rate rate :generation (inc (:generation (get advanced c) 0)))
        (assoc :anchor-us now-us))))


(defn tick-position
  "The exact tick position of clock c at master time now-us as
   `[whole-ticks numerator denominator]`: tick plus elapsed master seconds x
   Hz x rate, before any display lag."
  [clocks c now-us]
  (let [{:keys [tick hz]} (get clocks c)
        delta (integer/from-native (elapsed-us clocks now-us))
        [n d] (rate-of (get clocks c))
        num (integer/add (integer/mul (integer/from-native tick)
                                      (integer/mul (integer/from-native 1000000) d))
                         (integer/mul (integer/mul delta (integer/from-native hz)) n))
        den (integer/mul (integer/from-native 1000000) d)]
    [(integer/demote (integer/quot-trunc num den))
     (integer/demote (integer/rem-trunc num den))
     (integer/demote den)]))


(defn physics-samples
  "The two adjacent physics samples a display at now-us blends, and alpha.

   Physics alpha in [0, 1) blends explicitly pinned adjacent samples with
   one tick of display lag (v11:69): the position lags one whole tick behind
   the clock, and alpha is how far the display is into the lagging tick.

   Answers `{:clocks advanced :previous [field n] :next [field n+1] :alpha a}`
   for the field named field-key, or `{:status :warming}` inside the first
   lagging tick, when no earlier sample exists to blend."
  ([clocks c now-us]
   (physics-samples clocks c now-us nil))
  ([clocks c now-us field-key]
   (let [[whole numer denom] (tick-position clocks c now-us)
         lagged (dec whole)]
     (if (neg? lagged)
       {:status :warming :clocks (advance clocks now-us)}
       (let [alpha (/ (double numer) (double denom))]
         {:status :ok
          :clocks (advance clocks now-us)
          :previous (when field-key [field-key lagged])
          :next (when field-key [field-key (inc lagged)])
          :alpha alpha})))))


;; =============================================================================
;; Scoped nodes, occurrences and cycles (v11:56, :71)
;; =============================================================================

(def world-key
  "The key a World names its root address under."
  :dao.postgraphics/world)


(def profile-key
  "The key a World names its profile address under."
  :dao.postgraphics/profile)


(def revision-key
  "The key a published World carries its ephemeral revision reference under."
  :dao.postgraphics/revision)


(def derivation-key
  "The key a derived root carries its derivation record under (§4)."
  :dao.postgraphics/derivation)


(def world-keys
  "Every key a World carries; the schema is closed."
  [world-key :frame profile-key :clocks :space :roots :nodes :fields
   :definitions :source derivation-key revision-key])


(def required-world-keys
  "The keys every World carries. `:fields`, a derivation and a revision
   reference are optional."
  [world-key :frame profile-key :clocks :space :roots :nodes :definitions :source])


(defn node-id?
  "True for a node ID: an unqualified keyword or a string."
  [x]
  (or (string? x) (and (keyword? x) (nil? (namespace x)))))


(defn- scoped-ref?
  "A scoped reference `[root-addr node-id]`."
  [x]
  (and (vector? x) (= 2 (count x)) (node-id? (second x))))


(defn child-ids
  "The node IDs of node's ordered scoped references. Total: a child that is
   not a scoped reference contributes nothing (stage 1 reports it)."
  [node]
  (vec (keep (fn [child] (when (scoped-ref? child) (second child)))
             (:children node []))))


(defn parents-of
  "{child-id parent-id} of a scoped world."
  [world]
  (reduce-kv (fn [acc id node]
               (reduce (fn [a child] (assoc a child id)) acc (child-ids node)))
             {}
             (:nodes world)))


(defn- scope-node
  "Place one inline node, and the inline tree below it, into table. Answers
   [table' id]; children become scoped references [root-addr id]. The node
   enters the table before its children are placed, so an ID reused below
   itself is a duplicate."
  [root node table]
  (when-not (map? node)
    (reject :node-required node))
  (when-not (node-id? (:id node))
    (reject :node-id-required node))
  (when (contains? table (:id node))
    (reject :duplicate-node-id (:id node)))
  (when-not (vector? (:children node []))
    (reject :children-not-vector (:children node)))
  (let [own (assoc table (:id node) (dissoc node :children))
        [table' ids]
        (reduce (fn [[t ids] child]
                  (if (map? child)
                    (let [[t' id] (scope-node root child t)]
                      [t' (conj ids id)])
                    (do (when-not (and (vector? child) (= 2 (count child)))
                          (reject :child-ref-required child))
                        [t (conj ids (second child))])))
                [own []]
                (:children node []))]
    [(assoc table' (:id node)
            (cond-> (dissoc node :children)
              (seq ids) (assoc :children (mapv (fn [id] [root id]) ids))))
     (:id node)]))


(defn scoped
  "The scoped form of an authored World.

   Authored, a root may carry its nodes inline (`:roots [node ...]`, children
   nested) and a `:nodes` entry may nest its children; scoped, every node
   sits once in `:nodes`, `:roots` holds node IDs and children are one
   ordered vector of `[root-addr node-id]` references into the same root
   (v11:56, :71). Answers the World with `:roots` and `:nodes` replaced;
   every other key is carried unchanged. Refuses a node without `:id`, a
   duplicate ID and a malformed child reference."
  [world]
  (let [root (get world world-key)
        nodes (:nodes world {})
        table (reduce-kv (fn [t id node]
                           (first (scope-node root (if (contains? node :id) node (assoc node :id id)) t)))
                         {}
                         nodes)
        roots (:roots world [])
        _ (when-not (vector? roots)
            (reject :roots-not-vector roots))
        [table' ids]
        (reduce (fn [[t ids] r]
                  (if (map? r)
                    (let [[t' id] (scope-node root r t)]
                      [t' (conj ids id)])
                    [t (conj ids r)]))
                [table []]
                roots)]
    (assoc world :roots ids :nodes table')))


(defn occurrence
  "Occurrence identity (v11:71): root, ordered instance path and node ID."
  [root path node-id]
  {:root root :path (vec path) :node-id node-id})


(defn occurrence-id
  "The identity of an occurrence as one value: [root path node-id]."
  [o]
  [(:root o) (:path o) (:node-id o)])


(defn cycle-in
  "The first cycle reachable from starts in the graph edges (a function of
   node to its successors), as the chain `[a ... a]`; nil when there is
   none."
  [edges starts]
  (let [visit (fn visit
                [node chain seen]
                (cond
                  (some #(= node %) chain) (conj chain node)
                  (contains? seen node) nil
                  :else (let [seen' (conj seen node)
                              chain' (conj chain node)]
                          (reduce (fn [found next-node]
                                    (or found (visit next-node chain' seen')))
                                  nil
                                  (edges node)))))]
    (reduce (fn [found start] (or found (visit start [] #{}))) nil starts)))


(def instance-kinds
  "The nodes that place a prototype."
  #{:scene/instance :scene/instances})


(defn prototype-of
  "The prototype definition of an instance node from closure, or nil when
   the closure does not supply it (the reference then round-trips
   opaquely)."
  [node closure]
  (when (contains? instance-kinds (:op/kind node))
    (get closure (:prototype node))))


(defn instance-count
  "How many placements an instance node makes: one for a single instance;
   for bulk placements its own `:count`, else the row count of its inline
   field, else the row count the closure states for the pinned revision or
   for the field's definition. nil when nothing states it."
  ([world node]
   (instance-count world {} node))
  ([world closure node]
   (cond
     (= :scene/instance (:op/kind node)) 1
     (= :scene/instances (:op/kind node))
     (or (:count node)
         (get-in world [:fields (:placements node) :shape 0])
         (get-in closure [(:placements node) :shape 0])
         (when (vector? (:placements node))
           (get-in closure [(first (:placements node)) :shape 0])))
     :else 0)))


(defn occurrences
  "Every occurrence of the scoped world, depth first in document order from
   the roots. Each is `occurrence` plus `:node`, `:parent` (the parent's
   occurrence identity, nil for a root) and `:children` (the occurrence
   identities below it).

   An instance node expands its prototype from closure under one path
   element `[instance-id index]`: index 0 for a single instance, the
   placement index for bulk placements. A prototype the closure does not
   supply contributes its instance node alone."
  ([world]
   (occurrences world {}))
  ([world closure]
   (let [root (get world world-key)
         walk (fn walk
                [prefix parent nodes id acc]
                (let [node (get nodes id)
                      own (occurrence root prefix id)
                      own-id (occurrence-id own)
                      acc (conj acc (assoc own :node node :parent parent))
                      below (reduce (fn [a child] (walk prefix own-id nodes child a))
                                    acc
                                    (child-ids node))]
                  (if-let [prototype (prototype-of node closure)]
                    (reduce (fn [a index]
                              (reduce (fn [a' r]
                                        (walk (conj prefix [id index]) own-id (:nodes prototype) r a'))
                                      a
                                      (:roots prototype)))
                            below
                            (range (or (instance-count world closure node) 0)))
                    below)))]
     (vec (reduce (fn [acc id] (walk [] nil (:nodes world) id acc)) [] (:roots world))))))


(defn composition-cycle
  "The first composition cycle: an instance whose prototype, through the
   instances inside it, instantiates itself (v11:71). Answered as the chain
   of prototype addresses `[p ... p]`, or nil."
  [world closure]
  (let [edges (fn [root]
                (if (= root (get world world-key))
                  (mapv :prototype (filter #(contains? instance-kinds (:op/kind %)) (vals (:nodes world))))
                  (mapv :prototype (filter #(contains? instance-kinds (:op/kind %))
                                           (vals (:nodes (get closure root) {}))))))]
    (cycle-in edges [(get world world-key)])))


(defn skin-cycle
  "The first skin-ancestry cycle of node: a joint that is its own ancestor
   through the rig's parent links (v11:71). Answered as `[j ... j]`, or nil.
   A rig the closure does not supply cannot be checked here."
  [node rig]
  (let [joints (:joints rig {})
        parent (fn [j] (get-in joints [j :parent]))]
    (when (every? #(contains? joints %) (:joints (:skin node)))
      (cycle-in (fn [j] (remove nil? [(parent j)])) (:joints (:skin node))))))


(defn evaluation-cycle
  "The first same-tick evaluation cycle (v11:71): node A consumes an output
   node B produces in the same tick and B consumes A's. Inputs are the
   `[:node id output]` references of a node's `:inputs`. Answered as
   `[a ... a]` of node IDs, or nil."
  [world]
  (let [edges (fn [id]
                (vec (keep (fn [v]
                             (when (and (vector? v) (= :node (first v)))
                               (nth v 1)))
                           (vals (:inputs (get-in world [:nodes id]) {})))))]
    (cycle-in edges (keys (:nodes world)))))


;; =============================================================================
;; The Merkle DAG (v11:75-77)
;; =============================================================================

(defn merkle-open
  "An empty Merkle state: `{:store :nodes :fields :address :world}`. The
   first `merkleize` over a world is a full canonical rebuild."
  []
  {:store (intern-store) :nodes {} :fields {} :address nil :world nil})


(defn node-record
  "What a node's address covers (v11:75): its identity, its kind, the
   resolved profile, its local facts and its ordered child addresses."
  [node profile-address child-addresses]
  {::id (:id node)
   ::kind (:op/kind node)
   ::profile profile-address
   ::local (dissoc node :id :op/kind :children)
   ::children (vec child-addresses)})


(defn root-record
  "What a World's address covers (v11:77): complete and canonical, with
   every sealed field resolved to its chunk-tree address. The ephemeral
   revision reference is not content and is excluded."
  [world root-addresses field-addresses]
  {::root (get world world-key)
   ::frame (:frame world)
   ::profile (get world profile-key)
   ::clocks (:clocks world)
   ::space (:space world)
   ::roots (vec root-addresses)
   ::fields field-addresses
   ::definitions (:definitions world)
   ::source (:source world)
   ::derivation (get world derivation-key)})


(defn- classify-nodes
  "Split the world's nodes against the previous state: `:reuse` keeps the
   entries whose content is unchanged, `:dirty` holds the nodes to intern.
   A declared node is dirty whatever it holds. An undeclared change (a node
   that is neither the previous value nor equal to it) is dirty too and is
   reported under `:undeclared`: a change set can limit work, never hide
   it."
  [previous nodes declared]
  (loop [ids (keys nodes)
         reuse {}
         dirty {}
         undeclared []]
    (if-let [id (first ids)]
      (let [node (get nodes id)
            prev (get previous id)]
        (cond
          (nil? prev)
          (recur (next ids) reuse (assoc dirty id node) undeclared)

          (contains? declared id)
          (recur (next ids) reuse (assoc dirty id node) undeclared)

          (identical? node (:raw prev))
          (recur (next ids) (assoc reuse id prev) dirty undeclared)

          (= (norm node nil) (:value prev))
          (recur (next ids) (assoc reuse id (assoc prev :raw node)) dirty undeclared)

          :else
          (recur (next ids) reuse (assoc dirty id node) (conj undeclared id))))
      {:reuse reuse :dirty dirty :undeclared undeclared})))


(defn- hash-tree
  "Post-order from id: intern every node of the dirty closure below and at
   id, reusing the addresses of the rest. Answers [store state stats]."
  [store state nodes dirty profile-address stats id]
  (if-not (contains? dirty id)
    [store state stats]
    (let [node (get nodes id)]
      (when (nil? node)
        (reject :node-unresolved id))
      (loop [store store
             state state
             stats stats
             children (child-ids node)]
        (if-let [child (first children)]
          (let [[store' state' stats'] (hash-tree store state nodes dirty profile-address stats child)]
            (recur store' state' stats' (rest children)))
          (let [value (norm node nil)
                addresses (mapv (fn [c] (get-in state [c :address])) (child-ids node))
                [store' address' hit] (intern-bytes store (canonical-bytes
                                                            (node-record node profile-address addresses)))]
            [store'
             (assoc state id {:raw node :value value :address address' :hit hit})
             (update stats :nodes conj id)]))))))


(defn- intern-field
  "Intern one field. Answers [store entry rehashed reused] where entry
   carries the field's address, its rows (for later leaf reuse) and its leaf
   addresses; rehashed and reused count leaves."
  [store previous field]
  (if (contains? field :address)
    (do (when-not (content-address? (:address field))
          (reject :field-address-invalid (:address field)))
        [store (select-keys field [:address]) 0 0])
    (let [{:keys [store address leaves rehashed reused]}
          (chunk-address store (:rows field) previous)]
      [store {:address address :rows (:rows field) :leaves leaves}
       rehashed reused])))


(defn merkleize
  "Intern world into merkle and answer its Merkle address.

   change-set is `:all` for a full canonical rebuild, nil to derive the
   change set from the previous state (a node or row that is not the very
   same value as before), or `{:nodes #{id} :fields #{revision-ref}}` for the
   set the producer declares. Only the dirty subtrees, their ancestor paths
   and the root record are rehashed; everything else reuses its verified
   address (v11:75-77).

   Answers `{:merkle m' :address a :rehashed {:nodes [ids] :leaves n :fields
   n} :reused {:nodes n :leaves n} :undeclared {:nodes [ids]}}`. Rehashing
   with the previous state and declared change sets yields exactly the
   address a full rebuild yields."
  ([merkle world]
   (merkleize merkle world nil))
  ([merkle world change-set]
   (let [nodes (:nodes world)
         roots (:roots world)
         all? (= :all change-set)
         declared (if all? (set (keys nodes)) (or (get change-set :nodes) #{}))
         {:keys [reuse dirty undeclared]} (classify-nodes (:nodes merkle) nodes declared)
         parents (parents-of world)
         with-ancestors (reduce (fn [closure id]
                                  (loop [closure closure
                                         at (get parents id)]
                                    (if at
                                      (recur (conj closure at) (get parents at))
                                      closure)))
                                (set (keys dirty))
                                (keys dirty))
         state (into {} reuse)
         start {:nodes [] :leaves 0 :fields []}
         [store hashed stats]
         (reduce (fn [[st acc stats'] root]
                   (hash-tree st acc nodes with-ancestors (get world profile-key) stats' root))
                 [(:store merkle) state start]
                 roots)
         root-addresses (mapv (fn [id] (get-in hashed [id :address])) roots)
         fields (:fields world {})
         [store field-state leaf-count reused-leaves field-names]
         (reduce-kv (fn [[st acc leaves reused names] rev field]
                      (let [[st' entry rehashed reused-here]
                            (intern-field st (if all? nil (get (:fields merkle) rev)) field)]
                        [st' (assoc acc rev entry) (+ leaves rehashed) (+ reused reused-here)
                         (cond-> names (pos? rehashed) (conj rev))]))
                    [store {} 0 0 []]
                    fields)
         [store address hit]
         (intern-bytes store (canonical-bytes (root-record world root-addresses
                                                           (into {} (map (fn [[rev e]] [rev (:address e)])
                                                                         field-state)))))]
     {:merkle {:store store
               :nodes hashed
               :fields field-state
               :address address
               :world world}
      :address address
      :hit hit
      :rehashed {:nodes (:nodes stats) :leaves leaf-count :fields field-names}
      :reused {:nodes (- (count reuse)
                         (count (set/intersection (set (keys reuse)) with-ancestors)))
               :leaves reused-leaves}
      :undeclared {:nodes (vec undeclared)}})))


;; =============================================================================
;; Ephemeral local publication (v11:79)
;; =============================================================================

(def revision-tag
  "The head of an ephemeral revision reference."
  :local/revision)


(defn revision-ref
  "A producer-generation-scoped revision reference: `[:local/revision producer
   generation revision]`. A local name for one sealed publication, never a
   content hash and never a persistent identity."
  ([producer]
   (revision-ref producer 0 0))
  ([producer generation revision]
   [revision-tag producer generation revision]))


(defn ephemeral?
  "True for a producer-scoped revision reference."
  [x]
  (and (vector? x) (= 4 (count x)) (= revision-tag (first x))))


(defn identity?
  "True for a persistent content address or an ephemeral revision reference."
  [x]
  (or (content-address? x) (ephemeral? x)))


(defn publish
  "Publish world locally under an ephemeral revision reference, without
   serializing or hashing it (v11:79). producer is any value naming the
   producer; generation and revision are nonnegative integers (default 0).
   The reference travels in the World under `:dao.postgraphics/revision`."
  ([world producer]
   (publish world producer 0 0))
  ([world producer generation revision]
   (doseq [n [generation revision]]
     (when-not (and (integer/exact-integer? n) (<= 0 n safe-integer-max))
       (reject :revision-required n)))
   (assoc world revision-key (revision-ref producer generation revision))))


(defn published-identity
  "The identity a World travels under: its ephemeral revision reference when
   it has one, else nil (an authoritative World is named by the address
   `merkleize` computes)."
  [world]
  (get world revision-key))


(defn require-address
  "The persistent content address of identity. An ephemeral revision
   reference is refused `:unresolved-revision`: the address must be
   materialized first (`materialize`)."
  [x]
  (cond
    (content-address? x) x
    (ephemeral? x) (reject :unresolved-revision x)
    :else (reject :not-an-identity x)))


(defn materialize
  "Compute the complete Merkle digest of the pinned values of world on
   demand, off the display path, and answer `{:store store' :address a}`.
   The digest is the one a full canonical rebuild yields, whatever revision
   reference the World travels under."
  [store world]
  (let [{:keys [merkle address]} (merkleize (assoc (merkle-open) :store store) world :all)]
    {:store (:store merkle) :address address}))


(defn pin-ledger
  "An empty pin ledger with a bound of limit outstanding (reference, holder)
   pins. limit 0 pins nothing: outstanding work is always bounded."
  ([]
   (pin-ledger 0))
  ([limit]
   (when-not (and (integer/exact-integer? limit) (<= 0 limit safe-integer-max))
     (reject :limit-required limit)
     nil)
   {:limit limit :pins {}}))


(defn pinned
  "The number of outstanding (reference, holder) pins."
  [ledger]
  (reduce + (map count (vals (:pins ledger)))))


(defn pin
  "Pin reference for holder (a snapshot lease, a pending attempt, digest
   work) and answer the next ledger. Beyond the bound the pin is refused
   `:pins-exhausted`: work waits or is dropped, it never piles up."
  [ledger reference holder]
  (when-not (identity? reference)
    (reject :not-an-identity reference))
  (if (> (+ (pinned ledger)
            (if (contains? (get-in ledger [:pins reference]) holder) 0 1))
         (:limit ledger))
    (reject :pins-exhausted {:limit (:limit ledger) :pinned (pinned ledger)})
    (update-in ledger [:pins reference] (fnil conj #{}) holder)))


(defn release
  "Release one holder's pin of reference. The entry is gone once its last
   holder is gone."
  [ledger reference holder]
  (let [remaining (disj (get-in ledger [:pins reference] #{}) holder)]
    (cond-> ledger
      (empty? remaining) (update :pins dissoc reference)
      (seq remaining) (assoc-in [:pins reference] remaining))))


(defn settle
  "Release every pin of reference: what settlement of its attempt, lease or
   digest work does."
  [ledger reference]
  (update ledger :pins dissoc reference))


(defn holders
  "The holders pinning reference."
  [ledger reference]
  (get-in ledger [:pins reference] #{}))


;; =============================================================================
;; Single-owner assembly (v11:81)
;; =============================================================================

(defn- open-scratch
  "A zeroed typed f32 scratch buffer of size elements, owned by the caller."
  [size]
  #?(:clj (float-array size)
     :cljs (js/Float32Array. size)
     :cljd (typed/Float32List. size)))


(defn- scratch-set!
  [scratch i v]
  #?(:clj (aset ^floats scratch (int i) (float v))
     :cljs (aset scratch i v)
     :cljd (aset scratch i (double v))))


(defn- scratch-get
  [scratch i]
  (double (aget scratch i)))


(defn- writable?
  "True for what must never cross a publication boundary: a transient, a
   mutable reference (atom, volatile, future, delay), a function, or a host
   array or typed buffer."
  [x]
  (and (some? x)
       #?(:clj (or (instance? clojure.lang.ITransientCollection x)
                   (instance? clojure.lang.IDeref x)
                   (fn? x)
                   (.isArray (class x)))
          :cljs (or (satisfies? ITransientCollection x)
                    (satisfies? IDeref x)
                    (fn? x)
                    (instance? js/ArrayBuffer x)
                    (instance? js/Array x)
                    (boolean (js/ArrayBuffer.isView x)))
          :cljd (or (satisfies? ITransientCollection x)
                    (satisfies? IDeref x)
                    (fn? x)
                    (dart/is? x typed/TypedData)))))


(defn- children-with-paths
  "The direct children of collection x, each with its node path: a map's
   keys and values under the key, a sequence's elements at their index."
  [path x]
  (cond
    (map? x) (vec (mapcat (fn [e]
                            (let [at (conj path (key e))]
                              [[at (key e)] [at (val e)]]))
                          x))
    (vector? x) (map-indexed (fn [i c] [(conj path i) c]) x)
    (set? x) (mapv (fn [c] [(conj path c) c]) x)
    (or (list? x) (seq? x)) (vec (map-indexed (fn [i c] [(conj path i) c]) x))
    :else []))


(defn writable-in
  "The first writable value inside x with its node path
   (`{:path [...] :value v}`), or nil when x is publishable: nothing in it
   is a transient, a mutable reference, a function or a host buffer."
  [x]
  (loop [pending [[[] x]]]
    (if-let [[path v] (first pending)]
      (if (writable? v)
        {:path path :value v}
        (recur (into (vec (reverse (children-with-paths path v))) (rest pending))))
      nil)))


(defn publication-safe?
  "True when x may cross a publication boundary (v11:81)."
  [x]
  (nil? (writable-in x)))


(defn- owner-open?
  [builder]
  (when-not @(::open builder)
    (reject :assembly-sealed nil)))


(defn open-assembly
  "Open one producer tick. base is the previous sealed World (its node
   table, roots and fields carry over) and opts names the owner:

     {:producer p :generation g :revision r   the revision reference the
                                              sealed World is published under
      :frame f                                 the frame number (default: one
                                              past base's)
      :fields {revision-ref {:shape [rows width]}}   fields to add this tick}

   Answers a builder: an owner-local, mutable handle holding the node table
   as a transient, the change bookkeeping, and one typed f32 scratch buffer
   per inline field. A builder is never published; `seal` consumes it."
  [base opts]
  (when-not (and (map? base) (some? (get base world-key)))
    (reject :world-required base))
  (let [previous-fields (:fields base {})
        shapes (into (into {} (keep (fn [[rev field]]
                                      (when (:shape field) [rev (:shape field)])))
                           previous-fields)
                     (map (fn [[rev field]] [rev (:shape field)]))
                     (:fields opts))
        old (set (keys previous-fields))]
    {::world base
     ::open (volatile! true)
     ::revision (mapv #(get opts % 0) [:producer :generation :revision])
     ::frame (:frame opts)
     ::cells (volatile! {:nodes (transient (:nodes base {}))
                         :roots (vec (:roots base []))
                         :parents (parents-of base)
                         :shapes shapes
                         :scratch (into {} (map (fn [[rev [rows width]]]
                                                  [rev (open-scratch (* rows width))]))
                                        shapes)
                         :spawned #{}
                         :despawned #{}
                         :changed #{}
                         :new-fields (set/difference (set (keys shapes)) old)
                         :dirty-rows {}})}))


(defn spawn!
  "Add the node tree node this tick; its inline children become scoped
   references like `scoped` makes them. With parent the tree's root becomes
   that node's last child, else a new root. Answers the tree's root ID."
  ([builder node]
   (spawn! builder node nil))
  ([builder node parent]
   (owner-open? builder)
   (let [root (get-in builder [::world world-key])
         [table id] (scope-node root node {})
         added (keys table)]
     (vswap! (::cells builder)
             (fn [c]
               (let [nodes (:nodes c)]
                 (doseq [k added]
                   (when (contains? nodes k)
                     (reject :duplicate-node-id k)))
                 (when (and parent (not (contains? nodes parent)))
                   (reject :node-unresolved parent))
                 (let [within (into {} (mapcat (fn [[k n]] (map (fn [ch] [ch k]) (child-ids n)))) table)]
                   (-> c
                       (update :nodes (fn [t] (reduce-kv (fn [t' k v] (assoc! t' k v)) t table)))
                       (update :spawned into added)
                       (update :parents into (concat within [[id parent]]))
                       (cond-> parent (update :nodes (fn [t]
                                                       (assoc! t parent
                                                               (update (get nodes parent) :children
                                                                       (fnil conj []) [root id]))))
                               parent (update :changed conj parent)
                               (nil? parent) (update :roots conj id)))))))
     id)))


(defn- detach
  "The cells after node id and the subtree below it are removed, with the
   parent's reference to it."
  [c id]
  (let [nodes (:nodes c)]
    (when-not (contains? nodes id)
      (reject :node-unresolved id))
    (let [removed (loop [pending [id]
                         removed #{}]
                    (if-let [at (first pending)]
                      (recur (into (rest pending) (child-ids (get nodes at)))
                             (conj removed at))
                      removed))
          parent (get (:parents c) id)
          without (-> c
                      (update :nodes (fn [t] (reduce dissoc! t removed)))
                      (update :parents (fn [p] (reduce dissoc p removed)))
                      (update :despawned into removed))]
      (if parent
        (-> without
            (update :nodes (fn [t]
                             (assoc! t parent
                                     (update (get nodes parent) :children
                                             (fn [children]
                                               (vec (remove (fn [[_ child]] (contains? removed child))
                                                            children)))))))
            (update :changed conj parent))
        (update without :roots (fn [roots] (vec (remove #{id} roots))))))))


(defn despawn!
  "Remove node id and the subtree below it this tick."
  [builder id]
  (owner-open? builder)
  (vswap! (::cells builder) detach id)
  builder)


(defn edit!
  "Apply (f node args...) to node id this tick and answer the builder."
  [builder id f & args]
  (owner-open? builder)
  (vswap! (::cells builder)
          (fn [c]
            (let [node (get (:nodes c) id)]
              (when (nil? node)
                (reject :node-unresolved id))
              (-> c
                  (update :nodes (fn [t] (assoc! t id (apply f node args))))
                  (update :changed conj id)))))
  builder)


(defn place!
  "Set node id's transform this tick: motion alone changes one local fact
   and no topology."
  [builder id transform]
  (edit! builder id assoc :transform transform))


(defn write-row!
  "Write one row of an inline field into the owner's typed f32 scratch.
   values are rounded to binary32 there; the row is copied into immutable
   storage at `seal`. Nothing outside the builder observes the write."
  [builder revision row values]
  (owner-open? builder)
  (let [[rows width] (get-in @(::cells builder) [:shapes revision])
        scratch (get-in @(::cells builder) [:scratch revision])]
    (when (nil? rows)
      (reject :field-unresolved revision))
    (when-not (and (integer/exact-integer? row) (<= 0 row) (< row rows))
      (reject :row-out-of-range row))
    (when-not (and (vector? values) (= width (count values))
                   (every? #(and (number? %) (float/finite? (double %))) values))
      (reject :row-values-required values))
    (dotimes [column width]
      (scratch-set! scratch (+ (* row width) column) (nth values column)))
    (vswap! (::cells builder) update-in [:dirty-rows revision] (fnil conj #{}) row))
  builder)


(defn seal
  "Close the tick and answer `{:world sealed :change-set {...}}`.

   The node table is finalized with `persistent!`; every written row is
   copied out of scratch into an immutable row vector, sharing the untouched
   rows; the builder's scratch references are dropped and the builder is
   closed for good. The sealed World travels under the tick's ephemeral
   revision reference.

   Nothing writable crosses that boundary. The base World is a value that
   was already published (or admitted); what enters during the tick is
   audited here, node by node and row by row, so the audit costs what the
   tick changed and not the size of the World. A transient, mutable
   reference, function or host buffer among the new values refuses
   (`:writable-alias`) and leaves the builder open for a repair.
   `publication-safe?` audits a whole value when a caller wants that.

   change-set names the nodes and field rows this tick changed, for
   `merkleize`."
  [builder]
  (owner-open? builder)
  (let [{:keys [roots shapes scratch spawned despawned changed new-fields dirty-rows]}
        @(::cells builder)
        base (::world builder)
        touched (set/union new-fields (set (keys dirty-rows)))
        table (-> builder ::cells deref :nodes persistent!)
        fields (reduce (fn [acc revision]
                         (let [[rows width] (get shapes revision)
                               previous (or (get-in acc [revision :rows])
                                            (vec (repeat rows (vec (repeat width 0)))))
                               written (if (contains? new-fields revision)
                                         (set (range rows))
                                         (get dirty-rows revision))
                               buffer (get scratch revision)
                               copied (reduce (fn [rows' i]
                                                (assoc rows' i
                                                       (mapv (fn [column]
                                                               (scratch-get buffer (+ (* i width) column)))
                                                             (range width))))
                                              previous
                                              written)]
                           (assoc acc revision {:shape [rows width] :precision :f32 :rows copied})))
                       (:fields base {})
                       touched)
        fresh-nodes (set/union spawned changed)
        writable (writable-in {:nodes (into {} (keep (fn [id]
                                                       (when-let [node (get table id)]
                                                         [id node])))
                                            fresh-nodes)
                               :fields fields})]
    (when writable
      (reject :writable-alias writable))
    (vreset! (::open builder) false)
    (vreset! (::cells builder) nil)
    {:world (-> (dissoc base revision-key)
                (assoc :nodes table
                       :roots roots
                       :fields fields
                       :frame (or (::frame builder) (inc (get base :frame 0))))
                (assoc revision-key (apply revision-ref (::revision builder))))
     :change-set {:nodes (set/union spawned despawned changed)
                  :fields touched
                  :rows dirty-rows}}))


;; =============================================================================
;; Admission (v11:83-88)
;; =============================================================================

(def stages
  "The admission stages in order. Layer 1 runs the first three; the fourth
   is the lowerers', against the current terminal facts (`check-physical`)."
  [:structural :semantic :sink-coverage :physical])


(def reference-keys
  "Node keys whose values name other content (definitions, other roots,
   assets) or pinned revisions. `:inputs` names attributes and same-tick
   outputs, not content, and is not among them."
  #{:prototype :root :content :probe :stream :pose :grade :texture :attributes
    :placements :prior :skin :morphs :material :runs :emissive})


(defn- revision-ref?
  "A pinned revision reference `[field-id tick]`."
  [x]
  (and (vector? x) (= 2 (count x)) (qualified-keyword? (first x))
       (integer/exact-integer? (second x)) (<= 0 (second x))))


(defn- collect-refs
  [x found]
  (cond
    (revision-ref? x) (conj found x)
    (map? x) (reduce (fn [a e] (collect-refs (val e) (collect-refs (key e) a))) found x)
    (vector? x) (reduce (fn [a v] (collect-refs v a)) found x)
    (set? x) (reduce (fn [a v] (collect-refs v a)) found x)
    :else found))


(defn node-revision-refs
  "The pinned revision references node names: under its reference-valued
   keys, and as a temporal input (`:inputs` may bind one)."
  [node]
  (reduce (fn [found k]
            (if (or (contains? reference-keys k) (= :inputs k))
              (collect-refs (get node k) found)
              found))
          #{}
          (keys node)))


(defn- num?
  [x]
  (number? x))


(defn- nonneg?
  [x]
  (and (number? x) (<= 0 x)))


(defn- posv?
  [x]
  (and (number? x) (pos? x)))


(defn- unitv?
  [x]
  (and (number? x) (<= 0 x 1)))


(defn- safe-integer?
  [x]
  (and (integer/exact-integer? x) (<= 0 x safe-integer-max)))


(defn- positive-integer?
  [x]
  (and (integer/exact-integer? x) (<= 1 x safe-integer-max)))


(defn- vecn
  [n pred]
  (fn [v]
    (and (vector? v) (= n (count v)) (every? pred v))))


(defn- rectv?
  [v]
  ((vecn 4 num?) v))


(defn- positive-rect?
  [v]
  (and (rectv? v) (posv? (nth v 2)) (posv? (nth v 3))))


(defn- unit-rect?
  [v]
  (and (rectv? v)
       (every? nonneg? v)
       (<= (+ (nth v 0) (nth v 2)) 1)
       (<= (+ (nth v 1) (nth v 3)) 1)))


(defn- mabs
  [x]
  (if (neg? x) (- x) x))


(defn- msqrt
  [x]
  #?(:clj (Math/sqrt (double x))
     :cljs (js/Math.sqrt x)
     :cljd (math/sqrt (double x))))


(defn- color?
  "Untagged RGBA is straight alpha in the profile's default space; an
   encoded space is tagged explicitly (v11:152)."
  [v]
  (or ((vecn 4 unitv?) v)
      (and (vector? v) (= 3 (count v)) (= :encoded (first v))
           (keyword? (second v)) ((vecn 4 unitv?) (nth v 2)))))


(def segment-arity
  "Path segments and their numeric operand counts (v11:153)."
  {:move 2 :line 2 :quad 4 :cubic 6 :arc 5 :close 0})


(defn- path?
  [segments]
  (and (vector? segments)
       (every? (fn [s]
                 (and (vector? s) (contains? segment-arity (first s))
                      (= (segment-arity (first s)) (dec (count s)))
                      (every? num? (rest s))))
               segments)))


(defn- radius?
  [r]
  (or (nonneg? r) ((vecn 4 nonneg?) r)))


(defn- shape?
  "A shape form with a nondegenerate extent: a singular shape is refused."
  [shape]
  (and (vector? shape)
       (case (first shape)
         :rect (and (= 2 (count shape)) (positive-rect? (second shape)))
         :rounded-rect (and (positive-rect? (second shape)) (= 3 (count shape))
                            (radius? (nth shape 2)))
         :circle (and (= 3 (count shape)) ((vecn 2 num?) (second shape)) (posv? (nth shape 2)))
         :ellipse (and (= 3 (count shape)) ((vecn 2 num?) (second shape))
                       ((vecn 2 posv?) (nth shape 2)))
         :path (and (= 2 (count shape)) (seq (second shape)) (path? (second shape)))
         false)))


(defn- clip?
  [c]
  (and (vector? c)
       (case (first c)
         :rect (and (= 2 (count c)) (positive-rect? (second c)))
         :path (and (= 2 (count c)) (path? (second c)))
         false)))


(defn- transform?
  [t]
  (and (vector? t)
       (let [n (dec (count t))
             nums (every? num? (rest t))]
         (case (first t)
           :translate (and (or (= 2 n) (= 3 n)) nums)
           :scale (and (or (= 2 n) (= 3 n)) nums)
           :rotate-x (and (= 1 n) nums)
           :rotate-y (and (= 1 n) nums)
           :rotate-z (and (= 1 n) nums)
           :quaternion (and (= 4 n) nums)
           :affine (and (= 6 n) nums)
           :matrix9 (and (= 9 n) nums)
           :matrix16 (and (= 16 n) nums)
           :pose (and (= 1 n) (keyword? (second t)))
           :compose (and (pos? n) (every? transform? (rest t)))
           false))))


(defn- pose?
  [p]
  (and (map? p) ((vecn 3 num?) (:position p))
       ((vecn 4 num?) (:orientation p))
       (<= (mabs (- 1.0 (msqrt (reduce + (map (fn [x] (* x x)) (:orientation p)))))) 1e-4)))


(defn- pose-ref?
  [p]
  (or (qualified-keyword? p) (pose? p)))


(defn- field-ref?
  [x]
  (or (qualified-keyword? x) (revision-ref? x)))


(defn- input-ref?
  [x]
  (or (qualified-keyword? x)
      (and (vector? x) (= :node (first x)) (= 3 (count x)) (node-id? (second x)))
      (revision-ref? x)))


(defn- stops?
  [stops]
  (and (vector? stops)
       (every? (fn [[offset color]] (and (unitv? offset) (color? color))) stops)
       (every? (fn [[a b]] (<= (first a) (first b))) (partition 2 1 stops))))


(def semantic-paint-keys
  "The closed key set of a profile-governed Layer 1 semantic paint reference
   (docs/design/yang.postgraphics.wgsl.md §7.4, §9). Zero WGSL, MSDF, atlas,
   halo, @group/@binding, or GPU handle fields may enter Layer 1."
  #{:kind :shader :profile :inputs :space})


(defn- finite-semantic-number?
  [x]
  (cond
    (integer/exact-integer? x)
    (let [b (integer/promote x)]
      (and (not (neg? (integer/compare-big b min-safe-big)))
           (not (pos? (integer/compare-big b max-safe-big)))))

    (or (integer/host-float? x) (cbor/float64? x))
    (float/finite? (number/float-value x))

    :else false))


(defn- finite-semantic-input?
  [v]
  (or (finite-semantic-number? v)
      (and (vector? v)
           (pos? (count v))
           (<= (count v) 256)
           (every? finite-semantic-number? v))))


(defn semantic-paint?
  "True when `p` is a strictly closed, profile-governed Layer 1 semantic paint
   reference (`:kind :semantic`). Rejects any extra/unknown key, non-finite
   input values, strings, nested maps, or target/GPU concepts."
  [p]
  (and (map? p)
       (not (sorted? p))
       (= :semantic (:kind p))
       (every? semantic-paint-keys (keys p))
       (or (content-address? (:shader p))
           (qualified-keyword? (:shader p)))
       (qualified-keyword? (:profile p))
       (or (not (contains? p :inputs))
           (let [inputs (:inputs p)]
             (and (map? inputs)
                  (not (sorted? inputs))
                  (every? (fn [[k v]]
                            (and (qualified-keyword? k)
                                 (finite-semantic-input? v)))
                          inputs))))
       (or (not (contains? p :space))
           (keyword? (:space p)))))


(defn paint?
  "True for a valid Layer 1 paint value: solid RGBA color, linear/radial/conic
   gradient, or a closed profile-governed `:kind :semantic` paint reference."
  [p]
  (or (color? p)
      (semantic-paint? p)
      (and (map? p)
           (not (sorted? p))
           (contains? #{:linear :radial :conic} (:kind p))
           (keyword? (:space p))
           (stops? (:stops p))
           (case (:kind p)
             :linear (and ((vecn 2 num?) (:from p)) ((vecn 2 num?) (:to p)))
             :radial (and ((vecn 2 num?) (:center p)) ((vecn 2 num?) (:focus p))
                          (posv? (:radius p)))
             :conic (and ((vecn 2 num?) (:center p)) (num? (:start p)))
             false))))


(defn- stroke?
  [s]
  (and (map? s) (color? (:color s))
       (or (not (contains? s :width)) (posv? (:width s)))
       (or (not (contains? s :join)) (contains? #{:miter :round :bevel} (:join s)))
       (or (not (contains? s :cap)) (contains? #{:butt :square :round} (:cap s)))
       (or (not (contains? s :miter-limit)) (<= 1 (get s :miter-limit 1)))
       (or (not (contains? s :dash))
           (and (vector? (:dash s)) (every? nonneg? (:dash s))
                (pos? (reduce + (:dash s)))))
       (or (not (contains? s :phase)) (nonneg? (:phase s)))))


(defn- shadow?
  [s]
  (and (map? s) (contains? #{:drop :inner} (:kind s))
       ((vecn 2 num?) (:offset s)) (nonneg? (:blur s))
       (or (not (contains? s :spread)) (num? (:spread s))) (color? (:color s))))


(defn- mask?
  [m]
  (or (shape? m)
      (and (map? m) (shape? (:shape m))
           (or (not (contains? m :mode)) (contains? #{:alpha :luminance} (:mode m))))))


(defn- runs?
  [runs]
  (and (vector? runs)
       (every? (fn [run]
                 (and (map? run) (string? (:text run)) (qualified-keyword? (:font run))
                      (posv? (:size run))
                      (or (not (contains? run :weight)) (integer/exact-integer? (:weight run)))
                      (or (not (contains? run :italic?)) (boolean? (:italic? run)))
                      (or (not (contains? run :color)) (color? (:color run)))))
               runs)))


(defn- skin?
  [s]
  (and (map? s) (qualified-keyword? (:skeleton s))
       (vector? (:joints s)) (seq (:joints s)) (every? keyword? (:joints s))
       (field-ref? (:inverse-bind s)) (field-ref? (:indices s))
       (field-ref? (:weights s)) (field-ref? (:pose s))))


(defn- morphs?
  [m]
  (and (vector? m)
       (every? (fn [morph]
                 (and (map? morph) (field-ref? (:delta morph)) (unitv? (:weight morph))))
               m)))


(defn- finite-unitv?
  [x]
  (and (finite-semantic-number? x) (<= 0 x 1)))


(defn- finite-nonneg?
  [x]
  (and (finite-semantic-number? x) (<= 0 x)))


(defn- finite-shininess?
  [x]
  (and (finite-semantic-number? x) (<= 1 x)))


(def material-keys
  "The closed key set of a material closure."
  #{:model :base-color :base-color-factor :specular :shininess
    :alpha-mode :alpha-cutoff :double-sided? :metallic
    :roughness :normal :occlusion :clearcoat :transmission :sheen :emissive})


(defn- material?
  [m]
  (let [blinn-phong? (= :material/blinn-phong (:model m))]
    (and (map? m) (qualified-keyword? (:model m))
         (every? material-keys (keys m))
         (or (not (contains? m :alpha-mode))
             (contains? #{:opaque :mask :blend} (:alpha-mode m)))
         (or (not (contains? m :alpha-cutoff)) (unitv? (:alpha-cutoff m)))
         (or (not (contains? m :double-sided?)) (boolean? (:double-sided? m)))
         (every? (fn [k] (or (not (contains? m k)) (unitv? (get m k))))
                 [:metallic :roughness :clearcoat :transmission :sheen])
         (every? (fn [k] (or (not (contains? m k)) (qualified-keyword? (get m k))))
                 [:base-color :normal :occlusion])
         (or (not (contains? m :base-color-factor))
             (and blinn-phong? ((vecn 4 finite-unitv?) (:base-color-factor m))))
         (or (not (contains? m :specular))
             (and blinn-phong? ((vecn 3 finite-unitv?) (:specular m))))
         (or (not (contains? m :shininess))
             (and blinn-phong? (finite-shininess? (:shininess m))))
         (or (not (contains? m :emissive))
             (and (map? (:emissive m)) (qualified-keyword? (:definition (:emissive m)))
                  (map? (:inputs (:emissive m)))
                  (every? qualified-keyword? (vals (:inputs (:emissive m)))))))))


(defn- shadows?
  [s]
  (and (map? s) (vector? (:casters s)) (every? keyword? (:casters s))
       (unitv? (:softness s))))


(def value-rules
  "For each node key a validity predicate and the reason of its failure."
  {:transform [transform? :transform-invalid]
   :opacity [unitv? :opacity-required]
   :blend [keyword? :blend-required]
   :clip [clip? :clip-invalid]
   :mask [mask? :mask-invalid]
   :isolated? [boolean? :boolean-required]
   :backdrop-root? [boolean? :boolean-required]
   :extension [map? :map-required]
   :inputs [(fn [m] (and (map? m) (every? input-ref? (vals m)))) :input-ref-required]
   :shape [shape? :shape-invalid]
   :fill [paint? :paint-invalid]
   :stroke [stroke? :stroke-invalid]
   :shadow [shadow? :shadow-invalid]
   :backdrop [(fn [b] (and (map? b) (every? nonneg? (vals b)))) :backdrop-invalid]
   :fill-rule [(fn [x] (contains? #{:nonzero :evenodd} x)) :fill-rule-invalid]
   :align [(fn [x] (contains? #{:left :center :right :start :end} x)) :align-invalid]
   :runs [runs? :runs-invalid]
   :language [string? :language-required]
   :outline [(fn [o] (and (map? o) (posv? (:width o)) (color? (:color o)))) :outline-invalid]
   :path [(fn [p] (and (map? p) (path? (:segments p)) (nonneg? (:offset p)))) :path-invalid]
   :max-width [posv? :max-width-required]
   :wrap? [boolean? :boolean-required]
   :rect [(fn [r] (or (positive-rect? r) (and (shape? r) (= :path (first r))))) :rect-invalid]
   :op/meta [map? :map-required]
   :root [#(or (qualified-keyword? %) (scoped-ref? %)) :address-required]
   :topology [#{:lines :triangles} :topology-invalid]
   :vertices [#(and (vector? %) (every? (vecn 3 num?) %)) :vertices-invalid]
   :camera [keyword? :camera-required]
   :extent [(vecn 2 posv?) :extent-invalid]
   :cache-layer? [boolean? :boolean-required]
   :identity [(fn [x] (or (keyword? x) (string? x))) :identity-required]
   :scale [nonneg? :scale-required]
   :units [keyword? :units-required]
   :prototype [qualified-keyword? :address-required]
   :attributes [(fn [m] (and (map? m) (every? field-ref? (vals m)))) :attributes-invalid]
   :skin [skin? :skin-invalid]
   :morphs [morphs? :morphs-invalid]
   :material [material? :material-invalid]
   :placements [field-ref? :revision-ref-required]
   :prior [field-ref? :revision-ref-required]
   :alpha [unitv? :alpha-required]
   :count [positive-integer? :count-required]
   :pose [pose-ref? :pose-invalid]
   :cone-deg [(fn [v] (and ((vecn 2 nonneg?) v) (<= (first v) (second v)) (<= (second v) 180)))
              :cone-deg-invalid]
   :lumens [posv? :lumens-required]
   :illuminance [posv? :illuminance-required]
   :color [(fn [c] (or (color? c) ((vecn 3 nonneg?) c))) :color-invalid]
   :shadows [shadows? :shadows-invalid]
   :projection [(fn [x] (contains? #{:perspective :orthographic} x)) :projection-invalid]
   :vertical-fov-deg [(fn [x] (and (posv? x) (< x 180))) :fov-invalid]
   :near [posv? :near-required]
   :far [posv? :far-required]
   :exposure-ev [num? :number-required]
   :focus-m [posv? :focus-required]
   :aperture-f [posv? :aperture-required]
   :tone [keyword? :tone-required]
   :probe [qualified-keyword? :address-required]
   :fog [(fn [f] (and (map? f) (nonneg? (:density f)))) :fog-invalid]
   :bloom [(fn [x] (and (number? x) (<= 0 x))) :bloom-invalid]
   :ambient-occlusion [unitv? :ambient-occlusion-invalid]
   :grade [qualified-keyword? :address-required]
   :ambient [(vecn 3 finite-nonneg?) :ambient-invalid]
   :background [color? :background-invalid]
   :content [qualified-keyword? :address-required]
   :anchor [keyword? :anchor-required]
   :radius-m [posv? :radius-required]
   :arc-rad [posv? :arc-required]
   :height-m [posv? :height-required]
   :quad3d [(vecn 4 (vecn 3 num?)) :quad3d-invalid]
   :local-size [(fn [m] (and (map? m) (posv? (:width m)) (posv? (:height m)))) :local-size-invalid]
   :stream [qualified-keyword? :address-required]
   :generation [safe-integer? :generation-required]
   :mode [(fn [x] (contains? #{:live :vod} x)) :mode-invalid]
   :pts [safe-integer? :pts-required]
   :duration [nonneg? :duration-required]
   :timescale [positive-integer? :timescale-required]
   :clock [keyword? :clock-required]
   :crop [unit-rect? :crop-invalid]
   :destination [rectv? :destination-invalid]})


(def common-node-keys
  "Keys a node of any known kind may carry."
  #{:id :op/kind :children :transform :opacity :extension :inputs})


(def node-keys
  "The closed key set of each known kind, beyond the common keys. A kind
   outside this table is opaque: it round-trips structurally and is never
   evaluated until its definition resolves (v11:71, :85)."
  {:ui/group #{:blend :clip :mask :isolated? :backdrop-root?}
   :ui/image #{:content :orientation :crop :fit :destination}
   :vector/shape #{:shape :fill :stroke :shadow :backdrop :blend :fill-rule}
   :text/paragraph #{:align :runs :language :fill :outline :path :max-width :wrap?}
   :meta/region #{:rect :op/meta}
   :view/portal #{:root :camera :extent :clip :cache-layer?}
   :view/surface #{:identity :extent :scale}
   :scene/group #{:units}
   :scene/geometry #{:topology :vertices :indices :color :normals :uvs :colors
                     :texture :double-sided?}
   :scene/instance #{:prototype :attributes :skin :morphs :material}
   :scene/instances #{:prototype :placements :prior :alpha :count :attributes :material}
   :light/spot #{:pose :cone-deg :lumens :color :shadows}
   :light/point #{:pose :lumens :color :shadows}
   :light/directional #{:pose :illuminance :color :shadows}
   :scene/camera #{:pose :projection :vertical-fov-deg :near :far :exposure-ev
                   :focus-m :aperture-f :tone :extent}
   :scene/environment #{:probe :fog :bloom :ambient-occlusion :grade :ambient :background}
   :scene/panel #{:content :anchor :pose :shape :radius-m :arc-rad :height-m
                  :quad3d :local-size}
   :media/picture #{:stream :generation :mode :pts :duration :timescale :clock
                    :crop :destination}})


(def required-node-keys
  "The keys each known kind cannot do without."
  {:ui/image [:content :orientation :crop :fit :destination]
   :vector/shape [:shape]
   :text/paragraph [:runs :fill]
   :meta/region [:op/meta]
   :view/portal [:root :camera :extent]
   :view/surface [:identity :extent]
   :scene/geometry [:topology :vertices]
   :scene/instance [:prototype]
   :scene/instances [:prototype :placements]
   :light/spot [:pose :cone-deg :lumens]
   :light/point [:pose :lumens]
   :light/directional [:pose :illuminance]
   :scene/camera [:projection :near :far]
   :scene/panel [:content :pose]
   :media/picture [:stream :generation :mode :pts :duration :timescale :clock
                   :crop :destination]})


(def attribute-features
  "The profile feature each node attribute exercises."
  {:skin :scene/skin
   :morphs :scene/morphs
   :shadows :light/shadows
   :mask :ui/masks
   :path :text/path-placement
   :emissive :material/emissive})


(def material-features
  {:clearcoat :material/coat
   :transmission :material/transmission
   :sheen :material/sheen
   :normal :material/normal-map
   :occlusion :material/occlusion-map
   :emissive :material/emissive
   :double-sided? :material/double-sided})


(defn node-domain
  "The domain of a node's kind: the namespace of its `:op/kind`, as a
   keyword (`:ui` for `:ui/group`)."
  [node]
  (keyword (namespace (:op/kind node))))


(defn opaque?
  "True for a node whose kind no Layer 1 schema knows."
  [node]
  (not (contains? node-keys (:op/kind node))))


(defn node-descriptors
  "The semantic descriptors a node requests (v11:87), as a set."
  [node]
  (let [kind (:op/kind node)
        material (:material node)
        fill (:fill node)]
    (set (concat
           (when (= :ui/image kind) [:ui/image])
           (when (and (= :vector/shape kind)
                      (or (:shadow node) (:backdrop node) (map? fill)
                          (and (map? (:stroke node)) (contains? (:stroke node) :dash))))
             [:vector/rich-styling])
           (when (and (= :text/paragraph kind) (:outline node)) [:text/outlined])
           (when (and material (some material [:clearcoat :transmission :sheen :emissive]))
             [:scene/multilayer-pbr])
           (when (and (= :media/picture kind) (= :live (:mode node))) [:media/live-frames])))))


(defn node-features
  "The profile features a node uses, as a set."
  [node]
  (let [material (:material node)
        kind (:op/kind node)]
    (set (concat
           (keep (fn [[attribute feature]] (when (contains? node attribute) feature))
                 attribute-features)
           (when (= :text/paragraph kind) [:text/shaping])
           (when (= :view/portal kind) [:view/portals])
           (when (= :view/surface kind) [:view/foreign-surface])
           (when (= :scene/panel kind) [:scene/panels])
           (when (= :scene/instances kind) [:scene/bulk-instances])
           (when (= :media/picture kind) [:media/picture])
           (when (and (= :scene/camera kind) (or (:focus-m node) (:aperture-f node)))
             [:camera/depth-of-field])
           (when (and (= :scene/camera kind) (:tone node)) [:camera/tonemapping])
           (when (and (= :scene/camera kind) (:exposure-ev node)) [:camera/exposure])
           (when (and (= :scene/environment kind) (:fog node)) [:scene/fog])
           (when (and (= :scene/environment kind) (:bloom node)) [:scene/bloom])
           (when (and (= :scene/environment kind) (:ambient-occlusion node)) [:scene/ambient-occlusion])
           (when (and (= :scene/environment kind) (:grade node)) [:scene/grading])
           (when (and (= :scene/environment kind) (:probe node)) [:scene/image-based-lighting])
           (when (and (= :scene/environment kind) (:ambient node)) [:scene/ambient])
           (when (and (= :scene/environment kind) (:background node)) [:scene/background])
           (when (and (= :scene/camera kind) (= :orthographic (:projection node)))
             [:camera/orthographic])
           (when (= :material/blinn-phong (:model material)) [:material/blinn-phong])
           (keep (fn [[k feature]] (when (contains? material k) feature)) material-features)))))


(defn node-combinations
  "The orderings and combinations a node relies on a sink to honor
   (v11:87): each needs its own coverage, never a silent skip."
  [node]
  (set (concat
         (when (and (contains? node :blend) (not= :source-over (:blend node))) [(:blend node)])
         (when (and (contains? node :opacity) (not= 1 (:opacity node))) [:opacity-group])
         (when (:mask node) [:mask])
         (when (:backdrop node) [:backdrop])
         (when (:clip node) (if (= :path (first (:clip node))) [:clip-path] [:clip-rect]))
         (when (or (:isolated? node) (:backdrop-root? node)) [:isolation-root])
         (when (:shadow node) [:shadow]))))


(defn- key-order
  "A host-independent sort key for keywords."
  [k]
  (str (namespace k) "/" (name k)))


(defn- reachable
  "{node-id depth} for every node reachable from roots through children."
  [nodes roots]
  (let [walk (fn walk
               [acc id depth]
               (if (contains? acc id)
                 acc
                 (let [deeper (assoc acc id depth)]
                   (reduce (fn [a child] (walk a child (inc depth)))
                           deeper
                           (child-ids (get nodes id))))))]
    (reduce (fn [acc id] (walk acc id 0)) {} roots)))


(defn node-chain
  "The node path of node id: the scoped references from its root down to
   it, root first, as diagnostics report them. parents is `parents-of` of
   the same world. A broken graph (a parent loop) ends the chain where it
   repeats rather than hanging."
  [root parents id]
  (loop [chain []
         at id
         seen #{}]
    (if (or (nil? at) (contains? seen at))
      chain
      (recur (into [[root at]] chain) (get parents at) (conj seen at)))))


(def ^:private space-keys
  "The closed key set of a World's space."
  #{:id :units :origin :extent})


(def ^:private origins
  "The vertical origins a space may declare."
  #{:top-left :bottom-left :center})


(defn- report-path
  "The node path a diagnostic reports for a value path into the World: a
   path through `:nodes` becomes that node's chain, anything else stays a
   value path."
  [root parents nodes path]
  (if (and (= :nodes (first path)) (contains? nodes (second path)))
    (into (node-chain root parents (second path)) (drop 2 path))
    (vec path)))


(defn- refusal-path
  "The value path of the offender in a normalization refusal. The fast
   first pass records none; a second pass over the same value locates it."
  [world e]
  (if (:path (ex-data e))
    (:path (ex-data e))
    (try
      (norm world [])
      []
      (catch #?(:cljd Object :clj Throwable :cljs :default) again
        (or (:path (ex-data again)) [])))))


(defn- refusal-diagnostic
  "The structural diagnostic of a normalization or scoping refusal: its
   reason, the offending value, and the node path of the offender."
  [source world e]
  (let [path (refusal-path world e)
        nodes (if (map? world) (:nodes world) nil)
        node-path (if (map? nodes)
                    (report-path (get world world-key) (parents-of {:nodes nodes}) nodes path)
                    (vec path))]
    (profile/diagnostic :structural source node-path
                        (if (keyword? (peek node-path)) (peek node-path) (refusal-reason e))
                        (refusal-reason e)
                        {:value (get (ex-data e) :value)})))


(defn- check-envelope
  "The World's own keys, clocks, space and definitions."
  [d rule w]
  (concat
    (mapcat (fn [k]
              (rule [k] k :unknown-field (get w k) (some #(= k %) world-keys)))
            (keys w))
    (mapcat (fn [k]
              (rule [k] k :field-required (get w k) (contains? w k)))
            required-world-keys)
    (rule [world-key] world-key :address-required (get w world-key)
          (keyword? (get w world-key)))
    (rule [:frame] :frame :frame-required (:frame w) (safe-integer? (:frame w)))
    (rule [profile-key] profile-key :address-required (get w profile-key)
          (keyword? (get w profile-key)))
    (rule [:source] :source :source-required (:source w)
          (or (keyword? (:source w)) (string? (:source w))))
    (rule [derivation-key] derivation-key :map-required (get w derivation-key)
          (or (not (contains? w derivation-key)) (map? (get w derivation-key))))
    (rule [revision-key] revision-key :revision-required (get w revision-key)
          (or (not (contains? w revision-key)) (ephemeral? (get w revision-key))))
    (if (map? (:clocks w))
      (check-clock (fn [path requirement reason evidence]
                     (d (into [:clocks] path) requirement reason {:value evidence}))
                   []
                   (:clocks w))
      [(d [:clocks] :clocks :map-required {:value (:clocks w)})])
    (let [space (:space w)]
      (concat
        (rule [:space] :space :map-required space (map? space))
        (when (map? space)
          (concat
            (mapcat (fn [k]
                      (rule [:space k] :space :space-key-unknown (get space k)
                            (contains? space-keys k)))
                    (keys space))
            (mapcat (fn [k]
                      (rule [:space k] :space :field-required (get space k)
                            (contains? space k)))
                    [:id :units :origin :extent])
            (rule [:space :id] :space/id :id-required (:id space) (keyword? (:id space)))
            (rule [:space :units] :space/units :units-required (:units space)
                  (keyword? (:units space)))
            (rule [:space :origin] :space/origin :origin-required (:origin space)
                  (contains? origins (:origin space)))
            (rule [:space :extent] :space/extent :extent-required (:extent space)
                  ((vecn 2 posv?) (:extent space)))))))
    (let [definitions (:definitions w)]
      (concat
        (rule [:definitions] :definitions :vector-required definitions (vector? definitions))
        (when (vector? definitions)
          (concat
            (mapcat (fn [i address]
                      (rule [:definitions i] :definitions :address-required address
                            (qualified-keyword? address)))
                    (range) definitions)
            (rule [:definitions] :definitions :definition-duplicate definitions
                  (or (empty? definitions) (apply distinct? definitions)))))))))


(defn- check-nodes
  "Every node's shape and its ordered scoped references."
  [_d rule root parents nodes]
  (concat
    (rule [:nodes] :nodes :map-required nodes (map? nodes))
    (when (map? nodes)
      (mapcat (fn [[id node]]
                (let [at (fn [& more] (into (node-chain root parents id) more))]
                  (concat
                    (rule (at) id :node-required node (map? node))
                    (when (map? node)
                      (concat
                        (rule (at) id :node-id-required id (node-id? id))
                        (rule (at :id) id :node-id-required (:id node) (= id (:id node)))
                        (rule (at :op/kind) :op/kind :kind-required (:op/kind node)
                              (qualified-keyword? (:op/kind node)))
                        (rule (at :children) :children :vector-required
                              (:children node []) (vector? (:children node [])))
                        (when (vector? (:children node []))
                          (mapcat (fn [i reference]
                                    (if (scoped-ref? reference)
                                      (concat
                                        (rule (at :children i 0) :children :child-root-mismatch
                                              (first reference) (= root (first reference)))
                                        (rule (at :children i 1) :children :child-unresolved
                                              (second reference)
                                              (and (contains? nodes (second reference))
                                                   (not= id (second reference)))))
                                      (rule (at :children i) :children :child-ref-required
                                            reference false)))
                                  (range) (:children node []))))))))
              nodes))))


(defn- check-graph
  "Roots resolve, a node has at most one parent, every node is reachable,
   and no composition or same-tick evaluation cycle exists."
  [d rule root nodes roots]
  (let [appearances (frequencies (mapcat child-ids (vals nodes)))
        parents (parents-of {:nodes nodes})
        at (fn [id] (node-chain root parents id))
        depths (reachable nodes roots)]
    (concat
      (rule [:roots] :roots :vector-required roots (vector? roots))
      (when (vector? roots)
        (mapcat (fn [i r]
                  (rule [:roots i] :roots :root-unresolved r
                        (and (node-id? r) (contains? nodes r))))
                (range) roots))
      (mapcat (fn [[id n]]
                (rule (at id) :children :multiple-parents n (= 1 n)))
              appearances)
      (mapcat (fn [r]
                (rule [:roots] :roots :root-is-child r (not (contains? appearances r))))
              roots)
      (mapcat (fn [id]
                (rule (at id) :nodes :node-unreachable id (contains? depths id)))
              (keys nodes))
      (when-let [found (cycle-in (fn [id] (child-ids (get nodes id))) roots)]
        [(d (mapv (fn [id] [root id]) found) :children :composition-cycle {:chain found})])
      (when-let [found (evaluation-cycle {:nodes nodes})]
        [(d (mapv (fn [id] [root id]) found) :inputs :evaluation-cycle {:chain found})]))))


(defn- check-fields
  "Pinned revisions are well formed, and every revision a node names is
   pinned."
  [_d rule root parents fields nodes]
  (let [at (fn [id & more] (into (node-chain root parents id) more))]
    (concat
      (rule [:fields] :fields :map-required fields (map? fields))
      (when (map? fields)
        (mapcat (fn [[revision field]]
                  (concat
                    (rule [:fields revision] :fields :revision-ref-required revision
                          (revision-ref? revision))
                    (rule [:fields revision] :fields :field-required field (map? field))
                    (when (map? field)
                      (if (contains? field :address)
                        (rule [:fields revision :address] :fields :field-address-invalid
                              (:address field) (content-address? (:address field)))
                        (concat
                          (rule [:fields revision :shape] :fields :shape-required (:shape field)
                                (and (vector? (:shape field))
                                     ((vecn 2 positive-integer?) (:shape field))))
                          (rule [:fields revision :precision] :fields :precision-required
                                (:precision field) (= :f32 (:precision field)))
                          (rule [:fields revision :rows] :fields :rows-required (:rows field)
                                (and (vector? (:rows field))
                                     (= (get-in field [:shape 0]) (count (:rows field)))
                                     (every? (vecn (get-in field [:shape 1]) num?)
                                             (:rows field)))))))))
                fields))
      (when (map? nodes)
        (mapcat (fn [[id node]]
                  (mapcat (fn [reference]
                            (rule (at id :inputs) :fields :revision-unpinned reference
                                  (contains? fields reference)))
                          (node-revision-refs node)))
                nodes)))))


(defn- check-budget
  [_d rule limits nodes depths]
  (concat
    (rule [:nodes] :nodes :complexity-budget
          {:nodes (count nodes) :limit (:nodes limits)}
          (or (nil? (:nodes limits)) (<= (count nodes) (:nodes limits))))
    (rule [:nodes] :children :complexity-budget
          {:children (reduce max 0 (map count (map child-ids (vals nodes))))
           :limit (:children limits)}
          (or (nil? (:children limits))
              (every? #(<= (count (child-ids %)) (:children limits)) (vals nodes))))
    (rule [:nodes] :depth :complexity-budget
          {:depth (reduce max 0 (vals depths)) :limit (:depth limits)}
          (or (nil? (:depth limits))
              (every? #(<= % (:depth limits)) (vals depths))))))


(defn structure
  "Stage 1 (v11:85) over the normalized world w: finite typed values, the
   closed World schema, clocks, space, references, the node graph, pinned
   revisions, the declared complexity budget and the §2.2 negative contract.
   One structural diagnostic per failure."
  [w limits]
  (if-not (map? w)
    [(profile/diagnostic :structural ::world [] :world :map-required {:value w})]
    (let [source (get w world-key ::world)
          d (fn [path requirement reason evidence]
              (profile/diagnostic :structural source path requirement reason evidence))
          rule (fn [path requirement reason evidence ok?]
                 (if ok? [] [(d path requirement reason {:value evidence})]))
          root (get w world-key)
          nodes (if (map? (:nodes w)) (:nodes w) {})
          roots (if (vector? (:roots w)) (:roots w) [])
          fields (if (map? (:fields w)) (:fields w) {})
          parents (parents-of {:nodes nodes})
          value-path (fn [path] (report-path root parents nodes path))]
      (vec
        (concat
          (check-envelope d rule w)
          (check-nodes d rule root parents nodes)
          (check-graph d rule root nodes roots)
          (check-fields d rule root parents fields nodes)
          (check-budget d rule limits nodes (reachable nodes roots))
          (map (fn [{:keys [path key owner]}]
                 (d (value-path path) :negative-contract :excluded-key
                    {:key key :owner owner}))
               (profile/scan-negative w)))))))


(defn structural-diagnostics
  "The stage 1 diagnostics of world, authored or scoped. A value that
   cannot be normalized is one structural diagnostic carrying the refusal
   reason and the node path of the offender."
  [world]
  (let [scoped-world (if (and (map? world) (some map? (:roots world [])))
                       (scoped world)
                       world)]
    (try
      (structure (norm scoped-world nil) {})
      (catch #?(:cljd Object :clj Throwable :cljs :default) e
        (if (refusal-reason e)
          [(refusal-diagnostic (get world world-key ::world) scoped-world e)]
          (throw e))))))


;; -----------------------------------------------------------------------------
;; Stage 2: the profile contract, independent of any device
;; -----------------------------------------------------------------------------


(defn- profile-view-of
  "The resolved profile view of an admission context, or the one semantic
   diagnostic that says why there is none."
  [context source]
  (let [manifest (:profile context)]
    (cond
      (:profile-view context)
      (:profile-view context)

      (nil? manifest)
      (profile/diagnostic :semantic source [profile-key] :profile :profile-required {})

      :else
      (let [resolved (profile/resolve-profile manifest (:profile-registry context)
                                              {:address (:profile-address context)
                                               :select (:profile-select context)})]
        (if (= :resolved (:status resolved))
          (:view resolved)
          (profile/diagnostic :semantic source [profile-key] :profile :profile-unresolved
                              {:diagnostics (:diagnostics resolved)}))))))


(defn- declared?
  [w closure address]
  (or (some #(= address %) (:definitions w)) (contains? closure address)))


(defn- cross-root-cycle
  "A portal or panel chain that reaches this world's own root again in the
   same frame (v11:156): `[root ... root]`, or nil."
  [w closure]
  (let [edges (fn [address]
                (vec (mapcat (fn [node] (filter qualified-keyword? [(:root node) (:content node)]))
                             (vals (if (= address (get w world-key))
                                     (:nodes w)
                                     (:nodes (get closure address) {}))))))]
    (cycle-in edges [(get w world-key)])))


(defn- collect-addresses
  [x found]
  (cond
    (qualified-keyword? x) (conj found x)
    (revision-ref? x) found
    (map? x) (reduce (fn [a e] (collect-addresses (val e) a)) found x)
    (vector? x) (reduce (fn [a v] (collect-addresses v a)) found x)
    :else found))


(defn node-references
  "The definition, root and asset addresses a node names: its prototype,
   the root it embeds or maps, the pose, probe, stream and grade it binds,
   and every address inside its attributes, placements, skin, morphs,
   material and runs. Attribute names (the keys of `:attributes`, the values
   of `:inputs`) are not addresses."
  [node]
  (set (concat
         (keep (fn [k]
                 (let [v (get node k)]
                   (when (qualified-keyword? v) v)))
               [:prototype :root :content :probe :stream :pose :grade :texture])
         (mapcat (fn [k]
                   (collect-addresses (if (= k :material)
                                        (dissoc (get node k) :emissive :base-color-factor :specular :shininess)
                                        (get node k))
                                      #{}))
                 [:attributes :placements :prior :skin :morphs :material :runs])
         (when-let [definition (or (get-in node [:material :emissive :definition])
                                   (get-in node [:emissive :definition]))]
           [definition])
         (when (semantic-paint? (:fill node))
           [(:shader (:fill node))]))))


(def kind-rules
  "The rules that replace `value-rules` for one kind's key."
  {[:scene/geometry :color] [color? :color-invalid]
   [:scene/geometry :texture] [qualified-keyword? :address-required]
   [:scene/geometry :double-sided?] [boolean? :boolean-required]
   [:scene/panel :shape] [(fn [x] (contains? #{:cylinder :quad} x)) :panel-shape-invalid]
   [:ui/image :orientation]
   [(fn [x]
      (contains? #{:identity :flip-x :rotate-180 :flip-y
                   :transpose :rotate-90 :transverse :rotate-270} x))
    :orientation-invalid]
   ;; Crop uses intrinsic image coordinates, or names the full image.
   [:ui/image :crop] [(fn [x] (or (= :full x) (positive-rect? x))) :crop-invalid]
   [:ui/image :fit] [(fn [x] (contains? #{:fill :contain :cover :none} x)) :fit-invalid]
   [:ui/image :destination] [positive-rect? :destination-invalid]})


(defn- check-node
  "Stage 2 diagnostics of one node at its node path chain."
  [d w view closure chain node]
  (let [kind (:op/kind node)
        known (contains? node-keys kind)
        allowed (into common-node-keys (node-keys kind))
        at (fn [& more] (into chain more))
        rule (fn [path requirement reason evidence ok?]
               (if ok? [] [(d path requirement reason {:value evidence})]))
        skin (:skin node)]
    (concat
      (when known
        (mapcat (fn [k] (rule (at k) k :node-key-unknown k (contains? allowed k)))
                (sort-by key-order (keys node))))
      (mapcat (fn [k]
                (when-let [[pred reason] (or (get kind-rules [kind k]) (get value-rules k))]
                  (when (and (contains? node k) (or (not known) (contains? allowed k)))
                    (rule (at k) k reason (get node k) (pred (get node k))))))
              (sort-by key-order (keys node)))
      (when known
        (mapcat (fn [k] (rule (at k) k :field-required (get node k) (contains? node k)))
                (required-node-keys kind)))
      (when (= :scene/geometry kind)
        (mapcat (fn [[k pred reason]]
                  (when (contains? node k)
                    (let [values (get node k)]
                      (rule (at k) k reason values
                            (and (vector? values) (vector? (:vertices node))
                                 (= (count values) (count (:vertices node)))
                                 (every? pred values))))))
                [[:normals (vecn 3 num?) :normals-invalid]
                 [:uvs (vecn 2 num?) :uvs-invalid]
                 [:colors color? :colors-invalid]]))
      (when (and (= :scene/geometry kind) (contains? node :indices))
        (let [{:keys [topology vertices indices]} node
              arity (case topology :lines 2 :triangles 3 nil)]
          (rule (at :indices) :indices :indices-invalid indices
                (and arity (vector? vertices) (vector? indices)
                     (every? (vecn arity #(and (integer? %) (<= 0 %) (< % (count vertices))))
                             indices)))))
      (when (and (= :view/portal kind) (scoped-ref? (:root node)))
        (let [[address id] (:root node)
              scene (get-in w [:nodes id])
              camera (:camera node)]
          (concat
            (rule (at :root) :root :portal-root-mismatch (:root node)
                  (and (= address (get w world-key)) (= (:root node) (first (:children node)))))
            (rule (at :root) :root :portal-root-unresolved id scene)
            (when scene
              (concat
                (rule (at :root) :root :portal-root-kind id (= :scene/group (:op/kind scene)))
                (rule (at :camera) :camera :portal-camera-unresolved camera
                      (and (= :scene/camera (get-in w [:nodes camera :op/kind]))
                           (contains? (reachable (:nodes w) [id]) camera))))))))
      (when (= :scene/instances kind)
        (rule (at :count) :count :count-required node
              (pos? (or (instance-count w closure node) 0))))
      (when (= :scene/panel kind)
        (when (= :quad (:shape node))
          (rule (at :quad3d) :quad3d :field-required node (contains? node :quad3d))))
      (when (= :meta/region kind)
        (rule (at :rect) :meta/region :region-shape-required node
              (or (contains? node :rect) (contains? node :shape))))
      (when (= :scene/camera kind)
        (concat
          (rule (at :far) :far :far-before-near node (< (:near node) (:far node)))
          (when (= :perspective (:projection node))
            (rule (at :vertical-fov-deg) :vertical-fov-deg :field-required node
                  (contains? node :vertical-fov-deg)))
          (when (= :orthographic (:projection node))
            (rule (at :extent) :extent :field-required node (contains? node :extent)))))
      (mapcat (fn [address]
                (rule (at :definitions) :definitions :definition-undeclared address
                      (declared? w closure address)))
              (sort-by key-order (remove #(contains? (:models view) %) (node-references node))))
      (when-let [rig (and skin (get closure (:skeleton skin)))]
        (concat
          (mapcat (fn [joint]
                    (rule (at :skin :joints) :skin :joint-unresolved joint
                          (contains? (:joints rig) joint)))
                  (:joints skin))
          (when-let [found (skin-cycle node rig)]
            [(d (at :skin) :skin :skin-cycle {:chain found})])))
      (mapcat (fn [[name reference]]
                (when (and (vector? reference) (= :node (first reference)))
                  (rule (at :inputs name) :inputs :input-unresolved reference
                        (contains? (:nodes w) (second reference)))))
              (:inputs node {}))
      (mapcat (fn [feature]
                (rule (at :op/kind) feature :feature-undeclared feature
                      (contains? (:features view) feature)))
              (sort-by key-order (node-features node)))
      (mapcat (fn [descriptor]
                (rule (at :op/kind) descriptor :capability-undeclared descriptor
                      (contains? (:capabilities view) descriptor)))
              (sort-by key-order (node-descriptors node))))))


(defn semantic
  "Stage 2 (v11:86) over the normalized world w under the resolved profile
   view: the profile contract of every node, and the cycles a closure can
   reveal (composition through prototypes, skin ancestry, portals)."
  [w view closure]
  (let [source (get w world-key ::world)
        d (fn [path requirement reason evidence]
            (profile/diagnostic :semantic source path requirement reason evidence))
        root (get w world-key)
        parents (parents-of w)]
    (vec (concat
           (mapcat (fn [[id node]]
                     (check-node d w view closure (node-chain root parents id) node))
                   (:nodes w))
           (when-let [found (composition-cycle w closure)]
             [(d [] :prototype :composition-cycle {:chain found})])
           (when-let [found (cross-root-cycle w closure)]
             [(d [] :root :portal-cycle {:chain found})])))))


;; -----------------------------------------------------------------------------
;; The requested projection, and stage 3: sink coverage
;; -----------------------------------------------------------------------------


(defn projection
  "What the World requests of a sink (v11:87): the semantic descriptors and
   features its nodes use, the combinations and ordering they rely on, the
   domains, kinds and references it names, its opaque nodes and its
   measured complexity.

   observes is the set of domains the sink declares it observes, `:*` for
   everything. A node of a domain the sink does not observe is not part of
   what that sink is asked to honor (an accessibility observer declares
   exactly what it observes). An opaque node always is: no sink can declare
   that it observes a kind no Layer 1 schema knows."
  ([w view]
   (projection w view :*))
  ([w view observes]
   (let [nodes (:nodes w)
         all (vals nodes)
         observed (filter (fn [node]
                            (or (= :* observes)
                                (contains? observes (node-domain node))
                                (opaque? node)))
                          all)
         features (reduce (fn [acc node]
                            (reduce (fn [a f] (update a f (fnil conj []) (:id node)))
                                    acc
                                    (node-features node)))
                          {}
                          observed)
         references (reduce (fn [acc node] (into acc (node-references node))) #{} observed)
         models (keep (fn [model] (get-in view [:models model])) references)]
     {:descriptors (set (mapcat node-descriptors observed))
      :features features
      :combinations (set (mapcat node-combinations observed))
      :ordering #{:painter}
      :domains (into #{} (map node-domain observed))
      :kinds (into #{} (map :op/kind observed))
      :references (set/union (set/difference references (set (keys (:models view))))
                             (set models))
      :opaque (vec (keep (fn [[id node]] (when (opaque? node) id)) nodes))
      :limits (let [depths (reachable nodes (:roots w))]
                {:nodes (count all)
                 :children (reduce max 0 (map count (map child-ids all)))
                 :depth (reduce max 0 (vals depths))})
      :color-space (:default-color-space view)})))


(defn sink-coverage
  "Stage 3 (v11:87): whether sink covers the whole requested projection
   (`projection` of the World for this sink).

   sink is evidence, a value: `{:sink id :capabilities #{descriptor}
   :features #{feature} :combinations #{kw} :ordering #{:painter}
   :output-spaces #{kw} :derivations #{address} :resolved #{address}
   :observes #{domain} :limits {kw n}}`.

   Every requested ordering, descriptor and combination must be covered
   before any visible effect. An opaque node, an unresolved reference or an
   unsupported descriptor refuses the frame, preserving the last presented
   geometry. The profile's feature gates follow `profile/coverage`: a
   missing required feature refuses, and an optional one downgrades only
   through an authorized derivation, which answers `:approximate` with a
   diagnostic: the caller derives a distinct root and re-checks coverage
   against it."
  [requested view sink]
  (let [source (:sink sink ::sink)
        refuse (fn [requirement reason evidence]
                 (let [diagnostic (profile/diagnostic :sink-coverage source
                                                      [profile-key requirement]
                                                      requirement reason evidence)]
                   {:status :refused
                    :stage :sink-coverage
                    :diagnostic diagnostic
                    :diagnostics [diagnostic]
                    :effect :preserve-last-presented-geometry}))
        requested-features (select-keys (:features view) (keys (:features requested)))
        base (profile/coverage (assoc view :features requested-features) sink)
        missing-ordering (set/difference (:ordering requested)
                                         (set (get sink :ordering [:painter])))
        unsupported (set/difference (:descriptors requested) (set (:capabilities sink)))
        missing-combinations (set/difference (:combinations requested)
                                             (set (:combinations sink)))
        unresolved (set/difference (:references requested) (set (:resolved sink)))]
    (if (= :refused (:status base))
      (-> base
          (assoc :effect :preserve-last-presented-geometry :stage :sink-coverage)
          (update :diagnostic assoc :source source))
      (cond
        (seq missing-ordering)
        (refuse :ordering :ordering-unsupported
                {:ordering (vec (sort-by key-order missing-ordering))})

        (seq unsupported)
        (refuse :capabilities :descriptor-unsupported
                {:descriptors (vec (sort-by key-order unsupported))})

        (seq missing-combinations)
        (refuse :combinations :combination-unsupported
                {:combinations (vec (sort-by key-order missing-combinations))})

        (seq (:opaque requested))
        (refuse :op/kind :opaque-uncovered {:nodes (vec (:opaque requested))})

        (seq unresolved)
        (refuse :definitions :definition-unresolved
                {:addresses (vec (sort-by key-order unresolved))})

        :else
        (cond-> base
          (contains? base :diagnostic) (update :diagnostic assoc :source source))))))


;; -----------------------------------------------------------------------------
;; The pipeline
;; -----------------------------------------------------------------------------


(defn- refused
  [diagnostics]
  (let [first-diagnostic (first diagnostics)]
    {:status :refused
     :stage (:stage first-diagnostic)
     :diagnostic first-diagnostic
     :diagnostics (vec diagnostics)
     :effect :preserve-last-presented-geometry}))


(defn- limits-of
  "The complexity budget: the profile's limits, tightened by the context's."
  [view context]
  (reduce-kv (fn [acc k v] (assoc acc k (min v (get acc k v))))
             (into {} (:limits view))
             (:limits context)))


(defn- cover
  "Stage 3 for a world that passed stages 1 and 2: the sink-coverage
   refusal, or the admitted (or approximate) result carrying it."
  [w requested view sink]
  (let [covered (sink-coverage requested view sink)]
    (if (= :refused (:status covered))
      covered
      (-> covered
          (assoc :world w
                 :projection requested
                 :sink-coverage (:status covered)
                 :status (if (= :approximate (:status covered)) :approximate :admitted)
                 :stages [:structural :semantic :sink-coverage])
          (dissoc :diagnostics)))))


(defn admission
  "Run the admission pipeline over world (v11:83-88) and answer the whole
   result. An authored World (inline roots) is scoped first.

     {:status :admitted :world w :projection p :stages [...]
      :sink-coverage :covered | :not-requested | :approximate}
     {:status :approximate :world w :projection p :downgrade [...] :diagnostic d}
     {:status :refused :stage s :diagnostic d :diagnostics [...]
      :effect :preserve-last-presented-geometry}

   context supplies the pinned facts the stages read, all of it values:

     {:profile manifest :profile-registry {address entry}   the profile to
      :profile-address a :profile-select {..}                resolve (v11:104)
      :profile-view view                                    or a resolved view
      :closure {address definition}                         prototypes, rigs
      :sink sink-evidence                                   stage 3; absent
                                                            leaves it unrequested
      :limits {keyword n}                                   tightens the budget}

   A diagnostic's `:source` is what it diagnoses: the World's root address
   for the structural and semantic stages, the sink for coverage, the
   terminal for physical feasibility.

   Stage 1 is structural, stage 2 the profile contract (each refusing with
   its diagnostics), stage 3 the sink coverage. Stage 4 is the lowerers':
   `physical-request` states what they must check against current terminal
   facts (`check-physical`), which never changes the semantic result."
  [world context]
  (let [source (if (map? world) (get world world-key) ::world)
        scoped-world (if (and (map? world) (some map? (:roots world []))) (scoped world) world)]
    (try
      (let [w (norm scoped-world nil)
            view (profile-view-of context (get w world-key ::world))]
        (if (profile/diagnostic? view)
          (refused [view])
          (let [stage-1 (structure w (limits-of view context))]
            (if (seq stage-1)
              (refused stage-1)
              (let [stage-2 (semantic w view (:closure context))]
                (if (seq stage-2)
                  (refused stage-2)
                  (let [requested (projection w view (get-in context [:sink :observes] :*))]
                    (if-some [sink (:sink context)]
                      (cover w requested view sink)
                      {:status :admitted
                       :world w
                       :projection requested
                       :sink-coverage :not-requested
                       :stages [:structural :semantic]}))))))))
      (catch #?(:cljd Object :clj Throwable :cljs :default) e
        (if (refusal-reason e)
          (refused [(refusal-diagnostic source scoped-world e)])
          (throw e))))))


(defn admit
  "The admitted World, or the first diagnostic of the stage that refused
   it (v11:83): a value or a diagnostic, each distinguishable with
   `profile/diagnostic?`. `admission` answers the whole result."
  [world context]
  (let [result (admission world context)]
    (if (= :admitted (:status result))
      (:world result)
      (:diagnostic result))))


(defn physical-request
  "What the lowerers must prove against current terminal facts before any
   effect (v11:88): the admitted projection's limits, features, descriptors
   and combinations."
  [admitted]
  (select-keys (:projection admitted) [:limits :features :descriptors :combinations]))


(defn check-physical
  "Stage 4 (v11:88), the lowerers' check, as diagnostics with stage
   `:physical`. terminal-facts describe the terminal the plan would run on:
   `{:terminal id :limits {keyword n} :descriptors #{kw} :features #{kw}
   :available? bool}`. Physical feasibility never feeds back into semantic
   validity: changing the adapter or the facts changes only this answer."
  [admitted terminal-facts]
  (let [request (physical-request admitted)
        source (:terminal terminal-facts ::terminal)
        d (fn [path requirement reason evidence]
            (profile/diagnostic :physical source path requirement reason evidence))]
    (vec
      (concat
        (when (false? (:available? terminal-facts))
          [(d [] :terminal :terminal-unavailable {:terminal source})])
        (keep (fn [[k v]]
                (let [capacity (get-in terminal-facts [:limits k] v)]
                  (when (> v capacity)
                    (d [:limits k] k :limit-exceeded {:needed v :capacity capacity}))))
              (:limits request))
        (map (fn [descriptor]
               (d [:descriptors descriptor] descriptor :descriptor-unsupported
                  {:descriptor descriptor}))
             (sort-by key-order (set/difference (:descriptors request)
                                                (set (:descriptors terminal-facts)))))
        (map (fn [feature]
               (d [:features feature] feature :feature-unsupported {:feature feature}))
             (sort-by key-order (set/difference (set (keys (:features request)))
                                                (set (:features terminal-facts)))))))))
