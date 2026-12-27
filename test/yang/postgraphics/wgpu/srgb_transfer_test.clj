(ns yang.postgraphics.wgpu.srgb-transfer-test
  "The bound proof of the shared sRGB transfer and the binary32 execution of
  its emitted text (dao.postgraphics.v11.md §9: a bounded-error polynomial hi
  branch, at most 2^-17 absolute, never WGSL pow).

  The proof is independent of tools/srgb_minimax.clj, which finds the series:
  it works in integers only and runs on the tables that ship. For each
  direction the error e is the emitted polynomial P against the exact hi
  branch F. Its greatest absolute value on [threshold, 1] is attained at an
  end of the interval or where the slope e' vanishes. The slope has at most n
  zeros on (0, infinity) for a series of degree n: x^(7/12) times e' has the
  derivative x^(-5/12) B(x) for encode and (x + 0.055)^(-7/5) B(x) for
  decode, B a polynomial of degree below n, so between two zeros of e' lies a
  zero of B. A scan that isolates n zeros of e' therefore isolates them all; fewer
  refuses the proof.

  A binary64 scan locates the cells that hold the zeros; exact signs at
  their ends confirm them, and exact bisection narrows each to an interval
  whose width contributes a negligible allowance under a Lipschitz bound on
  e'. F is enclosed there by a certified integer root. The greatest error
  follows as exact fractions against 2^-17. Binary64 arithmetic locates; it
  never decides."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [yang.postgraphics.wgpu.shaders.cascades :as cascades]
            [yang.postgraphics.wgpu.shaders.media :as media]
            [yang.postgraphics.wgpu.shaders.mesh :as mesh]
            [yang.postgraphics.wgpu.shaders.mesh-unlit :as unlit]
            [yang.postgraphics.wgpu.shaders.post :as post]
            [yang.postgraphics.wgpu.shaders.source :as source]
            [yang.postgraphics.wgpu.shaders.draw2d :as ui])
  (:import [java.math BigDecimal BigInteger MathContext RoundingMode]))


(set! *warn-on-reflection* true)


(def ^:private bound
  "2^-17 as an integer over an integer."
  [1N 131072N])


(def ^:private branches
  [{:name "encode" :table source/srgb-encode-series
    :threshold [31308N 10000000N]
    :centre source/srgb-encode-centre :scale source/srgb-encode-scale
    :hi "srgb_encode_hi"}
   {:name "decode" :table source/srgb-decode-series
    :threshold [4045N 100000N]
    :centre source/srgb-decode-centre :scale source/srgb-decode-scale
    :hi "srgb_decode_hi"}])


;; Fractions: an integer over a positive integer

(defn- power
  "x^k for a non-negative exponent."
  [x k]
  (.pow ^BigInteger (biginteger x) (int k)))


(defn- quotient
  "The integer quotient of two integers."
  [x y]
  (.divide ^BigInteger (biginteger x) ^BigInteger (biginteger y)))


(defn- compare-to
  "The sign of x - y."
  [x y]
  (.compareTo ^BigInteger (biginteger x) ^BigInteger (biginteger y)))


(defn- absolute
  [x]
  (.abs ^BigInteger (biginteger x)))


(defn- bits
  "The number of bits in an integer."
  [x]
  (.bitLength ^BigInteger (biginteger x)))


(defn- plus
  [[a b] [c d]]
  [(+ (* a d) (* c b)) (* b d)])


(defn- minus
  [[a b] [c d]]
  [(- (* a d) (* c b)) (* b d)])


(defn- times
  [[a b] [c d]]
  [(* a c) (* b d)])


(defn- halved
  [[a b]]
  [a (* 2N b)])


(defn- at-most
  "Whether a/b is at most c/d."
  [[a b] [c d]]
  (<= (* a d) (* c b)))


(defn- magnitude
  "The absolute value of a fraction."
  [[a b]]
  [(absolute a) b])


(defn- lowest-terms
  "The same fraction with no common factor, which keeps the integers small."
  [[a b]]
  (let [common (.gcd ^BigInteger (biginteger a) ^BigInteger (biginteger b))]
    (if (.equals common BigInteger/ONE)
      [a b]
      [(quotient a common) (quotient b common)])))


