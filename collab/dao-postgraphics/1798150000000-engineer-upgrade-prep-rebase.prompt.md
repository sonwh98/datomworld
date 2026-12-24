Created-GMT: 2026-12-24 15:45:00 GMT
Coding-Agent: codex

# Task: Re-base feat/wgpu-upgrade-prep onto the post-U7 master

Role: Native Graphics Engineer

## Context
feat/wgpu-upgrade-prep (tip d0aa6ad72, based at 3376b6579) prepared jolt-wgpu for wgpu 31.0.1
while preserving v1 feature words and submission semantics. It was merge-gated on U7. U7 has
now landed (master d40f4baf2 → 7cbe69a54 → 73d3e1ee1 → e67feaf11): the legacy wire, duplicate
shaders and flat lowering are DELETED; lib.rs, replay.rs, surface.rs, Cargo.toml and build.rs
were rewritten. Your branch touches exactly those files.

## Work
Worktree /Users/sto/workspace/datomworld-wgpu-upgrade-prep, branch feat/wgpu-upgrade-prep.
1. git rebase master (or merge master into the branch if rebase loses history context — state your choice).
2. Resolve conflicts preserving BOTH: (a) the upgrade's wgpu 31.0.1 API migrations and v1
   feature-word preservation, and (b) U7's post-retirement architecture (generic object tables,
   batch-only exports, no legacy cfg). Where the upgrade touches deleted legacy code, drop the
   hunk — the legacy path no longer exists.
3. Re-run the native gates: cargo build in native/jolt-wgpu, the batch dispatch gate
   (test/dao/nao/wgpu_batch_check.jolt or its surviving runner), and any probe targets the
   branch's Cargo.toml declares. Quote totals.
4. Commit, push. NO master ops.

## Deliver
Findings -> collab/dao-postgraphics/1798150000000-engineer-upgrade-prep-rebase.findings.md
(conflict list + resolutions + gate outputs). If a gate fails after genuine attempts, STOP and
record (hold-baseline).
