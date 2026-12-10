(ns dao.postgraphics.path
  "Pure screen-pixel path geometry. Packed12F triangle lists carry straight
   alpha coverage; no host tessellator, mutable cache, or I/O is involved.
   See dao.postgraphics.w3 r5 §§2.2–2.5."
  (:require [dao.postgraphics.math :as m]
            [dao.postgraphics.validation :as v]))


(def ^:const TESSELLATION_TOLERANCE 0.25)
(def ^:const MAX_SUBDIV_DEPTH 16)
(def ^:const GRID_SCALE 65536.0)


(defn- add
  [a b]
  (mapv + a b))


(defn- sub
  [a b]
  (mapv - a b))


(defn- mul
  [a s]
  (mapv #(* % s) a))


(defn- dot
  [a b]
  (reduce + (map * a b)))


(defn- cross
  [[ax ay] [bx by]]
  (- (* ax by) (* ay bx)))


(defn- norm
  [a]
  (m/msqrt (dot a a)))


(defn- unit
  [a]
  (let [n (norm a)] (if (> n v/EPSILON) (mul a (/ 1.0 n)) [0.0 0.0])))


(defn- mid
  [a b]
  (mul (add a b) 0.5))


(defn- lerp
  [a b t]
  (add a (mul (sub b a) t)))


(defn- snap
  [x]
  (/ (m/mfloor (+ (* GRID_SCALE x) 0.5)) GRID_SCALE))


(defn- snap-point
  [p]
  (mapv snap p))


(defn- same?
  [a b]
  (<= (norm (sub a b)) v/EPSILON))


(defn- pairs
  [ps]
  (mapv vector ps (concat (rest ps) [(first ps)])))


(defn- area
  [ps]
  (/ (reduce + (map (fn [[a b]] (cross a b)) (pairs ps))) 2.0))


(defn- coalesce-line
  [ps]
  (reduce (fn [out p]
            (let [p (snap-point p)]
              (if (and (seq out) (same? (peek out) p)) out (conj out p)))) [] ps))


(defn- coalesce
  [ps]
  (let [out (coalesce-line ps)]
    (if (and (> (count out) 1) (same? (first out) (peek out))) (pop out) out)))


(defn- flatten-quad
  [p c q depth]
  (if (or (= depth MAX_SUBDIV_DEPTH)
          (<= (* 0.5 (norm (sub c (mid p q)))) TESSELLATION_TOLERANCE))
    [q]
    (let [a (mid p c) b (mid c q) x (mid a b)]
      (into (flatten-quad p a x (inc depth)) (flatten-quad x b q (inc depth))))))


(defn- flatten-cubic
  [p a b q depth]
  (if (or (= depth MAX_SUBDIV_DEPTH)
          (<= (* 0.75 (max (norm (sub a (lerp p q (/ 1.0 3))))
                           (norm (sub b (lerp p q (/ 2.0 3)))))) TESSELLATION_TOLERANCE))
    [q]
    (let [pa (mid p a) ab (mid a b) bq (mid b q)
          d (mid pa ab) e (mid ab bq) x (mid d e)]
      (into (flatten-cubic p pa d x (inc depth))
            (flatten-cubic x e bq q (inc depth))))))


(defn flatten-path
  "Flatten canonical segments after the affine model transform. Returns snapped
   {:points [[x y] ...] :closed? boolean} subpaths; fills close them implicitly."
  ([segments] (flatten-path segments (m/identity-mat4)))
  ([segments model-m]
   (let [_ (v/check-path-segments! segments)
         affine (m/matrix4->affine model-m)
         xf #(m/transform-point affine %)
         finish (fn [out ps closed?]
                  (if (seq ps) (conj out {:points (if closed? (coalesce ps) (coalesce-line ps)) :closed? closed?}) out))]
     (loop [commands segments out [] ps [] current nil]
       (if-let [[kind & args] (first commands)]
         (case kind
           :move-to (let [p (xf args)]
                      (recur (rest commands) (finish out ps false) [p] p))
           :line-to (let [p (xf args)] (recur (rest commands) out (conj ps p) p))
           :quad-to (let [[c q] (mapv xf (partition 2 args))]
                      (recur (rest commands) out (into ps (flatten-quad current c q 0)) q))
           :cubic-to (let [[a b q] (mapv xf (partition 2 args))]
                       (recur (rest commands) out (into ps (flatten-cubic current a b q 0)) q))
           :close (recur (rest commands) (finish out ps true) [] nil)
           (v/reject! "Unknown path segment"))
         (finish out ps false))))))


;; Pairwise intersection splitting includes collinear overlaps and horizontal
;; edges. The sweep therefore never changes active-edge ordering inside a slab.
(defn- parameter
  [a b p]
  (let [d (sub b a)] (/ (dot (sub p a) d) (dot d d))))


(defn- on-segment?
  [a b p]
  (and (<= (m/mabs (cross (sub b a) (sub p a))) v/EPSILON)
       (<= 0.0 (parameter a b p) 1.0)))


(defn- intersections
  [[a b] [c d]]
  (let [ab (sub b a) cd (sub d c) den (cross ab cd)]
    (if (> (m/mabs den) 1.0e-12)
      (let [t (/ (cross (sub c a) cd) den) u (/ (cross (sub c a) ab) den)]
        (if (and (<= 0 t 1) (<= 0 u 1)) [(snap-point (lerp a b t))] []))
      (filterv #(and (on-segment? a b %) (on-segment? c d %)) [a b c d]))))


(defn- split-edges
  [edges]
  (vec (mapcat (fn [[a b :as e]]
                 (let [points (->> edges (mapcat #(intersections e %))
                                   (concat [a b]) distinct (sort-by #(parameter a b %)))]
                   (remove (fn [[p q]] (same? p q)) (partition 2 1 points)))) edges)))


(defn- contour-edges
  [contours]
  (vec (mapcat (fn [{:keys [points]}]
                 (let [ps (coalesce points)]
                   (if (>= (count ps) 3) (pairs ps) []))) contours)))


(defn- x-at
  [[[ax ay] [bx by]] y]
  (+ ax (* (- bx ax) (/ (- y ay) (- by ay)))))


(defn- sweep
  ([edges] (sweep edges #(not (zero? %))))
  ([edges inside?]
   (let [edges (split-edges edges)
         levels (sort > (distinct (mapcat (fn [[a b]] [(second a) (second b)]) edges)))]
     (vec (mapcat
            (fn [[top bottom]]
              (let [y (/ (+ top bottom) 2.0)
                    active (->> edges
                                (filter (fn [[[ax ay] [bx by]]]
                                          (and (not= ay by) (< (min ay by) y (max ay by)))))
                                (sort-by #(x-at % y)))
                    groups (partition-by #(snap (x-at % y)) active)]
                (loop [gs groups winding 0 left nil out []]
                  (if-let [group (first gs)]
                    (let [edge (first group)
                          next-w (+ winding (reduce + (map (fn [[a b]] (if (< (second a) (second b)) 1 -1)) group)))
                          before (inside? winding) after (inside? next-w)]
                      (cond
                        (and (not before) after) (recur (rest gs) next-w edge out)
                        (and before (not after))
                        (let [ps [[(x-at left bottom) bottom] [(x-at edge bottom) bottom]
                                  [(x-at edge top) top] [(x-at left top) top]]]
                          (recur (rest gs) next-w nil (if (> (area ps) 1.0e-12) (conj out ps) out)))
                        :else (recur (rest gs) next-w left out)))
                    out)))) (partition 2 1 levels))))))


;; Cancel interior slab boundaries after splitting shared horizontal spans.
;; Remaining directed edges have filled material on their left.
(defn- boundary-loops
  [cells]
  (let [edges (split-edges (vec (mapcat #(pairs (coalesce %)) cells)))
        counts (reduce (fn [acc [a b]]
                         (let [a (snap-point a) b (snap-point b)]
                           (if (same? a b) acc
                               (if (pos? (get acc [b a] 0))
                                 (update acc [b a] dec) (update acc [a b] (fnil inc 0)))))) {} edges)
        edges (set (for [[e n] counts :when (pos? n)] e))]
    (loop [remaining edges out []]
      (if-let [[start next :as first-edge] (first (sort remaining))]
        (let [[remaining points]
              (loop [remaining (disj remaining first-edge) points [start] a start b next]
                (if (= b start) [remaining points]
                    (let [choices (filter #(= b (first %)) remaining)
                          ;; Select the largest left turn at a touching vertex:
                          ;; this keeps point-touching components as separate loops.
                          direction (unit (sub b a))
                          edge (last (sort-by (fn [[_ c]]
                                                (let [d (unit (sub c b))]
                                                  [(cross direction d) (dot direction d) c])) choices))]
                      (if edge (recur (disj remaining edge) (conj points b) b (second edge))
                          (throw (ex-info "Unclosed sweep boundary" {:at b :points points}))))))]
          (recur remaining (if (>= (count points) 3) (conj out points) out))) out))))


(defn- simplify-loop
  [ps]
  (filterv (fn [i]
             (let [a (nth ps (mod (dec i) (count ps))) b (nth ps i) c (nth ps (mod (inc i) (count ps)))]
               (or (> (m/mabs (cross (sub b a) (sub c b))) v/EPSILON)
                   (neg? (dot (sub b a) (sub c b)))))) (range (count ps))))


(defn- simplify
  [ps]
  (mapv #(nth ps %) (simplify-loop ps)))


(defn- out-normal
  [a b]
  (let [[x y] (unit (sub b a))] [y (- x)]))


(defn- offset-loop
  [ps radius]
  (vec (mapcat (fn [i]
                 (let [p (nth ps i) a (nth ps (mod (dec i) (count ps))) b (nth ps (mod (inc i) (count ps)))
                       n0 (out-normal a p) n1 (out-normal p b) bisector (unit (add n0 n1))
                       den (dot bisector n1) ratio (if (> den v/EPSILON) (/ 1 den) 1)]
                   (if (> ratio 2.0)
                     [(add p (mul n0 radius)) (add p (mul n1 radius))]
                     [(add p (mul bisector (* radius ratio)))]))) (range (count ps)))))


(defn- vertex
  [[x y] color coverage]
  (let [[r g b a] color] [x y 0.0 0.0 0.0 0.0 0.0 1.0 r g b (* a coverage)]))


(defn- triangle
  [a b c]
  (let [signed (cross (sub (subvec b 0 2) (subvec a 0 2))
                      (sub (subvec c 0 2) (subvec a 0 2)))]
    (cond (> signed 1.0e-12) [a b c] (< signed -1.0e-12) [a c b] :else [])))


(defn- quad
  [points coverages color]
  (let [[a b c d] (mapv #(vertex %1 color %2) points coverages)]
    (into (triangle a b c) (triangle a c d))))


(defn- solid-cells
  [cells color]
  (vec (mapcat #(quad % [1 1 1 1] color) cells)))


;; Sutherland–Hodgman half-plane clipping. Used for exact wedge and compact
;; island area, not an approximation by distance at convex corners.
(defn- clip-half-plane
  [polygon normal limit]
  (vec (mapcat (fn [[a b]]
                 (let [da (- (dot a normal) limit) db (- (dot b normal) limit)
                       ain (<= da 1.0e-12) bin (<= db 1.0e-12)
                       cut #(lerp a b (/ da (- da db)))]
                   (cond (and ain bin) [b] ain [(cut)] bin [(cut) b] :else [])))
               (if (seq polygon) (pairs polygon) []))))


(defn- box
  [x y]
  [[x y] [(+ x 1) y] [(+ x 1) (+ y 1)] [x (+ y 1)]])


(defn- wedge-coverage
  [p apex n0 n1]
  (let [[x y] p]
    (m/mabs (area (-> (box (- x 0.5) (- y 0.5))
                      (clip-half-plane n0 (dot apex n0))
                      (clip-half-plane n1 (dot apex n1)))))))


(defn- corner-patch
  [q n0 n1 color footprint?]
  (let [sine (m/msqrt (max 0 (* 0.5 (+ 1 (dot n0 n1)))))
        cosine (m/msqrt (max 0 (- 1 (* sine sine))))
        bisector (unit (add n0 n1))
        ell (min (/ (* 0.5 cosine) (max sine v/EPSILON)) 2.0)
        apex (add q (mul bisector (/ ell (max cosine v/EPSILON))))
        tip (min (/ 0.5 (max sine v/EPSILON)) 1.0)
        ;; r5's K=4 construction exceeds its 12/255 T45 phase gate (e.g.
        ;; phase [0,.5], pixel [3,3]: .80254 versus .875). Preserve K=4 at
        ;; right angles; K=8 at other angles satisfies the specified gate.
        k (if footprint? 2 (if (< (m/mabs (dot n0 n1)) v/EPSILON) 4 8))
        half-k (/ k 2)
        macro [[(add apex (mul bisector tip)) (add apex (mul n1 0.5)) (add q n1)]
               [(add apex (mul n0 0.5)) apex (add q (mul n1 0.5))]
               [(add q n0) (add q (mul n0 0.5)) q]]]
    ;; macro is indexed [u][v], with u/v increasing toward q.
    (let [node (fn [a b]
                 (let [i (min 1 (quot a half-k)) j (min 1 (quot b half-k))
                       u (/ (- a (* half-k i)) (double half-k)) vv (/ (- b (* half-k j)) (double half-k))
                       p (lerp (lerp (get-in macro [i j]) (get-in macro [(inc i) j]) u)
                               (lerp (get-in macro [i (inc j)]) (get-in macro [(inc i) (inc j)]) u) vv)
                       cov (cond (or (zero? a) (zero? b)) 0.0
                                 (= b k) (/ a (double k)) (= a k) (/ b (double k))
                                 :else (wedge-coverage p apex n0 n1))]
                   (vertex p color cov)))]
      (vec (mapcat (fn [[a b]]
                     (let [p (node a b) r (node (inc a) b) s (node (inc a) (inc b)) t (node a (inc b))]
                       (into (triangle p r s) (triangle p s t))))
                   (for [a (range k) b (range k)] [a b]))))))


(defn- fringe
  ([loops color] (fringe loops color false))
  ([loops color footprint?]
   (vec (mapcat
          (fn [raw]
            (let [ps (simplify raw) n (count ps)
                  normals (mapv (fn [[a b]] (out-normal a b)) (pairs ps))
                  convex? (fn [i] (pos? (cross (nth normals (mod (dec i) n)) (nth normals i))))
                  outer (fn [i side]
                          (let [q (nth ps i) n0 (nth normals (mod (dec i) n)) n1 (nth normals i)]
                            (if (convex? i) (add q (if (= side :incoming) n0 n1))
                                (let [bis (unit (add n0 n1))]
                                  (add q (mul bis (min 2.0 (/ 1.0 (max v/EPSILON (dot bis n1))))))))))]
              (vec (concat
                     (mapcat (fn [i]
                               (let [j (mod (inc i) n)]
                                 (quad [(nth ps i) (outer i :outgoing) (outer j :incoming) (nth ps j)]
                                       [1 0 0 1] color))) (range n))
                     (mapcat (fn [i]
                               (if (convex? i)
                                 (corner-patch (nth ps i) (nth normals (mod (dec i) n)) (nth normals i) color footprint?) []))
                             (range n)))))) loops))))


(defn- bbox
  [ps]
  [(apply min (map first ps)) (apply min (map second ps))
   (apply max (map first ps)) (apply max (map second ps))])


(defn- island-quads
  [cells color]
  (let [[x0 y0 x1 y1] (bbox (mapcat identity cells))]
    (vec (mapcat (fn [[x y]]
                   (let [cov (reduce + (map (fn [cell]
                                              (m/mabs (area (-> cell
                                                                (clip-half-plane [-1 0] (- x))
                                                                (clip-half-plane [1 0] (inc x))
                                                                (clip-half-plane [0 -1] (- y))
                                                                (clip-half-plane [0 1] (inc y)))))) cells))]
                     (if (> cov 0) (quad (box x y) (repeat 4 (min 1 cov)) color) [])))
                 (for [x (range (m/mfloor x0) (inc (m/mfloor x1)))
                       y (range (m/mfloor y0) (inc (m/mfloor y1)))] [x y])))))


(defn- inside-edges?
  [edges [px py]]
  (not (zero? (reduce + (for [[a b :as edge] edges
                              :when (and (not= (second a) (second b))
                                         (<= (min (second a) (second b)) py)
                                         (< py (max (second a) (second b)))
                                         (< (x-at edge py) px))]
                          (if (< (second a) (second b)) 1 -1))))))


(defn- thin-cell
  [cell]
  (let [[a b c d] cell t (unit (add (sub d a) (sub c b)))
        normal [(second t) (- (first t))]
        h0 (m/mabs (dot (sub b a) normal)) h1 (m/mabs (dot (sub c d) normal))]
    (cond
      (<= (max h0 h1) 1.0) [cell]
      (>= (min h0 h1) 1.0) []
      :else (let [s (/ (- 1 h0) (- h1 h0)) l (lerp a d s) r (lerp b c s)]
              [(if (< h0 h1) [a b r l] [l r c d])]))))


(defn- thin-quads
  [cells edges color swap?]
  (vec (mapcat
         (fn [[a b c d]]
           (let [l (sub d a) r (sub c b) t (unit (add l r))
                 perpendicular [(second t) (- (first t))]
                 h0 (m/mabs (dot (sub b a) perpendicular))
                 h1 (m/mabs (dot (sub c d) perpendicular))
                 dominant (if swap?
                            (> (m/mabs (second t)) (+ (m/mabs (first t)) v/EPSILON))
                            (>= (m/mabs (second t)) (m/mabs (first t))))]
             (if (and dominant (> (max h0 h1) 0) (<= (max h0 h1) 1.0))
               (let [m0 (mid a b) m1 (mid c d)
                     start? (not (inside-edges? edges (sub m0 (mul t 0.001))))
                     end? (not (inside-edges? edges (add m1 (mul t 0.001))))
                     len (norm (sub m1 m0))
                     inset (min 0.5 (/ len 2))
                     stations (vec (concat
                                     (if start? [[(sub m0 (mul t 0.5)) h0 0]
                                                 [(add m0 (mul t inset)) h0 1]] [[m0 h0 1]])
                                     (if end? [[(sub m1 (mul t inset)) h1 1]
                                               [(add m1 (mul t 0.5)) h1 0]] [[m1 h1 1]])))
                     rail (fn [center h lane]
                            (let [rc (/ (- 1 h) 2.0) ro (/ (+ 1 h) 2.0)
                                  offset (nth [(- ro) (- rc) rc ro] lane)
                                  p (add center (mul perpendicular offset))]
                              (if swap? [(second p) (first p)] p)))
                     span (fn [[[p0 h0 cov0] [p1 h1 cov1]] lane]
                            (let [c0 (if (#{0 3} lane) 0 h0)
                                  c1 (if (#{0 3} (inc lane)) 0 h0)
                                  d0 (if (#{0 3} lane) 0 h1)
                                  d1 (if (#{0 3} (inc lane)) 0 h1)
                                  p00 (rail p0 h0 lane) p01 (rail p0 h0 (inc lane))
                                  p10 (rail p1 h1 lane) p11 (rail p1 h1 (inc lane))
                                  k (if (= cov0 cov1) 1 4)
                                  node (fn [i j]
                                         (let [u (/ i (double k)) vv (/ j (double k))]
                                           (vertex (lerp (lerp p00 p01 u) (lerp p10 p11 u) vv) color
                                                   (* (+ cov0 (* vv (- cov1 cov0)))
                                                      (+ (* (- 1 vv) (+ c0 (* u (- c1 c0))))
                                                         (* vv (+ d0 (* u (- d1 d0)))))))))]
                              (mapcat (fn [[i j]]
                                        (let [a (node i j) b (node (inc i) j)
                                              c (node (inc i) (inc j)) d (node i (inc j))]
                                          (into (triangle a b c) (triangle a c d))))
                                      (for [i (range k) j (range k)] [i j]))))]
                 (mapcat (fn [station-pair] (mapcat #(span station-pair %) (range 3)))
                         (partition 2 1 stations))) []))) (mapcat thin-cell cells))))


(defn- valid-core-cell?
  [edges cell]
  (let [p (mul (reduce add [0 0] cell) (/ 1.0 (count cell)))
        winding (reduce + (for [[a b :as edge] edges
                                :when (and (not= (second a) (second b))
                                           (<= (min (second a) (second b)) (second p))
                                           (< (second p) (max (second a) (second b)))
                                           (< (x-at edge (second p)) (first p)))]
                            (if (< (second a) (second b)) 1 -1)))
        clearance (fn [[a b]]
                    (let [d (sub b a) t (max 0.0 (min 1.0 (/ (dot (sub p a) d) (dot d d))))]
                      (norm (sub p (lerp a b t)))))]
    (and (not (zero? winding)) (every? #(>= (clearance %) (- 0.5 (/ 2 GRID_SCALE))) edges))))


(defn- clip-packed
  [polygon a b keep-inside?]
  (let [direction (sub (subvec b 0 2) (subvec a 0 2))
        distance (fn [p] (cross direction (sub (subvec p 0 2) (subvec a 0 2))))]
    (vec (mapcat (fn [[p q]]
                   (let [dp (distance p) dq (distance q)
                         pin (if keep-inside? (>= dp 0) (< dp 0))
                         qin (if keep-inside? (>= dq 0) (< dq 0))
                         cut #(lerp p q (/ dp (- dp dq)))]
                     (cond (and pin qin) [q] pin [(cut)] qin [(cut) q] :else [])))
                 (if (seq polygon) (pairs polygon) [])))))


(defn- subtract-triangle
  [polygon [a b c]]
  (loop [edges [[a b] [b c] [c a]] inside polygon outside []]
    (if (or (empty? inside) (empty? edges)) outside
        (let [[a b] (first edges) piece (clip-packed inside a b false)]
          (recur (rest edges) (clip-packed inside a b true)
                 (if (and (>= (count piece) 3) (> (m/mabs (area piece)) 1.0e-10)) (conj outside piece) outside))))))


(defn- polygon-triangles
  [ps]
  (mapcat #(triangle (first ps) (first %) (second %)) (partition 2 1 (rest ps))))


(defn- uncovered-thin
  [thin base]
  ;; Case 2a covers only the portion not already represented by a surviving
  ;; Case 1 edge/corner patch. This also keeps a taper's thin tip from being
  ;; shaded twice at its junction with a thick component.
  (let [base (mapv (fn [tri] [(bbox (map #(subvec % 0 2) tri)) tri]) (partition 3 base))]
    (vec (mapcat
           (fn [tri]
             (let [[x0 y0 x1 y1] (bbox (map #(subvec % 0 2) tri))
                   clips (keep (fn [[[a b c d] triangle]]
                                 (when (and (< a x1) (< x0 c) (< b y1) (< y0 d)) triangle)) base)
                   pieces (reduce (fn [pieces clip] (vec (mapcat #(subtract-triangle % clip) pieces)))
                                  [(vec tri)] clips)]
               (mapcat polygon-triangles pieces))) (partition 3 thin)))))


(defn- triangulate-component
  "Tessellate all subpaths as one non-zero-winding fill. Output is a vector of
   CCW Packed12F vertices, with a one-pixel AA fringe and local thin fallback."
  ([subpaths] (triangulate-component subpaths {:color [1 1 1 1]}))
  ([subpaths {:keys [color] :or {color [1 1 1 1]}}]
   (let [edges (contour-edges subpaths) cells (sweep edges)]
     (if (empty? cells) []
         (let [boundaries (mapv simplify (boundary-loops cells))
               inward (mapv #(hash-map :points (offset-loop % -0.5)) boundaries)
               core (filterv #(valid-core-cell? edges %) (sweep (contour-edges inward) neg?))
               [x0 y0 x1 y1] (bbox (mapcat identity boundaries))]
           (if (and (empty? core) (<= (- x1 x0) 1) (<= (- y1 y0) 1))
             (island-quads cells color)
             (let [base (into (solid-cells core color) (fringe (boundary-loops core) color))
                   footprint (into (solid-cells core color) (fringe (boundary-loops core) color true))
                   swapped (mapv (fn [[a b]] [(vec (reverse a)) (vec (reverse b))]) edges)
                   thin (into (thin-quads cells edges color false) (thin-quads (sweep swapped) swapped color true))]
               (into base (uncovered-thin thin footprint)))))))))


(defn triangulate-nonzero
  "All contours participate in one winding classification. Disconnected
   components retain their own local erosion/island decision (r5 §2.3-4)."
  ([subpaths] (triangulate-nonzero subpaths {:color [1 1 1 1]}))
  ([subpaths opts]
   (let [loops (mapv simplify (boundary-loops (sweep (contour-edges subpaths))))
         outers (filterv #(pos? (area %)) loops)
         holes (filterv #(neg? (area %)) loops)
         owner (fn [hole]
                 (first (sort-by #(m/mabs (area %))
                                 (filter #(inside-edges? (pairs %) (first hole)) outers))))]
     (vec (mapcat (fn [outer]
                    (triangulate-component
                      (mapv #(hash-map :points % :closed? true)
                            (into [outer] (filter #(= outer (owner %)) holes))) opts)) outers)))))


(defn circle-subpath
  "At least 48 local circle vertices, sized using the affine maximum singular
   value before transformation, so the screen sagitta stays within 0.25 px."
  [center radius model-m]
  (let [a (m/matrix4->affine model-m)
        {:keys [m00 m01 m10 m11]} a
        f (+ (* m00 m00) (* m01 m01) (* m10 m10) (* m11 m11))
        d (- (* m00 m11) (* m01 m10))
        sigma (m/msqrt (/ (+ f (m/msqrt (max 0 (- (* f f) (* 4 d d))))) 2))
        rmax (* radius sigma)
        ;; Doubling from a multiple of four avoids a new host acos seam.
        n (loop [n 48] (if (<= (* rmax (- 1 (m/mcos (/ m/PI n)))) 0.25) n (recur (* 2 n))))]
    {:closed? true
     :points (coalesce (mapv (fn [i]
                               (let [theta (/ (* 2 m/PI i) n)]
                                 (m/transform-point a (add center [(* radius (m/mcos theta)) (* radius (m/msin theta))]))))
                             (range n)))}))


(defn- ccw-contour
  [points]
  (let [ps (coalesce points)]
    {:closed? true :points (if (neg? (area ps)) (vec (reverse ps)) ps)}))


(defn- disk
  [p radius]
  (circle-subpath p radius (m/identity-mat4)))


(defn- round-join
  [p a b radius]
  (letfn [(arc
            [a b depth]
            (let [center (mid a b) radial (unit (sub center p))
                  midpoint (add p (mul radial radius))]
              (if (or (= depth MAX_SUBDIV_DEPTH) (<= (norm (sub midpoint center)) 0.25))
                [b] (into (arc a midpoint (inc depth)) (arc midpoint b (inc depth))))))]
    (ccw-contour (into [p a] (arc a b 0)))))


(defn expand-stroke
  "Screen-pixel stroke expansion, including bevel/miter/round joins and
   butt/square/round caps. Union contours before AA to avoid double blending
   on translucent crossings. A subpixel width uses the box-filter trapezoid."
  [subpaths {:keys [width join cap miter-limit color]
             :or {width 1.0 join :bevel cap :butt miter-limit 4.0 color [1 1 1 1]}}]
  (if (<= width 0) []
      (let [r (/ width 2.0)
            contours
            (vec (mapcat
                   (fn [{:keys [points closed?]}]
                     (let [ps (coalesce points) n (count ps)]
                       (if (< n 2) []
                           (let [edges (if closed? (pairs ps) (mapv vector ps (rest ps)))
                                 ts (mapv (fn [[a b]] (unit (sub b a))) edges)
                                 ns (mapv (fn [[x y]] [(- y) x]) ts)
                                 rectangles
                                 (map-indexed
                                   (fn [i [a b]]
                                     (let [t (nth ts i) nrm (nth ns i)
                                           a (if (and (not closed?) (= cap :square) (zero? i)) (sub a (mul t r)) a)
                                           b (if (and (not closed?) (= cap :square) (= i (dec (count edges)))) (add b (mul t r)) b)]
                                       (ccw-contour [(sub a (mul nrm r)) (sub b (mul nrm r))
                                                     (add b (mul nrm r)) (add a (mul nrm r))]))) edges)
                                 joins
                                 (mapcat
                                   (fn [i]
                                     (let [prev (mod (dec i) (count edges)) next (mod i (count edges))
                                           p (nth ps i) n0 (nth ns prev) n1 (nth ns next)
                                           turn (cross (nth ts prev) (nth ts next))
                                           side (if (pos? turn) -1 1)
                                           a (add p (mul n0 (* side r))) b (add p (mul n1 (* side r)))
                                           bis (unit (add n0 n1)) den (dot bis n1)
                                           mu (if (> den v/EPSILON) (/ 1 den) (+ miter-limit 1))]
                                       (cond
                                         (< (m/mabs turn) v/EPSILON) []
                                         (= join :round) [(round-join p a b r)]
                                         (and (= join :miter) (<= mu miter-limit))
                                         [(ccw-contour [p a (add p (mul bis (* side r mu))) b])]
                                         :else [(ccw-contour [p a b])])))
                                   (if closed? (range n) (range 1 (dec n))))
                                 caps (if (and (not closed?) (= cap :round)) [(disk (first ps) r) (disk (peek ps) r)] [])]
                             (concat rectangles joins caps))))) subpaths))]
        (triangulate-nonzero contours {:color color}))))


(defn- rect-subpath
  [[x y w h] model]
  (let [a (m/matrix4->affine model)]
    {:closed? true :points (mapv #(m/transform-point a %)
                                 [[x y] [(+ x w) y] [(+ x w) (+ y h)] [x (+ y h)]])}))


(defn image-quad-local
  "Local-space 2-triangle CCW Packed12F quad for :draw/image with exact V-flip
   UVs. The 2D affine model transform is applied on the GPU via uniforms."
  [{:keys [op]} {:keys [width height]}]
  (let [[x y w h] (:rect op)
        [sx sy sw sh] (get op :image/src-rect [0 0 width height])
        [dx dy dw dh ex ey ew eh] (m/image-fit-rect (get op :image/fit :fill)
                                                    [x y w h] [sx sy sw sh])
        opacity (double (get op :opacity 1.0))]
    (if (or (<= dw 0.0) (<= dh 0.0))
      []
      (let [u0 (/ (double ex) (double width))
            u1 (/ (double (+ ex ew)) (double width))
            v0 (/ (double (+ ey eh)) (double height))
            v1 (/ (double ey) (double height))
            x0 (double dx)
            y0 (double dy)
            x1 (double (+ dx dw))
            y1 (double (+ dy dh))
            v (fn [px py u tv] [px py 0.0 u tv 0.0 0.0 1.0 1.0 1.0 1.0 opacity])
            a (v x0 y0 u0 v0)
            b (v x1 y0 u1 v0)
            c (v x1 y1 u1 v1)
            d (v x0 y1 u0 v1)]
        [a b c a c d]))))


(defn image-vertices
  "Image fit in local units, followed by screen-space coverage and clamped UVs.
   texture supplies realized dimensions (the placeholder is 1×1)."
  [{:keys [op model-m]} {:keys [width height]}]
  (let [[x y w h] (:rect op)
        [sx sy sw sh] (get op :image/src-rect [0 0 width height])
        [dx dy dw dh ex ey ew eh] (m/image-fit-rect (get op :image/fit :fill)
                                                    [x y w h] [sx sy sw sh])
        vertices (triangulate-nonzero [(rect-subpath [dx dy dw dh] model-m)]
                                      {:color [1 1 1 (get op :opacity 1.0)]})]
    (if (empty? vertices) []
        (let [inverse (m/matrix4->affine (m/mat4-invert model-m))]
          (mapv (fn [vertex]
                  (let [[lx ly] (m/transform-point inverse (subvec vertex 0 2))
                        tx (max 0 (min 1 (/ (- lx dx) dw)))
                        ty (max 0 (min 1 (/ (- ly dy) dh)))]
                    (assoc (assoc vertex 3 (/ (+ ex (* tx ew)) width))
                           4 (/ (+ ey (* (- 1 ty) eh)) height)))) vertices)))))


(defn draw-vertices
  "All solid v1 2D kinds as Packed12F, in fill-before-stroke order.
   When :transform-mode is :local, tessellates in local coordinates using
   identity so the 2D affine model matrix can be applied on the GPU."
  [{:keys [op model-m op/kind]}]
  (let [color (get op :color [1.0 1.0 1.0 1.0])
        width (get op :stroke-width 1.0)
        m (if (= :local (:transform-mode op)) (m/identity-mat4) model-m)]
    (case kind
      :draw/path
      (let [subpaths (flatten-path (:segments op) m)]
        (into (if-let [fill (:fill op)] (triangulate-nonzero subpaths {:color fill}) [])
              (if-let [stroke (:stroke op)]
                (expand-stroke subpaths {:width width :color stroke :join :bevel :cap :butt}) [])))
      (:draw/fill-rect :draw/stroke-rect :draw/fill-circle :draw/stroke-circle)
      (let [subpath (if (contains? #{:draw/fill-rect :draw/stroke-rect} kind)
                      (rect-subpath (:rect op) m)
                      (circle-subpath (:center op) (:radius op) m))]
        (if (contains? #{:draw/fill-rect :draw/fill-circle} kind)
          (triangulate-nonzero [subpath] {:color color})
          (expand-stroke [subpath] {:width width :color color :join :bevel :cap :butt})))
      (v/reject! :unsupported-op "Unsupported 2D draw kind"))))
