Created-GMT: 2026-12-02 02:55:00 GMT
Completed-GMT: 2026-12-02 03:00:00 GMT
Coding-Agent: orchestrator (glm, interactive) — per the master-green brief
Task-ID: brief-wgpu-renderer-dart-25f

# Findings: wgpu-renderer dart reds (nightly 20261130-1345 @ 4cd2bec3)

## Reproduced locally (shard runner, --only dao.postgraphics.wgpu-renderer-test)
Before fix: 13 of 18 dart tests fail (nightly showed 25 — the nightly shard runs a
superset with more seeds; same root causes). After fix: 15 pass / 3 fail.

## Attribution
(a) STALE/INCOMPLETE FIXTURE — the primary cause, fixed in this branch:
    test/dao/postgraphics/wgpu_renderer_test.cljc:14 carried a placeholder
    `:f32-bits #?(:cljd (fn [_] (throw "Inject Dart adapter for Dart lane")))` —
    the W1 lane never implemented the Dart leg of the injected :f32-bits seam
    (§7.2). Every encode-driven test dies at "Inject Dart adapter…".
    Fix: Dart ByteData adapter — setFloat32/getUint32 with isNaN→0x7fc00000,
    mirroring the cljs branch. 10 tests now pass.

(c)/(d) REMAINING — 3 tests still fail on dart only (nested-segments,
    mid-frame-clear-and-resolved-format-cache, uniform-arena-snapshots) with
    `i32 out of range` {code -7} thrown from binary/i32 during encode_commands.
    Hypothesis (needs focused attribution): ClojureDart numeric semantics —
    `(/ 4 2)` is 2.0 (double) on Dart vs integer 2 on JVM, so an :i32 field
    computed with division arrives as a double and fails (integer?). JVM passes
    the same tests, so it is dart-numeric, not a golden drift. My diagnostic
    instrumentation (printing the value) broke the cljd compile (type/pr-str on
    dart), so the exact value/field needs the follow-up lane with dart-safe
    printing. NOT fixed on this branch.

## Delivered
Branch `fix/wgpu-renderer-dart` (pushed), commit: the test adapter only.
Local gates: --only run 15/18 pass; JVM and mac demos unaffected (no production
changes on this branch). NOTE: local mac run of the full suite not executed —
the nightly remains the authority.

## Follow-up required (separate slice)
1. Fix the 3 dart-numeric i32 failures (attribute field + fix the computation
   at its source in lowering/test, per QA template row (c)).
2. Re-run the full dart lane on shiva (the nightly's shard superset).
The master-green seat countersigns and lands.
