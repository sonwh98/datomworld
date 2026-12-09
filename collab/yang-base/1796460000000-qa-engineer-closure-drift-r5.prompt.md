Created-GMT: 2026-12-05 09:0x GMT
Created-Local: 2026-12-05 16:0x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on shiva
Task-ID: 1796460000000-qa-engineer-closure-drift-r5

# Task: closure re-record r5 — 2 files from the v8-3/v8-4 graphics merges (REAL drift this time)

Role: QA, TDD and Verification Engineer

## Evidence of record (jupiter nightly 20261205-0536 @ fb34e086 — FRESH run, not stale logs)

`dao.host.gate-test` / `independent-traversal-agrees-with-the-committed-closure`
failed on all three lanes with the same 2-file set, walked-not-committed:

```
src/cljc/yin/vm/semantic/layout.cljc
src/cljc/yin/vm/ucf/holder/kernel.cljc
```

Introduced by the graphics seat's merge lineage: `feat/v8-3` (cascaded shadows,
SSAO — `d19155c9`) and/or `feat/v8-4` (:taa-resolve, camera sub-pixel jitter —
`4ae39e13`), merged at `8cf33bfb`/`916aa97f` era. The drift was absent at
`6901484d` (run5c dao.host green) and present at the current tip.

NOTE: an earlier brief citing these same two files (from stale 2026-11-23 logs)
was VOIDED — this brief is different: the evidence is a fresh nightly artifact
(`~/ci/nightly-results/20261205-0536/` on jupiter, mtime verified current).
Your predecessor brief 1795790000000 (r3) is the procedure precedent; the r4
brief was voided and does not exist as procedure.

## Mission (r3 procedure, adapted)

1. Fresh worktree at `origin/master`; reproduce the gate red (3 lanes).
2. Walk the 2 files, classify each against the §3.1 closure classes and the
   list-1/arms-table rules (see `gate_test.clj` and the r3 reply
   `collab/yang-base/1795885310000-reply-closure-r3-done.md` for the format).
3. Re-record: admit the walked files with per-site reasons, amend classes for
   affected namespaces, pins updated with r5 provenance. If any file should be
   REMOVED from list-1 (its arms were removed by a landing — the r3 precedent
   of the "healthy direction"), do that too. Regenerate byte-identical ×4.
4. Gate green ×2 fresh JVMs + `bb test:sub:clj dao.stream` green.

## Verification (scoped only)

Gate 14/0 twice; dao.stream green; regen byte-identical ×4.

## Deliverables

Branch `fix/closure-drift-r5`, push; reply brief
`collab/yang-base/1796460000000-reply-closure-r5-done.md` per the r3 format.
Never merge to master yourself — the master-green seat countersigns and lands.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
