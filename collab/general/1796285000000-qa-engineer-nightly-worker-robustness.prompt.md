Created-GMT: 2026-12-04 09:3x GMT
Created-Local: 2026-12-04 16:3x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on shiva (driver iteration; reproduce evidence is on jupiter — read it over ssh)
Task-ID: 1796285000000-qa-engineer-nightly-worker-robustness

# Task: nightly slow-lane worker deaths — diagnose, make reconciliation honest, add one retry

Role: QA, TDD and Verification Engineer

## Three sightings of the same pattern (evidence of record)

1. **Run 20261203-1345-era (run3, jupiter)**: the driver process vanished
   mid-slow-tier; no log error, no OOM trace accessible (dmesg needs sudo),
   memory healthy afterwards. My ssh wrapper hung instead of returning.
2. **Run-id 20261203-03 (run4)**: slow tier completed but 3 jobs rc=1
   (dht-process among them) that later pass green isolated twice.
3. **Run-id 20261203-1349 (run5c, master 6901484d)**:
   `~/ci/nightly-results/20261203-1349/` — 10 of 86 slow jobs have logs that
   TRUNCATE mid-run (e.g. `slow-yang.php.antlr.e2e-test-shard-1.log` ends at
   "Testing yang.php.antlr.e2e-test" with no results), so the test-count
   reconciliation failed (deficit 43). Meanwhile 3 NDJSON rows recorded rc=1
   (`yin.repl.query-test`, `yin.repl.ast-query-e2e-test`,
   `yin.repl.dht-process-test`) whose slow-*.log files show CLEAN finals
   ("0 failures, 0 errors").

## The contradictions to explain

- Jobs whose logs are clean but NDJSON says rc=1 (recording fidelity bug?).
- Jobs whose logs truncate with no driver error and no NDJSON row at all
  (silent worker death — OS kill? unhandled worker exception swallowed?
  jupiter ran out of some resource mid-run under 16 workers + spawned child
  JVMs, e.g. dht-process-test fans out children).
- The earlier silent whole-driver death.

## Mission

1. Diagnose from the artifacts you can reach over ssh
   (`~/ci/nightly-results/20261203-1349/` on jupiter): per-job worker
   records, log truncation points, timing gaps between the last NDJSON
   heartbeats and the truncation. NO sudo; if the OS-level evidence needs
   sudo, say so and mark it as the owner-assist item.
2. Fix in `src/dev/nightly.clj` (+ its slow-lane worker code):
   a. **Recording fidelity** — the NDJSON rc must be the job's real exit;
      investigate why clean-log jobs recorded rc=1.
   b. **Honest reconciliation** — a job that dies mid-run (truncated log, no
      final summary) must report as INFRA-KILLED, distinctly from tests
      failed; never as a quiet count deficit.
   c. **One infra retry** — a job whose process died without producing a
      test failure is retried once automatically; its two records both land
      in the NDJSON.
   d. **Worker liveness** — the driver should detect a dead slow-tier worker
      (no heartbeat/log growth for N minutes) and treat it as the infra case
      above, not hang or vanish. Also cover the whole-driver silent death
      sighting (run3): if the driver's own future dies, the summary must say
      so.
3. Keep stdout/summary compatible with the existing consumers (lane_timing,
   the pin publish).

## Verification (scoped only)

- The planner self-tests green; a SYNTHETIC fault injection (kill a worker
  process mid-job in a scratch scenario, or feed the reconciliation a
  truncated-log fixture) proving the new INFRA-KILLED + retry path works.
- A real short slow-tier slice on the host (a few fast jobs) with the new
  code paths active, exit honest.
- kondo clean.

## Deliverables

Branch `fix/nightly-worker-robustness`, push. Findings
`collab/general/1796285000000-qa-engineer-nightly-worker-robustness.codex-gpt-6.1-terra.findings.md`
(root cause per contradiction, the fault-injection evidence, every rc).
Never merge to master yourself.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
