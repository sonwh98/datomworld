(ns yang.postgraphics.shade
  "Neutral, pure-math CPU shading, texture sampling, IEC 61966-2-1 color-space
   transfer, and linear-light compositing helpers (docs/design/yang.postgraphics.wgsl.md
   §6.4, §7.2, §10 wgsl-4).

   Repository Layer 3, zero dependencies on `yang.postgraphics.wgpu.*`,
   `dao.nao.wgpu.*`, `dao.postgraphics.*`, or `yin.vm.*`, portable across
   CLJ, CLJS, CLJD, and Jolt."
  (:require [dao.host.bytes :as bytes]
            #?(:cljd ["dart:math" :as math])
            #?(:jolt [jolt.scheme :as scheme])))


(def EPSILON 1.0e-6)


;; ---------------------------------------------------------------------------
;; Portable transcendentals & numeric helpers (CLJ, CLJS, CLJD, Jolt)
;; ---------------------------------------------------------------------------

#?(:jolt
   (def ^:private scheme-sqrt
     (scheme/eval-string "(lambda (x) (sqrt (inexact x)))")))


#?(:jolt
   (def ^:private scheme-pow
     (scheme/eval-string "(lambda (x e) (expt (inexact x) (inexact e)))")))


#?(:jolt
   (def ^:private scheme-floor
     (scheme/eval-string "(lambda (x) (exact (floor (inexact x))))")))


#?(:jolt
   (def ^:private scheme-log
     (scheme/eval-string "(lambda (x) (log (inexact x)))")))


(defn- md
  [x]
  #?(:jolt (* 1.0 x)
     :cljd (double x)
     :clj (double x)
     :cljs x))


(defn msqrt
  [x]
  #?(:jolt (scheme-sqrt x)
     :cljd (math/sqrt (double x))
     :clj (Math/sqrt (double x))
     :cljs (js/Math.sqrt x)))


(defn mpow
  [x e]
  #?(:jolt (scheme-pow x e)
     :cljd (math/pow (double x) (double e))
     :clj (Math/pow (double x) (double e))
     :cljs (js/Math.pow x e)))


#?(:jolt
   (def ^:private scheme-floor-d
     (scheme/eval-string "(lambda (x) (inexact (floor (inexact x))))")))


(defn- mfloor-d
  "Floating-point floor returning a host double without integer narrowing, so
   arbitrarily large finite coordinates never overflow int/long."
  [x]
  #?(:jolt (scheme-floor-d x)
     :cljd (.floorToDouble (double x))
     :clj (Math/floor (double x))
     :cljs (js/Math.floor x)))


(defn mfloor
  [x]
  #?(:jolt (scheme-floor x)
     :cljd (.floor (double x))
     :clj (long (Math/floor (double x)))
     :cljs (js/Math.floor x)))


(defn mlog
  "Natural logarithm."
  [x]
  #?(:jolt (scheme-log x)
     :cljd (math/log (double x))
     :clj (Math/log (double x))
     :cljs (js/Math.log x)))


(defn clamp01
  [c]
  (max 0.0 (min 1.0 (md c))))


;; ---------------------------------------------------------------------------
;; Vec3 math
;; ---------------------------------------------------------------------------

(defn vec3-sub
  [a b]
  [(- (nth a 0) (nth b 0)) (- (nth a 1) (nth b 1)) (- (nth a 2) (nth b 2))])


(defn vec3-add
  [a b]
  [(+ (nth a 0) (nth b 0)) (+ (nth a 1) (nth b 1)) (+ (nth a 2) (nth b 2))])


(defn dot3
  [a b]
  (+ (* (nth a 0) (nth b 0)) (* (nth a 1) (nth b 1)) (* (nth a 2) (nth b 2))))


(defn vec3-normalize
  [v]
  (let [x (md (nth v 0))
        y (md (nth v 1))
        z (md (nth v 2))
        len (msqrt (+ (* x x) (* y y) (* z z)))]
    (if (< len EPSILON) [0.0 0.0 0.0] [(/ x len) (/ y len) (/ z len)])))


