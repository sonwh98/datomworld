Created-GMT: 2026-12-14 10:41:51 GMT
Created-Local: 2026-12-14 17:41:51 +07
Coding-Agent: qwen
Session-ID: e6420bc7-16cb-4914-8aff-5ee7505ef1ee
# Task: p0-baseline-fixes-and-measurements-r2
Role: DaoGUI and Postgraphics Frontend Engineer
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-14 17:40:34 +07 | Status: active | Rationale: Track B P0 worktree triage, four baseline correctness fixes, and P0 baselines
- Status-Event: 2026-12-14 17:41:51 +07 | Model: gpt-6.2-sol | Status: failed | Rationale: Codex CLI hit usage limit until 18:28 +07 (thread 01a27424-3c03-7c82-8efe-d673867e94e8)
- Model: qwen4-max | Assigned: 2026-12-14 17:41:51 +07 | Status: active | Rationale: Local flat-rate Qwen subscription, independent of Track A (glm-5.4)

Execute Track B of P0 (§8 and §9) of `docs/design/dao.postgraphics.v11.md` in `/Users/sto/workspace/datomworld-pg-v11-p0-baseline`.

Read first:
- `docs/design/dao.postgraphics.v11.md` (§5.1, §6.4, §8, §9)
- `docs/agents/build-n-test.md`
- `collab/dao-postgraphics/1797244813249-p0-worktree-inventory.md`
- `collab/dao-postgraphics/1797244813249-p0-worktree-diffs.patch`

## Part 1 — Worktree Triage Report
Inspect the worktree inventory and uncommitted diff patch (plus `git show dca4f272` for `datomworld-pt-acquire` which is in the git object store).
Write `collab/dao-postgraphics/1797244911540-p0-worktree-triage.md` summarizing every postgraphics worktree (`wt-postgraphics-*`, `datomworld-pt-*`, `.codex/worktrees/postgraphics-*`) with its HEAD, status, diff summary, and recommended disposition (already in master / cherry-pick candidate for P0 / stale-delete candidate / keep-for-later).
**Do NOT delete any worktree or modify any worktree outside `/Users/sto/workspace/datomworld-pg-v11-p0-baseline`.**

## Part 2 — Four P0 Baseline Correctness Fixes
Freeze old wire growth: **do NOT add new wire opcodes or kinds**. Apply only the four targeted P0 correctness fixes below, with focused tests for each:

1. **Near-depth clip**:
   - Inspect `src/cljc/dao/postgraphics/math.cljc`, `src/cljc/dao/postgraphics/raster.cljc`, and `test/dao/postgraphics/*` to locate near-depth clipping issues.
   - Fix homogeneous 3D near-plane clipping (`0 <= z <= w`, `w <= epsilon` guard before division, consistent attribute interpolation, no double depth remap) and add focused unit tests.
2. **Mac windowed portable demo**:
   - Inspect `demo/postgraphics_mac.jolt`, `src/jolt/dao/sdl3/sdl3.jolt`, `native/jolt-wgpu/src/surface.rs`, and commit `dca4f272` (`Prepare the macOS demo first frame before showing its window`, plus relevant parts of `postgraphics-v10-complete` / `postgraphics-v10-native` in the diff patch if strictly needed for Mac windowed demo correctness without wire growth).
   - Land the correctness fix so the Mac windowed portable demo initializes and presents cleanly without a blank/white first frame or acquire failure, and verify it locally.
3. **Jolt `jolt_wgpu_device_epoch` u32 return**:
   - Fix `src/jolt/dao/postgraphics/wgpu.jolt` line 69 (`[:int64] :int64` -> `[:int64] :uint32` matching `native/jolt-wgpu/src/lib.rs:150` `pub extern "C" fn jolt_wgpu_device_epoch(ctx: i64) -> u32`), check any callers, and verify `test/dao/postgraphics/wgpu_dispatch_check.jolt` (adding/updating an assertion if needed).
4. **Flutter `:auto` honesty**:
   - Inspect `src/cljd/dao/postgraphics/flutter.cljd`, `src/cljd/dao/postgraphics/flutter/gpu.cljd`, and `test/dao/postgraphics/flutter_test.cljd` (also inspect the `postgraphics-v10-hosts` diff in the patch for context, keeping strictly within P0 scope).
   - Fix `:auto` so it probes actual GPU initialization and whole-frame support; on definite pre-submit GPU unavailability or failure, selects software ONLY if software covers the whole frame and reports the reason and selected backend, otherwise refuses. Explicit `:gpu` fails visibly. Never replay uncertain GPU work or report an empty frame as success. Add/update focused CLJD tests.

## Part 3 — P0 Baselines (§9)
Capture reproducible P0 baselines in `collab/dao-postgraphics/1797244911540-p0-baselines.md` (recording hardware, OS, runtime versions, git SHA, exact commands, and raw measured metrics). Keep any benchmark driver scripts under `bench/` or `collab/dao-postgraphics/` cleanly without polluting production namespaces or adding old wire kinds:
1. **Sparse UI admission baseline (§9)**:
   - Warm a balanced 10,000-node tree, change 3 leaf transforms per frame at 120 Hz for 10,000 frames on **CLJS** and **Jolt** (including validation and root hashing; report allocations, cache misses, and warm p95).
2. **Heterogeneous game admission baseline (§9)**:
   - Warm a 10,000-node scene, then update 2,000 dynamic entity transforms and 100 skinned rigs per frame at 120 Hz for 10,000 frames via owner-local scratch and sealed pose fields on **CLJS** and **Jolt** (time assembly, validation, sealing, local publication; report warm p95, allocations, post-GC live bytes, and lazy digest vs. full canonical check).
3. **Flat W2 packing rehearsal (§9)**:
   - On **Jolt**, 1,000 draws, equal warmed descriptor mix and payload on same machine and build mode. Warm 200 frames, time 2,000 per run for 3 runs, monotonic clock from admitted plan through final contiguous bytes (excluding FFI/GPU wait). Compare current baseline packing vs. flat W2 packing rehearsal (report p95 and GC).

## Verification & Rules
- Work only in `/Users/sto/workspace/datomworld-pg-v11-p0-baseline`.
- Run focused individual tests locally (`clojure -M:test -n <ns>`, `clj -M:kondo --lint <changed>`, `cargo test` in `native/jolt-wgpu` if Rust changed, Jolt dispatch check, focused CLJD test via `bb src/dev/cljd_agg.clj --only <ns>`). Do NOT run the full suite (`bb test` / `bb test:all`) locally.
- Do NOT commit (`git commit`). Preserve unrelated files and do not weaken existing tests.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report changed files, created reports/scripts, exact test/check/benchmark outcomes, unresolved concerns, and any incomplete work. Do not claim edits or tests that did not occur.
