Completed-GMT: 2026-12-23 14:27:38 GMT
Completed-Local: 2026-12-23 21:27:38 +0700
Coding-Agent: agy
Model: gemini-4-neon-high
Session-ID: 0909c4ae-56c8-41bc-8f68-ce2e4a2f177f
Reviewed-Commit: 527f005eb5db9966d33d9ea8496187e2b8c4d3b5 (origin/feat/pipe-macro)
Reviewed-Files:
  - src/cljc/dao/stream/pipe.cljc (+58 lines: lines 313–370; lines 1–312 unchanged)
  - test/dao/stream/pipe_test.cljc (+57/-1 lines: line 12, lines 465–516; existing 14 tests unchanged)

# VERDICT: CHANGES-REQUIRED

Cross-family independent review (Gemini family reviewing codex implementation)
against `docs/design/dao.stream.flow.v2.md` (§1 concept budget, §6.2 `flow/pipe`,
§8 portability, amendments A1–A10), `docs/design/datom.world.md` non-negotiable
invariants, `src/cljc/dao/stream/pipe.cljc` (`evaluate`), and
`src/cljc/dao/stream/flow.cljc` (`inert!`, `normalize-live`).

Static source review only (strictly read-only; no repository edits or test runs).

## Summary

The macro cleanly keeps `flow.cljc` untouched (0 diff), keeps `pipe/evaluate`
and all 14 existing tests byte-for-byte unchanged, lowers solely to
`pipe/evaluate` with a fresh metadata-free `(apply list '-> ...)` inert list,
avoids invoking stage bodies at macro call sites, and was verified by the author
on both JVM and Jolt (18 tests / 208 assertions).

However, **4 P1 bugs** in `dao.stream.pipe/pipe` (`pipe.cljc:315-370`) plus
**2 P2 issues** require a fix pass before landing:

1. **P1-1 (`pipe.cljc:351-358`)**: Expansion-time `(eval form)` +
   `(intern *ns* sym ...)` evaluates arbitrary closed expressions at compile
   time (breaking trailing direct writers like `(make-sink)`, forward `declare`d
   stages, dynamic `binding` / `@atom` factories), permanently leaks private
   vars into `*ns*` on every expansion (hidden global mutable state), and splits
   runtime semantics between JVM non-AOT/Jolt vs JVM AOT/CLJS/CLJD (breaking its
   own test under AOT).
2. **P1-2 (`pipe.cljc:345, 347`)**: Unqualified `'identity` causes macro
   variable capture when a caller binds a local `identity` or excludes
   `clojure.core/identity`.
3. **P1-3 (`pipe.cljc:341-347, 368`)**: Synthetic `identity` copy stages
   inserted for interior/boundary keywords or zero-stage pipes are wrapped by
   `lower-stage` under A9, silently dropping `nil`, `:seal`, and `:complete`
   (breaking reducer stages downstream of a keyword and pass-through copies).
4. **P1-4 (`pipe.cljc:333-336`)**: Leading-options detection
   `(and (map? input) (or (contains? input :streams) (contains? input :fns)))`
   collides with A10 map-as-input data and silently misparses non-literal /
   local-bound options maps.
5. **P2-1 (`pipe.cljc:22-28, 318, 330`; `pipe_test.cljc:12`)**: CLJS/CLJD/AOT
   macro expansion was not executed/verified while `pipe.cljc:330` asserts
   target behavior without noting it is unverified, and `dao.stream.pipe` omits
   `#?(:cljs (:require-macros [dao.stream.pipe]))` needed for its own docstring's
   `[dao.stream.pipe :as flow]` CLJS usage.
6. **P2-2 (`pipe_test.cljc:465-516`)**: Missing test coverage for A3 refusal
   through `pipe`, declared readable stream handle in `:streams`, lexical-closure
   stages, zero-stage/interior-keyword reducer pipelines, and explicit
   `(nil? (meta stages))` assertion.

---

## Checklist Verification Matrix

