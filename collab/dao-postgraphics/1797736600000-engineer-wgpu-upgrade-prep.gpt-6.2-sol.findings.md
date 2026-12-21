Completed-GMT: 2026-12-21 20:01:33 GMT
Completed-Local: 2026-12-22 03:01:33 +0700
Coding-Agent: codex
Model: gpt-6.2-sol

# §6.5 wgpu 31.0.1 upgrade prep

**PREP ONLY. Merge is gated on post-U7 sign-off. The master pin remains unchanged at `=29.0.4`.** No master operations, merge, retirement or remote host runs. Branch `feat/wgpu-upgrade-prep` started at `3376b657961dd78608623ba160d5f86bf78d1b47`. Implementation `fb3abff4836288b95fdd1538d04fd2bf8ee3109d` pins the facade to `=31.0.1` and aligns direct Naga and the lockfile. The upstream tracking ref advanced during prep. Reconcile with the surviving tree after U7.

## Migration evidence

Rechecked [the previous checkout table](1797730000000-engineer-closeout-prep.gpt-6.2-sol.findings.md) against local gfx-rs/wgpu tag `v31.0.1` (`c1581b33f`), release ancestry, the v29.0.4 feature definitions and Cargo's locked build. Paths below are relative to `native/jolt-wgpu`.

