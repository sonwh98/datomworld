fn srgb_decode_hi(z: vec3<f32>) -> vec3<f32> {
    let w = 2.0 * z;
    let b8 = vec3<f32>(-0.0000017176877236124710179865360260009765625);
    let b7 = vec3<f32>(0.00000512779342898284085094928741455078125) + w * b8;
    let b6 = vec3<f32>(-0.000019497043467708863317966461181640625) + w * b7 - b8;
    let b5 = vec3<f32>(0.000089357359684072434902191162109375) + w * b6 - b7;
    let b4 = vec3<f32>(-0.0005672362749464809894561767578125) + w * b5 - b6;
    let b3 = vec3<f32>(0.007965748198330402374267578125) + w * b4 - b5;
    let b2 = vec3<f32>(0.134181916713714599609375) + w * b3 - b4;
    let b1 = vec3<f32>(0.490373790264129638671875) + w * b2 - b3;
    return vec3<f32>(0.3679719269275665283203125) + z * b1 - b2;
}
fn srgb_decode(rgb: vec3<f32>) -> vec3<f32> {
    let c = clamp(rgb, vec3(0.0), vec3(1.0));
    let z = (c - vec3<f32>(0.520224988460540771484375)) * vec3<f32>(2.0843102931976318359375);
    return select(srgb_decode_hi(z), c / 12.92, (c <= vec3(0.04045)));
}
fn linear_rgb(rgb: vec3<f32>) -> vec3<f32> {
    return srgb_decode(rgb);
}
struct Vertex {
    @location(0) position: vec3<f32>,
    @location(1) uv: vec2<f32>,
    @location(2) normal: vec3<f32>,
    @location(3) color: vec4<f32>,
}
struct Matrices {
    mvp: mat4x4<f32>,
    model: mat4x4<f32>,
    inverse_model: mat4x4<f32>,
}
@group(0) @binding(0) var<uniform> matrices: Matrices;
@group(1) @binding(1) var image_sampler: sampler;
@group(1) @binding(0) var image: texture_2d<f32>;
fn sample_image(uv: vec2<f32>) -> vec4<f32> {
    let s = textureSample(image, image_sampler, uv);
    return vec4(linear_rgb(s.rgb), s.a);
}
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
