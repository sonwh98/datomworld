Created-GMT: 2026-11-27 16:38:31 GMT
Created-Local: 2026-11-27 23:38:31 +07
Coding-Agent: codex
Session-ID: 01a21dbd-03cc-7ef3-afd0-094e138eb211 (resume of round 1)
# Task: dao.postgraphics.wgpu design feasibility review — round 2 (deepen)

Role: Lead System Architect

Implementers:
- Status-Event: 2026-11-27 23:05 +07 | Model: gpt-6.1-sol | Status: completed | Rationale: round 1 verdict "feasible with corrections"; findings promoted to 1795795157000-architect-postgraphics-wgpu-feasibility.gpt-6.1-sol.findings.md
- Model: gpt-6.1-sol | Assigned: 2026-11-27 23:38 +07 | Status: active | Rationale: owner asked for a second review round; resuming your conversation to deepen and verify your round-1 findings

This is round 2 of a read-only feasibility review of `docs/design/dao.postgraphics.wgpu.md`
(the document is UNCHANGED since round 1 — no amendments have been made). Do not edit files.

Your round-1 review found 8 High and 5 Medium findings. For this round:
1. **Deepen the High findings**: for each, pin the exact design paragraph that must change and
   sketch the minimal correction (not a full redesign) — e.g. what the ordered-pass-segment
   representation looks like for the cyclic parent/child case, what versioned texture/view
   descriptors must carry, what the pending-submission terminal transition must state.
2. **Hunt for what you missed**: areas round 1 did not cover — e.g. frame pacing/back-pressure
   between SDL ticks and submit_frame, resource ID exhaustion/lifetime vs the target pool,
   `dao.gui.event` integration, error-event ordering vs in-flight frames, WGSL round-trip of
   v1 color blending rules (§ blend semantics) on non-sRGB swapchains, anything in the W0–W5
   sequencing that still hides a blocker.
3. **Recheck one round-1 claim adversarially**: your assertion that the six WGSL pipelines
   "do not exist in reusable form" — verify against `src/cljs/dao/postgraphics/web/` once more
   and state precisely which parts ARE reusable verbatim (vertex layouts, uniform blocks,
   blending state) vs which are not.

Read first (same as round 1):
- docs/design/dao.postgraphics.wgpu.md, docs/design/datom.world.md,
  docs/design/datom.world.abi.md, docs/design/dao.stream.host-boundary.md,
  docs/design/dao.postgraphics.md, docs/design/dao.postgraphics.v4.md,
  docs/design/yin.repl-jolt-implementation.md, and the src/cljc + src/cljs + src/jolt code you
  probed in round 1.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then report: severity | file:line | invariant/evidence | recommended correction, for any new
findings; the minimal-correction sketches for the round-1 High findings; the recheck result;
and whether the overall round-1 verdict (feasible with corrections) still stands.
