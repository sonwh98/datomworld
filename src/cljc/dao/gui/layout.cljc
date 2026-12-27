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


;; TeX packing uses double micro-units internally. The 1e9 layout-unit
;; limit keeps even differences between signed boundaries below 2^51
;; micro-units, leaving room for exact integer ticks and half-tick ties.
(def ^:private micro-scale 1e6)
(def ^:private max-layout-units 1e9)
(def ^:private max-micro-units (* max-layout-units micro-scale))
(def ^:private max-penalty-cost 9007199254740991)
(def ^:private glue-orders [0 :fil :fill :filll])
(def ^:private order-rank {0 0, :fil 1, :fill 2, :filll 3})
(def ^:private zero-orders [0.0 0.0 0.0 0.0])


(defn- round-even
  [x]
  (let [truncated (if (zero? x) 0 (long x))
        lower (if (< x truncated) (dec truncated) truncated)
        fraction (- x lower)]
    (if (or (> fraction 0.5) (and (== fraction 0.5) (odd? lower)))
      (inc lower)
      (if (zero? lower) 0 lower))))


(defn- layout-units
  [ticks]
  (if (zero? ticks) 0.0 (/ ticks micro-scale)))


(defn- dimension?
  [x]
  (and (number? x)
       (not (neg? x))
       (let [value (double x)]
         (and (== value value) (<= 0.0 value max-layout-units)))))


(defn- micro-units
  [x]
  (if (zero? x) 0.0 (* (double x) micro-scale)))


(defn- add-natural
  "Compensate the ordered prefix sum before rounding its boundaries."
  [[total error :as sum] extent]
  (if (zero? extent)
    sum
    (let [increment (- extent error)
          next-total (+ total increment)]
      [next-total (- (- next-total total) increment)])))


(defn- penalty-cost?
  [cost]
  (or (= :forced cost) (= :forbidden cost)
      (and (integer? cost) (<= (- max-penalty-cost) cost max-penalty-cost))))


(defn- tuple-error
  [item]
  (if-not (vector? item)
    :dao.gui.layout/invalid-tuple
    (case (first item)
      :box
      (let [[_ _ width height depth] item]
        (cond
          (not= 5 (count item)) :dao.gui.layout/invalid-arity
          (not (and (dimension? width) (dimension? height) (dimension? depth)))
          :dao.gui.layout/invalid-dimension))

      :glue
      (let [[_ natural stretch stretch-order shrink shrink-order] item]
        (cond
          (not= 6 (count item)) :dao.gui.layout/invalid-arity
          (not (and (dimension? natural) (dimension? stretch) (dimension? shrink)))
          :dao.gui.layout/invalid-dimension
          (not (and (contains? order-rank stretch-order) (contains? order-rank shrink-order)))
          :dao.gui.layout/invalid-glue-order))

      :penalty
      (let [[_ width cost flagged?] item]
        (cond
          (not= 4 (count item)) :dao.gui.layout/invalid-arity
          (not (dimension? width)) :dao.gui.layout/invalid-dimension
          (not (penalty-cost? cost)) :dao.gui.layout/invalid-penalty-cost
          (not (or (true? flagged?) (false? flagged?))) :dao.gui.layout/invalid-penalty-flag))

      :dao.gui.layout/invalid-tag)))


(defn- unbounded?
  [target]
  (or (nil? target) (= :unbounded target)))


(defn- packing-error
  [target opts]
  (cond
    (not (map? opts)) :dao.gui.layout/invalid-options
    (not (or (unbounded? target) (dimension? target))) :dao.gui.layout/invalid-target
    (not (dimension? (:min-extent opts 0))) :dao.gui.layout/invalid-min-extent
    (not (dimension? (:tolerance opts 10000))) :dao.gui.layout/invalid-tolerance))


(defn- natural-glue
  [diagnostics]
  {:direction :natural :order nil :ratio 0.0
   :badness 0 :residual 0.0 :diagnostics diagnostics})


(defn- ordinary-badness
  [ratio]
  (if (>= ratio 5.0)
    10000
    (min 10000 (round-even (* 100.0 ratio ratio ratio)))))