(defn- pow2
  [n]
  (.shiftLeft BigInteger/ONE (int n)))


(defn- dyadic
  "m * 2^e as a fraction."
  [m e]
  (if (neg? e)
    [m (pow2 (- e))]
    [(* m (pow2 e)) BigInteger/ONE]))


;; Exactly binary values as a mantissa and a power of two

(defn- float-parts
  [v]
  (let [bits (Float/floatToIntBits (float v))
        sign (if (zero? (bit-and bits 0x80000000)) 1 -1)
        exponent (bit-shift-right (bit-and bits 0x7f800000) 23)
        fraction (bit-and bits 0x7fffff)]
    (if (zero? exponent)
      [(biginteger (* sign fraction)) -149]
      [(biginteger (* sign (bit-or fraction 0x800000))) (- exponent 150)])))


(defn- double-parts
  [^double v]
  (let [bits (Double/doubleToLongBits v)
        sign (if (zero? (bit-and bits -0x8000000000000000)) 1 -1)
        exponent (bit-shift-right (bit-and bits 0x7ff0000000000000) 52)
        fraction (bit-and bits 0xfffffffffffff)]
    (if (zero? exponent)
      [(biginteger (* sign fraction)) -1074]
      [(biginteger (* sign (bit-or fraction 0x10000000000000))) (- exponent 1075)])))


(defn- fraction
  "A positive binary64 value as a fraction."
  [^double x]
  (let [[m e] (double-parts x)]
    (dyadic m e)))


;; The polynomial and the curve, exactly

