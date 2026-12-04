;; Affine and 3D-projected hit geometry: install-time resolution of v6
;; presented regions (:quad / :inv-affine / :inv-homography / :local-size)
;; into exact local-space mappings, plus the point-containment math built on
;; them. The reducer resolves every region once, when presented geometry is
;; installed, so hit testing applies plain arithmetic per sample and reducer
;; state stays plain EDN (deterministic replay across CLJ, CLJS, and CLJD).
;; Specification: docs/design/dao.gui.event.v2.md section 2 (Affine &
;; 3D-Projected Hit-Testing), docs/design/dao.postgraphics.v6.md section 5
;; (G4 — Affine & 3D-Projected Hit Geometry).
(ns dao.gui.event.hit
  (:require [dao.gui.event.fault :as fault]))


(def ^:private singular-epsilon 1e-12)


(defn- absolute
  "Portable double absolute value (no host math dependency)."
  [v]
  (if (neg? v) (- v) v))


(defn- solve-linear
  "Solve the n-by-n system A x = b, given as row-major vectors, by
  Gaussian elimination with partial pivoting. Returns the solution as a
  vector of doubles, or nil when no nonzero pivot exists (degenerate
  geometry). Partial pivoting makes the choice of elimination order a
  function of the input values alone, so the result is identical on every
  host."
  [a b]
  (let [n (count a)
        aug (mapv (fn [row rhs]
                    (conj (mapv (fn [v] (double v)) row) (double rhs)))
                  a b)]
    (loop [m aug, col 0]
      (if (= col n)
        (loop [sol (vec (repeat n 0.0)), i (dec n)]
          (if (neg? i)
            sol
            (let [row (nth m i)
                  sum (reduce (fn [acc j] (+ acc (* (nth row j) (nth sol j))))
                              0.0
                              (range (inc i) n))]
              (recur (assoc sol i (/ (- (nth row n) sum) (nth row i)))
                     (dec i)))))
        (let [pivot-row (loop [r (inc col), best col]
                          (if (= r n)
                            best
                            (recur (inc r)
                                   (if (> (absolute (nth (nth m r) col))
                                          (absolute (nth (nth m best) col)))
                                     r best))))
              pivot (nth m pivot-row)
              pv (nth pivot col)]
          (if (< (absolute pv) singular-epsilon)
            nil
            (let [swapped (assoc (assoc m col pivot) pivot-row (nth m col))
                  eliminated
                  (reduce (fn [m r]
                            (let [row (nth m r)
                                  f (/ (nth row col) pv)]
                              (assoc m
                                     r
                                     (mapv (fn [rv pvv] (- rv (* f pvv)))
                                           row pivot))))
                          swapped
                          (range (inc col) n))]
              (recur eliminated (inc col)))))))))


(defn homography-from-quad
  "Inverse homography (screen -> local) implied by a screen quad whose
  corners, in order, correspond to the local rectangle corners [0,0],
  [w,0], [w,h], [0,h]. Returns the row-major 3x3 matrix as the 9-vector
  [h0 h1 h2 h3 h4 h5 h6 h7 1.0] where lx = (h0 x + h1 y + h2) / d and
  ly = (h3 x + h4 y + h5) / d with d = h6 x + h7 y + 1. Returns nil when
  the quad is degenerate (collinear corners). A 3D-projected :quad3d
  region reaches the reducer exactly this way: the terminal perspective
  projection of a plane is a homography, and four corner correspondences
  determine its inverse."
  [quad w h]
  (let [cx (/ (reduce + 0.0 (map (comp double first) quad)) 4.0)
        cy (/ (reduce + 0.0 (map (comp double second) quad)) 4.0)
        shifted (mapv (fn [[x y]] [(- (double x) cx) (- (double y) cy)]) quad)
        corners [[0.0 0.0] [(double w) 0.0] [(double w) (double h)] [0.0 (double h)]]
        rows (mapcat (fn [[[sx sy] [lu lv]]]
                       [[(double sx) (double sy) 1.0 0.0 0.0 0.0
                         (- (* lu (double sx))) (- (* lu (double sy))) (double lu)]
                        [0.0 0.0 0.0 (double sx) (double sy) 1.0
                         (- (* lv (double sx))) (- (* lv (double sy))) (double lv)]])
                     (map vector shifted corners))
        a (vec (map (fn [row] (subvec (vec row) 0 8)) rows))
        b (vec (map (fn [row] (nth row 8)) rows))]
    (when-let [solution (solve-linear a b)]
      (let [[a b c d e f g h _] solution]
        [a b (- c (* a cx) (* b cy))
         d e (- f (* d cx) (* e cy))
         g h (- 1.0 (* g cx) (* h cy))]))))