;; ---------------------------------------------------------------------------
;; IEC 61966-2-1 sRGB ↔ linear transfer & §6.4 color-space ownership
;; ---------------------------------------------------------------------------

(defn srgb-decode-channel
  "Decode a single sRGB channel to linear-sRGB per IEC 61966-2-1."
  [c]
  (let [v (md c)]
    (if (<= v 0.04045)
      (/ v 12.92)
      (mpow (/ (+ v 0.055) 1.055) 2.4))))


(defn srgb-encode-channel
  "Encode a single linear-sRGB channel to sRGB per IEC 61966-2-1."
  [c]
  (let [v (md c)]
    (if (<= v 0.0031308)
      (* v 12.92)
      (- (* 1.055 (mpow v (/ 1.0 2.4))) 0.055))))


(defn srgb->linear
  "Convert an sRGB [r g b a] colour to linear space.  Alpha passes through."
  [[r g b a]]
  [(srgb-decode-channel r)
   (srgb-decode-channel g)
   (srgb-decode-channel b)
   (md a)])


(defn linear->srgb
  "Convert a linear [r g b a] colour to sRGB space.  Alpha passes through."
  [[r g b a]]
  [(srgb-encode-channel r)
   (srgb-encode-channel g)
   (srgb-encode-channel b)
   (md a)])


(defn srgb-decode-rgb
  "Clamp [r g b] to [0, 1] and decode from encoded sRGB to linear-sRGB,
   matching `yang.postgraphics.wgpu.shaders.source/srgb-library` `srgb_decode`."
  [[r g b]]
  [(srgb-decode-channel (clamp01 r))
   (srgb-decode-channel (clamp01 g))
   (srgb-decode-channel (clamp01 b))])


(defn srgb-encode-rgb
  "Clamp [r g b] to [0, 1] and encode from linear-sRGB to sRGB, matching
   `yang.postgraphics.wgpu.shaders.source/srgb-library` `srgb_encode`."
  [[r g b]]
  [(srgb-encode-channel (clamp01 r))
   (srgb-encode-channel (clamp01 g))
   (srgb-encode-channel (clamp01 b))])


(defn output-rgb
  "Apply final output transfer to linear-sRGB [r g b] per `v11.md` §9 and
   `wgsl-3` §6.4:
   - `:linear`      preserves linear/HDR values unchanged
   - `:srgb-target` clamps to [0, 1] for a hardware sRGB render target
   - `:srgb-unorm`  clamps to [0, 1] and applies IEC 61966-2-1 sRGB encoding"
  [[r g b] target]
  (case target
    :linear [(md r) (md g) (md b)]
    :srgb-target [(clamp01 r) (clamp01 g) (clamp01 b)]
    :srgb-unorm (srgb-encode-rgb [r g b])
    (throw (ex-info "Unknown output transfer" {:target target}))))


(defn apply-input-realization
  "Transform an input RGB/RGBA color value from its declared realization into
   linear-sRGB working space (§6.4):
   - `:encoded-srgb-unorm` decodes RGB to linear-sRGB (preserving alpha if RGBA)
   - `:linear` / `:hardware-srgb` pass through directly (never double-decoded)"
  [value realization]
  (if (and (= :encoded-srgb-unorm realization)
           (vector? value)
           (every? number? value))
    (let [n (count value)]
      (cond
        (= 3 n) (srgb-decode-rgb value)
        (= 4 n) (let [[r g b] (srgb-decode-rgb [(nth value 0) (nth value 1) (nth value 2)])]
                  [r g b (md (nth value 3))])
        :else value))
    value))


