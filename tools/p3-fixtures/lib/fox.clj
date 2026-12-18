(ns tools.p3-fixtures.fox
  "The synthesized fox: skeleton, skinned mesh, morph targets, textures and
   two animation clips, with the CPU reference that evaluates them.

   Nothing is downloaded. Every vertex, key and texel follows from the tables
   below, so two runs give the same bytes. The scene is right-handed, +Y up,
   forward -Z, in metres. Every number that enters a binary buffer is rounded
   once to binary32 here, and the reference evaluates exactly those rounded
   values: the golden outputs are computed from the bytes a consumer reads."
  (:require [yang.postgraphics.wgpu.scene :as scene]))


(def ^:private f32 tools.p3-fixtures.binw/f32)


(def anim-hz
  "The animation clock. With 16 ticks a second a key at every other tick is
   0.125 s apart, exactly representable in binary32."
  16)


;; ---------------------------------------------------------------------------
;; Small vector, quaternion and matrix algebra (doubles)
;; ---------------------------------------------------------------------------

(defn v+
  [a b]
  (mapv + a b))


(defn v-
  [a b]
  (mapv - a b))


(defn vscale
  [a s]
  (mapv (fn [x] (* x s)) a))


(defn vdivide
  [a b]
  (mapv / a b))


(defn dot
  [a b]
  (reduce + (map * a b)))


(defn cross
  [[ax ay az] [bx by bz]]
  [(- (* ay bz) (* az by)) (- (* az bx) (* ax bz)) (- (* ax by) (* ay bx))])


(defn length
  [a]
  (Math/sqrt (dot a a)))


(defn unit
  [a]
  (let [n (length a)]
    (if (zero? n) a (vscale a (/ 1.0 n)))))


(defn clamp
  [x lo hi]
  (max lo (min hi x)))


(defn round32
  "x, a number or a vector of them, rounded once to binary32."
  [x]
  (if (number? x) (f32 x) (mapv f32 x)))


(defn vlerp
  [a b t]
  (mapv (fn [x y] (+ (* (- 1.0 t) x) (* t y))) a b))


(def q-identity
  [0.0 0.0 0.0 1.0])


(defn q-mul
  "[x y z w] of q1 * q2."
  [[x1 y1 z1 w1] [x2 y2 z2 w2]]
  [(- (+ (* w1 x2) (* x1 w2) (* y1 z2)) (* z1 y2))
   (+ (- (* w1 y2) (* x1 z2)) (* y1 w2) (* z1 x2))
   (+ (- (+ (* w1 z2) (* x1 y2)) (* y1 x2)) (* z1 w2))
   (- (- (- (* w1 w2) (* x1 x2)) (* y1 y2)) (* z1 z2))])


(defn q-axis-angle
  "The unit quaternion of a rotation of degrees about axis."
  [axis degrees]
  (let [half (/ (Math/toRadians degrees) 2.0)
        s (Math/sin half)]
    [(* (axis 0) s) (* (axis 1) s) (* (axis 2) s) (Math/cos half)]))


(defn rotation
  "[x y z] degrees about the model axes, as Rz * Ry * Rx."
  [[x y z]]
  (q-mul (q-axis-angle [0.0 0.0 1.0] z)
         (q-mul (q-axis-angle [0.0 1.0 0.0] y) (q-axis-angle [1.0 0.0 0.0] x))))


(defn q-conjugate
  [[x y z w]]
  [(- x) (- y) (- z) w])


(defn q-rotate
  "q * v * q*, with v a three-vector."
  [[qx qy qz qw] [vx vy vz]]
  (let [tx (* 2.0 (- (* qy vz) (* qz vy)))
        ty (* 2.0 (- (* qz vx) (* qx vz)))
        tz (* 2.0 (- (* qx vy) (* qy vx)))]
    [(+ vx (* qw tx) (- (* qy tz) (* qz ty)))
     (+ vy (* qw ty) (- (* qz tx) (* qx tz)))
     (+ vz (* qw tz) (- (* qx ty) (* qy tx)))]))


(defn q->mat4
  "The column-major 16-vector of the rotation of unit quaternion q."
  [[qx qy qz qw]]
  [(- 1.0 (* 2.0 (+ (* qy qy) (* qz qz)))) (* 2.0 (+ (* qx qy) (* qz qw)))
   (* 2.0 (- (* qx qz) (* qy qw))) 0.0
   (* 2.0 (- (* qx qy) (* qz qw))) (- 1.0 (* 2.0 (+ (* qx qx) (* qz qz))))
   (* 2.0 (+ (* qy qz) (* qx qw))) 0.0
   (* 2.0 (+ (* qx qz) (* qy qw))) (* 2.0 (- (* qy qz) (* qx qw)))
   (- 1.0 (* 2.0 (+ (* qx qx) (* qy qy)))) 0.0
   0.0 0.0 0.0 1.0])


(defn m4-trs
  "T * R * S as a column-major 16-vector."
  [[tx ty tz] q [sx sy sz]]
  (let [r (q->mat4 q)]
    [(* sx (r 0)) (* sx (r 1)) (* sx (r 2)) 0.0
     (* sy (r 4)) (* sy (r 5)) (* sy (r 6)) 0.0
     (* sz (r 8)) (* sz (r 9)) (* sz (r 10)) 0.0
     tx ty tz 1.0]))


(defn m4-point
  "m applied to the point [x y z]."
  [m [x y z]]
  [(+ (* x (m 0)) (* y (m 4)) (* z (m 8)) (m 12))
   (+ (* x (m 1)) (* y (m 5)) (* z (m 9)) (m 13))
   (+ (* x (m 2)) (* y (m 6)) (* z (m 10)) (m 14))])


(defn m4-normal
  "The direction a normal transforms by: the inverse transpose of the upper
   left 3x3 of m applied to n, as the cofactor matrix times n over the
   determinant. Refuses a singular matrix."
  [m [nx ny nz]]
  (let [a (m 0) b (m 4) c (m 8)
        d (m 1) e (m 5) f (m 9)
        g (m 2) h (m 6) i (m 10)
        c00 (- (* e i) (* f h))
        c01 (- (* f g) (* d i))
        c02 (- (* d h) (* e g))
        c10 (- (* c h) (* b i))
        c11 (- (* a i) (* c g))
        c12 (- (* b g) (* a h))
        c20 (- (* b f) (* c e))
        c21 (- (* c d) (* a f))
        c22 (- (* a e) (* b d))
        det (+ (* a c00) (* b c01) (* c c02))]
    (when (< (Math/abs det) 1.0e-12)
      (throw (ex-info "singular joint matrix: no normal transform" {:det det})))
    (vscale [(+ (* c00 nx) (* c01 ny) (* c02 nz))
             (+ (* c10 nx) (* c11 ny) (* c12 nz))
             (+ (* c20 nx) (* c21 ny) (* c22 nz))]
            (/ 1.0 det))))


;; ---------------------------------------------------------------------------
;; Skeleton
;; ---------------------------------------------------------------------------

