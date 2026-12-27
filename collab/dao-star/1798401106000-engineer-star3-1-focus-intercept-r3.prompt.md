Created-GMT: 2026-12-27 19:51:46 GMT
Created-Local: 2026-12-28 02:51:46 +07
Coding-Agent: qwen
Session-ID: 2a354f64-e1b0-41b2-a5fd-e898787992a1

# Task: Fix Final 3 Review Findings on `star3-1` (`navigation.cljc`, `policies.cljc`, `yang/gui.cljc`)

Role: Frontend & Graphics Engineer (Review Reconciliation)

Implementers:
- Status-Event: 2026-12-28 02:51:46 +07 | Model: gemini-4-neon-high | Status: reassigned | Rationale: AGY quota exhausted (429); reassigned final 3 narrow R2 fixes to Qwen (`qwen4-max`, independent family from Codex reviewer `gpt-6.2-sol`).
- Model: qwen4-max | Assigned: 2026-12-28 02:51:46 +07 | Status: active | Rationale: Fix the final 3 remaining findings (1 High, 2 Medium) in `/Users/sto/workspace/datomworld-star3-1`.

## Remaining 3 Findings to Fix (Do NOT commit, push, or merge)

Read `collab/dao-star/1798400961000-reviewer-star3-1-focus-intercept-r2.gpt-6.2-sol.findings.md` and fix ONLY these 3 items + add regression tests in `test/dao/gui/event/star3_1_policy_test.cljc`:

1. **HIGH (`src/cljc/dao/gui/event/navigation.cljc:44`) — R1 #5:**
   - Tab currently resolves the current node's scope only while that node remains traversal-eligible. When focus is still on `:a` after `:a` became disabled between frames, Tab escapes to `:b` in another scope while `:c` remains eligible in `:a`'s scope.
   - **Fix:** Resolve the active scope independently of candidate eligibility (from the focused node's metadata / focus state), then restrict traversal candidates to that active scope. Add a regression test for a focused node becoming disabled between frames.
2. **MEDIUM (`src/cljc/dao/gui/event/policies.cljc:504`) — R1 #6:**
   - Reconciliation currently appends command traps after geometry traps. When an inner geometry trap appears structurally under a command-pushed outer trap, the stack becomes `[:inner :outer]` and the outer trap stays active instead of the innermost trap.
   - **Fix:** Reconcile rooted command traps and geometry traps together by structural nesting order so the innermost trap is always on top/active when it appears. Add a regression test for command-pushed outer trap + inner geometry trap.
3. **MEDIUM (`src/cljc/yang/gui.cljc:501`, `src/cljc/dao/gui/event/policies.cljc:693`) — R1 #8:**
   - ActionMap admission still accepts `{:save {:action/id 42}}` (numeric ID) and the reducer accepts non-boolean `:enabled?` from presented metadata.
   - **Fix:** Validate action definitions consistently at both compiler admission (`yang/gui.cljc`) and reducer lookup (`policies.cljc`): require valid `:action/id` (keyword or non-empty string, matching existing contract — reject numbers/nil/invalid types) and strict boolean `:enabled?` (when present) before claiming the keystroke. Add regression tests for `{:save {:action/id 42}}` and non-boolean `:enabled?`.

Keep all 8 already-verified fixes untouched. Output the required `Completed-GMT` / `Completed-Local` / `Coding-Agent` / `Session-ID` header and summarize your exact file:line edits.
