(ns yang.postgraphics.wgpu.scene-world
  "Slice 0D: lower one Layer 1 3D `:scene/group` World onto canonical
   dao.nao.wgpu commands, then derive CPU-rasterizer draw descriptors from the
   same lowered state.

   `lower-scene-world` emits the texture puts (base-color uploads plus the
   isolated offscreen color and depth attachments), the buffer puts (packed
   48-byte vertices, indices, the 192-byte Matrices uniform and the Lighting
   storage block), the lit textured Blinn-Phong mesh program reused
   hash-identically from `yang.postgraphics.wgpu.shaders.mesh/emit`, and one
   offscreen `:render` step. Setup commands carry no epoch or request: the
   composer numbers them. `scene-world-cpu-draws` turns the lowered state
   into clipped, projected triangles plus a shade function that mirrors the
   emitted shader, ready for `scene/rasterize-triangle!`.

   Zero dependency on draw2d: the root composite belongs to
   `yang.postgraphics.wgpu.portal`.

   Refusals are fail closed, `{:status :refused :reason kw :diagnostics [...]}`,
   with nothing emitted: unresolved texture refs (including prototype refs
   shadowed by a material `:base-color`), unsupported depth compare, material
   models other than `:material/blinn-phong`, nested portals, 2D UI inside a
   scene group, and every scene node Slice 0D cannot honor exactly (panels,
   bulk `:scene/instances` — explicitly deferred past Slice 0D per Architect
   disposition 1798844000000 Q2 while retaining `:scene/geometry` and single
   `:scene/instance` without `:skin`/`:morphs`/`:attributes` — skinning,
   shadows, point or spot lights, line topology, non-perspective cameras,
   tonemapping, depth of field, image-based lighting, fog, bloom, grading,
   per-vertex `:colors`, explicit `:double-sided? false`, and empty or
   non-multiple-of-3 non-indexed vertex lists). Nothing is silently
   approximated. Absent `:indices` on triangle geometry with a positive
   multiple-of-3 vertex count generates sequential `[0 1 2] ...` triangles.
   Omitted or `:double-sided? true` draws emit `:cull :none`, matching the
   CPU rasterizer; explicit `:double-sided? false` is refused fail-closed."
  (:require [dao.host.bytes :as bytes]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]
            [dao.postgraphics.profile :as profile]
            [dao.postgraphics.world :as world]
            [yang.postgraphics.wgpu.scene :as scene]
            [yang.postgraphics.wgpu.shaders.mesh :as mesh]))


(def color-format
  "Portal offscreen color attachment format (architect ruling 1798829103000,
   Risk 1). Linear-sampled: the mesh program is emitted with
   `{:target :linear :image :linear}`, so hardware sRGB encoding on write and
   decoding on sample feed true linear RGB into the composite shader, and the
   clear value is authored in linear space. Avoids double gamma."
  :rgba8unorm-srgb)


(def depth-format
  "Portal offscreen depth attachment format."
  :depth32float)


(def default-depth-compare
  "Earth/Moon Gate 4 depth convention: an equal-depth fragment matches."
  :less-equal)


(def program-id
  "Logical id of the single lit textured mesh program."
  :scene-world/mesh)


(def vertex-layout
  "`shaders/mesh` Vertex: position f32x3 at byte 0, uv f32x2 at 12,
   normal f32x3 at 20, color f32x4 at 32; stride 48."
  {:stride 48 :step :vertex
   :attrs [[0 0 :float32x3] [1 12 :float32x2] [2 20 :float32x3] [3 32 :float32x4]]})


(def white-rgba
  "The one-texel texture an untextured material samples. It is emitted
   explicitly and never substituted for a missing reference."
  [255 255 255 255])


;; ---------------------------------------------------------------------------
;; Refusal plumbing
;; ---------------------------------------------------------------------------

(defn- refuse!
  [reason path requirement evidence]
  (throw (ex-info (str "[" (name reason) "] " (name (or requirement :scene/group)))
                  {:reason reason :path path :requirement requirement
                   :evidence evidence})))


(defn- refused
  [world root-id e]
  (let [{:keys [reason path requirement evidence]} (ex-data e)]
    {:status :refused
     :reason (or reason :scene-lowering-error)
     :diagnostics [(profile/diagnostic :lowering (get world world/world-key)
                                       (or path [:nodes root-id])
                                       (or requirement :scene/group)
                                       (or reason :scene-lowering-error)
                                       (or evidence {:message (ex-message e)}))]}))


;; ---------------------------------------------------------------------------
;; Poses, rotations, transforms
;; ---------------------------------------------------------------------------

