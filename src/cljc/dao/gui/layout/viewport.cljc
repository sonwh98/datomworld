(ns dao.gui.layout.viewport
  "Guarded persistent chunked extent index API and virtualized viewport
   windows (dao.gui.v2 §3.2). Every public entry point validates inputs and
   degrades safely without throwing; the O(log N) delegation itself lives in
   `dao.gui.layout.index`."
  (:require [dao.gui.layout.index :as index]
            [dao.gui.layout.units :as units]))


(def ^:private index-leaf-size 32)
(def ^:private index-fanout 16)
(def ^:private index-max-ticks 1000000000000000)
(def ^:private index-max-capacity 9007199254740992)
(def ^:private index-max-depth 16)


(defn- valid-index-capacity?
  [cap]
  (and (integer? cap)
       (<= index-leaf-size cap index-max-capacity)
       (loop [c index-leaf-size]
         (cond
           (= c cap) true
           (> c cap) false
           :else (recur (* c index-fanout))))))


(defn- valid-index-node-shallow?
  [node spacing capacity]
  (and (map? node)
       (let [rows (:rows node)
             ticks (:ticks node)
             stride (:stride node)
             strides (:strides node)
             children (:children node)]
         (and (integer? rows) (pos? rows)
              (integer? ticks) (pos? ticks)
              (>= (- ticks spacing) rows)
              (<= (- ticks spacing) index-max-ticks)
              (cond
                (and (some? stride) (nil? strides) (nil? children))
                (and (integer? stride)
                     (> stride spacing)
                     (= (quot ticks rows) stride)
                     (zero? (rem ticks rows))
                     (or (nil? capacity) (<= rows capacity)))

                (and (vector? strides) (nil? stride) (nil? children))
                (and (<= 1 rows index-leaf-size)
                     (= (count strides) rows)
                     (or (nil? capacity) (= capacity index-leaf-size))
                     (every? #(and (integer? %) (> % spacing)) strides)
                     (= ticks (reduce + 0 strides)))

                (and (vector? children) (nil? stride) (nil? strides))
                (and (<= 1 (count children) index-fanout)
                     (integer? capacity)
                     (> capacity index-leaf-size)
                     (every? #(and (map? %)
                                   (integer? (:rows %)) (pos? (:rows %))
                                   (integer? (:ticks %)) (pos? (:ticks %)))
                             children)
                     (= rows (reduce + 0 (map :rows children)))
                     (= ticks (reduce + 0 (map :ticks children))))

                :else false)))))


(defn- index-total-ticks
  [idx]
  (if-let [root (:root idx)]
    (- (:ticks root) (:spacing idx))
    0))


(defn- index-query-ticks
  [value upper]
  (let [upper-units (if (zero? upper) 0.0 (/ (double upper) units/micro-scale))
        clamped (max 0.0 (min (double value) upper-units))]
    (units/round-even (* clamped units/micro-scale))))


(defn- valid-index-path-for-row?
  [root spacing capacity target-row]
  (loop [node root, cap capacity, row 0, depth 0]
    (and (<= depth index-max-depth)
         (valid-index-node-shallow? node spacing cap)
         (if-let [children (:children node)]
           (let [child-cap (quot cap index-fanout)
                 remaining (- target-row row)
                 found (loop [slot 0, acc-rows 0]
                         (when (< slot (count children))
                           (let [c (nth children slot)
                                 next-rows (+ acc-rows (:rows c))]
                             (if (< remaining next-rows)
                               [c (+ row acc-rows)]
                               (recur (inc slot) next-rows)))))]
             (when-let [[child child-row] found]
               (recur child child-cap child-row (inc depth))))
           true))))


(defn- locate-valid-row-at-ticks
  "Walk the O(log N) path to `target-ticks`, validating every visited node.
   Returns the row index when the path is valid, or nil if any visited node is malformed."
  [root spacing capacity target-ticks]
  (loop [node root, cap capacity, row 0, ticks 0, depth 0]
    (when (and (<= depth index-max-depth)
               (valid-index-node-shallow? node spacing cap))
      (let [remaining (- target-ticks ticks)]
        (if-let [children (:children node)]
          (let [child-cap (quot cap index-fanout)
                found (loop [slot 0, acc-rows 0, acc-ticks 0]
                        (when (< slot (count children))
                          (let [c (nth children slot)
                                next-ticks (+ acc-ticks (:ticks c))]
                            (if (< remaining next-ticks)
                              [c (+ row acc-rows) (+ ticks acc-ticks)]
                              (recur (inc slot) (+ acc-rows (:rows c)) next-ticks)))))]
            (when-let [[child child-row child-ticks] found]
              (recur child child-cap child-row child-ticks (inc depth))))
          (if-let [stride (:stride node)]
            (+ row (min (dec (:rows node)) (quot remaining stride)))
            (let [strides (:strides node)
                  n (count strides)]
              (loop [slot 0, prefix 0]
                (if (< slot n)
                  (let [end (+ prefix (nth strides slot))]
                    (if (< remaining end)
                      (+ row slot)
                      (recur (inc slot) end)))
                  (+ row (dec n)))))))))))


