# R2 Review Prompt: `yang-html-1` — Verify Fixes for All 11 Findings

The engineer has completed R2 fixes for all 11 findings from your R1 review.
Read:
1. `collab/dao-star/1798483367000-engineer-yang-html-1-r2.gemini-4-neon-high.findings.md` (item-by-item R2 mapping)
2. Updated `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`

Independent JVM verification by orchestrator already passed:
`clojure -M:test -n yang.html-test` → 12 tests, 304 assertions, 0 failures, 0 errors; `git diff --check` clean.

## Scope Reminder
Remember that `yang-html-1` (`html-1` gate) is the **pure `.cljc` compiler** (`src/cljc/yang/html.cljc`). It MUST remain 100% pure with zero HTTP/DOM/JS runtime side-effects — browser-edge JS/Datastar runtime consumers (like applying focus after morph or applying scroll offset corrections in the browser) belong to `html-2`, while `html-1` emits the complete, effective, declarative HTML attributes, `inert`, CSS rules, and structured `:signals` for `html-2`.

## Verification Checklist
Verify each of your 11 R1 findings:
1. Dart/ECMA-262 regex compatibility (zero `(?i)` inline flags).
2. Pre-trim URL control char & backslash rejection across `src`, `href`, `poster`.
3. Bijective collision-free typed DOM IDs and action target encoding; explicit `:node-id` required for dispatch bindings.
4. Structural modal stack & active focus scope independent of focusable leaves / `:focus/order`; empty traps; `tab-step` cycle-root / claimed keys / reverse default; `restore-focus-target`.
5. Effective pure HTML focus & interception policy (`inert`, `aria-hidden`, suppressed pointer bindings, declarative focus/scroll signals).
6. Virtual row keys on `<li>`/`<tr>` wrappers, no anonymous dispatch bindings, container child context propagation.
7. Precomputed immutable extent index & `[stable-row-id intra-row-offset]` anchor threading, viewport bounding, estimated heights, numeric anchor assertions.
8. Native trigger lowering & distinct typed observation bindings (focus, input/change, IME composition, scroll).
9. CSS Grid single-cell `:gui/stack` intrinsic sizing, reserved structural declarations, validated scoped native pseudo-class CSS rules.
10. Declarative & slot-keyed `:gui/surface` (no `:html-fn` callback in session data, explicit slot mount precedence, required-only warning).
11. Total-render non-throwing contract (malformed scroll axis, missing surface contributor, extreme finite numbers like `1e30`).

## Output Format
If all 11 findings are resolved with zero remaining `BLOCKER` or `MAJOR` issues, conclude explicitly with **`CONFIRM: CLEAN`**.
Otherwise conclude with **`REQUEST_CHANGES`** and list the exact remaining items with file:line references.
