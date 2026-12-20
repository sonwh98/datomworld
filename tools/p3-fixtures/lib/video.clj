(ns tools.p3-fixtures.video
  "Workload C's data: the colour facts, two authored scenes, and the
   encode and reference decode of predecoded NV12 and P010 planes.

   Nothing is decoded from a bitstream: the planes are synthesized by
   encoding authored linear-light frames, so the truth about every sample
   (its range, primaries, matrix, transfer and chroma siting) is known and
   a wrong descriptor can be told apart from a wrong decoder. Every number
   is binary64 here; the planes are quantized once, on purpose, and the
   golden decode is computed from the quantized codes, never from the
   authored source."
  (:require [clojure.string :as str]))


(def ^:private f32s tools.p3-fixtures.binw/f32s)
(def ^:private u8s tools.p3-fixtures.binw/u8s)
(def ^:private u16s tools.p3-fixtures.binw/u16s)
(def ^:private f16-bits tools.p3-fixtures.binw/f16-bits)
(def ^:private concat-bytes tools.p3-fixtures.binw/concat-bytes)


;; ---------------------------------------------------------------------------
;; Geometry, timing and the working space
;; ---------------------------------------------------------------------------

(def extent
  "Luma extent of every sample. 16:9, and even in both axes for 4:2:0."
  [64 36])


(def timescale 90000)


(def frame-duration
  "Presentation ticks per frame at 29.97 frames a second (90000 / 29.97)."
  3003)


(def reference-white-nits
  "The luminance of working-unit 1.0 for high dynamic range samples: BT.2408
   reference white. SDR and HLG working units follow from it below."
  203)


(def hlg-white-signal
  "The HLG signal that maps to reference white (BT.2408: 75% signal)."
  0.75)


(def primaries
  "Chromaticities, as [x y], and the white point of each primary set."
  {:bt709 {:name "ITU-R BT.709" :red [0.64 0.33] :green [0.30 0.60]
           :blue [0.15 0.06] :white [0.3127 0.3290]}
   :bt2020 {:name "ITU-R BT.2020" :red [0.708 0.292] :green [0.170 0.797]
            :blue [0.131 0.046] :white [0.3127 0.3290]}})


(def pq-constants
  "SMPTE ST 2084 inverse EOTF constants, as the exact rationals of the
   standard."
  {:m1 (/ 2610.0 16384.0)
   :m2 (* (/ 2523.0 4096.0) 128.0)
   :c1 (/ 3424.0 4096.0)
   :c2 (* (/ 2413.0 4096.0) 32.0)
   :c3 (* (/ 2392.0 4096.0) 32.0)
   :peak-nits 10000.0})


(def hlg-constants
  "BT.2100 HLG OETF constants."
  {:a 0.17883277 :b 0.28466892 :c 0.55991073})


(def ranges
  "Code value [offset scale] of normalized luma and chroma per range and
   bit depth: a normalized luma of 0..1 and chroma of -0.5..0.5."
  {:limited {8 {:y [16 219] :c [128 224]}
             10 {:y [64 876] :c [512 896]}}
   :full {8 {:y [0 255] :c [128 255]}
          10 {:y [0 1023] :c [512 1023]}}})


(def siting-offsets
  "Where a 4:2:0 chroma sample (i j) sits in luma coordinates, as
   [2i + sx, 2j + sy]."
  {:left [0.0 0.5]
   :center [0.5 0.5]
   :top-left [0.0 0.0]})


(def steps
  "The conversion steps from delivered samples to the working space, in the
   order a pipeline runs them. A provider declares which it completed; the
   compiler emits only the rest."
  [[:range-expand "codes to normalized luma and chroma, per :range and depth"]
   [:chroma-reconstruct "4:2:0 chroma to 4:4:4 at each luma position, per :chroma-siting"]
   [:matrix-convert "Y'CbCr to non-linear R'G'B' in the source primaries, per :matrix"]
   [:transfer-decode "the inverse transfer of :transfer, to linear light in its native units"]
   [:luminance-normalize "native units to working units (identity for SDR)"]
   [:primary-convert "source primaries to the working primaries"]
   [:premultiply "straight coverage to premultiplied, in linear light"]])


(def provider-steps
  "Steps only a provider performs, never a compiler."
  [[:encode-srgb "an sRGB-encoded 8-bit delivery"]
   [:unpremultiply "undo a premultiplication made in a non-linear domain"]])


