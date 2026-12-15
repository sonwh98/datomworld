(ns yang.postgraphics.wgpu.shaders.source
  (:require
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


(defn output-transfer
  "Emit the final transfer. :linear preserves HDR, :srgb-target uses the
   attachment's transfer, and :srgb-unorm encodes for a plain UNORM target.
   Apply an SDR tone map before this function when the source is HDR."
  [target]
  (str "fn output_rgb(rgb: vec3<f32>) -> vec3<f32> {\n"
       (case target
         :linear "    return rgb;\n"
         :srgb-target "    return clamp(rgb, vec3(0.0), vec3(1.0));\n"
         :srgb-unorm (str "    let v = clamp(rgb, vec3(0.0), vec3(1.0));\n"
                          "    return select(12.92*v, 1.055*pow(v, vec3(1.0/2.4))-0.055, v > vec3(0.0031308));\n")
         (throw (ex-info "Unknown output transfer" {:target target})))
       "}\n"))


(def srgb-input
  "fn linear_rgb(rgb: vec3<f32>) -> vec3<f32> {
    let hi = pow(max((rgb + 0.055) / 1.055, vec3(0.0)), vec3(2.4));
    return select(rgb / 12.92, hi, rgb > vec3(0.04045));
}
")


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