(defn- quaternion->mat4
  "Column-major rotation of a (not necessarily unit) [x y z w] quaternion,
   the same rotation `scene/pose-point` applies."
  [[x y z w :as q]]
  (let [n (scene/msqrt (reduce + (map #(* (double %) (double %)) q)))]
    (when-not (and (scene/finite-number? n) (> n 0.0))
      (refuse! :unsupported-scene-node [] :pose {:orientation q}))
    (let [x (/ (double x) n) y (/ (double y) n) z (/ (double z) n) w (/ (double w) n)
          xx (* x x) yy (* y y) zz (* z z) xy (* x y) xz (* x z) yz (* y z)
          wx (* w x) wy (* w y) wz (* w z)]
      (scene/mat4 (- 1.0 (* 2.0 (+ yy zz))) (* 2.0 (+ xy wz)) (* 2.0 (- xz wy)) 0.0
                  (* 2.0 (- xy wz)) (- 1.0 (* 2.0 (+ xx zz))) (* 2.0 (+ yz wx)) 0.0
                  (* 2.0 (+ xz wy)) (* 2.0 (- yz wx)) (- 1.0 (* 2.0 (+ xx yy))) 0.0
                  0.0 0.0 0.0 1.0))))


(defn- finite-vector?
  [n xs]
  (and (vector? xs) (= n (count xs)) (every? scene/finite-number? xs)))


(def identity-pose
  {:position [0.0 0.0 0.0] :orientation [0.0 0.0 0.0 1.0]})


(defn- pose-of
  "The inline pose of a node. Without `required?` an absent pose is the
   identity; a keyword pose reference names a definition lowering cannot
   resolve and refuses either way."
  [node path requirement required?]
  (let [p (:pose node)]
    (cond
      (nil? p) (if required?
                 (refuse! :unsupported-scene-node (conj path :pose) requirement {:pose nil})
                 identity-pose)
      (map? p)
      (do (when-not (and (finite-vector? 3 (:position p)) (finite-vector? 4 (:orientation p)))
            (refuse! :unsupported-scene-node (conj path :pose) requirement {:pose p}))
          p)
      :else (refuse! :unsupported-scene-node (conj path :pose) requirement
                     {:reason :pose-reference-unresolved :pose p}))))


(defn- pose->mat4
  [{:keys [position orientation]}]
  (scene/mat4-mul (scene/mat4-translation (mapv double position))
                  (quaternion->mat4 orientation)))


(defn- mat4-transform-dir
  "Transform a 3D direction vector by column-major 4x4 matrix `m` with
   homogeneous w=0 so translation never contaminates directions."
  [m [x y z]]
  (let [x (double x) y (double y) z (double z)]
    [(+ (* (nth m 0) x) (* (nth m 4) y) (* (nth m 8) z))
     (+ (* (nth m 1) x) (* (nth m 5) y) (* (nth m 9) z))
     (+ (* (nth m 2) x) (* (nth m 6) y) (* (nth m 10) z))]))


(defn- world-direction
  "Unit vector a directional emitter's local -Z axis points along under
   `own-model * pose->mat4(pose)`, transformed with homogeneous w=0 so
   position/translation never contaminates direction. `yang.gui/light-node`
   builds that pose from the legacy direction pointing from surface to light
   (v11 §3), so this recovers it."
  [own-model pose path]
  (let [world-mat (scene/mat4-mul own-model (pose->mat4 pose))
        raw (mat4-transform-dir world-mat [0.0 0.0 -1.0])
        len (scene/msqrt (reduce + (map #(* (double %) (double %)) raw)))]
    (when-not (and (scene/finite-number? len) (> len 0.0))
      (refuse! :unsupported-scene-node (conj path :pose) :pose
               {:reason :light-direction-degenerate :raw raw}))
    (scene/vec3-normalize raw)))


(defn- transform->mat4
  "A Layer 1 `:transform` form as a column-major matrix. `:compose` applies
   left to right, matching `scene/op->mat4` and the gui emitter. Rotations
   are radians."
  [t path]
  (let [bad! (fn []
               (refuse! :unsupported-scene-node (conj path :transform) :transform
                        {:reason :unsupported-scene-transform :transform t}))
        nums #(mapv double %)]
    (cond
      (nil? t) (scene/identity-mat4)
      (and (vector? t) (= :compose (first t)))
      (reduce (fn [m part] (scene/mat4-mul m (transform->mat4 part path)))
              (scene/identity-mat4)
              (rest t))
      (vector? t)
      (case (first t)
        :translate (if (#{2 3} (count (rest t))) (scene/mat4-translation (nums (rest t))) (bad!))
        :scale (if (#{2 3} (count (rest t))) (scene/mat4-scale (nums (rest t))) (bad!))
        :rotate-x (if (= 2 (count t)) (scene/mat4-rotation-x (double (second t))) (bad!))
        :rotate-y (if (= 2 (count t)) (scene/mat4-rotation-y (double (second t))) (bad!))
        :rotate-z (if (= 2 (count t)) (scene/mat4-rotation-z (double (second t))) (bad!))
        :quaternion (if (= 5 (count t)) (quaternion->mat4 (nums (rest t))) (bad!))
        :affine (if (= 7 (count t))
                  (let [[a b c d x y] (nums (rest t))]
                    (scene/mat4 a c 0.0 0.0 b d 0.0 0.0 0.0 0.0 1.0 0.0 x y 0.0 1.0))
                  (bad!))
        (:matrix9 :matrix16) (if (#{10 17} (count t))
                               (scene/op->mat4 {:matrix (nums (rest t))})
                               (bad!))
        (bad!))
      :else (bad!))))


;; ---------------------------------------------------------------------------
;; Colors and small predicates
;; ---------------------------------------------------------------------------

(defn- rgba-of
  "An untagged straight-alpha RGB or RGBA vector in the profile's default
   (sRGB) space. A tagged `[:encoded space rgba]` color carries a conversion
   Slice 0D does not perform and refuses."
  [v path requirement]
  (cond
    (and (vector? v) (= 4 (count v)) (every? scene/finite-number? v)) (mapv double v)
    (and (vector? v) (= 3 (count v)) (every? scene/finite-number? v))
    (conj (mapv double v) 1.0)
    :else (refuse! :unsupported-scene-node path requirement
                   {:reason :unsupported-color :color v})))


(defn- unit-rgba?
  [v]
  (and (vector? v) (= 4 (count v))
       (every? #(and (scene/finite-number? %) (<= 0.0 (double %) 1.0)) v)))


(defn- unit-rgb?
  [v]
  (and (vector? v) (= 3 (count v))
       (every? #(and (scene/finite-number? %) (<= 0.0 (double %) 1.0)) v)))


(defn- positive-u32?
  "Portable mathematical-integer check in [1, 2^32-1]. Fractional values such
   as 32.5 are refused across CLJ, CLJS, and CLJD; note that in JS/CLJS an
   integral double (e.g. 32.0) is indistinguishable from 32."
  [x]
  (and (integer? x) (<= 1 x 4294967295)))


;; ---------------------------------------------------------------------------
;; Materials
;; ---------------------------------------------------------------------------

(def ^:private pbr-only-keys
  "Material keys only a PBR model or a semantic closure can honor."
  [:metallic :roughness :normal :occlusion :clearcoat :transmission :sheen :emissive
   :alpha-cutoff])


(defn- material-of
  "Blinn-Phong parameters `{:factor :specular :shininess :texture}` of an
   instance's `:material`, or of an inline `:scene/geometry`'s `:color` and
   `:texture` when no material is present. `:texture` is the qualified keyword
   address of the base-color image or nil. Vertex color carries the sRGB
   `:factor`; the shader decodes it. Specular is linear."
  [node path]
  (let [m (:material node)]
    (cond
      (nil? m)
      {:factor (if (contains? node :color) (rgba-of (:color node) (conj path :color) :color) [1.0 1.0 1.0 1.0])
       :specular [0.0 0.0 0.0]
       :shininess 1.0
       :texture (:texture node)}

      (not (map? m))
      (refuse! :unsupported-material-model (conj path :material) :material {:material m})

      :else
      (let [model (:model m)
            unsupported! (fn [evidence]
                           (refuse! :unsupported-material-model (conj path :material) :material
                                    (assoc evidence :model model)))
            _ (when-not (contains? #{nil :material/blinn-phong} model)
                (unsupported! {:reason :model-unsupported}))
            _ (when (some #(contains? m %) pbr-only-keys)
                (unsupported! {:reason :pbr-keys-unsupported
                               :keys (vec (filter #(contains? m %) pbr-only-keys))}))
            _ (when (and (contains? m :alpha-mode) (not= :opaque (:alpha-mode m)))
                (unsupported! {:reason :alpha-mode-unsupported :alpha-mode (:alpha-mode m)}))
            _ (when (and (contains? m :double-sided?) (not (true? (:double-sided? m))))
                (unsupported! {:reason (if (false? (:double-sided? m))
                                         :single-sided-culling-unsupported
                                         :double-sided-invalid)
                               :double-sided? (:double-sided? m)}))
            base (:base-color m)
            _ (when (and (some? base) (not (qualified-keyword? base)))
                (unsupported! {:reason :base-color-invalid :base-color base}))
            factor (if (contains? m :base-color-factor)
                     (let [f (:base-color-factor m)]
                       (when-not (unit-rgba? f)
                         (unsupported! {:reason :base-color-factor-invalid :base-color-factor f}))
                       (mapv double f))
                     [1.0 1.0 1.0 1.0])
            specular (if (contains? m :specular)
                       (let [s (:specular m)]
                         (when-not (unit-rgb? s)
                           (unsupported! {:reason :specular-invalid :specular s}))
                         (mapv double s))
                       [0.0 0.0 0.0])
            shininess (if (contains? m :shininess)
                        (let [s (:shininess m)]
                          (when-not (and (scene/finite-number? s) (<= 1.0 (double s)))
                            (unsupported! {:reason :shininess-invalid :shininess s}))
                          (double s))
                        1.0)]
        {:factor factor :specular specular :shininess shininess :texture base}))))


;; ---------------------------------------------------------------------------
;; Geometry and resource packing
;; ---------------------------------------------------------------------------

(defn- push-u16-le!
  [acc v]
  (let [n (long v)]
    (-> acc (conj! (bit-and n 255)) (conj! (bit-and (unsigned-bit-shift-right n 8) 255)))))


(defn- push-u32-le!
  [acc v]
  (let [v (long v)]
    (-> acc
        (conj! (bit-and v 255))
        (conj! (bit-and (unsigned-bit-shift-right v 8) 255))
        (conj! (bit-and (unsigned-bit-shift-right v 16) 255))
        (conj! (bit-and (unsigned-bit-shift-right v 24) 255)))))


(defn- vec3-vector?
  [xs n]
  (and (vector? xs) (= n (count xs))
       (every? #(and (vector? %) (= 3 (count %)) (every? scene/finite-number? %)) xs)))


(defn- pack-geometry
  "Pack a triangle geometry into the shaders/mesh vertex layout (color is
   the material's sRGB base-color factor), plus 4-byte-aligned u16 or u32
   indices. Normals are required: the shader normalizes whatever it is given
   and a missing normal set has no faithful substitute; so are UVs on a
   textured geometry. Absent `:indices` generates sequential triangles when
   the vertex count is a positive multiple of 3; empty `:indices`, per-vertex
   `:colors`, and explicit `:double-sided? false` are refused fail-closed."
  [{:keys [topology vertices indices normals uvs] :as geometry} factor textured? path]
  (when-not (= :triangles topology)
    (refuse! :unsupported-scene-node (conj path :topology) :topology {:topology topology}))
  (when (contains? geometry :colors)
    (refuse! :unsupported-scene-node (conj path :colors) :colors
             {:reason :vertex-colors-unsupported}))
  (when (and (contains? geometry :double-sided?) (not (true? (:double-sided? geometry))))
    (refuse! :unsupported-scene-node (conj path :double-sided?) :double-sided?
             {:reason (if (false? (:double-sided? geometry))
                        :single-sided-culling-unsupported
                        :double-sided-invalid)
              :double-sided? (:double-sided? geometry)}))
  (when-not (and (vector? vertices) (vec3-vector? vertices (count vertices)))
    (refuse! :unsupported-scene-node (conj path :vertices) :vertices
             {:reason :vertices-invalid :vertices vertices}))
  (let [n (count vertices)]
    (when (zero? n)
      (refuse! :unsupported-scene-node (conj path :vertices) :vertices {:reason :vertices-empty}))
    (when-not (vec3-vector? normals n)
      (refuse! :unsupported-scene-node (conj path :normals) :normals
               {:reason :normals-required :normals normals}))
    (when (and textured?
               (not (and (vector? uvs) (= n (count uvs))
                         (every? #(and (vector? %) (= 2 (count %)) (every? scene/finite-number? %)) uvs))))
      (refuse! :unsupported-scene-node (conj path :uvs) :uvs
               {:reason :uvs-required :textured? textured?}))
    (let [tris (if (contains? geometry :indices)
                 (do
                   (when-not (and (vector? indices) (pos? (count indices))
                                  (every? #(and (vector? %) (= 3 (count %))
                                                (every? (fn [i] (and (integer? i) (<= 0 i (dec n)))) %))
                                          indices))
                     (refuse! :unsupported-scene-node (conj path :indices) :indices
                              {:reason (if (and (vector? indices) (empty? indices))
                                         :indices-empty
                                         :indices-invalid)
                               :triangles (when (vector? indices) (count indices))}))
                   indices)
                 (if (zero? (mod n 3))
                   (mapv vec (partition 3 (range n)))
                   (refuse! :unsupported-scene-node (conj path :indices) :indices
                            {:reason :indices-required :vertex-count n})))
          uv (fn [i] (if (and (vector? uvs) (< i (count uvs))) (nth uvs i) [0.0 0.0]))
          floats (mapcat (fn [i]
                           (let [[px py pz] (nth vertices i)
                                 [u v] (uv i)
                                 [nx ny nz] (nth normals i)]
                             [px py pz u v nx ny nz
                              (nth factor 0) (nth factor 1) (nth factor 2) (nth factor 3)]))
                         (range n))
          flat (vec (mapcat identity tris))
          short? (< (reduce max 0 flat) 65536)
          raw (persistent! (reduce (if short? push-u16-le! push-u32-le!)
                                   (transient [])
                                   flat))
          pad (mod (- 4 (mod (count raw) 4)) 4)]
      {:vertex-bytes (scene/pack-f32-bytes floats)
       :index-bytes (bytes/from-vector (into raw (repeat pad 0)))
       :index-format (if short? :uint16 :uint32)
       :index-count (count flat)
       :triangles tris})))


(defn- texture-put
  [id {:keys [rgba width height]}]
  (let [data (if (bytes/bytes? rgba) rgba (bytes/from-vector (vec rgba)))]
    {:dao.nao.wgpu/op :dao.nao.wgpu/resource
     :dao.nao.wgpu/action :put
     :dao.nao.wgpu/kind :texture
     :dao.nao.wgpu/id id
     :dao.nao.wgpu/format :rgba8unorm-srgb
     :dao.nao.wgpu/extent [width height 1]
     :dao.nao.wgpu/usage #{:sampled :copy-dst}
     :dao.nao.wgpu/data data
     :dao.nao.wgpu/layout {:bytes-per-row (* 4 width) :rows-per-image height}
     :dao.nao.wgpu/next-revision [1 0]}))


(defn- attachment-put
  [id format usage width height]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource
   :dao.nao.wgpu/action :put
   :dao.nao.wgpu/kind :texture
   :dao.nao.wgpu/id id
   :dao.nao.wgpu/format format
   :dao.nao.wgpu/extent [width height 1]
   :dao.nao.wgpu/usage usage
   :dao.nao.wgpu/next-revision [1 0]})


(defn- buffer-put
  "A buffer put whose initial contents travel as command data, so the buffer
   is also a copy destination."
  [id usage data]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource
   :dao.nao.wgpu/action :put
   :dao.nao.wgpu/kind :buffer
   :dao.nao.wgpu/id id
   :dao.nao.wgpu/size (bytes/length data)
   :dao.nao.wgpu/usage (conj usage :copy-dst)
   :dao.nao.wgpu/data data
   :dao.nao.wgpu/next-revision [1 0]})


(defn- texture-of
  "Resolve a base-color reference against the caller's texture map:
   `{:rgba :width :height}` of sRGB-encoded bytes. Absent or malformed
   refuses `:unresolved-texture-ref`; nothing is substituted."
  [textures address path]
  (let [{:keys [rgba width height] :as tex} (when (qualified-keyword? address) (get textures address))
        n (when (and (positive-u32? width) (positive-u32? height)) (* 4 width height))]
    (when-not (and (map? tex) n
                   (or (and (bytes/bytes? rgba) (= n (bytes/length rgba)))
                       (and (vector? rgba) (= n (count rgba)))))
      (refuse! :unresolved-texture-ref path :texture {:texture address}))
    {:rgba (if (bytes/bytes? rgba) rgba (bytes/from-vector (vec rgba)))
     :width width :height height}))


;; ---------------------------------------------------------------------------
;; Camera and lighting
;; ---------------------------------------------------------------------------

(defn- camera-of
  "Projection and world pose of the `:scene/camera` node camera-id views
   through, composed with its accumulated ancestor+own transform `camera-model`,
   at the offscreen extent's aspect ratio (or full portal destination aspect
   with NDC sub-frustum crop when `frustum-rect` is supplied)."
  [world camera-id camera-model extent frustum-rect path]
  (let [{:keys [op/kind projection near far] :as cam} (get-in world [:nodes camera-id])]
    (when-not (= :scene/camera kind)
      (refuse! :portal-camera-unresolved (conj path :camera) :camera
               {:reason :camera-unresolved :camera camera-id}))
    (when-not (= :perspective projection)
      (refuse! :unsupported-scene-node (conj path :camera) :projection
               {:reason :projection-unsupported :projection projection}))
    (when (some some? (map cam [:exposure-ev :focus-m :aperture-f :tone]))
      (refuse! :unsupported-scene-node (conj path :camera) :camera
               {:reason :camera-effects-unsupported
                :keys (vec (filter #(some? (get cam %)) [:exposure-ev :focus-m :aperture-f :tone]))}))
    (let [fov (:vertical-fov-deg cam)]
      (when-not (and (scene/finite-number? fov) (< 0.0 (double fov) 180.0)
                     (scene/finite-number? near) (scene/finite-number? far)
                     (< 0.0 (double near) (double far)))
        (refuse! :unsupported-scene-node (conj path :camera) :vertical-fov-deg
                 {:reason :camera-invalid :vertical-fov-deg fov :near near :far far}))
      (let [[width height] extent
            pose (pose-of cam (conj path :camera) :camera false)
            world-mat (scene/mat4-mul camera-model (pose->mat4 pose))
            view (scene/mat4-invert world-mat)
            aspect (if-let [[dw dh] (:dest frustum-rect)]
                     (/ (double dw) (double dh))
                     (/ (double width) (double height)))
            raw-vp (scene/build-camera {:camera3d/projection :perspective
                                        :camera3d/fov fov
                                        :camera3d/near near
                                        :camera3d/far far
                                        :camera3d/aspect aspect
                                        :camera3d/view-matrix view}
                                       width height)
            view-proj (if-let [{[dw dh] :dest [ox oy] :offset} frustum-rect]
                        (let [dw (double dw) dh (double dh)
                              cw (double width) ch (double height)
                              ox (double ox) oy (double oy)
                              sx (/ dw cw)
                              sy (/ dh ch)
                              tx (/ (- dw cw (* 2.0 ox)) cw)
                              ty (/ (+ (- ch dh) (* 2.0 oy)) ch)
                              crop (scene/mat4 sx 0.0 0.0 0.0
                                               0.0 sy 0.0 0.0
                                               0.0 0.0 1.0 0.0
                                               tx ty 0.0 1.0)]
                          (scene/mat4-mul crop raw-vp))
                        raw-vp)
            cam-pos [(double (nth world-mat 12))
                     (double (nth world-mat 13))
                     (double (nth world-mat 14))]]
        (when-not (and (every? scene/finite-number? view)
                       (every? scene/finite-number? view-proj)
                       (every? scene/finite-number? cam-pos))
          (refuse! :unsupported-scene-node (conj path :camera) :camera
                   {:reason :camera-matrix-invalid :near near :far far}))
        {:view-proj view-proj :position cam-pos}))))


(defn- light-of
  [{:keys [illuminance color] :as node} own-model path]
  (when (or (contains? node :shadows)
            (not (and (scene/finite-number? illuminance) (pos? (double illuminance)))))
    (refuse! :unsupported-scene-node path :illuminance
             {:reason :light-unsupported :illuminance illuminance :shadows (:shadows node)}))
  {:color (vec (take 3 (rgba-of (or color [1.0 1.0 1.0]) (conj path :color) :color)))
   :illuminance (double illuminance)
   :direction (world-direction own-model (pose-of node path :pose true) path)})


(defn- environment-of
  [node path]
  (when (some some? (map node [:probe :fog :bloom :ambient-occlusion :grade]))
    (refuse! :unsupported-scene-node path :scene/environment
             {:reason :environment-effects-unsupported
              :keys (vec (filter #(some? (get node %))
                                 [:probe :fog :bloom :ambient-occlusion :grade]))}))
  {:ambient (some-> (:ambient node) (rgba-of (conj path :ambient) :ambient) (->> (take 3) vec))
   :background (some-> (:background node) (rgba-of (conj path :background) :background))})


;; ---------------------------------------------------------------------------
;; Scene traversal
;; ---------------------------------------------------------------------------

(defn- node-at
  "The node a child reference names, or a refusal. Children are scoped
   references `[root-address node-id]` owned by the scene world's root."
  [world root-address ref]
  (when-not (and (vector? ref) (= 2 (count ref)) (world/node-id? (second ref)))
    (refuse! :unsupported-scene-node [] :children {:reason :invalid-reference :reference ref}))
  (let [[address id] ref]
    (when-not (= root-address address)
      (refuse! :unsupported-scene-node [:nodes id] :children
               {:reason :child-root-mismatch :reference ref}))
    (or (get-in world [:nodes id])
        (refuse! :unsupported-scene-node [:nodes id] :children
                 {:reason :unresolved-node-reference :reference ref}))))


(defn- check-opacity
  [node path]
  (when (and (contains? node :opacity)
             (not (and (scene/finite-number? (:opacity node)) (== 1.0 (double (:opacity node))))))
    (refuse! :unsupported-scene-node (conj path :opacity) :opacity {:opacity (:opacity node)})))


(defn- instance-geometry
  "The prototype an instance places, from the caller's closure of
   `:scene/geometry` definitions."
  [node closure path]
  (let [address (:prototype node)]
    (when-not (qualified-keyword? address)
      (refuse! :unsupported-scene-node (conj path :prototype) :prototype {:prototype address}))
    (let [proto (get closure address)]
      (when-not (and (map? proto) (= :scene/geometry (:op/kind proto)))
        (refuse! :unsupported-scene-node (conj path :prototype) :prototype
                 {:reason :prototype-unresolved :prototype address}))
      proto)))


(def ^:private instance-only-keys
  "Instance attributes the shaders/mesh program has no inputs for."
  [:skin :morphs :attributes])


(defn- walk
  "Depth-first, document-order traversal of the scene graph, accumulating
   `{:draws [...] :lights [...] :cameras [...] :environment}` under the
   composed model transform. Every unsupported node kind refuses."
  [world root-address closure model path ancestors acc ref]
  (let [node (node-at world root-address ref)
        id (second ref)
        path (conj path id)
        kind (:op/kind node)
        own-model (scene/mat4-mul model (transform->mat4 (:transform node) path))]
    (when (contains? ancestors id)
      (refuse! :unsupported-scene-node path :children {:reason :scene-cycle :node-id id}))
    (check-opacity node path)
    (case kind
      :scene/group
      (let [ancestors' (conj ancestors id)]
        (reduce (fn [acc child] (walk world root-address closure own-model path ancestors' acc child))
                acc (:children node)))

      (:scene/instance :scene/geometry)
      (let [instance? (= :scene/instance kind)
            _ (when (and instance? (some #(contains? node %) instance-only-keys))
                (refuse! :unsupported-scene-node path :scene/instance
                         {:reason :instancing-unsupported
                          :keys (vec (filter #(contains? node %) instance-only-keys))}))
            proto (if instance? (instance-geometry node closure path) node)
            material (material-of node path)
            declared-textures (vec (distinct (remove nil? [(:texture proto) (:texture material)])))]
        (update acc :draws conj
                {:node-id id
                 :path path
                 :model own-model
                 :geometry proto
                 :declared-textures declared-textures
                 :material (cond-> material (nil? (:texture material)) (assoc :texture (:texture proto)))}))

      :light/directional
      (update acc :lights conj (light-of node own-model path))

      :scene/camera
      (update acc :cameras conj {:id id :model own-model})

      :scene/environment
      (do (when (:environment acc)
            (refuse! :unsupported-scene-node path :scene/environment
                     {:reason :environment-duplicate :first (:environment-path acc)}))
          (-> acc (assoc :environment (environment-of node path)) (assoc :environment-path path)))

      :scene/panel
      (refuse! :unsupported-scene-node path :scene/panel {:reason :panel-unsupported})

      :view/portal
      (refuse! :nested-portal-unsupported path :view/portal {:reason :portal-inside-scene})

      (:scene/instances :light/point :light/spot)
      (refuse! :unsupported-scene-node path kind {:reason :node-kind-unsupported :op/kind kind})

      (:ui/group :ui/image :vector/shape :text/paragraph :meta/region :view/surface :media/picture)
      (refuse! :unsupported-ui-node path kind {:reason :ui-inside-scene :op/kind kind})

      (refuse! :unsupported-scene-node path :op/kind {:reason :node-kind-unknown :op/kind kind}))))


;; ---------------------------------------------------------------------------
;; Lowering
;; ---------------------------------------------------------------------------

(defn- lighting-bytes
  "The shaders/mesh Lighting storage block: camera_count, specular,
   emissive_enabled, then one 48-byte Light record per light (minimum one
   zeroed dummy Light when logical count is 0, giving a 96-byte minimum
   binding per docs/design/dao.postgraphics.v10.md §6). Colors are authored
   sRGB with intensity in w; specular is linear; vectors are unit directions
   from surface to light. `emissive_enabled.w` of 1 enables lighting;
   emissive RGB is zero. `camera_count.w` is the logical number of Light
   records the shader loops over, the ambient record first."
  [camera-position {:keys [specular shininess]} ambient lights]
  (let [logical-count (+ (count lights) (if ambient 1 0))
        records (if (zero? logical-count)
                  (repeat 12 0.0)
                  (concat
                    (when ambient (concat ambient [1.0] [0.0 0.0 0.0 0.0] [-1.0 0.0 0.0 0.0]))
                    (mapcat (fn [{:keys [color illuminance direction]}]
                              (concat (conj color illuminance) (conj direction 0.0) [1.0 0.0 0.0 0.0]))
                            lights)))]
    (scene/pack-f32-bytes
      (concat camera-position [(double logical-count)]
              specular [shininess]
              [0.0 0.0 0.0 1.0]
              records))))


(defn- mesh-buffer-id
  [scope i suffix]
  (into scope [:mesh i suffix]))


(defn- texture-id
  "The resource id of a base-color texture put: the caller's address as the
   qualified keyword it is, like the other id parts."
  [scope address]
  (into scope [:texture address]))


(defn scene-programs
  "Static descriptor of the lit textured mesh program in the shape
   `composer/link` expects in `:setup` (no epoch or request; the arbiter
   numbers them). The WGSL is `shaders/mesh/emit` reused byte-identically."
  []
  (let [wgsl (mesh/emit {:target :linear :image :linear})]
    [{:dao.nao.wgpu/op :dao.nao.wgpu/program
      :dao.nao.wgpu/id program-id
      :dao.nao.wgpu/wgsl wgsl
      :dao.nao.wgpu/digest (jing/blake3 wgsl)
      :dao.nao.wgpu/bindings [[[0 0] :uniform #{:vertex} {:min-size 192}]
                              [[1 0] :texture #{:fragment} {:sample :float :dim :2d}]
                              [[1 1] :sampler #{:fragment} {:kind :filtering}]
                              [[2 0] :read-only-storage #{:fragment} {:min-size 96}]]
      :dao.nao.wgpu/vertex [vertex-layout]}]))


(defn lower-scene-world
  "Lower the Layer 1 3D World `world` rooted at the `:scene/group` node
   `root-id`, viewed through the `:scene/camera` node `camera-id`, onto
   canonical dao.nao.wgpu commands.

   opts:
     :camera-id      node id of the `:scene/camera`; default the single camera
                     encountered under the scene group
     :extent         positive integer `[width height]` of the offscreen
                     attachments; the camera takes its aspect from it
     :scope          attempt-local resource id prefix (vector of at most 12
                     keywords, strings or u32s); every emitted resource id
                     extends it, so the caller retires them after settlement
     :textures       `{qualified-keyword {:rgba <bytes|vector> :width :height}}`
                     of sRGB-encoded base-color uploads; an absent reference
                     refuses `:unresolved-texture-ref`
     :closure        `{qualified-keyword <scene/geometry node>}` of prototype
                     definitions the instances place
     :depth-compare  command/enums `:compare` (default `:less-equal`)
     :depth-clear    attachment clear depth, 0.0 to 1.0 (default 1.0; pass 0.0
                     for the reverse compares `:greater` / `:greater-equal`)
     :programs       program descriptors to include (default `scene-programs`)

   Answers `{:status :ok :setup [...] :step <render step> :resources [...]
   :scene <lowered state> :diagnostics []}` or
   `{:status :refused :reason kw :diagnostics [...]}` with nothing emitted."
  [world root-id opts]
  (try
    (let [{:keys [camera-id extent scope textures closure depth-compare depth-clear programs frustum-rect]
           :or {depth-compare default-depth-compare depth-clear 1.0 textures {} closure {}}}
          opts
          root-address (get world world/world-key)
          root (get-in world [:nodes root-id])
          _ (when-not (and (map? world) (qualified-keyword? root-address) (world/node-id? root-id)
                           (= :scene/group (:op/kind root)))
              (refuse! :portal-root-kind [:nodes root-id] :root
                       {:reason :root-not-scene-group :root-id root-id}))
          _ (when-not (and (vector? extent) (= 2 (count extent)) (every? positive-u32? extent))
              (refuse! :invalid-portal-extent [:space :extent] :extent {:extent extent}))
          _ (when-not (contains? (get command/enums :compare) depth-compare)
              (refuse! :unsupported-depth-compare [] :depth-compare {:depth-compare depth-compare}))
          _ (when-not (and (scene/finite-number? depth-clear) (<= 0.0 (double depth-clear) 1.0))
              (refuse! :invalid-portal-extent [] :depth-clear {:depth-clear depth-clear}))
          scope (vec scope)
          _ (when-not (and (vector? scope) (<= 1 (count scope) 12)
                           (every? #(or (keyword? %) (string? %) (and (integer? %) (<= 0 % 4294967295))) scope))
              (refuse! :invalid-portal-extent [] :scope {:scope scope}))
          walked (walk world root-address closure (scene/identity-mat4) [root-address root-id] #{}
                       {:draws [] :lights [] :cameras []} [root-address root-id])
          cam-entry (let [cams (:cameras walked)]
                      (cond
                        (some? camera-id)
                        (or (first (filter #(= camera-id (:id %)) cams))
                            (refuse! :portal-camera-unresolved [:nodes root-id] :camera
                                     {:reason :camera-unreachable :camera camera-id :cameras (mapv :id cams)}))
                        (= 1 (count cams)) (first cams)
                        :else (refuse! :portal-camera-unresolved [:nodes root-id] :camera
                                       {:reason :camera-ambiguous-or-missing :cameras (mapv :id cams)})))
          camera (camera-of world (:id cam-entry) (:model cam-entry) extent frustum-rect [root-address root-id])
          ambient (get-in walked [:environment :ambient])
          lights (vec (:lights walked))
          draws (vec (map-indexed
                       (fn [i {:keys [node-id path model geometry material declared-textures]}]
                         ;; Rule A7: validate every declared texture reference (prototype and
                         ;; material) before choosing the effective draw texture so a shadowed
                         ;; unresolved prototype reference can never escape validation.
                         (doseq [addr declared-textures]
                           (texture-of textures addr path))
                         (let [texture (when (:texture material)
                                         (texture-of textures (:texture material) path))
                               packed (pack-geometry geometry (:factor material) (some? texture) path)]
                           (assoc packed
                                  :index i :node-id node-id :path path
                                  :model model
                                  :mvp (scene/mat4-mul (:view-proj camera) model)
                                  :inverse-model (scene/mat4-invert model)
                                  :factor (:factor material)
                                  :specular (:specular material)
                                  :shininess (:shininess material)
                                  :texture texture
                                  :texture-address (:texture material)
                                  :vertices (:vertices geometry)
                                  :uvs (:uvs geometry)
                                  :normals (:normals geometry)
                                  :triangles (:triangles packed))))
                       (:draws walked)))
          [width height] extent
          untextured? (boolean (some #(nil? (:texture %)) draws))
          texture-addresses (into [] (distinct) (keep :texture-address draws))
          clear (if-let [bg (get-in walked [:environment :background])]
                  (scene/srgb->linear bg)
                  [0.0 0.0 0.0 1.0])
          color-id (into scope [:color])
          depth-id (into scope [:depth])
          white-id (into scope [:white])
          setup (vec (concat
                       [(attachment-put color-id color-format #{:render-attachment :sampled} width height)
                        (attachment-put depth-id depth-format #{:render-attachment} width height)]
                       (when untextured?
                         [(texture-put white-id {:rgba (bytes/from-vector white-rgba) :width 1 :height 1})])
                       (map (fn [address]
                              (texture-put (texture-id scope address)
                                           (texture-of textures address [:textures address])))
                            texture-addresses)
                       (mapcat (fn [d]
                                 (let [i (:index d)]
                                   [(buffer-put (mesh-buffer-id scope i :vertices) #{:vertex} (:vertex-bytes d))
                                    (buffer-put (mesh-buffer-id scope i :indices) #{:index} (:index-bytes d))
                                    (buffer-put (mesh-buffer-id scope i :matrices) #{:uniform}
                                                (scene/pack-f32-bytes (concat (:mvp d) (:model d) (:inverse-model d))))
                                    (buffer-put (mesh-buffer-id scope i :lighting) #{:storage}
                                                (lighting-bytes (:position camera) d ambient lights))]))
                               draws)
                       (or programs (scene-programs))))
          ops (mapv (fn [d]
                      (let [i (:index d)]
                        {:program program-id
                         :entry {:vertex "vs_main" :fragment "fs_main"}
                         :state {:topology :triangle-list :cull :none :front-face :ccw
                                 :targets [{:format color-format}]
                                 :depth-stencil {:format depth-format :compare depth-compare :write? true}}
                         :vertices {0 {:resource (mesh-buffer-id scope i :vertices)}}
                         :index {:resource (mesh-buffer-id scope i :indices) :format (:index-format d)}
                         :bind {[0 0] {:resource (mesh-buffer-id scope i :matrices)}
                                [1 0] {:resource (if (:texture-address d)
                                                   (texture-id scope (:texture-address d))
                                                   white-id)}
                                [1 1] {:sampler {:min :linear :mag :linear :mipmap :linear
                                                 :address-u :clamp-to-edge :address-v :clamp-to-edge}}
                                [2 0] {:resource (mesh-buffer-id scope i :lighting)}}
                         :dao.nao.wgpu/stencil-reference 0
                         :viewport [0.0 0.0 (double width) (double height) 0.0 1.0]
                         :draw {:indexed? true :count (:index-count d) :instances 1}}))
                    draws)
          step {:kind :render
                :colors [{:target {:resource color-id :dao.nao.wgpu/next-revision [2 0]}
                          :load :clear :clear clear :store :store}]
                :depth-stencil {:target {:resource depth-id :dao.nao.wgpu/next-revision [2 0]}
                                :depth-load :clear :depth-clear (double depth-clear) :depth-store :store}
                :ops ops}
          resources (vec (keep #(when (= :dao.nao.wgpu/resource (:dao.nao.wgpu/op %))
                                  (:dao.nao.wgpu/id %))
                               setup))]
      {:status :ok
       :setup setup
       :step step
       :resources resources
       :scene {:extent extent
               :depth-compare depth-compare
               :depth-clear (double depth-clear)
               :background (or (get-in walked [:environment :background]) [0.0 0.0 0.0 1.0])
               :clear clear
               :view-proj (:view-proj camera)
               :camera-pos (:position camera)
               :ambient ambient
               :lights lights
               :draws (mapv #(select-keys % [:index :node-id :path :model :mvp :inverse-model :factor
                                             :specular :shininess :texture :vertices :uvs :normals :triangles])
                            draws)}
       :diagnostics []})
    (catch #?(:cljd Object :cljs :default :default Exception) e
      (refused world root-id e))))


;; ---------------------------------------------------------------------------
;; CPU-rasterizer descriptors
;; ---------------------------------------------------------------------------

(defn- unit
  [v]
  (scene/vec3-normalize v))


(def ^:private clamp01
  (fn [c] (max 0.0 (min 1.0 (double c)))))


(defn- texel-byte-at
  [rgba idx]
  (if (bytes/bytes? rgba)
    (bytes/get rgba idx)
    (nth rgba idx)))


(defn- sample-linear
  "The texel `shaders/mesh` samples from an `:rgba8unorm-srgb` base-color
   view: WebGPU normalized bilinear CLAMP_TO_EDGE with per-texel sRGB->linear
   decoding BEFORE filtering interpolation, matching hardware sRGB sampling."
  [{:keys [rgba width height]} u v]
  (let [w (int width)
        h (int height)
        u' (max 0.0 (min 1.0 (double u)))
        v' (max 0.0 (min 1.0 (double v)))
        tx (- (* u' (double w)) 0.5)
        ty (- (* v' (double h)) 0.5)
        x0 (int (scene/mfloor tx))
        y0 (int (scene/mfloor ty))
        fx (- tx (double x0))
        fy (- ty (double y0))
        texel (fn [x y]
                (let [cx (max 0 (min (dec w) x))
                      cy (max 0 (min (dec h) y))
                      off (* 4 (+ cx (* w cy)))
                      srgb [(/ (double (texel-byte-at rgba off)) 255.0)
                            (/ (double (texel-byte-at rgba (+ off 1))) 255.0)
                            (/ (double (texel-byte-at rgba (+ off 2))) 255.0)
                            (/ (double (texel-byte-at rgba (+ off 3))) 255.0)]
                      lin (scene/srgb->linear srgb)]
                  [(nth lin 0) (nth lin 1) (nth lin 2) (nth srgb 3)]))
        a (texel x0 y0)
        b (texel (inc x0) y0)
        c (texel x0 (inc y0))
        d (texel (inc x0) (inc y0))
        w00 (* (- 1.0 fx) (- 1.0 fy))
        w10 (* fx (- 1.0 fy))
        w01 (* (- 1.0 fx) fy)
        w11 (* fx fy)]
    (mapv (fn [i]
            (+ (* (nth a i) w00) (* (nth b i) w10)
               (* (nth c i) w01) (* (nth d i) w11)))
          [0 1 2 3])))


(defn- mesh-shader-shade
  "Mirror of `shaders/mesh` `fs_main` for one fragment: linear texel times the
   decoded vertex color, Blinn-Phong over the ambient and directional records
   of the Lighting block (`pow(max(n.h, 1e-6), shininess)`), straight alpha,
   result clamped and encoded to sRGB as the `:rgba8unorm-srgb` attachment
   would store it."
  [{:keys [specular shininess texture]} ambient lights camera-pos]
  (fn [uv normal world-pos color]
    (let [texel (if texture
                  (sample-linear texture (nth uv 0) (nth uv 1))
                  [1.0 1.0 1.0 1.0])
          base (mapv * (take 3 texel) (take 3 (scene/srgb->linear color)))
          n (unit normal)
          view (unit (scene/vec3-sub camera-pos world-pos))
          ambient-energy (if ambient (take 3 (scene/srgb->linear (conj (vec ambient) 1.0))) [0.0 0.0 0.0])
          [dr dg db sr sg sb]
          (reduce (fn [[dr dg db sr sg sb] {:keys [color illuminance direction]}]
                    (let [energy (mapv #(* % illuminance) (take 3 (scene/srgb->linear (conj (vec color) 1.0))))
                          n-l (max 0.0 (scene/dot3 n direction))
                          nh (max (scene/dot3 n (unit (scene/vec3-add direction view))) 1.0e-6)
                          spec (scene/mpow nh shininess)]
                      [(+ dr (* (nth energy 0) n-l)) (+ dg (* (nth energy 1) n-l)) (+ db (* (nth energy 2) n-l))
                       (+ sr (* (nth energy 0) spec)) (+ sg (* (nth energy 1) spec)) (+ sb (* (nth energy 2) spec))]))
                  [0.0 0.0 0.0 0.0 0.0 0.0]
                  lights)
          result [(+ (* (nth base 0) (+ (nth ambient-energy 0) dr)) (* (nth specular 0) sr))
                  (+ (* (nth base 1) (+ (nth ambient-energy 1) dg)) (* (nth specular 1) sg))
                  (+ (* (nth base 2) (+ (nth ambient-energy 2) db)) (* (nth specular 2) sb))]
          srgb (scene/linear->srgb (conj result 1.0))]
      [(clamp01 (nth srgb 0)) (clamp01 (nth srgb 1)) (clamp01 (nth srgb 2))
       (clamp01 (* (nth texel 3) (nth color 3)))])))


(defn- raster-vertex
  "A `scene/rasterize-triangle!` vertex from a clip-space position and its
   `[uv normal world-pos color]` bundle, projected at the offscreen extent."
  [clip bundle width height]
  (let [proj (scene/clip->screen clip width height)
        [uv normal world-pos color] bundle]
    {:x (:screen-x proj) :y (:screen-y proj) :z (:z-ndc proj) :inv-w (:inv-w proj)
     :uv uv :normal normal :world-pos world-pos :color color}))


(defn- prepare-mesh-vertex
  "Transform an object-space vertex into clip space plus its world-space
   lighting bundle `[uv normal world-pos color]`, keeping the transformed
   normal UNNORMALIZED until fragment shading to match `mesh.wgsl:125,133`."
  [mvp model-m normal-m vert [uv obj-normal _obj-pos color]]
  (let [[vx vy vz] vert
        world-pos [(+ (* (nth model-m 0) vx)
                      (* (nth model-m 4) vy)
                      (* (nth model-m 8) vz)
                      (nth model-m 12))
                   (+ (* (nth model-m 1) vx)
                      (* (nth model-m 5) vy)
                      (* (nth model-m 9) vz)
                      (nth model-m 13))
                   (+ (* (nth model-m 2) vx)
                      (* (nth model-m 6) vy)
                      (* (nth model-m 10) vz)
                      (nth model-m 14))]
        normal (scene/apply-normal-matrix normal-m obj-normal)]
    {:clip (scene/clip-coords mvp vert)
     :bundle [uv normal world-pos color]}))


(defn scene-world-cpu-draws
  "CPU-rasterizer descriptors from a successful `lower-scene-world` result,
   derived from the same lowered state the GPU commands carry.

   `{:extent [w h] :depth-compare :depth-clear :background :triangles :draws}`
   where each triangle `{:v0 :v1 :v2 :draw}` is near/far/w clipped and
   projected at the offscreen extent, ready for
   `(scene/rasterize-triangle! v0 v1 v2 sink)` with
   `:shade-fn (:shade-fn (nth draws draw))`, `:depth-compare`, `:viewport-w`,
   `:viewport-h`, a clear-value-initialised depth buffer and a background
   fill. Each draw also carries its plain data (`:mvp :model :factor
   :specular :shininess :texture :triangles`) for independent oracles."
  [lowered]
  (let [{:keys [extent depth-compare depth-clear camera-pos ambient lights draws]} (:scene lowered)
        [width height] extent
        draws (mapv (fn [d]
                      (assoc d
                             :shade-fn (mesh-shader-shade d ambient lights camera-pos)
                             :depth-compare depth-compare))
                    draws)
        triangles (vec (mapcat
                         (fn [d]
                           (let [normal-m (scene/normal-matrix (:model d))
                                 attrs (fn [i]
                                         [(or (nth (:uvs d) i [0.0 0.0]) [0.0 0.0])
                                          (nth (:normals d) i)
                                          (nth (:vertices d) i)
                                          (:factor d)])
                                 vertex (fn [i]
                                          (prepare-mesh-vertex (:mvp d) (:model d) normal-m
                                                               (nth (:vertices d) i) (attrs i)))]
                             (keep (fn [tri]
                                     (let [p0 (vertex (nth tri 0))
                                           p1 (vertex (nth tri 1))
                                           p2 (vertex (nth tri 2))]
                                       (mapv (fn [{[c0 c1 c2] :verts [b0 b1 b2] :attrs}]
                                               {:v0 (raster-vertex c0 b0 width height)
                                                :v1 (raster-vertex c1 b1 width height)
                                                :v2 (raster-vertex c2 b2 width height)
                                                :draw (:index d)})
                                             (scene/clip-triangle-depth-attrs (:clip p0) (:clip p1) (:clip p2)
                                                                              (:bundle p0) (:bundle p1) (:bundle p2)))))
                                   (:triangles d))))
                         draws))]
    {:extent extent
     :depth-compare depth-compare
     :depth-clear depth-clear
     :background (:background (:scene lowered))
     :triangles (vec (apply concat triangles))
     :draws draws}))
