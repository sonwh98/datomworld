(ns yang.postgraphics.wgpu.shaders.mesh
  (:require
    [yang.postgraphics.wgpu.shaders.source :as source]))


(defn emit
  "Lit mesh. Vertex, light and emissive RGB are authored sRGB, specular RGB
   is linear. Decode texel and vertex RGB independently before multiplying.
   Frozen raster/shade-mesh-fragment instead decodes their encoded product.
   A 1e-6 floor on N dot H defines the zero-shininess pow(0,0) limit.
   Result uses straight alpha. Lighting storage starts with three
   16-byte vectors followed by 48-byte light records. Transform with a
   WebGPU projection and pair it with its depth compare/clear convention."
  [{:keys [target image] :or {target :linear image :linear}}]
  (str source/mesh-bindings source/srgb-functions source/srgb-input (source/mesh-image image)
       (source/output-transfer target)
       "struct Light { color: vec4<f32>, vector: vec4<f32>, kind: vec4<f32>, }
struct Lighting {
    camera_count: vec4<f32>,
    specular: vec4<f32>,
    emissive_enabled: vec4<f32>,
    lights: array<Light>,
}
@group(2) @binding(0) var<storage, read> lighting: Lighting;
struct Fragment {
    @builtin(position) position: vec4<f32>,
    @location(0) uv: vec2<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) world: vec3<f32>,
    @location(3) color: vec4<f32>,
}
fn unit(v: vec3<f32>) -> vec3<f32> { return v / max(length(v), 1e-6); }
@vertex fn vs_main(v: Vertex) -> Fragment {
    let local = vec4(v.position, 1.0);
    return Fragment(matrices.mvp * local, v.uv,
                    (transpose(matrices.inverse_model) * vec4(v.normal, 0.0)).xyz,
                    (matrices.model * local).xyz, v.color);
}
@fragment fn fs_main(f: Fragment) -> @location(0) vec4<f32> {
    let texel = sample_image(f.uv);
    let base = texel.rgb * linear_rgb(f.color.rgb);
    let alpha = texel.a * f.color.a;
    if lighting.emissive_enabled.w <= 0.5 { return vec4(output_rgb(base), alpha); }
    let n = unit(f.normal);
    let view = unit(lighting.camera_count.xyz - f.world);
    var diffuse = vec3(0.0);
    var specular = vec3(0.0);
    let count = u32(clamp(lighting.camera_count.w, 0.0, f32(arrayLength(&lighting.lights))));
    for (var i = 0u; i < count; i++) {
        let light = lighting.lights[i];
        let energy = linear_rgb(light.color.rgb) * light.color.w;
        if light.kind.x < 0.5 {
            diffuse += energy;
            continue;
        }
        var direction = unit(light.vector.xyz);
        var attenuation = 1.0;
        if light.kind.x > 1.5 {
            let delta = light.vector.xyz - f.world;
            direction = unit(delta);
            let falloff = max(0.0, 1.0 - length(delta) / max(light.vector.w, 1e-6));
            attenuation = falloff * falloff;
        }
        diffuse += energy * max(dot(n, direction), 0.0) * attenuation;
        let nh = max(dot(n, unit(direction + view)), 1e-6);
        specular += energy * pow(nh, lighting.specular.w) * attenuation;
    }
    let result = base * diffuse + lighting.specular.rgb * specular + linear_rgb(lighting.emissive_enabled.rgb);
    return vec4(output_rgb(result), alpha);
}
"))
