Completed-GMT: 2026-12-27 20:20:19 GMT
Completed-Local: 2026-12-28 03:20:19 Asia/Ho_Chi_Minh
Coding-Agent: qwen
Session-ID: 2a354f64-e1b0-41b2-a5fd-e898787992a1

**R5 regression fixed: a simultaneous dismiss+open frame now initializes focus for the incoming modal instead of running the outgoing modal's restoration.** Nothing committed, pushed, or merged; `collab/` untouched; all prior-round fixes intact.

## Root cause & fix (`src/cljc/dao/gui/event/policies.cljc`)

My R4 guard `(not old-top-dismissed?)` on `pushed?` (`:558` pre-fix) forced *every* frame with a dismissed old top into `:popped`, so when one frame removed modal A and presented sibling modal B, A's `:focus/restore-id` overrode B's `:focus/default?`.

`pushed?` (`:562-567`) now keys on whether the new top is **newly presented** under source-aware `[id source]` identity (`old-stack-keys`, `:550`):

| Old top | New top | Event |
|---|---|---|
| dismissed | **new** geometry trap | `:pushed` — incoming `:focus/default?` (R5 fix) |
| dismissed | **surviving** scope / empty | `:popped` — restoration (incl. same-ID command case) |
| survives | new geometry trap | `:pushed` (unchanged) |
| survives | surviving geometry trap reclaiming top from command | `:pushed` (R4 behavior preserved) |
| any | same key / command source | `:unchanged` |

The `:popped` clause (`:572-575`) keeps source-aware key comparison; docstring updated. No bindings removed; `old-top-key`/`new-top-key` hoisted for reuse.

## Regression test (`test/dao/gui/event/star3_1_policy_test.cljc:1406`)

`simultaneous-modal-swap-initializes-incoming-default-not-outgoing-restore` — modal A carries `:focus/restore-id ::b-other` (a **non-default** node inside sibling B); one frame replaces A with B (`::b-default` has `:focus/default?`). Asserts stack `[::modal-b]`, focus **`::b-default`** (pre-fix: `::b-other` via A's restore-id), focus-request `[::b-default]`; then dismissing B to an empty stack still falls back to `::bg-btn`, guarding the restoration side.

## Verification

- **Static:** full re-read of edited forms; anchored-regex paren oracles with negative controls on every changed/new closer (`pushed?` let-vector, `:popped` clause, new deftest — all exact, controls clean); hand-traced the new test plus **all nine prior trap tests** through the final truth table (nested push/pop, structural nesting, both shared-ID tests, rootless push/pop, capture cancellation) — behavior preserved.
- **Limit:** no shell this session (`run_shell_command`/`monitor` off); I did not run the suite. The 336-test baseline is the orchestrator's. (Time source note: timeapi.io returned transient 502s; succeeded on retry.)

```bash
clojure -M:test -n dao.gui.event.star3-1-policy-test \
  -v dao.gui.event.star3-1-policy-test/simultaneous-modal-swap-initializes-incoming-default-not-outgoing-restore
clojure -M:test -n dao.gui.event.star3-1-policy-test
clojure -M:test -n dao.gui.event.v2-test
```

Merge bar: the previously failing probe/test re-running green.
