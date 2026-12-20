(ns yang.postgraphics.wgpu.shaders.cascades
  (:require
    [yang.postgraphics.wgpu.shaders.depth :as depth]
    [yang.postgraphics.wgpu.shaders.source :as source]))


(defn emit
  "Shadow receiver with linear vertex color. Group 0: 192-byte matrix
   uniform. Group 1: four depth views. Group 2: 16-byte count header and
   four 80-byte cascade records (matrix, then split distance and NDC bias)."
  [{:keys [target depth-mode] :or {target :linear depth-mode :standard}}]
  ;; Reject unknown modes before specializing the comparison and bias.
  (depth/convention depth-mode)
  (str (when (= :srgb-unorm target) source/srgb-functions)
       (source/output-transfer target)
       "const REVERSE_DEPTH = " (if (= :reverse depth-mode) "true" "false") ";\n"
       "struct Matrices {
    mvp: mat4x4<f32>,
    model: mat4x4<f32>,
    world_to_view: mat4x4<f32>,
}
struct Cascade {
    world_to_shadow: mat4x4<f32>,
    limits: vec4<f32>,
}
struct Shadows {
    count: vec4<u32>,
    cascades: array<Cascade, 4>,
}
@group(0) @binding(0) var<uniform> matrices: Matrices;
@group(1) @binding(0) var depth_0: texture_depth_2d;
@group(1) @binding(1) var depth_1: texture_depth_2d;
@group(1) @binding(2) var depth_2: texture_depth_2d;
@group(1) @binding(3) var depth_3: texture_depth_2d;
@group(2) @binding(0) var<storage, read> shadows: Shadows;
struct Vertex {
    @location(0) position: vec3<f32>,
    @location(2) normal: vec3<f32>,
    @location(3) color: vec4<f32>,
}
struct Fragment {
    @builtin(position) position: vec4<f32>,
    @location(0) world: vec3<f32>,
    @location(1) camera_depth: f32,
    @location(2) color: vec4<f32>,
}
@vertex fn vs_main(v: Vertex) -> Fragment {
    let local = vec4(v.position, 1.0);
    let clip = matrices.mvp * local;
    let world = matrices.model * local;
    let camera_depth = -(matrices.world_to_view * world).z;
    return Fragment(clip, world.xyz, camera_depth, v.color);
}
fn visibility(map: texture_depth_2d, point: vec4<f32>, bias: f32) -> f32 {
    // Match shadow-uv's positive-w test before the perspective divide.
    if !(point.w > 1e-6) { return 1.0; }
    let projected = point.xyz / point.w;
    if !all(abs(projected.xy) <= vec2(1.0)) || !(projected.z >= 0.0 && projected.z <= 1.0) {
        return 1.0;
    }
    let uv = projected.xy * vec2(0.5, -0.5) + 0.5;
    // Caster and receiver share the raw [0,1] depth contract; bias is in
    // NDC units. Never remap a second time.
    let compare_depth = projected.z + select(-bias, bias, REVERSE_DEPTH);
    let extent = vec2<i32>(textureDimensions(map));
    let base = vec2<i32>(floor(uv * vec2<f32>(extent) - 0.5));
    var sum = 0.0;
    for (var y = 0; y < 2; y++) {
        for (var x = 0; x < 2; x++) {
            let sample = textureLoad(map, clamp(base + vec2(x,y), vec2(0), extent-1), 0);
            sum += select(0.0, 0.25, select(compare_depth <= sample, compare_depth >= sample, REVERSE_DEPTH));
        }
    }
    return sum;
}
@fragment fn fs_shadowed(f: Fragment) -> @location(0) vec4<f32> {
    if shadows.count.x == 0u { return vec4(output_rgb(f.color.rgb), f.color.a); }
    let last = min(shadows.count.x, 4u) - 1u;
    var index = 0u;
    while index < last && f.camera_depth > shadows.cascades[index].limits.x {
        index++;
    }
    let cascade = shadows.cascades[index];
    let point = cascade.world_to_shadow * vec4(f.world, 1.0);
    var factor = 1.0;
    switch index {
        case 0u: { factor = visibility(depth_0, point, cascade.limits.y); }
        case 1u: { factor = visibility(depth_1, point, cascade.limits.y); }
        case 2u: { factor = visibility(depth_2, point, cascade.limits.y); }
        default: { factor = visibility(depth_3, point, cascade.limits.y); }
    }
    return vec4(output_rgb(f.color.rgb * factor), f.color.a);
}
"))
