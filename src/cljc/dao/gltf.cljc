(ns dao.gltf
  "Pure glTF 2.0 interface for dao.postgraphics (v11 §3.2, §7, §8 P4).

   Maps pre-parsed glTF 2.0 documents and injected buffer providers to
   dao.postgraphics prototypes (meshes, primitives, morph targets, skins,
   PBR materials, node hierarchies) and animation tracks, with strict
   admission validation and deterministic CPU evaluation (track sampling,
   parent-order joint accumulation, morph-before-skinning).

   Portable across :clj, :cljs, :cljd and :jolt. Performs no host I/O;
   fixture providers supply already-loaded byte arrays or byte vectors."
  (:require [clojure.string :as str]
            [dao.host.bytes :as bytes]
            #?@(:cljd [["dart:math" :as math]]
                :jolt [[jolt.scheme :as scheme]])))


;; =============================================================================
;; Constants & glTF 2.0 tables
;; =============================================================================

(def EPSILON 1.0e-6)
(def default-weight-sum-tolerance 1.0e-4)
(def default-bounds-tolerance 1.0e-5)
(def default-rotation-unit-tolerance 1.0e-4)


(def component-types
  "glTF 2.0 accessor componentType codes."
  {5120 :i8
   5121 :u8
   5122 :i16
   5123 :u16
   5125 :u32
   5126 :f32})


(def component-sizes
  "Byte width of each glTF 2.0 componentType."
  {5120 1
   5121 1
   5122 2
   5123 2
   5125 4
   5126 4})


(def type-arity
  "Component count per element for each glTF 2.0 accessor type."
  {"SCALAR" 1
   "VEC2" 2
   "VEC3" 3
   "VEC4" 4
   "MAT2" 4
   "MAT3" 9
   "MAT4" 16})


(def attribute-semantics
  "Mapping from glTF vertex attribute names to dao.postgraphics §3.2 semantics."
  {:POSITION :position
   :NORMAL :normal
   :TANGENT :tangent
   :TEXCOORD_0 :uv/set0
   :TEXCOORD_1 :uv/set1
   :COLOR_0 :color/set0
   :JOINTS_0 :skin/indices
   :WEIGHTS_0 :skin/weights
   :_HEAT :sim/heat})


(def ^:private interpolation-map
  {"LINEAR" :linear
   "STEP" :step
   "CUBICSPLINE" :cubic-spline})


(def ^:private channel-path-map
  {"translation" :translation
   "rotation" :rotation
   "scale" :scale
   "weights" :weights})


(def ^:private alpha-mode-map
  {"OPAQUE" :opaque
   "MASK" :mask
   "BLEND" :blend})


;; =============================================================================
;; Portable math & numeric helpers
;; =============================================================================

(defn finite-number?
  "True when x is a number that is neither NaN nor infinite."
  [x]
  (and (number? x)
       #?(:cljd (.-isFinite ^num x)
          :cljs (js/isFinite x)
          :jolt (zero? (- x x))
          :clj (Double/isFinite (double x)))))


(defn- mabs
  [x]
  (let [d (double x)]
    (if (< d 0.0) (- d) d)))


#?(:jolt
   (def ^:private scheme-sqrt
     (scheme/eval-string "(lambda (x) (flsqrt (inexact x)))")))


#?(:jolt
   (def ^:private scheme-sin
     (scheme/eval-string "(lambda (x) (flsin (inexact x)))")))


#?(:jolt
   (def ^:private scheme-acos
     (scheme/eval-string "(lambda (x) (flacos (inexact x)))")))


#?(:jolt
   (def ^:private scheme-round-f32
     (scheme/eval-string
       "(lambda (x)
          (let ([b (make-bytevector 4)]
                [v (inexact x)])
            (bytevector-ieee-single-set! b 0 v (endianness little))
            (bytevector-ieee-single-ref b 0 (endianness little))))")))


(defn- msqrt
  [x]
  #?(:cljd (math/sqrt (double x))
     :jolt (scheme-sqrt x)
     :cljs (js/Math.sqrt (double x))
     :clj (Math/sqrt (double x))))


(defn- msin
  [x]
  #?(:cljd (math/sin (double x))
     :jolt (scheme-sin x)
     :cljs (js/Math.sin (double x))
     :clj (Math/sin (double x))))


(defn- macos
  [x]
  #?(:cljd (math/acos (double x))
     :jolt (scheme-acos x)
     :cljs (js/Math.acos (double x))
     :clj (Math/acos (double x))))


(defn- exact-int?
  [x]
  (and (integer? x) (finite-number? x)))


(defn- nonneg-int?
  [x]
  (and (exact-int? x) (not (neg? x))))


(defn- pow2
  "Exact binary64 value of 2^e for integer e in [-150, 150]."
  [e]
  (cond
    (zero? e) 1.0
    (pos? e) (loop [k e acc 1.0]
               (if (zero? k) acc (recur (dec k) (* acc 2.0))))
    :else (loop [k (- e) acc 1.0]
            (if (zero? k) acc (recur (dec k) (* acc 0.5))))))


(defn round-f32
  "Round a double to IEEE-754 binary32 precision (round-to-nearest-even),
   portable across :clj, :cljs, :cljd and :jolt."
  [x]
  (let [d (double x)]
    (if (or (not (finite-number? d)) (zero? d))
      (if (zero? d) 0.0 d)
      #?(:cljd (let [neg? (< d 0.0)
                     v (if neg? (- d) d)]
                 ;; Find binary exponent e such that 1.0 <= v * 2^(-e) < 2.0
                 (let [[e m] (loop [e 0 m v]
                               (cond
                                 (>= m 2.0) (recur (inc e) (* m 0.5))
                                 (< m 1.0) (recur (dec e) (* m 2.0))
                                 :else [e m]))]
                   (cond
                     (> e 127) (if neg? -3.4028234663852886e38 3.4028234663852886e38)
                     (< e -149) 0.0
                     (< e -126)
                     (let [scaled (* v (pow2 149))
                           fl (int scaled)
                           frac (- scaled fl)
                           rounded (cond
                                     (> frac 0.5) (inc fl)
                                     (< frac 0.5) fl
                                     (odd? fl) (inc fl)
                                     :else fl)
                           res (* (double rounded) (pow2 -149))]
                       (if neg? (- res) res))
                     :else
                     (let [scaled (* m 8388608.0)
                           fl (int scaled)
                           frac (- scaled fl)
                           rounded (cond
                                     (> frac 0.5) (inc fl)
                                     (< frac 0.5) fl
                                     (odd? fl) (inc fl)
                                     :else fl)
                           res (* (/ (double rounded) 8388608.0) (pow2 e))]
                       (if neg? (- res) res)))))
         :jolt (scheme-round-f32 d)
         :cljs (js/Math.fround d)
         :clj (double (float d))))))


;; =============================================================================
;; Portable little-endian binary decoding & fixture provider
;; =============================================================================

(defn- byte-length
  [buf]
  (cond
    (bytes/bytes? buf) (bytes/length buf)
    (vector? buf) (count buf)
    :else nil))


(defn- byte-at
  [buf i]
  (if (bytes/bytes? buf)
    (bytes/get buf i)
    (nth buf i)))


(defn decode-u8
  "Decode an unsigned 8-bit integer at offset."
  [buf offset]
  (byte-at buf offset))


(defn decode-i8
  "Decode a signed 8-bit integer at offset."
  [buf offset]
  (let [b (byte-at buf offset)]
    (if (>= b 128) (- b 256) b)))


(defn decode-u16-le
  "Decode a little-endian unsigned 16-bit integer at offset."
  [buf offset]
  (+ (byte-at buf offset)
     (* 256 (byte-at buf (+ offset 1)))))


(defn decode-i16-le
  "Decode a little-endian signed 16-bit integer at offset."
  [buf offset]
  (let [u (decode-u16-le buf offset)]
    (if (>= u 32768) (- u 65536) u)))


(defn decode-u32-le
  "Decode a little-endian unsigned 32-bit integer at offset."
  [buf offset]
  (+ (byte-at buf offset)
     (* 256 (byte-at buf (+ offset 1)))
     (* 65536 (byte-at buf (+ offset 2)))
     (* 16777216 (byte-at buf (+ offset 3)))))


(defn decode-f32-le
  "Decode a little-endian IEEE-754 binary32 at offset into a binary64 double,
   returning :nonfinite for NaN or ±Infinity."
  [buf offset]
  (let [b0 (byte-at buf offset)
        b1 (byte-at buf (+ offset 1))
        b2 (byte-at buf (+ offset 2))
        b3 (byte-at buf (+ offset 3))
        sign (if (>= b3 128) -1.0 1.0)
        exp (+ (* (mod b3 128) 2) (quot b2 128))
        frac (+ (* (mod b2 128) 65536) (* b1 256) b0)]
    (cond
      (= exp 255) :nonfinite
      (zero? exp) (if (zero? frac)
                    0.0
                    (* sign (double frac) (pow2 -149)))
      :else (* sign (+ 1.0 (/ (double frac) 8388608.0)) (pow2 (- exp 127))))))


(defn decode-f64-le
  "Decode a little-endian IEEE-754 binary64 at offset into a double,
   returning :nonfinite for NaN or ±Infinity."
  [buf offset]
  (let [b0 (byte-at buf offset)
        b1 (byte-at buf (+ offset 1))
        b2 (byte-at buf (+ offset 2))
        b3 (byte-at buf (+ offset 3))
        b4 (byte-at buf (+ offset 4))
        b5 (byte-at buf (+ offset 5))
        b6 (byte-at buf (+ offset 6))
        b7 (byte-at buf (+ offset 7))
        sign (if (>= b7 128) -1.0 1.0)
        exp (+ (* (mod b7 128) 16) (quot b6 16))
        hi-frac (+ (* (mod b6 16) 65536) (* b5 256) b4)
        lo-frac (+ (* b3 16777216) (* b2 65536) (* b1 256) b0)
        frac (+ (* (double hi-frac) 4294967296.0) (double lo-frac))]
    (cond
      (= exp 2047) :nonfinite
      (zero? exp) (if (zero? frac)
                    0.0
                    (* sign frac (pow2 -1074)))
      :else (* sign (+ 1.0 (/ frac 4503599627370496.0)) (pow2 (- exp 1023))))))


(defn fixture-provider
  "Create a pure fixture buffer provider from pre-loaded buffer data.
   `buffers` may be:
   - a vector of byte arrays / byte vectors (indexed by glTF buffer index)
   - a map keyed by integer buffer index or string :uri
   - a function (fn [buffer-index buffer-def] -> bytes)
   Returns a provider function (fn [buffer-index buffer-def] -> bytes-or-nil)."
  [buffers]
  (cond
    (fn? buffers) buffers
    (vector? buffers) (fn [idx _def]
                        (when (and (nonneg-int? idx) (< idx (count buffers)))
                          (nth buffers idx)))
    (map? buffers) (fn [idx bdef]
                     (or (get buffers idx)
                         (when-let [uri (:uri bdef)] (get buffers uri))))
    :else (constantly nil)))


;; =============================================================================
;; Diagnostics & typed refusals
;; =============================================================================

(defn diagnostic
  "Construct a structured v11 §2.1 admission diagnostic."
  [stage source node-path requirement reason evidence]
  {:stage stage
   :source source
   :node-path node-path
   :requirement requirement
   :reason reason
   :evidence evidence})


(defn refusal-reason
  "Return the refusal reason keyword of a dao.gltf ex-info, or nil."
  [e]
  (or (get (ex-data e) :dao.gltf/refusal)
      (get (ex-data e) :dao.postgraphics/refusal)))


;; =============================================================================
;; Linear algebra (column-major 16-vec mat4, vec3, xyzw unit quaternion)
;; =============================================================================

(def identity-mat4
  [1.0 0.0 0.0 0.0
   0.0 1.0 0.0 0.0
   0.0 0.0 1.0 0.0
   0.0 0.0 0.0 1.0])


