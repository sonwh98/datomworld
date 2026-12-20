Completed-GMT: 2026-12-19 23:46:06 GMT
Completed-Local: 2026-12-20 06:46:06 +0700
Coding-Agent: codex
Model: gpt-6.2-sol

# P3 U2 native batch ABI and Jolt handler

Branch `feat/p3-u2-seam-ffi`. This round was interrupted and resumed.
The first recovery action preserved and pushed WIP
`b2431b01bd1fdbb900b5b0862771ff53e384be96`. The existing branch and its
three documentation changes were retained. No reset, restore, clean or
master update. Shiva received an explicit list of 122 build inputs and
fixtures, checked against the archive contents.

## Contract and reader

[The crate README](../../native/jolt-wgpu/README.md) specifies the fixed-width
signatures, bounds, payload layouts, handle lifetime and result codes.
The default dylib has exactly the eight `jolt_wgpu_*` exports in
`exports.darwin` plus the four RawWindowMetalLayer runtime symbols, checked
with `nm -gUj`. Legacy entry points are isolated behind `legacy-abi` and
`layout-2` for existing clients. The layout-2 library passed cargo check.

U1's independent `jolt-wgpu-codec` validates the complete copied DWGB batch.
`batch/flat.rs` lowers decoded fields to the native operations. U0's DWG0
reader remains behind `test-readback` for the older matrix. Both paths use
the transactional executor. A native handler dispatch sends one sequenced
command including its uploads and steps. Every accepted sequenced batch
gets one queue submit. A zero-request physical release is local cleanup
without a queue sequence. A logical release waits for shared retirement
before that cleanup. Release then put preserves the new binding. The
opposite order removes it.

ABI calls serialize across a pool of shared instances and devices keyed by
feature set. Mapping callbacks deposit data into context-local inboxes.
Poll copies whole records at increasing offsets and leaves the first short
record untouched, including for capacity zero. Readbacks carry tight pitch
and padded stride. The shared byte adapter restores zero padding for the
existing stream contract. Close waits for GPU progress, settles the watermark
before closed and leaves outstanding records available for draining.

A definite refusal never publishes a partial transaction. A queue-call error
isolates the epoch as acceptance unknown. A successful submit is recorded
before presentation, including injected presentation failure. The same
submit call owns acquisition through present. Panic becomes −99 and a bounded
thread-local diagnostic. The Jolt adapter uses shared status evidence for
refusal, retryable capacity, outdated surface, unknown acceptance and loss.
Only non-presenting work stalls for a later identical retry. Closing refuses
any outstanding stalled dispatch.

## Shared-core divergence audit

| Responsibility | Owner and check |
|---|---|
| Device selection, facts cursor, admission and owned writer | `device.cljc` factors the portable constructor out of the facade. Jolt supplies constructor functions for installed native backends. |
| Ingress and receipt | Both web and Jolt call `boundary/append-command!` for defaults, readiness and validation, then the existing admission path. |
| Plans, hazards, quarantine, revision checks, duplicate writes, bounds, clears, stubs, ledger and retirement | Existing shared command, boundary and ledger. No Jolt versions of these algorithms. Rust checks native ranges, usage, hardware limits and wgpu validation. |
| Dispatch and settlement | The shared effect carries the resolved plan and correlation. Both hosts use shared correlation, presentation, destruction and teardown evidence. Both reduce through `boundary/event`. |
| Transport | `batch_abi.cljc` maps physical IDs, serializes through U1, decodes records and maps statuses to evidence. Jolt owns byte copies, FFI calls, surface bindings and progress. Web retains browser objects and callbacks. |

The shared reducer's existing transition rules and test sources are unchanged.
Web dropped its local ingress and correlation code. The new Jolt integration
check is separate from the eight-suite lane.

## Layout-2 coverage

Names omit the common `jolt_wgpu_` prefix. The original inventory is
`native/jolt-wgpu/exports-legacy.darwin`. Coverage describes the code paths,
with hardware and presentation limits below.

| # | Previous export | Batch path or retirement |
|---|---|---|
| 1 | attach_surface | Host attach binds a numbered slot. Surface configure sets generation and extent. |
| 2 | create_buffer | Resource put buffer → apply_buffer |
| 3 | create_context | open → ready with fresh epoch |
| 4 | create_pipeline | Program WGSL and layout, then derived render or compute pipeline on pass |
| 5 | create_sampler | Inline sampler in a pass binding, no standalone handle |
| 6 | create_texture | Resource put texture → apply_texture |
| 7 | create_texture_view | Binding or attachment subresource → make_view |
| 8 | destroy_context | close, drain through closed |
| 9 | destroy_resource | Resource release, pinned retirement and physical destroy effect |
| 10 | detach_surface | Surface detach retires configuration. Host detach or context close releases binding. |
| 11 | device_epoch | Ready and lost epoch, query retired |
| 12 | enable_extensions | Required feature words on open, midstream toggle retired |
| 13 | extension_bits | Ready carries available and enabled feature words |
| 14 | last_error | Bounded TLS last_error plus status-to-evidence conversion |
| 15 | layout_version | abi_version, transport only |
| 16 | poll | poll_facts → shared reducer and facts writer |
| 17 | query_capabilities | Ready adapter, limits, formats, features and shared budget |
| 18 | resize | Surface configure with greater generation |
| 19 | submit_frame | Pass with uploads, steps and optional present in submit_batch |
| 20 | write_buffer | Buffer patch or inline buffer upload |
| 21 | write_texture | Texture put, patch or inline image upload |
| 22 | write_texture_region | Texture patch or upload carries mip, origin, extent, aspect and layout |

