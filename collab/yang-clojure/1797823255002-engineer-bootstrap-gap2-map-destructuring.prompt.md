Created-GMT: 2026-12-21 03:20:55 GMT
Created-Local: 2026-12-21 10:20:55 +07
Coding-Agent: glm-5.4 (glm CLI, canonical delegate dispatch; wrapper default model confirmed from process record)
Session-ID: f5df3d0e-afe9-4706-8032-ba924c599d3b

# Task: Bootstrap Gap 2 — Map destructuring in `yang.clojure`

Role: Yang Compiler and Universal AST Engineer

Implementers:
- Model: glm-5.4 | Assigned: 2026-12-21 14:41:37 +07 | Status: active | Rationale: Parallel track 2 of 5 — runs concurrently with Gap 1 in the serialized-safe plan (Gap 1 ∥ Gap 2 → Gap 3 → Gap 4 → Gap 5) adopted after the three-role review

## Context & Goal

`yang.clojure` already supports sequential destructuring (`[a b & r :as w]`), but explicitly rejects map destructuring in `check-binder!` (`src/cljc/yang/clojure.cljc:508`: `"Map destructuring is not supported"`). A static scan of the repository (grep over `src/cljc/yin/vm/**` and `src/cljc/yang/clojure*` `.cljc` sources, corrected post-review) shows map destructuring is used **243 times in `yin.vm` core** and **10 times in `yang.clojure*`** (yang-side verified exact at `7938a6d2c`), making it the single highest-frequency language gap blocking self-compilation.

Closing this gap lets `yang.clojure` compile associative destructuring in `let`, `loop`, `fn`/`defn` parameters, and `catch` binders across all four evaluators (`:ast-walker`, `:semantic`, `:stack`, `:register`).

## Working Tree & Concurrency Discipline

- Work EXCLUSIVELY in your dedicated worktree (already created for you off `master`: base pin `7938a6d2c`, worktree commit `c8acc3de2` — source-identical to the pin):
  `git worktree add /Users/sto/workspace/dw-bootstrap-gap2 -b feat/bootstrap-gap2-map-destructuring master`
- Do NOT edit `/Users/sto/workspace/datomworld` directly, and do NOT `git commit` (orchestrator commits after review).
- Run `git add -N <file>` on every new file you create.
- **Dispatch plan (post-review):** serialized-safe order `Gap 1 ∥ Gap 2 → Gap 3 → Gap 4 → Gap 5`. You and Gap 1 (Jolt reader) run concurrently now, both off `master@7938a6d2c`; Gap 3 dispatches after you land and rebases onto your work. Run focused namespaces only, never full suites, and stagger long runs if the machine is loaded.
- **Concurrency boundary:** Keep your edits to `src/cljc/yang/clojure.cljc` strictly confined to the binder validation and destructuring cluster by function name — `check-binder!` (`:498-510`), `parse-sequential-pattern` (`:513-543`), cursor/temp helpers (`:546-571`), `destructure-sequential` (`:574-598`), `expand-bindings` (`:601-629`), i.e. the `:498-631` span — PLUS one explicit named exception: the **map-pattern branch of `lower-fn-params`** (`:632-649`, today only the `(vector? p)` special-case at `:642-647`). This branch is REQUIRED by your acceptance 5 (direct-mode `defn` params): without it an admitted map pattern falls through to the param list and breaks. It is otherwise Gap 3's region; Gap 3 dispatches after you land, rebases, and owns only the variadic logic there. Do NOT touch `av-dispatch`, the variadic logic inside `lower-fn-params`, `compile-form*`, or `read-forms`. (`if-let`/`when-let`/`if-some`/`when-some` need no edits — they expand through `expand-control` into `let`, `:1700-1720`. `expand-destructure` does not exist; the actual helpers are the ones named above.)
- Work only in the named files. If a required dependency demands expansion, stop and request authorization before editing it. Do not weaken tests; preserve unrelated changes; inspect the final diff.

## Read First

- `src/cljc/yang/clojure.cljc:498-649` (`check-binder!`, `parse-sequential-pattern`, cursor/temp helpers, `destructure-sequential`, `expand-bindings`, `lower-fn-params`)
- `src/cljc/yang/clojure/core_impl.cljc:273-274` (guest `get` / `contains?` live here, not in the prelude)
- `src/cljc/yang/clojure/prelude.cljc` (capture-safe lookup primitives `clj/prim-get-default` / `clj/prim-get` at `:40-45` and `dsg__get` at `:338-342`; there is no `clj/get` / `clj/contains?` / `clj/hash-map` in the prelude)
- `test/yang/clojure/stream_eval_test.cljc` (four-evaluator parity harness pattern: `vm-types` `[:ast-walker :semantic :stack :register]`, `:26-28`)
- `docs/design/yang.preludes.md` §4.3 (capture safety when user code shadows `get` or `contains?`: `:204`, `:225`, `:559`)

## Scope

