# Native jolt-wgpu batch ABI v1

The default library exports the eight functions in `exports.darwin`. Each name
below has the prefix `jolt_wgpu_`. Arguments use fixed-width C integers and
caller-owned byte ranges. The owner supplies readable inputs, writable outputs,
nonoverlapping arguments and live local window handles. The library checks null,
length, address overflow and overlap where applicable. It copies inputs and
retains no Chez memory. Use the attaching thread for window operations through
close. Calls are serialized across the shared device pool.

| Symbol | Arguments | Result |
|---|---|---|
| abi_version | none | u32, currently 1 |
| last_error | u8* out, u32 cap | i64 thread-local UTF-8 length excluding NUL, up to 4096 bytes. Zero capacity measures. Positive capacity copies at most cap − 1 bytes and terminates. |
| open | const u8* desc, u32 len, u64* context | i64 status, handle on success |
| close | u64 context | i64 status, drain remaining facts through closed |
| attach_surface | u64 context, const u8* desc, u32 len | i64 status |
| detach_surface | u64 context, u32 slot | i64 status |
| submit_batch | u64 context, const u8* batch, u32 len | i64 status |
| poll_facts | u64 context, u8* out, u32 cap, u32* written | i64 status or positive length of the next whole record |

All wire integers are little endian without padding. Open takes version u32,
zero flags u32, native features u64 and WebGPU features u64. Attach takes
version u32, nonzero slot u8, kind u8 and reserved zero u16. Kind 1 is an
offscreen binding. Kind 2 appends the existing 32 or 40 byte local window
descriptor from `src/surface.rs`.

Submit uses [flat codec v1](../../docs/design/dao.nao.wgpu.flat-codec.md).
The handler supplies the reserved physical backing IDs, host slot numbers and
one admitted command with all its uploads and steps. Request zero is reserved
for unsequenced retirement of a backing. A batch supports one pass and a
single queue submission. Configure a window before its acquire batch. Close
polls for settlement with a two-second timeout and latches loss on failure.
Drain closed contexts to free their registry entries. The registry permits
64 live or undrained contexts and eight cached feature sets.

Poll writes a whole-record prefix, each at its own byte offset. The first
record that does not fit stays pending. Zero capacity measures with written
zero. Each header is kind u16, zero flags u16, request u64, epoch u32,
payload size u32. Text fields use a u16 byte length followed by UTF-8.

| Kind | Payload |
|---|---|
| 1 ready | epoch u32, backend u8, adapter text, enabled features 2×u64, uniform alignment, storage alignment and max 2D extent as u32, max buffer size u64, format count u8, (format u8, flags u8) rows, external flags u8, adapter features 2×u64 |
| 3 submitted, 7 completed | queue sequence u64, with completion a cumulative watermark |
| 4 acceptance unknown, 9 readback failed, 10 refused, 12 diagnostic | reason u8 and text |
| 6 presented | slot u8, generation u32, result u8, native milestone u8, reason u8 |
| 8 readback ready | format u8, stride u32, width u32, height u32, byte count u32, offset u64, tight row pitch u32, tightly packed bytes |
| 13 lost | reason u32 and text |
| 14 closed | empty |

Zero means success. Errors are −1 argument, −2 invalid context, −3 closed,
−4 version, −5 refused, −6 capacity, −7 unavailable, −8 unknown acceptance,
−9 lost, −10 busy, −11 outdated, −12 unsupported, −13 hard limit and −99
panic. Only a capacity stall before dispatch is eligible for identical
resubmission after draining. Consult `batch_abi.cljc` for the mapping to
boundary evidence. Diagnostics and refusals can saturate at 16 MiB. Submission,
presentation, readback, loss, completion and closure have reserved delivery.
The stall threshold is 8 MiB of queued facts or staging. A single staged
readback including its record overhead must fit 16 MiB. Total staging is
limited to 64 MiB.

Run the real ABI tests with `cargo test --locked --lib batch::ffi_tests`.
For the Chez integration test set `JOLT_WGPU_BATCH_LIBRARY` to the absolute
library path and run `jolt -Srepro -M:jolt:jolt-test test/dao/nao/wgpu_batch_check.jolt`
from the repository root. The handler exposes `poll!` for progress between appends.

