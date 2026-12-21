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

## Regression targets

Run `cargo test --release --features test-readback,test-panic` for the batch
capability matrix, headless pixel readback, context lifecycle and FFI checks.
The production build exposes the eight entry points in `exports.darwin`.
The test image also accepts fixture records through the Rust test adapter.

## Batch feature words

Word 1 retains the v1 WebGPU bit positions by mapping flags by name.
The implicit wgpu 31 core feature stays off the wire. Native word 0
reserves bits 44 and 45. Enabling bit 63 on supporting devices permits
compact upload rows. Other devices keep 256-byte row alignment.
