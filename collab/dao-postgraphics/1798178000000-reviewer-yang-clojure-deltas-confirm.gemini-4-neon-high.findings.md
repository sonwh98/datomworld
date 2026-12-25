# Task: CONFIRM round — yang.clojure delta chain (origin/feat/yang-clojure-deltas)

Role: Adversarial Code Reviewer and Security Auditor (Independent Cross-family Reviewer)

Implementers:
- Model: gemini-4-neon-high (this round) | Assigned: 2026-12-25 11:11 +07 | Status: active | Rationale: independent confirm of the engineer's yang.clojure delta round per orchestrator brief

Scope: 4 commits (66909a91 intersection, bdd056aa6 destructuring, 8e998d306 reader conditionals, dc4a56917 reify) on `origin/feat/yang-clojure-deltas`, worktree /Users/sto/workspace/datomworld-yang-deltas, vs `origin/master`. Diff read per commit; both gates re-run by me in the worktree; 20 reference-behavior probes run against the host Clojure 1.12.4.

## Claim verification table

| Engineer claim | Confirmed | Evidence |
|---|---|---|
| `clojure -M:test -n yang.clojure-test` 108/1015 | **CONFIRMED** | I re-ran it in the worktree: exactly 108 tests / 1015 assertions / 0 failures |
| `clojure -M:test -n yang.clojure.reader-jolt-conditionals-test` 2/10 | **CONFIRMED** | I re-ran it: 2 tests / 10 assertions / 0 failures |
| Jolt lane 2/10 evidence | **CONFIRMED-AS-RECORDED** | Jolt test file exists at /Users/sto/workspace/datomworld-yang-deltas/test/yang/clojure/reader_jolt_conditionals_test.cljc (1139 B, in the diff); runner command `"$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj <ns>` matches the repo's established J1/J2 lane pattern (bb.edn:225-342); src/dev/jolt_test_runner.clj exists. Not re-run here (no bootstrapped jolt checkout in this worktree); the brief's gate for the jolt lane is file+command-documentation, which passes |
| Semantics per delta vs Clojure reference | **CONFIRMED with 3 findings** | 20 live probes against host 1.12.4; F1 (P2), F2 (P3), F3 (P3) below; everything else matches exactly |
| Scope = 7 files; dao.stream.flow/pipe/evaluate untouched | **CONFIRMED** | `git diff origin/master...origin/feat/yang-clojure-deltas --name-only` minus collab = 6 files, exactly 3 src/cljc + 3 test; **zero dao/ paths**. All 7 files explained: findings doc committed with delta 4 is the repo's standing round-record pattern; nothing unexplained |
| reify shape fits future flow-on-yin.vm residency | **CONFIRMED** | Instance = plain guest map of protocol-qualified keyword→closure entries; dispatch = ordinary defn'd guest fns; closures capture factory env (test: `n` and `f` captured, results correct after factory returns). No host classes/interfaces anywhere in the lowering; method tables are ordinary guest data (assoc-able, extendable) — exactly the shape needed for yin.vm's network-mobile interpreter positions (one protocol, fixed arities, captured closures). Loud rejections for everything outside the subset (missing/dup/extra/wrong-arity/undeclared protocol) |
| Node/Dart lanes unrun | **ACCEPTED** | Stated gap; the cljd reader-require shape (`#?@(:jolt [...] :cljd [] ...)`, clojure.cljc:31) is unchanged from prior structure; the CLJS/CLJD compile of the touched files is not exercised by these gates — accepted per brief |

## Selected verification evidence (reference probes, host Clojure 1.12.4)

