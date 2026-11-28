Created-GMT: 2026-11-29 01:0x GMT
Created-Local: 2026-11-29 08:0x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on jupiter (POOL 2, reset; the red is on the JVM leg)
Task-ID: 1795810000000-qa-engineer-yinrepl-25f-attribution

# Task: attribute the yin.repl 25F quick-shard red (query/ast-query/dht rows)

Role: QA, TDD and Verification Engineer

## Evidence of record (jupiter nightly 20261128-1113, quick shard `yin.repl`, head `4cacfcef`+)

25 failures, 0 errors across:
- `query_test.cljc:137` `a-def-is-queryable-by-its-name-and-facts` ×8
- `query_test.cljc:285` `a-collection-binding-walks-the-operands-vector` ×4
- `ast_query_e2e_test.cljc:97` `join-dollar-ast-and-occ-via-yin-address` ×4
- `ast_query_e2e_test.cljc:247/258` `reset-and-vm-selection-clear-ast-relations-fresh-eval-repopulates` ×8
- `dht_test.cljc:975` `the-repl-queries-a-remote-index-through-the-same-plain-path` ×1

Recent landings in this area: the dao.space.dql series (`4dfde2bd`..`cf7d57ce` — CLI,
jing/get reader fix, doc), the P4-a/P4-b descriptor defaults, and
`1ad1cbf5` `dao.jing.dht.peer` standalone storage peer.

## Mission (attribution round — measurement only, stop conditions per the template)

1. Reproduce isolated in your own worktree at `origin/master` (fresh, `bb gen:antlr`):
   `clojure -M:test -n yin.repl.query-test -n yin.repl.ast-query-e2e-test -n
   yin.repl.dht-test` (the affected namespaces). Record rc/Ran per ns and each failing
   row verbatim with expected/actual.
2. Bisect the cause against the recent landing set: check out the pre-dql head
   (`bab7640f`) in a second worktree and run the same namespaces — do the rows pass
   there? (Bisect only if needed: the failing rows' payloads usually name the surface.)
3. Classify per row: (a) stale golden (cite the contract lines), (b) pin drift, (c)
   production defect, (d) order/environment dependence (paired run proof). The dht row
   at :975 involves the new `dao.jing.dht.peer` — check whether it needs that peer's
   build step the quick lane doesn't run (an unattributed lane-setup gap would be
   (d)).
4. Fix authority: (a) only, only within the failing test files. (b)/(c) → STOP,
   findings only. (d) → report the setup step; the driver fix is routed separately.

## Verification (scoped only)

Per-row reproduction lines; the bisect arm's rc/Ran; kondo clean if you edit test files
under the (a) authority.

## Deliverables

Branch `fix/yinrepl-25f` if (a) fixes; findings
`collab/exception-track/1795810000000-qa-engineer-yinrepl-25f-attribution.codex-gpt-6.1-terra.findings.md`
(per-row table, bisect evidence, head sha). Orchestrator countersigns and lands, or
routes per findings. Never merge to master yourself.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
