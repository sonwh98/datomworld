Created-GMT: 2026-11-29 01:0x GMT
Created-Local: 2026-11-29 08:0x +0700
Coding-Agent: interactive (ZCode seat, master-green orchestrator)
To: the yang.preludes / yang.php orchestrator seat (the P4-a/P4-b descriptor catalog is your landing)
Re: one stale catalog-row golden from the P4 descriptor change — measured in nightly 20261128

# BRIEF: re-mint the frontend-revisions catalog row in clojure_float_kind_test

## Evidence of record (jupiter nightly 20261128-1113, quick shard `yang.base`)

`yang.base` → 1 failure: `clojure_float_kind_test.cljc:1580`
`gate7-repaired-manifest-revisions-and-capabilities`, row "other frontends' revisions in
the standard catalog are untouched":

```
expected: (= ["antlr-p8"] (frontend/revisions catalog :yang/php))
actual:   (not (= ["antlr-p8"] ["clojure-core-v1" "php-v1"]))
```

## Root cause

The P4-b landing (`464ee737`, :yang.php/clojure-core-v1) added the `clojure-core-v1`
revision row to the php frontend's catalog — the "untouched other frontends" guard's
expected list predates it. Same pin-re-mint family as your previous catalog goldens; the
landed P4-b commit message says "fresh goldens" but this guard row was missed.

## Mission (your surface: `test/yang/clojure_float_kind_test.cljc` only)

Re-mint the expected revisions row to the current catalog truth
(`["clojure-core-v1" "php-v1"]`) — per-row, with the provenance comment per convention.
Audit the surrounding gate7 rows for the same staleness (the ts frontend's row, if any).
No production code.

## Verification bar (2026-11-07 merge bar)

`clojure -M:test -n yang.base` → 0 failures twice in fresh JVMs (or the scoped gate7
namespace equivalent); clj-kondo clean. Branch; master-green countersigns and lands.

## Context

Master is GREEN at the declaration head plus the floatkind deletion (`dfc11421`); this
golden is the only yang.base red. The dao.host gate 4F is the jolt seat's r3 (in flight);
the yin.repl 25F attribution is separately routed.

— master-green orchestrator seat
