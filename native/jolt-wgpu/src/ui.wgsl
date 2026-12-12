// Packed12F: local position, atlas UV, unused normal, vertex color.
struct Parameters {
    transform: mat4x4<f32>,
    rect: vec4<f32>,
    radii: vec4<f32>,
    fill: vec4<f32>,
    stroke: vec4<f32>,
    effects: vec4<f32>,
    shadow: vec4<f32>,
    clip_rect: vec4<f32>,
    clip_radii: vec4<f32>,
}
struct Stop { color: vec4<f32>, offset: vec4<f32>, }
struct Paint {
    geometry: vec4<f32>,
    mode: vec4<u32>,
    reserved: vec4<f32>,
    stops: array<Stop, 16>,
}
@group(0) @binding(0) var<uniform> p: Parameters;
@group(1) @binding(0) var atlas: texture_2d<f32>;
@group(1) @binding(1) var atlas_sampler: sampler;
struct Paints { entries: array<Paint, 2>, }
@group(2) @binding(0) var<storage, read> paints: Paints;
struct Vertex {
    @location(0) position: vec3<f32>,
    @location(1) uv: vec2<f32>,
    @location(3) color: vec4<f32>,
}
struct Fragment {
    @builtin(position) position: vec4<f32>,
    @location(0) uv: vec2<f32>,
    @location(1) local: vec2<f32>,
    @location(2) color: vec4<f32>,
}
@vertex fn vs_main(v: Vertex) -> Fragment {
    return Fragment(p.transform * vec4(v.position, 1.0), v.uv, v.position.xy, v.color);
}
fn rounded_distance(point: vec2<f32>, rect: vec4<f32>, radii: vec4<f32>) -> f32 {
    let size = max(rect.zw, vec2(0.0));
    let denominators = max(vec4(radii.x + radii.y, radii.z + radii.w,
                                radii.x + radii.w, radii.y + radii.z), vec4(0.000001));
    let scales = vec4(size.xx, size.yy) / denominators;
    let scale = min(1.0, min(min(scales.x, scales.y), min(scales.z, scales.w)));
    let local = point - rect.xy - size * 0.5;
    let upper = select(radii.x, radii.y, local.x >= 0.0);
    let lower = select(radii.w, radii.z, local.x >= 0.0);
    let radius = scale * select(lower, upper, local.y >= 0.0);
    let q = abs(local) - size * 0.5 + radius;
    return length(max(q, vec2(0.0))) + min(max(q.x, q.y), 0.0) - radius;
}
fn coverage(distance: f32) -> f32 {
    return clamp(0.5 - distance / max(length(vec2<f32>(dpdx(distance), dpdy(distance))), 0.000001), 0.0, 1.0);
}
fn clipped(f: Fragment) -> f32 {
    let mask = coverage(rounded_distance(f.local, p.clip_rect, p.clip_radii));
    return select(1.0, mask, p.effects.z != 0.0);
}
fn decode_srgb(rgb: vec3<f32>) -> vec3<f32> {
    return select(rgb / 12.92, pow((rgb + 0.055) / 1.055, vec3(2.4)), rgb > vec3(0.04045));
}
fn encode_srgb(rgb: vec3<f32>) -> vec3<f32> {
    return select(rgb * 12.92, 1.055 * pow(rgb, vec3(1.0 / 2.4)) - 0.055, rgb > vec3(0.0031308));
}
fn gradient(point: vec2<f32>, paint: u32, solid: vec4<f32>) -> vec4<f32> {
    let delta = point - paints.entries[paint].geometry.xy;
    let axis = paints.entries[paint].geometry.zw - paints.entries[paint].geometry.xy;
    var t = dot(delta, axis) / max(dot(axis, axis), 0.000001);
    if paints.entries[paint].mode.x == 1u {
        t = length(delta) / max(paints.entries[paint].geometry.z, 0.000001);
    }
    if paints.entries[paint].mode.x == 2u {
        t = fract((atan2(delta.y, delta.x) - paints.entries[paint].geometry.z) / 6.283185307);
    }
    if paints.entries[paint].mode.y == 1u {
        t = fract(t);
    } else if paints.entries[paint].mode.y == 2u {
        t = 1.0 - abs(2.0 * fract(t * 0.5) - 1.0);
    }
    let count = min(paints.entries[paint].mode.w, 16u);
    if count < 2u { return solid; }
    var previous = paints.entries[paint].stops[0];
    for (var i = 1u; i < count; i++) {
        let next = paints.entries[paint].stops[i];
        if t < next.offset.x {
            let amount = clamp((t - previous.offset.x) / max(next.offset.x - previous.offset.x, 0.000001), 0.0, 1.0);
            let color = mix(previous.color, next.color, amount);
            if paints.entries[paint].mode.z == 1u {
                return vec4(encode_srgb(mix(decode_srgb(previous.color.rgb), decode_srgb(next.color.rgb), amount)), color.a);
            }
            return color;
        }
        previous = next;
    }
    return previous.color;
}
fn output_color(color: vec4<f32>) -> vec4<f32> {
    if UI_PREMULTIPLY { return vec4(color.rgb * color.a, color.a); }
    return color;
}
fn rectangle(f: Fragment, fill: vec4<f32>, stroke: vec4<f32>) -> vec4<f32> {
    let distance = rounded_distance(f.local, p.rect, p.radii);
    let pixel = max(length(vec2<f32>(dpdx(distance), dpdy(distance))), 0.000001);
    let outer = coverage(distance);
    let inner = clamp(0.5 - distance / pixel - max(p.effects.x, 0.0), 0.0, outer);
    let a = fill.a * inner;
    let b = stroke.a * (outer - inner);
    return vec4((fill.rgb * a + stroke.rgb * b) / max(a + b, 0.000001), (a + b) * clipped(f));
}
@fragment fn fs_rrect(f: Fragment) -> @location(0) vec4<f32> {
    return output_color(rectangle(f, p.fill, p.stroke));
}
@fragment fn fs_gradient(f: Fragment) -> @location(0) vec4<f32> {
    return output_color(rectangle(f, gradient(f.local, 0u, p.fill), gradient(f.local, 1u, p.stroke)));
}
@fragment fn fs_paint(f: Fragment) -> @location(0) vec4<f32> {
    let color = gradient(f.local, 0u, p.fill);
    return output_color(vec4(color.rgb, color.a * clipped(f)));
}
@fragment fn fs_glyph(f: Fragment) -> @location(0) vec4<f32> {
    let texel = textureSample(atlas, atlas_sampler, f.uv);
    let median = max(min(texel.r, texel.g), min(max(texel.r, texel.g), texel.b));
    let unit_range = p.effects.y / vec2<f32>(textureDimensions(atlas));
    let pixel_range = max(0.5 * dot(unit_range, 1.0 / max(fwidth(f.uv), vec2(0.000001))), 1.0);
    let sd = (median - 0.5) * pixel_range;
    let fill_a = clamp(sd + 0.5, 0.0, 1.0);
    let clip = clipped(f);
    if p.effects.x >= 1.5 { return output_color(texel * f.color * vec4(1.0, 1.0, 1.0, clip)); }
    if p.effects.x < 0.5 { return output_color(vec4(f.color.rgb, f.color.a * texel.a * clip)); }
    if p.effects.w <= 0.0 || p.stroke.a <= 0.0 {
        return output_color(vec4(f.color.rgb, f.color.a * fill_a * clip));
    }
    let halo_cov = clamp(sd + p.effects.w + 0.5, 0.0, 1.0);
    let eff_fill_a = f.color.a * fill_a;
    let eff_halo_a = p.stroke.a * halo_cov;
    let out_pm = (f.color.rgb * eff_fill_a + p.stroke.rgb * eff_halo_a * (1.0 - eff_fill_a)) * clip;
    let out_a = (eff_fill_a + eff_halo_a * (1.0 - eff_fill_a)) * clip;
    if UI_PREMULTIPLY { return vec4(out_pm, out_a); }
    let out_rgb = select(vec3(0.0), out_pm / out_a, out_a > 0.000001);
    return vec4(out_rgb, out_a);
}
fn normal_cdf(x: f32) -> f32 {
    let t = 1.0 / (1.0 + 0.2316419 * abs(x));
    let polynomial = t * (0.31938153 + t * (-0.356563782 + t * (1.781477937 + t * (-1.821255978 + t * 1.330274429))));
    let upper = 1.0 - 0.39894228 * exp(-0.5 * x * x) * polynomial;
    return select(1.0 - upper, upper, x >= 0.0);
}
@fragment fn fs_shadow(f: Fragment) -> @location(0) vec4<f32> {
    let spread = select(p.shadow.z, -p.shadow.z, p.effects.w != 0.0);
    let shifted = vec4(p.rect.xy + p.shadow.xy - spread, p.rect.zw + 2.0 * spread);
    let distance = rounded_distance(f.local, shifted, max(p.radii + spread, vec4(0.0)));
    let sigma = p.shadow.w * 0.5 * max(length(vec2<f32>(dpdx(distance), dpdy(distance))), 0.000001);
    let alpha = select(coverage(distance), normal_cdf(-distance / max(sigma, 0.000001)), sigma > 0.0);
    let inside = coverage(rounded_distance(f.local, p.rect, p.radii));
    let mask = select(alpha, (1.0 - alpha) * inside, p.effects.w != 0.0);
    return output_color(vec4(p.fill.rgb, p.fill.a * mask * clipped(f)));
}
@fragment fn fs_stencil() -> @location(0) vec4<f32> {
    return vec4(0.0);
}

// One explicit pass of a separable Gaussian. The producer supplies the axis
// in UV units and can select smaller intermediate textures for large radii.
@fragment fn fs_blur(f: Fragment) -> @location(0) vec4<f32> {
    let sigma = max(p.effects.y * 0.5, 0.000001);
    let radius = clamp(i32(ceil(3.0 * sigma)), 0, 32);
    let axis = p.shadow.xy;
    var sum = vec4(0.0);
    var weights = 0.0;
    for (var i = -radius; i <= radius; i++) {
        let x = f32(i) / sigma;
        let weight = exp(-0.5 * x * x);
        let tap = textureSampleLevel(atlas, atlas_sampler, f.uv + f32(i) * axis, 0.0);
        sum += weight * vec4(tap.rgb * tap.a, tap.a);
        weights += weight;
    }
    let blurred = sum / weights;
    let a = p.fill.a + blurred.a * (1.0 - p.fill.a);
    let rgb = (p.fill.rgb * p.fill.a + blurred.rgb * (1.0 - p.fill.a)) / max(a, 0.000001);
    return output_color(vec4(rgb, a * clipped(f)));
}
