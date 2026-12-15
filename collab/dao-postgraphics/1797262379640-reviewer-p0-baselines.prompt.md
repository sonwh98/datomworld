Created-GMT: 2026-12-14 15:32:59 GMT
Created-Local: 2026-12-14 22:32:59 +07
Coding-Agent: glm
Session-ID: a3d4f648-62d7-4008-849a-df1aeeb80ed1
# Task: p0-baselines-review
Role: Adversarial Code Reviewer and Security Auditor
Implementers:
- Model: glm-5.4 | Assigned: 2026-12-14 22:32:59 +07 | Status: active | Rationale: Cross-family adversarial review of Track B2 P0 baselines (authored by qwen4-max, W2 run by Orchestrator)

Perform a read-only review of Track B2's P0 baseline drivers and report against `docs/design/dao.postgraphics.v11.md` (§2.1, §8, §9) in `/Users/sto/workspace/datomworld-pg-v11-p0-bench`.

Read first:
- `docs/design/dao.postgraphics.v11.md` (§2.1, §8, §9)
- `collab/dao-postgraphics/1797249683562-p0-baselines.md`
- `bench/postgraphics/SPEC.md`
- `bench/postgraphics/p0_common.cljc`
- `bench/postgraphics/p0_sparse.cljc`
- `bench/postgraphics/p0_game.cljc`
- `bench/postgraphics/p0_w2.cljc`

Check:
1. Worktree hygiene & freeze compliance: confirm `git status --short` shows zero changes to `src/`, `deps.edn`, `bb.edn`, root `shadow-cljs.edn`, or old wire opcodes/kinds.
2. Protocol fidelity against v11 §9:
   - Sparse UI admission: 10,000-node balanced tree, 3 leaf transforms/frame, 120 Hz, 10,000 frames on CLJS and Jolt, validation + incremental root hashing, periodic full-recompute check.
   - Heterogeneous game admission: 10,000-node scene, 2,000 dynamic entity transforms + 100 skinned rigs/frame, 120 Hz, 10,000 frames via owner-local scratch and sealed pose fields on CLJS and Jolt, retained snapshot non-aliasing, lazy digest vs full canonical recompute, post-GC live bytes trend.
   - Flat W2 packing rehearsal: Jolt, 1,000 draws, equal warmed descriptor mix, 200 warm + 3×2,000 timed frames, monotonic clock from admitted plan through final contiguous bytes (excluding FFI/GPU wait), byte-identical parity check (`12,000 / 12,000`), and accurate comparison to `<= 2 ms` and `<= 1.10x` gates.
3. Transcription accuracy: spot-check `bench/postgraphics/results/{sparse-cljs,sparse-jolt,game-cljs,game-jolt}.log`, `results/w2-jolt-orch.log`, and `results/verify*.log` against the numbers reported in `1797249683562-p0-baselines.md`.
   (Note: `clj -M:kondo --lint` across all 4 `.cljc` files already passed directly with `errors: 0, warnings: 0`.)

Do NOT re-run long benchmarks or edit files. Treat prior reports as untrusted and cite exact `file:line` evidence.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report actionable findings as:
P0-P3 | file:line | evidence | concrete fix
State "No actionable findings" when appropriate.
