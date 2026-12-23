Created-GMT: 2026-12-21 03:20:55 GMT
Created-Local: 2026-12-21 10:20:55 +07
Coding-Agent: pending (assign at dispatch)
Session-ID: pending (provider-generated)

# Task: Bootstrap Gap 5 — User-facing algebraic effects (`handle`/`perform`) and portable guest state/dynamic bindings (`atom`, `volatile!`, `binding`)

Role: Yang Compiler and Universal AST Engineer

Implementers:
- Model: pending (assign at dispatch) | Assigned: 2026-12-21 10:20:55 +07 | Status: pending (activates at dispatch) | Rationale: Sequential track 5 of 5 — dispatches LAST after Gap 4 lands and rebases onto it (serialized-safe plan Gap 1 ∥ Gap 2 → Gap 3 → Gap 4 → Gap 5); serialization resolves the review's P0 dispatch overlap

## Context & Goal

`src/cljc/yang/rt/effect.cljc` already implements delimited one-shot algebraic effects (`yrt.effect/handle` and `yrt.effect/perform`) purely in guest UAST over `%capture` (`:vm/current-continuation`) and `cell/*`, and `yang.clojure` already uses `yrt.effect` internally for `clj/try`/`clj/throw` and policy traps. However:
1. `yang.clojure` does not yet expose a user-facing Clojure syntax/API for `handle` and `perform` (so guest Clojure code cannot define or handle custom algebraic effects directly).
2. `yin.vm` core and `yang.clojure*` rely on host-coupled state and dynamic vars (`atom`/`swap!`/`reset!` appear 112× in `yin.vm` core and 8× in `yang.clojure*` per corrected re-scan at `7938a6d2c`; `binding`/`^:dynamic` appear 2× in `yang.clojure*`, verified).

Exposing `handle`/`perform` in `yang.clojure` and providing portable guest `atom`/`deref`/`swap!`/`reset!`, `volatile!`/`vreset!`/`vswap!`, and `binding` (backed by `cell/*` and `yrt.effect`) closes the runtime/state bootstrap gap cleanly without leaking JVM/JS/Dart host semantics.

## Working Tree & Concurrency Discipline

- Create and work EXCLUSIVELY in a dedicated worktree off CURRENT `master` at dispatch (master has moved by the time you start: Gaps 1–4 landed before you — verify with `git log --oneline -5`):
  `git worktree add /Users/sto/workspace/dw-bootstrap-gap5 -b feat/bootstrap-gap5-effects-and-state master`
- Do NOT edit `/Users/sto/workspace/datomworld` directly, and do NOT `git commit` (orchestrator commits after review).
- Run `git add -N <file>` on every new file you create.
- **Dispatch plan (post-review):** serialized-safe order `Gap 1 ∥ Gap 2 → Gap 3 → Gap 4 → Gap 5`. You dispatch LAST, after Gap 4 lands, and rebase onto its work. This resolves the review's P0: any `handle`/`perform`/`binding` special-form dispatch clauses you need EXTEND the `compile-form*` dispatch `case` (`:1790-1850`) already extended by Gap 4 — rebase first, add clauses only, no restructuring. Run focused namespaces only, never full suites.
- **Concurrency boundary:** Put runtime definitions in `src/cljc/yang/clojure/prelude.cljc` (exclusive to you) and `src/cljc/yang/clojure/core_impl.cljc` / `core_module.cljc` — these are SHARED with landed Gap 4 work (`run!` occupies `entries` `:384` / `public-names` `:433`; `core_module.cljc` derives `source-names` from `impl/public-names`, `:24-27`): APPEND your state entries as clearly separated blocks after Gap 4's; merge resolves to union. Keep any `src/cljc/yang/clojure.cljc` changes limited to your new dispatch clauses. Do NOT touch `yang.clojure.reader`, `check-binder!`, `av-dispatch`, `lower-fn-params`, `src/cljc/yin/repl/frontends.cljc`, the J2 manifest, or non-Clojure frontends.
- Work only in the named files. If a required dependency demands expansion, stop and request authorization before editing it. Do not weaken tests; preserve unrelated changes; inspect the final diff.

## Read First

