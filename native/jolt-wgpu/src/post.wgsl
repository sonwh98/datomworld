// Fullscreen passes. All source coordinates are explicit and texture loads clamp at edges.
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
fn depth(uv: vec2<f32>) -> f32 {
    return textureLoad(aux_depth, texel(uv, textureDimensions(aux_depth)), 0);
}
fn view_position(uv: vec2<f32>, d: f32) -> vec3<f32> {
    let homogeneous = p.inverse_projection * vec4(uv * vec2(2.0, -2.0) + vec2(-1.0, 1.0), d, 1.0);
    return homogeneous.xyz / homogeneous.w;
}
const HEMISPHERE = array<vec3<f32>, 12>(
    vec3(0.09, 0.02, 0.12), vec3(-0.12, 0.15, 0.09),
    vec3(-0.05, -0.25, 0.12), vec3(0.26, 0.16, 0.18),
    vec3(-0.36, 0.07, 0.22), vec3(0.29, -0.34, 0.28),
    vec3(0.07, 0.45, 0.28), vec3(-0.40, -0.36, 0.35),
    vec3(0.61, 0.11, 0.40), vec3(-0.41, 0.58, 0.40),
    vec3(0.19, -0.73, 0.45), vec3(0.38, 0.68, 0.59));
@fragment fn fs_ssao(f: Screen) -> @location(0) vec4<f32> {
    let d = depth(f.uv);
    let center = view_position(f.uv, d);
    let dx = dpdx(center);
    let dy = dpdy(center);
    if d >= 1.0 || length(cross(dy, dx)) < 0.000001 { return vec4(1.0); }
    let tangent = normalize(dx);
    let normal = normalize(cross(dy, dx));
    let basis = mat3x3<f32>(tangent, cross(normal, tangent), normal);
    let radius = max(p.options.x, 0.000001);
    var blocked = 0.0;
    for (var i = 0u; i < 12u; i++) {
        let sample = center + radius * (basis * HEMISPHERE[i]);
        let clip = p.projection * vec4(sample, 1.0);
        if clip.w <= 0.0 { continue; }
        let uv = clip.xy / clip.w * vec2(0.5, -0.5) + 0.5;
        if any(uv < vec2(0.0)) || any(uv >= vec2(1.0)) { continue; }
        let sample_depth = depth(uv);
        let neighbor = view_position(uv, sample_depth);
        let range_weight = 1.0 - smoothstep(0.0, radius, abs(center.z - neighbor.z));
        blocked += select(0.0, range_weight, sample_depth + p.options.y < clip.z / clip.w);
    }
    let occlusion = clamp(1.0 - blocked * p.options.z / 12.0, 0.0, 1.0);
    return vec4(vec3(occlusion), 1.0);
}
@fragment fn fs_bilateral(f: Screen) -> @location(0) vec4<f32> {
    let size = textureDimensions(current);
    let center = depth(f.uv);
    var sum = 0.0;
    var total = 0.0;
    for (var y = -2; y <= 2; y++) {
        for (var x = -2; x <= 2; x++) {
            let uv = f.uv + vec2<f32>(f32(x), f32(y)) / vec2<f32>(size);
            let range = (depth(uv) - center) / max(p.options.x, 0.000001);
            let weight = exp(-0.25 * f32(x*x + y*y) - 0.5 * range * range);
            sum += weight * textureLoad(current, texel(uv, size), 0).r;
            total += weight;
        }
    }
    return vec4(vec3(sum / total), 1.0);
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
@fragment fn fs_taa(f: Screen) -> @location(0) vec4<f32> {
    let size = textureDimensions(current);
    let xy = texel(f.uv, size);
    let color = textureLoad(current, xy, 0);
    let motion = textureLoad(velocity, texel(f.uv, textureDimensions(velocity)), 0).xy;
    let previous = f.uv - motion + p.options.yz;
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
