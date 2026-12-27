Created-GMT: 2026-12-27 19:22:18 GMT
Created-Local: 2026-12-28 02:22:18 +07
Coding-Agent: agy
Session-ID: pending (provider-generated)

# Task: Phase B Slice 2 (`star3-1`) — Declarative Focus & Interception Policies in `dao.gui.event`

Role: Frontend & Graphics Engineer

Implementers:
- Model: gemini-4-neon-high | Assigned: 2026-12-28 02:22:18 +07 | Status: active | Rationale: Independent Gemini lane implementing `star3-1` declarative input/focus/interception policies per `dao.gui.event.v2.md` §8 and `dao.star.v3.md` §5.

## Authorities (Read First)

- `docs/design/datom.world.md` & `docs/design/datom.world.abi.md`
- `docs/design/dao.star.v3.md` (§2.3, §5 `star3-1`)
- `docs/design/dao.gui.event.md` & `docs/design/dao.gui.event.v2.md` (especially **§8 Declarative Focus, Key-Claim & Event-Interception Policies**, lines 147–185!)
- Existing source:
  - `src/cljc/dao/gui/event.cljc`
  - `src/cljc/dao/gui/event/navigation.cljc` (and sibling `src/cljc/dao/gui/event/*`)
  - `src/cljc/yang/gui.cljc` (metadata lowering onto `:meta/region`)
  - `src/cljc/dao/postgraphics/geometry.cljc` (preserving ancestor path-entry policies)

## Working Directory & Bounded File Ownership

Work strictly inside `/Users/sto/workspace/datomworld-star3-1` (branch `feat/star3-1-focus-intercept` off `master@f1e59e15b`).
- **Authorized files to create/edit:**
  - `src/cljc/dao/gui/event.cljc` and `src/cljc/dao/gui/event/*`
  - `src/cljc/yang/gui.cljc` (only for propagating the new `:focus/*` and `:event/intercept` metadata keys onto `:meta/region`)
  - `src/cljc/dao/postgraphics/geometry.cljc` (only if needed to preserve ancestor path-entry `:event/intercept` / `:focus/*` policies when synthesizing interaction paths)
  - `test/dao/gui/event/star3_1_policy_test.cljc` (new)
- **Do NOT touch:** `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/postgraphics/wgpu*`, `src/cljc/dao/star/*`, `native/jolt-wgpu/`.
- **Do NOT** run `git commit`, `git push`, or `git merge`.

## Requirements (`dao.gui.event.v2.md` §8 & `dao.star.v3.md` `star3-1`)

1. **Declarative `:meta/region` `:op/meta` policy keys (zero synchronous callbacks):**
   - `:focus/consumes-keys` — key claim set/predicates (e.g., `#{:arrows}` or key names) on focused node; claimed arrow/editing keys produce the intended editing/keyboard dispatch and **no** focus navigation transition.
   - Focus-scoped `InputMap`/`ActionMap` bindings (`:WHEN_FOCUSED` / `:WHEN_ANCESTOR` / `:WHEN_IN_WINDOW` or idiomatic keywords `:when-focused` / `:when-ancestor` / `:when-in-window` with pure-data OS keymap profiles `:meta` vs `:control`).
   - `:focus/cycle-root` & `:focus/trap?` + `:focus/default?` + `:focus/restore-id`:
     - Nested modal trap stack: pushing a `:focus/trap? true` scope traps `Tab` / `Shift-Tab` and spatial directional navigation strictly inside the active trap scope (and fix existing Tab traversal in `navigation.cljc:73–78` to filter by active `:focus/scope`!).
     - Initial focus resolves `:focus/default?` deterministically (breaking multiple defaults by canonical focus total order).
     - On modal dismissal, restore `:focus/restore-id` if still present and focusable; if absent, deterministically select fallback within the newly active scope.
   - `:event/intercept` (e.g., `#{:pointer :wheel :keyboard}`):
     - Capture-phase blocking on disabled subtrees, modal backdrops, and overlays above `:gui/foreign-surface`.
     - Explicit handling of active pointer capture when a modal/intercepting ancestor appears (never silently reassign capture to a different interaction path; emit explicit cancellation transition where required).
2. **Exact Modality-Specific 8-Step Evaluation Order (`dao.gui.event.v2.md` §8.2):**
   - Validate each event against its own modality schema/lifecycle (preserve captured-pointer older-frame rules & keyboard/text focus validation; never reject keyboard/text events for lacking pointer frame fields).
   - Resolve eligible target, active focus path, or existing capture by modality.
   - Apply `:event/intercept` policies → restrict to active modal/focus scope → evaluate `:focus/consumes-keys` and scoped action bindings → default Tab/spatial navigation if unclaimed → emit dispatches/effects → forward to foreign targets only under current `:attachment/gen`.
3. **Four-runtime `.cljc` portability:**
   - `:cljd` before `:jolt` / `:cljs` / `:clj` in all reader conditionals; zero `array-map`; zero callbacks; zero hidden mutable state.
4. **Comprehensive Tests (`test/dao/gui/event/star3_1_policy_test.cljc`):**
   - Prove all `star3-1` acceptance criteria:
     1. Focused `:gui/text-input` with `:focus/consumes-keys #{:arrows}` consumes `ArrowLeft`/`ArrowRight` without triggering focus movement.
     2. Nested `:focus/trap? true` modal stack traps `Tab`/`Shift-Tab` and spatial navigation, selects `:focus/default?`, restores `:focus/restore-id` on dismissal, and falls back deterministically when `:focus/restore-id` disappears.
     3. Focus-scoped `InputMap`/`ActionMap` resolution across focused / ancestor / window scopes with pure-data `:meta`/`:control` keymap profile.
     4. `:event/intercept` deterministically blocks descendant and `:gui/foreign-surface` hits (including verifying stale foreign `:attachment/gen` refusal and explicit cancellation when a modal intercepts an active pointer capture).

## Verification (Foreground Only)

Run and report exact outputs:
- `clojure -M:test -n dao.gui.event.star3-1-policy-test -n dao.gui.event-test` (and any existing `dao.gui.event.*` test namespaces)
- `git diff --check` and `git status --short`

Begin your final response with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: agy
Session-ID: pending
```
