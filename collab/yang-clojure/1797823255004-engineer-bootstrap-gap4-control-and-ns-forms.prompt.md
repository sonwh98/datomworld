Created-GMT: 2026-12-21 03:20:55 GMT
Created-Local: 2026-12-21 10:20:55 +07
Coding-Agent: pending (assign at dispatch)
Session-ID: pending (provider-generated)

# Task: Bootstrap Gap 4 — Missing compiler forms (`declare`, `letfn`, `doseq`, `run!`, `for`, and minimal `ns`)

Role: Yang Compiler and Universal AST Engineer

Implementers:
- Model: pending (assign at dispatch) | Assigned: 2026-12-21 10:20:55 +07 | Status: pending (activates at dispatch) | Rationale: Sequential track 4 of 5 — dispatches after Gaps 1–3 land and rebases onto their work (serialized-safe plan Gap 1 ∥ Gap 2 → Gap 3 → Gap 4 → Gap 5); Gap 5 extends your dispatch clauses after you land

## Context & Goal

A corrected form-usage scan at `7938a6d2c` (grep over `src/cljc/yin/vm/**` and `src/cljc/yang/clojure*` `.cljc` sources; earlier draft counts were wrong) identified five standard Clojure forms used in the codebase that `yang.clojure`'s `compile-form*` (`src/cljc/yang/clojure.cljc:1745`) does not yet compile:
- `letfn` — 33 uses in `yin.vm` core, 1 in `yang.clojure*` (verified)
- `doseq` / `run!` — 84 + 3 = 87 uses in `yin.vm` core, 7 in `yang.clojure*`
- `ns` — 67 `ns` forms in `yin.vm` (mostly file headers — exactly the self-compilation use case: guest sources start with `(ns ...)`), 4 in `yang.clojure*`
- `declare` — 23 uses in `yin.vm` core, 7 in `yang.clojure*` (verified)
- `for` — 6 uses in `yin.vm` core

(`condp` was dropped from scope post-review: it has ZERO uses in `yin.vm`/`yang.clojure` at `7938a6d2c` — actual uses live in `dao.stream/http.cljc:358` and `dao/postgraphics/wgpu_renderer.cljc:653`, outside bootstrap scope.)

Closing this gap removes the remaining special-form and core-macro blockers so real `.cljc` compiler/VM modules can be fed to `yang.clojure/compile-program` without rewriting control flow or stripping `(ns ...)` headers.

## Working Tree & Concurrency Discipline

- Create and work EXCLUSIVELY in a dedicated worktree off CURRENT `master` at dispatch (master has moved by the time you start: Gaps 1–3 landed before you — verify with `git log --oneline -5`):
  `git worktree add /Users/sto/workspace/dw-bootstrap-gap4 -b feat/bootstrap-gap4-control-and-ns-forms master`
- Do NOT edit `/Users/sto/workspace/datomworld` directly, and do NOT `git commit` (orchestrator commits after review).
- Run `git add -N <file>` on every new file you create.
- **Dispatch plan (post-review):** serialized-safe order `Gap 1 ∥ Gap 2 → Gap 3 → Gap 4 → Gap 5`. You dispatch after Gaps 1–3 land and rebase onto their work. Gap 5 dispatches after you and will EXTEND your landed dispatch clauses — keep them additive and clearly separated so a sibling can append. Run focused namespaces only, never full suites.
- **Concurrency boundary:** Keep your `src/cljc/yang/clojure.cljc` edits isolated to:
  1. New compilation helper functions placed in a single dedicated, clearly marked section of `clojure.cljc` itself. Do NOT create a helper namespace (`src/cljc/yang/clojure/forms.cljc`): that would require editing the `ns` `:require` form (`:31-44`), which is Gap 1's landed region.
  2. Dispatch clauses in `compile-form*` (`:1745-1855`; the dispatch `case` is `:1790-1850`; `:1858-1865` is `compile-form-1` — not yours).
  3. EXPLICITLY AUTHORIZED for `declare`/`ns`: the `::defined` static-scan computation in `program-env` (`:1920-1926`), and linked-mode integration via `top-defining-operators` (`:2157-2159`) / `top-level-names` (`:2185-2192`) feeding `publish-to-globals` (`:2206-2256`) — without these, a declared name absent from the linked-unit name set compiles as a store variable instead of `clj/global-get`, breaking forward references in linked mode. Note `:2157-2159` sits just above Gap 1's landed `read-forms` region — keep the diff tight there.
  4. `src/cljc/yang/clojure/core_impl.cljc` for `run!`: append your `run!` entry to `entries` (`:384`) / `public-names` (`:433`) as a clearly separated block — this file is SHARED with Gap 5, which appends its state entries after you land; merge resolves to union. Changing `entries`/`public-names` may require regenerating module export goldens — record any golden updates in your findings report.
  Do NOT touch `check-binder!`, `av-dispatch`, `lower-fn-params`, `read-forms`, or `yrt.effect`. (Map binders landed by Gap 2 flow through `expand-control` into `let` for `if-let`/`when-let`/`if-some`/`when-some` — no edits needed on your side.)