(def tolerances
  "Ratified by the Architect as dao.postgraphics.v11.md §9 states them: the
   SDR bounds by rulings 1797705172000 and 1797719800000, the HDR bounds by
   the ruling on the HDR research 1797721600000, delivered 1797722654000.

   SDR, in 1/255 per channel on the encoded frame. :sdr-encoded-max-delta is
   the bound of every strict probe: the affine NV12 to RGB chain with matched
   chroma siting, range and filtering, and each axis-aligned fill, at most
   that delta on every pixel. :sdr-parity-tiers are the bounds a
   cross-hardware full workload frame is judged under instead: over the
   per-pixel maximum channel delta, the mean and the percentiles a tier names,
   the share of pixels above :outlier-delta, and the mean of every
   non-overlapping tile, a tile holding at most four times that share;
   :workloads names the tier of each workload of §9. dao.postgraphics.p3-replay
   reads its table from here.

   HDR, in working units on the scene-referred linear-light frame captured as
   binary16. A pixel passes when its delta is at most abs + rel * |ref| per
   channel, ref being the oracle's working-unit value. :hdr-parity-tiers
   carries the strict-probe bound, the class bounds pinned, the tile rule, the
   mapping of the §9 workloads, what is not pinned and what any run needs
   first. These are release criteria, not claims of passing runs: nothing
   compares against the HDR bounds yet."
  {:sdr-encoded-max-delta 2
   :sdr-encoded-unit "1/255 per channel on every pixel of a strict probe"
   :sdr-parity-tiers
   {:outlier-delta 2
    :tile 32
    :tight {:mean 1 :p99 2 :outlier-percent 0.5 :tile-mean 4}
    :loose {:mean 2 :p95 4 :p99 8 :outlier-percent 2 :tile-mean 8}
    :workloads {:a "tight" :b "loose" :c "loose"}}
   :hdr-parity-tiers
   {:unit "working units on the scene-referred linear-light frame: 1.0 is reference white, 203 nits"
    :capture {:format :rgba16float
              :number "IEEE 754 binary16"
              :space {:transfer :linear :primaries :bt709 :alpha :premultiplied}
              :forbidden-unit "1.0 as 10000 nits: binary16 collapses to subnormals below about 0.61 nits"}
    :pixel-bound "abs + rel * |ref| per channel, ref the oracle's working-unit value"
    :oracle (str "the declared transfer, PQ or HLG, and the conversion steps in binary64, "
                 "rounded once to binary16, round to nearest even, before the comparison; "
                 "the metric in binary32 or wider")
    :strict {:probes (str "flat fills, clear, copy and blit, and an affine PQ or HLG decode "
                          "to working units with matched range, chroma siting and primaries")
             :outlier-percent 0
             :abs 1e-6
             :rel 0.001}
    :tile 32
    :tile-outlier-factor 4
    :tiers
    {:tier-1 {:classes "pointwise shader math, the colour matrix, PQ and HLG encode"
              :abs 1e-4
              :rel 0.002
              :outlier-percent 0}
     :tier-2 {:classes "textured 3D, filtering, mipmaps, blending"
              :abs 2e-4
              :rel 0.005
              :outlier-percent 0.2
              :tile-mean 0.002}}
    :workloads {:a "tier-1" :b "tier-2" :c "tier-2"}
    :mixed-frame "the most complex operation class governs"
    :not-pinned (str "tier 3, multipass HDR effects, bloom, iterative and threshold filters "
                     "and any tone map: no such run until an amendment pins calibrated bounds")
    :stage (str "pre-tone-map with tone mapping disabled; post-tone-map comparison awaits "
                "an amendment pinning operator, exposure and peak display nits")
    :pq-10-bit-output
    {:when "a run emits PQ delivery"
     :encode "ST 2084 in binary32, no fast power"
     :range [0 1023]
     :full-range true
     :dithering false
     :chroma "4:4:4"
     :exact-content "bit-exact: the greatest absolute code-value delta is 0"
     :tier-1-2-content {:within-1-code-percent 99.5 :max-dcv 2}
     :role "an encoding and plumbing check only: linear-light parity remains the release criterion"}
    :directional-only "HDR-FLIP and ColorVideoVDP or JOD may be reported but are not gates"
    :requires (str "rgba16float attachment and readback verified per lane, a working-unit "
                   "comparator and linear binary16 CPU goldens")}})


;; ---------------------------------------------------------------------------
;; Small arithmetic
;; ---------------------------------------------------------------------------

(defn- clamp
  [x lo hi]
  (cond (< x lo) lo (> x hi) hi :else x))


(defn- m3-mul
  "a * b, matrices as vectors of rows."
  [a b]
  (vec (for [i (range 3)]
         (vec (for [j (range 3)]
                (reduce + (for [k (range 3)] (* (nth (a i) k) (nth (b k) j)))))))))


(defn- m3-vector
  [m v]
  (mapv (fn [row] (reduce + (map * row v))) m))


(defn- m3-inverse
  [m]
  (let [[a b c] (nth m 0)
        [d e f] (nth m 1)
        [g h i] (nth m 2)
        det (- (+ (* a e i) (* b f g) (* c d h)) (+ (* c e g) (* b d i) (* a f h)))
        s (/ 1.0 det)]
    [[(* s (- (* e i) (* f h))) (* s (- (* c h) (* b i))) (* s (- (* b f) (* c e)))]
     [(* s (- (* f g) (* d i))) (* s (- (* a i) (* c g))) (* s (- (* c d) (* a f)))]
     [(* s (- (* d h) (* e g))) (* s (- (* b g) (* a h))) (* s (- (* a e) (* b d)))]]))


(defn rgb->xyz
  "The RGB-to-XYZ matrix of a primary set, rows."
  [{:keys [red green blue white]}]
  (let [xyz (fn [[x y]] [x y (- 1.0 x y)])
        columns [red green blue]
        by-primaries (vec (for [r (range 3)]
                            (vec (for [c (range 3)] (nth (xyz (columns c)) r)))))
        [xw yw] white
        scale (m3-vector (m3-inverse by-primaries) [(/ xw yw) 1.0 (/ (- 1.0 xw yw) yw)])]
    (vec (for [r (range 3)]
           (vec (for [c (range 3)] (* (scale c) (nth (xyz (columns c)) r))))))))


(defn xyz->rgb
  "The XYZ-to-RGB matrix of a primary set, rows."
  [key]
  (m3-inverse (rgb->xyz (primaries key))))


