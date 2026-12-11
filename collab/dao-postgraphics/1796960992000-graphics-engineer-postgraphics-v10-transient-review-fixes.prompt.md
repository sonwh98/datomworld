# Fix round — transient buffers: Architect review follow-ups

You are the graphics engineer (`docs/agents/roles/graphics-engineer.md`) who implemented the transient buffers on this branch. The Architect reviewed your implementation against its design. The verdict is APPROVED WITH CONDITIONS: no blocker, no major defect, the 13 code criteria met, Dart not yet verified. This round answers that review.

## Where to work

- Worktree: `/Users/sto/workspace/wt-postgraphics-v10-p5`
- Branch: `feat/postgraphics-v10-transient-buffers`, HEAD `3932e691`
- Your six files are uncommitted in the working tree. Add to them.

## Hard constraints

- Do not commit, stage, stash, reset, or otherwise touch git state. Do not edit files outside this worktree.
- Do not add, move or delete anything under `.jolt/`.
- Keep each change to its item. No refactors beyond the NITs you pick. Match the surrounding style and comment density.
- Code in `src/cljc` must stay correct on all four hosts: JVM, CLJS, ClojureDart and Jolt.
- Do not run the Dart lane. A sandboxed run cannot write Flutter's cache, and the orchestrator runs it on another host after the push.
- Do not run the Mac window demos. The orchestrator runs them after merging `master` into this branch.

## Review being addressed

`/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796959281000-architect-postgraphics-v10-transient-buffers-review.glm-5.4.findings.md`. Its full 117-line review is at `/Users/sto/.claude-glm/plans/read-users-sto-workspace-datomworld-coll-polymorphic-sundae.md`. Read both before editing.

## Part 1 — required before commit: two documentation corrections

**Finding 1. The open geometry follow-up is stated too narrowly.**

- Static vertex buffers are still minted per frame wherever the geometry key carries a transform. That is the designed deferral and the code is conformant. But `docs/design/dao.postgraphics.v10.md:139` and `docs/design/dao.postgraphics.wgpu.md:127` name only two of the four cases.
- The four cases, as the Architect lists them:
  - default-mode 2D shapes without `:transform-mode :local` (`wgpu_renderer.cljc` around 1334 to 1336; vertices baked at `path.cljc:1022`);
  - screen-anchor text (`wgpu_renderer.cljc` around 1285 to 1300; baselines baked at `lowering.cljc:1930`);
  - `:screen-aa` images (`wgpu_renderer.cljc:1328`);
  - non-translation clip paths (`wgpu_renderer.cljc:1478`).
- Widen both sentences to cover all four cases.

**Finding 3. Two host-model consequences are missing from the spec**, at `docs/design/dao.postgraphics.v10.md:167`.

- (a) A host with neither completion events nor a blocking drain: `:in-flight-unfenced` clears only at device loss. Once the cap is reached, new content is refused until loss or reset. No adapter in `src/` is in this class today.
- (b) On unfenced hosts every frame binds a transient buffer, so a blocking drain runs every 17 frames even for a static scene. This reaches layout-1 Jolt contexts and libraries without extension bit 1. Layout-2 Jolt requests that bit by default (`wgpu.jolt:87-89`).
- State both as restrictions, and recommend extension bit 1.

## Part 2 — the Architect's follow-up round, done now so the branch lands whole

**Finding 2. A pending entry outlives its dropped submission.**

- `detach-surface` (`wgpu_renderer.cljc` around 549 to 561) drops the pending submission but leaves that frame's `:transient-pending` entry.
- If the acknowledgement never arrives (the ack deadline on a secondary surface, around line 2765), the entry pins the frame's buffers until device loss. On a host with neither capability it holds a cap slot for good.
- Texture pins have no such gap: `pinned-resource-ids` (around 2886 to 2891) counts attached surfaces only.
- Correction: in `detach-surface`, drop the entries of that surface. Add a test.

**Finding 4. `handle-event` now queues effects on routine events.**

- It appends reap destroys, and on unfenced hosts a drain poll, to `:outbound-pending`, and sets `:awaiting-drain`. A driver that folds `handle-event` without flushing drops them.
- `demo/postgraphics_mac.jolt:80-83` is such a driver. By the Architect's reading it still presents, but neither reaps nor drains.
- Correction, in two parts:
  1. State the contract in the `handle-event` docstring: the caller must flush `:outbound-pending` after the call.
  2. Record, in the natural place in the v10 spec, that the `demo:postgraphics-mac` driver folds `handle-event` without flushing and so does not retire transient buffers. Do not change the demo script. The orchestrator chose this: `master`'s `2de17977` edits that script's context handling, and that change arrives here with a merge.

**NITs.** Do the ones that are documentation-only or trivial and local. Skip any that changes a data structure. In the report, say which you did and which you skipped. The Architect's list:

- `:transient-buffers` is keyed by digest vectors while live and by resource id once `:destroying` or `:destroy-failed`.
- `transient-buffer [s usage role data]` puts role second; `buffer` and the key put it first.
- Locals named `transient-ids` shadow the function `transient-ids`.
- The defaults 16 and 4 are repeated in three places.
- Test 8 proves no rollback but not presentation; assert `presented-frame-id` 5 at `retry`.
- §3.2.4 omits that the reap also runs at each submit acknowledgement, and that pending submissions count toward the cap on hosts with neither capability. "Past the cap" is loose; refusal starts at the cap.
- XR detach no longer destroys the arena. One clause in the spec would make that deliberate.

## Verification

Run all of these from the worktree and report real output, not expectations. Put `export PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"` first.

1. `git diff --check`
2. `cljstyle check src/cljc/dao/postgraphics test/dao/postgraphics`
3. `clj -M:kondo --lint src/cljc/dao/postgraphics test/dao/postgraphics`. The baseline is 0 errors.
4. `bb test:sub:clj dao.postgraphics`. The baseline on this branch is 14 namespaces, 335 tests, 0 failures.
5. `bb test:sub:cljs dao.postgraphics`. The baseline is 17 namespaces, 399 tests, 0 failures.
6. Jolt. The dispatch check needs Metal, which your sandbox may not reach. If it fails for that reason, report it and move on; the orchestrator reruns it.
   - First `export JOLT_WGPU_LIBRARY="$PWD/build/native/macos/jolt-wgpu/lib/libjolt_wgpu_layout2.dylib"`.
   - `jolt -Srepro -M:jolt test/dao/postgraphics/wgpu_dispatch_check.jolt`
   - `jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj dao.postgraphics.binary-test dao.postgraphics.path-test dao.postgraphics.font-test dao.postgraphics.raster-test dao.postgraphics.lowering-test dao.postgraphics.terminal-test dao.postgraphics.terminal-async-accounting-test dao.postgraphics.wgpu-renderer-test dao.postgraphics.wgsl-test`. The baseline is 264 tests, 53,514 assertions, 0 failures.

## Report

For each finding and NIT say whether it is done, and if not, why. Name the tests you added. Give the verification table with actual results. End with the exact list of files you changed in this round.
