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
fn srgb_encode_hi(z: vec3<f32>) -> vec3<f32> {
    let w = 2.0 * z;
    let b56 = vec3<f32>(-0.00000478725633001886308193206787109375);
    let b55 = vec3<f32>(0.000001311392452407744713127613067626953125) + w * b56;
    let b54 = vec3<f32>(-0.0000015051501804919098503887653350830078125) + w * b55 - b56;
    let b53 = vec3<f32>(0.000001728870984152308665215969085693359375) + w * b54 - b55;
    let b52 = vec3<f32>(-0.000001987283894777647219598293304443359375) + w * b53 - b54;
    let b51 = vec3<f32>(0.0000022859094315208494663238525390625) + w * b52 - b53;
    let b50 = vec3<f32>(-0.000002631198867675266228616237640380859375) + w * b51 - b52;
    let b49 = vec3<f32>(0.00000303069600704475305974483489990234375) + w * b50 - b51;
    let b48 = vec3<f32>(-0.0000034932318158098496496677398681640625) + w * b49 - b50;
    let b47 = vec3<f32>(0.0000040291561163030564785003662109375) + w * b48 - b49;
    let b46 = vec3<f32>(-0.00000465061339127714745700359344482421875) + w * b47 - b48;
    let b45 = vec3<f32>(0.00000537187179361353628337383270263671875) + w * b46 - b47;
    let b44 = vec3<f32>(-0.00000620971923126489855349063873291015625) + w * b45 - b46;
    let b43 = vec3<f32>(0.0000071839385782368481159210205078125) + w * b44 - b45;
    let b42 = vec3<f32>(-0.0000083178774730185978114604949951171875) + w * b43 - b44;
    let b41 = vec3<f32>(0.0000096391377155669033527374267578125) + w * b42 - b43;
    let b40 = vec3<f32>(-0.000011180411092936992645263671875) + w * b41 - b42;
    let b39 = vec3<f32>(0.0000129804875541594810783863067626953125) + w * b40 - b41;
    let b38 = vec3<f32>(-0.000015085492123034782707691192626953125) + w * b39 - b40;
    let b37 = vec3<f32>(0.00001755038465489633381366729736328125) + w * b38 - b39;
    let b36 = vec3<f32>(-0.0000204408061108551919460296630859375) + w * b37 - b38;
    let b35 = vec3<f32>(0.000023835347747080959379673004150390625) + w * b36 - b37;
    let b34 = vec3<f32>(-0.00002782834417303092777729034423828125) + w * b35 - b36;
    let b33 = vec3<f32>(0.00003253335671615786850452423095703125) + w * b34 - b35;
    let b32 = vec3<f32>(-0.00003808749534073285758495330810546875) + w * b33 - b34;
    let b31 = vec3<f32>(0.00004465682650334201753139495849609375) + w * b32 - b33;
    let b30 = vec3<f32>(-0.00005244319982011802494525909423828125) + w * b31 - b32;
    let b29 = vec3<f32>(0.0000616928809904493391513824462890625) + w * b30 - b31;
    let b28 = vec3<f32>(-0.0000727075021131895482540130615234375) + w * b29 - b30;
    let b27 = vec3<f32>(0.0000858581624925136566162109375) + w * b28 - b29;
    let b26 = vec3<f32>(-0.0001016035748762078583240509033203125) + w * b27 - b28;
    let b25 = vec3<f32>(0.0001205136650241911411285400390625) + w * b26 - b27;
    let b24 = vec3<f32>(-0.000143300552736036479473114013671875) + w * b25 - b26;
    let b23 = vec3<f32>(0.0001708594500087201595306396484375) + w * b24 - b25;
    let b22 = vec3<f32>(-0.000204323427169583737850189208984375) + w * b23 - b24;
    let b21 = vec3<f32>(0.000245137256570160388946533203125) + w * b22 - b23;
    let b20 = vec3<f32>(-0.0002951584174297749996185302734375) + w * b21 - b22;
    let b19 = vec3<f32>(0.00035679669235832989215850830078125) + w * b20 - b21;
    let b18 = vec3<f32>(-0.000433210632763803005218505859375) + w * b19 - b20;
    let b17 = vec3<f32>(0.0005285873194225132465362548828125) + w * b18 - b19;
    let b16 = vec3<f32>(-0.0006485493504442274570465087890625) + w * b17 - b18;
    let b15 = vec3<f32>(0.000800757086835801601409912109375) + w * b16 - b17;
    let b14 = vec3<f32>(-0.00099582248367369174957275390625) + w * b15 - b16;
    let b13 = vec3<f32>(0.00124872825108468532562255859375) + w * b14 - b15;
    let b12 = vec3<f32>(-0.001581101678311824798583984375) + w * b13 - b14;
    let b11 = vec3<f32>(0.0020249783992767333984375) + w * b12 - b13;
    let b10 = vec3<f32>(-0.002629287540912628173828125) + w * b11 - b12;
    let b9 = vec3<f32>(0.00347155961208045482635498046875) + w * b10 - b11;
    let b8 = vec3<f32>(-0.00468028523027896881103515625) + w * b9 - b10;
    let b7 = vec3<f32>(0.0064806709997355937957763671875) + w * b8 - b9;
    let b6 = vec3<f32>(-0.0092967562377452850341796875) + w * b7 - b8;
    let b5 = vec3<f32>(0.01400658302009105682373046875) + w * b6 - b7;
    let b4 = vec3<f32>(-0.022685982286930084228515625) + w * b5 - b6;
    let b3 = vec3<f32>(0.0413260050117969512939453125) + w * b4 - b5;
    let b2 = vec3<f32>(-0.094305522739887237548828125) + w * b3 - b4;
    let b1 = vec3<f32>(0.4086759984493255615234375) + w * b2 - b3;
    return vec3<f32>(0.65849721431732177734375) + z * b1 - b2;
}
fn srgb_encode(rgb: vec3<f32>) -> vec3<f32> {
    let c = clamp(rgb, vec3(0.0), vec3(1.0));
    let z = (c - vec3<f32>(0.501565396785736083984375)) * vec3<f32>(2.006281375885009765625);
    return select(srgb_encode_hi(z), 12.92 * c, (c <= vec3(0.0031308)));
}
fn output_rgb(rgb: vec3<f32>) -> vec3<f32> {
    return rgb;
}
const UI_PREMULTIPLY = true;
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
struct Stop {
    color: vec4<f32>,
    offset: vec4<f32>,
}
struct Paint {
    geometry: vec4<f32>,
    mode: vec4<u32>,
    padding: vec4<f32>,
    stops: array<Stop, 16>,
}
@group(0) @binding(0) var<uniform> p: Parameters;
@group(1) @binding(0) var atlas: texture_2d<f32>;
@group(1) @binding(1) var atlas_sampler: sampler;
struct Paints {
    entries: array<Paint, 2>,
}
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
    let denominators = max(vec4(radii.x + radii.y, radii.z + radii.w, radii.x + radii.w, radii.y + radii.z), vec4(1e-6));
    let scales = vec4(size.xx, size.yy) / denominators;
    let scale = min(1.0, min(min(scales.x, scales.y), min(scales.z, scales.w)));
    let local = point - rect.xy - size * 0.5;
    let upper = select(radii.x, radii.y, (local.x >= 0.0));
    let lower = select(radii.w, radii.z, (local.x >= 0.0));
    let radius = scale * select(lower, upper, (local.y >= 0.0));
    let q = abs(local) - size * 0.5 + radius;
    return length(max(q, vec2(0.0))) + min(max(q.x, q.y), 0.0) - radius;
}
fn coverage(distance: f32) -> f32 {
    return clamp(0.5 - distance / max(length(vec2<f32>(dpdx(distance), dpdy(distance))), 1e-6), 0.0, 1.0);
}
fn clipped(f: Fragment) -> f32 {
    let mask = coverage(rounded_distance(f.local, p.clip_rect, p.clip_radii));
    return select(1.0, mask, p.effects.z != 0.0);
}
fn gradient(point: vec2<f32>, paint: u32, solid: vec4<f32>) -> vec4<f32> {
    let delta = point - paints.entries[paint].geometry.xy;
    let axis = paints.entries[paint].geometry.zw - paints.entries[paint].geometry.xy;
    var t = dot(delta, axis) / max(dot(axis, axis), 1e-6);
    if (paints.entries[paint].mode.x == 1u) {
        t = length(delta) / max(paints.entries[paint].geometry.z, 1e-6);
    }
    if (paints.entries[paint].mode.x == 2u) {
        t = fract((atan2(delta.y, delta.x) - paints.entries[paint].geometry.z) / 6.283185307);
    }
    if (paints.entries[paint].mode.y == 1u) {
        t = fract(t);
    } else if (paints.entries[paint].mode.y == 2u) {
        t = 1.0 - abs(2.0 * fract(t * 0.5) - 1.0);
    }
    let count = min(paints.entries[paint].mode.w, 16u);
    if (count < 2u) {
        return solid;
    }
    var previous = paints.entries[paint].stops[0u];
    for (var i = 1u; i < count; i++) {
        let next = paints.entries[paint].stops[i];
        if (t < next.offset.x) {
            let amount = clamp((t - previous.offset.x) / max(next.offset.x - previous.offset.x, 1e-6), 0.0, 1.0);
            let color = mix(previous.color, next.color, amount);
            if (paints.entries[paint].mode.z == 1u) {
                return color;
            }
            return vec4(srgb_decode(mix(srgb_encode(previous.color.rgb), srgb_encode(next.color.rgb), amount)), color.a);
        }
        previous = next;
    }
    return previous.color;
}
fn output_color(color: vec4<f32>) -> vec4<f32> {
    if (UI_PREMULTIPLY) {
        return vec4(output_rgb(color.rgb * color.a), color.a);
    }
    return vec4(output_rgb(color.rgb), color.a);
}
fn rectangle(f: Fragment, fill: vec4<f32>, stroke: vec4<f32>) -> vec4<f32> {
    let distance = rounded_distance(f.local, p.rect, p.radii);
    let pixel = max(length(vec2<f32>(dpdx(distance), dpdy(distance))), 1e-6);
    let outer = coverage(distance);
    let inner = clamp(0.5 - distance / pixel - max(p.effects.x, 0.0), 0.0, outer);
    let a = fill.a * inner;
    let b = stroke.a * (outer - inner);
    return vec4((fill.rgb * a + stroke.rgb * b) / max(a + b, 1e-6), (a + b) * clipped(f));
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
    return glyph(f, p.effects.x);
}
@fragment fn fs_msdf(f: Fragment) -> @location(0) vec4<f32> {
    return glyph(f, 1.0);
}
fn glyph(f: Fragment, technique: f32) -> vec4<f32> {
    let texel = textureSample(atlas, atlas_sampler, f.uv);
    let median = max(min(texel.r, texel.g), min(max(texel.r, texel.g), texel.b));
    let unit_range = p.effects.y / vec2<f32>(textureDimensions(atlas));
    let pixel_range = max(0.5 * dot(unit_range, 1.0 / max(fwidth(f.uv), vec2(1e-6))), 1.0);
    let sd = (median - 0.5) * pixel_range;
    let fill_a = clamp(sd + 0.5, 0.0, 1.0);
    let clip = clipped(f);
    if (technique >= 1.5) {
        return output_color(texel * f.color * vec4(1.0, 1.0, 1.0, clip));
    }
    if (technique < 0.5) {
        return output_color(vec4(f.color.rgb, f.color.a * texel.a * clip));
    }
    if (p.effects.w <= 0.0 || p.stroke.a <= 0.0) {
        return output_color(vec4(f.color.rgb, f.color.a * fill_a * clip));
    }
    let halo_cov = clamp(sd + p.effects.w + 0.5, 0.0, 1.0);
    let eff_fill_a = f.color.a * fill_a;
    let eff_halo_a = p.stroke.a * halo_cov;
    let out_pm = (f.color.rgb * eff_fill_a + p.stroke.rgb * eff_halo_a * (1.0 - eff_fill_a)) * clip;
    let out_a = (eff_fill_a + eff_halo_a * (1.0 - eff_fill_a)) * clip;
    return output_color(vec4(out_pm / max(out_a, 1e-6), out_a));
}
fn normal_cdf(x: f32) -> f32 {
    let t = 1.0 / (1.0 + 0.2316419 * abs(x));
    let polynomial = t * (0.31938153 + t * (-0.356563782 + t * (1.781477937 + t * (-1.821255978 + t * 1.330274429))));
    let upper = 1.0 - 0.39894228 * exp(-0.5 * x * x) * polynomial;
    return select(1.0 - upper, upper, (x >= 0.0));
}
@fragment fn fs_shadow(f: Fragment) -> @location(0) vec4<f32> {
    let spread = select(p.shadow.z, -p.shadow.z, p.effects.w != 0.0);
    let shifted = vec4(p.rect.xy + p.shadow.xy - spread, p.rect.zw + 2.0 * spread);
    let distance = rounded_distance(f.local, shifted, max(p.radii + spread, vec4(0.0)));
    let sigma = p.shadow.w * 0.5 * max(length(vec2<f32>(dpdx(distance), dpdy(distance))), 1e-6);
    let alpha = select(coverage(distance), normal_cdf(-distance / max(sigma, 1e-6)), (sigma > 0.0));
    let inside = coverage(rounded_distance(f.local, p.rect, p.radii));
    let mask = select(alpha, (1.0 - alpha) * inside, p.effects.w != 0.0);
    return output_color(vec4(p.fill.rgb, p.fill.a * mask * clipped(f)));
}
@fragment fn fs_stencil() -> @location(0) vec4<f32> {
    return vec4(0.0);
}
@fragment fn fs_fill(f: Fragment) -> @location(0) vec4<f32> {
    return output_color(vec4(f.color.rgb, f.color.a * clipped(f)));
}
@fragment fn fs_image(f: Fragment) -> @location(0) vec4<f32> {
    let color = textureSample(atlas, atlas_sampler, f.uv) * f.color;
    return output_color(vec4(color.rgb, color.a * clipped(f)));
}
struct Instance {
    position_scale: vec4<f32>,
    uv_rect: vec4<f32>,
    rotation: f32,
    color: u32,
    padding: vec2<u32>,
}
struct Instances {
    count: vec4<u32>,
    padding: array<vec4<u32>, 2>,
    entries: array<Instance>,
}
@group(3) @binding(0) var<storage, read> instances: Instances;
@vertex fn vs_instanced(v: Vertex, @builtin(instance_index) i: u32) -> Fragment {
    if (i >= min(instances.count.x, arrayLength(&instances.entries))) {
        return Fragment(vec4(0.0, 0.0, 2.0, 1.0), vec2(0.0), vec2(0.0), vec4(0.0));
    }
    let item = instances.entries[i];
    let point = v.position.xy * item.position_scale.zw;
    let c = cos(item.rotation);
    let s = sin(item.rotation);
    let local = vec2(c * point.x - s * point.y, s * point.x + c * point.y) + item.position_scale.xy;
    return Fragment(p.transform * vec4(local, v.position.z, 1.0), item.uv_rect.xy + v.uv * item.uv_rect.zw, local, v.color * unpack4x8unorm(item.color));
}
@fragment fn fs_blur(f: Fragment) -> @location(0) vec4<f32> {
    let sigma = max(p.effects.y * 0.5, 1e-6);
    let radius = clamp(i32(ceil(3.0 * sigma)), 0i, 32i);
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
    let rgb = (p.fill.rgb * p.fill.a + blurred.rgb * (1.0 - p.fill.a)) / max(a, 1e-6);
    return output_color(vec4(rgb, a * clipped(f)));
}
