Completed-GMT: 2026-12-23 18:25:16 GMT
Completed-Local: 2026-12-24 01:25:16 +0700
Coding-Agent: agy
Model: gemini-4-neon-high
Session-ID: b741aca1-b1d2-4c05-92f9-8ca39a555f14
Reviewed-Commit: 1f436fb2a9f6db164ff1f39208db828a399cc7c1 (parent: 527f005eb5db9966d33d9ea8496187e2b8c4d3b5)
Origin-Master-Tip-Audited: e562fd4d1f11ab10d633c5806b03bafb8f002478 (post-A11 merge 67746d90f80f4af4157a53686d8454830ae7ffef)
Reviewed-Files:
  - src/cljc/dao/stream/pipe.cljc (1f436fb2a: +50/-51; origin/master: 338 lines)
  - test/dao/stream/pipe_test.cljc (1f436fb2a: +117/-22; origin/master: 433 lines)

# VERDICT: CHANGES-REQUIRED

Forward-fix review (retroactively ratified merge) of commit `1f436fb2a`
("Resolve pipe arguments at runtime and preserve records across stream
boundaries") against `docs/design/dao.stream.flow.v2.md` (§1, §4, §6.2, §8,
A9–A11), `docs/design/datom.world.md` non-negotiable invariants, and
`collab/dao-postgraphics/1797928300000-reviewer-pipe-macro.gemini-4-neon-high.findings.md`
(P1-1..4, P2-1..2, P3).

Static git-object source review only (strictly read-only; no repository edits
other than this findings file, no test runs). All inspections read committed git
objects directly (`git show 1f436fb2a:...`, `git show origin/master:...`),
unaffected by any uncommitted working-tree state.

---

## Executive Summary

**Two distinct layers must be reported — commit `1f436fb2a` itself succeeded,
but a subsequent merge silently wiped it out on `origin/master`:**

1. **Commit `1f436fb2a` in isolation: CLEAN FIX of all four P1s (P1-1..4), both
   P2s (P2-1..2), and all three P3s from `1797928300000`.**
   - Eliminated all `eval`/`intern`/`*ns*`/`&env`/`*compile-files*` from
     `dao.stream.pipe/pipe`.
   - Replaced unqualified `'identity` with lexically-scoped reducer-form
     `copy-stage` (fixing both macro capture and A9 stripping of `:seal`,
     `:complete`, and `nil`).
   - Moved options from ambiguous leading map to trailing `:options opts`,
     unambiguously freeing leading maps as A10 data and supporting runtime
     option expressions with strict validation.
   - Added `#?(:cljs (:require-macros [dao.stream.pipe]))` and comprehensive
     tests covering all four P1s.
   - Only minor pre-A11 residuals remained inside `1f436fb2a` itself (noted in
     §4 below; `1f436fb2a` also predated A11's separation of `pipe` from
     `evaluate`).

