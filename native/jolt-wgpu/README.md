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

`SURF_HEADLESS` and macOS AppKit `SURF_WINDOW` are implemented. The caller owns
window creation; this crate retains the supplied NSView until detach/replacement
or context destruction. Headless swapchain color is RGBA8_UNORM, resource ID 0
for readback; positive readback IDs refer to textures. Window presentation uses
BGRA8_UNORM (RGBA8_UNORM if BGRA is unavailable), opaque compositor alpha, FIFO,
and desired maximum frame latency 2. There is no sRGB surface substitution or
transparent-window policy. Resize/reconfigure preserves surface epoch;
successful attach advances it. Default depth is recreated at each nonzero
configuration, and released when a window is suspended at zero extent.
`cfg.color_format = 0` resolves against the currently attached surface format;
its resolved code is reported in the reconfiguration fact.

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

## Initial scaffold acceptance (historical, 2026-11-29, Apple M1 Pro Metal)

All initial-scaffold commands below exited 0. Cargo used the installed 1.100.1 toolchain;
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

## NOT in this slice / W0a remains open

The scaffold and part-2 error/validator tests do **not** close the §9 W0a gate.
The following native real-GPU probes remain unimplemented:

- Disjoint-mip passes sampling and rendering the same texture, plus overlapping
  writable/sampled subresource rejection with `-7` and zero submission.
- Depth-texture sampling round-trip, including the depth-only view and
  non-filtering sampler path. Refusing/poisoning a depth upload is not this probe.
- Two differently transformed draws in one submission observing independent
  192-byte uniform snapshots. The existing single draw at dynamic offset 256 is
  a narrower proof, not the full §9 overwrite-hazard fixture.
- More than eight storage-buffer lights compared with a CPU lighting oracle.
- Non-sRGB UNORM half-white blending: 0.5 ±1/255, rather than an sRGB-encoded result.
- HDR RGBA16F/RGBA32F render/blend/filter capability matrix, including enabled
  `FLOAT32_BLENDABLE` behavior and canonical unsupported combinations returning `-8`.
- `SURF_WINDOW` lifecycle/epoch probes and stale/lost/outdated outcomes `-2/-9/-10`.

The current headless comparison uses a triangle; the §9 cleared/quad variant
also remains to be added.

Linux is **unsupported by this slice's build/probe helper**; it exits nonzero
outside Darwin. No Vulkan/Linux GPU qualification or Linux shared-library export
verification has been performed. Linux remains part of the open W0a platform gate.

W5 packaging ledger: `exports.linux`, `exports.ios`, and `exports.android` are
missing and still must be authored and verified on their platforms. This ledger
does not defer the W0b pre-freeze iOS static-symbol/GC probes to W5.

## Part-2 policy decisions

- **Edition:** Cargo.toml now uses Rust 2021 to match the currently recorded §4.1
  design decision. This supersedes the initial scaffold task's Rust 2024 request;
  the C ABI and layout version remain unchanged at 1. Non-Darwin export files are
  still open W5 packaging work, as listed above.
- **Non-finite wire floats:** NaN and either infinity in any clear RGBA/depth or
  viewport field are structural `-7`, even when a load operation would ignore a
  clear value. Finite float encodings, including signed zero, remain accepted by
  Phase 1; semantic range/compatibility checks remain a separate concern.
- **Texture slots:** only `BIND_TEXTURE.slot = 0` is supported, for the single
  group-1 sampled-view/sampler pair. Every nonzero slot returns structural `-7`;
  this cfg version does not describe multiple texture slots.
- **Diagnostics:** `last_error(NULL, 0)` queries the untruncated byte length.
  `last_error(NULL, positive_cap)` returns `-1` while preserving the saved error.
  A malformed diagnostic read never replaces the original failure message.
- **View mips:** an existing non-poisoned texture with an out-of-range or
  overflowing mip interval returns `-7`; unknown/poisoned texture IDs return `-2`.
  These errors are detected before wgpu view creation, rather than reported as `-8`.
- **Upload poisoning:** unsupported depth uploads return `-8` and permanently
  poison that texture ID. Future uploads/views and submissions through an already
  created view fail `-2` without submission.
- **Async categories:** uncaptured wgpu validation errors carry `-7`. Internal
  backend errors and out-of-memory failures carry `-5` (v1 has no distinct OOM
  code). Device loss remains its dedicated kind-3 fact, not an error-category guess.
- **Device epochs:** a separate checked u32 counter is advanced only by successful
  device creation, independently of i64 context ID allocation. Exhaustion returns
  `-5` before device creation, with no wraparound or context publication.

The shared [validator corpus](probes/fixtures/README.md) has 274 cases: 2 structural
acceptances and 272 structural `-7` rejections. The GPU fixture also submits every
reject case through the C ABI and asserts that the submission counter stays zero.
Probe mode emits machine-readable `W0A_CHECK {JSON}` per-check result lines;
assertion failures still fail cargo/bb, and the exact production export check remains.


## Part-2 acceptance (2026-11-29, Apple M1 Pro Metal)

All six requested items are complete (P1 items 1–4 and P2 items 5–6).
W0a capability qualification itself remains open as listed above.

