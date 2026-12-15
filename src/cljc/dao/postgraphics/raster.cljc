(ns dao.postgraphics.raster
  "Platform-neutral shading + rasterization core: the reference fragment model
   (sRGB, Blinn-Phong, texture sampling) that the GPU shaders mirror, plus the
   CPU triangle/line rasterizer the software backends drive.  No platform types —
   pixel and depth buffers are injected via put-pixel!/depth-get/depth-set!
   callbacks so each platform (web/canvas, flutter/canvas) owns its own arrays."
  (:require [dao.postgraphics.math :as math]
            [dao.host.bytes :as bytes]
            [dao.postgraphics.validation :as v]))


;; ---------------------------------------------------------------------------
;; sRGB ↔ linear
;; ---------------------------------------------------------------------------

(defn srgb->linear
  "Convert an sRGB [r g b a] colour to linear space.  Alpha passes through."
  [[r g b a]]
  (let [f (fn [c]
            (if (<= c 0.04045)
              (/ c 12.92)
              (math/mpow (/ (+ c 0.055) 1.055) 2.4)))]
    [(f (double r)) (f (double g)) (f (double b)) (double a)]))


(defn linear->srgb
  "Convert a linear [r g b a] colour to sRGB space.  Alpha passes through."
  [[r g b a]]
  (let [f (fn [c]
            (if (<= c 0.0031308)
              (* c 12.92)
              (- (* 1.055 (math/mpow c (/ 1.0 2.4))) 0.055)))]
    [(f (double r)) (f (double g)) (f (double b)) (double a)]))


;; ---------------------------------------------------------------------------
;; Per-vertex attribute resolution
;; ---------------------------------------------------------------------------

(defn vertex-attrs
  "Returns the resolved per-vertex attributes for vertex index i of op.
   Returns [uv normal world-pos color].  Per-vertex :colors take precedence
   over op :fill.  Defaults: uv [0 0], normal = vertex position, color = fill
   or [1 1 1 1]."
  [op i]
  (let [verts (:vertices op)
        v (nth verts i)
        default-color (get op :fill [1.0 1.0 1.0 1.0])
        per-vertex-colors (:colors op)]
    [(nth (:uvs op) i [0.0 0.0]) (nth (:normals op) i v) v
     (if per-vertex-colors (nth per-vertex-colors i) default-color)]))


;; ---------------------------------------------------------------------------
;; Texture sampling
;; ---------------------------------------------------------------------------

(defn- wrap-coord
  [c mode]
  (case mode
    :repeat (let [t (mod c 1.0)] (if (neg? t) (+ t 1.0) t))
    :mirror (let [t (mod c 2.0)] (if (< t 1.0) t (- 2.0 t)))
    :clamp (max 0.0 (min 1.0 c))
    (max 0.0 (min 1.0 c))))


(defn- texel-byte
  "Reads the byte at flat index idx from an RGBA buffer.  Uses aget for JS
   typed arrays / arrays (the web ImageData buffer, which `nth` would scan
   linearly), and nth for clj vectors and Dart Uint8List."
  [rgba idx]
  #?(:cljs (if (number? (.-length rgba)) (aget rgba idx) (nth rgba idx))
     :clj (nth rgba idx)
     :cljd (nth rgba idx)))


(defn- sample-rgba-at
  "Sample a single pixel from an RGBA flat array at integer texel coords.
   The array holds 0–255 byte values (the natural image/Uint8List storage);
   the result is normalized to [0,1]."
  [rgba w x y]
  (let [idx (* 4 (+ (* (int y) (int w)) (int x)))]
    [(/ (double (texel-byte rgba idx)) 255.0)
     (/ (double (texel-byte rgba (+ idx 1))) 255.0)
     (/ (double (texel-byte rgba (+ idx 2))) 255.0)
     (/ (double (texel-byte rgba (+ idx 3))) 255.0)]))


