Created-GMT: 2026-12-16 11:20:00 GMT
Created-Local: 2026-12-16 18:20:00 +07 (Indochina Time)
Coding-Agent: glm
Session-ID: 0538db0e-40b5-4c36-9e30-3a2aafd8c67c
# Task: Jolt host performance track — close the admission-pipeline speed gap (PRIORITY)
Role: VM Runtime Engineer (Jolt/Chez host seams + native libs)
Implementers:
- Model: glm-5.4 | Assigned: 2026-12-16 18:20:00 +07 | Status: active | Rationale: OWNER-PRIORITY track opened by owner decision 2026-12-16 on architect ruling 1797365100000 §7.2; team.md: glm-5.4 best for hardest multi-file Clojure/compiler/VM/invariant work

## Mission

The P2-Pre measurements proved the Jolt admission pipeline's cost is concentrated in TWO host seams below the semantic layer; everything inside Jolt's own graph work is already ~4× faster than V8. Make Jolt fast enough that the §9 absolute goals (Sparse ≤1.5 ms, Game ≤2.0 ms warm `:spin` work p95) become plausibly reachable, without changing ANY semantics.

### The two hot spots (from `feat/postgraphics-v11-p2-bench-ruling` captures, round B)
1. **Sparse hashing = 3.953 ms of 3.987 ms total p95.** `src/jolt/dao/host/hash.jolt` overrides `dao.host.hash/blake3-bytes` with a `:blocking` FFI call per digest into the vendored C-reference BLAKE3 (~7–15 calls/frame; per-call copy-in from the Chez heap, hash, copy-out, free; reference build, no SIMD).
2. **Game validation = 3.111 ms of 3.692 ms.** The per-float `bytevector-ieee-single-ref` finite/range scan in `bench/postgraphics/p0_game.cljc:86-92` runs interpreted per float. (If a bulk-scan primitive exists or can be added to the Jolt runtime seams, this becomes a runtime win for all users, not just the bench.)

## Ground rules (binding)
- **Semantics are frozen**: `blake3-bytes` must return byte-identical digests to the JVM/CLJS implementations for all inputs (existing parity fixtures + `jing/content-hash` cross-runtime vectors are the proof). The validation scan must accept/reject exactly the same inputs. No algorithm substitution (BLAKE3 stays BLAKE3-256).
- **Discovery first**: locate where the native BLAKE3 wrapper actually lives (datomworld `native/jolt-wgpu/`, the pinned jolt fork under `build/tools/jolt` with its bootstrap, or elsewhere) and whether in-tree changes require a fork-pin bump — if the cheapest correct change lives in the pinned fork, STOP and report that path as a proposal rather than silently bumping pins.
- **Measure before/after** with the existing bench drivers under the quiet-host rule (ruling §5.3 text — apply it): pre-change baseline p50/p95/p99 per phase, post-change same, same pin/fixture/hashes; plus `--profiling`/timing breakdown of the FFI path itself (crossings/frame, bytes copied, ns/call).
- Worktree `/Users/sto/workspace/datomworld-jolt-perf` @ `037dff54` (branch `perf/jolt-host-admission`). Keep changes narrowly scoped to the seams + any new tests/fixtures; do not touch `dao.postgraphics.*`/`yang.*` semantics, `lowering.cljc`, or bench `p0_*` files beyond read-only use (bench ownership is P2-Pre's — if you need a driver hook for measurement, propose it in findings).
- Never run full `bb test`; targeted suites: `dao.jing` hash parity, `dao.host.hash` tests if present, Jolt runner checks, bench quick-mode smoke (small frame counts) for direction only — final numbers must be full 10,000-frame quiet-host runs.

## Deliverable
Findings to `collab/dao-postgraphics/1797368400000-engineer-jolt-perf.glm-5.4.findings.md` with the standard header (Completed-GMT/Completed-Local/Coding-Agent/Session-ID), containing: seam map (where the code actually lives), chosen optimizations + rejected options with reasons, before/after quiet-host tables (p50/p95/p99 + phase splits, both Sparse and Game, both CLJS-unchanged control + Jolt), parity proof, remaining gap to the absolute goals with what a next step would cost, and any fork-pin proposals as explicit asks.
