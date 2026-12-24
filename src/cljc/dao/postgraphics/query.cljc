(ns dao.postgraphics.query
  "Layer 1 spatial query (docs/design/dao.postgraphics.v11.md :275-276): the
   peer raycast interpreter over presented geometry and posed World meshes.

   It consumes three pinned things and touches no device: the pinned World
   (and any geometry resolved by `dao.postgraphics.geometry`), the effective
   observation (`dao.postgraphics.view`, for the eye ray, tracking space and
   compositor layer order) and the presentation identity. It intersects
   bounds first, then exact shapes (quads, curved cylinder panels and posed,
   morphed, skinned triangles), honoring masks, sidedness and scene occlusion
   of eye-pass panels, and answers occurrence, instance, distance,
   barycentrics and panel coordinates.

   Strata follow v9 (dao.postgraphics.v9.md:129): compositor layers are one
   total order, descending layer order and then descending submission
   index, and the eye pass is a single final stratum behind them all. The
   first stratum with a hit wins. Within a stratum the nearest hit wins by
   distance rounded half-even to 1e-6 m, then the highest effective-z /
   precedence, then the canonical print name of the node ID. A nearer
   eye-pass panel or mesh under a compositor layer therefore never steals
   the hit, while a nearer 3D mesh in the eye pass occludes an eye-pass
   panel behind it."
  (:require [dao.host.float :as float]
            [dao.postgraphics.geometry :as geometry]
            [dao.postgraphics.math :as m]
            [dao.postgraphics.view :as view]
            [dao.postgraphics.world :as world]))


(def epsilon
  "Parallel rejection of a ray against a plane, in metres (v9:126)."
  1.0e-6)


(def quantum
  "The distance quantum hits are ranked by, in metres (v9:129)."
  1.0e-6)


;; =============================================================================
;; Rays and small vector arithmetic
;; =============================================================================


(defn- sub3
  [[ax ay az] [bx by bz]]
  [(- ax bx) (- ay by) (- az bz)])


(defn- add3
  [[ax ay az] [bx by bz]]
  [(+ ax bx) (+ ay by) (+ az bz)])


(defn- dot3
  [[ax ay az] [bx by bz]]
  (+ (* ax bx) (* ay by) (* az bz)))


(defn- cross3
  [[ax ay az] [bx by bz]]
  [(- (* ay bz) (* az by)) (- (* az bx) (* ax bz)) (- (* ax by) (* ay bx))])


(defn- scale3
  [s [x y z]]
  [(* s x) (* s y) (* s z)])


(defn- length3
  [v]
  (m/msqrt (dot3 v v)))


(defn- quat-conjugate
  "The inverse of a unit quaternion `[x y z w]`."
  [[x y z w]]
  [(- (double x)) (- (double y)) (- (double z)) (double w)])


(defn- finite?
  [x]
  (and (number? x) (float/finite? (double x))))


(defn- unit?
  "Whether direction is finite and unit within one part in a million."
  [direction]
  (and (every? finite? direction)
       (<= (m/mabs (- 1.0 (length3 direction))) epsilon)))


(defn ray
  "A world-space ray from origin along direction (v11:226, v9:126).

   Answers `{:status :ok :ray {:origin o :direction d}}`, or
   `{:status :malformed :reason k}` with `:origin-required`,
   `:non-finite-origin`, `:direction-required` or `:non-unit-direction`: a
   non-unit direction or a non-finite component is malformed and dropped,
   never normalized by guess (v9:142)."
  [origin direction]
  (cond
    (not (and (vector? origin) (= 3 (count origin))))
    {:status :malformed :reason :origin-required}

    (not (every? finite? origin))
    {:status :malformed :reason :non-finite-origin}

    (not (and (vector? direction) (= 3 (count direction))))
    {:status :malformed :reason :direction-required}

    (not (every? finite? direction))
    {:status :malformed :reason :non-unit-direction}

    (not (unit? direction))
    {:status :malformed :reason :non-unit-direction}

    :else
    {:status :ok :ray {:origin (mapv double origin) :direction (mapv double direction)}}))


