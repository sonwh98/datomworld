Created-GMT: 2026-12-03 06:3x GMT
Created-Local: 2026-12-03 13:3x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on shiva (idle; driver iteration validated on remote hosts)
Task-ID: 1796110000000-qa-engineer-splits-weights-r2

# Task: refresh slow-tier LPT weights from run4 NDJSON + fold in lane-clone hygiene

Role: QA, TDD and Verification Engineer

## Context (all specs on file — read them first)

- Sequencing: `collab/general/1795750000000-orchestrator-splits-weight-refresh-sequencing.md`
- Measured timing aggregation: `src/dev/lane_timing.clj` (per-job NDJSON, landed 10fccf2e)
- Driver: `src/dev/nightly.clj` (slow manifest/schedule, slow-weights table at ~:133 —
  currently hand-estimated from Jupiter 20261123 wall times, marked "Refresh from NDJSON
  once 10fccf2e nightly timing data exists")

## New measured data (the point of this round)

Run-id 20261203-03 (jupiter, master d3fb4565+): per-job NDJSON at
`~/ci/nightly-results/20261202-1509/runs-ndjson.txt` — 76 slow jobs, serial-equivalent
2,059.7 min, makespan 385.4 min (5.3x). Copy it from jupiter
(`scp jupiter.stigmergy.systems:~/ci/nightly-results/20261202-1509/runs-ndjson.txt .`)
or read it over ssh; do not re-run the tier.

Measured facts to act on:
- Critical path: `yang.php.antlr.e2e-test-shard-4` 385.4 min, `shard-2` 366.4 min,
  `shard-1` 210.3 min — the php e2e per-var split wants MORE shards (or per-var
  re-balance) so no single var-group dominates.
- `yang.php.antlr.include-test` shards 1-3: 136.7/90.8/130.8 min — heavy; consider +1 shard.
- Everything else is <90 min — LPT handled them; leave unless the refresh says otherwise.

## Mission

1. Refresh `slow-weights` in `src/dev/nightly.clj` from the NDJSON per-job (and
   per-var where recorded) wall times, per the sequencing file's weight-refresh
   step. Keep the table's provenance comment updated (cite run-id 20261203-03).
2. Fold in lane-clone hygiene: `git status --clean`-style verification of lane
   clones at fan-out (the 20261128 floatkind-custody incident: a dirty tracked
   file in a reused lane clone produced a phantom red). Reset or recreate dirty
   lane clones before lanes run; never silently keep them.
3. If the refreshed weights change the php e2e shard COUNT (4 -> 6+), apply it via
   the existing var-shard config, not a new mechanism.

## Verification (scoped only)

- Dry-plan both tiers (`--list-slow` / quick plan list) and show the new schedule's
  makespan estimate vs the old one in findings.
- `bb -cp src/dev -m quick-sharded-test` planner self-tests green.
- No test-file edits, no production code outside src/dev/nightly.clj (+the one
  shared planning ns if the weight table lives there).
- One real slow-shard invocation of your choice (a previously-long job) to show
  the schedule works; scope it, don't run the tier.

## Deliverables

Branch `fix/slow-weights-r2`, push. Findings
`collab/general/1796110000000-qa-engineer-splits-weights-r2.codex-gpt-6.1-terra.findings.md`
(weight deltas table, new makespan estimate, hygiene change, every rc). Never
merge to master yourself.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
