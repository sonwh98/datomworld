(ns datomworld.demo.earth-moon-scene
  #?(:cljd
     (:require
       ["dart:math" :as math])))


(def frame-interval-ms 16)
(def frame-step-seconds 0.01815)
(def animation-seconds-per-second 1.134375)


(def ^:private pi
  #?(:clj Math/PI
     :cljs js/Math.PI
     :cljd math/pi))


(defn- cos
  [x]
  #?(:clj (Math/cos x)
     :cljs (js/Math.cos x)
     :cljd (math/cos x)))


(defn- sin
  [x]
  #?(:clj (Math/sin x)
     :cljs (js/Math.sin x)
     :cljd (math/sin x)))


(defn- floor
  [x]
  #?(:clj (Math/floor x)
     :cljs (js/Math.floor x)
     :cljd (.floorToDouble (double x))))


(defn- abs-d
  [x]
  (let [x (double x)] (if (< x 0.0) (- x) x)))


(defn ring-darkness
  "Radial brightness profile across the ring (v: 0 inner edge → 1 outer).
   Smooth tan body with three darker gap bands suggestive of Saturn's
   Cassini-style divisions, plus a parabolic fade toward the edges."
  [v]
  (let [v (double v)
        edge-fade (* 4.0 v (- 1.0 v))
        body (+ 0.55 (* 0.45 edge-fade))
        gap (cond (< (abs-d (- v 0.18)) 0.025) 0.45
                  (< (abs-d (- v 0.50)) 0.035) 0.30
                  (< (abs-d (- v 0.78)) 0.020) 0.55
                  :else 1.0)]
    (* body gap)))


(defn- rotate-x
  [[x y z] a]
  (let [c (cos a) s (sin a)] [x (- (* y c) (* z s)) (+ (* y s) (* z c))]))


(defn- rotate-y
  [[x y z] a]
  (let [c (cos a) s (sin a)] [(+ (* x c) (* z s)) y (- (* z c) (* x s))]))


(defn sphere-mesh
  "Returns an indexed unit sphere mesh with vertices, normals, UVs, and
   triangle indices. It is plain data so every renderer receives the same
   geometry."
  [lat-count lon-count]
  (let [lon-stride (inc lon-count)
        vertices (vec (for [lat (range (inc lat-count))
                            lon (range lon-stride)
                            :let [v (- (/ lat lat-count) 0.5)
                                  theta (* v pi)
                                  phi (* 2.0 pi (/ lon lon-count))
                                  ct (cos theta)]]
                        [(* ct (cos phi)) (sin theta) (* ct (sin phi))]))
        uvs (vec (for [lat (range (inc lat-count))
                       lon (range lon-stride)]
                   [(/ lon lon-count) (- 1.0 (/ lat lat-count))]))
        idx (fn [lat lon] (+ (* lat lon-stride) lon))
        indices (vec (mapcat (fn [lat]
                               (mapcat (fn [lon]
                                         (let [a (idx lat lon)
                                               b (idx lat (inc lon))
                                               c (idx (inc lat) lon)
                                               d (idx (inc lat) (inc lon))]
                                           [[a c b] [b c d]]))
                                       (range lon-count)))
                             (range lat-count)))]
    {:vertices vertices, :normals vertices, :uvs uvs, :indices indices}))


(defn ring-mesh
  "Returns an indexed flat ring (annulus) mesh in the XZ plane. Normals point
   up the +Y axis. UVs map radial position to v (0 at inner edge, 1 at outer)
   and angular position to u (one full turn = 0..1)."
  [inner-radius outer-radius segments]
  (let [seg-count (inc segments)
        vertices (vec (for [i (range seg-count)
                            r [inner-radius outer-radius]]
                        (let [theta (* 2.0 pi (/ i segments))
                              cx (cos theta)
                              sz (sin theta)]
                          [(* r cx) 0.0 (* r sz)])))
        normals (vec (repeat (count vertices) [0.0 1.0 0.0]))
        uvs (vec (for [i (range seg-count) v [0.0 1.0]] [(/ i segments) v]))
        indices (vec (mapcat (fn [i]
                               (let [a (* i 2)
                                     b (inc a)
                                     c (+ a 2)
                                     d (+ a 3)]
                                 [[a b d] [a d c]]))
                             (range segments)))]
    {:vertices vertices, :normals normals, :uvs uvs, :indices indices}))


(def ^:private unit-sphere (sphere-mesh 35 70))
(def ^:private earth-rings (ring-mesh 2.6 3.8 96))


(def ^:private base-camera-position [0.0 2.8 11.0])
(def ^:private base-camera-pitch -0.24)


(def orbit-pitch-limit
  "Greatest camera elevation, in radians, an orbit may reach. The rig orbits about
   the world origin, so the limit keeps the camera clear of looking straight down
   the pole and of the ring plane's edge-on singularity."
  1.2)


(defn normalize-orbit
  "Canonical form of an orbit {:yaw :pitch} in radians: yaw wrapped into
   [-pi, pi) (a yaw already in range is returned unchanged) and pitch clamped to
   +/- orbit-pitch-limit. nil is the zero orbit."
  [orbit]
  (let [yaw (double (get orbit :yaw 0.0))
        t (+ yaw pi)
        yaw (if (< (- pi) yaw pi)
              yaw
              (- (- t (* 2.0 pi (floor (/ t (* 2.0 pi))))) pi))]
    {:yaw yaw
     :pitch (max (- orbit-pitch-limit)
                 (min orbit-pitch-limit (double (get orbit :pitch 0.0))))}))