(defn apply-local
  "Map one screen point through a resolved local map. Returns
  {:x lx :y ly}, or nil when the region carries no local mapping or the
  mapping is undefined at that point (a point at infinity under the
  homography's denominator)."
  [local-map x y]
  (when (and (some? local-map)
             (fault/finite-number? x)
             (fault/finite-number? y))
    (let [x (double x), y (double y)]
      (case (:kind local-map)
        :rect {:x (- x (double (:ox local-map)))
               :y (- y (double (:oy local-map)))}
        :affine (let [m (:m local-map)]
                  {:x (+ (* (nth m 0) x) (* (nth m 1) y) (nth m 4))
                   :y (+ (* (nth m 2) x) (* (nth m 3) y) (nth m 5))})
        :homography (let [m (:m local-map)
                          d (+ (* (nth m 6) x) (* (nth m 7) y) (nth m 8))]
                      (when (> (absolute d) singular-epsilon)
                        {:x (/ (+ (* (nth m 0) x) (* (nth m 1) y) (nth m 2)) d)
                         :y (/ (+ (* (nth m 3) x) (* (nth m 4) y) (nth m 5)) d)}))
        nil))))


(defn point-in-quad?
  "Convex quad containment, boundary inclusive, accepting either winding
  order. The screen quad of an affine region is the forward transform of
  its local rectangle, so this is exact containment for transformed rects
  presented without an invertible local mapping."
  [quad x y]
  (let [q (mapv (fn [p] [(double (nth p 0)) (double (nth p 1))]) quad)
        cross (fn [p1 p2]
                (- (* (- (nth p2 0) (nth p1 0)) (- y (nth p1 1)))
                   (* (- (nth p2 1) (nth p1 1)) (- x (nth p1 0)))))
        signs (mapv (fn [i] (cross (nth q i) (nth q (mod (inc i) 4)))) (range 4))]
    (or (every? (fn [s] (>= s 0.0)) signs)
        (every? (fn [s] (<= s 0.0)) signs))))


(defn aabb-contains?
  "Half-open broad-phase containment [x, x+width) x [y, y+height)."
  [bounds x y]
  (and (some? bounds) (number? x) (number? y)
       (<= (:x bounds) (double x))
       (< (double x) (+ (:x bounds) (:width bounds)))
       (<= (:y bounds) (double y))
       (< (double y) (+ (:y bounds) (:height bounds)))))


(defn region-contains?
  "Exact containment for one resolved region record: the AABB broad phase
  first, then the region's local mapping — the half-open local extent
  [0, w) x [0, h) through :inv-affine or the inverse homography — or the
  presented screen quad when no extents resolve the mapping."
  [region x y]
  (and (aabb-contains? (:bounds region) x y)
       (let [lm (:local-map region)]
         (cond
           (nil? lm) true
           (= :quad (:kind lm)) (point-in-quad? (:quad lm) x y)
           (and (contains? #{:affine :homography} (:kind lm))
                (some? (:w lm))
                (some? (:h lm)))
           (when-let [lp (apply-local lm x y)]
             (and (<= 0.0 (:x lp))
                  (< (:x lp) (double (:w lm)))
                  (<= 0.0 (:y lp))
                  (< (:y lp) (double (:h lm)))))
           (some? (:quad region)) (point-in-quad? (:quad region) x y)
           :else true))))


(defn- affine-singular?
  [m]
  (< (absolute (- (* (nth m 0) (nth m 3))
                  (* (nth m 1) (nth m 2))))
     singular-epsilon))


(defn- homography-singular?
  [m]
  (let [[a b c d e f g h i] m
        determinant (+ (* a (- (* e i) (* f h)))
                       (- (* b (- (* d i) (* f g))))
                       (* c (- (* d h) (* e g))))]
    (< (absolute determinant) singular-epsilon)))


(defn resolve-local-map
  "Resolve one validated presented region into the EDN local map stored on
  the reducer's hit records. Returns the map, nil for a plain axis-aligned
  region without any local semantics, or ::degenerate when a presented
  transformed shape cannot be inverted (omitted with an
  :unsupported-region diagnostic by the geometry step)."
  [{:keys [bounds quad inv-affine inv-homography local-size]}]
  (let [w (:width local-size), h (:height local-size)]
    (cond
      (some? inv-homography)
      (let [m (mapv double inv-homography)]
        (if (homography-singular? m)
          ::degenerate
          {:kind :homography, :m m, :w w, :h h}))
      (some? inv-affine)
      (let [m (mapv double inv-affine)]
        (if (affine-singular? m)
          ::degenerate
          {:kind :affine, :m m, :w w, :h h}))
      (some? quad)
      (if (and (number? w) (number? h) (pos? w) (pos? h))
        (let [matrix (homography-from-quad quad w h)]
          (if (some? matrix)
            {:kind :homography, :m matrix, :w w, :h h}
            ::degenerate))
        {:kind :quad
         :quad (mapv (fn [p] [(double (nth p 0)) (double (nth p 1))]) quad)})
      :else
      {:kind :rect, :ox (:x bounds), :oy (:y bounds)})))


(defn finite-pair?
  [v]
  (and (vector? v)
       (= 2 (count v))
       (fault/finite-number? (nth v 0))
       (fault/finite-number? (nth v 1))))


(defn finite-vec?
  "A vector of exactly n finite numbers."
  [v n]
  (and (vector? v) (= n (count v)) (every? fault/finite-number? v)))
