(ns dao.gui.layout
  "TeX packing, BoxConstraints lowering, bounded flex/grid allocation,
   baseline-first metrics, sizing dependency detection, and thin delegators
   for the extent-index viewport API (`dao.gui.layout.viewport`), pixel-grid
   snapping (`dao.gui.layout.pixel-grid`), and micro-unit arithmetic
   (`dao.gui.layout.units`)."
  (:require [dao.gui.layout.units :as units]
            [dao.gui.layout.viewport :as viewport]))


;; TeX packing arithmetic. Micro-unit constants and rounding live in
;; `dao.gui.layout.units`; the penalty domain and glue orders are TeX-specific.
(def ^:private max-penalty-cost 9007199254740991)
(def ^:private glue-orders [0 :fil :fill :filll])
(def ^:private order-rank {0 0, :fil 1, :fill 2, :filll 3})
(def ^:private zero-orders [0.0 0.0 0.0 0.0])
(def ^:private bound-epsilon 1e-12)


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
          (not (and (units/dimension? width) (units/dimension? height) (units/dimension? depth)))
          :dao.gui.layout/invalid-dimension))

      :glue
      (let [[_ natural stretch stretch-order shrink shrink-order] item]
        (cond
          (not= 6 (count item)) :dao.gui.layout/invalid-arity
          (not (and (units/dimension? natural) (units/dimension? stretch) (units/dimension? shrink)))
          :dao.gui.layout/invalid-dimension
          (not (and (contains? order-rank stretch-order) (contains? order-rank shrink-order)))
          :dao.gui.layout/invalid-glue-order))

      :penalty
      (let [[_ width cost flagged?] item]
        (cond
          (not= 4 (count item)) :dao.gui.layout/invalid-arity
          (not (units/dimension? width)) :dao.gui.layout/invalid-dimension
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
    (not (or (unbounded? target) (units/dimension? target))) :dao.gui.layout/invalid-target
    (not (units/dimension? (:min-extent opts 0))) :dao.gui.layout/invalid-min-extent
    (not (units/dimension? (:tolerance opts 10000))) :dao.gui.layout/invalid-tolerance))


(defn- natural-glue
  [diagnostics]
  {:direction :natural :order nil :ratio 0.0
   :badness 0 :residual 0.0 :diagnostics diagnostics})


(defn- ordinary-badness
  [ratio]
  (if (>= ratio 5.0)
    10000
    (min 10000 (units/round-even (* 100.0 ratio ratio ratio)))))


(defn- resolve-glue
  "Returns the glue decision, signed adjustment and reached boundary in units/micro-units."
  [{:keys [natural stretch shrink]} target opts]
  (let [natural-ticks (units/round-even natural)
        target-ticks (if (unbounded? target)
                       (max natural-ticks (units/round-even (units/micro-units (:min-extent opts 0))))
                       (units/round-even (units/micro-units target)))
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
                          ordinary-shrink? (double (units/round-even (nth totals rank)))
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
                  :residual (units/layout-units (- target-ticks natural-ticks)))
           0.0 natural-ticks]
          (let [badness (cond
                          (nil? rank) 10000
                          (zero? rank) (ordinary-badness ratio)
                          :else 0)
                reached (if (and (some? rank) (not capped?))
                          target-ticks
                          (+ natural-ticks adjustment))
                residual (units/layout-units (- target-ticks reached))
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
                        (when-not (and (units/dimension? natural)
                                       (vector? stretch) (= 4 (count stretch))
                                       (every? units/dimension? stretch)
                                       (vector? shrink) (= 4 (count shrink))
                                       (every? units/dimension? shrink))
                          :dao.gui.layout/invalid-totals))]
       (natural-glue [{:type error}])
       (first (resolve-glue {:natural (units/micro-units natural)
                             :stretch (mapv units/micro-units stretch)
                             :shrink (mapv units/micro-units shrink)}
                            target opts))))))