(def joint-spec
  "[joint parent position] of the bind pose, every parent before its
   children. The order is the order of skin.joints."
  [[:root nil [0.0 0.0 0.0]]
   [:hips :root [0.0 0.30 0.24]]
   [:spine :hips [0.0 0.312 0.06]]
   [:chest :spine [0.0 0.336 -0.14]]
   [:neck :chest [0.0 0.395 -0.245]]
   [:head :neck [0.0 0.47 -0.37]]
   [:snout :head [0.0 0.45 -0.50]]
   [:ear-l :head [-0.042 0.515 -0.395]]
   [:ear-r :head [0.042 0.515 -0.395]]
   [:tail-1 :hips [0.0 0.335 0.33]]
   [:tail-2 :tail-1 [0.0 0.36 0.47]]
   [:tail-3 :tail-2 [0.0 0.34 0.60]]
   [:leg-fl-upper :chest [-0.085 0.30 -0.18]]
   [:leg-fl-lower :leg-fl-upper [-0.09 0.165 -0.165]]
   [:leg-fl-paw :leg-fl-lower [-0.09 0.045 -0.17]]
   [:leg-fr-upper :chest [0.085 0.30 -0.18]]
   [:leg-fr-lower :leg-fr-upper [0.09 0.165 -0.165]]
   [:leg-fr-paw :leg-fr-lower [0.09 0.045 -0.17]]
   [:leg-bl-upper :hips [-0.085 0.30 0.24]]
   [:leg-bl-lower :leg-bl-upper [-0.088 0.17 0.205]]
   [:leg-bl-paw :leg-bl-lower [-0.09 0.085 0.243]]
   [:leg-br-upper :hips [0.085 0.30 0.24]]
   [:leg-br-lower :leg-br-upper [0.088 0.17 0.205]]
   [:leg-br-paw :leg-br-lower [0.09 0.085 0.243]]])


(def bind-rotation
  "Global bind rotations that differ from the identity, in degrees about the
   model axes. Every other joint has the identity."
  {:ear-l [4.0 0.0 16.0]
   :ear-r [4.0 0.0 -16.0]})


(def bind-scale
  "Local bind scale factors. A child inherits its parent's global scale, so
   the skull and what hangs from it are 8% wider and 6% flatter, and the tail
   thickens along its length."
  {:head [1.08 0.94 1.0]
   :tail-1 [1.0 1.1 1.0]
   :tail-2 [1.0 1.09 1.0]
   :tail-3 [1.0 1.08 1.0]})


(def leaf-tip
  "Where the bone of a joint without children ends, as an offset from the
   joint in the bind pose."
  {:snout [0.0 -0.03 -0.13]
   :ear-l [-0.026 0.121 -0.007]
   :ear-r [0.026 0.121 -0.007]
   :tail-3 [0.0 -0.07 0.19]
   :leg-fl-paw [0.0 -0.03 -0.095]
   :leg-fr-paw [0.0 -0.03 -0.095]
   :leg-bl-paw [0.0 -0.07 -0.09]
   :leg-br-paw [0.0 -0.07 -0.09]})


(defn rest-pose
  "The local TRS of every joint in the bind pose."
  [rig]
  (into {}
        (map (fn [j]
               (let [{:keys [local-t local-r local-s]} (get-in rig [:joints j])]
                 [j {:translation local-t :rotation local-r :scale local-s}])))
        (:order rig)))


(defn globals
  "{joint model matrix}: the column-major 16-vectors the local TRS of pose
   compose to in parent order."
  [rig pose]
  (reduce (fn [acc j]
            (let [parent (get-in rig [:joints j :parent])
                  {:keys [translation rotation scale]} (pose j)
                  local (m4-trs translation rotation scale)]
              (assoc acc j (if parent (scene/mat4-mul (acc parent) local) local))))
          {}
          (:order rig)))


(defn build-rig
  "The rig: the ordered joints, their index, their bind-pose records (model
   position, local TRS) and the bone segment of each joint."
  []
  (let [placed (into {}
                     (map (fn [[joint _ position]] [joint (round32 position)]))
                     joint-spec)
        joints (reduce (fn [acc [joint parent _]]
                         (let [prior (when parent (get acc parent))
                               gp (if prior (:position prior) [0.0 0.0 0.0])
                               gr (if prior (:rotation prior) q-identity)
                               gs (if prior (:scale prior) [1.0 1.0 1.0])
                               factor (get bind-scale joint [1.0 1.0 1.0])
                               q (if-let [degrees (bind-rotation joint)]
                                   (rotation degrees)
                                   q-identity)
                               local-t (vdivide (q-rotate (q-conjugate gr) (v- (placed joint) gp))
                                                gs)]
                           (assoc acc joint
                                  {:joint joint :parent parent
                                   :rotation q :scale (mapv * gs factor)
                                   :position (placed joint)
                                   :local-t (round32 local-t)
                                   :local-r (round32 q)
                                   :local-s (round32 factor)})))
                       {}
                       joint-spec)
        order (mapv first joint-spec)
        first-child (fn [joint]
                      (->> joint-spec
                           (filter #(= joint (second %)))
                           (map first)
                           first))
        bones (into {}
                    (map (fn [j]
                           (let [position (:position (joints j))
                                 child (first-child j)]
                             [j [position
                                 (if child
                                   (:position (joints child))
                                   (round32 (v+ position (leaf-tip j))))]]))
                         order))
        rig {:order order
             :index (into {} (map-indexed (fn [i j] [j i]) order))
             :joints joints
             :bones bones}
        placed (globals rig (rest-pose rig))]
    (doseq [j order]
      (when (> (length (v- (m4-point (placed j) [0.0 0.0 0.0]) (:position (joints j))))
               1.0e-6)
        (throw (ex-info "local TRS does not place the joint at its bind position"
                        {:joint j}))))
    rig))


;; ---------------------------------------------------------------------------
;; Surfaces of revolution
;; ---------------------------------------------------------------------------

(defn- station-frame
  "The [tangent u v] frame at station k, with u x v = tangent. A station may
   name its own reference direction for u through :ref."
  [stations k]
  (let [m (count stations)
        c (fn [i] (:c (stations i)))
        t (unit (if (zero? k)
                  (v- (c 1) (c 0))
                  (if (= k (dec m))
                    (v- (c k) (c (dec k)))
                    (v- (c (inc k)) (c (dec k))))))
        ref (or (:ref (stations k))
                (if (> (Math/abs (nth t 1)) 0.9) [0.0 0.0 1.0] [0.0 1.0 0.0]))
        w (cross ref t)]
    (when (< (length w) 1.0e-9)
      (throw (ex-info "station reference is parallel to its tangent" {:station k})))
    (let [u (unit w)]
      [t u (cross t u)])))


