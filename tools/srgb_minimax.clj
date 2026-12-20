(ns tools.srgb-minimax
  "The minimax polynomials of the shared sRGB transfer: the hi branches of
  IEC 61966-2-1 as dao.postgraphics.v11.md §9 asks for them, an exact linear
  segment below the threshold and a bounded-error polynomial above it.

  This tool finds the polynomials. It does not prove them: the bound is
  proven, in exact integer arithmetic and over the rounded table that ships,
  by test/yang/postgraphics/wgpu/srgb_transfer_test.clj. A series printed
  here is a candidate until that test passes on it. Rounding the coefficients
  and the centre and scale to binary32 moves the error from what the exchange
  certifies, most near the steep end of the interval: the figures printed for
  the rounded series are samples in binary64, not the proof.

  For each direction the hi branch is a function of x on [threshold, 1]:

    encode  1.055 * x^(1/2.4) - 0.055        threshold 0.0031308
    decode  ((x + 0.055) / 1.055)^2.4        threshold 0.04045

  A Remez exchange at 60 decimal digits finds the Chebyshev series of degree
  n with the least maximum absolute error on that interval, written in
  z = (x - centre) * scale with z in [-1, 1]. Each coefficient is then rounded
  to the nearest binary32 and printed as that value's exact decimal
  expansion, so every WGSL implementation reads the same number whatever its
  rule for rounding a literal. Lowest order first, as the shader consumes
  them.

  Run from the repository root (defaults: encode 56, decode 8):

      clojure -M tools/srgb_minimax.clj [ENCODE-DEGREE DECODE-DEGREE]

  The tool is pure output and reads nothing but its arguments."
  (:import [java.math BigDecimal MathContext RoundingMode]))


(set! *warn-on-reflection* true)

(def ^:private digits 60)
(def ^:private ^MathContext mc (MathContext. digits RoundingMode/HALF_EVEN))
(def ^:private ^MathContext room (MathContext. (+ digits 20) RoundingMode/HALF_EVEN))
(def ^:private ^MathContext wide (MathContext. (+ digits 20) RoundingMode/HALF_EVEN))
(def ^:private one (BigDecimal. 1))
(def ^:private zero (BigDecimal. 0))
(def ^:private two (BigDecimal. 2))
(def ^:private minus-one (BigDecimal. -1))


;; The reference points are located in binary64. The exchange stops on its
;; certificate: a relative margin of a billionth, or the binary64 noise of
;; evaluating the series where that is larger.
(def ^:private billionth 1e-9)

(def ^:private noise-room 64)


(defn- big
  ^BigDecimal [x]
  (BigDecimal. (str x)))


(defn- add
  ^BigDecimal [^BigDecimal a ^BigDecimal b]
  (.add a b mc))


(defn- sub
  ^BigDecimal [^BigDecimal a ^BigDecimal b]
  (.subtract a b mc))


(defn- mul
  ^BigDecimal [^BigDecimal a ^BigDecimal b]
  (.multiply a b mc))


(defn- div
  ^BigDecimal [^BigDecimal a ^BigDecimal b]
  (.divide a b mc))


(defn- root
  "The r-th root of a positive BigDecimal, to the tool's precision, by
  Newton's method from a binary64 first guess: quadratic convergence."
  ^BigDecimal [^BigDecimal x ^long r]
  (let [^BigDecimal others (big (dec r))
        ^BigDecimal divisor (big r)
        settled (BigDecimal. "1e-70")]
    (loop [y (big (Math/pow (.doubleValue x) (/ 1.0 (double r)))), left 60]
      (let [^BigDecimal y y
            ^BigDecimal next (.divide (.add (.multiply others y room)
                                            (.divide x (.pow y (int (dec r))) room))
                                      divisor room)]
        (if (or (zero? left)
                (< (.abs (.subtract next y))
                   (.multiply (.abs next) settled)))
          (.round next mc)
          (recur next (dec left)))))))


(defn- exact32
  "The exact decimal expansion of x rounded to binary32."
  [x]
  (.toPlainString (BigDecimal. (double (float (double x))))))


(defn- encode-value
  "The encode hi branch at x, at the tool's precision: x^(5/12) is the 12th
  root of x^5."
  ^BigDecimal [^BigDecimal x]
  (sub (mul (big "1.055") (root (.pow x 5) 12)) (big "0.055")))


(defn- decode-value
  "The decode hi branch at x, at the tool's precision: y^(12/5) is the 5th
  root of y^12."
  ^BigDecimal [^BigDecimal x]
  (root (.pow (.round (div (add x (big "0.055")) (big "1.055")) room) 12) 5))


(defn- encode-double
  "The encode hi branch at x in binary64: enough to locate extrema."
  [^double x]
  (- (* 1.055 (Math/pow x (/ 5.0 12.0))) 0.055))


