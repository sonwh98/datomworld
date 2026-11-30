Created-GMT: 2026-11-26 06:3x GMT
Created-Local: 2026-11-26 13:3x +0700
Dispatched-By: master-green orchestrator seat (interactive; owner-approved concurrent dispatch)
Destination: codex exec -m gpt-6.1-terra on shiva (POOL 1; flutter/cljd lane is free — the confirmation dart lane closed green)
Task-ID: 1795760000000-qa-engineer-dart-wrapper-proof

# Task: produce the dart per-var wrapper PROOF (the owed obligation before the corpus split can land)

Role: QA, TDD and Verification Engineer

Implementers:
- Model: gpt-6.1-terra | Assigned: 2026-11-26 13:3x +0700 | Status: active | Rationale: debug/verify on shiva where the cljd/flutter lane lives (now idle)

## Context

`yang.typescript.antlr.corpus-test` runs its 6 slow deftests (t1/t2/t3 × bundled/linked,
2,501–8,182s each) SERIALLY in one dart isolate — 29,066s in the last nightly, and it
started 5,547s late (fixed separately by the landed ordering). The proposed optimization:
emit per-var wrapper `_test.dart` files so the single Flutter driver runs the 6 tiers as
concurrent isolates (~29k s → ~6-8k s for the namespace). The prior round
(`1795700000000-…findings.md`) STOPPED because the proof was missing:

1. The generated corpus Dart's test registration functions and fixture construction must
   be preserved EXACTLY across the split — no shared top-level generated state may be
   skipped or duplicated per wrapper.
2. All wrappers must compile under cljd.
3. At least one wrapper must run end-to-end with dispositions identical to the
   whole-namespace run.

## Mission (evidence round — prototype freely in your worktree, land nothing yourself)

1. Inspect the generated corpus Dart (`build/cljd-agg-*/…/corpus_test.dart` from the last
   dart run, or generate fresh): map exactly what a whole-namespace run executes —
   registration calls, top-level state, fixture construction per deftest. Establish
   whether the file has ANY shared top-level mutable state (the source `.cljc` has no
   `use-fixtures`/`defonce` per the slow var-sharding round's inspection; confirm the
   GENERATED artifact agrees).
2. Emit per-var wrapper `_test.dart` files for the 6 corpus slow vars (prototype the
   `cljd_agg.clj` wrapper emission in your worktree — driver prototype, not landed).
3. Compile ALL wrappers (cljd) → rc evidence.
4. Run the SHORTEST var's wrapper end-to-end (t2-linked ~2,501s) in a scoped Flutter
   invocation; compare its dispositions against the same var's run inside the full
   namespace execution from the archived `all.log` (identical test count, assertions,
   pass/fail per row). Record both.
5. If ANY step shows divergence (registration mismatch, fixture difference, disposition
   difference) → STOP, findings only — the split stays blocked.

## Verification (scoped only)

All of steps 1-4 above with rc/wall evidence; kondo clean on any touched driver
prototype; the archived whole-namespace run's rows for the compared var quoted verbatim.

## Deliverables

Branch `fix/dart-wrapper-proof` pushed (prototype + findings); findings
`collab/general/1795760000000-qa-engineer-dart-wrapper-proof.codex-gpt-6.1-terra.findings.md`.
A GREEN proof hands the wrapper emission to the follow-up driver round; a divergence
keeps corpus-test whole. Never merge to master yourself.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
