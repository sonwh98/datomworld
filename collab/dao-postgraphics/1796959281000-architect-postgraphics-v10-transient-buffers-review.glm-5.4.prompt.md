# Architect review — transient buffers implementation against your design

You are the Architect for the `dao.postgraphics` v10 track (`docs/agents/roles/architect.md`). This is a read-only review round in plan mode: change nothing and run no mutating commands. The design was produced by an earlier Architect session of yours; this session reviews the implementation of it.

## Subject

The uncommitted working-tree diff in this worktree (`/Users/sto/workspace/wt-postgraphics-v10-p5`, branch `feat/postgraphics-v10-transient-buffers`, HEAD `3932e691`). Six files, +454/−66:

- `src/cljc/dao/postgraphics/wgpu_renderer.cljc`
- `src/cljc/dao/postgraphics/mock_wgpu.cljc`
- `src/cljc/dao/postgraphics/terminal.cljc`
- `test/dao/postgraphics/wgpu_renderer_test.cljc`
- `docs/design/dao.postgraphics.v10.md`
- `docs/design/dao.postgraphics.wgpu.md`

See it with `git diff --stat` and `git diff -- <path>`.

## Contract

Your design: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796955865750-architect-postgraphics-v10-arena-buffer-retirement-design.glm-5.4.findings.md`. It carries 14 acceptance criteria and 8 spec amendments. In summary:

- a digest-keyed, write-once cache bounded by frames (`:transient-grace-frames`, default 4);
- pins checked against pending and un-retired submissions;
- three buffer classes: uniform arena, lighting arena, instance chunk storage;
- the XR uniform ring replaced;
- the `:draw3d/mesh` geometry key excludes `:model-m`;
- in-flight cap `:transient-inflight-frames` 16, with three host-model behaviours (fenced: nothing; unfenced: blocking drain; neither: reject `:wgpu/resource-budget-exceeded` with `:budget :transient-buffers`).

## Author and the author's report

Implemented by codex gpt-6.2-sol, cross-family to you. Its report has a per-criterion table with file:line links: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796957487317-graphics-engineer-postgraphics-v10-transient-buffers.gpt-6.2-sol.findings.md`.

## Verification already run

The orchestrator reran these independently of the author. The numbers are identical to the author's.

| Lane | Result |
|---|---|
| `bb test:sub:clj dao.postgraphics` | 14 namespaces, 335 tests, 0 failures, 0 errors |
| `bb test:sub:cljs dao.postgraphics` | 17 namespaces, 399 tests, 0 failures |
| `jolt` on `test/dao/postgraphics/wgpu_dispatch_check.jolt` | passed with Metal access |
| Jolt runner, 9 namespaces | 264 tests, 53,514 assertions, 0 failures, 0 errors |
| kondo / cljstyle | 0 errors / clean |
| `tools/jolt-wgpu-build.sh probe --layout-2` | passes: 21 Rust tests, all W0A checks and PHASE5 readbacks within 2/255 |

The last row exercises the unchanged native crate: the diff touches no native code. Not run on this diff: Linux, Windows and Dart, because the branch is not pushed.

You do not need to rerun suites. Rely on these, or spot-check what you doubt.

## What I need

1. **Acceptance table.** Each of the 14 criteria marked MET, NOT MET or NOT VERIFIABLE, with file:line evidence.
2. **Spec amendments.** Each of the 8 marked present and accurate in the docs (file:line), or not.
3. **Findings** as BLOCKER / MAJOR / MINOR / NIT, each with file:line, evidence and correction. The orchestrator's list of things to check, which is not exhaustive:
   - the pin set against delayed submit acknowledgements and un-retired submissions;
   - reap and drain ordering under the three host models;
   - failure paths: a failed destroy stays charged, an upload error drops the entry, device loss clears the ledger without destroy effects, and a late acknowledgement from an old epoch is ignored;
   - whether any path can write a transient buffer twice, or destroy one while it is in flight;
   - whether any static buffer is still minted per frame, since retirement is the goal;
   - XR multiview eye matrices;
   - whether `:bytes` is used consistently.
4. **Verdict:** APPROVED, APPROVED WITH CONDITIONS or CHANGES REQUESTED, and the exact commit scope you would sign (all six files, or fewer).

Keep it under 120 lines. Write your notes to your plans directory as usual.