## Runtime exports

The production Darwin library exposes exactly 12 public symbols. The probe
checks the eight ABI entries from `exports.darwin` plus four objc2 registration
globals from raw-window-metal. Darwin ld combines the explicit export list
with Rust's generated list. No post-link visibility editing is performed.

```text
_jolt_wgpu_abi_version
_jolt_wgpu_attach_surface
_jolt_wgpu_close
_jolt_wgpu_detach_surface
_jolt_wgpu_last_error
_jolt_wgpu_open
_jolt_wgpu_poll_facts
_jolt_wgpu_submit_batch
___CLASS_RawWindowMetalLayer
___DROP_FLAG_OFFSET_RawWindowMetalLayer
___IVAR_OFFSET_RawWindowMetalLayer
___REGISTER_CLASS_RawWindowMetalLayer
```

## Predecessor and regression targets

The following W0a instructions describe the isolated predecessor. Its 22
exports are listed in `exports-legacy.darwin`. Select `legacy-abi` for layout 1
or `layout-2` for layout 2. The build helper installs the demo image separately.
The DWG0 reader is restricted to the `test-readback` probes.

The predecessor's 22 ABI entries are listed below. Its Darwin builds also
include the same four runtime globals.

```text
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
_jolt_wgpu_device_epoch
_jolt_wgpu_enable_extensions
_jolt_wgpu_extension_bits
_jolt_wgpu_last_error
_jolt_wgpu_layout_version
_jolt_wgpu_poll
_jolt_wgpu_query_capabilities
_jolt_wgpu_resize
_jolt_wgpu_submit_frame
_jolt_wgpu_write_buffer
_jolt_wgpu_write_texture
_jolt_wgpu_write_texture_region
```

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
timeout 360 ./tools/jolt-wgpu-build.sh build --layout-2
timeout 660 ./tools/jolt-wgpu-build.sh probe --layout-2
JOLT_WGPU_LIBRARY=build/native/macos/jolt-wgpu/lib/libjolt_wgpu_layout2.dylib jolt -Srepro -M:jolt test/dao/postgraphics/wgpu_dispatch_check.jolt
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

## P3 U0 batch-ABI shape model

The U0 probes use the feature-gated DWG0 reader in `src/batch/decode.rs`.
They share the executor with the production DWGB transport. The eight C
entry points live in `src/batch/ffi.rs`.

- `submit_batch` copies the whole batch in, decodes and validates all of it before any
  effect, and performs at most one queue submission.
- `poll_facts` makes one non-blocking device poll and copies whole fact records into a
  caller-owned buffer. A record that does not fit is reported by its required length and
  is not consumed.
- No entry unwinds. A panic returns `PANIC` with a bounded, thread-local diagnostic.
- `completed` and `lost` sit outside the saturable fact queue.
- The batch format is a probe-local shape model under the `DWG0` magic, not a transport
  codec. U1 owns the wire and U2 swaps the reader.

The model has no residency ledger, eviction, request deduplication, revision guards,
leases, compute steps, storage textures, real swapchains or device-loss recovery.

```sh
cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features test-readback --test batch_abi_capability_matrix -- --nocapture
cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features test-readback --test batch_abi_lifecycle -- --nocapture
```

`batch_abi_capability_matrix` drives the w0a capability matrix through the batch shape:
each exercise builds command records, hands batches to `submit_batch` and reads facts
back. It also proves the ABI assumptions on hardware and records the plane and
depth-readback path choices. It shares one context per feature set for the whole binary
and never closes one, because driver 580.196.07 faults device-lifecycle churn.
`batch_abi_lifecycle` exercises `close` and reopen in a process of its own. Both print
machine-readable `P3U0_CHECK {JSON}` lines.

## Initial scaffold acceptance (historical, 2026-11-29, Apple M1 Pro Metal)

All initial-scaffold commands below exited 0. Cargo used the installed 1.100.1 toolchain;
no SDK or system toolchain changes were needed. GPU runs were outside the
filesystem sandbox because Metal adapters are hidden inside it.

