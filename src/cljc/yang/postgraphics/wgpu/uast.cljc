(ns yang.postgraphics.wgpu.uast
  "Pure, portable .cljc UAST-to-WGSL lowering compiler
   (docs/design/yang.postgraphics.wgsl.md §5.2, §6, §9, §10 wgsl-3).

   Repository Layer 3 (v11 Layer 2): lowers locally re-admitted
   `dao.postgraphics.uast` graphs into closed v1 `yang.wgsl` EDN and
   compiles them through `yang.wgsl/emit` with `{:library source/srgb-library}`.

   Zero raw `(str ...)` WGSL templates; every emitted shader byte passes
   through `yang.wgsl/emit`.

   Public API:
   - `lower-wgsl`     (admitted basis -> {:status :ok :wgsl-edn ... :specialization-key ... :layout ... :bindings ... :derivation ... :source-derivation ...})
   - `compile-wgsl`   (admitted basis -> {:status :ok :wgsl ... :content-hash ... :specialization-key ... :layout ... :bindings ... :derivation ... :source-derivation ... :diagnostics []})
   - `uniform-layout` (params -> std140/WGSL uniform struct byte offsets, sizes, alignment, explicit padding)
   - `pack-uniforms`  (layout-or-result param-values -> validated little-endian byte vector)
   - `hex->bytes` / `bytes->hex` (lossless lowercase-hex <-> byte-vector digest conversion)"
  (:require
    [clojure.string :as str]
    [dao.host.float :as hfloat]
    [dao.host.integer :as integer]
    [dao.host.text :as text]
    [dao.postgraphics.uast :as uast]
    [dao.postgraphics.world :as world]
    [yang.postgraphics.wgpu.shaders.source :as source]
    [yang.wgsl :as wgsl]))


;; =============================================================================
;; Constants, Digest Encoding & Portable Binary32 Packing
;; =============================================================================

(def ^:private hex-digits "0123456789abcdef")


(def ^:private hex-values
  (into {} (map (fn [i] [(subs hex-digits i (inc i)) i])) (range 16)))


(defn hex->bytes
  "Convert an even-length lowercase hexadecimal string into a vector of
   unsigned byte integers [0..255]. Returns nil if invalid."
  [s]
  (when (and (string? s) (even? (count s)) (pos? (count s)))
    (let [n (quot (count s) 2)]
      (loop [i 0
             out []]
        (if (= i n)
          out
          (let [hi (get hex-values (subs s (* 2 i) (inc (* 2 i))))
                lo (get hex-values (subs s (inc (* 2 i)) (+ 2 (* 2 i))))]
            (when (and hi lo)
              (recur (inc i) (conj out (+ (* 16 hi) lo))))))))))