(defn- decode-double
  "The decode hi branch at x in binary64."
  [^double x]
  (Math/pow (/ (+ x 0.055) 1.055) (/ 12.0 5.0)))


(def ^:private branches
  [{:name :srgb-encode-series :threshold "0.0031308" :default-degree 56
    :doc "encode: 1.055 * x^(1/2.4) - 0.055 on [0.0031308, 1]"
    :value encode-value :value-double encode-double}
   {:name :srgb-decode-series :threshold "0.04045" :default-degree 8
    :doc "decode: ((x + 0.055) / 1.055)^2.4 on [0.04045, 1]"
    :value decode-value :value-double decode-double}])


(defn- chebyshev
  "T_0(t) .. T_n(t) by the three-term recurrence."
  [^BigDecimal t n]
  (if (zero? n)
    [one]
    (loop [k 2, previous one, current t, out [one t]]
      (if (> k n)
        out
        (let [next (sub (mul two (mul current t)) previous)]
          (recur (inc k) current next (conj out next)))))))


(defn- solve
  "The solution of a square system given as its augmented rows, by Gaussian
  elimination with partial pivoting."
  [rows]
  (let [n (count rows)
        swap (fn [a i j]
               (if (= i j) a (assoc a i (a j) j (a i))))
        pivot (fn [a i]
                (swap a i (apply max-key (fn [r] (.abs ^BigDecimal (nth (a r) i))) (range i n))))
        eliminate (fn [a i]
                    (reduce
                      (fn [a r]
                        (if (<= r i)
                          a
                          (let [factor (.divide ^BigDecimal (nth (a r) i)
                                                ^BigDecimal (nth (a i) i) wide)]
                            (assoc a r
                                   (mapv (fn [x y]
                                           (.subtract ^BigDecimal x
                                                      (.multiply ^BigDecimal factor y wide) wide))
                                         (a r) (a i))))))
                      a (range n)))
        upper (reduce (fn [a i] (eliminate (pivot a i) i)) rows (range n))]
    (loop [i (dec n), x (vec (repeat n one))]
      (if (neg? i)
        x
        (let [row (nth upper i)
              sum (reduce (fn [s j]
                            (.add ^BigDecimal s
                                  (.multiply ^BigDecimal (nth row j) (nth x j) wide) wide))
                          zero (range (inc i) n))
              value (.divide ^BigDecimal (.subtract ^BigDecimal (peek row) sum)
                             ^BigDecimal (nth row i) wide)]
          (recur (dec i) (assoc x i value)))))))


(defn- clenshaw
  "A Chebyshev series, lowest order first, at t in binary64."
  [series ^double t]
  (let [w (* 2.0 t)]
    (loop [k (dec (count series)), b1 0.0, b2 0.0]
      (if (zero? k)
        (+ (series 0) (- (* t b1) b2))
        (let [b0 (+ (series k) (- (* w b1) b2))]
          (recur (dec k) b0 b1))))))


(defn- golden
  "The t in [lo hi] where f is greatest, by golden-section search."
  [f lo hi]
  (let [phi (/ (- (Math/sqrt 5.0) 1.0) 2.0)
        c (- hi (* phi (- hi lo)))
        d (+ lo (* phi (- hi lo)))]
    (loop [lo lo, hi hi, c c, fc (f c), d d, fd (f d), left 100]
      (if (zero? left)
        (/ (+ lo hi) 2.0)
        (if (> fc fd)
          (recur lo d (- d (* phi (- d lo))) (f (- d (* phi (- d lo)))) c fc (dec left))
          (recur c hi d fd (+ c (* phi (- hi c))) (f (+ c (* phi (- hi c)))) (dec left)))))))


(defn- extrema
  "Where |e| is locally greatest on [-1, 1]: a dense scan for the interior
  peaks, each refined between its grid neighbours, with both endpoints. A
  peak below a billionth of the tallest is arithmetic noise, not an extremum."
  [e]
  (let [samples 16384
        ts (mapv (fn [i] (- (/ (* 2.0 (double i)) (double samples)) 1.0))
                 (range (inc samples)))
        magnitudes (mapv (fn [^double t] (Math/abs (double (e t)))) ts)
        floor (* 1e-9 (apply max magnitudes))
        peaks (into []
                    (filter (fn [i]
                              (and (> (magnitudes i) floor)
                                   (> (magnitudes i) (magnitudes (dec i)))
                                   (>= (magnitudes i) (magnitudes (inc i))))))
                    (range 1 samples))]
    (mapv (fn [i]
            (if (or (zero? i) (= samples i))
              (ts i)
              (golden (fn [^double t] (Math/abs (double (e t)))) (ts (dec i)) (ts (inc i)))))
          (concat [0] peaks [samples]))))


