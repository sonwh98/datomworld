// Vertex stride 48 bytes. Locations 0/1/2/3 start at bytes 0/12/20/32.
struct Vertex {
    @location(0) position: vec3<f32>,
    @location(1) uv: vec2<f32>,
    @location(2) normal: vec3<f32>,
    @location(3) color: vec4<f32>,
}
// 192 bytes, column-major MVP, model and inverse model.
struct Matrices { mvp: mat4x4<f32>, model: mat4x4<f32>, inverse_model: mat4x4<f32>, }
@group(0) @binding(0) var<uniform> matrices: Matrices;
@group(1) @binding(1) var image_sampler: sampler;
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
fn srgb_encode(rgb: vec3<f32>) -> vec3<f32> {
    let c = clamp(rgb, vec3(0.0), vec3(1.0));
    let z = (c - vec3<f32>(0.501565396785736083984375)) * vec3<f32>(2.006281375885009765625);
    return select(srgb_encode_hi(z), 12.92 * c, c <= vec3(0.0031308));
}
fn srgb_decode(rgb: vec3<f32>) -> vec3<f32> {
    let c = clamp(rgb, vec3(0.0), vec3(1.0));
    let z = (c - vec3<f32>(0.520224988460540771484375)) * vec3<f32>(2.0843102931976318359375);
    return select(srgb_decode_hi(z), c / 12.92, c <= vec3(0.04045));
}
fn linear_rgb(rgb: vec3<f32>) -> vec3<f32> {
    return srgb_decode(rgb);
}
@group(1) @binding(0) var image: texture_2d<f32>;
fn sample_image(uv: vec2<f32>) -> vec4<f32> { let s = textureSample(image, image_sampler, uv); return vec4(linear_rgb(s.rgb), s.a); }
fn output_rgb(rgb: vec3<f32>) -> vec3<f32> {
    return srgb_encode(rgb);
}
struct Light { color: vec4<f32>, vector: vec4<f32>, kind: vec4<f32>, }
struct Lighting {
    camera_count: vec4<f32>,
    specular: vec4<f32>,
    emissive_enabled: vec4<f32>,
    lights: array<Light>,
}
@group(2) @binding(0) var<storage, read> lighting: Lighting;
struct Fragment {
    @builtin(position) position: vec4<f32>,
    @location(0) uv: vec2<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) world: vec3<f32>,
    @location(3) color: vec4<f32>,
}
fn unit(v: vec3<f32>) -> vec3<f32> { return v / max(length(v), 1e-6); }
@vertex fn vs_main(v: Vertex) -> Fragment {
    let local = vec4(v.position, 1.0);
    return Fragment(matrices.mvp * local, v.uv,
                    (transpose(matrices.inverse_model) * vec4(v.normal, 0.0)).xyz,
                    (matrices.model * local).xyz, v.color);
}
@fragment fn fs_main(f: Fragment) -> @location(0) vec4<f32> {
    let texel = sample_image(f.uv);
    let base = texel.rgb * linear_rgb(f.color.rgb);
    let alpha = texel.a * f.color.a;
    if lighting.emissive_enabled.w <= 0.5 { return vec4(output_rgb(base), alpha); }
    let n = unit(f.normal);
    let view = unit(lighting.camera_count.xyz - f.world);
    var diffuse = vec3(0.0);
    var specular = vec3(0.0);
    let count = u32(clamp(lighting.camera_count.w, 0.0, f32(arrayLength(&lighting.lights))));
    for (var i = 0u; i < count; i++) {
        let light = lighting.lights[i];
        let energy = linear_rgb(light.color.rgb) * light.color.w;
        if light.kind.x < 0.5 {
            diffuse += energy;
            continue;
        }
        var direction = unit(light.vector.xyz);
        var attenuation = 1.0;
        if light.kind.x > 1.5 {
            let delta = light.vector.xyz - f.world;
            direction = unit(delta);
            let falloff = max(0.0, 1.0 - length(delta) / max(light.vector.w, 1e-6));
            attenuation = falloff * falloff;
        }
        diffuse += energy * max(dot(n, direction), 0.0) * attenuation;
        let nh = max(dot(n, unit(direction + view)), 1e-6);
        specular += energy * pow(nh, lighting.specular.w) * attenuation;
    }
    let result = base * diffuse + lighting.specular.rgb * specular + linear_rgb(lighting.emissive_enabled.rgb);
    return vec4(output_rgb(result), alpha);
}