(defn- valid-index-row-range?
  "Validate all nodes intersecting `[lo .. hi]` (inclusive) in O(log N + K / 32)."
  [node spacing capacity lo hi depth]
  (and (<= depth index-max-depth)
       (valid-index-node-shallow? node spacing capacity)
       (if-let [children (:children node)]
         (let [child-cap (quot capacity index-fanout)]
           (loop [slot 0, acc-rows 0]
             (if (< slot (count children))
               (let [c (nth children slot)
                     c-lo acc-rows
                     c-hi (+ acc-rows (:rows c) -1)]
                 (if (or (< c-hi lo) (> c-lo hi))
                   (recur (inc slot) (+ acc-rows (:rows c)))
                   (and (valid-index-row-range? c spacing child-cap
                                                (max 0 (- lo c-lo))
                                                (min (dec (:rows c)) (- hi c-lo))
                                                (inc depth))
                        (recur (inc slot) (+ acc-rows (:rows c))))))
               true)))
         true)))


(defn extent-index?
  "True when x is a structurally valid persistent chunked prefix-sum extent
   index (header, capacity, and root invariants verified in O(1))."
  [x]
  (and (map? x)
       (contains? x :root)
       (contains? x :spacing)
       (contains? x :estimated?)
       (let [spacing (:spacing x)
             capacity (:capacity x)
             root (:root x)]
         (and (integer? spacing)
              (<= 0 spacing index-max-ticks)
              (boolean? (:estimated? x))
              (or (nil? capacity) (valid-index-capacity? capacity))
              (or (nil? root)
                  (valid-index-node-shallow? root spacing capacity))))))


(defn- empty-invalid-index
  [detail]
  (assoc (index/build-index [])
         :diagnostics [(merge {:type :dao.gui.layout/invalid-index} detail)]))


(defn- invalid-window-result
  ([] (invalid-window-result {}))
  ([detail]
   {:first nil :last nil :rows [] :total-extent 0.0 :estimated? false
    :diagnostics [(merge {:type :dao.gui.layout/invalid-index} detail)]}))


(defn build-index
  "Build a persistent chunked prefix-sum extent index in O(N) from extents in
   row order, delegating to `dao.gui.layout.index/build-index`.
   Invalid inputs degrade safely to an empty index carrying `:diagnostics`
   without throwing."
  ([extents] (build-index extents {}))
  ([extents opts]
   (if (and (sequential? extents) (or (nil? opts) (map? opts)))
     (try
       (index/build-index extents (or opts {}))
       (catch #?(:cljd Object :jolt Exception :cljs :default :clj Exception) e
         (empty-invalid-index {:message (ex-message e) :data (ex-data e)})))
     (empty-invalid-index {:extents-valid? (sequential? extents)
                           :opts-valid? (or (nil? opts) (map? opts))}))))


(defn update-extent
  "Persistently replace row `i`'s extent in O(log N), delegating to
   `dao.gui.layout.index/update-extent`. Invalid inputs degrade safely
   without throwing."
  [idx i extent]
  (if (and (extent-index? idx)
           (some? (:root idx))
           (integer? i)
           (<= 0 i)
           (< i (:rows (:root idx)))
           (number? extent)
           (units/finite-number? extent)
           (pos? (double extent))
           (valid-index-path-for-row? (:root idx) (:spacing idx) (:capacity idx) i))
    (try
      (index/update-extent idx i extent)
      (catch #?(:cljd Object :jolt Exception :cljs :default :clj Exception) _
        idx))
    (if (extent-index? idx)
      idx
      (empty-invalid-index {:reason :invalid-index}))))


(defn preserve-anchor
  "Return a corrected scroll offset preserving `[anchor-row-id intra-row-offset]`
   across index replacement, delegating to `dao.gui.layout.index/preserve-anchor`.
   Invalid inputs degrade safely to 0.0 without throwing."
  [old-index new-index scroll-offset anchor-row-id row-id->index]
  (if (and (extent-index? old-index)
           (extent-index? new-index)
           (number? scroll-offset)
           (== scroll-offset scroll-offset))
    (let [old-root (:root old-index)
          new-root (:root new-index)
          row-map (if (map? row-id->index) row-id->index {})
          row (get row-map anchor-row-id)
          old-ok? (if old-root
                    (let [old-total (index-total-ticks old-index)
                          old-q (index-query-ticks scroll-offset old-total)]
                      (some? (locate-valid-row-at-ticks old-root (:spacing old-index)
                                                        (:capacity old-index)
                                                        (min old-q (dec old-total)))))
                    true)
          new-ok? (if (and new-root (integer? row) (<= 0 row) (< row (:rows new-root)))
                    (valid-index-path-for-row? new-root (:spacing new-index)
                                               (:capacity new-index) row)
                    true)]
      (if (and old-ok? new-ok?)
        (try
          (index/preserve-anchor old-index new-index scroll-offset anchor-row-id row-map)
          (catch #?(:cljd Object :jolt Exception :cljs :default :clj Exception) _
            0.0))
        0.0))
    0.0))


