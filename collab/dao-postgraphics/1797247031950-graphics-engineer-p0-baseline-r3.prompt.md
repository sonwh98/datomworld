Created-GMT: 2026-12-14 11:17:11 GMT
Created-Local: 2026-12-14 18:17:11 +07
Coding-Agent: qwen
Session-ID: e6420bc7-16cb-4914-8aff-5ee7505ef1ee
# Task: p0-baseline-fixes-and-measurements-r3
Role: DaoGUI and Postgraphics Frontend Engineer
Implementers:
- Model: qwen4-max | Assigned: 2026-12-14 18:17:11 +07 | Status: active | Rationale: Resume Track B after 25m wall-clock abort to complete remaining P0 fixes, triage, baselines, and focused verification

Resume session `e6420bc7-16cb-4914-8aff-5ee7505ef1ee` in `/Users/sto/workspace/datomworld-pg-v11-p0-baseline`.

Your previous run was aborted by `--max-wall-time 1500s` while working on the near-depth clip fix. Your edits so far are preserved in the working tree:
- `demo/postgraphics_mac.jolt`, `src/jolt/dao/sdl3/sdl3.jolt`
- `src/jolt/dao/postgraphics/wgpu.jolt`, `test/dao/postgraphics/wgpu_dispatch_check.jolt`
- `src/cljc/dao/postgraphics/math.cljc`, `src/cljc/dao/gui/compiler.cljc`, `native/jolt-wgpu/src/{cascades,mesh,mesh_unlit}.wgsl`

Complete the remaining items cleanly and efficiently without re-reading already inspected files unnecessarily:
1. **Finish & verify Fix 1 (Near-depth clip)**, **Fix 2 (Mac windowed portable demo)**, and **Fix 3 (`jolt_wgpu_device_epoch` u32 return)**:
   - Check `src/cljc/dao/postgraphics/raster.cljc` and `src/cljs/dao/postgraphics/web/wgsl.cljs` for any matching near-depth / w-guard / remap discrepancy if needed, and add focused unit tests for near-depth clipping (`0 <= z <= w`, `w <= epsilon` guard).
   - Run focused verification: `cargo test` in `native/jolt-wgpu`, Jolt `test/dao/postgraphics/wgpu_dispatch_check.jolt`, Mac demo verification (`demo/postgraphics_mac.jolt`), and focused Clojure test namespaces (`clojure -M:test -n dao.postgraphics.math-test` etc.).
2. **Complete Fix 4 (Flutter `:auto` honesty)**:
   - Inspect `src/cljd/dao/postgraphics/flutter.cljd`, `src/cljd/dao/postgraphics/flutter/gpu.cljd`, `test/dao/postgraphics/flutter_test.cljd`, and the `postgraphics-v10-hosts` section of `collab/dao-postgraphics/1797244813249-p0-worktree-diffs.patch`.
   - Fix `:auto` honesty per v11 §6.4 and add/update focused CLJD tests; run `bb src/dev/cljd_agg.clj --only dao.postgraphics.flutter-test`.
3. **Write Part 1 Worktree Triage Report**:
   - Write `collab/dao-postgraphics/1797244911540-p0-worktree-triage.md` covering all postgraphics worktrees from `collab/dao-postgraphics/1797244813249-p0-worktree-inventory.md` and `1797244813249-p0-worktree-diffs.patch`. Do NOT delete any worktree.
4. **Capture Part 3 P0 Baselines (§9)**:
   - Write `collab/dao-postgraphics/1797244911540-p0-baselines.md` with Sparse UI admission (CLJS + Jolt), Heterogeneous game admission (CLJS + Jolt), and Flat W2 packing rehearsal (Jolt). Keep benchmark scripts cleanly under `bench/` or `collab/dao-postgraphics/`.
5. Run `clj -M:kondo --lint` on all changed `.clj`/`.cljc`/`.cljs`/`.cljd` files. Do NOT run full `bb test` or `git commit`.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report changed files, created reports/scripts, exact test/check/benchmark outcomes, unresolved concerns, and any incomplete work.
