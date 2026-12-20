(ns yang.postgraphics.wgpu.shaders.post
  (:require
    [yang.postgraphics.wgpu.shaders.depth :as depth]
    [yang.postgraphics.wgpu.shaders.source :as source]))


(defn emit
  "Fullscreen triangle at z = 0. Disable depth testing and writes in both
   conventions. No vertex buffer. Group 0 is a 144-byte
   uniform (inverse projection, matching projection, options). Group 1
   is current, camera depth, history/bloom, velocity (UV units, y down).
   SSAO options are view radius, view bias, strength; fs_ssao outputs
   visibility and fs_ssao_r1 outputs occlusion using its 16-tap kernel
   (radius and bias only). Bilateral sigmas are
   in current-color pixels and view units; fs_bilateral takes only the depth sigma.
   TAA options are current weight and UV jitter (or history flag for r1).
   Tone map options are exposure and bloom weight. Output transfer
   applies only to tone map entry points, with linear intermediates."
  [{:keys [target depth-mode] :or {target :linear depth-mode :standard}}]
  (let [clear (:clear (depth/convention depth-mode))]
    (str (when (= :srgb-unorm target) source/srgb-functions)
         (source/output-transfer target)
         "const DEPTH_CLEAR = " (if (zero? clear) "0.0" "1.0") ";\n"
         "// Fullscreen passes. All source coordinates are explicit and texture loads clamp at edges.
struct Parameters {
    inverse_projection: mat4x4<f32>,
    projection: mat4x4<f32>,
    options: vec4<f32>,
}
@group(0) @binding(0) var<uniform> p: Parameters;
@group(1) @binding(0) var current: texture_2d<f32>;
@group(1) @binding(1) var aux_depth: texture_depth_2d;
@group(1) @binding(2) var history: texture_2d<f32>;
@group(1) @binding(3) var velocity: texture_2d<f32>;

struct Screen {
    @builtin(position) position: vec4<f32>,
    @location(0) uv: vec2<f32>,
}
@vertex fn vs_main(@builtin(vertex_index) i: u32) -> Screen {
    let uv = vec2<f32>(f32((i << 1u) & 2u), f32(i & 2u));
    return Screen(vec4(uv * vec2(2.0, -2.0) + vec2(-1.0, 1.0), 0.0, 1.0), uv);
}
fn texel(uv: vec2<f32>, size: vec2<u32>) -> vec2<i32> {
    return clamp(vec2<i32>(uv * vec2<f32>(size)), vec2(0), vec2<i32>(size) - 1);
}
// Return w=0 for clear depth, out-of-bounds texels and points at infinity.
fn view_at(xy: vec2<i32>, extent: vec2<i32>) -> vec4<f32> {
    if any(xy < vec2(0)) || any(xy >= extent) { return vec4(0.0); }
    let d = textureLoad(aux_depth, xy, 0);
    if d == DEPTH_CLEAR { return vec4(0.0); }
    let uv = (vec2<f32>(xy) + 0.5) / vec2<f32>(extent);
    let h = p.inverse_projection * vec4(uv * vec2(2.0, -2.0) + vec2(-1.0, 1.0), d, 1.0);
    if !(abs(h.w) > 1e-6) { return vec4(0.0); }
    return vec4(h.xyz / h.w, 1.0);
}
// Choose the closer depth slope at a discontinuity and keep axis orientation.
fn axis_delta(center: vec3<f32>, before: vec4<f32>, after: vec4<f32>) -> vec3<f32> {
    if before.w == 0.0 && after.w == 0.0 { return vec3(0.0); }
    if after.w == 0.0 || (before.w != 0.0 && abs(before.z-center.z) < abs(after.z-center.z)) {
        return center - before.xyz;
    }
    return after.xyz - center;
}
const HEMISPHERE = array<vec3<f32>, 12>(
    vec3(0.09, 0.02, 0.12), vec3(-0.12, 0.15, 0.09),
    vec3(-0.05, -0.25, 0.12), vec3(0.26, 0.16, 0.18),
    vec3(-0.36, 0.07, 0.22), vec3(0.29, -0.34, 0.28),
    vec3(0.07, 0.45, 0.28), vec3(-0.40, -0.36, 0.35),
    vec3(0.61, 0.11, 0.40), vec3(-0.41, 0.58, 0.40),
    vec3(0.19, -0.73, 0.45), vec3(0.38, 0.68, 0.59));
fn r1_direction(i: u32) -> vec3<f32> {
    let z = (f32(i) + 0.5) / 16.0;
    let r = sqrt(1.0 - z*z);
    let phi = 6.283185307179586 * (f32(reverseBits(i + 1u)) / 4294967296.0);
    return vec3(r * cos(phi), r * sin(phi), z);
}
fn occlusion(uv_center: vec2<f32>, r1: bool) -> f32 {
    let size = textureDimensions(aux_depth);
    let extent = vec2<i32>(size);
    let xy = texel(uv_center, size);
    let c = view_at(xy, extent);
    if c.w == 0.0 { return 0.0; }
    let center = c.xyz;
    let dx = axis_delta(center, view_at(xy-vec2(1,0), extent), view_at(xy+vec2(1,0), extent));
    let dy = axis_delta(center, view_at(xy-vec2(0,1), extent), view_at(xy+vec2(0,1), extent));
    let cross_axes = cross(dy, dx);
    if dot(cross_axes, cross_axes) <= 1e-30 { return 0.0; }
    let camera_direction = select(vec3(0.0, 0.0, 1.0), -center, abs(p.projection[2].w) > 1e-6);
    let facing = select(-cross_axes, cross_axes, dot(cross_axes, camera_direction) >= 0.0);
    let normal = normalize(facing);
    let helper = select(vec3(0.0, 1.0, 0.0), vec3(1.0, 0.0, 0.0), abs(normal.x) < 0.9);
    let tangent = select(normalize(dx), normalize(cross(helper, normal)), r1);
    let basis = mat3x3<f32>(tangent, cross(normal, tangent), normal);
    let radius = max(p.options.x, 1e-6);
    var blocked = 0.0;
    let count = select(12u, 16u, r1);
    for (var i = 0u; i < count; i++) {
        var direction = r1_direction(i);
        if !r1 { direction = HEMISPHERE[i]; }
        let sample = center + radius * (basis * direction);
        let clip = p.projection * vec4(sample, 1.0);
        if !(clip.w > 1e-6 && clip.z >= 0.0 && clip.z <= clip.w) { continue; }
        let uv = clip.xy / clip.w * vec2(0.5, -0.5) + 0.5;
        if !all(uv >= vec2(0.0)) || !all(uv < vec2(1.0)) { continue; }
        let neighbor = view_at(texel(uv, size), extent);
        if neighbor.w == 0.0 { continue; }
        let gap = abs(center.z - neighbor.z);
        let range_weight = select(1.0 - smoothstep(0.0, radius, gap), select(0.0, 1.0, gap < radius), r1);
        blocked += select(0.0, range_weight, neighbor.z > sample.z + max(p.options.y, 0.0));
    }
    return clamp(blocked * select(p.options.z, 1.0, r1) / f32(count), 0.0, 1.0);
}
@fragment fn fs_ssao(f: Screen) -> @location(0) vec4<f32> {
    return vec4(vec3(1.0 - occlusion(f.uv, false)), 1.0);
}
@fragment fn fs_ssao_r1(f: Screen) -> @location(0) vec4<f32> {
    return vec4(vec3(occlusion(f.uv, true)), 1.0);
}
fn bilateral(f: Screen, spatial_sigma: f32, depth_sigma: f32) -> vec4<f32> {
    let size = textureDimensions(current);
    let depth_size = textureDimensions(aux_depth);
    let extent = vec2<i32>(depth_size);
    let pixel = texel(f.uv, size);
    let center_uv = (vec2<f32>(pixel) + 0.5) / vec2<f32>(size);
    let center = view_at(texel(center_uv, depth_size), extent);
    let center_color = textureLoad(current, pixel, 0).r;
    if center.w == 0.0 { return vec4(vec3(center_color), 1.0); }
    var sum = 0.0;
    var total = 0.0;
    for (var y = -2; y <= 2; y++) {
        for (var x = -2; x <= 2; x++) {
            // Clamp in the color grid, then sample depth at that texel's center.
            let color_xy = clamp(pixel + vec2(x,y), vec2(0), vec2<i32>(size)-1);
            let depth_uv = (vec2<f32>(color_xy) + 0.5) / vec2<f32>(size);
            let tap = view_at(texel(depth_uv, depth_size), extent);
            if tap.w == 0.0 { continue; }
            let range = (tap.z - center.z) / max(depth_sigma, 1e-6);
            let sigma = max(spatial_sigma, 1e-6);
            let weight = exp(-0.5 * (f32(x*x + y*y) / (sigma*sigma) + range*range));
            sum += weight * textureLoad(current, color_xy, 0).r;
            total += weight;
        }
    }
    return vec4(vec3(sum / total), 1.0);
}
@fragment fn fs_bilateral(f: Screen) -> @location(0) vec4<f32> {
    return bilateral(f, 1.41421356, p.options.x);
}
@fragment fn fs_ssao_bilateral_blur_r1(f: Screen) -> @location(0) vec4<f32> {
    return bilateral(f, p.options.x, p.options.y);
}
@fragment fn fs_taa_init(f: Screen) -> @location(0) vec4<f32> {
    return textureLoad(current, texel(f.uv, textureDimensions(current)), 0);
}
fn history_linear(uv: vec2<f32>) -> vec4<f32> {
    let extent = vec2<i32>(textureDimensions(history));
    let point = uv * vec2<f32>(extent) - 0.5;
    let lo = vec2<i32>(floor(point));
    let fraction = fract(point);
    let a = textureLoad(history, clamp(lo, vec2(0), extent-1), 0);
    let b = textureLoad(history, clamp(lo + vec2(1,0), vec2(0), extent-1), 0);
    let c = textureLoad(history, clamp(lo + vec2(0,1), vec2(0), extent-1), 0);
    let d = textureLoad(history, clamp(lo + vec2(1,1), vec2(0), extent-1), 0);
    return mix(mix(a,b,fraction.x), mix(c,d,fraction.x), fraction.y);
}
fn taa(f: Screen, jitter: vec2<f32>) -> vec4<f32> {
    let size = textureDimensions(current);
    let xy = texel(f.uv, size);
    let color = textureLoad(current, xy, 0);
    let motion = textureLoad(velocity, texel(f.uv, textureDimensions(velocity)), 0).xy;
    let previous = f.uv - motion + jitter;
    if any(previous < vec2(0.0)) || any(previous >= vec2(1.0)) { return color; }
    var lower = color;
    var upper = color;
    for (var y = -1; y <= 1; y++) {
        for (var x = -1; x <= 1; x++) {
            let neighbor = textureLoad(current, clamp(xy + vec2(x, y), vec2(0), vec2<i32>(size)-1), 0);
            lower = min(lower, neighbor);
            upper = max(upper, neighbor);
        }
    }
    return mix(clamp(history_linear(previous), lower, upper), color, clamp(p.options.x, 0.0, 1.0));
}
@fragment fn fs_taa(f: Screen) -> @location(0) vec4<f32> {
    return taa(f, p.options.yz);
}
@fragment fn fs_taa_resolve_r1(f: Screen) -> @location(0) vec4<f32> {
    if p.options.y < 0.5 { return textureLoad(current, texel(f.uv, textureDimensions(current)), 0); }
    return taa(f, vec2(0.0));
}
fn color_at(uv: vec2<f32>) -> vec4<f32> {
    return textureLoad(current, texel(uv, textureDimensions(current)), 0);
}
@fragment fn fs_bloom_extract_r1(f: Screen) -> @location(0) vec4<f32> {
    let color = color_at(f.uv);
    return vec4(max(color.rgb - p.options.x, vec3(0.0)), color.a);
}
fn blur5(uv: vec2<f32>, axis: vec2<i32>) -> vec4<f32> {
    let size = textureDimensions(current);
    let center = texel(uv, size);
    let weights = array<f32, 5>(1.0, 4.0, 6.0, 4.0, 1.0);
    var color = vec4(0.0);
    for (var i = 0; i < 5; i++) {
        let xy = clamp(center + (i - 2) * axis, vec2(0), vec2<i32>(size)-1);
        color += weights[i] * textureLoad(current, xy, 0);
    }
    return color / 16.0;
}
@fragment fn fs_blur5_x_r1(f: Screen) -> @location(0) vec4<f32> {
    return blur5(f.uv, vec2(1,0));
}
@fragment fn fs_blur5_y_r1(f: Screen) -> @location(0) vec4<f32> {
    return blur5(f.uv, vec2(0,1));
}
fn tone_map(rgb: vec3<f32>) -> vec4<f32> {
    let exposed = max(rgb * p.options.x, vec3(0.0));
    return vec4(output_rgb(exposed / (1.0 + exposed)), 1.0);
}
@fragment fn fs_tonemap_reinhard_r1(f: Screen) -> @location(0) vec4<f32> {
    return tone_map(color_at(f.uv).rgb);
}
@fragment fn fs_tonemap_reinhard_bloom_r1(f: Screen) -> @location(0) vec4<f32> {
    let bloom = textureLoad(history, texel(f.uv, textureDimensions(history)), 0);
    return tone_map(color_at(f.uv).rgb + p.options.y * bloom.rgb);
}
")))