(defn apply-output-transfer
  "Apply `:alpha-mode` (`:premultiplied` | `:straight`) and `:output-transfer`
   (`:linear` | `:srgb-target` | `:srgb-unorm`) to a linear-sRGB RGB or RGBA
   fragment output, matching `yang.postgraphics.wgpu.uast` §6.4."
  [value output-transfer alpha-mode]
  (if-not (vector? value)
    value
    (let [n (count value)]
      (cond
        (= 3 n)
        (output-rgb value output-transfer)

        (= 4 n)
        (let [r (md (nth value 0))
              g (md (nth value 1))
              b (md (nth value 2))
              a (md (nth value 3))
              rgb (if (= :premultiplied alpha-mode)
                    [(* r a) (* g a) (* b a)]
                    [r g b])
              [ro go bo] (output-rgb rgb output-transfer)]
          [ro go bo a])

        :else value))))


;; ---------------------------------------------------------------------------
;; Linear-light Porter-Duff source-over compositing
;; ---------------------------------------------------------------------------

(defn premultiply
  "Convert straight linear-sRGB [r g b a] to premultiplied linear-sRGB."
  [[r g b a]]
  (let [ad (md a)]
    [(* (md r) ad) (* (md g) ad) (* (md b) ad) ad]))


(defn unpremultiply
  "Convert premultiplied linear-sRGB [r g b a] to straight linear-sRGB."
  [[r g b a]]
  (let [ad (md a)]
    (if (<= ad 0.0)
      [0.0 0.0 0.0 0.0]
      [(/ (md r) ad) (/ (md g) ad) (/ (md b) ad) ad])))


(defn composite-over-premultiplied
  "Porter-Duff source-over in linear-sRGB working space for premultiplied
   RGBA colors `[sr sg sb sa]` over `[dr dg db da]`."
  [[sr sg sb sa] [dr dg db da]]
  (let [sad (md sa)
        inv-sa (- 1.0 sad)]
    [(+ (md sr) (* (md dr) inv-sa))
     (+ (md sg) (* (md dg) inv-sa))
     (+ (md sb) (* (md db) inv-sa))
     (+ sad (* (md da) inv-sa))]))


(defn composite-over-straight
  "Porter-Duff source-over in linear-sRGB working space for straight RGBA
   colors `[sr sg sb sa]` over `[dr dg db da]`."
  [[sr sg sb sa] [dr dg db da]]
  (let [sad (md sa)
        dad (md da)
        inv-sa (- 1.0 sad)
        out-a (+ sad (* dad inv-sa))]
    (if (<= out-a 0.0)
      [0.0 0.0 0.0 0.0]
      (let [dst-w (* dad inv-sa)]
        [(/ (+ (* (md sr) sad) (* (md dr) dst-w)) out-a)
         (/ (+ (* (md sg) sad) (* (md dg) dst-w)) out-a)
         (/ (+ (* (md sb) sad) (* (md db) dst-w)) out-a)
         out-a]))))


(defn composite-over
  "Porter-Duff source-over in linear-sRGB working space under `:alpha-mode`
   (`:premultiplied` or `:straight`)."
  [alpha-mode src dst]
  (case alpha-mode
    :premultiplied (composite-over-premultiplied src dst)
    :straight (composite-over-straight src dst)
    (throw (ex-info "Unknown alpha mode" {:alpha-mode alpha-mode}))))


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
;; Texture sampling & mipmaps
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
   linearly), bytes/get for dao.host.bytes, and nth for vectors and Dart Uint8List."
  [rgba idx]
  (if (bytes/bytes? rgba)
    (bytes/get rgba idx)
    #?(:jolt (nth rgba idx)
       :cljd (nth rgba idx)
       :clj (nth rgba idx)
       :cljs (if (number? (.-length rgba)) (aget rgba idx) (nth rgba idx)))))


(defn- sample-rgba-at
  "Sample a single pixel from an RGBA flat array at integer texel coords.
   The array holds 0–255 byte values (the natural image/Uint8List storage);
   the result is normalized to [0,1]."
  [rgba w x y]
  (let [xi (int x)
        yi (int y)
        wi (int w)
        idx (* 4 (+ (* yi wi) xi))]
    [(/ (md (texel-byte rgba idx)) 255.0)
     (/ (md (texel-byte rgba (+ idx 1))) 255.0)
     (/ (md (texel-byte rgba (+ idx 2))) 255.0)
     (/ (md (texel-byte rgba (+ idx 3))) 255.0)]))


