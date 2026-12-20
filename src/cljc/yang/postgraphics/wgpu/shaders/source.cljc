(ns yang.postgraphics.wgpu.shaders.source
  (:require
    [clojure.string :as str]
    [dao.host.bytes :as bytes]
    [dao.host.hash :as hash]
    [dao.host.text :as text]))


(defn content-hash
  "Lowercase SHA-256 of the emitted WGSL's exact UTF-8 bytes."
  [wgsl]
  (let [digits "0123456789abcdef"
        digest (bytes/to-vector (hash/sha256-bytes (text/utf8-encode wgsl)))]
    (apply str (map (fn [b] (str (nth digits (quot b 16)) (nth digits (rem b 16))))
                    digest))))


;; The sRGB transfer of IEC 61966-2-1, as dao.postgraphics.v11.md §9 asks for
;; it: exact below the threshold, and above it a polynomial where a power
;; would be. Each series is the Chebyshev expansion of one hi branch on
;; [threshold, 1] that has the least maximum error of its degree (a Remez
;; exchange, tools/srgb_minimax.clj), in z = (c - centre) * scale with z in
;; [-1, 1] and lowest order first:
;;
;;   encode  1.055 * c^(1/2.4) - 0.055          above 0.0031308, degree 56
;;   decode  ((c + 0.055) / 1.055)^2.4          above 0.04045, degree 8
;;
;; Every number is a binary32 value written as its exact decimal expansion,
;; so each implementation reads the same one whatever its rule for rounding a
;; literal. The series is evaluated by Clenshaw's recurrence, which multiplies,
;; adds and subtracts and does nothing else. Rounding the coefficients and the
;; centre and scale to binary32 moves the error from what the exchange
;; measures on the unrounded series, most near the steep end of the interval.
;; test/yang/postgraphics/wgpu/srgb_transfer_test.clj is the authority over
;; these tables as they ship: in exact integer arithmetic the error is
;; nowhere above 4.452e-6 for encode and 5.90e-7 for decode, 0.58 and 0.08
;; of 2^-17; the emitted text executed in binary32 on every input of each
;; interval, with or without a contracted multiply-add, stays within 4.98e-6
;; and 7.4e-7 of the curve.
;;
;; A module that calls srgb_encode, srgb_decode, linear_rgb or a :srgb-unorm
;; output_rgb carries srgb-functions once.

(def srgb-encode-centre "0.501565396785736083984375")

(def srgb-encode-scale "2.006281375885009765625")


(def srgb-encode-series
  ["0.65849721431732177734375"
   "0.4086759984493255615234375"
   "-0.094305522739887237548828125"
   "0.0413260050117969512939453125"
   "-0.022685982286930084228515625"
   "0.01400658302009105682373046875"
   "-0.0092967562377452850341796875"
   "0.0064806709997355937957763671875"
   "-0.00468028523027896881103515625"
   "0.00347155961208045482635498046875"
   "-0.002629287540912628173828125"
   "0.0020249783992767333984375"
   "-0.001581101678311824798583984375"
   "0.00124872825108468532562255859375"
   "-0.00099582248367369174957275390625"
   "0.000800757086835801601409912109375"
   "-0.0006485493504442274570465087890625"
   "0.0005285873194225132465362548828125"
   "-0.000433210632763803005218505859375"
   "0.00035679669235832989215850830078125"
   "-0.0002951584174297749996185302734375"
   "0.000245137256570160388946533203125"
   "-0.000204323427169583737850189208984375"
   "0.0001708594500087201595306396484375"
   "-0.000143300552736036479473114013671875"
   "0.0001205136650241911411285400390625"
   "-0.0001016035748762078583240509033203125"
   "0.0000858581624925136566162109375"
   "-0.0000727075021131895482540130615234375"
   "0.0000616928809904493391513824462890625"
   "-0.00005244319982011802494525909423828125"
   "0.00004465682650334201753139495849609375"
   "-0.00003808749534073285758495330810546875"
   "0.00003253335671615786850452423095703125"
   "-0.00002782834417303092777729034423828125"
   "0.000023835347747080959379673004150390625"
   "-0.0000204408061108551919460296630859375"
   "0.00001755038465489633381366729736328125"
   "-0.000015085492123034782707691192626953125"
   "0.0000129804875541594810783863067626953125"
   "-0.000011180411092936992645263671875"
   "0.0000096391377155669033527374267578125"
   "-0.0000083178774730185978114604949951171875"
   "0.0000071839385782368481159210205078125"
   "-0.00000620971923126489855349063873291015625"
   "0.00000537187179361353628337383270263671875"
   "-0.00000465061339127714745700359344482421875"
   "0.0000040291561163030564785003662109375"
   "-0.0000034932318158098496496677398681640625"
   "0.00000303069600704475305974483489990234375"
   "-0.000002631198867675266228616237640380859375"
   "0.0000022859094315208494663238525390625"
   "-0.000001987283894777647219598293304443359375"
   "0.000001728870984152308665215969085693359375"
   "-0.0000015051501804919098503887653350830078125"
   "0.000001311392452407744713127613067626953125"
   "-0.00000478725633001886308193206787109375"])


(def srgb-decode-centre "0.520224988460540771484375")

(def srgb-decode-scale "2.0843102931976318359375")