| # | Checklist Item | Status | Notes |
|---|---|---|---|
| 1 | Macro correctness (capture-at-expansion, keywords pass through, no body eval at call site, inert list to `pipe/evaluate`) | **FAIL (P1-1)** | Emits `(apply list '-> ...)` to `evaluate` without invoking stage bodies; however `eval` + `intern *ns*` breaks trailing writers, `declare`, `binding`/`@atom`, leaks vars, and diverges under AOT/CLJS/CLJD. |
| 2 | Input forms (A1–A3: data first position, owned readable finite-or-refused, keyword stream refs declared-or-anonymous) | **FAIL (P1-4, P2-2)** | Leading opts map detection collides with A10 map-as-input and fails on local-bound opts. A3 refusal and declared readable handle in `:streams` are untested via `pipe`. |
| 3 | A9 wrapping (bare fn wrapped, reducer maps pass through, mixed plain+reducer) | **FAIL (P1-3)** | Bare fn and mixed reducer paths work when no synthetic copy stage is inserted, but synthetic `identity` for interior/empty keywords is A9-wrapped and eats `:seal`, `:complete`, and `nil`. |
| 4 | Hygiene (no double-expansion/capture, no metadata leakage, Jolt/CLJS/CLJD verified or documented, `evaluate` unchanged) | **FAIL (P1-1, P1-2, P2-1)** | `evaluate` and existing 14 tests untouched; fresh `(apply list '-> ...)` has `nil` meta; gensyms prevent double-eval of inputs/opts/stages. Fails on unqualified `'identity` local capture (P1-2), `*ns*` mutation on `macroexpand` (P1-1), and missing CLJS self-`:require-macros` + unverified CLJS/CLJD/AOT docstring claim (P2-1). |
| 5 | Concept budget (§1 law: sugar only, docstring/spec alignment) | **WARN (P1-1, P3)** | No new runtime concept or IR/transport addition. However expansion-time `intern` leaks a host-compiler mechanism (`"Use trusted forms"` caveat) and runtime split into pure sugar. |

---

## Severity-Ranked Findings

### P0 — None

No P0 findings. `flow.cljc` and `pipe/evaluate` are untouched, happy-path data
and named-boundary pipelines execute cleanly over `evaluate`, and the emitted
`(-> ...)` list is built programmatically with `nil` metadata.

---

### P1-1 — `capture` (`eval` + `intern *ns*`) executes arbitrary closed expressions at compile time, breaks `declare`/dynamic vars/direct writers, leaks `*ns*` vars, and splits JVM non-AOT vs AOT/CLJS/CLJD semantics (`pipe.cljc:351-358`)

**Evidence:**
```clojure
           target? (or (:ns &env) (:nses &env) *compile-files*)
           capture (fn [form]
                     (if (or target? (some #(contains? &env %) (tree-seq coll? seq form)))
                       form
                       (let [sym (with-meta (gensym "pipe_stage__") {:private true})]
                         (intern *ns* sym (eval form))
                         sym)))
           stages (mapv capture stages)
```

Concrete failure modes:

1. **Trailing direct writer expressions execute once at compile time**:
   `pipe.cljc:325-326` advertises `"A final writer may also be supplied directly"`,
   detected at runtime via `writer?#` (`pipe.cljc:364`). Because
   `(mapv capture stages)` runs *before* runtime writer detection and treats any
   expression without symbols in `&env` as capturable:
   ```clojure
   (defn write-fresh! [xs]
     (pipe/pipe xs inc (make-sink)))
   ```
   `(make-sink)` has no locals in `&env`, so `(eval '(make-sink))` runs **once
   during compilation** (or `macroexpand-1`), interns that handle into `*ns*`,
   and silently reuses the same compile-time handle across every call to
   `write-fresh!`.
2. **Forward-declared stages (`declare`) and non-top-level `(do (defn ...) (pipe ...))` crash at runtime with `::pipe/invalid-pipe`**:
   ```clojure
   (declare step-b)
   (defn run-b [xs] (pipe/pipe xs step-b))
   (defn step-b [x] (inc x))
   ```
   When `run-b` expands, `#'step-b` exists as `clojure.lang.Var$Unbound`.
   `(eval 'step-b)` returns the `Var$Unbound` sentinel, which `capture` interns
   into `pipe_stage__NNNN`. After `step-b` is defined, calling `(run-b [1 2])`
   passes `Var$Unbound` into `evaluate`, failing `stage-list?` with
   `::pipe/invalid-pipe`.
3. **Dynamic vars (`binding`) and dereferenced state (`@atom`) are silently frozen at compile time**:
   ```clojure
   (def ^:dynamic *k* 1)
   (defn scaled [xs] (pipe/pipe xs (partial * *k*)))
   (binding [*k* 10] (scaled [1 2])) ; => :out [1 2], expected [10 20]
   ```
   Similarly, `(pipe/pipe xs inc @shared-sink)` freezes `@shared-sink` (often
   `nil`) at compile time and crashes at runtime.
