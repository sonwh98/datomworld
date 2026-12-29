(ns dao.gui.layout.index
  "Persistent extent geometry for virtual lists and tables. The caller owns
   invalidation by dataset/order, row identity/content, width, shaping, style,
   visibility and managed state. Rebuild for global changes and replace extents
   for local measurements. Indexes are derived data.")

(def ^:private leaf-size 32)
(def ^:private fanout 16)
(def ^:private micro-scale 1e6)
(def ^:private max-ticks 1000000000000000)
(def ^:private max-units (/ max-ticks micro-scale))

(defn- round-even [units]
  (let [scaled (* (double units) micro-scale)
        lower (if (zero? scaled) 0 (long scaled))
        fraction (- scaled lower)]
    (if (or (> fraction 0.5) (and (== fraction 0.5) (odd? lower)))
      (inc lower)
      lower)))

(defn- layout-units [ticks]
  (if (zero? ticks) 0.0 (/ ticks micro-scale)))

(defn- extent-ticks [extent]
  (when-not (and (number? extent) (<= 0 extent max-units))
    (throw (ex-info "Extent or spacing is outside the supported layout range" {:extent extent})))
  (round-even extent))

(defn- stride-ticks [extent spacing]
  (let [ticks (extent-ticks extent)]
    (when-not (pos? ticks)
      (throw (ex-info "Row extent must be at least one micro-unit after rounding" {:extent extent})))
    (+ ticks spacing)))

(defn- query-ticks [value upper]
  (when-not (and (number? value) (== value value))
    (throw (ex-info "Expected a numeric viewport coordinate" {:value value})))
  (round-even (max 0 (min value (layout-units upper)))))

;; Nodes sum content plus following spacing for every row. Only the root's
;; trailing spacing is removed for queries. All stored sums fit in 2e15 ticks.
(defn- check-total [ticks spacing]
  (when (> (- ticks spacing) max-ticks)
    (throw (ex-info "Total extent exceeds the supported layout range" {:max-extent max-units}))))

(defn- leaf [strides]
  {:rows (count strides) :ticks (reduce + 0 strides) :strides strides})

(defn- branch [children]
  (reduce (fn [node child]
            (-> node (update :rows + (:rows child)) (update :ticks + (:ticks child))))
          {:rows 0 :ticks 0 :children children} children))

(defn- uniform-node [rows stride]
  {:rows rows :ticks (* rows stride) :stride stride})

(defn- index-value [root capacity spacing estimated?]
  {:root root :capacity capacity :spacing spacing :estimated? (boolean estimated?)})

(defn build-index
  "Build in O(N) from extents in row order. Supply a positive extent per row
   after rounding. The optional :row-spacing is between rows. An :estimated?
   index uses the supplied values as its current estimates and stays tagged
   across replacements. Rebuild with measured values to declare an exact total.
   The maximum total extent is 1e9 layout units."
  ([extents] (build-index extents {}))
  ([extents {:keys [row-spacing estimated?] :or {row-spacing 0}}]
   (let [spacing (extent-ticks row-spacing)
         leaves (reduce (fn [nodes chunk]
                          (let [node (leaf (reduce (fn [strides extent]
                                                     (conj strides (stride-ticks extent spacing)))
                                                   [] chunk))]
                            (check-total (:ticks node) spacing)
                            (conj nodes node)))
                        [] (partition-all leaf-size extents))]
     (loop [nodes leaves, capacity leaf-size]
       (if (<= (count nodes) 1)
         (index-value (first nodes) capacity spacing estimated?)
         (recur (reduce (fn [parents children]
                          (let [node (branch (vec children))]
                            (check-total (:ticks node) spacing)
                            (conj parents node)))
                        [] (partition-all fanout nodes))
                (* capacity fanout)))))))

(defn fixed-index
  "Build a uniform index in O(1), with the same spacing and estimate options
   as build-index. Replacing an extent expands only its path."
  [item-count item-extent {:keys [row-spacing estimated?] :or {row-spacing 0}}]
  (let [spacing (extent-ticks row-spacing)
        stride (stride-ticks item-extent spacing)]
    (when-not (and (integer? item-count) (<= 0 item-count (quot (+ max-ticks spacing) stride)))
      (throw (ex-info "Invalid row count or total extent" {:item-count item-count})))
    (index-value (when (pos? item-count) (uniform-node item-count stride))
                 nil spacing estimated?)))

(defn- total-ticks [{:keys [root spacing]}]
  (if root (- (:ticks root) spacing) 0))

(defn total-extent
  "Return the exact total as a number, or {:total-extent n :estimated? true}."
  [index]
  (let [total (layout-units (total-ticks index))]
    (if (:estimated? index) {:total-extent total :estimated? true} total)))

(defn- child-at [children slot]
  (nth children slot))

(defn- row-stride [node slot]
  (if-let [stride (:stride node)] stride (nth (:strides node) slot)))

(defn- locate-child [children target by-row?]
  (loop [slot 0, rows 0, ticks 0]
    (let [child (child-at children slot)
          next-rows (+ rows (:rows child))
          next-ticks (+ ticks (:ticks child))]
      (if (< target (if by-row? next-rows next-ticks))
        [child slot rows ticks]
        (recur (inc slot) next-rows next-ticks)))))

;; A cursor holds a leaf, an index within it, and its absolute row and prefix.
;; The path retains the child vectors and slots needed to cross leaf boundaries.
(defn- seek [root target by-row?]
  (loop [node root, row 0, ticks 0, path []]
    (let [remaining (- target (if by-row? row ticks))]
      (if-let [children (:children node)]
        (let [[child slot rows extent] (locate-child children remaining by-row?)]
          (recur child (+ row rows) (+ ticks extent) (conj path [children slot])))
        (let [[slot prefix]
              (if-let [stride (:stride node)]
                (let [slot (if by-row? remaining (quot remaining stride))]
                  [slot (* slot stride)])
                (loop [slot 0, prefix 0]
                  (if (and by-row? (= slot remaining))
                    [slot prefix]
                    (let [end (+ prefix (row-stride node slot))]
                      (if (and (not by-row?) (< remaining end))
                        [slot prefix]
                        (recur (inc slot) end))))))]
          [node slot (+ row slot) (+ ticks prefix) path])))))

(defn offset->row
  "Find the row at offset, clamped to the content bounds. A gap belongs to the
   preceding row. At the total extent, return the last row at its end. An empty
   index returns nil."
  [{:keys [root] :as index} offset]
  (when root
    (let [total (total-ticks index)
          offset (query-ticks offset total)
          [_ _ row start] (seek root (min offset (dec total)) false)]
      {:row row :row-offset (layout-units start) :intra-offset (layout-units (- offset start))})))

(defn- check-row [row limit]
  (when-not (and (integer? row) (<= 0 row) (< row limit))
    (throw (ex-info "Row is outside the index" {:row row :exclusive-limit limit}))))

(defn row->offset
  "Return a row's prefix. The terminal row number (row count) returns the total."
  [{:keys [root] :as index} row]
  (let [rows (:rows root 0)]
    (check-row row (inc rows))
    (layout-units (if (= row rows) (total-ticks index) (nth (seek root row true) 3)))))

(defn- enclosing-capacity [rows]
  (loop [capacity leaf-size]
    (if (<= rows capacity) capacity (recur (* capacity fanout)))))

(defn- uniform-children [rows stride capacity]
  (loop [remaining rows, children []]
    (if (zero? remaining)
      children
      (let [size (min remaining capacity)]
        (recur (- remaining size) (conj children (uniform-node size stride)))))))

(defn- replace-row [node capacity row stride]
  (let [uniform (:stride node)]
    (cond
      (= uniform stride) node
      (= capacity leaf-size)
      (let [strides (or (:strides node) (vec (repeat (:rows node) uniform)))
            previous (row-stride node row)]
        (if (= previous stride)
          node
          (assoc node :strides (assoc strides row stride)
                      :stride nil :ticks (+ (:ticks node) (- stride previous)))))
      :else
      (let [child-capacity (quot capacity fanout)
            children (or (:children node) (uniform-children (:rows node) uniform child-capacity))
            [child slot rows] (locate-child children row true)
            replacement (replace-row child child-capacity (- row rows) stride)]
        (if (identical? child replacement)
          node
          (assoc node :children (assoc children slot replacement)
                      :stride nil :ticks (+ (:ticks node) (- (:ticks replacement) (:ticks child)))))))))

(defn update-extent
  "Persistently replace one row's extent in O(log N), preserving estimate status."
  [{:keys [root capacity spacing] :as index} row new-extent]
  (check-row row (:rows root 0))
  (let [stride (stride-ticks new-extent spacing)
        capacity (or capacity (enclosing-capacity (:rows root)))
        replacement (replace-row root capacity row stride)]
    (check-total (:ticks replacement) spacing)
    (if (identical? root replacement) index (assoc index :root replacement :capacity capacity))))

(defn update-extents
  "Apply [row extent] replacements in order in O(M log N)."
  [index replacements]
  (reduce (fn [result [row extent]] (update-extent result row extent)) index replacements))

(defn- adjacent-leaf [path direction]
  (loop [path path]
    (when-let [[siblings slot] (peek path)]
      (let [next-slot (+ slot direction)]
        (if (<= 0 next-slot (dec (count siblings)))
          (loop [node (child-at siblings next-slot), path (conj (pop path) [siblings next-slot])]
            (if-let [children (:children node)]
              (let [edge (if (pos? direction) 0 (dec (count children)))]
                (recur (child-at children edge) (conj path [children edge])))
              [node path]))
          (recur (pop path)))))))

(defn- move-cursor [[node slot row ticks path] direction]
  (let [next-slot (+ slot direction)
        [next-node next-slot next-path]
        (if (<= 0 next-slot (dec (:rows node)))
          [node next-slot path]
          (when-let [[next-node next-path] (adjacent-leaf path direction)]
            [next-node (if (pos? direction) 0 (dec (:rows next-node))) next-path]))]
    (when next-node
      [next-node next-slot (+ row direction)
       (if (pos? direction)
         (+ ticks (row-stride node slot))
         (- ticks (row-stride next-node next-slot)))
       next-path])))

(defn window
  "Enumerate a half-open viewport and overscan in O(log N + V + overscan).
   Offset is clamped to the content bounds. Overscan is a nonnegative row count.
   :first and :last are inclusive realized row numbers, both nil for no rows.
   Returned row extents describe content; offsets include inter-row spacing."
  [{:keys [root estimated? spacing] :as index} offset viewport-height overscan]
  (when-not (and (integer? overscan) (<= 0 overscan))
    (throw (ex-info "Overscan must be a nonnegative row count" {:overscan overscan})))
  (let [total (total-ticks index)
        start (query-ticks offset total)
        end (min total (+ start (query-ticks viewport-height total)))
        rows (when (< start end)
               (let [visible (seek root start false)
                     first-cursor (loop [cursor visible, remaining (min overscan (nth visible 2))]
                                    (if (zero? remaining)
                                      cursor
                                      (recur (move-cursor cursor -1) (dec remaining))))]
                 (loop [cursor first-cursor, trailing overscan, rows []]
                   (if-let [[node slot row ticks] cursor]
                     (let [past? (>= ticks end)]
                       (if (and past? (zero? trailing))
                         rows
                         (recur (move-cursor cursor 1) (if past? (dec trailing) trailing)
                                (conj rows {:index row :offset (layout-units ticks)
                                            :extent (layout-units (- (row-stride node slot) spacing))}))))
                     rows))))
        rows (or rows [])]
    {:first (:index (first rows)) :last (:index (peek rows)) :rows rows
     :total-extent (layout-units total) :estimated? estimated?}))

(defn preserve-anchor
  "Return a corrected scroll offset. anchor-row-id identifies the row at the
   old scroll offset, and row-id->index is a map of stable IDs to new rows.
   Preserve the intra-row offset up to the new row's end. For a removed anchor
   or an empty old index, clamp the original offset to the new content bounds."
  [old-index new-index scroll-offset anchor-row-id row-id->index]
  (let [old-root (:root old-index)
        new-root (:root new-index)
        total (total-ticks new-index)
        row (get row-id->index anchor-row-id)]
    (if (and old-root (integer? row) (<= 0 row) (< row (:rows new-root 0)))
      (let [old-total (total-ticks old-index)
            old-offset (query-ticks scroll-offset old-total)
            old-start (nth (seek old-root (min old-offset (dec old-total)) false) 3)
            [node slot _ start] (seek new-root row true)
            ;; Keep a shortened anchor inside its row at an interior boundary.
            limit (if (= row (dec (:rows new-root)))
                    (- total start)
                    (dec (row-stride node slot)))]
        (layout-units (+ start (min (- old-offset old-start) limit))))
      (layout-units (query-ticks scroll-offset total)))))