- `(clojure.set/intersection)` → ArityException (probe 1) — the guest's zero-arg arity error **matches the host**; my initial suspicion of a `([] #{})` divergence was disproven. `(clojure.set/union)` → #{} (probe 16), so the union/intersection asymmetry in the diff is host-faithful, not an inconsistency.
- nil/false-member semantics: `(intersection #{1} nil)`→nil, `(intersection nil #{1})`→nil, `(intersection #{} nil)`→#{}, `(intersection #{nil false 1} #{nil false 2})`→#{nil false} (probes 2-5) — all match the guest impl-intersection fold exactly.
- `{:keys a}` bare symbol: host 1.12 **rejects at macroexpansion via spec** (probe 6) — guest's "requires a vector of symbols" rejection matches; no divergence.
- Qualified `:keys`: `(let [{:keys [foo/bar]} {:foo/bar 1}] bar)` → 1, and the reference expansion binds the **unqualified local** (probes 17/18) — matches the guest's `(name sym)` local + namespace-qualified keyword. `:ns/keys [a]` → binds `a` from `:ns/a` (probe 20) — matches guest's `(or (namespace b) (namespace sym))` rule.
- `& rest` shape: host `[1 2 3]` → rest is `(2 3)` a ChunkedSeq (`vector?` false), exhausted → nil (probes 7/8). Guest lowering `nthnext-form` = `(if (empty? c) nil c)` over `rest`-cursor (clojure.cljc:562-566) — identical, including the nil-exhausted case. The test's `= '[2 3]` mask hides the type but the lowering is genuinely the reference shape.
- Reader conditionals: `:else` **and** `:none` are reserved by host 1.12 (probes 9/10) — guest matches; body-must-be-list (probe 11) — guest matches; top-level splice refused by both (probe 13); map-valued splice: host requires `java.util.List` and `(sequential? {:a 1})` is false (probes 12/15) — the guest's `(sequential? value)` check agrees on every literal its reader can produce; no map-splice divergence (the "map entries" doc line refers to the enclosing map context, which is parity).
- Reference destructure expansion (probe 19) confirms `:as` bound first, then entries in source order with inline 3-arg `get` defaults — guest's reduce-init `[as t]` + per-entry `dsg__get t k default` matches order and eager-default evaluation.
- reify dispatch lowering verified in source: `(cons lookup args)` is a **nested apply** — `(defn step [arg0 arg1] ((dsg__get arg0 :Step/step) arg0 arg1))` — the closure lookup is a legal 2-arity `clj/prim-get`/host `get` (prelude.cljc:45, 3-arity only for `:or` defaults via `prim-get-default`), then the closure is called with receiver+args. Both lanes exercised: `run-library` (test/yang/clojure_test.clj:2509-2516) runs walker and semantic and asserts lane agreement. The `dsg__get` operator cannot be hijacked: `reserved-prefix "dsg__"` (clojure.cljc:474) bans user defs/bindings of that prefix and calls through reserved operators are rejected (clojure.cljc:1383).

## Findings

**P2 | /Users/sto/workspace/datomworld-yang-deltas/src/cljc/yang/clojure.cljc:608 (dsg__get lowering at :1912-1920) + src/cljc/yang/clojure/prelude.cljc:40-45 | Map destructuring silently diverges from the reference for seq-of-entries input.** The reference wraps a map pattern's initializer: `(if (seq? x) (createAsIfByAssoc (to-array x)) x)` (probe 17) — a list/lazy-seq of >=2 entry pairs destructures into its coerced map, e.g. `(let [{:keys [a b]} (list [:a 1] [:b 2])] [a b])` → `[1 2]` on the host. The guest's `dsg__get` path (walker: host `get`; outcomes: `prim-get-default`, map-or-vector only) yields nil on a seq, so the same program silently gives `[nil nil]` — or worse, fires `:or` defaults for keys that are present in the input. Vector input is parity (host `seq?` is false for vectors, so it also binds nil). **Concrete fix:** in `destructure-map`, either mirror the reference coercion (fold-assoc the entries into a map when the initializer is seqable but not associative and not nil) or loudly refuse non-associative map-pattern initializers — the refusal is the honesty-contract minimum this chain already prefers. Add a differential test for the list-of-pairs case and a vector-input parity case.

**P3 | /Users/sto/workspace/datomworld-yang-deltas/src/cljc/yang/clojure.cljc:599 | `(sort-by first jing/canonical-compare ...)` of map-pattern entries reorders binding (and default-expression evaluation) against the reference.** Reference emits entries in pattern source order (probe 19: `:keys` vector order preserved); the guest canonical-sorts entries, so a default expression that references a sibling binding by source order (legal and working on the host for small/array-map patterns) can observe an unbound value in the guest. **Concrete fix:** drop the sort, keep `(dissoc pattern :as :or)` seq order. Test: a two-entry pattern with an order-dependent default.

**P3 | /Users/sto/workspace/datomworld-yang-deltas/src/cljc/yang/clojure.cljc:1919-1920 | Three small branches of the new lowering have zero test coverage.** (a) The `reject! "A local get would capture map destructuring"` hygiene path has no test (`(let [get 1 {:keys [a]} {}] a)` should be a rejection case); (b) namespaced `:ns/keys [a]` qualified keyword is untested though host-verified parity (probe 20); (c) the walker lane's host-`get` 3-arg default form for map destructuring is only indirectly exercised (via `run-library` lane agreement on the fn case) — a direct walker-lane map-default run is cheap insurance. **Concrete fix:** add the three tests; no code change indicated by inspection.

No P0/P1 findings.

## Informational (checked, no action)

- Reader default-resolve of `#?` differs from `clojure.core/read-string`'s optionless default ("Conditional read not allowed", probe 14). Intentional and documented: `yang/read-forms` models the host **compiler's** .cljc reader (which always allows conditionals), and `:read-cond :preserve` is refused loudly. Accepted.
- reify does not define a Var for the protocol name symbol itself, and provides no nominal instance checks/extend/extend-type — documented subset, loud rejections beyond it. Consistent with the yin.vm residency purpose. Accepted.
- `(:require #?@(:jolt [[yang.clojure.reader :as clj-reader]] ...))` splice is pre-existing repo pattern; unchanged risk class on CLJS/ClojureDart lanes.

## Verdict

**CONFIRMED-FIXED** — all engineer claims verified (both re-run gates matched exactly; jolt lane recorded with file+runner documented; 7/7 files in scope; dao.stream.flow/pipe/evaluate untouched on master; reify shape fits the yin.vm residency purpose). The delta chain is **ready to commit**; F1 (P2, silent corner divergence), F2 and F3 (P3) are queued as follow-ups without blocking, consistent with the repo's P2/P3-queued merge practice. Node/ClojureScript/ClojureDart lanes remain unrun — accepted per brief.

Note: per harness operating rules, this report is delivered as text rather than written to the findings path; the coordinator may persist it to /Users/sto/workspace/datomworld/collab/dao-postgraphics/1798178000000-reviewer-yang-clojure-deltas-confirm.gemini-4-neon-high.findings.md if the round record requires the artifact. Repository files were otherwise untouched (read-only confirmed).