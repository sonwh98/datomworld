(ns yang.postgraphics.wgpu.scene
  "Portable geometry, reference shading, and skin/morph/instanced prototype
   lowering onto the canonical dao.nao.wgpu command vocabulary."
  (:require [dao.host.bytes :as bytes]
            [dao.host.text :as htext]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.word :as word]
            [dao.postgraphics.uast :as uast]
            [yang.postgraphics.shade :as shade]
            [yang.postgraphics.software :as software]
            [yang.postgraphics.wgpu.uast :as wgpu-uast]
            #?(:cljd ["dart:math" :as math])))


(def EPSILON 1.0e-6)


(defn finite-number?
  "True when x is a number that is neither NaN nor infinite. Strict by
   design: NaN and ±∞ are rejected at validate-frame! time rather than
   propagated into lowering math."
  [x]
  (and (number? x)
       #?(:cljs (js/isFinite x)
          :cljd (.-isFinite ^num x)
          ;; The jolt host (Chez) has no java.lang.Double: a NaN and an
          ;; infinity are the only numbers whose self-difference is nonzero.
          :jolt (zero? (- x x))
          :clj (Double/isFinite (double x)))))


(defn reject!
  "Canonical postgraphics rejection: ex-info with the rejection reason in
   the :dao.postgraphics/reason key so terminal/rejection-reason can route
   it. Default reason is :validation-failure."
  ([message] (reject! :validation-failure message))
  ([reason message]
   (throw (ex-info (str "[" (name reason) "] " message)
                   {:dao.postgraphics/reason reason}))))


;; ---------------------------------------------------------------------------
;; Host transcendentals
;; ---------------------------------------------------------------------------

(defn mcos
  [x]
  #?(:cljd (math/cos (double x))
     :cljs (js/Math.cos (double x))
     :clj (Math/cos (double x))))


(defn msin
  [x]
  #?(:cljd (math/sin (double x))
     :cljs (js/Math.sin (double x))
     :clj (Math/sin (double x))))


(defn msqrt
  [x]
  #?(:cljd (math/sqrt (double x))
     :cljs (js/Math.sqrt (double x))
     :clj (Math/sqrt (double x))))


(defn- mtan
  [x]
  #?(:cljd (math/tan (double x))
     :cljs (js/Math.tan (double x))
     :clj (Math/tan (double x))))


(defn mabs
  [x]
  #?(:cljd (let [d (double x)] (if (< d 0.0) (- d) d))
     :cljs (js/Math.abs (double x))
     :clj (Math/abs (double x))))


(defn mpow
  [x e]
  #?(:cljd (math/pow (double x) (double e))
     :cljs (js/Math.pow (double x) (double e))
     :clj (Math/pow (double x) (double e))))


(defn mfloor
  [x]
  #?(:cljd (.floor (double x))
     :cljs (js/Math.floor (double x))
     :clj (long (Math/floor (double x)))))


(defn mlog
  "Natural logarithm."
  [x]
  #?(:cljd (math/log (double x))
     :cljs (js/Math.log (double x))
     :clj (Math/log (double x))))


(defn mexp
  "Natural exponent."
  [x]
  #?(:cljd (math/exp (double x))
     :clj (Math/exp (double x))
     :cljs (js/Math.exp (double x))))


(defn matan2
  "Two-argument arctangent."
  [y x]
  #?(:cljd (math/atan2 (double y) (double x))
     :clj (Math/atan2 (double y) (double x))
     :cljs (js/Math.atan2 (double y) (double x))))


(defn mhypot
  "Euclidean norm sqrt(x^2 + y^2) without intermediate overflow."
  [x y]
  (let [ax (mabs x)
        ay (mabs y)
        hi (max ax ay)
        lo (min ax ay)]
    (if (zero? hi)
      0.0
      (let [r (/ lo hi)]
        (* hi (msqrt (+ 1.0 (* r r))))))))


(def PI
  #?(:cljd math/pi
     :cljs js/Math.PI
     :clj Math/PI))


;; ---------------------------------------------------------------------------
;; Numeric helpers
;; ---------------------------------------------------------------------------

(defn approx-zero?
  [x]
  (< (mabs (double x)) EPSILON))


(defn approx-one?
  [x]
  (< (mabs (- (double x) 1.0)) EPSILON))


;; ---------------------------------------------------------------------------
;; Mat4 constructors / predicates
;; ---------------------------------------------------------------------------

(defn mat4
  [& xs]
  (vec (map double xs)))


(defn identity-mat4
  []
  (mat4 1 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1))


(defn matrix-valid-numbers?
  [m n]
  (and (vector? m)
       (= n (count m))
       (every? finite-number? m)))


;; ---------------------------------------------------------------------------
;; Mat4 arithmetic
;; ---------------------------------------------------------------------------

(defn mat4-mul
  "Returns the product a·b, both column-major 16-vecs."
  [a b]
  (vec (for [col (range 4)
             row (range 4)]
         (+ (* (nth a row) (nth b (* col 4)))
            (* (nth a (+ 4 row)) (nth b (+ (* col 4) 1)))
            (* (nth a (+ 8 row)) (nth b (+ (* col 4) 2)))
            (* (nth a (+ 12 row)) (nth b (+ (* col 4) 3)))))))


(defn mat4-translation
  [[tx ty tz]]
  (mat4 1 0 0 0 0 1 0 0 0 0 1 0 (or tx 0.0) (or ty 0.0) (or tz 0.0) 1))


(defn mat4-scale
  [[sx sy sz]]
  (mat4 (or sx 1.0) 0 0 0 0 (or sy 1.0) 0 0 0 0 (or sz 1.0) 0 0 0 0 1))


(defn mat4-rotation-x
  [a]
  (let [c (mcos a) s (msin a)] (mat4 1 0 0 0 0 c s 0 0 (- s) c 0 0 0 0 1)))


(defn mat4-rotation-y
  [a]
  (let [c (mcos a) s (msin a)] (mat4 c 0 (- s) 0 0 1 0 0 s 0 c 0 0 0 0 1)))


(defn mat4-rotation-z
  [a]
  (let [c (mcos a) s (msin a)] (mat4 c s 0 0 (- s) c 0 0 0 0 1 0 0 0 0 1)))


;; ---------------------------------------------------------------------------
;; Mat4 inversion
;; ---------------------------------------------------------------------------

(defn mat4-invert
  "Returns the inverse of column-major 16-vec m, rejecting when singular."
  [m]
  (let [a00 (nth m 0)
        a01 (nth m 1)
        a02 (nth m 2)
        a03 (nth m 3)
        a10 (nth m 4)
        a11 (nth m 5)
        a12 (nth m 6)
        a13 (nth m 7)
        a20 (nth m 8)
        a21 (nth m 9)
        a22 (nth m 10)
        a23 (nth m 11)
        a30 (nth m 12)
        a31 (nth m 13)
        a32 (nth m 14)
        a33 (nth m 15)
        b00 (- (* a00 a11) (* a01 a10))
        b01 (- (* a00 a12) (* a02 a10))
        b02 (- (* a00 a13) (* a03 a10))
        b03 (- (* a01 a12) (* a02 a11))
        b04 (- (* a01 a13) (* a03 a11))
        b05 (- (* a02 a13) (* a03 a12))
        b06 (- (* a20 a31) (* a21 a30))
        b07 (- (* a20 a32) (* a22 a30))
        b08 (- (* a20 a33) (* a23 a30))
        b09 (- (* a21 a32) (* a22 a31))
        b10 (- (* a21 a33) (* a23 a31))
        b11 (- (* a22 a33) (* a23 a32))
        det (+ (* b00 b11)
               (- (* b01 b10))
               (* b02 b09)
               (* b03 b08)
               (- (* b04 b07))
               (* b05 b06))]
    (when (approx-zero? det) (reject! "4x4 matrix is not invertible"))
    (let [inv-det (/ 1.0 det)]
      (mat4 (* (- (* a11 b11) (* a12 b10) (- (* a13 b09))) inv-det)
            (* (+ (- (* a01 b11)) (* a02 b10) (- (* a03 b09))) inv-det)
            (* (- (* a31 b05) (* a32 b04) (- (* a33 b03))) inv-det)
            (* (+ (- (* a21 b05)) (* a22 b04) (- (* a23 b03))) inv-det)
            (* (+ (- (* a10 b11)) (* a12 b08) (- (* a13 b07))) inv-det)
            (* (- (* a00 b11) (* a02 b08) (- (* a03 b07))) inv-det)
            (* (+ (- (* a30 b05)) (* a32 b02) (- (* a33 b01))) inv-det)
            (* (- (* a20 b05) (* a22 b02) (- (* a23 b01))) inv-det)
            (* (- (* a10 b10) (* a11 b08) (- (* a13 b06))) inv-det)
            (* (+ (- (* a00 b10)) (* a01 b08) (- (* a03 b06))) inv-det)
            (* (- (* a30 b04) (* a31 b02) (- (* a33 b00))) inv-det)
            (* (+ (- (* a20 b04)) (* a21 b02) (- (* a23 b00))) inv-det)
            (* (+ (- (* a10 b09)) (* a11 b07) (- (* a12 b06))) inv-det)
            (* (- (* a00 b09) (* a01 b07) (- (* a02 b06))) inv-det)
            (* (+ (- (* a30 b03)) (* a31 b01) (- (* a32 b00))) inv-det)
            (* (- (* a20 b03) (* a21 b01) (- (* a22 b00))) inv-det)))))


;; ---------------------------------------------------------------------------
;; Affine 2D helpers
;; ---------------------------------------------------------------------------

(defn affine-translate-only?
  [{:keys [m00 m01 m10 m11]}]
  (and (approx-one? m00)
       (approx-zero? m01)
       (approx-zero? m10)
       (approx-one? m11)))


(defn affine
  [m00 m01 m10 m11 tx ty]
  (let [m {:m00 (double m00),
           :m01 (double m01),
           :m10 (double m10),
           :m11 (double m11),
           :tx (double tx),
           :ty (double ty),
           :affine-2d? true}]
    (assoc m :translate-only? (affine-translate-only? m))))


(defn matrix4-translation-only?
  [m]
  (and (approx-one? (nth m 0))
       (approx-zero? (nth m 1))
       (approx-zero? (nth m 2))
       (approx-zero? (nth m 3))
       (approx-zero? (nth m 4))
       (approx-one? (nth m 5))
       (approx-zero? (nth m 6))
       (approx-zero? (nth m 7))
       (approx-zero? (nth m 8))
       (approx-zero? (nth m 9))
       (approx-one? (nth m 10))
       (approx-zero? (nth m 11))
       (approx-zero? (nth m 14))
       (approx-one? (nth m 15))))


(defn matrix4-affine?
  "Non-throwing predicate: true when the 16-vec m is a valid 2D-affine
   transform (no perspective/Z coupling). Callers that want a specific
   rejection message guard on this; matrix4->affine rejects directly."
  [m]
  (and (approx-zero? (nth m 2))
       (approx-zero? (nth m 3))
       (approx-zero? (nth m 6))
       (approx-zero? (nth m 7))
       (approx-one? (nth m 10))
       (approx-zero? (nth m 11))
       (approx-zero? (nth m 14))
       (approx-one? (nth m 15))))


(defn axis-aligned-2d?
  "True when a column-major mat4 keeps axis-aligned rects axis-aligned in 2D:
   an affine 2D transform with a positive diagonal XY linear part, identity Z
   basis, and zero Z translation. Rotation, 3D tilt/translation, reflection,
   shear, and perspective do not."
  [mat]
  (and (matrix4-affine? mat)
       (approx-zero? (nth mat 1))
       (approx-zero? (nth mat 4))
       (approx-zero? (nth mat 8))
       (approx-zero? (nth mat 9))
       (> (double (nth mat 0)) EPSILON)
       (> (double (nth mat 5)) EPSILON)))


(defn matrix4->affine
  [m]
  (when-not (matrix4-affine? m)
    (reject! "4x4 matrix must be 2D-affine for 2D lowering"))
  (affine (nth m 0) (nth m 4) (nth m 1) (nth m 5) (nth m 12) (nth m 13)))


(defn singular-2d-transform?
  "True when the 2D affine model transform collapses area."
  [model-m]
  (when model-m
    (let [{:keys [m00 m01 m10 m11]} (matrix4->affine model-m)]
      (<= (mabs (- (* m00 m11) (* m01 m10))) 1.0e-12))))


(defn transform-point
  [{:keys [m00 m01 m10 m11 tx ty]} [x y]]
  [(+ (* m00 x) (* m01 y) tx) (+ (* m10 x) (* m11 y) ty)])


(defn transformed-rect
  [m [x y w h]]
  (let [points [(transform-point m [x y]) (transform-point m [(+ x w) y])
                (transform-point m [(+ x w) (+ y h)])
                (transform-point m [x (+ y h)])]
        xs (map first points)
        ys (map second points)
        min-x (apply min xs)
        max-x (apply max xs)
        min-y (apply min ys)
        max-y (apply max ys)]
    [min-x min-y (- max-x min-x) (- max-y min-y)]))


(defn cart-rect->screen
  [[x y w h] viewport-height]
  [x (- viewport-height (+ y h)) w h])


(defn resolve-clip-rect
  [m rect viewport-height]
  (let [[x y w h] rect]
    (if (:translate-only? m)
      [(+ x (:tx m)) (- viewport-height (+ y (:ty m) h)) w h]
      {:clip/quad (mapv (fn [pt]
                          (let [[sx sy] (transform-point m pt)]
                            [sx (- viewport-height sy)]))
                        [[x y] [(+ x w) y] [(+ x w) (+ y h)] [x (+ y h)]])
       :clip/bounds (cart-rect->screen (transformed-rect m rect) viewport-height)})))


(defn affine-scale-x
  "Screen-space scale factor of a 2D-affine 16-vec (column-major) matrix:
   the length of the transformed x-axis basis, sqrt(m00² + m01²).  Backends
   divide stroke widths by this so strokes stay constant in screen pixels
   under scale transforms."
  [m]
  (msqrt (+ (* (nth m 0) (nth m 0)) (* (nth m 1) (nth m 1)))))


(defn image-fit-rect
  "Maps a :draw/image source sub-rect into a destination rect under a fit
   mode, returning [dst-x dst-y dst-w dst-h src-x src-y src-w src-h].
   dst is the op rect [x y w h]; src is [sx sy sw sh] in source pixels.
     :fill    stretch source over the whole destination
     :contain scale to fit inside dst, letterboxing the short axis
     :cover   scale to cover dst, cropping the source's overflowing axis
     :none    centre-crop at source pixel size (no scaling)"
  [fit [x y w h] [sx sy sw sh]]
  (let [x (double x)
        y (double y)
        w (double w)
        h (double h)
        sx (double sx)
        sy (double sy)
        sw (double sw)
        sh (double sh)]
    (case fit
      :contain (let [scale (min (/ w sw) (/ h sh))
                     fw (* sw scale)
                     fh (* sh scale)]
                 [(+ x (/ (- w fw) 2.0)) (+ y (/ (- h fh) 2.0)) fw fh sx sy sw
                  sh])
      :cover (let [scale (max (/ w sw) (/ h sh))
                   fw (/ w scale)
                   fh (/ h scale)]
               [x y w h (+ sx (/ (- sw fw) 2.0)) (+ sy (/ (- sh fh) 2.0)) fw
                fh])
      :none (let [vw (min sw w)
                  vh (min sh h)]
              [(+ x (/ (- w vw) 2.0)) (+ y (/ (- h vh) 2.0)) vw vh
               (+ sx (/ (- sw vw) 2.0)) (+ sy (/ (- sh vh) 2.0)) vw vh])
      ;; :fill and any unknown fit fall through to a straight stretch.
      [x y w h sx sy sw sh])))


