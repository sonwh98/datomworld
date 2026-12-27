Created-GMT: 2026-12-27 16:27:11 GMT
Created-Local: 2026-12-27 23:27:11 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)

# Task: Split `dao.stream.pipe` Out of `dao.stream.flow` & Rename `dao.stream.flow.v2.md` → `dao.stream.pipe.md`

Role: Stream & Network Engineer

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-27 23:27:11 +07 | Status: active | Rationale: Clean namespace split + doc rename across CLJ/CLJS/CLJD/Jolt with focused local test verification before cross-family review.

## Owner Instruction (Exact Quote)

> "maybe dao.stream.flow.v2.md should be called dao.stream.pipe.md ? dao.stream.pipe builds on top of the more general dao.stream.flow"
> "option 2 because pipe is built on top of flow."

## Working Directory & Scope

Work strictly inside `/Users/sto/workspace/datomworld-dao-stream-pipe` (branch `refactor/dao-stream-pipe` off `master@b3bc9b207`). Do **NOT** run `git commit`, `git push`, or `git merge`. Do **NOT** touch `native/jolt-wgpu/`.

## Requirements

### 1. Code Split (`dao.stream.pipe` built on `dao.stream.flow`)
1. Inspect `src/cljc/dao/stream/flow.cljc` (especially the `pipe` macro, `stateful`, `evaluate`, and all private pipe-only helpers around lines 1318–end).
2. Create `src/cljc/dao/stream/pipe.cljc` (`ns dao.stream.pipe`) built cleanly on top of `dao.stream.flow`'s public primitives (`[dao.stream.flow :as flow]`):
   - Export `pipe`, `evaluate`, and `stateful` from `dao.stream.pipe`.
   - Remove the `pipe` macro, `evaluate`, `stateful`, and pipe-only private helpers from `src/cljc/dao/stream/flow.cljc` (and remove `(:require-macros [dao.stream.flow :refer [pipe]])` from `flow.cljc`, moving the `:cljs` `:require-macros [dao.stream.pipe :refer [pipe]]` to `pipe.cljc`).
   - Preserve four-runtime `.cljc` portability (`:cljd` before `:jolt` / `:cljs` / `:clj` in all reader conditionals; no `array-map`; zero hidden global state or callbacks).
   - **Preserve keyword namespaces:** Keep all Flow engine status/reason/error keywords in `:dao.stream.flow/*` (`::flow/disposition`, `::flow/reason`, `::flow/state`, `::flow/emit`, `::flow/outcome`, `::flow/pending`, `::flow/invalid-pipe`, `::flow/invalid-handle`, etc.) so downstream consumers and tests keep exact keyword compatibility.
   - Check if `pipe` needs any helper from `dao.stream.flow` that was previously private — if so, use `flow`'s existing public primitives per `dao.stream.flow.v2.md` §7 ("v2 is feasible purely over v1's public primitives"), or keep any minimal shared helper cleanly scoped without leaking internals.
3. Update all callers across `src/` and `test/` (verify with `git grep`):
   - `src/cljc/dao/nao/wgpu.cljc` (`[dao.stream.pipe :as pipe]`, re-exporting `pipe/pipe` and `pipe/evaluate`)
   - `src/cljc/yang/postgraphics/wgpu.cljc` (`[dao.stream.pipe :as pipe]`, calling `pipe/stateful`)
   - `src/cljc/yang/postgraphics/wgpu/composer_flow.cljc` (comment referencing `flow/evaluate` → `pipe/evaluate`)
   - `src/dev/jolt_j2_lane.clj` (add `"dao.stream.pipe"` alongside `"dao.stream.flow"`, and `"dao.stream.pipe-test"` alongside `"dao.stream.flow-test"` if appropriate)
   - `test/dao/stream/pipe_test.cljc`
   - `test/dao/stream/seq_test.cljc`
   - `test/yang/postgraphics/stage_test.cljc`
   - Any other callers found via `git grep`.

### 2. Documentation Rename & Cross-Reference Updates
1. Rename `docs/design/dao.stream.flow.v2.md` → `docs/design/dao.stream.pipe.md` using `git mv`.
2. Update `docs/design/dao.stream.pipe.md`:
   - Retitle from `# DaoStream Flow v2 — Declarative pipelines` to `# DaoStream Pipe — Declarative Pipelines over DaoStream Flow` (noting it was formerly titled `dao.stream.flow.v2.md`).
   - Update usage examples and prose to `[dao.stream.pipe :as pipe]` and `[dao.stream.flow :as flow]` (with `::flow/disposition`, etc. remaining in `dao.stream.flow`).
   - Update stale status prose (e.g., line 73 saying A11 migration is pending) to reflect that `dao.stream.pipe` is implemented on top of `dao.stream.flow`.
3. Update all cross-references across `docs/design/`:
   - `docs/design/dao.postgraphics.v11.md`
   - `docs/design/dao.star.v3.md`
   - `docs/design/dao.stream.md`
   - `docs/design/dao.stream.flow.v2.consistency-ruling.md` & `docs/design/dao.stream.flow.v2.consistency-ruling-pass2.md` (update broken `./dao.stream.flow.v2.md` links to `./dao.stream.pipe.md` while preserving historical provenance)
4. Verify with `git grep "dao\.stream\.flow\.v2\.md"` that no broken links remain in `docs/`.

### 3. Verification (Foreground Only)
Run focused local JVM tests (never background, never use `clj` — use `clojure`):
- `clojure -M:test -n dao.stream.flow-test -n dao.stream.pipe-test -n dao.stream.seq-test -n yang.postgraphics.stage-test`
- Also run `dao.nao.wgpu-test` (or any other affected test namespace) if present.
- Run `git diff --check` and `git status --short`.

## Required Output Format

Begin your final response with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: codex
Session-ID: <exact thread_id if known>
```

Then report: files created/moved/modified, exact test commands and pass/assertion counts, any portability notes (CLJ/CLJS/CLJD/Jolt), and any residual risks.
