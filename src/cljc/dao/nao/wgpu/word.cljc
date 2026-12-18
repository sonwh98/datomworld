(ns dao.nao.wgpu.word
  "Checked unsigned pair arithmetic shared by command identity, residency and cadence."
  (:refer-clojure :exclude [compare zero?]))


(def base 4294967296)
(def zero [0 0])
(def one [1 0])


(defn u32?
  [x]
  (and (integer? x) (<= 0 x (dec base))))


(defn pair?
  [x]
  (and (vector? x) (= 2 (count x)) (every? u32? x)))


(defn zero?
  [x]
  (= zero x))


(defn check!
  [condition reason message]
  (when-not condition
    (throw (ex-info message {:reason reason}))))


(defn compare
  [[lo hi] [other-lo other-hi]]
  (if (= hi other-hi)
    (clojure.core/compare lo other-lo)
    (clojure.core/compare hi other-hi)))


(defn <=?
  [a b]
  (not (pos? (compare a b))))


(defn from-number
  [x]
  (check! (and (integer? x) (<= 0 x 9007199254740991)) :invalid "Invalid bounded integer")
  [(mod x base) (quot x base)])


(defn add
  [[lo hi] [other-lo other-hi]]
  (let [sum (+ lo other-lo)
        high (+ hi other-hi (quot sum base))]
    (check! (u32? high) :capacity "Unsigned addition overflow")
    [(mod sum base) high]))


(defn sub
  [[lo hi] [other-lo other-hi]]
  (let [low (- lo other-lo)
        high (- hi other-hi (if (neg? low) 1 0))]
    (check! (u32? high) :invalid "Unsigned subtraction underflow")
    [(mod low base) high]))


(defn mul
  [[lo hi] [other-lo other-hi]]
  (let [limbs (fn [l h] [(mod l 65536) (quot l 65536) (mod h 65536) (quot h 65536)])
        a (limbs lo hi)
        b (limbs other-lo other-hi)]
    (loop [i 0 carry 0 out []]
      (if (= i 8)
        (do
          (check! (every? clojure.core/zero? (subvec out 4)) :capacity "Unsigned multiplication overflow")
          [(+ (out 0) (* 65536 (out 1))) (+ (out 2) (* 65536 (out 3)))])
        (let [n (reduce + carry (for [j (range (max 0 (- i 3)) (inc (min 3 i)))]
                                  (* (a j) (b (- i j)))))]
          (recur (inc i) (quot n 65536) (conj out (mod n 65536))))))))