2. **CRITICAL FORWARD-FIX BLOCKER ON `origin/master` (`e562fd4d1`): Merge
   `67746d90f` REVERTED `1f436fb2a`'s macro redesign!**
   - Branch `8ab7d30a5` ("Separate declarative pipe expressions from A11 stream
     evaluation and migrate WGPU") branched off `418015fa1`, whose
     `src/cljc/dao/stream/pipe.cljc` blob (`f9c7976c6c50ffa59e4f7ae273a8a73c0002863d`)
     was identical to pre-redesign `527f005eb` (BEFORE `1f436fb2a`).
   - Merge commit `67746d90f` ("merge: resolve in favor of the A11 surface")
     took `8ab7d30a5`'s `pipe.cljc` and `pipe_test.cljc` wholesale, silently
     dropping `1f436fb2a`'s fixes on `origin/master`:
     - **P1-A (REGRESSION of P1-1 — BLOCKER)**:
       `(intern *ns* sym (eval form))` is **back live** on `origin/master` at
       `src/cljc/dao/stream/pipe.cljc:44-58`, violating `dao.stream.flow.v2.md`
       §1 / §6.2 ("`flow/pipe` evaluates argument expressions once in order and
       captures their values") and `datom.world.md` Invariant #1 (hidden global
       `*ns*` mutation).
     - **P2-A (REGRESSION of P2-1)**: `#?(:cljs (:require-macros [dao.stream.pipe]))`
       was dropped from `origin/master:src/cljc/dao/stream/pipe.cljc:1-10`.
     - **P2-B (REGRESSION of P1-1..4 test coverage)**: `origin/master:test/dao/stream/pipe_test.cljc`
       reverted `pipe-call-resolves-values` back to the AOT-breaking
       `pipe-expansion-captures-values` (`lines 420-433`) and dropped the
       regression tests for P1-1..4 (`pipe-runtime-arguments`,
       `pipe-runtime-factories`, `pipe-copy-preserves-records`,
       `pipe-options-and-data`, `nil` metadata check).

Because this is a forward-fix review on `origin/master`, the verdict is
**`CHANGES-REQUIRED`** until `origin/master`'s `pipe` macro is fixed to pure
runtime argument resolution (`(list '~'-> ~@positions)`), CLJS self-`:require-macros`
is restored, and the P1-1..4 regression tests are reinstated on the A11 surface.

---

## 1. Verification Matrix — Prior Findings (`1797928300000`) in `1f436fb2a` vs `origin/master`

| Prior Finding | Status in `1f436fb2a` | Status on `origin/master` (`e562fd4d1`) | Evidence |
|---|---|---|---|
| **P1-1**: No `eval`/`intern *ns*` at expansion; runtime once-in-order argument evaluation | **FIXED** | **REGRESSED (BLOCKER)** | Fixed in `1f436fb2a:pipe.cljc:350-371` (`(evaluate (pipe-options ...))`). Re-introduced by `67746d90f` at `origin/master:pipe.cljc:44-58` (`(intern *ns* sym (eval form))`). |
| **P1-2**: No unqualified `'identity` macro capture | **FIXED** | **OK (runtime)** / **test dropped** | Fixed via lexically scoped `copy-stage` in `1f436fb2a:pipe.cljc:316-319`. On `origin/master`, `{:fn identity}` lives inside `wire` (`pipe.cljc:88,93`), not macro output, so no local capture; however `(let [identity 42] ...)` regression test was dropped. |
| **P1-3**: Synthetic copy stages preserve `nil`, `:seal`, `:complete` across boundaries | **FIXED** | **OK (runtime)** / **test dropped** | Fixed via reducer-form `copy-stage` in `1f436fb2a:pipe.cljc:316-319` (`lower-stage` skips maps). On `origin/master`, `wire` inserts `{:fn identity}` directly (bypassing `lower-stage`; v1 `:result :value` emits every value verbatim per `flow.cljc:701-704`), so runtime preserves all items; however `pipe-copy-preserves-records` was dropped. |
| **P1-4**: A10 map-as-input disambiguation & runtime options | **FIXED** *(pre-A11)* | **OK (A11)** / **collision test dropped** | Fixed via trailing `:options opts` + strict validation in `1f436fb2a:pipe.cljc:325-327,366-371`. On `origin/master`, A11 removed options from `flow/pipe` entirely (declarations live in `flow/evaluate`). Collision test `{:streams :a :fns :b}` was dropped (only `{:a 1}` remains). |
| **P2-1**: CLJS `#?(:cljs (:require-macros [dao.stream.pipe]))` | **FIXED** | **REGRESSED** | Added at `1f436fb2a:pipe.cljc:28`; dropped by `67746d90f` (`origin/master:pipe.cljc:1-10`). |
| **P2-2**: Test coverage (A3 refusal, declared readable, closures, hygiene, `nil` meta) | **FIXED** | **REGRESSED** | Added 5 tests in `1f436fb2a:pipe_test.cljc:525-609`. `67746d90f` dropped runtime-order/factory/copy/hygiene/meta tests and restored `pipe-expansion-captures-values` (`origin/master:pipe_test.cljc:420-433`). |
| **P3-1/2/3**: Interior stream rejection, L-to-R eval order, `:streams {:in nil}` | **FIXED** | **SUPERSEDED / MIXED** | All 3 fixed in `1f436fb2a`. On `origin/master`, A11 allows declared interior streams by design (§6), `nil` input works, **but** L-to-R runtime eval order is broken by `eval`+`intern` on `(rest positions)`. |

---

## 2. Severity-Ranked Findings (Forward-Fix Action List for `origin/master`)

### P0 — None

No silent data corruption inside `dao.stream.flow` (v1 remains untouched on
`origin/master`).

---

### P1-A — REGRESSION OF P1-1: `eval` + `intern *ns*` re-introduced in `dao.stream.pipe/pipe` on `origin/master` (`origin/master:src/cljc/dao/stream/pipe.cljc:44-58`)

**Evidence (`origin/master:src/cljc/dao/stream/pipe.cljc:44-58`):**
```clojure
#?(:clj
   (defmacro pipe
     "Build an inert expression. Closed interpreter forms capture their values
      at macro expansion on the JVM. Locals and cross-compiled forms construct
      values on the target. Only evaluate pumps the pipe."
     [& positions]
     (let [target? (or (:ns &env) (:nses &env) *compile-files*)
           capture (fn [form]
                     (if (or target? (keyword? form)
                             (some #(contains? &env %) (tree-seq coll? seq form)))
                       form
                       ;; Arbitrary closures cannot be embedded in JVM bytecode.
                       (let [sym (with-meta (gensym "pipe_stage__") {:private true})]
                         (intern *ns* sym (eval form))
                         sym)))]
       `(list '~'-> ~@(take 1 positions) ~@(mapv capture (rest positions))))))
