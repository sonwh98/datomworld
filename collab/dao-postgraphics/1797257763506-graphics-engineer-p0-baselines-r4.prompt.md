Created-GMT: 2026-12-14 14:16:03 GMT
Created-Local: 2026-12-14 21:16:03 +07
Coding-Agent: qwen
Session-ID: 22125706-51ac-4271-8050-8dd66fd04538
# Task: p0-baselines-r4
Role: DaoGUI and Postgraphics Frontend Engineer
Implementers:
- Model: qwen4-max | Assigned: 2026-12-14 19:01:23 +07 | Status: active | Rationale: Track B2 P0 admission and flat W2 packing baseline measurements in isolated worktree
- Status-Event: 2026-12-14 20:33:00 +07 | Model: qwen4-max | Status: timed-out | Rationale: Aborted twice on --max-wall-time (30m and 45m) after finishing Sparse UI (CLJS+Jolt) and Heterogeneous Game (CLJS+Jolt)
- Model: gpt-6.2-sol | Assigned: 2026-12-14 20:48:41 +07 | Status: active | Rationale: Complete Flat W2 packing rehearsal on Jolt, lint bench/postgraphics, and compile 1797249683562-p0-baselines.md
- Status-Event: 2026-12-14 21:16:03 +07 | Model: gpt-6.2-sol | Status: failed | Rationale: Codex CLI hit usage limit until 11:32 PM (thread 01a274d3-37b4-7b92-94a8-dacb3115deaf)
- Model: qwen4-max | Assigned: 2026-12-14 21:16:03 +07 | Status: active | Rationale: Fresh focused session on local flat-rate Qwen subscription to finish W2 Jolt rehearsal, kondo lint, and p0-baselines.md

Complete the remaining tail of Track B2 (§8 and §9 of `docs/design/dao.postgraphics.v11.md`) in `/Users/sto/workspace/datomworld-pg-v11-p0-bench`.

Read first:
- `docs/design/dao.postgraphics.v11.md` (§8, §9 — W2 encode, Sparse UI admission, Heterogeneous game admission)
- `bench/postgraphics/SPEC.md`
- `bench/postgraphics/p0_w2.cljc`
- `bench/postgraphics/p0_w2_jolt.jolt`
- `bench/postgraphics/results/lint.log`
- `bench/postgraphics/results/env.edn`
- `bench/postgraphics/results/env-jolt.edn`
- `bench/postgraphics/results/sparse-cljs.log`
- `bench/postgraphics/results/sparse-jolt.log`
- `bench/postgraphics/results/verify.log`
- `bench/postgraphics/results/verify-jolt.log`
- `bench/postgraphics/results/game-cljs.log`
- `bench/postgraphics/results/game-jolt.log`
- `bench/postgraphics/results/verify-game.log`

Already completed and logged in `bench/postgraphics/results/`:
- Sparse UI admission on CLJS (`results/sparse-cljs.log`) and Jolt (`results/sparse-jolt.log`) + verification logs
- Heterogeneous game admission on CLJS (`results/game-cljs.log`) and Jolt (`results/game-jolt.log`) + verification log

Complete ONLY these remaining items (do NOT re-run Sparse UI or Heterogeneous Game unless needed for sanity, do NOT touch `src/`, and do NOT commit):
1. **Fix and run Flat W2 packing rehearsal (§9)** on **Jolt**:
   - Inspect `bench/postgraphics/p0_w2.cljc` (which currently has `p0_w2.cljc:85:10: error: Unresolved symbol: byte-array` in `results/lint.log`, and note why `results/w2-jolt.log` stopped after the identity gate — diagnose whether `p0_w2.cljc` errored/stalled or if `p0_w2` needs a fix such as avoiding `with-redefs` or using `jolt.scheme`/Chez bytevector or `dao.host.bytes/from-vector` or `JOLT_HOME`).
   - Run the §9 protocol on Jolt: 1,000 draws, equal warmed descriptor mix and payload on the same machine and build mode; warm 200 frames, time 2,000 frames per run for 3 runs, monotonic clock from admitted plan through final contiguous bytes (excluding FFI/GPU wait); compare current baseline packing vs. generic flat W2 packing rehearsal; assert byte-identical parity on timed outputs; report p50/p95/p99 (ms), GC behavior, and ratio vs. baseline (noting the P3 cutover gates: `<= 2 ms` p95 and `<= 1.10x` matched baseline p95).
   - Save raw output to `bench/postgraphics/results/w2-jolt.log` and `bench/postgraphics/results/w2-jolt.edn`.
2. **Lint check**:
   - Run `clj -M:kondo --lint` across all `.clj`/`.cljc`/`.cljs` files under `bench/postgraphics/` (excluding `.cpcache`/`.shadow-cljs`/`results/`) and ensure 0 errors.
3. **Compile `collab/dao-postgraphics/1797249683562-p0-baselines.md`**:
   - Record hardware, OS, CPU/RAM, Node/Jolt/Chez/Java/shadow-cljs versions, git SHA `b663c49f`, exact runnable commands, raw measured metrics (from `sparse-cljs.log`, `sparse-jolt.log`, `game-cljs.log`, `game-jolt.log`, `w2-jolt.log`/`w2-jolt.edn`, and verification logs), falsifier status, and any caveats/known measurement boundaries.
   - Only report numbers directly observed in the result files.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report modified/created files, exact commands run, raw baseline summary, kondo outcome, and any unresolved caveats.
