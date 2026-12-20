Created-GMT: 2026-12-19 17:55:00 GMT
Created-Local: 2026-12-20 01:55:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (gemini desktop paste)

# Gemini Desktop brief 3 — Dawn and Naga known WGSL miscompiles filtered to a shared shader corpus (web-grounded)

Context: a shared WGSL shader corpus (31 files) compiles identically on Chrome/Dawn (Tint) and wgpu-rs/Naga (Metal + Vulkan). We need a filtered list of known compiler bugs that could affect OUR constructs.

## Our corpus constructs (grep-extracted):
- Storage buffers (read + read_write), struct types, alignment attributes
- Uniform buffers with scalar/array/struct members
- Texture sampling: texture_2d<f32>, texture_multisampled_2d<f32>, depth24plus-stencil8, depth32float
- Storage textures: rgba8unorm write, rgba16float write, r32uint read/write
- Bind groups: uniform, storage, sampled, sampler, storage_texture (write), external (planned)
- Vertex inputs: f32 vec2/vec3/vec4, u32, normalized u8/snorm16
- Blend: alpha blending, premultiplied, depth24plus-stencil8 with stencil ref
- MSAA: 4× resolve to single-sample, sample mask
- Compute: workgroup size 256, storage buffer atomics (atomic add, atomic store), workgroup barriers
- Math: normalize, dot, cross, pow, exp2, log2, sin, cos, floor, ceil, clamp, mix, smoothstep, reflect, refract, fma
- Control flow: if/else, loop, break, continue, for, switch
- Derivatives: dpdx, dpdy, dpdxFine, dpdyFine (in fragment stage)

## Questions (search Dawn/Tint issue tracker, Naga issue tracker, wgpu issues, 2023–2026):
Q1. For EACH construct category above: list known Dawn/Tint or Naga miscompiles, validation differences, or crashes that would affect pixel output or compilation success. Cite issue numbers.
Q2. Which constructs have KNOWN DIFFERENT behavior between Tint and Naga (compile-pass-on-one-fail-on-other, or different codegen semantics)?
Q3. Are there WGSL spec features our corpus uses that are newly stabilized (2024–2026) where Chrome and Naga are at different implementation maturity?
Q4. For our compute shaders: known workgroup barrier, atomic, or shared-memory issues per backend?

## Output
Table: construct category | Tint status | Naga status | known issue # | severity for pixel parity. End with 4 lines: "constructs our corpus must avoid or test specially".
## Return artifact (required)
Save as collab/dao-postgraphics/1797704498000-gemini-wgsl-corpus-bugs.gemini-4-neon.findings.md with header: Completed-GMT / Completed-Local / Coding-Agent: gemini-desktop / Model: gemini-4-neon.
