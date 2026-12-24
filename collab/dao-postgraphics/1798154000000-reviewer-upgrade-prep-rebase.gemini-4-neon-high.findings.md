Completed-GMT: 2026-12-24 16:32:23 GMT
Completed-Local: 2026-12-24 23:32:23 +0700
Coding-Agent: agy (Independent Cross-family Reviewer)
Model: gemini-4-neon-high
Session-ID: agy-1798154000000-upgrade-prep-rebase-review

# Task: wgpu 31.0.1 upgrade-prep rebase review (origin/feat/wgpu-upgrade-prep @ eca9c00f onto master e67feaf11)

Role: Adversarial Code Reviewer and Security Auditor. Read-only. Prior reports
(1797736600000 prep findings, 1798150000000 rebase findings) treated as untrusted
and re-verified against repository evidence.

## Verdict: READY (for its stated purpose: gated post-U7 merge prep)

No P0, P1, or P2 findings. Four P3 notes below are hardening/documentation items,
not blockers. The rebase preserves v1 feature words, submission semantics, and the
U7 post-retirement architecture. Master pin `=29.0.4` remains untouched (no master
files in the diff).

## Scope check (checklist 5)

`git diff e67feaf11..eca9c00f --name-only`: 18 files — 16 under
`native/jolt-wgpu/` (Cargo.toml, Cargo.lock, README.md, 5 probe files, 7 src
files) + 2 collab findings md. Zero diff lines in `src/` (all Clojure/jolt code),
`native/jolt-wgpu-codec/`, `docs/`, `tools/`. `native/jolt-wgpu/exports.darwin`
identical to master. Branch `native/jolt-wgpu/src` tree == master tree: no
`legacy.rs`, no `batch/execute.rs` (U7 retirement respected), `build.rs` untouched.
Brief's headline numbers (19 files / 483+/183-) slightly off vs measured
(18 files / 479+/158-) — data correction only, all files accounted for.

## U7 architecture preservation (checklist 1)

- Batch-only export surface: `nm -gU libjolt_wgpu.dylib` (worktree
  `target/debug/`) shows exactly the 8 `exports.darwin` symbols, all defined (T):
  `_jolt_wgpu_abi_version`, `_attach_surface`, `_close`, `_detach_surface`,
  `_last_error`, `_open`, `_poll_facts`, `_submit_batch`. No legacy/texture ABI
  revival anywhere in the diff.