1. **Admit map binders in `check-binder!` (`src/cljc/yang/clojure.cljc:498-510`):**
   - Validate map destructuring patterns:
     - Special keys: `:as` (must bind a simple symbol), `:or` (must be a map from local symbols to default expressions), `:keys`, `:strs`, `:syms` (vectors of symbols/keywords, including namespaced forms like `:foo/keys` or `foo/bar`).
     - General associative entries: `{binding-pattern lookup-key}` where `binding-pattern` may itself be a symbol, nested vector, or nested map pattern.
   - Reject malformed map patterns with structured `ex-info` (e.g., non-symbol `:as`, non-map `:or`, non-vector `:keys`/`:strs`/`:syms`).
2. **Lower map destructuring into flat `let` bindings:**
   - Evaluate the source expression **exactly once** into a gensymmed temp (handling `nil` source gracefully, and supporting seq-of-key-value-pairs if standard Clojure `{:keys [a]} (seq [:a 1])` / keyword-args style is straightforward—at minimum maps and `nil`, and document whether kwarg seq coercion is included).
   - Bind `:as sym` to the evaluated source map.
   - Apply `:or {sym default-expr}` only when the key is **absent** (not merely when its value is `nil` or `false`! Use `contains?` or a unique not-found sentinel so `{:a nil}` with `:or {a 1}` binds `a` to `nil`, and `{:a false}` binds `a` to `false`).
   - Support `:keys [a b ns/c]`, `:foo/keys [a b]`, `:strs [a b]`, `:syms [a b]`, and arbitrary nested combinations (`{:keys [a] [x y] :pair {:keys [z]} :nested :or {a 10} :as m}`).
   - Use capture-safe runtime lookup primitives (matching existing sequential destructuring so user-shadowed `(defn get ...)` does not break destructuring, and deterministic canonical key order so CBOR hashes remain byte-identical across hosts).
3. **Verify integration everywhere `expand-bindings` / `check-binder!` is called:**
   - `let`, `loop`/`recur`, `fn`/`defn`/`defn-` parameters (both `:arg-vector` — via `check-av-params!` `:1125-1132` and `av-let` `:1088-1103`, which should flow through your `check-binder!` without edits on your side — and direct mode, via the `lower-fn-params` map-pattern branch you own), `if-let`/`when-let`/`if-some`/`when-some` (no edits needed; they expand to `let`).

## Out of Scope

- Do NOT implement variadic `fn` `[a & {:keys [x]}]` (Gap 3 owns variadic `fn`; once both merge, `[a & more]` + `{:keys ...}` will compose naturally).
- Do NOT touch `yang.clojure.reader`, `compile-form*` special forms, or `yrt.effect`.

## Acceptance Criteria

Write failing tests first (TDD) in a new file `test/yang/clojure/map_destructuring_test.cljc` covering:
1. Basic `{:keys [a b]}`, `{:strs [a b]}`, `{:syms [a b]}`, explicit `{x :a y :b}`, and `:as m`.
2. `:or` defaults: missing key uses default; present `nil` or `false` value does NOT trigger default; default expression can reference earlier bindings or outer scope.
3. Namespaced keys: `:foo/keys [a b]` and `{:keys [foo/a]}`.
4. Deep nesting: map inside vector (`[{:keys [a]}]`), vector inside map (`{[x y] :coords}`), map inside map (`{{:keys [z]} :inner}`).
5. Works in `let`, `loop`/`recur`, `defn` (single- and multi-arity), `if-let`/`when-let`, and `nil` input (`(let [{:keys [a] :or {a 1}} nil] a)` → `1`).
6. Capture safety: destructuring still works when `get` or `contains?` is shadowed locally.
7. Parity across evaluators (`:ast-walker`, `:semantic`, `:stack`, `:register`) and deterministic UAST ordering.

## Verification Commands

Activate toolchain first (`eval "$(mise env)"`). Run focused namespaces locally (never full suites; a Gap 1 sibling verifies concurrently on this laptop — stagger if loaded):
- JVM: `clojure -M:test -n yang.clojure.map-destructuring-test`
- Node: `clojure -M:test:cljs -n yang.clojure.map-destructuring-test`
- Existing regression check: `clojure -M:test -n yang.clojure.stream-eval-test`
  (WARNING: do NOT use `bb test:clj -n` / `bb test:cljs -n` for focused runs — those bb tasks take no args, silently ignore `-n`, and run whole suites plus builds; the `clojure -M:test` forms are the focused ones)
- Prerequisite (once, inside YOUR worktree): `bb bootstrap:jolt` (worktree-local `build/tools/jolt-env.sh`; never source the main checkout's env — it pins `JOLT_HOME` into the main tree).
- Jolt (targeted runner only; the J2 manifest does not scan `test/yang/clojure/`): `. build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj yang.clojure.map-destructuring-test` (record exact command and output)
- CLJD: touched namespaces must keep the Dart compile lane green (new test files will not execute there; the compiler sources must compile). No new unguarded host interop in the portable lowering code.
- Static check: `clj ./bin/analyze-deps.clj` and `clj-kondo` 0 errors on touched files.

## Deliverable

- Uncommitted implementation in your worktree (`git add -N` on all new files).
- Findings report at `collab/yang-clojure/<completion-epoch-ms>-engineer-bootstrap-gap2-map-destructuring.<sanitized-model>.findings.md` with RED evidence, files changed, exact test commands and assertion counts, and any subtle edge cases (e.g., kwarg seq handling).

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: <same coding agent used for the run>
Session-ID: <exact initial Session-ID value>