(defn- item-extent
  [horizontal? [tag a b c d]]
  (case tag
    :box (if horizontal? (units/micro-units b) (+ (units/micro-units c) (units/micro-units d)))
    :glue (units/micro-units a)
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
                          (max width (units/micro-units b))
                          (max height (units/micro-units c)) (max depth (units/micro-units d))
                          diagnostics)
              :glue (recur (inc index) natural
                           (update stretch (get order-rank c) + (units/micro-units b))
                           (update shrink (get order-rank e) + (units/micro-units d))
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
                           (+ weight (units/micro-units (if stretching? b d)))
                           weight)
                  ;; Derive the adjustment from the prefix share so the last
                  ;; eligible glue ends at the same boundary as the solver.
                  applied (if (zero? coefficient) 0.0 (* adjustment (/ weight coefficient)))
                  end (units/round-even (if (and (== (first next-natural) (:natural totals))
                                                 (== weight coefficient))
                                          reached
                                          (+ (first next-natural) applied)))
                  placement {:index index :kind tag
                             :offset (units/layout-units start) :extent (units/layout-units (- end start))}
                  placement (if box?
                              (assoc placement :id a
                                     :x (if horizontal? (units/layout-units start) 0.0)
                                     :y (units/layout-units (if horizontal?
                                                              (- (units/round-even (:height totals))
                                                                 (units/round-even (units/micro-units c)))
                                                              start)))
                              placement)
                  baseline (if (and (not horizontal?) box? (nil? baseline))
                             (if (zero? d) end
                                 (units/round-even (+ (first (add-natural natural (units/micro-units c)))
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
      (if (or (> natural units/max-micro-units)
              (and horizontal? (> (+ height depth) units/max-micro-units))
              (some #(> % units/max-micro-units) stretch)
              (some #(> % units/max-micro-units) shrink))
        (empty-pack (conj diagnostics {:type :dao.gui.layout/numeric-range}))
        (let [[glue :as solution] (resolve-glue totals target opts)
              {:keys [end baseline placements placed]} (place-items items horizontal? totals solution)]
          (cond-> {:extent (units/layout-units end) :natural (units/layout-units (units/round-even natural))
                   :height (units/layout-units (if horizontal? (units/round-even height) baseline))
                   :depth (units/layout-units (if horizontal? (units/round-even depth) (- end baseline)))
                   :width (units/layout-units (if horizontal? end (units/round-even width)))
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


;; =============================================================================
;; BoxConstraints & Alignment Lowering
;; =============================================================================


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


(defn- alignment
  [align spare n]
  (case align
    :center [(double (/ spare 2)) 0]
    :end [spare 0]
    :space-between [0 (if (> n 1) (double (/ spare (dec n))) 0)]
    :space-around (if (pos? n) [(double (/ spare (* 2 n))) (double (/ spare n))] [0 0])
    :space-evenly (let [gap (double (/ spare (inc n)))] [gap gap])
    [0 0]))


(defn align-items
  "Lower main-axis :main-align and rigid :gap onto TeX glue tuples surrounding
  and interleaving boxes for hpack/vpack."
  ([boxes align] (align-items boxes align 0))
  ([boxes align gap]
   (let [n (count boxes)
         gap (double (or gap 0))
         gap-glue (when (pos? gap) [:glue gap 0 0 0 0])
         fil-1 [:glue 0 1 :fil 0 0]
         fil-2 [:glue 0 2 :fil 0 0]]
     (if (zero? n)
       []
       (let [leading (case align
                       (:end :center :space-around :space-evenly) [fil-1]
                       [])
             trailing (case align
                        (:start nil :center :space-around :space-evenly) [fil-1]
                        :space-between (if (= 1 n) [fil-1] [])
                        [])
             inter (case align
                     :space-between fil-1
                     :space-around fil-2
                     :space-evenly fil-1
                     nil)]
         (loop [i 0, acc (vec leading)]
           (if (< i n)
             (let [acc (conj acc (nth boxes i))
                   acc (if (< (inc i) n)
                         (cond-> acc
                           gap-glue (conj gap-glue)
                           inter (conj inter))
                         acc)]
               (recur (inc i) acc))
             (into acc trailing))))))))


;; =============================================================================
;; Bounded O(n log n) Flex & Grid Track Allocator
;; =============================================================================


(defn- positive-finite?
  [x]
  (and (units/finite-number? x) (pos? (double x))))


(defn- nonneg-finite?
  [x]
  (and (units/finite-number? x) (not (neg? (double x)))))


(defn- flex-item-error
  [index {b :basis lo :min hi :max g :grow s :shrink :as item}]
  (let [bv (if (nil? b) 0.0 b)
        lov (if (nil? lo) 0.0 lo)
        gv (if (nil? g) 0.0 g)
        sv (if (nil? s) 1.0 s)]
    (cond
      (not (map? item))
      {:type :dao.gui.layout/invalid-tuple :index index}

      (or (not (number? bv)) (not (number? lov)) (not (number? gv)) (not (number? sv))
          (and (not (unbounded? hi)) (not (number? hi))))
      {:type :dao.gui.layout/invalid-dimension :index index}

      (or (not (units/finite-number? bv)) (not (units/finite-number? lov))
          (not (units/finite-number? gv)) (not (units/finite-number? sv))
          (and (not (unbounded? hi)) (not (units/finite-number? hi)))
          (not (units/finite-number? (* (double bv) (double sv)))))
      {:type :dao.gui.layout/numeric-range :index index}

      (or (neg? (double bv)) (neg? (double lov)) (neg? (double gv)) (neg? (double sv))
          (and (not (unbounded? hi)) (neg? (double hi))))
      {:type :dao.gui.layout/invalid-dimension :index index})))


(defn- normalize-flex-item
  [{b :basis lo :min hi :max g :grow s :shrink}]
  (let [basis (double (max 0.0 (or b 0.0)))
        lo (double (max 0.0 (or lo 0.0)))
        hi (if (unbounded? hi)
             :unbounded
             (double (max lo (double hi))))
        hypo (clamp-size basis lo hi)
        grow (double (max 0.0 (or g 0.0)))
        shrink (double (max 0.0 (if (nil? s) 1.0 s)))]
    {:basis basis :min lo :max hi :hypo hypo :grow grow :shrink shrink
     :shrink-w (* basis shrink)}))


(defn- rescale-direction-weights
  "Normalize extreme weight magnitudes (> 1e150 or < 1e-150) by max-w so sums
  and reciprocals stay strictly finite and scale-invariant. Returns
  {:items rescaled} or {:error :dao.gui.layout/numeric-range} if any positive
  weight underflows to zero under rescaling."
  [items growing?]
  (let [k (if growing? :grow :shrink-w)
        max-w (reduce (fn [m item] (max m (double (get item k)))) 0.0 items)]
    (if (and (pos? max-w) (or (> max-w 1e150) (< max-w 1e-150)))
      (let [rescaled
            (loop [i 0, n (count items), acc []]
              (if (< i n)
                (let [item (nth items i)
                      w (double (get item k))]
                  (if (pos? w)
                    (let [nw (/ w max-w)]
                      (if-not (positive-finite? nw)
                        nil
                        (recur (inc i) n (conj acc (assoc item k nw)))))
                    (recur (inc i) n (conj acc item))))
                acc))]
        (if rescaled
          {:items rescaled}
          {:error :dao.gui.layout/numeric-range}))
      {:items items})))


(defn- weight-bin
  "Map a positive finite weight into an integer power-of-1024 scale bucket
  so large weights never absorb or cancel tiny weights during sweep updates."
  [w]
  (if-not (positive-finite? w)
    0
    (let [v (double w)]
      (cond
        (>= v 1.0)
        (loop [x v, b 0]
          (if (and (>= x 1024.0) (< b 128))
            (recur (/ x 1024.0) (inc b))
            b))
        :else
        (loop [x v, b 0]
          (if (and (< x 1.0) (> b -128))
            (recur (* x 1024.0) (dec b))
            b))))))


(defn- bag-add
  [bag w]
  (if-not (positive-finite? w)
    bag
    (let [v (double w)
          b (weight-bin v)
          [cnt total] (get bag b [0 0.0])]
      (assoc bag b [(inc cnt) (+ total v)]))))


(defn- bag-remove
  [bag w]
  (if-not (positive-finite? w)
    bag
    (let [v (double w)
          b (weight-bin v)
          [cnt total] (get bag b [0 0.0])
          next-cnt (dec cnt)]
      (if (<= next-cnt 0)
        (dissoc bag b)
        (assoc bag b [next-cnt (max 0.0 (- total v))])))))


(defn- bag-sum
  [bag]
  (if (empty? bag)
    0.0
    (reduce (fn [acc k] (+ acc (second (get bag k))))
            0.0
            (sort (keys bag)))))


(defn- solve-grow-bounded
  [items hypo-sum target]
  (let [n (count items)
        ;; Single O(n) pass to test unconstrained fast path.
        [any-below-min? w-bag]
        (loop [i 0, below? false, bag {}]
          (if (< i n)
            (let [{:keys [basis min max grow]} (nth items i)]
              (if (pos? grow)
                (let [saturated? (and (not= :unbounded max) (>= basis max))]
                  (recur (inc i)
                         (or below? (< basis min))
                         (if (or saturated? (< basis min)) bag (bag-add bag grow))))
                (recur (inc i) below? bag)))
            [below? bag]))
        total-w (bag-sum w-bag)
        fast-result
        (when-not any-below-min?
          (cond
            (not (units/finite-number? total-w))
            {:error :dao.gui.layout/numeric-range :events 0 :sorted? false}

            (zero? total-w)
            {:states (mapv (fn [{:keys [hypo]}] [:frozen hypo]) items)
             :events 0 :sorted? false}

            :else
            (let [lam0 (/ (- target hypo-sum) total-w)]
              (if-not (units/finite-number? lam0)
                {:error :dao.gui.layout/numeric-range :events 0 :sorted? false}
                (let [fits? (loop [i 0]
                              (if (< i n)
                                (let [{:keys [basis max grow]} (nth items i)]
                                  (if (and (pos? grow)
                                           (not= :unbounded max)
                                           (< basis max)
                                           (> (+ basis (* lam0 grow)) (+ max bound-epsilon)))
                                    false
                                    (recur (inc i))))
                                true))]
                  (when fits?
                    {:states (mapv (fn [{:keys [basis min max hypo grow]}]
                                     (if (and (pos? grow)
                                              (or (= :unbounded max) (< basis max)))
                                       (let [v (+ basis (* lam0 grow))]
                                         (if (and (not= :unbounded max) (>= v (- max bound-epsilon)))
                                           [:frozen max]
                                           [:active basis grow min max]))
                                       [:frozen hypo]))
                                   items)
                     :events 0 :sorted? false}))))))]
    (if fast-result
      fast-result
      ;; O(n log n) sorted saturation threshold sweep with scale-bucketed active weights.
      (let [[events bag0 c0]
            (loop [i 0, evs [], bag {}, c 0]
              (if (< i n)
                (let [{:keys [basis min max grow]} (nth items i)]
                  (cond
                    (or (zero? grow)
                        (and (not= :unbounded max) (>= basis max)))
                    (recur (inc i) evs bag c)

                    (< basis min)
                    (if (or (= :unbounded max) (< min max))
                      (let [enter (/ (- min basis) grow)
                            evs (conj evs [enter :enter grow])
                            evs (if (not= :unbounded max)
                                  (conj evs [(/ (- max basis) grow) :exit grow])
                                  evs)]
                        (recur (inc i) evs bag c))
                      (recur (inc i) evs bag c))

                    :else
                    (let [evs (if (not= :unbounded max)
                                (conj evs [(/ (- max basis) grow) :exit grow])
                                evs)]
                      (recur (inc i) evs (bag-add bag grow) (inc c)))))
                [evs bag c]))
            event-count (count events)
            sorted-events (vec (sort-by first events))
            lam-star
            (loop [i 0, m event-count, prev-l 0.0, cur-f hypo-sum, cur-bag bag0, cur-c c0]
              (let [cur-s (bag-sum cur-bag)]
                (if (< i m)
                  (let [le (first (nth sorted-events i))
                        next-f (+ cur-f (* cur-s (- le prev-l)))]
                    (if (and (pos? cur-c) (pos? cur-s) (>= next-f target))
                      (+ prev-l (/ (- target cur-f) cur-s))
                      ;; Apply all events sharing threshold le without cross-scale cancellation.
                      (let [[j next-bag next-c]
                            (loop [j i, b cur-bag, c cur-c]
                              (if (and (< j m) (== le (first (nth sorted-events j))))
                                (let [[_ kind w] (nth sorted-events j)]
                                  (if (= :enter kind)
                                    (recur (inc j) (bag-add b w) (inc c))
                                    (recur (inc j) (bag-remove b w) (dec c))))
                                [j b c]))]
                        (recur j m le next-f next-bag next-c))))
                  (if (and (pos? cur-c) (pos? cur-s))
                    (+ prev-l (/ (- target cur-f) cur-s))
                    prev-l))))]
        (if-not (units/finite-number? lam-star)
          {:error :dao.gui.layout/numeric-range :events event-count :sorted? (pos? event-count)}
          {:states (mapv (fn [{:keys [basis min max hypo grow]}]
                           (cond
                             (or (zero? grow)
                                 (and (not= :unbounded max) (>= basis max)))
                             [:frozen hypo]

                             :else
                             (let [v (+ basis (* lam-star grow))]
                               (cond
                                 (<= v (+ min bound-epsilon)) [:frozen min]
                                 (and (not= :unbounded max) (>= v (- max bound-epsilon))) [:frozen max]
                                 :else [:active basis grow min max]))))
                         items)
           :events event-count :sorted? (pos? event-count)})))))


(defn- solve-shrink-bounded
  [items hypo-sum target]
  (let [n (count items)
        [any-above-max? w-bag]
        (loop [i 0, above? false, bag {}]
          (if (< i n)
            (let [{:keys [basis min max shrink-w]} (nth items i)
                  w shrink-w]
              (if (pos? w)
                (let [at-min? (<= basis min)
                      above-m? (and (not= :unbounded max) (> basis max))]
                  (recur (inc i)
                         (or above? above-m?)
                         (if (or at-min? above-m?) bag (bag-add bag w))))
                (recur (inc i) above? bag)))
            [above? bag]))
        total-w (bag-sum w-bag)
        fast-result
        (when-not any-above-max?
          (cond
            (not (units/finite-number? total-w))
            {:error :dao.gui.layout/numeric-range :events 0 :sorted? false}

            (zero? total-w)
            {:states (mapv (fn [{:keys [hypo]}] [:frozen hypo]) items)
             :events 0 :sorted? false}

            :else
            (let [lam0 (/ (- hypo-sum target) total-w)]
              (if-not (units/finite-number? lam0)
                {:error :dao.gui.layout/numeric-range :events 0 :sorted? false}
                (let [fits? (loop [i 0]
                              (if (< i n)
                                (let [{:keys [basis min shrink-w]} (nth items i)
                                      w shrink-w]
                                  (if (and (pos? w)
                                           (> basis min)
                                           (< (- basis (* lam0 w)) (- min bound-epsilon)))
                                    false
                                    (recur (inc i))))
                                true))]
                  (when fits?
                    {:states (mapv (fn [{:keys [basis min max hypo shrink-w]}]
                                     (let [w shrink-w]
                                       (if (and (pos? w) (> basis min))
                                         (let [v (- basis (* lam0 w))]
                                           (if (<= v (+ min bound-epsilon))
                                             [:frozen min]
                                             [:active basis w min max]))
                                         [:frozen hypo])))
                                   items)
                     :events 0 :sorted? false}))))))]
    (if fast-result
      fast-result
      ;; O(n log n) sorted saturation threshold sweep with scale-bucketed active weights.
      (let [[events bag0 c0]
            (loop [i 0, evs [], bag {}, c 0]
              (if (< i n)
                (let [{:keys [basis min max shrink-w]} (nth items i)
                      w shrink-w]
                  (cond
                    (or (zero? w) (<= basis min))
                    (recur (inc i) evs bag c)

                    (and (not= :unbounded max) (> basis max))
                    (if (> max min)
                      (let [enter (/ (- basis max) w)
                            exit (/ (- basis min) w)]
                        (recur (inc i)
                               (-> evs (conj [enter :enter w]) (conj [exit :exit w]))
                               bag c))
                      (recur (inc i) evs bag c))

                    :else
                    (let [exit (/ (- basis min) w)]
                      (recur (inc i)
                             (conj evs [exit :exit w])
                             (bag-add bag w) (inc c)))))
                [evs bag c]))
            event-count (count events)
            sorted-events (vec (sort-by first events))
            lam-star
            (loop [i 0, m event-count, prev-l 0.0, cur-g hypo-sum, cur-bag bag0, cur-c c0]
              (let [cur-s (bag-sum cur-bag)]
                (if (< i m)
                  (let [le (first (nth sorted-events i))
                        next-g (- cur-g (* cur-s (- le prev-l)))]
                    (if (and (pos? cur-c) (pos? cur-s) (<= next-g target))
                      (+ prev-l (/ (- cur-g target) cur-s))
                      (let [[j next-bag next-c]
                            (loop [j i, b cur-bag, c cur-c]
                              (if (and (< j m) (== le (first (nth sorted-events j))))
                                (let [[_ kind w] (nth sorted-events j)]
                                  (if (= :enter kind)
                                    (recur (inc j) (bag-add b w) (inc c))
                                    (recur (inc j) (bag-remove b w) (dec c))))
                                [j b c]))]
                        (recur j m le next-g next-bag next-c))))
                  (if (and (pos? cur-c) (pos? cur-s))
                    (+ prev-l (/ (- cur-g target) cur-s))
                    prev-l))))]
        (if-not (units/finite-number? lam-star)
          {:error :dao.gui.layout/numeric-range :events event-count :sorted? (pos? event-count)}
          {:states (mapv (fn [{:keys [basis min max hypo shrink-w]}]
                           (let [w shrink-w]
                             (if (or (zero? w) (<= basis min))
                               [:frozen hypo]
                               (let [v (- basis (* lam-star w))]
                                 (cond
                                   (and (not= :unbounded max) (>= v (- max bound-epsilon)) (> basis max))
                                   [:frozen max]
                                   (<= v (+ min bound-epsilon))
                                   [:frozen min]
                                   :else [:active basis w min max])))))
                         items)
           :events event-count :sorted? (pos? event-count)})))))


(defn- pack-allocated-states
  [states direction target gap horizontal? pack-opts]
  (let [n (count states)
        gap (double (or gap 0.0))
        growing? (= :grow direction)
        shrinking? (= :shrink direction)
        ;; Normalize active weights by max-active-w so neither extreme large
        ;; weights (1e308) nor positive subnormals (1e-320) overflow sums or
        ;; reciprocal scales.
        max-active-w (reduce (fn [m st]
                               (if (= :active (first st)) (max m (double (nth st 2))) m))
                             0.0 states)
        [norm-weights weight-error?]
        (if (pos? max-active-w)
          (loop [i 0, acc [], sum 0.0]
            (if (< i n)
              (let [st (nth states i)]
                (if (= :active (first st))
                  (let [nw (/ (double (nth st 2)) max-active-w)]
                    (if-not (positive-finite? nw)
                      [nil true]
                      (recur (inc i) (conj acc nw) (+ sum nw))))
                  (recur (inc i) (conj acc 0.0) sum)))
              (if-not (units/finite-number? sum)
                [nil true]
                (let [s (if (> sum 1e6) (/ 1e6 sum) 1.0)]
                  [(if (== s 1.0) acc (mapv #(* % s) acc)) false]))))
          [(vec (repeat n 0.0)) false])]
    (if weight-error?
      (let [diags [{:type :dao.gui.layout/numeric-range}]]
        {:sizes [] :offsets [] :frozen (vec (repeat n true))
         :extent 0.0 :pack (empty-pack diags) :diagnostics diags})
      (let [;; Guard against micro-unit rounding flipping direction when all active
            ;; items sit within sub-micro-unit distance of natural sum.
            natural-sum (+ (* gap (max 0 (dec n)))
                           (reduce (fn [acc st] (+ acc (second st))) 0.0 states))
            target-ticks (when-not (unbounded? target) (units/round-even (units/micro-units target)))
            natural-ticks (units/round-even (units/micro-units natural-sum))
            direction-valid? (cond
                               (unbounded? target) false
                               growing? (> target-ticks natural-ticks)
                               shrinking? (< target-ticks natural-ticks)
                               :else false)
            [tuples item-indices]
            (loop [i 0, ts [], idxs []]
              (if (< i n)
                (let [st (nth states i)
                      active? (and direction-valid? (= :active (first st)))
                      tuple (if active?
                              (let [b (second st)
                                    w (nth norm-weights i)]
                                (if growing?
                                  [:glue b w :fil 0 0]
                                  [:glue b 0 0 w :fil]))
                              (let [ext (if (= :active (first st))
                                          (clamp-size (second st) (nth st 3) (nth st 4))
                                          (second st))]
                                (if horizontal?
                                  [:box i ext 0 0]
                                  [:box i 0 ext 0])))
                      ts (conj ts tuple)
                      idxs (conj idxs (dec (count ts)))
                      ts (if (and (pos? gap) (< (inc i) n))
                           (conj ts [:glue gap 0 0 0 0])
                           ts)]
                  (recur (inc i) ts idxs))
                [ts idxs]))
            pack-res (if horizontal?
                       (hpack tuples target pack-opts)
                       (vpack tuples target pack-opts))
            placements (:placements pack-res)
            packing-ok? (and (= (count placements) (count tuples))
                             (not-any? #(= :dao.gui.layout/numeric-range (:type %))
                                       (:diagnostics pack-res)))
            sizes (if packing-ok?
                    (mapv #(:extent (nth placements %)) item-indices)
                    [])
            offsets (if packing-ok?
                      (mapv #(:offset (nth placements %)) item-indices)
                      [])
            frozen (if packing-ok?
                     (mapv #(not (and direction-valid? (= :active (first %)))) states)
                     (vec (repeat n true)))]
        {:sizes sizes :offsets offsets :frozen frozen
         :extent (:extent pack-res) :pack pack-res
         :diagnostics (:diagnostics pack-res)}))))


(defn allocate-flex
  "Bounded O(n log n) flex allocator with O(n) unconstrained fast path.
  Each item is a map {:basis b :min lo :max hi :grow g :shrink s}.
  Resolves min/max freezing via sorted saturation thresholds and delegates
  final unconstrained packing and boundary rounding to hpack/vpack.
  Options: {:gap 0 :axis :horizontal|:vertical :measure-work? false}."
  ([items available] (allocate-flex items available {}))
  ([items available opts]
   (let [n (count items)
         raw-gap (or (:gap opts) 0.0)
         horizontal? (not= :vertical (:axis opts))
         pack-opts (select-keys opts [:measure-work? :tolerance])
         opt-errors (cond-> []
                      (not (or (unbounded? available) (units/dimension? available)))
                      (conj {:type :dao.gui.layout/invalid-target})
                      (not (units/dimension? raw-gap))
                      (conj {:type :dao.gui.layout/invalid-dimension}))
         item-errors (into opt-errors (keep-indexed flex-item-error items))]
     (cond
       (seq item-errors)
       (let [pack-res (empty-pack item-errors)]
         (cond-> {:sizes [] :offsets [] :frozen (vec (repeat n true)) :extent 0.0
                  :pack pack-res :diagnostics item-errors}
           (:measure-work? opts)
           (assoc :work {:items n :events 0 :sorted? false :packing nil})))

       (zero? n)
       (let [pack-res (if horizontal? (hpack [] available pack-opts) (vpack [] available pack-opts))]
         (cond-> {:sizes [] :offsets [] :frozen [] :extent (:extent pack-res)
                  :pack pack-res :diagnostics (:diagnostics pack-res)}
           (:measure-work? opts)
           (assoc :work {:items 0 :events 0 :sorted? false :packing (:work pack-res)})))

       :else
       (let [gap (double raw-gap)
             norm (mapv normalize-flex-item items)
             hypo-sum (reduce + 0.0 (map :hypo norm))
             total-gap (* gap (max 0 (dec n)))]
         (if (or (not (nonneg-finite? hypo-sum))
                 (not (nonneg-finite? total-gap))
                 (> (+ hypo-sum total-gap) units/max-layout-units))
           (let [diags [{:type :dao.gui.layout/numeric-range}]
                 pack-res (empty-pack diags)]
             (cond-> {:sizes [] :offsets [] :frozen (vec (repeat n true)) :extent 0.0
                      :pack pack-res :diagnostics diags}
               (:measure-work? opts)
               (assoc :work {:items n :events 0 :sorted? false :packing nil})))
           (let [[direction solved]
                 (if (unbounded? available)
                   [:natural {:states (mapv (fn [{:keys [hypo]}] [:frozen hypo]) norm)
                              :events 0 :sorted? false}]
                   (let [avail-items (max 0.0 (- (double available) total-gap))
                         target-ticks (units/round-even (units/micro-units avail-items))
                         hypo-ticks (units/round-even (units/micro-units hypo-sum))]
                     (cond
                       (== target-ticks hypo-ticks)
                       [:natural {:states (mapv (fn [{:keys [hypo]}] [:frozen hypo]) norm)
                                  :events 0 :sorted? false}]
                       (> target-ticks hypo-ticks)
                       (let [{:keys [error items]} (rescale-direction-weights norm true)]
                         [:grow (if error
                                  {:error error :events 0 :sorted? false}
                                  (solve-grow-bounded items hypo-sum avail-items))])
                       :else
                       (let [{:keys [error items]} (rescale-direction-weights norm false)]
                         [:shrink (if error
                                    {:error error :events 0 :sorted? false}
                                    (solve-shrink-bounded items hypo-sum avail-items))]))))
                 result (if-let [err (:error solved)]
                          (let [diags [{:type err}]]
                            {:sizes [] :offsets [] :frozen (vec (repeat n true))
                             :extent 0.0 :pack (empty-pack diags) :diagnostics diags})
                          (pack-allocated-states (:states solved) direction
                                                 (if (unbounded? available) :unbounded (double available))
                                                 gap horizontal? pack-opts))]
             (cond-> result
               (:measure-work? opts)
               (assoc :work {:items n :events (:events solved) :sorted? (:sorted? solved)
                             :packing (get-in result [:pack :work])})))))))))


(defn- flex-sizes
  "Resolve flex sizes for bases and flexes against available extent.
  Supports optional :min/:max bounds in each flex map or as a 4th bounds vector
  of [min max] pairs."
  ([bases flexes available] (flex-sizes bases flexes available nil))
  ([bases flexes available bounds]
   (let [n (count bases)
         items (mapv (fn [i]
                       (let [basis (nth bases i)
                             flex (nth flexes i {})
                             [bmin bmax] (when bounds (nth bounds i [0 :unbounded]))
                             lo (or (:min flex) bmin 0)
                             hi (if (contains? flex :max) (:max flex) (if bounds bmax :unbounded))]
                         {:basis basis :min lo :max hi
                          :grow (:grow flex 0) :shrink (:shrink flex 1)}))
                     (range n))]
     (:sizes (allocate-flex items available)))))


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


(defn track-needs-intrinsic?
  "True when a grid track specification depends on intrinsic cell measurement
  given available track extent. Definite :px tracks and bounded :fr tracks with
  definite minimums do not depend on cell content; :auto, [:minmax a b] ranges
  with a != b, and unbounded :fr tracks do."
  ([spec] (track-needs-intrinsic? spec :unbounded))
  ([spec available]
   (cond
     (number? spec) false
     (and (sequential? spec) (= :px (first spec))) false
     (= :auto spec) true
     (and (sequential? spec) (= :fr (first spec))) (unbounded? available)
     (and (sequential? spec) (= :minmax (first spec)))
     (let [[_ a b] spec
           [lo hi fr] (track spec 0)]
       (if (and (not (unbounded? available)) (pos? fr))
         (track-needs-intrinsic? a available)
         (or (track-needs-intrinsic? a available)
             (track-needs-intrinsic? b available)
             (not= lo hi))))
     :else false)))


(defn allocate-tracks
  "Resolve CSS-Grid-class tracks (:px, :auto, :fr, [:minmax a b]) using the
  O(n log n) bounded allocator and delegating final placement to hpack/vpack."
  ([specs intrinsic available gap] (allocate-tracks specs intrinsic available gap {}))
  ([specs intrinsic available gap opts]
   (let [n (count specs)
         parsed (mapv track specs intrinsic)
         bounded? (not (unbounded? available))
         items (mapv (fn [i]
                       (let [[lo hi fr] (nth parsed i)
                             pref (nth intrinsic i 0)]
                         (if (and bounded? (pos? fr))
                           ;; CSS Grid fr tracks allocate from 0 proportional to fr,
                           ;; freezing at their minimum (or optional maximum) bound.
                           {:basis 0.0 :min lo :max hi :grow fr :shrink 0.0}
                           (let [clamped (clamp-size pref lo hi)]
                             {:basis clamped :min clamped :max clamped :grow 0.0 :shrink 0.0}))))
                     (range n))]
     (allocate-flex items available (assoc opts :gap (or gap 0))))))


(defn- tracks
  [specs intrinsic available gap]
  (:sizes (allocate-tracks specs intrinsic available gap)))


;; =============================================================================
;; Baseline-First Propagation & Cap-Height Optical Centering
;; =============================================================================


(defn- valid-cap-height?
  "True when cap-height is finite, strictly positive, and does not exceed ascent."
  [cap ascent]
  (and (units/finite-number? cap)
       (units/finite-number? ascent)
       (let [c (double cap)
             a (double ascent)]
         (and (pos? c) (<= c (+ a bound-epsilon))))))


(defn text-box-metrics
  "Derive canonical baseline-first text box metrics {:width :ascent :depth
  :height :cap-height} from a :measure-text or single-line text measurement.
  Supports explicit :ascent/:descent (or :depth) with optional :leading
  (split evenly or via :leading-top/:leading-bottom), legacy :height/:baseline,
  or plain :height, and preserves validated finite :cap-height when supplied."
  [measured]
  (let [w (units/round-layout (max 0.0 (double (or (:width measured) 0.0))))
        has-ascent? (number? (:ascent measured))
        has-descent? (or (number? (:descent measured)) (number? (:depth measured)))
        leading (double (or (:leading measured) 0.0))
        lead-top (double (or (:leading-top measured) (/ leading 2.0)))
        lead-bottom (double (or (:leading-bottom measured) (- leading lead-top)))
        [raw-ascent raw-depth]
        (cond
          (and has-ascent? has-descent?)
          [(+ (double (:ascent measured)) lead-top)
           (+ (double (or (:descent measured) (:depth measured))) lead-bottom)]

          has-ascent?
          (let [a (+ (double (:ascent measured)) lead-top)
                h (double (or (:height measured) a))]
            [a (max 0.0 (- h a))])

          (number? (:baseline measured))
          (let [h (max 0.0 (double (or (:height measured) (:baseline measured))))
                a (clamp-size (double (:baseline measured)) 0.0 h)]
            [a (max 0.0 (- h a))])

          :else
          [(max 0.0 (double (or (:height measured) 0.0))) 0.0])
        ascent (units/round-layout (max 0.0 raw-ascent))
        depth (units/round-layout (max 0.0 raw-depth))
        height (units/round-layout (+ ascent depth))
        raw-cap (:cap-height measured)
        cap (when (valid-cap-height? raw-cap ascent)
              (units/round-layout (double raw-cap)))]
    (cond-> {:width w :ascent ascent :depth depth :height height}
      cap (assoc :cap-height cap))))


(defn paragraph-box-metrics
  "Derive baseline-first metrics for a shaped paragraph (Rule 4).
  A multiline paragraph exposes its first line's baseline; remaining lines
  and inter-line spacing contribute to :depth. Only single-line paragraphs
  expose validated finite :cap-height for optical centering."
  [shape]
  (let [lines (:lines shape)
        w (units/round-layout (max 0.0 (double (or (:width shape) 0.0))))
        total-h (units/round-layout (max 0.0 (double (or (:height shape) 0.0))))
        first-line (first lines)
        single-line? (<= (count lines) 1)
        first-metrics (when first-line (text-box-metrics first-line))
        ascent (if first-line
                 (units/round-layout (clamp-size (+ (double (or (:y first-line) 0.0))
                                                    (:ascent first-metrics))
                                                 0.0 total-h))
                 (:ascent (text-box-metrics shape)))
        depth (units/round-layout (max 0.0 (- total-h ascent)))
        raw-cap (when single-line?
                  (or (:cap-height first-metrics) (:cap-height shape)))
        cap (when (valid-cap-height? raw-cap ascent)
              (units/round-layout (double raw-cap)))]
    (cond-> {:width w :ascent ascent :depth depth :height total-h}
      cap (assoc :cap-height cap))))


(defn- atomic-box-metrics
  "Rule 2: atomic non-text rectangle defaults to (total-height, 0)."
  [width total-height]
  (let [w (units/round-layout (max 0.0 (double (or width 0.0))))
        h (units/round-layout (max 0.0 (double (or total-height 0.0))))]
    {:width w :ascent h :depth 0.0 :height h}))


(defn pad-box-metrics
  "Rule 3: padding [top right bottom left] adds top above the baseline and
  bottom below it."
  ([metrics padding]
   (let [[t r b l] padding
         w (units/round-layout (+ (double l) (double r) (double (:width metrics 0.0))))
         a (units/round-layout (+ (double t) (double (:ascent metrics (:height metrics 0.0)))))
         d (units/round-layout (+ (double b) (double (:depth metrics 0.0))))]
     {:width w :ascent a :depth d :height (units/round-layout (+ a d))}))
  ([metrics padding outer-width outer-height]
   (let [[t _ b _] padding
         h (units/round-layout (max 0.0 (double outer-height)))
         a (units/round-layout (clamp-size (+ (double t) (double (:ascent metrics (:height metrics 0.0))))
                                           0.0 h))
         d (units/round-layout (max 0.0 (- h a)))]
     {:width (units/round-layout (max 0.0 (double outer-width)))
      :ascent a :depth d :height h
      :natural-depth (units/round-layout (+ (double b) (double (:depth metrics 0.0))))})))


(defn compose-baseline-row
  "Compose baseline-aligned boxes via hpack (Rules 1 & 7):
  H = max h_i, D = max d_i, child i top-relative y = H - h_i, external height = H + D.
  Each entry in boxes is either a TeX [:box id w h d] tuple or a map
  {:id :width :ascent :depth}."
  ([boxes] (compose-baseline-row boxes :unbounded {}))
  ([boxes target] (compose-baseline-row boxes target {}))
  ([boxes target opts]
   (let [tuples (mapv (fn [i b]
                        (if (vector? b)
                          b
                          [:box (get b :id i)
                           (double (or (:width b) 0.0))
                           (double (or (:ascent b) (:height b) 0.0))
                           (double (or (:depth b) 0.0))]))
                      (range (count boxes)) boxes)
         aligned (if (or (:align opts) (pos? (or (:gap opts) 0)))
                   (align-items tuples (:align opts :start) (:gap opts 0))
                   tuples)
         packed (hpack aligned target (select-keys opts [:min-extent :tolerance :measure-work?]))
         box-placements (filterv #(= :box (:kind %)) (:placements packed))]
     {:width (:width packed)
      :ascent (:height packed)
      :depth (:depth packed)
      :height (units/round-layout (+ (:height packed) (:depth packed)))
      :placements box-placements
      :pack packed
      :diagnostics (:diagnostics packed)})))


(defn- cap-height-center-offset
  "Compute the top-relative y offset that optically centers a single-line text
  box on its pinned :cap-height within container-height:
    y = (container-height + cap-height) / 2 - ascent
  so cap-top = y + (ascent - cap-height) and baseline = y + ascent sit
  equidistant from container top and bottom. Falls back cleanly to typographic
  centering when cap-height is non-finite, non-positive, or exceeds ascent."
  ([container-height ascent cap-height]
   (cap-height-center-offset container-height ascent cap-height ascent))
  ([container-height ascent cap-height fallback-height]
   (if (and (units/finite-number? container-height)
            (valid-cap-height? cap-height ascent))
     (units/round-layout (- (/ (+ (double container-height) (double cap-height)) 2.0)
                            (double ascent)))
     (units/round-layout (/ (- (double (or container-height 0.0))
                               (double (or fallback-height ascent 0.0)))
                            2.0)))))


(defn cross-align-offset
  "Compute top-relative cross-axis offset for a child inside container-extent.
  child-metrics may be a numeric extent or a map {:height :ascent :cap-height}.
  For :center and :optical-center, single-line text carrying validated finite
  :cap-height centers optically on cap-height unless (:optical-center? opts) is
  false; invalid cap-height falls back cleanly to typographic centering.
  For :baseline, supply :row-ascent in opts."
  ([align container-extent child-metrics]
   (cross-align-offset align container-extent child-metrics {}))
  ([align container-extent child-metrics opts]
   (let [c-ext (double container-extent)
         metrics-map? (map? child-metrics)
         child-ext (double (if metrics-map? (:height child-metrics 0.0) child-metrics))
         ascent (double (if metrics-map? (get child-metrics :ascent child-ext) child-ext))
         cap (when metrics-map? (:cap-height child-metrics))]
     (case align
       :end (units/round-layout (- c-ext child-ext))
       :center (if (= false (:optical-center? opts))
                 (units/round-layout (/ (- c-ext child-ext) 2.0))
                 ;; cap-height-center-offset owns cap-height validity and its
                 ;; typographic fallback for :center too.
                 (cap-height-center-offset c-ext ascent cap child-ext))
       :optical-center (cap-height-center-offset c-ext ascent cap child-ext)
       :baseline (units/round-layout (- (double (or (:row-ascent opts) ascent)) ascent))
       0.0))))


;; =============================================================================
;; Width-Dependent Sizing Dependency Information
;; =============================================================================


(defn content-bias
  "Derive sizing dependency direction for a primitive node."
  [tag attrs]
  (or (:content-bias attrs)
      (case tag
        (:gui/rich-text :gui/text-area :gui/text-input :gui/wrap) :width-to-height
        :independent)))


(defn detect-sizing-cycle
  "Return a deterministic diagnostic map when a sizing dependency cycle is
  present, or nil otherwise."
  [parent-bias child-bias path]
  (when (or (= :cyclic parent-bias)
            (= :cyclic child-bias)
            (and (= :width-to-height parent-bias) (= :height-to-width child-bias))
            (and (= :height-to-width parent-bias) (= :width-to-height child-bias)))
    {:diagnostic/kind :dao.gui.layout/cyclic-sizing
     :severity :warning
     :parent-bias parent-bias
     :child-bias child-bias
     :path (or path [])}))


;; =============================================================================
;; Persistent Chunked Extent Index & Virtualized Window (dao.gui.v2 §3.2)
;;
;; The guarded extent API (`extent-index?`, `preserve-anchor`, `offset-of`,
;; `index-at-offset`, `total-extent`) and both window paths live in
;; `dao.gui.layout.viewport`; these delegators preserve the historical
;; `dao.gui.layout` entry points with identical arities and behavior.
;; =============================================================================


(defn build-index
  "Build a persistent chunked prefix-sum extent index in O(N) from extents in
   row order, delegating to `dao.gui.layout.index/build-index`.
   Invalid inputs degrade safely to an empty index carrying `:diagnostics`
   without throwing."
  ([extents] (viewport/build-index extents))
  ([extents opts] (viewport/build-index extents opts)))


(defn update-extent
  "Persistently replace row `i`'s extent in O(log N), delegating to
   `dao.gui.layout.index/update-extent`. Invalid inputs degrade safely
   without throwing."
  [idx i extent]
  (viewport/update-extent idx i extent))


(defn window
  "Enumerate the visible viewport window plus overscan.

   4-arity `(window idx offset height overscan)`:
     Queries a persistent chunked prefix-sum extent index built by `build-index`
     in O(log N + V + overscan) via `dao.gui.layout.index/window` with zero O(N)
     rebuild. Invalid index or viewport parameters degrade safely to an empty
     window carrying `:diagnostics` without throwing.

   5-arity `(window n extent offset height overscan)`:
     Backward-compatible entry point accepting fixed numeric `extent`, function
     `extent`, or a persistent chunked extent index in the `extent` slot
     (delegating to O(log N + V + overscan) `index/window`). Malformed index maps
     degrade safely without throwing."
  ([idx offset height overscan] (viewport/window idx offset height overscan))
  ([n extent offset height overscan]
   (viewport/window n extent offset height overscan)))