| Directory | Exact command | Result |
|---|---|---|
| native/jolt-wgpu | `timeout 300 cargo build --release --locked` | exit 0 |
| native/jolt-wgpu | `timeout 300 cargo test -p jolt-wgpu --locked` | exit 0; 4 unit + 5 integration tests, 0 failures |
| repository root | `timeout 360 bb build:jolt-wgpu` | exit 0; production dylib installed |
| repository root | `timeout 660 bb probe:jolt-wgpu` | exit 0; 4 unit + 5 integration tests, panic/readback features enabled; export check passed |

The nine executed tests represent five distinct test functions: four GPU-free
functions also execute inside the integration fixture because it includes the
shim source. Probe output contains 16 JSON summary lines for 12 distinct named
checks (the four GPU-free summaries each appear twice). The shared structural
corpus has exactly 274 cases, including 230 shorter byte prefixes of the
230-byte all-opcode frame; 2 cases accept and 272 reject. Every reject is also
checked through submit_frame with no queue submission or presentation fact.
All 33 non-finite clear/viewport cases reject structurally. There are three
async error-category cases, two independent-epoch/exhaustion cases, and seven
view-range/depth-poisoning cases. Invalid context returns -1 with readable
process diagnostics. The 22 production exports remain exactly 18 ABI symbols
plus the same four objc2 runtime globals listed above.


## W2-pre AppKit attach/present contract

Pass the existing §5.4 32-byte blob: u32 version 1, u32 platform 1, u64 live
NSView pointer, u64 display 0, u64 reserved 0. The ABI signature and eighteen
symbols are unchanged. Attach still returns 0 on success; the newly incremented
surface epoch, extent and resolved format arrive in its kind-2 fact. Device
epoch and resource registry are unchanged by attach/detach/resize. A different
resolved swapchain format requires the caller to recreate format-dependent
pipelines. Invalid handle bytes are rejected before any native pointer use.
The caller must supply a valid live NSView; nonzero pointer validity cannot be
verified from the bytes alone.

AppKit attach, window resize/reconfigure, window submit, detach/replacement, and
window-context destruction require the macOS main thread (`-1` otherwise).
Headless calls continue to work on the cargo-test thread. Raw-window-handle 0.6
constructs the surface from the view, and explicit Objective-C retain/release
keeps the NSView alive for the surface lifetime. The wgpu surface is dropped
before that retained view; acquired-frame guards clear their temporary texture
clone on error/unwind. Backend GPU/layer references remain refcounted for queued
work. No SDL dependency or real-window creation was added to the crate tests.

Window submit scans the complete structural stream before acquisition, acquires
one drawable for all ordered segments, validates/encodes, submits, presents,
then emits exactly one correlated frame_presented fact. Refusals emit no success
fact: Timeout -12, Occluded -13, Lost -9 (latched until detach/attach), Outdated
reconfigures/recreates depth and emits kind 2 then returns -10 with no submission.
Zero-sized window acquisition returns -11 without calling get_current_texture.
Suboptimal presents once, clears all acquired-frame references, then reconfigures
and emits kind 2 without a new epoch. A failure of this post-presentation
reconfigure emits an unsolicited diagnostic and preserves the successful
acknowledgement, so it cannot cause a duplicate-present retry.

Three new unit test functions require no display attachment: AppKit blob parsing
(7 cases), opaque non-sRGB configuration policy (3 cases), and acquisition refusal
mapping (5 cases). They do not invoke native retain, construct a surface, or
exercise actual drawable presentation. Probe summaries explicitly mark window
attach/present end-to-end validation **W2-demo-gated**. The existing desktop
lifecycle/epoch probe in the open W0a ledger is still pending that real-window
work; a compiled implementation is not a live-window qualification result.

## W2-pre acceptance (macOS Metal)

All requested gates exited 0 with the existing committed Cargo.lock unchanged:

| Directory | Command | Result |
|---|---|---|
| native/jolt-wgpu | `timeout 300 cargo build --release --locked` | release staticlib/cdylib built |
| native/jolt-wgpu | `timeout 300 cargo test -p jolt-wgpu --locked` | 7 unit + 8 integration tests, 0 failures |
| repository root | `timeout 360 bb build:jolt-wgpu` | production dylib installed |
| repository root | `timeout 660 bb probe:jolt-wgpu` | feature-enabled tests and exact export comparison passed |

The 15 test executions cover 8 distinct test functions: the seven unit functions
also execute inside the integration fixture. All 274 shared structural corpus
cases remain green (2 accepts / 272 rejects), and all 272 rejects still have zero
submission. Apple M1 Pro Metal readback remains center `[204,102,51,255]`, corner
`[26,51,77,255]`, tolerance ±1/255. Production exports remain 18 ABI + 4 objc2
runtime globals = 22. Probe output has 23 JSON lines for 16 distinct checks:
15 passing checks and one explicit W2-demo-gated real-window e2e check. No actual
NSView, retained-object lifecycle or drawable presentation was tested by these
headless gates. `git diff --check` passed. No bb.edn, CLJC or Jolt source changed.
