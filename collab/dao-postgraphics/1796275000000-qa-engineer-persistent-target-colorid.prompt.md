Created-GMT: 2026-12-04 07:0x GMT
Created-Local: 2026-12-04 14:0x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on shiva (dart leg)
Task-ID: 1796275000000-qa-engineer-persistent-target-colorid

# Task: attribute the persistent-target color-id red (1F, new row from the W5 landings)

Role: QA, TDD and Verification Engineer

## Evidence of record (union tree 46d3407e = master + wgpu-renderer fixes, shiva cljd run)

`dao.postgraphics.wgpu-renderer-test/persistent-target-lifecycle-and-dirty-rect`:

```
Expected: (= [0] (mapv :color-id (filter (fn [r] (= :begin-pass (:op r))) records)))
Actual:   [2]
```

A new row from the W5 seat's landings. On plain master (pre-46d3407e) this
namespace ran +9/-17 — the W5 renderer code re-broke 17 rows there; the
landed wgpu-renderer fixes (46d3407e) brought it to this 1 remaining row.

## MOVING-TARGET GUARD (read first)

The W5 seat has android/iOS rounds in flight on this exact renderer. If your
attribution points at code that is unlanded or being actively rewritten on
their side, STOP and report that — do not re-mint against a moving target.
Check `git log --oneline -8 -- src/dao/postgraphics/` first and name the
commits you see.

## Mission

1. Fresh worktree at `origin/master` (`bb gen:antlr`, deps). Reproduce the
   row via `bb src/dev/cljd_agg.clj --only
   dao.postgraphics.wgpu-renderer-test` (or the focused test name).
2. Trace the `:color-id` of the `:begin-pass` record the test observes:
   which code path assigns 2 where the test contract says 0? Read the row's
   own contract comment first — is [0] the documented contract (fresh
   persistent target starts on color 0) or a stale expectation from before
   the target-lifecycle feature?
3. Classify: (a) stale golden (re-mint within the test file, cite the
   contract lines), (c) production defect in the target-lifecycle code
   (STOP, findings with the causal commit), (d) dart-only environment.

## Verification (scoped only)

The namespace via cljd_agg before/after; kondo clean if you edit.

## Deliverables

Branch `fix/persistent-target-colorid` if (a); findings
`collab/dao-postgraphics/1796275000000-qa-engineer-persistent-target-colorid.<model>.findings.md`.
Never merge to master yourself.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
