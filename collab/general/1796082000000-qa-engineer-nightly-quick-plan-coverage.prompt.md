Created-GMT: 2026-12-01 07:5x GMT
Created-Local: 2026-12-01 14:5x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on shiva (planner iteration needs the remote hosts; shiva load is low)
Task-ID: 1796082000000-qa-engineer-nightly-quick-plan-coverage

# Task: fix the nightly driver's quick-plan coverage hole (74 namespaces unplanned)

Role: QA, TDD and Verification Engineer

## Evidence of record (jupiter nightly run-id 20261201-01 @ 4cd2bec3)

The nightly's JVM quick lane planned and covered only 293 of 367 JVM test
namespaces. 74 namespaces fell into an `uncovered` residual shard (which then
ran 489 tests / 3.5 h serially and red), including ALL of yang.php,
yang.typescript, yang.clojure, and the php e2e splits. The planner's own
coverage-equality check flagged it (`all=367 covered=293 uncovered=74` in
`target-ci/shards/summary.txt`).

The SAME commit planned 367/367 correctly one hour earlier via
`bb test:quick-sharded --workers 16` (12 shards incl. the yang.php-e2e
aggregate/rest/phpt splits, full coverage, no uncovered residual). Two
different plans from the same tree = the nightly driver's quick lane is NOT
using the same shard-planning path as the standalone task.

## Known surface history

`src/dev/nightly.clj` (quick lane planning) vs `src/dev/quick_sharded.clj` +
`src/dev/subsystems.edn` (registry: the php var-split entries and the
unmapped-residual rule landed in the var-split/work-stealing rounds). The
nightly driver round (discovery filter + reconciliation) predates some registry
entries or reads them differently.

## Mission

1. Fresh worktree at `origin/master`. Diagnose exactly why the two paths
   disagree: which shard list does the nightly quick lane consume, and which
   registry entries does it miss? Prove it by running BOTH planners' dry-plan
   selection on the worktree and diffing the shard lists.
2. Fix `src/dev/nightly.clj` (or its shared planning ns) so the nightly quick
   lane consumes the SAME registry-driven plan as `bb test:quick-sharded` —
   identical shard sets, splits, and the unmapped-residual rule. No behavior
   change to selection semantics; no test-file edits.
3. Dry-run both planners to byte-identical coverage: 367/367, no uncovered.

## Verification (scoped only)

- The dry-plan diff (before/after) in your findings.
- `bb -cp src/dev -m quick-sharded-test` (the planner self-tests) green.
- One real quick-sharded invocation on the host with the fixed planner
  (scoped to the previously-uncovered shards is acceptable if a full run
  is too heavy — say which you ran and why).
- kondo clean on edited files.

## Deliverables

Branch `fix/nightly-quick-plan-coverage`, push. Findings
`collab/general/1796082000000-qa-engineer-nightly-quick-plan-coverage.codex-gpt-6.1-terra.findings.md`
(root cause, the two plan diffs, every rc). Never merge to master yourself.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