(defn between
  "The linear-light matrix from one primary set to another, rows."
  [from to]
  (m3-mul (xyz->rgb to) (rgb->xyz (primaries from))))


;; ---------------------------------------------------------------------------
;; Transfers
;; ---------------------------------------------------------------------------

(defn- srgb-encode
  [x]
  (if (<= x 0.0031308)
    (* 12.92 x)
    (- (* 1.055 (Math/pow x (/ 2.4))) 0.055)))


(defn- srgb-decode
  [x]
  (if (<= x 0.04045)
    (/ x 12.92)
    (Math/pow (/ (+ x 0.055) 1.055) 2.4)))


(defn- pq-signal
  [nits]
  (let [{:keys [m1 m2 c1 c2 c3]} pq-constants
        ym (Math/pow (clamp (/ nits (:peak-nits pq-constants)) 0.0 1.0) m1)]
    (Math/pow (/ (+ c1 (* c2 ym)) (+ 1.0 (* c3 ym))) m2)))


(defn- pq-nits
  [signal]
  (let [{:keys [m1 m2 c1 c2 c3]} pq-constants
        um (Math/pow signal (/ 1.0 m2))]
    (* (:peak-nits pq-constants)
       (Math/pow (max 0.0 (/ (- um c1) (- c2 (* c3 um)))) (/ 1.0 m1)))))


(defn- hlg-signal
  [scene]
  (let [{:keys [a b c]} hlg-constants]
    (if (<= scene (/ 1.0 12.0))
      (Math/sqrt (* 3.0 scene))
      (+ (* a (Math/log (- (* 12.0 scene) b))) c))))


(defn- hlg-scene
  [signal]
  (let [{:keys [a b c]} hlg-constants]
    (if (<= signal 0.5)
      (/ (* signal signal) 3.0)
      (/ (+ (Math/exp (/ (- signal c) a)) b) 12.0))))


(def hlg-white-scene-light
  "The scene-light value of the HLG signal hlg-white-signal, through the
   inverse OETF: BT.2408 puts reference white at 75% signal."
  (hlg-scene hlg-white-signal))


(defn transfer-encode
  "Working units to a signal in [0 1]. SDR clamps at white; PQ scales by
   reference white; HLG scales so that white is hlg-white-signal and clamps
   at the signal's peak (5.33 working units)."
  [transfer x]
  (let [x (max 0.0 x)]
    (case transfer
      :sdr (srgb-encode (clamp x 0.0 1.0))
      :pq (pq-signal (* reference-white-nits x))
      :hlg (hlg-signal (min 1.0 (* x hlg-white-scene-light))))))


(defn transfer-decode
  "A signal in [0 1] to linear light in the transfer's native units: SDR
   has no unit above white, PQ gives candelas per square metre and HLG
   scene light."
  [transfer signal]
  (case transfer
    :sdr (srgb-decode signal)
    :pq (pq-nits signal)
    :hlg (hlg-scene signal)))


(defn normalize
  "Native units of transfer to working units."
  [transfer x]
  (case transfer
    :sdr x
    :pq (/ x reference-white-nits)
    :hlg (/ x hlg-white-scene-light)))


;; ---------------------------------------------------------------------------
;; Y'CbCr
;; ---------------------------------------------------------------------------

(defn ycbcr
  "The non-constant-luminance matrix of a primary set: Kr, Kg and Kb from
   the luminance row of its RGB-to-XYZ matrix, with the encode and decode matrices, rows, over
   normalized non-linear R'G'B' and chroma in [-0.5 0.5]."
  [key]
  (let [[kr kg kb] (nth (rgb->xyz (primaries key)) 1)
        total (+ kr kg kb)
        kr (/ kr total)
        kg (/ kg total)
        kb (/ kb total)]
    {:kr kr
     :kg kg
     :kb kb
     :encode [[kr kg kb]
              [(/ (- kb) (* 2.0 (- 1.0 kb))) (/ (- kg) (* 2.0 (- 1.0 kb))) 0.5]
              [0.5 (/ (- kg) (* 2.0 (- 1.0 kr))) (/ (- kr) (* 2.0 (- 1.0 kr)))]]
     :decode [[1.0 0.0 (* 2.0 (- 1.0 kr))]
              [1.0 (/ (- (* 2.0 kb (- 1.0 kb))) kg) (/ (- (* 2.0 kr (- 1.0 kr))) kg)]
              [1.0 (* 2.0 (- 1.0 kb)) 0.0]]}))


;; ---------------------------------------------------------------------------
;; The colour facts a compiler is pinned to
;; ---------------------------------------------------------------------------

