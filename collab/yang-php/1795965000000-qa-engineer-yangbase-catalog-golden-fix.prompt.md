Created-GMT: 2026-11-30 05:2x GMT
Created-Local: 2026-11-30 12:2x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on jupiter (JVM leg; red confirmed on master)
Task-ID: 1795965000000-qa-engineer-yangbase-catalog-golden-fix

# Task: re-mint the stale frontend-revisions catalog golden (yang.clojure-float-kind-test, 1F)

Role: QA, TDD and Verification Engineer

## Evidence of record (reproduced on master 2026-11-30)

`clojure -M:test -n yang.clojure-float-kind-test` → Ran 29 tests, 681 assertions,
**1 failure, 0 errors**:

```
FAIL in (gate7-repaired-manifest-revisions-and-capabilities) (clojure_float_kind_test.cljc:1580)
other frontends' revisions in the standard catalog are untouched
expected: (= ["antlr-p8"] (frontend/revisions catalog :yang/php))
  actual: (not (= ["antlr-p8"] ["clojure-core-v1" "php-v1"]))
```

## Root cause (pre-attributed, classification (a) stale golden)

The P4-b landing (`464ee737`, :yang.php/clojure-core-v1) added the `clojure-core-v1`
revision row to the php frontend's standard catalog. The gate7 guard row's expected
list predates it. The landed P4-b commit said "fresh goldens" but this row was missed.
Same pin-re-mint family as the earlier catalog goldens (see
`collab/yang-php/1795800000000-brief-yangbase-catalog-golden-stale.md`).

## Mission (your surface: `test/yang/clojure_float_kind_test.cljc` ONLY)

1. Fresh clone/worktree at `origin/master` (`bb gen:antlr` first per convention).
2. Re-mint the expected revisions row at :1580 to the current catalog truth
   `["clojure-core-v1" "php-v1"]`, per-row, with the provenance comment per
   convention (cite `464ee737` / P4-b).
3. Audit the surrounding gate7 test for the same staleness: other frontends' revision
   rows (ts frontend, clojure frontend) and any capabilities rows pinning the old
   catalog shape. Fix any row that provably predates `464ee737` in the same family.
4. NO production code. No other files.

## Verification (scoped only)

`clojure -M:test -n yang.clojure-float-kind-test` → 0 failures, TWICE in fresh JVMs;
clj-kondo clean. Branch `fix/yangbase-catalog-golden`, push it. Findings to
`collab/yang-php/1795965000000-qa-engineer-yangbase-catalog-golden-fix.codex-gpt-6.1-terra.findings.md`
(reproduction rc/Ran before+after, the rows changed, head sha). Never merge to master
yourself — orchestrator countersigns and lands.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