(def identity-quat
  [0.0 0.0 0.0 1.0])


(defn vec3-add
  [[ax ay az] [bx by bz]]
  [(+ (double ax) (double bx))
   (+ (double ay) (double by))
   (+ (double az) (double bz))])


(defn vec3-scale
  [[x y z] s]
  (let [sd (double s)]
    [(* (double x) sd) (* (double y) sd) (* (double z) sd)]))


(defn vec3-dot
  [[ax ay az] [bx by bz]]
  (+ (* (double ax) (double bx))
     (* (double ay) (double by))
     (* (double az) (double bz))))


(defn vec3-unit
  [[x y z]]
  (let [xd (double x)
        yd (double y)
        zd (double z)
        n (msqrt (+ (* xd xd) (* yd yd) (* zd zd)))]
    (if (< n EPSILON)
      [0.0 0.0 0.0]
      [(/ xd n) (/ yd n) (/ zd n)])))


(defn vlerp
  [a b t]
  (let [td (double t)
        om (- 1.0 td)]
    (mapv (fn [x y] (+ (* om (double x)) (* td (double y)))) a b)))


(defn quat-dot
  [[x1 y1 z1 w1] [x2 y2 z2 w2]]
  (+ (* (double x1) (double x2))
     (* (double y1) (double y2))
     (* (double z1) (double z2))
     (* (double w1) (double w2))))


(defn quat-normalize
  "Normalize an xyzw quaternion to unit length (falling back to identity if near-zero)."
  [[x y z w]]
  (let [xd (double x)
        yd (double y)
        zd (double z)
        wd (double w)
        n (msqrt (+ (* xd xd) (* yd yd) (* zd zd) (* wd wd)))]
    (if (< n EPSILON)
      identity-quat
      [(/ xd n) (/ yd n) (/ zd n) (/ wd n)])))


