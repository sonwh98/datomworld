Created-GMT: 2026-12-27 19:40:46 GMT
Created-Local: 2026-12-28 02:40:46 +07
Coding-Agent: agy
Session-ID: cfe6349d-9c35-49c1-834b-02773e236312

# Task: Fix All Cross-Family Review Findings on `star3-1`

Role: Frontend & Graphics Engineer (Review Reconciliation)

Implementers:
- Model: gemini-4-neon-high | Assigned: 2026-12-28 02:40:46 +07 | Status: active | Rationale: Fix all 11 findings (5 HIGH, 5 MEDIUM, 1 LOW) reproduced by cross-family Codex reviewer (`01a2b901-42c5-7f23-a22f-ec9c4ee54d65`) in `/Users/sto/workspace/datomworld-star3-1`.

## Findings to Fix

Read the full findings report at `collab/dao-star/1798400169000-reviewer-star3-1-focus-intercept.gpt-6.2-sol.findings.md` and fix ALL 11 findings (5 HIGH, 5 MEDIUM, 1 LOW) cleanly across `src/cljc/dao/gui/event/*`, `src/cljc/dao/postgraphics/geometry.cljc`, `src/cljc/yang/gui.cljc`, and `test/dao/gui/event/star3_1_policy_test.cljc` (do NOT commit, push, or merge):

1. **HIGH (`keyboard.cljc:191`, `policies.cljc:725`):** Pass the event's validated focus target into policy resolution; unfocused packets (`:focus-id nil`) may reach eligible window bindings without evaluating focused or ancestor bindings.
2. **HIGH (`policies.cljc:669`):** Evaluate each `:when-in-window` owner with its full root-to-owner path (interception, eligibility, modal membership) before deduplicating candidates.
3. **HIGH (`pointer.cljc:1026`):** Resolve each captured contact's own origin against current geometry and emit teardown when any participating origin becomes invalid (including secondary contacts that moved away).
4. **HIGH (`policies.cljc:305`):** Require structural membership when a modal root is known; use scope-label membership only for explicitly rootless scopes.
5. **HIGH (`navigation.cljc:49`):** Filter the shared candidate set to the active `:focus/scope` before sorting/scoring for Tab and Shift-Tab (even when no cycle root or trap is active), and test forward/reverse wraparound.
6. **MEDIUM (`policies.cljc:452, 481`):** Reconcile the active trap stack from current structural nesting; on dismissal, use a valid explicit `:focus/restore-id` when supplied, otherwise apply the specified in-scope default/canonical-first fallback.
7. **MEDIUM (`policies.cljc:732`, `keyboard.cljc:221`):** Resolve focused `:focus/consumes-keys` claims *before* `:when-focused` bindings, and choose semantic dispatch after routing (preserving raw keyboard observation separately).
8. **MEDIUM (`yang/gui.cljc:504`, `policies.cljc:585, 608`):** Validate binding shapes at admission and fail safely on malformed presented metadata; distinguish absent actions from explicitly disabled actions (`{:save false}`).
9. **MEDIUM (`pointer.cljc:2423, 2478`):** Preserve path prefixes through scope filtering and foreign gesture-yield correlation so an ordinary scroll container structurally inside a modal remains eligible.
10. **MEDIUM (`geometry.cljc:278`):** Carry `:focus/scope`, `:focus/order`, `:a11y/states`, `:visible?`, `:managed?` in synthesized `:op/meta` path entries through Layer 1 lowering.
11. **LOW (`policies.cljc:163`):** Mark internal helpers `defn-` and internal key-claim table `^:private` per `malleability.md`.

Add regression tests in `test/dao/gui/event/star3_1_policy_test.cljc` covering every one of the 10 functional fixes!

## Verification (Foreground Only)

Run and report exact outputs:
- `clojure -M:test -r '^dao\.gui\.event\..*-test$' -n dao.postgraphics.geometry-test -n yang.gui-test -n yang.gui.world-test`
- `git diff --check` and `git status --short`

Begin your final response with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: agy
Session-ID: cfe6349d-9c35-49c1-834b-02773e236312
```