(defn tube
  "A ring-built tube along a path. opts:

     :stations  [{:c [x y z] :rx r :ry r (:ref [x y z])}], first to last
     :radial    radial segments; a ring has n + 1 vertices, the last repeating
                the first at u = 1 so the texture seam has its own vertices
     :v-scale   texture rows per metre of path
     :cap?      [start end]: whether each end gets a flat cap

   Answers {:vertices [{:p :uv :t :b :station :hint}] :indices}. Triangles
   wind counter-clockwise seen from outside."
  [{:keys [stations radial v-scale cap?]}]
  (let [m (count stations)
        _ (when (< m 2)
            (throw (ex-info "a tube needs two stations at least" {:stations m})))
        ring (inc radial)
        frames (mapv (fn [k] (station-frame stations k)) (range m))
        _ (doseq [k (range (dec m))]
            (when-not (pos? (dot ((frames k) 1) ((frames (inc k)) 1)))
              (throw (ex-info "tube frame turns between stations" {:station k}))))
        along (reductions (fn [acc k]
                            (+ acc (length (v- (:c (stations (inc k))) (:c (stations k))))))
                          0.0
                          (range (dec m)))
        rows (mapv (fn [k]
                     (let [{:keys [c rx ry]} (stations k)
                           [_ u v] (frames k)
                           v-at (* v-scale (nth along k))]
                       (mapv (fn [i]
                               (let [a (* 2.0 Math/PI (/ i radial))
                                     ca (Math/cos a)
                                     sa (Math/sin a)]
                                 {:p (round32 (v+ c (v+ (vscale u (* rx ca))
                                                        (vscale v (* ry sa)))))
                                  :uv (round32 [(/ i radial) v-at])
                                  :t (v+ (vscale u (* rx (- sa))) (vscale v (* ry ca)))
                                  :b ((frames k) 0)
                                  :station k}))
                             (range ring))))
                   (range m))
        at (fn [k i] (+ (* k ring) i))
        grid (vec (apply concat rows))
        sides (vec (mapcat (fn [[k i]]
                             (let [a (at k i)
                                   b (at k (inc i))
                                   c (at (inc k) (inc i))
                                   d (at (inc k) i)]
                               [a b c a c d]))
                           (for [k (range (dec m)) i (range radial)] [k i])))
        last-k (dec m)
        start (count grid)
        end (inc start)
        [start? end?] cap?
        vertices (vec (concat grid
                              (when start?
                                [{:p (round32 (:c (stations 0)))
                                  :uv (round32 [0.5 (* v-scale (first along))])
                                  :t ((frames 0) 1) :b ((frames 0) 0) :station 0
                                  :hint (vscale ((frames 0) 0) -1.0)}])
                              (when end?
                                [{:p (round32 (:c (stations last-k)))
                                  :uv (round32 [0.5 (* v-scale (nth along last-k))])
                                  :t ((frames last-k) 1) :b ((frames last-k) 0)
                                  :station last-k :hint ((frames last-k) 0)}])))
        caps (vec (concat (when start?
                            (mapcat (fn [i] [start (at 0 (inc i)) (at 0 i)])
                                    (range radial)))
                          (when end?
                            (mapcat (fn [i] [end (at last-k i) (at last-k (inc i))])
                                    (range radial)))))]
    {:vertices vertices :indices (vec (concat sides caps))
     :winding-check
     (do
       ;; every side triangle faces away from the path between its two
       ;; stations, and every cap faces along the path
       (doseq [k (range (dec m))
               :let [from (:c (stations k))
                     along (v- (:c (stations (inc k))) from)
                     off-axis (fn [point]
                                (v- (v- point from)
                                    (vscale along (/ (dot (v- point from) along)
                                                     (dot along along)))))]
               i (range radial)
               :let [a (:p (vertices (at k i)))
                     b (:p (vertices (at k (inc i))))
                     c (:p (vertices (at (inc k) (inc i))))
                     d (:p (vertices (at (inc k) i)))]]
         (doseq [[p q r] [[a b c] [a c d]]
                 :let [face (cross (v- q p) (v- r p))]]
           (when-not (pos? (dot face (off-axis p)))
             (throw (ex-info "tube triangle winds inward" {:station k :slot i})))))
       (when start?
         (when-not (neg? (dot (cross (v- (:p (vertices (at 0 1))) (:p (vertices start)))
                                     (v- (:p (vertices (at 0 0))) (:p (vertices start))))
                              ((frames 0) 0)))
           (throw (ex-info "start cap faces along the path"))))
       (when end?
         (when-not (pos? (dot (cross (v- (:p (vertices (at last-k 0))) (:p (vertices end)))
                                     (v- (:p (vertices (at last-k 1))) (:p (vertices end))))
                              ((frames last-k) 0)))
           (throw (ex-info "end cap faces against the path"))))
       nil)}))


(defn sphere-stations
  "Stations of an ellipsoid centred at centre with half axes [rx ry rz],
   from its bottom to its top, for a tube along +Y."
  [centre [rx ry rz] rings]
  (vec (for [k (range 1 rings)]
         (let [phi (- (* Math/PI (/ k rings)) (/ Math/PI 2.0))
               s (Math/sin phi)
               c (Math/cos phi)]
           {:c (v+ centre [0.0 (* ry s) 0.0]) :rx (* rx c) :ry (* rz c)}))))


(defn ring-stations
  "Stations around a circle of radius centred at centre, perpendicular to
   axis, closing on itself, for a tube of radius tube-radius."
  [centre axis radius tube-radius segments]
  (let [axis (unit axis)
        seed (if (> (Math/abs (nth axis 0)) 0.9) [0.0 1.0 0.0] [1.0 0.0 0.0])
        a (unit (v- seed (vscale axis (dot seed axis))))
        b (cross axis a)]
    (vec (for [k (range (inc segments))]
           (let [theta (* 2.0 Math/PI (/ k segments))]
             {:c (v+ centre (v+ (vscale a (* radius (Math/cos theta)))
                                (vscale b (* radius (Math/sin theta)))))
              :rx tube-radius :ry tube-radius :ref axis})))))


