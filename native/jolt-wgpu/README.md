# W0a headless scaffold

This crate implements the r4 eighteen-function C ABI with layout version 1.
Production outputs are staticlib and cdylib. `exports.darwin` enumerates exactly
those eighteen entry points. All entry points catch Rust panics, and diagnostic
text is process scoped, readable before any successful context creation.

Run from this directory (activate `~/.cargo/env` first):

```sh
timeout 300 cargo build --release --locked
timeout 300 cargo test -p jolt-wgpu --locked
timeout 300 cargo test -p jolt-wgpu --locked --features test-readback,test-panic -- --nocapture
```

From the repository root:

```sh
timeout 360 bb build:jolt-wgpu
timeout 660 bb probe:jolt-wgpu
nm -gU build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib
```

The installed production library is
`build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib`. Metal devices must be
visible to the process; a filesystem sandbox can hide every adapter. A missing
adapter fails the probe; it is never skipped or replaced with a software mock.
Every cargo invocation in the build helper uses a foreground timeout.

## Pre-freeze conventions and scope

The design's sixteen-byte pipeline config has no WGSL transport field. This
scaffold takes exactly that header followed immediately by UTF-8 WGSL, using
`vs_main` and `fs_main` entry points. This provisional tail convention needs an
architectural decision before the ABI freezes; shader source stays with the
caller, not embedded as native rendering policy. Naga reflection selects the
used bind group layouts: group 0 binding 0 is the dynamic 192-byte uniform;
group 1 bindings 0/1 are the sampled view/sampler; group 2 binding 0 is light
storage. Empty gaps are bound automatically. The current vertex layout is empty
(the headless fixture generates vertices with `vertex_index`); portable packed
vertex layout selection belongs to the next pipeline slice.

Only `SURF_HEADLESS` is implemented. `SURF_WINDOW` returns `-8` explicitly;
there is no SDL or native window ownership in this slice. Headless swapchain
color is RGBA8_UNORM, resource ID 0 for readback; positive readback IDs refer to
textures. Resize preserves surface epoch; detach/attach advances it. Default
depth is recreated with the target.

The full structural command scan finishes before encoder creation, including
EOF, nesting, opcode, ID domain, and enum checks. Registry checks, selected
range checks, and wgpu encoder validation also run before submission. Full
Phase-2 validation (all resource usage/alignment, bind completeness,
subresource compatibility, viewport rules, and upload poisoning transitions)
is deliberately deferred. It must be completed before production use.

Capabilities are derived from enabled device features and limits, using
wgpu's guaranteed format capability table, not optional adapter-only facts.
The v1 64-bit requested/enabled feature field maps to wgpu 29's WebGPU feature
word (the second word of its two-word FeatureBits); native extension features
are not representable by this provisional v1 mapping.

Backend callbacks only deposit packed unsolicited facts. Poll snapshots all
ready records atomically and consumes nothing on an undersized output. Device
loss has a separate non-evictable slot; ordinary facts are bounded and submit
admission reserves space for its terminal record. Headless presentation is a
no-op; operation-scoped validation completes before frame_presented is queued.

## Probe coverage

The native fixture checks clear A / triangle B in two ordered pass segments,
center `[204,102,51,255]` and corner `[26,51,77,255]`, tolerance one byte
(±1/255). It also checks a real dynamic uniform offset, texture upload and
readback, explicit texture view and sampler creation, retirement/no ID reuse,
resize epoch preservation, process diagnostics without a context, layout 1,
unknown opcode/nesting/truncated EOF with zero submission, and a malformed tail
that cannot execute an earlier valid segment. The test-panic feature injects a
panic through create_context and asserts `-99` plus readable diagnostic text.
A separate fixture checks that diagnostic saturation cannot evict device loss.

Because the production crate-types intentionally exclude rlib, the integration
fixture includes the shim source directly. `cfg(test)` exposes readback and the
submission counter in that fixture; `test-readback` exposes only the readback
ABI in non-test builds. Neither helper is exported by the production dylib.

## Runtime exports

Rust's generated Darwin export list also includes four objc2 registration
globals from wgpu's statically linked raw-window-metal dependency. Darwin ld
unions its generated list with exports.darwin. The probe checks all 22 public
symbols: exactly the 18 below plus these four runtime globals, with no other
extras. No post-link visibility editing is performed.

```text
___CLASS_RawWindowMetalLayer
___DROP_FLAG_OFFSET_RawWindowMetalLayer
___IVAR_OFFSET_RawWindowMetalLayer
___REGISTER_CLASS_RawWindowMetalLayer
_jolt_wgpu_attach_surface
_jolt_wgpu_create_buffer
_jolt_wgpu_create_context
_jolt_wgpu_create_pipeline
_jolt_wgpu_create_sampler
_jolt_wgpu_create_texture
_jolt_wgpu_create_texture_view
_jolt_wgpu_destroy_context
_jolt_wgpu_destroy_resource
_jolt_wgpu_detach_surface
_jolt_wgpu_last_error
_jolt_wgpu_layout_version
_jolt_wgpu_poll
_jolt_wgpu_query_capabilities
_jolt_wgpu_resize
_jolt_wgpu_submit_frame
_jolt_wgpu_write_buffer
_jolt_wgpu_write_texture
```

## Acceptance results (2026-11-29, macOS / Apple M1 Pro Metal)

All final commands below exited 0. Cargo used the installed 1.100.1 toolchain;
no SDK or system toolchain changes were needed. GPU runs were outside the
filesystem sandbox because Metal adapters are hidden inside it.

| Directory | Exact command | Outcome |
|---|---|---|
| native/jolt-wgpu | `timeout 300 cargo build --release --locked` | release staticlib + cdylib built |
| native/jolt-wgpu | `timeout 300 cargo test -p jolt-wgpu --locked -- --nocapture` | 1 unit + 2 integration tests passed; Metal pixel results above |
| repository root | `timeout 360 bb build:jolt-wgpu` | installed production dylib |
| repository root | `timeout 660 bb probe:jolt-wgpu` | test-readback + test-panic tests passed; all 22 exports matched |
| repository root | `nm -gU build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib` | exactly 18 ABI + 4 objc2 runtime symbols, listed above |

The installed dylib was also loaded with Python ctypes and returned layout
version 1. `git diff --check` passed. No CLJC, Jolt, dev source or deps.edn files
were changed.