```

**Root cause:** `8ab7d30a5` branched from `418015fa1` (pre-`1f436fb2a`, blob
`f9c7976c6`), and `67746d90f` resolved the merge by discarding `1f436fb2a`'s
`pipe.cljc` and `pipe_test.cljc`.

**Why this violates the spec and invariants:**
1. **Direct violation of `docs/design/dao.stream.flow.v2.md` §1 & §6.2**:
   §1 states: *"`flow/pipe` evaluates argument expressions once in order and
   captures their values. It never invokes stages, realizes a captured sequence,
   creates streams or runs evaluation."* Calling `(eval form)` during
   macroexpansion on `(rest positions)` while leaving `(take 1 positions)` for
   runtime violates both runtime evaluation and left-to-right order.
2. **Direct violation of `docs/design/datom.world.md` Invariant #1**:
   `(intern *ns* sym (eval form))` mutates global namespace state on every
   expansion (including `macroexpand-1`), permanently leaking private
   `pipe_stage__*` vars into `*ns*`.
3. **All original P1-1 functional failures are back live**:
   - Forward-declared stages (`(declare f) (defn p [] (flow/pipe [1] f)) (defn f [x] (inc x))`)
     intern `clojure.lang.Var$Unbound` at expansion and fail with `::invalid-pipe`.
   - Dynamic vars (`binding [*scale* 10]`) and `@atom` in stage factories
     `(partial * *scale*)` freeze their compile-time value instead of reading
     call-time bindings.
   - Stage-factory expressions with per-call state or construction (e.g.,
     `(make-stage)` or `(flow/stateful f (fresh-init))`) execute once at compile
     time and alias across all calls.
   - Semantic divergence between JVM non-AOT vs JVM AOT (`*compile-files*`),
     CLJS (`:ns`), and CLJD (`:nses`); `origin/master:test/dao/stream/pipe_test.cljc:426-433`
     (`pipe-expansion-captures-values`) fails under JVM AOT.

**Required forward-fix:**
Replace `pipe` (`origin/master:src/cljc/dao/stream/pipe.cljc:44-58`) with pure
runtime argument resolution — a single syntax-quoted expression with zero
`eval`, zero `intern`, zero `*ns*` mutation, zero `&env` / `*compile-files*`
branching, and zero gensyms needed:
```clojure
#?(:clj
   (defmacro pipe
     "Build an inert pipeline expression, evaluating argument expressions once
      in order at call time without invoking stages or realizing sequences.
      Only evaluate pumps the pipe."
     [& positions]
     `(list '~'-> ~@positions)))
```
Verification of this expansion:
- Evaluates every argument in `positions` once, left-to-right, at call time.
- Captures live function values (`inc`, `#(* 2 %)`, `(partial * *scale*)`,
  forward-`declare`d vars, lexical closures), keywords (stream refs), stage
  maps, and unrealized lazy sequences without invoking stage bodies or realizing
  sequences.
- Produces a fresh `PersistentList` with `nil` metadata (`(clojure.core/list '-> ...)`).
- Identical semantics across JVM non-AOT, JVM AOT, CLJS, CLJD, and Jolt.

*(Coordination note: if any concurrent namespace-consolidation branch moves
`dao.stream.pipe` into `dao.stream.flow`, it must apply this same fix so
`eval`/`intern` is not propagated into `dao.stream.flow/pipe`.)*

---

### P2-A — REGRESSION OF P2-1: Missing `#?(:cljs (:require-macros [dao.stream.pipe]))` on `origin/master` (`origin/master:src/cljc/dao/stream/pipe.cljc:1-10`)

**Evidence:**
`1f436fb2a:src/cljc/dao/stream/pipe.cljc:28` added
`#?(:cljs (:require-macros [dao.stream.pipe]))` so ClojureScript callers can
write `(:require [dao.stream.pipe :as flow])` and invoke `(flow/pipe ...)` per
the docstring (`origin/master:src/cljc/dao/stream/pipe.cljc:2`) and
`dao.stream.flow.v2.md` §1. Merge `67746d90f` dropped this clause.

**Required forward-fix:**
Restore `#?(:cljs (:require-macros [dao.stream.pipe]))` in the `ns` declaration
hosting `defmacro pipe` (and verify CLJS macro invocation via `:as flow`).

---

### P2-B — REGRESSION OF TEST COVERAGE: P1-1..4 regression tests dropped on `origin/master` (`origin/master:test/dao/stream/pipe_test.cljc`)

**Evidence:**
Compare `1f436fb2a:test/dao/stream/pipe_test.cljc:510-609` against
`origin/master:test/dao/stream/pipe_test.cljc:340-433`:
1. **P1-1 tests reverted/deleted**:
   - `pipe-expansion-captures-values` (`origin/master:pipe_test.cljc:426-433`)
     re-asserts the broken compile-time capture `(is (identical? original (nth expr 2)))`.
   - `pipe-runtime-arguments` (verifying once-in-order L-to-R evaluation with an
     order-tracking atom, plus lexical-closure capture `k`) was deleted.
   - `pipe-runtime-factories` (verifying `declare`d forward stages and dynamic
     `binding` vars) was deleted.
   - No test verifies `(is (nil? (meta expr)))` on the list returned by
     `flow/pipe`.
   - No test verifies that `flow/pipe` does not realize a captured lazy sequence
     (`(flow/pipe (cons :a (lazy-seq (throw ...))) inc)` succeeds at
     construction time per §1).
2. **P1-2 hygiene test deleted**:
   - `(let [identity 42] ...)` shadowing test (`1f436fb2a:pipe_test.cljc:554`)
     was deleted.
3. **P1-3 record-preservation boundary tests deleted**:
   - `pipe-copy-preserves-records` (`1f436fb2a:pipe_test.cljc:553-565`) tested
     `[:a :seal nil :complete :b]` across `(pipe items)`, `(pipe items :out)`,
     `(pipe items :a :b :out)`, `(pipe items sink)` and
     `[:a :seal] :raw render-stage :out`.
   - `origin/master:pipe_test.cljc:344` only tests `(flow/pipe :source :results)`
     with `[1 2]`, never `:seal`, `:complete`, `nil`, consecutive boundary
     keywords `:a :b`, or a leading keyword before a reducer stage.
4. **P1-4 A10 map-as-input collision test weakened**:
   - `origin/master:pipe_test.cljc:345` tests `{:a 1}`, not a map containing
     reserved/options keys such as `{:streams :a :fns :b}`.

**Required forward-fix:**
On `origin/master`'s A11 surface, replace `pipe-expansion-captures-values` with
`pipe-call-resolves-values` (asserting runtime var resolution under `with-redefs`,
no stage invocation, `(list? expr)`, `(= '-> (first expr))`, `(nil? (meta expr))`),
and reinstate tests for:
- once-in-order L-to-R evaluation, lexical closure, unrealized lazy seq capture,
  `declare`d forward stage, and dynamic `binding` stage factory;
- `(let [identity 42] ...)` hygiene on zero-stage and adjacent-stream pipes;
- `[:a :seal nil :complete :b]` preservation across `(flow/pipe items :results)`,
  `(flow/pipe items :a :b :results)`, and `(flow/pipe [:a :seal] :raw render-stage :results)`;
- leading map `{:streams :a :fns :b}` treated as A10 data.

---

## 3. Detailed Audit of Commit `1f436fb2a` Itself

For the historical audit record of the retroactively ratified commit
`1f436fb2a9f6db164ff1f39208db828a399cc7c1`:

### 3.1 Checklist Verification for `1f436fb2a`

| Review Criterion | Result in `1f436fb2a` | Detailed Evidence |
|---|---|---|
| No `eval`/`intern` remnants at expansion | **PASS** | `1f436fb2a:pipe.cljc:350-371` emits `` `(evaluate (pipe-options ~input [~@forms] ~(if options? (peek args) {}))) ``. Zero occurrences of `eval`, `intern`, `*ns*`, `&env`, or `*compile-files*`. |
| Runtime resolution correctness | **PASS** | `pipe-options` (`pipe.cljc:322-347`) receives already-evaluated `input`, `stages` vector, and `opts` map in L-to-R call order. Captures `fn` values without invoking stage bodies; keywords resolve as stream refs (boundaries resolved against `:streams`, declared interior keywords rejected with `::interior-stream`, undeclared interiors denote anonymous logs); direct trailing writers detected via `stream/writer?`; reducer-form stage maps pass through `lower-stage` (`pipe.cljc:81-89`) unwrapped with `:seal`/`:complete` visible; `copy-stage` (`pipe.cljc:316-319`) is a reducer map preserving `nil`, `:seal`, `:complete` across adjacent boundaries. |
| A10 disambiguation | **PASS (minor residual below)** | Trailing `:options opts` eliminates leading-map ambiguity; `{:streams :a :fns :b}` in position 1 is unambiguously A10 map data. Runtime validation enforces `opts` is a map with only `:streams`/`:fns` map values; non-trailing `:options` throws `::invalid-options` at macroexpansion. |
| Hygiene (gensym, no meta) | **PASS** | Macro emits zero local bindings (no variable capture possible, no gensym required) and syntax-quote qualifies `evaluate` and `pipe-options`. `copy-stage` is private and lexically scoped inside `dao.stream.pipe`. `(apply list '-> steps)` constructs a fresh list with `nil` metadata (`pipe.cljc:345`). `#?(:cljs (:require-macros [dao.stream.pipe]))` added (`pipe.cljc:28`). `evaluate` (`pipe.cljc:266-313`) left byte-for-byte unchanged. |
| Test coverage of P1-1..4 | **PASS** | `pipe-call-resolves-values` (P1-1, `nil` meta), `pipe-readable-boundaries` (A3 refusal, declared readable, undeclared output collecting), `pipe-options-and-data` (P1-4 map collision, `{:streams {:in nil}}`, invalid options, interior stream rejection), `pipe-copy-preserves-records` (P1-2 `identity` shadowing, P1-3 `[:a :seal nil :complete :b]` & `:raw render-stage`), `pipe-runtime-arguments` (P1-1 eval order & local closure, `nil` meta), `pipe-runtime-factories` (P1-1 `declare`, `binding`, fresh writer per call). |

### 3.2 Minor Residuals Inside `1f436fb2a` Itself (Historical Notes)

1. **A10 `nil` / non-`coll?` direct input in untouched `evaluate` (`1f436fb2a:pipe.cljc:294`)**:
   Because `1f436fb2a` kept `evaluate` unchanged (`(when-not (or (stream/reader? input) (coll? input)) ...)`),
   `(pipe/pipe nil inc)` or a non-`coll?` `seqable?` (e.g. `java.util.ArrayList`)
   was rejected with `::pipe/invalid-input` even though `dao.stream.seq/from-seq`
   and A10 accept them and `pipe-options` coerced `:streams {:in nil}` to `[]`.
   *(Subsequently fixed in `97114a9ba` and resolved on `origin/master` by A11.)*
2. **Macroexpansion-time `:options` sentinel check untested (`1f436fb2a:pipe.cljc:369-370`)**:
   `pipe_test.cljc:545-549` tested runtime option rejections in `pipe-options`,
   not the compile-time throw when `:options` appears in a non-trailing position
   (or as a stream name). Also `pipe-call-resolves-values` and
   `pipe-runtime-factories` were gated `#?(:cljd nil :clj ...)` (not run on
   CLJS/CLJD, though `pipe-runtime-arguments` ran cross-platform).
   *(Moot under A11, which retired trailing `:options`.)*
3. **Pre-A11 surface**:
   `1f436fb2a` predated A11 (`300ac5558` / `457e76afe`), so its `pipe` macro
   still invoked `evaluate` directly and accepted trailing `:options opts` — both
   intentionally superseded by A11 (`dao.stream.flow.v2.md` §1, §6.2, Precedence).
   The A11 migration in `67746d90f` was right to separate `pipe` from `evaluate`
   and drop `:options`, but erred by reverting `pipe`'s body back to
   `527f005eb`'s `eval`+`intern` implementation.

---

## 4. Summary of Required Forward-Fix Changes (on `origin/master`)

1. **[P1-A — Required]** In `src/cljc/dao/stream/pipe.cljc` (or its consolidated
   home if `dao.stream.pipe` is being folded into `dao.stream.flow`), replace
   `defmacro pipe`'s `eval` + `intern *ns*` implementation with
   `` `(list '~'-> ~@positions) `` and update its docstring to match §1 / §6.2.
2. **[P2-A — Required]** Restore `#?(:cljs (:require-macros [dao.stream.pipe]))`
   (or the hosting namespace's self-`:require-macros`) so CLJS `:as flow`
   callers resolve `flow/pipe`.
3. **[P2-B — Required]** Replace `pipe-expansion-captures-values` in
   `test/dao/stream/pipe_test.cljc` with AOT-safe runtime-resolution tests and
   reinstate P1-1..4 regression coverage (L-to-R eval order, unrealized lazy
   seq, lexical closure, `declare`, `binding`, `(nil? (meta expr))`,
   `(let [identity 42] ...)`, `[:a :seal nil :complete :b]` boundary copy +
   `:raw render-stage`, and `{:streams :a :fns :b}` A10 map input).