(defn- prepare
  "What the proof needs of one direction, read from the tables that ship."
  [{:keys [name table centre scale threshold hi]}]
  (let [doubles (mapv #(Double/parseDouble ^String %) table)
        centre-float (Float/parseFloat centre)
        scale-float (Float/parseFloat scale)]
    {:name name
     :hi hi
     :series doubles
     :coefficients (mapv (fn [^double c] (float-parts (float c))) doubles)
     :n (dec (count doubles))
     :centre-float centre-float
     :scale-float scale-float
     :centre (apply dyadic (float-parts centre-float))
     :scale (apply dyadic (float-parts scale-float))
     :threshold threshold
     :threshold-double (/ (double (threshold 0)) (double (threshold 1)))}))


(defn- chebyshev-numerators
  "N_k and V_k, k to n, with T_k(z) = N_k / D^k and U_k(z) = V_k / D^k for
  z = Z / D: the three-term recurrences of both kinds, in integers."
  [^BigInteger z ^BigInteger d n]
  (loop [k 1
         t-previous BigInteger/ONE
         t z
         u-previous BigInteger/ONE
         u (* 2N z)
         t-values [BigInteger/ONE z]
         u-values [BigInteger/ONE u]]
    (if (= k n)
      [t-values u-values]
      (let [d2 (* d d)
            t-next (- (* 2N z t) (* d2 t-previous))
            u-next (- (* 2N z u) (* d2 u-previous))]
        (recur (inc k) t t-next u u-next (conj t-values t-next) (conj u-values u-next))))))


(defn- series-fraction
  "The sum over k of c_k N_k / D^k as a fraction; every c_k is a mantissa and
  a power of two."
  [coefficients numerators ^BigInteger d]
  (let [n (dec (count coefficients))
        lowest (apply min (map second coefficients))
        total (reduce (fn [total k]
                        (let [[c p] (coefficients k)]
                          (+ total (* c (numerators k) (power d (- n k)) (pow2 (- p lowest))))))
                      BigInteger/ZERO (range (inc n)))]
    (if (pos? lowest)
      [(* total (pow2 lowest)) (power d n)]
      [total (* (power d n) (pow2 (- lowest)))])))


(defn- root-below
  "The greatest integer whose k-th power is at most n: Newton's method from a
  first guess that is too large, then adjustment by exact comparison."
  [n k]
  (let [factor (biginteger (dec k))
        divisor (biginteger k)
        settle (fn settle
                 [y]
                 (let [next (quotient (+ (* factor y) (quotient n (power y (dec k)))) divisor)]
                   (if (neg? (compare-to next y))
                     (settle next)
                     y)))
        adjust (fn adjust
                 [y]
                 (cond
                   (pos? (compare-to (power y k) n))
                   (recur (dec y))

                   (<= (compare-to (power (inc y) k) n) 0)
                   (recur (inc y))

                   :else y))]
    (adjust (settle (pow2 (inc (quot (bits n) k)))))))


(defn- margin
  "The power of two that lifts a root enclosure of width 1 / denominator to
  a width below 2^-79."
  [denominator]
  (max 0 (- 80 (bits denominator))))


(defn- at
  "At x = nx/dx: P(x), P'(x) and an enclosure [low high denominator] of the
  exact hi branch F(x), all exact."
  [{:keys [name coefficients n centre scale]} [nx dx :as x]]
  (let [[z d] (lowest-terms (times (minus x centre) scale))
        [t-values u-values] (chebyshev-numerators z d n)
        slopes (into [BigInteger/ZERO]
                     (map (fn [k] (* k (u-values (dec k)) d)) (range 1 (inc n))))]
    [(series-fraction coefficients t-values d)
     (times (series-fraction coefficients slopes d) scale)
     (if (= "encode" name)
       ;; 1.055 x^(5/12) - 0.055: x^(5/12) is the twelfth root of x^5, as
       ;; (x^5 2^(12m))^(1/12) over dx 2^m: an enclosure narrower than
       ;; 2^-79, since the root is known to within one.
       (let [m (margin dx)
             base (* dx (pow2 m))
             r (root-below (* (power nx 5) (power dx 7) (pow2 (* 12 m))) 12)]
         [(- (* 211N r) (* 11N base))
          (- (* 211N (inc r)) (* 11N base))
          (* 200N base)])
       ;; ((x + 0.055) / 1.055)^(12/5): the fifth root of a twelfth power, as
       ;; ((200x + 11)^(12) (211 dx 2^m)^3 2^(12m))^(1/5) over (211 dx 2^m)^3.
       (let [shifted (+ (* 200N nx) (* 11N dx))
             m (margin (* 211N dx))
             base (* 211N dx (pow2 m))
             cube (power base 3)
             r (root-below (* (power shifted 12) cube (pow2 (* 12 m))) 5)]
         [r (inc r) cube]))]))


(defn- rising?
  "The exact sign of e' at x = nx/dx where P' is a/b. P' is compared with the
  slope of F through powers that remove the roots: 480 P' x^(7/12) against
  211 for encode, since (211/200)(5/12) = 211/480; P'^5 against
  (96000/44521)^5 (200/211)^2 (x + 0.055)^7 for decode."
  [name [a b] nx dx]
  (if (not (pos? a))
    -1
    (if (= "encode" name)
      (compare-to (* (power (* 480N a) 12) (power nx 7) (power dx 5))
                  (power (* 211N b dx) 12))
      (let [nu (+ (* 200N nx) (* 11N dx))
            du (* 200N dx)]
        (compare-to (* (power a 5) (power 44521N 5) (power 211N 2) (power du 7))
                    (* (power 96000N 5) (power 200N 2) (power nu 7) (power b 5)))))))


(defn- deviation
  "An exact upper bound on |P - F| at a point: the larger of the distances
  from P to the two ends of the enclosure of F."
  [[pn pd] [low high fd]]
  [(max (absolute (- (* pn fd) (* low pd))) (absolute (- (* pn fd) (* high pd))))
   (* pd fd)])


;; Binary64: to locate, never to decide

(defn- curve-double
  [name ^double x]
  (if (= "encode" name)
    (- (* 1.055 (Math/pow x (/ 5.0 12.0))) 0.055)
    (Math/pow (/ (+ x 0.055) 1.055) (/ 12.0 5.0))))


(defn- curve-slope-double
  [name ^double x]
  (if (= "encode" name)
    (* (/ 211.0 480.0) (Math/pow x (- (/ 7.0 12.0))))
    (/ (* (/ 12.0 5.0) (Math/pow (/ (+ x 0.055) 1.055) (/ 7.0 5.0))) 1.055)))


(defn- slope-double
  "e'(x) in binary64: the series differentiated through U_k(z), against the
  slope of F."
  [{:keys [name series scale-float centre-float]} ^double x]
  (let [z (* (- x (double centre-float)) (double scale-float))
        w (* 2.0 z)
        n (dec (count series))
        derivative (loop [k 1, u-previous 1.0, u (* 2.0 z), total 0.0]
                     (if (> k n)
                       total
                       (recur (inc k) u (- (* w u) u-previous)
                              (+ total (* (series k) k u-previous)))))]
    (- (* (double scale-float) derivative) (curve-slope-double name x))))


(defn- direction
  [x]
  (cond (neg? x) -1 (pos? x) 1 :else 0))


(defn- sign-at-fraction
  "The exact sign of e' at x = nx/dx."
  [branch [nx dx]]
  (rising? (:name branch) ((at branch [nx dx]) 1) nx dx))


(defn- sign-at
  "The exact sign of e' at a binary64 x."
  [branch ^double x]
  (sign-at-fraction branch (fraction x)))


(def ^:private negligible
  "2^-37: the allowance for the width of a bracket this small is a quarter of
  a millionth of the bound."
  [1N 137438953472N])


(defn- bracket
  "[low high k] for two binary64 values: low * 2^-k below high * 2^-k."
  [^double low ^double high]
  (let [[nl dl] (fraction low)
        [nh dh] (fraction high)
        kl (dec (bits dl))
        kh (dec (bits dh))
        k (max kl kh)]
    [(* nl (pow2 (- k kl))) (* nh (pow2 (- k kh))) k]))


(defn- isolate
  "Narrow the bracket of a zero of e' by bisection, each midpoint decided in
  exact arithmetic, until the allowance for its width is negligible. The
  bracket stays [low high k], so its integers grow by one bit a step."
  [branch slope-bound [low high k :as bracket] sign-low]
  (if (at-most (halved (times slope-bound [(- high low) (pow2 k)])) negligible)
    bracket
    (let [middle [(+ low high) (pow2 (inc k))]
          sign-middle (sign-at-fraction branch middle)]
      (if (= sign-middle sign-low)
        (recur branch slope-bound [(+ low high) (* 2N high) (inc k)] sign-middle)
        (recur branch slope-bound [(* 2N low) (+ low high) (inc k)] sign-low)))))


(def ^:private near-unit
  "1 + 2^-20, as a fraction: how far z may leave [-1, 1] at the ends of the
  interval once centre and scale are rounded to binary32."
  [1048577N 1048576N])


(defn- lipschitz
  "An exact bound on |e'| over the interval. The slope of P is at most scale
  times the sum of |c_k| k |U_(k-1)(z)|. For z within 2^-20 of [-1, 1],
  |U_j(z)| is at most (j + 1) e^(j t) with t = acosh(1 + 2^-20), which is below
  2^-9.5, so e^(j t) is below 1.14 for j below 60: three halves cover it. That
  premise is checked here at both ends of the interval, z being monotone in x.
  The slope of F is below 13 for encode, its greatest at the threshold, and
  below 12/5 for decode, where it grows to (12/5) (200/211) at x = 1."
  [{:keys [coefficients scale name centre threshold]}]
  (let [_ (doseq [x [threshold [1N 1N]]
                  :let [z (times (minus x centre) scale)]]
            (when-not (at-most (magnitude z) near-unit)
              (throw (ex-info "z leaves [-1, 1] by more than 2^-20: the bound on |U_j(z)| does not hold"
                              {:name name :at x :z z}))))
        lowest (apply min (map second coefficients))
        squares (reduce-kv (fn [total k [c p]]
                             (+ total (* (abs c) (power (BigInteger/valueOf (long k)) 2)
                                         (pow2 (- p lowest)))))
                           BigInteger/ZERO coefficients)
        of-series (if (pos? lowest)
                    [(* squares (pow2 lowest)) BigInteger/ONE]
                    [squares (pow2 (- lowest))])
        [numerator denominator] (times of-series scale)]
    (plus [(* 3N numerator) (* 2N denominator)]
          (if (= "encode" name) [13N 1N] [12N 5N]))))


(defn- prove
  "Every upper bound on |e| over [threshold, 1] as exact fractions: at both
  ends of the interval, and over each isolating interval of a zero of e'
  with its allowance for the width of that interval."
  [{:keys [name n threshold threshold-double] :as branch}]
  (let [scan 1048576
        step (/ (- 1.0 threshold-double) scan)
        point (fn [i] (if (= i scan) 1.0 (+ threshold-double (* step (double i)))))
        signs (mapv (fn [i] (direction (slope-double branch (point i)))) (range (inc scan)))
        cells (into []
                    (comp (filter (fn [i] (not= (signs i) (signs (inc i)))))
                          (map (fn [i] [(point i) (point (inc i))])))
                    (range scan))
        brackets (keep (fn [[^double low ^double high]]
                         (let [sign-low (sign-at branch low)
                               sign-high (sign-at branch high)]
                           (when (not= sign-low sign-high) [low high])))
                       cells)]
    (when-not (= n (count brackets))
      (throw (ex-info "The scan did not isolate every zero of the error's slope"
                      {:name name :degree n :isolated (count brackets) :cells (count cells)})))
    (let [slope-bound (lipschitz branch)
          over (fn [[^double low ^double high]]
                 (let [[low high k] (isolate branch slope-bound (bracket low high) (sign-at branch low))
                       middle [(+ low high) (pow2 (inc k))]
                       [polynomial _ curve] (at branch middle)]
                   (plus (deviation polynomial curve)
                         (halved (times slope-bound [(- high low) (pow2 k)])))))
          ends (mapv (fn [x] (deviation ((at branch x) 0) ((at branch x) 2)))
                     [threshold [1N 1N]])]
      (into ends (map over) brackets))))


;; Binary32: the emitted text as a shader executes it

(def ^:private step-pattern
  "One written-out step of Clenshaw's recurrence."
  #"    let b(\d+) = vec3<f32>\((-?[0-9.eE+-]+)\)(?: \+ w \* b(\d+)(?: - b(\d+))?)?;\n")


(def ^:private return-pattern
  #"    return vec3<f32>\((-?[0-9.eE+-]+)\) \+ z \* b1 - b2;\n")


(def ^:private map-pattern
  "The z of one piecewise curve."
  #"    let z = \(c - vec3<f32>\((-?[0-9.eE+-]+)\)\) \* vec3<f32>\((-?[0-9.eE+-]+)\);\n")


(defn- body
  "The text of one function of the shared transfer functions, after marker."
  [marker]
  (let [text source/srgb-functions
        start (str/index-of text marker)]
    (when-not start
      (throw (ex-info "The shared text lacks a function" {:marker marker})))
    (subs text (+ start (count marker))
          (str/index-of text "}\n" (+ start (count marker))))))


(defn- emitted
  "One hi branch as a shader receives it: its steps [k c above below] with
  the highest k first, its constant term, and the centre and scale of the
  curve over it."
  [branch]
  (let [encode? (= "encode" (:name branch))
        series-text (body (str "fn " (:hi branch) "(z: vec3<f32>) -> vec3<f32> {\n"
                               "    let w = 2.0 * z;\n"))
        curve-text (body (str "fn " (if encode? "srgb_encode" "srgb_decode")
                              "(rgb: vec3<f32>) -> vec3<f32> {\n"
                              "    let c = clamp(rgb, vec3(0.0), vec3(1.0));\n"))
        steps (mapv (fn [[_ k c above below]]
                      [(Long/parseLong k) (Double/parseDouble c)
                       (when above (Long/parseLong above))
                       (when below (Long/parseLong below))])
                    (re-seq step-pattern series-text))
        constant (some-> (re-find return-pattern series-text) second Double/parseDouble)
        [_ centre scale] (re-find map-pattern curve-text)]
    {:steps steps :constant constant
     :centre (Float/parseFloat centre) :scale (Float/parseFloat scale)}))


(defn- product32
  "A binary32 product: exact in binary64, then rounded once."
  [a b]
  (float (* (double a) (double b))))


(defn- execute
  "The emitted recurrence at z with every result rounded to binary32 once.
  With fuse?, each multiply is contracted with the add that follows it."
  [{:keys [steps constant]} z fuse?]
  (let [w (float (* 2.0 (double z)))
        values (float-array 64)]
    (doseq [[k c above below] steps]
      (let [value (cond
                    (nil? above) (float c)
                    :else (let [sum (float (if fuse?
                                             (Math/fma (double w) (double (aget values above)) (double c))
                                             (+ (double c) (double (product32 w (aget values above))))))]
                            (if below
                              (float (- (double sum) (double (aget values below))))
                              sum)))]
        (aset values k (float value))))
    (let [b1 (aget values 1)
          b2 (aget values 2)]
      (float (- (double (if fuse?
                          (float (Math/fma (double z) (double b1) (double constant)))
                          (float (+ (double constant) (double (product32 z b1))))))
                (double b2))))))


(defn- departures
  "The greatest departure of the executed text from the curve, in binary64,
  over the binary32 inputs of the hi interval from first-bits on, every
  stride-th of them: [plain fused]."
  [{:keys [name] :as branch} first-bits stride]
  (let [emitted-text (emitted branch)
        centre (:centre emitted-text)
        last-bits (Float/floatToIntBits 1.0)]
    (loop [bits (long first-bits), plain 0.0, fused 0.0]
      (if (> bits last-bits)
        [plain fused]
        (let [x (Float/intBitsToFloat bits)
              z (product32 (float (- (double x) (double centre))) (:scale emitted-text))
              exact (curve-double name x)]
          (recur (long (+ bits stride))
                 (max plain (Math/abs (double (- (execute emitted-text z false) exact))))
                 (max fused (Math/abs (double (- (execute emitted-text z true) exact))))))))))


(defn- as-double
  "A fraction as binary64, for the report only; the integers overflow it."
  [[a b]]
  (.doubleValue
    (.divide (BigDecimal. ^BigInteger (biginteger a))
             (BigDecimal. ^BigInteger (biginteger b))
             (MathContext. 17 RoundingMode/HALF_EVEN))))


(def ^:private two-to-the-minus-17
  (/ 1.0 131072.0))


(defn- first-input
  "The bit pattern of the first binary32 value above a threshold."
  [threshold-double]
  (inc (Float/floatToIntBits (float threshold-double))))


(deftest the-bounds-on-the-slope-hold
  (testing "z stays within 2^-20 of [-1, 1] across each interval"
    (doseq [branch branches
            :let [prepared (prepare branch)
                  near [1048577N 1048576N]
                  z (fn [x] (magnitude (times (minus x (:centre prepared)) (:scale prepared))))]]
      (is (at-most (z (:threshold prepared)) near))
      (is (at-most (z [1N 1N]) near))))
  (testing "the slope of the encode curve is below 13 at its threshold"
    (is (pos? (compare-to (* (power 31308N 7) (power 6240N 12))
                          (* (power 211N 12) (power 10N 49)))))))


(deftest hi-branches-stay-within-the-bound
  (doseq [branch branches
          :let [prepared (prepare branch)
                errors (prove prepared)
                greatest (apply max-key as-double errors)]]
    (testing (str (:name prepared) ": every coefficient is a binary32 value")
      (is (every? (fn [^String text]
                    (let [value (Double/parseDouble text)]
                      (= value (double (float value)))))
                  (:table branch))))
    (testing (str (:name prepared) ": the error's slope has degree-many zeros and each is isolated")
      (is (= (+ 2 (:n prepared)) (count errors))))
    (testing (str (:name prepared) ": nowhere on its interval does the error exceed 2^-17")
      (is (every? #(at-most % bound) errors)))
    (println (:name prepared) "degree" (:n prepared)
             "greatest error" (as-double greatest)
             "=" (/ (as-double greatest) two-to-the-minus-17) "of 2^-17")))


(deftest emitted-text-in-binary32
  (doseq [branch branches
          :let [prepared (prepare branch)
                emitted-text (emitted branch)
                n (:n prepared)
                steps (:steps emitted-text)
                step-at (fn [k] (steps (- n k)))]]
    (testing (str (:name prepared) ": the written-out recurrence is the shipped series")
      (is (= (vec (range n 0 -1)) (mapv first steps)))
      (is (= (vec (rest (:series prepared))) (rseq (mapv second steps))))
      (is (= (first (:series prepared)) (:constant emitted-text)))
      (is (nil? ((step-at n) 2)))
      (is (nil? ((step-at n) 3)))
      (is (= n ((step-at (dec n)) 2)))
      (is (nil? ((step-at (dec n)) 3)))
      (is (every? (fn [k]
                    (and (= (inc k) ((step-at k) 2))
                         (= (+ k 2) ((step-at k) 3))))
                  (range 1 (- n 1)))))
    (testing (str (:name prepared) ": executed in binary32, every 64th input, within 2^-17 of the curve")
      (let [[plain fused] (departures prepared (first-input (:threshold-double prepared)) 64)]
        (println (:name prepared) "binary32, 64th inputs: departure" plain "plain," fused "fused")
        (is (<= plain two-to-the-minus-17))
        (is (<= fused two-to-the-minus-17))))))


(deftest ^:slow emitted-text-in-binary32-on-every-input
  (doseq [branch branches
          :let [prepared (prepare branch)
                [plain fused] (departures prepared (first-input (:threshold-double prepared)) 1)]]
    (println (:name prepared) "binary32, every input: departure" plain "plain," fused "fused")
    (testing (str (:name prepared) ": executed in binary32 on every input of its interval, within 2^-17")
      (is (<= plain two-to-the-minus-17))
      (is (<= fused two-to-the-minus-17)))))


(def ^:private transfer-power
  "A WGSL power with the sRGB exponent: the transfer as a pow."
  #"pow\([^;{}]*2\.4")


(def ^:private descriptor
  {:matrix :bt709 :primaries :bt709 :transfer :sdr :range :limited
   :chroma-siting :left :alpha :opaque})


(deftest no-power-in-the-transfer
  (testing "the shared transfer functions"
    (doseq [text [source/srgb-functions (source/output-transfer :srgb-unorm) source/srgb-input]]
      (is (not (re-find #"pow\(" text)))))
  (testing "every module that carries them defines each hi branch once and takes no power with the sRGB exponent"
    (doseq [[what wgsl]
            [["mesh, manual" (mesh/emit {:target :srgb-unorm :image :srgb-unorm})]
             ["mesh, attachment" (mesh/emit {:target :srgb-target :image :srgb-unorm})]
             ["mesh, linear" (mesh/emit {})]
             ["mesh, depth image" (mesh/emit {:image :depth})]
             ["unlit, encoded image" (unlit/emit {:image :srgb-unorm})]
             ["unlit, depth image" (unlit/emit {:image :depth})]
             ["ui" (ui/emit {})]
             ["ui, unorm" (ui/emit {:target :srgb-unorm})]
             ["ui, straight" (ui/emit {:target :srgb-target :premultiply? false})]
             ["post" (post/emit {})]
             ["post, unorm" (post/emit {:depth-mode :reverse :target :srgb-unorm})]
             ["cascades" (cascades/emit {})]
             ["cascades, unorm" (cascades/emit {:target :srgb-unorm})]
             ["media, opaque" (media/sdr-wgsl :nv12 descriptor)]
             ["media, alpha" (media/sdr-wgsl :nv12 (assoc descriptor :alpha :straight))]]]
      (is (not (re-find transfer-power wgsl)) what)
      (is (<= (count (re-seq #"fn srgb_encode_hi\(" wgsl)) 1) what)
      (is (<= (count (re-seq #"fn srgb_decode_hi\(" wgsl)) 1) what))))