## U0 review dispositions

1. Open and ready use both full u64 words. Ready also reports both adapter
   words. U0 probes now share the full descriptor. The test rejects an
   undefined high WebGPU bit, compares available words to the adapter and
   prefers native bit 62 when present. Shiva completed the high-bit open.
2. Submitted facts use reserved delivery, including upload-only work.
   Ordinary refusal and diagnostic records have a byte ceiling.
3. Busy close returns −10 and preserves the handle. Invalid or already closed
   close returns −2. Submit after close returns −3.
4. Removed the inaccurate literal case count from the status marker.
   Counts below come from the test harness.

The crates.io 29.0.4 lookup returned HTTP 403. The facade changelog delta
could not be confirmed, so the exact wgpu pin remains 29.0.0.

## Verification

Both hosts ran `cargo test --offline --locked --manifest-path native/jolt-wgpu/Cargo.toml --features test-readback`
with `--lib batch::ffi_tests -- --nocapture` in isolation and `-- --nocapture`
for the full run, including the generated 13-frame plane fixtures.

| Host and adapter string | Isolated | Full | Failures |
|---|---:|---:|---:|
| darkstar, Apple M1 Pro / Metal / (empty driver fields) | 7 | 137 | 0 |
| shiva, NVIDIA GeForce RTX 4070 SUPER / Vulkan / NVIDIA 580.196.07 | 7 | 137 | 0 |

Full harness counts in Cargo order were 22, 0, 0, 22, 40, 23, 1, 1, 28
on each host. These are executions. Several probe binaries include the shim
and rerun its unit tests. The isolated count is the seven distinct new ABI
tests. Early Metal verification exposed the old null-descriptor diagnostic
mismatch. The unified open entry now passes that check.

Shiva run directory `/home/sto/ci/p3-u2-iFc7Mk`. For each run,
`journalctl -k -b 0 --no-pager` filtered on `NVRM|Xid` produced 37 lines
before and 37 after. Both full snapshot diffs were empty. Zero new matching
kernel lines.

| Additional check | Result |
|---|---|
| Pinned Jolt Chez 45fe5194b76c25bb94175b9eb3bff122916c82a8, eight suites | 142 tests, 5,095 assertions, zero failures or errors, unchanged |
| Jolt word, flat codec, open-gpu | 12 tests, 1,430 assertions, green |
| JVM dependency, boundary, command, open-gpu | 76 tests, 710 assertions, green |
| Node CLJS command, boundary, word, web, terminal, composer | 88 tests, 724 assertions, green, zero compiler warnings |
| Chez → production Metal dylib | Buffer bytes, compute, offscreen render and presentation, 3×2 texture readback with 256-byte stride, close, and public headless open passed |
| Formatting and lint | Changed Rust files passed rustfmt. Production library passed clippy with warnings denied. Test clippy had no batch-source warnings. |

Crate-wide fmt check still reports pre-existing formatting in untouched
`context.rs`, `headless_readback.rs`, `w0a_capability_matrix.rs` and
`win32_demo.rs`. Test builds retain predecessor warnings.

## Crossings and bytes

Isolated runs, including refused byte prefixes, empty polls and close drain.
Poll counts vary with callback timing. The reopen and optional high-feature
contexts are broken out. Numbers are from P3U2_CHECK through each close.

| Test or context | Submit crossings | Batch bytes | Shiva polls | Metal polls |
|---|---:|---:|---:|---:|
| Dispatch, all strict prefixes, short output, release order | 139 | 9468 | 6 | 7 |
| Fresh epoch, stale submit | 1 | 65 | 2 | 2 |
| Injected loss | 2 | 132 | 3 | 3 |
| Present failure after acceptance | 2 | 165 | 3 | 3 |
| Capacity stall and identical retry | 3 | 259 | 3 | 3 |
| Feature words and pointer checks | 0 | 0 | 2 | 2 |
| High-feature context | 0 | 0 | 2 | — |
| Panic and busy close | 1 | 16 | 2 | 2 |
| Upload-only and invalid tail | 3 | 287 | 2 | 2 |

Outside those measured intervals the dispatch test also submits a 16-byte
batch after close. The pointer test calls submit once with null and length
one (zero readable bytes), and poll once with aliased outputs. Neither
invalid pointer call enters the byte counters. Open, attach, detach, close
and diagnostic calls are separate from submit and poll counts.

## Scope

Loss and present failure use test-only injection. The adapters executed real
GPU work. The presentation test uses an offscreen binding. Live desktop
window presentation, mobile builds, physical device loss and scanout were
not verified. Native external imports still require a provider and return an
explicit unsupported result. Explicit power or limit selection currently
returns not-found. Jolt callers drive progress with poll! between appends.

## 2026-12-20 (+07) — post-merge P3 review follow-up

The production Darwin inventory matches all 12 symbols from `nm -gUj`
(eight ABI entries and four RawWindowMetalLayer globals). The separate
predecessor list matches all 22 entries in `exports-legacy.darwin`.

Invalid and closed handles (−2, −3) terminate with closed. Device loss (−9)
remains distinct from unsupported open (−7). A contained submit panic (−99)
emits dispatched and acceptance-unknown. The Jolt regression injects that
status and verifies a ready device, an unknown request and successful later
submission evidence. Only −8 adds loss to the unknown-acceptance sequence.
The CLJC header records why hosts share the mapping.

Focused JVM passed 71 tests and 1,934 assertions. Node CLJS passed 72 tests
and 1,947 assertions with zero compiler warnings. The pinned Chez batch check
and all 137 darkstar Metal Cargo test executions passed. No Rust changed,
so Shiva was omitted as requested.