;; ---------------------------------------------------------------------------
;; op->mat4
;; ---------------------------------------------------------------------------

(defn- matrix-op->mat4
  [mat]
  (cond
    (matrix-valid-numbers? mat 16) (mapv double mat)
    (matrix-valid-numbers? mat 9)
    (let [[m00 m01 m02 m10 m11 m12 m20 m21 m22] mat]
      (mat4 m00 m10 0.0 m20 m01 m11 0.0 m21 0.0 0.0 1.0 0.0 m02 m12 0.0 m22))
    :else (reject! "matrix must be a 9- or 16-element numeric vector")))


(defn op->mat4
  [op]
  (if-let [mat (:matrix op)]
    (matrix-op->mat4 mat)
    (let [translate (or (:translate op) [0.0 0.0 0.0])
          scale (or (:scale op) [1.0 1.0 1.0])
          rotate (let [r (:rotate op)]
                   (cond (nil? r) [0.0 0.0 0.0]
                         (number? r) [0.0 0.0 (double r)]
                         (and (vector? r) (= 3 (count r))) (mapv double r)
                         :else (reject!
                                 "rotate must be a number or [rx ry rz]")))]
      (when-not (or (and (vector? translate) (= 2 (count translate)))
                    (and (vector? translate) (= 3 (count translate))))
        (reject! "translate must be [x y] or [x y z]"))
      (when-not (or (and (vector? scale) (= 2 (count scale)))
                    (and (vector? scale) (= 3 (count scale))))
        (reject! "scale must be [x y] or [x y z]"))
      (let [[rx ry rz] rotate]
        (-> (mat4-translation translate)
            (mat4-mul (mat4-rotation-z rz))
            (mat4-mul (mat4-rotation-y ry))
            (mat4-mul (mat4-rotation-x rx))
            (mat4-mul (mat4-scale scale)))))))


;; ---------------------------------------------------------------------------
;; Camera / projection
;; ---------------------------------------------------------------------------

(defn- jitter-projection
  "v8-4 §4.3: apply the op's optional :camera3d/jitter sub-pixel NDC offset by
   pre-multiplying the projection matrix by T(jx, jy, 0), which shifts projected
   NDC by [jx jy] uniformly across all view depths for both :perspective and
   :orthographic cameras. An op without :camera3d/jitter returns projection
   untouched, so pre-v8-4 camera matrices stay byte-identical."
  [projection op]
  (if-let [[jx jy] (:camera3d/jitter op)]
    (when projection
      (mat4-mul (mat4-translation [(double jx) (double jy) 0.0]) projection))
    projection))


(defn camera-view-matrix
  [op]
  (if-let [vmat (:camera3d/view-matrix op)]
    (mapv double vmat)
    (let [pos (get op :camera3d/position [0.0 0.0 0.0])
          rot (get op :camera3d/rotation [0.0 0.0 0.0])
          [rx ry rz] rot
          camera-world (-> (mat4-translation pos)
                           (mat4-mul (mat4-rotation-z rz))
                           (mat4-mul (mat4-rotation-y ry))
                           (mat4-mul (mat4-rotation-x rx)))]
      (mat4-invert camera-world))))


(defn build-camera
  [op width height]
  (let [projection (if-let [matrix (:camera3d/projection-matrix op)]
                     (mapv double matrix)
                     (case (:camera3d/projection op)
                       :perspective (let [fov (double (:camera3d/fov op))
                                          near (double (:camera3d/near op))
                                          far (double (:camera3d/far op))
                                          aspect (double (get op
                                                              :camera3d/aspect
                                                              (/ width height)))
                                          f (/ 1.0 (mtan (/ (* fov PI) 360.0)))
                                          z-range (- near far)]
                                      (mat4 (/ f aspect)
                                            0.0
                                            0.0
                                            0.0
                                            0.0
                                            f
                                            0.0
                                            0.0
                                            0.0
                                            0.0
                                            (/ far z-range)
                                            -1.0
                                            0.0
                                            0.0
                                            (/ (* near far) z-range)
                                            0.0))
                       :orthographic (let [left (double (:camera3d/left op))
                                           right (double (:camera3d/right op))
                                           bottom (double (:camera3d/bottom op))
                                           top (double (:camera3d/top op))
                                           near (double (:camera3d/near op))
                                           far (double (:camera3d/far op))]
                                       (mat4 (/ 2.0 (- right left))
                                             0.0
                                             0.0
                                             0.0
                                             0.0
                                             (/ 2.0 (- top bottom))
                                             0.0
                                             0.0
                                             0.0
                                             0.0
                                             (/ 1.0 (- near far))
                                             0.0
                                             (- (/ (+ right left) (- right left)))
                                             (- (/ (+ top bottom) (- top bottom)))
                                             (/ near (- near far))
                                             1.0))
                       nil))
        view (camera-view-matrix op)]
    (mat4-mul (jitter-projection projection op) view)))


(defn camera-pos-from-view-matrix
  [view-matrix]
  (let [inv (mat4-invert (mapv double view-matrix))]
    [(nth inv 12) (nth inv 13) (nth inv 14)]))


;; ---------------------------------------------------------------------------
;; Projection
;; ---------------------------------------------------------------------------

(defn clip-coords
  "Transform object-space vertex v (vec3) through 16-vec mvp into
   homogeneous clip space, returning [x y z w] (no perspective divide)."
  [mvp v]
  (let [[vx vy vz] (mapv double v)]
    [(+ (* (nth mvp 0) vx) (* (nth mvp 4) vy) (* (nth mvp 8) vz) (nth mvp 12))
     (+ (* (nth mvp 1) vx) (* (nth mvp 5) vy) (* (nth mvp 9) vz) (nth mvp 13))
     (+ (* (nth mvp 2) vx) (* (nth mvp 6) vy) (* (nth mvp 10) vz) (nth mvp 14))
     (+ (* (nth mvp 3) vx)
        (* (nth mvp 7) vy)
        (* (nth mvp 11) vz)
        (nth mvp 15))]))


(defn clip->screen
  "Perspective-divide a clip-space [x y z w] and map to the viewport,
   returning screen coords, NDC z, and 1/w for perspective-correct interp.
   Guard w <= EPSILON before the divide (v11 §5.1): callers present
   unclipped vertices only after near clipping, which guarantees w > ε."
  [[x y z w] viewport-width viewport-height]
  (when (<= (double w) EPSILON)
    (reject! (str "Perspective divide requires w > " EPSILON
                  ", observed " w "; near-clip before projecting")))
  (let [inv-w (/ 1.0 w)
        ndc-x (* x inv-w)
        ndc-y (* y inv-w)
        ndc-z (* z inv-w)]
    {:screen-x (* (+ ndc-x 1.0) 0.5 (double viewport-width)),
     :screen-y (* (- 1.0 ndc-y) 0.5 (double viewport-height)),
     :z-ndc ndc-z,
     :inv-w inv-w}))


(defn project
  "Project vertex v through mvp, returning screen coords, NDC z, and 1/w
   for perspective-correct interpolation."
  [mvp v viewport-width viewport-height]
  (clip->screen (clip-coords mvp v) viewport-width viewport-height))


;; ---------------------------------------------------------------------------
;; Vec3 (delegated to yang.postgraphics.shade)
;; ---------------------------------------------------------------------------

(defn vec3-sub
  [a b]
  (shade/vec3-sub a b))


(defn vec3-add
  [a b]
  (shade/vec3-add a b))


(defn dot3
  [a b]
  (shade/dot3 a b))


(defn vec3-normalize
  [v]
  (shade/vec3-normalize v))


;; ---------------------------------------------------------------------------
;; Normal transform (inverse-transpose of model 3x3)
;; ---------------------------------------------------------------------------

(defn normal-matrix
  "Precompute the model matrix inverse for repeated normal transforms.
   Returns a 16-vec to pass to apply-normal-matrix once per vertex,
   so the 4x4 inversion is done once per draw rather than per vertex."
  [m]
  (mat4-invert m))


(defn apply-normal-matrix
  "Transforms a vec3 normal by the inverse-transpose of the upper-left 3x3,
   given a precomputed inverse from normal-matrix.  NOT renormalised."
  [inv normal]
  (let [x (double (nth normal 0))
        y (double (nth normal 1))
        z (double (nth normal 2))]
    [(+ (* (nth inv 0) x) (* (nth inv 1) y) (* (nth inv 2) z))
     (+ (* (nth inv 4) x) (* (nth inv 5) y) (* (nth inv 6) z))
     (+ (* (nth inv 8) x) (* (nth inv 9) y) (* (nth inv 10) z))]))


(defn inverse-transpose-3x3
  "Transforms a vec3 normal by the inverse-transpose of the upper-left
   3x3 of the given 16-vec model matrix.  Result is NOT renormalised."
  [m normal]
  (apply-normal-matrix (mat4-invert m) normal))


;; ---------------------------------------------------------------------------
;; Near-plane clipping
;; ---------------------------------------------------------------------------

(defn- interp-clip-vertex
  [va vb t]
  (let [[xa ya za wa] va
        [xb yb zb wb] vb
        td (double t)]
    [(+ (double xa) (* td (- (double xb) (double xa))))
     (+ (double ya) (* td (- (double yb) (double ya))))
     (+ (double za) (* td (- (double zb) (double za))))
     (+ (double wa) (* td (- (double wb) (double wa))))]))


;; Leave a representable gap above the divide guard and snap synthesized
;; coordinates to the boundary to avoid cancellation at the intersection.
(def ^:private clip-w-min (* EPSILON 1.000001))


(defn- depth-distance
  [plane v]
  (case plane
    :w (- (double (nth v 3)) clip-w-min)
    :near (double (nth v 2))
    :far (- (double (nth v 3)) (double (nth v 2)))))


(defn- depth-intersection
  [plane a b t]
  (let [v (interp-clip-vertex a b t)]
    (case plane
      :w (assoc v 3 clip-w-min)
      :near (assoc v 2 0.0)
      :far (assoc v 2 (nth v 3)))))


(defn- clip-line-against-plane
  [v1 v2 plane]
  (let [d1 (double (depth-distance plane v1))
        d2 (double (depth-distance plane v2))
        in1 (>= d1 0.0)
        in2 (>= d2 0.0)]
    (cond (and in1 in2) [v1 v2]
          (and (not in1) (not in2)) nil
          :else (let [t (/ d1 (- d1 d2))
                      vi (depth-intersection plane v1 v2 t)]
                  (if in1 [v1 vi] [vi v2])))))


(defn clip-line-near
  [v1 v2]
  (when-let [pair (clip-line-against-plane v1 v2 :w)]
    (clip-line-against-plane (nth pair 0) (nth pair 1) :near)))


(defn- clip-triangle-against-plane
  [v1 v2 v3 plane]
  (let [d1 (double (depth-distance plane v1))
        d2 (double (depth-distance plane v2))
        d3 (double (depth-distance plane v3))
        in1 (>= d1 0.0)
        in2 (>= d2 0.0)
        in3 (>= d3 0.0)
        in-count (+ (if in1 1 0) (if in2 1 0) (if in3 1 0))]
    (case in-count
      3 [[v1 v2 v3]]
      0 []
      1 (let [[in-v out-v1 out-v2 d-in d-o1 d-o2] (cond in1 [v1 v2 v3 d1 d2 d3]
                                                        in2 [v2 v3 v1 d2 d3 d1]
                                                        in3 [v3 v1 v2 d3 d1 d2])
              i1 (depth-intersection plane in-v out-v1 (/ d-in (- d-in d-o1)))
              i2 (depth-intersection plane in-v out-v2 (/ d-in (- d-in d-o2)))]
          [[in-v i1 i2]])
      2 (let [[out-v in-v1 in-v2 d-out d-i1 d-i2]
              (cond (not in1) [v1 v2 v3 d1 d2 d3]
                    (not in2) [v2 v3 v1 d2 d3 d1]
                    (not in3) [v3 v1 v2 d3 d1 d2])
              i1 (depth-intersection plane in-v1 out-v (/ d-i1 (- d-i1 d-out)))
              i2 (depth-intersection plane in-v2 out-v (/ d-i2 (- d-i2 d-out)))]
          [[in-v1 i1 in-v2] [in-v2 i1 i2]]))))


(defn clip-triangle-near
  [v1 v2 v3]
  (let [after-w (clip-triangle-against-plane v1 v2 v3 :w)]
    (reduce (fn [acc [a b c]]
              (into acc (clip-triangle-against-plane a b c :near)))
            []
            after-w)))


;; ---------------------------------------------------------------------------
;; Attribute-carrying near-plane clipping
;;
;; Same Sutherland-Hodgman against the homogeneous near frustum (w-plane then
;; z-plane), but carrying a per-vertex attribute bundle (a vector of attribute
;; vectors, e.g. [uv normal world-pos color]) through, interpolating every
;; attribute at synthesized vertices by the same t as the clip-space
;; intersection so all per-vertex data stays continuous across the boundary.
;; ---------------------------------------------------------------------------

(defn- interp-attr
  [attr-a attr-b t]
  (let [td (double t)]
    (mapv (fn [a b] (+ (double a) (* td (- (double b) (double a)))))
          attr-a
          attr-b)))


(defn- interp-bundle
  [bundle-a bundle-b t]
  (mapv (fn [a b] (interp-attr a b t)) bundle-a bundle-b))


(defn- clip-triangle-plane-attrs
  "Returns a vector of {:verts [v1 v2 v3] :attrs [b1 b2 b3]} for the clip of
   triangle (v1 v2 v3) with bundles (b1 b2 b3) against one plane."
  [v1 v2 v3 b1 b2 b3 plane]
  (let [d1 (double (depth-distance plane v1))
        d2 (double (depth-distance plane v2))
        d3 (double (depth-distance plane v3))
        in1 (>= d1 0.0)
        in2 (>= d2 0.0)
        in3 (>= d3 0.0)
        in-count (+ (if in1 1 0) (if in2 1 0) (if in3 1 0))]
    (case in-count
      3 [{:verts [v1 v2 v3], :attrs [b1 b2 b3]}]
      0 []
      1 (let [[in-v out-v1 out-v2 in-b out-b1 out-b2 d-in d-o1 d-o2]
              (cond in1 [v1 v2 v3 b1 b2 b3 d1 d2 d3]
                    in2 [v2 v3 v1 b2 b3 b1 d2 d3 d1]
                    in3 [v3 v1 v2 b3 b1 b2 d3 d1 d2])
              t1 (/ d-in (- d-in d-o1))
              t2 (/ d-in (- d-in d-o2))]
          [{:verts [in-v (depth-intersection plane in-v out-v1 t1)
                    (depth-intersection plane in-v out-v2 t2)],
            :attrs [in-b (interp-bundle in-b out-b1 t1)
                    (interp-bundle in-b out-b2 t2)]}])
      2 (let [[out-v in-v1 in-v2 out-b in-b1 in-b2 d-out d-i1 d-i2]
              (cond (not in1) [v1 v2 v3 b1 b2 b3 d1 d2 d3]
                    (not in2) [v2 v3 v1 b2 b3 b1 d2 d3 d1]
                    (not in3) [v3 v1 v2 b3 b1 b2 d3 d1 d2])
              t1 (/ d-i1 (- d-i1 d-out))
              t2 (/ d-i2 (- d-i2 d-out))
              i1 (depth-intersection plane in-v1 out-v t1)
              i2 (depth-intersection plane in-v2 out-v t2)
              ib1 (interp-bundle in-b1 out-b t1)
              ib2 (interp-bundle in-b2 out-b t2)]
          [{:verts [in-v1 i1 in-v2], :attrs [in-b1 ib1 in-b2]}
           {:verts [in-v2 i1 i2], :attrs [in-b2 ib1 ib2]}]))))


