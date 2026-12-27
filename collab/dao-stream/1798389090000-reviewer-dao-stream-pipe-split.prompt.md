Created-GMT: 2026-12-27 16:31:30 GMT
Created-Local: 2026-12-27 23:31:30 +07
Coding-Agent: agy
Session-ID: pending (provider-generated)

# Task: Cross-Family Code & Doc Review — `dao.stream.pipe` Namespace Split & `dao.stream.pipe.md` Rename

Role: Review (Cross-Family Routine & Portability Review)

Implementers:
- Model: gemini-4-neon-high | Assigned: 2026-12-27 23:31:30 +07 | Status: active | Rationale: Cross-family review (Gemini) of GPT-authored (`codex` `gpt-6.2-sol`, `01a2b854-40dc-72b2-8c62-d3b27cfa7c1b`) namespace split and doc rename before landing.

## Scope & Context

The Owner directed splitting `dao.stream.pipe` (`pipe`, `evaluate`, `stateful`) out of `src/cljc/dao/stream/flow.cljc` into `src/cljc/dao/stream/pipe.cljc` built cleanly on top of `dao.stream.flow`, and renaming `docs/design/dao.stream.flow.v2.md` → `docs/design/dao.stream.pipe.md` with cross-reference updates.

Worktree: `/Users/sto/workspace/datomworld-dao-stream-pipe` (branch `refactor/dao-stream-pipe` off `master@b3bc9b207`).

## Already Verified (Do Not Re-Run Redundant Suites)

- `clojure -M:test -n dao.stream.flow-test -n dao.stream.pipe-test -n dao.stream.seq-test -n yang.postgraphics.stage-test` → **73 tests, 722 assertions, 0 failures, 0 errors**.
- `clojure -M:test -n dao.nao.wgpu.open-gpu-test -n dao.nao.wgpu.dependency-test -n yang.postgraphics.wgpu-test` → **0 failures, 0 errors**.
- `git diff --check` → clean.

## Review Checklist (Read-Only — Do Not Edit Any Files)

Inspect the actual diff (`git diff` and `git diff --cached`) and the new `src/cljc/dao/stream/pipe.cljc`:
1. **Clean layering & public-surface hygiene (`malleability.md`):**
   - Does `dao.stream.pipe` depend ONLY on `dao.stream.flow`'s public primitives (no private reach-ins or circular deps)?
   - Are `dao.stream.pipe`'s public exports bounded cleanly (`pipe`, `evaluate`, `stateful`) with all helpers `defn-`?
   - Are `dao.stream.flow`'s `:dao.stream.flow/*` status/reason/error keywords preserved intact without breaking downstream callers?
2. **Four-runtime `.cljc` portability (CLJ, CLJS, CLJD, Jolt):**
   - Reader conditional ordering (`:cljd` before `:jolt` / `:cljs` / `:clj` where overlapping)?
   - CLJS `:require-macros [dao.stream.pipe :refer [pipe]]` properly moved from `flow.cljc` to `pipe.cljc`? And check `dao/nao/wgpu.cljc` CLJS macro forwarding of `pipe/pipe`!
   - Zero `array-map`, zero hidden global state (e.g., per-evaluation ID allocation instead of global mutable state), zero callbacks?
3. **Completeness of callers & docs:**
   - Any missed callers of `flow/pipe`, `flow/evaluate`, or `flow/stateful` in `src/` or `test/`?
   - Are `docs/design/dao.stream.pipe.md` and all updated cross-references (`dao.postgraphics.v11.md`, `dao.star.v3.md`, `dao.stream.md`, consistency rulings) accurate and free of broken Markdown links?
4. State explicitly whether you issue **CONFIRM: CLEAN** or list findings (`severity | file:line | issue | required fix`).

Begin your final response exactly with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: agy
Session-ID: pending
```
