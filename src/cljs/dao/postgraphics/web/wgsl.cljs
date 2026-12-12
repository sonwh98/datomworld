(ns dao.postgraphics.web.wgsl
  "Browser WebGPU shader sources.  The 2D pipelines reuse the canonical W3
   sources verbatim (dao.postgraphics.wgsl FILL_2D / IMAGE_2D), so one WGSL
   text feeds the native terminal and the browser.  The mesh, depth-image
   and post kernels are browser authoring: the r4 §6.2 target-dependent output
   encoding and the v8 kernels, whose math matches dao.postgraphics.raster
   (select-cascade, sample-csm-pcf-2x2, ssao-r1-occlusion,
   ssao-bilateral-blur-r1, taa-resolve-pixel-r1).

   Sources are plain strings selected by dao.postgraphics.web.pipeline
   descriptors; dao.postgraphics.web.gpu owns the shader modules."
  (:require [clojure.string :as str]
            [dao.postgraphics.wgsl :as canonical]))


(def fill-2d
  "Canonical W3 solid-color pipeline (cfg kind 0)."
  canonical/FILL_2D)


(def image-2d
  "Canonical W3 textured pipeline (cfg kind 1): :draw/image and glyph atlas."
  canonical/IMAGE_2D)


(def instanced-2d
  "Canonical W3 instanced 2D pipeline (cfg kind 4): local-space instancing
   reading an aligned storage InstanceBuffer at @group(2)."
  canonical/INSTANCED_2D)


(def stencil-2d
  "Canonical W3 stencil-only geometry pipeline (cfg kind 16) with no color
   writes (writeMask 0) using Packed12F local/screen coordinates."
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

@vertex
fn vs_main(input : VSIn) -> @builtin(position) vec4<f32> {
  return u.mvp * vec4<f32>(input.position, 1.0);
}

@fragment
fn fs_stencil() -> @location(0) vec4<f32> {
  return vec4<f32>(0.0);
}")


(def depth-image-2d
  "A :depth render target sampled as a v4 depth source (r4 §5.1
   texture_sample_kind 1): texture_depth_2d with a non-filtering sampler,
   the sampled depth mapped to (d, 0, 0, 1) before the vertex colour."
  "struct Uniforms {
  mvp      : mat4x4<f32>,
  model    : mat4x4<f32>,
  modelInv : mat4x4<f32>,
};

@group(0) @binding(0) var<uniform> u    : Uniforms;
@group(1) @binding(0) var          tex  : texture_depth_2d;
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
  let depth = textureSampleLevel(tex, samp, input.uv, 0);
  let sampled = vec4<f32>(depth, 0.0, 0.0, 1.0) * input.color;
  return clamp(sampled, vec4<f32>(0.0), vec4<f32>(1.0));
}")


;; The browser uses fixed-size inline lighting uniforms. Its submit boundary
;; rejects light counts beyond that array and native kind-22 materials.
;; --- mesh, lines and flat triangles -----------------------------------------
;;
;; The uniform layout is packing/packed-vertex-uniforms ++
;; packing/packed-lighting-block: three matrices, then camera/material/lights.
;; The fragment reproduces raster/shade-mesh-fragment (Blinn-Phong in linear
;; space) so the WebGPU path lights like the software path.  Two r4 §6.2
;; properties hold:
;;
;; 1. dao.postgraphics v2/v5 matrices (math/build-camera) and worldToShadow
;;    already emit WebGPU [0, w] clip depth (NDC [0, 1]); vs_main writes
;;    u.mvp * vec4<f32>(input.position, 1.0) directly without remapping.
;; 2. Output encoding follows the target: sRGB transfer on 8-bit UNORM
;;    views (the canvas, :rgba8), linear values on float targets.
;;
;; The shadow variant adds group 2 (up to four cascade depth maps) and
;; group 3 (the view matrix and per-cascade world-to-shadow, split depth,
;; bias and map size).  Visibility from the fixed 2x2 PCF multiplies the
;; first directional light only (v5 §5.2), exactly as the reference
;; evaluators do.