- Generic object tables untouched; no cfg revival; `src/batch/execute.rs` and
  `src/legacy.rs` remain deleted. `simulator-gates` (Cargo.toml:22) is inert in
  master already (U7's legacy.rs removal took its only consumer) — branch keeps
  master's state exactly (P3-4, cleanup candidate, not a regression).
- No hunk reintroduces a retired path: the only "U7-deleted" touches are the
  dropped hunks analyzed below — correctly dropped.

## Feature words (v1) and submission semantics (checklist 1, 6)

- `src/batch.rs:707-725` `WEBGPU_V1`: the 18 v1 WebGPU flags mapped by NAME to
  v29 wire positions (index i = word1 bit i). v31's inserted
  `CORE_FEATURES_AND_LIMITS` (WebGPU bit 0 in v31) is not in the table => never on
  the wire; `src/batch/ffi_tests.rs:480` asserts
  `feature_words(flag | CORE_FEATURES_AND_LIMITS) == words` for every pin.
- `src/batch.rs:732-740` `feature_words`: word0 = `features_wgpu.bits() &
  !RETIRED_NATIVE` (masks v31-reassigned Vulkan bits 44/45), word1 = name-mapped
  v1 bits. `requested_features` (742-763) refuses bits 44/45 and any web bit >= 18.
  Word ORDER preserved (native first) in `ready_fact` (520, 563).
- Submission: `src/replay.rs:239-257` — `queue.submit` now `Option`; `None`
  refuses BEFORE sequence advance/watermark/completion registration with
  `Refusal::new(REFUSED, REASON_VALIDATION, detail)`; `Some(index)` keeps
  irrevocable-acceptance semantics and pushes any popped async error as
  `FACT_DIAGNOSTIC` (314-320). Test
  `rejected_submission_leaves_no_watermark_or_readback` (ffi_tests.rs:466-490)
  asserts sequence==0, empty awaiting, single REFUSED fact, and a clean retry.
  `ACCEPTANCE_UNKNOWN`/`FACT_ACCEPTANCE_UNKNOWN` constants retained ABI-only
  (batch.rs:42,60) — no native path produces them under wgpu 31; warp.rs:255
  tolerance retained for DX12 lanes.
- `deliver` (`src/batch.rs:1109-1169`): fallible `get_mapped_range` mapped into
  `FACT_READBACK_FAILED`; `drop(view)` before conditional `unmap()` — no
  unmap-while-viewed UB.
- Row pitch: `src/replay.rs:1019-1040` — `UNRESTRICTED_BYTES_PER_ROW` present =>
  COPY_BUFFER_ALIGNMENT stride, else 256 (v1 parity); deferred feature not
  auto-requested. `stage()` now fallible (398-414), every call site `?`-propagates.
- #9351: `build_pipeline` (replay.rs:1784-1801) emits `Option<VertexBufferLayout>`
  preserving slot order; empty layouts stay empty; attribute failure propagates
  via `collect::<VResult<_>>()?` before `map(Some)`. New v31 struct fields
  supplied as identity/default everywhere required
  (`texture_binding_view_dimension: None`, `swizzle: Default::default()`).
- Strict mode: `src/lib.rs:24-27` removes `InstanceFlags::STRICT_WEBGPU_COMPLIANCE`
  from the batch instance descriptor. Verified against vendored
  `wgpu-types-31.0.1/src/instance.rs`: 31.0.1's `InstanceFlags::default()`
  (`from_build_config()`) does NOT include STRICT, so this is defensive; it only
  changes behavior on Windows where the `from_env` constructor could otherwise
  import `WGPU_STRICT_WEBGPU_COMPLIANCE` from the environment. Preserves v29
  non-strict semantics. `color_space: Default::default()` in
  `src/surface.rs:193` resolves to `SurfaceColorSpace::Auto`, which upstream
  documents as reproducing wgpu's historical (v29-era) behavior — correct choice.

## Spot-check of dropped pre-U7 hunks (checklist 2)

Compared original implementation fb3abff48 (parent 3376b6579) against the
rebased tree for the three named files plus the two deleted legacy files:

- `lib.rs`: original hunk (STRICT flag removal) verbatim identical in rebase —
  nothing dropped ("merged cleanly" confirmed).
- `replay.rs`: original's only hunk (pre-U7 parity `submit()` `index.is_none()`
  check, pre-U7 replay.rs:573-580) touched the U7-deleted parity replay shim.
  Nothing survives on master (`fn submit`/`target_revisions` absent post-U7);
  the surviving submission point (`execute`, branch replay.rs:239-257) carries
  the equivalent None-refusal. No migration lost.
- `surface.rs`: original migrated `AcquiredFrame`'s `texture.present()`; the
  rebase dropped that hunk because U7 deleted `AcquiredFrame` and the surface
  presentation path (branch has zero `AcquiredFrame` hits; master's only direct
  `frame.present()` — replay.rs:285 — IS migrated in the rebase:
  `catch_unwind(|| c.queue.present(frame))`, replay.rs:278). All remaining
  surface.rs hunks (color_space, two `format_capabilities` fixtures, the new
  `metal_transparency_requires_premultiplied_support` test) apply verbatim.
- `src/batch/execute.rs` (deleted by U7): all 11 migration hunks (Option submit,
  present, post-submit diagnostic, fallible stage + 3 call sites, 2
  texture_binding_view_dimension fields, feature-dependent pitch, swizzle, Option
  vertex layouts) are present verbatim in the rebased replay.rs — the failure
  case `|| "native submission rejected"` text and line structure match hunk for
  hunk; the rebase transplanted the executor body wholesale.
