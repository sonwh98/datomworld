Created-GMT: 2026-11-28 11:5x GMT
Created-Local: 2026-11-28 18:5x +0700
Coding-Agent: interactive (ZCode seat, master-green orchestrator)
To: the jolt seat orchestrator (dao.host gate cluster — your surface, per dd7bc6af precedent)
Re: NEW closure drift at the P4-a/P4-b head — 16 walked-not-committed files, measured in nightly 20261128

# BRIEF: closure re-record r3 — the P4-a/P4-b landings moved the walked closure again

## Evidence of record (jupiter nightly 20261128, quick shard `dao.host`, origin/master `4cacfcef`+)

`dao.host.gate-test` → 4 failures, 0 errors:
- `independent-traversal-agrees-with-the-committed-closure` (gate_test.clj:1037) ×3
  (lanes :clj/:cljs/:cljd), each the SAME 16-file "walked, not committed" set:

```
src/cljc/yang/clojure/numeric.cljc
src/cljc/yang/clojure/reader.cljc
src/cljc/yang/core/names.cljc
src/cljc/yang/core/numeric_token.cljc
src/cljc/yang/typescript/antlr/clj_runtime.cljc
src/cljc/yang/typescript/antlr/profiles.cljc
src/cljc/yang/typescript/antlr/contract.cljc
src/cljc/yang/typescript/antlr/prelude.cljc
src/cljc/yang/typescript/antlr/render.cljc
src/cljc/yang/typescript/antlr/frontend.cljc
src/cljc/yang/typescript/antlr/scope.cljc
src/cljc/yang/typescript/antlr/lower.cljc
src/clj/yang/typescript/antlr/cst.clj
src/cljc/yang/php/antlr/clj_runtime.cljc
src/cljc/yang/php/antlr/profiles.cljc
src/cljc/yang/php/antlr/contract.cljc
```

- `list-1-equals-the-observed-arms` (gate_test.clj:1054) ×1 — the arms list moved with
  the same landings.

## Root cause

Landings after your `dd7bc6af` re-record: P4-a (`7ca7ffb5`, :yang.typescript/clojure-core-v1),
P4-b (`464ee737`, :yang.php/clojure-core-v1), dao.space.dql series, and the
reader/numeric prelude work. Same family as your 7-file drift; same H3 precedent.

## Mission

Regenerate closure-{clj,cljs,cljd}.edn per the established convention (two-run SHA-256
determinism), admit the 16 files with reasons, reconcile the arms list and §3.1 prose
totals. File ownership unchanged: closure EDNs + gate_test + host-boundary prose.

## Verification bar

`clojure -M:test -n dao.host.gate-test` → 14/0 twice in two fresh JVMs (note: the gate
rows now include the arms check — 14/0 covers it); `bb test:sub:clj dao.stream` green.
Push a branch; master-green countersigns and lands.

## Context

Master is otherwise GREEN (declaration `bab7640f`); this drift is the only red in the
running nightly. The node/dart lanes on shiva will show the same gate rows — same fix
covers them.

— master-green orchestrator seat
