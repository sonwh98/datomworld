Created-GMT: 2027-01-01 21:57:00 GMT
Created-Local: 2027-01-02 04:57:00 +07 (Asia/Ho_Chi_Minh)
Coding-Agent: codex
Session-ID: 01a2d309-b153-7211-8e04-af9e3b781a59 (resume, round 3 — final review round per the orchestrator's authorized loop bound)
# Task: Slice 0D review round 3 — confirm r4 (N1–N6) + Dart wire-parity fixes
Role: Reviewer
Implementers:
- Model: gpt-6.3-astra | Assigned: 2027-01-02 04:57:00 +07 | Status: active | Rationale: final confirmation round on the same thread.

Your r2 left six findings (N1 BLOCKER generation tracking, N2 BLOCKER attachment-view validation, N3 MAJOR atlas predecessor chain, N4 MINOR A3 ancestor canonicalization, N5 MAJOR compute per-step snapshot, N6 MINOR sampler test isolation). The fix round landed as commit **`fd19bbd22`**; the orchestrator additionally fixed two Dart wire-parity defects your static review could not see (found by the tri-host gate's Dart lane, both fixed in **`d1c775a9f`**). Review the range `f7fc5fe4..d1c775a9f` (`git diff f7fc5fe4..d1c775a9f` in `/Users/sto/workspace/datomworld-earth-moon-0d`).

What changed since r2 (implementer claims to verify against the diff, not trust):
- N1: virtual seed carries `:last-generation`; generation checked on every reference; `:put` allocates/restores generations mirroring `boundary.cljc:383-428`; your generation-mutation counterexample covered by test.
- N2: virtual descriptors carry `:view-formats` + dimension; attachment views validated (view format permitted, mip/layer bounds, usage, samples) before format/extent derivation; `:sampled`-usage required for sampled reads; both your counterexamples covered.
- N3: `:waiting-atlas` predecessor chain projected for patches (per `boundary.cljc:391-406`); non-patch references to a waiting-atlas resource keep live `:busy` semantics; your `[1 0]→[2 0]→[3 0]` case covered.
- N4: portal-path transforms canonicalized to `[:translate tx ty]` in the occurrence tree; identity table exercised on portal nodes AND ancestor groups.
- N5: compute steps validate against the step-ENTRY snapshot with intra-step access tracking; projected writes commit at step completion.
- N6: sampler negative binds an existing non-overlapping texture at `[1 1]`.
- Dart wire parity (orchestrator): `gate4_fixture` dart->clj now uses cljd's built-in `dart/is?` with `:import`-ed `List`/`Map` (the `["dart:core" :as dart]` alias made every type test false → frozen stayed a raw native map); `portal/dedupe-programs` accumulates first-occurrence order in a vector (the old `assoc`+`vals` fold only orders on small JVM array-maps — Dart hash order scrambled the setup program order vs the frozen wire). The full Gate-4 namespace passes on Dart (8+15+26 = 49 tests, matching JVM/CLJS counts); `goldens.edn`/`wire.json` UNCHANGED.

Orchestrator verification on `d1c775a9f` (do NOT re-run suites): Gate-4 triple JVM 49/984/0; regression 8-ns 171/3856/0 (at `fd19bbd22`, re-running at tip); Gate 16 exit 0; kondo 0/0; CLJD compile green; LIVE WebGPU Apple Metal-3 95 assertions 0 failures (at `fd19bbd22`, re-running at tip); full Dart lane now green locally. Remote tri-host gate re-run IN FLIGHT at dispatch time (r3 run at `f7fc5fe4`: clj 1,578/0, cljs 1,687/0, cljd 1 failure = the wire test above, now fixed).

## Deliverable (complete in your final response)

For each of N1–N6: RESOLVED (evidence) or NOT-RESOLVED (file:line, what remains). Sweep the delta `f7fc5fe4..d1c775a9f` for NEW defects (especially: preflight soundness regressions, the dedupe order change's effect on JVM/CLJS semantics — first-occurrence order is semantically identical to the old array-map behavior, confirm; the fixture ns restructure — no reader-conditional regressions on any host). Verdict: `CONFIRMED-APPROVE` | `STILL-REJECT` (remaining findings). Read-only; no test runs; no file writes.
