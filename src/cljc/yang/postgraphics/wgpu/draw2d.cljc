(ns yang.postgraphics.wgpu.draw2d
  "Pure screen-pixel path geometry. Packed12F triangle lists carry straight
   alpha coverage; no host tessellator, mutable cache, or I/O is involved.
   See dao.postgraphics.w3 r5 §§2.2–2.5."
  (:require [dao.host.bytes :as bytes]
            [dao.host.text :as htext]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.word :as word]
            [dao.stream.base64 :as base64]
            [dao.postgraphics.profile :as profile]
            [dao.postgraphics.uast :as uast]
            [dao.postgraphics.world :as world]
            [yang.postgraphics.software :as software]
            [yang.postgraphics.wgpu.scene :as m]
            [yang.postgraphics.wgpu.shaders.draw2d :as shader]
            [yang.postgraphics.wgpu.text :as text]
            [yang.postgraphics.wgpu.uast :as wgpu-uast]))


(def MIN_DASH_INTERVAL 1.0e-6)
(def MIN_DASH_PERIOD 0.05)


(defn check-dash-pattern!
  "Validates a :stroke-dash pattern vector: non-empty sequence of finite
   non-negative numbers with at least one positive value, every positive
   entry >= MIN_DASH_INTERVAL (1e-6), and a finite total period (doubling
   odd patterns) >= MIN_DASH_PERIOD (0.05)."
  [dash]
  (when-not (and (sequential? dash)
                 (seq dash)
                 (every? #(and (m/finite-number? %) (>= (double %) 0.0)) dash)
                 (some #(pos? (double %)) dash))
    (m/reject! ":stroke-dash must be a non-empty sequence of finite non-negative numbers with at least one positive value"))
  (when (some #(let [d (double %)] (and (pos? d) (< d MIN_DASH_INTERVAL))) dash)
    (m/reject! (str ":stroke-dash positive intervals must be >= " MIN_DASH_INTERVAL)))
  (let [pat (mapv double dash)
        period (reduce + 0.0 (if (odd? (count pat)) (into pat pat) pat))]
    (when-not (m/finite-number? period)
      (m/reject! ":stroke-dash total period must be finite"))
    (when (< period MIN_DASH_PERIOD)
      (m/reject! (str ":stroke-dash total period must be >= " MIN_DASH_PERIOD))))
  dash)


(defn check-path-segments!
  "Validate the canonical path grammar before no-op elision (W3 r5 §2.1).
   Every contour begins with move-to; close ends the active contour."
  [segments]
  (when-not (vector? segments)
    (m/reject! "draw/path :segments must be a vector"))
  (loop [commands segments active? false]
    (when (seq commands)
      (let [command (first commands)
            kind (when (vector? command) (first command))
            arity (case kind :move-to 3 :line-to 3 :quad-to 5 :cubic-to 7 :close 1 nil)]
        (when-not (and arity (= arity (count command))
                       (every? m/finite-number? (rest command)))
          (m/reject! "draw/path has an invalid segment or non-finite coordinate"))
        (when (and (not= kind :move-to) (not active?))
          (m/reject! "draw/path contour must begin with :move-to"))
        (recur (rest commands) (not= kind :close)))))
  segments)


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
  (let [n (norm a)] (if (> n m/EPSILON) (mul a (/ 1.0 n)) [0.0 0.0])))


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
  (<= (norm (sub a b)) m/EPSILON))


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
   (let [_ (check-path-segments! segments)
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
           (m/reject! "Unknown path segment"))
         (finish out ps false))))))


;; Pairwise intersection splitting includes collinear overlaps and horizontal
;; edges. The sweep therefore never changes active-edge ordering inside a slab.
(defn- parameter
  [a b p]
  (let [d (sub b a)] (/ (dot (sub p a) d) (dot d d))))


