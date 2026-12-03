(ns dao.gui.layout)


(defn clamp-size
  [size minimum maximum]
  (let [size (max size minimum)]
    (if (= :unbounded maximum) size (min size maximum))))


(defn box
  [constraints attrs]
  (reduce (fn [result dimension]
            (let [lo (keyword (str "min-" (name dimension)))
                  hi (keyword (str "max-" (name dimension)))
                  minimum (max (get constraints lo 0) (get attrs lo 0))
                  maximum (reduce (fn [limit candidate]
                                    (cond (= candidate :unbounded) limit
                                          (= limit :unbounded) candidate
                                          :else (min limit candidate)))
                                  :unbounded
                                  [(get constraints hi :unbounded)
                                   (get attrs hi :unbounded)
                                   (get attrs dimension :unbounded)])]
              (let [maximum (if (= maximum :unbounded) maximum
                                (max (get constraints lo 0) maximum))]
                (assoc result lo (clamp-size minimum 0 maximum) hi maximum))))
          constraints [:width :height]))


(defn size
  [constraints attrs dimension intrinsic]
  (clamp-size (get attrs dimension intrinsic)
              (get constraints (keyword (str "min-" (name dimension))) 0)
              (get constraints (keyword (str "max-" (name dimension))) :unbounded)))


(defn loose
  [constraints]
  (assoc constraints :min-width 0 :min-height 0))


(defn alignment
  [align spare n]
  (case align
    :center [(double (/ spare 2)) 0]
    :end [spare 0]
    :space-between [0 (if (> n 1) (double (/ spare (dec n))) 0)]
    :space-around (if (pos? n) [(double (/ spare (* 2 n))) (double (/ spare n))] [0 0])
    :space-evenly (let [gap (double (/ spare (inc n)))] [gap gap])
    [0 0]))


(defn flex-sizes
  [bases flexes available]
  (let [free (- available (reduce + 0 bases))
        growing? (pos? free)
        weights (mapv (fn [basis flex]
                        (if growing? (:grow flex 0) (* basis (:shrink flex 1))))
                      bases flexes)
        total (reduce + 0 weights)]
    (if (or (zero? total) (zero? free))
      bases
      (mapv (fn [basis weight]
              (if (zero? weight) basis
                  (max 0 (+ basis (double (/ (* free weight) total))))))
            bases weights))))


(defn track
  [spec intrinsic]
  (cond
    (number? spec) [spec spec 0]
    (= :auto spec) [intrinsic intrinsic 0]
    (and (sequential? spec) (= :px (first spec))) (track (second spec) intrinsic)
    (and (sequential? spec) (= :fr (first spec))) [0 :unbounded (second spec)]
    (and (sequential? spec) (= :minmax (first spec)))
    (let [[_ a b] spec
          [minimum] (track a intrinsic)
          [_ maximum weight] (track b intrinsic)]
      [minimum (if (= maximum :unbounded) maximum (max minimum maximum)) weight])
    :else (throw (ex-info "Invalid grid track" {:track spec}))))


(defn tracks
  [specs intrinsic available gap]
  (let [tracks (mapv track specs intrinsic)
        sizes (mapv (fn [spec [lo hi _] preferred]
                      (if (and (not= available :unbounded)
                               (sequential? spec) (= :fr (first spec)))
                        lo
                        (clamp-size preferred lo hi)))
                    specs tracks intrinsic)
        weight (reduce + 0 (map #(nth % 2) tracks))]
    (if (and (number? available) (pos? weight))
      (let [free (max 0 (- available (* gap (max 0 (dec (count specs))))
                           (reduce + 0 sizes)))]
        (mapv (fn [size [_ _ fr]]
                (if (pos? fr) (+ size (double (/ (* free fr) weight))) size))
              sizes tracks))
      sizes)))


(defn- boundary
  [n pred]
  (loop [lo 0, hi n]
    (if (< lo hi)
      (let [mid (quot (+ lo hi) 2)]
        (if (pred mid) (recur lo mid) (recur (inc mid) hi)))
      lo)))


(defn window
  [n extent offset height overscan]
  (let [positive (fn [value]
                   (when-not (and (number? value) (pos? value))
                     (throw (ex-info "Item extent must be positive" {:item-extent value})))
                   value)
        position (if (fn? extent)
                   (vec (reductions + 0 (map #(positive (extent %)) (range n))))
                   (let [extent (positive extent)]
                     #(* extent %)))
        start (boundary n #(> (position (inc %)) offset))
        end (if (pos? height) (boundary n #(>= (position %) (+ offset height))) start)]
    {:position position :start start
     :indices (if (< start end)
                (range (max 0 (- start overscan)) (min n (+ end overscan)))
                [])}))
