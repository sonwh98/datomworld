Created-GMT: 2026-12-21 03:20:55 GMT
Created-Local: 2026-12-21 10:20:55 +07
Coding-Agent: pending (assign at dispatch)
Session-ID: pending (provider-generated)

# Task: Bootstrap Gap 3 — Variadic `fn` / `defn` parameters (`[a & more]`) in `yang.clojure`

Role: Yang Compiler and Universal AST Engineer

Implementers:
- Model: pending (assign at dispatch) | Assigned: 2026-12-21 10:20:55 +07 | Status: pending (activates at dispatch) | Rationale: Sequential track 3 of 5 — dispatches after Gaps 1–2 land and rebases onto their work (serialized-safe plan Gap 1 ∥ Gap 2 → Gap 3 → Gap 4 → Gap 5)

## Context & Goal

`yang.clojure` currently rejects variadic `fn` and `defn` parameter vectors at two sites: `lower-fn-params` (`src/cljc/yang/clojure.cljc:640`) and `check-av-params!` (`src/cljc/yang/clojure.cljc:1131`: `"Variadic fn parameters are not supported"`). A re-scan at `7938a6d2c` (corrected post-review; earlier draft counts were wrong) shows variadic parameter vectors `[... & x]` used **39 times in `yin.vm` core** and **33 times in `yang.clojure*`** (grep over `.cljc` sources).

Under `:convention :arg-vector` (the linked-unit convention; bare `compile-form`/`compile-program` without opts uses the native/direct path — `program-env`, `:1913-1917`), every guest function already receives its arguments as a single vector `dsg__av` and dispatches in `av-dispatch` (`src/cljc/yang/clojure.cljc:1106`). Supporting variadic arities fits directly into `av-dispatch` by matching `(>= (data/count dsg__av) fixed-count)` and slicing the rest args into a seq (or `nil` when empty).

## Working Tree & Concurrency Discipline

- Create and work EXCLUSIVELY in a dedicated worktree off CURRENT `master` at dispatch (master has moved by the time you start: Gaps 1–2 landed before you — verify with `git log --oneline -5` that their commits are present):
  `git worktree add /Users/sto/workspace/dw-bootstrap-gap3 -b feat/bootstrap-gap3-variadic-fn master`