(defn offset-of
  "Return row `i`'s cumulative prefix offset in O(log N) (`i == row-count`
   returns total extent), delegating to `dao.gui.layout.index/row->offset`.
   Invalid inputs return nil without throwing."
  [idx i]
  (when (and (extent-index? idx)
             (integer? i)
             (let [rows (:rows (:root idx) 0)]
               (and (<= 0 i rows)
                    (or (= i rows)
                        (valid-index-path-for-row? (:root idx) (:spacing idx)
                                                   (:capacity idx) i)))))
    (try
      (index/row->offset idx i)
      (catch #?(:cljd Object :jolt Exception :cljs :default :clj Exception) _
        nil))))


(defn index-at-offset
  "Return `{:row :row-offset :intra-offset}` at `offset` in O(log N), delegating
   to `dao.gui.layout.index/offset->row`. Empty or invalid inputs return nil
   without throwing."
  [idx offset]
  (when (and (extent-index? idx)
             (some? (:root idx))
             (number? offset)
             (== offset offset))
    (let [total (index-total-ticks idx)
          q (index-query-ticks offset total)]
      (when (some? (locate-valid-row-at-ticks (:root idx) (:spacing idx)
                                              (:capacity idx) (min q (dec total))))
        (try
          (index/offset->row idx offset)
          (catch #?(:cljd Object :jolt Exception :cljs :default :clj Exception) _
            nil))))))


(defn total-extent
  "Return the total extent of `idx` (number for exact index, or
   `{:total-extent n :estimated? true}` for estimated index), delegating to
   `dao.gui.layout.index/total-extent`. Invalid indexes return 0.0 without throwing."
  [idx]
  (if (extent-index? idx)
    (try
      (index/total-extent idx)
      (catch #?(:cljd Object :jolt Exception :cljs :default :clj Exception) _
        0.0))
    0.0))


(defn- boundary
  [n pred]
  (loop [lo 0, hi n]
    (if (< lo hi)
      (let [mid (quot (+ lo hi) 2)]
        (if (pred mid) (recur lo mid) (recur (inc mid) hi)))
      lo)))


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
  ([idx offset height overscan]
   (if (and (extent-index? idx)
            (number? offset) (== offset offset)
            (number? height) (== height height)
            (integer? overscan) (<= 0 overscan))
     (let [root (:root idx)
           total (index-total-ticks idx)
           start (index-query-ticks offset total)
           end (min total (+ start (index-query-ticks height total)))
           valid? (if (and root (< start end))
                    (let [r0 (locate-valid-row-at-ticks root (:spacing idx) (:capacity idx) start)
                          r1 (locate-valid-row-at-ticks root (:spacing idx) (:capacity idx) (dec end))]
                      (and (some? r0) (some? r1)
                           (valid-index-row-range?
                             root (:spacing idx) (:capacity idx)
                             (max 0 (- r0 overscan))
                             (min (dec (:rows root)) (+ r1 overscan))
                             0)))
                    true)]
       (if valid?
         (try
           (index/window idx offset height overscan)
           (catch #?(:cljd Object :jolt Exception :cljs :default :clj Exception) e
             (invalid-window-result {:message (ex-message e)})))
         (invalid-window-result {:reason :corrupt-index-node})))
     (invalid-window-result)))
  ([n extent offset height overscan]
   (cond
     (extent-index? extent)
     (let [win (window extent offset height overscan)
           rows (:rows win)
           row-count (:rows (:root extent) 0)
           total (index-total-ticks extent)
           start (cond
                   (:diagnostics win) 0
                   (zero? row-count) 0
                   (not (and (number? offset) (== offset offset))) 0
                   :else
                   (let [q (index-query-ticks offset total)]
                     (if (>= q total)
                       row-count
                       (or (:row (index-at-offset extent offset)) 0))))]
       (cond-> {:position (fn [i] (or (offset-of extent i) 0.0))
                :start start
                :indices (mapv :index rows)
                :first (:first win)
                :last (:last win)
                :rows rows
                :total-extent (:total-extent win)
                :estimated? (:estimated? win)}
         (:diagnostics win) (assoc :diagnostics (:diagnostics win))))

     (map? extent)
     (assoc (invalid-window-result {:reason :invalid-index})
            :position (fn [_] 0.0)
            :start 0
            :indices [])

     :else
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
                   [])}))))
