Created-GMT: 2026-12-15 22:35:00 GMT
Created-Local: 2026-12-16 05:35:00 +07 (Indochina Time)
Coding-Agent: deepseek
Session-ID: pending (provider-generated; ZCode reviewer-deep subagent)
# Task: Review probe-tolerance fix (one-block test change)
Role: Adversarial Code Reviewer and Security Auditor
Implementers:
- Model: deepseek-v4-pro | Assigned: 2026-12-16 05:35:00 +07 | Status: active | Rationale: independent (non-GPT, non-orchestrator) confirmation of a gate-modifying test change before it rides the master push

## Scope
Branch `fix/jolt-headless-probe-tolerance` @ `90caa3b1` (base `81c9a588`), single file `native/jolt-wgpu/probes/headless_readback.rs`: replaces exact-color `assert_eq!(pixel(71,8,8), [0,128,255,255])` (added by `d255ceb9`, Metal-proven only) with the file's own ±1/255 `abs_diff` loop idiom.

Evidence trail: shiva RTX 4070/Vulkan fails identically on origin/master (`[0,127,255,255]`, `~/ci/logs/p1-master-cargo.log`), pre-existing and host-dependent; the P1 branch does not touch this probe (`native/` diff = pure additions).

## Mandate
1. Verify the new assertion still proves the depth-poisoning semantics it guards (read the surrounding block: which resource/view is checked, what the poisoning guarantees were meant to show) — a tolerance that vacuously passes is P1.
2. Verify consistency with the file's tolerance idiom and the design budget (this probe's own ±1 sites :952/:1049 and the 2/255 SDR tolerance referenced at :1775; v11 §9 three-workload row `:536` error budget).
3. Check no other exact-color asserts in this file are host-fragile in the same way and were silently skipped (grep for `assert_eq!(pixel` — list sites, note which passed on the shiva run at `~/ci/logs/p1-gates/cargo.log`; any others that should get the same treatment is a P2/P3 finding, not a blocker for this diff).
4. Local Mac run: the tolerance only widens — Metal exact value still satisfies ≤1. Confirm no behavior claim is weakened beyond ±1.
Do not edit; no cargo builds needed (orchestrator's shiva verification runs in parallel).

Report to `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1797365700000-reviewer-probe-tolerance.deepseek-v4-pro.findings.md` with Completed-GMT/Completed-Local header, ending READY/NOT READY for the fix to ride the master push alongside P1.
