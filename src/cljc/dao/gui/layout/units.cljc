(ns dao.gui.layout.units
  "Canonical micro-unit arithmetic owned by every dao.gui.layout stage. TeX
   packing uses double micro-units internally. The 1e9 layout-unit limit keeps
   even differences between signed boundaries below 2^51 micro-units, leaving
   room for exact integer ticks and half-tick ties.")


(def micro-scale 1e6)
(def max-layout-units 1e9)
(def max-micro-units (* max-layout-units micro-scale))


(defn round-even
  "Round to the nearest integer, resolving exact .5 ties to even."
  [x]
  (let [truncated (if (zero? x) 0 (long x))
        lower (if (< x truncated) (dec truncated) truncated)
        fraction (- x lower)]
    (if (or (> fraction 0.5) (and (== fraction 0.5) (odd? lower)))
      (inc lower)
      (if (zero? lower) 0 lower))))


(defn layout-units
  "Convert integer micro-unit ticks back to layout units."
  [ticks]
  (if (zero? ticks) 0.0 (/ ticks micro-scale)))


(defn finite-number?
  "True for finite numbers (excludes NaN and the infinite IEEE-754 extremes)."
  [x]
  (and (number? x)
       (let [value (double x)]
         (and (== value value)
              (<= (- 1.7976931348623157e308) value 1.7976931348623157e308)))))


(defn dimension?
  "True for finite non-negative numbers within the supported layout range."
  [x]
  (and (number? x)
       (not (neg? x))
       (let [value (double x)]
         (and (== value value) (<= 0.0 value max-layout-units)))))


(defn micro-units
  "Scale layout units to exact double micro-unit ticks."
  [x]
  (if (zero? x) 0.0 (* (double x) micro-scale)))


(defn round-layout
  "Canonical 1e-6 layout-unit rounding through micro-unit ties-to-even."
  [x]
  (layout-units (round-even (micro-units x))))
