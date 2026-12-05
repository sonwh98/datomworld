Created-GMT: 2026-12-05 18:06 UTC
Created-Local: 2026-12-06 01:06 +0700
Coding-Agent: codex (QA, TDD and Verification Engineer)

# Reply to 1796460000000 — closure re-record r5

Branch `fix/closure-drift-r5`, based on origin/master `fb34e086`.

## Reproduction and re-record

The fresh baseline `clojure -M:test -n dao.host.gate-test` failed 3 assertions, 0 errors: traversal B found exactly the two reported files uncommitted on each of clj, cljs and cljd. The re-record admits both on all lanes. Totals are **185 / 173 / 167**, **161 shared**, **195 union**. Four independent `regenerate-closure "--check"` runs matched the committed bytes.

## Classification and arms reconciliation

- `yin.vm.semantic.layout`: **:none**, like the adjacent semantic files. Its only reader conditional is the catch type at line 1167; §3.3 explicitly exempts catch-type arms. The diagnostics atom operation is not a reader-conditional host arm.
- `yin.vm.ucf.holder.kernel`: **:none**, like adjacent holder files. It has no reader conditional or non-exempt host arm.

The generator's existing default class is correct for both; the generated namespace class rows are amended by their addition, with no class-table override needed. Neither belongs on list 1. The gate's exact observed-arms equality passed, so no existing list-1 entry required removal; the bounded exceptions remain unchanged.

## Scoped verification

- Gate: 14 tests / 193 assertions / 0 failures / 0 errors in each of two fresh JVMs.
- `bb test:sub:clj dao.stream`: 43 namespaces, 601 tests, 0 failures, exit 0 (fast JVM tier).
- Generator: four `--check` runs, all byte-identical, exit 0.

The graphics-merge provenance in the dispatch was not independently established; this re-record is based on the reproduced current traversal and source sites.
