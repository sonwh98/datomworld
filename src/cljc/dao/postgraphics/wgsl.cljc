(ns dao.postgraphics.wgsl
  "Canonical W3 Packed12F shaders; r5 §§5.1–5.2. The native effect
   interpreter selects these without changing the 16-byte cfg wire record."
  (:require [dao.postgraphics.validation :as v]))


(def FILL_2D
  "struct Uniforms {
  mvp      : mat4x4<f32>,
  model    : mat4x4<f32>,
  modelInv : mat4x4<f32>,
};

@group(0) @binding(0) var<uniform> u : Uniforms;

struct VSIn {
  @location(0) position : vec3<f32>,
  @location(1) uv       : vec2<f32>,
  @location(2) normal   : vec3<f32>,
  @location(3) color    : vec4<f32>,
};

struct VSOut {
  @builtin(position) position : vec4<f32>,
  @location(0) color : vec4<f32>,
};

@vertex
fn vs_main(input : VSIn) -> VSOut {
  var out : VSOut;
  out.position = u.mvp * vec4<f32>(input.position, 1.0);
  out.color = input.color;
  return out;
}

@fragment
fn fs_main(input : VSOut) -> @location(0) vec4<f32> {
  return clamp(input.color, vec4<f32>(0.0), vec4<f32>(1.0));
}")


(def IMAGE_2D
  "struct Uniforms {
  mvp      : mat4x4<f32>,
  model    : mat4x4<f32>,
  modelInv : mat4x4<f32>,
};

@group(0) @binding(0) var<uniform> u    : Uniforms;
@group(1) @binding(0) var          tex  : texture_2d<f32>;
@group(1) @binding(1) var          samp : sampler;

struct VSIn {
  @location(0) position : vec3<f32>,
  @location(1) uv       : vec2<f32>,
  @location(2) normal   : vec3<f32>,
  @location(3) color    : vec4<f32>,
};

struct VSOut {
  @builtin(position) position : vec4<f32>,
  @location(0) uv    : vec2<f32>,
  @location(1) color : vec4<f32>,
};

@vertex
fn vs_main(input : VSIn) -> VSOut {
  var out : VSOut;
  out.position = u.mvp * vec4<f32>(input.position, 1.0);
  out.uv = input.uv;
  out.color = input.color;
  return out;
}

@fragment
fn fs_main(input : VSOut) -> @location(0) vec4<f32> {
  let texColor = textureSample(tex, samp, input.uv);
  return clamp(texColor * input.color, vec4<f32>(0.0), vec4<f32>(1.0));
}")


(def INSTANCED_2D
  "struct Uniforms {
  mvp      : mat4x4<f32>,
  model    : mat4x4<f32>,
  modelInv : mat4x4<f32>,
};

struct InstanceHeader {
  count     : vec4<u32>,
  reserved0 : vec4<f32>,
  reserved1 : vec4<f32>,
};

struct Instance2D {
  pos_scale   : vec4<f32>,
  uv_rect     : vec4<f32>,
  rotation    : f32,
  color_rgba8 : u32,
  pad0        : u32,
  pad1        : u32,
};

struct InstanceBuffer {
  header  : InstanceHeader,
  entries : array<Instance2D>,
};

@group(0) @binding(0) var<uniform> u    : Uniforms;
@group(1) @binding(0) var          tex  : texture_2d<f32>;
@group(1) @binding(1) var          samp : sampler;
@group(2) @binding(0) var<storage, read> inst : InstanceBuffer;

struct VSIn {
  @location(0) position : vec3<f32>,
  @location(1) uv       : vec2<f32>,
  @location(2) normal   : vec3<f32>,
  @location(3) color    : vec4<f32>,
};

struct VSOut {
  @builtin(position) position : vec4<f32>,
  @location(0) uv    : vec2<f32>,
  @location(1) color : vec4<f32>,
};

@vertex
fn vs_main(input : VSIn, @builtin(instance_index) iid : u32) -> VSOut {
  var out : VSOut;
  if (iid >= inst.header.count.x) {
    out.position = vec4<f32>(0.0, 0.0, 2.0, 1.0);
    out.uv = vec2<f32>(0.0);
    out.color = vec4<f32>(0.0);
    return out;
  }
  let item = inst.entries[iid];
  let scaled = input.position.xy * item.pos_scale.zw;
  let c = cos(item.rotation);
  let s = sin(item.rotation);
  let rotated = vec2<f32>(scaled.x * c - scaled.y * s,
                          scaled.x * s + scaled.y * c);
  let world_xy = rotated + item.pos_scale.xy;
  out.position = u.mvp * vec4<f32>(world_xy, input.position.z, 1.0);
  out.uv = item.uv_rect.xy + input.uv * item.uv_rect.zw;
  out.color = input.color * unpack4x8unorm(item.color_rgba8);
  return out;
}

@fragment
fn fs_main(input : VSOut) -> @location(0) vec4<f32> {
  let texColor = textureSample(tex, samp, input.uv);
  return clamp(texColor * input.color, vec4<f32>(0.0), vec4<f32>(1.0));
}")


(defn shader-for-cfg
  [{:keys [kind]}]
  (cond
    (= kind 0) FILL_2D
    (= kind 1) IMAGE_2D
    (#{2 3} kind) ""
    (= kind 4) INSTANCED_2D
    (<= 12 kind 23) ""
    :else (v/reject! :unsupported-op "No W3 shader for pipeline kind")))
