Completed-GMT: 2026-12-23 18:48:00 GMT
Completed-Local: 2026-12-24 01:48:00 +0700
Coding-Agent: agy
Model: gemini-4-neon-high
Session-ID: 77060908-cdd3-469a-b62a-15f2da4e2c42
Confirmed-Branch: origin/feat/flow-v2-forward-fix
Confirmed-Commit: d42baff0c7eb7750c35a375fb4de791b29f627c1 (base: origin/master 4d34d7d6929218cf6ca71a4e39b28a095b754b2b; commits: 594efa9d4, 89b116dfb, d42baff0c)
Confirmed-Files:
  - src/cljc/dao/stream/flow.cljc
  - src/cljc/dao/stream/seq.cljc
  - test/dao/stream/flow_test.cljc
  - test/dao/stream/pipe_test.cljc
  - test/dao/stream/seq_test.cljc
  - test/yang/postgraphics/stage_test.cljc

# OVERALL VERDICT: CONFIRMED-FIXED (ALL 3 REVIEWS)

Read-only confirmation review of `origin/master...origin/feat/flow-v2-forward-fix`
(`4d34d7d69..d42baff0c`) against all three prior `CHANGES-REQUIRED` reviews:

| Prior Review File | Verdict |
|---|---|
| `collab/dao-postgraphics/1797943000000-reviewer-from-seq.gemini-4-neon-high.findings.md` | **CONFIRMED-FIXED** |
| `collab/dao-postgraphics/1797944000000-reviewer-a11-surface.gemini-4-neon-high.findings.md` | **CONFIRMED-FIXED** |
| `collab/dao-postgraphics/1797945000000-reviewer-pipe-macro-redesign.gemini-4-neon-high.findings.md` | **CONFIRMED-FIXED** |

## Read-Only Verification Executed Against Branch Tip (`d42baff0c`)

Exported the 6 changed files from `origin/feat/flow-v2-forward-fix` into an
isolated scratch directory (zero modifications to the repository working tree
or git refs) and executed:
- **JVM test suite** (`dao.stream.flow-test`, `dao.stream.pipe-test`,
  `dao.stream.seq-test`, `yang.postgraphics.stage-test`):
  **69 tests, 664 assertions, 0 failures, 0 errors.**
- **Jolt test suite** (same 4 namespaces):
  **66 tests, 657 assertions, 0 failures, 0 errors.**
- **`clj-kondo`** on all 6 changed files: **0 errors, 1 pre-existing warning**
  (`test/yang/postgraphics/stage_test.cljc:5:14` duplicate require of
  `dao.stream.flow` under `:as engine` and `:as flow`).
- **Adversarial JVM probe suite (50+ assertions)** covering: zero-`boot!`
  ingress A10 refusals, direct `#'dao.stream.flow/read-input!` propagation,
  `from-seq` invalid option/limit cases, implicit `:results` & direct final
  writer (with and without stages) & collision rejections, tagged `#dao/stream`
  literals vs raw maps containing `:dao.stream/type`, writer-only sink
  exception/`nil`/`:transport-error` non-retry & never-closed guarantees,
  `defrecord` handle role resolution before seq conversion, reserved names at
  ingress/interior/egress, `(flow/stateful :not-a-fn {})`, `macroexpand-1`
  non-AOT vs AOT (`*compile-files* true`) equivalence, and zero `*ns*`
  interning. **All probes passed.**

---

## 1. Confirmation: `1797943000000-reviewer-from-seq.gemini-4-neon-high.findings.md` — **CONFIRMED-FIXED**