- `src/legacy.rs` (deleted by U7): 3 hunks (texture descriptor default, two
  simulator-gates cfg scopings) correctly dropped — master has no legacy.rs and
  zero `chez_test_poll_hold` references; nothing surviving needs them.
- `src/context.rs`: original's 41-line migration (layout-1 feature decode via
  `requested_features`, depth/headless texture fields, mesh vertex layouts,
  readback Option-submit + fallible mapping) all applied to pre-U7 context API
  that U7 removed/moved — branch context.rs has no feature-layout decode and no
  render/readback submit of its own; the equivalents live in batch.rs/replay.rs
  where they ARE migrated. Nothing lost.
- Bonus proof: the whole crate compiles from a pristine target dir (cold build
  below), which is impossible if any REQUIRED v31 API migration had been dropped.

## Re-run gates (checklist 4) — worktree /Users/sto/workspace/datomworld-wgpu-upgrade-prep @ eca9c00f

- `cargo build --locked`: Finished (warm) + independent cold build with
  `CARGO_TARGET_DIR=/tmp/jolt-wgpu-review-target`: "Finished `dev` profile in
  30.41s", exit 0.
- `cargo test --locked --all-features`: 94 passed / 0 failed / 0 ignored,
  matching the findings exactly — lib 18, capability matrix 36, lifecycle 19,
  headless readback 19, shared mesh 1, plane media 1; the two binary harnesses
  (android probe, p1 mac demo) ran 0 unit tests as expected.
- `cargo test --locked --features test-readback --test batch_abi_capability_matrix
  -- abi_planes_nv12_and_p010 --nocapture`: BOTH leases ran on Apple M1 Pro /
  Metal (base + `UNRESTRICTED_BYTES_PER_ROW` optional lease);
  `nv12_max_delta:0, p010_max_delta:0` — first-hand confirmation of the plane
  claim.
- `cargo run --locked --bin android-gpu-probe`:
  `render=PASS size=64x64 rgba=[255,0,0,255] bytes=16384
  checksum_fnv1a64=79d66447807a4325` — matches the committed claim verbatim.
- `jolt -Srepro -M:jolt:jolt-test test/dao/nao/wgpu_batch_check.jolt` with
  `JOLT_WGPU_BATCH_LIBRARY` = the branch dylib: P3U2_JOLT_CHECK emitted 32 events
  — 1 ready, 9 dispatched, 9 submitted, 9 completed, 2 readback-ready,
  1 presented, 1 closed. Matches the 9/9 claim; this is also a live CLJ-to-FFI
  behavioral proof that the 8-symbol ABI is intact end-to-end.
- Skipped per brief (hardware/window lanes, corroborated only as committed in the
  findings + commit message, not independently re-run): P1 mac demo 12/12 WGSL
  hashes pixel PASS (`demo/p1_mac.mjs` exists; its Rust sources' changes verified
  in the diff), Android hardware, Windows/DX12 WARP.
- Cargo.toml (checklist 3): `wgpu = "=31.0.1"`, `naga = { version = "31",
  features = ["wgsl-in"] }`; features section (`default`, `test-readback`,
  `simulator-gates`, `test-panic`) and the windows dev-dependency identical to
  master — no predecessor features, no new platform deps declared. Cargo.lock:
  wgpu/wgpu-core/wgpu-hal/wgpu-types/naga/wgpu-sync all 31.0.1 (checksum
  317ad732...); +10/−5 packages are all upstream wgpu 31 graph changes
  (naga-types, wgpu-sync, wgpu-core-deps-*, objc2-core-graphics/io-surface = the
  #9819 macOS loading work, macro_rules_attribute/pastey = upstream macro
  reshuffle; removed gpu-descriptor*/hexf-parse/foldhash).

## Prior-findings claims vs measurement

