Created-GMT: 2026-11-29 02:0x GMT
Created-Local: 2026-11-29 09:0x +0700
Dispatched-By: master-green orchestrator seat (interactive; owner-directed audit)
Destination: agy CLI on shiva, model gemini-4-argon, effort high (ARCHITECT audit lane, read-only)
Task-ID: 1795820000000-architect-redundancy-audit

# ARCHITECT AUDIT: test-suite redundancy — what is redundant, duplicated, or obsolete?

The owner asks: "there are a lot of tests. can you audit the tests to see if there are
redundant tests?" This is a READ-ONLY audit of the whole test suite. An Architect ruling
is required for anything that would change what evidence the suite produces — the
non-weakening bar (`docs/agents/build-n-test.md`) applies to every recommendation.

## Scope

All test trees on master (`origin/master` at `5f9eabda`+): `test/**` (Clojure, CLJS, cljd
generated), including the tier structure (quick/slow, subsystem sharding in
`src/dev/subsystems.edn`), the per-host legs (JVM/CLJS/Dart), and the var-shard sets.

## What to look for (rank each finding with evidence)

1. **True duplicates**: the same behavior asserted twice — same inputs, same expected
   outputs, in different namespaces or files (e.g. a quick var and a slow var covering
   the identical case; a namespace-level golden repeating a corpus-level golden row by
   row). Distinguish from intentional parity (JVM/CLJS/Dart legs of the same test are
   NOT duplicates — they are the platform contract).
2. **Subset redundancy**: a broad test whose assertions fully contain a narrower test's
   (the narrow one adds no failure power). Cross-reference assertion sets, not names.
3. **Obsolete tests**: tests pinning behavior that landed contracts have replaced (e.g.
   pre-descriptor goldens superseded by descriptor-profile rows; the P4 catalog guards
   vs the newer catalog rows), or evidence-capture one-shots that outlived their purpose
   (the floatkind one-shot was the precedent — already deleted; look for more).
4. **Redundant coverage ACROSS tiers**: a quick var whose assertions are a strict subset
   of a slow var in the same namespace, or a CLJS row duplicating a JVM row byte-for-byte
   where the contract doesn't require per-leg duplication.
5. **Dead weight**: namespaces with zero unique failure power historically (always green,
   assertions always subsumed) — the `dao.test-slow` empty-JVM precedent.
6. **Unnecessary tests** (owner-directed, distinct from redundancy): tests that assert
   nothing meaningful — single-assertion smoke rows that duplicate compile success (the
   compile already fails the lane); tests of constants or literals (asserting a quoted
   literal equals itself); tests pinned to internal implementation details with no
   contract basis (compare against the design docs — a golden with no contract line
   behind it is a suspect, not automatically removable); debug/scratch deftests left in
   the tree (the floatkind one-shot precedent); tests excluded from every tier/leg but
   still in inventory. For each, the question is: if this test failed, would anything
   of contract value actually be broken? If the answer is no, it is a removal candidate
   — but still rank P3 unless the answer is provably no.

## Hard constraints on every recommendation

- The tri-host parity contract (JVM/CLJS/Dart legs) is NOT redundancy — never propose
  removing a leg.
- The cold-JVM vs subsystem-order two-mode evidence is NOT redundancy.
- Provenance goldens (address pins, custody fixtures) are load-bearing — flag only
  rows duplicating OTHER rows within the same contract.
- Every removal/remerge proposal needs: the exact duplicate pair (file:line both sides),
  the failure-power argument (what the removal loses: nothing provable), and the wall-
  time saving estimate.
- If evidence is unavailable read-only (e.g. per-assertion overlap needs instrumentation),
  name the scoped probe the orchestrator should run.

## Deliverable

Findings `collab/general/1795820000000-architect-redundancy-audit.gemini-4-argon-high.findings.md`:
ranked findings (P1 duplicates/subsets removable safely, P2 removable with a contract
ruling, P3 suspects needing instrumentation), each with file:line evidence on both sides
and the wall-time saving estimate; and the total estimated suite wall if all P1s land.
Read-only: no edits, no test runs; name any scoped probe for the orchestrator.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
