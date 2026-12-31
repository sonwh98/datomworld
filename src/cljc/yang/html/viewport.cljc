(ns yang.html.viewport
  "Immutable variable-height extent index (O(log N) balanced persistent chunk
   tree) and the virtualization window engine (visible-plus-overscan, anchor
   stability) for `yang.html` (malleability slice 3).

   Pure, portable `.cljc` (CLJ, CLJS, CLJD, Jolt) leaf namespace: depends on
   `yang.html.numeric` only, and NEVER requires `yang.html` (the renderer
   depends on this module; zero reverse requires).

   - Zero `atom`, `volatile!`, `array-map`, callbacks, or blocking I/O.
   - Total functions: malformed or corrupted indices return deterministic
     fallbacks and the `:yang.html/malformed` sentinel, never throwing.

   Specification authorities:
   - docs/design/yang.html.md (`html-2` gate, §3.1 virtualization)

   Public surface: exactly 9 `defn`s — the seven extent functions
   (`build-extent-index`, `admit-extent-index`, `update-extent-index`,
   `extent-index-get`, `extent-index-offset`, `extent-index-find`,
   `extent-index-window`), warm-path admission (`admit-extent-index-warm`),
   and the window engine (`compute-virtual-window*`). Tree traversal,
   admission, and lookup helpers stay private (`defn-`)."
  (:require [yang.html.numeric :as numeric]))


(defn- floor-long
  "Portable floor to integer for values already guarded within safe-int range."
  [x]
  (let [d (double x)
        clamped (max (double numeric/safe-int-min) (min (double numeric/safe-int-max) d))
        l (long clamped)]
    (if (< clamped l) (dec l) l)))


(defn- ceil-long
  "Portable ceil to integer for values already guarded within safe-int range."
  [x]
  (let [d (double x)
        clamped (max (double numeric/safe-int-min) (min (double numeric/safe-int-max) d))
        l (long clamped)]
    (if (> clamped l) (inc l) l)))


;; =============================================================================
;; Immutable Variable-Height Extent Index (O(log N) Balanced Persistent Tree)
;; =============================================================================

(def ^:private default-chunk-size 32)
(def ^:private max-leaf-size default-chunk-size)
(def ^:private max-extent-count 1000000000)
(def ^:private max-extent-tree-depth 64)


(defn- build-extent-tree
  [nodes]
  (let [n (count nodes)]
    (cond
      (zero? n) nil
      (= 1 n) (first nodes)
      :else
      (let [mid (quot n 2)
            l (build-extent-tree (subvec nodes 0 mid))
            r (build-extent-tree (subvec nodes mid n))]
        {:leaf? false
         :count (+ (:count l) (:count r))
         :sum (+ (:sum l) (:sum r))
         :left l
         :right r}))))


(defn- sums-match?
  "True if two finite numbers agree within canonical 1e-6 tolerance."
  [a b]
  (and (numeric/layout-number? a)
       (numeric/layout-number? b)
       (let [da (double a)
             db (double b)
             diff (if (>= da db) (- da db) (- db da))
             scale (max 1.0 (if (>= da 0.0) da (- da)) (if (>= db 0.0) db (- db)))
             tol (max 1.0e-6 (* 1.0e-9 scale))]
         (<= diff tol))))


(defn- valid-extent-number?
  [x]
  (and (numeric/layout-number? x) (pos? (double x))))


(defn- valid-extent-count?
  [c]
  (and (integer? c) (pos? c) (<= c max-extent-count)))


(defn- valid-chunk-size?
  [cs]
  (and (integer? cs) (<= 1 cs max-leaf-size)))


(defn- canonical-extent-index
  [chunk-size cnt total tree]
  {:kind :yang.html/extent-index
   :chunk-size chunk-size
   :count cnt
   :total (double total)
   :tree tree})


