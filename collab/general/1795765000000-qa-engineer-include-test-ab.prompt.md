Created-GMT: 2026-11-26 06:3x GMT
Created-Local: 2026-11-26 13:3x +0700
Dispatched-By: master-green orchestrator seat (interactive; owner-approved concurrent dispatch)
Destination: codex exec -m gpt-6.1-terra on jupiter (POOL 2, credits reset; the JVM slow lane is idle)
Task-ID: 1795765000000-qa-engineer-include-test-ab

# Task: the include-test A/B — does var-sharding change `yang.php.antlr.include-test` outcomes?

Role: QA, TDD and Verification Engineer

Implementers:
- Model: gpt-6.1-terra | Assigned: 2026-11-26 13:3x +0700 | Status: active | Rationale: the namespace runs on the JVM slow tier; jupiter is idle

## Context

`yang.php.antlr.include-test` is in the slow var-sharding set (7 slow vars → 4 shard
groups). agy's cross-review found the independence evidence was grep-only and missed
shared state: `test/yang/php/antlr/linked_harness.cljc:59-69` holds a process-wide
delayed content store `(def published (delay (make-published)))` that `publish-units!`
mutably fills across deftests — so each split JVM sees a DIFFERENT store population than
the intact namespace order, and pays `make-published` 4× instead of once. The landed
`841b2926` precedent (include-test 14 failures cold vs 0 in subsystem order) is exactly
this risk shape.

## Mission (measurement round — read-only on tests, no driver edits)

1. Reproduce the CURRENT split behavior: run the 4 shard groups exactly as the nightly
   schedule defines them (`DATOM_SLOW_TESTS=1 clojure -M:test -i :slow -n
   yang.php.antlr.include-test -v <var>…` per group), each in a fresh JVM, in schedule
   order. Record per-group rc/Ran and every assertion outcome.
2. Run the namespace INTACT in one fresh JVM (`DATOM_SLOW_TESTS=1 -i :slow -n
   yang.php.antlr.include-test`). Record rc/Ran and every assertion outcome.
3. Compare dispositions per var: test counts, per-assertion outcomes, failure payloads.
   IDENTICAL → the split is disposition-safe; record it. DIFFERENT on any row → the
   var-sharding must exclude include-test: report exactly which rows differ and which
   group ordering produced them.
4. Also record the wall times of both arms (the 4× `make-published` overhead question:
   sum(shards) vs intact).
5. NO test edits, NO driver edits, NO expected-value changes. This is measurement only.

## Verification (scoped only)

All of steps 1-3 with rc/Ran/wall evidence per arm; kondo not applicable (no edits);
quote differing rows verbatim if any.

## Deliverables

Findings (no branch needed — measurement round; if you create a prototype branch for
run scripts, push it but master gets nothing from it):
`collab/general/1795765000000-qa-engineer-include-test-ab.codex-gpt-6.1-terra.findings.md`
(per-var disposition table both arms, walls, the verdict, head sha). The orchestrator
routes per the verdict: identical → include-test stays sharded; different → the
follow-up round removes it from the var-shard set (it runs intact — agy notes the big
var is ~85% of the namespace anyway).

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