| Directory | Exact command | Outcome |
|---|---|---|
| native/jolt-wgpu | `timeout 300 cargo build --release --locked` | release staticlib + cdylib built |
| native/jolt-wgpu | `timeout 300 cargo test -p jolt-wgpu --locked -- --nocapture` | 1 unit + 2 integration tests passed; Metal pixel results above |
| repository root | `timeout 360 bb build:jolt-wgpu` | installed production dylib |
| repository root | `timeout 660 bb probe:jolt-wgpu` | test-readback + test-panic tests passed; all 26 exports matched (historical 22 on initial 18-fn ABI) |
| repository root | `nm -gU build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib` | 22 ABI + 4 objc2 runtime symbols = 26 (18 ABI + 4 objc2 runtime = 22 on initial scaffold) |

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
process diagnostics. The predecessor exported 22 ABI symbols + 4 objc2 runtime globals = 26 (up from the initial 18 ABI + 4 = 22).


## W2-pre AppKit attach/present contract

Pass the existing §5.4 32-byte blob: u32 version 1, u32 platform 1, u64 live
NSView pointer, u64 display 0, u64 reserved 0. The ABI signature and symbol list are unchanged. Attach still returns 0 on success; the newly incremented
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
`[26,51,77,255]`, tolerance ±1/255. The predecessor exported 22 ABI + 4 objc2
runtime globals = 26 (18 + 4 = 22 at initial W2-pre acceptance). Probe output has 23 JSON lines for 16 distinct checks:
15 passing checks and one explicit W2-demo-gated real-window e2e check. No actual
NSView, retained-object lifecycle or drawable presentation was tested by these
headless gates. `git diff --check` passed. No bb.edn, CLJC or Jolt source changed.

## Native layout 2

The layout query returns 1 by default and 2 when built with Cargo feature
`layout-2` (or `./tools/jolt-wgpu-build.sh build --layout-2`, producing
`build/native/<platform>/jolt-wgpu/lib/libjolt_wgpu_layout2.<ext>`). Handler registration can compare this value exactly. The first u32 of the
24-byte context descriptor selects the profile. Layout 1 retains the r4
records, capabilities and events. Layout 2 also accepts legacy descriptors
and frames. Run `JOLT_WGPU_LIBRARY=build/native/<platform>/jolt-wgpu/lib/libjolt_wgpu_layout2.<ext> jolt -Srepro -M:jolt test/dao/postgraphics/wgpu_dispatch_check.jolt`
to verify Jolt FFI dispatch against the native layout-2 library.

All fields are little-endian and packed. IDs keep r4's safe-integer domain.

| Descriptor | Layout-2 fields |
|---|---|
| Context | R4 with a u64 texture residency cap at offset 16. Zero disables the cap. Native retains no CPU recovery copies. |
| Texture | R4 shape. Formats 6–8 are depth24-plus-stencil8, R8 UNORM and RG16 float. Formats 10–19 follow v8. Usage bit 4 selects revision-guarded persistence for a single-mip, single-sample attachment. Offset 20 accepts sample count 1 or 4. Four-sample textures require render-attachment usage (2 or 6 with texture binding) and one mip. |
| Pipeline | 48-byte v2 prefix with legacy color/depth flags at bytes 8–11. Depth attachment 2 selects depth+stencil. Offset 12 is u32 sample count. Offsets 16 and 17 are blend and stencil mode. Offset 24 is u32 UTF-8 source length. Bytes 18–23 and 28–47 are zero. Legacy kinds 0–6 use r4 bindings and entry names. Builtin kinds 12–23 take an empty source. |
| Window handle | 40 bytes. The u64 display stays at offset 16. The u32 alpha mode is at offset 24 (0 opaque, 1 premultiplied, 2 postmultiplied), the u32 surface slot at offset 28, and bytes 32–39 are reserved zero. |
| Slot handle | Two u32s, version 2 and slot. Attach kind 2 creates a headless surface, kind 3 resizes, and kind 4 detaches. Slot 0 is the primary surface. |

Blend modes 0–9 are straight-alpha source-over, copy, additive, multiply,
screen, destination-in, destination-out, source-in, source-atop and
premultiplied source-over. Builtin UI output is premultiplied for modes 2–9.
Stencil modes 0–3 are disabled, equality test, equality test with increment,
and equality test with decrement. Stencil follows the depth load/store
operations. Clear initializes stencil to zero.