(defn- sample-level
  "Sample a single mip level {:rgba [r g b a …] :width w :height h} at UV
   (u, v) with :wrap/:filter.  :rgba holds 0–255 byte values; returns
   [r g b a] in [0,1]."
  [{:keys [rgba width height]} u v wrap filter]
  (let [w (int width)
        h (int height)
        u' (wrap-coord (md u) wrap)
        v' (wrap-coord (md v) wrap)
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
                (+ (* (nth c00 i) (- 1.0 fx) (- 1.0 fy))
                   (* (nth c01 i) (- 1.0 fx) fy)
                   (* (nth c10 i) fx (- 1.0 fy))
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
          lod (min (md mip-level) (md max-lvl))
          l0 (int (mfloor lod))
          l1 (min max-lvl (inc l0))
          f (- lod l0)
          c0 (sample-level (nth levels l0) u v wrap filter)
          c1 (sample-level (nth levels l1) u v wrap filter)]
      (mapv (fn [i] (+ (* (nth c0 i) (- 1.0 f)) (* (nth c1 i) f))) (range 4)))
    (sample-level texture u v wrap filter)))


(defn sample-texture-2d
  "WebGPU normalized bilinear CLAMP_TO_EDGE: texel centers at (i+0.5)/size.
   Clamps normalized UVs to [0, 1] before texel scaling so large finite
   coordinates never overflow integer conversion.
   Separate from the legacy 3D sampler so its existing contract is preserved."
  [{:keys [rgba width height]} u v]
  (let [u' (max 0.0 (min 1.0 (md u)))
        v' (max 0.0 (min 1.0 (md v)))
        tx (- (* u' (md width)) 0.5)
        ty (- (* v' (md height)) 0.5)
        x0 (int (mfloor-d tx))
        y0 (int (mfloor-d ty))
        fx (- tx x0)
        fy (- ty y0)
        texel (fn [x y]
                (let [x (max 0 (min (dec (int width)) x))
                      y (max 0 (min (dec (int height)) y))
                      offset (* 4 (+ x (* (int width) y)))]
                  (mapv (fn [i] (/ (md (texel-byte rgba (+ offset i))) 255.0))
                        (range 4))))
        a (texel x0 y0)
        b (texel (inc x0) y0)
        c (texel x0 (inc y0))
        d (texel (inc x0) (inc y0))]
    (mapv (fn [i]
            (+ (* (nth a i) (- 1.0 fx) (- 1.0 fy))
               (* (nth b i) fx (- 1.0 fy))
               (* (nth c i) (- 1.0 fx) fy)
               (* (nth d i) fx fy)))
          (range 4))))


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
                         acc []]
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
                                              (conj (avg 0))
                                              (conj (avg 1))
                                              (conj (avg 2))
                                              (conj (avg 3)))))
                                 acc)))
                      acc))]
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
      (let [tw (md tex-w)
            th (md tex-h)
            du-dx (/ (+ (* u0 (- y1 y2)) (* u1 (- y2 y0)) (* u2 (- y0 y1))) det)
            dv-dx (/ (+ (* v0 (- y1 y2)) (* v1 (- y2 y0)) (* v2 (- y0 y1))) det)
            du-dy (/ (+ (* u0 (- x2 x1)) (* u1 (- x0 x2)) (* u2 (- x1 x0))) det)
            dv-dy (/ (+ (* v0 (- x2 x1)) (* v1 (- x0 x2)) (* v2 (- x1 x0))) det)
            ax (* du-dx tw)
            bx (* dv-dx th)
            ay (* du-dy tw)
            by (* dv-dy th)
            rho-x (msqrt (+ (* ax ax) (* bx bx)))
            rho-y (msqrt (+ (* ay ay) (* by by)))
            rho (max rho-x rho-y)]
        (if (> rho 1.0) (/ (mlog rho) (mlog 2.0)) 0.0)))))