| [§6.5](../../docs/design/dao.nao.wgpu.md#65-post-p3-wgpu-upgrade-roadmap-post-u7-not-a-p3-task) item | Code and verification |
| --- | --- |
| Version and planes | #9551 (`d73c7560b`) first shipped in 30.0.0. It permits matching plane-to-single-plane copies and fixes DX12 plane footprints, views and subresources. #9624 (`0a8aefdad`) first shipped in 31.0.0 and provides Metal NV12/P010 through separate Metal textures. Chose 31.0.1 for both fixes, #10619 and the wgpu-sync resolution fix. Metal advertised both formats and EXTERNAL_TEXTURE. Portable replay still uses separate planes. This run does not certify native multi-planar import or DX12 copies. |
| macOS loading and floor | Keep 30.0.2 as minimum. 30.0.1 includes the Vulkan fence fix for #9855 and dynamic CoreGraphics color-space lookup for startup issue #10067 via **#9819** (`5e1084c3e` backport, `93e009760` on the 31 line). #10175 (`18da915b3`, backport `1c0fd384b`) fixes missing pointer indirection for HDR/P3 in 30.0.2. Both fixes live in upstream HAL. No local loader. The SDL run exercised default surface color space, without direct PQ/HLG/P3 coverage. |
| Presentation | #9361 supersedes the #9109 attribution. Removed direct SurfaceTexture::present calls in src/batch/execute.rs, src/surface.rs and probes/p1_mac_demo.rs. Queue::present consumes the frame on the same task. Submitted precedes presented even on presentation failure. Live window and injected failure both passed. |
| WGSL | #9321 requires explicit @interpolate(flat) on integer inter-stage varyings. Audited shared Yang shaders including shaders/media.cljc, P1 fixtures, generated plane shaders and native sources. P010 uses R16Uint texture loads and local integer arithmetic. Stage interfaces use position and float color. Vertex index, compute IDs and the probe's unsigned fragment output need no interpolation. No shader edits. |
| Vertex slots | #9351 is the optional vertex buffer layout change. src/batch/execute.rs build_pipeline preserves slot order with Some(layout). src/context.rs and both P1 renderers follow suit. Empty layouts remain empty. |
| Feature words | Split predates 29 (#6905/#7086). v31 inserted CORE_FEATURES_AND_LIMITS at WebGPU bit 0 and implicitly enables it on capable devices. The initial HDR probe observed 1 instead of 0. src/batch.rs maps the 18 v1 WebGPU flags by name in both directions and uses the native field for word 0. Retired Vulkan bits 44/45 are masked on output and refused on input because upstream reassigned them. src/context.rs uses the same conversion for layout 1. Layout 2 keeps named compression masks. No portable codec or ABI change. The positional regression and HDR feature cases passed. |
| Submission | #10218 returns Option in 31. Native None refuses before commit, sequence advance, mapping, presentation or completion registration. A destroyed staging buffer forced this path and the identical retry succeeded at the first watermark. wgpu-core device/queue.rs can return Some plus a maintenance error after dispatch. Preserve acceptance and report a diagnostic in that case. The ABI retains its unknown-acceptance codes. Replay, readback and probes also check for an index. Browser WebGPU always returns None upstream and stays outside this native rule. |
| Strict mode | src/lib.rs and probes/p3_plane_media.rs clear STRICT_WEBGPU_COMPLIANCE on descriptors that can inherit environment flags. Other probes use non-strict defaults. #9586 changes selection, feature filtering and limits. Core limits.rs EXEMPT_FEATURES includes NV12, P010, EXTERNAL_TEXTURE and 16-bit norm. Absence is never required. |
| Metal defaults | #9922 advertises PreMultiplied. Existing batch selection checks Opaque or PreMultiplied against advertised modes. Added a synthetic alpha test. #10649 reduces the relevant sampler binding array limit to 996. The handler requests adapter.limits() and uses individual samplers, with no fixed 1,024 capacity. |
| Row pitch | #10619 is native bit 63. The capability probe reports support. When explicitly enabled, upload_texture stages whole blocks with four-byte mapped-buffer alignment. Otherwise it retains 256-byte pitch. Readback stays padded. Both batch plane runs passed with zero maximum delta for NV12 and P010. No automatic device feature request or portable stride change. |
| Other v31 changes | New texture binding view dimension, identity swizzle, default surface color space and synthetic format capabilities supplied where required. Device descriptors inherit default_queue. No obsolete parking_lot feature. Handle fallible mapped views in staging/readback and release them before unmap. |

## darkstar verification

Apple M1 Pro, Metal, rustc 1.100.1. Regenerated 13 fixtures with `clojure -M test/dao/postgraphics/p3_plane_probe.clj` at the root. Ran Cargo in the crate. The sandbox exposed no Metal adapters. Host runs below used the real adapter. Counts sum test executions across binaries, including repeated shim suites. Existing dead-code warnings remain.

| Command | Result |
| --- | --- |
| `cargo check --locked --all-features --all-targets` | Passed on macOS and locally with `--target x86_64-pc-windows-msvc` including WARP code. |
| `cargo check --locked --lib --target aarch64-apple-ios-sim --features test-readback,simulator-gates` | Passed locally. Compile only. |
| `cargo test --locked` | 81 passed, 0 failed. |
| `cargo test --locked --features test-readback,test-panic` | 152 passed, 0 failed. |
| `cargo test --locked --all-features` | 178 passed, 0 failed including legacy headless. Tests used `--no-fail-fast -- --nocapture`. Injected panics were caught as expected. |
| `node demo/p1_mac.mjs --frames 6` from root | 12/12 WGSL hashes, 6/6 frames presented, 0 skipped, pixel PASS. This P1 probe does not discharge the U7 demo gate. |

The direct P3 probe exercised fragment and compute on all 13 frames. Maximum absolute channel error was 1/255 for NV12 alpha and zero for the other sets including padded P010.

**U7-deleted marker list** contains only `native/jolt-wgpu/src/legacy.rs`. The test, readback and Windows builds include this deletion candidate directly. Supplied the missing texture descriptor default to keep those builds runnable. The first all-feature link also exposed an unresolved chez_test_poll_hold outside the iOS simulator harness. Scoped the declaration and call to that simulator target. No intentionally broken files. The five baked WGSL files and legacy export list remain untouched. The manifest lists context, replay, lib and Cargo inputs for rewrite.

**Outstanding lanes after U7** include shiva Vulkan capability, lifecycle, plane and parity replay with acquire/reconfigure coverage, and kraken DX12/WARP adapter identity, integer compute, plane copies/views in both buffer directions, debug-layer diagnostics and parity replay. Check native plane extraction on capable hardware and preserve unsupported-feature refusals. Repeat the full surviving-tree gates before integration. Windows and iOS checks here were local cross-compiles only. Neither remote host was accessed.
