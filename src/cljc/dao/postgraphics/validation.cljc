(ns dao.postgraphics.validation
  "Shared validation predicates and rejection helpers for the
   dao.postgraphics renderers (Flutter GPU and WebGPU). Pure data
   predicates over numeric vectors plus the canonical reject!/check-color!
   contract. Platform-specific lowering, matrix math, and the frame walker
   stay in their respective namespaces.")


(def EPSILON 1.0e-6)


(defn finite-number?
  "True when x is a number that is neither NaN nor infinite. Strict by
   design: NaN and ±∞ are rejected at validate-frame! time rather than
   propagated into lowering math."
  [x]
  (and (number? x)
       #?(:cljs (js/isFinite x)
          :cljd (.-isFinite ^num x)
          ;; The jolt host (Chez) has no java.lang.Double: a NaN and an
          ;; infinity are the only numbers whose self-difference is nonzero.
          :jolt (zero? (- x x))
          :clj (Double/isFinite (double x)))))


(defn vec2?
  [v]
  (and (vector? v) (= 2 (count v)) (every? finite-number? v)))


(defn vec3?
  [v]
  (and (vector? v) (= 3 (count v)) (every? finite-number? v)))


(defn vec4?
  [v]
  (and (vector? v) (= 4 (count v)) (every? finite-number? v)))


(defn in-unit-interval?
  [x]
  (and (finite-number? x) (<= 0.0 (double x) 1.0)))


(defn valid-color?
  [c]
  (and (vec4? c) (every? in-unit-interval? c)))


(defn valid-light-color?
  "v4 §Color Arity: light/material colors are 3-channel [r g b], exempt
   from v1's arity-4 paint-color rule."
  [c]
  (and (vec3? c) (every? in-unit-interval? c)))


(defn positive-rect?
  [r]
  (and (vec4? r) (> (double (nth r 2)) 0.0) (> (double (nth r 3)) 0.0)))


(defn reject!
  "Canonical postgraphics rejection: ex-info with the rejection reason in
   the :dao.postgraphics/reason key so terminal/rejection-reason can route
   it. Default reason is :validation-failure."
  ([message] (reject! :validation-failure message))
  ([reason message]
   (throw (ex-info (str "[" (name reason) "] " message)
                   {:dao.postgraphics/reason reason}))))


(defn check-color!
  "Validates that op contains a valid RGBA color under key k, rejecting
   with the op kind in the message when absent or malformed."
  [op k]
  (when (contains? op k)
    (when-not (valid-color? (get op k))
      (reject! (str k
                    " must be [r g b a] with each component in [0, 1] (op "
                    (:op/kind op)
                    ")")))))


(def MIN_DASH_INTERVAL 1.0e-6)
(def MIN_DASH_PERIOD 0.05)


(defn check-dash-pattern!
  "Validates a :stroke-dash pattern vector: non-empty sequence of finite
   non-negative numbers with at least one positive value, every positive
   entry >= MIN_DASH_INTERVAL (1e-6), and doubled total period >= MIN_DASH_PERIOD (0.05)."
  [dash]
  (when-not (and (sequential? dash)
                 (seq dash)
                 (every? #(and (finite-number? %) (>= (double %) 0.0)) dash)
                 (some #(pos? (double %)) dash))
    (reject! ":stroke-dash must be a non-empty sequence of finite non-negative numbers with at least one positive value"))
  (when (some #(let [d (double %)] (and (pos? d) (< d MIN_DASH_INTERVAL))) dash)
    (reject! (str ":stroke-dash positive intervals must be >= " MIN_DASH_INTERVAL)))
  (let [pat (mapv double dash)
        s (reduce + 0.0 pat)
        period (if (odd? (count pat)) (* 2.0 s) s)]
    (when (< period MIN_DASH_PERIOD)
      (reject! (str ":stroke-dash total period must be >= " MIN_DASH_PERIOD))))
  dash)


(defn check-path-segments!
  "Validate the canonical path grammar before no-op elision (W3 r5 §2.1).
   Every contour begins with move-to; close ends the active contour."
  [segments]
  (when-not (vector? segments)
    (reject! "draw/path :segments must be a vector"))
  (loop [commands segments active? false]
    (when (seq commands)
      (let [command (first commands)
            kind (when (vector? command) (first command))
            arity (case kind :move-to 3 :line-to 3 :quad-to 5 :cubic-to 7 :close 1 nil)]
        (when-not (and arity (= arity (count command))
                       (every? finite-number? (rest command)))
          (reject! "draw/path has an invalid segment or non-finite coordinate"))
        (when (and (not= kind :move-to) (not active?))
          (reject! "draw/path contour must begin with :move-to"))
        (recur (rest commands) (not= kind :close)))))
  segments)