| Finding | Status | Branch-Tip Evidence (`d42baff0c`) |
|---|---|---|
| **P1-1**: `read-input!` swallowing A10 type refusals (`::string-input`, `::not-seqable`) into `:partial :interrupted` | **CONFIRMED-FIXED** | `src/cljc/dao/stream/seq.cljc:41-48` adds `validate-input!` checking `string?` (`::streams/string-input`) and `(or (nil? input) (seqable? input))` (`::streams/not-seqable`) without realizing records. `src/cljc/dao/stream/flow.cljc:1582-1587` (`pipe-plan`) calls `streams/validate-input!` **before `boot!`** (live-probed: 0 `boot!` calls on string/scalar embedded & `:streams`-declared ingress). `src/cljc/dao/stream/flow.cljc:1425-1439` (`read-input!`) also explicitly rethrows `#{::streams/string-input ::streams/not-seqable}` while continuing to catch runtime realization/reader failures into `nil` so `refused-input-never-publishes-a-prefix` stays intact. `seq.cljc:74-85` also closes `writer` on exception during `from-seq`. |
| **P1-2**: `from-seq` silently ignoring unknown option keys and throwing raw `IllegalArgumentException` on odd/non-map trailing args | **CONFIRMED-FIXED** | `src/cljc/dao/stream/seq.cljc:51-61` (`parse-limit`) parses `[input & args]` explicitly: single map `(and (= 1 (count args)) (map? (first args)))` or even-length args via `(apply hash-map args)` (portable across CLJ/CLJS/CLJD/Jolt; no `array-map`). Rejects unknown keys (`:limt 1`, `{:max 2}`), odd args (`:limit`, `:limit 2 :max`), and non-map trailing args (`5`, `nil`) with `::streams/invalid-options`; preserves `::streams/invalid-limit` for non-integer or negative `:limit`. Verified live on JVM and Jolt. |
| **P2-1**: Test coverage gaps in `test/dao/stream/seq_test.cljc` | **CONFIRMED-FIXED** | Added `settlement-record` (`seq_test.cljc:81-91`) asserting `streams/signal!` A2 records for both `fault = nil` (omitting `::flow/fault`) and `fault = {:code ::x}`; extended `seq-order-and-settlement` (`seq_test.cljc:22-30`) with `[]`/`{}`/`#{}`, `descriptor-identity-consistent?`, `log/transport-type`, and `:dao.stream/newest` -> `:dao.stream/end`; added `option-refusals` (`seq_test.cljc:94-100`) covering bad options, `:limit 0` on `(lazy-seq nil)` and `(iterate inc 0)`, and non-seqables `:kw`/`false`/`(from-seq [])`; added `data-routing` (`seq_test.cljc:103-113`) and `java-iterable` (`seq_test.cljc:42`) testing `flow/evaluate` A10 ingress routing and refusals. |

*(P3-1 JVM `CharSequence` and P3-2 double-buffering were informational notes.)*

---

## 2. Confirmation: `1797944000000-reviewer-a11-surface.gemini-4-neon-high.findings.md` — **CONFIRMED-FIXED**