- `src/cljc/yang/rt/effect.cljc` (`handle` `:120-134`, `perform` `:177-182`, `try-finally` `:68-75`, 5-slot handler frame `:28-30`, one-shot guard `:150-176`, second-resume sentinel `:167` — read-only for you)
- `src/cljc/yang/clojure/prelude.cljc` (`clj` runtime module, `clj/try` `:51-52`, `clj/throw` `:50`, `clj/perform-policy` `:220-222`, `clj/global-get` `:35-39`)
- `src/cljc/yang/clojure/core_impl.cljc` and `src/cljc/yang/clojure/core_module.cljc` (`entries` `:384`, `public-names` `:433`; shared with landed Gap 4 — append-only discipline)
- `src/cljc/yang/clojure.cljc:784-787` (`compile-variable` — why bundled-mode `binding` refuses) and `:1790-1850` (the dispatch `case` Gap 4 extended)
- `test/yang/rt/effect_test.cljc` (existing algebraic effect tests and conventions)
- `test/yang/clojure/stream_eval_test.cljc` (four-evaluator parity harness pattern: `vm-types` `[:ast-walker :semantic :stack :register]`, `:26-28`)
- `docs/design/yang.preludes.md` §4.3 (`:189-206`: `perform` walks to nearest matching `:effect` frame without running `:finally`; abort-without-resume runs traversed cleanups; `%capture` continuations are one-shot and task-local; cell discipline `:88-92`, projection exclusions `:92,98`; cell-backed state non-migratable `:205`)

## Scope

1. **User-facing algebraic effects surface in `yang.clojure`:**
   - Expose `perform` (e.g., `(perform :tag payload)` or `(perform tag payload)` callable as a normal guest function/form) and `handle` (e.g., `(handle body-expr {:tag (fn [payload resume] ...) ...})` or structured handler form—document the exact surface syntax and keep it idiomatic Clojure).
   - Wire directly to `yrt.effect/handle` and `yrt.effect/perform`, preserving:
     - One-shot resumption (`(resume v)` returns `v` to the `perform` site; a second resume raises a clear structured error). Post-review decision: the landed runtime returns the sentinel `:yrt.effect/used-resumption` on second resume (`effect.cljc:167`) — do NOT edit `src/cljc/yang/rt/effect.cljc`; instead your guest `perform` wrapper checks the returned value against `:yrt.effect/used-resumption` and throws a structured `ex-info` (document the pathological case where a payload legitimately equals the sentinel; a proper runtime-level guard is a named follow-up).
     - Abortive handling (returning from a handler clause without calling `resume` unwinds through intermediate `:finally` blocks exactly once).
     - Nested handlers and pass-through to outer handlers when an inner handler does not match `:tag`.
     - Interoperation with `try`/`catch`/`finally` (`throw` past an `:effect` frame unwinds cleanly per `yang.preludes.md` §4.3).
2. **Portable guest mutable cells (`atom` & `volatile!`) over `cell/*`:**
   - Implement guest `atom`, `deref` (and `@x` reader macro lowering), `reset!`, `swap!`, `volatile!`, `vreset!`, `vswap!` in `yang.clojure.prelude` / `yang.clojure.core_impl` backed by `cell/new`, `cell/get`, `cell/set!`.
   - Support `(swap! a f)`, `(swap! a f x)`, `(swap! a f x y)`, and `(swap! a f x y & more)` (via `clj/apply` when >2 extra args).
   - Ensure `atom` values are distinct tagged guest structures (so `(atom? a)` / `deref` dispatch works cleanly without conflating plain maps/vectors).
3. **Portable dynamic bindings (`binding`) — mechanism FIXED by post-review decision:**
   - Implement `(binding [sym1 val1 sym2 val2] body...)` in LINKED mode (`:convention :arg-vector`) as a task-local dynamic-env cell (private namespace `clojure.core.rt/*`, following existing `clj.rt` conventions) consulted by `clj/global-get` (`prelude.cljc:35-39`), with restoration via `try-finally` covering normal return, `throw`, and abortive effect unwind.
   - In bundled/direct mode (variables resolve through the VM store via `compile-variable`, `clojure.cljc:784-787`, which never consults `clj/global-get`), `binding` is an HONEST structured compile-time refusal ("`binding` requires linked mode") — do NOT attempt compile-time rewriting of free reads inside the dynamic extent (that needs `compile-form*` symbol-branch edits beyond dispatch hooks). Document this deviation.
   - Handle nested `binding` frames cleanly (inner binding shadows outer, outer restored on exit).
   - Cell discipline (invariant-mandated): cells live under the private `clojure.core.rt/*` namespace, allocated in an idempotent task-local `init!`; `clojure.core.impl` owns zero cells (it may create caller-owned cells, as `yrt.effect` does); atom/dynamic-env cells NEVER appear in descriptor projections (no `cell/dsg__*`, `dsg__*`, or `*.rt/*` exposure, `docs/design/yang.preludes.md:92,98`). Cell-backed guest state is task-local and NON-MIGRATABLE (`:205`) — portable state remains stream/datom-backed; guest code must not assume atoms migrate.

