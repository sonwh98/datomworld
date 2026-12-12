// Packed12F. Textures and vertex colours are sRGB.
struct Matrices { mvp: mat4x4<f32>, model: mat4x4<f32>, inverse_model: mat4x4<f32> };
@group(0) @binding(0) var<uniform> matrices: Matrices;
@group(1) @binding(0) var image: texture_2d<f32>;
@group(1) @binding(1) var image_sampler: sampler;
struct Vertex { @location(0) position: vec3<f32>, @location(1) uv: vec2<f32>, @location(2) normal: vec3<f32>, @location(3) color: vec4<f32> };
struct Fragment { @builtin(position) position: vec4<f32>, @location(0) uv: vec2<f32>, @location(3) color: vec4<f32> };
fn linear(c: vec3<f32>) -> vec3<f32> { return select(pow((c + vec3(0.055))/1.055, vec3(2.4)), c/12.92, c <= vec3(0.04045)); }
fn srgb(c: vec3<f32>) -> vec3<f32> { let v=clamp(c,vec3(0.0),vec3(1.0)); return select(1.055*pow(v,vec3(1.0/2.4))-vec3(0.055),12.92*v,v<=vec3(0.0031308)); }
@vertex fn vs_main(v: Vertex) -> Fragment {
 var f: Fragment;
 f.position=matrices.mvp*vec4(v.position,1.0);
 // OpenGL camera depth [-w,w] becomes WebGPU [0,w].
 f.position.z=(f.position.z+f.position.w)*0.5;
 f.uv=v.uv; f.color=v.color; return f;
}
@fragment fn fs_main(f: Fragment) -> @location(0) vec4<f32> {
 let texel=textureSample(image,image_sampler,f.uv);
 let result=linear(texel.rgb*f.color.rgb);
 return vec4(OUTPUT_COLOR,texel.a*f.color.a);
}
