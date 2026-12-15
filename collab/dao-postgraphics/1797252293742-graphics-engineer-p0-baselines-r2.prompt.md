Created-GMT: 2026-12-14 12:44:53 GMT
Created-Local: 2026-12-14 19:44:53 +07
Coding-Agent: qwen
Session-ID: 5b308132-85ba-4f20-973e-cc1fa2b48563
# Task: p0-baselines-r2
Role: DaoGUI and Postgraphics Frontend Engineer
Implementers:
- Model: qwen4-max | Assigned: 2026-12-14 19:44:53 +07 | Status: active | Rationale: Resume Track B2 after 30m wall-clock limit to complete Jolt Sparse UI, Heterogeneous Game (CLJS + Jolt), Flat W2 packing rehearsal (Jolt), and p0-baselines.md

Resume session `5b308132-85ba-4f20-973e-cc1fa2b48563` in `/Users/sto/workspace/datomworld-pg-v11-p0-bench`.

Your prior run completed the CLJS Sparse UI admission baseline (`bench/postgraphics/results/sparse-cljs.log`) and Jolt bootstrap/build (`results/jolt-build.log`), and was running `jolt-hash` when the 30m wall-clock budget ended.

Complete the remaining Track B2 deliverables:
1. Finish Sparse UI admission on **Jolt** (`p0_sparse_jolt.jolt` / Chez).
2. Capture **Heterogeneous game admission baseline (§9)** on **CLJS** (Node) and **Jolt** (10,000-node scene, 2,000 dynamic entity transforms + 100 skinned rigs/frame at 120 Hz for 10,000 frames via owner-local scratch and sealed pose fields; lazy digest vs full canonical check).
3. Capture **Flat W2 packing rehearsal (§9)** on **Jolt** (1,000 draws, equal warmed descriptor mix, 200 warm + 3x2,000 timed frames; compare current baseline packing vs flat packing rehearsal).
4. Write `collab/dao-postgraphics/1797249683562-p0-baselines.md` with hardware, OS, runtime versions, git SHA `b663c49f`, exact runnable commands, and raw measured metrics (p50/p95/p99, allocations, GC, cache misses, falsifier checks).
5. Run `clj -M:kondo --lint` on all `.clj`/`.cljc`/`.cljs` files created under `bench/postgraphics/`. Do NOT modify `src/` or run full `bb test` or `git commit`.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report created benchmark scripts, exact commands run, raw baseline numbers summary, and any unresolved gaps or caveats.