(defn slerp
  "Shortest-arc spherical linear interpolation between unit quaternions q0 and q1.
   Matches the v11 §3.2 / Workload B reference: unnormalized weighted sum so
   t=0 and t=1 return exact keys, with linear fallback when nearly collinear."
  [q0 q1 t]
  (let [td (double t)
        d0 (quat-dot q0 q1)
        q1' (if (neg? d0) (mapv #(- (double %)) q1) q1)
        d (mabs d0)]
    (if (> d 0.9995)
      (vlerp q0 q1' td)
      (let [angle (macos (min 1.0 d))
            s (msin angle)
            w0 (/ (msin (* (- 1.0 td) angle)) s)
            w1 (/ (msin (* td angle)) s)]
        (mapv (fn [a b] (+ (* w0 (double a)) (* w1 (double b)))) q0 q1')))))


(defn hermite
  "Cubic Hermite spline from p0 to p1 at u in [0, 1], with tangents m0 and m1
   already scaled by dt."
  [p0 m0 p1 m1 u]
  (let [ud (double u)
        u2 (* ud ud)
        u3 (* u2 ud)
        h00 (+ (* 2.0 u3) (- (* 3.0 u2)) 1.0)
        h10 (+ u3 (- (* 2.0 u2)) ud)
        h01 (+ (* -2.0 u3) (* 3.0 u2))
        h11 (- u3 u2)]
    (mapv (fn [a b c d]
            (+ (* h00 (double a))
               (* h10 (double b))
               (* h01 (double c))
               (* h11 (double d))))
          p0 m0 p1 m1)))


(defn quat->mat4
  "Column-major 16-vec rotation matrix from xyzw unit quaternion."
  [[qx qy qz qw]]
  (let [x (double qx) y (double qy) z (double qz) w (double qw)]
    [(- 1.0 (* 2.0 (+ (* y y) (* z z))))
     (* 2.0 (+ (* x y) (* z w)))
     (* 2.0 (- (* x z) (* y w)))
     0.0
     (* 2.0 (- (* x y) (* z w)))
     (- 1.0 (* 2.0 (+ (* x x) (* z z))))
     (* 2.0 (+ (* y z) (* x w)))
     0.0
     (* 2.0 (+ (* x z) (* y w)))
     (* 2.0 (- (* y z) (* x w)))
     (- 1.0 (* 2.0 (+ (* x x) (* y y))))
     0.0
     0.0 0.0 0.0 1.0]))


(defn trs->mat4
  "Compose T * R * S into a column-major 16-vec."
  [[tx ty tz] q [sx sy sz]]
  (let [r (quat->mat4 q)
        sxd (double sx) syd (double sy) szd (double sz)]
    [(* sxd (nth r 0)) (* sxd (nth r 1)) (* sxd (nth r 2)) 0.0
     (* syd (nth r 4)) (* syd (nth r 5)) (* syd (nth r 6)) 0.0
     (* szd (nth r 8)) (* szd (nth r 9)) (* szd (nth r 10)) 0.0
     (double tx) (double ty) (double tz) 1.0]))


(defn mat4-mul
  "Column-major 4x4 matrix product a * b."
  [a b]
  (vec (for [col (range 4)
             row (range 4)]
         (+ (* (double (nth a row)) (double (nth b (* col 4))))
            (* (double (nth a (+ 4 row))) (double (nth b (+ (* col 4) 1))))
            (* (double (nth a (+ 8 row))) (double (nth b (+ (* col 4) 2))))
            (* (double (nth a (+ 12 row))) (double (nth b (+ (* col 4) 3))))))))


(defn mat4-det
  "Determinant of column-major 16-vec m."
  [m]
  (let [a00 (double (nth m 0))  a01 (double (nth m 1))  a02 (double (nth m 2))  a03 (double (nth m 3))
        a10 (double (nth m 4))  a11 (double (nth m 5))  a12 (double (nth m 6))  a13 (double (nth m 7))
        a20 (double (nth m 8))  a21 (double (nth m 9))  a22 (double (nth m 10)) a23 (double (nth m 11))
        a30 (double (nth m 12)) a31 (double (nth m 13)) a32 (double (nth m 14)) a33 (double (nth m 15))
        b00 (- (* a00 a11) (* a01 a10))
        b01 (- (* a00 a12) (* a02 a10))
        b02 (- (* a00 a13) (* a03 a10))
        b03 (- (* a01 a12) (* a02 a11))
        b04 (- (* a01 a13) (* a03 a11))
        b05 (- (* a02 a13) (* a03 a12))
        b06 (- (* a20 a31) (* a21 a30))
        b07 (- (* a20 a32) (* a22 a30))
        b08 (- (* a20 a33) (* a23 a30))
        b09 (- (* a21 a32) (* a22 a31))
        b10 (- (* a21 a33) (* a23 a31))
        b11 (- (* a22 a33) (* a23 a32))]
    (+ (* b00 b11)
       (- (* b01 b10))
       (* b02 b09)
       (* b03 b08)
       (- (* b04 b07))
       (* b05 b06))))


(defn mat4-point
  "Transform 3D point [x y z] by column-major 16-vec m."
  [m [x y z]]
  (let [xd (double x) yd (double y) zd (double z)]
    [(+ (* xd (double (nth m 0))) (* yd (double (nth m 4))) (* zd (double (nth m 8))) (double (nth m 12)))
     (+ (* xd (double (nth m 1))) (* yd (double (nth m 5))) (* zd (double (nth m 9))) (double (nth m 13)))
     (+ (* xd (double (nth m 2))) (* yd (double (nth m 6))) (* zd (double (nth m 10))) (double (nth m 14)))]))


(defn mat4-normal
  "Transform normal [nx ny nz] by the inverse-transpose of the upper-left 3x3
   of column-major 16-vec m. Throws ex-info with :singular-joint-matrix if singular."
  [m [nx ny nz]]
  (let [a (double (nth m 0)) b (double (nth m 4)) c (double (nth m 8))
        d (double (nth m 1)) e (double (nth m 5)) f (double (nth m 9))
        g (double (nth m 2)) h (double (nth m 6)) i (double (nth m 10))
        c00 (- (* e i) (* f h))
        c01 (- (* f g) (* d i))
        c02 (- (* d h) (* e g))
        c10 (- (* c h) (* b i))
        c11 (- (* a i) (* c g))
        c12 (- (* b g) (* a h))
        c20 (- (* b f) (* c e))
        c21 (- (* c d) (* a f))
        c22 (- (* a e) (* b d))
        det (+ (* a c00) (* b c01) (* c c02))]
    (when (< (mabs det) 1.0e-12)
      (throw (ex-info "singular joint matrix: no normal transform"
                      {:dao.gltf/refusal :singular-joint-matrix :det det})))
    (let [inv-det (/ 1.0 det)
          nxd (double nx) nyd (double ny) nzd (double nz)]
      [(* (+ (* c00 nxd) (* c01 nyd) (* c02 nzd)) inv-det)
       (* (+ (* c10 nxd) (* c11 nyd) (* c12 nzd)) inv-det)
       (* (+ (* c20 nxd) (* c21 nyd) (* c22 nzd)) inv-det)])))


;; =============================================================================
;; Accessor decoding
;; =============================================================================

(defn- decode-component
  [buf offset component-type]
  (case component-type
    5120 (decode-i8 buf offset)
    5121 (decode-u8 buf offset)
    5122 (decode-i16-le buf offset)
    5123 (decode-u16-le buf offset)
    5125 (decode-u32-le buf offset)
    5126 (decode-f32-le buf offset)))


(defn- normalize-component
  [v component-type]
  (case component-type
    5120 (max -1.0 (/ (double v) 127.0))
    5121 (/ (double v) 255.0)
    5122 (max -1.0 (/ (double v) 32767.0))
    5123 (/ (double v) 65535.0)
    v))


(defn- cubic-spline-output-accessors
  "Set of accessor indices used as CUBICSPLINE animation sampler outputs."
  [document]
  (into #{}
        (for [anim (:animations document [])
              s (:samplers anim [])
              :when (= "CUBICSPLINE" (:interpolation s))
              :let [out-idx (:output s)]
              :when (nonneg-int? out-idx)]
          out-idx)))


(defn- decode-accessor-rows
  "Decode an accessor's data into {:ok rows} or {:error diag}.
   Supports both binary bufferView accessors (via provider) and inline :data
   on the accessor for synthetic/pre-decoded fixtures.
   When `legacy-cubic?` is true (explicit opt-in via :legacy-cubicspline-count?
   for P3 Workload B fixtures where CUBICSPLINE output accessor.count records
   key count while the bufferView holds 3 * count triplets), all 3 * count
   triplet elements are decoded."
  ([document provider source index]
   (decode-accessor-rows document provider source index false))
  ([document provider source index legacy-cubic?]
   (let [accessors (:accessors document)
         acc (nth accessors index)
         ct (:componentType acc)
         atype (:type acc)
         cnt (:count acc)
         csize (get component-sizes ct)
         arity (get type-arity atype)
         acc-offset (get acc :byteOffset 0)
         normalized? (boolean (:normalized acc))]
     (cond
       (nil? csize)
       {:error (diagnostic :structural source [:accessors index :componentType]
                           :component-type :unsupported-component-type
                           {:accessor index :componentType ct})}

       (nil? arity)
       {:error (diagnostic :structural source [:accessors index :type]
                           :accessor-type :unsupported-accessor-type
                           {:accessor index :type atype})}

       (not (nonneg-int? cnt))
       {:error (diagnostic :structural source [:accessors index :count]
                           :accessor-count :invalid-accessor-count
                           {:accessor index :count cnt})}

       (contains? acc :data)
       (let [rows (:data acc)]
         (cond
           (not (and (vector? rows) (= cnt (count rows))))
           {:error (diagnostic :structural source [:accessors index :data]
                               :accessor-count :inline-data-count-mismatch
                               {:accessor index :expected cnt :observed (when (vector? rows) (count rows))})}

           :else
           (let [elem-ok? (fn [row]
                            (if (= 1 arity)
                              (or (finite-number? row)
                                  (and (vector? row) (= 1 (count row)) (finite-number? (first row))))
                              (and (vector? row) (= arity (count row)) (every? finite-number? row))))]
             (if-let [bad-idx (first (keep-indexed (fn [i r] (when-not (elem-ok? r) i)) rows))]
               {:error (diagnostic :structural source [:accessors index :data bad-idx]
                                   :finite-values :nonfinite-value
                                   {:accessor index :element bad-idx :value (nth rows bad-idx)})}
               {:ok (mapv (fn [r]
                            (if (= 1 arity)
                              (if (vector? r) [(first r)] [r])
                              r))
                          rows)}))))

       :else
       (let [bv-idx (:bufferView acc)
             bvs (:bufferViews document [])
             bv (when (and (nonneg-int? bv-idx) (< bv-idx (count bvs))) (nth bvs bv-idx))]
         (cond
           (not (nonneg-int? acc-offset))
           {:error (diagnostic :structural source [:accessors index :byteOffset]
                               :alignment :invalid-byte-offset
                               {:accessor index :byteOffset acc-offset})}

           (not (zero? (mod acc-offset csize)))
           {:error (diagnostic :structural source [:accessors index :byteOffset]
                               :alignment :accessor-misaligned
                               {:rule "glTF 2.0: accessor.byteOffset must be a multiple of the size of the accessor's component type"
                                :accessor index
                                :byteOffset acc-offset
                                :componentType ct
                                :component-size csize})}

           (nil? bv)
           {:error (diagnostic :structural source [:accessors index :bufferView]
                               :buffer-view :buffer-view-out-of-range
                               {:accessor index :bufferView bv-idx :count (count bvs)})}

           :else
           (let [bv-offset (get bv :byteOffset 0)
                 bv-len (:byteLength bv)
                 elem-bytes (* arity csize)
                 stride (get bv :byteStride elem-bytes)
                 ;; Opt-in legacy P3 fixture convention where CUBICSPLINE output
                 ;; accessor stores key count while bufferView holds 3 * count triplets.
                 ;; Strict default admission NEVER infers cardinality from bufferView capacity.
                 eff-cnt (if (and legacy-cubic?
                                  (nonneg-int? bv-len)
                                  (pos? cnt)
                                  (= (- bv-len acc-offset) (* 3 cnt stride)))
                           (* 3 cnt)
                           cnt)
                 buf-idx (:buffer bv)
                 bufs (:buffers document [])
                 bdef (when (and (nonneg-int? buf-idx) (< buf-idx (count bufs))) (nth bufs buf-idx))
                 raw (when bdef (provider buf-idx bdef))
                 raw-len (when raw (byte-length raw))
                 total-end (if (zero? eff-cnt)
                             acc-offset
                             (+ acc-offset (* (dec eff-cnt) stride) elem-bytes))]
             (cond
               (not (and (nonneg-int? bv-offset) (nonneg-int? bv-len)))
               {:error (diagnostic :structural source [:bufferViews bv-idx]
                                   :buffer-view :invalid-buffer-view
                                   {:bufferView bv-idx :byteOffset bv-offset :byteLength bv-len})}

               (not (zero? (mod (+ bv-offset acc-offset) csize)))
               {:error (diagnostic :structural source [:accessors index :byteOffset]
                                   :alignment :accessor-misaligned
                                   {:accessor index :bufferView bv-idx
                                    :bufferViewOffset bv-offset :byteOffset acc-offset
                                    :componentType ct :component-size csize})}

               (or (not (nonneg-int? stride)) (< stride elem-bytes)
                   (and (:byteStride bv) (not (zero? (mod stride csize)))))
               {:error (diagnostic :structural source [:bufferViews bv-idx :byteStride]
                                   :stride :invalid-byte-stride
                                   {:bufferView bv-idx :byteStride stride :element-bytes elem-bytes :component-size csize})}

               (> total-end bv-len)
               {:error (diagnostic :structural source [:accessors index]
                                   :bounds :accessor-out-of-bounds
                                   {:accessor index :end total-end :bufferView-length bv-len})}

               (nil? bdef)
               {:error (diagnostic :structural source [:bufferViews bv-idx :buffer]
                                   :buffer :buffer-out-of-range
                                   {:bufferView bv-idx :buffer buf-idx :count (count bufs)})}

               (not (nonneg-int? (:byteLength bdef)))
               {:error (diagnostic :structural source [:buffers buf-idx :byteLength]
                                   :buffer :invalid-buffer-length
                                   {:buffer buf-idx :byteLength (:byteLength bdef)})}

               (> (+ bv-offset bv-len) (:byteLength bdef))
               {:error (diagnostic :structural source [:bufferViews bv-idx]
                                   :bounds :buffer-view-out-of-bounds
                                   {:bufferView bv-idx :end (+ bv-offset bv-len)
                                    :declared-buffer-length (:byteLength bdef)})}

               (nil? raw)
               {:error (diagnostic :structural source [:buffers buf-idx]
                                   :buffer :buffer-missing
                                   {:buffer buf-idx :uri (:uri bdef)})}

               (or (nil? raw-len) (> (+ bv-offset bv-len) raw-len))
               {:error (diagnostic :structural source [:bufferViews bv-idx]
                                   :bounds :buffer-view-out-of-bounds
                                   {:bufferView bv-idx :end (+ bv-offset bv-len) :buffer-length raw-len})}

               :else
               (let [base (+ bv-offset acc-offset)]
                 (loop [i 0
                        out (transient [])]
                   (if (< i eff-cnt)
                     (let [row-off (+ base (* i stride))
                           row (loop [c 0
                                      r (transient [])]
                                 (if (< c arity)
                                   (let [v (decode-component raw (+ row-off (* c csize)) ct)]
                                     (if (= v :nonfinite)
                                       :nonfinite
                                       (recur (inc c) (conj! r (if normalized? (normalize-component v ct) v)))))
                                   (persistent! r)))]
                       (if (= row :nonfinite)
                         {:error (diagnostic :structural source [:accessors index :element i]
                                             :finite-values :nonfinite-value
                                             {:accessor index :element i})}
                         (recur (inc i) (conj! out row))))
                     {:ok (persistent! out)})))))))))))


(defn- check-accessor-bounds
  [source index acc rows bounds-tol]
  (let [arity (get type-arity (:type acc))
        amin (:min acc)
        amax (:max acc)]
    (cond
      (and amin (not (and (vector? amin) (= arity (count amin)) (every? finite-number? amin))))
      [(diagnostic :structural source [:accessors index :min]
                   :bounds :invalid-accessor-bounds {:accessor index :min amin})]

      (and amax (not (and (vector? amax) (= arity (count amax)) (every? finite-number? amax))))
      [(diagnostic :structural source [:accessors index :max]
                   :bounds :invalid-accessor-bounds {:accessor index :max amax})]

      (and amin amax (some (fn [c] (> (double (nth amin c)) (+ (double (nth amax c)) bounds-tol)))
                           (range arity)))
      [(diagnostic :structural source [:accessors index]
                   :bounds :invalid-accessor-bounds {:accessor index :min amin :max amax})]

      (or amin amax)
      (loop [i 0]
        (if (< i (count rows))
          (let [row (nth rows i)
                bad (some (fn [c]
                            (let [v (double (nth row c))]
                              (or (and amin (< v (- (double (nth amin c)) bounds-tol)))
                                  (and amax (> v (+ (double (nth amax c)) bounds-tol))))))
                          (range arity))]
            (if bad
              [(diagnostic :structural source [:accessors index :element i]
                           :bounds :bounds-violation
                           {:accessor index :element i :value row :min amin :max amax})]
              (recur (inc i))))
          []))

      :else [])))


;; =============================================================================
;; Graph & hierarchy validation helpers
;; =============================================================================

(defn- find-cycle
  [edges nodes]
  (let [visit (fn visit
                [u chain seen]
                (cond
                  (some #(= u %) chain) (conj chain u)
                  (contains? seen u) nil
                  :else (let [seen' (conj seen u)
                              chain' (conj chain u)]
                          (reduce (fn [found v] (or found (visit v chain' seen')))
                                  nil
                                  (edges u)))))]
    (reduce (fn [found n] (or found (visit n [] #{}))) nil nodes)))


(defn- mesh-morph-target-count
  "Return the shared morph-target count for `mesh` if all its primitives
   agree on a valid target count, or nil when indeterminate/inconsistent."
  [mesh]
  (let [prims (:primitives mesh)]
    (when (and (map? mesh) (vector? prims) (seq prims))
      (let [counts (mapv (fn [p]
                           (let [t (when (map? p) (:targets p))]
                             (cond
                               (nil? t) 0
                               (vector? t) (count t)
                               :else nil)))
                         prims)]
        (when (and (every? some? counts) (= 1 (count (set counts))))
          (first counts))))))


(defn- validate-nodes
  [document source rot-tol]
  (let [nodes (:nodes document [])
        meshes (:meshes document [])
        n (count nodes)
        meshes-count (count meshes)
        skins-count (count (:skins document []))
        parent-counts (atom {})
        diags
        (vec
          (mapcat
            (fn [i]
              (let [node (nth nodes i)
                    path [:nodes i]]
                (if-not (map? node)
                  [(diagnostic :structural source path :node :node-map-required {:node i})]
                  (concat
                    (when-let [t (:translation node)]
                      (when-not (and (vector? t) (= 3 (count t)) (every? finite-number? t))
                        [(diagnostic :structural source (conj path :translation)
                                     :finite-values :invalid-translation {:node i :translation t})]))
                    (when-let [r (:rotation node)]
                      (cond
                        (not (and (vector? r) (= 4 (count r)) (every? finite-number? r)))
                        [(diagnostic :structural source (conj path :rotation)
                                     :finite-values :invalid-rotation {:node i :rotation r})]

                        (> (mabs (- (msqrt (quat-dot r r)) 1.0)) rot-tol)
                        [(diagnostic :semantic source (conj path :rotation)
                                     :unit-quaternion :non-unit-rotation {:node i :rotation r})]))
                    (when-let [s (:scale node)]
                      (cond
                        (not (and (vector? s) (= 3 (count s)) (every? finite-number? s)))
                        [(diagnostic :structural source (conj path :scale)
                                     :finite-values :invalid-scale {:node i :scale s})]

                        (some #(< (mabs (double %)) 1.0e-12) s)
                        [(diagnostic :semantic source (conj path :scale)
                                     :singularity :zero-scale {:node i :scale s})]))
                    (when-let [m (:matrix node)]
                      (when-not (and (vector? m) (= 16 (count m)) (every? finite-number? m))
                        [(diagnostic :structural source (conj path :matrix)
                                     :finite-values :invalid-matrix {:node i :matrix m})]))
                    (when (contains? node :weights)
                      (let [ws (:weights node)]
                        (cond
                          (not (and (vector? ws) (every? finite-number? ws)))
                          [(diagnostic :structural source (conj path :weights)
                                       :finite-values :invalid-morph-weights {:node i :weights ws})]

                          (not (contains? node :mesh))
                          [(diagnostic :semantic source (conj path :weights)
                                       :morph-weights :morph-weights-count-mismatch
                                       {:node i :mesh nil :expected 0 :observed (count ws)})]

                          :else
                          (let [mi (:mesh node)]
                            (when (and (nonneg-int? mi) (< mi meshes-count))
                              (when-let [morph-count (mesh-morph-target-count (nth meshes mi))]
                                (when (not= (count ws) morph-count)
                                  [(diagnostic :semantic source (conj path :weights)
                                               :morph-weights :morph-weights-count-mismatch
                                               {:node i :mesh mi :expected morph-count
                                                :observed (count ws)})])))))))
                    (when (contains? node :mesh)
                      (let [mi (:mesh node)]
                        (when-not (and (nonneg-int? mi) (< mi meshes-count))
                          [(diagnostic :structural source (conj path :mesh)
                                       :reference :mesh-out-of-range {:node i :mesh mi :count meshes-count})])))
                    (when (contains? node :skin)
                      (let [si (:skin node)]
                        (when-not (and (nonneg-int? si) (< si skins-count))
                          [(diagnostic :structural source (conj path :skin)
                                       :reference :skin-out-of-range {:node i :skin si :count skins-count})])))
                    (when-let [children (:children node)]
                      (if-not (vector? children)
                        [(diagnostic :structural source (conj path :children)
                                     :hierarchy :children-not-vector {:node i :children children})]
                        (mapcat
                          (fn [c]
                            (if-not (and (nonneg-int? c) (< c n))
                              [(diagnostic :structural source (conj path :children)
                                           :reference :child-node-out-of-range {:node i :child c :count n})]
                              (do
                                (swap! parent-counts update c (fnil conj []) i)
                                nil)))
                          children)))))))
            (range n)))
        multi-parent (vec (keep (fn [[child parents]]
                                  (when (> (count parents) 1)
                                    (diagnostic :semantic source [:nodes child]
                                                :hierarchy :multiple-parents
                                                {:node child :parents parents})))
                                @parent-counts))
        edges (fn [i]
                (let [cs (get-in nodes [i :children])]
                  (if (vector? cs)
                    (filter #(and (nonneg-int? %) (< % n)) cs)
                    [])))
        cycle-path (find-cycle edges (range n))
        cycle-diags (if cycle-path
                      [(diagnostic :semantic source [:nodes (first cycle-path)]
                                   :hierarchy :node-cycle {:cycle cycle-path})]
                      [])]
    (into diags (concat multi-parent cycle-diags))))


(defn- node-parents-map
  [nodes]
  (reduce-kv (fn [acc i node]
               (reduce (fn [a c]
                         (if (and (nonneg-int? c) (< c (count nodes)))
                           (assoc a c i)
                           a))
                       acc
                       (if (vector? (:children node)) (:children node) [])))
             {}
             nodes))


(def ^:private attribute-accessor-shapes
  "glTF 2.0 allowed {:types #{...} :component-types #{...}} for standard vertex attributes."
  {:POSITION {:types #{"VEC3"} :component-types #{5126}}
   :NORMAL {:types #{"VEC3"} :component-types #{5126}}
   :TANGENT {:types #{"VEC4"} :component-types #{5126}}
   :TEXCOORD_0 {:types #{"VEC2"} :component-types #{5126 5121 5123}}
   :TEXCOORD_1 {:types #{"VEC2"} :component-types #{5126 5121 5123}}
   :COLOR_0 {:types #{"VEC3" "VEC4"} :component-types #{5126 5121 5123}}
   :JOINTS_0 {:types #{"VEC4"} :component-types #{5121 5123}}
   :WEIGHTS_0 {:types #{"VEC4"} :component-types #{5126 5121 5123}}})


(def ^:private morph-target-accessor-shapes
  "glTF 2.0 allowed shapes for morph target attributes."
  {:POSITION {:types #{"VEC3"} :component-types #{5126}}
   :NORMAL {:types #{"VEC3"} :component-types #{5126}}
   :TANGENT {:types #{"VEC3"} :component-types #{5126}}})


(defn- check-accessor-shape
  [accessors source path ai allowed-types allowed-cts role]
  (when (and (nonneg-int? ai) (< ai (count accessors)))
    (let [acc (nth accessors ai)
          atype (:type acc)
          ct (:componentType acc)]
      (when (or (not (contains? allowed-types atype))
                (not (contains? allowed-cts ct)))
        [(diagnostic :semantic source path
                     :accessor-shape :invalid-accessor-shape
                     {:role role :accessor ai
                      :type atype :allowed-types allowed-types
                      :componentType ct :allowed-component-types allowed-cts})]))))


(defn- validate-buffer-views
  "Validate declared buffer :byteLength and bufferView bounds for every bufferView
   in the document (even if not referenced by an accessor)."
  [document source]
  (let [bufs (:buffers document [])
        bvs (:bufferViews document [])]
    (vec
      (concat
        (keep-indexed
          (fn [bi bdef]
            (when-not (and (map? bdef) (nonneg-int? (:byteLength bdef)))
              (diagnostic :structural source [:buffers bi :byteLength]
                          :buffer :invalid-buffer-length
                          {:buffer bi :byteLength (when (map? bdef) (:byteLength bdef))})))
          bufs)
        (keep-indexed
          (fn [bvi bv]
            (let [buf-idx (:buffer bv)
                  bv-offset (get bv :byteOffset 0)
                  bv-len (:byteLength bv)
                  bdef (when (and (nonneg-int? buf-idx) (< buf-idx (count bufs)))
                         (nth bufs buf-idx))
                  decl-len (when (map? bdef) (:byteLength bdef))]
              (cond
                (not (and (nonneg-int? bv-offset) (nonneg-int? bv-len)))
                (diagnostic :structural source [:bufferViews bvi]
                            :buffer-view :invalid-buffer-view
                            {:bufferView bvi :byteOffset bv-offset :byteLength bv-len})

                (nil? bdef)
                (diagnostic :structural source [:bufferViews bvi :buffer]
                            :buffer :buffer-out-of-range
                            {:bufferView bvi :buffer buf-idx :count (count bufs)})

                (and (nonneg-int? decl-len) (> (+ bv-offset bv-len) decl-len))
                (diagnostic :structural source [:bufferViews bvi]
                            :bounds :buffer-view-out-of-bounds
                            {:bufferView bvi :end (+ bv-offset bv-len)
                             :declared-buffer-length decl-len}))))
          bvs)))))


(defn- validate-meshes
  [document decoded source weight-tol]
  (let [meshes (:meshes document [])
        accessors (:accessors document [])
        acc-count (count accessors)
        mat-count (count (:materials document []))]
    (vec
      (mapcat
        (fn [mi]
          (let [mesh (nth meshes mi)
                prims (:primitives mesh)]
            (if-not (and (map? mesh) (vector? prims) (seq prims))
              [(diagnostic :structural source [:meshes mi :primitives]
                           :mesh :primitives-required {:mesh mi})]
              (let [target-counts (mapv (fn [p]
                                          (let [t (when (map? p) (:targets p))]
                                            (cond
                                              (nil? t) 0
                                              (vector? t) (count t)
                                              :else nil)))
                                        prims)
                    all-valid-targets? (every? some? target-counts)
                    consistent-targets? (and all-valid-targets?
                                             (= 1 (count (set target-counts))))
                    shared-morph-count (when consistent-targets? (first target-counts))]
                (concat
                  (when (and all-valid-targets? (not consistent-targets?))
                    [(diagnostic :semantic source [:meshes mi :primitives]
                                 :morph-targets :inconsistent-morph-target-counts
                                 {:mesh mi :counts target-counts})])
                  (when (contains? mesh :weights)
                    (let [ws (:weights mesh)]
                      (cond
                        (not (and (sequential? ws) (every? finite-number? ws)))
                        [(diagnostic :structural source [:meshes mi :weights]
                                     :finite-values :invalid-morph-weights
                                     {:mesh mi :weights ws})]

                        (and consistent-targets? (not= (count ws) shared-morph-count))
                        [(diagnostic :semantic source [:meshes mi :weights]
                                     :morph-weights :morph-weights-count-mismatch
                                     {:mesh mi :expected shared-morph-count :observed (count ws)})])))
                  (mapcat
                    (fn [pi]
                      (let [prim (nth prims pi)
                            path [:meshes mi :primitives pi]
                            attrs (:attributes prim)
                            mode (get prim :mode 4)
                            pos-idx (:POSITION attrs)
                            pos-rows (when (and (nonneg-int? pos-idx) (< pos-idx acc-count))
                                       (get decoded pos-idx))
                            vcount (when pos-rows (count pos-rows))]
                        (concat
                          (when-not (= 4 mode)
                            [(diagnostic :semantic source (conj path :mode)
                                         :topology :unsupported-primitive-mode {:mesh mi :primitive pi :mode mode})])
                          (when (nil? pos-idx)
                            [(diagnostic :structural source (conj path :attributes)
                                         :attributes :position-required {:mesh mi :primitive pi})])
                          (when (and pos-idx (not (and (nonneg-int? pos-idx) (< pos-idx acc-count))))
                            [(diagnostic :structural source (conj path :attributes :POSITION)
                                         :reference :accessor-out-of-range {:accessor pos-idx :count acc-count})])
                          ;; Vertex domain matching and semantic accessor shape checks across all attributes
                          (when (map? attrs)
                            (mapcat
                              (fn [[attr-k ai]]
                                (cond
                                  (not (and (nonneg-int? ai) (< ai acc-count)))
                                  [(diagnostic :structural source (conj path :attributes attr-k)
                                               :reference :accessor-out-of-range {:attribute attr-k :accessor ai :count acc-count})]

                                  :else
                                  (concat
                                    (when-let [{:keys [types component-types]} (get attribute-accessor-shapes attr-k)]
                                      (check-accessor-shape accessors source (conj path :attributes attr-k)
                                                            ai types component-types attr-k))
                                    (when (and vcount (get decoded ai) (not= vcount (count (get decoded ai))))
                                      [(diagnostic :semantic source (conj path :attributes attr-k)
                                                   :vertex-domain :vertex-domain-mismatch
                                                   {:attribute attr-k :expected vcount :observed (count (get decoded ai))})]))))
                              attrs))
                          ;; Morph target vertex count and semantic shape matching
                          (when-let [targets (:targets prim)]
                            (if-not (vector? targets)
                              [(diagnostic :structural source (conj path :targets)
                                           :morph-targets :targets-not-vector {:mesh mi :primitive pi})]
                              (mapcat
                                (fn [ti]
                                  (let [target (nth targets ti)]
                                    (mapcat
                                      (fn [[tk ai]]
                                        (cond
                                          (not (and (nonneg-int? ai) (< ai acc-count)))
                                          [(diagnostic :structural source (conj path :targets ti tk)
                                                       :reference :accessor-out-of-range {:target ti :attribute tk :accessor ai})]

                                          :else
                                          (concat
                                            (when-let [{:keys [types component-types]} (get morph-target-accessor-shapes tk)]
                                              (check-accessor-shape accessors source (conj path :targets ti tk)
                                                                    ai types component-types tk))
                                            (when (and vcount (get decoded ai) (not= vcount (count (get decoded ai))))
                                              [(diagnostic :semantic source (conj path :targets ti tk)
                                                           :morph-domain :morph-vertex-count-mismatch
                                                           {:target ti :attribute tk :expected vcount
                                                            :observed (count (get decoded ai))})]))))
                                      target)))
                                (range (count targets)))))
                          ;; Index range and semantic shape validation (or non-indexed triangle arity)
                          (if (contains? prim :indices)
                            (let [ii (:indices prim)]
                              (cond
                                (not (and (nonneg-int? ii) (< ii acc-count)))
                                [(diagnostic :structural source (conj path :indices)
                                             :reference :accessor-out-of-range {:accessor ii :count acc-count})]

                                :else
                                (concat
                                  (check-accessor-shape accessors source (conj path :indices)
                                                        ii #{"SCALAR"} #{5121 5123 5125} :indices)
                                  (when (and vcount (get decoded ii))
                                    (let [idx-rows (get decoded ii)
                                          flat (mapv first idx-rows)
                                          bad-i (first (keep-indexed
                                                         (fn [k idx]
                                                           (when-not (and (nonneg-int? idx) (< idx vcount))
                                                             [k idx]))
                                                         flat))]
                                      (concat
                                        (when bad-i
                                          [(diagnostic :semantic source (conj path :indices)
                                                       :index-domain :index-out-of-range
                                                       {:index-position (first bad-i) :value (second bad-i)
                                                        :vertex-count vcount})])
                                        (when (not (zero? (mod (count flat) 3)))
                                          [(diagnostic :semantic source (conj path :indices)
                                                       :topology :indices-not-triangles
                                                       {:index-count (count flat)})])))))))
                            (when (and (= 4 mode) (some? vcount)
                                       (or (not (pos? vcount)) (not (zero? (mod vcount 3)))))
                              [(diagnostic :semantic source (conj path :attributes :POSITION)
                                           :topology :vertices-not-triangles
                                           {:mesh mi :primitive pi :vertex-count vcount})]))
                          ;; Material reference
                          (when (contains? prim :material)
                            (let [mat-i (:material prim)]
                              (when-not (and (nonneg-int? mat-i) (< mat-i mat-count))
                                [(diagnostic :structural source (conj path :material)
                                             :reference :material-out-of-range {:material mat-i :count mat-count})])))
                          ;; Skin weights validation (nonnegative, sum to 1 within tolerance)
                          (when (or (:JOINTS_0 attrs) (:WEIGHTS_0 attrs))
                            (cond
                              (not (and (:JOINTS_0 attrs) (:WEIGHTS_0 attrs)))
                              [(diagnostic :semantic source (conj path :attributes)
                                           :skin-attributes :incomplete-skin-attributes
                                           {:joints (:JOINTS_0 attrs) :weights (:WEIGHTS_0 attrs)})]

                              (get decoded (:WEIGHTS_0 attrs))
                              (let [w-rows (get decoded (:WEIGHTS_0 attrs))]
                                (loop [vi 0]
                                  (if (< vi (count w-rows))
                                    (let [ws (nth w-rows vi)
                                          neg-w (some #(when (neg? (double %)) %) ws)
                                          wsum (reduce + 0.0 (map double ws))]
                                      (cond
                                        neg-w
                                        [(diagnostic :semantic source (conj path :attributes :WEIGHTS_0)
                                                     :skin-weights :negative-skin-weight
                                                     {:vertex vi :weights ws})]

                                        (> (mabs (- wsum 1.0)) weight-tol)
                                        [(diagnostic :semantic source (conj path :attributes :WEIGHTS_0)
                                                     :skin-weights :unnormalized-skin-weights
                                                     {:vertex vi :weights ws :sum wsum :tolerance weight-tol})]

                                        :else (recur (inc vi))))
                                    []))))))))
                    (range (count prims))))))))
        (range (count meshes))))))


(defn- validate-skins
  [document decoded source]
  (let [skins (:skins document [])
        nodes (:nodes document [])
        accessors (:accessors document [])
        node-count (count nodes)
        acc-count (count accessors)
        parents (node-parents-map nodes)]
    (vec
      (concat
        (mapcat
          (fn [si]
            (let [skin (nth skins si)
                  path [:skins si]
                  joints (:joints skin)]
              (if-not (and (map? skin) (vector? joints) (seq joints))
                [(diagnostic :structural source (conj path :joints)
                             :skin :joints-required {:skin si})]
                (let [out-of-range (first (filter #(not (and (nonneg-int? %) (< % node-count))) joints))
                      dup? (not= (count joints) (count (set joints)))
                      joint-pos (into {} (map-indexed (fn [idx j] [j idx]) joints))
                      ;; Check joint ancestry cycle (independent of node-level check)
                      joint-cycle (when (nil? out-of-range)
                                    (find-cycle (fn [j] (if-let [p (get parents j)] [p] [])) joints))
                      ;; Check parent-before-child ordering in skin.joints (walking through non-joint ancestors)
                      bad-order (when (and (nil? out-of-range) (nil? joint-cycle))
                                  (some (fn [j]
                                          (loop [anc (get parents j)]
                                            (when (some? anc)
                                              (if-let [p-idx (get joint-pos anc)]
                                                (let [j-idx (get joint-pos j)]
                                                  (if (>= p-idx j-idx)
                                                    {:joint j :joint-index j-idx :parent anc :parent-index p-idx}
                                                    (recur (get parents anc))))
                                                (recur (get parents anc))))))
                                        joints))
                      ibm-idx (:inverseBindMatrices skin)]
                  (concat
                    (when (some? out-of-range)
                      [(diagnostic :structural source (conj path :joints)
                                   :reference :joint-node-out-of-range
                                   {:skin si :joint out-of-range :node-count node-count})])
                    (when dup?
                      [(diagnostic :semantic source (conj path :joints)
                                   :skin :duplicate-joint {:skin si :joints joints})])
                    (when joint-cycle
                      [(diagnostic :semantic source (conj path :joints)
                                   :skin-hierarchy :joint-cycle {:skin si :cycle joint-cycle})])
                    (when bad-order
                      [(diagnostic :semantic source (conj path :joints)
                                   :skin-hierarchy :joint-parent-order (assoc bad-order :skin si))])
                    (when (some? ibm-idx)
                      (cond
                        (not (and (nonneg-int? ibm-idx) (< ibm-idx acc-count)))
                        [(diagnostic :structural source (conj path :inverseBindMatrices)
                                     :reference :accessor-out-of-range {:skin si :accessor ibm-idx :count acc-count})]

                        :else
                        (concat
                          (check-accessor-shape accessors source (conj path :inverseBindMatrices)
                                                ibm-idx #{"MAT4"} #{5126} :inverseBindMatrices)
                          (when (get decoded ibm-idx)
                            (let [ibms (get decoded ibm-idx)]
                              (cond
                                (not= (count joints) (count ibms))
                                [(diagnostic :semantic source (conj path :inverseBindMatrices)
                                             :inverse-bind :inverse-bind-count-mismatch
                                             {:skin si :joints (count joints) :matrices (count ibms)})]

                                :else
                                (when-let [sing-i (first (keep-indexed
                                                           (fn [k m]
                                                             (when (or (not= 16 (count m))
                                                                       (< (mabs (mat4-det m)) 1.0e-12))
                                                               k))
                                                           ibms))]
                                  [(diagnostic :semantic source (conj path :inverseBindMatrices)
                                               :singularity :singular-inverse-bind
                                               {:skin si :joint sing-i})]))))))))))))
          (range (count skins)))
        ;; Cross-check: for every skinned mesh node, every JOINTS_0 index < joint-count
        (mapcat
          (fn [ni]
            (let [node (nth nodes ni)
                  si (:skin node)
                  mi (:mesh node)]
              (when (and (nonneg-int? si) (< si (count skins))
                         (nonneg-int? mi) (< mi (count (:meshes document []))))
                (let [jcount (count (get-in skins [si :joints] []))
                      prims (get-in document [:meshes mi :primitives] [])]
                  (mapcat
                    (fn [pi]
                      (let [ji (get-in prims [pi :attributes :JOINTS_0])
                            j-rows (when (and (nonneg-int? ji) (get decoded ji))
                                     (get decoded ji))]
                        (when j-rows
                          (loop [vi 0]
                            (if (< vi (count j-rows))
                              (let [js (nth j-rows vi)
                                    bad-j (some #(when-not (and (nonneg-int? %) (< % jcount)) %) js)]
                                (if (some? bad-j)
                                  [(diagnostic :semantic source [:nodes ni :skin]
                                               :skin-indices :joint-index-out-of-range
                                               {:node ni :mesh mi :primitive pi :vertex vi
                                                :joint-index bad-j :joint-count jcount})]
                                  (recur (inc vi))))
                              [])))))
                    (range (count prims)))))))
          (range node-count))))))


(defn- validate-materials
  [document source]
  (let [mats (:materials document [])
        tex-count (count (:textures document []))
        unit-scalar? (fn [v] (and (finite-number? v) (<= 0.0 (double v) 1.0)))
        nonneg-scalar? (fn [v] (and (finite-number? v) (>= (double v) 0.0)))
        color-vec? (fn [v n]
                     (and (vector? v) (= n (count v)) (every? unit-scalar? v)))]
    (vec
      (mapcat
        (fn [i]
          (let [mat (nth mats i)
                path [:materials i]]
            (if-not (map? mat)
              [(diagnostic :structural source path :material :material-map-required {:material i})]
              (let [raw-pbr (get mat :pbrMetallicRoughness)
                    pbr-valid? (or (nil? raw-pbr) (map? raw-pbr))
                    pbr (if (map? raw-pbr) raw-pbr {})
                    raw-exts (get mat :extensions)
                    exts-valid? (or (nil? raw-exts) (map? raw-exts))
                    exts (if (map? raw-exts) raw-exts {})
                    amode (:alphaMode mat "OPAQUE")
                    check-unit (fn [subpath val reason]
                                 (when-not (unit-scalar? val)
                                   [(diagnostic :semantic source (into path subpath)
                                                :material reason {:material i :value val})]))
                    check-nonneg (fn [subpath val reason]
                                   (when-not (nonneg-scalar? val)
                                     [(diagnostic :semantic source (into path subpath)
                                                  :material reason {:material i :value val})]))
                    check-color (fn [subpath val n reason]
                                  (when-not (color-vec? val n)
                                    [(diagnostic :structural source (into path subpath)
                                                 :finite-values reason {:material i :value val})]))]
                (concat
                  (when (and (contains? mat :pbrMetallicRoughness) (not (map? raw-pbr)))
                    [(diagnostic :structural source (conj path :pbrMetallicRoughness)
                                 :material :invalid-material-pbr {:material i :value raw-pbr})])
                  (when (and (contains? mat :extensions) (not (map? raw-exts)))
                    [(diagnostic :structural source (conj path :extensions)
                                 :material :invalid-material-extensions {:material i :value raw-exts})])
                  (when-not (contains? alpha-mode-map amode)
                    [(diagnostic :semantic source (conj path :alphaMode)
                                 :material :unsupported-alpha-mode {:material i :alphaMode amode})])
                  (when (and pbr-valid? (contains? pbr :baseColorFactor))
                    (check-color [:pbrMetallicRoughness :baseColorFactor]
                                 (:baseColorFactor pbr) 4 :invalid-color-factor))
                  (when (and pbr-valid? (contains? pbr :metallicFactor))
                    (check-unit [:pbrMetallicRoughness :metallicFactor]
                                (:metallicFactor pbr) :invalid-metallic-factor))
                  (when (and pbr-valid? (contains? pbr :roughnessFactor))
                    (check-unit [:pbrMetallicRoughness :roughnessFactor]
                                (:roughnessFactor pbr) :invalid-roughness-factor))
                  (when (contains? mat :alphaCutoff)
                    (check-nonneg [:alphaCutoff] (:alphaCutoff mat) :invalid-alpha-cutoff))
                  (when (contains? mat :emissiveFactor)
                    (check-color [:emissiveFactor] (:emissiveFactor mat) 3 :invalid-emissive-factor))
                  (when (and exts-valid? (contains? exts :KHR_materials_clearcoat))
                    (let [cc (:KHR_materials_clearcoat exts)]
                      (if-not (map? cc)
                        [(diagnostic :structural source (conj path :extensions :KHR_materials_clearcoat)
                                     :material :invalid-clearcoat-factor {:material i :value cc})]
                        (concat
                          (when (contains? cc :clearcoatFactor)
                            (check-unit [:extensions :KHR_materials_clearcoat :clearcoatFactor]
                                        (:clearcoatFactor cc) :invalid-clearcoat-factor))
                          (when (contains? cc :clearcoatRoughnessFactor)
                            (check-unit [:extensions :KHR_materials_clearcoat :clearcoatRoughnessFactor]
                                        (:clearcoatRoughnessFactor cc) :invalid-clearcoat-factor))))))
                  (when (and exts-valid? (contains? exts :KHR_materials_transmission))
                    (let [tr (:KHR_materials_transmission exts)]
                      (if-not (map? tr)
                        [(diagnostic :structural source (conj path :extensions :KHR_materials_transmission)
                                     :material :invalid-transmission-factor {:material i :value tr})]
                        (when (contains? tr :transmissionFactor)
                          (check-unit [:extensions :KHR_materials_transmission :transmissionFactor]
                                      (:transmissionFactor tr) :invalid-transmission-factor)))))
                  (when (and exts-valid? (contains? exts :KHR_materials_sheen))
                    (let [sh (:KHR_materials_sheen exts)]
                      (if-not (map? sh)
                        [(diagnostic :structural source (conj path :extensions :KHR_materials_sheen)
                                     :material :invalid-sheen-factor {:material i :value sh})]
                        (concat
                          (when (contains? sh :sheenRoughnessFactor)
                            (check-unit [:extensions :KHR_materials_sheen :sheenRoughnessFactor]
                                        (:sheenRoughnessFactor sh) :invalid-sheen-factor))
                          (when (contains? sh :sheenColorFactor)
                            (let [scf (:sheenColorFactor sh)]
                              (when-not (or (color-vec? scf 3) (color-vec? scf 4))
                                [(diagnostic :structural source (conj path :extensions :KHR_materials_sheen :sheenColorFactor)
                                             :finite-values :invalid-sheen-factor {:material i :value scf})])))))))
                  (when (and exts-valid? (contains? exts :KHR_materials_emissive_strength))
                    (let [es (:KHR_materials_emissive_strength exts)]
                      (if-not (map? es)
                        [(diagnostic :structural source (conj path :extensions :KHR_materials_emissive_strength)
                                     :material :invalid-emissive-strength {:material i :value es})]
                        (when (contains? es :emissiveStrength)
                          (check-nonneg [:extensions :KHR_materials_emissive_strength :emissiveStrength]
                                        (:emissiveStrength es) :invalid-emissive-strength)))))
                  (when (and exts-valid? (contains? exts :KHR_materials_ior))
                    (let [ior (:KHR_materials_ior exts)]
                      (if-not (map? ior)
                        [(diagnostic :structural source (conj path :extensions :KHR_materials_ior)
                                     :material :invalid-ior {:material i :value ior})]
                        (when (contains? ior :ior)
                          (check-nonneg [:extensions :KHR_materials_ior :ior]
                                        (:ior ior) :invalid-ior)))))
                  (for [[tk tex-ref] (concat
                                       (when pbr-valid?
                                         [[:baseColorTexture (:baseColorTexture pbr)]
                                          [:metallicRoughnessTexture (:metallicRoughnessTexture pbr)]])
                                       [[:normalTexture (:normalTexture mat)]
                                        [:occlusionTexture (:occlusionTexture mat)]
                                        [:emissiveTexture (:emissiveTexture mat)]])
                        :when (some? tex-ref)
                        :let [ti (when (map? tex-ref) (:index tex-ref))]
                        :when (not (and (nonneg-int? ti) (< ti tex-count)))]
                    (diagnostic :structural source (conj path tk)
                                :reference :texture-out-of-range {:material i :texture ti :count tex-count})))))))
        (range (count mats))))))


(def ^:private animation-output-shapes
  "glTF 2.0 allowed accessor shapes per animation channel target path."
  {"translation" {:types #{"VEC3"} :component-types #{5126}}
   "scale" {:types #{"VEC3"} :component-types #{5126}}
   "rotation" {:types #{"VEC4"} :component-types #{5126 5120 5121 5122 5123}}
   "weights" {:types #{"SCALAR"} :component-types #{5126 5120 5121 5122 5123}}})


(defn- validate-animations
  [document decoded source legacy-cubicspline-count?]
  (let [anims (:animations document [])
        nodes (:nodes document [])
        meshes (:meshes document [])
        accessors (:accessors document [])
        node-count (count nodes)
        acc-count (count accessors)]
    (vec
      (mapcat
        (fn [ai]
          (let [anim (nth anims ai)
                samplers (:samplers anim [])
                channels (:channels anim [])
                scount (count samplers)]
            (concat
              (mapcat
                (fn [si]
                  (let [s (nth samplers si)
                        path [:animations ai :samplers si]
                        in-idx (:input s)
                        out-idx (:output s)
                        interp (get s :interpolation "LINEAR")]
                    (concat
                      (when-not (contains? interpolation-map interp)
                        [(diagnostic :semantic source (conj path :interpolation)
                                     :animation :unsupported-interpolation
                                     {:animation ai :sampler si :interpolation interp})])
                      (if-not (and (nonneg-int? in-idx) (< in-idx acc-count))
                        [(diagnostic :structural source (conj path :input)
                                     :reference :accessor-out-of-range {:accessor in-idx :count acc-count})]
                        (check-accessor-shape accessors source (conj path :input)
                                              in-idx #{"SCALAR"} #{5126} :animation-input))
                      (when-not (and (nonneg-int? out-idx) (< out-idx acc-count))
                        [(diagnostic :structural source (conj path :output)
                                     :reference :accessor-out-of-range {:accessor out-idx :count acc-count})])
                      (when (and (get decoded in-idx) (get decoded out-idx))
                        (let [times (mapv first (get decoded in-idx))
                              non-mono (some (fn [k]
                                               (when (>= (double (nth times k)) (double (nth times (inc k))))
                                                 k))
                                             (range (dec (count times))))]
                          (concat
                            (when (empty? times)
                              [(diagnostic :semantic source (conj path :input)
                                           :animation :empty-key-times {:animation ai :sampler si})])
                            (when (some? non-mono)
                              [(diagnostic :semantic source (conj path :input)
                                           :animation :non-monotonic-key-times
                                           {:animation ai :sampler si :key non-mono})])))))))
                (range scount))
              (mapcat
                (fn [ci]
                  (let [ch (nth channels ci)
                        path [:animations ai :channels ci]
                        si (:sampler ch)
                        target (:target ch)
                        tnode (:node target)
                        tpath (:path target)
                        valid-sampler? (and (nonneg-int? si) (< si scount))
                        valid-node? (and (nonneg-int? tnode) (< tnode node-count))
                        valid-path? (contains? channel-path-map tpath)]
                    (concat
                      (when-not valid-sampler?
                        [(diagnostic :structural source (conj path :sampler)
                                     :reference :sampler-out-of-range {:sampler si :count scount})])
                      (when-not valid-node?
                        [(diagnostic :structural source (conj path :target :node)
                                     :reference :node-out-of-range {:node tnode :count node-count})])
                      (when-not valid-path?
                        [(diagnostic :semantic source (conj path :target :path)
                                     :animation :unsupported-channel-path {:path tpath})])
                      (when (and valid-sampler? valid-node? valid-path?)
                        (let [s (nth samplers si)
                              in-idx (:input s)
                              out-idx (:output s)
                              interp (get s :interpolation "LINEAR")
                              {:keys [types component-types]} (get animation-output-shapes tpath)]
                          (concat
                            (check-accessor-shape accessors source (conj path :sampler)
                                                  out-idx types component-types (keyword tpath))
                            (when (and (get decoded in-idx) (get decoded out-idx))
                              (let [kcount (count (get decoded in-idx))
                                    out-acc (nth accessors out-idx)
                                    out-count (if legacy-cubicspline-count?
                                                (count (get decoded out-idx))
                                                (:count out-acc))
                                    mult (if (= "CUBICSPLINE" interp) 3 1)]
                                (if (= "weights" tpath)
                                  (let [mesh-idx (get-in nodes [tnode :mesh])
                                        morph-count (if (and (nonneg-int? mesh-idx) (< mesh-idx (count meshes)))
                                                      (count (get-in meshes [mesh-idx :primitives 0 :targets] []))
                                                      0)
                                        expected (* mult kcount morph-count)]
                                    (cond
                                      (not (pos? morph-count))
                                      [(diagnostic :semantic source (conj path :target)
                                                   :animation :animation-output-count-mismatch
                                                   {:animation ai :channel ci :path tpath
                                                    :node tnode :morph-targets morph-count})]

                                      (not= out-count expected)
                                      [(diagnostic :semantic source (conj path :sampler)
                                                   :animation :animation-output-count-mismatch
                                                   {:animation ai :channel ci :sampler si :path tpath
                                                    :interpolation interp :keys kcount
                                                    :morph-targets morph-count
                                                    :expected expected :observed out-count})]))
                                  (let [expected (* mult kcount)]
                                    (when (not= out-count expected)
                                      [(diagnostic :semantic source (conj path :sampler)
                                                   :animation :animation-output-count-mismatch
                                                   {:animation ai :channel ci :sampler si :path tpath
                                                    :interpolation interp :keys kcount
                                                    :expected expected :observed out-count})])))))))))))
                (range (count channels))))))
        (range (count anims))))))


(defn validate
  "Validate a parsed glTF 2.0 document against a buffer provider.
   Returns a vector of structured diagnostics (empty when valid).
   Options:
     :legacy-cubicspline-count?  when true, allows legacy P3 fixtures whose
                                 CUBICSPLINE output accessor.count records key
                                 count instead of 3 * key count (default false)."
  ([document provider]
   (validate document provider {}))
  ([document provider {:keys [source weight-sum-tolerance bounds-tolerance
                              rotation-unit-tolerance legacy-cubicspline-count?]
                       :or {source :asset/gltf
                            weight-sum-tolerance default-weight-sum-tolerance
                            bounds-tolerance default-bounds-tolerance
                            rotation-unit-tolerance default-rotation-unit-tolerance
                            legacy-cubicspline-count? false}}]
   (if-not (map? document)
     [(diagnostic :structural source [] :document :document-map-required {:value document})]
     (let [version (get-in document [:asset :version])
           version-diags (if (= "2.0" version)
                           []
                           [(diagnostic :structural source [:asset :version]
                                        :gltf-version :unsupported-gltf-version {:version version})])
           bv-diags (validate-buffer-views document source)
           prov (fixture-provider provider)
           accessors (:accessors document [])
           cubic-outs (if legacy-cubicspline-count?
                        (cubic-spline-output-accessors document)
                        #{})
           [decoded acc-diags]
           (reduce (fn [[dec diags] idx]
                     (let [res (decode-accessor-rows document prov source idx (contains? cubic-outs idx))]
                       (if-let [err (:error res)]
                         [dec (conj diags err)]
                         (let [rows (:ok res)
                               b-diags (check-accessor-bounds source idx (nth accessors idx) rows bounds-tolerance)]
                           [(assoc dec idx rows) (into diags b-diags)]))))
                   [{} []]
                   (range (count accessors)))]
       (vec (concat version-diags
                    bv-diags
                    acc-diags
                    (validate-nodes document source rotation-unit-tolerance)
                    (validate-meshes document decoded source weight-sum-tolerance)
                    (validate-skins document decoded source)
                    (validate-materials document source)
                    (validate-animations document decoded source (boolean legacy-cubicspline-count?))))))))


;; =============================================================================
;; Projection to dao.postgraphics prototypes, rigs & tracks
;; =============================================================================

(defn- slug-keyword
  [ns-str raw fallback-prefix idx]
  (let [s (if (and (string? raw) (seq raw))
            (-> raw
                (str/replace #"([a-z0-9])([A-Z])" "$1-$2")
                (str/replace #"[^A-Za-z0-9]+" "-")
                (str/replace #"^-+|-+$" "")
                str/lower-case)
            (str fallback-prefix "-" idx))]
    (if ns-str
      (keyword ns-str s)
      (keyword s))))


(defn- project-material
  ([mat idx]
   (project-material mat idx (slug-keyword "material" (:name mat) "material" idx)))
  ([mat idx material-id]
   (let [pbr (:pbrMetallicRoughness mat {})
         exts (:extensions mat {})
         clearcoat (get-in exts [:KHR_materials_clearcoat :clearcoatFactor])
         transmission (get-in exts [:KHR_materials_transmission :transmissionFactor])
         sheen (get-in exts [:KHR_materials_sheen :sheenRoughnessFactor])
         emissive-factor (:emissiveFactor mat)
         emissive-strength (get-in exts [:KHR_materials_emissive_strength :emissiveStrength])]
     (cond-> {:material/id material-id
              :name (:name mat)
              :model :material/metallic-roughness
              :base-color-factor (mapv double (get pbr :baseColorFactor [1.0 1.0 1.0 1.0]))
              :metallic (double (get pbr :metallicFactor 1.0))
              :roughness (double (get pbr :roughnessFactor 1.0))
              :alpha-mode (get alpha-mode-map (get mat :alphaMode "OPAQUE") :opaque)
              :double-sided? (boolean (get mat :doubleSided false))}
       (get-in pbr [:baseColorTexture :index])
       (assoc :base-color-texture (get-in pbr [:baseColorTexture :index]))
       (get-in pbr [:metallicRoughnessTexture :index])
       (assoc :metallic-roughness-texture (get-in pbr [:metallicRoughnessTexture :index]))
       (contains? mat :alphaCutoff)
       (assoc :alpha-cutoff (double (:alphaCutoff mat)))
       (get-in mat [:normalTexture :index])
       (assoc :normal-texture (get-in mat [:normalTexture :index]))
       (get-in mat [:occlusionTexture :index])
       (assoc :occlusion-texture (get-in mat [:occlusionTexture :index]))
       (some? clearcoat)
       (assoc :clearcoat (double clearcoat))
       (some? transmission)
       (assoc :transmission (double transmission))
       (some? sheen)
       (assoc :sheen (double sheen))
       (some? emissive-factor)
       (assoc :emissive-factor (mapv double emissive-factor))
       (some? emissive-strength)
       (assoc :emissive-strength (double emissive-strength))))))


(defn- project-primitive
  [prim decoded mesh-idx prim-idx]
  (let [attrs (:attributes prim)
        pos-rows (get decoded (:POSITION attrs))
        vcount (count pos-rows)
        sem-attrs (into {}
                        (map (fn [[k ai]]
                               (let [sem (get attribute-semantics k k)
                                     rows (get decoded ai)
                                     vals' (if (= 1 (count (first rows)))
                                             (mapv first rows)
                                             rows)]
                                 [sem vals'])))
                        attrs)
        indices (when-let [ii (:indices prim)]
                  (mapv first (get decoded ii)))
        morph-targets (mapv (fn [t]
                              (into {}
                                    (map (fn [[tk ai]]
                                           [(get attribute-semantics tk tk) (get decoded ai)]))
                                    t))
                            (:targets prim []))]
    (cond-> {:mesh-index mesh-idx
             :primitive-index prim-idx
             :topology :triangles
             :vertex-count vcount
             :triangle-count (if indices (quot (count indices) 3) (quot vcount 3))
             :attributes sem-attrs
             :morph-targets morph-targets}
      indices (assoc :indices indices)
      (contains? prim :material) (assoc :material (:material prim)))))


(defn- unique-slug-ids
  "Assign unique keyword IDs to every item in `items` using `ns-str` and
   `fallback-prefix`. Items with unique slugs keep their human-readable slug;
   any collision is disambiguated until unused."
  [ns-str items fallback-prefix]
  (let [n (count items)
        raw-ids (mapv (fn [i] (slug-keyword ns-str (:name (nth items i)) fallback-prefix i))
                      (range n))
        freqs (frequencies raw-ids)
        used (atom (set (filter #(= 1 (get freqs %)) raw-ids)))
        mk-kw (fn [s] (if ns-str (keyword ns-str s) (keyword s)))]
    (mapv (fn [i]
            (let [base (nth raw-ids i)]
              (if (= 1 (get freqs base))
                base
                (let [c0 (mk-kw (str (name base) "-" i))
                      c1 (mk-kw (str fallback-prefix "-" i))
                      chosen (cond
                               (not (contains? @used c0)) c0
                               (not (contains? @used c1)) c1
                               :else (loop [k 1]
                                       (let [ck (mk-kw (str fallback-prefix "-" i "-" k))]
                                         (if (contains? @used ck)
                                           (recur (inc k))
                                           ck))))]
                  (swap! used conj chosen)
                  chosen))))
          (range n))))


(defn- project-nodes
  [document]
  (let [nodes (:nodes document [])
        parents (node-parents-map nodes)
        node-ids (unique-slug-ids nil nodes "node")]
    (mapv (fn [i]
            (let [n (nth nodes i)]
              (cond-> {:index i
                       :id (nth node-ids i)
                       :name (:name n)
                       :parent (get parents i)
                       :children (vec (:children n []))
                       :translation (mapv double (get n :translation [0.0 0.0 0.0]))
                       :rotation (mapv double (get n :rotation identity-quat))
                       :scale (mapv double (get n :scale [1.0 1.0 1.0]))}
                (:matrix n) (assoc :matrix (mapv double (:matrix n)))
                (contains? n :mesh) (assoc :mesh (:mesh n))
                (contains? n :skin) (assoc :skin (:skin n))
                (:weights n) (assoc :weights (mapv double (:weights n))))))
          (range (count nodes)))))


(defn- project-rig
  ([skin nodes decoded idx]
   (project-rig skin nodes decoded idx (slug-keyword "rig" (:name skin) "rig" idx)))
  ([skin nodes decoded idx rig-id]
   (let [joints (:joints skin)
         joint-set (set joints)
         joint-index (into {} (map-indexed (fn [k j] [j k]) joints))
         rest-pose (into {}
                         (map (fn [j]
                                (let [n (nth nodes j)]
                                  [j {:translation (:translation n)
                                      :rotation (:rotation n)
                                      :scale (:scale n)
                                      :matrix (:matrix n)}])))
                         joints)
         parents (into {}
                       (map (fn [j]
                              (let [p (:parent (nth nodes j))]
                                [j (when (contains? joint-set p) p)])))
                       joints)
         all-parents (into {}
                           (map (fn [n] [(:index n) (:parent n)]))
                           nodes)
         ibms (if-let [ii (:inverseBindMatrices skin)]
                (get decoded ii)
                (vec (repeat (count joints) identity-mat4)))]
     {:rig/id rig-id
      :index idx
      :name (:name skin)
      :skeleton (:skeleton skin)
      :joints (vec joints)
      :joint-index joint-index
      :parents parents
      :all-parents all-parents
      :rest-pose rest-pose
      :inverse-bind ibms})))


(defn- project-track
  ([anim document decoded idx]
   (project-track anim document decoded idx (slug-keyword "animation" (:name anim) "track" idx)))
  ([anim document decoded idx track-id]
   (let [samplers (:samplers anim [])
         channels (:channels anim [])
         proj-channels
         (mapv (fn [ch]
                 (let [s (nth samplers (:sampler ch))
                       interp (get interpolation-map (get s :interpolation "LINEAR") :linear)
                       path (get channel-path-map (get-in ch [:target :path]))
                       target-node (get-in ch [:target :node])
                       times (mapv (comp double first) (get decoded (:input s)))
                       raw-out (get decoded (:output s))
                       kcount (count times)
                       ;; For weights, output accessor may have M scalars per key
                       ;; (where M = morph target count on target node's mesh).
                       target-mesh-idx (get-in document [:nodes target-node :mesh])
                       morph-count (if (and (= :weights path) (some? target-mesh-idx))
                                     (max 1 (count (get-in document [:meshes target-mesh-idx :primitives 0 :targets] [])))
                                     1)
                       raw-count (count raw-out)]
                   (if (= :cubic-spline interp)
                     (if (and (= :weights path) (= raw-count (* 3 kcount morph-count)))
                       (let [grouped (vec (partition (* 3 morph-count) (mapv first raw-out)))]
                         {:target-node target-node
                          :path path
                          :interpolation interp
                          :times times
                          :in-tangents (mapv #(vec (take morph-count %)) grouped)
                          :values (mapv #(vec (take morph-count (drop morph-count %))) grouped)
                          :out-tangents (mapv #(vec (drop (* 2 morph-count) %)) grouped)})
                       (let [grouped (vec (partition 3 raw-out))]
                         {:target-node target-node
                          :path path
                          :interpolation interp
                          :times times
                          :in-tangents (mapv #(nth % 0) grouped)
                          :values (mapv #(nth % 1) grouped)
                          :out-tangents (mapv #(nth % 2) grouped)}))
                     (let [values (if (and (= :weights path) (= raw-count (* kcount morph-count)))
                                    (mapv vec (partition morph-count (mapv first raw-out)))
                                    raw-out)]
                       {:target-node target-node
                        :path path
                        :interpolation interp
                        :times times
                        :values values}))))
               channels)
         duration (reduce max 0.0 (mapcat :times proj-channels))]
     {:track/id track-id
      :index idx
      :name (:name anim)
      :duration duration
      :channels proj-channels})))


(defn- project-world-prototype
  [source nodes prototypes materials rigs]
  (let [instances
        (vec
          (keep (fn [node]
                  (when (some? (:mesh node))
                    (let [proto (nth prototypes (:mesh node))
                          prim (first (:primitives proto))
                          mat (when (some? (:material prim))
                                (nth materials (:material prim)))
                          rig (when (some? (:skin node))
                                (nth rigs (:skin node)))]
                      (cond-> {:id (:id node)
                               :op/kind :scene/instance
                               :prototype (:mesh/id proto)
                               :node-index (:index node)}
                        rig (assoc :skin {:skeleton (:rig/id rig)
                                          :joints (mapv #(:id (nth nodes %)) (:joints rig))})
                        (seq (:morph-targets prim))
                        (assoc :morphs (mapv (fn [mi]
                                               {:target mi
                                                :weight (double (get (or (:weights node) (:weights proto)) mi 0.0))})
                                             (range (count (:morph-targets prim)))))
                        mat (assoc :material (dissoc mat :material/id :name))))))
                nodes))]
    {:dao.postgraphics/world (keyword "root" (name source))
     :frame 0
     :roots [{:id :scene
              :op/kind :scene/group
              :units :metres
              :children instances}]
     :source source}))


(defn admit
  "Validate and admit a parsed glTF 2.0 document with a fixture buffer provider.
   Returns {:status :ok :asset ...} on success or {:status :refused :reason ... :diagnostics [...]}
   on any admission failure."
  ([document provider]
   (admit document provider {}))
  ([document provider opts]
   (let [source (get opts :source :asset/gltf)
         diags (validate document provider opts)]
     (if (seq diags)
       {:status :refused
        :reason (:reason (first diags))
        :diagnostics diags}
       (let [prov (fixture-provider provider)
             accessors (:accessors document [])
             legacy-cubic? (boolean (get opts :legacy-cubicspline-count? false))
             cubic-outs (if legacy-cubic?
                          (cubic-spline-output-accessors document)
                          #{})
             decoded (into {}
                           (map (fn [i]
                                  [i (:ok (decode-accessor-rows document prov source i (contains? cubic-outs i)))]))
                           (range (count accessors)))
             nodes (project-nodes document)
             raw-mats (:materials document [])
             mat-ids (unique-slug-ids "material" raw-mats "material")
             materials (mapv (fn [i] (project-material (nth raw-mats i) i (nth mat-ids i)))
                             (range (count raw-mats)))
             raw-meshes (:meshes document [])
             mesh-ids (unique-slug-ids "mesh" raw-meshes "mesh")
             prototypes (mapv (fn [mi]
                                (let [m (nth raw-meshes mi)]
                                  (cond-> {:mesh/id (nth mesh-ids mi)
                                           :index mi
                                           :name (:name m)
                                           :primitives (mapv (fn [pi]
                                                               (project-primitive (nth (:primitives m) pi)
                                                                                  decoded mi pi))
                                                             (range (count (:primitives m))))}
                                    (:weights m) (assoc :weights (mapv double (:weights m))))))
                              (range (count raw-meshes)))
             raw-skins (:skins document [])
             rig-ids (unique-slug-ids "rig" raw-skins "rig")
             rigs (mapv (fn [si] (project-rig (nth raw-skins si) nodes decoded si (nth rig-ids si)))
                        (range (count raw-skins)))
             raw-anims (:animations document [])
             track-ids (unique-slug-ids "animation" raw-anims "track")
             tracks (mapv (fn [ai] (project-track (nth raw-anims ai) document decoded ai (nth track-ids ai)))
                          (range (count raw-anims)))
             scenes (mapv (fn [sc] {:name (:name sc) :nodes (vec (:nodes sc []))})
                          (:scenes document []))
             world-proto (project-world-prototype source nodes prototypes materials rigs)]
         {:status :ok
          :asset {:source source
                  :nodes nodes
                  :materials materials
                  :prototypes prototypes
                  :rigs rigs
                  :tracks tracks
                  :scenes scenes
                  :default-scene (get document :scene 0)
                  :world-prototype world-proto}})))))


(defn admit!
  "Admit a glTF document, returning the admitted :asset or throwing a typed
   ex-info with :dao.gltf/refusal and :diagnostics."
  ([document provider]
   (admit! document provider {}))
  ([document provider opts]
   (let [res (admit document provider opts)]
     (if (= :ok (:status res))
       (:asset res)
       (throw (ex-info (str "dao.gltf refused: " (name (:reason res)))
                       {:dao.gltf/refusal (:reason res)
                        :dao.postgraphics/refusal (:reason res)
                        :diagnostics (:diagnostics res)}))))))


;; =============================================================================
;; Deterministic track sampling, joint accumulation & morph-before-skinning
;; =============================================================================

(defn sample-channel
  "Deterministically sample an animation channel at time t (seconds).
   - STEP holds the previous key.
   - LINEAR uses lerp for translation/scale/weights and shortest-arc slerp for rotation.
   - CUBICSPLINE uses cubic Hermite with per-second tangents scaled by dt.
   - Times before the first key or after the last key clamp to the end key."
  [{:keys [path interpolation times values in-tangents out-tangents]} t]
  (let [td (double t)
        n (count times)
        i (loop [i 0]
            (if (and (< (inc i) n) (<= (double (nth times (inc i))) td))
              (recur (inc i))
              i))]
    (cond
      (<= td (double (nth times 0))) (nth values 0)
      (or (= :step interpolation) (>= i (dec n))) (nth values i)
      :else (let [t0 (double (nth times i))
                  dt (- (double (nth times (inc i))) t0)
                  u (if (zero? dt) 0.0 (/ (- td t0) dt))]
              (case interpolation
                :linear (if (= :rotation path)
                          (slerp (nth values i) (nth values (inc i)) u)
                          (vlerp (nth values i) (nth values (inc i)) u))
                :cubic-spline (let [res (hermite (nth values i)
                                                 (mapv #(* (double %) dt) (nth out-tangents i))
                                                 (nth values (inc i))
                                                 (mapv #(* (double %) dt) (nth in-tangents (inc i)))
                                                 u)]
                                (if (= :rotation path)
                                  (quat-normalize res)
                                  res)))))))


(defn find-track
  "Resolve a track by keyword :track/id, string :name, integer index, or map."
  [asset track-ref]
  (cond
    (nil? track-ref) nil
    (map? track-ref) track-ref
    (integer? track-ref) (nth (:tracks asset) track-ref nil)
    (keyword? track-ref) (first (filter #(= track-ref (:track/id %)) (:tracks asset)))
    (string? track-ref) (first (filter #(= track-ref (:name %)) (:tracks asset)))
    :else nil))


(defn sample-pose
  "Sample a track onto the asset's rest pose at time t (seconds).
   Returns {:nodes {node-idx {:translation :rotation :scale :matrix}}
            :weights {node-idx [w0 ...]}}."
  [asset track-ref t]
  (let [base-nodes (into {}
                         (map (fn [n]
                                [(:index n) {:translation (:translation n)
                                             :rotation (:rotation n)
                                             :scale (:scale n)
                                             :matrix (:matrix n)}]))
                         (:nodes asset))
        prototypes (:prototypes asset)
        base-weights (into {}
                           (keep (fn [n]
                                   (let [mesh-w (when (some? (:mesh n))
                                                  (:weights (nth prototypes (:mesh n) nil)))
                                         w (or (:weights n) mesh-w)]
                                     (when w
                                       [(:index n) w]))))
                           (:nodes asset))
        track (find-track asset track-ref)]
    (if-not track
      {:nodes base-nodes :weights base-weights}
      (reduce (fn [acc ch]
                (let [v (sample-channel ch t)
                      nid (:target-node ch)
                      p (:path ch)]
                  (if (= :weights p)
                    (assoc-in acc [:weights nid] (if (vector? v) v [v]))
                    (assoc-in acc [:nodes nid p] v))))
              {:nodes base-nodes :weights base-weights}
              (:channels track)))))


(defn accumulate-node-transforms
  "Accumulate global transforms for every node in parent order, preserving
   all intervening non-joint ancestors. Returns {node-index mat4}."
  [nodes pose]
  (let [node-poses (:nodes pose)
        parents (into {} (map (fn [n] [(:index n) (:parent n)]) nodes))
        local-mat (fn [idx]
                    (let [{:keys [translation rotation scale matrix]} (get node-poses idx)]
                      (or matrix
                          (trs->mat4 (or translation [0.0 0.0 0.0])
                                     (or rotation identity-quat)
                                     (or scale [1.0 1.0 1.0])))))
        resolve-node (fn resolve-node
                       [cache idx]
                       (if (contains? cache idx)
                         cache
                         (let [p (get parents idx)
                               cache' (if (some? p) (resolve-node cache p) cache)
                               local (local-mat idx)
                               world (if (some? p)
                                       (mat4-mul (get cache' p) local)
                                       local)]
                           (assoc cache' idx world))))]
    (reduce resolve-node {} (map :index nodes))))


(defn accumulate-joints
  "Accumulate global joint matrices in parent order (v11 §3.2), preserving
   any intervening non-joint ancestor transforms.
   Returns a map {joint-node-index mat4} for every joint in rig."
  [rig pose]
  (let [node-poses (:nodes pose)
        parents (or (:all-parents rig) (:parents rig))
        local-mat (fn [idx]
                    (let [{:keys [translation rotation scale matrix]} (get node-poses idx)]
                      (or matrix
                          (trs->mat4 (or translation [0.0 0.0 0.0])
                                     (or rotation identity-quat)
                                     (or scale [1.0 1.0 1.0])))))
        resolve-node (fn resolve-node
                       [cache idx]
                       (if (contains? cache idx)
                         cache
                         (let [p (get parents idx)
                               cache' (if (some? p) (resolve-node cache p) cache)
                               local (local-mat idx)
                               world (if (some? p)
                                       (mat4-mul (get cache' p) local)
                                       local)]
                           (assoc cache' idx world))))
        all-globals (reduce resolve-node {} (:joints rig))]
    (select-keys all-globals (:joints rig))))


(defn skin-matrices
  "Compute posed-joint * inverse-bind for each joint in rig order.
   Returns a vector of column-major 16-vec matrices aligned with (:joints rig)."
  [rig pose]
  (let [globals (accumulate-joints rig pose)]
    (mapv (fn [j ibm] (mat4-mul (get globals j) ibm))
          (:joints rig)
          (:inverse-bind rig))))


(defn apply-morphs
  "Apply morph target position deltas to base positions BEFORE skinning (v11 §3.2).
   morph-targets is a vector of {:position [[dx dy dz] ...]} maps;
   weights is a vector of scalar morph weights."
  [positions morph-targets weights]
  (if (or (empty? morph-targets) (every? zero? weights))
    positions
    (let [active (keep-indexed (fn [k mt]
                                 (let [w (double (get weights k 0.0))]
                                   (when (and (not (zero? w)) (:position mt))
                                     [(:position mt) w])))
                               morph-targets)]
      (if (empty? active)
        positions
        (mapv (fn [i]
                (reduce (fn [p [deltas w]]
                          (vec3-add p (vec3-scale (nth deltas i) w)))
                        (nth positions i)
                        active))
              (range (count positions)))))))


(defn skin-primitive
  "Evaluate a primitive's posed positions and normals:
   1. Apply morph deltas to base positions (morphs before skinning, v11 §3.2).
   2. Apply weighted sum of skin-mats[j] * morphed-pos (if skinned).
   3. Transform normals by weighted sum of inverse-transpose(skin-mats[j]) * normal,
      then renormalize.
   Options:
     :round-f32?  when true, round output position and normal components to binary32."
  ([primitive skin-mats morph-weights]
   (skin-primitive primitive skin-mats morph-weights {}))
  ([primitive skin-mats morph-weights {:keys [round-f32?] :or {round-f32? false}}]
   (let [attrs (:attributes primitive)
         base-pos (:position attrs)
         base-nrm (:normal attrs)
         joints-attr (:skin/indices attrs)
         weights-attr (:skin/weights attrs)
         morphed-pos (apply-morphs base-pos (:morph-targets primitive) morph-weights)
         skinned? (and (seq skin-mats) joints-attr weights-attr)
         r32 (if round-f32? #(mapv round-f32 %) identity)]
     (mapv (fn [i]
             (let [p (nth morphed-pos i)
                   n (when base-nrm (nth base-nrm i))]
               (if skinned?
                 (let [js (nth joints-attr i)
                       ws (nth weights-attr i)
                       posed-p (reduce (fn [acc k]
                                         (let [w (double (nth ws k))]
                                           (if (zero? w)
                                             acc
                                             (vec3-add acc
                                                       (vec3-scale (mat4-point (nth skin-mats (nth js k)) p)
                                                                   w)))))
                                       [0.0 0.0 0.0]
                                       (range (count js)))
                       posed-n (when n
                                 (vec3-unit
                                   (reduce (fn [acc k]
                                             (let [w (double (nth ws k))]
                                               (if (zero? w)
                                                 acc
                                                 (vec3-add acc
                                                           (vec3-scale (mat4-normal (nth skin-mats (nth js k)) n)
                                                                       w)))))
                                           [0.0 0.0 0.0]
                                           (range (count js)))))]
                   (cond-> {:position (r32 posed-p)}
                     posed-n (assoc :normal (r32 posed-n))))
                 (cond-> {:position (r32 p)}
                   n (assoc :normal (r32 (vec3-unit n)))))))
           (range (count base-pos))))))


(defn evaluate
  "Deterministic CPU reference evaluation of an admitted glTF asset for a track
   at a named tick/time (v11 §3.2).
   opts:
     :tick       integer animation tick (time = tick / hz)
     :hz         animation clock frequency in Hz (default 16)
     :time       explicit time in seconds (overrides :tick / :hz if supplied)
     :round-f32? round posed vertices to binary32 (default false)"
  [asset track-ref {:keys [tick hz time round-f32?] :or {tick 0 hz 16 round-f32? false}}]
  (let [t (double (if (some? time) time (/ (double tick) (double hz))))
        pose (sample-pose asset track-ref t)
        node-transforms (accumulate-node-transforms (:nodes asset) pose)
        rig-mats (mapv (fn [rig] (skin-matrices rig pose)) (:rigs asset))
        prim-results
        (into {}
              (keep (fn [node]
                      (when (some? (:mesh node))
                        (let [proto (nth (:prototypes asset) (:mesh node))
                              smats (when (some? (:skin node))
                                      (nth rig-mats (:skin node)))
                              mw (get-in pose [:weights (:index node)]
                                         (or (:weights node) (:weights proto) []))
                              eval-prims (mapv (fn [prim]
                                                 {:primitive-index (:primitive-index prim)
                                                  :material (:material prim)
                                                  :vertices (skin-primitive prim smats mw {:round-f32? round-f32?})})
                                               (:primitives proto))]
                          [(:index node)
                           {:node-index (:index node)
                            :node-id (:id node)
                            :mesh-id (:mesh/id proto)
                            :transform (get node-transforms (:index node) identity-mat4)
                            :morph-weights mw
                            :primitives eval-prims
                            :vertices (:vertices (first eval-prims))}]))))
              (:nodes asset))]
    {:tick tick
     :time t
     :pose pose
     :node-transforms node-transforms
     :skin-matrices rig-mats
     :primitives prim-results}))
