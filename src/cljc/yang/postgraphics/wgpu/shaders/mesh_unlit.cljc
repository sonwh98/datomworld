(ns yang.postgraphics.wgpu.shaders.mesh-unlit
  (:require
    [yang.postgraphics.wgpu.shaders.source :as source]))


(defn emit
  "Unlit mesh and depth-image visualization. Shares the mesh matrix,
   vertex and texture bindings and omits the lighting storage binding."
  [{:keys [target image] :or {target :linear image :linear}}]
  (str source/mesh-bindings source/srgb-functions source/srgb-input (source/mesh-image image)
       (source/output-transfer target)
       "struct Fragment {
    @builtin(position) position: vec4<f32>,
    @location(0) uv: vec2<f32>,
    @location(3) color: vec4<f32>,
}
@vertex fn vs_main(v: Vertex) -> Fragment {
    return Fragment(matrices.mvp * vec4(v.position, 1.0), v.uv, v.color);
}
@fragment fn fs_main(f: Fragment) -> @location(0) vec4<f32> {
    let texel = sample_image(f.uv);
    return vec4(output_rgb(texel.rgb * linear_rgb(f.color.rgb)), texel.a * f.color.a);
}
"))
