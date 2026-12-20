(ns yang.postgraphics.wgpu.shaders.media
  (:require [dao.nao.wgpu.command :as command]
            [yang.postgraphics.wgpu.shaders.source :as source]))


(def ^:private ranges
  {:nv12 {:limited [16 219 128 224] :full [0 255 128 255]}
   :p010 {:limited [64 876 512 896] :full [0 1023 512 1023]}})


(def ^:private siting
  {:center "vec2(0.5, 0.5)" :left "vec2(0.0, 0.5)" :top-left "vec2(0.0, 0.0)"})


(defn bindings
  "Binding declarations for an SDR converter. Bindings 0/1 are luma/chroma,
   optional binding 2 is a straight-alpha plane, and compute writes binding 3."
  [storage stage alpha?]
  (let [sample (get-in command/plane-formats [storage :sample])
        texture (fn [slot] [[0 slot] :texture #{stage} {:sample sample :dim :2d}])]
    (cond-> [(texture 0) (texture 1)]
      alpha? (conj (texture 2))
      (= stage :compute)
      (conj [[0 3] :storage-texture #{:compute}
             {:access :write-only :format :rgba8unorm :dim :2d}]))))


(defn- plane-loads
  [sample alpha?]
  (let [uint? (= sample :uint)
        scalar (if uint? "u32" "f32")
        y (if uint? "f32(textureLoad(luma, p, 0).r >> 6u)" "textureLoad(luma, p, 0).r * 255.0")
        a (if uint? "f32(textureLoad(alpha, p, 0).r >> 6u) / 1023.0"
              "textureLoad(alpha, p, 0).r")
        chroma-width (if uint? "textureDimensions(chroma).x / 2u" "textureDimensions(chroma).x")
        uv (if uint?
             "let cb = textureLoad(chroma, vec2(2 * p.x, p.y), 0).r;
    let cr = textureLoad(chroma, vec2(2 * p.x + 1, p.y), 0).r;
    return vec2<f32>(vec2(cb, cr) >> vec2(6u));"
             "return textureLoad(chroma, p, 0).rg * 255.0;")]
    (str "@group(0) @binding(0) var luma: texture_2d<" scalar ">;\n"
         "@group(0) @binding(1) var chroma: texture_2d<" scalar ">;\n"
         (when alpha? (str "@group(0) @binding(2) var alpha: texture_2d<" scalar ">;\n"))
         "fn y_code(p: vec2<i32>) -> f32 { return " y "; }\n"
         "fn alpha_at(p: vec2<i32>) -> f32 { return " (if alpha? a "1.0") "; }\n"
         "fn uv_at(q: vec2<i32>) -> vec2<f32> {
    let size = vec2<i32>(vec2(" chroma-width ", textureDimensions(chroma).y));
    let p = clamp(q, vec2(0), size - vec2(1));
    " uv "
}\n")))


(defn sdr-wgsl
  "Full-size BT.709 SDR plane conversion, with fragment and compute entry points.
   The destination is a plain rgba8unorm texture containing sRGB-encoded RGB.
   Straight coverage, when supplied, is premultiplied in linear light."
  [storage {:keys [matrix primaries transfer chroma-siting alpha] video-range :range}]
  (let [[yo ys co cs :as codes] (get-in ranges [storage video-range])
        offset (siting chroma-siting)
        sample (get-in command/plane-formats [storage :sample])
        alpha? (= alpha :straight)]
    (when-not (and codes offset (= :bt709 matrix primaries) (= :sdr transfer)
                   (#{:opaque :straight} alpha))
      (throw (ex-info "Unsupported SDR plane conversion descriptor"
                      {:storage storage :matrix matrix :primaries primaries :transfer transfer
                       :range video-range :chroma-siting chroma-siting :alpha alpha})))
    (str (plane-loads sample alpha?)
         (when alpha? (str source/srgb-functions source/srgb-input (source/output-transfer :srgb-unorm)))
         "fn convert(p: vec2<i32>) -> vec4<f32> {
    let uv = (vec2<f32>(p) - " offset ") * 0.5;
    let origin = vec2<i32>(floor(uv));
    let fraction = fract(uv);
    let top = mix(uv_at(origin), uv_at(origin + vec2(1, 0)), fraction.x);
    let bottom = mix(uv_at(origin + vec2(0, 1)), uv_at(origin + vec2(1, 1)), fraction.x);
    let cbcr = (mix(top, bottom, fraction.y) - vec2(" co ".0)) / " cs ".0;
    let y = (y_code(p) - " yo ".0) / " ys ".0;
    let cb = cbcr.x;
    let cr = cbcr.y;
    let rgb = vec3(y + 1.574721988 * cr,
                   y - 0.187314090 * cb - 0.468207471 * cr,
                   y + 1.855615369 * cb);
    let a = alpha_at(p);
    // The opaque path clamps without an explicit transfer because :sdr is
    // sRGB (IEC 61966-2-1) in the fixture schema: the matrix output is
    // already display-encoded, so decode->encode round-trips to identity.
    // The alpha path must do the full linear-light round-trip because
    // premultiplication only composites correctly in linear light. Do not
    // give :sdr the literal ITU-R BT.709 OETF meaning here without also
    // fixing the oracle.
    return vec4(" (if alpha? "output_rgb(linear_rgb(rgb) * a)"
                      "clamp(rgb, vec3(0.0), vec3(1.0))") ", a);
}

@vertex fn fullscreen(@builtin(vertex_index) index: u32) -> @builtin(position) vec4<f32> {
    let x = f32((index << 1u) & 2u);
    let y = f32(index & 2u);
    return vec4(x * 2.0 - 1.0, 1.0 - y * 2.0, 0.0, 1.0);
}

@fragment fn fragment_main(@builtin(position) p: vec4<f32>) -> @location(0) vec4<f32> {
    return convert(vec2<i32>(p.xy));
}

@group(0) @binding(3) var output_image: texture_storage_2d<rgba8unorm, write>;

@compute @workgroup_size(8, 8)
fn compute_main(@builtin(global_invocation_id) id: vec3<u32>) {
    if all(id.xy < textureDimensions(output_image)) && all(id.xy < textureDimensions(luma)) {
        textureStore(output_image, vec2<i32>(id.xy), convert(vec2<i32>(id.xy)));
    }
}
")))
