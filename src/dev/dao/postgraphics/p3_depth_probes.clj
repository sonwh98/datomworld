(ns dao.postgraphics.p3-depth-probes
  "The depth probes dao.postgraphics.v11.md §9 asks its workloads to include:
   a triangle crossing the near plane, shapes under an off-centre frustum and
   a shadow map a receiver compares against. Each probe is flat colour decided
   by clipping, a depth test or a shadow comparison; nothing is shaded, so
   every host owes the CPU reference the same codes. The reference rasterizes
   the same triangles in binary64 and refuses any scene in which a pixel
   centre's coverage, depth or texel decision rests on a difference thinner
   than a margin, which keeps a float32 host on the reference's side of every
   decision. \"Asymmetric orientation\" is read here as an off-centre frustum;
   the reading is this harness's and awaits the Architect's."
  (:require [clojure.string :as str]
            [dao.host.bytes :as bytes]
            [dao.postgraphics.p2-trace :as trace]
            [dao.stream.base64 :as base64]))


;; Numbers the shader and the reference share, as float32 holds them


(defn- f32
  [x]
  (double (float x)))


(defn- literal
  [x]
  (str (f32 x)))


(defn- points
  [& xyz]
  (mapv #(mapv f32 %) xyz))


(defn- rounded
  [rows]
  (mapv #(mapv f32 %) rows))


(def ^:private cell [64 36])
(def ^:private shadow-side 32)
(def ^:private edge-margin 1e-3)
(def ^:private depth-margin 1e-5)
(def ^:private texel-margin 1e-3)
(def ^:private bias 1e-4)


(def ^:private depth-state
  {:depth-stencil {:format :depth32float :compare :less :write? true}})


;; Projections, as rows multiplying [x y z 1]


(defn- perspective
  "An eye looking down +z, depth 0 at near and 1 at far."
  [l r b t n f]
  [[(/ (* 2 n) (- r l)) 0 (/ (+ r l) (- r l)) 0]
   [0 (/ (* 2 n) (- t b)) (/ (+ t b) (- t b)) 0]
   [0 0 (/ f (- f n)) (- (/ (* n f) (- f n)))]
   [0 0 1 0]])


(defn- orthographic
  [l r b t n f]
  [[(/ 2 (- r l)) 0 0 (- (/ (+ r l) (- r l)))]
   [0 (/ 2 (- t b)) 0 (- (/ (+ t b) (- t b)))]
   [0 0 (/ 1 (- f n)) (- (/ n (- f n)))]
   [0 0 0 1]])


(defn- clip-point
  [rows [x y z]]
  (mapv (fn [[a b c d]] (+ (* a x) (* b y) (* c z) d)) rows))


(defn- product
  "a after b."
  [a b]
  (rounded (mapv (fn [row]
                   (mapv (fn [j] (reduce + (map #(* %1 (nth %2 j)) row b))) (range 4)))
                 a)))


(defn- cross3
  [[ax ay az] [bx by cz]]
  [(- (* ay cz) (* az by)) (- (* az bx) (* ax cz)) (- (* ax by) (* ay bx))])


(defn- unit
  [v]
  (let [n (Math/sqrt (reduce + (map * v v)))]
    (mapv #(/ % n) v)))


;; Scenes


(def ^:private near-camera
  (rounded (perspective -1 1 -0.5625 0.5625 1 20)))


(def ^:private near-back
  [(points [-3 -2 4] [5 -2 4] [-1 5 4]) [51 120 186]])


(def ^:private near-front
  "A plane through the near plane near x = 0: the half behind it is clipped
   away and the cut is the visible edge of what remains."
  [(points [-2.5 -1.6 -0.25] [3.2 -1.6 2.6] [-1.05 2.7 0.5]) [237 89 38]])


(def ^:private frustum-camera
  (rounded (perspective -0.3 0.7 -0.2 0.8 0.5 12)))


(defn- square
  "Four corners of a square about a centre, turned in its own xy plane."
  [centre half turn]
  (let [c (Math/cos (Math/toRadians turn))
        s (Math/sin (Math/toRadians turn))]
    (apply points
           (map (fn [[u v]]
                  [(+ (centre 0) (* half (- (* c u) (* s v))))
                   (+ (centre 1) (* half (+ (* s u) (* c v))))
                   (centre 2)])
                [[1 1] [-1 1] [-1 -1] [1 -1]]))))


(defn- triangles
  "A convex quadrilateral as the two triangles a list draws."
  [[a b c d]]
  [[a b c] [a c d]])


(def ^:private frustum-near
  [(square [-1 -0.6 2] 0.6 -15) [58 160 110]])


(def ^:private frustum-far
  [(square [-0.3 -0.2 3] 0.75 25) [214 178 60]])


(def ^:private ground-bounds [-2 2 -1.125 1.125 0 4])


(def ^:private ground-camera
  (rounded (apply orthographic ground-bounds)))


(def ^:private ground-z 2)


(def ^:private ground
  (points [-4 -3 ground-z] [7 -3 ground-z] [-4 8 ground-z]))


(def ^:private occluder
  (square [0.1 0.05 1] 0.6 20))


(def ^:private occluder-codes [198 70 84])
(def ^:private lit [226 214 170])
(def ^:private umbra [74 62 118])
(def ^:private clear [20 23 41])


(def ^:private light-frame
  "Right, up and forward rows of a light over the camera's shoulder, tilted
   only in the xz plane so its texel grid stays square to the ground's pixel
   grid, measured from an origin behind the scene."
  (let [forward (unit [0.9 0 1])
        right (unit (cross3 forward [0 1 0]))
        origin [-1.8 0 -2]]
    (conj (mapv (fn [axis]
                  (conj (mapv f32 axis) (f32 (- (reduce + (map * axis origin))))))
                [right (cross3 right forward) forward])
          [0.0 0.0 0.0 1.0])))


(def ^:private light-projection
  "The light's orthographic frame. In u it spans exactly the visible ground,
   in v four units: a texel is then two pixels on two, offset by a quarter,
   and no ground pixel centre rests near a texel boundary."
  (let [[ua] (clip-point light-frame [-2 0 ground-z])
        [ub] (clip-point light-frame [2 0 ground-z])]
    (product (rounded (orthographic (min ua ub) (max ua ub) -2 2 2.5 6)) light-frame)))


(defn- ground-light
  "A ground pixel centre of one viewport in the light frame of a projection."
  [rows vx i j]
  (let [[l r b t] ground-bounds]
    (clip-point rows
                [(+ l (/ (* (+ (- i vx) 0.5) (- r l)) (cell 0)))
                 (- t (/ (* (+ j 0.5) (- t b)) (cell 1)))
                 ground-z])))


;; Shader text


(defn- affine
  "A clip row as a shader expression in x, y and z."
  [row]
  (let [terms (keep (fn [[k v]]
                      (when-not (zero? k) (if v (str (literal k) "*" v) (literal k))))
                    (map vector row ["x" "y" "z" nil]))]
    (if (seq terms) (str/join " + " terms) "0.0")))


(defn- clip-expression
  [rows]
  (str "vec4f(" (str/join ", " (map affine rows)) ")"))


(defn- read-point
  "The vertex prelude naming a point's coordinates x, y and z."
  [shape]
  (str "  let p = array(" (str/join "," (map #(str "vec3f(" (str/join "," (map num %)) ")") shape))
       ")[i];\n  let x = p.x; let y = p.y; let z = p.z;\n"))


(defn- colour-expression
  [codes]
  (str "vec4f(" (str/join "," (map #(literal (/ % 255)) codes)) ", 1.0)"))


(defn- flat-program
  "Fixed points through a projection, one flat colour."
  [id rows shape codes]
  (trace/program id
                 (str "@vertex fn vs(@builtin(vertex_index) i:u32) -> @builtin(position) vec4f {\n"
                      (read-point shape)
                      "  return " (clip-expression rows) ";\n"
                      "}\n"
                      "@fragment fn fill() -> @location(0) vec4f { return " (colour-expression codes) "; }")
                 [] []))


(defn- ground-program
  "The ground placed by the camera; its fragment reads the shadow map at the
   light-space position interpolated from the vertices."
  [ground]
  (trace/program :probe/ground
                 (str "struct Varyings { @builtin(position) position: vec4f, @location(0) light: vec4f };\n"
                      "@vertex fn vs(@builtin(vertex_index) i:u32) -> Varyings {\n"
                      (read-point ground)
                      "  var v: Varyings;\n"
                      "  v.position = " (clip-expression ground-camera) ";\n"
                      "  v.light = " (clip-expression light-projection) ";\n"
                      "  return v;\n"
                      "}\n"
                      "@group(0) @binding(0) var shadow_map: texture_depth_2d;\n"
                      "@fragment fn receiver(@location(0) light: vec4f) -> @location(0) vec4f {\n"
                      "  let uv = vec2f(light.x * 0.5 + 0.5, 0.5 - light.y * 0.5) * " (literal shadow-side) ";\n"
                      "  let stored = textureLoad(shadow_map, vec2i(uv), 0);\n"
                      "  return select(" (colour-expression lit) ", " (colour-expression umbra)
                      ", light.z > stored + " (literal bias) ");\n"
                      "}")
                 [[[0 0] :texture #{:fragment} {:sample :depth :dim :2d}]] []))


;; The reference


(defn- screen
  "[x y depth] of a clip point in a viewport, y down."
  [[vx vy vw vh] [x y z w]]
  [(+ vx (* vw (+ 0.5 (* 0.5 (/ x w)))))
   (+ vy (* vh (- 0.5 (* 0.5 (/ y w)))))
   (/ z w)])


(def ^:private clip-faces
  "The clip volume's faces; a clip point is inside when no form is negative."
  [[1 0 0 1] [-1 0 0 1] [0 1 0 1] [0 -1 0 1] [0 0 1 0] [0 0 -1 1]])


(defn- clip-polygon
  "Sutherland-Hodgman against every face."
  [polygon]
  (reduce (fn [polygon face]
            (if (< (count polygon) 3)
              polygon
              (let [side (fn [p] (reduce + (map * face p)))
                    meet (fn [p q]
                           (let [t (/ (side p) (- (side p) (side q)))]
                             (mapv #(+ %1 (* t (- %2 %1))) p q)))]
                (vec (mapcat (fn [[p q]]
                               (let [sp (side p)
                                     sq (side q)]
                                 (cond (neg? sp) (if (neg? sq) [] [(meet p q) q])
                                       (neg? sq) [(meet p q)]
                                       :else [q])))
                             (map vector polygon (concat (rest polygon) [(first polygon)])))))))
          polygon clip-faces))


(defn- area
  "Twice the signed area of a screen polygon."
  [polygon]
  (reduce + (map (fn [[ax ay] [bx by]] (- (* ax by) (* ay bx)))
                 polygon (concat (rest polygon) [(first polygon)]))))


(defn- distances
  "A point's distance in pixels from each edge of a convex screen polygon,
   positive towards the inside."
  [polygon px py]
  (let [side (if (pos? (area polygon)) 1.0 -1.0)]
    (map (fn [[ax ay] [bx by]]
           (let [ex (- bx ax)
                 ey (- by ay)]
             (* side (/ (- (* ex (- py ay)) (* ey (- px ax)))
                        (Math/sqrt (+ (* ex ex) (* ey ey)))))))
         polygon (concat (rest polygon) [(first polygon)]))))


(defn- covered?
  "True, false or nil when a distance within the margin leaves it undecided."
  [sides]
  (cond (every? #(> % edge-margin) sides) true
        (some #(< % (- edge-margin)) sides) false
        :else nil))


(defn- depth-plane
  "Depth over a planar screen polygon is affine: [a b c] for a*x + b*y + c."
  [[p q :as polygon]]
  (let [far (apply max-key (fn [v]
                             (Math/abs (- (* (- (q 0) (p 0)) (- (v 1) (p 1)))
                                          (* (- (q 1) (p 1)) (- (v 0) (p 0))))))
                   (nnext polygon))
        det (- (* (- (q 0) (p 0)) (- (far 1) (p 1)))
               (* (- (far 0) (p 0)) (- (q 1) (p 1))))
        a (/ (- (* (- (q 2) (p 2)) (- (far 1) (p 1)))
                (* (- (far 2) (p 2)) (- (q 1) (p 1))))
             det)
        b (/ (- (* (- (q 0) (p 0)) (- (far 2) (p 2)))
                (* (- (far 0) (p 0)) (- (q 2) (p 2))))
             det)]
    [a b (- (p 2) (* a (p 0)) (* b (p 1)))]))


(defn- span
  "Pixel indices whose centres come near a range of coordinates."
  [values limit]
  (range (max 0 (dec (int (Math/floor (apply min values)))))
         (min limit (+ 2 (int (Math/ceil (apply max values)))))))


(defn- frame
  [width height codes]
  {:width width :height height :depth (double-array (* width height) 1.0)
   :colour (when codes
             (bytes/from-vector
               (vec (mapcat #(conj (vec %) 255) (repeat (* width height) codes)))))})


(defn- draw!
  "Rasterize flat triangles as the GPU does: clip, then decide coverage and
   the depth test at each pixel centre, in order. shade receives the centre
   and its depth and returns the codes to write, or nil to write nothing."
  [{:keys [width height depth colour]} projection [vx vy vw vh] what shade polygons]
  (doseq [[shape codes] polygons
          :let [polygon (->> shape
                             (mapv #(clip-point projection %))
                             clip-polygon
                             (map #(screen [vx vy vw vh] %)))]
          :when (>= (count polygon) 3)
          :let [[a b c] (depth-plane polygon)]]
    (doseq [i (span (map first polygon) width)
            j (span (map second polygon) height)
            :let [px (+ i 0.5)
                  py (+ j 0.5)
                  sides (distances polygon px py)]
            :when (not (false? (covered? sides)))]
      (when (nil? (covered? sides))
        (throw (ex-info "A pixel centre's coverage rests on less than the edge margin"
                        {:scene what :pixel [i j] :distances (vec sides)})))
      (let [z (+ (* a px) (* b py) c)
            k (+ i (* width j))
            e (aget ^doubles depth k)]
        (when (< (Math/abs (- z e)) depth-margin)
          (throw (ex-info "A depth decision rests on less than the depth margin"
                          {:scene what :pixel [i j] :depth z :stored e})))
        (when (< z e)
          (aset ^doubles depth k z)
          (when-let [out (and colour (shade i j z codes))]
            (doseq [channel (range 3)]
              (bytes/set! colour (+ (* 4 k) channel) (out channel)))))))))


(defn- shadowed?
  "Whether the shadow map shadows a ground pixel centre. The reference and
  the shader both compare the light-space depth of that centre with what the
  map stored there, less the bias: the camera-space depth of the receiver
  says nothing about how far it is from the light."
  [shadow-map vx i j]
  (let [[u v light-z] (ground-light light-projection vx i j)
        tx (* (+ 0.5 (* 0.5 u)) shadow-side)
        ty (* (- 0.5 (* 0.5 v)) shadow-side)
        ix (int (Math/floor tx))
        iy (int (Math/floor ty))]
    (when-not (and (<= 0 ix shadow-side) (<= 0 iy shadow-side)
                   (> (min (- tx ix) (- (inc ix) tx) (- ty iy) (- (inc iy) ty)) texel-margin))
      (throw (ex-info "A ground pixel centre samples the shadow map near a boundary"
                      {:pixel [i j] :texel [tx ty]})))
    (let [stored (aget ^doubles shadow-map (+ ix (* shadow-side iy)))
          d (- light-z bias stored)]
      (when (< (Math/abs d) depth-margin)
        (throw (ex-info "A shadow decision rests on less than the depth margin"
                        {:pixel [i j] :depth light-z :stored stored})))
      (pos? d))))


;; The program


(defn- generation
  "The custody generation of a resource: its position among the puts."
  [commands id]
  (inc (some (fn [i] (when (= id (:dao.nao.wgpu/id (nth commands i))) i))
             (range (count commands)))))


(defn- texture
  [id format usage extent]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :put
   :dao.nao.wgpu/id id :dao.nao.wgpu/kind :texture
   :dao.nao.wgpu/extent (conj extent 1) :dao.nao.wgpu/format format
   :dao.nao.wgpu/next-revision [1 0] :dao.nao.wgpu/usage usage})


(defn- write-ref
  [commands id]
  {:resource id :generation (generation commands id)
   :dao.nao.wgpu/expected-revision [1 0] :dao.nao.wgpu/next-revision [2 0]})


(defn- quads
  "A square's two triangles, each with its codes."
  [[corners codes]]
  (map (fn [triangle] [triangle codes]) (triangles corners)))


(defn input
  "One program holding the three probes in three viewports, and its reference."
  []
  (let [[cw ch] cell
        width (* 3 cw)
        plain (fn [_ _ _ codes] codes)
        light (frame shadow-side shadow-side nil)
        _ (draw! light light-projection [0 0 shadow-side shadow-side] :shadow-map plain
                 (quads [occluder nil]))
        main (frame width ch clear)
        draw (fn [projection viewport what polygons shade]
               (draw! main projection viewport what (or shade plain) polygons))
        _ (draw near-camera [0 0 cw ch] :near-back [near-back] nil)
        _ (draw near-camera [0 0 cw ch] :near-front [near-front] nil)
        _ (draw frustum-camera [cw 0 cw ch] :frustum-near (quads frustum-near) nil)
        _ (draw frustum-camera [cw 0 cw ch] :frustum-far (quads frustum-far) nil)
        _ (draw ground-camera [(* 2 cw) 0 cw ch] :ground [[ground nil]]
                (fn [i j _ _] (if (shadowed? (:depth light) (* 2 cw) i j) umbra lit)))
        _ (draw ground-camera [(* 2 cw) 0 cw ch] :occluder (quads [occluder occluder-codes]) nil)
        listing (vec (apply concat (triangles occluder)))
        programs [(flat-program :probe/near-back near-camera (first near-back) (second near-back))
                  (flat-program :probe/near-front near-camera (first near-front) (second near-front))
                  (flat-program :probe/frustum-near frustum-camera
                                (vec (apply concat (triangles (first frustum-near))))
                                (second frustum-near))
                  (flat-program :probe/frustum-far frustum-camera
                                (vec (apply concat (triangles (first frustum-far))))
                                (second frustum-far))
                  (ground-program ground)
                  (flat-program :probe/occluder ground-camera listing occluder-codes)
                  (flat-program :probe/light light-projection listing occluder-codes)]
        prefix (into [(texture :probe/shadow :depth32float #{:sampled :render-attachment}
                               [shadow-side shadow-side])
                      (texture :probe/depth :depth32float #{:render-attachment} [width ch])
                      (texture :probe/colour :rgba8unorm #{:copy-src :render-attachment} [width ch])]
                     programs)
        op (fn [program fragment viewport count]
             {:program program :entry {:vertex "vs" :fragment fragment}
              :draw {:count count} :dao.nao.wgpu/stencil-reference 0
              :viewport (conj viewport 0 1) :state depth-state})
        ;; The batch ABI carries one pass per batch: the shadow map renders in
        ;; the first step and is sampled in the second, as the workloads do.
        pass {:dao.nao.wgpu/op :dao.nao.wgpu/pass
              :dao.nao.wgpu/steps
              [{:kind :render :colors []
                :depth-stencil {:target (write-ref prefix :probe/shadow)
                                :depth-load :clear :depth-store :store :depth-clear 1}
                :ops [(op :probe/light "fill" [0 0 shadow-side shadow-side] 6)]}
               {:kind :render
                :colors [{:target (write-ref prefix :probe/colour)
                          :load :clear :store :store
                          :clear (conj (mapv #(/ % 255.0) clear) 1.0)}]
                :depth-stencil {:target (write-ref prefix :probe/depth)
                                :depth-load :clear :depth-store :discard :depth-clear 1}
                :ops [(op :probe/near-back "fill" [0 0 cw ch] 3)
                      (op :probe/near-front "fill" [0 0 cw ch] 3)
                      (op :probe/frustum-near "fill" [cw 0 cw ch] 6)
                      (op :probe/frustum-far "fill" [cw 0 cw ch] 6)
                      (assoc (op :probe/ground "receiver" [(* 2 cw) 0 cw ch] 3)
                             :bind {[0 0] {:resource :probe/shadow
                                           :generation (generation prefix :probe/shadow)
                                           :revision [2 0]}})
                      (op :probe/occluder "fill" [(* 2 cw) 0 cw ch] 6)]}]}
        readback {:dao.nao.wgpu/op :dao.nao.wgpu/readback :dao.nao.wgpu/format :rgba8unorm
                  :dao.nao.wgpu/source (assoc {:resource :probe/colour
                                               :generation (generation prefix :probe/colour)}
                                              :revision [2 0] :rect [0 0 width ch])}]
    {:fixture {:id :depth-probes/sdr :golden (base64/encode (:colour main))}
     :commands (trace/envelope (into prefix [pass readback]))}))