(defn bytes->hex
  "Convert a vector of unsigned byte integers [0..255] into a lowercase
   hexadecimal string. Returns nil if invalid."
  [bs]
  (when (and (vector? bs)
             (pos? (count bs))
             (every? #(and (integer/exact-integer? %) (<= 0 % 255)) bs))
    (apply str
           (map (fn [b]
                  (let [hi (quot b 16)
                        lo (rem b 16)]
                    (str (subs hex-digits hi (inc hi))
                         (subs hex-digits lo (inc lo)))))
                bs))))


(defn- to-double
  [x]
  #?(:jolt (* 1.0 x)
     :cljd (double x)
     :clj (double x)
     :cljs x))


(defn- parse-hex32
  [h]
  (reduce (fn [acc i]
            (+ (* 16 acc) (get hex-values (subs h i (inc i)))))
          0
          (range 8)))


(def ^:private pow2-int-table
  (vec (take 53 (iterate #(* 2 %) 1))))


(defn- f32-bits-u32
  "Pure IEEE-754 binary64 -> binary32 unsigned 32-bit word strictly over
   `dao.host.float/float64->bits`, identical across CLJ, CLJS, CLJD, and Jolt."
  [x]
  (let [d (to-double x)
        bits-hex (hfloat/float64->bits d)
        hi (parse-hex32 (subs bits-hex 0 8))
        lo (parse-hex32 (subs bits-hex 8 16))
        sign (quot hi 0x80000000)
        sign-bit (* sign 0x80000000)
        exp64 (rem (quot hi 0x100000) 0x800)
        frac-hi (rem hi 0x100000)
        frac64 (+ (* frac-hi 4294967296) lo)]
    (cond
      (= exp64 2047)
      (if (zero? frac64)
        (+ sign-bit 0x7f800000)
        0x7fc00000)

      (zero? exp64)
      sign-bit

      :else
      (let [e (- exp64 1023)]
        (cond
          (> e 127)
          (+ sign-bit 0x7f800000)

          (< e -150)
          sign-bit

          (>= e -126)
          (let [q (quot frac64 536870912)
                rem29 (rem frac64 536870912)
                round-up? (or (> rem29 268435456)
                              (and (= rem29 268435456) (odd? q)))
                q' (if round-up? (inc q) q)]
            (if (= q' 8388608)
              (let [e' (inc e)]
                (if (> e' 127)
                  (+ sign-bit 0x7f800000)
                  (+ sign-bit (* (+ e' 127) 0x800000))))
              (+ sign-bit (* (+ e 127) 0x800000) q')))

          (= e -150)
          (if (pos? frac64)
            (+ sign-bit 1)
            sign-bit)

          :else
          (let [shift (- -97 e)
                denom (nth pow2-int-table shift)
                half (nth pow2-int-table (dec shift))
                sig64 (+ 4503599627370496 frac64)
                q (quot sig64 denom)
                r (rem sig64 denom)
                round-up? (or (> r half) (and (= r half) (odd? q)))
                q' (if round-up? (inc q) q)]
            (+ sign-bit q')))))))


(defn- f32-finite-bits?
  "True when a 32-bit IEEE-754 binary32 word represents a finite value
   (exponent < 255, rejecting +/-Infinity and NaN; P2-05)."
  [u]
  (not= 255 (rem (quot u 0x800000) 256)))


(defn- f32-bits->double
  "Exact binary64 value of a finite IEEE-754 binary32 word `u`."
  [u]
  (let [neg? (= 1 (quot u 0x80000000))
        exp8 (rem (quot u 0x800000) 256)
        frac (rem u 0x800000)]
    (cond
      (zero? exp8)
      (if (zero? frac)
        (hfloat/signed neg? 0.0)
        (hfloat/signed neg? (* frac (hfloat/pow2 -149))))

      :else
      (hfloat/signed neg? (* (+ 8388608 frac) (hfloat/pow2 (- exp8 150)))))))


(defn- u32->le-bytes
  [u]
  [(mod u 256)
   (mod (quot u 256) 256)
   (mod (quot u 65536) 256)
   (mod (quot u 16777216) 256)])


(defn- i32->le-bytes
  [n]
  (u32->le-bytes (if (neg? n) (+ n 4294967296) n)))


(defn- f32->le-bytes
  [x]
  (u32->le-bytes (f32-bits-u32 x)))


;; =============================================================================
;; Diagnostics & Refusal Helpers
;; =============================================================================

(defn- diag
  [code path message]
  {:code code :path path :message message})


(defn- refuse
  [reason path message]
  {:status :refused
   :reason reason
   :diagnostics [(diag reason path message)]})


(defn- refuse-diags
  ([reason diagnostics]
   {:status :refused
    :reason reason
    :diagnostics (vec diagnostics)})
  ([reason diagnostics extra]
   (merge {:status :refused
           :reason reason
           :diagnostics (vec diagnostics)}
          extra)))


;; =============================================================================
;; Type Classification, WGSL Type Mapping & Std140/Uniform Layout Calculator
;; =============================================================================

(def ^:private valid-realizations
  #{:packed-uniform-v1 :legacy-material-v1 :advect-compute-v1})


(def ^:private valid-output-transfers
  #{:linear :srgb-target :srgb-unorm})


(def ^:private valid-alpha-modes
  #{:premultiplied :straight})


(def ^:private valid-input-realizations
  #{:linear :hardware-srgb :encoded-srgb-unorm})


(defn- contains-bool?
  "True when type `t` is `:bool`, `[:vec :bool n]`, or an array containing bool."
  [t]
  (cond
    (= t :bool) true
    (and (vector? t) (= :vec (first t)) (= :bool (nth t 1))) true
    (and (vector? t) (= :array (first t)) (>= (count t) 2))
    (contains-bool? (nth t 1))
    :else false))


(defn- io-shareable-location-type?
  "W3C WGSL user-defined inter-stage `@location` types are numeric scalars
   and numeric vectors only (no bools, matrices, or arrays; P1-04)."
  [t]
  (or (contains? #{:f32 :i32 :u32} t)
      (and (vector? t)
           (= 3 (count t))
           (= :vec (first t))
           (contains? #{:f32 :i32 :u32} (nth t 1))
           (contains? #{2 3 4} (nth t 2)))))


(defn- integer-io-type?
  "True for scalar or vector integer types requiring `@interpolate(flat)`
   across vertex->fragment inter-stage boundaries in WGSL (P1-04)."
  [t]
  (or (contains? #{:i32 :u32} t)
      (and (vector? t)
           (= 3 (count t))
           (= :vec (first t))
           (contains? #{:i32 :u32} (nth t 1)))))


(defn wgsl-type
  "Map a `dao.postgraphics.uast` type to its canonical `yang.wgsl` v1 EDN type."
  [t]
  (cond
    (contains? #{:f32 :i32 :u32 :bool} t) t
    (and (vector? t) (= 3 (count t)) (= :vec (first t)))
    [(case (nth t 2) 2 :vec2 3 :vec3 4 :vec4) (nth t 1)]
    (and (vector? t) (= 3 (count t)) (= :mat (first t)))
    [(case (nth t 2) 2 :mat2x2 3 :mat3x3 4 :mat4x4) (nth t 1)]
    (and (vector? t) (= 3 (count t)) (= :array (first t)))
    [:array (wgsl-type (nth t 1)) (nth t 2)]
    :else nil))


(defn- round-up
  [align n]
  (let [r (rem n align)]
    (if (zero? r) n (+ n (- align r)))))


(defn- storage-type-align
  [t]
  (cond
    (contains? #{:f32 :i32 :u32} t) 4
    (and (vector? t) (= :vec (first t)))
    (case (nth t 2) 2 8 3 16 4 16)
    (and (vector? t) (= :mat (first t)))
    (case (nth t 2) 2 8 3 16 4 16)
    (and (vector? t) (= :array (first t)))
    (storage-type-align (nth t 1))
    :else nil))


(defn- storage-type-size
  [t]
  (cond
    (contains? #{:f32 :i32 :u32} t) 4
    (and (vector? t) (= :vec (first t)))
    (case (nth t 2) 2 8 3 12 4 16)
    (and (vector? t) (= :mat (first t)))
    (case (nth t 2) 2 16 3 48 4 64)
    (and (vector? t) (= :array (first t)))
    (let [et (nth t 1)
          n (nth t 2)
          ea (storage-type-align et)
          es (storage-type-size et)
          stride (round-up ea es)]
      (* n stride))
    :else nil))


(defn- uniform-array-stride-ok?
  "W3C WGSL uniform address space requires every array element stride to be a
   multiple of 16 bytes."
  [t]
  (if (and (vector? t) (= :array (first t)))
    (let [et (nth t 1)
          ea (storage-type-align et)
          es (storage-type-size et)
          stride (when (and ea es) (round-up ea es))]
      (and stride (zero? (rem stride 16)) (uniform-array-stride-ok? et)))
    true))


(defn- uniform-type-align
  [t]
  (if (and (vector? t) (= :array (first t)))
    (round-up 16 (storage-type-align (nth t 1)))
    (storage-type-align t)))


(defn- uniform-type-size
  [t]
  (if (and (vector? t) (= :array (first t)))
    (let [et (nth t 1)
          n (nth t 2)
          stride (round-up 16 (round-up (uniform-type-align et) (uniform-type-size et)))]
      (* n stride))
    (storage-type-size t)))


(defn- sanitize-ident
  "Sanitize string `s` into an ASCII WGSL identifier suffix portably across
   CLJ, CLJS, CLJD, and Jolt strictly over `dao.host.text`."
  [s]
  (let [n (text/unit-count s)
        cleaned (apply str
                       (map (fn [i]
                              (let [c (text/code-unit s i)]
                                (if (or (<= 65 c 90) (<= 97 c 122) (<= 48 c 57) (= 95 c))
                                  (subs s i (inc i))
                                  "_")))
                            (range n)))]
    (if (or (zero? (text/unit-count cleaned))
            (let [c0 (text/code-unit cleaned 0)] (<= 48 c0 57)))
      (str "n_" cleaned)
      cleaned)))


(defn- kw->ident-suffix
  [k]
  (sanitize-ident
    (if (namespace k)
      (str (namespace k) "_" (name k))
      (name k))))


(defn- entry->wgsl-fn-name
  [entry]
  (let [raw (cond
              (keyword? entry) (name entry)
              (and (string? entry) (pos? (count entry))) entry
              :else nil)]
    (when raw
      (let [s (str/replace raw "-" "_")
            kw (keyword s)
            probe (wgsl/emit [:wgsl/module [:fn kw [] :void]])]
        (when (= :ok (:status probe))
          kw)))))


(defn uniform-layout
  "Compute deterministic WGSL uniform struct layout for ordered uniform
   descriptors `[{:name k :field kw :type t :range r} ...]`.
   Aligns vec3<f32>/vec4<f32>/mat3x3<f32>/mat4x4<f32> and uniform arrays to
   16 bytes, vec2/mat2x2 to 8 bytes, scalars to 4 bytes, and rounds struct size
   up to struct alignment. Emits explicit 4-byte `pad_k: u32` fields in
   `:struct-fields` whenever a uniform array's natural member offset would fall
   below its required 16-byte uniform offset (P1-05), ensuring 100% offset
   agreement with Naga and WebGPU. Refuses bool/bool-vector types and
   non-16-byte-strided uniform arrays."
  [params]
  (loop [idx 0
         cursor 0
         max-align 1
         pad-idx 0
         members []
         struct-fields []]
    (if (= idx (count params))
      (let [total-size (if (empty? members) 0 (round-up max-align cursor))
            padded-size (if (empty? members) 0 (round-up 16 total-size))]
        {:status :ok
         :size total-size
         :align (if (empty? members) 0 max-align)
         :padded-size padded-size
         :members members
         :struct-fields struct-fields})
      (let [p (nth params idx)
            t (:type p)
            fid (or (:field p)
                    (keyword (str "u_" idx "_" (kw->ident-suffix (:name p)))))]
        (cond
          (contains-bool? t)
          (refuse :non-host-shareable-type [:uniforms (:name p)]
                  "Boolean type is prohibited in host-shareable uniform buffer")

          (not (uniform-array-stride-ok? t))
          (refuse :invalid-uniform-array-stride [:uniforms (:name p)]
                  "Uniform array element stride must be a multiple of 16 bytes")

          :else
          (let [req-a (uniform-type-align t)
                nat-a (storage-type-align t)
                s (uniform-type-size t)]
            (if-not (and req-a nat-a s)
              (refuse :unsupported-type [:uniforms (:name p)]
                      "Unsupported type in uniform buffer layout")
              (let [target-offset (round-up req-a cursor)
                    natural-offset (round-up nat-a cursor)
                    ;; P1-05: when WGSL's natural offset is smaller than the
                    ;; uniform-required 16-byte alignment (e.g. array<mat2x2<f32>, N>
                    ;; after an f32), emit explicit u32 padding fields so the
                    ;; emitted struct's natural offset equals target-offset.
                    [pad-idx' sfields']
                    (if (< natural-offset target-offset)
                      (let [pad-cursor (round-up 4 cursor)
                            pad-words (quot (- target-offset pad-cursor) 4)]
                        [(+ pad-idx pad-words)
                         (into struct-fields
                               (map (fn [k] [(keyword (str "pad_" (+ pad-idx k))) :u32]))
                               (range pad-words))])
                      [pad-idx struct-fields])]
                (recur (inc idx)
                       (+ target-offset s)
                       (max max-align req-a)
                       pad-idx'
                       (conj members
                             (cond-> {:name (:name p)
                                      :field fid
                                      :type t
                                      :offset target-offset
                                      :size s
                                      :align req-a}
                               (contains? p :range)
                               (assoc :range (:range p))))
                       (conj sfields' [fid (wgsl-type t)]))))))))))


;; =============================================================================
;; Pure Host-Side Uniform Buffer Packing Mirror
;; =============================================================================

(defn- scalar-check
  "Check scalar `v` against declared type `t`, rejecting non-finite binary64
   values and finite binary64 values that overflow to binary32 +/-Inf (P2-05).
   Returns nil when valid, or a refusal reason keyword."
  [t v]
  (case t
    :f32 (cond
           (not (and (number? v) (hfloat/finite? (to-double v))))
           :param-type-mismatch

           (not (f32-finite-bits? (f32-bits-u32 v)))
           :f32-overflow

           :else nil)
    :i32 (when-not (and (integer/exact-integer? v) (<= -2147483648 v 2147483647))
           :param-type-mismatch)
    :u32 (when-not (and (integer/exact-integer? v) (<= 0 v 4294967295))
           :param-type-mismatch)
    :param-type-mismatch))


(defn- value-check
  "Recursively validate runtime parameter value `v` against type `t`. Returns
   nil on success, or a refusal reason keyword (`:f32-overflow` or
   `:param-type-mismatch`)."
  [t v]
  (cond
    (contains? #{:f32 :i32 :u32} t) (scalar-check t v)

    (and (vector? t) (= :vec (first t)))
    (if-not (and (vector? v) (= (nth t 2) (count v)))
      :param-type-mismatch
      (some #(scalar-check (nth t 1) %) v))

    (and (vector? t) (= :mat (first t)))
    (let [n (nth t 2)]
      (if-not (and (vector? v) (= (* n n) (count v)))
        :param-type-mismatch
        (some #(scalar-check :f32 %) v)))

    (and (vector? t) (= :array (first t)))
    (if-not (and (vector? v) (= (nth t 2) (count v)))
      :param-type-mismatch
      (some #(value-check (nth t 1) %) v))

    :else :param-type-mismatch))


(defn- represented-leaves-in-range?
  "Validate every leaf of `v` against `[lo hi]` using the actual represented
   binary32 value for `:f32` leaves (P2-05)."
  [t lo hi v]
  (cond
    (= t :f32)
    (let [rv (f32-bits->double (f32-bits-u32 v))]
      (and (<= lo rv hi) (<= lo (to-double v) hi)))

    (contains? #{:i32 :u32} t)
    (and (number? v) (<= lo v hi))

    (and (vector? t) (= :vec (first t)))
    (every? #(represented-leaves-in-range? (nth t 1) lo hi %) v)

    (and (vector? t) (= :mat (first t)))
    (every? #(represented-leaves-in-range? :f32 lo hi %) v)

    (and (vector? t) (= :array (first t)))
    (every? #(represented-leaves-in-range? (nth t 1) lo hi %) v)

    :else false))


(defn- write-bytes-at
  [buf offset bs]
  (loop [i 0
         b buf]
    (if (= i (count bs))
      b
      (recur (inc i) (assoc b (+ offset i) (nth bs i))))))


(defn- pack-scalar
  [t v]
  (case t
    :f32 (f32->le-bytes v)
    :i32 (i32->le-bytes v)
    :u32 (u32->le-bytes v)))


(defn- pack-value-at
  [buf offset t v]
  (cond
    (contains? #{:f32 :i32 :u32} t)
    (write-bytes-at buf offset (pack-scalar t v))

    (and (vector? t) (= :vec (first t)))
    (let [st (nth t 1)]
      (loop [i 0
             b buf]
        (if (= i (count v))
          b
          (recur (inc i)
                 (write-bytes-at b (+ offset (* 4 i)) (pack-scalar st (nth v i)))))))

    (and (vector? t) (= :mat (first t)))
    (let [n (nth t 2)
          col-stride (case n 2 8 3 16 4 16)]
      (loop [col 0
             b buf]
        (if (= col n)
          b
          (let [col-off (+ offset (* col col-stride))
                b' (loop [row 0
                          bb b]
                     (if (= row n)
                       bb
                       (recur (inc row)
                              (write-bytes-at bb
                                              (+ col-off (* 4 row))
                                              (f32->le-bytes (nth v (+ (* col n) row)))))))]
            (recur (inc col) b')))))

    (and (vector? t) (= :array (first t)))
    (let [et (nth t 1)
          stride (round-up 16 (round-up (uniform-type-align et) (uniform-type-size et)))]
      (loop [i 0
             b buf]
        (if (= i (count v))
          b
          (recur (inc i)
                 (pack-value-at b (+ offset (* i stride)) et (nth v i))))))

    :else buf))


(defn pack-uniforms
  "Pack a map of `{param-name value}` into a little-endian byte vector matching
   the WGSL uniform layout returned by `uniform-layout`, `lower-wgsl`, or
   `compile-wgsl`. Rejects binary32 overflow (P2-05) and enforces declared
   parameter types and `:range` contracts against the represented binary32
   value before packing (matching `dao.postgraphics.uast/evaluate`)."
  [layout-or-result param-values]
  (let [ul (cond
             (and (map? layout-or-result) (contains? layout-or-result :uniforms))
             (:uniforms layout-or-result)
             (and (map? layout-or-result) (contains? layout-or-result :layout))
             (get-in layout-or-result [:layout :uniforms])
             :else layout-or-result)]
    (cond
      (not (and (map? ul) (vector? (:members ul)) (integer/exact-integer? (:size ul))))
      (refuse :invalid-layout [:layout] "Expected a uniform layout descriptor")

      (not (map? param-values))
      (refuse :invalid-params [:params] "Parameter values must be a map")

      :else
      (let [members (:members ul)
            err (some (fn [{:keys [name type range]}]
                        (if-not (contains? param-values name)
                          (refuse :input-missing [:params name]
                                  "Missing required uniform parameter")
                          (let [v (get param-values name)
                                v-err (value-check type v)]
                            (cond
                              v-err
                              (refuse v-err [:params name]
                                      (if (= :f32-overflow v-err)
                                        "Uniform parameter overflows finite binary32 range"
                                        "Uniform parameter value does not match declared type"))

                              (and range (not (represented-leaves-in-range? type (first range) (second range) v)))
                              (refuse :param-out-of-range [:params name]
                                      "Uniform parameter value violates declared range")

                              :else nil))))
                      members)]
        (if err
          err
          (let [buf-size (:size ul)
                init-buf (vec (repeat buf-size 0))
                packed (reduce (fn [b {:keys [name type offset]}]
                                 (pack-value-at b offset type (get param-values name)))
                               init-buf
                               members)]
            {:status :ok
             :size buf-size
             :bytes packed}))))))


;; =============================================================================
;; Local Re-Admission, Bounded Envelope Validation & Governance Verification
;; =============================================================================

(def ^:private allowed-admitted-key-keys
  #{:graph :stage :uniformity :constants})


(def ^:private allowed-graph-keys
  #{:stage :inputs :outputs :bodies :fields :textures :constants :functions})


(def ^:private max-envelope-descriptors 256)
(def ^:private max-envelope-depth 48)
(def ^:private max-envelope-nodes 4096)
(def ^:private max-data-depth 104)
(def ^:private max-data-nodes 32768)


(defn plain-map?
  "True when `x` is a non-sorted map (sorted maps throw ClassCastException on
   incomparable keyword lookups like `(get (sorted-map 1 1) :status)`)."
  [x]
  (and (map? x) (not (sorted? x))))


(defn- hash-digest-keyword?
  "Matches `dao.postgraphics.uast`'s canonical policy/lowering digest keyword."
  [x]
  (or (world/content-address? x)
      (and (qualified-keyword? x)
           (= "hash" (namespace x))
           (let [n (name x)]
             (and (= 71 (count n))
                  (let [prefix (subs n 0 7)]
                    (or (= "blake3-" prefix) (= "sha256-" prefix)))
                  (some? (hex->bytes (subs n 7))))))))


(defn- policy-digest-for-limits
  "Derive canonical local admission policy digest from the actual effective
   admission limits (P2-01)."
  [limits]
  (keyword "hash"
           (str "blake3-"
                (world/digest {:policy :dao.postgraphics.uast/local-admission-v1
                               :limits limits}))))


(defn- safe-world-normalize
  [x]
  (try
    (world/normalize x)
    (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) _
      ::invalid)))


(defn- safe-world-address
  [x]
  (try
    (world/address x)
    (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) _
      nil)))


(defn- bounded-value-walk
  "Total, fail-fast structural walk over ANY arbitrary value (maps, vectors,
   sets, lists/seqs) enforcing strict depth and node budgets and rejecting
   sorted collections before any `world/address`, `world/normalize`, or
   recursive traversal (P2-04)."
  [x depth budget]
  (vswap! budget dec)
  (cond
    (neg? @budget) :complexity-budget
    (> depth max-data-depth) :depth-exceeded
    (sorted? x) :sorted-collection
    (map? x)
    (if (> (count x) @budget)
      :complexity-budget
      (reduce-kv
        (fn [_ k v]
          (if-let [err (or (bounded-value-walk k (inc depth) budget)
                           (bounded-value-walk v (inc depth) budget))]
            (reduced err)
            nil))
        nil
        x))
    (or (vector? x) (list? x) (seq? x) (set? x) (coll? x))
    (loop [s (seq x)]
      (when s
        (if-let [err (bounded-value-walk (first s) (inc depth) budget)]
          err
          (recur (next s)))))
    :else nil))


(defn bounded-value-check
  "Return nil when `x` is structurally bounded and contains no sorted
   collections, or a refusal keyword (`:depth-exceeded`, `:complexity-budget`,
   `:sorted-collection`). Runs BEFORE any `world/address` or `world/normalize`
   call (P2-04)."
  [x]
  (bounded-value-walk x 0 (volatile! max-data-nodes)))


(defn- bounded-node-walk
  "Bounded fail-fast structural walk over an untrusted expression tree before
   any recursive qualification (P2-04). Collects all encountered keyword
   namespaces into `ns-acc`."
  [node depth budget ns-acc]
  (vswap! budget dec)
  (cond
    (neg? @budget) :complexity-budget
    (> depth max-envelope-depth) :depth-exceeded
    (not (plain-map? node)) nil
    (> (count node) 24) :complexity-budget
    :else
    (do
      (doseq [k [:name :field :texture :over]]
        (let [v (get node k)]
          (when (and (keyword? v) (namespace v))
            (vswap! ns-acc conj (namespace v)))))
      (or (some (fn [slot]
                  (when (contains? node slot)
                    (bounded-node-walk (get node slot) (inc depth) budget ns-acc)))
                [:index :of :test :then :else :at :lod :count :init :body])
          (some (fn [slot]
                  (let [v (get node slot)]
                    (when (vector? v)
                      (if (> (count v) @budget)
                        :complexity-budget
                        (some #(bounded-node-walk % (inc depth) budget ns-acc) v)))))
                [:of :args])))))


(defn check-graph-envelope
  "Total, bounded structural, container, and closed-key envelope validation
   over the ENTIRE graph value (including all descriptors such as `:domain`,
   `:inputs`, `:outputs`, `:constants`, `:fields`, `:textures`, `:bodies`,
   and `:functions`) run BEFORE any `uast/constants-of`, `world/normalize`,
   `world/address`, or recursive traversal (P0-01, P2-04)."
  [graph]
  (if-not (plain-map? graph)
    (refuse :unverified-admission [:graph] "Graph must be a plain map")
    (if-let [val-err (bounded-value-check graph)]
      (refuse :unverified-admission [:graph]
              (case val-err
                :depth-exceeded "Graph structural depth exceeds budget"
                :sorted-collection "Graph contains unsupported sorted collection"
                "Graph structural size exceeds budget"))
      (cond
        (> (count graph) (count allowed-graph-keys))
        (refuse :unverified-admission [:graph] "Graph contains unknown top-level keys")

        (not (every? allowed-graph-keys (keys graph)))
        (refuse :unverified-admission [:graph] "Graph contains unknown top-level keys")

        (not (every? #(contains? graph %) [:stage :inputs :outputs :bodies]))
        (refuse :unverified-admission [:graph] "Graph missing required top-level fields")

        (not (and (vector? (:inputs graph))
                  (<= (count (:inputs graph)) max-envelope-descriptors)
                  (every? plain-map? (:inputs graph))))
        (refuse :unverified-admission [:graph :inputs] "Graph :inputs must be a bounded vector of maps")

        (not (and (vector? (:outputs graph))
                  (pos? (count (:outputs graph)))
                  (<= (count (:outputs graph)) max-envelope-descriptors)
                  (every? plain-map? (:outputs graph))))
        (refuse :unverified-admission [:graph :outputs] "Graph :outputs must be a bounded non-empty vector of maps")

        (not (and (plain-map? (:bodies graph))
                  (<= (count (:bodies graph)) max-envelope-descriptors)))
        (refuse :unverified-admission [:graph :bodies] "Graph :bodies must be a bounded map")

        (not (and (vector? (get graph :fields []))
                  (<= (count (get graph :fields [])) max-envelope-descriptors)
                  (every? plain-map? (get graph :fields []))))
        (refuse :unverified-admission [:graph :fields] "Graph :fields must be a bounded vector of maps")

        (not (and (vector? (get graph :textures []))
                  (<= (count (get graph :textures [])) max-envelope-descriptors)
                  (every? plain-map? (get graph :textures []))))
        (refuse :unverified-admission [:graph :textures] "Graph :textures must be a bounded vector of maps")

        (not (and (vector? (get graph :constants []))
                  (<= (count (get graph :constants [])) max-envelope-descriptors)
                  (every? #(and (plain-map? %) (keyword? (:name %))) (get graph :constants []))))
        (refuse :unverified-admission [:graph :constants] "Graph :constants must be a bounded vector of named maps")

        (not (and (plain-map? (get graph :functions {}))
                  (<= (count (get graph :functions {})) max-envelope-descriptors)))
        (refuse :unverified-admission [:graph :functions] "Graph :functions must be a bounded map")

        :else
        ;; P2-04: bound AST depth & node count BEFORE world/address or recursive normalization
        (let [budget (volatile! max-envelope-nodes)
              ns-acc (volatile! #{})
              overflow (or (some #(bounded-node-walk % 1 budget ns-acc) (vals (:bodies graph)))
                           (some (fn [[_ f]]
                                   (when (and (plain-map? f) (contains? f :body))
                                     (bounded-node-walk (:body f) 1 budget ns-acc)))
                                 (get graph :functions {})))]
          (if overflow
            (refuse :unverified-admission [:graph]
                    (if (= :depth-exceeded overflow)
                      "Graph expression depth exceeds budget"
                      "Graph node count exceeds budget"))
            {:status :ok}))))))


(defn- legacy-unqualified-graph?
  "True when a `:legacy-material-v1` graph uses unqualified names or omits
   `:units`/`:domain` metadata (as in pre-wgsl-3 `wgpu_test.cljc` fixtures)."
  [graph]
  (or (some #(or (not (qualified-keyword? (:name %)))
                 (not (contains? % :units))
                 (not (contains? % :domain)))
            (:inputs graph))
      (some #(or (not (qualified-keyword? (:name %)))
                 (not (contains? % :units))
                 (not (contains? % :domain)))
            (:outputs graph))
      (some #(not (qualified-keyword? (:name %))) (get graph :constants []))
      (some #(not (qualified-keyword? (:name %))) (get graph :fields []))
      (some #(not (qualified-keyword? (:name %))) (get graph :textures []))
      (some #(not (qualified-keyword? %)) (keys (get graph :functions {})))))


(defn- pick-fresh-legacy-ns
  "Pick a keyword namespace guaranteed absent from `used-namespaces`, making
   unqualified -> qualified mapping provably injective and reversible (P0-01)."
  [used-namespaces]
  (if-not (contains? used-namespaces "legacy")
    "legacy"
    (loop [i 0]
      (let [cand (str "legacy-" i)]
        (if-not (contains? used-namespaces cand)
          cand
          (recur (inc i)))))))


(defn- remap-node-kws
  "Apply bijective keyword mapper `f` to every identifier reference in a bounded
   expression tree."
  [node f]
  (if-not (map? node)
    node
    (case (:type node)
      (:param :constant)
      (update node :name f)

      :read
      (-> node
          (update :field f)
          (update :index #(remap-node-kws % f)))

      :component
      (update node :of #(remap-node-kws % f))

      :combine
      (update node :of #(if (vector? %) (mapv (fn [c] (remap-node-kws c f)) %) %))

      :call
      (update node :args #(if (vector? %) (mapv (fn [c] (remap-node-kws c f)) %) %))

      :if
      (-> node
          (update :test #(remap-node-kws % f))
          (update :then #(remap-node-kws % f))
          (update :else #(remap-node-kws % f)))

      :sample
      (cond-> (-> node
                  (update :texture f)
                  (update :at #(remap-node-kws % f)))
        (contains? node :lod) (update :lod #(remap-node-kws % f)))

      :invoke
      (-> node
          (update :name f)
          (update :args #(if (vector? %) (mapv (fn [c] (remap-node-kws c f)) %) %)))

      :fold
      (-> node
          (update :over f)
          (update :count #(remap-node-kws % f))
          (update :init #(remap-node-kws % f))
          (update :body #(remap-node-kws % f)))

      node)))


(defn- adapt-legacy-graph-injective
  "Validate exact original output/body keys, distinct descriptor names, and
   bounded AST size, then construct a provably injective, reversible legacy
   qualification mapping into a fresh namespace absent from the graph (P0-01, P2-04)."
  [graph]
  (let [outputs (:outputs graph)
        inputs (:inputs graph)
        constants (get graph :constants [])
        fields (get graph :fields [])
        textures (get graph :textures [])
        bodies (:bodies graph)
        functions (get graph :functions {})
        out-names (mapv :name outputs)
        distinct-kws? (fn [xs] (and (every? keyword? xs) (or (empty? xs) (apply distinct? xs))))]
    (cond
      (not (and (distinct-kws? out-names)
                (distinct-kws? (mapv :name inputs))
                (distinct-kws? (mapv :name constants))
                (distinct-kws? (mapv :name fields))
                (distinct-kws? (mapv :name textures))
                (every? keyword? (keys bodies))
                (every? keyword? (keys functions))))
      (refuse :unverified-admission [:graph] "Legacy graph descriptors must use distinct keyword names")

      ;; P0-01: exact equality of original output names and original body keys
      (not= (set out-names) (set (keys bodies)))
      (refuse :unverified-admission [:graph :bodies]
              "Legacy graph :bodies keys must exactly match declared :outputs names")

      :else
      (let [ns-acc (volatile! #{})
            budget (volatile! max-envelope-nodes)
            record-kw! (fn [k] (when (and (keyword? k) (namespace k)) (vswap! ns-acc conj (namespace k))))
            _ (doseq [k (concat out-names (map :name inputs) (map :name constants)
                                (map :name fields) (map :name textures)
                                (keys bodies) (keys functions))]
                (record-kw! k))
            _ (doseq [[_ f] functions]
                (when (and (map? f) (vector? (:params f)))
                  (doseq [p (:params f)] (record-kw! p))))
            overflow
            (or (some #(bounded-node-walk % 1 budget ns-acc) (vals bodies))
                (some (fn [[_ f]]
                        (when (and (map? f) (contains? f :body))
                          (bounded-node-walk (:body f) 1 budget ns-acc)))
                      functions))]
        (if overflow
          (refuse :unverified-admission [:graph]
                  (if (= :depth-exceeded overflow)
                    "Legacy graph expression depth exceeds budget"
                    "Legacy graph node count exceeds budget"))
          (let [fresh-ns (pick-fresh-legacy-ns @ns-acc)
                fwd (fn [k]
                      (if (and (keyword? k) (nil? (namespace k)))
                        (keyword fresh-ns (name k))
                        k))
                back (fn [k]
                       (if (and (keyword? k) (= fresh-ns (namespace k)))
                         (keyword (name k))
                         k))
                input-omitted (into {} (map (fn [inp]
                                              [(:name inp)
                                               {:units? (contains? inp :units)
                                                :domain? (contains? inp :domain)}]))
                                    inputs)
                output-omitted (into {} (map (fn [out]
                                               [(:name out)
                                                {:units? (contains? out :units)
                                                 :domain? (contains? out :domain)}]))
                                     outputs)
                defn-map
                {:dao.postgraphics.model/definition :dao.postgraphics.uast/legacy-readmit
                 :version uast/version
                 :stage (:stage graph)
                 :inputs (mapv (fn [inp]
                                 (cond-> (update inp :name fwd)
                                   (not (contains? inp :units)) (assoc :units :scalar)
                                   (not (contains? inp :domain)) (assoc :domain :legacy)))
                               inputs)
                 :outputs (mapv (fn [out]
                                  (cond-> (update out :name fwd)
                                    (not (contains? out :units)) (assoc :units :scalar)
                                    (not (contains? out :domain)) (assoc :domain :legacy)))
                                outputs)
                 :constants (mapv #(update % :name fwd) constants)
                 :fields (mapv #(update % :name fwd) fields)
                 :textures (mapv #(update % :name fwd) textures)
                 :bodies (into {} (map (fn [[k v]] [(fwd k) (remap-node-kws v fwd)])) bodies)
                 :functions (into {}
                                  (map (fn [[k f]]
                                         [(fwd k)
                                          (if (map? f)
                                            (-> f
                                                (update :params #(if (vector? %) (mapv fwd %) %))
                                                (update :body #(remap-node-kws % fwd)))
                                            f)]))
                                  functions)}]
            {:status :ok
             :defn-map defn-map
             :fwd fwd
             :back back
             :input-omitted input-omitted
             :output-omitted output-omitted
             :orig-keys (set (keys graph))}))))))


(defn- unadapt-canonical-graph
  "Invert the bijective legacy namespace mapping over `(:graph re)` so lowering
   uses ONLY the locally re-admitted canonical graph while restoring original
   external names and omitted metadata keys (P0-01, P1-01)."
  [re-graph {:keys [back input-omitted output-omitted orig-keys]}]
  (let [un-inputs (mapv (fn [inp]
                          (let [orig-name (back (:name inp))
                                {:keys [units? domain?]} (get input-omitted orig-name)]
                            (cond-> (assoc inp :name orig-name)
                              (not units?) (dissoc :units)
                              (not domain?) (dissoc :domain))))
                        (:inputs re-graph))
        un-outputs (mapv (fn [out]
                           (let [orig-name (back (:name out))
                                 {:keys [units? domain?]} (get output-omitted orig-name)]
                             (cond-> (assoc out :name orig-name)
                               (not units?) (dissoc :units)
                               (not domain?) (dissoc :domain))))
                         (:outputs re-graph))
        un-consts (mapv #(update % :name back) (:constants re-graph))
        un-fields (mapv #(update % :name back) (:fields re-graph))
        un-texs (mapv #(update % :name back) (:textures re-graph))
        un-bodies (into {} (map (fn [[k v]] [(back k) (remap-node-kws v back)])) (:bodies re-graph))
        un-fns (into {}
                     (map (fn [[k f]]
                            [(back k)
                             (-> f
                                 (update :params #(mapv back %))
                                 (update :body #(remap-node-kws % back)))]))
                     (:functions re-graph))
        full {:stage (:stage re-graph)
              :inputs un-inputs
              :outputs un-outputs
              :bodies un-bodies
              :fields un-fields
              :textures un-texs
              :constants un-consts
              :functions un-fns}]
    (select-keys full orig-keys)))


(defn- node-at-diagnostic-path
  "Locate the deepest expression node map along a `dao.postgraphics.uast`
   diagnostic `:path` inside `defn-map` (handles both `:bodies` and
   `:functions` paths as well as `[slot-key index]` segments; P2-03)."
  [defn-map path]
  (when (and (plain-map? defn-map) (vector? path) (seq path))
    (let [root-path (if (= :bodies (first path))
                      path
                      (into [:functions] path))]
      (loop [cur defn-map
             rem root-path
             last-node nil]
        (let [last-node' (if (and (plain-map? cur) (contains? cur :type)) cur last-node)]
          (if (empty? rem)
            last-node'
            (let [seg (first rem)
                  nxt (cond
                        (and (vector? seg) (= 2 (count seg)) (plain-map? cur))
                        (let [v (get cur (nth seg 0))
                              i (nth seg 1)]
                          (when (and (vector? v) (integer/exact-integer? i)
                                     (<= 0 i) (< i (count v)))
                            (nth v i)))

                        (plain-map? cur)
                        (get cur seg)

                        :else nil)]
              (if (some? nxt)
                (recur nxt (rest rem) last-node')
                last-node'))))))))


(defn- verify-local-admission
  "Strictly re-verify an admitted map locally through `dao.postgraphics.uast/admit`
   and content-address binding so peer-supplied or tampered `{:status :admitted}`
   records, unknown `:key` fields, noncanonical literals, sorted collections,
   and raw `yang.wgsl` EDN are rejected before emission (P0-01, P1-01, P2-04).
   Always returns the locally re-admitted canonical graph and locally
   reconstructed canonical key."
  [admitted realization]
  (cond
    (or (vector? admitted)
        (string? admitted)
        (not (plain-map? admitted))
        (contains? admitted :wgsl-edn))
    (refuse :untrusted-input []
            "Untrusted input; only locally re-admitted UAST graphs may be lowered")

    (or (not= :admitted (:status admitted))
        (not (plain-map? (:graph admitted)))
        (not (plain-map? (:key admitted))))
    (refuse :not-admitted []
            "Input must carry :status :admitted with :graph and :key maps")

    :else
    (let [graph (:graph admitted)
          akey (:key admitted)
          env-res (check-graph-envelope graph)
          key-err (when (= :ok (:status env-res)) (bounded-value-check akey))]
      (cond
        (not= :ok (:status env-res))
        env-res

        (some? key-err)
        (refuse :unverified-admission [:key]
                "Admitted :key failed bounded structural validation")

        ;; P1-01: closed key set on (:key admitted) — reject any extra/unknown keys
        (not= allowed-admitted-key-keys (set (keys akey)))
        (refuse :unverified-admission [:key]
                "Admitted :key must contain exactly :graph, :stage, :uniformity, and :constants")

        :else
        (let [graph-addr (safe-world-address graph)
              norm-akey-consts (safe-world-normalize (:constants akey))
              norm-graph-consts (safe-world-normalize (uast/constants-of (get graph :constants [])))]
          (cond
            (nil? graph-addr)
            (refuse :unverified-admission [:graph]
                    "Graph failed canonical normalization")

            (not= (:graph akey) graph-addr)
            (refuse :unverified-admission [:key :graph]
                    "Admitted graph address does not match canonical digest of :graph")

            (not= (:stage graph) (:stage akey))
            (refuse :unverified-admission [:key :stage]
                    "Admitted :key :stage disagrees with :graph :stage")

            (not (map? (:uniformity akey)))
            (refuse :unverified-admission [:key :uniformity]
                    "Admitted :key missing :uniformity map")

            (or (= ::invalid norm-akey-consts)
                (= ::invalid norm-graph-consts)
                (not= norm-akey-consts norm-graph-consts))
            (refuse :unverified-admission [:key :constants]
                    "Admitted :key :constants disagrees with :graph :constants")

            :else
            (let [legacy-adapt? (and (= realization :legacy-material-v1)
                                     (legacy-unqualified-graph? graph))
                  adapt-res (when legacy-adapt?
                              (adapt-legacy-graph-injective graph))]
              (if (and legacy-adapt? (not= :ok (:status adapt-res)))
                adapt-res
                (let [defn-map (if legacy-adapt?
                                 (:defn-map adapt-res)
                                 (assoc graph
                                        :dao.postgraphics.model/definition :dao.postgraphics.uast/local-readmit
                                        :version uast/version))
                      readmit-opts (cond-> {:stage (:stage graph)}
                                     (map? (:limits admitted))
                                     (assoc :limits (:limits admitted)))
                      re (uast/admit defn-map readmit-opts)]
                  (if (not= :admitted (:status re))
                    (let [d0 (first (:diagnostics re))
                          node (node-at-diagnostic-path defn-map (or (:node-path d0) (:path d0)))]
                      (refuse-diags :unverified-admission
                                    (:diagnostics re)
                                    (cond-> {:admission-reason (get-in re [:diagnostic :reason])}
                                      (plain-map? node)
                                      (assoc :admission-node-type (:type node)
                                             :admission-node-op (:op node)))))
                    (let [re-key (:key re)
                          back (:back adapt-res)
                          re-uniformity (if legacy-adapt?
                                          (into {} (map (fn [[k v]] [(back k) v]))
                                                (:uniformity re-key))
                                          (:uniformity re-key))
                          re-constants (safe-world-normalize
                                         (if legacy-adapt?
                                           (into {} (map (fn [[k v]] [(back k) v]))
                                                 (:constants re-key))
                                           (:constants re-key)))
                          ;; P0-01 & P1-01: ALWAYS derive lowering graph from (:graph re)
                          ;; and verify its canonical address matches graph-addr even for legacy!
                          canonical-graph (if legacy-adapt?
                                            (unadapt-canonical-graph (:graph re) adapt-res)
                                            (:graph re))
                          canonical-addr (safe-world-address canonical-graph)]
                      (cond
                        (not= canonical-addr graph-addr)
                        (refuse :unverified-admission [:key :graph]
                                "Local re-admission canonical graph address mismatch")

                        (not= (:uniformity akey) re-uniformity)
                        (refuse :unverified-admission [:key :uniformity]
                                "Admitted :uniformity does not match local re-admission proof")

                        (not= norm-akey-consts re-constants)
                        (refuse :unverified-admission [:key :constants]
                                "Admitted :constants does not match local re-admission proof")

                        :else
                        (let [canonical-key {:graph canonical-addr
                                             :stage (:stage re-key)
                                             :uniformity re-uniformity
                                             :constants re-constants}]
                          {:status :ok
                           :graph-addr canonical-addr
                           :graph canonical-graph
                           :effective-limits (:limits re)
                           :canonical-admitted {:status :admitted
                                                :graph canonical-graph
                                                :key canonical-key}
                           :re-admitted re})))))))))))))


(defn- resolve-derivation-meta
  "Validate EVERY supplied provenance field (`:parent`, `:source-derivation`,
   `:policy`, `:lowering`), bind `:lowering` to the locally approved manifest,
   and return both stage-1 `:source-derivation` (retained when synthesized) and
   stage-2 `:derivation` metadata (P2-01)."
  [graph-addr effective-limits basis realization sk]
  (let [has-parent? (contains? basis :parent)
        has-src? (contains? basis :source-derivation)
        has-policy? (contains? basis :policy)
        src-rec (when has-src? (:source-derivation basis))
        src-err (when has-src?
                  (when-not (and (plain-map? src-rec)
                                 (uast/derivation-record? src-rec)
                                 (= :source-admission (:dao.postgraphics.derivation/kind src-rec))
                                 (= graph-addr (:dao.postgraphics.derivation/restricted src-rec)))
                    (refuse :invalid-source-derivation [:basis :source-derivation]
                            "Invalid or mismatched stage-1 source-admission derivation record")))
        parent-err (when has-parent?
                     (cond
                       (not (world/content-address? (:parent basis)))
                       (refuse :invalid-derivation-parent [:basis :parent]
                               "Derivation :parent must be a canonical BLAKE3 segment address")

                       ;; P2-01: never accept an unverified :parent without a matching :source-derivation
                       (not has-src?)
                       (refuse :unverified-parent-provenance [:basis :parent]
                               "Supplied :parent requires a matching verified :source-derivation record")

                       (and (nil? src-err) (not= (:parent basis) (world/address src-rec)))
                       (refuse :conflicting-derivation-parent [:basis :parent]
                               "Supplied :parent does not match address of :source-derivation")

                       :else nil))
        policy-err (when (and has-policy? (not (hash-digest-keyword? (:policy basis))))
                     (refuse :invalid-policy-digest [:basis :policy]
                             "Policy digest must be a canonical hash/segment digest keyword"))]
    (cond
      src-err src-err
      parent-err parent-err
      policy-err policy-err
      :else
      (let [expected-lowering
            (if (hash-digest-keyword? (:manifest basis))
              (:manifest basis)
              (keyword "hash"
                       (str "blake3-"
                            (world/digest {:manifest (:manifest basis)
                                           :binding-realization realization}))))
            lowering-err
            (when (contains? basis :lowering)
              (cond
                (not (hash-digest-keyword? (:lowering basis)))
                (refuse :invalid-lowering-digest [:basis :lowering]
                        "Lowering digest must be a canonical hash/segment digest keyword")

                (not= (:lowering basis) expected-lowering)
                (refuse :mismatched-lowering-digest [:basis :lowering]
                        "Supplied :lowering digest does not match approved :manifest")

                :else nil))]
        (if lowering-err
          lowering-err
          (let [[parent-addr retained-src]
                (cond
                  has-src? [(world/address src-rec) src-rec]
                  has-parent? [(:parent basis) nil]
                  :else
                  (let [policy (or (:policy basis) (policy-digest-for-limits effective-limits))
                        synth (uast/source-admission-record
                                {:source-ast graph-addr
                                 :frontend {:id :direct-edn}
                                 :restricted graph-addr
                                 :policy policy})]
                    [(world/address synth) synth]))]
            {:status :ok
             :source-derivation retained-src
             :derivation {:parent parent-addr
                          :backend :wgpu
                          :lowering expected-lowering
                          :specialization (:address sk)}}))))))


;; =============================================================================
;; Expression Lowering Context & Helpers (Topological SSA, Control Flow, Parity)
;; =============================================================================

(defn- fresh-var
  [state prefix]
  (let [n (:next-id state)]
    [(assoc state :next-id (inc n))
     (keyword (str prefix n))]))


(defn- emit-stmt
  [state stmt]
  (update state :stmts conj stmt))


(defn- bind-ssa
  "Bind `expr` of UAST type `t` to a fresh immutable `[:let :vN T expr]` SSA
   variable in `state`."
  [state t expr]
  (let [[s1 v] (fresh-var state "v")
        s2 (emit-stmt s1 [:let v (wgsl-type t) expr])]
    [s2 v t]))


(defn- scalar-zero-lit
  [st]
  (case st
    :f32 [:f32 0.0]
    :i32 [:i32 0]
    :u32 [:u32 0]
    :bool false))


(defn- zero-lit
  [t]
  (cond
    (contains? #{:f32 :i32 :u32 :bool} t)
    (scalar-zero-lit t)
    (and (vector? t) (= :vec (first t)))
    [:call (wgsl-type t) (scalar-zero-lit (nth t 1))]
    :else nil))


(defn- literal-edn
  [t v]
  (cond
    (= t :f32) [:f32 v]
    (= t :i32) [:i32 v]
    (= t :u32) [:u32 v]
    (= t :bool) (boolean v)
    (and (vector? t) (= :vec (first t)))
    (into [:call (wgsl-type t)] (map #(literal-edn (nth t 1) %) v))
    (and (vector? t) (= :mat (first t)))
    (into [:call (wgsl-type t)] (map #(literal-edn :f32 %) v))
    :else nil))


(defn- eager-safe-branch?
  "True iff `node` (including transitively invoked functions) is a pure value
   expression with no `:sample`, `:fold`, `:read`, `:div`, `:mod`, or
   derivative primitives, so WGSL `select()` eager evaluation cannot trap or
   alter side conditions (§6.3 rule 6)."
  [node functions depth]
  (if (> depth 16)
    false
    (case (:type node)
      (:literal :constant :param :fold/acc :fold/element :fold/index) true
      :component (eager-safe-branch? (:of node) functions (inc depth))
      :combine (every? #(eager-safe-branch? % functions (inc depth)) (:of node))
      :if (and (eager-safe-branch? (:test node) functions (inc depth))
               (eager-safe-branch? (:then node) functions (inc depth))
               (eager-safe-branch? (:else node) functions (inc depth)))
      :call (and (not (contains? #{:div :mod :dpdx :dpdy :fwidth} (:op node)))
                 (every? #(eager-safe-branch? % functions (inc depth)) (:args node)))
      :invoke (let [f (get functions (:name node))]
                (and f
                     (every? #(eager-safe-branch? % functions (inc depth)) (:args node))
                     (eager-safe-branch? (:body f) functions (inc depth))))
      false)))


(defn- select-compatible-type?
  "WGSL `select` supports only scalar and vector types (not matrices or arrays)."
  [t]
  (or (contains? #{:f32 :i32 :u32 :bool} t)
      (and (vector? t) (= :vec (first t)))))


(defn- splat-if-needed
  "When `target-t` is `[:vec scalar n]` and `arg-t` is scalar, wrap `arg-v` in
   `[:call [:vecN scalar] arg-v]`."
  [arg-v arg-t target-t]
  (if (and (vector? target-t) (= :vec (first target-t)) (not (vector? arg-t)))
    [:call (wgsl-type target-t) arg-v]
    arg-v))


(def ^:private component-swizzles [:x :y :z :w])


(defn- lower-primitive
  "Lower an admitted `:call` primitive into WGSL EDN statements & SSA result
   with exact CPU <-> WGSL parity (§6.5)."
  [state ctx op arg-vars arg-types]
  (let [res-t (uast/primitive-type op arg-types)
        comp-t (uast/component-type res-t)
        [a b c] arg-vars
        [ta tb tc] arg-types]
    (cond
      (and (contains? uast/derivative-ops op)
           (= :legacy-material-v1 (:realization ctx))
           (not (contains? (:features ctx) :derivatives)))
      (throw (ex-info "Derivative primitive disabled in legacy-material-v1"
                      {:yang.postgraphics.wgpu.uast/refusal
                       (refuse :unsupported-primitive [:call op]
                               "Derivative primitive is disabled in legacy-material-v1")}))

      :else
      (case op
        :add (bind-ssa state res-t [:+ a b])
        :sub (bind-ssa state res-t [:- a b])
        :mul (bind-ssa state res-t [:* a b])
        :div (bind-ssa state res-t [:/ a b])

        :neg
        (if (= :u32 comp-t)
          (bind-ssa state res-t [:- (zero-lit res-t) a])
          (bind-ssa state res-t [:neg a]))

        :abs (bind-ssa state res-t [:call :abs a])
        :min (bind-ssa state res-t [:call :min a b])
        :max (bind-ssa state res-t [:call :max a b])

        :mod
        (cond
          (= :f32 comp-t)
          (bind-ssa state res-t [:- a [:* b [:call :floor [:/ a b]]]])

          (= :u32 comp-t)
          (bind-ssa state res-t [:% a b])

          (= :i32 comp-t)
          (let [z (zero-lit res-t)
                [s1 r _] (bind-ssa state res-t [:% a b])
                bool-t (if (vector? res-t) [:vec :bool (nth res-t 2)] :bool)
                [s2 adj _] (bind-ssa s1 bool-t
                                     [:bit-and
                                      [:!= r z]
                                      [:!= [:< r z] [:< b z]]])]
            (bind-ssa s2 res-t [:call :select r [:+ r b] adj])))

        :clamp
        (bind-ssa state res-t
                  [:call :clamp a
                   (splat-if-needed b tb res-t)
                   (splat-if-needed c tc res-t)])

        :mix
        (bind-ssa state res-t
                  [:call :mix a
                   (splat-if-needed b tb res-t)
                   c])

        :step
        (bind-ssa state res-t
                  [:call :step (splat-if-needed a ta res-t) b])

        :dot (bind-ssa state res-t [:call :dot a b])
        :cross (bind-ssa state res-t [:call :cross a b])
        :length (bind-ssa state res-t [:call :length a])

        :normalize
        (bind-ssa state res-t
                  [:call :select a [:call :normalize a]
                   [:> [:call :dot a a] [:f32 0.0]]])

        :pow (bind-ssa state res-t [:call :pow a b])
        :sqrt (bind-ssa state res-t [:call :sqrt a])
        :rsqrt (bind-ssa state res-t [:call :inverseSqrt a])
        :exp (bind-ssa state res-t [:call :exp a])
        :exp2 (bind-ssa state res-t [:call :exp2 a])
        :log (bind-ssa state res-t [:call :log a])
        :log2 (bind-ssa state res-t [:call :log2 a])
        :sin (bind-ssa state res-t [:call :sin a])
        :cos (bind-ssa state res-t [:call :cos a])
        :floor (bind-ssa state res-t [:call :floor a])
        :ceil (bind-ssa state res-t [:call :ceil a])
        :fract (bind-ssa state res-t [:call :fract a])
        :round (bind-ssa state res-t [:call :round a])

        :mat-vec (bind-ssa state res-t [:* a b])
        :mat-mat (bind-ssa state res-t [:* a b])

        :less (bind-ssa state res-t [:< a b])
        :less-equal (bind-ssa state res-t [:<= a b])
        :greater (bind-ssa state res-t [:> a b])
        :greater-equal (bind-ssa state res-t [:>= a b])
        :equal (bind-ssa state res-t [:== a b])
        :not-equal (bind-ssa state res-t [:!= a b])

        :not (bind-ssa state res-t [:! a])
        :and (bind-ssa state res-t [:&& a b])
        :or (bind-ssa state res-t [:|| a b])

        :f32 (bind-ssa state :f32 [:call :f32 a])

        :i32
        (if (= :f32 ta)
          (bind-ssa state :i32
                    [:call :select
                     [:call :i32 [:call :clamp a [:f32 -2147483648.0] [:f32 2147483520.0]]]
                     [:i32 2147483647]
                     [:>= a [:f32 2147483648.0]]])
          (bind-ssa state :i32 [:call :i32 a]))

        :u32
        (if (= :f32 ta)
          (bind-ssa state :u32
                    [:call :select
                     [:call :u32 [:call :clamp a [:f32 0.0] [:f32 4294967040.0]]]
                     [:u32 4294967295]
                     [:>= a [:f32 4294967296.0]]])
          (bind-ssa state :u32 [:call :u32 a]))

        :dpdx (bind-ssa state :f32 [:call :dpdx a])
        :dpdy (bind-ssa state :f32 [:call :dpdy a])
        :fwidth (bind-ssa state :f32 [:call :fwidth a])

        (throw (ex-info "Unsupported primitive op"
                        {:yang.postgraphics.wgpu.uast/refusal
                         (refuse :unsupported-primitive [:call op]
                                 "Unsupported primitive operator")}))))))


(defn- constant-fold-count
  [count-node constants]
  (case (:type count-node)
    :literal (:value count-node)
    :constant (get-in constants [(:name count-node) :value])
    nil))


(defn- pure-cacheable?
  "True for nodes whose SSA result may be deduplicated within a straight-line
   dominating scope to prevent exponential DAG blowup."
  [node]
  (contains? #{:literal :constant :param :component :combine :call :read} (:type node)))


(declare lower-expr)


(defn- lower-isolated-branches
  "Lower `then-node` and `else-node` in isolated statement blocks inheriting
   `s1`'s dominating SSA cache without leaking sibling bindings, returning
   `[s-base then-stmts then-v then-t else-stmts else-v]` (P3-01)."
  [s1 ctx then-node else-node env]
  (let [[s-then then-v then-t] (lower-expr (assoc s1 :stmts []) ctx then-node env)
        [s-else else-v _] (lower-expr (assoc s-then :stmts [] :cache (:cache s1))
                                      ctx else-node env)
        s-base (assoc s-else :stmts (:stmts s1) :cache (:cache s1))]
    [s-base (:stmts s-then) then-v then-t (:stmts s-else) else-v]))


(defn- emit-structured-if
  "Emit `[:var-decl rN T]` + `[:if cond-v [... [:set! rN then-v]] [... [:set! rN else-v]]]`
   and bind an immutable SSA snapshot of `rN` (P3-01)."
  [s-base cond-v then-stmts then-v then-t else-stmts else-v]
  (let [[s2 r-var] (fresh-var s-base "r")
        s3 (emit-stmt s2 [:var-decl r-var (wgsl-type then-t)])
        then-block (conj then-stmts [:set! r-var then-v])
        else-block (conj else-stmts [:set! r-var else-v])
        s4 (emit-stmt s3 [:if cond-v then-block else-block])]
    (bind-ssa s4 then-t r-var)))


(defn- lower-expr
  "Lower an admitted UAST expression node into SSA WGSL EDN statements.
   Returns `[state' var-kw uast-type]`."
  [state ctx node env]
  (let [cache-key (when (and (pure-cacheable? node) (empty? (:folds env)))
                    [node (:env-id env)])]
    (if-let [[cached-v cached-t] (when cache-key (get (:cache state) cache-key))]
      [state cached-v cached-t]
      (let [[s-out v-out t-out]
            (case (:type node)
              :literal
              (let [t (:value-type node)]
                (bind-ssa state t (literal-edn t (:value node))))

              :constant
              (let [{:keys [type value]} (get (:constants ctx) (:name node))]
                (bind-ssa state type (literal-edn type value)))

              :param
              (let [{:keys [expr type decode-srgb?]} (get-in env [:params (:name node)])]
                (if decode-srgb?
                  (if (= [:vec :f32 4] type)
                    (let [[s1 raw _] (bind-ssa state type expr)]
                      (bind-ssa s1 type
                                [:call [:vec4 :f32]
                                 [:call :linear_rgb [:. raw :rgb]]
                                 [:. raw :a]]))
                    (bind-ssa state type [:call :linear_rgb expr]))
                  (bind-ssa state type expr)))

              :component
              (let [[s1 ov ot] (lower-expr state ctx (:of node) env)
                    idx (:index node)
                    elem-t (nth ot 1)]
                (bind-ssa s1 elem-t [:. ov (nth component-swizzles idx)]))

              :combine
              (let [[s1 vars types]
                    (reduce (fn [[st vs ts] child]
                              (let [[st' v t] (lower-expr st ctx child env)]
                                [st' (conj vs v) (conj ts t)]))
                            [state [] []]
                            (:of node))
                    res-t [:vec (first types) (count vars)]]
                (bind-ssa s1 res-t (into [:call (wgsl-type res-t)] vars)))

              :call
              (let [[s1 vars types]
                    (reduce (fn [[st vs ts] arg]
                              (let [[st' v t] (lower-expr st ctx arg env)]
                                [st' (conj vs v) (conj ts t)]))
                            [state [] []]
                            (:args node))]
                (lower-primitive s1 ctx (:op node) vars types))

              :read
              (let [{:keys [var type]} (get (:fields ctx) (:field node))
                    [s1 iv _] (lower-expr state ctx (:index node) env)]
                (bind-ssa s1 type [:nth var [:call :u32 iv]]))

              :sample
              (let [{:keys [tex samp decode-srgb?]} (get (:textures ctx) (:texture node))
                    [s1 uv _] (lower-expr state ctx (:at node) env)
                    [s2 raw-expr]
                    (if (contains? node :lod)
                      (let [[sl lod-v _] (lower-expr s1 ctx (:lod node) env)]
                        [sl [:call :textureSampleLevel tex samp uv lod-v]])
                      [s1 [:call :textureSample tex samp uv]])]
                (if decode-srgb?
                  (let [[s3 raw _] (bind-ssa s2 [:vec :f32 4] raw-expr)]
                    (bind-ssa s3 [:vec :f32 4]
                              [:call [:vec4 :f32]
                               [:call :linear_rgb [:. raw :rgb]]
                               [:. raw :a]]))
                  (bind-ssa s2 [:vec :f32 4] raw-expr)))

              :if
              (let [[s1 cond-v _] (lower-expr state ctx (:test node) env)
                    functions (:functions ctx)
                    then-node (:then node)
                    else-node (:else node)
                    eager-ok? (and (eager-safe-branch? then-node functions 0)
                                   (eager-safe-branch? else-node functions 0))
                    [s-base then-stmts then-v then-t else-stmts else-v]
                    (lower-isolated-branches s1 ctx then-node else-node env)]
                (if (and eager-ok? (select-compatible-type? then-t))
                  (let [s-merged (assoc s-base :stmts (into (into (:stmts s-base) then-stmts)
                                                            else-stmts))]
                    (bind-ssa s-merged then-t [:call :select else-v then-v cond-v]))
                  (emit-structured-if s-base cond-v then-stmts then-v then-t else-stmts else-v)))

              :invoke
              (let [f (get (:functions ctx) (:name node))
                    [s1 arg-vars arg-types]
                    (reduce (fn [[st vs ts] arg]
                              (let [[st' v t] (lower-expr st ctx arg env)]
                                [st' (conj vs v) (conj ts t)]))
                            [state [] []]
                            (:args node))
                    call-env-id (:next-id s1)
                    call-params (into {}
                                      (map (fn [pname v t]
                                             [pname {:expr v :type t :decode-srgb? false}])
                                           (:params f) arg-vars arg-types))
                    call-env {:params call-params :folds [] :env-id call-env-id}]
                (lower-expr (update s1 :next-id inc) ctx (:body f) call-env))

              :fold
              (let [cnt (constant-fold-count (:count node) (:constants ctx))
                    {:keys [var type]} (get (:fields ctx) (:over node))
                    [s1 init-v acc-t] (lower-expr state ctx (:init node) env)]
                (if (zero? cnt)
                  [s1 init-v acc-t]
                  (let [[s2 acc-var] (fresh-var s1 "acc")
                        [s3 idx-var] (fresh-var s2 "fi")
                        [s4 elem-var] (fresh-var s3 "fe")
                        s5 (emit-stmt s4 [:var acc-var (wgsl-type acc-t) init-v])
                        body-env (-> env
                                     (update :folds conj {:acc acc-var
                                                          :acc-type acc-t
                                                          :element elem-var
                                                          :field-type type
                                                          :index idx-var})
                                     (assoc :env-id (:next-id s5)))
                        s-body0 (-> s5
                                    (update :next-id inc)
                                    (assoc :stmts [[:let elem-var (wgsl-type type)
                                                    [:nth var [:call :u32 idx-var]]]]
                                           :cache {}))
                        [s-body next-v _] (lower-expr s-body0 ctx (:body node) body-env)
                        loop-stmts (conj (:stmts s-body) [:set! acc-var next-v])
                        for-stmt (into [:for
                                        [:var idx-var :i32 [:i32 0]]
                                        [:< idx-var [:i32 cnt]]
                                        [:+= idx-var [:i32 1]]]
                                       loop-stmts)
                        s6 (-> s-body
                               (assoc :stmts (conj (:stmts s5) for-stmt)
                                      :cache (:cache s5)))]
                    (bind-ssa s6 acc-t acc-var))))

              :fold/acc
              (let [b (peek (:folds env))]
                [state (:acc b) (:acc-type b)])

              :fold/element
              (let [b (peek (:folds env))]
                [state (:element b) (:field-type b)])

              :fold/index
              (let [b (peek (:folds env))]
                [state (:index b) :i32])

              (throw (ex-info "Unsupported UAST node"
                              {:yang.postgraphics.wgpu.uast/refusal
                               (refuse :unsupported-node [(:type node)]
                                       "Unsupported UAST node during lowering")})))]
        [(if cache-key
           (assoc-in s-out [:cache cache-key] [v-out t-out])
           s-out)
         v-out
         t-out]))))


;; =============================================================================
;; Interface, Color-Realization & Compute-Bound Validators
;; =============================================================================

(defn- check-stage-interfaces
  "Validate host-shareable buffer contracts and WGSL stage-specific entry-point
   interfaces before EDN construction (P1-04, §6.3):
   - Refuse bool and bool vectors in all buffer and stage interfaces.
   - Require numeric scalar/vector types at `@location` interfaces (refuse
     matrices and fixed arrays).
   - Refuse integer fragment inputs and integer vertex outputs (WGSL requires
     `@interpolate(flat)`, deferred in `yang.wgsl` v1).
   - Require a `vec4<f32>` `@builtin(position)` output on `:vertex` shaders."
  [graph stage]
  (let [inputs (:inputs graph)
        outputs (:outputs graph)
        fields (get graph :fields [])
        non-uniform-inputs (remove :uniform inputs)]
    (or (some (fn [inp]
                (when (contains-bool? (:type inp))
                  (refuse :non-host-shareable-type [:inputs (:name inp)]
                          "Boolean types are prohibited in uniform and shader interface buffers")))
              inputs)
        (some (fn [f]
                (when (contains-bool? (:type f))
                  (refuse :non-host-shareable-type [:fields (:name f)]
                          "Boolean types are prohibited in storage field buffers")))
              fields)
        (some (fn [out]
                (when (contains-bool? (:type out))
                  (refuse :non-host-shareable-type [:outputs (:name out)]
                          (if (= stage :compute)
                            "Boolean types are prohibited in compute output storage buffers"
                            "Boolean types are prohibited in inter-stage shader outputs"))))
              outputs)
        (when (contains? #{:fragment :vertex} stage)
          (or (some (fn [inp]
                      (let [t (:type inp)]
                        (cond
                          (not (io-shareable-location-type? t))
                          (refuse :invalid-stage-interface [:inputs (:name inp)]
                                  "Inter-stage location input must be a numeric scalar or numeric vector")

                          (and (= stage :fragment) (integer-io-type? t))
                          (refuse :unsupported-integer-interpolation [:inputs (:name inp)]
                                  "Integer fragment input requires flat interpolation not supported in v1")

                          :else nil)))
                    non-uniform-inputs)
              (when (and (= stage :vertex)
                         (not= [:vec :f32 4] (:type (first outputs))))
                (refuse :missing-vertex-position [:outputs (:name (first outputs))]
                        "Vertex stage requires a vec4<f32> position output as its primary output"))
              (some (fn [[idx out]]
                      (let [t (:type out)]
                        (cond
                          (not (io-shareable-location-type? t))
                          (refuse :invalid-stage-interface [:outputs (:name out)]
                                  "Inter-stage location output must be a numeric scalar or numeric vector")

                          (and (= stage :vertex) (pos? idx) (integer-io-type? t))
                          (refuse :unsupported-integer-interpolation [:outputs (:name out)]
                                  "Integer vertex output requires flat interpolation not supported in v1")

                          :else nil)))
                    (map-indexed vector outputs)))))))


(def ^:private color-semantic-domains
  "Semantic input domains eligible for non-linear sRGB color decoding (P1-07)."
  #{:color :srgb :linear-srgb :encoded-srgb :albedo :emissive
    :diffuse :specular :paint :tint :rgba :rgb})


(defn- validate-input-realizations
  "Validate `:input-realizations` keys against declared `:inputs` and `:textures`
   and verify type, semantic domain, and format compatibility for
   `:encoded-srgb-unorm` and `:hardware-srgb` (P1-07). Returns
   `{:status :ok :normalized {...}}` or refusal."
  [graph basis realization]
  (let [raw (get basis :input-realizations {})]
    (cond
      (not (map? raw))
      (refuse :invalid-input-realizations [:basis :input-realizations]
              ":input-realizations must be a map")

      :else
      (let [input-by-name (into {} (map (juxt :name identity)) (:inputs graph))
            tex-by-name (into {} (map (juxt :name identity)) (get graph :textures []))
            err
            (some (fn [[k mode]]
                    (let [inp (get input-by-name k)
                          tex (get tex-by-name k)]
                      (cond
                        (not (contains? valid-input-realizations mode))
                        (refuse :invalid-input-realizations [:basis :input-realizations k]
                                "Input realization must be :linear, :hardware-srgb, or :encoded-srgb-unorm")

                        (and (nil? inp) (nil? tex))
                        (refuse :invalid-input-realizations [:basis :input-realizations k]
                                "Input realization key does not name a declared input or texture")

                        (and (= :advect-compute-v1 realization) (not= :linear mode))
                        (refuse :invalid-input-realizations [:basis :input-realizations k]
                                "advect-compute-v1 does not support non-linear color input realizations")

                        (and inp (not= :linear mode)
                             (not (contains? #{[:vec :f32 3] [:vec :f32 4]} (:type inp))))
                        (refuse :invalid-input-realizations [:basis :input-realizations k]
                                "Non-linear sRGB input realization is only valid for vec3<f32> or vec4<f32> inputs")

                        (and inp (not= :linear mode)
                             (not (contains? color-semantic-domains (:domain inp))))
                        (refuse :invalid-input-realizations [:basis :input-realizations k]
                                "Non-linear sRGB input realization is restricted to color semantic domains")

                        (and tex (not= :linear mode)
                             (not= :rgba8unorm (:format tex)))
                        (refuse :invalid-input-realizations [:basis :input-realizations k]
                                "Non-linear sRGB texture realization requires :rgba8unorm texture format")

                        :else nil)))
                  raw)]
        (if err
          err
          {:status :ok
           :normalized (into {} (remove (fn [[_ v]] (= :linear v))) raw)})))))


(defn- check-compute-index-range
  "Prove that every executed compute invocation index `[0, max-idx]` lies within
   the `:index-param` input's admitted `:range` and signed `i32` representable
   bounds (P1-02)."
  [idx-inp bound-info]
  (when idx-inp
    (let [idx-type (:type idx-inp)
          idx-range (:range idx-inp)
          {:keys [kind output-length count-input]} bound-info]
      (case kind
        :static
        (let [max-idx (dec output-length)]
          (cond
            (and (= :i32 idx-type) (> max-idx 2147483647))
            (refuse :index-range-exceeded [:basis :index-param]
                    "Compute :output-length exceeds signed i32 :index-param range")

            (and idx-range (not (and (<= (first idx-range) 0) (>= (second idx-range) max-idx))))
            (refuse :index-range-exceeded [:basis :index-param]
                    "Compute :output-length exceeds declared :index-param :range")

            :else nil))

        :dynamic
        (let [c-range (:range count-input)]
          (cond
            (and (or idx-range (= :i32 idx-type)) (nil? c-range))
            (refuse :unproven-index-range [:basis :count-param]
                    "Compute :count-param requires a declared :range to prove :index-param bounds")

            (and c-range (pos? (second c-range)))
            (let [max-idx (dec (second c-range))]
              (cond
                (and (= :i32 idx-type) (> max-idx 2147483647))
                (refuse :index-range-exceeded [:basis :index-param]
                        "Compute :count-param upper bound exceeds signed i32 :index-param range")

                (and idx-range (not (and (<= (first idx-range) 0) (>= (second idx-range) max-idx))))
                (refuse :index-range-exceeded [:basis :index-param]
                        "Compute :count-param upper bound exceeds declared :index-param :range")

                :else nil))

            :else nil))))))


(defn- resolve-compute-bound
  "Resolve the compute bounds guard expression from `:count-param` (a declared
   uniform integer input) or `:output-length` (positive exact integer), refusing
   incompatible combinations and proving `:index-param` range containment (P1-02)."
  [basis inputs param-bindings idx-inp]
  (let [has-count? (contains? basis :count-param)
        has-len? (contains? basis :output-length)]
    (cond
      (and has-count? has-len?)
      (refuse :incompatible-compute-bound [:basis]
              "Compute basis cannot specify both :count-param and :output-length")

      has-count?
      (let [cname (:count-param basis)
            p (get param-bindings cname)
            c-inp (first (filter #(= cname (:name %)) inputs))]
        (cond
          (nil? p)
          (refuse :missing-compute-bound [:basis :count-param]
                  "Compute :count-param does not name a declared uniform input")

          (not (:uniform p))
          (refuse :missing-compute-bound [:basis :count-param]
                  "Compute :count-param must name a uniform input parameter")

          (not (contains? #{:u32 :i32} (:type p)))
          (refuse :missing-compute-bound [:basis :count-param]
                  "Compute :count-param must have :u32 or :i32 type")

          :else
          (let [bound-info {:kind :dynamic :count-input c-inp}
                idx-err (check-compute-index-range idx-inp bound-info)]
            (if idx-err
              idx-err
              {:status :ok
               :bound-expr (if (= :u32 (:type p))
                             (:expr p)
                             [:call :u32 [:call :max (:expr p) [:i32 0]]])
               :output-length nil}))))

      has-len?
      (let [n (:output-length basis)]
        (if-not (and (integer/exact-integer? n) (pos? n) (<= n uast/max-field-length))
          (refuse :missing-compute-bound [:basis :output-length]
                  "Compute :output-length must be a positive integer within field length limits")
          (let [bound-info {:kind :static :output-length n}
                idx-err (check-compute-index-range idx-inp bound-info)]
            (if idx-err
              idx-err
              {:status :ok :bound-expr [:u32 n] :output-length n}))))

      :else
      (refuse :missing-compute-bound [:basis]
              "Compute stage requires :count-param or :output-length for bounds guard"))))


;; =============================================================================
;; Binding Realization Planners (:packed-uniform-v1, :legacy-material-v1, :advect-compute-v1)
;; =============================================================================

(defn- plan-packed-uniform-v1
  [graph basis stage entry-fn-name input-realizations]
  (let [inputs (:inputs graph)
        outputs (:outputs graph)
        fields (vec (sort-by #(pr-str (:name %)) (get graph :fields [])))
        textures (vec (sort-by #(pr-str (:name %)) (get graph :textures [])))
        uniform-inputs (vec (sort-by #(pr-str (:name %)) (filter :uniform inputs)))
        non-uniform-inputs (vec (remove :uniform inputs))
        index-param (:index-param basis)
        idx-inp (when (and (= stage :compute) (some? index-param))
                  (first (filter #(= index-param (:name %)) non-uniform-inputs)))
        ul (if (seq uniform-inputs)
             (uniform-layout uniform-inputs)
             {:status :ok :size 0 :align 0 :padded-size 0 :members [] :struct-fields []})]
    (if (not= :ok (:status ul))
      ul
      (let [idx-err (when (and (= stage :compute) (some? index-param))
                      (when-not (and idx-inp (contains? #{:u32 :i32} (:type idx-inp)))
                        (refuse :invalid-index-param [:basis :index-param]
                                "Compute :index-param must name a non-uniform :u32 or :i32 input")))
            decls (volatile! [])
            bindings (volatile! [])
            next-b (volatile! 0)
            alloc-b! (fn [] (let [b @next-b] (vswap! next-b inc) b))]
        (if idx-err
          idx-err
          (do
            ;; 1. UniformParams struct (with explicit padding if needed, P1-05)
            (when (seq (:members ul))
              (vswap! decls conj [:struct :UniformParams (:struct-fields ul)])
              (let [b (alloc-b!)]
                (vswap! decls conj [:var {:group 0 :binding b :space :uniform} :params :UniformParams])
                (vswap! bindings conj {:group 0 :binding b :name :params :space :uniform
                                       :kind :uniform :stage stage :type :UniformParams
                                       :source :uniform-params})))

            ;; 2. Compute per-element non-uniform input buffers (excluding :index-param)
            (let [compute-in-bufs
                  (when (= stage :compute)
                    (reduce (fn [m [idx inp]]
                              (if (= index-param (:name inp))
                                m
                                (let [b (alloc-b!)
                                      vname (keyword (str "in_buf_" idx "_" (kw->ident-suffix (:name inp))))
                                      vtype [:array (wgsl-type (:type inp))]]
                                  (vswap! decls conj [:var {:group 0 :binding b :space :storage :access :read}
                                                      vname vtype])
                                  (vswap! bindings conj {:group 0 :binding b :name vname
                                                         :space :storage :access :read
                                                         :kind :read-only-storage :stage stage
                                                         :type vtype :source (:name inp)})
                                  (assoc m (:name inp) vname))))
                            {}
                            (map-indexed vector non-uniform-inputs)))

                  ;; 3. Declared :fields (ALWAYS var<storage, read> array<T, N>)
                  field-map
                  (reduce (fn [m [idx f]]
                            (let [b (alloc-b!)
                                  vname (keyword (str "field_" idx "_" (kw->ident-suffix (:name f))))
                                  vtype [:array (wgsl-type (:type f)) (:length f)]]
                              (vswap! decls conj [:var {:group 0 :binding b :space :storage :access :read}
                                                  vname vtype])
                              (vswap! bindings conj {:group 0 :binding b :name vname
                                                     :space :storage :access :read
                                                     :kind :read-only-storage :stage stage
                                                     :type vtype :source (:name f) :length (:length f)})
                              (assoc m (:name f) {:var vname :type (:type f) :length (:length f)})))
                          {}
                          (map-indexed vector fields))

                  ;; 4. Declared :textures (texture + sampler pairs)
                  tex-map
                  (reduce (fn [m [idx t]]
                            (let [bt (alloc-b!)
                                  bs (alloc-b!)
                                  tname (keyword (str "tex_" idx "_" (kw->ident-suffix (:name t))))
                                  sname (keyword (str "samp_" idx "_" (kw->ident-suffix (:name t))))
                                  decode? (= :encoded-srgb-unorm (get input-realizations (:name t)))]
                              (vswap! decls conj [:var {:group 0 :binding bt} tname [:texture-2d :f32]])
                              (vswap! decls conj [:var {:group 0 :binding bs} sname :sampler])
                              (vswap! bindings conj {:group 0 :binding bt :name tname
                                                     :kind :texture :stage stage
                                                     :type [:texture-2d :f32] :source (:name t)})
                              (vswap! bindings conj {:group 0 :binding bs :name sname
                                                     :kind :sampler :stage stage
                                                     :type :sampler :source (:name t)})
                              (assoc m (:name t) {:tex tname :samp sname :decode-srgb? decode?})))
                          {}
                          (map-indexed vector textures))

                  ;; 5. Parameter bindings map & entry-point params
                  u-bindings (into {}
                                   (map (fn [{:keys [name field type]}]
                                          [name {:expr [:. :params field]
                                                 :type type
                                                 :uniform true
                                                 :decode-srgb? (= :encoded-srgb-unorm
                                                                  (get input-realizations name))}]))
                                   (:members ul))

                  [entry-params attr-bindings attr-layout]
                  (if (= stage :compute)
                    [[[:gid [:vec3 :u32] {:builtin :global_invocation_id}]]
                     (into {}
                           (map (fn [inp]
                                  (let [n (:name inp)
                                        t (:type inp)
                                        decode? (= :encoded-srgb-unorm (get input-realizations n))]
                                    (if (= n index-param)
                                      [n {:expr (if (= :i32 t) [:call :i32 :i] :i)
                                          :type t :uniform false :decode-srgb? false}]
                                      [n {:expr [:nth (get compute-in-bufs n) :i]
                                          :type t :uniform false :decode-srgb? decode?}]))))
                           non-uniform-inputs)
                     []]
                    (let [pairs (map-indexed
                                  (fn [i inp]
                                    (let [aname (keyword (str "in_" i "_" (kw->ident-suffix (:name inp))))
                                          decode? (= :encoded-srgb-unorm
                                                     (get input-realizations (:name inp)))]
                                      {:param [aname (wgsl-type (:type inp)) {:location i}]
                                       :binding [(:name inp) {:expr aname :type (:type inp)
                                                              :uniform false :decode-srgb? decode?}]
                                       :meta {:name (:name inp) :location i :type (:type inp) :ident aname}}))
                                  non-uniform-inputs)]
                      [(mapv :param pairs)
                       (into {} (map :binding) pairs)
                       (mapv :meta pairs)]))

                  param-bindings (merge u-bindings attr-bindings)

                  ;; 6. Compute bounds & output storage buffers
                  compute-plan
                  (when (= stage :compute)
                    (let [bres (resolve-compute-bound basis inputs param-bindings idx-inp)]
                      (if (not= :ok (:status bres))
                        bres
                        (let [olen (:output-length bres)
                              out-bufs
                              (mapv (fn [idx out]
                                      (let [b (alloc-b!)
                                            vname (if (= 1 (count outputs))
                                                    :dst_field
                                                    (keyword (str "dst_field_" idx)))
                                            vtype (if olen
                                                    [:array (wgsl-type (:type out)) olen]
                                                    [:array (wgsl-type (:type out))])]
                                        (vswap! decls conj [:var {:group 0 :binding b :space :storage :access :read-write}
                                                            vname vtype])
                                        (vswap! bindings conj {:group 0 :binding b :name vname
                                                               :space :storage :access :read-write
                                                               :kind :storage :stage stage
                                                               :type vtype :source (:name out)})
                                        {:name (:name out) :var vname :type (:type out)}))
                                    (range (count outputs))
                                    outputs)]
                          {:status :ok
                           :bound-expr (:bound-expr bres)
                           :outputs out-bufs}))))]
              (if (and compute-plan (not= :ok (:status compute-plan)))
                compute-plan
                {:status :ok
                 :decls @decls
                 :bindings @bindings
                 :fields field-map
                 :textures tex-map
                 :params param-bindings
                 :entry-fn-name entry-fn-name
                 :entry-params entry-params
                 :compute-plan compute-plan
                 :layout {:binding-realization :packed-uniform-v1
                          :uniforms (dissoc ul :status :struct-fields)
                          :attributes attr-layout
                          :fields (mapv #(select-keys % [:name :type :length]) fields)
                          :textures (mapv #(select-keys % [:name :kind :format]) textures)}}))))))))


(defn- plan-legacy-material-v1
  "Consolidation profile for `yang.postgraphics.wgpu/specialize`: preserves
   individual @group(0) @binding(i) uniform bindings followed by storage fields
   in the approved `:layout` order (`arg0..`, `field0..`), `@location(i)`
   inputs, `@location(0)` output, and `:material` entry point. Enforces uniform
   array 16-byte stride legality (P1-05)."
  [graph basis stage entry-fn-name input-realizations]
  (let [inputs (:inputs graph)
        fields (get graph :fields [])
        outputs (:outputs graph)
        textures (get graph :textures [])
        layout (:layout basis)
        params (mapv (fn [i inp] (assoc inp :ident (keyword (str "arg" i))))
                     (range (count inputs))
                     inputs)
        attrs (vec (remove :uniform params))
        uniforms (filterv :uniform params)
        field-entries (mapv (fn [i f] (assoc f :ident (keyword (str "field" i))))
                            (range (count fields))
                            fields)
        all-bindings (into uniforms field-entries)
        result-type (:type (first outputs))
        attr-or-out-ok? (fn [t]
                          (or (= :f32 t)
                              (and (vector? t) (= :vec (first t)))))]
    (cond
      (not (and (= :fragment stage)
                (= 1 (count outputs))
                (empty? textures)
                (= :material (:entry basis))
                (vector? layout)
                (= layout (mapv :name all-bindings))
                (<= (count all-bindings) 32)
                (<= (count attrs) 16)
                (every? attr-or-out-ok? (conj (mapv :type attrs) result-type))))
      (refuse :interface [:basis :layout]
              "Legacy material interface contract violated")

      ;; P1-05: individual uniform bindings must also satisfy WGSL uniform array stride
      (some #(not (uniform-array-stride-ok? (:type %))) uniforms)
      (refuse :invalid-uniform-array-stride [:inputs]
              "Legacy uniform binding array element stride must be a multiple of 16 bytes")

      (some (fn [{:keys [length]}]
              (not (and (integer/exact-integer? length) (<= 1 length 65536))))
            field-entries)
      (refuse :field-bounds [:fields]
              "Legacy material field length must be between 1 and 65536")

      :else
      (let [decls (mapv (fn [i b]
                          (if (:length b)
                            [:var {:group 0 :binding i :space :storage :access :read}
                             (:ident b) [:array (wgsl-type (:type b)) (:length b)]]
                            [:var {:group 0 :binding i :space :uniform}
                             (:ident b) (wgsl-type (:type b))]))
                        (range (count all-bindings))
                        all-bindings)
            binding-metas (mapv (fn [i b]
                                  (if (:length b)
                                    {:group 0 :binding i :name (:ident b)
                                     :space :storage :access :read
                                     :kind :read-only-storage :stage :fragment
                                     :type [:array (wgsl-type (:type b)) (:length b)]
                                     :source (:name b) :length (:length b)}
                                    {:group 0 :binding i :name (:ident b)
                                     :space :uniform :kind :uniform :stage :fragment
                                     :type (wgsl-type (:type b)) :source (:name b)}))
                                (range (count all-bindings))
                                all-bindings)
            field-map (into {}
                            (map (fn [f] [(:name f) {:var (:ident f) :type (:type f) :length (:length f)}]))
                            field-entries)
            param-bindings (into {}
                                 (map (fn [p]
                                        [(:name p) {:expr (:ident p)
                                                    :type (:type p)
                                                    :uniform (boolean (:uniform p))
                                                    :decode-srgb? (= :encoded-srgb-unorm
                                                                     (get input-realizations (:name p)))}]))
                                 params)
            entry-params (mapv (fn [i a] [(:ident a) (wgsl-type (:type a)) {:location i}])
                               (range (count attrs))
                               attrs)]
        {:status :ok
         :decls decls
         :bindings binding-metas
         :fields field-map
         :textures {}
         :params param-bindings
         :entry-fn-name entry-fn-name
         :entry-params entry-params
         :compute-plan nil
         :layout {:binding-realization :legacy-material-v1
                  :bindings (mapv :name all-bindings)
                  :attributes (mapv (fn [i a] {:name (:name a) :location i :type (:type a) :ident (:ident a)})
                                    (range (count attrs))
                                    attrs)
                  :fields (mapv #(select-keys % [:name :type :length]) field-entries)}}))))


(def ^:private advect-required-params
  "Complete 8-field 32-byte `compute.cljc` `Params` ABI schema enforced by
   `:advect-compute-v1` (P2-02)."
  [["dt" :f32]
   ["drag" :f32]
   ["wind" :f32]
   ["count" :u32]
   ["boundary_mode" :u32]
   ["wind_mode" :u32]
   ["bound_lo" :f32]
   ["bound_hi" :f32]])


(def ^:private advect-canonical-param-rank
  (into {} (map-indexed (fn [i [n _]] [n i])) advect-required-params))


(defn- advect-param-canonical-name
  [inp]
  (str/replace (name (:name inp)) "-" "_"))


(defn- advect-param-sort-key
  [inp]
  [(get advect-canonical-param-rank (advect-param-canonical-name inp) 100)
   (pr-str (:name inp))])


(defn- plan-advect-compute-v1
  "Consolidation profile for `yang.postgraphics.wgpu.compute`: preserves
   runtime-sized [0 0] src_field (storage, read), [0 1] dst_field (storage,
   read_write), [0 2] params (uniform, enforcing the complete 8-field 32-byte
   `compute.cljc` `Params` ABI), and optional [0 3] wind_field (storage, read).
   Enforces complete resource accounting with zero silent dropping of excess
   fields or inputs (P2-02)."
  [graph basis stage entry-fn-name]
  (let [inputs (:inputs graph)
        outputs (:outputs graph)
        fields (get graph :fields [])
        textures (get graph :textures [])
        uniform-inputs (vec (sort-by advect-param-sort-key (filter :uniform inputs)))
        uniform-schema (mapv (fn [inp] [(advect-param-canonical-name inp) (:type inp)]) uniform-inputs)
        non-uniform-inputs (vec (remove :uniform inputs))
        index-param (:index-param basis)
        idx-inp (when (some? index-param)
                  (first (filter #(= index-param (:name %)) non-uniform-inputs)))
        elem-inputs (vec (remove #(= index-param (:name %)) non-uniform-inputs))
        sources (into (mapv (fn [f] {:kind :field :entry f}) fields)
                      (mapv (fn [inp] {:kind :input :entry inp}) elem-inputs))]
    (cond
      (not= :compute stage)
      (refuse :stage-mismatch [:stage]
              "advect-compute-v1 binding realization requires :compute stage")

      (not= 1 (count outputs))
      (refuse :interface [:outputs]
              "advect-compute-v1 requires exactly one output field")

      (seq textures)
      (refuse :interface [:textures]
              "advect-compute-v1 does not support texture bindings")

      ;; P2-02: strictly enforce the complete 8-field 32-byte compute.cljc Params ABI
      (not= advect-required-params uniform-schema)
      (refuse :interface [:inputs]
              "advect-compute-v1 requires the complete 8-field 32-byte compute.cljc Params schema")

      (and (some? index-param)
           (not (and idx-inp (contains? #{:u32 :i32} (:type idx-inp)))))
      (refuse :invalid-index-param [:basis :index-param]
              "Compute :index-param must name a non-uniform :u32 or :i32 input")

      ;; P2-02: exact resource accounting (1 or 2 sources; never drop excess)
      (empty? sources)
      (refuse :interface [:fields]
              "advect-compute-v1 requires a source field or per-element input")

      (> (count sources) 2)
      (refuse :interface [:fields]
              "advect-compute-v1 supports at most two read-only input fields (src_field and wind_field)")

      :else
      (let [ul (uniform-layout uniform-inputs)]
        (if (not= :ok (:status ul))
          ul
          (let [src-source (nth sources 0)
                wind-source (when (= 2 (count sources)) (nth sources 1))
                out0 (first outputs)
                src-type [:array (wgsl-type (:type (:entry src-source)))]
                dst-type [:array (wgsl-type (:type out0))]
                decls (cond-> [[:struct :Params (:struct-fields ul)]
                               [:var {:group 0 :binding 0 :space :storage :access :read}
                                :src_field src-type]
                               [:var {:group 0 :binding 1 :space :storage :access :read-write}
                                :dst_field dst-type]
                               [:var {:group 0 :binding 2 :space :uniform}
                                :params :Params]]
                        wind-source
                        (conj [:var {:group 0 :binding 3 :space :storage :access :read}
                               :wind_field [:array (wgsl-type (:type (:entry wind-source)))]]))
                binding-metas
                (cond-> [{:group 0 :binding 0 :name :src_field
                          :space :storage :access :read :kind :read-only-storage
                          :stage :compute :type src-type :source (:name (:entry src-source))}
                         {:group 0 :binding 1 :name :dst_field
                          :space :storage :access :read-write :kind :storage
                          :stage :compute :type dst-type :source (:name out0)}
                         {:group 0 :binding 2 :name :params
                          :space :uniform :kind :uniform
                          :stage :compute :type :Params :source :uniform-params}]
                  wind-source
                  (conj {:group 0 :binding 3 :name :wind_field
                         :space :storage :access :read :kind :read-only-storage
                         :stage :compute
                         :type [:array (wgsl-type (:type (:entry wind-source)))]
                         :source (:name (:entry wind-source))}))
                field-map (cond-> {}
                            (= :field (:kind src-source))
                            (assoc (:name (:entry src-source))
                                   {:var :src_field :type (:type (:entry src-source))
                                    :length (:length (:entry src-source))})
                            (and wind-source (= :field (:kind wind-source)))
                            (assoc (:name (:entry wind-source))
                                   {:var :wind_field :type (:type (:entry wind-source))
                                    :length (:length (:entry wind-source))}))
                u-bindings (into {}
                                 (map (fn [{:keys [name field type]}]
                                        [name {:expr [:. :params field]
                                               :type type :uniform true :decode-srgb? false}]))
                                 (:members ul))
                non-u-bindings (cond-> {}
                                 index-param
                                 (assoc index-param
                                        {:expr (if (= :i32 (:type idx-inp)) [:call :i32 :i] :i)
                                         :type (:type idx-inp) :uniform false :decode-srgb? false})
                                 (= :input (:kind src-source))
                                 (assoc (:name (:entry src-source))
                                        {:expr [:nth :src_field :i]
                                         :type (:type (:entry src-source))
                                         :uniform false :decode-srgb? false})
                                 (and wind-source (= :input (:kind wind-source)))
                                 (assoc (:name (:entry wind-source))
                                        {:expr [:nth :wind_field :i]
                                         :type (:type (:entry wind-source))
                                         :uniform false :decode-srgb? false}))
                param-bindings (merge u-bindings non-u-bindings)
                bres (resolve-compute-bound basis inputs param-bindings idx-inp)]
            (cond
              (not= :ok (:status bres))
              bres

              ;; Bonus advect check: when :count-param is supplied, it must name
              ;; the canonical `count` member of the 8-field compute.cljc Params ABI.
              (and (some? (:count-param basis))
                   (not (and (keyword? (:count-param basis))
                             (= "count" (str/replace (name (:count-param basis)) "-" "_")))))
              (refuse :interface [:basis :count-param]
                      "advect-compute-v1 :count-param must name the canonical Params count field")

              :else
              {:status :ok
               :decls decls
               :bindings binding-metas
               :fields field-map
               :textures {}
               :params param-bindings
               :entry-fn-name entry-fn-name
               :entry-params [[:gid [:vec3 :u32] {:builtin :global_invocation_id}]]
               :compute-plan {:status :ok
                              :bound-expr (:bound-expr bres)
                              :outputs [{:name (:name out0) :var :dst_field :type (:type out0)}]}
               :layout {:binding-realization :advect-compute-v1
                        :uniforms (dissoc ul :status :struct-fields)
                        :fields (mapv #(select-keys % [:name :type :length]) fields)}})))))))


;; =============================================================================
;; Output Transfer, Entry-Point Assembly & Public Lowering API
;; =============================================================================

(defn- color-output-type?
  [t]
  (or (= [:vec :f32 3] t) (= [:vec :f32 4] t)))


(defn- apply-output-transfer
  "Wrap fragment RGB/RGBA outputs with `output_rgb` and alpha premultiplication
   when applicable (§6.4)."
  [state out-v out-t alpha-mode apply-transfer?]
  (if-not (and apply-transfer? (color-output-type? out-t))
    [state out-v]
    (cond
      (= [:vec :f32 3] out-t)
      (let [[s1 v _] (bind-ssa state [:vec :f32 3] [:call :output_rgb out-v])]
        [s1 v])

      (= [:vec :f32 4] out-t)
      (let [rgb-expr (if (= :premultiplied alpha-mode)
                       [:* [:. out-v :rgb] [:. out-v :a]]
                       [:. out-v :rgb])
            [s1 v _] (bind-ssa state [:vec :f32 4]
                               [:call [:vec4 :f32] [:call :output_rgb rgb-expr] [:. out-v :a]])]
        [s1 v])

      :else
      [state out-v])))


(def ^:private max-workgroup-size-x
  "WebGPU baseline 1D workgroup upper bound (`maxComputeWorkgroupSizeX` /
   `maxComputeInvocationsPerWorkgroup` = 256, strictly within Naga's 65535 and
   signed i32 limits; R2-P1)."
  256)


(defn- validate-workgroup-size
  [stage basis]
  (let [wg (:workgroup-size basis)]
    (if (= stage :compute)
      (if (and (vector? wg)
               (= 3 (count wg))
               (every? integer/exact-integer? wg)
               (<= 1 (nth wg 0) max-workgroup-size-x)
               (= 1 (nth wg 1))
               (= 1 (nth wg 2)))
        {:status :ok :workgroup-size wg}
        (refuse :invalid-workgroup-size [:basis :workgroup-size]
                "Compute stage requires 1D :workgroup-size [X 1 1] with integer X in [1, 256]"))
      (if (some? wg)
        (refuse :invalid-workgroup-size [:basis :workgroup-size]
                ":workgroup-size is only valid for :compute stage")
        {:status :ok :workgroup-size nil}))))


(defn- valid-manifest-id?
  [m]
  (or (keyword? m)
      (and (string? m) (pos? (count m)))))


(defn- validate-basis-and-pins
  [admitted basis]
  (let [basis-ok? (plain-map? basis)
        basis-err (when basis-ok? (bounded-value-check basis))
        realization (if (and basis-ok? (nil? basis-err))
                      (get basis :binding-realization :packed-uniform-v1)
                      :packed-uniform-v1)]
    (cond
      (not basis-ok?)
      (refuse :invalid-basis [:basis] "Lowering basis must be a plain map")

      (some? basis-err)
      (refuse :invalid-basis [:basis]
              (case basis-err
                :sorted-collection "Lowering basis contains unsupported sorted collection"
                :depth-exceeded "Lowering basis structural depth exceeds budget"
                "Lowering basis structural size exceeds budget"))

      (not (contains? valid-realizations realization))
      (refuse :invalid-binding-realization [:basis :binding-realization]
              "Unknown :binding-realization profile")

      :else
      (let [adm-res (verify-local-admission admitted realization)]
        (if (not= :ok (:status adm-res))
          adm-res
          (let [{:keys [graph graph-addr effective-limits canonical-admitted]} adm-res
                stage (:stage graph)
                output-transfer (get basis :output-transfer :linear)
                alpha-mode (get basis :alpha-mode :premultiplied)
                entry-fn-name (entry->wgsl-fn-name (:entry basis))
                expected-sig (mapv (juxt :name :type :uniform) (:inputs graph))]
            (cond
              (and (contains? basis :stage) (not= stage (:stage basis)))
              (refuse :stage-mismatch [:basis :stage]
                      "Basis :stage does not match admitted graph stage")

              (not (and (valid-manifest-id? (:manifest basis))
                        (:entry basis)
                        (= :f32 (:precision basis))
                        (set? (:features basis))
                        (every? keyword? (:features basis))
                        (= (:attribute-signature basis) expected-sig)))
              (refuse :specialization-pins [:basis]
                      "Basis missing or mismatched specialization pins")

              (nil? entry-fn-name)
              (refuse :invalid-entry [:basis :entry]
                      "Basis :entry is not a valid WGSL entry-point identifier")

              (not= (:approved basis) [graph-addr (:manifest basis)])
              (refuse :unapproved-specialization [:basis :approved]
                      "Approval pin does not match [graph-address manifest]")

              (not (contains? valid-output-transfers output-transfer))
              (refuse :invalid-output-transfer [:basis :output-transfer]
                      "Unknown :output-transfer mode")

              (not (contains? valid-alpha-modes alpha-mode))
              (refuse :invalid-alpha-mode [:basis :alpha-mode]
                      "Unknown :alpha-mode value")

              (and (not= :compute stage)
                   (or (some? (:count-param basis))
                       (some? (:output-length basis))
                       (some? (:index-param basis))))
              (refuse :invalid-compute-option [:basis]
                      ":count-param, :output-length, and :index-param are only valid for :compute stage")

              :else
              (let [ir-res (validate-input-realizations graph basis realization)]
                (if (not= :ok (:status ir-res))
                  ir-res
                  (let [wg-res (validate-workgroup-size stage basis)]
                    (if (not= :ok (:status wg-res))
                      wg-res
                      (if-let [iface-err (check-stage-interfaces graph stage)]
                        iface-err
                        {:status :ok
                         :graph graph
                         :graph-addr graph-addr
                         :effective-limits effective-limits
                         :canonical-admitted canonical-admitted
                         :stage stage
                         :realization realization
                         :output-transfer output-transfer
                         :alpha-mode alpha-mode
                         :input-realizations (:normalized ir-res)
                         :entry-fn-name entry-fn-name
                         :workgroup-size (:workgroup-size wg-res)}))))))))))))


(defn lower-wgsl
  "Pure UAST -> `yang.wgsl` EDN lowering (§6.2).
   Locally re-admits `admitted` through `dao.postgraphics.uast/admit`, verifies
   approval pins, stage interfaces, and host-shareable buffer contracts,
   computes canonical lowercase-hex `specialization-key` over all effective
   code-generating options, and returns closed v1 `yang.wgsl` EDN plus layout,
   bindings, and two-stage derivation provenance (or a structured refusal)."
  [admitted basis]
  (let [v (validate-basis-and-pins admitted basis)]
    (if (not= :ok (:status v))
      v
      (let [{:keys [graph graph-addr effective-limits canonical-admitted stage
                    realization output-transfer alpha-mode input-realizations
                    entry-fn-name workgroup-size]} v
            sk-basis (cond-> (assoc (select-keys basis [:manifest :entry :attribute-signature
                                                        :precision :features])
                                    :binding-realization realization
                                    :output-transfer output-transfer
                                    :alpha-mode alpha-mode)
                       workgroup-size (assoc :workgroup-size workgroup-size)
                       (seq input-realizations) (assoc :input-realizations input-realizations)
                       (some? (:count-param basis)) (assoc :count-param (:count-param basis))
                       (some? (:output-length basis)) (assoc :output-length (:output-length basis))
                       (some? (:index-param basis)) (assoc :index-param (:index-param basis)))
            sk (try (uast/specialization-key canonical-admitted sk-basis)
                    (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) _
                      nil))
            deriv-res (when sk
                        (resolve-derivation-meta graph-addr effective-limits basis realization sk))]
        (cond
          (nil? sk)
          (refuse :invalid-basis [:basis]
                  "Specialization basis contains non-normalizable values")

          (not= :ok (:status deriv-res))
          deriv-res

          :else
          (let [plan (case realization
                       :packed-uniform-v1
                       (plan-packed-uniform-v1 graph basis stage entry-fn-name input-realizations)
                       :legacy-material-v1
                       (plan-legacy-material-v1 graph basis stage entry-fn-name input-realizations)
                       :advect-compute-v1
                       (plan-advect-compute-v1 graph basis stage entry-fn-name))]
            (if (not= :ok (:status plan))
              plan
              (let [constants (uast/constants-of (get graph :constants []))
                    ctx {:constants constants
                         :fields (:fields plan)
                         :textures (:textures plan)
                         :functions (get graph :functions {})
                         :realization realization
                         :features (:features basis)
                         :stage stage}
                    env {:params (:params plan) :folds [] :env-id 0}
                    outputs (:outputs graph)
                    use-transfer? (and (= stage :fragment)
                                       (some #(color-output-type? (:type %)) outputs)
                                       (or (not= realization :legacy-material-v1)
                                           (not= output-transfer :linear)))
                    init-stmts (if (= stage :compute)
                                 [[:let :i :u32 [:. :gid :x]]
                                  [:if [:>= :i (:bound-expr (:compute-plan plan))]
                                   [[:return]]]]
                                 [])
                    lower-result
                    (try
                      (let [[s-end out-vars]
                            (reduce
                              (fn [[st ovs] out]
                                (let [body (get-in graph [:bodies (:name out)])
                                      [st1 v t] (lower-expr st ctx body env)
                                      [st2 v'] (apply-output-transfer st1 v t alpha-mode use-transfer?)]
                                  [st2 (conj ovs {:name (:name out) :var v' :type t})]))
                              [{:next-id 0 :stmts init-stmts :cache {}} []]
                              outputs)]
                        {:status :ok :state s-end :out-vars out-vars})
                      (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) e
                        (if-let [r (:yang.postgraphics.wgpu.uast/refusal (ex-data e))]
                          r
                          (throw e))))]
                (if (not= :ok (:status lower-result))
                  lower-result
                  (let [{:keys [state out-vars]} lower-result
                        extra-decls0 (cond-> []
                                       use-transfer?
                                       (conj (source/output-transfer-edn output-transfer)))
                        [extra-decls fn-decl]
                        (case stage
                          :compute
                          (let [cp-outs (:outputs (:compute-plan plan))
                                store-stmts (mapv (fn [ov cp-out]
                                                    [:set! [:nth (:var cp-out) :i] (:var ov)])
                                                  out-vars cp-outs)
                                all-stmts (into (:stmts state) store-stmts)]
                            [extra-decls0
                             (into [:fn entry-fn-name (:entry-params plan) :void
                                    {:stage :compute :workgroup-size workgroup-size}]
                                   all-stmts)])

                          (:fragment :vertex)
                          (if (= 1 (count out-vars))
                            (let [{:keys [var type]} (first out-vars)
                                  ret-attr (if (= stage :vertex)
                                             {:builtin :position}
                                             {:location 0})
                                  ret-spec [(wgsl-type type) ret-attr]
                                  all-stmts (conj (:stmts state) [:return var])]
                              [extra-decls0
                               (into [:fn entry-fn-name (:entry-params plan) ret-spec {:stage stage}]
                                     all-stmts)])
                            (let [struct-fields
                                  (mapv (fn [idx {:keys [type]}]
                                          (let [attr (if (and (= stage :vertex) (zero? idx))
                                                       {:builtin :position}
                                                       {:location (if (= stage :vertex) (dec idx) idx)})]
                                            [(keyword (str "out_" idx)) (wgsl-type type) attr]))
                                        (range (count out-vars))
                                        out-vars)
                                  ret-call (into [:call :StageOut] (mapv :var out-vars))
                                  all-stmts (conj (:stmts state) [:return ret-call])]
                              [(conj extra-decls0 [:struct :StageOut struct-fields])
                               (into [:fn entry-fn-name (:entry-params plan) :StageOut {:stage stage}]
                                     all-stmts)])))
                        module-edn (into [:wgsl/module]
                                         (concat (:decls plan)
                                                 extra-decls
                                                 [fn-decl]))]
                    (cond-> {:status :ok
                             :wgsl-edn module-edn
                             :specialization-key sk
                             :layout (:layout plan)
                             :bindings (:bindings plan)
                             :derivation (:derivation deriv-res)
                             :diagnostics []}
                      (:source-derivation deriv-res)
                      (assoc :source-derivation (:source-derivation deriv-res)))))))))))))


(defn compile-wgsl
  "Compose `lower-wgsl` with `(yang.wgsl/emit wgsl-edn {:library source/srgb-library})`,
   attaching a validated `dao.postgraphics.uast/target-lowering-record` (and
   retained stage-1 `:source-derivation` when present or synthesized)."
  [admitted basis]
  (let [lowered (lower-wgsl admitted basis)]
    (if (not= :ok (:status lowered))
      lowered
      (let [emitted (wgsl/emit (:wgsl-edn lowered) {:library source/srgb-library})]
        (if (not= :ok (:status emitted))
          (refuse-diags :wgsl-emit-error (:diagnostics emitted))
          (let [target-rec (uast/target-lowering-record
                             (assoc (:derivation lowered)
                                    :wgsl-hash (:content-hash emitted)))]
            (if-not (uast/derivation-record? target-rec)
              (refuse :invalid-derivation-record [:derivation]
                      "Generated target-lowering derivation record failed validation")
              (cond-> {:status :ok
                       :wgsl (:wgsl emitted)
                       :content-hash (:content-hash emitted)
                       :wgsl-edn (:wgsl-edn lowered)
                       :specialization-key (:specialization-key lowered)
                       :layout (:layout lowered)
                       :bindings (:bindings lowered)
                       :emitted-bindings (:bindings emitted)
                       :entry-points (:entry-points emitted)
                       :derivation target-rec
                       :diagnostics []}
                (:source-derivation lowered)
                (assoc :source-derivation (:source-derivation lowered))))))))))
