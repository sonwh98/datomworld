// Vertex stride 48 bytes. Locations 0/1/2/3 start at bytes 0/12/20/32.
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
fn linear_rgb(rgb: vec3<f32>) -> vec3<f32> {
    let hi = pow(max((rgb + 0.055) / 1.055, vec3(0.0)), vec3(2.4));
    return select(rgb / 12.92, hi, rgb > vec3(0.04045));
}
@group(1) @binding(0) var image: texture_2d<f32>;
fn sample_image(uv: vec2<f32>) -> vec4<f32> { let s = textureSample(image, image_sampler, uv); return vec4(linear_rgb(s.rgb), s.a); }
fn output_rgb(rgb: vec3<f32>) -> vec3<f32> {
    return rgb;
}
struct Fragment {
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