(defn colour-facts
  "The media contributor's schema: every constant the fixtures and the
   reference decode rely on."
  []
  (let [sets [:bt709 :bt2020]]
    {:schema/id :hash/media-schema
     :version 1
     :domain :media
     :working-space {:primaries :bt709
                     :transfer :linear
                     :alpha :premultiplied
                     :units {:reference-white-nits reference-white-nits
                             :sdr "working unit 1.0 is the signal's white"
                             :pq "nits over reference white"
                             :hlg (str "scene light over " hlg-white-scene-light
                                       ", so that the white signal is working unit 1.0")}}
     :extent extent
     :primaries primaries
     :matrices {:rgb->xyz (into {} (map (fn [key] [key (rgb->xyz (primaries key))])) sets)
                :xyz->rgb (into {} (map (fn [key] [key (xyz->rgb key)])) sets)
                :linear-between (into {} (for [from sets to sets :when (not= from to)]
                                           [[from to] (between from to)]))}
     :ycbcr (into {} (map (fn [key] [key (assoc (ycbcr key) :luminance :non-constant)])) sets)
     :transfers {:sdr {:curve :iec-61966-2-1 :threshold 0.0031308 :linear 12.92
                       :power 2.4 :offset 0.055}
                 :pq {:standard "SMPTE ST 2084" :constants pq-constants}
                 :hlg {:standard "ITU-R BT.2100 HLG" :constants hlg-constants
                       :white-signal hlg-white-signal}}
     :ranges ranges
     :chroma-siting
     (into {}
           (map (fn [key]
                  (let [[sx sy] (siting-offsets key)]
                    [key {:offset [sx sy]
                          :subsample (case key
                                       :left "the mean of the two vertically adjacent full-resolution chroma samples in the left column"
                                       :center "the mean of the full-resolution chroma samples over the 2x2 block"
                                       :top-left "the full-resolution chroma sample at the block's top-left corner")
                          :reconstruct "linear interpolation of the chroma samples at their declared positions, clamped at the plane's edge"}])))
           [:left :center :top-left])
     :storage {:nv12 {:chroma-format "4:2:0" :bits 8
                      :planes [{:role :luma :format :r8unorm}
                               {:role :chroma :format :rg8unorm :interleave [:cb :cr]}]}
               :p010 {:chroma-format "4:2:0" :bits 10
                      :planes [{:role :luma :format :r16uint}
                               {:role :chroma :format :r16uint :interleave [:cb :cr]}]
                      :word "a 10-bit code in the high bits of a little-endian 16-bit word; the low six bits are zero"}
               :alpha8 {:role :alpha :format :r8unorm :units "straight alpha code 0..255"}
               :alpha16 {:role :alpha :format :r16uint
                         :units "straight alpha, a 10-bit code in the high bits of a 16-bit word"}}
     :row-order :top-to-bottom
     :byte-order :little-endian
     :quantization "round half up, once, after range scaling"
     :steps steps
     :provider-steps provider-steps
     :tolerances tolerances}))


;; ---------------------------------------------------------------------------
;; Authored scenes
;; ---------------------------------------------------------------------------

(defn- hash2
  [x y seed]
  (double (/ (mod (+ (* x 73856093) (* y 19349663) (* seed 83492791)) 65536) 65536.0)))


(defn- smooth
  [t]
  (* t t (- 3.0 (* 2.0 t))))


(defn- noise
  "Smooth value noise in [0 1] over a 64-periodic lattice."
  [x y seed]
  (let [x0 (int (Math/floor x))
        y0 (int (Math/floor y))
        tx (smooth (- x x0))
        ty (smooth (- y y0))
        at (fn [ix iy] (hash2 (mod ix 64) (mod iy 64) seed))]
    (+ (* (- 1.0 ty) (+ (* (- 1.0 tx) (at x0 y0)) (* tx (at (inc x0) y0))))
       (* ty (+ (* (- 1.0 tx) (at x0 (inc y0))) (* tx (at (inc x0) (inc y0))))))))


(defn- gauss
  "1 at the centre, falling smoothly to 0 at radius."
  [[x y] centre radius]
  (let [dx (- x (centre 0))
        dy (- y (centre 1))
        t (clamp (Math/sqrt (/ (+ (* dx dx) (* dy dy)) (* radius radius))) 0.0 1.0)]
    (- 1.0 (* t t (- 3.0 (* 2.0 t))))))


(def scenes
  "Two authored scenes in working units. The SDR-range scene lies within
   [0 1], so SDR and HDR samples can both carry it: that is the SDR/HDR
   switch pair sharing one authored scene. The HDR-range scene reaches
   3.5 working units (710 nits) and only HDR transfers can carry it. The
   peak stays under 3.77 working units, where the HLG signal saturates in
   the fixture's model, which has no OOTF."
  {:scene/sdr-range {:id :scene/sdr-range :frames 4 :peak 1.0
                     :content ["eight colour bars" "a gradient with a moving blob"
                               "a red/cyan checker at the chroma Nyquist frequency"
                               "smooth noise"]}
   :scene/hdr-range {:id :scene/hdr-range :frames 3 :peak 3.5
                     :content ["three lamps over a dark room" "a quadratic ramp"
                               "noise with a grid of highlights"]}})


(def ^:private bars
  "The 75% colour bars in the encoded domain."
  [[0.75 0.75 0.75] [0.75 0.75 0.0] [0.0 0.75 0.75] [0.0 0.75 0.0]
   [0.75 0.0 0.75] [0.75 0.0 0.0] [0.0 0.0 0.75] [0.0 0.0 0.0]])