(defn clip-triangle-near-attrs
  "Near-clip triangle (v1 v2 v3 clip-space [x y z w]) carrying per-vertex
   bundles (b1 b2 b3).  Returns a vector of {:verts :attrs} maps."
  [v1 v2 v3 b1 b2 b3]
  (let [after-w (clip-triangle-plane-attrs v1 v2 v3 b1 b2 b3 :w)]
    (reduce (fn [acc {[a b c] :verts, [ab bb cb] :attrs}]
              (into acc (clip-triangle-plane-attrs a b c ab bb cb :near)))
            []
            after-w)))


(defn- clip-line-plane-attrs
  [v1 v2 b1 b2 plane]
  (let [d1 (double (depth-distance plane v1))
        d2 (double (depth-distance plane v2))
        in1 (>= d1 0.0)
        in2 (>= d2 0.0)]
    (cond (and in1 in2) {:verts [v1 v2], :attrs [b1 b2]}
          (and (not in1) (not in2)) nil
          :else (let [t (/ d1 (- d1 d2))
                      vi (depth-intersection plane v1 v2 t)
                      bi (interp-bundle b1 b2 t)]
                  (if in1
                    {:verts [v1 vi], :attrs [b1 bi]}
                    {:verts [vi v2], :attrs [bi b2]})))))


(defn clip-line-near-attrs
  "Near-clip line (v1 v2 clip-space [x y z w]) carrying bundles (b1 b2).
   Returns {:verts :attrs} or nil if fully clipped."
  [v1 v2 b1 b2]
  (when-let [{[a b] :verts, [ab bb] :attrs}
             (clip-line-plane-attrs v1 v2 b1 b2 :w)]
    (clip-line-plane-attrs a b ab bb :near)))


(defn clip-triangle-depth-attrs
  "Clip a triangle and its attributes to the homogeneous depth volume."
  [v1 v2 v3 b1 b2 b3]
  (into []
        (mapcat (fn [{[a b c] :verts, [ab bb cb] :attrs}]
                  (clip-triangle-plane-attrs a b c ab bb cb :far)))
        (clip-triangle-near-attrs v1 v2 v3 b1 b2 b3)))


(defn clip-line-depth-attrs
  "Clip a line and its attributes to the homogeneous depth volume."
  [v1 v2 b1 b2]
  (when-let [{[a b] :verts, [ab bb] :attrs}
             (clip-line-near-attrs v1 v2 b1 b2)]
    (clip-line-plane-attrs a b ab bb :far)))


(defn- finite-vector?
  [n xs]
  (and (vector? xs) (= n (count xs)) (every? finite-number? xs)))