(defn- on-segment?
  [a b p]
  (and (<= (m/mabs (cross (sub b a) (sub p a))) m/EPSILON)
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
                                (filter (fn [[[_ ay] [_ by]]]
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
               (or (> (m/mabs (cross (sub b a) (sub c b))) m/EPSILON)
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
                       den (dot bisector n1) ratio (if (> den m/EPSILON) (/ 1 den) 1)]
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
        ell (min (/ (* 0.5 cosine) (max sine m/EPSILON)) 2.0)
        apex (add q (mul bisector (/ ell (max cosine m/EPSILON))))
        tip (min (/ 0.5 (max sine m/EPSILON)) 1.0)
        ;; r5's K=4 construction exceeds its 12/255 T45 phase gate (e.g.
        ;; phase [0,.5], pixel [3,3]: .80254 versus .875). Preserve K=4 at
        ;; right angles; K=8 at other angles satisfies the specified gate.
        k (if footprint? 2 (if (< (m/mabs (dot n0 n1)) m/EPSILON) 4 8))
        half-k (/ k 2)
        macro [[(add apex (mul bisector tip)) (add apex (mul n1 0.5)) (add q n1)]
               [(add apex (mul n0 0.5)) apex (add q (mul n1 0.5))]
               [(add q n0) (add q (mul n0 0.5)) q]]
        ;; macro is indexed [u][v], with u/v increasing toward q.
        node (fn [a b]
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
                 (for [a (range k) b (range k)] [a b])))))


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
                                  (add q (mul bis (min 2.0 (/ 1.0 (max m/EPSILON (dot bis n1))))))))))]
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
  ([edges pt] (inside-edges? edges pt #(not (zero? %))))
  ([edges [px py] inside?]
   (inside? (reduce + (for [[a b :as edge] edges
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
  ([cells edges color swap?] (thin-quads cells edges color swap? #(not (zero? %))))
  ([cells edges color swap? inside?]
   (vec (mapcat
          (fn [[a b c d]]
            (let [l (sub d a) r (sub c b) t (unit (add l r))
                  perpendicular [(second t) (- (first t))]
                  h0 (m/mabs (dot (sub b a) perpendicular))
                  h1 (m/mabs (dot (sub c d) perpendicular))
                  dominant (if swap?
                             (> (m/mabs (second t)) (+ (m/mabs (first t)) m/EPSILON))
                             (>= (m/mabs (second t)) (m/mabs (first t))))]
              (if (and dominant (> (max h0 h1) 0) (<= (max h0 h1) 1.0))
                (let [m0 (mid a b) m1 (mid c d)
                      start? (not (inside-edges? edges (sub m0 (mul t 0.001)) inside?))
                      end? (not (inside-edges? edges (add m1 (mul t 0.001)) inside?))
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
                          (partition 2 1 stations))) []))) (mapcat thin-cell cells)))))


(defn- valid-core-cell?
  ([edges cell] (valid-core-cell? edges cell #(not (zero? %))))
  ([edges cell inside?]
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
     (and (inside? winding) (every? #(>= (clearance %) (- 0.5 (/ 2 GRID_SCALE))) edges)))))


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


(defn- fill-rule->inside-fn
  [fill-rule]
  (if (= fill-rule :evenodd)
    #(not (zero? (rem % 2)))
    #(not (zero? %))))


(defn- triangulate-component
  "Tessellate all subpaths as one fill component using inside?. Output is a
   vector of CCW Packed12F vertices, with a one-pixel AA fringe and local thin fallback."
  ([subpaths] (triangulate-component subpaths {:color [1 1 1 1]}))
  ([subpaths {:keys [color fill-rule] :or {color [1 1 1 1] fill-rule :nonzero}}]
   (let [inside? (fill-rule->inside-fn fill-rule)
         edges (contour-edges subpaths)
         cells (sweep edges inside?)]
     (if (empty? cells) []
         (let [boundaries (mapv simplify (boundary-loops cells))
               inward (mapv #(hash-map :points (offset-loop % -0.5)) boundaries)
               core (filterv #(valid-core-cell? edges % inside?) (sweep (contour-edges inward) neg?))
               [x0 y0 x1 y1] (bbox (mapcat identity boundaries))]
           (if (and (empty? core) (<= (- x1 x0) 1) (<= (- y1 y0) 1))
             (island-quads cells color)
             (let [base (into (solid-cells core color) (fringe (boundary-loops core) color))
                   footprint (into (solid-cells core color) (fringe (boundary-loops core) color true))
                   swapped (mapv (fn [[a b]] [(vec (reverse a)) (vec (reverse b))]) edges)
                   thin (into (thin-quads cells edges color false inside?)
                              (thin-quads (sweep swapped inside?) swapped color true inside?))]
               (into base (uncovered-thin thin footprint)))))))))


(defn triangulate-fill
  "Tessellate closed/implicit subpaths under :nonzero (default) or :evenodd
   fill rule. Disconnected components retain independent erosion/island logic."
  ([subpaths] (triangulate-fill subpaths {:color [1 1 1 1]}))
  ([subpaths {:keys [fill-rule] :as opts :or {fill-rule :nonzero}}]
   (let [inside? (fill-rule->inside-fn fill-rule)
         loops (mapv simplify (boundary-loops (sweep (contour-edges subpaths) inside?)))
         outers (filterv #(pos? (area %)) loops)
         holes (filterv #(neg? (area %)) loops)
         owner (fn [hole]
                 (first (sort-by #(m/mabs (area %))
                                 (filter #(inside-edges? (pairs %) (first hole)) outers))))]
     (vec (mapcat (fn [outer]
                    (triangulate-component
                      (mapv #(hash-map :points % :closed? true)
                            (into [outer] (filter #(= outer (owner %)) holes)))
                      opts))
                  outers)))))


(defn triangulate-nonzero
  "All contours participate in one winding classification (defaults to :nonzero;
   pass :fill-rule :evenodd in opts for even-odd fills)."
  ([subpaths] (triangulate-fill subpaths {:color [1 1 1 1]}))
  ([subpaths opts] (triangulate-fill subpaths opts)))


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


(def ^:private max-dash-pieces 10000)


(defn- dash-limit-exceeded!
  []
  (throw (ex-info (str "[dash-piece-limit-exceeded] Dash piece count exceeded limit (" max-dash-pieces ")")
                  {:dao.postgraphics/reason :dash-piece-limit-exceeded
                   :limit max-dash-pieces})))


(defn- dash-remainder
  "Floating-point remainder for a finite offset and a positive pattern length."
  [offset total]
  (let [magnitude (if (neg? offset) (- offset) offset)
        ;; Descending powers of two keep each subtraction exact, even when
        ;; the quotient is too large to represent the phase.
        divisors (loop [d total ds ()]
                   (if (<= d magnitude)
                     (recur (+ d d) (conj ds d))
                     ds))
        r (reduce (fn [remaining d]
                    (if (>= remaining d) (- remaining d) remaining))
                  magnitude divisors)]
    (if (neg? offset) (- r) r)))


(defn dash-phase
  "Normalize a dash offset into one period, in the same units as total."
  [offset total]
  (let [offset (when (number? offset) (double offset))
        total (when (number? total) (double total))]
    (when-not (m/finite-number? offset)
      (m/reject! ":stroke-dash-offset must be finite"))
    (when-not (and (m/finite-number? total) (pos? total))
      (m/reject! "Dash pattern length must be finite and positive"))
    (let [r (dash-remainder offset total)
          phase (if (neg? r) (+ r total) r)]
      (if (>= phase total) 0.0 phase))))


(defn- compile-dash-pattern
  [dash dash-offset]
  (when (some? dash)
    (check-dash-pattern! dash)
    (let [pat0 (mapv double dash)
          pat (if (odd? (count pat0)) (into pat0 pat0) pat0)
          ;; Build strictly positive [t0 t1 len on?] intervals; compute total
          ;; from interval accumulation so boundary checks never drift.
          intervals (loop [i 0 pos 0.0 acc []]
                      (if (= i (count pat))
                        acc
                        (let [len (nth pat i)]
                          (if (pos? len)
                            (let [end (+ pos len)]
                              (recur (inc i) end (conj acc [pos end len (even? i)])))
                            (recur (inc i) pos acc)))))
          actual-total (nth (peek intervals) 1)]
      (cond
        (not-any? #(nth % 3) intervals) :empty
        (every? #(nth % 3) intervals) :solid
        :else
        (let [start-pos (dash-phase (double (or dash-offset 0.0)) actual-total)
              n (count intervals)
              idx0 (loop [i 0]
                     (let [[_ t1 _ _] (nth intervals i)]
                       (if (or (= i (dec n)) (< start-pos t1))
                         i
                         (recur (inc i)))))
              [_ t1 _full-len _] (nth intervals idx0)
              rem0 (- t1 start-pos)]
          (if (> rem0 1.0e-12)
            {:intervals intervals :start-idx idx0 :rem0 rem0}
            (let [next-i (mod (inc idx0) n)]
              {:intervals intervals
               :start-idx next-i
               :rem0 (nth (nth intervals next-i) 2)})))))))


(defn- dash-subpath
  [{:keys [points closed?]} {:keys [intervals start-idx rem0]} existing-pieces]
  (let [ps (if closed? (coalesce points) (coalesce-line points))]
    (if (< (count ps) 2)
      []
      (let [edges (filterv (fn [[a b]] (> (norm (sub b a)) m/EPSILON))
                           (if closed? (pairs ps) (mapv vector ps (rest ps))))]
        (if (empty? edges)
          []
          (let [n (count intervals)
                init-on? (nth (nth intervals start-idx) 3)
                first-pt (first (first edges))
                [e0 e1] (first edges)
                loop-piece-cap (if (and closed? init-on?) max-dash-pieces (dec max-dash-pieces))
                finalize-pieces
                (fn [pieces cur ended-on?]
                  (let [pieces (if (and cur (>= (count cur) 2)) (conj pieces cur) pieces)
                        out (cond
                              (and closed? init-on? ended-on? (= 1 (count pieces)))
                              [{:points ps :closed? true}]

                              (and closed? init-on? ended-on? (> (count pieces) 1))
                              (let [merged (into (pop (peek pieces)) (first pieces))
                                    mid-pieces (subvec pieces 1 (dec (count pieces)))]
                                (into [{:points (coalesce-line merged) :closed? false}]
                                      (keep (fn [pts]
                                              (let [c (coalesce-line pts)]
                                                (when (>= (count c) 2) {:points c :closed? false})))
                                            mid-pieces)))

                              :else
                              (vec (keep (fn [pts]
                                           (let [c (coalesce-line pts)]
                                             (when (>= (count c) 2) {:points c :closed? false})))
                                         pieces)))]
                    (when (> (+ existing-pieces (count out)) max-dash-pieces)
                      (dash-limit-exceeded!))
                    out))]
            (loop [edge-idx 0
                   cur-pt e0
                   end-pt e1
                   left (norm (sub e1 e0))
                   idx start-idx
                   rem rem0
                   on? init-on?
                   cur (if init-on? [first-pt] nil)
                   pieces []]
              (cond
                (<= left 1.0e-12)
                (let [next-edge-idx (inc edge-idx)]
                  (if (< next-edge-idx (count edges))
                    (let [[na nb] (nth edges next-edge-idx)]
                      (recur next-edge-idx na nb (norm (sub nb na)) idx rem on? cur pieces))
                    (finalize-pieces pieces cur (and on? (some? cur) (>= (count cur) 2)))))

                (<= rem 1.0e-12)
                (let [next-idx (mod (inc idx) n)
                      [_ _ next-len next-on?] (nth intervals next-idx)]
                  (cond
                    (and on? (not next-on?))
                    (let [commit? (and cur (>= (count cur) 2))]
                      (when (and commit? (> (+ existing-pieces (count pieces)) loop-piece-cap))
                        (dash-limit-exceeded!))
                      (recur edge-idx cur-pt end-pt left next-idx next-len false nil
                             (if commit? (conj pieces cur) pieces)))

                    (and (not on?) next-on?)
                    (recur edge-idx cur-pt end-pt left next-idx next-len true [cur-pt] pieces)

                    :else
                    (recur edge-idx cur-pt end-pt left next-idx next-len next-on? cur pieces)))

                :else
                (let [hit-end? (<= left (+ rem 1.0e-9))
                      step (if hit-end? left rem)
                      raw-left (if hit-end? 0.0 (- left step))
                      stuck? (and (not hit-end?) (>= raw-left left))]
                  (when stuck?
                    (dash-limit-exceeded!))
                  (let [next-pt (if hit-end? end-pt (lerp cur-pt end-pt (/ step left)))
                        next-left raw-left
                        next-rem (if hit-end? (max 0.0 (- rem left)) (max 0.0 (- rem step)))
                        next-cur (when on?
                                   (if (same? (peek cur) next-pt)
                                     cur
                                     (conj cur next-pt)))]
                    (recur edge-idx next-pt end-pt next-left idx next-rem on? next-cur pieces)))))))))))


(defn- dash-subpaths
  [subpaths dash dash-offset]
  (let [compiled (compile-dash-pattern dash dash-offset)]
    (cond
      (nil? compiled) subpaths
      (= :solid compiled) subpaths
      (= :empty compiled) []
      :else (reduce (fn [acc sp]
                      (into acc (dash-subpath sp compiled (count acc))))
                    []
                    subpaths))))


(defn- simplify-colinear-forward
  [ps]
  (if (< (count ps) 3)
    ps
    (reduce (fn [acc c]
              (if (< (count acc) 2)
                (conj acc c)
                (let [a (nth acc (- (count acc) 2))
                      b (peek acc)
                      t0 (unit (sub b a))
                      t1 (unit (sub c b))]
                  (if (and (< (m/mabs (cross t0 t1)) 1.0e-9)
                           (> (dot t0 t1) 0.999999999))
                    (conj (pop acc) c)
                    (conj acc c)))))
            []
            ps)))


(defn- subpath->stroke-contours
  [{:keys [points closed?]} {:keys [r join cap miter-limit]}]
  (let [ps (coalesce points)
        ps (if closed? ps (simplify-colinear-forward ps))
        n (count ps)]
    (if (< n 2)
      []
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
                      t0 (nth ts prev) t1 (nth ts next)
                      p (nth ps i) n0 (nth ns prev) n1 (nth ns next)
                      turn (cross t0 t1)
                      side (if (pos? turn) -1 1)
                      a (add p (mul n0 (* side r))) b (add p (mul n1 (* side r)))
                      bis (unit (add n0 n1)) den (dot bis n1)
                      mu (if (> den m/EPSILON) (/ 1 den) (+ miter-limit 1))]
                  (cond
                    (< (m/mabs turn) m/EPSILON)
                    (if (and (= join :round) (< (dot t0 t1) (- m/EPSILON)))
                      [(disk p r)]
                      [])
                    (= join :round) [(round-join p a b r)]
                    (and (= join :miter) (<= mu miter-limit))
                    [(ccw-contour [p a (add p (mul bis (* side r mu))) b])]
                    :else [(ccw-contour [p a b])])))
              (if closed? (range n) (range 1 (dec n))))
            caps (if (and (not closed?) (= cap :round)) [(disk (first ps) r) (disk (peek ps) r)] [])]
        (into [] (concat rectangles joins caps))))))


(defn- contours-bbox
  [contours]
  (bbox (mapcat :points contours)))


(defn- bbox-overlap?
  [[ax0 ay0 ax1 ay1] [bx0 by0 bx1 by1] eps]
  (and (<= (- ax0 eps) (+ bx1 eps))
       (<= (- bx0 eps) (+ ax1 eps))
       (<= (- ay0 eps) (+ by1 eps))
       (<= (- by0 eps) (+ ay1 eps))))


(defn- merge-bbox
  [[ax0 ay0 ax1 ay1] [bx0 by0 bx1 by1]]
  [(min ax0 bx0) (min ay0 by0) (max ax1 bx1) (max ay1 by1)])


(defn- connected-stroke-components
  "Partitions stroke contour groups by bounding-box intersection so
   non-overlapping dash pieces tessellate independently while overlapping or
   self-crossing groups still undergo shared :nonzero planar union."
  [groups]
  (if (<= (count groups) 1)
    groups
    (let [eps 1.0e-3
          sorted (sort-by #(nth (:bbox %) 0) compare groups)
          [active done]
          (reduce
            (fn [[active done] g]
              (let [gb (:bbox g)
                    gx0 (nth gb 0)
                    retired (filterv #(< (+ (nth (:bbox %) 2) eps) (- gx0 eps)) active)
                    staying (filterv #(>= (+ (nth (:bbox %) 2) eps) (- gx0 eps)) active)
                    done (into done retired)
                    {overlapping true disjoint false}
                    (group-by (fn [comp]
                                (and (bbox-overlap? (:bbox comp) gb eps)
                                     (boolean (some #(bbox-overlap? (:bbox %) gb eps)
                                                    (:items comp)))))
                              staying)
                    merged (reduce (fn [acc comp]
                                     {:min-idx (min (:min-idx acc) (:min-idx comp))
                                      :bbox (merge-bbox (:bbox acc) (:bbox comp))
                                      :items (into (:items acc) (:items comp))})
                                   {:min-idx (:idx g) :bbox gb :items [g]}
                                   overlapping)]
                [(conj (vec disjoint) merged) done]))
            [[] []]
            sorted)]
      (sort-by :min-idx compare (into done active)))))


(defn expand-stroke
  "Screen-pixel stroke expansion, including bevel/miter/round joins,
   butt/square/round caps, and optional stroke-dash / stroke-dash-offset /
   :phase. Union contours before AA via :nonzero to avoid double blending on
   crossings."
  [subpaths {:keys [width join cap miter-limit color dash dash-offset
                    stroke-dash stroke-dash-offset phase]
             :or {width 1.0 join :bevel cap :butt miter-limit 4.0 color [1 1 1 1]}}]
  (when-not (m/finite-number? width)
    (m/reject! ":stroke width must be a finite number"))
  (when-not (contains? #{:miter :round :bevel} join)
    (m/reject! ":stroke join must be :miter, :round, or :bevel"))
  (when-not (contains? #{:butt :square :round} cap)
    (m/reject! ":stroke cap must be :butt, :square, or :round"))
  (when-not (m/finite-number? miter-limit)
    (m/reject! ":stroke miter-limit must be a finite number"))
  (if (<= width 0) []
      (let [dash-pat (or dash stroke-dash)
            dash-off (cond
                       (some? phase) phase
                       (some? dash-offset) dash-offset
                       (some? stroke-dash-offset) stroke-dash-offset
                       :else 0.0)
            _ (when-not (m/finite-number? dash-off)
                (m/reject! ":stroke-dash-offset must be finite"))
            subpaths (if (some? dash-pat) (dash-subpaths subpaths dash-pat dash-off) subpaths)
            opts {:r (/ width 2.0) :join join :cap cap :miter-limit miter-limit}
            groups (into []
                         (keep-indexed
                           (fn [i sp]
                             (let [cs (subpath->stroke-contours sp opts)]
                               (when (seq cs)
                                 {:idx i
                                  :bbox (contours-bbox cs)
                                  :items [{:bbox (contours-bbox cs) :contours cs}]
                                  :min-idx i}))))
                         subpaths)]
        (cond
          (empty? groups) []
          (= 1 (count groups))
          (triangulate-nonzero (vec (mapcat :contours (:items (first groups)))) {:color color})
          :else
          (let [components (connected-stroke-components
                             (mapv (fn [g]
                                     {:idx (:idx g)
                                      :bbox (:bbox g)
                                      :contours (:contours (first (:items g)))})
                                   groups))]
            (vec (mapcat (fn [comp]
                           (triangulate-nonzero
                             (vec (mapcat :contours (:items comp)))
                             {:color color}))
                         components)))))))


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


(defn oriented-rect-vertices
  "Exact non-overlapping interior triangulation of an affine-transformed rect
   with zero AA fringe, for GPU stencil clipping (v10 §4.3)."
  [[x y w h] model-m]
  (let [a (m/matrix4->affine model-m)
        pts (mapv #(m/transform-point a %)
                  [[x y] [(+ x w) y] [(+ x w) (+ y h)] [x (+ y h)]])
        [v0 v1 v2 v3] (mapv #(vertex % [1.0 1.0 1.0 1.0] 1.0) pts)]
    (into (triangle v0 v1 v2) (triangle v0 v2 v3))))


(defn clip-path-vertices
  "Exact non-overlapping interior triangulation of a flattened path using the
   given :fill-rule (:nonzero or :evenodd) with zero AA fringe, for stencil clipping."
  ([segments model-m] (clip-path-vertices segments model-m :nonzero))
  ([segments model-m fill-rule]
   (let [subpaths (flatten-path segments model-m)
         inside? (fill-rule->inside-fn fill-rule)]
     (solid-cells (sweep (contour-edges subpaths) inside?) [1.0 1.0 1.0 1.0]))))


(defn draw-vertices
  "All solid v1 2D kinds as Packed12F, in fill-before-stroke order.
   When :transform-mode is :local, tessellates in local coordinates using
   identity so the 2D affine model matrix can be applied on the GPU."
  [{:keys [op model-m op/kind]}]
  (let [color (get op :color [1.0 1.0 1.0 1.0])
        width (get op :stroke-width 1.0)
        fill-rule (get op :fill-rule :nonzero)
        stroke-opts {:width width
                     :join (get op :stroke-join :bevel)
                     :cap (get op :stroke-cap :butt)
                     :miter-limit (get op :miter-limit 4.0)
                     :dash (get op :stroke-dash)
                     :dash-offset (get op :stroke-dash-offset 0.0)}
        m (if (= :local (:transform-mode op)) (m/identity-mat4) model-m)]
    (case kind
      :draw/path
      (let [subpaths (flatten-path (:segments op) m)]
        (into (if-let [fill (:fill op)]
                (triangulate-fill subpaths {:color fill :fill-rule fill-rule})
                [])
              (if-let [stroke (:stroke op)]
                (expand-stroke subpaths (assoc stroke-opts :color stroke))
                [])))
      (:draw/fill-rect :draw/stroke-rect :draw/fill-circle :draw/stroke-circle)
      (let [subpath (if (contains? #{:draw/fill-rect :draw/stroke-rect} kind)
                      (rect-subpath (:rect op) m)
                      (circle-subpath (:center op) (:radius op) m))]
        (if (contains? #{:draw/fill-rect :draw/fill-circle} kind)
          (triangulate-fill [subpath] {:color color :fill-rule fill-rule})
          (expand-stroke [subpath] (assoc stroke-opts :color color))))
      (m/reject! :unsupported-op "Unsupported 2D draw kind"))))


(def ^:private max-safe-coord 4.5e18)


(defn- safe-coord?
  [x]
  (and (m/finite-number? x) (<= (m/mabs (double x)) max-safe-coord)))


(defn- vec2?
  [v]
  (and (vector? v) (= 2 (count v)) (every? m/finite-number? v)))


(defn- positive-rect?
  [r]
  (and (vector? r) (= 4 (count r)) (every? m/finite-number? r)
       (pos? (double (nth r 2))) (pos? (double (nth r 3)))))


(defn backdrop
  "Plan a prefix capture at composed device resolution. Bounds are in
   device pixels, after transformation. The prefix revision changes after
   every paint into the nearest isolation root."
  [{:keys [root revision view generation extent format space samples invertible?
           caller-revision content-digest]}
   [sw sh] [x y w h]]
  (when-not (and root revision view generation format space invertible?
                 (#{1 4} samples) (not (#{:depth32float :depth24plus-stencil8} format))
                 (vector? extent) (= 2 (count extent))
                 (every? safe-coord? extent)
                 (pos? (double (nth extent 0))) (pos? (double (nth extent 1)))
                 (safe-coord? sw) (safe-coord? sh)
                 (pos? (double sw)) (pos? (double sh))
                 (every? safe-coord? [x y w h]) (pos? (double w)) (pos? (double h))
                 (safe-coord? (+ (double x) (double w)))
                 (safe-coord? (+ (double y) (double h))))
    (m/reject! :backdrop "Unsupported prefix mapping"))
  (let [[rw rh] extent
        l (max 0 (m/mfloor x)) t (max 0 (m/mfloor y))
        r (min (long sw) (long rw) (- (m/mfloor (- (+ (double x) (double w))))))
        b (min (long sh) (long rh) (- (m/mfloor (- (+ (double y) (double h))))))]
    (when (and (< l r) (< t b))
      {:key [root revision view generation extent format space samples [l t r b]
             caller-revision content-digest]
       :bounds [l t (- r l) (- b t)] :format format :space space :samples 1
       :steps (if (= 4 samples) [:resolve :snapshot :blur] [:snapshot :blur])})))


;; =============================================================================
;; P4-R4 GUI semantic effects lowering (v11 §3.1, D3)
;; =============================================================================

(defn- affine-max-scale
  [model-m]
  (let [{:keys [m00 m01 m10 m11]} (m/matrix4->affine model-m)
        f (+ (* m00 m00) (* m01 m01) (* m10 m10) (* m11 m11))
        d (- (* m00 m11) (* m01 m10))]
    (m/msqrt (/ (+ f (m/msqrt (max 0.0 (- (* f f) (* 4.0 d d))))) 2.0))))


(defn- quarter-arc-steps
  [radius max-scale]
  (let [rmax (* (double radius) (double max-scale))]
    (if (<= rmax 0.0)
      1
      (loop [n 4]
        (if (or (>= n 128)
                (<= (* rmax (- 1.0 (m/mcos (/ m/PI (* 2.0 n))))) TESSELLATION_TOLERANCE))
          n
          (recur (* 2 n)))))))


(defn- corner-arc-points
  [cx cy r start-angle end-angle steps]
  (if (<= r m/EPSILON)
    [[cx cy]]
    (mapv (fn [i]
            (let [t (/ (double i) (double steps))
                  theta (+ start-angle (* t (- end-angle start-angle)))]
              [(+ cx (* r (m/mcos theta)))
               (+ cy (* r (m/msin theta)))]))
          (range (inc steps)))))


(defn rounded-rect-subpath
  "Flatten `[:rounded-rect [x y w h] radii]` into a closed CCW subpath under
   `model-m`, applying proportional corner-radius clamping and <= 0.25 px
   screen-space sagitta tolerance."
  [[x y w h :as rect] radii model-m]
  (let [clamped (profile/normalize-corner-radii rect radii)]
    (when-not clamped
      (m/reject! :rounded-rect "Invalid rounded-rect extent or corner radii"))
    (let [[tl tr br bl] clamped]
      (if (every? #(<= % m/EPSILON) clamped)
        (rect-subpath rect model-m)
        (let [x0 (double x)
              y0 (double y)
              x1 (+ x0 (double w))
              y1 (+ y0 (double h))
              scale (affine-max-scale model-m)
              a (m/matrix4->affine model-m)
              half-pi (/ m/PI 2.0)
              ;; Traverse CCW in Y-down screen space:
              ;; top-left -> bottom-left -> bottom-right -> top-right.
              pts (vec
                    (concat
                      (corner-arc-points (+ x0 tl) (+ y0 tl) tl m/PI (* 1.5 m/PI)
                                         (quarter-arc-steps tl scale))
                      (corner-arc-points (- x1 tr) (+ y0 tr) tr (* 1.5 m/PI) (* 2.0 m/PI)
                                         (quarter-arc-steps tr scale))
                      (corner-arc-points (- x1 br) (- y1 br) br 0.0 half-pi
                                         (quarter-arc-steps br scale))
                      (corner-arc-points (+ x0 bl) (- y1 bl) bl half-pi m/PI
                                         (quarter-arc-steps bl scale))))
              transformed (coalesce (mapv #(m/transform-point a %) pts))]
          (ccw-contour transformed))))))


(defn rounded-rect-vertices
  "Lower a rounded rectangle into Packed12F fill and/or stroke vertices in
   fill-before-stroke order."
  ([rect radii model-m]
   (rounded-rect-vertices rect radii model-m {:color [1.0 1.0 1.0 1.0]}))
  ([rect radii model-m {:keys [fill stroke color fill-rule] :as opts}]
   (let [sp (rounded-rect-subpath rect radii model-m)
         fill-color (or fill (when-not stroke (or color [1.0 1.0 1.0 1.0])))
         fill-vs (if fill-color
                   (triangulate-fill [sp] {:color fill-color :fill-rule (or fill-rule :nonzero)})
                   [])
         stroke-vs (if stroke
                     (expand-stroke [sp] (if (map? stroke)
                                           stroke
                                           (assoc opts :color stroke)))
                     [])]
     (into fill-vs stroke-vs))))


(defn- normalize-path-segments
  [segments]
  (mapv (fn [seg]
          (if (vector? seg)
            (case (first seg)
              :move (assoc seg 0 :move-to)
              :line (assoc seg 0 :line-to)
              :quad (assoc seg 0 :quad-to)
              :cubic (assoc seg 0 :cubic-to)
              seg)
            seg))
        segments))


(defn- shape-bounds
  [shape]
  (when (vector? shape)
    (case (first shape)
      :rect
      (when (and (= 2 (count shape))
                 (positive-rect? (second shape))
                 (every? safe-coord? (second shape)))
        (second shape))

      :rounded-rect
      (when (and (= 3 (count shape))
                 (positive-rect? (second shape))
                 (every? safe-coord? (second shape)))
        (second shape))

      :circle
      (when (and (= 3 (count shape))
                 (vec2? (second shape))
                 (every? safe-coord? (second shape))
                 (safe-coord? (nth shape 2))
                 (pos? (double (nth shape 2))))
        (let [[cx cy] (second shape)
              r (double (nth shape 2))]
          [(- (double cx) r) (- (double cy) r) (* 2.0 r) (* 2.0 r)]))

      :ellipse
      (when (and (= 3 (count shape))
                 (vec2? (second shape))
                 (vec2? (nth shape 2))
                 (every? safe-coord? (second shape))
                 (every? safe-coord? (nth shape 2))
                 (pos? (double (first (nth shape 2))))
                 (pos? (double (second (nth shape 2)))))
        (let [[cx cy] (second shape)
              [rx ry] (nth shape 2)]
          [(- (double cx) (double rx)) (- (double cy) (double ry))
           (* 2.0 (double rx)) (* 2.0 (double ry))]))

      :path
      (when (and (= 2 (count shape)) (vector? (second shape)))
        (try
          (let [norm (normalize-path-segments (second shape))
                pts (mapcat :points (flatten-path norm (m/identity-mat4)))]
            (when (seq pts)
              (let [[x0 y0 x1 y1] (bbox pts)
                    w (- x1 x0)
                    h (- y1 y0)]
                (when (and (every? safe-coord? [x0 y0 x1 y1 w h])
                           (pos? w) (pos? h))
                  [x0 y0 w h]))))
          (catch #?(:cljd Object :cljs :default :clj Throwable) _ nil)))

      nil)))


(defn- shape-subpaths
  [shape model-m]
  (when-not (vector? shape)
    (m/reject! :unsupported-shape "Shape must be a vector"))
  (case (first shape)
    :rect
    (do
      (when-not (and (= 2 (count shape))
                     (positive-rect? (second shape))
                     (every? safe-coord? (second shape)))
        (m/reject! :unsupported-shape "Invalid :rect shape"))
      [(rect-subpath (second shape) model-m)])

    :rounded-rect
    (do
      (when-not (and (= 3 (count shape))
                     (positive-rect? (second shape))
                     (every? safe-coord? (second shape)))
        (m/reject! :unsupported-shape "Invalid :rounded-rect shape"))
      [(rounded-rect-subpath (second shape) (nth shape 2) model-m)])

    :circle
    (do
      (when-not (and (= 3 (count shape))
                     (vec2? (second shape))
                     (every? safe-coord? (second shape))
                     (safe-coord? (nth shape 2))
                     (pos? (double (nth shape 2))))
        (m/reject! :unsupported-shape "Invalid :circle shape"))
      [(circle-subpath (second shape) (nth shape 2) model-m)])

    :path
    (do
      (when-not (and (= 2 (count shape)) (vector? (second shape)))
        (m/reject! :unsupported-shape "Invalid :path shape"))
      (let [norm (normalize-path-segments (second shape))]
        (when-not (every? (fn [seg] (every? safe-coord? (rest seg))) norm)
          (m/reject! :coordinate-out-of-range "Path coordinates exceed safe numeric range"))
        (flatten-path norm model-m)))

    (m/reject! :unsupported-shape "Unsupported UI shape kind")))


(defn- context-working-space
  [context]
  (or (:space context)
      (get-in context [:profile-view :default-color-space])
      :linear-srgb))


(defn- context-source-color-space
  "Default source color space for untagged colors: the profile's declared
   `:default-color-space` (or `:space`) when present, otherwise the working
   space."
  [context]
  (or (get-in context [:profile-view :default-color-space])
      (get-in context [:profile-view :space])
      (context-working-space context)))


(defn- check-effects-coverage
  ([context requested]
   (check-effects-coverage context requested nil))
  ([context requested carried]
   (let [base-view (or (:profile-view context)
                       {:fallback {:default profile/fallback-default}})
         profile-space (or (:default-color-space base-view) (:space base-view))
         ctx-space (context-working-space context)]
     (if (and profile-space (not= profile-space ctx-space))
       (let [profile-cov (profile/gui-effect-coverage base-view (:sink context) requested carried)]
         (if (= :refused (:status profile-cov))
           profile-cov
           (profile/gui-effect-coverage (assoc base-view :default-color-space ctx-space)
                                        (:sink context)
                                        requested
                                        carried)))
       (profile/gui-effect-coverage (assoc base-view :default-color-space ctx-space)
                                    (:sink context)
                                    requested
                                    carried)))))


(defn- refuse-result
  [reason detail]
  {:status :refused :reason reason :detail detail})


(defn- resolve-color-in-space
  [color default-space target-space]
  (if-let [resolved (profile/resolve-color color default-space target-space)]
    (assoc resolved :status :ok)
    (refuse-result :color-space-unsupported
                   {:color color :default-space default-space :target-space target-space})))


(defn- extract-blur-sigma
  [blur]
  (cond
    (number? blur) blur
    (map? blur) (if (contains? blur :sigma) (:sigma blur) (:blur blur))
    :else nil))


(defn- parse-transform
  "Parse a Layer 1 `:transform` value into a column-major 4x4 matrix, or nil
   when malformed."
  [t]
  (cond
    (nil? t) (m/identity-mat4)
    (and (vector? t) (= 16 (count t)) (every? m/finite-number? t))
    (mapv double t)
    (and (vector? t) (keyword? (first t)))
    (case (first t)
      :translate
      (when (and (<= 3 (count t) 4) (every? m/finite-number? (rest t)))
        (m/mat4-translation [(double (nth t 1))
                             (double (nth t 2))
                             (double (if (= 4 (count t)) (nth t 3) 0.0))]))
      :scale
      (when (and (<= 2 (count t) 4) (every? m/finite-number? (rest t)))
        (let [sx (double (nth t 1))
              sy (double (if (>= (count t) 3) (nth t 2) sx))
              sz (double (if (= 4 (count t)) (nth t 3) 1.0))]
          (m/mat4-scale [sx sy sz])))
      :rotate-x
      (when (and (= 2 (count t)) (m/finite-number? (second t)))
        (m/mat4-rotation-x (double (second t))))
      :rotate-y
      (when (and (= 2 (count t)) (m/finite-number? (second t)))
        (m/mat4-rotation-y (double (second t))))
      (:rotate :rotate-z)
      (when (and (= 2 (count t)) (m/finite-number? (second t)))
        (m/mat4-rotation-z (double (second t))))
      :affine
      (when (and (= 7 (count t)) (every? m/finite-number? (rest t)))
        (let [[_ a b c d tx ty] t]
          (m/mat4 a c 0.0 0.0 b d 0.0 0.0 0.0 0.0 1.0 0.0 tx ty 0.0 1.0)))
      :matrix9
      (when (and (= 10 (count t)) (every? m/finite-number? (rest t)))
        (let [[_ a b c d e f g h i] t]
          (m/mat4 a b c 0.0 d e f 0.0 g h i 0.0 0.0 0.0 0.0 1.0)))
      :matrix16
      (when (and (= 17 (count t)) (every? m/finite-number? (rest t)))
        (mapv double (rest t)))
      :matrix
      (when (and (= 2 (count t))
                 (vector? (second t))
                 (= 16 (count (second t)))
                 (every? m/finite-number? (second t)))
        (mapv double (second t)))
      :compose
      (when (seq (rest t))
        (reduce (fn [acc step]
                  (if-let [sm (and (vector? step) (parse-transform step))]
                    (m/mat4-mul acc sm)
                    (reduced nil)))
                (m/identity-mat4)
                (rest t)))
      nil)
    (and (vector? t) (seq t) (every? vector? t))
    (reduce (fn [acc step]
              (if-let [sm (parse-transform step)]
                (m/mat4-mul acc sm)
                (reduced nil)))
            (m/identity-mat4)
            t)
    :else nil))


(defn- parse-node-opacity
  [node]
  (if-not (contains? node :opacity)
    {:status :ok :opacity 1.0}
    (let [op (:opacity node)]
      (if (and (m/finite-number? op) (<= 0.0 (double op) 1.0))
        {:status :ok :opacity (double op)}
        (refuse-result :invalid-opacity {:opacity op})))))


(defn- resolve-node-transform
  [node context]
  (let [parent-m (or (:model-m context) (m/identity-mat4))
        local-m (if (::transform-applied? context)
                  (m/identity-mat4)
                  (parse-transform (:transform node)))]
    (cond
      (nil? local-m)
      (refuse-result :invalid-transform {:transform (:transform node)})

      (not (m/matrix-valid-numbers? parent-m 16))
      (refuse-result :invalid-transform {:matrix parent-m})

      :else
      {:status :ok :model-m (m/mat4-mul parent-m local-m)})))


(defn- near-plane-intersect
  [[ax ay aw] [bx by bw] eps]
  (let [t (/ (- eps aw) (- bw aw))]
    [(+ ax (* t (- bx ax)))
     (+ ay (* t (- by ay)))
     eps]))


(defn- clip-homogeneous-near-plane
  "Sutherland-Hodgman clip of a 2D homogeneous polygon `[[x y w] ...]` against
   the near half-space `w >= eps` BEFORE homogeneous division."
  [poly eps]
  (let [n (count poly)]
    (when (>= n 3)
      (loop [i 0
             out []]
        (if (= i n)
          out
          (let [a (nth poly i)
                b (nth poly (mod (inc i) n))
                in-a? (>= (nth a 2) eps)
                in-b? (>= (nth b 2) eps)]
            (recur (inc i)
                   (cond
                     (and in-a? in-b?) (conj out b)
                     (and in-a? (not in-b?)) (conj out (near-plane-intersect a b eps))
                     (and (not in-a?) in-b?) (-> out (conj (near-plane-intersect a b eps)) (conj b))
                     :else out))))))))


(defn- mat4-invertible?
  [mat4]
  (boolean
    (and (m/matrix-valid-numbers? mat4 16)
         (try (boolean (m/mat4-invert mat4))
              (catch #?(:cljd Object :cljs :default :clj Throwable) _ false)))))


(defn- project-homog-2d
  "Project a 2D point `[px py]` (z=0, w=1) through 4×4 column-major `mat4` into
   homogeneous `[ox oy ow]` before division by `ow`."
  [mat4 [px py]]
  (let [px (double px)
        py (double py)
        ox (+ (* (nth mat4 0) px) (* (nth mat4 4) py) (nth mat4 12))
        oy (+ (* (nth mat4 1) px) (* (nth mat4 5) py) (nth mat4 13))
        ow (+ (* (nth mat4 3) px) (* (nth mat4 7) py) (nth mat4 15))]
    [ox oy ow]))


(defn- project-point-2d
  "Project a 2D point `[px py]` (z=0, w=1) through 4×4 column-major `mat4`.
   Returns `[x y]` when `w >= EPSILON`, or nil if at/behind the near plane."
  [mat4 pt]
  (let [[ox oy ow] (project-homog-2d mat4 pt)]
    (when (>= ow m/EPSILON)
      [(/ ox ow) (/ oy ow)])))


(defn- unproject-point-2d
  "Unproject screen-space `[sx sy]` through inverse 4×4 matrix `inv-m` back to
   local `[lx ly]` on the `z = 0` plane (homogeneous divide). Returns nil when
   the `z = 0` plane is degenerate or the point lies at/behind the near plane."
  [inv-m [sx sy]]
  (let [sx (double sx)
        sy (double sy)
        i2 (double (nth inv-m 2))
        i6 (double (nth inv-m 6))
        i10 (double (nth inv-m 10))
        i14 (double (nth inv-m 14))]
    (when (> (m/mabs i10) 1.0e-12)
      (let [sz (/ (- (+ (* i2 sx) (* i6 sy) i14)) i10)
            lx (+ (* (double (nth inv-m 0)) sx)
                  (* (double (nth inv-m 4)) sy)
                  (* (double (nth inv-m 8)) sz)
                  (double (nth inv-m 12)))
            ly (+ (* (double (nth inv-m 1)) sx)
                  (* (double (nth inv-m 5)) sy)
                  (* (double (nth inv-m 9)) sz)
                  (double (nth inv-m 13)))
            lw (+ (* (double (nth inv-m 3)) sx)
                  (* (double (nth inv-m 7)) sy)
                  (* (double (nth inv-m 11)) sz)
                  (double (nth inv-m 15)))]
        (when (> lw 1.0e-12)
          [(/ lx lw) (/ ly lw)])))))


(defn- jacobian-max-scale
  [mat4 [px py]]
  (let [px (double px)
        py (double py)
        m0 (nth mat4 0) m1 (nth mat4 1) m3 (nth mat4 3)
        m4 (nth mat4 4) m5 (nth mat4 5) m7 (nth mat4 7)
        m12 (nth mat4 12) m13 (nth mat4 13) m15 (nth mat4 15)
        ox (+ (* m0 px) (* m4 py) m12)
        oy (+ (* m1 px) (* m5 py) m13)
        ow (+ (* m3 px) (* m7 py) m15)]
    (when (>= ow m/EPSILON)
      (let [inv-w2 (/ 1.0 (* ow ow))
            j00 (* (- (* m0 ow) (* ox m3)) inv-w2)
            j01 (* (- (* m4 ow) (* ox m7)) inv-w2)
            j10 (* (- (* m1 ow) (* oy m3)) inv-w2)
            j11 (* (- (* m5 ow) (* oy m7)) inv-w2)
            f (+ (* j00 j00) (* j01 j01) (* j10 j10) (* j11 j11))
            d (- (* j00 j11) (* j01 j10))]
        (m/msqrt (/ (+ f (m/msqrt (max 0.0 (- (* f f) (* 4.0 d d))))) 2.0))))))


(defn- matrix-max-scale
  "Maximum local 2D screen-space scale factor of `model-m`. Exact singular
   value for 2D-affine matrices; for projective 4×4 matrices evaluates the
   perspective Jacobian at sample points in front of the near plane."
  ([model-m]
   (matrix-max-scale model-m nil))
  ([model-m rect-or-pt]
   (if (m/matrix4-affine? model-m)
     (affine-max-scale model-m)
     (let [samples (cond
                     (and (vector? rect-or-pt) (= 4 (count rect-or-pt)))
                     (let [[x y w h] rect-or-pt
                           x (double x) y (double y) w (double w) h (double h)]
                       [[(+ x (* 0.5 w)) (+ y (* 0.5 h))]
                        [x y] [(+ x w) y] [(+ x w) (+ y h)] [x (+ y h)]])
                     (and (vector? rect-or-pt) (= 2 (count rect-or-pt)))
                     [rect-or-pt]
                     :else [[0.0 0.0]])
           scales (keep #(jacobian-max-scale model-m %) samples)]
       (if (seq scales)
         (apply max scales)
         1.0)))))


(defn- project-polygon-2d
  "Project a closed 2D polygon `pts` through `mat4`, clipping against the
   homogeneous near plane `w >= EPSILON` before dividing by `w`. Returns a
   coalesced vector of projected `[x y]` points, or `[]` when fully behind
   the near plane."
  [pts mat4]
  (if (m/matrix4-affine? mat4)
    (let [a (m/matrix4->affine mat4)]
      (coalesce (mapv #(m/transform-point a %) pts)))
    (let [homog (mapv #(project-homog-2d mat4 %) pts)
          clipped (clip-homogeneous-near-plane homog m/EPSILON)]
      (if (< (count clipped) 3)
        []
        (coalesce (mapv (fn [[ox oy ow]] [(/ ox ow) (/ oy ow)]) clipped))))))


(defn- project-open-polyline-2d
  "Project an open 2D polyline `pts` through `mat4`, clipping each segment
   against the homogeneous near plane `w >= EPSILON` before dividing by `w`.
   Segments separated by a behind-plane gap become separate open subpaths."
  [pts mat4]
  (if (m/matrix4-affine? mat4)
    (let [a (m/matrix4->affine mat4)
          ps (coalesce-line (mapv #(m/transform-point a %) pts))]
      (if (>= (count ps) 2)
        [{:closed? false :points ps}]
        []))
    (let [homog (mapv #(project-homog-2d mat4 %) pts)
          eps m/EPSILON
          to-2d (fn [[ox oy ow]] [(/ ox ow) (/ oy ow)])
          finish (fn [out cur]
                   (let [ps (coalesce-line cur)]
                     (if (>= (count ps) 2)
                       (conj out {:closed? false :points ps})
                       out)))]
      (if (< (count homog) 2)
        []
        (loop [i 0
               out []
               cur []]
          (if (= i (dec (count homog)))
            (finish out cur)
            (let [a (nth homog i)
                  b (nth homog (inc i))
                  in-a? (>= (nth a 2) eps)
                  in-b? (>= (nth b 2) eps)]
              (cond
                (and in-a? in-b?)
                (let [next-cur (if (empty? cur)
                                 [(to-2d a) (to-2d b)]
                                 (conj cur (to-2d b)))]
                  (recur (inc i) out next-cur))

                (and in-a? (not in-b?))
                (let [c (to-2d (near-plane-intersect a b eps))
                      next-cur (if (empty? cur)
                                 [(to-2d a) c]
                                 (conj cur c))]
                  (recur (inc i) (finish out next-cur) []))

                (and (not in-a?) in-b?)
                (let [c (to-2d (near-plane-intersect a b eps))]
                  (recur (inc i) out [c (to-2d b)]))

                :else
                (recur (inc i) out [])))))))))


(defn- project-shape-subpaths
  "Lower `shape` under 4×4 `model-m` (2D-affine or invertible projective) into
   `{:status :ok :fill-subpaths [...] :stroke-subpaths [...]}` or a structured
   refusal. Never throws on valid projective matrices or singular/invalid
   transforms. Implicitly closed open `:path` subpaths undergo polygon clipping
   for fills while retaining open-polyline segment clipping for strokes."
  [shape model-m]
  (let [mat (or model-m (m/identity-mat4))]
    (cond
      (not (mat4-invertible? mat))
      (refuse-result :singular-projective-transform {:matrix mat :shape shape})

      (not (vector? shape))
      (refuse-result :unsupported-shape {:shape shape})

      (m/matrix4-affine? mat)
      (try
        (let [sps (shape-subpaths shape mat)]
          {:status :ok :fill-subpaths sps :stroke-subpaths sps})
        (catch #?(:cljd Object :cljs :default :clj Throwable) e
          (refuse-result (or (:dao.postgraphics/reason (ex-data e)) :unsupported-shape)
                         {:shape shape :message (ex-message e)})))

      :else
      (case (first shape)
        :rect
        (if-not (and (= 2 (count shape))
                     (positive-rect? (second shape))
                     (every? safe-coord? (second shape)))
          (refuse-result :unsupported-shape {:shape shape :reason :invalid-rect})
          (let [[_ [x y w h]] shape
                pts (project-polygon-2d [[x y] [(+ x w) y] [(+ x w) (+ y h)] [x (+ y h)]] mat)]
            (if (< (count pts) 3)
              (refuse-result :clipped-behind-near-plane {:shape shape :matrix mat})
              (let [sps [{:closed? true :points pts}]]
                {:status :ok
                 :fill-subpaths sps
                 :stroke-subpaths sps}))))

        :rounded-rect
        (let [rect (when (= 3 (count shape)) (second shape))
              radii (when (= 3 (count shape)) (nth shape 2))
              clamped (when (and (vector? rect) (= 4 (count rect))
                                 (every? safe-coord? rect))
                        (profile/normalize-corner-radii rect radii))]
          (if-not clamped
            (refuse-result :unsupported-shape {:shape shape :reason :invalid-rounded-rect})
            (let [[x y w h] rect
                  [tl tr br bl] clamped
                  local-pts (if (every? #(<= % m/EPSILON) clamped)
                              [[x y] [(+ x w) y] [(+ x w) (+ y h)] [x (+ y h)]]
                              (let [x0 (double x)
                                    y0 (double y)
                                    x1 (+ x0 (double w))
                                    y1 (+ y0 (double h))
                                    scale (matrix-max-scale mat rect)
                                    half-pi (/ m/PI 2.0)]
                                (vec
                                  (concat
                                    (corner-arc-points (+ x0 tl) (+ y0 tl) tl m/PI (* 1.5 m/PI)
                                                       (quarter-arc-steps tl scale))
                                    (corner-arc-points (- x1 tr) (+ y0 tr) tr (* 1.5 m/PI) (* 2.0 m/PI)
                                                       (quarter-arc-steps tr scale))
                                    (corner-arc-points (- x1 br) (- y1 br) br 0.0 half-pi
                                                       (quarter-arc-steps br scale))
                                    (corner-arc-points (+ x0 bl) (- y1 bl) bl half-pi m/PI
                                                       (quarter-arc-steps bl scale))))))
                  pts (project-polygon-2d local-pts mat)]
              (if (< (count pts) 3)
                (refuse-result :clipped-behind-near-plane {:shape shape :matrix mat})
                (let [sps [(ccw-contour pts)]]
                  {:status :ok
                   :fill-subpaths sps
                   :stroke-subpaths sps})))))

        :circle
        (if-not (and (= 3 (count shape))
                     (vec2? (second shape))
                     (every? safe-coord? (second shape))
                     (safe-coord? (nth shape 2))
                     (pos? (double (nth shape 2))))
          (refuse-result :unsupported-shape {:shape shape :reason :invalid-circle})
          (let [[_ [cx cy] r] shape
                scale (matrix-max-scale mat [(- cx r) (- cy r) (* 2.0 r) (* 2.0 r)])
                local-sp (circle-subpath [cx cy] r (m/mat4-scale [scale scale 1.0]))
                inv-s (/ 1.0 (max scale m/EPSILON))
                local-pts (mapv (fn [[px py]] [(* px inv-s) (* py inv-s)]) (:points local-sp))
                pts (project-polygon-2d local-pts mat)]
            (if (< (count pts) 3)
              (refuse-result :clipped-behind-near-plane {:shape shape :matrix mat})
              (let [sps [{:closed? true :points pts}]]
                {:status :ok
                 :fill-subpaths sps
                 :stroke-subpaths sps}))))

        :path
        (let [local-sps (when (and (= 2 (count shape)) (vector? (second shape)))
                          (try
                            (let [norm (normalize-path-segments (second shape))]
                              (when (every? (fn [seg] (every? safe-coord? (rest seg))) norm)
                                (flatten-path norm (m/identity-mat4))))
                            (catch #?(:cljd Object :cljs :default :clj Throwable) _ nil)))]
          (if-not local-sps
            (refuse-result :unsupported-shape {:shape shape :reason :invalid-path})
            (let [fill-sps
                  (vec
                    (keep (fn [{:keys [points]}]
                            (let [pts (project-polygon-2d (coalesce points) mat)]
                              (when (>= (count pts) 3)
                                {:closed? true :points pts})))
                          local-sps))
                  stroke-sps
                  (vec
                    (mapcat (fn [{:keys [points closed?]}]
                              (if closed?
                                (let [pts (project-polygon-2d points mat)]
                                  (when (>= (count pts) 3)
                                    [{:closed? true :points pts}]))
                                (project-open-polyline-2d points mat)))
                            local-sps))]
              (if (and (seq local-sps) (empty? fill-sps) (empty? stroke-sps))
                (refuse-result :clipped-behind-near-plane {:shape shape :matrix mat})
                {:status :ok
                 :fill-subpaths fill-sps
                 :stroke-subpaths stroke-sps}))))

        (refuse-result :unsupported-shape {:shape shape})))))


(defn- project-clip-rect
  "Project a 2D clip rectangle `[x y w h]` through 4×4 matrix `mat4`, clipping
   against the homogeneous near plane `w >= EPSILON` before dividing by `w`.
   When `surface-extent` `[sw sh]` is provided, also intersects with `[0 0 sw sh]`."
  [[x y w h :as rect] mat4 surface-extent]
  (cond
    (not (and (vector? rect) (= 4 (count rect))
              (every? safe-coord? rect)
              (pos? (double w)) (pos? (double h))
              (safe-coord? (+ (double x) (double w)))
              (safe-coord? (+ (double y) (double h)))
              (m/matrix-valid-numbers? mat4 16)
              (or (nil? surface-extent)
                  (and (vector? surface-extent)
                       (= 2 (count surface-extent))
                       (every? safe-coord? surface-extent)
                       (pos? (double (first surface-extent)))
                       (pos? (double (second surface-extent)))))))
    (refuse-result :wrong-clip-extent {:rect rect :surface surface-extent})

    (nil? (try (m/mat4-invert mat4)
               (catch #?(:cljd Object :cljs :default :clj Throwable) _ nil)))
    (refuse-result :singular-projective-clip {:matrix mat4})

    :else
    (let [corners [[x y] [(+ x w) y] [(+ x w) (+ y h)] [x (+ y h)]]
          projected (mapv #(project-homog-2d mat4 %) corners)
          clipped (clip-homogeneous-near-plane projected m/EPSILON)]
      (if (< (count clipped) 3)
        (refuse-result :wrong-clip-extent {:projected projected :reason :clipped-behind-near-plane})
        (let [pts (mapv (fn [[ox oy ow]] [(/ ox ow) (/ oy ow)]) clipped)
              [x0 y0 x1 y1] (bbox pts)]
          (if-not (every? safe-coord? [x0 y0 x1 y1])
            (refuse-result :wrong-clip-extent {:projected-bbox [x0 y0 x1 y1] :reason :coordinate-out-of-range})
            (let [raw-l (m/mfloor x0)
                  raw-t (m/mfloor y0)
                  raw-r (- (m/mfloor (- x1)))
                  raw-b (- (m/mfloor (- y1)))
                  [l t r b] (if surface-extent
                              (let [[sw sh] surface-extent]
                                [(max 0 raw-l)
                                 (max 0 raw-t)
                                 (min (long sw) raw-r)
                                 (min (long sh) raw-b)])
                              [raw-l raw-t raw-r raw-b])]
              (if (and (< l r) (< t b))
                {:status :ok :bounds [l t (- r l) (- b t)]}
                (refuse-result :wrong-clip-extent
                               {:projected-bbox [x0 y0 x1 y1] :surface surface-extent})))))))))


(defn- transform-bounds
  "Transform local `[x y w h]` bounds through `model-m` (affine or invertible
   projective 4×4 matrix) into an axis-aligned device-space bounding rectangle
   `[x y w h]` using near-plane clipped homogeneous projection. Returns
   `{:status :ok :bounds ...}` or a structured refusal."
  [rect model-m surface-extent]
  (project-clip-rect rect (or model-m (m/identity-mat4)) surface-extent))


(defn- intersect-bounds
  "Intersect two `[x y w h]` bounds rectangles, returning `[l t w h]` or nil
   when disjoint."
  [[x1 y1 w1 h1] [x2 y2 w2 h2]]
  (let [l (max (double x1) (double x2))
        t (max (double y1) (double y2))
        r (min (+ (double x1) (double w1)) (+ (double x2) (double w2)))
        b (min (+ (double y1) (double h1)) (+ (double y2) (double h2)))]
    (when (and (< l r) (< t b))
      [l t (- r l) (- b t)])))


(defn- interpolate-rgba
  [c0 c1 f premultiplied?]
  (let [f (double f)
        omf (- 1.0 f)
        [r0 g0 b0 a0] c0
        [r1 g1 b1 a1] c1
        r0 (double r0) g0 (double g0) b0 (double b0) a0 (double a0)
        r1 (double r1) g1 (double g1) b1 (double b1) a1 (double a1)]
    (if premultiplied?
      (let [pa (+ (* a0 omf) (* a1 f))]
        (if (<= pa m/EPSILON)
          [0.0 0.0 0.0 0.0]
          [(/ (+ (* r0 a0 omf) (* r1 a1 f)) pa)
           (/ (+ (* g0 a0 omf) (* g1 a1 f)) pa)
           (/ (+ (* b0 a0 omf) (* b1 a1 f)) pa)
           pa]))
      [(+ (* r0 omf) (* r1 f))
       (+ (* g0 omf) (* g1 f))
       (+ (* b0 omf) (* b1 f))
       (+ (* a0 omf) (* a1 f))])))


(defn- sample-gradient-stops
  ([stops t]
   (sample-gradient-stops stops t false))
  ([stops t premultiplied?]
   (let [t (max 0.0 (min 1.0 (double t)))
         n (count stops)]
     (cond
       (= 1 n) (second (first stops))
       (<= t (first (first stops))) (second (first stops))
       (>= t (first (peek stops))) (second (peek stops))
       :else
       (loop [i 0]
         (let [[t0 c0] (nth stops i)
               [t1 c1] (nth stops (inc i))]
           (if (or (<= t t1) (= (inc i) (dec n)))
             (let [span (- t1 t0)
                   f (if (<= span m/EPSILON) 1.0 (/ (- t t0) span))]
               (interpolate-rgba c0 c1 f premultiplied?))
             (recur (inc i)))))))))


(defn- solve-radial-gradient-t
  "Solve the two-point/focal radial gradient parameter `t >= 0` from focal
   point `F` (start radius 0) to end circle `(C, R)`:
   `|F + t*(C - F) - P|^2 = (t*R)^2`."
  [[fx fy] [cx cy] radius x y]
  (let [r (double radius)]
    (if (<= r m/EPSILON)
      1.0
      (let [px (- (double x) (double fx))
            py (- (double y) (double fy))
            c (+ (* px px) (* py py))]
        (if (<= c (* m/EPSILON m/EPSILON))
          0.0
          (let [dx (- (double cx) (double fx))
                dy (- (double cy) (double fy))
                a (- (+ (* dx dx) (* dy dy)) (* r r))
                b (+ (* px dx) (* py dy))]
            (cond
              (<= (m/mabs a) m/EPSILON)
              (if (> b m/EPSILON)
                (/ c (* 2.0 b))
                1.0)

              (neg? a)
              (let [disc (max 0.0 (- (* b b) (* a c)))]
                (/ (- b (m/msqrt disc)) a))

              :else
              (let [disc (- (* b b) (* a c))]
                (if (neg? disc)
                  1.0
                  (let [s (m/msqrt disc)
                        t1 (/ (+ b s) a)
                        t2 (/ (- b s) a)]
                    (cond
                      (>= t1 0.0) t1
                      (>= t2 0.0) t2
                      :else 1.0)))))))))))


(defn- sample-gradient
  [{:keys [kind from to local-from local-to center local-center focal local-focal
           radius local-radius inv-transform stops interpolation-space source-space
           space premultiplied?]} x y]
  (let [local-pt (when inv-transform
                   (unproject-point-2d inv-transform [x y]))
        [sx sy] (if inv-transform
                  (or local-pt [0.0 0.0])
                  [(double x) (double y)])
        t (if (and inv-transform (nil? local-pt))
            0.0
            (case kind
              :linear
              (let [[x0 y0] (if inv-transform (or local-from from) from)
                    [x1 y1] (if inv-transform (or local-to to) to)
                    dx (- x1 x0)
                    dy (- y1 y0)
                    len2 (+ (* dx dx) (* dy dy))]
                (if (<= len2 m/EPSILON)
                  0.0
                  (/ (+ (* (- sx x0) dx) (* (- sy y0) dy)) len2)))
              :radial
              (let [c (if inv-transform (or local-center center) center)
                    f (if inv-transform (or local-focal local-center focal center) (or focal center))
                    r (if inv-transform (or local-radius radius) radius)]
                (solve-radial-gradient-t f c r sx sy))))
        interp-space (or interpolation-space source-space space :linear-srgb)
        target-space (or space interp-space)
        raw (sample-gradient-stops stops t (boolean premultiplied?))]
    (if (= interp-space target-space)
      raw
      (or (profile/convert-color raw interp-space target-space)
          raw))))


(defn- lower-gradient-stops
  [stops stop-source-space interp-space]
  (if-not (and (vector? stops) (seq stops))
    (refuse-result :unsupported-paint {:reason :invalid-gradient-stops :stops stops})
    (loop [i 0
           prev-t -1.0
           out []]
      (if (= i (count stops))
        {:status :ok :stops out}
        (let [stop (nth stops i)]
          (if-not (and (vector? stop) (= 2 (count stop))
                       (m/finite-number? (first stop))
                       (<= 0.0 (double (first stop)) 1.0)
                       (>= (double (first stop)) prev-t))
            (refuse-result :unsupported-paint {:reason :invalid-gradient-stop :stop stop :index i})
            (let [t (double (first stop))
                  raw-color (second stop)
                  tagged? (and (vector? raw-color) (= 3 (count raw-color)) (= :encoded (first raw-color)))
                  c-res (if tagged?
                          (resolve-color-in-space raw-color stop-source-space interp-space)
                          (let [src-res (resolve-color-in-space raw-color stop-source-space stop-source-space)]
                            (if (= :refused (:status src-res))
                              src-res
                              (if (= stop-source-space interp-space)
                                src-res
                                (if-let [converted (profile/convert-color (:rgba src-res)
                                                                          stop-source-space
                                                                          interp-space)]
                                  {:status :ok :rgba converted :source-space stop-source-space :space interp-space}
                                  (refuse-result :color-space-unsupported
                                                 {:color raw-color
                                                  :from stop-source-space
                                                  :to interp-space}))))))]
              (if (= :refused (:status c-res))
                c-res
                (recur (inc i) t (conj out [t (:rgba c-res)]))))))))))


(defn- gradient-fill?
  "A map fill lowered as a gradient: the kinds `lower-gradient` supports.
   Unsupported paint kinds keep their `:unsupported-paint` refusal instead
   of being masked by a `:vector/rich-styling` coverage refusal."
  [fill]
  (and (map? fill) (contains? #{:linear :radial} (:kind fill))))


(defn- normalize-node-opacity
  "Align full-opacity numeric representation with Layer 1 `world/normalize`
   (`1.0` -> `1`, `-0.0` / `0.0` -> `0`) before calling `world/node-combinations`
   so `(not= 1 1.0)` never produces a spurious `:opacity-group` combination."
  [node]
  (if (and (map? node) (number? (:opacity node)))
    (let [op (double (:opacity node))]
      (cond
        (== op 1.0) (assoc node :opacity 1)
        (== op 0.0) (assoc node :opacity 0)
        :else node))
    node))


(defn- node-layer1-requirements
  "The exact Layer 1 requirements a node relies on, in the vocabulary
   world/projection requests and world/sink-coverage proves: its semantic
   descriptors (world/node-descriptors) and every Layer 1 combination it
   relies on (world/node-combinations, including clip combinations checked
   independently of isolation)."
  [node]
  (let [node (normalize-node-opacity node)
        raw (if (sequential? (:clip node))
              (world/node-combinations node)
              (world/node-combinations (dissoc node :clip)))
        clip (when-some [c (:clip node)]
               (if (and (sequential? c) (= :path (first c)))
                 #{:clip-path}
                 #{:clip-rect}))
        combs (filter #(or (profile/isolation-combination? %)
                           (not (profile/canonical-blend-mode %)))
                      raw)]
    (into (world/node-descriptors node)
          (concat combs clip))))


(defn- non-normal-blend?
  [node]
  (and (:blend node)
       (not= :source-over (profile/canonical-blend-mode (:blend node)))))


(defn- shape-coverage-request
  "What a :vector/shape node asks the sink to cover: its Layer 2 effects
   together with its exact Layer 1 requirements, never interchangeable ones."
  [node shape-kind]
  (into (node-layer1-requirements node)
        (cond-> #{}
          (= :rounded-rect shape-kind) (conj :ui/rounded-rect)
          (world/semantic-paint? (:fill node)) (conj :paint/semantic)
          (profile/mandatory-isolation? node) (conj :ui/isolation)
          (:shadow node) (conj :ui/shadow)
          (:backdrop node) (conj :ui/backdrop)
          (non-normal-blend? node) (conj :ui/blend))))


(defn- group-coverage-request
  "What a :ui/group node asks the sink to cover."
  [node]
  (into (node-layer1-requirements node)
        (cond-> #{}
          (profile/mandatory-isolation? node) (conj :ui/isolation)
          (:mask node) (conj :ui/masks)
          (:blur node) (conj :ui/blur)
          (non-normal-blend? node) (conj :ui/blend))))


(defn- text-coverage-request
  "What a :text/paragraph node asks the sink to cover."
  [node]
  (into (node-layer1-requirements node)
        (cond-> #{:text/shaping}
          (profile/mandatory-isolation? node) (conj :ui/isolation)
          (:outline node) (conj :text/outlined)
          (:path node) (conj :text/path-placement))))


(def ^:private effect-attributes
  "The node attribute that carries each Layer 2 effect an authorized
   derivation can downgrade: the derivation lowers the node as if that
   attribute were absent (v11 §2.1 rule 3: a policy-approved approximation
   yields a distinct derived root)."
  {:ui/shadow :shadow
   :ui/backdrop :backdrop
   :ui/masks :mask
   :ui/blur :blur
   :ui/blend :blend
   :text/outlined :outline
   :text/path-placement :path})


(defn- carried-requirements
  "`{request-item #{effect}}` for every item of `request` that only attributes
   carrying a derivable effect cause, for gui-effect-coverage's fresh check:
   an item every carrier of which is derived is no longer requested. Found by
   difference against world/node-descriptors and world/node-combinations
   themselves (`request-of` of the node without the attribute), never by a
   second table. An item with any other cause (`:opacity-group`, a gradient's
   `:vector/rich-styling`) has no entry and stays mandatory."
  [node request request-of]
  (let [derivable (keep (fn [[effect attribute]]
                          (when (and (contains? request effect)
                                     (contains? node attribute))
                            [attribute effect]))
                        effect-attributes)
        attributes (map first derivable)
        without (fn [removed] (request-of (apply dissoc node removed)))]
    (if (empty? derivable)
      {}
      (let [base (without attributes)]
        (into {}
              (keep (fn [item]
                      (when-not (contains? base item)
                        (let [carriers (seq (keep (fn [[attribute effect]]
                                                    (when (contains? (without (remove #(= attribute %)
                                                                                      attributes))
                                                                     item)
                                                      effect))
                                                  derivable))]
                          (when carriers
                            [item (set carriers)]))))
                    request))))))


(defn- paint-kind-error
  "Validate fill/stroke paint kinds BEFORE effect coverage so an unsupported
   paint kind always refuses `:unsupported-paint` ahead of any missing
   capability coverage. Answers a refusal result or nil. Mirrors
   lower-fill-paint / lower-gradient / lower-semantic-fill / lower-stroke-paint
   kind support."
  [node]
  (let [fill (:fill node)
        stroke (:stroke node)]
    (cond
      (and (map? fill)
           (not (gradient-fill? fill))
           (not (world/semantic-paint? fill)))
      (refuse-result :unsupported-paint {:fill fill})

      (and (some? fill) (not (map? fill)) (not (vector? fill)))
      (refuse-result :unsupported-paint {:fill fill})

      (and (some? stroke)
           (or (not (map? stroke))
               (world/semantic-paint? stroke)
               (world/semantic-paint? (:color stroke))))
      (refuse-result :unsupported-stroke {:stroke stroke})

      :else nil)))


(defn- lower-gradient
  [fill source-default-space target-space model-m]
  (let [model-m (or model-m (m/identity-mat4))
        kind (:kind fill)
        ;; v11:152 (world.cljc color?): untagged RGBA stops are straight
        ;; alpha in the profile default source space; :space /
        ;; :interpolation-space name the interpolation space only.
        stop-source-space source-default-space
        interp-space (or (:interpolation-space fill) (:space fill) source-default-space)
        premultiplied? (boolean (or (:premultiplied? fill) (= :premultiplied (:alpha-mode fill))))
        projective? (not (m/matrix4-affine? model-m))
        inv-m (try (when (m/matrix-valid-numbers? model-m 16)
                     (m/mat4-invert model-m))
                   (catch #?(:cljd Object :cljs :default :clj Throwable) _ nil))]
    (cond
      (not (contains? profile/working-color-spaces stop-source-space))
      (refuse-result :color-space-unsupported {:space stop-source-space :fill fill})

      (not (contains? profile/working-color-spaces interp-space))
      (refuse-result :color-space-unsupported {:space interp-space :fill fill})

      (nil? inv-m)
      (refuse-result :singular-projective-transform {:matrix model-m :fill fill})

      (= :linear kind)
      (let [from (:from fill)
            to (:to fill)]
        (if-not (and (vector? from) (= 2 (count from)) (every? m/finite-number? from)
                     (vector? to) (= 2 (count to)) (every? m/finite-number? to))
          (refuse-result :unsupported-paint {:fill fill :reason :invalid-linear-gradient})
          (let [stops-res (lower-gradient-stops (:stops fill) stop-source-space interp-space)]
            (if (= :refused (:status stops-res))
              stops-res
              (let [local-from [(double (first from)) (double (second from))]
                    local-to [(double (first to)) (double (second to))]
                    t-from (project-point-2d model-m local-from)
                    t-to (project-point-2d model-m local-to)]
                (if (and (not projective?) (not (and t-from t-to)))
                  (refuse-result :invalid-transform {:fill fill :reason :gradient-behind-near-plane})
                  {:status :ok
                   :gradient (cond-> {:kind :linear
                                      :interpolation-space interp-space
                                      :source-space stop-source-space
                                      :space target-space
                                      :premultiplied? premultiplied?
                                      :stops (:stops stops-res)
                                      :inv-transform inv-m
                                      :local-from local-from
                                      :local-to local-to}
                               t-from (assoc :from t-from)
                               t-to (assoc :to t-to))}))))))

      (= :radial kind)
      (let [center (:center fill)
            focal (cond
                    (contains? fill :focus) (:focus fill)
                    (contains? fill :focal) (:focal fill)
                    :else center)
            radius (:radius fill)]
        (if-not (and (vector? center) (= 2 (count center)) (every? m/finite-number? center)
                     (vector? focal) (= 2 (count focal)) (every? m/finite-number? focal)
                     (m/finite-number? radius) (pos? (double radius)))
          (refuse-result :unsupported-paint {:fill fill :reason :invalid-radial-gradient})
          (let [stops-res (lower-gradient-stops (:stops fill) stop-source-space interp-space)]
            (if (= :refused (:status stops-res))
              stops-res
              (let [local-center [(double (first center)) (double (second center))]
                    local-focal [(double (first focal)) (double (second focal))]
                    local-radius (double radius)
                    t-center (project-point-2d model-m local-center)
                    t-focal (project-point-2d model-m local-focal)
                    scale (matrix-max-scale model-m center)]
                (if (and (not projective?) (not (and t-center t-focal)))
                  (refuse-result :invalid-transform {:fill fill :reason :gradient-behind-near-plane})
                  {:status :ok
                   :gradient (cond-> {:kind :radial
                                      :interpolation-space interp-space
                                      :source-space stop-source-space
                                      :space target-space
                                      :premultiplied? premultiplied?
                                      :stops (:stops stops-res)
                                      :inv-transform inv-m
                                      :local-center local-center
                                      :local-focal local-focal
                                      :local-radius local-radius}
                               t-center (assoc :center t-center
                                               :radius (* local-radius scale))
                               t-focal (assoc :focal t-focal))}))))))

      :else
      (refuse-result :unsupported-paint {:fill fill :kind kind}))))


(defn- scale-rgba-opacity
  [rgba opacity]
  (let [op (double opacity)]
    (if (== op 1.0)
      rgba
      (assoc rgba 3 (* (double (nth rgba 3)) op)))))


(defn- scale-gradient-opacity
  [grad opacity]
  (let [op (double opacity)]
    (if (== op 1.0)
      grad
      (update grad :stops
              (fn [stops]
                (mapv (fn [[t c]] [t (scale-rgba-opacity c op)]) stops))))))


(defn- untrusted-semantic-shader-def?
  "True when a catalog entry attempts to smuggle raw WGSL, yang.wgsl EDN,
   or an unverified pre-admitted `{:status :admitted ...}` record."
  [raw-def]
  (or (string? raw-def)
      (and (vector? raw-def) (seq raw-def) (= :wgsl/module (first raw-def)))
      (not (wgpu-uast/plain-map? raw-def))
      (contains? raw-def :wgsl)
      (contains? raw-def :wgsl-edn)
      (contains? raw-def :status)))


(defn- wgpu-binding->command-binding
  [{:keys [group binding kind stage]}]
  (let [opts (case kind
               :texture {:sample :float :dim :2d}
               :sampler {:kind :filtering}
               {})]
    [[group binding] kind #{stage} opts]))


(defn- resolve-semantic-approval
  [shader-id context]
  (let [entry (get-in context [:approved-shaders shader-id])]
    (cond
      (and (map? entry) (not (sorted? entry)))
      {:approved (:approved entry)
       :manifest (or (:manifest entry) (:manifest context))}

      (and (vector? entry) (= 2 (count entry)))
      {:approved entry
       :manifest (or (:manifest context) (second entry))}

      :else
      {:approved (:approved context)
       :manifest (:manifest context)})))


(defn- color-output-type?
  [t]
  (or (= [:vec :f32 3] t) (= [:vec :f32 4] t)))


(defn- semantic-sink-coverage-error
  [sink]
  (when (some? sink)
    (let [features (set (:features sink))
          caps (when (contains? sink :capabilities) (set (:capabilities sink)))]
      (cond
        (not (map? sink))
        (refuse-result :unsupported-coverage {:sink sink :reason :invalid-sink})

        (not (contains? features :paint/semantic))
        (refuse-result :unsupported-coverage
                       {:required :paint/semantic :features features})

        (and (some? caps) (not (contains? caps :vector/rich-styling)))
        (refuse-result :unsupported-coverage
                       {:required :vector/rich-styling :capabilities caps})

        :else nil))))


(defn lower-semantic-fill
  "Lower a Layer 1 `:kind :semantic` paint reference for a 2D `:vector/shape`
   `:fill` through local `dao.postgraphics.uast/admit` re-admission, approval-pin
   and profile governance, `yang.postgraphics.wgpu.uast/compile-wgsl`, and
   `wgpu-uast/pack-uniforms`, emitting a normalized `:dao.nao.wgpu/program`
   command (zero `dao.nao.wgpu` host ABI changes) paired with a prepared
   `yang.postgraphics.software` visual evaluator for CPU parity/fallback.

   Refuses cleanly without throwing for malformed semantic paint maps,
   unsupported profiles, unknown/untrusted/unapproved shaders, derivative-bearing
   shaders without coverage, unsupported sink coverage, or invalid uniform inputs."
  [fill context]
  (let [ctx (if (map? context) context {})
        shader-id (when (map? fill) (:shader fill))
        paint-profile (when (map? fill) (:profile fill))
        paint-space (when (map? fill) (:space fill))
        target-space (or paint-space (context-working-space ctx))
        allowed-profiles (or (:allowed-profiles ctx) #{software/visual-profile})
        require-sw? (get ctx :require-software-parity? true)
        output-transfer (get ctx :output-transfer :linear)
        alpha-mode (get ctx :alpha-mode :premultiplied)]
    (cond
      (not (world/semantic-paint? fill))
      (refuse-result :unsupported-paint {:fill fill :reason :invalid-semantic-paint})

      (not (contains? profile/working-color-spaces target-space))
      (refuse-result :color-space-unsupported {:space target-space :fill fill})

      (or (= software/exact-profile paint-profile)
          (not (contains? allowed-profiles paint-profile)))
      (refuse-result :unsupported-profile
                     {:profile paint-profile :allowed allowed-profiles :fill fill})

      :else
      (if-let [cov-err (semantic-sink-coverage-error (:sink ctx))]
        cov-err
        (let [catalog (:semantic-shaders ctx)
              raw-def (when (wgpu-uast/plain-map? catalog) (get catalog shader-id))]
          (cond
            (nil? raw-def)
            (refuse-result :unsupported-paint
                           {:shader shader-id :reason :unknown-semantic-shader})

            (untrusted-semantic-shader-def? raw-def)
            (refuse-result :untrusted-shader
                           {:shader shader-id :reason :untrusted-shader-definition})

            :else
            (let [admit-opts (cond-> {:stage :fragment}
                               (:limits ctx) (assoc :limits (:limits ctx)))
                  admitted (uast/admit raw-def admit-opts)]
              (if (not= :admitted (:status admitted))
                {:status :refused
                 :reason :admission-refused
                 :detail {:shader shader-id}
                 :diagnostics (:diagnostics admitted)}
                (let [graph (:graph admitted)
                      deriv-diag (software/derivative-diagnostic graph)]
                  (cond
                    (not (some #(color-output-type? (:type %)) (:outputs graph)))
                    (refuse-result :unsupported-paint
                                   {:shader shader-id :reason :color-output-required})

                    (and require-sw? (some? deriv-diag))
                    {:status :refused
                     :reason :unsupported-coverage
                     :detail {:shader shader-id
                              :cause :derivative-unevaluable
                              :diagnostic deriv-diag}
                     :diagnostics [deriv-diag]}

                    :else
                    (let [{:keys [approved manifest]} (resolve-semantic-approval shader-id ctx)
                          entry (get ctx :entry :draw2d/semantic_fill)
                          attr-sig (mapv (juxt :name :type :uniform) (:inputs graph))
                          basis (cond-> {:manifest manifest
                                         :approved approved
                                         :binding-realization (get ctx :binding-realization :packed-uniform-v1)
                                         :entry entry
                                         :attribute-signature attr-sig
                                         :precision :f32
                                         :features (or (:features ctx) #{})
                                         :output-transfer output-transfer
                                         :alpha-mode alpha-mode}
                                  (:input-realizations ctx)
                                  (assoc :input-realizations (:input-realizations ctx))
                                  (:limits ctx)
                                  (assoc :limits (:limits ctx)))
                          compiled (wgpu-uast/compile-wgsl admitted basis)]
                      (if (not= :ok (:status compiled))
                        {:status :refused
                         :reason (:reason compiled)
                         :detail {:shader shader-id}
                         :diagnostics (:diagnostics compiled)}
                        (let [uniform-size (get-in compiled [:layout :uniforms :size] 0)
                              fill-inputs (or (:inputs fill) {})
                              packed (if (pos? uniform-size)
                                       (wgpu-uast/pack-uniforms compiled fill-inputs)
                                       {:status :ok :size 0 :bytes []})]
                          (if (not= :ok (:status packed))
                            {:status :refused
                             :reason (:reason packed)
                             :detail {:shader shader-id}
                             :diagnostics (:diagnostics packed)}
                            (let [sw-prep (when require-sw?
                                            (software/prepare-visual-program
                                              raw-def
                                              (cond-> {:profile paint-profile
                                                       :manifest manifest
                                                       :approved approved
                                                       :entry entry
                                                       :output-transfer output-transfer
                                                       :alpha-mode alpha-mode
                                                       :features (or (:features ctx) #{})}
                                                (:input-realizations ctx)
                                                (assoc :input-realizations (:input-realizations ctx))
                                                (:limits ctx)
                                                (assoc :limits (:limits ctx)))))]
                              (if (and require-sw? (not= :ok (:status sw-prep)))
                                {:status :refused
                                 :reason (:reason sw-prep)
                                 :detail {:shader shader-id :stage :software-prepare}
                                 :diagnostics (:diagnostics sw-prep)}
                                (let [wgsl (:wgsl compiled)
                                      cmd-bindings (mapv wgpu-binding->command-binding (:bindings compiled))
                                      prog-id (or (:program-id ctx)
                                                  (keyword "draw2d-semantic"
                                                           (str (name shader-id)
                                                                "-"
                                                                (subs (:content-hash compiled) 0 12))))
                                      prog-cmd (command/normalize
                                                 {:dao.nao.wgpu/op :dao.nao.wgpu/program
                                                  :dao.nao.wgpu/epoch (get ctx :epoch 1)
                                                  :dao.nao.wgpu/request (get ctx :request word/one)
                                                  :dao.nao.wgpu/id prog-id
                                                  :dao.nao.wgpu/digest (jing/blake3-bytes (htext/utf8-encode wgsl))
                                                  :dao.nao.wgpu/wgsl wgsl
                                                  :dao.nao.wgpu/bindings cmd-bindings
                                                  :dao.nao.wgpu/vertex []})]
                                  (cond-> {:status :ok
                                           :paint-kind :semantic
                                           :shader shader-id
                                           :profile paint-profile
                                           :space target-space
                                           :inputs fill-inputs
                                           :program prog-cmd
                                           :wgsl wgsl
                                           :content-hash (:content-hash compiled)
                                           :specialization-key (:specialization-key compiled)
                                           :layout (:layout compiled)
                                           :bindings (:bindings compiled)
                                           :uniforms packed
                                           :derivation (:derivation compiled)}
                                    (:source-derivation compiled)
                                    (assoc :source-derivation (:source-derivation compiled))
                                    sw-prep
                                    (assoc :software-program sw-prep)))))))))))))))))))


(defn evaluate-semantic-fill-pixel
  "Evaluate a lowered semantic 2D fill at one pixel via `yang.postgraphics.software`
   for CPU fallback and SDR parity verification. Merges the fill's static uniform
   `:inputs` with per-pixel `:params` (e.g. `{:paint/uv [u v]}`)."
  [semantic-fill {:keys [params fields textures samples] :as pixel-inputs}]
  (let [sw-prog (:software-program semantic-fill)]
    (if-not sw-prog
      (refuse-result :unsupported-coverage {:cause :software-program-unavailable})
      (software/evaluate-visual-pixel
        sw-prog
        (cond-> {:params (merge (:inputs semantic-fill) (or params {}))}
          (some? fields) (assoc :fields fields)
          (some? textures) (assoc :textures textures)
          (some? samples) (assoc :samples samples))
        (select-keys pixel-inputs [:output-transfer :alpha-mode :apply-output-transfer?])))))


(defn- lower-fill-paint
  ([fill subpaths fill-rule source-default-space target-space model-m]
   (lower-fill-paint fill subpaths fill-rule source-default-space target-space model-m 1.0 nil))
  ([fill subpaths fill-rule source-default-space target-space model-m opacity]
   (lower-fill-paint fill subpaths fill-rule source-default-space target-space model-m opacity nil))
  ([fill subpaths fill-rule source-default-space target-space model-m opacity context]
   (cond
     (nil? fill)
     {:status :ok :pass nil}

     (vector? fill)
     (let [c-res (resolve-color-in-space fill source-default-space target-space)]
       (if (= :refused (:status c-res))
         c-res
         (let [rgba (scale-rgba-opacity (:rgba c-res) opacity)
               vs (triangulate-fill subpaths {:color rgba :fill-rule fill-rule})]
           {:status :ok
            :pass {:phase :fill
                   :paint-kind :solid
                   :source-space (:source-space c-res)
                   :space target-space
                   :color rgba
                   :vertices vs}})))

     (world/semantic-paint? fill)
     (if (< (double opacity) 1.0)
       (refuse-result :unsupported-coverage
                      {:cause :semantic-fill-opacity-unsupported
                       :opacity opacity})
       (let [sem-res (lower-semantic-fill fill (assoc (or context {}) :space target-space))]
         (if (not= :ok (:status sem-res))
           sem-res
           (let [base-vs (triangulate-fill subpaths {:color [1.0 1.0 1.0 1.0]
                                                     :fill-rule fill-rule})]
             {:status :ok
              :pass (assoc (dissoc sem-res :status)
                           :phase :fill
                           :vertices base-vs)}))))

     (map? fill)
     (let [g-res (lower-gradient fill source-default-space target-space model-m)]
       (if (= :refused (:status g-res))
         g-res
         (let [grad (scale-gradient-opacity (:gradient g-res) opacity)
               grad-plan (assoc grad :evaluation :per-fragment)
               base-vs (triangulate-fill subpaths {:color [1.0 1.0 1.0 1.0] :fill-rule fill-rule})
               colored-vs (mapv (fn [v]
                                  (let [[r g b a] (sample-gradient grad (nth v 0) (nth v 1))
                                        coverage (double (nth v 11))]
                                    (-> v
                                        (assoc 8 r)
                                        (assoc 9 g)
                                        (assoc 10 b)
                                        (assoc 11 (* (double a) coverage)))))
                                base-vs)]
           {:status :ok
            :pass {:phase :fill
                   :paint-kind (:kind grad)
                   :space target-space
                   :gradient grad
                   :gradient-plan grad-plan
                   :vertices colored-vs}})))

     :else
     (refuse-result :unsupported-paint {:fill fill}))))


(defn- valid-stroke-spec?
  [stroke]
  (let [dash-pat (or (:dash stroke) (:stroke-dash stroke))
        phase-val (cond
                    (contains? stroke :phase) (:phase stroke)
                    (contains? stroke :dash-offset) (:dash-offset stroke)
                    (contains? stroke :stroke-dash-offset) (:stroke-dash-offset stroke)
                    :else 0.0)]
    (and (or (not (contains? stroke :width))
             (and (m/finite-number? (:width stroke)) (pos? (double (:width stroke)))))
         (or (not (contains? stroke :join))
             (contains? #{:miter :round :bevel} (:join stroke)))
         (or (not (contains? stroke :cap))
             (contains? #{:butt :square :round} (:cap stroke)))
         (or (not (contains? stroke :miter-limit))
             (and (m/finite-number? (:miter-limit stroke))
                  (>= (double (:miter-limit stroke)) 1.0)))
         (m/finite-number? phase-val)
         (or (nil? dash-pat)
             (and (sequential? dash-pat)
                  (seq dash-pat)
                  (every? #(and (m/finite-number? %) (>= (double %) 0.0)) dash-pat)
                  (some #(pos? (double %)) dash-pat))))))


(defn- lower-stroke-paint
  ([stroke subpaths source-default-space target-space]
   (lower-stroke-paint stroke subpaths source-default-space target-space 1.0))
  ([stroke subpaths source-default-space target-space opacity]
   (cond
     (nil? stroke)
     {:status :ok :pass nil}

     (or (not (map? stroke))
         (world/semantic-paint? stroke)
         (world/semantic-paint? (:color stroke)))
     (refuse-result :unsupported-stroke {:stroke stroke})

     (not (valid-stroke-spec? stroke))
     (refuse-result :unsupported-paint {:stroke stroke :reason :invalid-stroke})

     :else
     (let [raw-color (get stroke :color [1.0 1.0 1.0 1.0])
           c-res (resolve-color-in-space raw-color source-default-space target-space)]
       (if (= :refused (:status c-res))
         c-res
         (let [rgba (scale-rgba-opacity (:rgba c-res) opacity)]
           (try
             (let [vs (expand-stroke subpaths (assoc stroke :color rgba))]
               {:status :ok
                :pass {:phase :stroke
                       :source-space (:source-space c-res)
                       :space target-space
                       :color rgba
                       :vertices vs}})
             (catch #?(:cljd Object :cljs :default :clj Throwable) e
               (refuse-result (or (:dao.postgraphics/reason (ex-data e)) :unsupported-paint)
                              {:stroke stroke :message (ex-message e)})))))))))


(defn- adjust-shadow-shape
  [shape [dx dy] spread kind]
  (when (vector? shape)
    (let [delta (if (= kind :drop) (double spread) (- (double spread)))]
      (case (first shape)
        :rect
        (when (and (= 2 (count shape))
                   (positive-rect? (second shape))
                   (every? safe-coord? (second shape)))
          (let [[_ [x y w h]] shape
                nw (+ (double w) (* 2.0 delta))
                nh (+ (double h) (* 2.0 delta))]
            (when (and (pos? nw) (pos? nh) (every? safe-coord? [nw nh]))
              [:rect [(+ (- (double x) delta) dx)
                      (+ (- (double y) delta) dy)
                      nw nh]])))

        :rounded-rect
        (when (and (= 3 (count shape))
                   (positive-rect? (second shape))
                   (every? safe-coord? (second shape)))
          (let [[_ [x y w h] radii] shape
                nw (+ (double w) (* 2.0 delta))
                nh (+ (double h) (* 2.0 delta))]
            (when (and (pos? nw) (pos? nh) (every? safe-coord? [nw nh]))
              (let [rs (or (profile/normalize-corner-radii [x y w h] radii) [0.0 0.0 0.0 0.0])
                    adj (mapv #(max 0.0 (+ % delta)) rs)]
                [:rounded-rect [(+ (- (double x) delta) dx)
                                (+ (- (double y) delta) dy)
                                nw nh]
                 adj]))))

        shape))))


(defn lower-shadow
  "Lower a `:drop` or `:inner` shadow semantic effect into a WGPU UI-branch
   shadow plan with explicit placement (`:behind-source` vs `:inside-source`),
   Gaussian-sigma blur kernel, mandatory isolation root, and coverage check."
  [node context]
  (try
    (cond
      (not (map? node))
      (refuse-result :invalid-node {:node node})

      (and (some? context) (not (map? context)))
      (refuse-result :invalid-context {:context context})

      :else
      (let [iso-diags (profile/validate-isolation node)
            op-res (parse-node-opacity node)
            xf-res (resolve-node-transform node context)]
        (cond
          (seq iso-diags)
          (refuse-result :mandatory-isolation-cannot-be-disabled {:diagnostics iso-diags})

          (= :refused (:status op-res))
          op-res

          (= :refused (:status xf-res))
          xf-res

          :else
          (let [space (context-working-space context)
                shadow (:shadow node)
                sigma (when (map? shadow)
                        (if (contains? shadow :sigma) (:sigma shadow) (:blur shadow)))]
            (cond
              (profile/blur-sigma-oversized? sigma)
              (refuse-result :blur-sigma-exceeds-limit
                             {:shadow shadow :sigma (double sigma) :max-sigma profile/max-blur-sigma})

              :else
              (let [sem (profile/shadow-semantic shadow space)]
                (if-not sem
                  (refuse-result :shadow-invalid {:shadow shadow :space space})
                  (let [cov (check-effects-coverage context #{:ui/shadow :ui/isolation})]
                    (if (= :refused (:status cov))
                      cov
                      (if (= :approximate (:status cov))
                        {:status :approximate
                         :kind :shadow
                         :downgrade (:downgrade cov)
                         :diagnostic (:diagnostic cov)}
                        (let [src-space (context-source-color-space context)
                              c-res (resolve-color-in-space (:color sem) src-space space)]
                          (if (= :refused (:status c-res))
                            c-res
                            (let [model-m (:model-m xf-res)
                                  opacity (:opacity op-res)
                                  shape (:shape node)
                                  shape-check (project-shape-subpaths shape model-m)]
                              (if (= :refused (:status shape-check))
                                shape-check
                                (let [adj-shape (adjust-shadow-shape shape (:offset sem) (:spread sem) (:kind sem))
                                      color (scale-rgba-opacity (:rgba c-res) opacity)
                                      shadow-sp-res (if adj-shape
                                                      (project-shape-subpaths adj-shape model-m)
                                                      {:status :ok :fill-subpaths [] :stroke-subpaths []})
                                      clip-sp-res (when (= :inner (:kind sem)) shape-check)]
                                  (cond
                                    (= :refused (:status shadow-sp-res)) shadow-sp-res
                                    (and clip-sp-res (= :refused (:status clip-sp-res))) clip-sp-res
                                    :else
                                    (let [fill-rule (let [fr (get node :fill-rule :nonzero)]
                                                      (if (contains? #{:nonzero :evenodd} fr) fr :nonzero))
                                          shadow-vs (if (seq (:fill-subpaths shadow-sp-res))
                                                      (triangulate-fill (:fill-subpaths shadow-sp-res)
                                                                        {:color color :fill-rule fill-rule})
                                                      [])
                                          clip-vs (when (= :inner (:kind sem))
                                                    (if (seq (:fill-subpaths clip-sp-res))
                                                      (triangulate-fill (:fill-subpaths clip-sp-res)
                                                                        {:color [1.0 1.0 1.0 1.0]
                                                                         :fill-rule fill-rule})
                                                      []))
                                          iso-root (or (:isolation-root context) (:id node) :root)]
                                      {:status :ok
                                       :kind :shadow
                                       :shadow-kind (:kind sem)
                                       :placement (:placement sem)
                                       :edge-policy (:edge-policy sem)
                                       :isolation-root iso-root
                                       :mandatory-isolation? true
                                       :blur (:blur-kernel sem)
                                       :offset (:offset sem)
                                       :spread (:spread sem)
                                       :color color
                                       :source-space (:source-space c-res)
                                       :space space
                                       :vertices shadow-vs
                                       :clip-vertices clip-vs})))))))))))))))))
    (catch #?(:cljd Object :cljs :default :clj Throwable) e
      (refuse-result (or (:dao.postgraphics/reason (ex-data e)) :shadow-invalid)
                     {:message (ex-message e)}))))


(defn lower-blend
  "Lower a named-space `:blend` mode into a WGPU UI-branch blend plan with
   premultiplied coverage semantics and mandatory isolation for non-normal
   blends."
  [node context]
  (try
    (cond
      (not (map? node))
      (refuse-result :invalid-node {:node node})

      (and (some? context) (not (map? context)))
      (refuse-result :invalid-context {:context context})

      :else
      (let [iso-diags (profile/validate-isolation node)]
        (if (seq iso-diags)
          (refuse-result :mandatory-isolation-cannot-be-disabled {:diagnostics iso-diags})
          (let [space (context-working-space context)
                mode (get node :blend :source-over)
                sem (profile/blend-semantic mode space)]
            (if-not sem
              (let [cov (check-effects-coverage context #{:ui/blend})]
                (if (= :approximate (:status cov))
                  {:status :approximate
                   :kind :blend
                   :requested-mode mode
                   :downgrade (:downgrade cov)
                   :diagnostic (:diagnostic cov)}
                  (if (= :refused (:status cov))
                    (if (#{:missing-sink-evidence :missing-required-support :output-space-unsupported}
                         (:reason cov))
                      cov
                      (refuse-result :blend-mode-unsupported {:mode mode :space space}))
                    (refuse-result :blend-mode-unsupported {:mode mode :space space}))))
              (let [needed (cond-> #{}
                             (:requires-isolation? sem) (conj :ui/blend :ui/isolation (:mode sem)))
                    cov (check-effects-coverage context needed)]
                (case (:status cov)
                  :refused cov
                  :approximate {:status :approximate
                                :kind :blend
                                :mode (:mode sem)
                                :downgrade (:downgrade cov)
                                :diagnostic (:diagnostic cov)}
                  {:status :ok
                   :kind :blend
                   :mode (:mode sem)
                   :space (:space sem)
                   :compositing (:compositing sem)
                   :requires-isolation? (:requires-isolation? sem)
                   :isolation-root (when (:requires-isolation? sem)
                                     (or (:isolation-root context) (:id node) :root))})))))))
    (catch #?(:cljd Object :cljs :default :clj Throwable) e
      (refuse-result (or (:dao.postgraphics/reason (ex-data e)) :blend-mode-unsupported)
                     {:message (ex-message e)}))))


(defn prefix-plan-valid?
  "True when a cached backdrop `plan` matches the current `prefix` state,
   `surface-extent`, and `bounds` key `[root revision view generation extent
   format space samples bounds caller-revision content-digest]`. Rejects stale
   revisions/generations/content digests, different isolation roots (no
   outside-root bleed), different views (no view aliasing), or mismatched clip
   extents."
  [plan prefix surface-extent bounds]
  (boolean
    (and (map? plan)
         (vector? (:key plan))
         (let [fresh (try
                       (backdrop prefix surface-extent bounds)
                       (catch #?(:cljd Object :cljs :default :clj Throwable) _ nil))]
           (and fresh (= (:key plan) (:key fresh)))))))


(defn lower-backdrop
  "Lower a `:backdrop` effect, preserving prefix-plan reuse keyed on
   `[root revision view generation extent format space samples bounds
   caller-revision content-digest]` with stale-prefix invalidation,
   outside-root bleed validation, and mandatory isolation enforcement."
  [node context]
  (try
    (cond
      (not (map? node))
      (refuse-result :invalid-node {:node node})

      (and (some? context) (not (map? context)))
      (refuse-result :invalid-context {:context context})

      :else
      (let [iso-diags (profile/validate-isolation node)
            xf-res (resolve-node-transform node context)]
        (cond
          (seq iso-diags)
          (refuse-result :mandatory-isolation-cannot-be-disabled {:diagnostics iso-diags})

          (= :refused (:status xf-res))
          xf-res

          :else
          (let [sigma (extract-blur-sigma (:backdrop node))]
            (if (profile/blur-sigma-oversized? sigma)
              (refuse-result :blur-sigma-exceeds-limit
                             {:backdrop (:backdrop node)
                              :sigma (double sigma)
                              :max-sigma profile/max-blur-sigma})
              (let [blur-sem (profile/blur-semantic (:backdrop node))]
                (if-not blur-sem
                  (refuse-result :backdrop-invalid {:backdrop (:backdrop node)})
                  (let [cov (check-effects-coverage context #{:ui/backdrop :ui/isolation})]
                    (case (:status cov)
                      :refused cov
                      :approximate {:status :approximate
                                    :kind :backdrop
                                    :downgrade (:downgrade cov)
                                    :diagnostic (:diagnostic cov)}
                      (let [prefix (:prefix context)
                            active-root (:isolation-root context)
                            surface-extent (or (:surface-extent context)
                                               (when (map? prefix) (:extent prefix)))
                            ctx-bounds (:bounds context)
                            ctx-clip-bounds (:clip-bounds context)
                            bad-ctx-bounds? (and (some? ctx-bounds)
                                                 (not (and (vector? ctx-bounds)
                                                           (= 4 (count ctx-bounds))
                                                           (every? safe-coord? ctx-bounds)
                                                           (pos? (double (nth ctx-bounds 2)))
                                                           (pos? (double (nth ctx-bounds 3))))))
                            bad-clip-bounds? (and (some? ctx-clip-bounds)
                                                  (not (and (vector? ctx-clip-bounds)
                                                            (= 4 (count ctx-clip-bounds))
                                                            (every? safe-coord? ctx-clip-bounds))))
                            local-bounds (when-not (some? ctx-bounds)
                                           (shape-bounds (:shape node)))
                            bounds-res (cond
                                         bad-ctx-bounds?
                                         (refuse-result :backdrop-prefix-invalid {:bounds ctx-bounds})

                                         bad-clip-bounds?
                                         (refuse-result :wrong-clip-extent {:clip-bounds ctx-clip-bounds})

                                         (some? ctx-bounds)
                                         {:status :ok :bounds ctx-bounds}

                                         local-bounds
                                         (transform-bounds local-bounds (:model-m xf-res) surface-extent)

                                         :else nil)]
                        (cond
                          (not (map? prefix))
                          (refuse-result :backdrop-prefix-invalid
                                         {:prefix prefix :surface-extent surface-extent})

                          (or (nil? active-root)
                              (nil? (:root prefix))
                              (not= active-root (:root prefix)))
                          (refuse-result :outside-root-bleed
                                         {:isolation-root active-root
                                          :prefix-root (:root prefix)})

                          (and bounds-res (= :refused (:status bounds-res)))
                          bounds-res

                          :else
                          (let [raw-bounds (:bounds bounds-res)
                                bounds (if (and raw-bounds ctx-clip-bounds)
                                         (intersect-bounds raw-bounds ctx-clip-bounds)
                                         raw-bounds)
                                fresh (when (and prefix surface-extent bounds)
                                        (try
                                          (backdrop prefix surface-extent bounds)
                                          (catch #?(:cljd Object :cljs :default :clj Throwable) _ :invalid)))]
                            (cond
                              (or (nil? fresh) (= :invalid fresh))
                              (refuse-result :backdrop-prefix-invalid
                                             {:prefix prefix :surface-extent surface-extent :bounds bounds})

                              (and (:cached-prefix-plan context)
                                   (:reject-stale-prefix? context)
                                   (not (prefix-plan-valid? (:cached-prefix-plan context)
                                                            prefix surface-extent bounds)))
                              (refuse-result :stale-prefix-snapshot
                                             {:cached-key (:key (:cached-prefix-plan context))
                                              :expected-key (:key fresh)})

                              :else
                              (let [cached (:cached-prefix-plan context)
                                    reused? (boolean (and cached
                                                          (prefix-plan-valid? cached prefix surface-extent bounds)))
                                    plan (if reused? cached fresh)]
                                {:status :ok
                                 :kind :backdrop
                                 :prefix-plan plan
                                 :reused? reused?
                                 :invalidated-stale? (boolean (and cached (not reused?)))
                                 :blur blur-sem
                                 :isolation-root (:root prefix)
                                 :outside-root-bleed? false}))))))))))))))
    (catch #?(:cljd Object :cljs :default :clj Throwable) e
      (refuse-result (or (:dao.postgraphics/reason (ex-data e)) :backdrop-prefix-invalid)
                     {:message (ex-message e)}))))


(defn- polyline-arc-segments
  [pts]
  (when (and (vector? pts) (>= (count pts) 2))
    (loop [i 0
           acc-s 0.0
           out []]
      (if (= i (dec (count pts)))
        (when (seq out) out)
        (let [[x0 y0] (nth pts i)
              [x1 y1] (nth pts (inc i))
              dx (- (double x1) (double x0))
              dy (- (double y1) (double y0))
              len (m/msqrt (+ (* dx dx) (* dy dy)))]
          (if (<= len m/EPSILON)
            (recur (inc i) acc-s out)
            (let [end-s (+ acc-s len)
                  angle (m/matan2 dy dx)]
              (recur (inc i) end-s
                     (conj out {:x0 (double x0) :y0 (double y0)
                                :x1 (double x1) :y1 (double y1)
                                :start-s acc-s :end-s end-s :len len :angle angle})))))))))


(defn- sample-arc-segments
  [segs s]
  (let [s (double s)
        seg (or (first (filter #(<= s (:end-s %)) segs)) (peek segs))
        t (if (<= (:len seg) m/EPSILON)
            0.0
            (max 0.0 (min 1.0 (/ (- s (:start-s seg)) (:len seg)))))]
    {:x (+ (:x0 seg) (* t (- (:x1 seg) (:x0 seg))))
     :y (+ (:y0 seg) (* t (- (:y1 seg) (:y0 seg))))
     :angle (:angle seg)}))


(defn- glyph-run-index
  [g]
  (cond
    (contains? g :run-index) (:run-index g)
    (contains? g :run) (:run g)
    :else 0))


(defn- place-shaped-glyphs-on-path
  [path-spec glyphs model-m]
  (if-not (map? path-spec)
    (refuse-result :invalid-path-placement {:path path-spec :reason :invalid-path-spec})
    (let [raw-pts (:points path-spec)
          raw-segs (:segments path-spec)
          bad-points? (and (contains? path-spec :points)
                           (some? raw-pts)
                           (not (and (vector? raw-pts)
                                     (every? #(and (vec2? %) (every? safe-coord? %)) raw-pts))))
          raw-offset (if (contains? path-spec :offset) (:offset path-spec) 0.0)
          bad-offset? (not (safe-coord? raw-offset))
          overflow (get path-spec :overflow :clip)]
      (cond
        bad-points?
        (refuse-result :invalid-path-placement {:path path-spec :reason :invalid-points})

        bad-offset?
        (refuse-result :invalid-path-placement {:path path-spec :offset raw-offset :reason :invalid-offset})

        (not (contains? #{:clip :ellipsis :visible} overflow))
        (refuse-result :invalid-path-placement {:path path-spec :overflow overflow})

        :else
        (let [proj-pts (cond
                         (vector? raw-pts)
                         (vec (keep #(project-point-2d model-m [(double (first %)) (double (second %))])
                                    raw-pts))

                         (vector? raw-segs)
                         (let [norm (normalize-path-segments raw-segs)
                               subpaths (when (every? (fn [seg] (and (vector? seg) (every? safe-coord? (rest seg)))) norm)
                                          (try
                                            (flatten-path norm (if (m/matrix4-affine? model-m)
                                                                 model-m
                                                                 (m/identity-mat4)))
                                            (catch #?(:cljd Object :cljs :default :clj Throwable) _ nil)))]
                           (when (seq subpaths)
                             (if (m/matrix4-affine? model-m)
                               (vec (mapcat :points subpaths))
                               (vec (keep #(project-point-2d model-m %) (mapcat :points subpaths))))))

                         :else nil)
              segs (polyline-arc-segments proj-pts)
              offset (double raw-offset)]
          (if (nil? segs)
            (refuse-result :invalid-path-placement {:path path-spec :reason :degenerate-path})
            (let [total-len (:end-s (peek segs))]
              (loop [gs glyphs
                     pen offset
                     out []]
                (if-let [g (first gs)]
                  (let [adv (double (:x-advance g))
                        anchor-s (+ pen (* 0.5 adv))
                        out-of-range? (or (< anchor-s 0.0) (> anchor-s total-len))]
                    (if (and (= :clip overflow) out-of-range?)
                      (recur (next gs) (+ pen adv) out)
                      (let [{:keys [x y angle]} (sample-arc-segments segs (max 0.0 (min total-len anchor-s)))]
                        (recur (next gs)
                               (+ pen adv)
                               (conj out {:glyph-id (:glyph-id g)
                                          :cluster (:cluster g)
                                          :run-index (glyph-run-index g)
                                          :x (+ x (double (get g :x-offset 0.0)))
                                          :y (+ y (double (get g :y-offset 0.0)))
                                          :angle angle
                                          :advance adv
                                          :clipped? out-of-range?})))))
                  {:status :ok
                   :path-placement {:total-length total-len
                                    :offset offset
                                    :overflow overflow
                                    :placements out}})))))))))


(defn- valid-shaper-id?
  [sid]
  (or (qualified-keyword? sid)
      (and (string? sid) (pos? (count sid)))))


(defn- valid-shaped-glyph?
  [g total-chars run-count]
  (and (map? g)
       (let [has-ri? (contains? g :run-index)
             has-r? (contains? g :run)
             ri (glyph-run-index g)]
         (and (integer? (:cluster g))
              (<= 0 (:cluster g) total-chars)
              (integer? ri)
              (<= 0 ri)
              (< ri run-count)
              (or (not (and has-ri? has-r?))
                  (= (:run-index g) (:run g)))
              (m/finite-number? (:x-advance g))
              (>= (double (:x-advance g)) 0.0)
              (or (not (contains? g :x-offset)) (m/finite-number? (:x-offset g)))
              (or (not (contains? g :y-offset)) (m/finite-number? (:y-offset g)))))))


(defn- valid-shaped-cluster?
  [c total-chars]
  (and (map? c)
       (integer? (:logical-start c))
       (integer? (:logical-end c))
       (<= 0 (:logical-start c) (:logical-end c) total-chars)
       (m/finite-number? (:x c))
       (m/finite-number? (:advance c))))


(defn- valid-caret-stop?
  [cs total-chars]
  (and (map? cs)
       (integer? (:logical-index cs))
       (<= 0 (:logical-index cs) total-chars)
       (m/finite-number? (:x cs))
       (m/finite-number? (:y cs))))


(defn- valid-ligature?
  [lig total-chars]
  (and (map? lig)
       (integer? (:logical-start lig))
       (integer? (:logical-end lig))
       (<= 0 (:logical-start lig) (:logical-end lig) total-chars)))


(defn- resolve-shaping-evidence
  [node context]
  (let [shaper (:shaper context)
        node-shaper (:shaper node)]
    (cond
      (or (fn? shaper) (fn? node-shaper))
      ::callback-forbidden

      (or (= :missing shaper) (false? shaper))
      nil

      (map? (:shaped node))
      (:shaped node)

      (map? (:shaped context))
      (:shaped context)

      (map? shaper)
      (if (and (not (contains? shaper :glyphs))
               (some? (:id node))
               (map? (get shaper (:id node))))
        (get shaper (:id node))
        shaper)

      :else nil)))


(defn- scale-path-placement
  "Uniformly scale a logical `:path-placement` map by `s` so glyph anchors,
   advances, and total arc length keep identical proportions at every DPI."
  [pp s]
  (let [s (double s)]
    (-> pp
        (update :total-length #(* (double %) s))
        (update :offset #(* (double %) s))
        (update :placements
                (fn [ps]
                  (mapv (fn [p]
                          (-> p
                              (update :x #(* (double %) s))
                              (update :y #(* (double %) s))
                              (update :advance #(* (double %) s))))
                        ps))))))


(defn lower-styled-runs
  "Lower styled `:runs` for a `:text/paragraph` node using pinned shaping
   evidence (`:shaper-id`, `:glyphs`, `:clusters`, `:caret-stops`, and optional
   `:bidi`, `:features`, `:ligatures`). Refuses when shaping evidence is missing,
   callback-valued, or malformed; never fabricates per-character estimated
   advances or discards bidi/ligatures/features/path placement."
  [node context]
  (try
    (cond
      (not (map? node))
      (refuse-result :invalid-node {:node node})

      (and (some? context) (not (map? context)))
      (refuse-result :invalid-context {:context context})

      :else
      (let [iso-diags (profile/validate-isolation node)
            op-res (parse-node-opacity node)
            xf-res (resolve-node-transform node context)
            raw-origin (:origin context)
            bad-origin? (and (some? raw-origin)
                             (not (and (vec2? raw-origin)
                                       (every? safe-coord? raw-origin))))
            outline (:outline node)
            bad-outline? (and (contains? node :outline)
                              (some? outline)
                              (not (and (map? outline)
                                        (or (not (contains? outline :width))
                                            (and (m/finite-number? (:width outline))
                                                 (pos? (double (:width outline))))))))
            diags (profile/validate-styled-runs (:runs node))]
        (cond
          (seq iso-diags)
          (refuse-result :mandatory-isolation-cannot-be-disabled {:diagnostics iso-diags})

          (= :refused (:status op-res))
          op-res

          (= :refused (:status xf-res))
          xf-res

          bad-origin?
          (refuse-result :invalid-context {:origin raw-origin})

          bad-outline?
          (refuse-result :invalid-outline {:outline outline})

          (seq diags)
          (refuse-result :runs-invalid {:diagnostics diags})

          :else
          (let [request (text-coverage-request node)
                cov (check-effects-coverage
                      context request
                      (carried-requirements node request text-coverage-request))]
            (case (:status cov)
              :refused cov
              :approximate {:status :approximate
                            :id (:id node)
                            :kind :styled-runs
                            :downgrade (:downgrade cov)
                            :diagnostic (:diagnostic cov)}
              (let [fonts (:fonts context)
                    missing-font (when (map? fonts)
                                   (first (remove #(contains? fonts (:font %)) (:runs node))))
                    shaped (resolve-shaping-evidence node context)]
                (cond
                  missing-font
                  (refuse-result :missing-shaper {:missing-font (:font missing-font)})

                  (= ::callback-forbidden shaped)
                  (refuse-result :invalid-shaping-evidence
                                 {:reason :callback-shaper-forbidden})

                  (not (map? shaped))
                  (refuse-result :missing-shaper {:shaper (:shaper context)
                                                  :reason :missing-shaping-evidence})

                  :else
                  (let [runs (:runs node)
                        run-count (count runs)
                        total-chars (reduce + 0 (map #(count (:text %)) runs))
                        glyphs (:glyphs shaped)
                        clusters (:clusters shaped)
                        caret-stops (:caret-stops shaped)
                        ligatures (:ligatures shaped)
                        shaper-id (:shaper-id shaped)]
                    (if-not (and (valid-shaper-id? shaper-id)
                                 (vector? glyphs)
                                 (or (zero? total-chars) (seq glyphs))
                                 (every? #(valid-shaped-glyph? % total-chars run-count) glyphs)
                                 (vector? clusters)
                                 (or (zero? total-chars) (seq clusters))
                                 (every? #(valid-shaped-cluster? % total-chars) clusters)
                                 (or (empty? clusters)
                                     (every? (fn [g]
                                               (some (fn [c]
                                                       (<= (:logical-start c)
                                                           (:cluster g)
                                                           (:logical-end c)))
                                                     clusters))
                                             glyphs))
                                 (vector? caret-stops)
                                 (seq caret-stops)
                                 (every? #(valid-caret-stop? % total-chars) caret-stops)
                                 (or (nil? ligatures)
                                     (and (vector? ligatures)
                                          (every? #(valid-ligature? % total-chars) ligatures))))
                      (refuse-result :invalid-shaping-evidence
                                     {:shaper-id shaper-id
                                      :total-chars total-chars
                                      :run-count run-count
                                      :glyph-count (when (vector? glyphs) (count glyphs))
                                      :cluster-count (when (vector? clusters) (count clusters))
                                      :caret-stop-count (when (vector? caret-stops) (count caret-stops))})
                      (let [opacity (:opacity op-res)
                            space (context-working-space context)
                            src-space (context-source-color-space context)
                            default-fill-res (resolve-color-in-space
                                               (or (:fill node) [1.0 1.0 1.0 1.0]) src-space space)
                            outline-color-res (when outline
                                                (resolve-color-in-space
                                                  (or (:color outline) [0.0 0.0 0.0 1.0]) src-space space))]
                        (cond
                          (= :refused (:status default-fill-res)) default-fill-res
                          (and outline-color-res (= :refused (:status outline-color-res))) outline-color-res
                          :else
                          (let [run-results
                                (loop [rs runs
                                       idx 0
                                       logical-idx 0
                                       out []]
                                  (if-let [r (first rs)]
                                    (let [c-res (if (contains? r :color)
                                                  (resolve-color-in-space (:color r) src-space space)
                                                  default-fill-res)]
                                      (if (= :refused (:status c-res))
                                        c-res
                                        (let [n-chars (count (:text r))
                                              run-glyphs (filterv #(= idx (glyph-run-index %)) glyphs)
                                              rgba (scale-rgba-opacity (:rgba c-res) opacity)]
                                          (recur (next rs)
                                                 (inc idx)
                                                 (+ logical-idx n-chars)
                                                 (conj out {:font (:font r)
                                                            :size (double (:size r))
                                                            :weight (:weight r)
                                                            :italic? (boolean (:italic? r))
                                                            :language (or (:language r) (:language node))
                                                            :direction (or (:direction r) (:direction node))
                                                            :features (:features r)
                                                            :color rgba
                                                            :source-space (:source-space c-res)
                                                            :logical-range [logical-idx (+ logical-idx n-chars)]
                                                            :glyph-count (count run-glyphs)})))))
                                    {:status :ok :runs out :logical-length logical-idx}))]
                            (if (= :refused (:status run-results))
                              run-results
                              (let [model-m (:model-m xf-res)]
                                (if-not (mat4-invertible? model-m)
                                  (refuse-result :singular-projective-transform {:matrix model-m})
                                  (let [phys-s (::dpi-scale context)
                                        phys-p (::physical-placement context)
                                        phys-snap? (and (some? phys-s)
                                                        (map? phys-p)
                                                        (true? (:axis-aligned? phys-p))
                                                        (nil? (:path node))
                                                        (vector? (:px-bounds phys-p))
                                                        (= 4 (count (:px-bounds phys-p))))
                                        eff-model-m (if (and (some? phys-s) (not phys-snap?))
                                                      (m/mat4-mul (m/mat4-scale [(double phys-s) (double phys-s) 1.0])
                                                                  model-m)
                                                      model-m)
                                        ;; Place path glyphs in logical coordinates first so arc-length
                                        ;; offsets and glyph advances share one scale, then uniformly
                                        ;; scale finished geometry by DPI (never snapping path glyphs).
                                        raw-path-res (when (:path node)
                                                       (place-shaped-glyphs-on-path (:path node) glyphs model-m))
                                        path-res (if (and raw-path-res (= :ok (:status raw-path-res)) phys-s)
                                                   (update raw-path-res :path-placement scale-path-placement phys-s)
                                                   raw-path-res)]
                                    (if (and path-res (= :refused (:status path-res)))
                                      path-res
                                      (let [[ox oy] (or raw-origin [0.0 0.0])
                                            out-runs (:runs run-results)
                                            run-color (fn [ri] (:color (nth out-runs ri)))
                                            run-size (fn [ri] (:size (nth out-runs ri)))
                                            placements (get-in path-res [:path-placement :placements])
                                            out-verts-res
                                            (cond
                                              placements
                                              {:status :ok
                                               :vertices
                                               (vec
                                                 (mapcat
                                                   (fn [p]
                                                     (let [ri (:run-index p)
                                                           sz (let [raw-sz (run-size ri)]
                                                                (if phys-s (* raw-sz (double phys-s)) raw-sz))
                                                           col (run-color ri)
                                                           adv (:advance p)
                                                           x0 (:x p)
                                                           y0 (:y p)
                                                           c (m/mcos (:angle p))
                                                           s (m/msin (:angle p))
                                                           pt (fn [lx ly u v]
                                                                (into [(+ x0 (- (* lx c) (* ly s)))
                                                                       (+ y0 (* lx s) (* ly c))
                                                                       0.0 u v 0.0 0.0 1.0]
                                                                      col))
                                                           a (pt 0.0 0.0 0.0 1.0)
                                                           b (pt adv 0.0 1.0 1.0)
                                                           vc (pt 0.0 sz 0.0 0.0)
                                                           d (pt adv sz 1.0 0.0)]
                                                       [a b vc vc b d]))
                                                   placements))}

                                              phys-snap?
                                              (let [scale (double phys-s)
                                                    [px0 py0 _ _] (:px-bounds phys-p)
                                                    base-y (double (if (number? (:px-baseline phys-p))
                                                                     (:px-baseline phys-p)
                                                                     py0))
                                                    start-x (+ (double px0) (* (double ox) scale))]
                                                (loop [gs glyphs
                                                       pen start-x
                                                       vs []]
                                                  (if-let [g (first gs)]
                                                    (let [ri (glyph-run-index g)
                                                          sz (* (run-size ri) scale)
                                                          col (run-color ri)
                                                          adv (* (double (:x-advance g)) scale)
                                                          gx (+ pen (* (double (get g :x-offset 0.0)) scale))
                                                          gy (+ base-y (* (+ (double oy) (double (get g :y-offset 0.0))) scale))
                                                          a (into [gx gy 0.0 0.0 1.0 0.0 0.0 1.0] col)
                                                          b (into [(+ gx adv) gy 0.0 1.0 1.0 0.0 0.0 1.0] col)
                                                          vc (into [gx (+ gy sz) 0.0 0.0 0.0 0.0 0.0 1.0] col)
                                                          d (into [(+ gx adv) (+ gy sz) 0.0 1.0 0.0 0.0 0.0 1.0] col)]
                                                      (recur (next gs) (+ pen adv)
                                                             (-> vs (conj a) (conj b) (conj vc) (conj vc) (conj b) (conj d))))
                                                    {:status :ok :vertices vs})))

                                              :else
                                              (loop [gs glyphs
                                                     pen (double ox)
                                                     vs []]
                                                (if-let [g (first gs)]
                                                  (let [ri (glyph-run-index g)
                                                        sz (run-size ri)
                                                        col (run-color ri)
                                                        adv (double (:x-advance g))
                                                        gx (+ pen (double (get g :x-offset 0.0)))
                                                        gy (+ (double oy) (double (get g :y-offset 0.0)))
                                                        p0 (when (and (safe-coord? gx) (safe-coord? gy))
                                                             (project-point-2d eff-model-m [gx gy]))
                                                        p1 (when (and (safe-coord? (+ gx adv)) (safe-coord? gy))
                                                             (project-point-2d eff-model-m [(+ gx adv) gy]))
                                                        p2 (when (and (safe-coord? gx) (safe-coord? (+ gy sz)))
                                                             (project-point-2d eff-model-m [gx (+ gy sz)]))
                                                        p3 (when (and (safe-coord? (+ gx adv)) (safe-coord? (+ gy sz)))
                                                             (project-point-2d eff-model-m [(+ gx adv) (+ gy sz)]))]
                                                    (if (and p0 p1 p2 p3)
                                                      (let [[p0x p0y] p0
                                                            [p1x p1y] p1
                                                            [p2x p2y] p2
                                                            [p3x p3y] p3
                                                            a (into [p0x p0y 0.0 0.0 1.0 0.0 0.0 1.0] col)
                                                            b (into [p1x p1y 0.0 1.0 1.0 0.0 0.0 1.0] col)
                                                            vc (into [p2x p2y 0.0 0.0 0.0 0.0 0.0 1.0] col)
                                                            d (into [p3x p3y 0.0 1.0 0.0 0.0 0.0 1.0] col)]
                                                        (recur (next gs) (+ pen adv)
                                                               (-> vs (conj a) (conj b) (conj vc) (conj vc) (conj b) (conj d))))
                                                      (refuse-result :clipped-behind-near-plane
                                                                     {:glyph g :matrix eff-model-m :origin [gx gy]})))
                                                  {:status :ok :vertices vs})))]
                                        (if (= :refused (:status out-verts-res))
                                          out-verts-res
                                          (cond-> {:status :ok
                                                   :id (:id node)
                                                   :kind :styled-runs
                                                   :runs out-runs
                                                   :glyphs glyphs
                                                   :clusters clusters
                                                   :caret-stops caret-stops
                                                   :caret-map caret-stops
                                                   :bidi (:bidi shaped)
                                                   :features (or (:features shaped) (mapv :features runs))
                                                   :ligatures ligatures
                                                   :shaper-id shaper-id
                                                   :path-placement (:path-placement path-res)
                                                   :vertices (:vertices out-verts-res)
                                                   :logical-length (:logical-length run-results)
                                                   :opacity opacity
                                                   :model-m eff-model-m
                                                   :space space
                                                   :outline (when outline
                                                              (assoc outline
                                                                     :color (scale-rgba-opacity (:rgba outline-color-res) opacity)
                                                                     :space space))}
                                            (some? phys-s) (assoc :snapped? phys-snap? :dpi-scale (double phys-s))
                                            phys-snap? (assoc :px-bounds (:px-bounds phys-p))
                                            (and phys-snap? (number? (:px-baseline phys-p)))
                                            (assoc :px-baseline (:px-baseline phys-p))))))))))))))))))))))
    (catch #?(:cljd Object :jolt Exception :cljs :default :clj Throwable) e
      (refuse-result (or (:dao.postgraphics/reason (ex-data e)) :invalid-shaping-evidence)
                     {:message (ex-message e)}))))


(defn projective-clip-bounds
  "Project a 2D clip rectangle `[x y w h]` through 4×4 matrix `mat4`, clipping
   the homogeneous quad against the near plane `w >= EPSILON` BEFORE dividing
   by `w`. Refuses singular/non-invertible transforms, fully behind-camera
   quads, or clip extents disjoint from `[sw sh]`."
  [rect mat4 surface-extent]
  (try
    (if (and (vector? surface-extent) (= 2 (count surface-extent)))
      (project-clip-rect rect mat4 surface-extent)
      (refuse-result :wrong-clip-extent {:rect rect :surface surface-extent}))
    (catch #?(:cljd Object :cljs :default :clj Throwable) e
      (refuse-result (or (:dao.postgraphics/reason (ex-data e)) :wrong-clip-extent)
                     {:rect rect :surface surface-extent :message (ex-message e)}))))


(defn- parse-group-clip
  "Parse and validate a `:ui/group` `:clip` descriptor, preserving original
   local clip geometry (`:local-rect`, `:local-radii`, `:inv-transform`, `:bounds`)
   for all invertible transforms (affine and projective alike) separately from
   surface-clamped `:scissor-bounds`, and refusing unsupported or malformed
   clip shapes."
  [clip group-m surface-extent]
  (try
    (cond
      (nil? clip)
      {:status :ok :clip nil}

      (and (vector? clip) (= :rect (first clip)) (= 2 (count clip))
           (vector? (second clip)) (= 4 (count (second clip))))
      (let [rect (second clip)
            scissor-res (project-clip-rect rect group-m surface-extent)]
        (if (= :refused (:status scissor-res))
          scissor-res
          (let [geom-res (if surface-extent
                           (project-clip-rect rect group-m nil)
                           scissor-res)]
            (if (= :refused (:status geom-res))
              geom-res
              {:status :ok
               :clip {:kind :rect
                      :bounds (:bounds geom-res)
                      :scissor-bounds (:bounds scissor-res)
                      :local-rect (mapv double rect)
                      :inv-transform (m/mat4-invert group-m)}}))))

      (and (vector? clip) (= :rounded-rect (first clip)) (= 3 (count clip))
           (vector? (second clip)) (= 4 (count (second clip))))
      (let [rect (second clip)
            norm-radii (when (every? safe-coord? rect)
                         (profile/normalize-corner-radii rect (nth clip 2)))]
        (if-not norm-radii
          (refuse-result :unsupported-clip {:clip clip :reason :invalid-corner-radii})
          (let [scissor-res (project-clip-rect rect group-m surface-extent)]
            (if (= :refused (:status scissor-res))
              scissor-res
              (let [geom-res (if surface-extent
                               (project-clip-rect rect group-m nil)
                               scissor-res)]
                (if (= :refused (:status geom-res))
                  geom-res
                  (let [scale (matrix-max-scale group-m rect)
                        scaled-radii (mapv #(* % scale) norm-radii)
                        inv-m (m/mat4-invert group-m)]
                    {:status :ok
                     :clip {:kind :rounded-rect
                            :bounds (:bounds geom-res)
                            :scissor-bounds (:bounds scissor-res)
                            :radii scaled-radii
                            :local-rect (mapv double rect)
                            :local-radii norm-radii
                            :inv-transform inv-m}})))))))

      :else
      (refuse-result :unsupported-clip {:clip clip}))
    (catch #?(:cljd Object :cljs :default :clj Throwable) e
      (refuse-result (or (:dao.postgraphics/reason (ex-data e)) :unsupported-clip)
                     {:clip clip :message (ex-message e)}))))


(defn- disallowed-node-field
  [node forbidden-keys]
  (first (filter #(contains? node %) forbidden-keys)))


(defn- content-digest
  "Authoritative cross-host prefix reuse-key digest (v11 §2.1): Jing
   canonical bytes plus BLAKE3-256 (`world/digest`). Normalization puts
   every number, key and collection into the one form every host encodes
   alike (-0.0 to +0.0, integral floats to exact integers, nonintegral
   reals binary64), so identical lowering input yields identical backdrop
   prefix keys on JVM, CLJS, CLJD and Jolt. Nonfinite or unsafe-integer
   content refuses fail-closed through the caller's structured refusal."
  [payload]
  (world/digest payload))


(defn- scoped-node-ref?
  "A Layer 1 scoped child reference `[root-addr node-id]`: a 2-vector whose
   second element is an unqualified keyword or string (world/scoped-ref?)."
  [x]
  (and (vector? x)
       (= 2 (count x))
       (let [id (second x)]
         (or (string? id) (and (keyword? id) (nil? (namespace id)))))))


(defn- scoped-world-map?
  "A scoped Layer 1 World: a `:nodes` table and ordered `:roots`, with no
   `:op/kind` of its own."
  [x]
  (and (map? x)
       (nil? (:op/kind x))
       (map? (:nodes x))
       (vector? (:roots x))))


(defn- context-nodes
  "The scoped node table a context carries and its owning root:
   `{:nodes table :root root-addr}`, or `{:conflict #{root ...}}` when the
   context declares conflicting owning roots.

   Discriminates a scoped World wrapper from a bare node table by structure
   (`scoped-world-map?`), never by `(contains? table :nodes)`, so a bare table
   containing a node whose ID is `:nodes` (or `:roots`) is never misread as a
   World wrapper. Preserves the owning root from `:world` when both `:world`
   and a bare `:nodes` table are present, refuses conflicting ownership, and
   retains ID-only lookup (`:root nil`) for genuinely unscoped tables."
  [context]
  (when (map? context)
    (let [nodes (:nodes context)
          world (:world context)
          nodes-world? (scoped-world-map? nodes)
          world-map? (scoped-world-map? world)
          table (cond
                  nodes-world? (:nodes nodes)
                  (map? nodes) nodes
                  world-map? (:nodes world)
                  :else nil)
          roots (cond-> #{}
                  (and (map? world) (some? (:dao.postgraphics/world world)))
                  (conj (:dao.postgraphics/world world))

                  (and nodes-world? (some? (:dao.postgraphics/world nodes)))
                  (conj (:dao.postgraphics/world nodes))

                  (some? (:root context))
                  (conj (:root context))

                  (some? (:dao.postgraphics/world context))
                  (conj (:dao.postgraphics/world context)))]
      (cond
        (nil? table) nil
        (> (count roots) 1) {:conflict roots}
        :else {:nodes table :root (first roots)}))))


(defn- resolve-node-ref
  "Dereference a scoped child reference against the context's node table.
   Answers the node map; `::root-mismatch` when the reference root differs
   from the owning World's root (world.cljc :child-root-mismatch) or when the
   context declares conflicting root ownership; `::unresolved-node-ref` when
   the table or id is absent. Non-references pass through unchanged."
  [node context]
  (if (scoped-node-ref? node)
    (let [ctx-nodes (context-nodes context)
          [ref-root id] node]
      (if (:conflict ctx-nodes)
        ::root-mismatch
        (let [{:keys [nodes root]} ctx-nodes]
          (cond
            (and (some? root) (not= root ref-root)) ::root-mismatch
            (and nodes (contains? nodes id)) (get nodes id)
            :else ::unresolved-node-ref))))
    node))


;; =============================================================================
;; Optional Physical Placement Consumption (dao.star.v3 / dao.gui.v2 §3.1)
;; =============================================================================


(def ^:private min-dpi-scale 1.0e-3)
(def ^:private max-dpi-scale 1.0e3)
(def ^:private max-physical-coord 1.0e9)
(def ^:private max-target-extent 1.0e7)
(def ^:private micro-scale 1e6)
(def ^:private max-micro-units 1000000000000000)


(defn- round-even-px
  [x]
  (let [v (double x)
        truncated (if (zero? v) 0 (long v))
        lower (if (< v truncated) (dec truncated) truncated)
        fraction (- v lower)]
    (if (or (> fraction 0.5) (and (== fraction 0.5) (odd? lower)))
      (inc lower)
      (if (zero? lower) 0 lower))))


(defn- exact-micro-ticks
  [x]
  (when (m/finite-number? x)
    (let [v (double x)
          abs-v (if (neg? v) (- v) v)]
      (when (<= abs-v max-physical-coord)
        (let [scaled (* v micro-scale)
              ticks (round-even-px scaled)
              diff (- scaled (double ticks))]
          (when (<= (if (neg? diff) (- diff) diff) 1.0e-6)
            ticks))))))


(defn- canonical-coord
  [x]
  (if-let [t (exact-micro-ticks x)]
    (if (zero? t) 0.0 (/ (double t) micro-scale))
    (let [v (double x)]
      (if (zero? v) 0.0 v))))


(defn- add-canonical-coord
  [a b]
  (let [ta (exact-micro-ticks a)
        tb (exact-micro-ticks b)]
    (if (and (some? ta) (some? tb))
      (let [sum (+ ta tb)
            abs-sum (if (neg? sum) (- sum) sum)]
        (if (<= abs-sum max-micro-units)
          (if (zero? sum) 0.0 (/ (double sum) micro-scale))
          (+ (double a) (double b))))
      (+ (double a) (double b)))))


(defn- snap-expected-px
  [coord s]
  (round-even-px (* (canonical-coord coord) (double s))))


(defn- axis-aligned-translation-mat4?
  [mat]
  (and (m/matrix4-affine? mat)
       (<= (m/mabs (- (double (nth mat 0)) 1.0)) 1.0e-12)
       (<= (m/mabs (double (nth mat 1))) 1.0e-12)
       (<= (m/mabs (double (nth mat 4))) 1.0e-12)
       (<= (m/mabs (- (double (nth mat 5)) 1.0)) 1.0e-12)))


(defn- valid-dpi-scale?
  [s]
  (and (m/finite-number? s)
       (<= min-dpi-scale (double s) max-dpi-scale)))


(defn- safe-phys-num?
  [x]
  (and (m/finite-number? x)
       (<= (m/mabs (double x)) max-physical-coord)))


(defn- valid-px-bounds?
  [b]
  (and (vector? b)
       (= 4 (count b))
       (every? #(and (integer? %) (<= (m/mabs (double %)) max-physical-coord)) b)
       (<= (nth b 0) (nth b 2))
       (<= (nth b 1) (nth b 3))))


(defn- valid-placement-entry?
  [e s]
  (and (map? e)
       (keyword? (:kind e))
       (or (not (contains? e :axis-aligned?)) (boolean? (:axis-aligned? e)))
       (or (nil? (:x e)) (safe-phys-num? (:x e)))
       (or (nil? (:y e)) (safe-phys-num? (:y e)))
       (or (nil? (:width e)) (and (safe-phys-num? (:width e)) (<= 0.0 (double (:width e)))))
       (or (nil? (:height e)) (and (safe-phys-num? (:height e)) (<= 0.0 (double (:height e)))))
       (or (nil? (:ascent e)) (and (safe-phys-num? (:ascent e)) (<= 0.0 (double (:ascent e)))))
       (or (nil? (:baseline-y e)) (safe-phys-num? (:baseline-y e)))
       (or (nil? (:text e)) (string? (:text e)))
       (let [aligned? (true? (:axis-aligned? e))
             b (:px-bounds e)
             pb (:px-baseline e)
             requires-bounds? (and aligned? (#{:draw/fill-rect :draw/rrect :draw/text} (:kind e)))]
         (and (if (some? b)
                (and (valid-px-bounds? b)
                     (or (not aligned?)
                         (let [[px0 py0 px1 py1] b
                               tol 1.0e-6]
                           (and (or (nil? (:x e)) (<= (m/mabs (- (double (:x e)) (/ (double px0) s))) tol))
                                (or (nil? (:y e)) (<= (m/mabs (- (double (:y e)) (/ (double py0) s))) tol))
                                (or (nil? (:width e)) (<= (m/mabs (- (double (:width e)) (/ (double (- px1 px0)) s))) tol))
                                (or (nil? (:height e)) (<= (m/mabs (- (double (:height e)) (/ (double (- py1 py0)) s))) tol))))))
                (not requires-bounds?))
              (if (some? pb)
                (and (integer? pb)
                     (<= (m/mabs (double pb)) max-physical-coord)
                     (or (nil? (:baseline-y e))
                         (<= (m/mabs (- (double (:baseline-y e)) (/ (double pb) s))) 1.0e-6))
                     (or (nil? b)
                         (<= (nth b 1) pb (nth b 3))))
                true)))))


(defn valid-physical-placements?
  "True when `pp` is a well-formed `:physical-placements` derivation map
   produced by `yang.gui/compile` (`{:dpi-scale safe-pos-finite :flow [...]
   :overlay [...]}`) whose entries all carry valid, self-consistent geometry."
  [pp]
  (boolean
    (and (map? pp)
         (valid-dpi-scale? (:dpi-scale pp))
         (or (nil? (:flow pp)) (sequential? (:flow pp)))
         (or (nil? (:overlay pp)) (sequential? (:overlay pp)))
         (let [s (double (:dpi-scale pp))]
           (and (every? #(valid-placement-entry? % s) (or (:flow pp) []))
                (every? #(valid-placement-entry? % s) (or (:overlay pp) [])))))))


(defn- index-rect-placements
  "Pre-index aligned rect placement entries once in O(N) into a persistent
   map keyed by `[kind px-bounds]` -> vector of entry indices."
  [rects]
  (loop [i 0, n (count rects), idx {}]
    (if (>= i n)
      idx
      (let [e (nth rects i)]
        (if (and (true? (:axis-aligned? e)) (valid-px-bounds? (:px-bounds e)))
          (let [k [(:kind e) (:px-bounds e)]]
            (recur (inc i) n (assoc idx k (conj (get idx k []) i))))
          (recur (inc i) n idx))))))


(defn- index-text-placements
  "Pre-index aligned text placement entries once in O(N) into a persistent
   map keyed by `[px0 py0 (:text e)]` (or `[px0 py0 nil]` when `:text` is
   absent) -> vector of entry indices in appearance order."
  [texts]
  (loop [i 0, n (count texts), idx {}]
    (if (>= i n)
      idx
      (let [e (nth texts i)]
        (if (and (true? (:axis-aligned? e)) (valid-px-bounds? (:px-bounds e)))
          (let [[px0 py0 _ _] (:px-bounds e)
                k [px0 py0 (:text e)]]
            (recur (inc i) n (assoc idx k (conj (get idx k []) i))))
          (recur (inc i) n idx))))))


(defn- normalize-physical-placements
  "Build an immutable occurrence-tracking placement cursor with O(1) bucket
   indexes from a valid `:physical-placements` map, or nil if absent/malformed
   so callers degrade safely without throwing."
  [pp]
  (when (valid-physical-placements? pp)
    (let [entries (into (vec (or (:flow pp) [])) (or (:overlay pp) []))
          rects (filterv #(#{:draw/fill-rect :draw/rrect} (:kind %)) entries)
          texts (filterv #(= :draw/text (:kind %)) entries)]
      {:dpi-scale (double (:dpi-scale pp))
       :rects rects
       :rect-index (index-rect-placements rects)
       :rect-pos 0
       :claimed-rects #{}
       :texts texts
       :text-index (index-text-placements texts)
       :text-pos 0
       :claimed-texts #{}})))


(defn- physical-target-extent
  "Derive the exact integer physical framebuffer extent `[phys-w phys-h]` from
   logical `[width height]` and `dpi-scale` (or explicit positive integer
   `target-extent`). Returns nil if the derived extent is outside safe bounds."
  [width height dpi-scale target-extent]
  (if (and (vector? target-extent) (= 2 (count target-extent))
           (every? #(and (integer? %) (pos? %) (<= % max-target-extent)) target-extent))
    [(double (nth target-extent 0)) (double (nth target-extent 1))]
    (when (and (valid-dpi-scale? dpi-scale)
               (m/finite-number? width) (pos? (double width))
               (m/finite-number? height) (pos? (double height)))
      (let [sw (* (double width) (double dpi-scale))
            sh (* (double height) (double dpi-scale))]
        (when (and (m/finite-number? sw) (m/finite-number? sh)
                   (<= sw max-target-extent) (<= sh max-target-extent))
          [(double (max 1 (round-even-px sw)))
           (double (max 1 (round-even-px sh)))])))))


(defn- scale-radii
  [radii s]
  (cond
    (number? radii) (* (double radii) (double s))
    (vector? radii) (mapv #(* (double %) (double s)) radii)
    :else radii))


(defn- scale-stroke-spec
  [stroke s]
  (if (map? stroke)
    (cond-> stroke
      (m/finite-number? (:width stroke))
      (update :width #(* (double %) (double s)))
      (sequential? (:dash stroke))
      (update :dash #(mapv (fn [d] (* (double d) (double s))) %))
      (sequential? (:stroke-dash stroke))
      (update :stroke-dash #(mapv (fn [d] (* (double d) (double s))) %))
      (m/finite-number? (:dash-offset stroke))
      (update :dash-offset #(* (double %) (double s)))
      (m/finite-number? (:stroke-dash-offset stroke))
      (update :stroke-dash-offset #(* (double %) (double s))))
    stroke))


(defn- advance-pos
  [pos claimed n skip-pred]
  (loop [p pos]
    (if (and (< p n) (or (contains? claimed p) (skip-pred p)))
      (recur (inc p))
      p)))


(defn- rect-entry-matches?
  [e shape model-m s node-id]
  (let [shape-kind (first shape)
        expected-kind (if (= :rounded-rect shape-kind) :draw/rrect :draw/fill-rect)]
    (and (= expected-kind (:kind e))
         (true? (:axis-aligned? e))
         (valid-px-bounds? (:px-bounds e))
         (or (nil? (:node-id e)) (nil? node-id) (= (:node-id e) node-id))
         (let [{:keys [tx ty]} (m/matrix4->affine model-m)
               [rx ry rw rh] (second shape)
               lx0 (add-canonical-coord tx rx)
               ly0 (add-canonical-coord ty ry)
               lx1 (add-canonical-coord lx0 rw)
               ly1 (add-canonical-coord ly0 rh)
               expected [(snap-expected-px lx0 s)
                         (snap-expected-px ly0 s)
                         (snap-expected-px lx1 s)
                         (snap-expected-px ly1 s)]]
           (= (:px-bounds e) expected)))))


(defn- zero-area-rect-entry?
  [e]
  (and (map? e)
       (true? (:axis-aligned? e))
       (valid-px-bounds? (:px-bounds e))
       (let [[px0 py0 px1 py1] (:px-bounds e)]
         (or (== px0 px1) (== py0 py1)))))


(defn- consume-rect-placement
  "Bind a `:vector/shape` occurrence to its exact canonical placement entry
   without discarding preceding unclaimed entries. Falls back cleanly (`nil`)
   when the placement is missing, stale, or ambiguous."
  ([cursor shape model-m aligned?]
   (consume-rect-placement cursor shape model-m aligned? nil))
  ([cursor shape model-m aligned? node-id]
   (if-not (and cursor (vector? shape) (#{:rect :rounded-rect} (first shape))
                (vector? (second shape)) (= 4 (count (second shape))))
     [nil cursor]
     (let [rects (:rects cursor)
           n (count rects)
           claimed (:claimed-rects cursor)
           pos (advance-pos (:rect-pos cursor) claimed n (fn [_] false))]
       (if-not aligned?
         (if (and (< pos n) (false? (:axis-aligned? (nth rects pos))))
           [nil (assoc cursor :claimed-rects (conj claimed pos) :rect-pos (inc pos))]
           [nil (assoc cursor :rect-pos pos)])
         (let [s (:dpi-scale cursor)
               pos-live (advance-pos pos claimed n #(zero-area-rect-entry? (nth rects %)))]
           (cond
             ;; Exact in-order occurrence match
             (and (< pos-live n)
                  (not (contains? claimed pos-live))
                  (rect-entry-matches? (nth rects pos-live) shape model-m s node-id))
             [(nth rects pos-live)
              (assoc cursor
                     :claimed-rects (conj claimed pos-live)
                     :rect-pos (inc pos-live))]

             ;; Out-of-order / skipped-draw fallback: look up only the O(1) bucket
             ;; for `[expected-kind expected-bounds]`; match ONLY if uniquely
             ;; unambiguous among unclaimed entries, and NEVER discard others.
             :else
             (let [{:keys [tx ty]} (m/matrix4->affine model-m)
                   [rx ry rw rh] (second shape)
                   lx0 (add-canonical-coord tx rx)
                   ly0 (add-canonical-coord ty ry)
                   lx1 (add-canonical-coord lx0 rw)
                   ly1 (add-canonical-coord ly0 rh)
                   expected-kind (if (= :rounded-rect (first shape)) :draw/rrect :draw/fill-rect)
                   expected-bounds [(snap-expected-px lx0 s)
                                    (snap-expected-px ly0 s)
                                    (snap-expected-px lx1 s)
                                    (snap-expected-px ly1 s)]
                   candidates (get (:rect-index cursor) [expected-kind expected-bounds] [])
                   matches (filterv (fn [idx]
                                      (and (not (contains? claimed idx))
                                           (rect-entry-matches? (nth rects idx) shape model-m s node-id)))
                                    candidates)]
               (if (= 1 (count matches))
                 (let [k (first matches)
                       next-claimed (conj claimed k)
                       next-pos (advance-pos pos next-claimed n (fn [_] false))]
                   [(nth rects k)
                    (assoc cursor :claimed-rects next-claimed :rect-pos next-pos)])
                 [nil (assoc cursor :rect-pos pos)])))))))))


(defn- text-entry-matches?
  [e node model-m s]
  (let [runs (:runs node)
        node-text (when (sequential? runs)
                    (apply str (map :text runs)))
        max-size (when (and (sequential? runs) (seq runs))
                   (reduce max 0.0 (map #(double (or (:size %) 14.0)) runs)))]
    (and (= :draw/text (:kind e))
         (true? (:axis-aligned? e))
         (valid-px-bounds? (:px-bounds e))
         (or (nil? (:node-id e))
             (nil? (get-in node [:op/meta :node-id]))
             (= (:node-id e) (get-in node [:op/meta :node-id])))
         (or (nil? (:text e)) (= (:text e) node-text))
         (let [{:keys [tx ty]} (m/matrix4->affine model-m)
               [px0 py0 _ py1] (:px-bounds e)
               exp-px0 (snap-expected-px tx s)
               exp-py0 (snap-expected-px ty s)
               pb (:px-baseline e)
               logical-h (/ (double (- py1 py0)) (double s))]
           (and (= px0 exp-px0)
                (= py0 exp-py0)
                (or (nil? max-size)
                    (zero? max-size)
                    (<= logical-h (* 3.0 max-size)))
                (or (nil? (:ascent e))
                    (nil? max-size)
                    (zero? max-size)
                    (<= (double (:ascent e)) (* 2.0 max-size)))
                (if (some? pb)
                  (and (<= py0 pb py1)
                       (if (number? (:ascent e))
                         (= pb (snap-expected-px (add-canonical-coord ty (:ascent e)) s))
                         true))
                  true))))))


(defn- consume-text-placement
  "Bind a `:text/paragraph` occurrence to its exact canonical placement entry
   without discarding preceding unclaimed entries. Rejects rotated/path text,
   stale baselines, and ambiguous same-origin matches (including on the
   in-order branch) so placement resolution is order-independent."
  [cursor node model-m aligned?]
  (if-not cursor
    [nil cursor]
    (let [texts (:texts cursor)
          n (count texts)
          claimed (:claimed-texts cursor)
          pos (advance-pos (:text-pos cursor) claimed n (fn [_] false))
          node-text (when (sequential? (:runs node))
                      (apply str (map :text (:runs node))))]
      (if-not (and aligned? (nil? (:path node)))
        (if (and (< pos n)
                 (false? (:axis-aligned? (nth texts pos)))
                 (or (nil? (:text (nth texts pos))) (= (:text (nth texts pos)) node-text)))
          [nil (assoc cursor :claimed-texts (conj claimed pos) :text-pos (inc pos))]
          [nil (assoc cursor :text-pos pos)])
        (let [s (:dpi-scale cursor)
              {:keys [tx ty]} (m/matrix4->affine model-m)
              exp-px0 (snap-expected-px tx s)
              exp-py0 (snap-expected-px ty s)
              text-idx (:text-index cursor)
              exact-bucket (get text-idx [exp-px0 exp-py0 node-text])
              wild-bucket (when (some? node-text) (get text-idx [exp-px0 exp-py0 nil]))
              match-pred (fn [idx]
                           (and (not (contains? claimed idx))
                                (text-entry-matches? (nth texts idx) node model-m s)))
              exact-matches (if exact-bucket (filterv match-pred exact-bucket) [])
              wild-matches (if wild-bucket (filterv match-pred wild-bucket) [])
              matches (if (seq wild-matches) (into exact-matches wild-matches) exact-matches)
              distinct-placements (into #{}
                                        (map (fn [idx]
                                               (let [e (nth texts idx)]
                                                 [(:px-bounds e) (:px-baseline e)])))
                                        matches)
              ;; Prefer claiming an exact-text entry over a wildcard (:text nil) entry
              ;; whenever all matching candidates agree on geometry so wildcard order
              ;; cannot affect later ambiguity checks.
              preferred (if (seq exact-matches) exact-matches wild-matches)]
          (cond
            ;; Ambiguous: multiple unclaimed entries match the same text & origin
            ;; with conflicting bounds or baselines -> fall back cleanly to unsnapped.
            (> (count distinct-placements) 1)
            [nil (assoc cursor :text-pos pos)]

            ;; Unambiguous exact in-order occurrence match
            (and (= 1 (count distinct-placements))
                 (some #(= pos %) preferred))
            [(nth texts pos)
             (assoc cursor
                    :claimed-texts (conj claimed pos)
                    :text-pos (inc pos))]

            ;; Unambiguous out-of-order / skipped-draw match without discarding others
            (= 1 (count distinct-placements))
            (let [k (first preferred)
                  next-claimed (conj claimed k)
                  next-pos (advance-pos pos next-claimed n (fn [_] false))]
              [(nth texts k)
               (assoc cursor :claimed-texts next-claimed :text-pos next-pos)])

            :else
            [nil (assoc cursor :text-pos pos)]))))))


(defn- scale-clip-bounds
  [b s]
  (if (and (vector? b) (= 4 (count b)) (every? m/finite-number? b))
    (let [s (double s)]
      [(* (double (nth b 0)) s)
       (* (double (nth b 1)) s)
       (* (double (nth b 2)) s)
       (* (double (nth b 3)) s)])
    b))


(defn- scale-clip-desc
  [clip-desc s]
  (if (map? clip-desc)
    (let [s (double s)
          inv-s (/ 1.0 s)]
      (cond-> clip-desc
        (contains? clip-desc :bounds)
        (update :bounds scale-clip-bounds s)
        (contains? clip-desc :scissor-bounds)
        (update :scissor-bounds scale-clip-bounds s)
        (contains? clip-desc :radii)
        (update :radii scale-radii s)
        (and (vector? (:inv-transform clip-desc))
             (= 16 (count (:inv-transform clip-desc)))
             (m/matrix-valid-numbers? (:inv-transform clip-desc) 16))
        (update :inv-transform #(m/mat4-mul % (m/mat4-scale [inv-s inv-s 1.0])))
        (map? (:parent-clip clip-desc))
        (update :parent-clip scale-clip-desc s)))
    clip-desc))


(defn- snap-clip-rect-px
  [[x y w h] s]
  (let [x0 (double (snap-expected-px x s))
        y0 (double (snap-expected-px y s))
        x1 (double (snap-expected-px (add-canonical-coord x w) s))
        y1 (double (snap-expected-px (add-canonical-coord y h) s))]
    [x0 y0 (max 0.0 (- x1 x0)) (max 0.0 (- y1 y0))]))


(defn- lower-ui-node*
  [node context]
  (let [cur-rev (get-in context [:prefix :revision] 0)
        cur-digest (get-in context [:prefix :content-digest])
        cur-cursor (::placement-cursor context)]
    (cond
      (not (map? node))
      {:result (refuse-result :invalid-node {:node node})
       :prefix-revision cur-rev
       :prefix-digest cur-digest
       :placement-cursor cur-cursor}

      (and (some? context) (not (map? context)))
      {:result (refuse-result :invalid-context {:context context})
       :prefix-revision cur-rev
       :prefix-digest cur-digest
       :placement-cursor cur-cursor}

      :else
      (let [iso-diags (profile/validate-isolation node)]
        (if (seq iso-diags)
          {:result (refuse-result :mandatory-isolation-cannot-be-disabled {:diagnostics iso-diags})
           :prefix-revision cur-rev
           :prefix-digest cur-digest
           :placement-cursor cur-cursor}
          (case (:op/kind node)
            :vector/shape
            (if-let [bad-field (disallowed-node-field node [:children :mask :portal])]
              {:result (refuse-result :unsupported-node-field
                                      {:op/kind :vector/shape :field bad-field})
               :prefix-revision cur-rev
               :prefix-digest cur-digest
               :placement-cursor cur-cursor}
              (let [op-res (parse-node-opacity node)
                    xf-res (resolve-node-transform node context)
                    fill-rule (get node :fill-rule :nonzero)]
                (cond
                  (= :refused (:status op-res))
                  {:result op-res :prefix-revision cur-rev :prefix-digest cur-digest
                   :placement-cursor cur-cursor}

                  (= :refused (:status xf-res))
                  {:result xf-res :prefix-revision cur-rev :prefix-digest cur-digest
                   :placement-cursor cur-cursor}

                  (not (contains? #{:nonzero :evenodd} fill-rule))
                  {:result (refuse-result :unsupported-fill-rule {:fill-rule fill-rule})
                   :prefix-revision cur-rev :prefix-digest cur-digest
                   :placement-cursor cur-cursor}

                  :else
                  (let [shape (:shape node)
                        shape-kind (when (vector? shape) (first shape))
                        model-m (:model-m xf-res)
                        opacity (:opacity op-res)
                        space (context-working-space context)
                        paint-err (paint-kind-error node)
                        request-of (fn [n] (shape-coverage-request n shape-kind))
                        request (request-of node)
                        ;; Paint kinds validate before coverage: an unsupported
                        ;; paint refuses :unsupported-paint ahead of any missing
                        ;; capability coverage.
                        cov (or paint-err
                                (check-effects-coverage
                                  context request
                                  (carried-requirements node request request-of)))]
                    (case (:status cov)
                      :refused {:result cov :prefix-revision cur-rev :prefix-digest cur-digest
                                :placement-cursor cur-cursor}
                      :approximate {:result {:status :approximate
                                             :id (:id node)
                                             :downgrade (:downgrade cov)
                                             :diagnostic (:diagnostic cov)}
                                    :prefix-revision cur-rev
                                    :prefix-digest cur-digest
                                    :placement-cursor cur-cursor}
                      (let [phys-s (:dpi-scale cur-cursor)
                            effect-model-m (if phys-s
                                             (m/mat4-mul (m/mat4-scale [phys-s phys-s 1.0]) model-m)
                                             model-m)
                            effect-ctx (assoc context :model-m effect-model-m ::transform-applied? true)
                            backdrop-res (when (:backdrop node) (lower-backdrop node effect-ctx))
                            shadow-res (when (:shadow node) (lower-shadow node effect-ctx))
                            blend-res (if (:blend node)
                                        (lower-blend node effect-ctx)
                                        {:status :ok :kind :blend :mode :source-over
                                         :space space
                                         :compositing :premultiplied-coverage
                                         :requires-isolation? false})
                            effect-results [backdrop-res shadow-res blend-res]
                            first-err (first (filter #(= :refused (:status %)) effect-results))
                            first-approx (first (filter #(= :approximate (:status %)) effect-results))]
                        (cond
                          first-err
                          {:result first-err :prefix-revision cur-rev :prefix-digest cur-digest
                           :placement-cursor cur-cursor}

                          first-approx
                          {:result (assoc first-approx :id (:id node))
                           :prefix-revision cur-rev
                           :prefix-digest cur-digest
                           :placement-cursor cur-cursor}

                          :else
                          (let [aligned? (when cur-cursor (axis-aligned-translation-mat4? model-m))
                                [matched-pp next-cursor]
                                (if cur-cursor
                                  (consume-rect-placement cur-cursor shape model-m aligned?
                                                          (get-in node [:op/meta :node-id]))
                                  [nil nil])
                                snapped-bounds (when (and matched-pp (true? (:axis-aligned? matched-pp)))
                                                 (:px-bounds matched-pp))
                                collapsed? (and snapped-bounds
                                                (or (<= (double (nth snapped-bounds 2))
                                                        (double (nth snapped-bounds 0)))
                                                    (<= (double (nth snapped-bounds 3))
                                                        (double (nth snapped-bounds 1)))))
                                eff-shape (cond
                                            (and snapped-bounds (not collapsed?))
                                            (let [[px0 py0 px1 py1] snapped-bounds
                                                  prect [(double px0) (double py0)
                                                         (- (double px1) (double px0))
                                                         (- (double py1) (double py0))]]
                                              (if (= :rounded-rect shape-kind)
                                                [:rounded-rect prect (scale-radii (nth shape 2) phys-s)]
                                                [:rect prect]))
                                            :else shape)
                                eff-model-m (cond
                                              snapped-bounds (m/identity-mat4)
                                              phys-s (m/mat4-mul (m/mat4-scale [phys-s phys-s 1.0]) model-m)
                                              :else model-m)
                                fill-model-m (if phys-s
                                               (m/mat4-mul (m/mat4-scale [phys-s phys-s 1.0]) model-m)
                                               model-m)
                                eff-stroke (if (and phys-s (:stroke node))
                                             (scale-stroke-spec (:stroke node) phys-s)
                                             (:stroke node))
                                sp-res (if collapsed?
                                         {:status :ok :fill-subpaths [] :stroke-subpaths []}
                                         (project-shape-subpaths eff-shape eff-model-m))]
                            (if (= :refused (:status sp-res))
                              {:result sp-res :prefix-revision cur-rev :prefix-digest cur-digest
                               :placement-cursor next-cursor}
                              (let [fill-subpaths (:fill-subpaths sp-res)
                                    stroke-subpaths (:stroke-subpaths sp-res)
                                    src-space (context-source-color-space context)
                                    fill-res (if collapsed?
                                               {:status :ok :pass nil}
                                               (lower-fill-paint (:fill node) fill-subpaths
                                                                 fill-rule
                                                                 src-space space fill-model-m opacity
                                                                 context))
                                    stroke-res (if collapsed?
                                                 {:status :ok :pass nil}
                                                 (lower-stroke-paint eff-stroke stroke-subpaths
                                                                     src-space space opacity))
                                    paint-err (first (filter #(= :refused (:status %)) [fill-res stroke-res]))]
                                (if paint-err
                                  {:result paint-err :prefix-revision cur-rev :prefix-digest cur-digest
                                   :placement-cursor next-cursor}
                                  (let [fill-pass (:pass fill-res)
                                        stroke-pass (:pass stroke-res)
                                        ;; Paint order (v11 §3.1): backdrop -> drop shadow -> fill -> stroke -> inner shadow
                                        passes (cond-> []
                                                 backdrop-res (conj {:phase :backdrop :plan backdrop-res})
                                                 (and shadow-res (= :behind-source (:placement shadow-res)))
                                                 (conj {:phase :drop-shadow :plan shadow-res})
                                                 fill-pass (conj fill-pass)
                                                 stroke-pass (conj stroke-pass)
                                                 (and shadow-res (= :inside-source (:placement shadow-res)))
                                                 (conj {:phase :inner-shadow :plan shadow-res}))
                                        res (cond-> {:status :ok
                                                     :id (:id node)
                                                     :op/kind :vector/shape
                                                     :shape-kind shape-kind
                                                     :space space
                                                     :opacity opacity
                                                     :model-m eff-model-m
                                                     :clip-bounds (:clip-bounds context)
                                                     :clip (:clip context)
                                                     :blend blend-res
                                                     :passes passes
                                                     :mandatory-isolation? (profile/mandatory-isolation? node)}
                                              phys-s (assoc :snapped? (boolean snapped-bounds)
                                                            :dpi-scale phys-s)
                                              snapped-bounds (assoc :px-bounds snapped-bounds))]
                                    {:result res
                                     :prefix-revision (inc cur-rev)
                                     :prefix-digest (when (:prefix context)
                                                      (content-digest [cur-digest res]))
                                     :placement-cursor next-cursor}))))))))))))

            :text/paragraph
            (if-let [bad-field (disallowed-node-field node [:children :mask :portal :backdrop :shadow :clip])]
              {:result (refuse-result :unsupported-node-field
                                      {:op/kind :text/paragraph :field bad-field})
               :prefix-revision cur-rev
               :prefix-digest cur-digest
               :placement-cursor cur-cursor}
              (let [xf-res (when cur-cursor (resolve-node-transform node context))
                    [matched-pp next-cursor]
                    (if (and cur-cursor (= :ok (:status xf-res)))
                      (let [m (:model-m xf-res)
                            aligned? (and (axis-aligned-translation-mat4? m) (nil? (:path node)))]
                        (consume-text-placement cur-cursor node m aligned?))
                      [nil cur-cursor])
                    text-ctx (if cur-cursor
                               (cond-> (assoc context ::dpi-scale (:dpi-scale cur-cursor))
                                 matched-pp (assoc ::physical-placement matched-pp))
                               context)
                    res (lower-styled-runs node text-ctx)]
                (if (= :ok (:status res))
                  (let [out (assoc res
                                   :clip-bounds (:clip-bounds context)
                                   :clip (:clip context))]
                    {:result out
                     :prefix-revision (inc cur-rev)
                     :prefix-digest (when (:prefix context)
                                      (content-digest [cur-digest out]))
                     :placement-cursor next-cursor})
                  {:result res
                   :prefix-revision cur-rev
                   :prefix-digest cur-digest
                   :placement-cursor next-cursor})))

            :ui/group
            (if-let [bad-field (disallowed-node-field node [:backdrop :portal])]
              {:result (refuse-result :unsupported-node-field
                                      {:op/kind :ui/group :field bad-field})
               :prefix-revision cur-rev
               :prefix-digest cur-digest}
              (let [op-res (parse-node-opacity node)
                    cs (:children node)
                    ;; Validate :clip before coverage so malformed clips refuse
                    ;; :unsupported-clip ahead of any missing capability or
                    ;; combination evidence.
                    pre-clip-err (when (some? (:clip node))
                                   (let [clip-res (parse-group-clip (:clip node) (m/identity-mat4) nil)]
                                     (when (= :refused (:status clip-res)) clip-res)))]
                (cond
                  (= :refused (:status op-res))
                  {:result op-res :prefix-revision cur-rev :prefix-digest cur-digest}

                  (and (some? cs) (not (sequential? cs)))
                  {:result (refuse-result :invalid-children {:children cs})
                   :prefix-revision cur-rev
                   :prefix-digest cur-digest}

                  pre-clip-err
                  {:result pre-clip-err :prefix-revision cur-rev :prefix-digest cur-digest}

                  :else
                  (let [isolated? (profile/mandatory-isolation? node)
                        request (group-coverage-request node)
                        cov (check-effects-coverage
                              context request
                              (carried-requirements node request group-coverage-request))]
                    (case (:status cov)
                      :refused {:result cov :prefix-revision cur-rev :prefix-digest cur-digest}
                      :approximate {:result {:status :approximate
                                             :id (:id node)
                                             :downgrade (:downgrade cov)
                                             :diagnostic (:diagnostic cov)}
                                    :prefix-revision cur-rev
                                    :prefix-digest cur-digest}
                      (let [xf-res (resolve-node-transform node context)
                            blur-sigma (when (contains? node :blur) (extract-blur-sigma (:blur node)))
                            blur-oversized? (and (contains? node :blur) (profile/blur-sigma-oversized? blur-sigma))
                            blur-sem (when (and (contains? node :blur) (not blur-oversized?))
                                       (profile/blur-semantic (:blur node)))]
                        (cond
                          (= :refused (:status xf-res))
                          {:result xf-res :prefix-revision cur-rev :prefix-digest cur-digest}

                          blur-oversized?
                          {:result (refuse-result :blur-sigma-exceeds-limit
                                                  {:blur (:blur node)
                                                   :sigma (double blur-sigma)
                                                   :max-sigma profile/max-blur-sigma})
                           :prefix-revision cur-rev
                           :prefix-digest cur-digest}

                          (and (contains? node :blur) (nil? blur-sem))
                          {:result (refuse-result :blur-invalid {:blur (:blur node)})
                           :prefix-revision cur-rev
                           :prefix-digest cur-digest}

                          :else
                          (let [group-m (:model-m xf-res)
                                phys-s (:dpi-scale cur-cursor)
                                phys-group-m (if phys-s
                                               (m/mat4-mul (m/mat4-scale [phys-s phys-s 1.0]) group-m)
                                               group-m)
                                phys-surface-extent (when-let [[sw sh] (:surface-extent context)]
                                                      (if (and phys-s (not (::surface-extent-physical? context)))
                                                        (or (physical-target-extent sw sh phys-s nil)
                                                            [(* (double sw) phys-s) (* (double sh) phys-s)])
                                                        [sw sh]))
                                opacity (:opacity op-res)
                                clip-res (parse-group-clip (:clip node) phys-group-m phys-surface-extent)
                                blend-res (when (:blend node) (lower-blend node context))]
                            (cond
                              (= :refused (:status clip-res))
                              {:result clip-res :prefix-revision cur-rev :prefix-digest cur-digest}

                              (not (mat4-invertible? phys-group-m))
                              {:result (refuse-result :singular-projective-transform {:matrix phys-group-m})
                               :prefix-revision cur-rev
                               :prefix-digest cur-digest}

                              (and blend-res (= :refused (:status blend-res)))
                              {:result blend-res :prefix-revision cur-rev :prefix-digest cur-digest}

                              (and blend-res (= :approximate (:status blend-res)))
                              {:result (assoc blend-res :id (:id node))
                               :prefix-revision cur-rev
                               :prefix-digest cur-digest}

                              :else
                              (let [parent-clip-bounds (:clip-bounds context)
                                    own-clip-desc (:clip clip-res)
                                    own-clip-bounds (or (:scissor-bounds own-clip-desc)
                                                        (:bounds own-clip-desc))
                                    effective-clip (cond
                                                     (and parent-clip-bounds own-clip-bounds)
                                                     (intersect-bounds parent-clip-bounds own-clip-bounds)
                                                     own-clip-bounds own-clip-bounds
                                                     :else parent-clip-bounds)
                                    effective-clip-desc (cond
                                                          own-clip-desc
                                                          (let [updated (if (contains? own-clip-desc :scissor-bounds)
                                                                          (assoc own-clip-desc :scissor-bounds effective-clip)
                                                                          (assoc own-clip-desc :bounds effective-clip))]
                                                            (cond-> updated
                                                              (:clip context) (assoc :parent-clip (:clip context))))
                                                          :else (:clip context))]
                                (if (and parent-clip-bounds own-clip-bounds (nil? effective-clip))
                                  {:result (refuse-result :wrong-clip-extent
                                                          {:parent-clip parent-clip-bounds
                                                           :own-clip own-clip-bounds})
                                   :prefix-revision cur-rev
                                   :prefix-digest cur-digest}
                                  (let [next-iso-root (if isolated?
                                                        (or (:id node) :group)
                                                        (:isolation-root context))
                                        blur-plan (when blur-sem
                                                    {:kind :layer-blur
                                                     :isolation-root next-iso-root
                                                     :mandatory-isolation? true
                                                     :edge-policy (:edge-policy blur-sem)
                                                     :applies-before [:opacity :blend]
                                                     :kernel blur-sem})
                                        next-prefix (when-let [pfx (:prefix context)]
                                                      (if isolated?
                                                        (let [caller-rev (or (:caller-revision pfx)
                                                                             (:revision pfx))
                                                              init-digest (content-digest
                                                                            [cur-digest
                                                                             (:id node)
                                                                             group-m
                                                                             opacity
                                                                             (:mask node)
                                                                             blur-plan
                                                                             effective-clip-desc
                                                                             blend-res])]
                                                          (assoc pfx
                                                                 :root next-iso-root
                                                                 :revision 0
                                                                 :caller-revision caller-rev
                                                                 :content-digest init-digest))
                                                        pfx))
                                        child-ctx (cond-> (assoc context
                                                                 :isolation-root next-iso-root
                                                                 :model-m group-m)
                                                    next-prefix (assoc :prefix next-prefix)
                                                    effective-clip (assoc :clip-bounds effective-clip)
                                                    effective-clip-desc (assoc :clip effective-clip-desc))]
                                    (loop [cs cs
                                           ctx child-ctx
                                           lowered []]
                                      (if-let [c (first cs)]
                                        (let [ctx-nodes (context-nodes ctx)
                                              child (resolve-node-ref c ctx)
                                              {:keys [result prefix-revision prefix-digest placement-cursor]}
                                              (cond
                                                (:conflict ctx-nodes)
                                                {:result (refuse-result :child-root-mismatch
                                                                        {:node c
                                                                         :roots (:conflict ctx-nodes)})
                                                 :prefix-revision cur-rev
                                                 :prefix-digest cur-digest
                                                 :placement-cursor (::placement-cursor ctx)}

                                                (= ::root-mismatch child)
                                                {:result (refuse-result :child-root-mismatch
                                                                        {:node c
                                                                         :root (:root ctx-nodes)})
                                                 :prefix-revision cur-rev
                                                 :prefix-digest cur-digest
                                                 :placement-cursor (::placement-cursor ctx)}

                                                (= ::unresolved-node-ref child)
                                                {:result (refuse-result :invalid-node
                                                                        {:node c
                                                                         :reason :unresolved-node-reference})
                                                 :prefix-revision cur-rev
                                                 :prefix-digest cur-digest
                                                 :placement-cursor (::placement-cursor ctx)}

                                                :else
                                                (lower-ui-node* child ctx))]
                                          (if (= :refused (:status result))
                                            {:result result :prefix-revision cur-rev :prefix-digest cur-digest
                                             :placement-cursor placement-cursor}
                                            (let [next-ctx (cond-> ctx
                                                             (:prefix ctx)
                                                             (-> (assoc-in [:prefix :revision] prefix-revision)
                                                                 (assoc-in [:prefix :content-digest] prefix-digest))
                                                             (some? placement-cursor)
                                                             (assoc ::placement-cursor placement-cursor))]
                                              (recur (next cs) next-ctx (conj lowered result)))))
                                        (let [final-child-rev (get-in ctx [:prefix :revision] cur-rev)
                                              final-child-digest (get-in ctx [:prefix :content-digest] cur-digest)
                                              final-cursor (::placement-cursor ctx)
                                              out-rev (if isolated? (inc cur-rev) final-child-rev)
                                              approx-children (filterv #(= :approximate (:status %)) lowered)]
                                          (if (seq approx-children)
                                            (let [downgrades (vec (mapcat #(or (:downgrade %) []) approx-children))
                                                  diags (vec (mapcat (fn [c]
                                                                       (concat (when-let [d (:diagnostic c)] [d])
                                                                               (:diagnostics c)))
                                                                     approx-children))
                                                  res {:status :approximate
                                                       :id (:id node)
                                                       :op/kind :ui/group
                                                       :downgrade downgrades
                                                       :diagnostic (first diags)
                                                       :diagnostics diags
                                                       :approximations approx-children
                                                       :children lowered}]
                                              {:result res
                                               :prefix-revision out-rev
                                               :prefix-digest (if isolated?
                                                                (when (:prefix context)
                                                                  (content-digest [cur-digest final-child-digest res]))
                                                                final-child-digest)
                                               :placement-cursor final-cursor})
                                            (let [res {:status :ok
                                                       :id (:id node)
                                                       :op/kind :ui/group
                                                       :isolated? isolated?
                                                       :isolation-root next-iso-root
                                                       :opacity opacity
                                                       :mask (:mask node)
                                                       :blur-plan blur-plan
                                                       :transform-matrix phys-group-m
                                                       :clip-bounds effective-clip
                                                       :clip effective-clip-desc
                                                       :blend blend-res
                                                       :prefix-revision out-rev
                                                       :children lowered}]
                                              {:result res
                                               :prefix-revision out-rev
                                               :prefix-digest (if isolated?
                                                                (when (:prefix context)
                                                                  (content-digest [cur-digest final-child-digest res]))
                                                                final-child-digest)
                                               :placement-cursor final-cursor})))))))))))))))))

            :view/portal
            (if-let [bad-field (disallowed-node-field node [:children :mask :portal :backdrop :shadow])]
              {:result (refuse-result :unsupported-node-field
                                      {:op/kind :view/portal :field bad-field})
               :prefix-revision cur-rev
               :prefix-digest cur-digest}
              (let [cov (check-effects-coverage context
                                                (into #{:ui/isolation}
                                                      (node-layer1-requirements node)))]
                (case (:status cov)
                  :refused {:result cov :prefix-revision cur-rev :prefix-digest cur-digest}
                  :approximate {:result {:status :approximate
                                         :id (:id node)
                                         :downgrade (:downgrade cov)
                                         :diagnostic (:diagnostic cov)}
                                :prefix-revision cur-rev
                                :prefix-digest cur-digest}
                  (let [view-id (or (:camera node) (:id node))
                        content-rev (or (:content-revision node)
                                        (:revision node)
                                        (get-in context [:prefix :generation])
                                        0)
                        parent-root (or (:isolation-root context)
                                        (get-in context [:prefix :root]))
                        parent-view (get-in context [:prefix :view])
                        parent-generation (get-in context [:prefix :generation])
                        space (context-working-space context)
                        res {:status :ok
                             :id (:id node)
                             :op/kind :view/portal
                             :root (:root node)
                             :view view-id
                             :extent (:extent node)
                             :content-revision content-rev
                             :prefix-revision cur-rev
                             :isolation-key [(:root node) view-id (:extent node)
                                             content-rev parent-root parent-view
                                             parent-generation cur-rev space]}]
                    {:result res
                     :prefix-revision (inc cur-rev)
                     :prefix-digest (when (:prefix context)
                                      (content-digest [cur-digest res]))}))))

            :meta/region
            (if-let [bad-field (disallowed-node-field node [:children :mask :portal :backdrop :shadow])]
              {:result (refuse-result :unsupported-node-field
                                      {:op/kind :meta/region :field bad-field})
               :prefix-revision cur-rev
               :prefix-digest cur-digest}
              (let [cov (check-effects-coverage context #{})]
                (case (:status cov)
                  :refused {:result cov :prefix-revision cur-rev :prefix-digest cur-digest
                            :placement-cursor cur-cursor}
                  {:result {:status :ok :id (:id node) :op/kind :meta/region :rect (:rect node)}
                   :prefix-revision cur-rev
                   :prefix-digest cur-digest
                   :placement-cursor cur-cursor})))

            {:result (refuse-result :unsupported-ui-node {:op/kind (:op/kind node)})
             :prefix-revision cur-rev
             :prefix-digest cur-digest
             :placement-cursor cur-cursor}))))))


(defn lower-ui-node
  "Lower a Layer 1 GUI node (`:vector/shape`, `:text/paragraph`, `:ui/group`,
   `:view/portal`, `:meta/region`) through semantic definitions and sink
   coverage. Refuses missing sink evidence or unsupported effects unless an
   authorized derivation is declared; never silently skips.

   Also accepts a scoped Layer 1 World (a `:nodes` table with ordered
   `:roots`), lowered as its roots under an implicit pass-through group,
   and a scoped child reference `[root-addr node-id]`, dereferenced against
   the context's `:nodes` table (or the `:nodes` of its `:world`). Group
   children that are scoped references resolve through the same table.

   Optionally accepts `:physical-placements` in `context` (from `yang.gui/compile`
   with `:dpi-scale`) to emit axis-aligned rectangles and text baselines at
   pre-snapped physical pixel coordinates while leaving the Layer 1 World
   untouched and logical, and leaving rotated/path-positioned geometry unsnapped."
  [node context]
  (try
    (let [ctx-nodes (when (map? context) (context-nodes context))
          existing-cursor (when (map? context) (::placement-cursor context))
          cursor (or existing-cursor
                     (when (map? context)
                       (normalize-physical-placements (:physical-placements context))))
          ;; Convert caller-supplied logical clip bounds, clip descriptors, and
          ;; surface extents into physical coordinates ONCE at the public boundary.
          ctx-with-cursor (if (and (map? context) cursor (nil? existing-cursor))
                            (let [s (:dpi-scale cursor)]
                              (cond-> (assoc context ::placement-cursor cursor)
                                (some? (:clip-bounds context))
                                (update :clip-bounds scale-clip-bounds s)
                                (map? (:clip context))
                                (update :clip scale-clip-desc s)
                                (and (vector? (:surface-extent context))
                                     (= 2 (count (:surface-extent context))))
                                (assoc :surface-extent
                                       (let [[sw sh] (:surface-extent context)]
                                         (or (physical-target-extent sw sh s nil)
                                             [(* (double sw) s) (* (double sh) s)]))
                                       ::surface-extent-physical? true)))
                            context)]
      (cond
        (and (scoped-world-map? node) (map? context))
        (let [root-addr (:dao.postgraphics/world node)
              group {:id root-addr
                     :op/kind :ui/group
                     :children (mapv (fn [id] [root-addr id]) (:roots node))}
              ctx (-> ctx-with-cursor
                      (dissoc :world :nodes :root :dao.postgraphics/world)
                      (assoc :nodes (:nodes node) :root root-addr))]
          (:result (lower-ui-node* group ctx)))

        (:conflict ctx-nodes)
        (refuse-result :child-root-mismatch {:roots (:conflict ctx-nodes)})

        (scoped-node-ref? node)
        (let [resolved (resolve-node-ref node context)]
          (cond
            (= ::root-mismatch resolved)
            (refuse-result :child-root-mismatch {:node node :root (:root ctx-nodes)})

            (= ::unresolved-node-ref resolved)
            (refuse-result :invalid-node {:node node :reason :unresolved-node-reference})

            :else
            (:result (lower-ui-node* resolved ctx-with-cursor))))

        :else
        (:result (lower-ui-node* node ctx-with-cursor))))
    (catch #?(:cljd Object :jolt Exception :cljs :default :clj Throwable) e
      (refuse-result (or (:dao.postgraphics/reason (ex-data e)) :lowering-error)
                     {:message (ex-message e)}))))


(defn composite-oracle
  "Pure CPU reference compositor for verifying named-space blends, opacity
   groups, masks, and mandatory isolation roots against `profile/blend-pixel`.
   Non-isolated pass-through groups composite children directly onto `dst`
   without double-compositing `dst`."
  [layers bg-rgba]
  (reduce
    (fn [dst {:keys [rgba blend opacity mask-alpha isolated? children]
              :or {blend :source-over opacity 1.0 mask-alpha 1.0}
              :as layer}]
      (if (contains? layer :children)
        (let [canon (profile/canonical-blend-mode blend)
              must-isolate? (or isolated?
                                (< (double opacity) 1.0)
                                (< (double mask-alpha) 1.0)
                                (not= :source-over canon))]
          (if must-isolate?
            (let [[gr gg gb ga] (composite-oracle children [0.0 0.0 0.0 0.0])
                  src [gr gg gb (* ga (double opacity) (double mask-alpha))]]
              (or (profile/blend-pixel blend src dst)
                  (m/reject! :blend-mode-unsupported "Unsupported blend mode in oracle")))
            (composite-oracle children dst)))
        (let [[r g b a] rgba
              src [(double r) (double g) (double b)
                   (* (double a) (double opacity) (double mask-alpha))]]
          (or (profile/blend-pixel blend src dst)
              (m/reject! :blend-mode-unsupported "Unsupported blend mode in oracle")))))
    (mapv double bg-rgba)
    layers))


(defn slice-programs
  "Static program descriptors for the solid and embedded alpha-atlas draws."
  []
  (let [wgsl (shader/emit {:target :linear})
        program {:dao.nao.wgpu/op :dao.nao.wgpu/program
                 :dao.nao.wgpu/wgsl wgsl
                 :dao.nao.wgpu/digest (jing/blake3 wgsl)
                 :dao.nao.wgpu/vertex [{:stride 48 :step :vertex
                                        :attrs [[0 0 :float32x3] [1 12 :float32x2] [3 32 :float32x4]]}]
                 :dao.nao.wgpu/bindings [[[0 0] :uniform #{:vertex :fragment} {:min-size 192}]]}]
    [(assoc program :dao.nao.wgpu/id :draw2d/solid)
     (-> program
         (assoc :dao.nao.wgpu/id :draw2d/glyph)
         (update :dao.nao.wgpu/bindings into
                 [[[1 0] :texture #{:fragment} {:sample :float :dim :2d}]
                  [[1 1] :sampler #{:fragment} {:kind :filtering}]]))]))


(def ^:private slice-fields
  {:ui/group #{:children :clip}
   :vector/shape #{:shape :fill :fill-rule}
   :text/paragraph #{:runs :fill :align :wrap?}
   :meta/region #{:rect :clip :shape :order :target/id}})


(def ^:private slice-sink
  {:sink :wgpu/draw2d :features #{:ui/rounded-rect}
   :output-spaces #{:linear-srgb}})


(defn- slice-refuse!
  [reason node evidence]
  (throw (ex-info "Draw2d fragment cannot realize the requested World"
                  {:reason reason :node-id (:id node) :op/kind (:op/kind node)
                   :evidence evidence})))


(defn- paragraph-vertices
  ([node model opacity]
   (paragraph-vertices node model opacity nil nil))
  ([{:keys [runs fill align] :as node} model opacity dpi-scale placement]
   (let [unsupported-run (some (fn [{:keys [text font weight italic?] :as run}]
                                 (when-not (and (#{:font/default :font/monospace :font/system-monospace} font)
                                                (or (nil? weight) (= 400 weight)) (not italic?)
                                                (every? #{:text :font :size :weight :italic? :color} (keys run))
                                                (string? text) (re-matches #"[ -~]*" text))
                                   run))
                               runs)
         diagnostics (profile/validate-styled-runs runs)]
     (when (or (seq diagnostics) unsupported-run (:wrap? node)
               (not (contains? #{nil :start :center :end} align)))
       (slice-refuse! :unsupported-paragraph node
                      {:run unsupported-run :diagnostics diagnostics :align align :wrap? (:wrap? node)}))
     (let [scale (if dpi-scale (double dpi-scale) 1.0)
           snapped? (and dpi-scale (map? placement) (true? (:axis-aligned? placement))
                         (valid-px-bounds? (:px-bounds placement)))
           {raw-x :tx raw-y :ty} (m/matrix4->affine model)
           x (if snapped? (double (nth (:px-bounds placement) 0)) (* raw-x scale))
           y (if snapped? (double (nth (:px-bounds placement) 1)) (* raw-y scale))
           px-baseline (when (and snapped? (number? (:px-baseline placement)))
                         (double (:px-baseline placement)))
           width (reduce + 0 (map #(text/measure-text-advance (:text %) (* (:size %) scale) (:font %)) runs))
           start (- x (case align :center (/ width 2) :end width 0))]
       (:vertices
         (reduce (fn [{:keys [pen vertices]} {:keys [text font size color]}]
                   (let [phys-size (* size scale)
                         paint (resolve-color-in-space (or color fill [0 0 0 1]) :linear-srgb :linear-srgb)
                         baseline (or px-baseline (+ y (:baseline (text/measure-text text phys-size))))]
                     (when-not (= :ok (:status paint))
                       (slice-refuse! (:reason paint) node (:detail paint)))
                     {:pen (+ pen (text/measure-text-advance text phys-size font))
                      :vertices (into vertices
                                      (map #(update % 1 (fn [gy] (- baseline gy))))
                                      (text/text-quad-vertices
                                        {:baseline-x pen :baseline-y 0 :text text :font-size phys-size
                                         :color (scale-rgba-opacity (:rgba paint) opacity)}))}))
                 {:pen start :vertices []}
                 runs))))))


(defn- slice-draws
  ([w] (slice-draws w nil nil))
  ([w placement-cursor] (slice-draws w placement-cursor nil))
  ([w placement-cursor phys-extent]
   (let [root (:dao.postgraphics/world w)
         nodes (:nodes w)
         dpi-scale (:dpi-scale placement-cursor)]
     (letfn [(visit
               [id parent clip path cursor]
               (let [{:keys [op/kind transform children shape fill opacity] :as node} (get nodes id)
                     allowed (get slice-fields kind)
                     fields (into #{:id :op/kind :op/meta :transform :opacity} allowed)
                     unknown (seq (sort-by str (remove #(contains? fields %) (keys node))))
                     model (parse-transform transform)]
                 (when-not allowed
                   (slice-refuse! :unsupported-ui-node node {:reference id}))
                 (when (contains? path id)
                   (slice-refuse! :cyclic-ui-group node {:reference id}))
                 (when unknown
                   (slice-refuse! :unsupported-ui-field node {:field (first unknown)}))
                 (when-not (and model (= model (m/mat4-translation [(nth model 12) (nth model 13) 0.0])))
                   (slice-refuse! :unsupported-ui-transform node {:transform transform}))
                 (when-not (or (nil? opacity)
                               (and (m/finite-number? opacity) (<= 0 opacity 1)
                                    (or (not= :ui/group kind) (== 1 opacity))))
                   (slice-refuse! :unsupported-ui-opacity node {:opacity opacity}))
                 (let [model (m/mat4-mul parent model)]
                   (case kind
                     :meta/region [[] cursor]
                     :ui/group
                     (let [own (:clip node)
                           rect (when (vector? own) (second own))
                           {:keys [tx ty]} (m/matrix4->affine model)
                           clip (if own
                                  (do (when-not (and (vector? own) (= 2 (count own))
                                                     (= :rect (first own)) (positive-rect? rect))
                                        (slice-refuse! :unsupported-ui-clip node {:clip own}))
                                      (when clip
                                        (let [shifted (-> rect (update 0 + tx) (update 1 + ty))
                                              phys-rect (if dpi-scale
                                                          (snap-clip-rect-px shifted dpi-scale)
                                                          shifted)]
                                          (intersect-bounds clip phys-rect))))
                                  clip)]
                       (reduce (fn [[acc cur] [address child :as reference]]
                                 (when-not (= root address)
                                   (slice-refuse! :child-root-mismatch node {:reference reference}))
                                 (let [[child-draws next-cur] (visit child model clip (conj path id) cur)]
                                   [(into acc child-draws) next-cur]))
                               [[] cursor]
                               children))
                     :vector/shape
                     (do
                       (when-not (and (vector? shape) (#{:rect :rounded-rect} (first shape))
                                      (or (nil? fill) (vector? fill)))
                         (slice-refuse! :unsupported-ui-paint node {:shape shape :fill fill}))
                       (if-not cursor
                         ;; Legacy path: preserve exact pre-cull validation before clip culling
                         (let [result (lower-ui-node node {:model-m parent :sink slice-sink})]
                           (when-not (= :ok (:status result))
                             (slice-refuse! (:reason result) node (:detail result)))
                           [(if clip
                              (mapv (fn [pass] {:kind :solid :clip clip :vertices (:vertices pass)})
                                    (:passes result))
                              [])
                            nil])
                         (let [[matched next-cur] (consume-rect-placement
                                                    cursor shape model true
                                                    (get-in node [:op/meta :node-id]))
                               snapped-bounds (when (and matched (true? (:axis-aligned? matched)))
                                                (:px-bounds matched))
                               collapsed? (and snapped-bounds
                                               (or (<= (double (nth snapped-bounds 2))
                                                       (double (nth snapped-bounds 0)))
                                                   (<= (double (nth snapped-bounds 3))
                                                       (double (nth snapped-bounds 1)))))
                               result (cond
                                        (and snapped-bounds (not collapsed?))
                                        (let [[px0 py0 px1 py1] snapped-bounds
                                              prect [(double px0) (double py0)
                                                     (- (double px1) (double px0))
                                                     (- (double py1) (double py0))]
                                              pshape (if (= :rounded-rect (first shape))
                                                       [:rounded-rect prect (scale-radii (nth shape 2) dpi-scale)]
                                                       [:rect prect])]
                                          (lower-ui-node (assoc node :shape pshape :transform nil)
                                                         {:model-m (m/identity-mat4) :sink slice-sink}))

                                        collapsed?
                                        ;; Validate original logical shape/paint even when snapped extent collapses
                                        (lower-ui-node node {:model-m parent :sink slice-sink})

                                        :else
                                        (lower-ui-node node
                                                       {:model-m (m/mat4-mul (m/mat4-scale [dpi-scale dpi-scale 1.0]) parent)
                                                        :sink slice-sink}))]
                           (when-not (= :ok (:status result))
                             (slice-refuse! (:reason result) node (:detail result)))
                           [(if (and clip (not collapsed?))
                              (mapv (fn [pass] {:kind :solid :clip clip :vertices (:vertices pass)})
                                    (:passes result))
                              [])
                            next-cur])))
                     :text/paragraph
                     (let [[matched next-cur] (if cursor
                                                (consume-text-placement cursor node model true)
                                                [nil nil])
                           vertices (paragraph-vertices node model (or opacity 1) dpi-scale matched)]
                       [(if clip [{:kind :glyph :clip clip :vertices vertices}] []) next-cur])))))]
       (let [[width height] (get-in w [:space :extent])
             root-clip (if (and dpi-scale phys-extent)
                         [0.0 0.0 (nth phys-extent 0) (nth phys-extent 1)]
                         (if dpi-scale
                           (let [[pw ph] (physical-target-extent width height dpi-scale nil)]
                             [0.0 0.0 pw ph])
                           [0 0 width height]))
             [raw-draws _] (reduce (fn [[acc cur] id]
                                     (let [[ds next-cur] (visit id (m/identity-mat4) root-clip #{} cur)]
                                       [(into acc ds) next-cur]))
                                   [[] placement-cursor]
                                   (:roots w))]
         (filterv #(seq (:vertices %)) raw-draws))))))


(defn- buffer-put
  [id usage data]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :put
   :dao.nao.wgpu/id id :dao.nao.wgpu/kind :buffer :dao.nao.wgpu/next-revision [1 0]
   :dao.nao.wgpu/usage #{usage :copy-dst} :dao.nao.wgpu/size (bytes/length data)
   :dao.nao.wgpu/data (base64/encode data)})


(defn- atlas-put
  [id]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :put
   :dao.nao.wgpu/id id :dao.nao.wgpu/kind :texture :dao.nao.wgpu/next-revision [1 0]
   :dao.nao.wgpu/usage #{:sampled :copy-dst}
   :dao.nao.wgpu/extent [256 256 1] :dao.nao.wgpu/format :rgba8unorm
   :dao.nao.wgpu/layout {:bytes-per-row 1024 :rows-per-image 256}
   :dao.nao.wgpu/data (base64/encode (text/atlas-rgba-bytes))})


(def ^:private premultiplied-over
  {:operation :add :src-factor :one :dst-factor :one-minus-src-alpha})


(defn lower-ui-fragment
  "Realize a top-left World as one composer fragment. Use programs from the
   settled static artifact. The caller supplies an attempt-local resource scope
   and retires the returned resource IDs after device settlement. A nil clear
   color loads the preceding segment's surface contents.

   Optionally accepts `:physical-placements` in `opts` (or a `{:world w
   :physical-placements pp}` compile result as the first argument) and optional
   integer `:target-extent [fb-w fb-h]` to emit axis-aligned rectangles and text
   baselines at pre-snapped physical pixel coordinates while leaving the Layer 1
   World strictly logical. Malformed, extreme, or mismatched `:physical-placements`
   degrade safely without throwing."
  [w-or-compiled {:keys [segment attempt-id format programs clear physical-placements target-extent]
                  :or {clear [0 0 0 1]}}]
  (let [bundle? (and (map? w-or-compiled) (scoped-world-map? (:world w-or-compiled)))
        w (if bundle? (:world w-or-compiled) w-or-compiled)
        raw-pp (if (some? physical-placements)
                 physical-placements
                 (when bundle? (:physical-placements w-or-compiled)))
        raw-cursor (normalize-physical-placements raw-pp)]
    (try
      (let [[width height :as extent] (get-in w [:space :extent])]
        (when-not (and (= :top-left (get-in w [:space :origin]))
                       (vector? extent) (= 2 (count extent)) (positive-rect? [0 0 width height])
                       (#{:rgba8unorm-srgb :bgra8unorm-srgb} format))
          (slice-refuse! :unsupported-ui-target nil {:space (:space w) :format format}))
        (when-not (and (some? segment) (word/pair? attempt-id)
                       (= [:draw2d/solid :draw2d/glyph] (mapv :dao.nao.wgpu/id programs)))
          (slice-refuse! :missing-ui-artifact nil {:attempt-id attempt-id}))
        (let [phys-extent (when raw-cursor
                            (physical-target-extent width height (:dpi-scale raw-cursor) target-extent))
              placement-cursor (when phys-extent raw-cursor)
              draws (slice-draws w placement-cursor phys-extent)
              glyph? (boolean (some #(= :glyph (:kind %)) draws))
              scope (conj attempt-id (jing/segment-key segment))
              atlas-id (into [:draw2d/atlas] scope)
              phys-width (if phys-extent (nth phys-extent 0) width)
              phys-height (if phys-extent (nth phys-extent 1) height)
              transform (m/mat4 (/ 2.0 phys-width) 0 0 0
                                0 (/ -2.0 phys-height) 0 0
                                0 0 1 0
                                -1 1 0 1)
              {:keys [setup ops]}
              (reduce (fn [acc [i {:keys [kind clip vertices]}]]
                        (let [v-id (conj (into [:draw2d/vertices] scope) i)
                              p-id (conj (into [:draw2d/parameters] scope) i)
                              params (m/pack-f32-bytes (concat transform (repeat 16 0)
                                                               [0 0 1 0] (repeat 4 0) clip (repeat 4 0)))
                              glyph? (= :glyph kind)]
                          (-> acc
                              (update :setup conj
                                      (buffer-put v-id :vertex (m/pack-f32-bytes (mapcat identity vertices)))
                                      (buffer-put p-id :uniform params))
                              (update :ops conj
                                      {:program (if glyph? :draw2d/glyph :draw2d/solid)
                                       :entry {:vertex "vs_main" :fragment (if glyph? "fs_glyph" "fs_fill")}
                                       :state {:topology :triangle-list :cull :none
                                               :targets [{:format format
                                                          :blend {:color premultiplied-over :alpha premultiplied-over}}]}
                                       :vertices {0 {:resource v-id}}
                                       :bind (cond-> {[0 0] {:resource p-id}}
                                               glyph? (assoc [1 0] {:resource atlas-id}
                                                             [1 1] {:sampler {:min :linear :mag :linear}}))
                                       :dao.nao.wgpu/stencil-reference 0
                                       :draw {:count (count vertices)}}))))
                      {:setup (cond-> [] glyph? (conj (atlas-put atlas-id))) :ops []}
                      (map-indexed vector draws))]
          {:status :ok
           :resources (mapv :dao.nao.wgpu/id setup)
           :fragment {:segment segment
                      :setup (into (if glyph? programs [(first programs)]) setup)
                      :steps [{:kind :render :colors [(cond-> {:target :surface :load (if clear :clear :load) :store :store}
                                                        clear (assoc :clear clear))]
                               :ops ops}]}}))
      (catch #?(:cljd Object :jolt Exception :cljs :default :clj Exception) e
        (let [{:keys [reason node-id op/kind evidence]} (ex-data e)
              reason (or reason :invalid-ui-fragment)]
          {:status :refused :reason reason
           :diagnostics [(profile/diagnostic :lowering (:dao.postgraphics/world w)
                                             (if node-id [:nodes node-id] [:space])
                                             (or kind :draw2d/slice) reason
                                             (or evidence {:message (ex-message e)}))]})))))
