(ns dao.gui.event.xr
  (:require [dao.gui.event.fault :as fault]
            [dao.gui.event.geom :as geom]
            [dao.gui.event.hit :as hit]
            [dao.gui.event.trace :as trace]
            [dao.postgraphics.math :as math]))


(def input-kinds #{:xr-pointer :xr-ray :xr-pose :xr-hand-pinch})


(defn valid-input?
  [{:keys [input/kind xr/session-epoch xr/frame-seq xr/source-id
           xr/tracking-state input-seq time-us phase ray grip-pose generation-id] :as value}]
  (and (contains? input-kinds kind)
       (every? integer? [session-epoch frame-seq input-seq time-us])
       (or (not (contains? value :generation-id))
           (integer? generation-id) (string? generation-id))
       (or (keyword? source-id) (string? source-id) (fault/finite-number? source-id))
       (contains? #{:tracked :inferred :lost} tracking-state)
       (contains? #{:hover :down :move :up :cancel} phase)
       (if (contains? value :ray)
         (and (hit/finite-vec? (:origin ray) 3)
              (hit/finite-vec? (:direction ray) 3)
              (<= (math/mabs (- (math/msqrt (math/dot3 (:direction ray) (:direction ray))) 1.0))
                  1e-4))
         (or (= :lost tracking-state)
             (and (= :xr-pose kind) (not (contains? #{:down :hover} phase)))))
       (or (not (contains? value :grip-pose)) (math/valid-pose? grip-pose))))


(defn- cross
  [[a b c] [x y z]]
  [(- (* b z) (* c y)) (- (* c x) (* a z)) (- (* a y) (* b x))])


(defn- scale
  [v t]
  (mapv #(* % t) v))


(defn spatial-region?
  [{:keys [quad3d xr/cylinder local-size]}]
  (and (or (nil? local-size)
           (let [size (if (map? local-size)
                        [(:width local-size) (:height local-size)]
                        local-size)]
             (and (hit/finite-vec? size 2) (every? #(<= 0 %) size))))
       (or (and (vector? quad3d) (= 4 (count quad3d))
                (every? #(hit/finite-vec? % 3) quad3d))
           (and (math/valid-pose? (:pose cylinder))
                (every? #(and (fault/finite-number? %) (pos? %))
                        ((juxt :radius-m :width-m :height-m) cylinder))))))


(defn- quad-intersection
  [{:keys [quad3d region/double-sided? op/meta]}
   {:keys [origin direction]}]
  (when (and (vector? quad3d) (= 4 (count quad3d))
             (every? #(hit/finite-vec? % 3) quad3d))
    (let [[corner right _ upper] quad3d
          a (math/vec3-sub right corner)
          b (math/vec3-sub upper corner)
          normal (cross a b)
          length (math/msqrt (math/dot3 normal normal))]
      (when (pos? length)
        (let [n (scale normal (/ 1.0 length))
              d (math/dot3 direction n)]
          (when (or (< d -1e-6)
                    (and (or double-sided? (:region/double-sided? meta)) (> d 1e-6)))
            (let [t (/ (math/dot3 (math/vec3-sub corner origin) n) d)
                  p (math/vec3-sub (math/vec3-add origin (scale direction t)) corner)]
              [t (/ (math/dot3 (cross p b) n) length)
               (/ (math/dot3 (cross a p) n) length)])))))))


(defn- cylinder-intersection
  [{:keys [pose radius-m width-m height-m]}
   {:keys [origin direction]}]
  (let [[x y z w] (:orientation pose)
        inverse {:position [0 0 0] :orientation [(- x) (- y) (- z) w]}
        [ox oy oz] (math/pose-point inverse (math/vec3-sub origin (:position pose)))
        [dx dy dz] (math/pose-point inverse direction)
        a (+ (* dx dx) (* dz dz))
        b (+ (* ox dx) (* oz dz))
        c (- (+ (* ox ox) (* oz oz)) (* radius-m radius-m))
        discriminant (- (* b b) (* a c))]
    ;; The larger root is the outward crossing, visible from the inner face.
    (when (and (pos? a) (pos? discriminant))
      (let [t (/ (+ (- b) (math/msqrt discriminant)) a)
            theta (geom/atan2 (+ ox (* t dx)) (- (+ oz (* t dz))))
            angle (/ width-m radius-m)
            y (+ oy (* t dy))]
        [t (+ 0.5 (/ theta angle)) (+ 0.5 (/ y height-m))]))))


(defn intersect
  "Resolve a ray against a presented region. Captured contacts can move
  beyond the panel's extents while still projecting onto its surface."
  [region ray captured?]
  (when (spatial-region? region)
    (when-let [[t u v] (if-let [cylinder (:xr/cylinder region)]
                         (when (spatial-region? {:xr/cylinder cylinder})
                           (cylinder-intersection cylinder ray))
                         (quad-intersection region ray))]
      (when (and (every? fault/finite-number? [t u v]) (pos? t)
                 (or captured? (and (<= 0.0 u 1.0) (<= 0.0 v 1.0))))
        (let [size (or (:local-size region) (:bounds region))
              [width height] (if (map? size) [(:width size) (:height size)] size)]
          {:region region
           :local {:x (* u (or width 1.0)) :y (* v (or height 1.0))}
           :hit/distance-m (trace/round-1e-6 t)})))))


(defn raycast
  [regions ray]
  (first
    (sort-by (fn [{:keys [region hit/distance-m]}]
               (let [{:keys [xr/layer? layer/order layer/submission-index
                             effective-z op/precedence op/meta node-id paint-order]} region]
                 [(if layer? 0 1)
                  (if layer? (- (or order 0)) 0)
                  (if layer? (- (or submission-index 0)) 0)
                  distance-m
                  (- (or effective-z (:effective-z meta) precedence (:op/precedence meta) paint-order 0))
                  (pr-str node-id)]))
             trace/edn-compare
             (keep #(intersect % ray false) regions))))
