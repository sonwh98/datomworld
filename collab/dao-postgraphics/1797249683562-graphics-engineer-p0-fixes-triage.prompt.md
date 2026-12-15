Created-GMT: 2026-12-14 12:01:23 GMT
Created-Local: 2026-12-14 19:01:23 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: p0-fixes-triage
Role: DaoGUI and Postgraphics Frontend Engineer
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-14 19:01:23 +07 | Status: active | Rationale: Complete Fix 4, focused verification of Fixes 1-4, and worktree triage report in bounded Track B1

Complete Track B1 of P0 (§8 and §9) of `docs/design/dao.postgraphics.v11.md` in `/Users/sto/workspace/datomworld-pg-v11-p0-baseline`.

Read first:
- `docs/design/dao.postgraphics.v11.md` (§5.1, §6.4, §8)
- `docs/agents/build-n-test.md`
- `collab/dao-postgraphics/1797244813249-p0-worktree-inventory.md`
- `collab/dao-postgraphics/1797244813249-p0-worktree-diffs.patch`

## Context: Already-Modified Files in Working Tree
A prior `qwen4-max` run already applied edits across these 13 files before hitting its wall-clock limit:
- `demo/postgraphics_mac.jolt`
- `native/jolt-wgpu/probes/headless_readback.rs`
- `native/jolt-wgpu/src/cascades.wgsl`
- `native/jolt-wgpu/src/mesh.wgsl`
- `native/jolt-wgpu/src/mesh_unlit.wgsl`
- `src/cljc/dao/gui/compiler.cljc`
- `src/cljc/dao/postgraphics/math.cljc`
- `src/cljd/dao/postgraphics/flutter.cljd`
- `src/cljd/dao/postgraphics/flutter/gpu.cljd`
- `src/jolt/dao/postgraphics/wgpu.jolt`
- `src/jolt/dao/sdl3/sdl3.jolt`
- `test/dao/postgraphics/math_test.cljc`
- `test/dao/postgraphics/wgpu_dispatch_check.jolt`

Inspect `git diff` on those 13 files first, keep what is sound and within P0 scope (no old wire opcodes/kinds added), fix any issues or omissions, and complete ONLY these three bounded deliverables (P0 baselines are handled in a separate worktree):

1. **Complete Fix 4 — Flutter `:auto` honesty (§6.4)**:
   - Inspect the partial edits in `src/cljd/dao/postgraphics/flutter.cljd` and `src/cljd/dao/postgraphics/flutter/gpu.cljd`, plus `test/dao/postgraphics/flutter_test.cljd` and the `postgraphics-v10-hosts` section of `collab/dao-postgraphics/1797244813249-p0-worktree-diffs.patch`.
   - Ensure `:auto` probes actual GPU initialization and whole-frame support; on definite pre-submit GPU unavailability or failure, selects software ONLY if software covers the whole frame and reports the reason and selected backend, otherwise refuses. Explicit `:gpu` fails visibly. Never replay uncertain GPU work or report an empty frame as success.
   - Add/update focused CLJD tests in `test/dao/postgraphics/flutter_test.cljd`.

2. **Verify Fixes 1–4 with focused local checks** (do NOT run full `bb test`):
   - Fix 1 (Near-depth clip): check `src/cljc/dao/postgraphics/raster.cljc` and `src/cljs/dao/postgraphics/web/wgsl.cljs` for any missing parity/fix, and run `clojure -M:test -n dao.postgraphics.math-test` (and any other directly touched CLJC test ns).
   - Run `cargo test` in `native/jolt-wgpu`.
   - Run Jolt `test/dao/postgraphics/wgpu_dispatch_check.jolt` (Fix 3 `jolt_wgpu_device_epoch` `:uint32` return).
   - Smoke/compile-verify Mac windowed portable demo (`demo/postgraphics_mac.jolt`) cleanly (note whether native `libjolt_wgpu` rebuild is needed first after WGSL edits).
   - Run `bb src/dev/cljd_agg.clj --only dao.postgraphics.flutter-test` (Fix 4).
   - Run `clj -M:kondo --lint` on all changed `.clj`/`.cljc`/`.cljs`/`.cljd` files.

3. **Write Worktree Triage Report**:
   - Write `collab/dao-postgraphics/1797249683562-p0-worktree-triage.md` summarizing every postgraphics worktree from `collab/dao-postgraphics/1797244813249-p0-worktree-inventory.md` and `collab/dao-postgraphics/1797244813249-p0-worktree-diffs.patch` (plus `git show dca4f272` for `datomworld-pt-acquire`) with HEAD, status, diff summary, and recommended disposition (already in master / cherry-pick candidate for P0 / stale-delete candidate / keep-for-later).
   - **Do NOT delete any worktree or modify any worktree outside `/Users/sto/workspace/datomworld-pg-v11-p0-baseline`.**
   - **Do NOT commit (`git commit`).**

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report changed files, created reports, exact test/check outcomes, unresolved concerns, and any incomplete work. Do not claim edits or tests that did not occur.
