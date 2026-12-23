Created-GMT: 2026-12-21 03:20:55 GMT
Created-Local: 2026-12-21 10:20:55 +07
Coding-Agent: glm-5.4 (glm CLI, canonical delegate dispatch; wrapper default model confirmed from process record)
Session-ID: 44a15b93-4281-4195-8c94-8b50f81ececd

# Task: Bootstrap Gap 1 — Port `yang.clojure.reader` to Jolt and add `#?` / `#?@` reader conditionals

Role: Yang Compiler and Universal AST Engineer

Implementers:
- Model: glm-5.4 | Assigned: 2026-12-21 14:41:37 +07 | Status: active | Rationale: Parallel track 1 of 5 — runs concurrently with Gap 2 in the serialized-safe plan (Gap 1 ∥ Gap 2 → Gap 3 → Gap 4 → Gap 5) adopted after the three-role review

## Context & Goal

`yin.vm` and `yang.clojure` already run on Jolt across all four evaluators, and Jolt ships `clojure.core/read-string` and `clojure.edn/read-string` (`src/cljc/yin/repl.cljc:1352`). However, `yang.clojure/read-forms` cannot run on Jolt (`src/cljc/yang/clojure.cljc:31-34` skips requiring `yang.clojure.reader` on `:jolt`, and `src/cljc/yang/clojure.cljc:2180` throws `{:yang.clojure/reader :unavailable-on-jolt}`), and `yang.clojure.reader` explicitly refuses `#?` / `#?@` reader conditionals (`src/cljc/yang/clojure/reader.cljc:1123`), which appear 33 times in `yang.clojure*` (verified exact at `7938a6d2c`) and 119 dispatch forms in `yin.vm` core (50 top-level).

Closing this gap allows `yang.clojure` to read its own `.cljc` sources (and `yin.vm` `.cljc` sources) directly on Jolt, JVM, and Node with identical float-kind preservation and reader-conditional selection.

## Working Tree & Concurrency Discipline

- Work EXCLUSIVELY in your dedicated worktree (already created for you off `master`: base pin `7938a6d2c`, worktree commit `c8acc3de2` — source-identical to the pin, `git diff 7938a6d2c..c8acc3de2 -- src/cljc/` is empty):
  `git worktree add /Users/sto/workspace/dw-bootstrap-gap1 -b feat/bootstrap-gap1-jolt-reader master`
- Do NOT edit `/Users/sto/workspace/datomworld` directly, and do NOT `git commit` (orchestrator commits after review).
- Run `git add -N <file>` on every new file you create.
- **Dispatch plan (post-review):** serialized-safe order `Gap 1 ∥ Gap 2 → Gap 3 → Gap 4 → Gap 5`. You and Gap 2 (map destructuring) run concurrently now, both off `master@7938a6d2c`; Gaps 3–5 dispatch later and rebase onto your landed work. One sibling verifies concurrently on this laptop: run focused namespaces only, never full suites, and stagger long runs if the machine is loaded.
- **Concurrency boundary:** Keep your edits to `src/cljc/yang/clojure.cljc` strictly limited to the `ns` `:require` `#?@` form (`:31-34` — the `:jolt []` entry lives on line `:31`) and the whole `read-forms` defn (`:2162-2182`). All reader implementation belongs in `src/cljc/yang/clojure/reader.cljc`. Do NOT touch `src/cljc/yin/repl/frontends.cljc` (ruled out this round — see Out of Scope) and do NOT add `test/yang/clojure/` entries to the J2 manifest (`src/dev/jolt_j2_lane.clj`).
- Work only in the named files. If a required dependency demands expansion, stop and request authorization before editing it. Do not weaken tests; preserve unrelated changes; inspect the final diff.

## Read First

- `src/cljc/yang/clojure/reader.cljc` (focus on host branches at `:52-64`, `:101-108`, `:172-250`, `:446-576`, `:650`, `:691-692`, and `#?`/`#?@` refusal at `:1123`)
- `src/cljc/yang/clojure.cljc` (`:30-40`, `:2162-2185`)
- `src/dev/jolt_test_runner.clj` (targeted Jolt test-runner invocation pattern, `:4-6`)
- `docs/design/yin.repl-jolt-implementation.md` (Jolt host interop conventions; Jolt reader features `("jolt" "clj" "default")` at `:260-264,2139`)