(defn orbit-camera
  "Camera op fields for an orbit of the demo's base camera rig about the world
   origin. The orbit turns the whole rig (position and aim together) by
   Rot_Y(yaw) * Rot_X(-pitch): yaw turns it around +Y, and pitch is the camera's
   elevation (positive raises it), clamped to orbit-pitch-limit. Because the turn
   is rigid the scene stays framed exactly as the base camera frames it; the
   directional light is not turned, so orbiting reveals the night side. nil, or a
   zero orbit, returns the literal base camera fields, so frames without an orbit
   are unchanged."
  [orbit]
  (let [{:keys [yaw pitch]} (normalize-orbit orbit)]
    (if (and (zero? yaw) (zero? pitch))
      {:camera3d/position base-camera-position
       :camera3d/rotation [base-camera-pitch 0.0 0.0]}
      ;; The camera op composes T(position) * Rz * Ry * Rx, so
      ;; Rot_Y(yaw) * Rot_X(base pitch - pitch) is the base rig turned rigidly,
      ;; and the position is the base position turned the same way.
      (let [[x y z] (rotate-y (rotate-x base-camera-position (- pitch)) yaw)]
        {:camera3d/position [x y z]
         :camera3d/rotation [(- base-camera-pitch pitch) yaw 0.0]}))))


(defn- transformed-mesh
  [{:keys [radius translate rotate]} op]
  [{:op/kind :transform/push
    :translate (or translate [0.0 0.0 0.0])
    :rotate (or rotate [0.0 0.0 0.0])
    :scale [radius radius radius]}
   op
   {:op/kind :transform/pop}])


(defn frame-from-seconds
  "Builds the platform-independent postgraphics program for the Earth/Moon
   demo. Static unit-sphere and ring meshes are wrapped in :transform/push
   and :transform/pop so every backend transforms them on the GPU rather than
   re-packing vertices on the CPU each frame. The optional textures map passes
   opaque per-host texture handles (e.g. Flutter GPU textures) through to the
   mesh ops as :texture/source. When called without textures, the meshes render
   with their :fill color. The optional :camera/orbit ({:yaw :pitch}, radians)
   orbits the base camera rig about the origin (see orbit-camera); without it the
   camera op is exactly the demo's base camera."
  ([seconds] (frame-from-seconds seconds nil))
  ([seconds {:keys [earth-tex moon-tex ring-tex camera/orbit]}]
   (let [orbit-a (* seconds 0.82)
         moon-pos [(* 4.7 (cos orbit-a)) (* 0.42 (sin orbit-a))
                   (* 2.0 (sin orbit-a))]
         moon-behind-earth? (neg? (nth moon-pos 2))
         base-frame [{:op/kind :frame/clear, :color [0.015 0.018 0.04 1.0]}
                     (cond-> {:op/kind :camera3d/set,
                              :camera3d/projection :perspective,
                              :camera3d/fov 48.0,
                              :camera3d/near 0.1,
                              :camera3d/far 80.0,
                              :camera3d/position [0.0 2.8 11.0],
                              :camera3d/rotation [-0.24 0.0 0.0]}
                       orbit (merge (orbit-camera orbit)))
                     {:op/kind :state/depth-test, :enabled true}
                     {:op/kind :state/depth-write, :enabled true}
                     {:op/kind :state/lighting-enable, :enabled true}
                     {:op/kind :light/ambient, :color [0.08 0.1 0.14]}
                     {:op/kind :light/directional,
                      :direction [-0.4 0.7 0.9],
                      :color [1.0 0.96 0.86],
                      :intensity 1.55}]
         earth-ops (transformed-mesh
                     {:radius 2.0,
                      :translate [0.0 0.0 0.0],
                      :rotate [-0.41 seconds 0.0]}
                     (cond-> (assoc unit-sphere
                                    :op/kind :draw3d/mesh
                                    :fill [0.34 0.68 1.0 1.0]
                                    :material/specular [0.2 0.26 0.32]
                                    :material/shininess 20.0)
                       earth-tex (assoc :texture/source earth-tex)))
         moon-ops (transformed-mesh
                    {:radius 0.54,
                     :translate moon-pos,
                     :rotate [0.0 (* seconds 1.3) 0.0]}
                    (cond-> (assoc unit-sphere
                                   :op/kind :draw3d/mesh
                                   :fill [0.72 0.72 0.68 1.0]
                                   :material/specular [0.08 0.08 0.08]
                                   :material/shininess 8.0)
                      moon-tex (assoc :texture/source moon-tex)))
         ;; Rings sit in the XZ plane by construction; tilt around Z by
         ;; ~80° to bring them upright (the ring axis is then nearly
         ;; horizontal, so the loop appears as a vertical ellipse around
         ;; earth).
         rings-ops (transformed-mesh
                     {:radius 1.0, :translate [0.0 0.0 0.0], :rotate [0.0 0.0 1.4]}
                     (cond-> (assoc earth-rings
                                    :op/kind :draw3d/mesh
                                    :fill [0.85 0.78 0.62 1.0]
                                    :material/specular [0.06 0.06 0.04]
                                    :material/shininess 4.0)
                       ;; When a procedural ring texture is supplied the band
                       ;; structure comes from the texture; set :fill to white
                       ;; so the texture's tan body shows through unscaled.
                       ring-tex (assoc :texture/source
                                       ring-tex :fill
                                       [1.0 1.0 1.0 1.0])))]
     (vec (concat base-frame
                  (if moon-behind-earth?
                    (concat moon-ops earth-ops)
                    (concat earth-ops moon-ops))
                  rings-ops)))))