| Claim (1798150000000 / 1797736600000) | My re-verification |
| --- | --- |
| cargo 94/0F incl. matrix 36 / lifecycle 19 / headless 19 | Confirmed: 94/0F, same per-binary split |
| NV12 & P010 max delta 0 | Confirmed: both leases, delta 0 on Metal |
| batch dispatch 9/9 via jolt; 32 events | Confirmed: 9/9, 32 events |
| android-gpu-probe PASS + checksum | Confirmed byte-for-byte |
| default dylib exports exactly 8 ABI symbols | Confirmed via nm -gU == exports.darwin |
| 7 conflict resolutions (incl. dropped legacy hunks) | Confirmed correct per field: no lost migration, no legacy revival |
| v1 feature words / reserved 44-45 / bit 63 pitch on the wire | Confirmed in code, tests, and README |
| master pin unchanged, prep only | Confirmed: zero master files in diff |

## Findings

P3 | native/jolt-wgpu/src/batch.rs:707-763 + src/batch/ffi_tests.rs:464-484 |
`v1_feature_positions_survive_wgpu_31` pins only native bits 29/30/31/63 (and
rejects 44/45) and 5 of 18 web positions. `feature_words` trusts the raw
`features_wgpu.bits()` layout for every OTHER native bit, so a hypothetical
future upstream move of any unpinned v1 native bit would be reported SILENTLY
wrong on the ready-fact wire (input side would refuse loudly). Today's build
cannot detect that class. | Extend the test to a full round trip:
`requested_features(feature_words(f)) == f` for every flag in WEBGPU_V1 plus the
native representatives (or build word0 from an explicit name->bit table like
WEBGPU_V1 instead of raw bits), so any positional drift fails the suite. |

P3 | native/jolt-wgpu/src/batch.rs:570 | `shared_device` dedup key
`features.bits().0` now depends on wgpu 31's composed bitflags layout.
Internal-only (in-memory registry HashMap, never on the wire, consistent within
one build) — no functional defect; noted because the same upstream shift
assumption as P3-1 silently invalidates cache hits after a future bump. | Key on
`(features.features_wgpu.bits(), features.features_webgpu.bits())` or keep as-is
with a comment; fold into the P3-1 hardening. |

P3 | docs/design/dao.nao.wgpu.md (untouched by branch) | §6.5/§6.6 still
describe the pre-upgrade submission flow (error-scope isolation producing
`ACCEPTANCE_UNKNOWN`, 256-byte pitch, `SurfaceTexture::present`). Native code no
longer produces FACT_ACCEPTANCE_UNKNOWN (constants retained ABI-only,
batch.rs:42/60), and the batch instance clears STRICT_WEBGPU_COMPLIANCE. Docs
will contradict the code once the merge lands. | Merge-time doc sync: record the
upgrade outcome in §6.5, the None-refusal / FACT_DIAGNOSTIC semantics in the
batch submission section, and the strict-mode decision. |

P3 | native/jolt-wgpu/Cargo.toml:22 | `simulator-gates` feature is inert —
declared, referenced nowhere (its only consumer, legacy.rs's chez_test_poll_hold
hook, died with U7). Pre-existing master state, faithfully preserved; the
original prep's iOS-simulator check is correctly NOT re-claimed post-rebase.
Harmless, but it advertises a capability that does not exist. | Remove the
feature declaration at merge (or document it as reserved), and trim the README's
iOS-related gate text if any survives. |

## Statement

The rebase is correct and complete for its declared purpose (post-U7 gated
upgrade prep): every migration the surviving tree needs is present, every dropped
hunk touched code U7 already deleted, the ABI wire format is byte-compatible with
v1 on Metal (feature words both directions, 8 export symbols, batch dispatch 9/9
end-to-end through the Clojure caller), and all re-runnable gates reproduce the
claimed numbers. READY. Merge remains gated post-U7 per the original brief; the
hardware lanes (Windows/DX12 WARP, Android, mac demo pixel gate, iOS sim) remain
the responsibility of the owning rounds listed in the original findings.