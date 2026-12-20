Created-GMT: 2026-12-18 03:3x GMT
Created-Local: 2026-12-18 10:3x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on jupiter (driver work; Architect ruling 1 rollout, steps 2+3)
Task-ID: 1796570000000-engineer-nightly-cadence-exception

# Task: the single cadence exception — phpt-bug40261-stress weekly + affected-slice gate (Architect ruling 1, rollout steps 2-3)

Role: Implementation Engineer

## Ruling context (READ THE ARCHITECT FINDINGS FIRST)

`collab/general/1796525000000-architect-nightly-floor-and-i32-family.findings.md`
(archived on master; astra ruling). Ruling 1: the full permutation corpus
stays NIGHTLY (4 shards — landed b8a9663b); ONLY `phpt-bug40261-stress-test`
moves to weekly + affected-slice gate; keep 12 JVM workers.

Rollout step 2 (verbatim requirements):
> Have the nightly seat make #40261 the single explicit cadence exception.
> New slow vars default to nightly. On Jupiter, use the planner's
> `--list-slow` and the actual launcher settings to verify the four corpus
> vars land in separate child jobs. Reconcile var identities across the
> nightly and weekly manifests against discovery, including with namespace
> sharding disabled. A whole-namespace fallback must honor the same
> selection. Use the existing NDJSON to replay the 12-worker schedule, then
> measure shard walls and the end-to-end total on the first changed nightly.

Rollout step 3 (verbatim):
> Before retiring the old nightly selection, obtain a green receipt for the
> intact PHPT from the new lane. Require the pinned entry to exist and the
> harness to report one pass, zero unsupported, zero failures. The current
> helper can print a missing-selection message or classify a refusal as
> unsupported. A zero process exit alone is insufficient. Publish SHA,
> fixture ID, wall, and result alongside the nightly status. A missed weekly
> or failed run leaves that evidence overdue or red until rerun. Timing alone
> must never silently demote another case.

## Current driver structure (anchors at b8a9663b)

`src/dev/nightly.clj`: `slow-manifest` (~100), `slow-schedule` (~287),
`slow-command` (~325), `slow-reconciliation` (~460), `slow-summary` (~471),
the `--list-slow` branch (~782), `NIGHTLY_SLOW_VAR_SHARDS` gate (~121),
slow-weights / slow-var-weights (~133/198). Check whether a cadence/lane
concept already exists before adding one.

## Mission

1. **Cadence exception mechanism**: an explicit, small exception table
   (`{"yang.php.antlr.e2e-test/phpt-bug40261-stress-test" {:cadence :weekly
   :reason "…" :gate "…"}}` — your shape, the ruling's `slow-cadence-exceptions`
   anchor for `slow-schedule` / `slow-reconciliation`). EXACTLY ONE entry.
   Everything else defaults to nightly.
2. **Nightly manifest excludes the exception**: the nightly slow schedule and
   its reconciliation subtract the exception set from discovery; no count
   deficit appears for it. The four corpus shards stay nightly and land as
   separate child jobs (verify with `--list-slow` on jupiter with the real
   launcher settings; the 12 workers / NIGHTLY_SLOW_VAR_SHARDS=1 shape).
3. **Weekly lane**: a way to run the excepted var(s) — e.g. a `--weekly` mode
   (or the shape you choose, documented in usage) that schedules ONLY the
   weekly-cadence vars and, per step 3, produces a receipt record: SHA,
   fixture ID, wall, result — requiring the pinned entry to exist and the
   harness to report exactly one pass, zero unsupported, zero failures.
   A zero exit code alone is NOT a receipt.
4. **Receipt state + overdue red**: the weekly receipt persists (a file the
   nightly status reads, e.g. under ~/ci/nightly-results or the clone's
   build); a missed weekly window or a failed run leaves the evidence
   reading overdue/red until a fresh receipt exists. Publish it alongside
   the nightly status/summary.
5. **Whole-namespace fallback honors the selection**: when a namespace runs
   without var sharding (fallback), the exception var must still be excluded
   from the nightly run — the fallback must pass explicit -v vars (or
   equivalent) rather than plain -n when a namespace contains an excepted
   var.
6. **Reconciliation**: nightly and weekly manifest var identities reconcile
   against discovery (every discovered slow var is either nightly or a
   declared exception; totals reconcile; including namespace-sharding
   disabled mode).
7. **Schedule replay**: use the existing NDJSON (jupiter
   `~/ci/nightly-results/20261209-0636/runs-ndjson.txt`) to replay the
   12-worker schedule with the exception applied and report the planned
   makespan (the ruling's ~135-min figure is a planning figure; this is the
   measured replay).

## Verification (scoped only)

- Planner self-tests green; dry `--list-slow` shows the corpus vars as
  separate jobs and #40261 absent from the nightly manifest; the weekly
  mode list shows #40261.
- One real short run of the weekly lane machinery proving the receipt file
  gets written with the required fields (the actual 351-min intact run is
  the step-3 green receipt the orchestrator will run after this lands —
  don't run the 6-hour test; prove the mechanics and the receipt gate with
  the real var only if it can be bounded, otherwise a harness dry/short
  probe and note it).
- kondo clean.

## Deliverables

Branch `fix/nightly-cadence-exception`, push. Findings
`collab/general/1796570000000-engineer-nightly-cadence-exception.codex-gpt-6.1-terra.findings.md`
(mechanism shape, dry-plan outputs, replay makespan, receipt gate evidence,
every rc). Never merge to master yourself — the master-green seat
countersigns and lands, then runs the step-3 intact PHPT receipt.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