(defn- sdr-pixel
  "Working linear RGB of the SDR-range scene at [x y] of frame k."
  [k x y]
  (let [[w h] extent
        encoded (case k
                  0 (nth bars (quot x 8))
                  1 (let [bx (+ 8 (* 12 (mod k 4)))
                          blob (gauss [x y] [bx 18] 6.0)]
                      [(+ (/ x (dec w)) (* 0.5 blob))
                       (+ (/ y (dec h)) (* 0.5 blob))
                       (+ 0.5 (* 0.3 blob))])
                  2 (if (odd? (+ x y k)) [0.75 0.0 0.0] [0.0 0.75 0.75])
                  3 [(+ 0.05 (* 0.85 (noise (/ x 9.0) (/ y 9.0) (+ 11 k))))
                     (+ 0.05 (* 0.85 (noise (/ x 13.0) (/ y 7.0) (+ 23 k))))
                     (+ 0.05 (* 0.85 (noise (/ x 5.0) (/ y 12.0) (+ 37 k))))])]
    (mapv srgb-decode (map #(clamp % 0.0 1.0) encoded))))


(defn- hdr-pixel
  "Working linear RGB of the HDR-range scene at [x y] of frame k."
  [k x y]
  (let [[w h] extent
        lamps [[[16 18] 5.0 [3.5 3.2 2.8]]
               [[32 12] 4.0 [2.0 0.5 0.3]]
               [[48 22] 6.0 [0.4 1.0 2.4]]]
        lamp (fn [channel [centre radius colour]]
               (* (+ 1.0 (* 0.1 k))
                  (gauss [x y] centre radius)
                  (/ (colour channel) 3.0)))]
    (case k
      0 (mapv (fn [channel]
                (+ 0.005 (reduce + (map (partial lamp channel) lamps))))
              [0 1 2])
      1 [(* 3.5 (Math/pow (/ x (dec w)) 2.0)) 0.1 (* 0.01 (/ y h))]
      2 [(+ (* 0.8 (noise (/ x 4.0) (/ y 4.0) (+ 51 k)))
            (if (and (zero? (rem x 16)) (zero? (rem y 12))) 2.0 0.0))
         (* 0.8 (noise (/ x 6.0) (/ y 6.0) (+ 61 k)))
         (+ (* 0.8 (noise (/ x 3.0) (/ y 3.0) (+ 71 k)))
            (if (and (zero? (rem (+ x 8) 16)) (zero? (rem (+ y 6) 12))) 1.2 0.0))])))


(defn alpha-at
  "Straight coverage of the alpha channel at [x y] of frame k: a soft
   left-to-right falloff with a moving hole."
  [k x y]
  (let [[w _] extent
        hole (gauss [x y] [(+ 12 (* 20 (mod k 3))) 10] 7.0)
        base (+ 0.1 (* 0.9 (/ x (dec w))))]
    (clamp (* base (- 1.0 hole)) 0.0 1.0)))


(defn frame
  "Authored frame k of a scene: {:linear [[r g b] …] :alpha [a …] or nil},
   pixels in row-major order."
  [scene k alpha?]
  (let [[w h] extent
        pixel (if (= :scene/sdr-range scene) sdr-pixel hdr-pixel)]
    {:linear (vec (for [y (range h) x (range w)] (pixel k x y)))
     :alpha (when alpha?
              (vec (for [y (range h) x (range w)] (alpha-at k x y))))}))


;; ---------------------------------------------------------------------------
;; Encode
;; ---------------------------------------------------------------------------

(defn encode
  "The codes of one frame under config: {:luma rows :chroma rows of [cb cr]
   :alpha rows}. Rows are top to bottom."
  [config {:keys [linear alpha]}]
  (let [[w h] extent
        depth (:depth config)
        peak (dec (bit-shift-left 1 depth))
        to-source (between :bt709 (:primaries config))
        {:keys [kr kg kb]} (ycbcr (:matrix config))
        transfer (:transfer config)
        [y-offset y-scale] (get-in ranges [(:range config) depth :y])
        [c-offset c-scale] (get-in ranges [(:range config) depth :c])
        sdr? (= :sdr transfer)
        signal (fn [[r g b]]
                 (mapv (fn [x] (transfer-encode transfer (if sdr? (clamp x 0.0 1.0) x)))
                       (m3-vector to-source [r g b])))
        ycc (fn [[r g b]]
              (let [y (+ (* kr r) (* kg g) (* kb b))]
                [y (/ (- b y) (* 2.0 (- 1.0 kb))) (/ (- r y) (* 2.0 (- 1.0 kr)))]))
        full (mapv (comp ycc signal) linear)
        at (fn [x y] (nth full (+ (* y w) x)))
        average (fn [values] (/ (reduce + values) (double (count values))))
        pair (fn [& samples]
               (mapv average (apply mapv vector (map #(subvec % 1) samples))))
        chroma-at (case (:siting config)
                    :left (fn [i j]
                            (pair (at (* 2 i) (* 2 j)) (at (* 2 i) (+ (* 2 j) 1))))
                    :center (fn [i j]
                              (pair (at (* 2 i) (* 2 j)) (at (+ (* 2 i) 1) (* 2 j))
                                    (at (* 2 i) (+ (* 2 j) 1))
                                    (at (+ (* 2 i) 1) (+ (* 2 j) 1))))
                    :top-left (fn [i j] (vec (rest (at (* 2 i) (* 2 j))))))
        quant (fn [[offset scale] value]
                (int (Math/round (clamp (+ offset (* scale value)) 0.0 peak))))]
    {:luma (vec (for [y (range h)]
                  (vec (for [x (range w)] (quant [y-offset y-scale] (first (at x y)))))))
     :chroma (vec (for [j (range (quot h 2))]
                    (vec (for [i (range (quot w 2))]
                           (mapv (partial quant [c-offset c-scale]) (chroma-at i j))))))
     :alpha (when alpha
              (vec (for [y (range h)]
                     (vec (for [x (range w)]
                            (int (Math/round (* peak (nth alpha (+ (* y w) x))))))))))}))


(defn- plane
  "rows of codes as one plane file: a row of bytes-per-code per code,
   padded with zeros to a stride that is a multiple of stride-align. A
   16-bit code is a 10-bit code in the high bits."
  [rows bytes-per-code stride-align]
  (let [pack (case bytes-per-code
               1 (fn [codes] (u8s codes))
               2 (fn [codes] (u16s (map #(bit-shift-left % 6) codes))))
        row-width (* bytes-per-code (count (first rows)))
        stride (* stride-align (long (Math/ceil (/ row-width (double stride-align)))))
        pad (byte-array (- stride row-width))]
    {:bytes (if (zero? (alength ^bytes pad))
              (pack (vec (mapcat identity rows)))
              (concat-bytes (mapv (fn [row] (concat-bytes [(pack row) pad])) rows)))
     :stride stride}))


(defn planes
  "The plane files of one encoded frame under config, each
   {:role :format :extent [columns rows] :stride :bytes}."
  [config {:keys [luma chroma alpha]}]
  (let [[w h] extent
        ten? (= 10 (:depth config))
        sample (if ten? 2 1)
        align (:stride-align config 1)
        codes-of (fn [rows] (mapv (fn [row] (vec (mapcat identity row))) rows))
        luma-plane (plane luma sample align)
        chroma-plane (plane (codes-of chroma) sample align)
        alpha-plane (when alpha (plane alpha (if (= :a16 (:alpha config)) 2 1) align))]
    (cond-> [{:role :luma :format (if ten? :r16uint :r8unorm)
              :extent [w h] :stride (:stride luma-plane) :bytes (:bytes luma-plane)}
             {:role :chroma :format (if ten? :rg16uint :rg8unorm)
              :interleave [:cb :cr]
              :extent [(quot w 2) (quot h 2)] :stride (:stride chroma-plane) :bytes (:bytes chroma-plane)}]
      alpha
      (conj {:role :alpha :format (if (= :a16 (:alpha config)) :r16uint :r8unorm)
             :extent [w h] :stride (:stride alpha-plane) :bytes (:bytes alpha-plane)}))))


;; ---------------------------------------------------------------------------
;; Reference decode
;; ---------------------------------------------------------------------------

(defn decode
  "The working-space linear premultiplied RGBA of one frame, from its
   quantized codes, by the steps of `colour-facts`: range expansion, chroma
   reconstruction at the declared siting, the matrix, the inverse transfer,
   normalization, primary conversion and premultiplication. Answers a vector
   of [r g b a] in row-major order."
  [config {:keys [luma chroma alpha]}]
  (let [[w h] extent
        depth (:depth config)
        peak (dec (bit-shift-left 1 depth))
        [y-offset y-scale] (get-in ranges [(:range config) depth :y])
        [c-offset c-scale] (get-in ranges [(:range config) depth :c])
        [sx sy] (siting-offsets (:siting config))
        transfer (:transfer config)
        from-source (between (:primaries config) :bt709)
        decode-matrix (:decode (ycbcr (:matrix config)))
        cw (quot w 2)
        ch (quot h 2)
        chroma-at (fn [x y k]
                    (let [u (/ (- x sx) 2.0)
                          v (/ (- y sy) 2.0)
                          i0 (int (Math/floor u))
                          j0 (int (Math/floor v))
                          tx (- u i0)
                          ty (- v j0)
                          at (fn [i j]
                               (nth (nth (nth chroma (clamp j 0 (dec ch)))
                                         (clamp i 0 (dec cw)))
                                    k))]
                      (+ (* (- 1.0 ty)
                            (+ (* (- 1.0 tx) (at i0 j0)) (* tx (at (inc i0) j0))))
                         (* ty
                            (+ (* (- 1.0 tx) (at i0 (inc j0))) (* tx (at (inc i0) (inc j0))))))))]
    (vec (for [y (range h) x (range w)]
           (let [signal (/ (- (nth (nth luma y) x) y-offset) y-scale)
                 cb (/ (- (chroma-at x y 0) c-offset) c-scale)
                 cr (/ (- (chroma-at x y 1) c-offset) c-scale)
                 native (mapv #(transfer-decode transfer %) (m3-vector decode-matrix [signal cb cr]))
                 working (m3-vector from-source (mapv (partial normalize transfer) native))
                 a (if alpha (/ (nth (nth alpha y) x) peak) 1.0)]
             [(max 0.0 (* (working 0) a))
              (max 0.0 (* (working 1) a))
              (max 0.0 (* (working 2) a))
              a])))))


;; ---------------------------------------------------------------------------
;; Modelled external imports
;; ---------------------------------------------------------------------------

(def variants
  "The textures a provider is modelled to deliver in place of planes. Each
   declares its format, the colour it is delivered in, how its alpha is
   carried, the steps the provider completed and those that remain."
  {:rgb-srgb8 {:format :rgba8unorm
               :colour {:primaries :bt709 :transfer :srgb :domain :encoded}
               :alpha :straight
               :completed [:range-expand :chroma-reconstruct :matrix-convert
                           :transfer-decode :luminance-normalize :primary-convert
                           :encode-srgb]
               :remaining [:transfer-decode :premultiply]}
   :rgb-srgb8-premultiplied {:format :rgba8unorm
                             :colour {:primaries :bt709 :transfer :srgb :domain :encoded}
                             :alpha :premultiplied
                             :premultiplied-in :encoded-domain
                             :completed [:range-expand :chroma-reconstruct :matrix-convert
                                         :transfer-decode :luminance-normalize :primary-convert
                                         :encode-srgb :premultiply]
                             :remaining [:unpremultiply :transfer-decode :premultiply]}
   :rgb-pq16f {:format :rgba16float
               :colour {:primaries :bt2020 :transfer :pq :domain :encoded}
               :alpha :straight
               :completed [:range-expand :chroma-reconstruct :matrix-convert]
               :remaining [:transfer-decode :luminance-normalize :primary-convert :premultiply]}
   :rgb-linear16f {:format :rgba16float
                   :colour {:primaries :bt709 :transfer :linear :domain :linear}
                   :alpha :straight
                   :completed [:range-expand :chroma-reconstruct :matrix-convert
                               :transfer-decode :luminance-normalize :primary-convert]
                   :remaining [:premultiply]}
   :rgb-linear16f-premultiplied {:format :rgba16float
                                 :colour {:primaries :bt709 :transfer :linear :domain :linear}
                                 :alpha :premultiplied
                                 :premultiplied-in :linear-domain
                                 :completed [:range-expand :chroma-reconstruct :matrix-convert
                                             :transfer-decode :luminance-normalize :primary-convert
                                             :premultiply]
                                 :remaining []}})


(defn- delivered-pixel
  "One pixel of a delivered texture, as plain numbers: [r g b a] of 0..255
   for an 8-bit texture or of half floats for a 16-bit one."
  [config variant [pr pg pb a]]
  (let [straight (if (pos? a) [(/ pr a) (/ pg a) (/ pb a)] [0.0 0.0 0.0])
        encoded (mapv (comp #(Math/round (* 255.0 %)) srgb-encode #(clamp % 0.0 1.0)) straight)
        a8 (Math/round (* 255.0 a))]
    (case variant
      :rgb-srgb8 (conj encoded a8)
      :rgb-srgb8-premultiplied
      (conj (mapv (fn [e] (Math/round (* (/ a8 255.0) e))) encoded) a8)
      :rgb-pq16f (let [source (m3-vector (between :bt709 (:primaries config)) straight)]
                   (conj (mapv (comp f16-bits pq-signal (partial * reference-white-nits)) source)
                         (f16-bits a)))
      (:rgb-linear16f :rgb-linear16f-premultiplied)
      [(f16-bits pr) (f16-bits pg) (f16-bits pb) (f16-bits a)])))


(defn- delivered-result
  "The working-space linear premultiplied RGBA the remaining steps of a
   variant yield from one of its delivered pixels."
  [config variant pixel]
  (case variant
    (:rgb-srgb8 :rgb-srgb8-premultiplied)
    (let [[r g b a] (mapv #(/ % 255.0) pixel)
          a (if (pos? a) a 0.0)
          straight (if (= :rgb-srgb8 variant)
                     [r g b]
                     (if (pos? a) [(/ r a) (/ g a) (/ b a)] [0.0 0.0 0.0]))
          [r g b] (mapv srgb-decode straight)]
      [(* r a) (* g a) (* b a) a])
    :rgb-pq16f
    (let [[r g b a] (mapv tools.p3-fixtures.binr/f16-value pixel)
          [wr wg wb] (m3-vector (between (:primaries config) :bt709)
                                (mapv (comp (partial normalize :pq) pq-nits) [r g b]))]
      [(* wr a) (* wg a) (* wb a) a])
    (:rgb-linear16f :rgb-linear16f-premultiplied)
    (let [[r g b a] (mapv tools.p3-fixtures.binr/f16-value pixel)]
      (if (= :rgb-linear16f variant)
        [(* r a) (* g a) (* b a) a]
        [r g b a]))))


(defn external
  "One modelled external import of one decoded frame: the delivered bytes
   and the working linear result of its remaining steps."
  [config variant decoded]
  (let [pixels (mapv (partial delivered-pixel config variant) decoded)
        eight? (= :rgba8unorm (:format (variants variant)))]
    {:bytes (if eight?
              (u8s (mapcat identity pixels))
              (u16s (mapcat identity pixels)))
     :result (mapv (partial delivered-result config variant) pixels)}))


(defn- encoded
  "The sRGB-encoded 8-bit RGBA of a working linear premultiplied pixel: the
   visible pixels of an SDR sample."
  [[r g b a]]
  (conj (mapv (comp #(Math/round (* 255.0 %)) srgb-encode #(clamp % 0.0 1.0)) [r g b])
        (Math/round (* 255.0 a))))


(defn encoded-bytes
  "The encoded golden of decoded frames as one RGBA8 texture per frame."
  [frames]
  (u8s (mapcat identity (mapcat identity (map (fn [frame] (mapv encoded frame)) frames)))))


;; ---------------------------------------------------------------------------
;; Sets
;; ---------------------------------------------------------------------------

(def sets
  "Every sample set: its scene, storage and colour configuration. The a and
   b suffixes name the SDR-range and HDR-range scenes; sets with the same
   suffix and frame show the same authored pixels, so any SDR set and any
   HDR a set make an SDR/HDR switch pair."
  [{:id :nv12-bt709-sdr :scene :scene/sdr-range :frames 4 :storage :nv12 :depth 8
    :primaries :bt709 :matrix :bt709 :transfer :sdr :range :limited :siting :left
    :stride-align 1 :alpha :none :external [:rgb-srgb8]}
   {:id :nv12-bt709-sdr-full :scene :scene/sdr-range :frames 3 :storage :nv12 :depth 8
    :primaries :bt709 :matrix :bt709 :transfer :sdr :range :full :siting :center
    :stride-align 1 :alpha :none :external [:rgb-srgb8]}
   {:id :p010-bt709-sdr-padded :scene :scene/sdr-range :frames 3 :storage :p010 :depth 10
    :primaries :bt709 :matrix :bt709 :transfer :sdr :range :limited :siting :top-left
    :stride-align 256 :alpha :none :external [:rgb-srgb8]}
   {:id :p010-bt2020-pq-a :scene :scene/sdr-range :frames 4 :storage :p010 :depth 10
    :primaries :bt2020 :matrix :bt2020 :transfer :pq :range :limited :siting :top-left
    :stride-align 256 :alpha :none :external [:rgb-pq16f :rgb-linear16f]}
   {:id :p010-bt2020-hlg-a :scene :scene/sdr-range :frames 4 :storage :p010 :depth 10
    :primaries :bt2020 :matrix :bt2020 :transfer :hlg :range :limited :siting :left
    :stride-align 256 :alpha :none :external [:rgb-pq16f :rgb-linear16f]}
   {:id :p010-bt2020-pq-b :scene :scene/hdr-range :frames 3 :storage :p010 :depth 10
    :primaries :bt2020 :matrix :bt2020 :transfer :pq :range :limited :siting :top-left
    :stride-align 256 :alpha :none :external [:rgb-pq16f :rgb-linear16f]}
   {:id :p010-bt2020-hlg-b :scene :scene/hdr-range :frames 3 :storage :p010 :depth 10
    :primaries :bt2020 :matrix :bt2020 :transfer :hlg :range :limited :siting :left
    :stride-align 256 :alpha :none :external [:rgb-pq16f :rgb-linear16f]}
   {:id :nv12-bt2020-pq-b :scene :scene/hdr-range :frames 3 :storage :nv12 :depth 8
    :primaries :bt2020 :matrix :bt2020 :transfer :pq :range :limited :siting :left
    :stride-align 1 :alpha :none :external [:rgb-pq16f :rgb-linear16f]}
   {:id :nv12-bt2020-hlg-b :scene :scene/hdr-range :frames 3 :storage :nv12 :depth 8
    :primaries :bt2020 :matrix :bt2020 :transfer :hlg :range :limited :siting :center
    :stride-align 1 :alpha :none :external [:rgb-pq16f :rgb-linear16f]}
   {:id :nv12-bt709-sdr-alpha :scene :scene/sdr-range :frames 3 :storage :nv12 :depth 8
    :primaries :bt709 :matrix :bt709 :transfer :sdr :range :limited :siting :left
    :stride-align 1 :alpha :a8 :external [:rgb-srgb8 :rgb-srgb8-premultiplied]}
   {:id :p010-bt2020-hlg-alpha :scene :scene/hdr-range :frames 3 :storage :p010 :depth 10
    :primaries :bt2020 :matrix :bt2020 :transfer :hlg :range :limited :siting :left
    :stride-align 256 :alpha :a16 :external [:rgb-pq16f :rgb-linear16f-premultiplied]}])


(defn descriptor
  "The §3.3 sample descriptor: exactly its seven keys."
  [config alpha]
  {:extent extent
   :primaries (:primaries config)
   :matrix (:matrix config)
   :transfer (:transfer config)
   :range (:range config)
   :chroma-siting (:siting config)
   :alpha alpha})


(defn plane-steps
  "Completed and remaining steps of the plane path of a config."
  [config]
  {:completed []
   :remaining (cond-> [:range-expand :chroma-reconstruct :matrix-convert
                       :transfer-decode :luminance-normalize :primary-convert]
                (not= :none (:alpha config)) (conj :premultiply))})


(def frame-classes
  "What each frame of each scene asks of chroma reconstruction. :smooth
   frames stay within the reach of any reasonable 4:2:0 reconstruction;
   :edges frames have hard colour edges and :nyquist frames detail at the
   chroma Nyquist frequency, where the reconstruction filter itself decides
   the result, so only the pinned filter reproduces the golden exactly."
  {:scene/sdr-range [:edges :smooth :nyquist :smooth]
   :scene/hdr-range [:smooth :smooth :nyquist]})


(defn- pixel-delta
  [a b]
  (apply max (map #(Math/abs (- %1 %2)) a b)))


(defn match
  "How far the result of an external import's remaining steps lies from
   the plane-path decode of the same sample, in working linear units and,
   for SDR, in 1/255 of the encoded domain."
  [config variant result decoded]
  (let [sdr? (= :sdr (:transfer config))
        encoded-deltas (when sdr?
                         (map (fn [a b] (pixel-delta (encoded a) (encoded b))) result decoded))]
    (cond-> {:linear {:max-delta (apply max (map pixel-delta result decoded))}}
      sdr? (assoc :encoded {:max-delta (apply max encoded-deltas)
                            :pixels-differing (count (filter pos? encoded-deltas))})
      (= :premultiplied (:alpha (variants variant))) (dissoc :encoded))))


(defn consequence
  "How far decoding planes with the wrong chroma siting, as a descriptor
   claims, lies from the golden decode: the evidence that the claim matters."
  [config claimed-siting encoded-codes decoded]
  (let [wrong (decode (assoc config :siting claimed-siting) encoded-codes)
        deltas (map (fn [a b] (pixel-delta (encoded a) (encoded b))) wrong decoded)]
    {:max-encoded-delta (apply max deltas)
     :pixels-differing (count (filter pos? deltas))
     :max-linear-delta (apply max (map pixel-delta wrong decoded))}))
