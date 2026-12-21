Created-GMT: 2026-12-22 07:35:00 GMT
Coding-Agent: codex
Session-ID: pending (fresh codex round — owner-directed heavy quota burn before the weekly reset expires)

# Task: §6.5 wgpu upgrade PREP — build the 29.0.4 → 30/31 upgrade branch (build only; MERGE GATED on post-U7)

Role: Graphics Systems Engineer (same lane as the kraken parity + closeout-prep rounds; you hold the wgpu checkout-verification context from /tmp/wgpu-check findings in 1797730000000).

## Authorization scope
The §6.5 roadmap (architect disposition 1797725200000) makes the wgpu upgrade a POST-U7 item. This round is PREP exactly like the closeout-prep round: build everything on a branch, MERGE IS GATED. DO NOT touch master, DO NOT change any pin on master, DO NOT merge.

## Work
1. Worktree /Users/sto/workspace/datomworld-wgpu-upgrade-prep, branch feat/wgpu-upgrade-prep off origin/master tip. NO master ops.
2. Apply the checkout-verified migration table (your own 1797730000000 findings): bump the wgpu dependency to the upgrade target you verify compiles (30.0.x or 31 — state which and why per the #9551/#9624 findings), then work through the migration list: `Queue::submit` → `Option<SubmissionIndex>`, `@interpolate(flat)` audit, Features split, `queue.present(frame)` removal, STRICT_WEBGPU_COMPLIANCE, #9351's `Some(...)` layout slots at execute.rs:1803-1807, Metal defaults #9922/#10649, the #9819 macOS dynamic-loading correction.
3. Fix ALL compile breakage in native/jolt-wgpu; run the crate's test suite on this host (darkstar, Metal) as far as it goes; record what needs shiva/kraken lanes (do not run those hosts yourself).
4. The retired v10 paths in the deletion manifest (tools/u7-retirement-manifest.json) may reference wgpu APIs — if the upgrade breaks files U7 would delete anyway, prefer leaving them broken with a // U7-deleted marker over porting them; list each such file.
5. Deliver a migration report: every §6.5 row confirmed/corrected at the code level, the compile/test status, the U7-deleted-marker list, and the explicit statement that merge is gated on post-U7 with the pin unchanged on master.

## Deliver
Commit(s) on feat/wgpu-upgrade-prep; push; findings -> collab/dao-postgraphics/1797736600000-engineer-wgpu-upgrade-prep.gpt-6.2-sol.findings.md (header Completed-GMT/Local, Coding-Agent: codex, Model: gpt-6.2-sol). Constraints restated: PREP ONLY, no pin change on master, no merge, no shiva/kraken ops.