(def ^:private mesh-declarations
  "struct Light {
     color : vec4<f32>,      // rgb, intensity (w)
     vec : vec4<f32>,        // direction|position (xyz), range (w)
     kind : vec4<f32>,       // 0 ambient, 1 directional, 2 point
   };

   struct Uniforms {
     mvp : mat4x4<f32>,
     model : mat4x4<f32>,
     modelInv : mat4x4<f32>,
     cameraPos : vec4<f32>,   // xyz, lightCount (w)
     material0 : vec4<f32>,   // specular rgb, shininess (w)
     material1 : vec4<f32>,   // emissive rgb (sRGB), lightingEnabled (w)
     lights : array<Light, 8>,
   };

   @group(0) @binding(0) var<uniform> u : Uniforms;
   @group(1) @binding(0) var tex : TEXTURE_TYPE;
   @group(1) @binding(1) var samp : sampler;

   struct VSIn {
     @location(0) position : vec3<f32>,
     @location(1) uv : vec2<f32>,
     @location(2) normal : vec3<f32>,
     @location(3) color : vec4<f32>,
   };

   struct VSOut {
     @builtin(position) position : vec4<f32>,
     @location(0) uv : vec2<f32>,
     @location(1) normal : vec3<f32>,
     @location(2) color : vec4<f32>,
     @location(3) worldPos : vec3<f32>,
   };

   fn srgbToLinear(c : vec3<f32>) -> vec3<f32> {
     let lo = c / 12.92;
     let hi = pow((c + vec3<f32>(0.055)) / 1.055, vec3<f32>(2.4));
     return select(hi, lo, c <= vec3<f32>(0.04045));
   }

   fn linearToSrgb(c : vec3<f32>) -> vec3<f32> {
     let lo = c * 12.92;
     let hi = 1.055 * pow(c, vec3<f32>(1.0 / 2.4)) - vec3<f32>(0.055);
     return select(hi, lo, c <= vec3<f32>(0.0031308));
   }

   @vertex
   fn vs_main(input : VSIn) -> VSOut {
     var out : VSOut;
     out.position = u.mvp * vec4<f32>(input.position, 1.0);
     out.worldPos = (u.model * vec4<f32>(input.position, 1.0)).xyz;
     let nm = transpose(mat3x3<f32>(u.modelInv[0].xyz,
                                     u.modelInv[1].xyz,
                                     u.modelInv[2].xyz));
     out.normal = normalize(nm * input.normal);
     out.uv = input.uv;
     out.color = input.color;
     return out;
   }")