4. **Hidden global mutable state / permanent `*ns*` var leak**:
   Every macroexpansion — including tooling, REPL inspection, or
   `(macroexpand-1 '(pipe/pipe [1 2 3] inc))` — permanently mutates `*ns*` by
   interning a new uncollectable private var `pipe_stage__NNNN`. This violates
   `docs/design/datom.world.md` Non-Negotiable Invariant #1 ("Do not introduce
   hidden global state").
5. **Semantic split across compilation modes (and AOT test breakage)**:
   `target?` disables `capture` when `*compile-files*` is `true` (JVM AOT),
   `(:ns &env)` (CLJS), or `(:nses &env)` (CLJD). Thus the exact same source
   behaves differently on JVM non-AOT/Jolt vs JVM AOT/CLJS/CLJD. In particular,
   the new test `pipe-expansion-captures-values` (`pipe_test.cljc:506-516`)
   fails under JVM AOT (`*compile-files* = true`) because
   `(with-redefs [captured-stage dec ...] ...)` takes effect when `capture` is
   bypassed, making `(identical? original (second stages))` return `false`.

**Required fix:**
Remove `(eval form)` + `(intern *ns* ...)` entirely and emit the stage
expressions directly into `stages# [~@stages]` on all runtimes (the exact path
already taken for `target?` and local-referencing forms). In Clojure, emitting
`(evaluate {:pipe (apply list '-> [inc #(* 2 %)]) ...})` already satisfies
§6.2's macro purpose — preventing `clojure.core/->` from invoking stage bodies
on the input/keyword and preventing `'(...)` from leaving `#(* 2 %)` as an
unevaluated `fn*` form — while delivering identical semantics across JVM
non-AOT, JVM AOT, Jolt, CLJS, and CLJD, with zero `*ns*` mutation, zero
`"Use trusted forms"` eval hazard, and full support for `declare`, `binding`,
`@atom`, and direct writer expressions. Update `pipe-expansion-captures-values`
to assert the macro's real contract (that expansion emits `(list '-> ...)` with
`nil` metadata, resolves `inc` / `#(...)` to `fn?` values without invoking
stage bodies, and works identically across all runtimes and AOT).

*(Note: If the owner explicitly ratifies expansion-time var-freezing despite
the AOT/CLJS/CLJD split, it must at minimum never call `eval` on arbitrary call
expressions, trailing writers, or unbound vars — and must document the exact
subset and cross-runtime divergence.)*

---

### P1-2 — Unqualified `'identity` causes macro variable capture (`pipe.cljc:345, 347`)

**Evidence:**
```clojure
           stages (loop [forms (seq stages) boundary? true acc []]
                    (if forms
                      (let [form (first forms)]
                        (if (keyword? form)
                          (recur (next forms) true (cond-> acc boundary? (conj 'identity)))
                          (recur (next forms) false (conj acc form))))
                      (cond-> acc boundary? (conj 'identity))))
```
Lines 345 and 347 emit the **unqualified** symbol `'identity` (contrast line
368 inside syntax-quote, where `[identity]` resolves to `clojure.core/identity`).

**Concrete reproducers:**
1. Caller local shadowing:
   ```clojure
   (let [identity 42]
     (pipe/pipe [1 2 3] :out))
   ```
   `(contains? &env 'identity)` is `true`, so `capture` leaves bare `'identity`
   untouched; `stages#` evaluates to `[42]`; `evaluate` throws
   `::pipe/invalid-pipe`.
   Even worse, `(let [identity inc] (pipe/pipe [1 2 3] :out))` silently runs
   `inc` and returns `[2 3 4]` instead of `[1 2 3]`.
2. Namespace exclusion/shadowing:
   In any namespace with `(:refer-clojure :exclude [identity])` or a custom
   `(defn identity ...)`, `(eval 'identity)` either throws
   `Unable to resolve symbol: identity` or silently binds the caller's var.