## Scope

1. **Port `src/cljc/yang/clojure/reader.cljc` to `:jolt`:**
   - Add `:jolt` reader-conditional branches (or portable Clojure helpers) replacing JVM-only calls that fail on Jolt: `StringBuilder.`, `Integer/parseInt`, `clojure.lang.IObj`, `java.util.regex.Pattern` (`:692`), `Object.` (`:650`), `re-pattern` (`:238`), `re-matches` + the regex literal in `re-matches #"^%[1-9][0-9]*$"` (`:519`), and JVM `deftype` implementations of `FnArgRef` / `SyntaxGensymRef` (`:452-581`). Probe Jolt regex capability first; if `re-matches` is absent on Jolt, implement via anchored `re-find` in a `:jolt` branch.
   - The portable replacements for `FnArgRef` / `SyntaxGensymRef` / `(Object.)` MUST preserve identity semantics: `FnArgRef` equality is `identical?` on the `id` token (`:462`,`:491`), `SyntaxGensymRef` on `scope-id` (`:538`,`:567`), and `read-anon-fn` mints per-scope identity via `(Object.)`. Use a portable unique identity token (e.g. a fresh unique keyword/counter per read scope) — value-equality records would collide distinct `#()` scopes and break capture-avoidance.
   - Preserve exact float-kind boxing (`cbor/float64` / `yang.core.number` carrier semantics) and identical token/metadata behavior across `:clj`, `:cljs`, and `:jolt`.
2. **Wire `yang.clojure/read-forms` on `:jolt`:**
   - Include `:jolt [[yang.clojure.reader :as clj-reader]]` in the `ns` `:require` `#?@` form at `src/cljc/yang/clojure.cljc:31-34`.
   - Remove the `:jolt` `:unavailable-on-jolt` throw so `yang.clojure/read-forms` delegates to `clj-reader/read-forms` on Jolt as well as JVM/CLJS (whole `read-forms` defn `:2162-2182`; throw starts `:2179`).
   - Do NOT modify `src/cljc/yin/repl/frontends.cljc`: the Jolt forms-only doctrine (`:input :forms`, `:92-95`) is a deliberate capability contract; `yang.clojure/read-forms` working on Jolt does not require flipping it. A later `:source`/`yang.clojure/read-forms` flip on Jolt is a separate brief with manifest update and Architect sign-off.
3. **Support `#?` and `#?@` reader conditionals in `yang.clojure.reader`:**
   - Replace the refusal at `src/cljc/yang/clojure/reader.cljc:1123-1125`.
   - Accept an optional `:features` set and `:read-cond` mode (`:allow` default for bootstrap/compile, `:preserve` optional if needed). The default feature set MUST be host-derived inside the reader's own host branches — `:clj #{:clj :default}`, `:cljs #{:cljs :default}`, `:jolt #{:jolt :clj :default}` (Jolt's native features are `("jolt" "clj" "default")`, `docs/design/yin.repl-jolt-implementation.md:260-264,2139`) — or caller-supplied via `read-forms` opts; no silent nonstandard default. The codebase's conditionals key on `:clj`/`:cljs`/`:cljd`/`:jolt` (e.g. `clojure.cljc:31-34,2177-2182`), so a default like `#{:yin :yang :default}` would select the wrong branch on every host.
   - Handle:
     - `#?(:clj a :default b)` → selects the first matching feature branch in order; when no branch matches, produces NO form (skipped in the enclosing seq / at top level) — omission follows the existing `:discard` path (`reader.cljc:1308-1311`), never a sentinel value.
     - `#?@(:yin [a b] :default [c])` → splices sequential branch into enclosing list/vector/set/map (rejecting splicing at top-level or invalid non-sequential splice values with structured `ex-info`).
     - Nested reader conditionals and reader conditionals inside `#_` discard forms.

## Out of Scope