- Do NOT edit `/Users/sto/workspace/datomworld` directly, and do NOT `git commit` (orchestrator commits after review).
- Run `git add -N <file>` on every new file you create.
- **Dispatch plan (post-review):** serialized-safe order `Gap 1 ∥ Gap 2 → Gap 3 → Gap 4 → Gap 5`. You dispatch after Gaps 1–2 land and rebase onto their work. Run focused namespaces only, never full suites.
- **Concurrency boundary:** Keep your edits to `src/cljc/yang/clojure.cljc` confined to the following regions, stated by function name (line anchors are from base `7938a6d2c` and shift after Gaps 1–2 land):
  - `lower-fn-params` (`:632-649`) — variadic handling ONLY; the map-pattern branch is Gap 2's (already landed). Note `:652+` starts the defn-headers section (`parse-head`, `:656-668`) — not yours.
  - The arg-vector cluster `:1053-1233` by name: `lower-function-body` (`:1053`), `arity-error-form` (`:1071`), `av-let` (`:1088-1103`), `av-dispatch` (`:1106-1122`), `check-av-params!` (`:1125-1132`), `compile-av-fn` (`:1154`), `parse-defn`/`fn-arities` (`:1178-1188`), through `guest-call-dispatch` (`:1229-1233`). `av-let` is IN SCOPE — rest-binder binding and `recur` rebinding flow through it. There is NO function named `compile-av-defn`; multi-arity `defn` routes `compile-defn` (`:708-730`) → `compile-av-fn` (`:1154`) under `::convention`.
  - Do NOT modify `check-binder!` map rules (Gap 2's, landed), `compile-loop`/`compile-recur` (`:1510`, `:1562` — variadic `recur` is expressed as ordinary loop bindings in `av-let`), `compile-form*`, or `read-forms`.
- Work only in the named files. If a required dependency demands expansion, stop and request authorization before editing it. Do not weaken tests; preserve unrelated changes; inspect the final diff.

## Read First

- `src/cljc/yang/clojure.cljc:632-649` (`lower-fn-params`; `:652+` is the defn-headers section — not yours)
- `src/cljc/yang/clojure.cljc:1053-1233` (`lower-function-body`, `arity-error-form`, `av-let`, `av-dispatch`, `check-av-params!`, `compile-av-fn`, `parse-defn`/`fn-arities`, `guest-call-dispatch`)
- `src/cljc/yang/clojure.cljc:708-743` (`compile-defn` → `compile-av-fn` routing; `check-macro-params!` at `:733-743` already admits `&` + one binder for `defmacro`)
- `src/cljc/yang/clojure/prelude.cljc` (check `clj/apply`, `clj/seq`, `data/count`, `data/nth`, `data/subvec` / rest-slicing helpers)
- `src/cljc/yang/clojure/core_impl.cljc` (check how guest `clojure.core` functions handle rest args and `apply`)
- `test/yang/clojure/stream_eval_test.cljc` (four-evaluator parity harness pattern: `vm-types` `[:ast-walker :semantic :stack :register]`, `:26-28`)

## Scope

1. **Parse and validate variadic parameter vectors:**
   - Recognize `[p1 ... pk & rest-binder]` where `k >= 0` and `rest-binder` is any valid binder (simple symbol or sequential destructuring via existing `check-binder!`).
   - Enforce standard Clojure compile-time arity rules (throw structured `ex-info` on violation):
     - At most one `&` in a parameter vector, followed by exactly one rest binder.
     - At most one variadic arity in a multi-arity `fn`/`defn`.
     - No fixed arity may have parameter count strictly greater than the variadic arity's fixed parameter count (`fixed-n > variadic-fixed-n` is an error in Clojure; `fixed-n == variadic-fixed-n` is allowed and takes precedence over the variadic arity when called with exactly `fixed-n` args).
     - No duplicate fixed arities.
2. **Lower variadic arities in `av-dispatch` (`:convention :arg-vector`):**
   - Dispatch fixed arities first (`= (data/count dsg__av) n`), then fall through to the variadic arity when `(>= (data/count dsg__av) variadic-fixed-n)`, and otherwise throw arity error (preserving existing `clj/arity-error` behavior).
   - Construct bindings through `av-let` (`:1088-1103`): it builds the `[p (data/nth dsg__av i)]` pairs and wraps recur bodies in `loop` with `::fn-loop` meta, so rest-binder binding (`nil` at exact count, seq beyond) and `recur` rebinding must be expressed as ordinary `av-let` loop bindings — do NOT edit `compile-loop`/`compile-recur`.
   - Bind fixed params `0 .. (k-1)` via `data/nth` and bind `rest-binder` to:
     - `nil` when `(= (data/count dsg__av) k)` (standard Clojure semantics: `((fn [a & more] more) 1)` → `nil`),
     - a sequential collection / seq of elements `k .. (n-1)` when `(> (data/count dsg__av) k)`.
   - Ensure `recur` inside a variadic arity works properly: `(recur a1 ... ak rest-val)` rebinds the fixed params and `rest-binder` (matching Clojure's `recur` semantics where the last arg to `recur` is the rest sequence itself, NOT spliced).
3. **Verify `apply` and `defmacro` interaction:**
   - Ensure `(apply variadic-fn 1 2 [3 4])` works end-to-end with `clj/apply`.
   - Ensure `defmacro` with variadic params (e.g. `(defmacro my-do [& body] ...)`) continues to work cleanly or gains variadic support if lowered through the same helper.
   - Check direct-mode (`lower-fn-params` when `:convention` is not `:arg-vector`): either reject with a clear structured error stating variadic requires `:arg-vector`, or support if trivial—document clearly.

## Out of Scope

- Do NOT implement map destructuring (`{:keys [...]}`) in `check-binder!` (Gap 2 owns that).
- Do NOT touch `yang.clojure.reader`, `compile-form*` special forms, or `yrt.effect`.

## Acceptance Criteria

Write failing tests first (TDD) in a new file `test/yang/clojure/variadic_fn_test.cljc` covering:
1. Single-arity variadic: `(fn [& more] more)` with 0, 1, 3 args (0 args → `nil`; 1+ args → seq/coll of args).
2. Fixed + rest: `(fn [a b & more] [a b more])` with 2, 3, 5 args; calling with 1 arg throws arity error.
3. Multi-arity with variadic: `(fn ([x] [:one x]) ([x y] [:two x y]) ([x y & more] [:many x y more]))` — verify exact-match fixed arity wins over variadic when `fixed-n == variadic-fixed-n`, and 3+ args hit variadic.
4. `defn` and `defn-` variadic (including self-recursion and `recur` inside variadic body).
5. Destructuring on rest param: `(fn [a & [b c]] [a b c])`.
6. Higher-order `apply`: `(apply (fn [a & more] (+ a (count more))) 10 [1 2 3])` → `13`.
7. Compile-time rejections: two `&` tokens, missing binder after `&`, multiple variadic arities, fixed arity larger than variadic fixed count.
8. Parity across evaluators (`:ast-walker`, `:semantic`, `:stack`, `:register`) and capture safety when `count`/`seq`/`subvec` are shadowed.
9. Native-adapter dispatch unchanged: `av-dispatch` is shared by `compile-adapter` (`:1206`), so fixed-arity native adapter calls, `adapter-variadic-cap` profiles, and arity-error outcomes must be regression-covered (native-call cases in `yang.clojure.stream-eval-test` plus explicit assertions) across all four evaluators.

## Verification Commands

Activate toolchain first (`eval "$(mise env)"`). Run focused namespaces locally (never full suites; you are the only gap verifying at this point in the plan):
- JVM: `clojure -M:test -n yang.clojure.variadic-fn-test`
- Node: `clojure -M:test:cljs -n yang.clojure.variadic-fn-test`
- Existing regression check: `clojure -M:test -n yang.clojure.stream-eval-test`
  (WARNING: do NOT use `bb test:clj -n` / `bb test:cljs -n` for focused runs — those bb tasks take no args, silently ignore `-n`, and run whole suites plus builds; the `clojure -M:test` forms are the focused ones)
- Prerequisite (once, inside YOUR worktree): `bb bootstrap:jolt` (worktree-local `build/tools/jolt-env.sh`; never source the main checkout's env — it pins `JOLT_HOME` into the main tree).
- Jolt (targeted runner only; the J2 manifest does not scan `test/yang/clojure/`): `. build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj yang.clojure.variadic-fn-test` (record exact command and output)
- CLJD: touched namespaces must keep the Dart compile lane green (new test files will not execute there; the compiler sources must compile). No new unguarded host interop in the portable lowering code.
- Static check: `clj ./bin/analyze-deps.clj` and `clj-kondo` 0 errors on touched files.

## Deliverable

- Uncommitted implementation in your worktree (`git add -N` on all new files).
- Findings report at `collab/yang-clojure/<completion-epoch-ms>-engineer-bootstrap-gap3-variadic-fn.<sanitized-model>.findings.md` with RED evidence, files changed, exact test commands and assertion counts, and note on `defmacro`/direct-convention behavior.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: <same coding agent used for the run>
Session-ID: <exact initial Session-ID value>
