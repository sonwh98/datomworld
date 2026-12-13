Created-GMT: 2026-12-10 02:3x GMT
Created-Local: 2026-12-10 09:3x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on shiva — ARCHITECT decision lane, read-only
Task-ID: 1796525000000-architect-nightly-floor-and-i32-family

# ARCHITECT BRIEF: two rulings needed — the nightly 6h stress-test floor, and the ClojureDart i32 defect family

Role: Architect (decision + plan; read-only, no code)

## Context

Master `5abaffcd` is tri-leg confirmed green (jupiter JVM nightly
20261209-0636: quick rc=0, slow 84 jobs/0 reds; shiva node/dart green at
2052ee9b with a JVM-only tip delta). The JVM nightly total is **~7h20m**.
The owner rules 8-12h too long. Concurrency work is at its scheduling floor.

## Ruling 1: the stress-test floor (the dominant cost)

Measured (run 20261209-0636, 12 workers, NDJSON on file at jupiter
`~/ci/nightly-results/20261209-0636/runs-ndjson.txt`):
- Slow tier: 84 jobs, serial-equivalent 1,967 min, makespan **352 min**.
- The makespan IS two single indivisible stress tests:
  - `yang.php.antlr.e2e-test/phpt-bug40261-stress-test` — **351 min**
  - `yang.php.antlr.e2e-test/permutation-corpus-full-test` — **340 min**
  (already split per-var; everything else ≤159 min).
- JVM nightly total ≈ 90 min quick + 352 min slow + prereqs ≈ 7h20m.

The scheduler cannot beat a single 6-hour test. The decision is what the
stress tests ARE. Options (not exhaustive — you may rule others):
(a) Split the stress scenarios into smaller deftests (changes coverage
    granularity; needs the owning seat's input on what the stress scenarios
    prove individually).
(b) Shorten the stress duration (weakens what "stress" proves — GC-stress
    value scales with duration; a ruling on the minimum meaningful duration
    is needed).
(c) Cadence demotion: keep the longest stress rows in a weekly or per-slice
    lane; the nightly keeps everything ≤ some threshold. The nightly remains
    the master integrity net for everything except the demoted rows.
(d) Second-host lane split: run the heavy rows as a parallel lane so total
    wall = max(heavy, rest) — but they already ARE the max; only helps if
    combined with (a)/(c).
Non-weakening bar applies: whatever rules, state what evidence the nightly
still produces and what moves to the slower lane.

Also rule the JVM worker count: 16 OOMed once (confirmed kernel OOM episode,
run 20261203-1349); 12 workers green across 4 runs since. Keep 12, or raise
with heap tuning?

## Ruling 2: the ClojureDart i32 defect family

Four landed instance-fixes of ONE mechanism: ClojureDart `/` yields a double
(and multi-pair vector `assoc` can append a map), so values reach
`src/cljc/dao/postgraphics/binary.cljc` `encode_commands` `:i32` fields
non-integer → the i32 range check (contract) throws `i32 out of range -7`.
JVM passes; dart fails. Fixes, all at producing sites, encoder untouched:
- scissor clamp double width (c7222d57)
- image-vertices multi-pair assoc map-append (3c194708)
- earth-moon demo scissor :w = 800.0 (f7a61a0d)
Each fix came after a nightly red — fixing one never fixed the others.
Question: is the durable answer a **construction-time invariant** in the
lowering (vertex/field rows validated integer at build time, so the next
producing site that computes a double fails AT THE SOURCE with a clear error,
not 6 hours later in the nightly)? Or is per-site coercion the right
long-term shape? If an invariant: specify its shape and placement, and the
migration plan (new producing sites fail fast; existing sites migrate
incrementally or in one pass).

## Deliverable

A ruling for each: the decision, the reasoning, what evidence the suite keeps
(ruling 1), and an implementation plan (ruling 2) sized for a normal
engineer round. Write findings to
`collab/general/1796525000000-architect-nightly-floor-and-i32-family.findings.md`.
Read-only: no code, no test runs; name any scoped probe the orchestrator
should run.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