(defn quantize
  "Distance rounded half-even to the quantum (v9:129)."
  ([t]
   (quantize t quantum))
  ([t step]
   (let [default? (= (double step) quantum)
         scaled (if default?
                  (* (double t) 1000000.0)
                  (/ (double t) (double step)))
         floor (m/mfloor scaled)
         fraction (- scaled floor)
         whole (cond
                 (< fraction 0.5) floor
                 (> fraction 0.5) (inc floor)
                 :else (if (zero? (rem floor 2)) floor (inc floor)))]
     (if default?
       (/ (double whole) 1000000.0)
       (* (double whole) (double step))))))


;; =============================================================================
;; Exact intersections (v9:125-128)
;; =============================================================================


(defn- in-unit-square?
  [[u v]]
  (and (<= 0.0 u 1.0) (<= 0.0 v 1.0)))


(defn quad-hit
  "Ray against a planar parallelogram of four corners in order (v9:126).

   The ray-plane parameter is positive with parallel rejection at
   `epsilon`; local `[u v]` lies in the unit square along c0 to c1 and c0
   to c3. The quad faces the side its normal (c1 - c0) x (c3 - c0) points
   toward: a ray entering from the front has `dot(direction, normal) < -epsilon`,
   while a ray hitting from the back is rejected unless `double-sided?` is true.

   Answers `{:distance t :panel [u v] :point p :normal n :front? true | false}`,
   or nil."
  [{:keys [origin direction]} corners double-sided?]
  (let [[c0 c1 _c2 c3 :as corners] (vec corners)
        raw (cross3 (sub3 c1 c0) (sub3 c3 c0))
        length (length3 raw)]
    (when (and (= 4 (count corners)) (> length 0.0))
      (let [normal (scale3 (/ 1.0 length) raw)
            facing (dot3 direction normal)]
        (when (or (and (not double-sided?) (< facing (- epsilon)))
                  (and double-sided? (> (m/mabs facing) epsilon)))
          (let [t (/ (dot3 (sub3 c0 origin) normal) facing)]
            (when (> t epsilon)
              (let [point (add3 origin (scale3 t direction))
                    edge-u (sub3 c1 c0)
                    edge-v (sub3 c3 c0)
                    delta (sub3 point c0)
                    uu (dot3 edge-u edge-u)
                    uv (dot3 edge-u edge-v)
                    vv (dot3 edge-v edge-v)
                    du (dot3 delta edge-u)
                    dv (dot3 delta edge-v)
                    det (- (* uu vv) (* uv uv))]
                (when (> (m/mabs det) 1.0e-18)
                  (let [u (/ (- (* du vv) (* dv uv)) det)
                        v (/ (- (* uu dv) (* uv du)) det)]
                    (when (in-unit-square? [u v])
                      {:distance t :panel [u v] :point point :normal normal
                       :front? (neg? facing)})))))))))))