Layout-2 context requests and capabilities use compression bits 1 for BC, 2
for ASTC, and 4 for ETC2. The host translates them to and from wgpu device
features. Layout-1 contexts retain the WebGPU feature word.

Layout-2 capabilities begin with the r4 fields with version 2, then 19 one-byte
rows indexed by format code minus one, then the u64 residency cap and u64
accounted texture bytes. Row bits 0–2 mean enabled format, 4× MSAA and resolve.
Residency counts physical mip blocks and samples. Compressed uploads supply
a full mip in block rows, including any final partial logical block. Surviving views retain their texture residency and validation metadata
until the final view is destroyed. Layout-2 configured events append a
u32 surface slot. Presented events append u32 surface slot and surface epoch.

Frames retain the 12-byte r4 header and legacy render commands.

| Opcode | Payload following the u16 opcode | Placement |
|---|---|---|
| 0x15 | Source and destination IDs, then u32 x, y, width, height. Texture IDs select mip 0, single-mip view IDs select that mip, and source 0 selects the current surface. Copies into destination origin. | Outside passes |
| 0x16 | Single-sample resolve view ID | Before draw/bind commands in an MSAA color pass |
| 0x17 | u64 expected revision and u64 next revision | Before draw/bind commands in a persistent pass |
| 0x18 | u8 stencil reference | Inside render pass |
| 0x19 | Same six f32s as SET_VIEWPORT | Push inside render pass |
| 0x1a | Empty | Pop inside render pass |
| 0x1b | u32 surface slot | Immediately after frame header, optional |
| 0x1c | Five u64s in order. Current color view, depth view, history view, velocity view, expected history revision. Unused fields are zero. | After binding a post pipeline |
| 0x1d | u32 cascade count, then four 80-byte entries consisting of u64 depth view, f32 split depth, f32 bias, and column-major f32×16 world-to-shadow matrix. Unused entries are zero. | After binding the shadow pipeline |
| 0x1e | u64 persistent texture ID and u64 expected revision | Inside render pass |

A persistent clear uses expected revision zero. A load must match the current
revision. Both require a greater next revision and STORE. Partial repaint
uses the existing scissor command. A resolve into a persistent target uses
expected revision zero and advances the target revision even when the MSAA
attachment is discarded. Each pass can write at most one persistent target.
Revisions commit after successful queue
submission. Invalid combinations and stale revisions return -7. Unsupported
enabled-device features return -8.

| Builtin kind | Shader |
|---|---|
| 12 | Coverage, MSDF or RGBA glyphs. Packed12F local position, UV and tint, plus BIND_TEXTURE for the atlas. |
| 13, 14 | Rounded rectangle with solid or gradient fill and stroke. |
| 15 | Analytic rounded box shadow. |
| 16 | Color-write-disabled stencil geometry. |
| 17 | One separable Gaussian pass. Use explicit capture, horizontal blur, vertical blur and final masked composition passes. |
| 18, 19 | SSAO and depth-aware bilateral blur. Use a three-vertex fullscreen draw. |
| 20, 21 | TAA initialization and accumulation. Both write a revisioned target. Accumulation requires initialized history at the expected revision. |
| 22 | Cascaded directional shadow receiver. Matrix binding is MVP, model and world-to-view. PCF uses four taps. |
| 23 | Gradient paint over producer-supplied triangulated geometry. |

UI uniforms and gradient packing are defined in src/ui.wgsl. Gradient group 2
binds through BIND_LIGHTS with count 23, which covers two 560-byte paint
records plus padding. The producer supplies affine geometry, clip
tessellation and stencil references. Glyph effects.x selects atlas mode
(0–2) and effects.y is MSDF pixel range. Rectangle effects.x is stroke width
in pixels. Effects.z enables the local analytic clip. Effects.w selects inset
shadow. Blur uses shadow.xy for one texel step along the pass axis, effects.y
for blur radius, and fill for tint.

Projection parameters are defined in src/post.wgsl. SSAO options are
view-space radius, depth bias and strength. Bilateral options start with
depth falloff. TAA options are history weight and two-component UV jitter
correction. Velocity is current UV minus previous UV.

This is a fixed native binding profile. General v5 binding-table and compute
records and EDN-to-layout-2 lowering remain separate work.
