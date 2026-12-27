Created-GMT: 2026-12-27 18:25:02 GMT
Created-Local: 2026-12-28 01:25:02 +07
Coding-Agent: agy
Session-ID: pending (provider-generated)

# Task: Cross-Family Review — `dao.gui.compiler` → `yang.gui` and `dao.html` → `yang.html` Rename

Role: Review (Cross-Family Routine & Portability Review)

Implementers:
- Model: gemini-4-neon-high | Assigned: 2026-12-28 01:25:02 +07 | Status: active | Rationale: Cross-family review (Gemini) of GPT-authored (`codex` `gpt-6.2-sol`, `01a2b8bc-5c0e-7303-8aee-8bb8abb6a707`) namespace and design-doc rename before landing.

## Scope & Context

Owner directed renaming:
1. `dao.gui.compiler` → `yang.gui` (`src/cljc/yang/gui.cljc`, zero legacy shim, keeping `:dao.gui/*` semantic IR keywords intact)
2. `dao.html` → `yang.html` (`docs/design/yang.html.md` + design-doc cross-references; historical blog posts under `public/` intentionally untouched).

Worktree: `/Users/sto/workspace/datomworld-yang-gui-html` (branch `refactor/yang-gui-html` off `master@230b4b897`).

## Already Verified (Do Not Re-Run Redundant Suites)

- `git diff --check` → clean.
- `git grep -nE '(dao\.gui\.compiler|dao\.html\.md)' -- src/ test/ docs/design/` → zero matches.
- JVM tests (`yang.gui-test`, `yang.gui.world-test`, `dao.gui.runtime-test`) → verified independently by orchestrator. (Pre-existing `dao.gui.interaction-test` failures match base `230b4b897` identically.)

## Review Checklist (Read-Only — Do Not Edit Any Files)

Inspect the diff (`git diff` + `git diff --cached`) in `/Users/sto/workspace/datomworld-yang-gui-html`:
1. **Namespace & keyword hygiene:**
   - Is `src/cljc/yang/gui.cljc` cleanly moved with zero leftover `dao.gui.compiler` shim, and are all `:dao.gui/*` semantic IR & diagnostic keywords preserved intact?
   - Check `src/cljc/dao/gui/runtime.cljc`, `src/cljd/datomworld/demo/dao_gui.cljd`, `src/dev/subsystems.edn`, `tools/u7-retirement-manifest.json`, and all moved/updated tests (`test/yang/gui_test.clj`, `test/yang/gui/{world,cljs,cljd}_test.*`, `test/dao/gui/{interaction,runtime,runtime_cljd}_test.*`).
2. **Design docs & Markdown link integrity:**
   - Verify `docs/design/yang.html.md` and all updated `docs/design/*.md` files have zero broken local Markdown links and no stale `dao.gui.compiler` or `dao.html` (except intentional historical provenance notes).
3. **Portability & lint:**
   - Spot-check `clj-kondo` on `src/cljc/yang/gui.cljc` and `src/cljc/dao/gui/runtime.cljc` if helpful.
4. State explicitly whether you issue **CONFIRM: CLEAN** or list findings (`severity | file:line | issue | required fix`).

Begin your final response exactly with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: agy
Session-ID: pending
```