- Work only in the named files. If a required dependency demands expansion, stop and request authorization before editing it. Do not weaken tests; preserve unrelated changes; inspect the final diff.

## Read First

- `src/cljc/yang/clojure.cljc:1425-1870` (`compile-let`, `compile-do`, `compile-loop`, `compile-form*`), plus `:894-903` (`native-name?`), `:1700-1720` (`expand-control`), `:1913-1926` (`program-env` `::defined` scan), `:2147-2256` (unit opts, `top-defining-operators`, `top-level-names`, `publish-to-globals`)
- `src/cljc/yang/clojure/core_impl.cljc` (existing guest `clojure.core` functions/macros, e.g. `reduce`, `map`, `filter`; `entries` `:384`, `public-names` `:433`)
- `src/cljc/yin/vm/module.cljc` (how `yin.vm` modules, imports, and aliases are represented)
- `test/yang/clojure/stream_eval_test.cljc` (four-evaluator parity harness pattern: `vm-types` `[:ast-walker :semantic :stack :register]`, `:26-28`)

## Scope

Implement and test the following forms in `yang.clojure` (and `core_impl.cljc` for `run!` if it belongs as a guest core function):

1. **`declare`:**
   - `(declare a b c)` — registers forward-declared names in the compilation environment / emits `nil` bindings (or no-op forward slots) so mutually recursive `defn`s can reference later-defined vars in the same compilation unit without unbound-symbol errors, while preserving later `defn`/`def` rebinding semantics. This requires extending the `::defined` static scan in `program-env` (`:1920-1926`) and, for linked units, the `top-defining-operators`/`top-level-names` name sets (`:2157-2159`, `:2185-2192`) — both explicitly authorized in your boundary.
2. **`letfn`:**
   - `(letfn [(f [x] (g x)) (g [y] ...)] body...)` — supports mutually recursive local functions (single- and multi-arity) via `cell/new` + `cell/set!` backpatching (or UAST recursive bindings if supported cleanly across all 4 VMs). Verify closure capture and mutual recursion across `:ast-walker`, `:semantic`, `:stack`, `:register`.
3. **`doseq` and `run!`:**
   - `doseq`: sequential iteration over one or more binding pairs with `:let`, `:when`, `:while` modifiers; evaluates body for side effects and returns `nil`.
   - `run!`: `(run! proc coll)` calls `proc` on each element of `coll` for side effects and returns `nil`.
4. **`for`:**
   - `(for [x xs y ys :let [...] :when pred :while pred] expr)` — supports multiple generators (nested iteration order matching Clojure), `:let`, `:when`, `:while`, and destructuring binders (using existing `expand-bindings`). Eager sequence/vector realization is acceptable for bootstrap as long as `:while` short-circuits immediately and element order matches Clojure; document eager vs. lazy behavior clearly.
