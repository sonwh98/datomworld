Created-GMT: 2026-12-10 05:26:22 GMT
Created-Local: 2026-12-10 12:26:22 +07
Coding-Agent: codex
Model: gpt-6.2-astra
Prior-Design-Signoff-Session-ID: 01a25c33-36a3-7fe2-90a7-c6b2cb515f62

# Task: Lead System Architect Review — `dao.postgraphics` v10 Phase 1 & Phase 2 Implementation

Role: Lead System Architect
Implementers:
- Model: gemini | Phase 1 (`403b45d7`) and Phase 2 (`26311484`) on `feat/postgraphics-v10-phase1` and `feat/postgraphics-v10-phase2`

## Constraints
- **Read-only review.** Do NOT modify any files or run git write commands.
- All paths below are relative to your current working directory (`/Users/sto/workspace/wt-postgraphics-v10-p2`), which is checked out at `feat/postgraphics-v10-phase2` (`26311484`).
- Base `master` commit is `59774ab1`.
  - **Phase 1 diff:** `git diff 59774ab1..403b45d7` (commit `403b45d7`)
  - **Phase 2 diff:** `git diff 403b45d7..26311484` (commit `26311484`)
  - **Combined diff:** `git diff 59774ab1..26311484`

## Authoritative Specification
Read `docs/design/dao.postgraphics.v10.md` — specifically:
- §1–§2 (Layout-2 binary protocol, explicit-unit retirement, host parity, async event lifecycle)
- §3 (Phase 2: logical residency & zero CPU retention, local-space geometry decoupling, disjoint resource buckets & child-view-first quarantine, pinned LRU eviction waiting for GPU retirement, per-draw sampler descriptors & 1-mip view clamping, atlas sub-rect lifecycle & `write-texture-region` with target-revision checks)
- §7 (Verification Matrix for Phase 1 and Phase 2)

## Changed Files Under Review
**Phase 1 (`59774ab1..403b45d7`):**
- `src/cljc/dao/postgraphics/binary.cljc`
- `src/cljc/dao/postgraphics/wgpu_renderer.cljc`
- `src/cljc/dao/postgraphics/mock_wgpu.cljc`
- `src/jolt/dao/postgraphics/wgpu.jolt`
- `src/cljs/dao/postgraphics/web.cljs`
- `src/cljd/dao/postgraphics/flutter.cljd`
- `native/jolt-wgpu/src/{context,events,lib,replay,surface}.rs`
- `test/dao/postgraphics/{binary_test,wgpu_renderer_test}.cljc`

**Phase 2 (`403b45d7..26311484`):**
- `src/cljc/dao/postgraphics/path.cljc`
- `src/cljc/dao/postgraphics/lowering.cljc`
- `src/cljc/dao/postgraphics/wgpu_renderer.cljc`
- `src/cljc/dao/postgraphics/mock_wgpu.cljc`
- `native/jolt-wgpu/src/lib.rs`
- `test/dao/postgraphics/wgpu_renderer_test.cljc`

## Verified Checks (Already Executed by Orchestrator)
- Clojure postgraphics test suite (`clojure -M:test -r 'dao\.postgraphics\..*'`): **290 tests, 52,459 assertions, 0 failures, 0 errors**.
- Rust unit tests (`cargo test --lib --features layout-2` and `cargo test --lib` in `native/jolt-wgpu`): **15 passed, 0 failed** in both profiles.
- **Known unrun check:** `native/jolt-wgpu` headless GPU readback probe (`probes/headless_readback.rs`) was not run in the sandboxed environment (no GPU adapter access).

## Specific Audit Focus Areas
Please inspect the implementation against every normative invariant in `docs/design/dao.postgraphics.v10.md` for Phase 1 and Phase 2, paying particular attention to:
1. **Layout-2 binary framing, opcodes, & Rust/Jolt/JS/Dart host parity:** Opcode IDs, struct layouts, alignment/endianness, explicit-unit retirement (`queue-submitted` / `work-done` / `device-lost` / `surface-lost`), and cross-host parity across `binary.cljc`, `wgpu.jolt`, `web.cljs`, `flutter.cljd`, and `native/jolt-wgpu`.
2. **Residency & zero CPU retention:** Logical identity (`texture-key` / `buffer-key`), ensuring pixel/vertex byte arrays are not retained in renderer state after upload/discard, and clean handling of `discard-resources` / lost events.
3. **Disjoint buckets, quarantine, & child-view-first destruction:** Ordering of `destroy-texture-view` before `destroy-texture`, failure handling if either child view destroy or parent destroy fails or races, and strict isolation between live, pending, and quarantined resource buckets.
4. **Pinned LRU eviction & retirement gating:** Verification that in-flight/pinned resources are never evicted prematurely, that `evicting-bytes` / memory budget accounting cannot double-count or stall indefinitely, and that pre-encode suspension (`:awaiting-eviction`, `:awaiting-atlas-write`) resumes cleanly on retirement/completion.
5. **Atlas lifecycle & `write-texture-region`:** Reader tracking, arrival-time competing-writer / `:target-revision-mismatch` handling, atlas-lost propagation, and Rust/mock parity for `write-texture-region` and sampler/view creation.
6. **Local-space geometry decoupling & per-draw samplers:** Transform-decoupled image/path geometry, singular-transform no-op handling, per-draw sampler descriptors, and 1-mip view clamping.
7. **Phase 1 & Phase 2 Verification Matrix coverage:** Any spec-mandated edge cases or failure modes missing from `binary_test.cljc`, `wgpu_renderer_test.cljc`, or `native/jolt-wgpu` tests.

## Required Output Format
Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then provide:
1. Verdict (`APPROVED`, `APPROVED WITH CONDITIONS`, or `CHANGES REQUESTED`).
2. Any findings in exact format: `severity | file:line | invariant/evidence | recommended correction` (using severities `BLOCKER`, `MAJOR`, `MINOR`, or `NIT`; or explicitly state `None` if there are no findings).
3. Brief confirmation summary covering Phase 1, Phase 2, and readiness to proceed to Phase 3.