(defn- resolve-glue
  "Returns the glue decision, signed adjustment and reached boundary in micro-units."
  [{:keys [natural stretch shrink]} target opts]
  (let [natural-ticks (round-even natural)
        target-ticks (if (unbounded? target)
                       (max natural-ticks (round-even (micro-units (:min-extent opts 0))))
                       (round-even (micro-units target)))
        delta (double (- target-ticks natural-ticks))]
    (if (zero? delta)
      [(natural-glue []) 0.0 natural-ticks]
      (let [stretch? (pos? delta)
            direction (if stretch? :stretch :shrink)
            totals (if stretch? stretch shrink)
            rank (first (filter #(pos? (nth totals %)) [3 2 1 0]))
            ordinary-shrink? (and (not stretch?) (= rank 0))
            coefficient (cond
                          (nil? rank) 0.0
                          ordinary-shrink? (double (round-even (nth totals rank)))
                          :else (nth totals rank))
            distance (if stretch? delta (- delta))
            capped? (and ordinary-shrink? (> distance coefficient))
            adjustment (cond
                         (nil? rank) 0.0
                         capped? (- coefficient)
                         :else delta)
            ratio (cond
                    (nil? rank) 0.0
                    capped? 1.0
                    :else (/ distance coefficient))]
        (if-not (<= ratio 1.7976931348623157e308)
          ;; A subnormal coefficient can overflow the public ratio.
          [(assoc (natural-glue [{:type :dao.gui.layout/numeric-range}])
                  :residual (layout-units (- target-ticks natural-ticks)))
           0.0 natural-ticks]
          (let [badness (cond
                          (nil? rank) 10000
                          (zero? rank) (ordinary-badness ratio)
                          :else 0)
                reached (if (and (some? rank) (not capped?))
                          target-ticks
                          (+ natural-ticks adjustment))
                residual (layout-units (- target-ticks reached))
                diagnostic (cond
                             (and (not stretch?) (or (nil? rank) capped?))
                             :dao.gui.layout/overfull

                             (and stretch? (or (nil? rank)
                                               (and (zero? rank)
                                                    (> badness (:tolerance opts 10000)))))
                             :dao.gui.layout/underfull)]
            [{:direction direction :order (when (some? rank) (nth glue-orders rank))
              :ratio ratio :badness badness :residual residual
              :diagnostics (if diagnostic [{:type diagnostic :residual residual}] [])}
             adjustment reached]))))))


(defn set-glue
  "Resolve glue from {:natural N :stretch [s0 s1 s2 s3] :shrink [s0 s1 s2 s3]}
  in layout units. Vectors are ordered from ordinary through :filll. A nil
  or :unbounded target uses natural extent subject to :min-extent.
  :tolerance is the maximum accepted ordinary stretch badness (default 10000).
  Stretch with available glue still fills the target when it exceeds tolerance.
  Dimensions and accumulated totals are supported through 1e9 layout units."
  ([totals target] (set-glue totals target {}))
  ([totals target opts]
   (let [{:keys [natural stretch shrink]} (when (map? totals) totals)]
     (if-let [error (or (packing-error target opts)
                       (when-not (and (dimension? natural)
                                      (vector? stretch) (= 4 (count stretch))
                                      (every? dimension? stretch)
                                      (vector? shrink) (= 4 (count shrink))
                                      (every? dimension? shrink))
                         :dao.gui.layout/invalid-totals))]
       (natural-glue [{:type error}])
       (first (resolve-glue {:natural (micro-units natural)
                            :stretch (mapv micro-units stretch)
                            :shrink (mapv micro-units shrink)}
                           target opts))))))


(defn- item-extent
  [horizontal? [tag a b c d]]
  (case tag
    :box (if horizontal? (micro-units b) (+ (micro-units c) (micro-units d)))
    :glue (micro-units a)
    :penalty 0.0))


(defn- measure-items
  [items horizontal?]
  (loop [index 0, natural [0.0 0.0], stretch zero-orders, shrink zero-orders
         width 0.0, height 0.0, depth 0.0, diagnostics []]
    (if (< index (count items))
      (let [item (nth items index)
            error (tuple-error item)]
        (if error
          (recur (inc index) natural stretch shrink width height depth
                 (conj diagnostics {:type error :index index}))
          (let [[tag _ b c d e] item
                natural (add-natural natural (item-extent horizontal? item))]
            (case tag
              :box (recur (inc index) natural stretch shrink
                          (max width (micro-units b))
                          (max height (micro-units c)) (max depth (micro-units d))
                          diagnostics)
              :glue (recur (inc index) natural
                           (update stretch (get order-rank c) + (micro-units b))
                           (update shrink (get order-rank e) + (micro-units d))
                           width height depth diagnostics)
              :penalty (recur (inc index) natural stretch shrink width height depth diagnostics)))))
      {:natural (first natural) :stretch stretch :shrink shrink
       :width width :height height :depth depth :diagnostics diagnostics :measured index})))


(defn- place-items
  [items horizontal? totals [{:keys [direction order]} adjustment reached]]
  (let [rank (get order-rank order)
        stretching? (= :stretch direction)
        weights (if stretching? (:stretch totals) (:shrink totals))
        coefficient (if (nil? rank) 0.0 (nth weights rank))]
    (loop [index 0, natural [0.0 0.0], weight 0.0, start 0, baseline nil, placements []]
      (if (< index (count items))
        (let [item (nth items index)]
          (if (tuple-error item)
            (recur (inc index) natural weight start baseline placements)
            (let [[tag a b c d e] item
                  box? (= :box tag)
                  next-natural (add-natural natural (item-extent horizontal? item))
                  weight (if (and (= :glue tag) (= order (if stretching? c e)))
                           (+ weight (micro-units (if stretching? b d)))
                           weight)
                  ;; Derive the adjustment from the prefix share so the last
                  ;; eligible glue ends at the same boundary as the solver.
                  applied (if (zero? coefficient) 0.0 (* adjustment (/ weight coefficient)))
                  end (round-even (if (and (== (first next-natural) (:natural totals))
                                           (== weight coefficient))
                                    reached
                                    (+ (first next-natural) applied)))
                  placement {:index index :kind tag
                             :offset (layout-units start) :extent (layout-units (- end start))}
                  placement (if box?
                              (assoc placement :id a
                                     :x (if horizontal? (layout-units start) 0.0)
                                     :y (layout-units (if horizontal?
                                                        (- (round-even (:height totals))
                                                           (round-even (micro-units c)))
                                                        start)))
                              placement)
                  baseline (if (and (not horizontal?) box? (nil? baseline))
                             (if (zero? d) end
                                 (round-even (+ (first (add-natural natural (micro-units c)))
                                                applied)))
                             baseline)]
              (recur (inc index) next-natural weight end baseline (conj placements placement)))))
        {:end start :baseline (or baseline start) :placements placements :placed index}))))


(defn- empty-pack
  [diagnostics]
  {:extent 0.0 :natural 0.0 :height 0.0 :depth 0.0 :width 0.0
   :glue-set (natural-glue []) :badness 0 :residual 0.0
   :placements [] :diagnostics diagnostics})


(defn- pack
  [items target opts horizontal?]
  (if-let [error (or (packing-error target opts)
                     (when-not (vector? items) :dao.gui.layout/invalid-items))]
    (empty-pack [{:type error}])
    (let [{:keys [natural width height depth stretch shrink diagnostics measured] :as totals}
          (measure-items items horizontal?)]
      (if (or (> natural max-micro-units)
              (and horizontal? (> (+ height depth) max-micro-units))
              (some #(> % max-micro-units) stretch)
              (some #(> % max-micro-units) shrink))
        (empty-pack (conj diagnostics {:type :dao.gui.layout/numeric-range}))
        (let [[glue :as solution] (resolve-glue totals target opts)
              {:keys [end baseline placements placed]} (place-items items horizontal? totals solution)]
          (cond-> {:extent (layout-units end) :natural (layout-units (round-even natural))
                   :height (layout-units (if horizontal? (round-even height) baseline))
                   :depth (layout-units (if horizontal? (round-even depth) (- end baseline)))
                   :width (layout-units (if horizontal? end (round-even width)))
                   :glue-set glue :badness (:badness glue) :residual (:residual glue)
                   :placements placements :diagnostics (into diagnostics (:diagnostics glue))}
            (:measure-work? opts) (assoc :work {:measured measured :placed placed})))))))


(defn hpack
  "Pack a vector of TeX tuples horizontally with a common baseline.
  Placements report main-axis :offset and :extent, and boxes also report
  top-relative :x and :y. Malformed tuples are omitted with indexed
  diagnostics. All penalties are unselected and contribute zero extent.
  See set-glue for options. :measure-work? reports item visits per pass."
  ([items target] (hpack items target {}))
  ([items target opts] (pack items target opts true)))


(defn vpack
  "Pack a vector of TeX tuples vertically. The first box supplies the
  baseline. With no boxes, the baseline is at the bottom edge.
  See hpack for placements and options."
  ([items target] (vpack items target {}))
  ([items target opts] (pack items target opts false)))