(defn cylinder-hit
  "Ray against a curved panel (v9:128): in the panel's local frame the axis
   is +Y, the radius is radius-m, the arc spans arc-rad about the forward
   axis (-Z) and the height is height-m. The nearest valid t > epsilon hits
   the concave inner face (or either face when `:double-sided?` is true)
   within the arc and the height. Panel coordinates run across the arc from
   its left edge and from the bottom up.

   Answers `{:distance t :panel [u v] :point p :normal n :front? bool}`, or nil."
  [{:keys [origin direction]} {:keys [pose radius-m arc-rad height-m double-sided?]}]
  (when (and (map? pose) (pos? (double radius-m))
             (pos? (double arc-rad)) (pos? (double height-m)))
    (let [r (double radius-m)
          arc (double arc-rad)
          h (double height-m)
          half-arc (/ arc 2.0)
          half-h (/ h 2.0)
          orientation (:orientation pose)
          inv-q (quat-conjugate orientation)
          o (view/quat-rotate inv-q (sub3 origin (:position pose)))
          d (view/quat-rotate inv-q direction)
          [ox _oy oz] o
          [dx _dy dz] d
          a (+ (* dx dx) (* dz dz))
          b (+ (* 2.0 ox dx) (* 2.0 oz dz))
          c (- (+ (* ox ox) (* oz oz)) (* r r))
          discriminant (- (* b b) (* 4.0 a c))]
      (when (and (> a 1.0e-18) (>= discriminant 0.0))
        (let [root (m/msqrt discriminant)
              t1 (/ (- (- b) root) (* 2.0 a))
              t2 (/ (+ (- b) root) (* 2.0 a))
              candidates (if (< t1 t2) [t1 t2] [t2 t1])]
          (some (fn [t]
                  (when (> t epsilon)
                    (let [[hx hy hz] (add3 o (scale3 t d))
                          ;; Concave inner normal points inward: [-hx/r 0 -hz/r].
                          facing (/ (- (+ (* dx hx) (* dz hz))) r)
                          front? (< facing (- epsilon))]
                      (when (and (or front? (and double-sided? (> (m/mabs facing) epsilon)))
                                 (<= (m/mabs hy) half-h))
                        (let [theta (m/matan2 hx (- hz))]
                          (when (<= (m/mabs theta) half-arc)
                            (let [local-normal [(- (/ hx r)) 0.0 (- (/ hz r))]]
                              {:distance t
                               :panel [(/ (+ theta half-arc) arc)
                                       (/ (+ hy half-h) h)]
                               :point (add3 origin (scale3 t direction))
                               :normal (view/quat-rotate orientation local-normal)
                               :front? front?})))))))
                candidates))))))


(defn triangle-hit
  "Ray against one triangle by Moller-Trumbore, with barycentrics of the
   hit on its vertices a, b, c. A back-facing triangle is rejected unless
   double-sided? is true.

   Answers `{:distance t :barycentrics [wa wb wc] :point p :normal n :front? b}`,
   or nil."
  [{:keys [origin direction]} [a b c] double-sided?]
  (let [edge-1 (sub3 b a)
        edge-2 (sub3 c a)
        p (cross3 direction edge-2)
        det (dot3 edge-1 p)]
    (when (> (m/mabs det) 1.0e-18)
      (let [facing? (pos? det)]
        (when (or facing? double-sided?)
          (let [tvec (sub3 origin a)
                u (/ (dot3 tvec p) det)]
            (when (<= 0.0 u 1.0)
              (let [q (cross3 tvec edge-1)
                    v (/ (dot3 direction q) det)]
                (when (and (<= 0.0 v 1.0) (<= (+ u v) 1.0))
                  (let [t (/ (dot3 edge-2 q) det)]
                    (when (> t epsilon)
                      (let [raw-n (cross3 edge-1 edge-2)
                            len (length3 raw-n)]
                        (when (> len 0.0)
                          {:distance t
                           :barycentrics [(- 1.0 u v) u v]
                           :point (add3 origin (scale3 t direction))
                           :normal (scale3 (/ 1.0 len) raw-n)
                           :front? facing?})))))))))))))


(defn rect-contains?
  "Whether the point lies in the rect, half-open on its far edges (v9 hit
   containment: `[x, x + width) x [y, y + height)`)."
  [{:keys [x y width height]} [px py]]
  (and (<= x px) (< px (+ x width)) (<= y py) (< py (+ y height))))


(defn bounds-hit
  "Whether a forward ray (`t > epsilon`) meets the axis-aligned box between
   two corners: the slab test every exact shape is preceded by."
  [{:keys [origin direction]} [[ax ay az] [bx by bz]]]
  (let [far 1.0e30
        slab (fn [o d c0 c1]
               (let [lo (min c0 c1)
                     hi (max c0 c1)]
                 (if (> (m/mabs d) 1.0e-18)
                   (let [t1 (/ (- lo o) d)
                         t2 (/ (- hi o) d)]
                     [(min t1 t2) (max t1 t2)])
                   (if (and (<= lo o) (<= o hi)) [(- far) far] nil))))
        spans (map slab origin direction [ax ay az] [bx by bz])]
    (boolean (and (every? some? spans)
                  (let [tmin (apply max (map first spans))
                        tmax (apply min (map second spans))]
                    (and (<= tmin tmax) (> tmax epsilon)))))))


