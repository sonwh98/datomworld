(ns yang.html.numeric
  "Portable numeric primitives and bounds shared by the `yang.html` renderer,
   `yang.html.wire`, and `yang.html.viewport` (malleability slice 3).

   Pure, portable `.cljc` (CLJ, CLJS, CLJD, Jolt) leaf namespace: requires
   nothing from `yang.html` or any sibling module, and nothing at all.

   - Zero `atom`, `volatile!`, `array-map`, callbacks, or blocking I/O.
   - Total functions: non-finite, non-numeric, or out-of-range inputs return
     deterministic results and never throw.

   Specification authorities:
   - docs/design/yang.html.md (`html-2` gate, §2 numeric safety)

   Public surface: exactly 4 `defn`s (`finite-number?`, `layout-number?`,
   `safe-int?`, `format-number`) plus the shared numeric bounds
   (`safe-int-min`, `safe-int-max`, `max-layout-number`)."

  ;; Zero requires: the numeric bounds and checks are pure core expressions.
  )


(def safe-int-min
  "Portable safe-integer lower bound (-(2^53 - 1))."
  -9007199254740991)


(def safe-int-max
  "Portable safe-integer upper bound (2^53 - 1)."
  9007199254740991)


(def max-layout-number
  "Finite upper bound for portable safe layout coordinates [-1e9 .. 1e9]."
  1.0e9)


(defn finite-number?
  "True only for numbers that are finite (never NaN or +/-Inf) on every host."
  [x]
  (and (number? x)
       (let [d (double x)
             diff (- d d)]
         (and (== diff diff) (zero? diff)))))


(defn layout-number?
  "Finite number within the portable safe layout range [-1e9 .. 1e9]."
  [x]
  (and (finite-number? x)
       (let [d (double x)]
         (<= (- max-layout-number) d max-layout-number))))


(defn safe-int?
  "True only for integers inside the portable safe-integer range."
  [x]
  (and (integer? x) (<= safe-int-min x safe-int-max)))


(defn format-number
  "Deterministic cross-host numeric formatting guarded against long overflow."
  [n]
  (cond
    (integer? n) (str n)
    (finite-number? n)
    (let [d (double n)]
      (if (<= (double safe-int-min) d (double safe-int-max))
        (let [l (long d)]
          (if (== d l) (str l) (str d)))
        (str d)))
    :else "0"))
