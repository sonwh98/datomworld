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


(defn shader-for-cfg
  [{:keys [kind]}]
  (case kind
    0 FILL_2D
    1 IMAGE_2D
    (v/reject! :unsupported-op "No W3 shader for pipeline kind")))