## Out of Scope

- Do NOT implement `defprotocol` / `deftype` / `defrecord` (separate track if needed later).
- Do NOT implement multi-shot or serializable continuations (`%capture` is strictly one-shot and task-local per §4.3).
- Do NOT touch `src/cljc/yang/rt/effect.cljc` (second-resume guard is surface-translated in your guest wrapper; a runtime-level guard is a named follow-up), `yang.clojure.reader`, `check-binder!`, `av-dispatch`, `lower-fn-params`, `src/cljc/yin/repl/frontends.cljc`, the J2 manifest, or non-Clojure frontends (`yang.python`, `yang.typescript`, `yang.php`).

## Acceptance Criteria

Write failing tests first (TDD) in a new file `test/yang/clojure/effects_and_state_test.cljc` covering:
1. User-level `handle`/`perform`: resumable effect returning value to `perform` site, multiple sequential `perform`s in one `handle` block, abortive handler (without `resume`) executing intermediate `finally` cleanup exactly once, nested handlers with inner/outer tag dispatch, and double-resume rejection.
2. `try`/`catch`/`finally` interop: `throw` inside `handle` unwinds past `:effect` frame to outer `catch`; `perform` inside `try`/`finally` does NOT trigger `finally` when resumed, and DOES trigger `finally` when aborted.
3. Guest `atom` & `volatile!`: `atom`, `deref`/`@`, `reset!`, `swap!` (0, 1, 2, 3+ extra args), `volatile!`, `vreset!`, `vswap!`, and isolation between two independent `atom`s.
4. `binding` (linked mode): dynamic rebinding visible across called functions, nested `binding` restoration, restoration after `throw` and after abortive `handle`/`perform`; bundled/direct mode asserts the structured compile-time refusal (documented deviation).
5. Parity across all four evaluators (`:ast-walker`, `:semantic`, `:stack`, `:register`) in linked mode.

## Verification Commands

Activate toolchain first (`eval "$(mise env)"`). Run focused namespaces locally (never full suites; you are the only gap verifying at this point in the plan):
- JVM: `clojure -M:test -n yang.clojure.effects-and-state-test`
- Node: `clojure -M:test:cljs -n yang.clojure.effects-and-state-test`
- Existing effect regression check: `clojure -M:test -n yang.rt.effect-test`
  (WARNING: do NOT use `bb test:clj -n` / `bb test:cljs -n` for focused runs — those bb tasks take no args, silently ignore `-n`, and run whole suites plus builds; the `clojure -M:test` forms are the focused ones)
- Prerequisite (once, inside YOUR worktree): `bb bootstrap:jolt` (worktree-local `build/tools/jolt-env.sh`; never source the main checkout's env — it pins `JOLT_HOME` into the main tree).
- Jolt (targeted runner only; the J2 manifest does not scan `test/yang/clojure/`): `. build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj yang.clojure.effects-and-state-test` (record exact command and output)
- CLJD: touched namespaces must keep the Dart compile lane green (new test files will not execute there; the compiler/runtime sources must compile). No new unguarded host interop.
- Static check: `clj ./bin/analyze-deps.clj` and `clj-kondo` 0 errors on touched files.

## Deliverable

- Uncommitted implementation in your worktree (`git add -N` on all new files).
- Findings report at `collab/yang-clojure/<completion-epoch-ms>-engineer-bootstrap-gap5-effects-and-state.<sanitized-model>.findings.md` with RED evidence, exact user-facing `handle`/`perform`/`binding` syntax chosen, files changed, exact test commands and assertion counts across evaluators, and any prelude golden updates needed.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: <same coding agent used for the run>
Session-ID: <exact initial Session-ID value>