(defn- sample-level
  "Sample a single mip level {:rgba [r g b a …] :width w :height h} at UV
   (u, v) with :wrap/:filter.  :rgba holds 0–255 byte values; returns
   [r g b a] in [0,1]."
  [{:keys [rgba width height]} u v wrap filter]
  (let [w (int width)
        h (int height)
        u' (wrap-coord u wrap)
        v' (wrap-coord v wrap)
        tx (* u' (dec w))
        ty (* v' (dec h))]
    (if (= filter :nearest)
      (sample-rgba-at rgba w (+ tx 0.5) (+ ty 0.5))
      (let [x0 (int tx)
            y0 (int ty)
            x1 (min (inc x0) (dec w))
            y1 (min (inc y0) (dec h))
            fx (- tx x0)
            fy (- ty y0)
            c00 (sample-rgba-at rgba w x0 y0)
            c01 (sample-rgba-at rgba w x0 y1)
            c10 (sample-rgba-at rgba w x1 y0)
            c11 (sample-rgba-at rgba w x1 y1)]
        (mapv (fn [i]
                (+ (* (nth c00 i) (- 1 fx) (- 1 fy))
                   (* (nth c01 i) (- 1 fx) fy)
                   (* (nth c10 i) fx (- 1 fy))
                   (* (nth c11 i) fx fy)))
              (range 4))))))


(defn sample-texture
  "Sample a texture at UV (u, v).  opts: :wrap :filter :mip-level :levels.
   When :levels (a vector of {:rgba :width :height} mip levels, finest first)
   is present and :mip-level > 0, trilinear-interpolate across the two nearest
   levels; otherwise sample the base {:rgba :width :height} at level 0.  :rgba
   holds 0–255 byte values; returns [r g b a] in [0,1]."
  [texture u v
   {:keys [wrap filter mip-level levels], :or {wrap :clamp, filter :linear}}]
  (if (and (seq levels) (number? mip-level) (pos? mip-level))
    (let [max-lvl (dec (count levels))
          lod (min (double mip-level) (double max-lvl))
          l0 (int (math/mfloor lod))
          l1 (min max-lvl (inc l0))
          f (- lod l0)
          c0 (sample-level (nth levels l0) u v wrap filter)
          c1 (sample-level (nth levels l1) u v wrap filter)]
      (mapv (fn [i] (+ (* (nth c0 i) (- 1.0 f)) (* (nth c1 i) f))) (range 4)))
    (sample-level texture u v wrap filter)))


(defn generate-mipmaps
  "Given base RGBA bytes (0–255 values) and dimensions, returns a vector of
   successively halved mip levels, each {:rgba <bytes> :width :height}.
   Level 0 is the base; each subsequent level averages 2×2 blocks of the
   previous, halving each dimension (floored, min 1) until 1×1."
  [rgba width height]
  (loop [levels [{:rgba rgba, :width (int width), :height (int height)}]]
    (let [{prev :rgba, pw :width, ph :height} (peek levels)
          nw (max 1 (quot pw 2))
          nh (max 1 (quot ph 2))]
      (if (and (== nw pw) (== nh ph))
        levels
        (let [out (loop [y 0
                         acc (transient [])]
                    (if (< y nh)
                      (recur (inc y)
                             (loop [x 0
                                    acc acc]
                               (if (< x nw)
                                 (let [x0 (* 2 x)
                                       y0 (* 2 y)
                                       x1 (min (dec pw) (inc x0))
                                       y1 (min (dec ph) (inc y0))
                                       o00 (* 4 (+ (* y0 pw) x0))
                                       o10 (* 4 (+ (* y0 pw) x1))
                                       o01 (* 4 (+ (* y1 pw) x0))
                                       o11 (* 4 (+ (* y1 pw) x1))
                                       avg (fn [k]
                                             (quot
                                               (+ (texel-byte prev (+ o00 k))
                                                  (texel-byte prev (+ o10 k))
                                                  (texel-byte prev (+ o01 k))
                                                  (texel-byte prev (+ o11 k)))
                                               4))]
                                   (recur (inc x)
                                          (-> acc
                                              (conj! (avg 0))
                                              (conj! (avg 1))
                                              (conj! (avg 2))
                                              (conj! (avg 3)))))
                                 acc)))
                      (persistent! acc)))]
          (recur (conj levels {:rgba out, :width nw, :height nh})))))))


(defn mip-level-for-triangle
  "Floating-point LOD for a triangle from its screen-space UV derivatives.
   Vertices are screen (x,y) with per-vertex (u,v); tex-w/tex-h scale UV to
   texels.  Returns log2(rho) where rho = max over screen x/y of the texel
   gradient magnitude, or 0.0 when the surface is magnified (rho ≤ 1) or the
   triangle is degenerate."
  [x0 y0 u0 v0 x1 y1 u1 v1 x2 y2 u2 v2 tex-w tex-h]
  (let [det (+ (* (- y1 y2) (- x0 x2)) (* (- x2 x1) (- y0 y2)))]
    (if (zero? det)
      0.0
      (let [tw (double tex-w)
            th (double tex-h)
            du-dx (/ (+ (* u0 (- y1 y2)) (* u1 (- y2 y0)) (* u2 (- y0 y1))) det)
            dv-dx (/ (+ (* v0 (- y1 y2)) (* v1 (- y2 y0)) (* v2 (- y0 y1))) det)
            du-dy (/ (+ (* u0 (- x2 x1)) (* u1 (- x0 x2)) (* u2 (- x1 x0))) det)
            dv-dy (/ (+ (* v0 (- x2 x1)) (* v1 (- x0 x2)) (* v2 (- x1 x0))) det)
            ax (* du-dx tw)
            bx (* dv-dx th)
            ay (* du-dy tw)
            by (* dv-dy th)
            rho-x (math/msqrt (+ (* ax ax) (* bx bx)))
            rho-y (math/msqrt (+ (* ay ay) (* by by)))
            rho (max rho-x rho-y)]
        (if (> rho 1.0) (/ (math/mlog rho) (math/mlog 2.0)) 0.0)))))


;; ---------------------------------------------------------------------------
;; Blinn-Phong lighting (linear space)
;; ---------------------------------------------------------------------------

(defn blinn-phong
  "Compute Blinn-Phong lighting in linear space.  Returns [r g b] (no alpha).
   material: {:diffuse [r g b] :specular [r g b]? :shininess n? :emissive [r g b]?}
   lights:   sequence of {:kind :ambient|:directional|:point …}
   normal, world-pos: vec3.  camera-pos: vec3."
  [{:keys [diffuse specular shininess emissive], :or {shininess 32.0}} lights
   camera-pos normal world-pos]
  (let [Kd (or diffuse [1.0 1.0 1.0])
        Ks (or specular [0.0 0.0 0.0])
        Ke (or emissive [0.0 0.0 0.0])
        view-dir (math/vec3-normalize (math/vec3-sub camera-pos world-pos))
        [ar ag ab dr dg db sr sg sb]
        (reduce
          (fn [[ar ag ab dr dg db sr sg sb] light]
            ;; v4 §Lighting Equation operates in linear space; frame
            ;; light colours arrive as sRGB, so linearise before
            ;; accumulating.
            (let [lc (srgb->linear (conj (vec (:color light)) 1.0))
                  intensity (double (get light :intensity 1.0))]
              (case (:kind light)
                :ambient [(+ ar (* (nth lc 0) intensity))
                          (+ ag (* (nth lc 1) intensity))
                          (+ ab (* (nth lc 2) intensity)) dr dg db sr sg sb]
                :directional (let [L (math/vec3-normalize (:direction light))
                                   n-l (max 0.0 (math/dot3 normal L))
                                   H (math/vec3-normalize
                                       (math/vec3-add L view-dir))
                                   n-h (max 0.0 (math/dot3 normal H))
                                   spec (math/mpow n-h shininess)]
                               [ar ag ab (+ dr (* (nth lc 0) n-l intensity))
                                (+ dg (* (nth lc 1) n-l intensity))
                                (+ db (* (nth lc 2) n-l intensity))
                                (+ sr (* (nth lc 0) spec intensity))
                                (+ sg (* (nth lc 1) spec intensity))
                                (+ sb (* (nth lc 2) spec intensity))])
                :point
                (let [to-light (math/vec3-sub (:position light) world-pos)
                      dist (math/msqrt (math/dot3 to-light to-light))
                      range (double (or (:range light) 100.0))
                      L (math/vec3-normalize to-light)
                      n-l (max 0.0 (math/dot3 normal L))
                      H (math/vec3-normalize (math/vec3-add L view-dir))
                      n-h (max 0.0 (math/dot3 normal H))
                      spec (math/mpow n-h shininess)
                      atten (let [t (- 1.0 (/ dist range))]
                              (if (pos? t) (* t t) 0.0))]
                  [ar ag ab (+ dr (* (nth lc 0) n-l intensity atten))
                   (+ dg (* (nth lc 1) n-l intensity atten))
                   (+ db (* (nth lc 2) n-l intensity atten))
                   (+ sr (* (nth lc 0) spec intensity atten))
                   (+ sg (* (nth lc 1) spec intensity atten))
                   (+ sb (* (nth lc 2) spec intensity atten))])
                [ar ag ab dr dg db sr sg sb])))
          [0.0 0.0 0.0 0.0 0.0 0.0 0.0 0.0 0.0]
          lights)]
    [(+ (* (nth Kd 0) ar) (* (nth Kd 0) dr) (* (nth Ks 0) sr) (nth Ke 0))
     (+ (* (nth Kd 1) ag) (* (nth Kd 1) dg) (* (nth Ks 1) sg) (nth Ke 1))
     (+ (* (nth Kd 2) ab) (* (nth Kd 2) db) (* (nth Ks 2) sb) (nth Ke 2))]))


;; ---------------------------------------------------------------------------
;; Fragment shading
;; ---------------------------------------------------------------------------

(defn- clamp01
  [c]
  (max 0.0 (min 1.0 (double c))))


(defn shade-mesh-fragment
  "Shade a single fragment for a mesh draw.  Returns [r g b a] in sRGB,
   clamped to [0,1] so HDR lighting does not overflow the 8-bit sink.
   draw keys used: :op, :lights, :camera-pos, :lighting-enabled, :texture.
   Texture sampling :texture/wrap and :texture/filter are read from :op."
  [draw uv normal world-pos color]
  (let [op (:op draw)
        tex-source (:texture draw)
        tex-sample (when tex-source
                     (sample-texture tex-source
                                     (nth uv 0)
                                     (nth uv 1)
                                     {:wrap (get op :texture/wrap :clamp),
                                      :filter (get op :texture/filter :linear),
                                      :levels (:levels tex-source),
                                      :mip-level (:mip-level draw)}))
        ;; v4 §Texture Modulation: fragment.rgba = texture.rgba ×
        ;; color.rgba
        ;; (matches the GPU shader's `texColor * input.color`).  Untextured
        ;; fragments fall through to the per-vertex/fill colour unchanged.
        tex-result (if tex-sample
                     [(* (nth tex-sample 0) (nth color 0))
                      (* (nth tex-sample 1) (nth color 1))
                      (* (nth tex-sample 2) (nth color 2))
                      (* (nth tex-sample 3) (nth color 3))]
                     color)
        linear-color (srgb->linear tex-result)]
    (if (:lighting-enabled draw)
      (let [material (cond-> {:diffuse [(nth linear-color 0)
                                        (nth linear-color 1)
                                        (nth linear-color 2)]}
                       (get op :material/specular)
                       (assoc :specular (get op :material/specular))
                       (get op :material/shininess)
                       (assoc :shininess (get op :material/shininess))
                       (get op :material/emissive)
                       (assoc :emissive
                              (srgb->linear (conj (vec (get op :material/emissive))
                                                  1.0))))
            lit (blinn-phong material
                             (:lights draw)
                             (:camera-pos draw)
                             normal
                             world-pos)
            result [(nth lit 0) (nth lit 1) (nth lit 2) (nth linear-color 3)]
            srgb (linear->srgb result)]
        [(clamp01 (nth srgb 0)) (clamp01 (nth srgb 1)) (clamp01 (nth srgb 2))
         (clamp01 (nth srgb 3))])
      [(clamp01 (nth tex-result 0)) (clamp01 (nth tex-result 1))
       (clamp01 (nth tex-result 2)) (clamp01 (nth tex-result 3))])))


;; ---------------------------------------------------------------------------
;; Triangle rasterizer
;; ---------------------------------------------------------------------------

(defn- edge-fn
  [ax ay bx by px py]
  (- (* (- px ax) (- by ay)) (* (- py ay) (- bx ax))))


(defn rasterize-triangle!
  "Rasterize a triangle.  v0-v2 are projected vertices with :x :y :z :inv-w
   and per-vertex attributes (:uv :normal :world-pos :color).  Sink is a map
   of callbacks: {:put-pixel! :depth-get :depth-set! :viewport-w :viewport-h
   :clips :depth-test? :depth-write? :shade-fn}.  shade-fn is called as
   (shade-fn uv normal world-pos color) and must return [r g b a]."
  [v0 v1 v2
   {:keys [put-pixel! depth-get depth-set! viewport-w viewport-h clips
           depth-test? depth-write? shade-fn fast-color?]}]
  (let [raw-area (edge-fn (:x v0) (:y v0) (:x v1) (:y v1) (:x v2) (:y v2))]
    (when (> (math/mabs raw-area) v/EPSILON)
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
            min-x (max 0.0 (math/mfloor (min x0 x1 x2)))
            max-x (min (dec viewport-w) (math/mfloor (max x0 x1 x2)))
            min-y (max 0.0 (math/mfloor (min y0 y1 y2)))
            max-y (min (dec viewport-h) (math/mfloor (max y0 y1 y2)))
            ;; Top-left fill rule: boundary pixels of a shared edge belong
            ;; to exactly one of the adjacent triangles.  Include the
            ;; boundary (bias -EPSILON) for top/left edges, exclude it
            ;; (strict >, bias 0) otherwise — so seams render once, not
            ;; twice.
            top-left? (fn [dx dy] (or (> dy 0.0) (and (= dy 0.0) (< dx 0.0))))
            bias0 (if (top-left? (- x1 x2) (- y1 y2)) (- v/EPSILON) 0.0)
            bias1 (if (top-left? (- x2 x0) (- y2 y0)) (- v/EPSILON) 0.0)
            bias2 (if (top-left? (- x0 x1) (- y0 y1)) (- v/EPSILON) 0.0)]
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
                                  (let [current (depth-get px py)]
                                    (< z-interp current)))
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
                                    normal (math/vec3-normalize [in0 in1 in2])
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
   depth test and write."
  [v0 v1
   {:keys [put-pixel! depth-get depth-set! viewport-w viewport-h clips
           depth-test? depth-write? color-fn]}]
  (let [x0 (:x v0)
        y0 (:y v0)
        z0 (:z v0)
        x1 (:x v1)
        y1 (:y v1)
        z1 (:z v1)
        dx (- x1 x0)
        dy (- y1 y0)
        steps (max (math/mabs dx) (math/mabs dy))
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
              (when (or (not depth-test?) (< z (depth-get px py)))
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
        normal (math/vec3-normalize (math/apply-normal-matrix normal-m
                                                              obj-normal))]
    {:clip (math/clip-coords mvp vert), :bundle [uv normal world-pos color]}))


(defn- screen-vertex
  "Assemble a rasterizer vertex from a (possibly clipped) clip-space position
   and its carried [uv normal world-pos color] bundle."
  [clip bundle viewport-w viewport-h]
  (let [proj (math/clip->screen clip viewport-w viewport-h)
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
   :lighting-enabled :depth-test :depth-write :clips :texture.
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
                         :depth-write? (:depth-write draw))]
        (case pipeline
          :clear nil ; handled by caller
          :camera-reset nil
          (:mesh-3d :draw-3d)
          (let [op (:op draw)
                mvp (:mvp draw)
                model-m (:model-m draw)
                normal-m (math/normal-matrix model-m)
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
                        (math/clip-triangle-depth-attrs (:clip p0)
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
                normal-m (math/normal-matrix model-m)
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
                             (math/clip-line-depth-attrs (:clip p0)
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
  [{:keys [rgba width height]} u v]
  (let [tx (- (* u width) 0.5) ty (- (* v height) 0.5)
        x0 (int (math/mfloor tx)) y0 (int (math/mfloor ty))
        fx (- tx x0) fy (- ty y0)
        texel (fn [x y]
                (let [x (max 0 (min (dec width) x)) y (max 0 (min (dec height) y))
                      offset (* 4 (+ x (* width y)))]
                  (mapv (fn [i]
                          (/ (double (if (bytes/bytes? rgba)
                                       (bytes/get rgba (+ offset i))
                                       (texel-byte rgba (+ offset i)))) 255.0))
                        (range 4))))
        a (texel x0 y0) b (texel (inc x0) y0)
        c (texel x0 (inc y0)) d (texel (inc x0) (inc y0))]
    (mapv (fn [i]
            (+ (* (nth a i) (- 1 fx) (- 1 fy))
               (* (nth b i) fx (- 1 fy))
               (* (nth c i) (- 1 fx) fy)
               (* (nth d i) fx fy))) (range 4))))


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
  (let [[x y z w] (math/clip-coords world-to-shadow world-pos)]
    (when (> (double w) v/EPSILON)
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
            x0 (int (math/mfloor cx))
            y0 (int (math/mfloor cy))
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
        gradient (math/msqrt (+ (math/mpow (double (nth world-to-shadow 0)) 2.0)
                                (math/mpow (double (nth world-to-shadow 4)) 2.0)
                                (math/mpow (double (nth world-to-shadow 8)) 2.0)))]
    (if (or (< (math/mabs w) v/EPSILON) (< gradient v/EPSILON))
      0.0
      (* (double map-width) 0.5 (/ gradient (math/mabs w))))))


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
        r (math/msqrt (- 1.0 (* z z)))
        phi (* 2.0 math/PI (radical-inverse (inc (int i)) 2))]
    [(* r (math/mcos phi)) (* r (math/msin phi)) z]))


(defn- unproject-ndc
  "Inverse-project NDC [x y z] to view space (camera at the origin looking
   down -z) through a column-major 16-vec inverse projection."
  [inv-projection x y z]
  (let [[cx cy cz cw] (math/clip-coords inv-projection [x y z])]
    (when (> (double cw) v/EPSILON)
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
  (let [n (math/vec3-normalize normal)]
    (if (> (math/dot3 n p) 0.0) (scale3 n -1.0) n)))


(defn- tangent-frame
  "Orthonormal [tangent bitangent] spanning the plane of a unit normal, built
   from a fixed helper axis so the frame is a pure function of the normal."
  [normal]
  (let [helper (if (< (math/mabs (double (nth normal 0))) 0.9)
                 [1.0 0.0 0.0]
                 [0.0 1.0 0.0])
        tangent (math/vec3-normalize (cross3 helper normal))]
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
        projection (math/mat4-invert (mapv double inv-projection))
        clamp-x (fn [x] (max 0 (min (dec w) (int (math/mfloor (+ (double x) 0.5))))))
        clamp-y (fn [y] (max 0 (min (dec h) (int (math/mfloor (+ (double y) 0.5))))))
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
                     (orient-to-camera (cross3 (math/vec3-sub dx+ p)
                                               (math/vec3-sub dy+ p))
                                       p))]
        (if-not normal
          0.0
          (let [[tangent bitangent] (tangent-frame normal)
                surface-depth (view-depth p)
                sample-view (fn [i]
                              (let [[kx ky kz] (ssao-kernel-direction-r1 i)]
                                (math/vec3-add
                                  p
                                  (scale3 (math/vec3-add
                                            (math/vec3-add (scale3 tangent kx)
                                                           (scale3 bitangent ky))
                                            (scale3 normal kz))
                                          radius))))
                occluded? (fn [i]
                            (let [sp (sample-view i)
                                  sample-depth (view-depth sp)
                                  [cx cy cz cw] (math/clip-coords projection sp)]
                              (and (> (math/mabs (double cw)) v/EPSILON)
                                   (let [sx (- (* (+ 1.0 (/ cx cw)) 0.5 (double w)) 0.5)
                                         sy (- (* (- 1.0 (/ cy cw)) 0.5 (double h)) 0.5)
                                         sz (/ cz cw)]
                                     (and (<= -0.5 (double sx) (- (double w) 0.5))
                                          (<= -0.5 (double sy) (- (double h) 0.5))
                                          (<= 0.0 (double sz) 1.0)
                                          (when-let [hit (view-at sx sy)]
                                            (let [hit-depth (view-depth hit)]
                                              (and (< (math/mabs (- surface-depth hit-depth)) radius)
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
               spatial (math/mexp (/ (- (+ (* (double dx) (double dx))
                                           (* (double dy) (double dy)))) s2))
               dz (- (z-at (+ (int px) dx) (+ (int py) dy)) zc)
               weight (* spatial (math/mexp (/ (- (* dz dz)) d2)))]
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
        x0 (int (math/mfloor x)) y0 (int (math/mfloor y))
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