(defn valid-pose?
  [pose]
  (when (map? pose)
    (let [{:keys [position orientation]} pose]
      (and (finite-vector? 3 position)
           (finite-vector? 4 orientation)
           (<= (mabs (- (msqrt (reduce + (map #(* (double %) (double %)) orientation))) 1.0)) 1.0e-4)))))


(defn- quaternion-mul
  [[x y z w] [a b c d]]
  [(+ (* w a) (* x d) (* y c) (- (* z b)))
   (+ (* w b) (* y d) (* z a) (- (* x c)))
   (+ (* w c) (* z d) (* x b) (- (* y a)))
   (- (* w d) (* x a) (* y b) (* z c))])


(defn pose-point
  [{:keys [position orientation]} [a b c]]
  (let [[x y z w] orientation
        inverse [(- x) (- y) (- z) w]
        rotated (quaternion-mul (quaternion-mul orientation [a b c 0]) inverse)
        norm-squared (reduce + (map #(* (double %) (double %)) orientation))]
    (mapv + position (map #(/ % norm-squared) (take 3 rotated)))))


(defn compose-poses
  [parent local]
  (let [orientation (quaternion-mul (:orientation parent) (:orientation local))
        norm (msqrt (reduce + (map #(* (double %) (double %)) orientation)))]
    {:position (pose-point parent (:position local))
     :orientation (mapv #(/ % norm) orientation)}))


;; ---------------------------------------------------------------------------
;; sRGB ↔ linear, texture sampling, Blinn-Phong & mesh fragment shading
;; (delegated to neutral pure-math yang.postgraphics.shade)
;; ---------------------------------------------------------------------------

(defn srgb->linear
  "Convert an sRGB [r g b a] colour to linear space.  Alpha passes through."
  [rgba]
  (shade/srgb->linear rgba))


(defn linear->srgb
  "Convert a linear [r g b a] colour to sRGB space.  Alpha passes through."
  [rgba]
  (shade/linear->srgb rgba))


(defn vertex-attrs
  "Returns the resolved per-vertex attributes for vertex index i of op.
   Returns [uv normal world-pos color].  Per-vertex :colors take precedence
   over op :fill.  Defaults: uv [0 0], normal = vertex position, color = fill
   or [1 1 1 1]."
  [op i]
  (shade/vertex-attrs op i))


(defn sample-texture
  "Sample a texture at UV (u, v).  opts: :wrap :filter :mip-level :levels.
   When :levels (a vector of {:rgba :width :height} mip levels, finest first)
   is present and :mip-level > 0, trilinear-interpolate across the two nearest
   levels; otherwise sample the base {:rgba :width :height} at level 0.  :rgba
   holds 0–255 byte values; returns [r g b a] in [0,1]."
  [texture u v opts]
  (shade/sample-texture texture u v opts))


(defn generate-mipmaps
  "Given base RGBA bytes (0–255 values) and dimensions, returns a vector of
   successively halved mip levels, each {:rgba <bytes> :width :height}.
   Level 0 is the base; each subsequent level averages 2×2 blocks of the
   previous, halving each dimension (floored, min 1) until 1×1."
  [rgba width height]
  (shade/generate-mipmaps rgba width height))


(defn mip-level-for-triangle
  "Floating-point LOD for a triangle from its screen-space UV derivatives.
   Vertices are screen (x,y) with per-vertex (u,v); tex-w/tex-h scale UV to
   texels.  Returns log2(rho) where rho = max over screen x/y of the texel
   gradient magnitude, or 0.0 when the surface is magnified (rho ≤ 1) or the
   triangle is degenerate."
  [x0 y0 u0 v0 x1 y1 u1 v1 x2 y2 u2 v2 tex-w tex-h]
  (shade/mip-level-for-triangle x0 y0 u0 v0 x1 y1 u1 v1 x2 y2 u2 v2 tex-w tex-h))


(defn blinn-phong
  "Compute Blinn-Phong lighting in linear space.  Returns [r g b] (no alpha).
   material: {:diffuse [r g b] :specular [r g b]? :shininess n? :emissive [r g b]?}
   lights:   sequence of {:kind :ambient|:directional|:point …}
   normal, world-pos: vec3.  camera-pos: vec3."
  [material lights camera-pos normal world-pos]
  (shade/blinn-phong material lights camera-pos normal world-pos))


(defn- clamp01
  [c]
  (shade/clamp01 c))


(defn shade-mesh-fragment
  "Shade a single fragment for a mesh draw.  Returns [r g b a] in sRGB,
   clamped to [0,1] so HDR lighting does not overflow the 8-bit sink.
   draw keys used: :op, :lights, :camera-pos, :lighting-enabled, :texture.
   Texture sampling :texture/wrap and :texture/filter are read from :op."
  [draw uv normal world-pos color]
  (shade/shade-mesh-fragment draw uv normal world-pos color))


;; ---------------------------------------------------------------------------
;; Triangle rasterizer
;; ---------------------------------------------------------------------------

(defn- edge-fn
  [ax ay bx by px py]
  (- (* (- px ax) (- by ay)) (* (- py ay) (- bx ax))))


(def ^:private depth-comparators
  "The WebGPU depth comparison functions over (fragment depth, stored depth).
   Mirrors command/enums :compare so a CPU pass can match any GPU pipeline."
  {:never (fn [_fragment _stored] false)
   :less (fn [fragment stored] (< fragment stored))
   :equal (fn [fragment stored] (= fragment stored))
   :less-equal (fn [fragment stored] (<= fragment stored))
   :greater (fn [fragment stored] (> fragment stored))
   :not-equal (fn [fragment stored] (not= fragment stored))
   :greater-equal (fn [fragment stored] (>= fragment stored))
   :always (fn [_fragment _stored] true)})


(defn- depth-pass?
  "Resolve the sink's :depth-compare once per primitive. Absent means :less,
   the frozen pre-Slice-0D convention; an unknown keyword rejects rather
   than silently falling back."
  [compare]
  (or (get depth-comparators compare)
      (when (nil? compare) (:less depth-comparators))
      (reject! :unsupported-depth-compare
               (str "Unsupported :depth-compare " (pr-str compare)))))


(defn rasterize-triangle!
  "Rasterize a triangle.  v0-v2 are projected vertices with :x :y :z :inv-w
   and per-vertex attributes (:uv :normal :world-pos :color).  Sink is a map
   of callbacks: {:put-pixel! :depth-get :depth-set! :viewport-w :viewport-h
   :clips :depth-test? :depth-write? :shade-fn :depth-compare}.  shade-fn is
   called as (shade-fn uv normal world-pos color) and must return [r g b a].
   Optional :depth-compare is a command/enums :compare keyword applied as
   (compare fragment-z stored-z); it defaults to :less."
  [v0 v1 v2
   {:keys [put-pixel! depth-get depth-set! viewport-w viewport-h clips
           depth-test? depth-write? shade-fn fast-color? depth-compare]}]
  (let [depth-pass (depth-pass? depth-compare)
        raw-area (edge-fn (:x v0) (:y v0) (:x v1) (:y v1) (:x v2) (:y v2))]
    (when (> (mabs raw-area) EPSILON)
      ;; Normalize to positive winding by swapping v1/v2 when needed, so
      ;; the top-left fill rule below applies consistently; both input
      ;; windings still rasterize identically.
      (let [[v0 v1 v2 area]
            (if (neg? raw-area) [v0 v2 v1 (- raw-area)] [v0 v1 v2 raw-area])
            x0 (:x v0)
            y0 (:y v0)
            z0 (:z v0)
            iw0 (:inv-w v0)
            x1 (:x v1)
            y1 (:y v1)
            z1 (:z v1)
            iw1 (:inv-w v1)
            x2 (:x v2)
            y2 (:y v2)
            z2 (:z v2)
            iw2 (:inv-w v2)
            ;; Pre-extract per-vertex attribute components outside the
            ;; pixel loop so the hot path below uses direct scalar
            ;; arithmetic — no closures, no mapv/range allocations.
            uv0-0 (nth (:uv v0) 0)
            uv0-1 (nth (:uv v0) 1)
            uv1-0 (nth (:uv v1) 0)
            uv1-1 (nth (:uv v1) 1)
            uv2-0 (nth (:uv v2) 0)
            uv2-1 (nth (:uv v2) 1)
            n0-0 (nth (:normal v0) 0)
            n0-1 (nth (:normal v0) 1)
            n0-2 (nth (:normal v0) 2)
            n1-0 (nth (:normal v1) 0)
            n1-1 (nth (:normal v1) 1)
            n1-2 (nth (:normal v1) 2)
            n2-0 (nth (:normal v2) 0)
            n2-1 (nth (:normal v2) 1)
            n2-2 (nth (:normal v2) 2)
            p0-0 (nth (:world-pos v0) 0)
            p0-1 (nth (:world-pos v0) 1)
            p0-2 (nth (:world-pos v0) 2)
            p1-0 (nth (:world-pos v1) 0)
            p1-1 (nth (:world-pos v1) 1)
            p1-2 (nth (:world-pos v1) 2)
            p2-0 (nth (:world-pos v2) 0)
            p2-1 (nth (:world-pos v2) 1)
            p2-2 (nth (:world-pos v2) 2)
            c0-0 (nth (:color v0) 0)
            c0-1 (nth (:color v0) 1)
            c0-2 (nth (:color v0) 2)
            c0-3 (nth (:color v0) 3)
            c1-0 (nth (:color v1) 0)
            c1-1 (nth (:color v1) 1)
            c1-2 (nth (:color v1) 2)
            c1-3 (nth (:color v1) 3)
            c2-0 (nth (:color v2) 0)
            c2-1 (nth (:color v2) 1)
            c2-2 (nth (:color v2) 2)
            c2-3 (nth (:color v2) 3)
            ;; axis-aligned bounding box
            min-x (max 0.0 (mfloor (min x0 x1 x2)))
            max-x (min (dec viewport-w) (mfloor (max x0 x1 x2)))
            min-y (max 0.0 (mfloor (min y0 y1 y2)))
            max-y (min (dec viewport-h) (mfloor (max y0 y1 y2)))
            ;; Top-left fill rule: boundary pixels of a shared edge belong
            ;; to exactly one of the adjacent triangles.  Include the
            ;; boundary (bias -EPSILON) for top/left edges, exclude it
            ;; (strict >, bias 0) otherwise — so seams render once, not
            ;; twice.
            top-left? (fn [dx dy] (or (> dy 0.0) (and (= dy 0.0) (< dx 0.0))))
            bias0 (if (top-left? (- x1 x2) (- y1 y2)) (- EPSILON) 0.0)
            bias1 (if (top-left? (- x2 x0) (- y2 y0)) (- EPSILON) 0.0)
            bias2 (if (top-left? (- x0 x1) (- y0 y1)) (- EPSILON) 0.0)]
        (loop [py (int min-y)]
          (when (<= py (int max-y))
            (loop [px (int min-x)]
              (when (<= px (int max-x))
                (let [cx (+ 0.5 (double px))
                      cy (+ 0.5 (double py))
                      w0 (edge-fn x1 y1 x2 y2 cx cy)
                      w1 (edge-fn x2 y2 x0 y0 cx cy)
                      w2 (edge-fn x0 y0 x1 y1 cx cy)]
                  (when (and (> w0 bias0) (> w1 bias1) (> w2 bias2))
                    (when (or (empty? clips)
                              (some (fn [[cx' cy' cw ch]]
                                      (and (>= px cx')
                                           (>= py cy')
                                           (< px (+ cx' cw))
                                           (< py (+ cy' ch))))
                                    clips))
                      (let [b0 (/ w0 area)
                            b1 (/ w1 area)
                            b2 (/ w2 area)
                            z-interp (+ (* b0 z0) (* b1 z1) (* b2 z2))]
                        (when (or (not depth-test?)
                                  (depth-pass z-interp (depth-get px py)))
                          (when depth-write? (depth-set! px py z-interp))
                          (let [denom (+ (* b0 iw0) (* b1 iw1) (* b2 iw2))
                                c0 (/ (* b0 iw0) denom)
                                c1 (/ (* b1 iw1) denom)
                                c2 (/ (* b2 iw2) denom)
                                ;; All per-fragment attribute interpolation
                                ;; is direct scalar arithmetic — no
                                ;; closures, no mapv/range allocations in
                                ;; the hot path.
                                ic0 (+ (* c0 c0-0) (* c1 c1-0) (* c2 c2-0))
                                ic1 (+ (* c0 c0-1) (* c1 c1-1) (* c2 c2-1))
                                ic2 (+ (* c0 c0-2) (* c1 c1-2) (* c2 c2-2))
                                ic3 (+ (* c0 c0-3) (* c1 c1-3) (* c2 c2-3))]
                            (if fast-color?
                              ;; Unlit, untextured meshes: the fragment is
                              ;; the perspective-correct vertex colour,
                              ;; clamped. Skip uv/normal/world-pos and the
                              ;; shade closure entirely — this is the hot
                              ;; path for vertex-coloured meshes (e.g. the
                              ;; voxel chunk), avoiding ~4 vector
                              ;; allocations and a closure call per
                              ;; fragment.
                              (put-pixel! px
                                          py
                                          (clamp01 ic0)
                                          (clamp01 ic1)
                                          (clamp01 ic2)
                                          (clamp01 ic3))
                              (let [iu0
                                    (+ (* c0 uv0-0) (* c1 uv1-0) (* c2 uv2-0))
                                    iu1
                                    (+ (* c0 uv0-1) (* c1 uv1-1) (* c2 uv2-1))
                                    in0 (+ (* c0 n0-0) (* c1 n1-0) (* c2 n2-0))
                                    in1 (+ (* c0 n0-1) (* c1 n1-1) (* c2 n2-1))
                                    in2 (+ (* c0 n0-2) (* c1 n1-2) (* c2 n2-2))
                                    ip0 (+ (* c0 p0-0) (* c1 p1-0) (* c2 p2-0))
                                    ip1 (+ (* c0 p0-1) (* c1 p1-1) (* c2 p2-1))
                                    ip2 (+ (* c0 p0-2) (* c1 p1-2) (* c2 p2-2))
                                    uv [iu0 iu1]
                                    normal (vec3-normalize [in0 in1 in2])
                                    world-pos [ip0 ip1 ip2]
                                    color [ic0 ic1 ic2 ic3]
                                    [r g b a]
                                    (shade-fn uv normal world-pos color)]
                                (put-pixel! px py r g b a))))))))
                  (recur (inc px)))))
            (recur (inc py))))))))


;; ---------------------------------------------------------------------------
;; Line rasterizer (DDA)
;; ---------------------------------------------------------------------------

(defn rasterize-line!
  "Rasterize a line segment from v0 to v1 (projected vertices).  DDA with
   depth test and write. Optional sink :depth-compare (default :less) is a
   command/enums :compare keyword applied as (compare fragment-z stored-z)."
  [v0 v1
   {:keys [put-pixel! depth-get depth-set! viewport-w viewport-h clips
           depth-test? depth-write? color-fn depth-compare]}]
  (let [depth-pass (depth-pass? depth-compare)
        x0 (:x v0)
        y0 (:y v0)
        z0 (:z v0)
        x1 (:x v1)
        y1 (:y v1)
        z1 (:z v1)
        dx (- x1 x0)
        dy (- y1 y0)
        steps (max (mabs dx) (mabs dy))
        steps (if (< steps 1.0) 1.0 steps)]
    (loop [i 0.0]
      (when (<= i steps)
        (let [t (/ i steps)
              x (+ x0 (* dx t))
              y (+ y0 (* dy t))
              z (+ z0 (* (- z1 z0) t))
              px (int x)
              py (int y)]
          (when (and (>= px 0) (< px viewport-w) (>= py 0) (< py viewport-h))
            (when (or (empty? clips)
                      (some (fn [[cx cy cw ch]]
                              (and (>= px cx)
                                   (>= py cy)
                                   (< px (+ cx cw))
                                   (< py (+ cy ch))))
                            clips))
              (when (or (not depth-test?) (depth-pass z (depth-get px py)))
                (when depth-write? (depth-set! px py z))
                (let [[r g b a] (color-fn t)] (put-pixel! px py r g b a)))))
          (recur (+ i 1.0)))))))


;; ---------------------------------------------------------------------------
;; 3D render pass
;; ---------------------------------------------------------------------------

(defn prepare-vertex
  "Transform an object-space vertex into clip space plus its world-space
   lighting bundle [uv normal world-pos color].  world-pos uses model-m;
   normal uses normal-m (the precomputed inverse-transpose of model-m, so the
   4x4 inversion happens once per draw).  Returns {:clip [x y z w] :bundle}."
  [mvp model-m normal-m vert attrs]
  (let [[uv obj-normal _obj-pos color] attrs
        [vx vy vz] vert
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
        normal (vec3-normalize (apply-normal-matrix normal-m
                                                    obj-normal))]
    {:clip (clip-coords mvp vert), :bundle [uv normal world-pos color]}))


(defn- screen-vertex
  "Assemble a rasterizer vertex from a (possibly clipped) clip-space position
   and its carried [uv normal world-pos color] bundle."
  [clip bundle viewport-w viewport-h]
  (let [proj (clip->screen clip viewport-w viewport-h)
        [uv normal world-pos color] bundle]
    {:x (:screen-x proj),
     :y (:screen-y proj),
     :z (:z-ndc proj),
     :inv-w (:inv-w proj),
     :uv uv,
     :normal normal,
     :world-pos world-pos,
     :color color}))


(defn render-3d!
  "Render 3D draws from a lowered pass into the injected sink.
   Sink: {:put-pixel! :depth-get :depth-set! :viewport-w :viewport-h}.
   Draw keys consumed: :pipeline :op :mvp :model-m :lights :camera-pos
   :lighting-enabled :depth-test :depth-write :clips :texture and optional
   :depth-compare (a command/enums :compare keyword, default :less) which is
   threaded to both rasterizers unchanged.
   Each primitive is depth clipped in clip space before projection."
  [pass sink]
  (let [vp-w (:viewport-w sink)
        vp-h (:viewport-h sink)
        base-sink {:put-pixel! (:put-pixel! sink),
                   :depth-get (:depth-get sink),
                   :depth-set! (:depth-set! sink),
                   :viewport-w vp-w,
                   :viewport-h vp-h}]
    (doseq [draw (:draws pass)]
      (let [pipeline (:pipeline draw)
            sink' (assoc base-sink
                         :clips (:clips draw)
                         :depth-test? (:depth-test draw)
                         :depth-write? (:depth-write draw)
                         :depth-compare (:depth-compare draw))]
        (case pipeline
          :clear nil ; handled by caller
          :camera-reset nil
          (:mesh-3d :draw-3d)
          (let [op (:op draw)
                mvp (:mvp draw)
                model-m (:model-m draw)
                normal-m (normal-matrix model-m)
                verts (:vertices op)
                indices (:indices op)
                tex (:texture draw)
                ;; Trilinear mipmapping is per-triangle: the LOD comes
                ;; from the triangle's screen-space UV derivatives, so
                ;; the shade closure is rebuilt per sub-triangle only
                ;; when the texture carries a mip pyramid.  Untextured /
                ;; un-mipped draws reuse one closure for the whole draw.
                mipped? (boolean (:levels tex))
                ;; Unlit + untextured meshes shade to the interpolated
                ;; vertex colour; the rasterizer takes a closure-free
                ;; fast path.
                fast-color? (and (not (:lighting-enabled draw)) (nil? tex))
                base-shade (fn [uv n wp c]
                             (shade-mesh-fragment draw uv n wp c))
                tri-sink (assoc sink'
                                :shade-fn base-shade
                                :fast-color? fast-color?)]
            (doseq [tri indices]
              (let [p0 (prepare-vertex mvp
                                       model-m
                                       normal-m
                                       (nth verts (nth tri 0))
                                       (vertex-attrs op (nth tri 0)))
                    p1 (prepare-vertex mvp
                                       model-m
                                       normal-m
                                       (nth verts (nth tri 1))
                                       (vertex-attrs op (nth tri 1)))
                    p2 (prepare-vertex mvp
                                       model-m
                                       normal-m
                                       (nth verts (nth tri 2))
                                       (vertex-attrs op (nth tri 2)))]
                (doseq [{[c0 c1 c2] :verts, [b0 b1 b2] :attrs}
                        (clip-triangle-depth-attrs (:clip p0)
                                                   (:clip p1)
                                                   (:clip p2)
                                                   (:bundle p0)
                                                   (:bundle p1)
                                                   (:bundle p2))]
                  (let [sv0 (screen-vertex c0 b0 vp-w vp-h)
                        sv1 (screen-vertex c1 b1 vp-w vp-h)
                        sv2 (screen-vertex c2 b2 vp-w vp-h)
                        sink''
                        (if mipped?
                          (let [lod (mip-level-for-triangle
                                      (:x sv0)
                                      (:y sv0)
                                      (nth (:uv sv0) 0)
                                      (nth (:uv sv0) 1)
                                      (:x sv1)
                                      (:y sv1)
                                      (nth (:uv sv1) 0)
                                      (nth (:uv sv1) 1)
                                      (:x sv2)
                                      (:y sv2)
                                      (nth (:uv sv2) 0)
                                      (nth (:uv sv2) 1)
                                      (:width tex)
                                      (:height tex))
                                draw' (assoc draw :mip-level lod)]
                            (assoc sink'
                                   :shade-fn
                                   (fn [uv n wp c]
                                     (shade-mesh-fragment draw' uv n wp c))))
                          tri-sink)]
                    (rasterize-triangle! sv0 sv1 sv2 sink''))))))
          :line-3d
          ;; Lines are unlit and single-coloured: their colour lives in
          ;; the op's :color, so collapse it into :fill (clearing
          ;; per-vertex :colors) before vertex-attrs resolves it.  This
          ;; mirrors pack/unlit-line-draw, which both GPU backends apply;
          ;; without it the software path falls back to the white :fill
          ;; default and every line renders white.
          (let [base-op (:op draw)
                op (assoc base-op
                          :fill (get base-op :color [1.0 1.0 1.0 1.0])
                          :colors nil)
                mvp (:mvp draw)
                model-m (:model-m draw)
                normal-m (normal-matrix model-m)
                verts (:vertices op)
                edges (:edges op)]
            (when edges
              (doseq [[i0 i1] edges]
                (let [p0 (prepare-vertex mvp
                                         model-m
                                         normal-m
                                         (nth verts i0)
                                         (vertex-attrs op i0))
                      p1 (prepare-vertex mvp
                                         model-m
                                         normal-m
                                         (nth verts i1)
                                         (vertex-attrs op i1))]
                  (when-let [{[c0 c1] :verts, [b0 b1] :attrs}
                             (clip-line-depth-attrs (:clip p0)
                                                    (:clip p1)
                                                    (:bundle p0)
                                                    (:bundle p1))]
                    (let [col0 (nth b0 3)
                          col1 (nth b1 3)]
                      (rasterize-line!
                        (screen-vertex c0 b0 vp-w vp-h)
                        (screen-vertex c1 b1 vp-w vp-h)
                        (assoc sink'
                               :color-fn
                               (fn [t]
                                 [(+ (* (nth col0 0) (- 1 t)) (* (nth col1 0) t))
                                  (+ (* (nth col0 1) (- 1 t)) (* (nth col1 1) t))
                                  (+ (* (nth col0 2) (- 1 t)) (* (nth col1 2) t))
                                  (+ (* (nth col0 3) (- 1 t))
                                     (* (nth col1 3) t))])))))))))
          nil)))))


(defn sample-texture-2d
  "WebGPU normalized bilinear CLAMP_TO_EDGE: texel centers at (i+0.5)/size.
   Separate from the legacy 3D sampler so its existing contract is preserved."
  [texture u v]
  (shade/sample-texture-2d texture u v))


(defn pixel-at-cartesian
  "RGBA bytes at y-up integer pixel (x,y) in top-down native readback storage."
  [data width height x y]
  (let [offset (* 4 (+ x (* width (- height 1 y))))]
    (mapv #(bytes/get data (+ offset %)) (range 4))))


;; ---------------------------------------------------------------------------
;; v8-3 reference evaluators: cascaded directional shadows + SSAO
;;
;; Pure portable counterparts of the GPU kernels (v8 §4). They take injected
;; accessor closures (:depth-at and friends) instead of host arrays, so the
;; same code runs on every host; nothing here reads GPU output.
;; ---------------------------------------------------------------------------

(defn select-cascade
  "Deterministic CSM cascade selection (v8 §4.1). split-depths are the
   strictly increasing view-depth far bounds of cascades 0..n-1; the first
   cascade whose split-depth reaches view-depth wins, and fragments beyond the
   last bound clamp to the final cascade. No automatic fitting — splits are
   producer-authored upstream."
  [split-depths view-depth]
  (let [d (double view-depth)]
    (or (first (keep-indexed (fn [i split]
                               (when (<= d (double split)) i))
                             split-depths))
        (dec (count split-depths)))))


(defn- shadow-uv
  "Map a world position through a column-major world-to-shadow matrix to
   normalized top-down shadow-map UVs (v=0 at ndc-y=+1, matching render-3d!
   and WebGPU render targets) plus the projected light depth in v2 NDC z [0,1].
   Returns nil outside the light frustum (outside is lit per v5 §5.2)."
  [world-to-shadow world-pos]
  (let [[x y z w] (clip-coords world-to-shadow world-pos)]
    (when (> (double w) EPSILON)
      (let [ndc-x (/ x w) ndc-y (/ y w) ndc-z (/ z w)]
        (when (and (<= -1.0 ndc-x 1.0) (<= -1.0 ndc-y 1.0) (<= 0.0 ndc-z 1.0))
          {:u (* 0.5 (+ 1.0 ndc-x)), :v (* 0.5 (- 1.0 ndc-y)), :depth ndc-z})))))


(defn sample-csm-pcf-2x2
  "Fixed 2×2 PCF shadow visibility for one fragment (v5 §5.2 / v8 §4.1).
   shadow-map is {:width w :height h :depth-at (fn [tx ty] -> stored light
   depth in [0,1])} sampled at texel centers. The projected depth minus the
   explicit nonnegative bias is compared against the four clamped neighboring
   depth texels around the projected coordinate; the four visibility bits
   average. Returns 1.0 (lit) outside the light frustum."
  [{:keys [width height depth-at]} world-to-shadow bias world-pos]
  (let [w (int width) h (int height)]
    (if-let [{:keys [u v depth]} (shadow-uv world-to-shadow world-pos)]
      (let [cx (- (* u w) 0.5)
            cy (- (* v h) 0.5)
            x0 (int (mfloor cx))
            y0 (int (mfloor cy))
            clamp-x (fn [tx] (max 0 (min (dec w) tx)))
            clamp-y (fn [ty] (max 0 (min (dec h) ty)))
            ref (- depth (double bias))
            lit (fn [tx ty]
                  (if (<= ref (double (depth-at (clamp-x tx) (clamp-y ty)))) 1.0 0.0))]
        (/ (+ (lit x0 y0) (lit (inc x0) y0) (lit x0 (inc y0)) (lit (inc x0) (inc y0)))
           4.0))
      1.0)))


(defn cascade-texel-density
  "Shadow texels per world unit for one cascade of a directional light: the
   map width times the NDC-x gradient of the column-major world-to-shadow
   matrix, halved because NDC spans two units. A directional light matrix is
   affine, so the gradient is position independent; a degenerate or
   perspective row yields 0.0. Cascades covering a wider frustum slice over
   the same map size step this density down (v8 §6 v8-3 gate)."
  [world-to-shadow map-width]
  (let [w (double (nth world-to-shadow 15 0.0))
        gradient (msqrt (+ (mpow (double (nth world-to-shadow 0)) 2.0)
                           (mpow (double (nth world-to-shadow 4)) 2.0)
                           (mpow (double (nth world-to-shadow 8)) 2.0)))]
    (if (or (< (mabs w) EPSILON) (< gradient EPSILON))
      0.0
      (* (double map-width) 0.5 (/ gradient (mabs w))))))


;; --- SSAO (v8 §4.2): fixed revisioned hemisphere kernel + bilateral blur ---

(def ssao-kernel-size-r1
  "Revisioned :ssao-r1 hemisphere kernel sample count."
  16)


(defn- radical-inverse
  "Van der Corput radical inverse of n in an integer base ≥ 2, pure integer
   digit arithmetic so the sequence is byte-stable across hosts."
  [n base]
  (let [b (int base) scale (/ 1.0 b)]
    (loop [n (int n) weight scale acc 0.0]
      (if (zero? n)
        acc
        (recur (quot n b) (* weight scale) (+ acc (* (mod n b) weight)))))))


(defn ssao-kernel-direction-r1
  "Fixed revisioned hemisphere-kernel direction i in [0, ssao-kernel-size-r1):
   stratified hemisphere spiral — height z = (i+0.5)/N, azimuth from the
   golden bit-reversed sequence. Unit length by construction; no host
   randomness, so the kernel is byte-stable across hosts."
  [i]
  (let [z (/ (+ (double i) 0.5) ssao-kernel-size-r1)
        r (msqrt (- 1.0 (* z z)))
        phi (* 2.0 PI (radical-inverse (inc (int i)) 2))]
    [(* r (mcos phi)) (* r (msin phi)) z]))


(defn- unproject-ndc
  "Inverse-project NDC [x y z] to view space (camera at the origin looking
   down -z) through a column-major 16-vec inverse projection."
  [inv-projection x y z]
  (let [[cx cy cz cw] (clip-coords inv-projection [x y z])]
    (when (> (double cw) EPSILON)
      [(/ cx cw) (/ cy cw) (/ cz cw)])))


(defn- cross3
  [[ax ay az] [bx by bz]]
  [(- (* ay bz) (* az by))
   (- (* az bx) (* ax bz))
   (- (* ax by) (* ay bx))])


(defn- scale3
  [[x y z] k]
  [(* (double x) (double k)) (* (double y) (double k)) (* (double z) (double k))])


(defn- orient-to-camera
  "Flip a reconstructed view-space normal so it faces the camera, which the
   supplied inverse projection places at the view-space origin."
  [normal p]
  (let [n (vec3-normalize normal)]
    (if (> (dot3 n p) 0.0) (scale3 n -1.0) n)))


(defn- tangent-frame
  "Orthonormal [tangent bitangent] spanning the plane of a unit normal, built
   from a fixed helper axis so the frame is a pure function of the normal."
  [normal]
  (let [helper (if (< (mabs (double (nth normal 0))) 0.9)
                 [1.0 0.0 0.0]
                 [0.0 1.0 0.0])
        tangent (vec3-normalize (cross3 helper normal))]
    [tangent (cross3 normal tangent)]))


(defn ssao-r1-occlusion
  "Deterministic :ssao-r1 hemisphere-kernel occlusion for one pixel of a depth
   buffer (v8 §4.2). depth-buffer is {:width w :height h :depth-at (fn [px py]
   -> NDC z in [0,1])}; inv-projection is the op's column-major 16-vec, whose
   strict inverse reprojects kernel samples. The surface normal comes from
   screen-space derivatives of the unprojected position, oriented toward the
   camera; each of the ssao-kernel-size-r1 hemisphere directions is placed in
   that tangent frame at radius, reprojected, and counts as occluded when the
   stored surface at the landing pixel is nearer the camera than the sample by
   more than bias, inside the radius range check. Returns occlusion in [0,1]
   (1 = fully occluded), or 0.0 when the pixel does not unproject."
  [{:keys [width height depth-at]} inv-projection radius bias px py]
  (let [w (int width) h (int height)
        radius (double radius) bias (double bias)
        projection (mat4-invert (mapv double inv-projection))
        clamp-x (fn [x] (max 0 (min (dec w) (int (mfloor (+ (double x) 0.5))))))
        clamp-y (fn [y] (max 0 (min (dec h) (int (mfloor (+ (double y) 0.5))))))
        ndc-x (fn [x] (- (* 2.0 (/ (+ (double x) 0.5) (double w))) 1.0))
        ndc-y (fn [y] (- 1.0 (* 2.0 (/ (+ (double y) 0.5) (double h)))))
        view-at (fn [x y]
                  (unproject-ndc inv-projection (ndc-x x) (ndc-y y)
                                 (double (depth-at (clamp-x x) (clamp-y y)))))
        view-depth (fn [p] (- (double (nth p 2))))]
    (if-let [p (view-at px py)]
      (let [dx+ (view-at (inc (clamp-x px)) py)
            dy+ (view-at px (inc (clamp-y py)))
            normal (when (and dx+ dy+)
                     (orient-to-camera (cross3 (vec3-sub dx+ p)
                                               (vec3-sub dy+ p))
                                       p))]
        (if-not normal
          0.0
          (let [[tangent bitangent] (tangent-frame normal)
                surface-depth (view-depth p)
                sample-view (fn [i]
                              (let [[kx ky kz] (ssao-kernel-direction-r1 i)]
                                (vec3-add
                                  p
                                  (scale3 (vec3-add
                                            (vec3-add (scale3 tangent kx)
                                                      (scale3 bitangent ky))
                                            (scale3 normal kz))
                                          radius))))
                occluded? (fn [i]
                            (let [sp (sample-view i)
                                  sample-depth (view-depth sp)
                                  [cx cy cz cw] (clip-coords projection sp)]
                              (and (> (mabs (double cw)) EPSILON)
                                   (let [sx (- (* (+ 1.0 (/ cx cw)) 0.5 (double w)) 0.5)
                                         sy (- (* (- 1.0 (/ cy cw)) 0.5 (double h)) 0.5)
                                         sz (/ cz cw)]
                                     (and (<= -0.5 (double sx) (- (double w) 0.5))
                                          (<= -0.5 (double sy) (- (double h) 0.5))
                                          (<= 0.0 (double sz) 1.0)
                                          (when-let [hit (view-at sx sy)]
                                            (let [hit-depth (view-depth hit)]
                                              (and (< (mabs (- surface-depth hit-depth)) radius)
                                                   (< (+ hit-depth bias)
                                                      sample-depth)))))))))
                occluded (reduce (fn [n i] (if (occluded? i) (inc n) n))
                                 0 (range ssao-kernel-size-r1))]
            (/ (double occluded) (double ssao-kernel-size-r1)))))
      0.0)))


(def ^:private bilateral-window-r1
  "Fixed :ssao-bilateral-blur-r1 integer texel offsets (v5 §5.4 blur style)."
  [-2 -1 0 1 2])


(defn ssao-bilateral-blur-r1
  "Deterministic depth-aware bilateral blur of an :ssao-r1 occlusion map
   (v8 §4.2) over the fixed 5x5 integer-offset window. Spatial weights are a
   Gaussian of the texel offset with spatial-sigma; range weights are a
   Gaussian of the NDC depth difference with depth-sigma, so a crevice edge
   keeps its contrast instead of bleeding across the discontinuity. Texels
   outside the map clamp. Returns the blurred occlusion in [0,1]."
  ([occlusion-at depth-buffer px py]
   (ssao-bilateral-blur-r1 occlusion-at depth-buffer px py 1.2 0.02))
  ([occlusion-at {:keys [width height depth-at]} px py spatial-sigma depth-sigma]
   (let [w (int width) h (int height)
         clamp-x (fn [x] (max 0 (min (dec w) (int x))))
         clamp-y (fn [y] (max 0 (min (dec h) (int y))))
         z-at (fn [x y] (double (depth-at (clamp-x x) (clamp-y y))))
         ao-at (fn [x y] (double (occlusion-at (clamp-x x) (clamp-y y))))
         zc (z-at px py)
         s2 (* 2.0 (double spatial-sigma) (double spatial-sigma))
         d2 (* 2.0 (double depth-sigma) (double depth-sigma))]
     (loop [offsets (for [dy bilateral-window-r1 dx bilateral-window-r1] [dx dy])
            weight-sum 0.0 acc 0.0]
       (if-not (seq offsets)
         (if (zero? weight-sum) (ao-at px py) (/ acc weight-sum))
         (let [[dx dy] (first offsets)
               spatial (mexp (/ (- (+ (* (double dx) (double dx))
                                      (* (double dy) (double dy)))) s2))
               dz (- (z-at (+ (int px) dx) (+ (int py) dy)) zc)
               weight (* spatial (mexp (/ (- (* dz dz)) d2)))]
           (recur (next offsets)
                  (+ weight-sum weight)
                  (+ acc (* weight (ao-at (+ (int px) dx) (+ (int py) dy)))))))))))


;; ---------------------------------------------------------------------------
;; v8-4 reference evaluator: Halton sub-pixel jitter + :taa-resolve-r1
;;
;; Pure portable counterparts of the v8 §4.3 temporal kernel. As with the v8-3
;; evaluators the buffers are injected accessor maps rather than host arrays,
;; so the accumulation is byte-stable on every host and reads no GPU output.
;; ---------------------------------------------------------------------------

(defn halton-jitter-2d
  "Deterministic base-2/base-3 Halton sub-pixel jitter for frame-index of a
   temporal sequence (v8 §4.3), as the NDC offset pair that :camera3d/jitter
   applies to the projection. Each Halton sample in [0,1) is centered onto the
   texel grid — [-0.5, 0.5] texels, the range a TAA jitter needs — then scaled
   by the two-unit NDC span over the target's width and height. frame-index
   alone selects the phase: no host randomness, no hidden frame counter."
  [frame-index width height]
  (let [jx (- (radical-inverse (int frame-index) 2) 0.5)
        jy (- (radical-inverse (int frame-index) 3) 0.5)]
    [(* 2.0 (/ jx (double width)))
     (* 2.0 (/ jy (double height)))]))


(def taa-blend-factor-default-r1
  "Weight of the current frame in :taa-resolve-r1's lerp(history, current,
  :blend-factor) when the op omits :blend-factor."
  0.1)


(def ^:private taa-window-r1
  "Fixed :taa-resolve-r1 neighborhood integer texel offsets (3x3)."
  [-1 0 1])


(defn- bilinear-color
  "Clamped bilinear sample of a color buffer at continuous pixel coordinates,
   texel centers on the integers. Integer coordinates return that texel
   exactly, so an integer reprojection never invents a neighbor's color."
  [{:keys [width height color-at]} x y]
  (let [w (int width) h (int height)
        x0 (int (mfloor x)) y0 (int (mfloor y))
        fx (- (double x) (double x0)) fy (- (double y) (double y0))
        clamp-x (fn [tx] (max 0 (min (dec w) tx)))
        clamp-y (fn [ty] (max 0 (min (dec h) ty)))
        c00 (color-at (clamp-x x0) (clamp-y y0))
        c10 (color-at (clamp-x (inc x0)) (clamp-y y0))
        c01 (color-at (clamp-x x0) (clamp-y (inc y0)))
        c11 (color-at (clamp-x (inc x0)) (clamp-y (inc y0)))
        w00 (* (- 1.0 fx) (- 1.0 fy)) w10 (* fx (- 1.0 fy))
        w01 (* (- 1.0 fx) fy) w11 (* fx fy)]
    (mapv (fn [i]
            (+ (* w00 (double (nth c00 i))) (* w10 (double (nth c10 i)))
               (* w01 (double (nth c01 i))) (* w11 (double (nth c11 i)))))
          [0 1 2 3])))


(defn- neighborhood-aabb
  "Per-channel [min max] of the clamped 3x3 neighborhood of a color buffer
   around (px,py). Reprojected history is clamped into this box, which is what
   bounds a ghosting trail: a stale sample can never paint a color the current
   frame does not already contain locally."
  [{:keys [width height color-at]} px py]
  (let [w (int width) h (int height)
        clamp-x (fn [tx] (max 0 (min (dec w) tx)))
        clamp-y (fn [ty] (max 0 (min (dec h) ty)))
        colors (vec (for [dy taa-window-r1 dx taa-window-r1]
                      (color-at (clamp-x (+ (int px) dx)) (clamp-y (+ (int py) dy)))))]
    [(mapv (fn [i] (reduce min (map #(double (nth % i)) colors))) [0 1 2 3])
     (mapv (fn [i] (reduce max (map #(double (nth % i)) colors))) [0 1 2 3])]))


(defn taa-resolve-pixel-r1
  "Deterministic :taa-resolve-r1 for one pixel (v8 §4.3). current-buf and
   history-buf are {:width w :height h :color-at (fn [px py] -> [r g b a])};
   velocity-buf supplies {:velocity-at (fn [px py] -> [vx vy])}, this frame's
   screen-space motion in pixels, so the history sample lands at
   (px - vx, py - vy) under clamped bilinear filtering. The reprojected color
   is clamped into current-buf's 3x3 neighborhood AABB, then blended as
   lerp(clamped-history, current, :blend-factor).

   A nil history-buf — or :taa/history :none in params — is the producer's
   init case (v8 §4.3: a dropped frame or device loss resets the chain): the
   current color is returned without reading history or velocity."
  [{:keys [color-at] :as current-buf} velocity-buf history-buf params px py]
  (let [alpha (double (get params :blend-factor taa-blend-factor-default-r1))
        current (mapv double (color-at px py))]
    (if (or (nil? history-buf) (= :none (:taa/history params)))
      current
      (let [[vx vy] ((:velocity-at velocity-buf) px py)
            history (bilinear-color history-buf
                                    (- (double px) (double vx))
                                    (- (double py) (double vy)))
            [lo hi] (neighborhood-aabb current-buf px py)
            clamped (mapv (fn [i]
                            (min (double (nth hi i))
                                 (max (double (nth lo i)) (double (nth history i)))))
                          [0 1 2 3])]
        (mapv (fn [i]
                (+ (double (nth clamped i))
                   (* alpha (- (double (nth current i)) (double (nth clamped i))))))
              [0 1 2 3])))))


(defn taa-resolve-r1
  "Whole-target :taa-resolve-r1: taa-resolve-pixel-r1 over the destination
   extent, returned as rows of [r g b a] vectors addressed [py px] so a fixture
   can diff an accumulated frame against a reference without any host array
   type. history-buf is the previous frame's resolved target, or nil to
   initialize from the current frame alone."
  [current-buf velocity-buf history-buf params]
  (let [{:keys [width height]} current-buf]
    (mapv (fn [py]
            (mapv (fn [px]
                    (taa-resolve-pixel-r1 current-buf velocity-buf history-buf
                                          params px py))
                  (range (int width))))
          (range (int height)))))


(defn render-2d!
  "Rasterize screen-space Packed12F triangle vertices. sink supplies
   :viewport-w/:viewport-h and :put-pixel! (x, top-down-row, r, g, b, a).
   The sink owns source-over blending/storage; optional :texture is realized
   RGBA8, :clips are top-down scissor rectangles. No depth or color conversion."
  [vertices {:keys [viewport-h texture] :as sink}]
  (let [vertex (fn [p]
                 {:x (nth p 0) :y (- viewport-h (nth p 1)) :z 0.0 :inv-w 1.0
                  :uv (subvec p 3 5) :normal (subvec p 5 8)
                  :world-pos (subvec p 0 3) :color (subvec p 8 12)})
        shade (fn [[u v] _normal _world color]
                (mapv clamp01 (if texture (mapv * color (sample-texture-2d texture u v)) color)))
        sink (assoc sink :depth-test? false :depth-write? false :shade-fn shade)]
    (doseq [[a b c] (partition 3 vertices)]
      (rasterize-triangle! (vertex a) (vertex b) (vertex c) sink)))
  nil)


(defn depth-order
  "Order one depth-resolved scope for one view. Preserve authored order
   within the solid phase and at equal distance. Never sort UI siblings."
  [draws]
  (let [solid? #(contains? #{:opaque :masked} (:mode %))
        transparent (remove solid? draws)]
    (when (or (> (count (set (map :view draws))) 1)
              (some #(or (not (#{:blend :transmission} (:mode %)))
                         (not (finite-number? (:distance %)))
                         (and (:exact? %) (:intersects? %))) transparent))
      (reject! :depth-order "Cannot prove a single-view transparency order"))
    (into (filterv solid? draws)
          (map second (sort-by (fn [[i d]] [(- (:distance d)) i]) (map-indexed vector transparent))))))


(defn cartesian-clip
  "Apply the local affine before projection of Cartesian coordinates."
  [model [width height] point]
  (when-not (and (pos? width) (pos? height)) (reject! "Empty projection extent"))
  (let [[x y] (transform-point (matrix4->affine model) point)]
    [(- (/ (* 2.0 x) width) 1.0) (- (/ (* 2.0 y) height) 1.0)]))


;; ---------------------------------------------------------------------------
;; Portable little-endian binary packing for canonical dao.nao.wgpu buffers
;; ---------------------------------------------------------------------------

(defn- pow2
  [e]
  (cond
    (zero? e) 1.0
    (pos? e) (loop [k e acc 1.0]
               (if (zero? k) acc (recur (dec k) (* acc 2.0))))
    :else (loop [k (- e) acc 1.0]
            (if (zero? k) acc (recur (dec k) (* acc 0.5))))))


(defn- f32-bits
  "IEEE-754 binary32 bit pattern (unsigned 32-bit integer) for finite double x."
  [x]
  (when-not (finite-number? x)
    (reject! (str "Expected finite number for f32 buffer packing, observed " x)))
  (let [d (double x)]
    (if (zero? d)
      0
      (let [sign (if (< d 0.0) 1 0)
            v (if (< d 0.0) (- d) d)
            [e m] (loop [e 0 m v]
                    (cond
                      (>= m 2.0) (recur (inc e) (* m 0.5))
                      (< m 1.0) (recur (dec e) (* m 2.0))
                      :else [e m]))]
        (cond
          (> e 127)
          ;; Clamp finite overflow to max finite f32
          (+ (* sign 2147483648) (* 254 8388608) 8388607)

          (< e -149)
          (* sign 2147483648)

          (< e -126)
          (let [scaled (* v (pow2 149))
                fl (int scaled)
                frac (- scaled fl)
                rounded (cond
                          (> frac 0.5) (inc fl)
                          (< frac 0.5) fl
                          (odd? fl) (inc fl)
                          :else fl)]
            (+ (* sign 2147483648) rounded))

          :else
          (let [scaled (* (- m 1.0) 8388608.0)
                fl (int scaled)
                frac (- scaled fl)
                rounded (cond
                          (> frac 0.5) (inc fl)
                          (< frac 0.5) fl
                          (odd? fl) (inc fl)
                          :else fl)
                [exp' frac'] (if (= rounded 8388608)
                               [(+ e 128) 0]
                               [(+ e 127) rounded])]
            (+ (* sign 2147483648) (* exp' 8388608) frac')))))))


(defn- push-u16-le!
  [acc v]
  (let [n (int v)]
    (-> acc
        (conj! (mod n 256))
        (conj! (mod (quot n 256) 256)))))


(defn- push-u32-le!
  [acc v]
  (let [b0 (mod v 256)
        v1 (quot v 256)
        b1 (mod v1 256)
        v2 (quot v1 256)
        b2 (mod v2 256)
        b3 (mod (quot v2 256) 256)]
    (-> acc
        (conj! b0)
        (conj! b1)
        (conj! b2)
        (conj! b3))))


(defn- push-f32-le!
  [acc x]
  (push-u32-le! acc (f32-bits x)))


(defn pack-f32-bytes
  "Pack a sequence of finite numbers as little-endian IEEE-754 binary32 bytes."
  [xs]
  (bytes/from-vector
    (persistent!
      (reduce push-f32-le! (transient []) xs))))


(defn mat4-transpose
  "Transpose a column-major 16-vec matrix."
  [m]
  (vec (for [i (range 16)]
         (double (nth m (+ (quot i 4) (* 4 (mod i 4))))))))


;; ---------------------------------------------------------------------------
;; P4-R5: Skin, morph, and instanced prototype lowering onto dao.nao.wgpu
;; ---------------------------------------------------------------------------

(defn pack-joint-matrices
  "Pack a sequence of column-major 16-vec skin matrices (posed * inverse-bind)
   into a host byte array for a read-only storage buffer. Each joint occupies
   128 bytes: pose mat4x4f (64 bytes) followed by normal mat4x4f =
   transpose(mat4-invert(pose)) (64 bytes)."
  [matrices]
  (when-not (and (sequential? matrices) (seq matrices))
    (reject! "pack-joint-matrices requires a non-empty sequence of 16-vec matrices"))
  (let [acc (reduce (fn [a m]
                      (when-not (matrix-valid-numbers? m 16)
                        (reject! "Each joint matrix must be a 16-element finite vector"))
                      (let [nm (mat4-transpose (mat4-invert m))]
                        (reduce push-f32-le!
                                (reduce push-f32-le! a m)
                                nm)))
                    (transient [])
                    matrices)]
    (bytes/from-vector (persistent! acc))))


(defn pack-instance-transforms
  "Pack a sequence of per-instance placement transforms (column-major 16-vec
   matrices or {:transform mat4} maps) into a 64-byte-per-instance host byte
   array suitable for a :step :instance vertex buffer (4 float32x4 columns)."
  [instances]
  (when-not (and (sequential? instances) (seq instances))
    (reject! "pack-instance-transforms requires a non-empty sequence of transforms"))
  (let [acc (reduce (fn [a item]
                      (let [m (if (map? item) (:transform item) item)]
                        (when-not (matrix-valid-numbers? m 16)
                          (reject! "Each instance transform must be a 16-element finite vector"))
                        (reduce push-f32-le! a m)))
                    (transient [])
                    instances)]
    (bytes/from-vector (persistent! acc))))


(defn pack-camera-morph-uniforms
  "Pack view-projection mat4 (64 bytes) + morph weight vec4 [w 0 0 0] (16 bytes)
   = 80 bytes for the scene uniform buffer."
  [view-proj morph-weight]
  (when-not (matrix-valid-numbers? view-proj 16)
    (reject! "view-proj must be a 16-element finite vector"))
  (when-not (finite-number? morph-weight)
    (reject! "morph-weight must be finite"))
  (pack-f32-bytes (concat view-proj [(double morph-weight) 0.0 0.0 0.0])))


(def skinned-vertex-layout
  "Canonical vertex buffer layout (slot 0, 56 bytes/vertex) for skinned meshes:
   pos:f32x3(0), normal:f32x3(12), uv:f32x2(24), joints:u16x4(32), weights:f32x4(40)."
  {:stride 56
   :step :vertex
   :attrs [[0 0 :float32x3]
           [1 12 :float32x3]
           [2 24 :float32x2]
           [3 32 :uint16x4]
           [4 40 :float32x4]]})


(def morph-delta-vertex-layout
  "Canonical vertex buffer layout (slot 1, 12 bytes/vertex) for morph position deltas."
  {:stride 12
   :step :vertex
   :attrs [[5 0 :float32x3]]})


(def instance-transform-vertex-layout
  "Canonical vertex buffer layout (slot 2, 64 bytes/instance) for instanced placement
   mat4 columns."
  {:stride 64
   :step :instance
   :attrs [[6 0 :float32x4]
           [7 16 :float32x4]
           [8 32 :float32x4]
           [9 48 :float32x4]]})


(def max-morph-targets
  "Maximum number of morph targets supported by the canonical skin/morph/instanced shader."
  1)


(defn pack-prototype-mesh
  "Pack a prototype primitive (from dao.gltf or scene) into canonical vertex,
   morph-delta, and padded index byte arrays plus their WGPU vertex layouts.
   Explicitly refuses primitives whose morph target count exceeds max-morph-targets."
  [primitive]
  (let [attrs (:attributes primitive)
        positions (:position attrs)
        vcount (count positions)
        morph-targets (:morph-targets primitive)
        _ (when-not (pos? vcount)
            (reject! "Prototype primitive must have at least one vertex"))
        _ (when (> (count morph-targets) max-morph-targets)
            (reject! :unsupported-morph-target-count
                     (str "Prototype primitive has " (count morph-targets)
                          " morph targets; shader limit is " max-morph-targets)))
        normals (:normal attrs)
        uvs (:uv/set0 attrs)
        joints (:skin/indices attrs)
        weights (:skin/weights attrs)
        morph-deltas (get-in morph-targets [0 :position])
        indices (or (:indices primitive) (vec (range vcount)))
        vbytes (loop [i 0
                      acc (transient [])]
                 (if (< i vcount)
                   (let [[px py pz] (nth positions i)
                         [nx ny nz] (if normals (nth normals i) [0.0 1.0 0.0])
                         [u v] (if uvs (nth uvs i) [0.0 0.0])
                         [j0 j1 j2 j3] (if joints (nth joints i) [0 0 0 0])
                         [w0 w1 w2 w3] (if weights (nth weights i) [1.0 0.0 0.0 0.0])
                         acc (-> acc
                                 (push-f32-le! px) (push-f32-le! py) (push-f32-le! pz)
                                 (push-f32-le! nx) (push-f32-le! ny) (push-f32-le! nz)
                                 (push-f32-le! u) (push-f32-le! v)
                                 (push-u16-le! j0) (push-u16-le! j1) (push-u16-le! j2) (push-u16-le! j3)
                                 (push-f32-le! w0) (push-f32-le! w1) (push-f32-le! w2) (push-f32-le! w3))]
                     (recur (inc i) acc))
                   (bytes/from-vector (persistent! acc))))
        mbytes (loop [i 0
                      acc (transient [])]
                 (if (< i vcount)
                   (let [[dx dy dz] (if morph-deltas (nth morph-deltas i) [0.0 0.0 0.0])]
                     (recur (inc i) (-> acc (push-f32-le! dx) (push-f32-le! dy) (push-f32-le! dz))))
                   (bytes/from-vector (persistent! acc))))
        max-idx (reduce max 0 indices)
        short? (< max-idx 65536)
        raw-idx (persistent!
                  (reduce (if short? push-u16-le! push-u32-le!)
                          (transient [])
                          indices))
        pad (mod (- (count raw-idx)) 4)
        ibytes (bytes/from-vector (into raw-idx (repeat pad 0)))]
    {:vertex-bytes vbytes
     :vertex-layout skinned-vertex-layout
     :morph-bytes mbytes
     :morph-layout morph-delta-vertex-layout
     :index-bytes ibytes
     :index-format (if short? :uint16 :uint32)
     :index-count (count indices)
     :vertex-count vcount}))


(defn skin-morph-instanced-wgsl
  "Canonical WGSL shader for skinned, morphed, and instanced prototype draws.
   Applies morph deltas BEFORE skinning (v11 §3.2), then weighted joint blend,
   then per-instance placement transform, then view-projection."
  []
  (str
    "struct Camera { view_proj: mat4x4f, morph_weight: vec4f };\n"
    "struct Joint { pose: mat4x4f, normal: mat4x4f };\n"
    "@group(0) @binding(0) var<uniform> camera: Camera;\n"
    "@group(0) @binding(1) var<storage, read> joints: array<Joint>;\n"
    "struct VertexOut {\n"
    "  @builtin(position) position: vec4f,\n"
    "  @location(0) normal: vec3f,\n"
    "  @location(1) uv: vec2f,\n"
    "};\n"
    "@vertex fn vs_main(\n"
    "  @location(0) pos: vec3f,\n"
    "  @location(1) normal: vec3f,\n"
    "  @location(2) uv: vec2f,\n"
    "  @location(3) joint_ids: vec4u,\n"
    "  @location(4) weights: vec4f,\n"
    "  @location(5) morph_delta: vec3f,\n"
    "  @location(6) inst0: vec4f,\n"
    "  @location(7) inst1: vec4f,\n"
    "  @location(8) inst2: vec4f,\n"
    "  @location(9) inst3: vec4f\n"
    ") -> VertexOut {\n"
    "  let morphed = vec4f(pos + camera.morph_weight.x * morph_delta, 1.0);\n"
    "  var skinned_p = vec3f(0.0);\n"
    "  var skinned_n = vec3f(0.0);\n"
    "  for (var i = 0u; i < 4u; i = i + 1u) {\n"
    "    let j = joints[joint_ids[i]];\n"
    "    skinned_p = skinned_p + weights[i] * (j.pose * morphed).xyz;\n"
    "    skinned_n = skinned_n + weights[i] * (j.normal * vec4f(normal, 0.0)).xyz;\n"
    "  }\n"
    "  let inst_m = mat4x4f(inst0, inst1, inst2, inst3);\n"
    "  let world_p = inst_m * vec4f(skinned_p, 1.0);\n"
    "  let c0 = inst0.xyz;\n"
    "  let c1 = inst1.xyz;\n"
    "  let c2 = inst2.xyz;\n"
    "  let cof0 = cross(c1, c2);\n"
    "  let cof1 = cross(c2, c0);\n"
    "  let cof2 = cross(c0, c1);\n"
    "  let det = dot(c0, cof0);\n"
    "  let inv_det = select(1.0 / det, 1.0, abs(det) < 1e-12);\n"
    "  let inv_t = mat3x3f(cof0, cof1, cof2) * inv_det;\n"
    "  let world_n = normalize(inv_t * skinned_n);\n"
    "  return VertexOut(camera.view_proj * world_p, world_n, uv);\n"
    "}\n"
    "@fragment fn fs_main(in: VertexOut) -> @location(0) vec4f {\n"
    "  let n = normalize(in.normal);\n"
    "  let l = normalize(vec3f(0.4, 0.8, 0.45));\n"
    "  let ndl = max(dot(n, l), 0.15);\n"
    "  return vec4f(vec3f(ndl), 1.0);\n"
    "}\n"))


(defn- inc-revision
  [[lo hi]]
  (let [lo' (inc (long lo))]
    (if (>= lo' 4294967296)
      [0 (inc (long hi))]
      [lo' (long hi)])))


(defn- mat4-linear-det
  "Determinant of the upper-left 3x3 linear block of a column-major 16-vec
   placement transform (or {:transform mat4} map)."
  [m]
  (let [m (if (map? m) (:transform m) m)
        a00 (double (nth m 0))  a10 (double (nth m 1))  a20 (double (nth m 2))
        a01 (double (nth m 4))  a11 (double (nth m 5))  a21 (double (nth m 6))
        a02 (double (nth m 8))  a12 (double (nth m 9))  a22 (double (nth m 10))]
    (+ (* a00 (- (* a11 a22) (* a21 a12)))
       (* (- a01) (- (* a10 a22) (* a20 a12)))
       (* a02 (- (* a10 a21) (* a20 a11))))))


(def ^:private material-appearance-keys
  [:alpha-mode :base-color-factor :metallic :roughness
   :base-color-texture :metallic-roughness-texture :normal-texture :occlusion-texture
   :emissive-factor :emissive-strength :clearcoat :transmission :sheen])


(defn- buffer-put-cmd
  ([epoch req id usage data]
   (buffer-put-cmd epoch req id usage data [1 0] nil nil))
  ([epoch req id usage data next-rev generation expected-rev]
   (cond-> {:dao.nao.wgpu/op :dao.nao.wgpu/resource
            :dao.nao.wgpu/action :put
            :dao.nao.wgpu/epoch epoch
            :dao.nao.wgpu/request [req 0]
            :dao.nao.wgpu/id id
            :dao.nao.wgpu/kind :buffer
            :dao.nao.wgpu/size (bytes/length data)
            :dao.nao.wgpu/usage (conj usage :copy-dst)
            :dao.nao.wgpu/next-revision next-rev
            :dao.nao.wgpu/data data}
     (some? generation) (assoc :dao.nao.wgpu/generation generation)
     (some? expected-rev) (assoc :dao.nao.wgpu/expected-revision expected-rev))))


(defn- resolve-attachment-target
  [target versions write?]
  (if (map? target)
    (let [rid (:resource target)
          prior (get versions rid)
          gen (or (:generation prior) (:generation target))
          expected (or (:dao.nao.wgpu/expected-revision target)
                       (:revision prior)
                       (:revision target)
                       [1 0])
          next-rev (or (:dao.nao.wgpu/next-revision target)
                       (when write? (inc-revision expected)))
          resolved (cond-> (assoc target :generation gen)
                     write? (-> (dissoc :revision)
                                (assoc :dao.nao.wgpu/expected-revision expected
                                       :dao.nao.wgpu/next-revision next-rev))
                     (not write?) (assoc :revision expected))
          versions' (if (and rid gen (or next-rev expected))
                      (assoc versions rid {:generation gen :revision (or next-rev expected)})
                      versions)]
      [resolved versions'])
    [target versions]))


(defn lower-prototype-draw
  "Lower a skinned, morphed, and instanced prototype draw onto the existing
   canonical dao.nao.wgpu command vocabulary (ZERO host ABI additions).

   When :shared-prototype is provided ({:vertices-ref :morph-ref :indices-ref
   :index-format :index-count}), the prototype's geometry buffers are reused
   rather than re-uploaded.

   When :emit-pass? is false, emits only resource/program upload commands and
   returns :render-op so callers can batch multiple draws into a single pass.

   Threads :resource-versions (or :versions), a map of
   {resource-id {:generation g :revision [lo hi]}}, emitting update puts with
   :generation, :expected-revision, and consecutive :next-revision when a
   resource ID is already live on the device.

   Returns {:commands [...] :render-op {...} :next-request n :next-generation g
            :resource-versions {...} :prototype-refs {...} :program-id ...
            :instance-count k :index-count m :diagnostics [...]}."
  [{:keys [epoch request-start generation-start id-prefix primitive skin-matrices
           morph-weight instances view-proj color-target color-format color-load
           depth-target depth-format depth-load depth-store clear-color surface
           attempt present? shared-prototype program-id emit-program? emit-pass?
           resource-versions versions material double-sided? double-sided
           source node-path]
    :or {epoch 1
         request-start 1
         generation-start 1
         id-prefix "scene"
         morph-weight 0.0
         color-target :surface
         color-format :rgba8unorm
         color-load :clear
         depth-format :depth32float
         depth-load :clear
         depth-store :store
         clear-color [0.0 0.0 0.0 1.0]
         present? false
         emit-program? true
         emit-pass? true}}]
  (let [skin-mats (if (seq skin-matrices) skin-matrices [(identity-mat4)])
        inst-mats (if (seq instances) instances [(identity-mat4)])
        vp (or view-proj (identity-mat4))
        pfx (if (keyword? id-prefix) (name id-prefix) (str id-prefix))
        lid (fn [suffix] (keyword pfx suffix))
        prog-id (or program-id (lid "skin-morph-program"))
        req (atom request-start)
        next-req! (fn [] (let [r @req] (swap! req inc) r))
        gen (atom generation-start)
        next-gen! (fn [] (let [g @gen] (swap! gen inc) g))
        ver-state (atom (or resource-versions versions {}))
        put-buf! (fn [id usage data]
                   (let [prior (get @ver-state id)
                         next-rev (if prior (inc-revision (:revision prior)) [1 0])
                         new-gen (next-gen!)
                         cmd (buffer-put-cmd epoch (next-req!) id usage data next-rev
                                             (:generation prior) (:revision prior))]
                     (swap! ver-state assoc id {:generation new-gen :revision next-rev})
                     [cmd {:resource id :generation new-gen :revision next-rev}]))
        [proto-cmds proto-refs]
        (if shared-prototype
          [[] shared-prototype]
          (let [packed (pack-prototype-mesh primitive)
                [v-cmd v-ref] (put-buf! (lid "vertices") #{:vertex} (:vertex-bytes packed))
                [m-cmd m-ref] (put-buf! (lid "morph") #{:vertex} (:morph-bytes packed))
                [i-cmd i-ref] (put-buf! (lid "indices") #{:index} (:index-bytes packed))]
            [[v-cmd m-cmd i-cmd]
             {:vertices-ref v-ref
              :morph-ref m-ref
              :indices-ref i-ref
              :index-format (:index-format packed)
              :index-count (:index-count packed)}]))
        cam-bytes (pack-camera-morph-uniforms vp morph-weight)
        joints-bytes (pack-joint-matrices skin-mats)
        inst-bytes (pack-instance-transforms inst-mats)
        [cam-cmd cam-ref] (put-buf! (lid "camera-morph") #{:uniform} cam-bytes)
        [joints-cmd joints-ref] (put-buf! (lid "joints") #{:storage} joints-bytes)
        [inst-cmd inst-ref] (put-buf! (lid "instances") #{:vertex} inst-bytes)
        mat (or material (when (map? (:material primitive)) (:material primitive)))
        is-double-sided? (boolean (or double-sided? double-sided
                                      (:double-sided? mat) (:double-sided mat)
                                      (:double-sided? primitive) (:double-sided primitive)))
        dets (mapv mat4-linear-det inst-mats)
        neg-dets? (every? neg? dets)
        pos-or-zero-dets? (every? #(>= % 0.0) dets)
        mixed-winding? (and (not neg-dets?) (not pos-or-zero-dets?))
        front-face (if neg-dets? :cw :ccw)
        cull (if is-double-sided? :none :back)
        prog-cmds (if emit-program?
                    (let [wgsl (skin-morph-instanced-wgsl)]
                      [{:dao.nao.wgpu/op :dao.nao.wgpu/program
                        :dao.nao.wgpu/epoch epoch
                        :dao.nao.wgpu/request [(next-req!) 0]
                        :dao.nao.wgpu/id prog-id
                        :dao.nao.wgpu/wgsl wgsl
                        :dao.nao.wgpu/digest (jing/blake3 wgsl)
                        :dao.nao.wgpu/bindings [[[0 0] :uniform #{:vertex} {}]
                                                [[0 1] :read-only-storage #{:vertex} {}]]
                        :dao.nao.wgpu/vertex [skinned-vertex-layout
                                              morph-delta-vertex-layout
                                              instance-transform-vertex-layout]}])
                    [])
        render-op {:program prog-id
                   :entry {:vertex "vs_main" :fragment "fs_main"}
                   :state (cond-> {:topology :triangle-list
                                   :cull cull
                                   :front-face front-face
                                   :targets [{:format color-format}]}
                            depth-target
                            (assoc :depth-stencil {:format depth-format
                                                   :compare :less
                                                   :write? true}))
                   :vertices {0 (:vertices-ref proto-refs)
                              1 (:morph-ref proto-refs)
                              2 inst-ref}
                   :index (assoc (:indices-ref proto-refs) :format (:index-format proto-refs))
                   :bind {[0 0] cam-ref
                          [0 1] joints-ref}
                   :dao.nao.wgpu/stencil-reference 0
                   :draw {:indexed? true
                          :count (:index-count proto-refs)
                          :instances (count inst-mats)}}
        pass-cmds (if emit-pass?
                    (let [[final-color v1] (resolve-attachment-target color-target @ver-state true)
                          [final-depth v2] (if depth-target
                                             (resolve-attachment-target depth-target v1 true)
                                             [nil v1])
                          _ (reset! ver-state v2)
                          color-att (cond-> {:target final-color
                                             :load color-load
                                             :store :store}
                                      (= :clear color-load)
                                      (assoc :clear (mapv double clear-color)))
                          depth-att (when final-depth
                                      (cond-> {:target final-depth
                                               :depth-load depth-load
                                               :depth-store depth-store}
                                        (= :clear depth-load)
                                        (assoc :depth-clear 1.0)))
                          pass-step (cond-> {:kind :render
                                             :colors [color-att]
                                             :ops [render-op]}
                                      depth-att
                                      (assoc :depth-stencil depth-att))]
                      [(cond-> {:dao.nao.wgpu/op :dao.nao.wgpu/pass
                                :dao.nao.wgpu/epoch epoch
                                :dao.nao.wgpu/request [(next-req!) 0]
                                :dao.nao.wgpu/steps [pass-step]
                                :dao.nao.wgpu/present? (boolean present?)}
                         attempt (assoc :dao.nao.wgpu/attempt attempt)
                         surface (assoc :dao.nao.wgpu/surface surface))])
                    [])
        diag-source (or source :scene/gltf)
        diag-path (or node-path [:prototype])
        approx-fields (when mat
                        (vec (filter #(contains? mat %) material-appearance-keys)))
        diags (cond-> []
                (seq approx-fields)
                (conj {:stage :lowering
                       :source diag-source
                       :node-path diag-path
                       :requirement :appearance
                       :reason :material-appearance-approximated
                       :evidence (cond-> {:shader :skin-morph-instanced-wgsl
                                          :double-sided? is-double-sided?
                                          :cull cull
                                          :front-face front-face
                                          :approximated-fields approx-fields}
                                   (:material/id mat) (assoc :material-id (:material/id mat))
                                   (:alpha-mode mat) (assoc :alpha-mode (:alpha-mode mat)))})
                mixed-winding?
                (conj {:stage :lowering
                       :source diag-source
                       :node-path diag-path
                       :requirement :winding
                       :reason :mixed-instance-winding
                       :evidence {:determinants dets
                                  :front-face front-face
                                  :cull cull}}))
        cmds (-> proto-cmds
                 (conj cam-cmd joints-cmd inst-cmd)
                 (into prog-cmds)
                 (into pass-cmds))]
    {:commands cmds
     :render-op render-op
     :next-request @req
     :next-generation @gen
     :resource-versions @ver-state
     :prototype-refs proto-refs
     :program-id prog-id
     :instance-count (count inst-mats)
     :index-count (:index-count proto-refs)
     :diagnostics diags}))


(defn lower-gltf-scene
  "Lower an admitted dao.gltf asset and its evaluated frame (from dao.gltf/evaluate)
   into canonical dao.nao.wgpu commands, sharing prototype buffers across repeated
   instances of the same mesh primitive and batching all draws into a single render
   pass so color and depth attachments are preserved across every draw.

   Preserves all primitives of every mesh node and uses each unskinned node's
   sampled world transform as its default placement. Explicitly refuses primitives
   exceeding max-morph-targets.

   opts:
     :epoch             u32 epoch (default 1)
     :request-start     starting request sequence (default 1)
     :generation-start  starting resource generation (default 1)
     :resource-versions optional map {resource-id {:generation g :revision [lo hi]}}
                        threaded across frames on the same device
     :versions          alias for :resource-versions
     :view-proj         16-vec camera view-projection matrix
     :placements        optional map {mesh-index [mat4 ...] or node-id [mat4 ...]} for bulk instancing
     :color-target      target ref or :surface (default :surface)
     :color-format      default :rgba8unorm
     :color-load        :clear (default) or :load
     :clear-color       RGBA clear color when color-load is :clear (default [0 0 0 1])
     :depth-target      optional depth attachment ref
     :depth-format      default :depth32float
     :depth-load        :clear (default) or :load
     :depth-store       :store (default) or :discard
     :surface           optional surface target ref
     :attempt           optional frame attempt
     :present?          boolean (default false)
     :emit-program?     boolean (default true)"
  [asset evaluated {:keys [epoch request-start generation-start resource-versions versions
                           view-proj placements color-target color-format color-load
                           clear-color depth-target depth-format depth-load depth-store
                           surface attempt present? emit-program?]
                    :or {epoch 1
                         request-start 1
                         generation-start 1
                         color-target :surface
                         color-format :rgba8unorm
                         color-load :clear
                         clear-color [0.0 0.0 0.0 1.0]
                         depth-format :depth32float
                         depth-load :clear
                         depth-store :store
                         present? false
                         emit-program? true}}]
  (let [mesh-nodes (filterv #(some? (:mesh %)) (:nodes asset))
        draw-items (vec (for [node mesh-nodes
                              :let [proto (nth (:prototypes asset) (:mesh node))
                                    prims (:primitives proto)]
                              prim prims]
                          {:node node :proto proto :prim prim}))
        shared-prog-id :scene/skin-morph-program
        materials (:materials asset [])
        asset-source (or (:source asset) :scene/gltf)]
    (loop [items (seq draw-items)
           req request-start
           gen generation-start
           cur-versions (or resource-versions versions {})
           emitted-prog? false
           proto-cache {}
           all-cmds []
           render-ops []
           draws []
           diags []]
      (if-let [{:keys [node proto prim]} (first items)]
        (let [ni (:index node)
              mi (:mesh node)
              pi (:primitive-index prim 0)
              cache-key [mi pi]
              si (:skin node)
              smats (when (some? si) (nth (:skin-matrices evaluated) si))
              mw-vec (or (get-in evaluated [:primitives ni :morph-weights])
                         (:weights node)
                         (:weights proto)
                         [])
              _ (when (> (count (:morph-targets prim)) max-morph-targets)
                  (reject! :unsupported-morph-target-count
                           (str "Primitive " mi ":" pi " has " (count (:morph-targets prim))
                                " morph targets; shader limit is " max-morph-targets)))
              mw (double (or (first mw-vec) 0.0))
              node-world (or (get-in evaluated [:node-transforms ni])
                             (get-in evaluated [:primitives ni :transform])
                             (identity-mat4))
              insts (or (get placements mi)
                        (get placements (:id node))
                        [(if (some? si) (identity-mat4) node-world)])
              mat (when (some? (:material prim))
                    (nth materials (:material prim) nil))
              shared (get proto-cache cache-key)
              id-prefix (str "gltf-n" ni "-p" pi)
              res (lower-prototype-draw
                    {:epoch epoch
                     :request-start req
                     :generation-start gen
                     :resource-versions cur-versions
                     :id-prefix id-prefix
                     :primitive prim
                     :material mat
                     :source asset-source
                     :node-path [:nodes ni :primitives pi]
                     :skin-matrices smats
                     :morph-weight mw
                     :instances insts
                     :view-proj view-proj
                     :color-target color-target
                     :color-format color-format
                     :depth-target depth-target
                     :depth-format depth-format
                     :shared-prototype shared
                     :program-id shared-prog-id
                     :emit-program? (and emit-program? (not emitted-prog?))
                     :emit-pass? false})]
          (recur (next items)
                 (:next-request res)
                 (:next-generation res)
                 (:resource-versions res)
                 true
                 (if shared proto-cache (assoc proto-cache cache-key (:prototype-refs res)))
                 (into all-cmds (:commands res))
                 (conj render-ops (:render-op res))
                 (conj draws {:node-id (:id node)
                              :node-index ni
                              :mesh-index mi
                              :primitive-index pi
                              :instance-count (:instance-count res)
                              :index-count (:index-count res)})
                 (into diags (:diagnostics res))))
        (let [[final-color v1] (if (seq render-ops)
                                 (resolve-attachment-target color-target cur-versions true)
                                 [color-target cur-versions])
              [final-depth final-versions] (if (and (seq render-ops) depth-target)
                                             (resolve-attachment-target depth-target v1 true)
                                             [depth-target v1])
              color-att (cond-> {:target final-color
                                 :load color-load
                                 :store :store}
                          (= :clear color-load)
                          (assoc :clear (mapv double clear-color)))
              depth-att (when final-depth
                          (cond-> {:target final-depth
                                   :depth-load depth-load
                                   :depth-store depth-store}
                            (= :clear depth-load)
                            (assoc :depth-clear 1.0)))
              pass-cmd (when (seq render-ops)
                         (cond-> {:dao.nao.wgpu/op :dao.nao.wgpu/pass
                                  :dao.nao.wgpu/epoch epoch
                                  :dao.nao.wgpu/request [req 0]
                                  :dao.nao.wgpu/steps [(cond-> {:kind :render
                                                                :colors [color-att]
                                                                :ops render-ops}
                                                         depth-att
                                                         (assoc :depth-stencil depth-att))]
                                  :dao.nao.wgpu/present? (boolean present?)}
                           attempt (assoc :dao.nao.wgpu/attempt attempt)
                           surface (assoc :dao.nao.wgpu/surface surface)))
              final-cmds (if pass-cmd (conj all-cmds pass-cmd) all-cmds)
              final-req (if pass-cmd (inc req) req)]
          {:commands final-cmds
           :next-request final-req
           :next-generation gen
           :resource-versions final-versions
           :draws draws
           :prototypes-uploaded (count proto-cache)
           :diagnostics diags})))))


;; =============================================================================
;; Additive Custom 3D Semantic Material & Emissive Hooks (wgsl-6)
;; =============================================================================

(def ^:private forbidden-semantic-scene-keys
  #{:wgsl :wgsl-edn :msdf :atlas :halo :group :binding :gpu-handle})


(def ^:private material-scalar-param-aliases
  "Maps Layer 1 scalar PBR keys onto `:material/*` uniform parameter names.
   Note: Layer 1 `world/material?` constrains `:sheen` to `[0, 1]`; values
   outside `[0, 1]` (e.g. `:material/velvet`'s `(1, 4]` sheen range) must be
   supplied via `:param-values` in context or numeric `:inputs`."
  {:roughness :material/roughness
   :sheen :material/sheen
   :metallic :material/metallic
   :clearcoat :material/clearcoat
   :transmission :material/transmission})


(defn- numeric-input-value?
  [v]
  (or (finite-number? v)
      (and (vector? v) (pos? (count v)) (every? finite-number? v))))


(defn- check-descriptor-inputs
  "Fail closed on non-numeric `:inputs` entries (such as unresolved field
   references like `{:sim/heat :field/heat}`) instead of silently dropping them."
  [role descriptor]
  (when (and (contains? descriptor :inputs) (some? (:inputs descriptor)))
    (let [inputs (:inputs descriptor)]
      (if-not (wgpu-uast/plain-map? inputs)
        {:status :refused
         :reason :unsupported-coverage
         :detail {:role role
                  :cause :unresolved-field-binding
                  :inputs inputs}}
        (some (fn [[k v]]
                (when-not (numeric-input-value? v)
                  {:status :refused
                   :reason :unsupported-coverage
                   :detail {:role role
                            :cause :unresolved-field-binding
                            :input k
                            :binding v}}))
              (sort-by #(str (key %)) inputs))))))


(def ^:private scene-material-feature-map
  {:clearcoat :material/coat
   :transmission :material/transmission
   :sheen :material/sheen
   :normal :material/normal-map
   :occlusion :material/occlusion-map
   :emissive :material/emissive
   :double-sided? :material/double-sided})


(defn- untrusted-scene-shader-def?
  [raw-def]
  (or (string? raw-def)
      (and (vector? raw-def) (seq raw-def) (= :wgsl/module (first raw-def)))
      (not (wgpu-uast/plain-map? raw-def))
      (contains? raw-def :wgsl)
      (contains? raw-def :wgsl-edn)
      (contains? raw-def :status)))


(defn- scene-wgpu-binding->command-binding
  [{:keys [group binding kind stage]}]
  (let [opts (case kind
               :texture {:sample :float :dim :2d}
               :sampler {:kind :filtering}
               {})]
    [[group binding] kind #{stage} opts]))


(defn- resolve-scene-shader-approval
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


(defn- scene-sink-coverage-error
  [role descriptor sink]
  (when (some? sink)
    (if-not (wgpu-uast/plain-map? sink)
      {:status :refused
       :reason :unsupported-coverage
       :detail {:role role :sink sink :cause :invalid-sink}}
      (let [features (set (:features sink))
            caps (when (contains? sink :capabilities) (set (:capabilities sink)))
            req-features (case role
                           :emissive #{:material/emissive}
                           :material (into #{:material/custom}
                                           (keep (fn [[k feat]]
                                                   (when (contains? descriptor k) feat))
                                                 scene-material-feature-map)))
            missing-features (vec (sort-by str (remove features req-features)))
            needs-multilayer? (or (= role :emissive)
                                  (boolean (some #(contains? descriptor %)
                                                 [:clearcoat :transmission :sheen :emissive])))]
        (cond
          (seq missing-features)
          {:status :refused
           :reason :unsupported-coverage
           :detail {:role role :missing-features missing-features}}

          (and needs-multilayer? (some? caps) (not (contains? caps :scene/multilayer-pbr)))
          {:status :refused
           :reason :unsupported-coverage
           :detail {:role role :required :scene/multilayer-pbr :capabilities caps}}

          :else nil)))))


(defn- lower-semantic-scene-shader
  [role shader-id descriptor param-values context]
  (let [ctx (if (wgpu-uast/plain-map? context) context {})
        shader-profile (get ctx :profile software/visual-profile)
        allowed-profiles (or (:allowed-profiles ctx) #{software/visual-profile})
        require-sw? (get ctx :require-software-parity? true)
        output-transfer (get ctx :output-transfer :linear)
        alpha-mode (get ctx :alpha-mode :premultiplied)]
    (cond
      (not (wgpu-uast/plain-map? descriptor))
      {:status :refused
       :reason (if (= role :emissive) :invalid-emissive :invalid-material)
       :detail {:role role :descriptor descriptor}}

      (some #(contains? descriptor %) forbidden-semantic-scene-keys)
      {:status :refused
       :reason :untrusted-shader
       :detail {:role role
                :forbidden (vec (sort-by str (filter #(contains? descriptor %)
                                                     forbidden-semantic-scene-keys)))}}

      (not (qualified-keyword? shader-id))
      {:status :refused
       :reason (if (= role :emissive) :invalid-emissive :invalid-material)
       :detail {:role role :shader shader-id}}

      (or (= software/exact-profile shader-profile)
          (not (contains? allowed-profiles shader-profile)))
      {:status :refused
       :reason :unsupported-profile
       :detail {:role role :profile shader-profile :allowed allowed-profiles}}

      :else
      (if-let [input-err (check-descriptor-inputs role descriptor)]
        input-err
        (if-let [cov-err (scene-sink-coverage-error role descriptor (:sink ctx))]
          cov-err
          (let [catalog (:semantic-shaders ctx)
                raw-def (when (wgpu-uast/plain-map? catalog) (get catalog shader-id))]
            (cond
              (nil? raw-def)
              {:status :refused
               :reason :unknown-shader
               :detail {:role role :shader shader-id}}

              (untrusted-scene-shader-def? raw-def)
              {:status :refused
               :reason :untrusted-shader
               :detail {:role role :shader shader-id :cause :untrusted-shader-definition}}

              :else
              (let [admit-opts (cond-> {:stage :fragment}
                                 (:limits ctx) (assoc :limits (:limits ctx)))
                    admitted (uast/admit raw-def admit-opts)]
                (if (not= :admitted (:status admitted))
                  {:status :refused
                   :reason :admission-refused
                   :detail {:role role :shader shader-id}
                   :diagnostics (:diagnostics admitted)}
                  (let [graph (:graph admitted)
                        deriv-diag (software/derivative-diagnostic graph)]
                    (if (and require-sw? (some? deriv-diag))
                      {:status :refused
                       :reason :unsupported-coverage
                       :detail {:role role
                                :shader shader-id
                                :cause :derivative-unevaluable
                                :diagnostic deriv-diag}
                       :diagnostics [deriv-diag]}
                      (let [{:keys [approved manifest]} (resolve-scene-shader-approval shader-id ctx)
                            default-entry (if (= role :emissive)
                                            :scene/semantic_emissive
                                            :scene/semantic_material)
                            entry (get ctx :entry default-entry)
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
                           :detail {:role role :shader shader-id}
                           :diagnostics (:diagnostics compiled)}
                          (let [uniform-size (get-in compiled [:layout :uniforms :size] 0)
                                packed (if (pos? uniform-size)
                                         (wgpu-uast/pack-uniforms compiled (or param-values {}))
                                         {:status :ok :size 0 :bytes []})]
                            (if (not= :ok (:status packed))
                              {:status :refused
                               :reason (:reason packed)
                               :detail {:role role :shader shader-id}
                               :diagnostics (:diagnostics packed)}
                              (let [sw-prep (when require-sw?
                                              (software/prepare-visual-program
                                                raw-def
                                                (cond-> {:profile shader-profile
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
                                   :detail {:role role :shader shader-id :stage :software-prepare}
                                   :diagnostics (:diagnostics sw-prep)}
                                  (let [wgsl (:wgsl compiled)
                                        cmd-bindings (mapv scene-wgpu-binding->command-binding (:bindings compiled))
                                        prog-id (or (:program-id ctx)
                                                    (keyword (if (= role :emissive)
                                                               "scene-emissive"
                                                               "scene-material")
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
                                             :role role
                                             :shader shader-id
                                             :profile shader-profile
                                             :param-values (or param-values {})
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
                                      (assoc :software-program sw-prep))))))))))))))))))))


(defn- extract-material-uniform-params
  [material context]
  (let [from-pbr (reduce-kv (fn [acc mat-k uast-k]
                              (if (and (contains? material mat-k)
                                       (finite-number? (get material mat-k)))
                                (assoc acc uast-k (get material mat-k))
                                acc))
                            {}
                            material-scalar-param-aliases)
        from-inputs (if (wgpu-uast/plain-map? (:inputs material))
                      (:inputs material)
                      {})
        from-ctx (if (wgpu-uast/plain-map? (:param-values context))
                   (:param-values context)
                   {})]
    (merge from-pbr from-inputs from-ctx)))


(defn lower-semantic-emissive
  "Lower a 3D `:scene/instance` `:emissive` semantic shader hook (e.g.
   `{:definition :hash/heat-ramp :inputs {:sim/heat 0.5}}`, or a full material
   map containing `:emissive`) through local UAST re-admission,
   `yang.postgraphics.wgpu.uast/compile-wgsl`, and `wgpu-uast/pack-uniforms`,
   emitting a normalized `:dao.nao.wgpu/program` command (zero `dao.nao.wgpu`
   host ABI changes) paired with `yang.postgraphics.software` parity support.

   All `:inputs` entries must be finite numeric scalars or non-empty finite
   numeric vectors; unresolved field bindings (such as `{:sim/heat :field/heat}`)
   refuse cleanly with `:unsupported-coverage` (`:cause :unresolved-field-binding`)."
  [emissive-or-material context]
  (let [emissive (if (and (wgpu-uast/plain-map? emissive-or-material)
                          (contains? emissive-or-material :emissive)
                          (not (contains? emissive-or-material :definition)))
                   (:emissive emissive-or-material)
                   emissive-or-material)
        shader-id (when (wgpu-uast/plain-map? emissive) (:definition emissive))
        param-values (merge (if (wgpu-uast/plain-map? (:inputs emissive))
                              (:inputs emissive)
                              {})
                            (if (wgpu-uast/plain-map? (:param-values context))
                              (:param-values context)
                              {}))]
    (lower-semantic-scene-shader :emissive shader-id emissive param-values context)))


(defn lower-semantic-material
  "Lower a 3D `:scene/instance` custom `:material` hook (e.g. `:material/velvet`,
   optionally carrying an `:emissive` hook such as `:hash/heat-ramp`) through
   local UAST re-admission, `yang.postgraphics.wgpu.uast/compile-wgsl`, and
   `wgpu-uast/pack-uniforms`, emitting normalized `:dao.nao.wgpu/program`
   commands (zero `dao.nao.wgpu` host ABI changes) and `yang.postgraphics.software`
   visual parity handles."
  [material context]
  (let [shader-id (when (wgpu-uast/plain-map? material) (:model material))
        param-values (if (wgpu-uast/plain-map? material)
                       (extract-material-uniform-params material context)
                       {})
        mat-res (lower-semantic-scene-shader :material shader-id material param-values context)]
    (if (not= :ok (:status mat-res))
      mat-res
      (if (and (contains? material :emissive)
               (not= false (:lower-emissive? context)))
        (let [base-req (get context :request word/one)
              em-ctx (-> context
                         (assoc :request (word/add base-req word/one))
                         (dissoc :program-id :entry :param-values)
                         (merge (when (wgpu-uast/plain-map? (:emissive-context context))
                                  (:emissive-context context))))
              em-res (lower-semantic-emissive (:emissive material) em-ctx)]
          (if (not= :ok (:status em-res))
            em-res
            (assoc mat-res
                   :emissive em-res
                   :commands [(:program mat-res) (:program em-res)])))
        (assoc mat-res :commands [(:program mat-res)])))))


(defn evaluate-semantic-material-pixel
  "Evaluate a lowered 3D semantic material or emissive hook at one sample via
   `yang.postgraphics.software/evaluate-visual-pixel` for CPU reference and
   SDR parity verification."
  [lowered {:keys [params fields textures samples] :as sample-inputs}]
  (let [sw-prog (:software-program lowered)]
    (if-not sw-prog
      {:status :refused
       :reason :unsupported-coverage
       :detail {:cause :software-program-unavailable}}
      (software/evaluate-visual-pixel
        sw-prog
        (cond-> {:params (merge (:param-values lowered) (or params {}))}
          (some? fields) (assoc :fields fields)
          (some? textures) (assoc :textures textures)
          (some? samples) (assoc :samples samples))
        (select-keys sample-inputs [:output-transfer :alpha-mode :apply-output-transfer?])))))