**Required fix:**
Always emit a fully namespace-qualified reference (and per P1-3 below, a
private pass-through reducer helper in `dao.stream.pipe`, e.g.
`` `pass-through-stage ``, rather than bare `'identity`).

---

### P1-3 — Synthetic `identity` copy stages are A9-wrapped and silently drop `nil`, `:seal`, and `:complete` (`pipe.cljc:341-347, 368`)

**Evidence:**
- `pipe.cljc:345, 347, 368` inserts plain function `identity` whenever a
  synthetic pass-through stage is needed (zero-stage copy like
  `(pipe/pipe xs :out)` or `(pipe/pipe xs sink)`, a keyword immediately after
  `input` like `(pipe/pipe xs :raw stage :out)`, consecutive keywords
  `:a :b`, or a keyword immediately before `:out`).
- `pipe.cljc:80-86` (`lower-stage`) wraps every `fn?` stage under A9:
  ```clojure
  (defn- lower-stage
    "A9: consume control markers here, outside the unary function."
    [stage]
    (if (fn? stage)
      {:reducer true :result :control
       :fn (fn [state item]
             (let [v (when-not (contains? #{:seal :complete} item) (stage item))]
               {::flow/state state ::flow/emit (if (some? v) [v] [])}))}
      stage))
  ```

**Concrete failure:**
```clojure
(pipe/pipe {:fns {'app/render render-step}}
           [:a :seal] :raw render-stage :out)
```
1. `input` = `[:a :seal]`, `output` = `:out`, `stages` = `(:raw render-stage)`.
2. Because `boundary?` starts `true`, `:raw` inserts `'identity` before
   `render-stage`, producing `[identity render-stage]`.
3. `lower-stage` wraps `identity` as an A9 plain function, which **consumes
   `:seal`** before `render-stage` ever sees it!
4. `render-stage` never receives `:seal` and outputs `[]` instead of
   `[[:artifact [:a]] [:diagnostic {:sealed true}]]`.
5. Likewise, `(pipe/pipe [:a :seal nil :b] :out)` and
   `(pipe/pipe [:a :seal nil :b] sink)` silently strip `:seal`, `:complete`,
   and `nil`.

**Required fix:**
Define a private reducer-form pass-through stage in `dao.stream.pipe` (e.g.,
`(def ^:private pass-through {:reducer true :result :control :fn (fn [state item] {::flow/state state ::flow/emit [item]})})`)
and emit `` `pass-through `` (fully qualified, fixing P1-2 simultaneously)
wherever the macro synthesizes a copy stage. Because it is a reducer map,
`lower-stage` leaves it unwrapped so every item — including `:seal`,
`:complete`, and `nil` — passes through intact.

---

### P1-4 — Leading options-map detection collides with A10 map-as-input data and fails on non-literal options maps (`pipe.cljc:333-336`)

**Evidence:**
```clojure
     [input & stages]
     (let [opts? (and (map? input) (or (contains? input :streams) (contains? input :fns)))
           opts (when opts? input)
           input (if opts? (first stages) input)
           stages (if opts? (rest stages) stages)
```

**Concrete failures:**
1. **A10 map-as-input collision**:
   Under A10 (`dao.stream.flow.v2.md:337-348`), maps are valid seqable data
   inputs (yielding `[k v]` entry pairs). Any literal map input that happens to
   contain `:streams` or `:fns` — e.g.:
   ```clojure
   (pipe/pipe {:streams :a :other :b} key)
   ```
   sets `opts? = true`, steals `{:streams :a :other :b}` as options, shifts
   `key` into `input`, and throws `::pipe/invalid-input` at runtime.
2. **Non-literal / local-bound options map silently fails**:
   ```clojure
   (let [opts {:streams {:in [1 2] :out sink}}]
     (pipe/pipe opts :in inc :out))
   ```
   Because `opts` is a symbol at expansion time, `(map? 'opts)` is `false`.
   `pipe` treats `opts` as collection data, pipes map entry
   `[:streams {:in [1 2] :out sink}]` through `identity` and `inc`, and faults
   with `:producer-fault`.
3. **Malformed opts forms are not validated**:
   - `(pipe/pipe {:streams {:in [1 2]}})` (missing input after opts) passes
     `:input nil` to `evaluate` instead of failing fast at expansion.
   - Typos or extra keys in opts (e.g. `{:stream names}` or
     `{:streams names :collect false}`) are silently ignored.

**Required fix:**
Either:
- Restrict opts detection to an unambiguous marker or explicit arity/form
  (e.g., reject unknown keys in an opts map and require `(seq stages)` after
  opts, or use a namespaced options key such as `{::streams ... ::fns ...}` /
  separate `pipe-with` helper if A10 arbitrary map literals must remain
  unambiguous in position 1); AND
- Document clearly whether opts must be a literal map at macroexpansion time
  (or handle only validated keys and reject malformed opts at compile time).

---

### P2-1 — CLJS/CLJD/AOT macro expansion unverified, docstring overclaims, and `dao.stream.pipe` lacks CLJS self-`:require-macros` (`pipe.cljc:22-28, 318, 330`; `pipe_test.cljc:12`)

**Evidence:**
1. In the delivery report, the author honestly stated: *"I did not run the CLJS
   or CLJD suites."* However, the macro docstring (`pipe.cljc:330`) states
   unconditionally:
   `"Locals and target-compiled forms (CLJS, CLJD, AOT) construct values on the target."`
   without noting that CLJS, CLJD, and AOT expansion have not yet been verified.
2. `pipe.cljc:318` tells callers:
   `"Bind dao.stream.pipe as flow to spell this flow/pipe."`
   Yet `src/cljc/dao/stream/pipe.cljc:22-28` does **not** declare
   `#?(:cljs (:require-macros [dao.stream.pipe]))` in its `ns` form. In
   ClojureScript, without self-`:require-macros` on the macro-defining `.cljc`
   namespace, a caller writing `(:require [dao.stream.pipe :as flow])` cannot
   resolve `(flow/pipe ...)` without extra `:require-macros` / `:include-macros`
   boilerplate.
3. `test/dao/stream/pipe_test.cljc:12` adds
   `#?(:cljs (:require-macros [dao.stream.pipe]))` without `:as pipe`, which
   in standard ClojureScript does not bind the `pipe` alias for macros unless
   `dao.stream.pipe` itself declares `#?(:cljs (:require-macros [dao.stream.pipe]))`
   (or the caller uses `:as pipe` / `:include-macros true`).

**Required fix:**
- Add `#?(:cljs (:require-macros [dao.stream.pipe]))` to `dao.stream.pipe`'s
  `ns` form so `(:require [dao.stream.pipe :as flow])` works portably in CLJS.
- Either execute and report CLJS, CLJD, and JVM AOT verification, or explicitly
  note unverified targets in the docstring/delivery notes.

---

### P2-2 — Test coverage gaps vs §6.2 and A1–A3 (`pipe_test.cljc:465-516`)

The 4 new tests cover basic data input, finite closed readable, anonymous
keywords, vector-backed `:streams` map, direct writer sink, and mixed reducer
stages, but omit several contract-critical cases:

1. **A3 infinite/unclosed owned readable refusal via `pipe`**:
   `pipe-data-and-unary-stages` (`pipe_test.cljc:470-473`) tests only a closed
   finite readable. Add a test passing an unclosed/blocked (or infinite) owned
   readable to `(pipe/pipe source inc)` asserting
   `(= :partial (::flow/disposition r))`, `(= :interrupted (::flow/reason r))`,
   and `(= [] (:out r))`.
2. **Declared `dao.stream` readable handle in `:streams`**:
   `pipe-stream-references` (`pipe_test.cljc:480`) puts vector `[1 2]` under
   `:numbers` rather than an actual `dao.stream` readable handle. Add a test
   with `{:streams {:numbers closed-readable :results sink}}` and a test where
   `:streams` declares only `:numbers` so an undeclared `:results` collects.
3. **Lexical-closure stages & direct writer expressions**:
   No test exercises a stage referencing a local (`(let [k 3] (pipe/pipe [1 2] #(* k %)))`),
   a `declare`d stage, a `binding` dynamic var, or a direct writer expression
   `(pipe/pipe [1 2] inc (make-sink))`.
4. **Hygiene & synthetic pass-through tests**:
   Add regression tests for `(let [identity 42] (pipe/pipe [1 2 3] :out))`,
   `(pipe/pipe {:fns {'app/render render-step}} [:a :seal] :raw render-stage :out)`,
   and explicit `(is (nil? (meta stages)))` on the expanded `:pipe` list.

---

### P3 — Minor Notes & Spec Alignment

1. **Declared interior streams silently ignored (`pipe.cljc:341-347`)**:
   If a caller passes `{:streams {:mid handle}}` for an interior keyword `:mid`
   in `(pipe/pipe {:streams {:mid handle}} [1 2] inc :mid #(* 2 %) :out)`,
   `pipe` never checks `:mid` against `~names` and silently ignores the
   declaration instead of failing fast with a clear boundary-only error.
2. **Evaluation order (`pipe.cljc:362-367`)**:
   In the expanded `let`, `stages#` is evaluated before `~source`, reversing
   left-to-right source order if both `input` and a stage expression perform
   allocation/setup. Binding `source# ~source` before `stages#` preserves
   natural left-to-right evaluation order.
3. **Explicit `nil` in `:streams` (`pipe.cljc:360`)**:
   `(get ~names ~input [])` returns `nil` when `~names` contains `{~input nil}`,
   causing `evaluate` to throw `::pipe/invalid-input` rather than treating
   missing/nil boundary input consistently. `(or (get ~names ~input) [])` (or
   explicit validation) makes the contract clear.