(defn triangles-bounds
  "The axis-aligned bounding box `[[min-x min-y min-z] [max-x max-y max-z]]`
   enclosing every vertex of triangles, or nil when triangles is empty."
  [triangles]
  (let [pts (mapcat identity triangles)]
    (when (seq pts)
      (let [xs (map #(double (nth % 0)) pts)
            ys (map #(double (nth % 1)) pts)
            zs (map #(double (nth % 2)) pts)]
        [[(apply min xs) (apply min ys) (apply min zs)]
         [(apply max xs) (apply max ys) (apply max zs)]]))))


;; =============================================================================
;; Strata and ranking (v9:129, v11:275)
;; =============================================================================


(def eye-pass
  "The stratum behind every compositor layer."
  :eye-pass)


(defn stratum-key
  "The order key of a target's stratum: compositor layers first, by
   descending layer order and then descending submission index, then the
   eye pass."
  [{:keys [stratum layer/order submission-index]}]
  (if (= eye-pass stratum)
    [1 0 0]
    [0 (- (or order 0)) (- (or submission-index 0))]))


(defn strata
  "The hits grouped by stratum, the topmost first."
  [hits]
  (mapv vec (partition-by stratum-key (sort-by stratum-key hits))))


(defn- effective-z-of
  [hit]
  (or (:effective-z hit) (:precedence hit) 0))


(defn- rank
  "The ordering key of a hit within its stratum (v9:129, v11:275): nearest
   distance quantized half-even to 1e-6 m, then highest effective-z /
   precedence, then canonical print name of the node ID."
  [{:keys [distance node-id instance] :as hit}]
  [(quantize distance) (- (effective-z-of hit)) (pr-str node-id) (or instance 0)])


(defn better?
  "Whether hit a wins over hit b within one stratum (v9:129, v11:275): the
   nearer by quantized distance, then the higher effective-z / precedence,
   then the canonical print name of the node ID."
  [a b]
  (neg? (compare (rank a) (rank b))))


(defn winner
  "The hit that wins its stratum."
  [hits]
  (reduce (fn [best hit] (if (or (nil? best) (better? hit best)) hit best)) nil hits))


;; =============================================================================
;; Masking and exact target intersection
;; =============================================================================


(defn- alpha-admitted?
  "Whether a hit passes a target's alpha mask (`:alpha-mode :mask` with
   `:alpha-cutoff`, default 0.5) and optional `:mask-fn` predicate."
  [target hit tri-index]
  (let [mask-ok? (if-let [f (:mask-fn target)]
                   (boolean (f hit))
                   true)
        alpha-ok? (if (= :mask (:alpha-mode target))
                    (let [cutoff (double (or (:alpha-cutoff target) 0.5))
                          alpha (cond
                                  (:alpha-fn target)
                                  (double ((:alpha-fn target) hit))

                                  (and (some? tri-index) (:triangle-alphas target))
                                  (let [[a0 a1 a2] (nth (:triangle-alphas target) tri-index)
                                        [wa wb wc] (:barycentrics hit)]
                                    (+ (* wa (double a0)) (* wb (double a1)) (* wc (double a2))))

                                  :else
                                  (double (:opacity target 1.0)))]
                      (>= alpha cutoff))
                    true)]
    (and mask-ok? alpha-ok?)))


(defn- clip-admitted?
  "Whether a hit point lies within a target's optional 2D `:clip-rect`."
  [target hit]
  (if-let [clip (:clip-rect target)]
    (let [[px py] (:point hit)]
      (rect-contains? clip [px py]))
    true))


(defn- exact-hit
  "The exact hit of a ray against one target honoring masks and clips, or nil."
  [ray target]
  (case (:kind target)
    :quad
    (when-let [h (quad-hit ray (:corners target) (:double-sided? target))]
      (when (and (clip-admitted? target h) (alpha-admitted? target h nil))
        h))

    :cylinder
    (when-let [h (cylinder-hit ray target)]
      (when (alpha-admitted? target h nil)
        h))

    :triangles
    (winner
      (keep-indexed
        (fn [i triangle]
          (when-let [h (triangle-hit ray triangle (:double-sided? target))]
            (let [h' (assoc h :triangle-index i)]
              (when (alpha-admitted? target h' i)
                h'))))
        (:triangles target)))

    nil))


(defn hit-test
  "The exact hits of a ray, one per target it meets. A target is

     {:kind :quad | :cylinder | :triangles
      :node-id n :occurrence o :instance i
      :effective-z z :precedence p
      :stratum :eye-pass | :compositor :layer/order o :submission-index s
      :double-sided? b :opacity 1 :bounds [[x y z] [x y z]]
      :alpha-mode :opaque | :mask | :blend :alpha-cutoff 0.5
      :triangle-alphas [[a0 a1 a2] ...] :alpha-fn f :mask-fn pred}

   with `:corners` for a quad, `:pose :radius-m :arc-rad :height-m` for a
   cylinder and `:triangles` for a mesh. An invisible target (`:opacity` 0
   or `:visible?` false) is not intersected; bounds are always tested before
   exact shapes, and masks/sidedness are honored per hit.

   Answers the hits, each carrying its target's occurrence, node ID,
   instance, effective-z/precedence and stratum with distance, and
   barycentrics (triangles) or panel coordinates (quads and cylinders)."
  [ray targets]
  (vec (for [target targets
             :when (and (not= 0 (:opacity target 1))
                        (not= 0.0 (:opacity target 1))
                        (not= false (:visible? target))
                        (or (nil? (:bounds target)) (bounds-hit ray (:bounds target))))
             :let [hit (exact-hit ray target)]
             :when hit]
         (merge (select-keys target [:node-id :occurrence :instance :effective-z
                                     :precedence :stratum :layer/order :submission-index])
                hit))))


(defn raycast
  "Ray against targets in stratum order (v11:275, v9:129).

   Answers `{:status :hit :hit h :stratum [node-id ...]}` for the first
   stratum with a hit and the hit that wins it, or `{:status :miss}`. A
   malformed ray is answered unchanged."
  [ray targets]
  (if-not (= :ok (:status ray))
    ray
    (let [hits (hit-test (:ray ray) targets)]
      (if-let [stratum (first (filter seq (strata hits)))]
        {:status :hit
         :hit (winner stratum)
         :stratum (mapv :node-id stratum)}
        {:status :miss}))))


(defn eye-ray
  "The admitted world-space ray of a view through a point of its image
   plane, in normalized device coordinates."
  [eye ndc-x ndc-y]
  (let [{:keys [origin direction]} (view/view-ray eye ndc-x ndc-y)]
    (ray origin direction)))


;; =============================================================================
;; Target builders from presented geometry and posed World meshes
;; =============================================================================


(defn posed-mesh-target
  "Build a `:triangles` raycast target from mesh vertices, triangle index
   triples (or a flat multiple-of-3 index vector), and optional morphs, skin,
   rig/pose and instance placement (v11:192, :275).

   Evaluates morphs before skinning and placement via `dao.postgraphics.geometry`,
   computes exact world-space AABB `:bounds`, and preserves occurrence,
   instance, sidedness, masking and stratum fields."
  [{:keys [node-id occurrence instance points indices morphs deltas rig pose skin
           placement double-sided? alpha-mode alpha-cutoff vertex-alphas alpha-fn
           mask-fn stratum precedence effective-z opacity]
    :or {stratum eye-pass opacity 1}}]
  (let [morphed (if (seq morphs)
                  (geometry/morph-points points morphs deltas)
                  points)
        skinned (if (and skin rig)
                  (geometry/skin-points morphed skin (geometry/joint-matrices rig pose))
                  morphed)
        placed (if placement
                 (geometry/place-points skinned
                                        (if (and (vector? placement) (= 16 (count placement))
                                                 (number? (first placement)))
                                          placement
                                          (geometry/transform-matrix placement nil)))
                 skinned)
        tri-indices (if (and (seq indices) (number? (first indices)))
                      (vec (partition 3 indices))
                      (vec indices))
        triangles (mapv (fn [[i0 i1 i2]]
                          [(nth placed i0) (nth placed i1) (nth placed i2)])
                        tri-indices)
        tri-alphas (when vertex-alphas
                     (mapv (fn [[i0 i1 i2]]
                             [(nth vertex-alphas i0)
                              (nth vertex-alphas i1)
                              (nth vertex-alphas i2)])
                           tri-indices))]
    (cond-> {:kind :triangles
             :node-id node-id
             :stratum stratum
             :double-sided? (boolean double-sided?)
             :opacity opacity
             :triangles triangles
             :bounds (triangles-bounds triangles)}
      occurrence (assoc :occurrence occurrence)
      (some? instance) (assoc :instance instance)
      (some? precedence) (assoc :precedence precedence)
      (some? effective-z) (assoc :effective-z effective-z)
      alpha-mode (assoc :alpha-mode alpha-mode)
      (some? alpha-cutoff) (assoc :alpha-cutoff alpha-cutoff)
      tri-alphas (assoc :triangle-alphas tri-alphas)
      alpha-fn (assoc :alpha-fn alpha-fn)
      mask-fn (assoc :mask-fn mask-fn))))


(defn panel-target
  "Build a raycast target from a `:scene/panel` node (cylinder or quad) and
   an optional observation layer entry `{:order o :submission-index s}`.

   When layer-entry is supplied the target enters the `:compositor` stratum
   at that layer order and submission index; otherwise it enters `:eye-pass`
   and participates in depth occlusion against 3D scene meshes."
  ([node-id panel-node]
   (panel-target node-id panel-node nil))
  ([node-id panel-node layer-entry]
   (let [stratum (if layer-entry :compositor eye-pass)
         pose (:pose panel-node)
         base (cond-> {:node-id node-id
                       :stratum stratum
                       :double-sided? (boolean (:double-sided? panel-node))
                       :opacity (:opacity panel-node 1)}
                (:occurrence panel-node) (assoc :occurrence (:occurrence panel-node))
                (some? (:effective-z panel-node)) (assoc :effective-z (:effective-z panel-node))
                (some? (:precedence panel-node)) (assoc :precedence (:precedence panel-node))
                layer-entry (assoc :layer/order (:order layer-entry)
                                   :submission-index (:submission-index layer-entry 0)))]
     (case (:shape panel-node)
       :cylinder
       (let [r (double (:radius-m panel-node))
             h (double (:height-m panel-node))
             [px py pz] (:position pose)
             ;; Conservative world-space AABB enclosing the posed cylinder.
             reach (m/msqrt (+ (* r r) (* (/ h 2.0) (/ h 2.0))))]
         (assoc base
                :kind :cylinder
                :pose pose
                :radius-m r
                :arc-rad (double (:arc-rad panel-node))
                :height-m h
                :bounds [[(- px reach) (- py reach) (- pz reach)]
                         [(+ px reach) (+ py reach) (+ pz reach)]]))

       :quad
       (let [corners (or (:quad3d panel-node) (:corners panel-node)
                         (let [[w h] (if-let [{:keys [width height]} (:local-size panel-node)]
                                       [width height] (:extent panel-node [1.0 1.0]))
                               hw (/ (double w) 2.0)
                               hh (/ (double h) 2.0)]
                           (mapv (fn [p] (m/pose-point pose p))
                                 [[(- hw) (- hh) 0.0]
                                  [hw (- hh) 0.0]
                                  [hw hh 0.0]
                                  [(- hw) hh 0.0]])))
             xs (map first corners)
             ys (map second corners)
             zs (map #(nth % 2) corners)]
         (assoc base
                :kind :quad
                :corners corners
                :bounds [[(apply min xs) (apply min ys) (apply min zs)]
                         [(apply max xs) (apply max ys) (apply max zs)]]))))))


(defn region-target
  "A region of presented geometry as a raycast target: its quad in the
   plane z = 0, in the eye pass, with its paint order as effective-z /
   precedence and its clipped bounds enforced."
  ([node-id region]
   (region-target node-id region nil))
  ([node-id region occurrence]
   (let [{:keys [x y width height]} (:bounds region)]
     (cond-> {:kind :quad
              :node-id node-id
              :effective-z (:paint-order region)
              :precedence (:paint-order region)
              :stratum eye-pass
              :double-sided? true
              :opacity (:opacity region)
              :corners (mapv (fn [[px py]] [px py 0.0]) (:quad region))
              :clip-rect (:bounds region)
              :bounds [[x y 0.0] [(+ x width) (+ y height) 0.0]]}
       occurrence (assoc :occurrence occurrence)))))


(defn geometry-targets
  "Every region of presented geometry as a raycast target."
  [geometry]
  (vec (for [[node-id group] (:regions geometry)
             region (:regions group)]
         (region-target node-id region))))


(defn- on-region?
  "Whether a point of the World's space lies on a region: inside its
   visible bounds and on its local rect through its inverse map (affine
   or projective homography)."
  [region point]
  (and (rect-contains? (:bounds region) point)
       (let [inv (or (:inverse region) (:homography region))]
         (or (nil? inv)
             (let [[lx ly lw lh] (or (:local region)
                                     [0 0 (get-in region [:local-size :width])
                                      (get-in region [:local-size :height])])]
               (rect-contains? {:x lx :y ly :width lw :height lh}
                               (geometry/local-point inv point)))))))


(defn pick
  "The region a point of the World's space lands on (v11:276): broad-phase
   bounds first, then the exact local shape, the topmost in paint order.
   nil when the point lands on none."
  [geometry point]
  (let [hits (for [[node-id group] (:regions geometry)
                   region (:regions group)
                   :when (on-region? region point)]
               {:node-id node-id :region region})]
    (when (seq hits)
      (reduce (fn [best hit]
                (if (> (get-in hit [:region :paint-order])
                       (get-in best [:region :paint-order]))
                  hit best))
              (first hits)
              (rest hits)))))


;; =============================================================================
;; Pinned World + Observation + Presentation Identity & Stale-Result Discard
;; =============================================================================


(def ^:private pin-keys
  "Identity keys pinned onto a spatial query result (v11:275)."
  [world/world-key :viewer :space :space-generation :sample-us
   :generation-id :frame-id :coordinate-space-id])


(defn- world-identity
  [w]
  (cond
    (nil? w) {}
    (map? w) (let [root (or (get w world/world-key) (:world w))]
               (if (some? root) {world/world-key root} {}))
    :else {world/world-key w}))


(defn- observation-identity
  [obs]
  (if (map? obs)
    (let [viewer (or (:viewer obs) (get obs view/viewer-key))]
      (cond-> (select-keys obs [:space :space-generation :sample-us])
        (some? viewer) (assoc :viewer viewer)))
    {}))


(defn- identity-of
  ([presentation]
   (if (map? presentation)
     (select-keys presentation pin-keys)
     {}))
  ([w obs presentation]
   (merge (world-identity w)
          (observation-identity obs)
          (identity-of presentation))))


(defn query
  "Raycast pinned to World, effective observation and presentation identity
   (v11:275).

   3-arity pins presentation (and any World/observation keys carried on it).
   5-arity pins World, effective observation and presentation explicitly.
   The returned map carries those pinned identity keys so a result computed
   for a superseded World, recentered observation or stale presentation is
   recognized and discarded with `result-valid?` / `discard-stale`."
  ([presentation ray targets]
   (merge (raycast ray targets) (identity-of presentation)))
  ([w obs presentation ray targets]
   (merge (raycast ray targets) (identity-of w obs presentation))))


(defn result-valid?
  "Whether a query result still matches the active pinned identity (World,
   effective observation and presentation)."
  ([active-presentation result]
   (and (map? result)
        (= (identity-of active-presentation) (identity-of result))))
  ([active-world active-observation active-presentation result]
   (and (map? result)
        (= (identity-of active-world active-observation active-presentation)
           (identity-of result)))))


(defn discard-stale
  "Returns result unchanged when it still matches the active pinned identity,
   or nil when it is stale and must be discarded (v11:275)."
  ([active-presentation result]
   (when (result-valid? active-presentation result)
     result))
  ([active-world active-observation active-presentation result]
   (when (result-valid? active-world active-observation active-presentation result)
     result)))
