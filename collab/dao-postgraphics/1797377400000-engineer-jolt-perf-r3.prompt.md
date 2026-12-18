Created-GMT: 2026-12-16 15:40:00 GMT
Created-Local: 2026-12-16 23:40:00 +07 (Indochina Time)
Coding-Agent: codex
Session-ID: 01a27f48-faae-74d0-bfe4-6ca71d52f697 (resume, r3 canonical-bytes lead)
# Task: Jolt perf r3 — canonical-bytes emission lead (SPARSE bottleneck)
Role: VM Runtime Engineer (Layer 0 host/serialization seams)
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-16 23:40:00 +07 | Status: active | Rationale: r2 identified via instrumentation that Sparse's hash-phase cost is 97% `jing/canonical-bytes` CBOR emission, not BLAKE3; same-thread continuity for seam knowledge

## The invariant that governs everything (reviewer-mandated, non-negotiable)
`dao.jing/canonical-bytes` output is **persistent identity material** — a single changed byte for ANY input is a breaking change to every content-hash, cache key, Merkle root and fixture in the system (one-way door). **You are optimizing the generation of byte-IDENTICAL output for all inputs — not changing the canonical form.** If your investigation finds the only meaningful speedups require byte-level changes (ordering rules, map encoding revisions), STOP at the measurement+proposal stage and write it up as an OWNER-RULING request; do not implement.

## Mission (worktree `/Users/sto/workspace/datomworld-jolt-perf`, branch `perf/jolt-host-admission` @ d4efc310)
1. **Measure first** (Jolt): decompose the 2.7 ms Sparse hash-phase into `canonical-bytes` sub-costs on the existing fixture — CBOR emission, map ordering (the load-bearing sortedness), hex/base rendering, intermediate allocations/copies, keyword/symbol churn. Report where the time actually goes before touching anything.
2. **Byte-identity-preserving optimizations** only, e.g. (as measurement dictates): pre-sized output buffers, avoiding intermediate string/seq materialization, faster sort keys for the documented ordering without changing it, reducing copies between encoder stages — each change gated by a **differential fuzz**: new vs old implementation byte-equal over the 208-row frozen manifest vectors + official CBOR corpus + randomized datoms (deep, nested, −0.0/integral normalization edges, >2^53 rejections) across CLJ/CLJS/CLJD where the cljc path is shared (Jolt override separately).
3. Re-run the direction harness (`src/dev/jolt_admission_direction.jolt`) before/after with load lines recorded — direction only; quiet-host gate numbers remain P2-Pre r3's.
4. Cross-host parity: content-hash vectors + manifest digest identical on JVM/Node/CLJD(if touched)/Jolt after changes.

## Rules
- Read `docs/design/dao.jing.cbor.md` (+ hash-registry) FIRST — the canonical spec is the contract; your changes must be invisible against it.
- `dao.jing` edits are Layer-0 foundation: G2 wide routing applies — keep the diff surgical; orchestrator gates tri-host on shiva before any merge.
- Targeted suites only (`dao.jing.*`, `dao.host.hash-test`, your new differential test). Never full `bb test`. CLJD via proxy-unset form if touched. No commits/pushes.
- Honest accounting: if measurement shows the emission cost is already near-optimal for the representation, say so — the conclusion "Sparse absolute bound needs a canonical-form OWNER RULING, not more perf work" is a first-class deliverable, as is "byte-identical micro-opts bring p95 from 3.7→X."

## Findings
`collab/dao-postgraphics/1797377400000-engineer-jolt-perf-r3.gpt-6.2-sol.findings.md`: sub-cost breakdown table, what changed / what you rejected and why, differential-fuzz scope + results, before/after direction numbers with load, cross-host parity evidence, remaining distance to 1.5 ms, and an explicit verdict: achievable byte-identical vs requires-owner-ruling items.