(def srgb-decode-series
  ["0.3679719269275665283203125"
   "0.490373790264129638671875"
   "0.134181916713714599609375"
   "0.007965748198330402374267578125"
   "-0.0005672362749464809894561767578125"
   "0.000089357359684072434902191162109375"
   "-0.000019497043467708863317966461181640625"
   "0.00000512779342898284085094928741455078125"
   "-0.0000017176877236124710179865360260009765625"])


(defn- chebyshev-wgsl
  "WGSL of a Chebyshev series on z in [-1, 1] by Clenshaw's recurrence, the
  loop written out. Clenshaw keeps every intermediate value near the size of
  the series itself, where Horner's rule over [-1, 1] would cancel."
  [name series]
  (let [n (dec (count series))
        _ (when (< n 2) (throw (ex-info "A Chebyshev series shorter than degree 2" {:name name})))]
    (str "fn " name "(z: vec3<f32>) -> vec3<f32> {\n"
         "    let w = 2.0 * z;\n"
         ;; b_k = c_k + w * b_(k+1) - b_(k+2), with b_(n+1) and b_(n+2) zero.
         (str/join (map (fn [k]
                          (let [step (cond
                                       (= k n) ")"
                                       (= k (dec n)) (str ") + w * b" (inc k))
                                       :else (str ") + w * b" (inc k) " - b" (+ k 2)))]
                            (str "    let b" k " = vec3<f32>(" (nth series k) step ";\n")))
                        (range n 0 -1)))
         "    return vec3<f32>(" (series 0) ") + z * b1 - b2;\n"
         "}\n")))


(def srgb-functions
  "The transfer functions every shader shares: the two polynomial hi branches
  and the two piecewise curves over them. Each curve maps [0, 1] onto [0, 1]
  and saturates outside it."
  (str (chebyshev-wgsl "srgb_encode_hi" srgb-encode-series)
       (chebyshev-wgsl "srgb_decode_hi" srgb-decode-series)
       "fn srgb_encode(rgb: vec3<f32>) -> vec3<f32> {\n"
       "    let c = clamp(rgb, vec3(0.0), vec3(1.0));\n"
       "    let z = (c - vec3<f32>(" srgb-encode-centre ")) * vec3<f32>(" srgb-encode-scale ");\n"
       "    return select(srgb_encode_hi(z), 12.92 * c, c <= vec3(0.0031308));\n"
       "}\n"
       "fn srgb_decode(rgb: vec3<f32>) -> vec3<f32> {\n"
       "    let c = clamp(rgb, vec3(0.0), vec3(1.0));\n"
       "    let z = (c - vec3<f32>(" srgb-decode-centre ")) * vec3<f32>(" srgb-decode-scale ");\n"
       "    return select(srgb_decode_hi(z), c / 12.92, c <= vec3(0.04045));\n"
       "}\n"))


(defn output-transfer
  "Emit the final transfer. :linear preserves HDR, :srgb-target uses the
   attachment's transfer, and :srgb-unorm encodes for a plain UNORM target.
   Apply an SDR tone map before this function when the source is HDR. The
   :srgb-unorm form calls srgb_encode: the module carries srgb-functions."
  [target]
  (str "fn output_rgb(rgb: vec3<f32>) -> vec3<f32> {\n"
       (case target
         :linear "    return rgb;\n"
         :srgb-target "    return clamp(rgb, vec3(0.0), vec3(1.0));\n"
         :srgb-unorm "    return srgb_encode(rgb);\n"
         (throw (ex-info "Unknown output transfer" {:target target})))
       "}\n"))


(def srgb-input
  "The decode a shader reads encoded sRGB through. It calls srgb_decode: the
  module carries srgb-functions."
  "fn linear_rgb(rgb: vec3<f32>) -> vec3<f32> {\n    return srgb_decode(rgb);\n}\n")


(def mesh-bindings
  "// Vertex stride 48 bytes. Locations 0/1/2/3 start at bytes 0/12/20/32.
struct Vertex {
    @location(0) position: vec3<f32>,
    @location(1) uv: vec2<f32>,
    @location(2) normal: vec3<f32>,
    @location(3) color: vec4<f32>,
}
// 192 bytes, column-major MVP, model and inverse model.
struct Matrices { mvp: mat4x4<f32>, model: mat4x4<f32>, inverse_model: mat4x4<f32>, }
@group(0) @binding(0) var<uniform> matrices: Matrices;
@group(1) @binding(1) var image_sampler: sampler;
")


(defn mesh-image
  "Use a linear/filterable texture (including a hardware-decoded sRGB view),
   encoded sRGB in a plain view, or a non-filtering depth debug source."
  [image]
  (let [[texture sample]
        (case image
          :linear ["texture_2d<f32>" "return textureSample(image, image_sampler, uv);"]
          :srgb-unorm ["texture_2d<f32>"
                       "let s = textureSample(image, image_sampler, uv); return vec4(linear_rgb(s.rgb), s.a);"]
          :depth ["texture_depth_2d"
                  "return vec4(textureSampleLevel(image, image_sampler, uv, 0), 0.0, 0.0, 1.0);"]
          (throw (ex-info "Unknown mesh image format" {:image image})))]
    (str "@group(1) @binding(0) var image: " texture ";\n"
         "fn sample_image(uv: vec2<f32>) -> vec4<f32> { " sample " }\n")))