5. **Minimal `ns` (compile-time only):**
   - `(ns my.ns "optional doc" (:require [other.ns :as o] [another.ns :refer [f g]]))` — compiles without failing; records the current namespace name and the alias/refer map as compiler-environment data, then rewrites qualified (`o/foo`) and referred (`f`) symbols during lowering (the symbol branch of `compile-form*`, `:1764-1772`, before `native-name?` `:894-903` treats any qualified symbol as native). `ns` emits NO runtime module-loading effect (no `:module/require`) — unresolved `:require` entries are a structured compile-time refusal, not a runtime load. Host `:import` / `:gen-class` clauses are rejected cleanly with an explicit note.

## Out of Scope

- Do NOT implement map destructuring (Gap 2) or variadic `fn` (Gap 3).
- Do NOT implement `condp` (zero uses in `yin.vm`/`yang.clojure` at `7938a6d2c`; defer to a follow-up if a real consumer appears).
- Do NOT implement lazy chunked seqs or JVM `clojure.lang.LazySeq` semantics unless trivial; document eager `for` behavior.
- Do NOT touch `yang.clojure.reader` or `yrt.effect`.

## Acceptance Criteria

Write failing tests first (TDD) in a new file `test/yang/clojure/bootstrap_forms_test.cljc` covering:
1. `declare`: mutually recursive top-level `defn`s (`even?`/`odd?` pattern) where `a` calls `b` declared before `a` and defined after `a`.
2. `letfn`: mutually recursive local fns (`even?`/`odd?`), multi-arity `letfn` fns, and closures capturing outer `let` bindings.
3. `doseq` & `run!`: single/multiple bindings, `:let`, `:when`, `:while` early stop, side-effect accumulation (e.g., via `cell` or guest state), returns `nil`.
4. `for`: single/multiple bindings (Cartesian product order), `:let`, `:when`, `:while` (verifying `:while` stops inner loop without evaluating remaining elements), destructuring in binding.
5. `ns`: compilation unit starting with `(ns demo.app (:require [math.ops :as m :refer [double-it]]))` resolving aliased and referred calls cleanly at compile time; assert no `:module/require` effect is emitted and unresolved `:require` is a structured compile-time refusal.
6. Parity across evaluators (`:ast-walker`, `:semantic`, `:stack`, `:register`) and capture safety.

## Verification Commands

Activate toolchain first (`eval "$(mise env)"`). Run focused namespaces locally (never full suites; you are the only gap verifying at this point in the plan):
- JVM: `clojure -M:test -n yang.clojure.bootstrap-forms-test`
- Node: `clojure -M:test:cljs -n yang.clojure.bootstrap-forms-test`
- Existing regression check: `clojure -M:test -n yang.clojure.stream-eval-test`
  (WARNING: do NOT use `bb test:clj -n` / `bb test:cljs -n` for focused runs — those bb tasks take no args, silently ignore `-n`, and run whole suites plus builds; the `clojure -M:test` forms are the focused ones)
- Prerequisite (once, inside YOUR worktree): `bb bootstrap:jolt` (worktree-local `build/tools/jolt-env.sh`; never source the main checkout's env — it pins `JOLT_HOME` into the main tree).
- Jolt (targeted runner only; the J2 manifest does not scan `test/yang/clojure/`): `. build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj yang.clojure.bootstrap-forms-test` (record exact command and output)
- CLJD: touched namespaces must keep the Dart compile lane green (new test files will not execute there; the compiler sources must compile). No new unguarded host interop in the portable lowering code.
- Static check: `clj ./bin/analyze-deps.clj` and `clj-kondo` 0 errors on touched files.

## Deliverable

- Uncommitted implementation in your worktree (`git add -N` on all new files).
- Findings report at `collab/yang-clojure/<completion-epoch-ms>-engineer-bootstrap-gap4-control-and-ns-forms.<sanitized-model>.findings.md` with RED evidence, files changed, exact test commands and assertion counts, and notes on `for` eagerness and `ns` `:require` resolution rules.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: <same coding agent used for the run>
Session-ID: <exact initial Session-ID value>