;; Pending owner decision. Shadowed meshes currently submit through native only.
(def ^:private shadow-declarations
  "struct Cascade {
     worldToShadow : mat4x4<f32>,
     split : vec4<f32>,       // split-depth, bias, map width, map height
   };

   struct Shadows {
     view : mat4x4<f32>,
     count : vec4<f32>,       // cascade count (x)
     cascades : array<Cascade, 4>,
   };

   @group(2) @binding(0) var shadow0 : texture_depth_2d;
   @group(2) @binding(1) var shadow1 : texture_depth_2d;
   @group(2) @binding(2) var shadow2 : texture_depth_2d;
   @group(2) @binding(3) var shadow3 : texture_depth_2d;
   @group(3) @binding(0) var<uniform> shadows : Shadows;

   // The first cascade whose split-depth reaches the view depth wins;
   // fragments beyond the last bound clamp to the final cascade
   // (raster/select-cascade).  Splits are producer-authored; nothing is
   // fitted on the GPU.
   fn cascadeIndex(viewDepth : f32) -> i32 {
     let n = i32(shadows.count.x);
     var index = n - 1;
     for (var i = 0; i < n; i = i + 1) {
       if (viewDepth <= shadows.cascades[i].split.x) {
         index = i;
         break;
       }
     }
     return index;
   }

   // One clamped depth texel of cascade `index`, as a visibility bit
   // against `reference` (raster/sample-csm-pcf-2x2's `lit`).
   fn litTexel(index : i32, x : i32, y : i32, reference : f32) -> f32 {
     let zero = vec2<i32>(0);
     let p = vec2<i32>(x, y);
     switch (index) {
       case 0: {
         let last = vec2<i32>(textureDimensions(shadow0)) - vec2<i32>(1);
         let d = textureLoad(shadow0, clamp(p, zero, last), 0);
         return select(0.0, 1.0, reference <= d);
       }
       case 1: {
         let last = vec2<i32>(textureDimensions(shadow1)) - vec2<i32>(1);
         let d = textureLoad(shadow1, clamp(p, zero, last), 0);
         return select(0.0, 1.0, reference <= d);
       }
       case 2: {
         let last = vec2<i32>(textureDimensions(shadow2)) - vec2<i32>(1);
         let d = textureLoad(shadow2, clamp(p, zero, last), 0);
         return select(0.0, 1.0, reference <= d);
       }
       default: {
         let last = vec2<i32>(textureDimensions(shadow3)) - vec2<i32>(1);
         let d = textureLoad(shadow3, clamp(p, zero, last), 0);
         return select(0.0, 1.0, reference <= d);
       }
     }
   }

   // Fixed 2x2 PCF shadow visibility for one fragment.  Outside the light
   // frustum the fragment is lit (v5 §5.2).
   fn shadowVisibility(worldPos : vec3<f32>, viewDepth : f32) -> f32 {
     let index = cascadeIndex(viewDepth);
     let cascade = shadows.cascades[index];
     let clip = cascade.worldToShadow * vec4<f32>(worldPos, 1.0);
     if (clip.w <= 1.0e-6) {
       return 1.0;
     }
     let ndc = clip.xyz / clip.w;
     if (ndc.x < -1.0 || ndc.x > 1.0 || ndc.y < -1.0 || ndc.y > 1.0 ||
         ndc.z < 0.0 || ndc.z > 1.0) {
       return 1.0;
     }
     let uv = vec2<f32>(0.5 * (1.0 + ndc.x), 0.5 * (1.0 - ndc.y));
     let c = uv * cascade.split.zw - vec2<f32>(0.5, 0.5);
     let x0 = i32(floor(c.x));
     let y0 = i32(floor(c.y));
     let reference = ndc.z - cascade.split.y;
     let sum = litTexel(index, x0, y0, reference)
             + litTexel(index, x0 + 1, y0, reference)
             + litTexel(index, x0, y0 + 1, reference)
             + litTexel(index, x0 + 1, y0 + 1, reference);
     return sum * 0.25;
   }")