(defn- valid-extent-node-shallow?
  "O(1)-per-branch (and O(1)-bounded leaf-local, <= max-leaf-size) structural
   and sum validation of a single extent tree node WITHOUT recursing into descendants.
   Bounds all counts before addition to prevent integer overflow."
  [node]
  (and (map? node)
       (valid-extent-count? (:count node))
       (valid-extent-number? (:sum node))
       (cond
         (true? (:leaf? node))
         (let [exts (:extents node)]
           (and (= 4 (count node))
                (vector? exts)
                (<= 1 (count exts) max-leaf-size)
                (= (:count node) (count exts))
                (every? valid-extent-number? exts)
                (sums-match? (:sum node)
                             (reduce (fn [acc x] (+ acc (double x))) 0.0 exts))))

         (false? (:leaf? node))
         (let [l (:left node)
               r (:right node)]
           (and (= 5 (count node))
                (map? l)
                (map? r)
                (valid-extent-count? (:count l))
                (valid-extent-count? (:count r))
                (valid-extent-number? (:sum l))
                (valid-extent-number? (:sum r))
                (= (:count node) (+ (:count l) (:count r)))
                (sums-match? (:sum node) (+ (double (:sum l)) (double (:sum r))))))

         :else false)))


(defn build-extent-index
  "Build an immutable 100% pure EDN O(log N) balanced persistent chunk-tree
   extent index from a vector/seq of positive row extents (or from `(count, fn)`)."
  ([extents]
   (let [clean (mapv (fn [e]
                       (if (valid-extent-number? e)
                         (double e)
                         32.0))
                     extents)
         n (count clean)
         leaves (vec (map (fn [chunk]
                            (let [v (vec chunk)]
                              {:leaf? true
                               :count (count v)
                               :sum (reduce + 0.0 v)
                               :extents v}))
                          (partition-all default-chunk-size clean)))
         tree (build-extent-tree leaves)
         total (if tree (:sum tree) 0.0)]
     (canonical-extent-index default-chunk-size n total tree)))
  ([item-count extent-fn]
   (let [n (if (and (integer? item-count) (pos? item-count))
             (min item-count 1000000)
             0)]
     (build-extent-index (mapv #(extent-fn %) (range n))))))


(defn- validate-and-canonicalize-tree
  "Recursively validate every node in `node` (bounded by `max-extent-tree-depth`)
   via `valid-extent-node-shallow?` and return a canonical pure-EDN tree map
   (or nil if any node anywhere in the tree is malformed or has non-canonical keys)."
  [node depth]
  (when (and (<= depth max-extent-tree-depth)
             (valid-extent-node-shallow? node))
    (if (true? (:leaf? node))
      {:leaf? true
       :count (:count node)
       :sum (double (:sum node))
       :extents (mapv double (:extents node))}
      (when-let [l (validate-and-canonicalize-tree (:left node) (inc depth))]
        (when-let [r (validate-and-canonicalize-tree (:right node) (inc depth))]
          {:leaf? false
           :count (:count node)
           :sum (double (:sum node))
           :left l
           :right r})))))


(defn- admit-extent-index-root
  "O(1) root validation of a pre-built `:yang.html/extent-index` map (bounded
   counts, bounded leaf size <= max-leaf-size, canonical 5-key envelope)."
  [idx]
  (when (and (map? idx) (= :yang.html/extent-index (:kind idx)))
    (let [tree (:tree idx)
          cs (if (contains? idx :chunk-size) (:chunk-size idx) default-chunk-size)]
      (when (and (valid-chunk-size? cs)
                 (valid-extent-count? (:count idx))
                 (valid-extent-number? (:total idx))
                 (valid-extent-node-shallow? tree)
                 (= (:count idx) (:count tree))
                 (sums-match? (:total idx) (:sum tree)))
        (canonical-extent-index cs (:count idx) (:total idx) tree)))))


(defn admit-extent-index
  "Admit and canonicalize a supplied extent index at the raw-input boundary into
   a 100% pure EDN canonical 5-key O(log N) balanced tree `:yang.html/extent-index`,
   or return nil if any node anywhere in the tree is malformed or non-canonical.
   - Pre-built `:yang.html/extent-index` maps undergo O(1) root checks followed
     by full-tree validation and canonicalization (`validate-and-canonicalize-tree`),
     guaranteeing zero extra/non-EDN keys in untouched subtrees.
   - Raw `:extents` or `:positions` maps are validated and built into a canonical
     balanced tree ONCE."
  [idx]
  (when (map? idx)
    (cond
      (= :yang.html/extent-index (:kind idx))
      (when-let [root-ok (admit-extent-index-root idx)]
        (when-let [clean-tree (validate-and-canonicalize-tree (:tree root-ok) 0)]
          (canonical-extent-index (:chunk-size root-ok)
                                  (:count root-ok)
                                  (:total root-ok)
                                  clean-tree)))

      (vector? (:extents idx))
      (let [exts (:extents idx)
            n (count exts)]
        (when (and (valid-extent-count? n)
                   (every? valid-extent-number? exts)
                   (or (not (contains? idx :count))
                       (and (integer? (:count idx)) (= n (:count idx)))))
          (let [built (build-extent-index exts)]
            (when (or (not (contains? idx :total))
                      (sums-match? (:total idx) (:total built)))
              built))))

      (vector? (:positions idx))
      (let [pos-vec (:positions idx)
            m (count pos-vec)]
        (when (and (>= m 2)
                   (valid-extent-count? (dec m))
                   (every? #(and (numeric/layout-number? %) (>= (double %) 0.0)) pos-vec)
                   (or (not (contains? idx :count))
                       (and (integer? (:count idx)) (= (dec m) (:count idx)))))
          (let [deltas (mapv (fn [i]
                               (- (double (nth pos-vec (inc i)))
                                  (double (nth pos-vec i))))
                             (range (dec m)))]
            (when (every? pos? deltas)
              (let [built (build-extent-index deltas)]
                (when (or (not (contains? idx :total))
                          (sums-match? (:total idx) (:total built)))
                  built))))))

      :else nil)))


(defn admit-extent-index-warm
  "Internal warm-path admission for O(log N + V + overscan) rendering and point
   queries. Pre-built `:yang.html/extent-index` maps undergo O(1) root validation
   only (relying on O(1)-per-visited-node traversal guards); raw `:extents` or
   `:positions` maps delegate once to `admit-extent-index`."
  [idx]
  (when (map? idx)
    (if (= :yang.html/extent-index (:kind idx))
      (admit-extent-index-root idx)
      (admit-extent-index idx))))


(defn- tree-update-extent
  [node i new-e depth]
  (if (or (> depth max-extent-tree-depth)
          (not (valid-extent-node-shallow? node)))
    :yang.html/malformed
    (if (:leaf? node)
      (if (and (<= 0 i) (< i (:count node)))
        (let [old-e (double (nth (:extents node) i))
              delta (- new-e old-e)
              new-sum (+ (double (:sum node)) delta)]
          (if (valid-extent-number? new-sum)
            {:leaf? true
             :count (:count node)
             :sum new-sum
             :extents (assoc (:extents node) i new-e)}
            :yang.html/malformed))
        :yang.html/malformed)
      (let [l (:left node)
            r (:right node)
            lc (:count l)]
        (if (< i lc)
          (let [nl (tree-update-extent l i new-e (inc depth))]
            (if (= :yang.html/malformed nl)
              :yang.html/malformed
              (let [new-sum (+ (double (:sum nl)) (double (:sum r)))]
                (if (valid-extent-number? new-sum)
                  {:leaf? false
                   :count (:count node)
                   :sum new-sum
                   :left nl
                   :right r}
                  :yang.html/malformed))))
          (let [nr (tree-update-extent r (- i lc) new-e (inc depth))]
            (if (= :yang.html/malformed nr)
              :yang.html/malformed
              (let [new-sum (+ (double (:sum l)) (double (:sum nr)))]
                (if (valid-extent-number? new-sum)
                  {:leaf? false
                   :count (:count node)
                   :sum new-sum
                   :left l
                   :right nr}
                  :yang.html/malformed)))))))))


(defn update-extent-index
  "Immutably update the extent of row `row-index` after full-tree canonical
   admission, returning a canonical 5-key pure EDN `:yang.html/extent-index`
   map or `nil` if `idx` is invalid/non-canonical."
  [idx row-index new-extent]
  (when-let [admitted (admit-extent-index idx)]
    (if (and (integer? row-index)
             (<= 0 row-index)
             (< row-index (:count admitted))
             (valid-extent-number? new-extent))
      (let [new-tree (tree-update-extent (:tree admitted) row-index (double new-extent) 0)]
        (when-not (= :yang.html/malformed new-tree)
          (canonical-extent-index (:chunk-size admitted)
                                  (:count admitted)
                                  (:sum new-tree)
                                  new-tree)))
      admitted)))


(defn- tree-get-extent
  [node i]
  (loop [cur node
         rem-i i
         depth 0]
    (cond
      (or (> depth max-extent-tree-depth)
          (not (valid-extent-node-shallow? cur)))
      :yang.html/malformed

      (:leaf? cur)
      (if (and (<= 0 rem-i) (< rem-i (:count cur)))
        (double (nth (:extents cur) rem-i))
        :yang.html/malformed)

      :else
      (let [l (:left cur)
            lc (:count l)]
        (if (< rem-i lc)
          (recur l rem-i (inc depth))
          (recur (:right cur) (- rem-i lc) (inc depth)))))))


(defn- extent-index-get*
  "Internal O(log N) extent lookup on an already-admitted index (returns
   :yang.html/malformed on corrupted path)."
  [admitted i]
  (when (and (integer? i) (<= 0 i) (< i (:count admitted)))
    (tree-get-extent (:tree admitted) i)))


(defn extent-index-get
  "Return the extent of row `i` in `idx` in O(log N), or nil if out of range or malformed."
  [idx i]
  (when-let [admitted (admit-extent-index-warm idx)]
    (let [v (extent-index-get* admitted i)]
      (when-not (= :yang.html/malformed v)
        v))))


(defn- tree-prefix-offset
  [node i]
  (loop [cur node
         rem-i i
         acc 0.0
         depth 0]
    (cond
      (or (> depth max-extent-tree-depth)
          (not (valid-extent-node-shallow? cur)))
      :yang.html/malformed

      (zero? rem-i) acc
      (>= rem-i (:count cur)) (+ acc (double (:sum cur)))

      (:leaf? cur)
      (+ acc (reduce (fn [s x] (+ s (double x))) 0.0 (subvec (:extents cur) 0 rem-i)))

      :else
      (let [l (:left cur)
            lc (:count l)]
        (if (< rem-i lc)
          (recur l rem-i acc (inc depth))
          (recur (:right cur) (- rem-i lc) (+ acc (double (:sum l))) (inc depth)))))))


(defn- extent-index-offset*
  "Internal O(log N) prefix offset on an already-admitted index (returns
   :yang.html/malformed on corrupted path)."
  [admitted i]
  (let [n (:count admitted)
        clamped (max 0 (min n (if (integer? i) i 0)))]
    (if (= clamped n)
      (double (:total admitted))
      (tree-prefix-offset (:tree admitted) clamped))))


(defn extent-index-offset
  "Return the prefix scroll offset of row `i` in `idx` in O(log N)."
  [idx i]
  (if-let [admitted (admit-extent-index-warm idx)]
    (let [v (extent-index-offset* admitted i)]
      (if (= :yang.html/malformed v) 0.0 v))
    0.0))


(defn- tree-find-offset
  [node off]
  (loop [cur node
         rem-off (double off)
         row-base 0
         depth 0]
    (cond
      (or (> depth max-extent-tree-depth)
          (not (valid-extent-node-shallow? cur)))
      :yang.html/malformed

      (:leaf? cur)
      (let [exts (:extents cur)
            m (count exts)]
        (loop [li 0
               acc 0.0]
          (if (>= li m)
            (+ row-base m)
            (let [nxt (+ acc (double (nth exts li)))]
              (if (> nxt rem-off)
                (+ row-base li)
                (recur (inc li) nxt))))))

      :else
      (let [l (:left cur)
            ls (double (:sum l))]
        (if (> ls rem-off)
          (recur l rem-off row-base (inc depth))
          (recur (:right cur) (- rem-off ls) (+ row-base (:count l)) (inc depth)))))))


(defn- extent-index-find*
  "Internal O(log N) offset search on an already-admitted index (returns
   :yang.html/malformed on corrupted path)."
  [admitted target-offset]
  (let [n (:count admitted)
        off (max 0.0 (double (if (numeric/finite-number? target-offset) target-offset 0.0)))]
    (if (>= off (double (:total admitted)))
      n
      (tree-find-offset (:tree admitted) off))))


(defn extent-index-find
  "Find the first row index `i` whose end offset `offset(i+1) > target-offset` in O(log N)."
  [idx target-offset]
  (if-let [admitted (admit-extent-index-warm idx)]
    (let [v (extent-index-find* admitted target-offset)]
      (if (= :yang.html/malformed v) 0 v))
    0))


(defn- tree-collect-range
  "Single seek-and-enumerate traversal collecting extents in `[lo, hi)` across
   adjacent leaves in O(log N + (hi - lo)) with O(1)-per-node validation."
  [node lo hi acc depth]
  (cond
    (>= lo hi) acc

    (or (> depth max-extent-tree-depth)
        (not (valid-extent-node-shallow? node)))
    :yang.html/malformed

    (:leaf? node)
    (let [c (:count node)
          s (max 0 lo)
          e (min c hi)]
      (if (< s e)
        (reduce (fn [v x] (conj v (double x))) acc (subvec (:extents node) s e))
        acc))

    :else
    (let [l (:left node)
          lc (:count l)
          acc1 (if (< lo lc)
                 (tree-collect-range l lo (min hi lc) acc (inc depth))
                 acc)]
      (if (= :yang.html/malformed acc1)
        :yang.html/malformed
        (if (> hi lc)
          (tree-collect-range (:right node) (max 0 (- lo lc)) (- hi lc) acc1 (inc depth))
          acc1)))))


(defn- extent-index-window*
  "Internal O(log N + (end-idx - start-idx)) seek-once window enumeration on
   an already-admitted index (returns :yang.html/malformed if any visited node
   is invalid)."
  [admitted start-idx end-idx]
  (let [n (:count admitted)
        s (max 0 (min n (if (integer? start-idx) start-idx 0)))
        e (max s (min n (if (integer? end-idx) end-idx s)))
        start-off (if (= s n)
                    (double (:total admitted))
                    (tree-prefix-offset (:tree admitted) s))]
    (if (= :yang.html/malformed start-off)
      :yang.html/malformed
      (let [exts (tree-collect-range (:tree admitted) s e [] 0)]
        (if (= :yang.html/malformed exts)
          :yang.html/malformed
          (let [win-sum (reduce + 0.0 exts)]
            {:start-offset start-off
             :extents exts
             :end-offset (+ start-off win-sum)}))))))


(defn extent-index-window
  "Seek once and sequentially enumerate row extents in `[start-idx, end-idx)` in
   O(log N + (end-idx - start-idx)). Returns {:start-offset double :extents [...] :end-offset double}."
  [idx start-idx end-idx]
  (if-let [admitted (admit-extent-index-warm idx)]
    (let [w (extent-index-window* admitted start-idx end-idx)]
      (if (= :yang.html/malformed w)
        {:start-offset 0.0 :extents [] :end-offset 0.0}
        w))
    {:start-offset 0.0 :extents [] :end-offset 0.0}))


;; =============================================================================
;; Virtualization Engine (Visible-Plus-Overscan Window, Anchor Stability)
;; =============================================================================

(defn compute-virtual-window*
  "Compute visible window [window-start .. window-end) with overscan using an
   ALREADY-ADMITTED extent index (never calling `admit-extent-index`), a fixed
   numeric extent, or a pure extent-estimator function. Clamps scroll offset
   to [0, max-scroll] BEFORE selecting visible rows."
  [item-count item-extent safe-index bad-index? viewport-offset viewport-height overscan]
  (let [n (if (and (integer? item-count) (pos? item-count))
            (min item-count 10000000)
            0)
        ov (if (and (integer? overscan) (>= overscan 0))
             (min overscan 1000)
             2)
        valid-offset? (and (numeric/layout-number? viewport-offset) (>= (double viewport-offset) 0.0))
        raw-offset (if valid-offset? (double viewport-offset) 0.0)
        valid-vh? (and (numeric/layout-number? viewport-height) (>= (double viewport-height) 0.0))
        vh (if valid-vh? (double viewport-height) 400.0)]
    (cond
      (zero? n)
      {:indices [] :first-visible 0 :last-visible-excl 0
       :top-spacer 0.0 :bottom-spacer 0.0 :total-extent 0.0
       :clamped-offset 0.0
       :extents-fn (constantly 0.0) :offset-fn (constantly 0.0)
       :viewport-height vh
       :invalid-extent-index? bad-index?}

      ;; Admitted immutable balanced tree index: O(log N + V + overscan) window
      ;; with O(1)-per-visited-node defensive guards (fallback on :yang.html/malformed)!
      (some? safe-index)
      (let [idx-n (min n (:count safe-index))
            total (if (= idx-n (:count safe-index))
                    (double (:total safe-index))
                    (extent-index-offset* safe-index idx-n))
            win-res
            (when-not (= :yang.html/malformed total)
              (let [max-scroll (max 0.0 (- total vh))
                    offset (min max-scroll raw-offset)
                    raw-first-vis (extent-index-find* safe-index offset)]
                (when-not (= :yang.html/malformed raw-first-vis)
                  (let [first-vis (min idx-n raw-first-vis)
                        last-vis
                        (if (pos? vh)
                          (let [end-pos (+ offset vh)
                                raw-end (extent-index-find* safe-index end-pos)]
                            (if (= :yang.html/malformed raw-end)
                              :yang.html/malformed
                              (let [start-of-raw (extent-index-offset* safe-index raw-end)]
                                (if (= :yang.html/malformed start-of-raw)
                                  :yang.html/malformed
                                  (if (and (< raw-end idx-n) (< start-of-raw end-pos))
                                    (inc raw-end)
                                    raw-end)))))
                          first-vis)]
                    (when-not (= :yang.html/malformed last-vis)
                      (let [win-start (max 0 (- first-vis ov))
                            win-end (min idx-n (+ last-vis ov))
                            indices (if (< first-vis last-vis) (vec (range win-start win-end)) [])
                            win-data (if (seq indices)
                                       (extent-index-window* safe-index win-start win-end)
                                       {:start-offset 0.0 :extents [] :end-offset 0.0})]
                        (when-not (= :yang.html/malformed win-data)
                          (let [{:keys [start-offset extents end-offset]} win-data
                                top-sp (if (seq indices) start-offset 0.0)
                                bot-sp (if (seq indices) (max 0.0 (- total end-offset)) total)]
                            {:indices indices
                             :first-visible first-vis
                             :last-visible-excl last-vis
                             :top-spacer top-sp
                             :bottom-spacer bot-sp
                             :total-extent total
                             :clamped-offset offset
                             :extents-fn (fn [i]
                                           (let [rel (- i win-start)]
                                             (if (and (<= 0 rel) (< rel (count extents)))
                                               (nth extents rel)
                                               (let [v (extent-index-get* safe-index i)]
                                                 (if (number? v) v 32.0)))))
                             :offset-fn #(extent-index-offset* safe-index %)
                             :viewport-height vh
                             :invalid-extent-index? false}))))))))]
        (if (some? win-res)
          win-res
          (compute-virtual-window* item-count item-extent nil true raw-offset vh ov)))

      ;; Fixed numeric extent: O(1)
      (and (numeric/layout-number? item-extent) (pos? (double item-extent)))
      (let [ext (double item-extent)
            total (* ext n)
            max-scroll (max 0.0 (- total vh))
            offset (min max-scroll raw-offset)
            first-vis (min n (max 0 (floor-long (/ offset ext))))
            last-vis (if (pos? vh)
                       (min n (max first-vis (ceil-long (/ (+ offset vh) ext))))
                       first-vis)
            win-start (max 0 (- first-vis ov))
            win-end (min n (+ last-vis ov))
            indices (if (< first-vis last-vis) (vec (range win-start win-end)) [])
            top-sp (if (seq indices) (* ext (first indices)) 0.0)
            bot-sp (if (seq indices) (* ext (- n (inc (peek indices)))) total)]
        {:indices indices
         :first-visible first-vis
         :last-visible-excl last-vis
         :top-spacer top-sp
         :bottom-spacer bot-sp
         :total-extent total
         :clamped-offset offset
         :extents-fn (constantly ext)
         :offset-fn #(* ext %)
         :viewport-height vh
         :invalid-extent-index? bad-index?})

      ;; Pure extent estimator function: build immutable O(log N) tree index once
      (fn? item-extent)
      (let [idx (build-extent-index n item-extent)]
        (assoc (compute-virtual-window* n nil idx false raw-offset vh ov)
               :invalid-extent-index? bad-index?))

      :else
      {:indices [] :first-visible 0 :last-visible-excl 0
       :top-spacer 0.0 :bottom-spacer 0.0 :total-extent 0.0
       :clamped-offset 0.0
       :extents-fn (constantly 0.0) :offset-fn (constantly 0.0)
       :viewport-height vh
       :invalid-extent? true
       :invalid-extent-index? bad-index?})))