(defn- reference
  "The n+2 points where |e| is locally greatest, when there are exactly that
  many and the error alternates in sign across them."
  [e n what]
  (let [points (extrema e)
        signs (mapv #(Math/signum (double (e %))) points)]
    (when-not (and (= (+ n 2) (count points))
                   (every? neg? (map * signs (rest signs))))
      (throw (ex-info (str "The error of the " what " has no n+2 alternating extremes")
                      {:points points :signs signs})))
    points))


(defn- noise
  "How far binary64 evaluation of a series may miss by, at most: the rounding
  unit where its terms are largest, times the sum of their magnitudes, with
  room for the recurrence. Below this the exchange cannot tell a better
  series from a worse one, so no certificate can be finer."
  [series]
  (* noise-room (Math/ulp 1.0) (reduce + (map #(Math/abs (double %)) series))))


(defn- remez
  "One Remez exchange. It starts from the Chebyshev interpolant of degree n at
  the n+1 first-kind roots, whose error already alternates n+2 times, and
  moves the reference set to where |error| is greatest until the series is
  certified: its error alternates n+2 times and nowhere exceeds the amplitude
  of that alternation by more than a billionth of it, or by the binary64 noise
  of evaluating the series where that is larger. By the de la Vallée-Poussin
  theorem the least maximum error of the degree then lies within that margin
  of the amplitude. A series not certified within the cap is refused."
  [{:keys [threshold value value-double]} n]
  (let [limit (big threshold)
        centre (div (add one limit) two)
        half (div (sub one limit) two)
        centre-double (double centre)
        half-double (double half)
        x-of (fn [^BigDecimal t] (add centre (mul half t)))
        error-at (fn [series ^double t]
                   (- (clenshaw series t)
                      (value-double (+ centre-double (* half-double t)))))
        interpolant (mapv double
                          (solve (mapv (fn [i]
                                         (let [^BigDecimal t (big (Math/cos (/ (* Math/PI (+ (double i) 0.5))
                                                                               (double (inc n)))))]
                                           (conj (chebyshev t n) (value (x-of t)))))
                                       (range (inc n)))))
        start (reference (fn [^double t] (error-at interpolant t)) n "interpolant")]
    (loop [points start, iteration 0]
      (let [solution (solve (mapv (fn [j point]
                                    (let [^BigDecimal t (big point)]
                                      (conj (chebyshev t n)
                                            (if (even? j) one minus-one)
                                            (value (x-of t)))))
                                  (range (+ n 2)) points))
            series-double (mapv double (subvec solution 0 (inc n)))
            amplitude (Math/abs (double ^BigDecimal (peek solution)))
            e (fn [^double t] (error-at series-double t))
            next (reference e n (str "iteration " iteration))
            peak (apply max (mapv (fn [^double t] (Math/abs (double (e t)))) next))]
        (cond
          (<= peak (+ amplitude (* amplitude billionth) (noise series-double)))
          {:series (subvec solution 0 (inc n)) :amplitude amplitude :iterations iteration
           :margin (/ (- peak amplitude) amplitude)}

          (>= iteration 300)
          (throw (ex-info "The exchange did not reach a certified series"
                          {:iterations iteration :amplitude amplitude :peak peak}))

          :else (recur next (inc iteration)))))))


(defn- report
  [branch degree]
  (let [{:keys [name threshold doc value-double]} branch
        {:keys [series amplitude iterations margin]} (remez branch degree)
        rounded (mapv #(double (float (double %))) series)
        low (double (big threshold))
        ;; the series as it ships: every constant rounded to binary32
        centre (double (float (/ (+ 1.0 low) 2.0)))
        scale (double (float (/ 2.0 (- 1.0 low))))
        samples 400000
        measured (reduce (fn [greatest i]
                           (let [x (+ low (/ (* (- 1.0 low) (double i)) (double samples)))]
                             (max greatest
                                  (Math/abs (double (- (clenshaw rounded (* (- x centre) scale))
                                                       (value-double x)))))))
                         0.0 (range (inc samples)))]
    (println)
    (println name "degree" degree "-" doc)
    (println "  certified after" iterations "exchanges; amplitude" (format "%.12e" amplitude)
             "=" (/ amplitude (Math/pow 2.0 -17.0)) "of 2^-17; the error nowhere exceeds it by more than"
             (format "%.3e" (double margin)) "of itself")
    (println "  binary32 coefficients, lowest order first:")
    (println "  " (pr-str (mapv exact32 series)))
    (println "  centre" (exact32 centre) ", scale" (exact32 scale))
    (println "  the series rounded to binary32, as it ships, in binary64 on" (inc samples)
             "points: greatest error" measured
             "=" (/ measured (Math/pow 2.0 -17.0)) "of 2^-17")))


(defn- run
  [& args]
  (let [degrees (mapv #(when % (Long/parseLong %)) args)
        degree-of (fn [index]
                    (or (get degrees index) (get-in branches [index :default-degree])))]
    (doseq [index (range (count branches))]
      (report (get branches index) (degree-of index)))))


(apply run *command-line-args*)
