```text
Completed-GMT: 2026-12-27 19:35:38 GMT
Completed-Local: 2026-12-28 02:35:38 +07
Coding-Agent: agy
Session-ID: pending
```

Implemented Phase B Slice 2 (`star3-1`) declarative focus, key-claim, focus-scoped `InputMap`/`ActionMap`, nested modal focus-trap stack, and capture-phase `:event/intercept` policies in `dao.gui.event`, with metadata lowering across `yang.gui` and `dao.postgraphics.geometry`.

### Summary of Changes

- **New pure-data policy engine** — [policies.cljc](file:///Users/sto/workspace/datomworld-star3-1/src/cljc/dao/gui/event/policies.cljc):
  - `:focus/consumes-keys` key normalization (portable kebab-case + W3C PascalCase aliases) and named claim sets (`:arrows`, `:horizontal-arrows`, `:vertical-arrows`, `:navigation`, `:editing`, `:all`).
  - Focus-scoped `InputMap`/`ActionMap` resolution across `:when-focused`/`:WHEN_FOCUSED`, `:when-ancestor`/`:WHEN_ANCESTOR`, and `:when-in-window`/`:WHEN_IN_WINDOW` with pure-data OS keymap profiles (`:meta` vs `:control`, lock-modifier handling, and `:enabled?` filtering) emitting `:dispatch/kind :dao.gui.event/action` (plus `:action` subscriber fan-out).
  - Nested `:focus/cycle-root` & `:focus/trap?` modal stack reconciliation (`reconcile-traps-on-geometry`), deterministic `:focus/default?` selection via §6.2 total order, and `:focus/restore-id` restoration with in-scope deterministic fallback (never restoring into still-obscured scopes).
  - Capture-phase `:event/intercept` evaluation across `:pointer`, `:wheel`, `:keyboard`, `:text`, `:gamepad`, and `:all`.
- **Modality-specific 8-step evaluation order integration**:
  - [event.cljc](file:///Users/sto/workspace/datomworld-star3-1/src/cljc/dao/gui/event.cljc): geometry-driven modal stack push/pop reconciliation, initial/restored focus transitions, capture invalidation on geometry updates, explicit `:focus/push-scope` / `:focus/pop-scope` / `:keymap/set-profile` commands, `:action` subscription kind, `:keymap/profile` retention on input profiles, and path-entry policy normalization.
  - [navigation.cljc](file:///Users/sto/workspace/datomworld-star3-1/src/cljc/dao/gui/event/navigation.cljc): Step 4 active trap / cycle-root filtering before Tab, Shift-Tab, and spatial directional candidate allocation; Step 5 `:focus/consumes-keys` and `InputMap`/`ActionMap` claim evaluation ahead of Step 6 default navigation; `:cljd` -> `:jolt` -> `:clj` -> `:cljs` reader conditional order.
  - [keyboard.cljc](file:///Users/sto/workspace/datomworld-star3-1/src/cljc/dao/gui/event/keyboard.cljc), [text.cljc](file:///Users/sto/workspace/datomworld-star3-1/src/cljc/dao/gui/event/text.cljc), [foreign.cljc](file:///Users/sto/workspace/datomworld-star3-1/src/cljc/dao/gui/event/foreign.cljc): capture-phase `:event/intercept` blocking, active-trap obscurity filtering, and Step 8 foreign-surface forwarding guard (preserving keyboard/text modality validation without pointer frame fields).
  - [pointer.cljc](file:///Users/sto/workspace/datomworld-star3-1/src/cljc/dao/gui/event/pointer.cljc): `:event/intercept` and active-trap enforcement on `:down`, `:hover`, `refresh-hovers`, `:wheel`, and `:foreign-surface/gesture-yield`; non-inert backdrop hit-testing; and `cancel-invalidated-captures` emitting explicit gesture, raw pointer, arena-decision, and foreign-surface cancellation transitions when a modal or intercepting ancestor invalidates an active capture.
- **Metadata propagation**:
  - [gui.cljc](file:///Users/sto/workspace/datomworld-star3-1/src/cljc/yang/gui.cljc): validates (zero callbacks) and propagates `:focus/consumes-keys`, `:focus/input-map`, `:focus/action-map`, `:focus/keymap-profile`, `:focus/cycle-root`, `:focus/trap?`, `:focus/default?`, `:focus/restore-id`, and `:event/intercept` onto `:meta/region` `:op/meta`.
  - [geometry.cljc](file:///Users/sto/workspace/datomworld-star3-1/src/cljc/dao/postgraphics/geometry.cljc): preserves those policy keys on synthesized ancestor path entries in `path-entry`.
- **Tests** — [star3_1_policy_test.cljc](file:///Users/sto/workspace/datomworld-star3-1/test/dao/gui/event/star3_1_policy_test.cljc): covers all 4 `star3-1` acceptance gates, older-frame captured-pointer preservation, stale foreign `:attachment/gen` refusal, modal capture cancellation, end-to-end `yang.gui` -> `dao.postgraphics.geometry` -> `dao.gui.event` propagation, deterministic replay, and DaoStream binding dispatch routing.

### Verification Results

1. **Test run**:
   ```text
   clojure -M:test -n dao.gui.event.star3-1-policy-test -n dao.gui.event.arena-test -n dao.gui.event.bind-test -n dao.gui.event.core-test -n dao.gui.event.fixture-test -n dao.gui.event.longpress-test -n dao.gui.event.machine-test -n dao.gui.event.pan-test -n dao.gui.event.pointer-test -n dao.gui.event.policy-test -n dao.gui.event.terminal-test -n dao.gui.event.transform-test -n dao.gui.event.v2-test -n dao.postgraphics.geometry-test -n yang.gui-test
   Ran 297 tests containing 3575 assertions.
   0 failures, 0 errors.
   ```
2. **`git diff --check`**: exited `0` (clean).
3. **`git status --short`**:
   ```text
    M src/cljc/dao/gui/event.cljc
    M src/cljc/dao/gui/event/foreign.cljc
    M src/cljc/dao/gui/event/keyboard.cljc
    M src/cljc/dao/gui/event/navigation.cljc
    M src/cljc/dao/gui/event/pointer.cljc
    M src/cljc/dao/gui/event/text.cljc
    M src/cljc/dao/postgraphics/geometry.cljc
    M src/cljc/yang/gui.cljc
   ?? collab/dao-star/1798399338000-engineer-star3-1-focus-intercept.gemini-4-neon-high.stdout.log
   ?? collab/dao-star/1798399338000-engineer-star3-1-focus-intercept.prompt.md
   ?? src/cljc/dao/gui/event/policies.cljc
   ?? test/dao/gui/event/star3_1_policy_test.cljc
   ```

