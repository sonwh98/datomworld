// Packed12F and r4 §5.3. Textures, vertex colours, lights and emissive color are sRGB. Specular color is linear.
struct Matrices { mvp: mat4x4<f32>, model: mat4x4<f32>, inverse_model: mat4x4<f32> };
struct Light { color: vec4<f32>, vector: vec4<f32>, kind: vec4<f32> };
struct Lighting { camera_count: vec4<f32>, specular: vec4<f32>, emissive_enabled: vec4<f32>, lights: array<Light> };
@group(0) @binding(0) var<uniform> matrices: Matrices;
@group(1) @binding(0) var image: texture_2d<f32>;
@group(1) @binding(1) var image_sampler: sampler;
@group(2) @binding(0) var<storage, read> lighting: Lighting;
struct Vertex { @location(0) position: vec3<f32>, @location(1) uv: vec2<f32>, @location(2) normal: vec3<f32>, @location(3) color: vec4<f32> };
struct Fragment { @builtin(position) position: vec4<f32>, @location(0) uv: vec2<f32>, @location(1) normal: vec3<f32>, @location(2) world: vec3<f32>, @location(3) color: vec4<f32> };
fn linear(c: vec3<f32>) -> vec3<f32> { return select(pow((c + vec3(0.055))/1.055, vec3(2.4)), c/12.92, c <= vec3(0.04045)); }
fn srgb(c: vec3<f32>) -> vec3<f32> { let v=clamp(c,vec3(0.0),vec3(1.0)); return select(1.055*pow(v,vec3(1.0/2.4))-vec3(0.055),12.92*v,v<=vec3(0.0031308)); }
fn unit(v: vec3<f32>) -> vec3<f32> { return v / max(length(v), 0.000001); }
@vertex fn vs_main(v: Vertex) -> Fragment {
 var f: Fragment;
 f.position=matrices.mvp*vec4(v.position,1.0);
 // OpenGL camera depth [-w,w] becomes WebGPU [0,w].
 f.position.z=(f.position.z+f.position.w)*0.5;
 f.world=(matrices.model*vec4(v.position,1.0)).xyz;
 f.normal=(transpose(matrices.inverse_model)*vec4(v.normal,0.0)).xyz;
 f.uv=v.uv; f.color=v.color; return f;
}
@fragment fn fs_main(f: Fragment) -> @location(0) vec4<f32> {
 let texel=textureSample(image,image_sampler,f.uv);
 let base=linear(texel.rgb*f.color.rgb);
 var result=base;
 if (MESH_LIT && lighting.emissive_enabled.w>0.5) {
  let n=unit(f.normal); let view=unit(lighting.camera_count.xyz-f.world);
  var diffuse=vec3(0.0); var specular=vec3(0.0);
  for(var i=0u; i<u32(lighting.camera_count.w); i=i+1u) {
   let light=lighting.lights[i]; let energy=linear(light.color.rgb)*light.color.w;
   if(light.kind.x<0.5) { diffuse+=energy; }
   else {
    var direction=unit(light.vector.xyz); var attenuation=1.0;
    if(light.kind.x>1.5) {
     let delta=light.vector.xyz-f.world; direction=unit(delta);
     let falloff=max(0.0,1.0-length(delta)/max(light.vector.w,0.000001)); attenuation=falloff*falloff;
    }
    diffuse+=energy*max(dot(n,direction),0.0)*attenuation;
    specular+=energy*pow(max(dot(n,unit(direction+view)),0.0),lighting.specular.w)*attenuation;
   }
  }
  result=base*diffuse+lighting.specular.rgb*specular+linear(lighting.emissive_enabled.rgb);
 }
 return vec4(OUTPUT_COLOR,texel.a*f.color.a);
}