(defn- wrap-texel-index
  "Wrap an integer texel coordinate `idx` into `[0, size - 1]` matching WebGPU
   address modes (`:clamp`, `:repeat`, `:mirror`)."
  [idx size mode]
  (case mode
    :repeat (let [m (mod idx size)]
              (if (neg? m) (+ m size) m))
    :mirror (let [period (* 2 size)
                  m0 (mod idx period)
                  m (if (neg? m0) (+ m0 period) m0)]
              (if (< m size) m (- (dec period) m)))
    (max 0 (min (dec size) idx))))


(defn- reduce-webgpu-uv
  "Reduce a normalized UV coordinate into [0.0, 1.0] according to WebGPU
   address mode BEFORE scaling by texture dimensions and converting to
   integers, preventing int/long overflow on arbitrarily large finite UVs
   (P1-2)."
  [c mode]
  (let [d (md c)]
    (case mode
      :repeat (let [f (- d (mfloor-d d))]
                (max 0.0 (min 1.0 f)))
      :mirror (let [t (- d (* 2.0 (mfloor-d (* 0.5 d))))
                    w (if (<= t 1.0) t (- 2.0 t))]
                (max 0.0 (min 1.0 w)))
      (max 0.0 (min 1.0 d)))))


(defn- sample-level-webgpu
  "WebGPU-compatible single-mip-level sampler with texel centers at
   `(i + 0.5) / size` (`tx = u' * width - 0.5`, `ty = v' * height - 0.5`),
   reducing normalized UV coordinates before dimension scaling so large
   finite UVs never overflow integer conversion, matching `sample-texture-2d`
   and WGSL `textureSampleLevel`."
  [{:keys [rgba width height]} u v wrap filter]
  (let [w (int width)
        h (int height)
        ud (reduce-webgpu-uv u wrap)
        vd (reduce-webgpu-uv v wrap)]
    (if (= filter :nearest)
      (let [x (wrap-texel-index (int (mfloor-d (* ud (md w)))) w wrap)
            y (wrap-texel-index (int (mfloor-d (* vd (md h)))) h wrap)]
        (sample-rgba-at rgba w x y))
      (let [tx (- (* ud (md w)) 0.5)
            ty (- (* vd (md h)) 0.5)
            x0 (int (mfloor-d tx))
            y0 (int (mfloor-d ty))
            fx (- tx x0)
            fy (- ty y0)
            wx0 (wrap-texel-index x0 w wrap)
            wx1 (wrap-texel-index (inc x0) w wrap)
            wy0 (wrap-texel-index y0 h wrap)
            wy1 (wrap-texel-index (inc y0) h wrap)
            c00 (sample-rgba-at rgba w wx0 wy0)
            c10 (sample-rgba-at rgba w wx1 wy0)
            c01 (sample-rgba-at rgba w wx0 wy1)
            c11 (sample-rgba-at rgba w wx1 wy1)]
        (mapv (fn [i]
                (+ (* (nth c00 i) (- 1.0 fx) (- 1.0 fy))
                   (* (nth c10 i) fx (- 1.0 fy))
                   (* (nth c01 i) (- 1.0 fx) fy)
                   (* (nth c11 i) fx fy)))
              (range 4))))))


(defn sample-texture-webgpu
  "WebGPU-compatible texture sampler (`tx = u * width - 0.5`, texel centers
   at `(i + 0.5) / size`) supporting `:wrap` (`:clamp`, `:repeat`, `:mirror`),
   `:filter` (`:linear`, `:nearest`), and trilinear `:levels` / `:mip-level`.
   Preserves legacy `sample-texture` unchanged for `wgpu/scene.cljc`."
  [texture u v
   {:keys [wrap filter mip-level levels], :or {wrap :clamp, filter :linear}}]
  (if (and (seq levels) (number? mip-level) (pos? mip-level))
    (let [max-lvl (dec (count levels))
          lod (min (md mip-level) (md max-lvl))
          l0 (int (mfloor lod))
          l1 (min max-lvl (inc l0))
          f (- lod l0)
          c0 (sample-level-webgpu (nth levels l0) u v wrap filter)
          c1 (sample-level-webgpu (nth levels l1) u v wrap filter)]
      (mapv (fn [i] (+ (* (nth c0 i) (- 1.0 f)) (* (nth c1 i) f))) (range 4)))
    (sample-level-webgpu texture u v wrap filter)))