- Do NOT implement `#=` read-eval.
- Do NOT touch `compile-form*`, destructuring, variadic `fn`, `yrt.effect`, `src/cljc/yin/repl/frontends.cljc`, the J2 manifest (`src/dev/jolt_j2_lane.clj`), or non-Clojure frontends (`yang.python`, `yang.typescript`, `yang.php`).
- Do NOT alter `dao.jing.cbor` codec or VM equality semantics.

## Acceptance Criteria

Write failing tests first (TDD) in a new file `test/yang/clojure/reader_jolt_conditionals_test.cljc` covering:
1. `yang.clojure.reader/read-forms` and `yang.clojure/read-forms` produce identical forms (including boxed floats, strings with escapes, regexes, `#(...)` anon fns, syntax-quote `` ` ``, metadata `^`, `#_` discard) on JVM, Node, and Jolt — compared via printed/CBOR-canonical representations, floats via `cbor/float64` carrier payloads (`reader.cljc:675-680`), regexes by pattern string + flags (host regex objects are different types; host `=` is not the equality predicate).
2. `#?` standard reader conditionals: matching branch selected in order, `:default` fallback, unmatched conditional produces no form (skipped in enclosing seq/top-level), nested `#?`.
3. `#?@` splicing reader conditionals: splicing into lists, vectors, sets, maps, and erroring cleanly on top-level splice or non-sequential value.
4. Smoke test reading a real `.cljc` source file from `src/cljc/yang/clojure/` (containing `#?` conditionals) via `yang.clojure/read-forms` on JVM, Node, and Jolt without error.
5. Branch-selection correctness: reading the `ns` form of `src/cljc/yang/clojure.cljc` selects, per host, the same conditional branch that host actually compiles (JVM sees the `:clj` require, Node the `:cljs` require, Jolt the `:jolt` require you added).
6. Distinct identity across hosts: nested/distinct `#()` scopes do not collide and syntax-quote gensyms are unique per expansion (portable identity tokens).
7. Zero regressions in existing `yang.clojure` reader / float-kind / Jolt core tests.

## Verification Commands

Activate toolchain first (`eval "$(mise env)"`). Run focused namespaces locally (never full suites; a Gap 2 sibling verifies concurrently on this laptop — stagger if loaded):
- JVM: `clojure -M:test -n yang.clojure.reader-jolt-conditionals-test`
- Node: `clojure -M:test:cljs -n yang.clojure.reader-jolt-conditionals-test`
  (WARNING: do NOT use `bb test:clj -n` / `bb test:cljs -n` for focused runs — those bb tasks take no args, silently ignore `-n`, and run whole suites plus builds; the `clojure -M:test` forms are the focused ones)
- Prerequisite (once, inside YOUR worktree): `bb bootstrap:jolt` — generates the worktree-local `build/tools/jolt-env.sh`. Never source the main checkout's env: it pins `JOLT_HOME` into `/Users/sto/workspace/datomworld`, and sharing one mutable `build/` across live worktrees is forbidden (`docs/agents/build-n-test.md`).
- Jolt (targeted runner ONLY — `bb test:jolt-core` is suite-scale (remote-only per owner ruling) and its J2 manifest does not scan `test/yang/clojure/`, so it would be vacuous here):
  `. build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj yang.clojure.reader-jolt-conditionals-test`
  (record the exact command and output)
- CLJD: touched namespaces must keep the Dart compile lane green (new test files will not execute there; the compiler sources must compile). No new unguarded host interop in portable code.
- Static check: `clj ./bin/analyze-deps.clj` (0 new cycles/warnings) and `clj-kondo` 0 errors on touched files.

## Deliverable

- Uncommitted implementation in your worktree (`git add -N` on all new files).
- Findings report at `collab/yang-clojure/<completion-epoch-ms>-engineer-bootstrap-gap1-jolt-reader.<sanitized-model>.findings.md` with:
  - RED test evidence before implementation
  - Files changed/added
  - Exact verification commands and assertion counts across JVM, Node, and Jolt
  - Any edge cases or follow-up notes (Jolt regex capability findings; confirm `yin.repl.frontends` was left untouched per this brief)

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: <same coding agent used for the run>
Session-ID: <exact initial Session-ID value>
