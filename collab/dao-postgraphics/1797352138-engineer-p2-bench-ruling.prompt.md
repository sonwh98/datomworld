# Task: P2-Pre Benchmark Pacing Ruling Implementation & Fresh Jolt Sparse UI `:spin` Anchor

You are an Engineer (`glm-5.4`) working in isolated worktree `/Users/sto/workspace/datomworld-pg-v11-p2-bench-ruling` on branch `feat/postgraphics-v11-p2-bench-ruling`.

## Scope & Hard Boundaries
- **Strict File Ownership**: Only modify/create files under `bench/postgraphics/` (plus your findings file `collab/dao-postgraphics/1797352138-engineer-p2-bench-ruling.findings.md`).
- Do **NOT** modify `src/`, `test/`, `demo/`, `native/`, `docs/`, or `bb.edn`.
- Do **NOT** commit or push. Leave all changes cleanly in the worktree for cross-family review.

## Required Reading (Read Directly First)
1. `collab/dao-postgraphics/1797321046236-architect-p0-pacing-ruling.qwen4-max.findings.md` (Rulings 1, 2, 3 — authoritative spec for this task)
2. `bench/postgraphics/SPEC.md`
3. `bench/postgraphics/p0_common.cljc`
4. `bench/postgraphics/p0_sparse.cljc` (especially around line 96 — post-audit/GC successor deadline re-anchoring)
5. `bench/postgraphics/p0_game.cljc` (especially around line 196 — post-audit/GC successor deadline re-anchoring)
6. `bench/postgraphics/p0_w2.cljc` and `bench/postgraphics/bench` (launcher script)

## Required Tasks
1. **Implement Ruling 3 (Boundary-Successor Deadline Re-Anchoring & Dual Reporting)**:
   - In `bench/postgraphics/p0_sparse.cljc` and `bench/postgraphics/p0_game.cljc` (and shared helpers in `p0_common.cljc` if appropriate):
     - Re-anchor the successor frame deadline *after* untimed audit / forced-GC work finishes (closing the accounting leak where untimed audit/GC polluted the next frame's deadline budget).
     - Explicitly tag boundary-successor frames in telemetry/samples.
     - Dual-report **raw** vs **adjusted** deadline misses in benchmark output maps and logs so no historical comparability is lost.
2. **Implement Ruling 1 & Ruling 2 (Fresh Jolt Sparse UI `:spin` P0 Anchor + `:sleep` Provenance)**:
   - Re-capture the fresh **Jolt Sparse UI** baseline under the current r5 `:spin` mode with full environment/provenance metadata (`capture-env.sh`), superseding the pre-r5 discarded `sparse-jolt` `4.227 ms` verdict as required before any P2 Sparse UI comparison.
   - Check `bench/postgraphics/bench` and `bench/postgraphics/SPEC.md` so `:spin` vs `:sleep` dual-reporting conventions match Ruling 1 & 2, and restore/preserve the explicit **W2 end-to-end-unmeasured gap note** in `bench/postgraphics/SPEC.md` / results summary if any wording softened it.
   - Save the fresh Jolt Sparse UI `:spin` result artifact (e.g. `bench/postgraphics/results/sparse-jolt-spin.edn` & `.log` / env metadata matching existing `game-jolt-spin.*` naming) and update `bench/postgraphics/SPEC.md` cleanly.
3. **Verify & Document**:
   - Run `cljstyle check bench/postgraphics/*.cljc`
   - Run `clj -M:kondo --lint bench/postgraphics/`
   - Run focused CLJ/CLJS/Jolt verification on `p0_sparse` and `p0_game` telemetry (confirming boundary-successor tagging and raw vs adjusted miss reporting work properly, and capturing the fresh Jolt Sparse UI `:spin` baseline).
   - Write concise findings to `/Users/sto/workspace/datomworld-pg-v11-p2-bench-ruling/collab/dao-postgraphics/1797352138-engineer-p2-bench-ruling.findings.md` with exact changed files, captured numbers, and verification outputs.