(defn texel-buffer-length
  "Portable byte length of an RGBA texture buffer (`dao.host.bytes`, vector,
   or JS typed array), or nil if unsupported."
  [rgba]
  (cond
    (bytes/bytes? rgba) (bytes/length rgba)
    (vector? rgba) (count rgba)
    :else #?(:cljs (when (and (some? rgba) (number? (.-length rgba))) (.-length rgba))
             :default nil)))


(defn make-texture-sampler
  "Construct a strictly local host sampler function `(fn [u v lod] [r g b a])`
   for a validated texture descriptor `{:rgba :width :height :wrap? :filter? :levels?}`.
   Uses WebGPU-compatible texel-center coordinates (`u * width - 0.5`), matching
   `sample-texture-2d` and WGSL `textureSampleLevel`. Honors `:realization`
   (`:encoded-srgb-unorm` decodes to linear-sRGB; `:linear` / `:hardware-srgb`
   pass through directly without double-decode). Host samplers stay strictly
   local and are never serialized."
  ([texture] (make-texture-sampler texture {}))
  ([texture {:keys [wrap filter levels realization]
             :or {realization :linear}}]
   (let [wrap-mode (or wrap (:wrap texture) :clamp)
         filter-mode (or filter (:filter texture) :linear)
         mip-levels (or levels (:levels texture))]
     (fn [u v lod]
       (let [sampled (sample-texture-webgpu texture u v
                                            {:wrap wrap-mode
                                             :filter filter-mode
                                             :levels mip-levels
                                             :mip-level (when (number? lod) (md lod))})]
         (apply-input-realization sampled realization))))))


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
        view-dir (vec3-normalize (vec3-sub camera-pos world-pos))
        [ar ag ab dr dg db sr sg sb]
        (reduce
          (fn [[ar ag ab dr dg db sr sg sb] light]
            ;; v4 §Lighting Equation operates in linear space; frame
            ;; light colours arrive as sRGB, so linearise before
            ;; accumulating.
            (let [lc (srgb->linear (conj (vec (:color light)) 1.0))
                  intensity (md (get light :intensity 1.0))]
              (case (:kind light)
                :ambient [(+ ar (* (nth lc 0) intensity))
                          (+ ag (* (nth lc 1) intensity))
                          (+ ab (* (nth lc 2) intensity)) dr dg db sr sg sb]
                :directional (let [L (vec3-normalize (:direction light))
                                   n-l (max 0.0 (dot3 normal L))
                                   H (vec3-normalize
                                       (vec3-add L view-dir))
                                   n-h (max 0.0 (dot3 normal H))
                                   spec (mpow n-h shininess)]
                               [ar ag ab (+ dr (* (nth lc 0) n-l intensity))
                                (+ dg (* (nth lc 1) n-l intensity))
                                (+ db (* (nth lc 2) n-l intensity))
                                (+ sr (* (nth lc 0) spec intensity))
                                (+ sg (* (nth lc 1) spec intensity))
                                (+ sb (* (nth lc 2) spec intensity))])
                :point
                (let [to-light (vec3-sub (:position light) world-pos)
                      dist (msqrt (dot3 to-light to-light))
                      range (md (or (:range light) 100.0))
                      L (vec3-normalize to-light)
                      n-l (max 0.0 (dot3 normal L))
                      H (vec3-normalize (vec3-add L view-dir))
                      n-h (max 0.0 (dot3 normal H))
                      spec (mpow n-h shininess)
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
