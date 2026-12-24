(ns datomworld.demo.payload
  "Little-endian scalar packing for mesh uploads and SDL fixtures."
  (:refer-clojure :exclude [floats])
  (:require [dao.host.bytes :as bytes] [dao.postgraphics.math :as math]))

(def ^:private two-pow-32 4294967296)

(defn malformed!
  [message]
  (throw (ex-info message {:code -7})))


(defn check!
  [p message]
  (when-not p (malformed! message)))


(defn uint
  [n x]
  (check! (and (integer? x) (<= 0 x) (< x (math/mpow 256 n))) "Unsigned integer out of range")
  (loop [i n x x out []]
    (if (zero? i) out (recur (dec i) (quot x 256) (conj out (mod x 256))))))


(defn u16
  [x]
  (uint 2 x))


(defn u32
  [x]
  (uint 4 x))


(defn f32
  [config x]
  (check! (fn? (:f32-bits config)) "Missing :f32-bits")
  (u32 (mod ((:f32-bits config) x) two-pow-32)))


(defn f32s
  [config xs]
  (vec (mapcat #(f32 config %) xs)))


(defn frozen
  [xs]
  (bytes/from-vector (vec xs)))


(defn floats
  [config xs]
  (frozen (f32s config xs)))


(defn read-uint
  [b offset n]
  (check! (<= 0 offset (+ offset n) (bytes/length b)) "Truncated record")
  (reduce (fn [v i] (+ (* v 256) (bytes/get b (+ offset i)))) 0 (reverse (range n))))


(defn read-f32
  "IEEE single decode using arithmetic; no host floating-bit adapter required."
  [b o]
  (let [bits (read-uint b o 4) sign (if (>= bits 2147483648) -1.0 1.0)
        e (mod (quot bits 8388608) 256) m (mod bits 8388608)
        pow math/mpow]
    (cond (= e 255) (if (zero? m) (* sign ##Inf) ##NaN)
          (zero? e) (* sign (pow 2 -126) (/ m 8388608.0))
          :else (* sign (pow 2 (- e 127)) (+ 1.0 (/ m 8388608.0))))))