(defn surface
  "Several tubes as one indexed surface with smooth normals. Vertices that
   share a position share a normal, so a texture seam or a cap rim does not
   crease. Answers {:vertices [{:p :normal :uv :t :b :station}] :indices}."
  [tubes]
  (let [built (mapv tube tubes)
        vertices (vec (mapcat :vertices built))
        offsets (reductions + 0 (map #(count (:vertices %)) built))
        indices (vec (mapcat (fn [piece offset] (map #(+ offset %) (:indices piece)))
                             built
                             offsets))
        key (fn [p] (mapv (fn [x] (Math/round (* x 1.0e6))) p))
        sums (reduce (fn [acc triangle]
                       (let [[ia ib ic] triangle
                             face (cross (v- (:p (vertices ib)) (:p (vertices ia)))
                                         (v- (:p (vertices ic)) (:p (vertices ia))))]
                         (reduce (fn [a i]
                                   (let [k (key (:p (vertices i)))]
                                     (assoc a k (if-let [s (a k)] (v+ s face) face))))
                                 acc
                                 triangle)))
                     {}
                     (partition 3 indices))]
    {:vertices (mapv (fn [{:keys [p uv t b station hint]}]
                       {:p p
                        :normal (unit (or (sums (key p)) hint [0.0 1.0 0.0]))
                        :uv uv :t t :b b :station station})
                     vertices)
     :indices indices}))


(defn segment-distance
  "The distance from p to the segment [a b]."
  [p a b]
  (let [ab (v- b a)
        d (dot ab ab)]
    (if (zero? d)
      (length (v- p a))
      (let [t (clamp (/ (dot (v- p a) ab) d) 0.0 1.0)]
        (length (v- p (v+ a (vscale ab t))))))))


(defn influence
  "The skin influences of p among bone-joints: the four whose bone segment
   is nearest, each weighted by the inverse fourth power of its distance,
   largest first and summing to one, padded with joint 0 at weight 0 to four
   entries. Answers [joint-indices weights]."
  [rig bone-joints p]
  (let [raw (map (fn [joint]
                   (let [[a b] (get-in rig [:bones joint])]
                     [joint (/ 1.0 (+ (Math/pow (segment-distance p a b) 4.0)
                                      1.0e-8))]))
                 bone-joints)
        top (->> raw
                 (sort-by (fn [[_ w]] (- w)))
                 (take 4))
        total (reduce + (map second top))
        pairs (map (fn [[joint w]] [(get-in rig [:index joint]) (/ w total)]) top)
        pairs (take 4 (concat pairs (repeat [0 0.0])))]
    [(mapv first pairs) (round32 (mapv second pairs))]))


(defn bind-surface
  "A `surface` bound to the rig through the joints under :bones-of: every
   vertex gets its four skin influences and, when tangents? is true, a
   tangent and handedness for its texture coordinates."
  [rig surface tangents?]
  (update surface
          :vertices
          (fn [vertices]
            (mapv (fn [{:keys [p normal uv t b]}]
                    (let [[joints weights] (influence rig (:bones-of surface) p)
                          tangent (when tangents?
                                    (let [n normal
                                          t1 (unit (v- t (vscale n (dot n t))))
                                          b1 (unit (v- b (vscale n (dot n b))))
                                          w (if (pos? (dot (cross n t1) b1)) 1.0 -1.0)]
                                      (round32 [(t1 0) (t1 1) (t1 2) w])))]
                      {:position p :normal (round32 normal) :uv uv
                       :tangent tangent :joints joints :weights weights}))
                  vertices))))


(defn stitch
  "Several bound surfaces as one primitive's vertices and triangle indices."
  [pieces]
  (let [vertices (vec (mapcat :vertices pieces))
        offsets (reductions + 0 (map #(count (:vertices %)) pieces))
        indices (vec (mapcat (fn [piece offset] (map #(+ offset %) (:indices piece)))
                             pieces
                             offsets))]
    {:vertices vertices :indices indices}))


;; ---------------------------------------------------------------------------
;; The fox's parts
;; ---------------------------------------------------------------------------

(defn- st
  "[x y z rx ry] as a station."
  [[x y z rx ry]]
  {:c [x y z] :rx rx :ry ry})


(defn- mirrored
  "stations with every x multiplied by side."
  [side stations]
  (mapv (fn [{:keys [c rx ry]}]
          (let [[x y z] c]
            {:c [(* side x) y z] :rx rx :ry ry}))
        stations))


(def torso
  (mapv st
        [[0.0 0.300 0.345 0.030 0.030]
         [0.0 0.300 0.320 0.070 0.072]
         [0.0 0.303 0.285 0.092 0.094]
         [0.0 0.307 0.235 0.103 0.106]
         [0.0 0.312 0.170 0.104 0.105]
         [0.0 0.317 0.100 0.100 0.101]
         [0.0 0.322 0.030 0.096 0.097]
         [0.0 0.327 -0.045 0.099 0.102]
         [0.0 0.332 -0.120 0.105 0.110]
         [0.0 0.336 -0.185 0.100 0.104]
         [0.0 0.340 -0.240 0.075 0.080]
         [0.0 0.345 -0.285 0.040 0.042]]))


(def neck
  (mapv st
        [[0.0 0.385 -0.255 0.056 0.056]
         [0.0 0.415 -0.285 0.053 0.053]
         [0.0 0.445 -0.320 0.049 0.049]
         [0.0 0.472 -0.355 0.047 0.047]]))


(def head
  (mapv st
        [[0.0 0.470 -0.350 0.030 0.032]
         [0.0 0.472 -0.372 0.060 0.062]
         [0.0 0.472 -0.400 0.068 0.070]
         [0.0 0.468 -0.430 0.062 0.064]
         [0.0 0.458 -0.460 0.050 0.052]
         [0.0 0.446 -0.487 0.036 0.038]
         [0.0 0.440 -0.505 0.028 0.029]]))


(def snout
  (mapv st
        [[0.0 0.441 -0.500 0.027 0.028]
         [0.0 0.436 -0.530 0.024 0.025]
         [0.0 0.430 -0.560 0.020 0.021]
         [0.0 0.424 -0.590 0.015 0.016]
         [0.0 0.418 -0.615 0.011 0.012]]))


(def ear
  (mapv st
        [[0.040 0.508 -0.392 0.026 0.010]
         [0.046 0.545 -0.392 0.026 0.009]
         [0.055 0.585 -0.394 0.019 0.007]
         [0.063 0.618 -0.397 0.010 0.005]
         [0.068 0.636 -0.399 0.003 0.002]]))


(def tail
  (mapv st
        [[0.0 0.338 0.335 0.034 0.034]
         [0.0 0.352 0.380 0.046 0.047]
         [0.0 0.366 0.432 0.055 0.058]
         [0.0 0.372 0.487 0.060 0.064]
         [0.0 0.368 0.542 0.060 0.064]
         [0.0 0.354 0.594 0.056 0.059]
         [0.0 0.334 0.643 0.049 0.051]
         [0.0 0.312 0.686 0.040 0.042]
         [0.0 0.292 0.722 0.030 0.031]
         [0.0 0.276 0.750 0.019 0.020]
         [0.0 0.266 0.768 0.008 0.008]]))


(def front-leg
  (mapv st
        [[0.082 0.330 -0.180 0.042 0.044]
         [0.086 0.270 -0.178 0.038 0.040]
         [0.089 0.210 -0.172 0.030 0.032]
         [0.090 0.150 -0.166 0.023 0.025]
         [0.090 0.100 -0.168 0.019 0.021]
         [0.090 0.050 -0.170 0.017 0.019]
         [0.090 0.022 -0.172 0.018 0.019]]))


(def front-paw
  (mapv st
        [[0.090 0.024 -0.168 0.019 0.022]
         [0.090 0.019 -0.205 0.021 0.020]
         [0.090 0.016 -0.240 0.018 0.016]
         [0.090 0.014 -0.262 0.010 0.010]]))


(def back-leg
  (mapv st
        [[0.082 0.330 0.245 0.046 0.048]
         [0.086 0.270 0.235 0.044 0.047]
         [0.088 0.210 0.215 0.036 0.039]
         [0.088 0.160 0.205 0.027 0.029]
         [0.089 0.115 0.222 0.021 0.023]
         [0.090 0.075 0.242 0.018 0.020]
         [0.090 0.035 0.240 0.016 0.018]
         [0.090 0.018 0.238 0.017 0.018]]))


(def back-paw
  (mapv st
        [[0.090 0.024 0.234 0.018 0.020]
         [0.090 0.019 0.198 0.020 0.019]
         [0.090 0.016 0.163 0.017 0.015]
         [0.090 0.014 0.141 0.010 0.010]]))


(def legs
  "[side upper lower paw torso-joint front?] of the four legs."
  [[-1 :leg-fl-upper :leg-fl-lower :leg-fl-paw :chest true]
   [1 :leg-fr-upper :leg-fr-lower :leg-fr-paw :chest true]
   [-1 :leg-bl-upper :leg-bl-lower :leg-bl-paw :hips false]
   [1 :leg-br-upper :leg-br-lower :leg-br-paw :hips false]])


(def eye-centre
  {:left [-0.036 0.487 -0.462]
   :right [0.036 0.487 -0.462]})


(def eye-radius
  [0.0125 0.0125 0.0115])


(def ear-inner-centre
  {:left [-0.050 0.552 -0.384]
   :right [0.050 0.552 -0.384]})


(def charm-centre
  [0.0 0.372 -0.305])


(def neck-axis
  "The unit direction the neck points along."
  (unit [0.0 0.075 -0.125]))


(def collar-centre
  [0.0 0.4175 -0.2825])


(def morph-id
  "The one morph target of each primitive."
  {:body :ear-flick
   :eyes :blink
   :collar :slack
   :charm :stretch
   :ear-inner :widen})


(defn- part
  "One bound surface of a primitive."
  [rig stations radial bone-joints tangents?]
  (bind-surface rig
                (-> (surface [{:stations stations
                               :radial radial
                               :v-scale 4.0
                               :cap? [true true]}])
                    (assoc :bones-of bone-joints))
                tangents?))


(defn- heat
  "The simulated temperature the collar binds to its emissive closure."
  [uv]
  (f32 (+ 0.5 (* 0.5 (Math/cos (* 2.0 Math/PI (nth uv 0)))))))


(defn- smooth
  "1 at and below lo, 0 at and above hi, smooth between."
  [x lo hi]
  (let [t (clamp (/ (- x lo) (- hi lo)) 0.0 1.0)]
    (- 1.0 (* t t (- 3.0 (* 2.0 t))))))


(defn- ear-flick
  "The ear-twitch delta of a body vertex: both ears fold back by degrees
   about their bases, with a smooth falloff onto the skull."
  [rig degrees p]
  (reduce (fn [delta joint]
            (let [pivot (v+ (get-in rig [:joints joint :position]) [0.0 0.04 0.0])
                  k (* (smooth (length (v- p pivot)) 0.085 0.165))
                  moved (v+ pivot (q-rotate (q-axis-angle [1.0 0.0 0.0] (* degrees k))
                                            (v- p pivot)))]
              (v+ delta (v- moved p))))
          [0.0 0.0 0.0]
          [:ear-l :ear-r]))


(defn- blink
  "The eye-closing delta of an eyes vertex: the lid shuts across the middle
   of the eye and not at its outer rim."
  [p]
  (let [c (eye-centre (if (neg? (nth p 0)) :left :right))
        k (- 1.0 (/ (Math/abs (- (nth p 0) (nth c 0))) (eye-radius 0)))]
    [0.0 (* (- (nth c 1) (nth p 1)) k) 0.0]))


(defn- slack
  "The slack delta of a collar vertex: the band swells off the neck axis."
  [p]
  (let [ap (v- p collar-centre)
        foot (v+ collar-centre (vscale neck-axis (dot ap neck-axis)))]
    (vscale (v- p foot) 0.15)))


(defn- stretch
  "The stretch delta of a charm vertex: the bead hangs lower."
  [p]
  (mapv * (v- p (v+ charm-centre [0.0 0.016 0.0])) [0.0 0.3 0.0]))


(defn- widen
  "The widening delta of an ear-inner vertex."
  [rig p]
  (let [joint (if (neg? (nth p 0)) :ear-l :ear-r)]
    (mapv * (v- p (get-in rig [:joints joint :position])) [0.3 0.1 0.3])))


(defn morph-target
  "The one morph target of a primitive: a position delta for every vertex, in
   vertex order."
  [rig primitive-id vertices]
  (mapv (fn [{:keys [position]}]
          {:position
           (round32 (case (morph-id primitive-id)
                      :ear-flick (ear-flick rig 30.0 position)
                      :blink (blink position)
                      :slack (slack position)
                      :stretch (stretch position)
                      :widen (widen rig position)))})
        vertices))


(defn primitive-body
  "Torso, neck, head, snout, ears, tail and the four legs, each part bound to
   its own bones."
  [rig]
  (stitch
    (concat
      [(part rig torso 20 [:hips :spine :chest :neck] true)
       (part rig neck 14 [:chest :neck :head] true)
       (part rig head 16 [:neck :head :snout] true)
       (part rig snout 12 [:head :snout] true)
       (part rig (mirrored -1 ear) 8 [:head :ear-l] true)
       (part rig (mirrored 1 ear) 8 [:head :ear-r] true)
       (part rig tail 14 [:hips :tail-1 :tail-2 :tail-3] true)]
      (for [[side upper lower paw torso-joint front?] legs]
        (part rig (mirrored side (if front? front-leg back-leg)) 10 [torso-joint upper lower paw] true))
      (for [[side _ lower paw _ front?] legs]
        (part rig (mirrored side (if front? front-paw back-paw)) 10 [lower paw] true)))))


(defn primitive-eyes
  [rig]
  (stitch (for [side [:left :right]]
            (part rig (sphere-stations (eye-centre side) eye-radius 6) 10 [:head] false))))


(defn primitive-ear-inner
  [rig]
  (stitch (for [side [:left :right]]
            (part rig (sphere-stations (ear-inner-centre side) [0.014 0.024 0.005] 5)
                  8
                  [:head (if (= :left side) :ear-l :ear-r)]
                  false))))


(defn primitive-collar
  [rig]
  (bind-surface rig
                (-> (surface [{:stations (ring-stations collar-centre neck-axis 0.060 0.011 20)
                               :radial 8
                               :v-scale 4.0
                               :cap? [false false]}])
                    (assoc :bones-of [:chest :neck]))
                false))


(defn primitive-charm
  [rig]
  (part rig (sphere-stations charm-centre [0.016 0.018 0.016] 6) 10 [:neck :chest] false))


(def primitive-order
  "The primitives of the fox, and what each one's vertices carry."
  [{:id :body :name "FoxBody" :build primitive-body :material :fur
    :tangents? true :uv? true :heat? false}
   {:id :eyes :name "FoxEyes" :build primitive-eyes :material :eye
    :tangents? false :uv? false :heat? false}
   {:id :collar :name "FoxCollar" :build primitive-collar :material :collar
    :tangents? false :uv? false :heat? true}
   {:id :charm :name "FoxCharm" :build primitive-charm :material :charm
    :tangents? false :uv? false :heat? false}
   {:id :ear-inner :name "FoxEarInner" :build primitive-ear-inner :material :ear-inner
    :tangents? false :uv? true :heat? false}])


;; ---------------------------------------------------------------------------
;; Textures
;; ---------------------------------------------------------------------------

(def ^:private mix-gamma
  (.longValue 0x9E3779B97F4A7C15))


(def ^:private mix-mix-1
  (.longValue 0xBF58476D1CE4E5B9))


(def ^:private mix-mix-2
  (.longValue 0x94D049BB133111EB))


(defn- mix64
  "z through the splitmix64 finalizer, answering its low 32 bits."
  [z]
  (let [mix (fn [z k]
              (let [z (unchecked-multiply z k)]
                (bit-xor z (unsigned-bit-shift-right z (if (= k mix-mix-1) 27 31)))))
        z (let [z (unchecked-add z mix-gamma)]
            (bit-xor z (unsigned-bit-shift-right z 30)))
        z (mix z mix-mix-1)
        z (mix z mix-mix-2)]
    (bit-and 4294967295 z)))


(defn- hash2
  "A deterministic value in [0 1) for integer coordinates."
  [x y seed]
  (double (/ (mix64 (+ (* x 7919) (* y 104729) (* seed 15485863))) 4294967296.0)))


(defn- value-noise
  "Smooth value noise over a 64-periodic lattice."
  [x y seed]
  (let [x0 (int (Math/floor x))
        y0 (int (Math/floor y))
        ease (fn [t] (* t t (- 3.0 (* 2.0 t))))
        tx (ease (- x x0))
        ty (ease (- y y0))
        at (fn [ix iy] (hash2 (mod ix 64) (mod iy 64) seed))]
    (+ (* (- 1.0 ty) (+ (* (- 1.0 tx) (at x0 y0)) (* tx (at (inc x0) y0))))
       (* ty (+ (* (- 1.0 tx) (at x0 (inc y0))) (* tx (at (inc x0) (inc y0))))))))


(defn- to8
  [x]
  (int (Math/round (* 255.0 (clamp x 0.0 1.0)))))


(defn- texture
  "A decoded RGBA8 texture, rows top to bottom."
  [name [w h :as extent] pixel]
  (let [pixels (byte-array (mapcat (fn [[x y]] (pixel x y))
                                   (for [y (range h) x (range w)] [x y])))]
    {:name name :extent extent :pixels pixels}))


(defn- fur-colour
  [x y]
  (let [n1 (value-noise (/ x 8.0) (/ y 8.0) 11)
        n2 (value-noise (/ x 1.5) (/ y 6.0) 23)
        n3 (hash2 x y 37)
        v (/ y 64.0)
        [r g b] (cond
                  (>= v 0.80) [236 224 200]
                  (<= 0.16 v 0.24) [60 40 30]
                  :else [214 116 46])
        k (+ 1.0 (* 0.30 (- n1 0.5)) (* 0.20 (- n2 0.5)) (* 0.12 (- n3 0.5)))]
    [(to8 (/ (* r k) 255.0)) (to8 (/ (* g k) 255.0)) (to8 (/ (* b k) 255.0))
     (if (> n3 0.985) 0 255)]))


(defn- fur-normal
  [x y]
  (let [height (fn [ix iy]
                 (+ (value-noise (/ (mod ix 64) 3.0) (/ (mod iy 64) 3.0) 5)
                    (* 0.5 (value-noise (/ (mod ix 64) 1.5) (/ (mod iy 64) 5.0) 7))))
        dx (* 2.5 (- (height (inc x) y) (height (dec x) y)))
        dy (* 2.5 (- (height x (inc y)) (height x (dec y))))
        n (unit [(- dx) (- dy) 1.0])]
    [(to8 (/ (+ (nth n 0) 1.0) 2.0)) (to8 (/ (+ (nth n 1) 1.0) 2.0))
     (to8 (/ (+ (nth n 2) 1.0) 2.0)) 255]))


(defn- fur-occlusion-roughness-metallic
  [x y]
  [(to8 (- 1.0 (* 0.28 (- 1.0 (value-noise (/ x 6.0) (/ y 6.0) 13)))))
   (to8 (/ (+ 200 (* 40 (value-noise (/ x 4.0) (/ y 4.0) 17))) 255.0))
   (if (> (hash2 x y 19) 0.985) 255 0)
   255])


(defn textures
  "The decoded textures of the fox, each {:name :extent [w h] :pixels byte[]}
   with RGBA8 rows top to bottom, straight alpha."
  []
  [(texture "FoxFurBaseColor" [64 64] fur-colour)
   (texture "FoxFurNormal" [64 64] fur-normal)
   (texture "FoxFurOcclusionRoughnessMetallic" [64 64] fur-occlusion-roughness-metallic)
   (texture "FoxEyeBaseColor" [1 1] (fn [_ _] [158 107 30 255]))
   (texture "FoxCollarBaseColor" [1 1] (fn [_ _] [20 23 28 255]))
   (texture "FoxCharmBaseColor" [1 1] (fn [_ _] [230 242 255 255]))
   (texture "FoxEarInnerBaseColor" [1 1] (fn [_ _] [37 24 20 255]))])


;; ---------------------------------------------------------------------------
;; Animation clips
;; ---------------------------------------------------------------------------

(def walk
  "A trot: diagonal legs in phase."
  {:id :animation/walk :name "Walk" :period 1.0 :steps 8 :flicks [4]
   :swing 22.0 :fold 42.0
   :phase {:leg-fl-upper 0.0 :leg-fr-upper Math/PI
           :leg-bl-upper Math/PI :leg-br-upper 0.0}
   :bounce 0.012 :sway 0.006 :yaw 4.0 :roll 3.0
   :spine-yaw 3.0 :spine-pitch 2.0 :neck-pitch 4.0 :head-yaw 2.0 :head-pitch 3.0
   :tail-wag 14.0 :tail-pitch 3.0 :ear-flick 6.0
   :breath 0.015 :root-bounce 0.008 :root-sway 0.004})


(def run
  "A gallop: both front legs nearly in phase, both hind legs opposite."
  {:id :animation/run :name "Run" :period 0.5 :steps 4 :flicks [1 3]
   :swing 38.0 :fold 55.0
   :phase {:leg-fl-upper 0.0 :leg-fr-upper 0.5
           :leg-bl-upper Math/PI :leg-br-upper (+ Math/PI 0.5)}
   :bounce 0.02 :sway 0.004 :yaw 6.0 :roll 2.0
   :spine-yaw 2.0 :spine-pitch 6.0 :neck-pitch 8.0 :head-yaw 0.0 :head-pitch 6.0
   :tail-wag 8.0 :tail-pitch 10.0 :ear-flick 10.0
   :breath 0.02 :root-bounce 0.014 :root-sway 0.002})


(defn- channel
  ([id node path interpolation times values]
   {:id id :node node :path path :interpolation interpolation
    :times (mapv f32 times) :values (mapv round32 values)})
  ([id node path interpolation times values in-tangents out-tangents]
   (assoc (channel id node path interpolation times values)
          :in-tangents (mapv round32 in-tangents)
          :out-tangents (mapv round32 out-tangents))))


(defn- gait-channels
  "The channels of a gait. A rotation key is the joint's bind rotation
   followed by its stride rotation and a translation key its bind translation
   plus the stride offset, because a channel replaces a node's TRS."
  [rig {:keys [id period steps flicks] :as gait}]
  (let [times (mapv (fn [k] (* period (/ k steps))) (range (inc steps)))
        stride (fn [t] (* 2.0 Math/PI (/ t period)))
        keyed (fn [f] (mapv (fn [t] (f (stride t))) times))
        local (fn [joint k] (get-in rig [:joints joint k]))
        cid (fn [target path] (keyword (name id) (str (name target) "-" (name path))))
        turn (fn [target f]
               (channel (cid target :rotation) target :rotation :linear times
                        (keyed (fn [s] (q-mul (local target :local-r) (rotation (f s)))))))
        shift (fn [target f]
                (channel (cid target :translation) target :translation :linear times
                         (keyed (fn [s] (v+ (local target :local-t) (f s))))))
        omega (/ (* 2.0 Math/PI) period)
        leg-channels (mapcat (fn [[_ upper lower paw]]
                               (let [phase (get-in gait [:phase upper])
                                     at (fn [s] (+ s phase))]
                                 [(turn upper (fn [s] [(* (:swing gait) (Math/sin (at s))) 0.0 0.0]))
                                  (turn lower (fn [s]
                                                [(* -0.5 (:fold gait) (+ 1.0 (Math/cos (at s))))
                                                 0.0 0.0]))
                                  (turn paw (fn [s]
                                              [(* 0.25 (:fold gait) (+ 1.0 (Math/cos (at s))))
                                               0.0 0.0]))]))
                             legs)
        root-position (fn [s]
                        [(* (:root-sway gait) (Math/sin s))
                         (* 0.5 (:root-bounce gait) (- 1.0 (Math/cos (* 2.0 s))))
                         0.0])
        root-velocity (fn [s]
                        [(* (:root-sway gait) omega (Math/cos s))
                         (* (:root-bounce gait) omega (Math/sin (* 2.0 s)))
                         0.0])
        half (quot steps 2)
        ear-times (mapv times [0 half (inc half) steps])
        blink-times (mapv times [0 (dec half) half steps])
        ear-bind (local :ear-l :local-r)
        slack (fn [s] (+ 0.5 (* 0.3 (Math/sin (* 2.0 s)))))
        slack-rate (fn [s] (* 0.6 omega (Math/cos (* 2.0 s))))]
    (vec
      (concat
        [(channel (cid :root :translation) :root :translation :cubic-spline times
                  (keyed root-position) (keyed root-velocity) (keyed root-velocity))
         (shift :hips (fn [s]
                        [(* (:sway gait) (Math/sin s))
                         (* (:bounce gait) (Math/cos (* 2.0 s)))
                         0.0]))
         (turn :hips (fn [s] [0.0 (* (:yaw gait) (Math/sin s)) (* (:roll gait) (Math/sin s))]))
         (channel (cid :hips :scale) :hips :scale :linear times
                  (keyed (fn [s]
                           (let [b (* (:breath gait) (Math/sin (* 2.0 s)))]
                             [(+ 1.0 b) (- 1.0 b) 1.0]))))
         (turn :spine (fn [s]
                        [(* (:spine-pitch gait) (Math/sin (* 2.0 s)))
                         (* (:spine-yaw gait) (Math/cos s))
                         (* -0.6 (:roll gait) (Math/sin s))]))
         (turn :chest (fn [s]
                        [(* -1.0 (:spine-pitch gait) (Math/sin (* 2.0 s)))
                         (* -1.0 (:spine-yaw gait) (Math/cos s))
                         (* 0.4 (:roll gait) (Math/sin s))]))
         (turn :neck (fn [s] [(* -1.0 (:neck-pitch gait) (Math/sin (* 2.0 s))) 0.0 0.0]))
         (turn :head (fn [s]
                       [(* (:head-pitch gait) (Math/sin (* 2.0 s)))
                        (* (:head-yaw gait) (Math/sin s))
                        0.0]))
         (turn :tail-1 (fn [s]
                         [(* (:tail-pitch gait) (Math/sin (* 2.0 s)))
                          (* (:tail-wag gait) (Math/sin (+ s 0.4)))
                          0.0]))
         (turn :tail-2 (fn [s]
                         [(* (:tail-pitch gait) (Math/sin (+ (* 2.0 s) 0.3)))
                          (* (:tail-wag gait) (Math/sin (+ s 0.8)))
                          0.0]))
         (turn :tail-3 (fn [s]
                         [(* 2.0 (:tail-pitch gait) (Math/sin (+ (* 2.0 s) 0.6)))
                          (* (:tail-wag gait) (Math/sin (+ s 1.2)))
                          (* 0.5 (:tail-wag gait) (Math/cos (* 2.0 s)))]))
         (channel (cid :ear-l :rotation) :ear-l :rotation :step ear-times
                  [ear-bind
                   (q-mul ear-bind (q-axis-angle [1.0 0.0 0.0] (* 4.0 (:ear-flick gait))))
                   ear-bind
                   ear-bind])
         (turn :ear-r (fn [s] [(* (:ear-flick gait) (Math/sin (* 2.0 s))) 0.0 0.0]))]
        leg-channels
        [(channel (cid :body :weights) :body :weights :linear times
                  (mapv (fn [k] [(if (some #{k} flicks) 1.0 0.0)]) (range (inc steps))))
         (channel (cid :eyes :weights) :eyes :weights :step blink-times
                  [[0.0] [1.0] [0.0] [0.0]])
         (channel (cid :collar :weights) :collar :weights :cubic-spline times
                  (keyed (fn [s] [(slack s)]))
                  (keyed (fn [s] [(slack-rate s)]))
                  (keyed (fn [s] [(slack-rate s)])))
         (channel (cid :charm :weights) :charm :weights :linear times
                  (keyed (fn [s] [(+ 0.5 (* 0.5 (Math/sin s)))])))
         (channel (cid :ear-inner :weights) :ear-inner :weights :linear times
                  (keyed (fn [s] [(+ 0.5 (* 0.5 (Math/cos s)))])))]))))


(defn clips
  "The two clips of the fox: their keys are at times, period / steps apart."
  [rig]
  (mapv (fn [{:keys [id name period steps] :as gait}]
          {:id id
           :name name
           :period period
           :times (mapv f32 (map (fn [k] (* period (/ k steps))) (range (inc steps))))
           :channels (gait-channels rig gait)})
        [walk run]))


;; ---------------------------------------------------------------------------
;; The CPU reference (v11 §3.2: sample, accumulate in parent order, morph,
;; then skin; normals by inverse transpose, renormalized)
;; ---------------------------------------------------------------------------

(defn slerp
  "q0 to q1 by t along the shortest arc, as the plain weighted sum of the
   two keys (no renormalization), so that t = 0 and t = 1 answer a key
   exactly. Nearly equal keys blend linearly."
  [q0 q1 t]
  (let [q1 (if (neg? (dot q0 q1)) (vscale q1 -1.0) q1)
        d (Math/abs (dot q0 q1))]
    (if (> d 0.9995)
      (vlerp q0 q1 t)
      (let [angle (Math/acos (min 1.0 d))
            s (Math/sin angle)]
        (v+ (vscale q0 (/ (Math/sin (* (- 1.0 t) angle)) s))
            (vscale q1 (/ (Math/sin (* t angle)) s)))))))


(defn- hermite
  "Cubic Hermite from p0 to p1 by u, between tangents m0 and m1 that are
   already scaled by the key interval."
  [p0 m0 p1 m1 u]
  (let [u2 (* u u)
        u3 (* u2 u)
        h00 (+ (* 2.0 u3) (- (* 3.0 u2)) 1.0)
        h10 (+ u3 (- (* 2.0 u2)) u)
        h01 (+ (* -2.0 u3) (* 3.0 u2))
        h11 (- u3 u2)]
    (mapv (fn [a b c d] (+ (* h00 a) (* h10 b) (* h01 c) (* h11 d)))
          p0
          m0
          p1
          m1)))


(defn sample-channel
  "The value of channel at time t. A step holds its key, and before the
   first key or after the last every channel holds its end key."
  [{:keys [path interpolation times values in-tangents out-tangents]} t]
  (let [n (count times)
        i (loop [i 0]
            (if (and (< (inc i) n) (<= (nth times (inc i)) t))
              (recur (inc i))
              i))]
    (if (or (= :step interpolation) (>= i (dec n)))
      (nth values i)
      (let [i0 (nth times i)
            dt (- (nth times (inc i)) i0)
            u (/ (- t i0) dt)]
        (case interpolation
          :linear (if (= :rotation path)
                    (slerp (nth values i) (nth values (inc i)) u)
                    (vlerp (nth values i) (nth values (inc i)) u))
          :cubic-spline (hermite (nth values i)
                                 (vscale (nth out-tangents i) dt)
                                 (nth values (inc i))
                                 (vscale (nth in-tangents (inc i)) dt)
                                 u))))))


(defn pose
  "The local TRS of every joint at time t, the rest pose with each channel's
   sampled value in place, and the morph weights by primitive under
   :weights. A nil clip is the rest pose."
  [rig clip t]
  (reduce (fn [acc channel]
            (let [value (sample-channel channel t)]
              (if (= :weights (:path channel))
                (assoc-in acc [:weights (:node channel)] (nth value 0))
                (assoc-in acc [(:node channel) (:path channel)] value))))
          (assoc (rest-pose rig) :weights {})
          (:channels clip)))


(defn inverse-binds
  "The inverse bind matrix of every joint, in rig order, rounded once to
   binary32: the accessor a glTF skin names."
  [rig]
  (let [bind (globals rig (rest-pose rig))]
    (mapv (fn [j] (round32 (scene/mat4-invert (bind j)))) (:order rig))))


(defn skin-matrices
  "{joint posed * inverse-bind}: the matrices a skinning pass consumes."
  [rig pose inverse-binds]
  (let [model (globals rig pose)]
    (into {}
          (map (fn [j ibm] [j (scene/mat4-mul (model j) ibm)])
               (:order rig)
               inverse-binds))))


(defn skin
  "The posed vertices of a primitive under matrices, a skin-matrices map:
   each vertex takes its morph deltas, then the weighted sum of its joints'
   matrices, and its normal the inverse transpose of the same blend,
   renormalized. targets pairs each morph target with its weight."
  [rig {:keys [vertices morph-target]} matrices targets]
  (mapv (fn [{:keys [position normal joints weights]} i]
          (let [morphed (reduce (fn [p [target w]]
                                  (v+ p (vscale (:position (nth target i)) w)))
                                position
                                targets)
                blend (fn [point transform]
                        (reduce (fn [acc [j w]]
                                  (v+ acc (vscale (transform (matrices (nth (:order rig) j))
                                                             point)
                                                  w)))
                                [0.0 0.0 0.0]
                                (map vector joints weights)))]
            {:position (round32 (blend morphed m4-point))
             :normal (round32 (unit (blend normal m4-normal)))}))
        vertices
        (range)))


(defn evaluate
  "The CPU reference for clip at one tick of the animation clock: the skin
   matrices, the morph weights and the posed vertices of every primitive."
  [{:keys [rig primitives]} clip tick]
  (let [t (/ (double tick) anim-hz)
        pose (pose rig clip t)
        matrices (skin-matrices rig pose (inverse-binds rig))
        weights (:weights pose)]
    {:tick tick
     :time t
     :matrices matrices
     :weights (into {} (map (fn [{:keys [id]}] [id (get weights id 0.0)]) primitives))
     :vertices (into {}
                     (map (fn [{:keys [id morph-target] :as primitive}]
                            [id (skin rig
                                      primitive
                                      matrices
                                      [[morph-target (get weights id 0.0)]])])
                          primitives))}))


;; ---------------------------------------------------------------------------
;; The fox
;; ---------------------------------------------------------------------------

(defn fox
  "Everything the glTF document, the semantic closure and the goldens are
   built from: the rig, the five primitives (vertices carrying exactly what
   their attributes hold, the triangle indices and the morph target), the
   textures and the clips."
  []
  (let [rig (build-rig)
        primitives (mapv (fn [{:keys [id name build material tangents? uv? heat?]}]
                           (let [bound (build rig)
                                 vertices (mapv (fn [v]
                                                  (cond-> (select-keys v
                                                                       [:position :normal
                                                                        :joints :weights :tangent])
                                                    uv?
                                                    (assoc :uv (:uv v))
                                                    heat?
                                                    (assoc :heat (heat (:uv v)))))
                                                (:vertices bound))]
                             (cond-> {:id id
                                      :name name
                                      :material material
                                      :morph (morph-id id)
                                      :tangents? tangents?
                                      :uv? uv?
                                      :heat? heat?
                                      :vertices vertices
                                      :indices (:indices bound)}
                               true
                               (assoc :morph-target (morph-target rig id vertices)))))
                         primitive-order)]
    {:rig rig
     :primitives primitives
     :textures (textures)
     :clips (clips rig)}))
