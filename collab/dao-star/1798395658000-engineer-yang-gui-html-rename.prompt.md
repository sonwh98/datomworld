Created-GMT: 2026-12-27 18:20:58 GMT
Created-Local: 2026-12-28 01:20:58 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)

# Task: Rename `dao.gui.compiler` → `yang.gui` and `dao.html` → `yang.html`

Role: Compiler & UI Engineer

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-28 01:20:58 +07 | Status: active | Rationale: Clean mechanical namespace & design-spec rename aligning `yang.*` (compilers) vs `dao.*` (IR/data/substrates) before Phase B implementation.

## Owner Instruction (Exact Quote)

> "there's an inconsistency in naming dao.gui.compiler and yang.postgraphics.wgpu . maybe dao.gui.compiler should be named yang.gui? yang is the compiler."
> "1. dao.html should also be yang.html"

## Working Directory & Scope

Work strictly inside `/Users/sto/workspace/datomworld-yang-gui-html` (branch `refactor/yang-gui-html` off `master@230b4b897`). Do **NOT** run `git commit`, `git push`, or `git merge`. Do **NOT** touch `native/jolt-wgpu/` or published blog posts under `public/` (historical published articles).

## Requirements

### 1. Rename `dao.gui.compiler` → `yang.gui` (Code, Tests, Subsystems, Docs)
1. Use `git mv src/cljc/dao/gui/compiler.cljc src/cljc/yang/gui.cljc` and change `(ns dao.gui.compiler ...)` to `(ns yang.gui ...)`.
   - **Important:** Keep all semantic `dao.gui` IR and diagnostic keywords in `:dao.gui/*` (e.g., `:dao.gui/missing-capability`, `:dao.gui/tx`, `:dao.gui/tree`, `:gui/*`) — `dao.gui` remains the semantic UI IR; `yang.gui` is the compiler lowering `dao.gui` → `dao.postgraphics`.
   - Keep zero backward-compatibility shim (`src/cljc/dao/gui/compiler.cljc` must be deleted via `git mv`, not aliased).
2. Update all source callers (verify with `git grep`):
   - `src/cljc/dao/gui/runtime.cljc`
   - `src/cljd/datomworld/demo/dao_gui.cljd`
   - Any other source callers found via `git grep`.
3. Update tests:
   - Update all requires/references to `yang.gui` across `test/dao/gui/` (and move the compiler-specific test files to `test/yang/gui/` using `git mv` OR keep consistent naming — preferred: `git mv test/dao/gui/compiler_test.clj test/yang/gui_test.clj`, `git mv test/dao/gui/compiler_world_test.cljc test/yang/gui/world_test.cljc`, `git mv test/dao/gui/compiler_cljs_test.cljs test/yang/gui/cljs_test.cljs`, `git mv test/dao/gui/compiler_cljd_test.cljc test/yang/gui/cljd_test.cljc`, updating their `(ns ...)` declarations cleanly; keep `interaction_test.cljc`, `runtime_test.clj`, `runtime_cljd_test.cljc` in `test/dao/gui/` with updated `[yang.gui :as gui-compiler]` requires). Check `test/` and `shadow-cljs.edn` / `deps.edn` / `bb.edn` so no test runner references break!
4. Update `src/dev/subsystems.edn` to register `"yang.gui"` (either adding `"yang.gui"` to `dao.gui` or adding a dedicated `yang.gui` entry — check the existing convention in `src/dev/subsystems.edn` and keep it consistent with `yang.postgraphics`).
5. Update all `dao.gui.compiler` references across `docs/design/` (`dao.gui.v2.md`, `dao.postgraphics.v11.md`, `dao.star.v3.md`, `gui.v2.semantic-coverage.ruling.md`, `yang.html.md`).

### 2. Rename `dao.html` → `yang.html` (Design Specs & Subsystems)
1. Use `git mv docs/design/dao.html.md docs/design/yang.html.md`.
2. Update `docs/design/yang.html.md`:
   - Retitle from `# Design: dao.html — ...` to `# Design: yang.html — HTML/DOM Peer View Compiler of dao.gui`.
   - Update namespace/function/diagnostic references (`yang.html`, `yang.html/render`, `:yang.html/unsupported-gpu-node`, `src/cljc/yang/html/`).
3. Update all `dao.html` and `dao.html.md` references across `docs/design/`:
   - `docs/design/dao.star.v3.md`
   - `docs/design/dao.gui.md`
   - `docs/design/dao.gui.v2.md`
   - `docs/design/dao.gui.event.v2.md`
   - `docs/design/dao.star.md`
   - `docs/design/dao.star.mode2.md`
   - `docs/design/dao.star-standalone.md`
   - `docs/design/dao.stream.http.server.md`
   - Any other `docs/design/` file found via `git grep`.
4. Verify with `git grep -n "dao\.gui\.compiler\|dao\.html\.md"` across `src/`, `test/`, and `docs/design/` that zero stale code callers or broken Markdown links remain.

## Verification (Foreground Only)

Run and report exact outputs:
- `clojure -M:test -n yang.gui-test -n yang.gui.world-test -n dao.gui.interaction-test -n dao.gui.runtime-test` (or exact updated test namespace names)
- `git diff --check` and `git status --short`

Begin your final response with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: codex
Session-ID: <exact thread_id if known>
```