(def ^:private mesh-fragment
  "@fragment
   fn fs_main(input : VSOut) -> @location(0) vec4<f32> {
     let texColor = TEX_SAMPLE;
     let texResult = texColor * input.color;
     if (u.material1.w < 0.5) {
       return clamp(texResult, vec4<f32>(0.0), vec4<f32>(1.0));
     }
     var visibility : f32 = 1.0;
     SHADOW_VISIBILITY
     let Kd = srgbToLinear(texResult.rgb);
     let Ks = u.material0.rgb;
     let shininess = u.material0.w;
     let Ke = srgbToLinear(u.material1.rgb);
     let N = input.normal;
     let viewDir = normalize(u.cameraPos.xyz - input.worldPos);
     var amb = vec3<f32>(0.0);
     var dif = vec3<f32>(0.0);
     var spec = vec3<f32>(0.0);
     var firstDirectional = true;
     let count = i32(u.cameraPos.w);
     for (var i = 0; i < count; i = i + 1) {
       let L = u.lights[i];
       let lc = srgbToLinear(L.color.rgb);
       let intensity = L.color.w;
       let kind = L.kind.x;
       if (kind < 0.5) {
         amb = amb + lc * intensity;
       } else if (kind < 1.5) {
         // Cascaded shadow visibility applies to the first directional
         // light only (v5 §5.2).
         var mask : f32 = 1.0;
         if (firstDirectional) {
           firstDirectional = false;
           mask = visibility;
         }
         let Ldir = normalize(L.vec.xyz);
         let nl = max(0.0, dot(N, Ldir));
         let H = normalize(Ldir + viewDir);
         let nh = max(0.0, dot(N, H));
         let sp = pow(nh, shininess);
         dif = dif + lc * nl * intensity * mask;
         spec = spec + lc * sp * intensity * mask;
       } else {
         let toLight = L.vec.xyz - input.worldPos;
         let dist = length(toLight);
         let Ldir = normalize(toLight);
         let nl = max(0.0, dot(N, Ldir));
         let H = normalize(Ldir + viewDir);
         let nh = max(0.0, dot(N, H));
         let sp = pow(nh, shininess);
         let t = 1.0 - dist / L.vec.w;
         let atten = select(0.0, t * t, t > 0.0);
         dif = dif + lc * nl * intensity * atten;
         spec = spec + lc * sp * intensity * atten;
       }
     }
     let lit = Kd * amb + Kd * dif + Ks * spec + Ke;
     OUTPUT_COLOR
   }")


(defn mesh
  "Mesh / flat-triangle / line source for one target encoding, with optional
   cascaded-shadow and depth-source stages."
  ([encode shadow?] (mesh encode shadow? false))
  ([encode shadow? depth-source?]
   (str/replace
     (str mesh-declarations
          (when shadow? shadow-declarations)
          "\n"
          mesh-fragment)
     #"TEXTURE_TYPE|TEX_SAMPLE|SHADOW_VISIBILITY|OUTPUT_COLOR"
     (fn [token]
       (case token
         "TEXTURE_TYPE"
         (if depth-source? "texture_depth_2d" "texture_2d<f32>")
         "TEX_SAMPLE"
         (if depth-source?
           "vec4<f32>(textureSampleLevel(tex, samp, input.uv, 0), 0.0, 0.0, 1.0)"
           "textureSample(tex, samp, input.uv)")
         "SHADOW_VISIBILITY"
         (if shadow?
           "let viewDepth = -(shadows.view * vec4<f32>(input.worldPos, 1.0)).z;\n     visibility = shadowVisibility(input.worldPos, viewDepth);"
           "")
         "OUTPUT_COLOR"
         (if (= :srgb encode)
           "let outRgb = clamp(linearToSrgb(lit), vec3<f32>(0.0), vec3<f32>(1.0));\n     return vec4<f32>(outRgb, clamp(texResult.a, 0.0, 1.0));"
           "return vec4<f32>(lit, texResult.a);"))))))


;; --- post kernels (v5 §5.4 / v8 §4.2-4.3) ------------------------------------
;;
;; One fullscreen triangle in Packed12F form under the 192-byte matrix
;; block, one entry point per kernel.  Kernels read whole texels with
;; textureLoad, so no sampler or derivative is involved.
;;
;; Coordinates: lowered :draw/post vertices are y-up target pixels, the
;; framebuffer is y-down.  Every evaluator in dao.postgraphics.raster
;; addresses pixels in Cartesian y-up indices with centers on the integers,
;; so each kernel first maps the fragment to that space:
;;
;;   px = position.x - 0.5,  py = height - position.y - 0.5
;;
;; and reads Cartesian pixel (x, y) from texel row (height - 1 - y).
;;
;; Inputs bind in post-inputs order (dao.postgraphics.web.pipeline):
;;   ssao-r1                   depth0
;;   ssao-bilateral-blur-r1    in0 = color|ssao, depth0 = depth
;;   bloom-extract-r1          in0 = color
;;   blur5-x-r1 / blur5-y-r1   in0 = color
;;   tonemap-reinhard-r1       in0 = color
;;   tonemap-reinhard-bloom-r1 in0 = color, in1 = bloom
;;   taa-resolve-r1            in0 = color, in1 = velocity, in2 = history
;;
;; params: p0 = kernel scalars, p1 = destination extent in pixels (x, y),
;; m0 = inverse projection, m1 = projection (ssao-r1 only).

(def post
  "Post kernel sources (one module; the pipeline selects the entry point)."
  "struct Uniforms {
  mvp      : mat4x4<f32>,
  model    : mat4x4<f32>,
  modelInv : mat4x4<f32>,
};

struct Params {
  p0 : vec4<f32>,
  p1 : vec4<f32>,
  m0 : mat4x4<f32>,
  m1 : mat4x4<f32>,
};

@group(0) @binding(0) var<uniform> u : Uniforms;
@group(0) @binding(1) var<uniform> params : Params;

@group(1) @binding(0) var in0 : texture_2d<f32>;
@group(1) @binding(1) var in1 : texture_2d<f32>;
@group(1) @binding(2) var in2 : texture_2d<f32>;
@group(1) @binding(3) var depth0 : texture_depth_2d;

struct VSIn {
  @location(0) position : vec3<f32>,
};

@vertex
fn vs_post(input : VSIn) -> @builtin(position) vec4<f32> {
  return u.mvp * vec4<f32>(input.position, 1.0);
}

// Cartesian pixel (x, y) -> the y-down texel that stores it.
fn cartTexel(d : vec2<u32>, p : vec2<i32>) -> vec2<i32> {
  return vec2<i32>(p.x, i32(d.y) - 1 - p.y);
}

fn color0At(p : vec2<i32>) -> vec4<f32> {
  let d = textureDimensions(in0);
  let c = clamp(p, vec2<i32>(0), vec2<i32>(d) - vec2<i32>(1));
  return textureLoad(in0, cartTexel(d, c), 0);
}

fn color1At(p : vec2<i32>) -> vec4<f32> {
  let d = textureDimensions(in1);
  let c = clamp(p, vec2<i32>(0), vec2<i32>(d) - vec2<i32>(1));
  return textureLoad(in1, cartTexel(d, c), 0);
}

fn depthAt(p : vec2<i32>) -> f32 {
  let d = textureDimensions(depth0);
  let c = clamp(p, vec2<i32>(0), vec2<i32>(d) - vec2<i32>(1));
  return textureLoad(depth0, cartTexel(d, c), 0);
}

fn srgbTransfer(c : vec3<f32>) -> vec3<f32> {
  let lo = c * 12.92;
  let hi = 1.055 * pow(c, vec3<f32>(1.0 / 2.4)) - vec3<f32>(0.055);
  return select(hi, lo, c <= vec3<f32>(0.0031308));
}

// Fragment position -> the Cartesian integer pixel it covers.
// Fragment position -> the Cartesian integer pixel of the destination it
// covers.  params.p1.xy is the destination extent in pixels.
fn cartPixel(pos : vec4<f32>) -> vec2<i32> {
  return vec2<i32>(i32(floor(pos.x - 0.5)), i32(floor(params.p1.y - pos.y - 0.5)));
}

@fragment
fn fs_bloom_extract_r1(@builtin(position) pos : vec4<f32>) -> @location(0) vec4<f32> {
  let c = color0At(cartPixel(pos));
  let k = vec3<f32>(params.p0.x);
  return vec4<f32>(max(c.rgb - k, vec3<f32>(0.0)), c.a);
}

@fragment
fn fs_blur5_x_r1(@builtin(position) pos : vec4<f32>) -> @location(0) vec4<f32> {
  let p = cartPixel(pos);
  return blur5(p, vec2<i32>(1, 0));
}

@fragment
fn fs_blur5_y_r1(@builtin(position) pos : vec4<f32>) -> @location(0) vec4<f32> {
  let p = cartPixel(pos);
  return blur5(p, vec2<i32>(0, 1));
}

@fragment
fn fs_tonemap_reinhard_r1(@builtin(position) pos : vec4<f32>) -> @location(0) vec4<f32> {
  let c = color0At(cartPixel(pos));
  let x = max(vec3<f32>(0.0), params.p0.x * c.rgb);
  let y = x / (vec3<f32>(1.0) + x);
  return vec4<f32>(srgbTransfer(y), 1.0);
}

@fragment
fn fs_tonemap_reinhard_bloom_r1(@builtin(position) pos : vec4<f32>) -> @location(0) vec4<f32> {
  let p = cartPixel(pos);
  let c = color0At(p) + params.p0.y * color1At(p);
  let x = max(vec3<f32>(0.0), params.p0.x * c.rgb);
  let y = x / (vec3<f32>(1.0) + x);
  return vec4<f32>(srgbTransfer(y), 1.0);
}

@fragment
fn fs_ssao_r1(@builtin(position) pos : vec4<f32>) -> @location(0) vec4<f32> {
  let d = vec2<f32>(textureDimensions(depth0));
  // px, py are the fragment centre in Cartesian pixels (the evaluator's
  // continuous coordinates, whose texel index is floor(x + 0.5)).
  let px = pos.x - 0.5;
  let py = params.p1.y - pos.y - 0.5;
  let p4 = viewAt(px, py);
  if (p4.w < 0.5) {
    return vec4<f32>(0.0, 0.0, 0.0, 1.0);
  }
  let rx = clamp(i32(floor(px + 0.5)), 0, i32(d.x) - 1);
  let ry = clamp(i32(floor(py + 0.5)), 0, i32(d.y) - 1);
  let dx4 = viewAt(f32(rx + 1), py);
  let dy4 = viewAt(px, f32(ry + 1));
  if (dx4.w < 0.5 || dy4.w < 0.5) {
    return vec4<f32>(0.0, 0.0, 0.0, 1.0);
  }
  let p = p4.xyz;
  // The surface normal is the cross product of the screen-space neighbours'
  // unprojected offsets, oriented toward the camera
  // (raster/ssao-r1-occlusion's `orient-to-camera`).
  var n = normalize(cross(dx4.xyz - p, dy4.xyz - p));
  if (dot(n, p) > 0.0) {
    n = -n;
  }
  let helper = select(vec3<f32>(0.0, 1.0, 0.0), vec3<f32>(1.0, 0.0, 0.0), abs(n.x) < 0.9);
  let tangent = normalize(cross(helper, n));
  let bitangent = cross(n, tangent);
  let surfaceDepth = -p.z;
  var occluded : i32 = 0;
  for (var i = 0; i < 16; i = i + 1) {
    occluded = occluded + sampleOccluded(p, tangent, bitangent, n, surfaceDepth, i);
  }
  let ao = f32(occluded) / 16.0;
  return vec4<f32>(ao, ao, ao, 1.0);
}

@fragment
fn fs_ssao_bilateral_blur_r1(@builtin(position) pos : vec4<f32>) -> @location(0) vec4<f32> {
  let p = cartPixel(pos);
  let s2 = 2.0 * params.p0.x * params.p0.x;
  let d2 = 2.0 * params.p0.y * params.p0.y;
  let zc = depthAt(p);
  var weightSum = 0.0;
  var acc = 0.0;
  for (var j = -2; j <= 2; j = j + 1) {
    for (var i = -2; i <= 2; i = i + 1) {
      let fi = f32(i);
      let fj = f32(j);
      let dz = depthAt(p + vec2<i32>(i, j)) - zc;
      let weight = exp(-(fi * fi + fj * fj) / s2) * exp(-(dz * dz) / d2);
      weightSum = weightSum + weight;
      acc = acc + weight * color0At(p + vec2<i32>(i, j)).r;
    }
  }
  var result = color0At(p).r;
  if (weightSum != 0.0) {
    result = acc / weightSum;
  }
  return vec4<f32>(result, result, result, 1.0);
}

@fragment
fn fs_taa_resolve_r1(@builtin(position) pos : vec4<f32>) -> @location(0) vec4<f32> {
  let px = pos.x - 0.5;
  let py = params.p1.y - pos.y - 0.5;
  let p = vec2<i32>(i32(floor(px)), i32(floor(py)));
  let current = color0At(p);
  if (params.p0.y < 0.5) {
    // :taa/history :none is the producer's init case: write the current
    // color without reading history or velocity.
    return current;
  }
  let velocity = color1At(p).rg;
  let history = bilinearHistory(px - velocity.x, py - velocity.y);
  var lo = current;
  var hi = current;
  for (var j = -1; j <= 1; j = j + 1) {
    for (var i = -1; i <= 1; i = i + 1) {
      let c = color0At(p + vec2<i32>(i, j));
      lo = min(lo, c);
      hi = max(hi, c);
    }
  }
  let clamped = clamp(history, lo, hi);
  return clamped + params.p0.x * (current - clamped);
}

// Fixed 5-tap blur at integer texel offsets [-2 -1 0 1 2], weights
// [1 4 6 4 1]/16, clamped at the edges (v5 §5.4).
fn blur5(p : vec2<i32>, direction : vec2<i32>) -> vec4<f32> {
  return (color0At(p - 2 * direction) + 4.0 * color0At(p - direction)
          + 6.0 * color0At(p) + 4.0 * color0At(p + direction)
          + color0At(p + 2 * direction)) * 0.0625;
}

// Bilinear history sample at continuous Cartesian pixels, texel centres on
// the integers, clamped (raster/bilinear-color).
fn bilinearHistory(x : f32, y : f32) -> vec4<f32> {
  let d = textureDimensions(in2);
  let last = vec2<i32>(d) - vec2<i32>(1);
  let x0 = i32(floor(x));
  let y0 = i32(floor(y));
  let fx = x - f32(x0);
  let fy = y - f32(y0);
  let xs = vec2<i32>(clamp(x0, 0, last.x), clamp(x0 + 1, 0, last.x));
  let ys = vec2<i32>(clamp(y0, 0, last.y), clamp(y0 + 1, 0, last.y));
  let c00 = textureLoad(in2, cartTexel(d, vec2<i32>(xs.x, ys.x)), 0);
  let c10 = textureLoad(in2, cartTexel(d, vec2<i32>(xs.y, ys.x)), 0);
  let c01 = textureLoad(in2, cartTexel(d, vec2<i32>(xs.x, ys.y)), 0);
  let c11 = textureLoad(in2, cartTexel(d, vec2<i32>(xs.y, ys.y)), 0);
  let w00 = (1.0 - fx) * (1.0 - fy);
  let w10 = fx * (1.0 - fy);
  let w01 = (1.0 - fx) * fy;
  let w11 = fx * fy;
  return w00 * c00 + w10 * c10 + w01 * c01 + w11 * c11;
}

// Unproject Cartesian continuous pixel (x, y) and the depth stored at its
// nearest texel to view space through the inverse projection.
fn viewAt(x : f32, y : f32) -> vec4<f32> {
  let d = vec2<f32>(textureDimensions(depth0));
  let rx = clamp(i32(floor(x + 0.5)), 0, i32(d.x) - 1);
  let ry = clamp(i32(floor(y + 0.5)), 0, i32(d.y) - 1);
  let z = textureLoad(depth0, cartTexel(textureDimensions(depth0), vec2<i32>(rx, ry)), 0);
  let c = params.m0 * vec4<f32>((x + 0.5) * 2.0 / d.x - 1.0,
                                1.0 - (y + 0.5) * 2.0 / d.y, z, 1.0);
  if (c.w <= 1.0e-6) {
    return vec4<f32>(0.0);
  }
  return vec4<f32>(c.xyz / c.w, 1.0);
}

// Fixed revisioned hemisphere-kernel direction i in [0, 16): stratified
// spiral, height (i+0.5)/16, azimuth from the bit-reversed sequence
// (raster/ssao-kernel-direction-r1).  No host randomness.
fn kernelDirection(i : i32) -> vec3<f32> {
  let z = (f32(i) + 0.5) / 16.0;
  let r = sqrt(max(0.0, 1.0 - z * z));
  let phi = 6.283185307179586 * radicalInverse2(u32(i) + 1u);
  return vec3<f32>(r * cos(phi), r * sin(phi), z);
}

// Van der Corput radical inverse in base 2 by integer digit arithmetic
// (raster/radical-inverse), so the kernel is stable on every device.
fn radicalInverse2(n_in : u32) -> f32 {
  var n = n_in;
  var weight = 0.5;
  var acc = 0.0;
  while (n != 0u) {
    acc = acc + f32(n % 2u) * weight;
    n = n / 2u;
    weight = weight * 0.5;
  }
  return acc;
}

// One hemisphere sample of :ssao-r1 as an occlusion bit
// (raster/ssao-r1-occlusion's `occluded?`).
fn sampleOccluded(p : vec3<f32>, tangent : vec3<f32>, bitangent : vec3<f32>,
                  normal : vec3<f32>, surfaceDepth : f32, i : i32) -> i32 {
  let k = kernelDirection(i);
  let sp = p + params.p0.x * (tangent * k.x + bitangent * k.y + normal * k.z);
  let c = params.m1 * vec4<f32>(sp, 1.0);
  if (abs(c.w) <= 1.0e-6) {
    return 0;
  }
  let d = vec2<f32>(textureDimensions(depth0));
  let sx = (1.0 + c.x / c.w) * 0.5 * d.x - 0.5;
  let sy = (1.0 - c.y / c.w) * 0.5 * d.y - 0.5;
  let sz = c.z / c.w;
  if (sx < -0.5 || sx > d.x - 0.5 || sy < -0.5 || sy > d.y - 0.5 ||
      sz < 0.0 || sz > 1.0) {
    return 0;
  }
  let hit = viewAt(sx, sy);
  if (hit.w < 0.5) {
    return 0;
  }
  let hitDepth = -hit.z;
  let sampleDepth = -sp.z;
  if (abs(surfaceDepth - hitDepth) < params.p0.x &&
      hitDepth + params.p0.y < sampleDepth) {
    return 1;
  }
  return 0;
}")


(def glyph-2d
  "Phase 4 MSDF / alpha glyph pipeline (cfg kind 12 equivalent) matching
   native ui.wgsl Parameters + fs_glyph semantics over straight-alpha source-over."
  "struct Parameters {
  transform  : mat4x4<f32>,
  rect       : vec4<f32>,
  radii      : vec4<f32>,
  fill       : vec4<f32>,
  stroke     : vec4<f32>,
  effects    : vec4<f32>,
  shadow     : vec4<f32>,
  clip_rect  : vec4<f32>,
  clip_radii : vec4<f32>,
};

@group(0) @binding(0) var<uniform> p : Parameters;
@group(1) @binding(0) var atlas : texture_2d<f32>;
@group(1) @binding(1) var atlas_sampler : sampler;

struct VSIn {
  @location(0) position : vec3<f32>,
  @location(1) uv       : vec2<f32>,
  @location(2) normal   : vec3<f32>,
  @location(3) color    : vec4<f32>,
};

struct Fragment {
  @builtin(position) position : vec4<f32>,
  @location(0) uv    : vec2<f32>,
  @location(1) local : vec2<f32>,
  @location(2) color : vec4<f32>,
};

@vertex
fn vs_main(v : VSIn) -> Fragment {
  return Fragment(p.transform * vec4<f32>(v.position, 1.0), v.uv, v.position.xy, v.color);
}

@fragment
fn fs_glyph(f : Fragment) -> @location(0) vec4<f32> {
  let texel = textureSample(atlas, atlas_sampler, f.uv);
  let median = max(min(texel.r, texel.g), min(max(texel.r, texel.g), texel.b));
  let unit_range = p.effects.y / vec2<f32>(textureDimensions(atlas));
  let pixel_range = max(0.5 * dot(unit_range, 1.0 / max(fwidth(f.uv), vec2<f32>(0.000001))), 1.0);
  let sd = (median - 0.5) * pixel_range;
  let fill_a = clamp(sd + 0.5, 0.0, 1.0);
  if (p.effects.x >= 1.5) {
    return texel * f.color;
  }
  if (p.effects.x < 0.5) {
    return vec4<f32>(f.color.rgb, f.color.a * texel.a);
  }
  if (p.effects.w <= 0.0 || p.stroke.a <= 0.0) {
    return vec4<f32>(f.color.rgb, f.color.a * fill_a);
  }
  let halo_cov = clamp(sd + p.effects.w + 0.5, 0.0, 1.0);
  let eff_fill_a = f.color.a * fill_a;
  let eff_halo_a = p.stroke.a * halo_cov;
  let out_pm = f.color.rgb * eff_fill_a + p.stroke.rgb * eff_halo_a * (1.0 - eff_fill_a);
  let out_a = eff_fill_a + eff_halo_a * (1.0 - eff_fill_a);
  let out_rgb = select(vec3<f32>(0.0), out_pm / out_a, out_a > 0.000001);
  return vec4<f32>(out_rgb, out_a);
}")


(defn source
  "WGSL text for a pipeline descriptor's :module key."
  [module]
  (cond
    (keyword? module)
    (case module
      :fill-2d fill-2d
      :image-2d image-2d
      :glyph-2d glyph-2d
      :image-depth-2d depth-image-2d
      :instanced-2d instanced-2d
      :stencil-2d stencil-2d
      :post post
      (throw (ex-info "Unknown shader module" {:module module})))

    (and (vector? module) (= :mesh (first module)))
    (mesh (nth module 1) (nth module 2) (boolean (nth module 3 false)))

    :else (throw (ex-info "Unknown shader module" {:module module}))))
