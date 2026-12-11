Created-GMT: 2026-12-11 02:59:39 GMT
Created-Local: 2026-12-11 09:59:39 +07
Coding-Agent: agy
Session-ID: pending (provider-generated conversation_id)
# Task: Independent engineer review of `dao.postgraphics` v10 Phase 5 before merge to master
Role: Reviewer (adversarial correctness review; you are a different model family from the implementer, codex gpt-6.2-sol)
Implementers:
- Model: gpt-6.2-sol (codex) for the implementation and its fix round; two small follow-ups by the orchestrator | Phase 5 commit `3932e691`

## What to review (read-only)
Worktree `/Users/sto/workspace/wt-postgraphics-v10-p5-review`, detached at `3932e691`.
The change is `git diff f5941e47 3932e691` (33 files, about 875 insertions and 255 deletions). It implements §6 of `docs/design/dao.postgraphics.v10.md` (read it at this commit): general `:draw3d/mesh` with unlit (builtin kind 3), lit (kind 2) and shadowed (kind 22) materials, mixed 2D/3D rendering, mock storage-limit checks, and cross-host refusals.

The Lead System Architect (glm-5.4) has already reviewed this work in two rounds and confirmed the fixes for its two MAJORs. Do not re-litigate items it closed. Your job is the independent second-family check for merge readiness.

## Focus
1. Lighting sign and colour handling agree across the CPU raster (`raster.cljc`), native `mesh.wgsl`, WebGPU `web/wgsl.cljs` and Flutter, and match the ratified convention in v10 §6.
2. Shadow depth space in `cascades.wgsl` matches what casters write in `mesh_unlit.wgsl`; cascade index clamping past the last split.
3. `context.rs` builtin scoping: builtin kind 3 has no group-2 layout element; module-derived layouts for custom WGSL.
4. Lighting arena: `max_lights`, offset alignment, the zero-light dummy binding, digest keys.
5. Rejections are explicit and atomic: `:shadowed-mesh-requires-untextured-unlit`, `:mesh-light-limit-exceeded`, `:mesh-albedo-requires-color-texture`; WebGPU, Canvas2D and Flutter capability maps match what their code does.
6. Mock (`mock_wgpu.cljc`) parity for the storage checks.
7. The demo encoder `src/cljc/datomworld/demo/earth_moon_mac.cljc` and `probes/win32_demo.rs`.
8. Spec text at this commit matches the code (§6, §7 Phase 5 row).
9. Tri-host portability of the `.cljc` changes (JVM, CLJS, CLJD, Jolt): no `case` on sets, reader conditionals, negative-dividend `mod`.
10. Tests: do the named tests assert what §7 requires, or only their own implementation?

## Already known and recorded (do not report again)
SSAO in `post.wgsl` rebuilding positions from remapped depth; the missing behind-the-camera guard in `cascades.wgsl`; arena buffers never retired (a fix is in progress on another branch); WebGPU shadowed meshes refused pending an owner decision; `:mesh-2d` missing from the §2.5 flag list; stale shader comments.

## Verification already run at this commit (do not re-run suites)
JVM 14 namespaces 322 tests 0 failures; CLJS 17 namespaces 386 tests 0 failures; Jolt 7 namespaces 198 tests 52,138 assertions 0 failures plus the dispatch check; Metal 14 Phase 5 readback cases within 2/255 and 67 of 67 native tests; Linux (Mesa software Vulkan) and Windows (D3D12 software rasterizer) 67 of 67 in both native profiles; Dart 17 namespaces 334 tests 0 failures.

## Constraints
- Read-only. Do not modify files and do not run git write commands. You may run `git diff`, `git show`, grep and read files.

## Required output
Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

1. Verdict: `MERGE-READY` or `CHANGES REQUESTED`.
2. Findings in the format `severity | file:line | evidence | correction` with severity `BLOCKER`, `MAJOR`, `MINOR` or `NIT`, or `None`. A BLOCKER or MAJOR is something that would produce wrong pixels, wrong wire bytes, a crash, or a false capability claim in a supported configuration.
3. Two or three sentences on what you checked and how.
