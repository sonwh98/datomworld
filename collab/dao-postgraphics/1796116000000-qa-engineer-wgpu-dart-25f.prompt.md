Created-GMT: 2026-12-04 04:0x GMT
Created-Local: 2026-12-04 11:0x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on shiva (the dart leg failed there)
Task-ID: 1796116000000-qa-engineer-wgpu-dart-25f

# Task: attribute the wgpu-renderer dart reds (25F, all one namespace)

Role: QA, TDD and Verification Engineer

## Evidence of record (shiva dart lane, nightly 20261130-1345 @ 4cd2bec3)

`flutter test` rc=1: **25 failures, every one in
`dao.postgraphics.wgpu-renderer-test`** (append-pressure-retains-…,
asynchronous-round-trip-and-delayed-ack, caching-and-determinism,
canonical-rejection-and-failed-outcome, failed-later-chunk-poisons-…, +20).
Log: `~/ci/datomworld-nightly-dart/target-ci/dart-shards-20261130-1345/all.log`
(failing list under "Some tests failed."). Everything outside this namespace
passed on the dart leg.

The JVM leg does not carry these rows the same way (wgpu renderer is your
surface); the reds may be dart-specific rendering/async behavior, fixture
drift, or an environment gap on the dart lane.

## Mission (attribution first; fix authority per the template)

1. Fresh worktree at `origin/master`; `bb gen:antlr`, then build and run the
   namespace the dart way: `bb src/dev/cljd_agg.clj --only
   dao.postgraphics.wgpu-renderer-test` (the focus rule — the failing TEST,
   falling back to bare `<ns>` only if needed). Record rc/Ran per arm.
2. Reproduce 2-3 representative rows (canonical-rejection…,
   asynchronous-round-trip…) and capture expected/actual verbatim.
3. Classify per row: (a) stale golden / fixture re-mint, (b) pin drift,
   (c) production defect (STOP, findings with the causal commit if bisectable),
   (d) dart-environment (e.g. a wgpu capability the shard host lacks — then
   report the gap; the driver fix is routed separately).
4. Fix authority: (a) only, within
   `test/dao/postgraphics/wgpu_renderer_test.cljc` (and its fixture files).
   Note: the W5 seat has android/iOS rounds in flight on nearby surfaces —
   if attribution points at their unlanded or moving code, STOP and say so
   rather than re-minting against a moving target.

## Verification (scoped only)

The namespace 0F twice via cljd_agg on the host; kondo clean if you edit.

## Deliverables

Branch `fix/wgpu-renderer-dart` if (a) fixes; findings
`collab/dao-postgraphics/1796116000000-qa-engineer-wgpu-dart-25f.codex-gpt-6.1-terra.findings.md`.
Never merge to master yourself.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
