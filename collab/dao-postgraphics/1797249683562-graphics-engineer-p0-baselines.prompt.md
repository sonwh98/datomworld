Created-GMT: 2026-12-14 12:01:23 GMT
Created-Local: 2026-12-14 19:01:23 +07
Coding-Agent: qwen
Session-ID: 5b308132-85ba-4f20-973e-cc1fa2b48563
# Task: p0-baselines
Role: DaoGUI and Postgraphics Frontend Engineer
Implementers:
- Model: qwen4-max | Assigned: 2026-12-14 19:01:23 +07 | Status: active | Rationale: Track B2 P0 admission and flat W2 packing baseline measurements in isolated worktree

Capture the three P0 baselines required by `docs/design/dao.postgraphics.v11.md` (§2.1, §8, §9) in `/Users/sto/workspace/datomworld-pg-v11-p0-bench` (clean `master` `b663c49f`).

Read first:
- `docs/design/dao.postgraphics.v11.md` (§2.1, §8, §9)
- `docs/agents/build-n-test.md`
- `src/cljc/dao/postgraphics/binary.cljc`
- `src/jolt/dao/postgraphics/wgpu.jolt`
- `src/cljc/dao/postgraphics/wgpu_renderer.cljc`
- `src/cljc/dao/jing/cbor.cljc` (or relevant hashing/canonical-bytes namespaces)

Keep any benchmark driver scripts cleanly under `bench/postgraphics/` without modifying production namespaces (`src/`) or adding old wire opcodes/kinds.

Capture and write all results into `collab/dao-postgraphics/1797249683562-p0-baselines.md` (recording hardware specs, OS, CPU/RAM, Node/Jolt/Chez/Java versions, git SHA `b663c49f`, exact runnable commands, and raw measured metrics):

1. **Sparse UI admission baseline (§9)**:
   - Warm a balanced 10,000-node tree, then mutate 3 leaf transforms per frame at 120 Hz cadence for 10,000 frames on **CLJS** (Node) and **Jolt**.
   - Include validation and root hashing (incremental vs full subtree comparison).
   - Report warm p50/p95/p99 frame times (ms), allocations, cache misses, and comparison against the P2 `< 1.5 ms` p95 falsifier.
2. **Heterogeneous game admission baseline (§9)**:
   - Warm a 10,000-node scene, then update 2,000 dynamic entity transforms and 100 skinned rigs every frame at 120 Hz cadence for 10,000 frames via owner-local scratch and sealed pose fields on **CLJS** (Node) and **Jolt**.
   - Time assembly, validation, sealing, and local publication.
   - Report warm p50/p95/p99 (ms), allocations, post-GC live bytes, lazy digest vs. independent full canonical recomputation verification outside timing, and comparison against the P2 `< 2.0 ms` p95 falsifier.
3. **Flat W2 packing rehearsal (§9)**:
   - On **Jolt**, 1,000 draws, equal warmed descriptor mix and payload on the same machine and build mode.
   - Warm 200 frames, time 2,000 frames per run for 3 runs, monotonic clock from admitted plan through final contiguous bytes (excluding FFI/GPU wait).
   - Compare current baseline packing vs. flat W2 packing rehearsal prototype; report p50/p95/p99 (ms), GC behavior, and ratio vs. baseline (noting the P3 cutover gates: `<= 2 ms` p95 and `<= 1.10x` matched baseline p95).

Run `clj -M:kondo --lint` on any new `.clj`/`.cljc`/`.cljs` scripts under `bench/postgraphics/`, and verify every reported command actually runs cleanly. Do NOT run full `bb test`. Do NOT commit (`git commit`).

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report created benchmark scripts, exact commands run, raw baseline numbers summary, and any unresolved gaps or caveats. Do not fabricate or extrapolate unmeasured numbers.