| Finding | Status | Branch-Tip Evidence (`d42baff0c`) |
|---|---|---|
| **P0-1**: Implicit `:results` for missing final name and direct final writer | **CONFIRMED-FIXED** | `flow.cljc:1553-1569` (`pipe-plan`) recognizes trailing `stream/writer?` as `direct?` bound to implicit `:results`, appends implicit `:results` when the final position is a stage, and rejects collisions (`:results` already present in `names`, or `direct?` when `:results` is already in `:streams`). Verified live for `(flow/pipe [1 2 3] inc)`, `(flow/pipe [1 2 3] inc sink)`, `(flow/pipe [1 2 3] sink)`, and collision cases. |
| **P0-2**: `:partial` preserves observed records and accepted prefixes (no wipe to `[]`) | **CONFIRMED-FIXED** | `flow.cljc:1480-1524` (`observe`, `batch-result`) always observes every named stream from `:dao.stream/oldest` (stopping cleanly at `:dao.stream/end` or `:dao.stream/blocked`), preserving observed ingress records and accepted output prefixes on `:partial` while emitting `[]` for streams with zero records. Updated assertions in `pipe_test.cljc:90, 134` and `stage_test.cljc:84-85, 123-124`. |
| **P1-1**: `pipe` macro `eval`/`intern *ns*` | **CONFIRMED-FIXED** | `flow.cljc:1293-1297` replaced with pure runtime `` `(list '~'-> ~@positions) ``. Zero occurrences of `eval`, `intern`, `*ns*`, `&env`, or `*compile-files*` in `flow.cljc`. |
| **P1-2**: Creation spec disambiguation (`#dao/stream` literals vs raw maps) & complete-retention enforcement | **CONFIRMED-FIXED** | `flow.cljc:1347-1356` (`creation-spec`) validates `{::literal/value ...}` via `literal/stream-literal?`, `(= :creation-spec (literal/classify value))`, `(= log/transport-type (:dao.stream/type spec))`, and `(= :complete (get spec ::retention :complete))`, rejecting invalid literals/ringbuffer/evicting specs cleanly as `::flow/invalid-pipe` (no leaked `dao.stream.literal` exceptions). Removed `dao.stream.ringbuffer` require and transport from `pipe-transports` (`flow.cljc:1377-1381`). Raw maps containing `:dao.stream/type` are treated as A10 data at ingress and rejected at interior/egress. |
| **P1-3**: Writer-only final sinks, post-settlement delivery, `:sink-fault`, and §7.1 handle restrictions | **CONFIRMED-FIXED** | Removed `borrow` and forged handle capability claims. `flow.cljc:1384-1392` (`deliver!`) + `1518-1521` (`batch-result`) execute the topology on fresh complete-retention memory logs, collect the output vector, then perform post-settlement delivery with `(append-class (attempt #(stream/append! sink item)) false)` (`clean? = false`): retries only `:full`/`:refused` with `:retry? true` (bounded 64), never retries `:transport-error`/exceptions/invalid outcomes (`:uncertain`), never replays accepted items, never closes borrowed sinks, preserves the collected vector under `target`'s name, and reports `:partial` with `::flow/reason :sink-fault`. Interior handles are rejected explicitly per §7.1 (`flow.cljc:1575-1577`). `stage_test.cljc` deleted `controlled-log` and uses raw `IDaoStreamWriter` sinks directly. |
| **P1-4**: Non-ingress A10 data rejection, handle role resolution before seq conversion, ingress invalid types | **CONFIRMED-FIXED** | `flow.cljc:1571-1587` checks `handle?` before `creation-spec` and before `streams/validate-input!`. Non-ingress A10 data (including with empty ingress `[]`) rejects with `::flow/invalid-pipe`; `defrecord`/reified reader-only at egress rejects with `::flow/invalid-pipe`; `defrecord`/reified writer-only at ingress rejects with `::flow/invalid-handle`; string/scalar ingress rejects before `boot!` with `::streams/string-input`/`::streams/not-seqable`. |
| **P1-5**: Repeated logical streams, reserved v1 namespaces, `:runtime`/`:results` collisions | **CONFIRMED-FIXED** | `flow.cljc:1543-1548` (`same-stream?`) + `1563-1568, 1583-1585` reject duplicate caller names (including implicit `:results`), `:runtime`, v1 `reserved?` (`dao.stream.flow`, `dao.stream.flow.local`), internal namespaces (`dao.stream.flow.internal`, `dao.stream.pipe`), and identical or same-`:dao.stream/identity` ingress/egress handles (and no interior handle is permitted). |
| **P1-6**: `:runtime` on both outcomes & resumable `::flow/pending` teardown without prematurely closing controls | **CONFIRMED-FIXED** | `flow.cljc:1496-1540, 1604-1621` returns `:runtime` on `:complete`, `:partial`, and `::flow/pending` (`(:runtime closed rt)`), wraps `publish-input!`/`pump` in `try/catch/finally` so `reader` always closes and `close-flow!` always runs, and when `(= ::pending (::outcome result))`, skips closing `lifecycle`/`settlement` in `finally` and returns `::flow/controls [lifecycle settlement]` so callers can resume `flow/close!` to `::flow/ok` before closing controls (`bounded-pump-and-close`, `teardown-after-step-exception`). |
| **P2-1**: Deterministic multi-stream fault selection & close-turn faults | **CONFIRMED-FIXED** | `flow.cljc:1470-1477, 1506-1517` accumulates `close!` diagnostics, observes `(:lifecycle runtime)` alongside `(:streams runtime)`, and selects highest-severity fault deterministically via v1 `partial-reason`. Verified by `producer-fault-precedes-upstream-warning` and `close-turn-fault`. |
| **P2-2**: Empty/single-element pipes rejected; `callable?` instead of `fn?` | **CONFIRMED-FIXED** | `flow.cljc:1602` requires `(<= 3 (count expr))`, rejecting `(flow/pipe)` and single-element `(flow/pipe x)`. `stateful`, `lower-stage`, and `wire` use `callable?`. Verified by `pipe-options-and-data` and `callable-stages` (`defmulti`, `#'inc`). |
| **P2-3**: `flow/stateful` & CLJS `:require-macros` | **CONFIRMED-FIXED** | `flow.cljc:11` has `#?(:cljs (:require-macros [dao.stream.flow :refer [pipe]]))`; `flow.cljc:1300-1304` defines `stateful` with `callable?` validation; `flow_test.cljc:829` updates the `ns-publics` contract to include `'stateful`; `pipe_test.cljc:62` adopts `flow/stateful`. |
| **P2-4**: Pinned broken test assertions fixed & missing A11 test coverage added | **CONFIRMED-FIXED** | All 6 broken assertions fixed (`pipe_test.cljc:90, 134, 223, 355-363, 437-440`, `stage_test.cljc:81-85, 121-124`) and all 7 missing coverage areas added across `pipe_test.cljc` and `stage_test.cljc`. |

