Created-GMT: 2026-12-27 19:36:09 GMT
Created-Local: 2026-12-28 02:36:09 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)

# Task: Cross-Family Adversarial Review — `star3-1` Declarative Focus & Interception Policies

Role: Review (Cross-Family Adversarial Code Review)

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-28 02:36:09 +07 | Status: active | Rationale: Cross-family adversarial review (GPT) of Gemini-authored (`agy` `gemini-4-neon-high`, `cfe6349d-9c35-49c1-834b-02773e236312`) `star3-1` focus/key-claim/modal-trap/interception policies before landing.

## Scope & Authorities

Worktree: `/Users/sto/workspace/datomworld-star3-1` (branch `feat/star3-1-focus-intercept` off `master@f1e59e15b`).
Files changed:
- `src/cljc/dao/gui/event/policies.cljc` (new)
- `src/cljc/dao/gui/event.cljc`, `foreign.cljc`, `keyboard.cljc`, `navigation.cljc`, `pointer.cljc`, `text.cljc`
- `src/cljc/dao/postgraphics/geometry.cljc`
- `src/cljc/yang/gui.cljc`
- `test/dao/gui/event/star3_1_policy_test.cljc` (new)

Authorities: `docs/design/dao.gui.event.v2.md` §8, `docs/design/dao.star.v3.md` §2.3 & §5 (`star3-1`), `docs/design/datom.world.md`, `docs/agents/malleability.md`.

## Already Verified (Do Not Re-Run Redundant Suites)

- `clojure -M:test -n dao.gui.event.star3-1-policy-test -n yang.gui-test -n yang.gui.world-test` → **68 tests, 475 assertions, 0 failures, 0 errors**.
- `git diff --check` → clean.

## Review Checklist (Read-Only — Do Not Edit Any Files)

1. **Modality-specific 8-step evaluation order (`dao.gui.event.v2.md` §8.2):**
   - Does keyboard/text validation avoid rejecting events that lack pointer frame/coordinate-space fields?
   - Are captured-pointer older-frame rules preserved, AND what happens when a modal/intercepting ancestor appears while a pointer is already captured (explicit cancellation vs. silent reassignment)?
2. **Focus, key-claim, nested modal trap & restoration:**
   - `:focus/consumes-keys` (e.g., `#{:arrows}`): claimed keys produce editing/keyboard dispatch and NO focus movement.
   - Focus-scoped `InputMap`/`ActionMap` bindings (`:when-focused` / `:when-ancestor` / `:when-in-window`) + `:meta`/`:control` OS keymap profiles.
   - Nested `:focus/cycle-root` / `:focus/trap?` stack: Tab/Shift-Tab and spatial navigation trapped inside active modal; `:focus/default?` deterministic tie-break; `:focus/restore-id` restored on dismissal with deterministic fallback when absent.
   - Verify Tab traversal in `navigation.cljc` now properly filters by active `:focus/scope`.
3. **Interception & foreign-surface custody:**
   - `:event/intercept` blocks descendant and `:gui/foreign-surface` hits deterministically; stale foreign `:attachment/gen` still refused.
   - Verify `geometry.cljc` and `yang/gui.cljc` preserve ancestor path-entry policies without leaking Stage 2/Layer 1 contract violations.
4. **Four-runtime `.cljc` portability & `malleability.md` hygiene:**
   - `:cljd` before `:jolt`/`:cljs`/`:clj`, zero `array-map`, zero callbacks, zero hidden mutable state, clean `defn-` private hygiene.
5. State explicitly whether you issue **CONFIRM: CLEAN** or **HOLD** with findings (`severity | file:line | issue | required fix`).

Begin your final response exactly with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: codex
Session-ID: pending
```