---

## 3. Confirmation: `1797945000000-reviewer-pipe-macro-redesign.gemini-4-neon-high.findings.md` — **CONFIRMED-FIXED**

| Finding | Status | Branch-Tip Evidence (`d42baff0c`) |
|---|---|---|
| **P1-A**: `eval`/`intern *ns*` regression in consolidated `dao.stream.flow/pipe` | **CONFIRMED-FIXED** | `src/cljc/dao/stream/flow.cljc:1293-1297` is pure runtime `` `(list '~'-> ~@positions) `` with zero `eval`/`intern`/`*ns*`/`&env`/`*compile-files*` remnants anywhere in `flow.cljc`. Live-probed: `macroexpand-1` returns `(clojure.core/list '-> ...)`, non-AOT (`*compile-files* false`) and AOT (`*compile-files* true`) expansions are identical, and `(count (ns-interns *ns*))` is unchanged. |
| **P2-A**: CLJS `:require-macros` | **CONFIRMED-FIXED** | `src/cljc/dao/stream/flow.cljc:11` declares `#?(:cljs (:require-macros [dao.stream.flow :refer [pipe]]))` on the consolidated namespace (matching repository convention). |
| **P2-B**: P1-1..4 regression tests reinstated on A11 surface | **CONFIRMED-FIXED** | `test/dao/stream/pipe_test.cljc` replaces `pipe-expansion-captures-values` with `pipe-call-resolves-values` (`437-440`) and reinstates `pipe-runtime-factories` (`442-453`: `declare`, dynamic `binding`, fresh writer per call), `pipe-runtime-arguments` (`466-480`: L-to-R eval order, lexical closure, `list?`, `nil` meta, unrealized `lazy-seq`, no stage/sink execution at construction), `pipe-copy-preserves-records` (`483-490`: `(let [identity 42] ...)` hygiene, `[:a :seal nil :complete :b]` across single/adjacent boundary copies and `:raw render-stage`), and `pipe-options-and-data` (`493-501`: `{:streams :a :fns :b}` and `{:dao.stream/type :app/event :x 1}` as A10 map data). |

---

## Non-Blocking Informational Notes

1. **Combined producer fault + sink failure precedence (`flow.cljc:1521`):**
   If a topology settles `:partial :producer-fault` with a non-empty accepted
   prefix AND a final `sink` also fails during post-settlement delivery of that
   prefix, `(if sink-failed? :sink-fault reason)` overwrites `:producer-fault`
   with `:sink-fault` (both yield `:partial`, so consumer commitment gates
   reject either way, and §6 states *"Sink failure makes the result partial
   with reason `:sink-fault`"*). No change required for sign-off.
2. **Pre-existing `clj-kondo` warning (`test/yang/postgraphics/stage_test.cljc:5:14`):**
   `stage_test.cljc` requires `dao.stream.flow` twice (`:as engine` and
   `:as flow`), producing 1 lint warning (0 errors). Pre-existing from namespace
   consolidation; non-blocking.
