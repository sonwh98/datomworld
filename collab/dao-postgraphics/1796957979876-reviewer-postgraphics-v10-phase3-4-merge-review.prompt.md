Created-GMT: 2026-12-11 02:59:39 GMT
Created-Local: 2026-12-11 09:59:39 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: Independent engineer review of `dao.postgraphics` v10 Phases 3 and 4 before merge to master
Role: Reviewer (adversarial correctness review; you are a different model family from the implementers, gemini-4-pro and agy pro)
Implementers:
- Model: gemini-4-pro (Phase 3), agy pro (Phase 4) with a codex gpt-6.2-sol fix round | commits `f244bfb0` and `f5941e47`

## What to review (read-only)
Worktree `/Users/sto/workspace/wt-postgraphics-v10-p4`, on `feat/postgraphics-v10-phase4` at `f5941e47` (clean).
The change is `git diff 807bbf6f f5941e47` (34 files, about 6,038 insertions and 895 deletions):
- Phase 3 (`807bbf6f..f244bfb0`): §4 of `docs/design/dao.postgraphics.v10.md`: stroke and fill grammar (`path.cljc`), indexed `:draw/mesh-2d` and quantized 48-byte GPU instancing, and sequence-planned stencil clipping.
- Phase 4 (`f244bfb0..f5941e47`): §5: pluggable Unicode MSDF typography, halos and transformed text (`font.cljc`, `ui.wgsl`, `web/wgsl.cljs`), plus the remediation round (per-atlas validation memo, layout-1 and Canvas2D/Flutter refusals for custom atlases, the WebGPU whole-frame predicate, quantization, the `:font-atlas` cache key).

The Lead System Architect (glm-5.4) reviewed each phase in several rounds and approved both with a Dart-lane condition that was cleared. Do not re-litigate items it closed. Your job is the independent second-family check for merge readiness.

## Focus
1. Path tessellation: joins, caps, miter limit, dashes (odd-length doubling, zero entries, negative offset, closed seams), termination on tiny periods, `evenodd` propagation.
2. `:draw/mesh-2d`: index bounds, the Uint16/Uint32 threshold, the 2-byte pad on odd Uint16 index counts.
3. Instancing: UNORM8 quantization, exact 48-byte layouts, chunk size and alignment, per-chunk headers.
4. Stencil clipping: push, draw, pop protocol; the stencil-zero invariant at pass exit; attachment promotion to `Depth24PlusStencil8`; pipeline cache keys.
5. Atlas snapshot validation, the `:path` label rules, and the geometry cache key (every baked input present in both modes).
6. Halo math: composed per-glyph affine, perpendicular edge scales, the floored quantization, contiguous-run partitioning, the `fs_glyph` alpha and msdf branches.
7. The memoized atlas validation: can a malformed atlas slip through? Are the refusals (`:custom-font-atlas`, `:gpu-font-atlas`, layout-1) atomic, with zero effects?
8. Mock parity and tri-host portability of the `.cljc` changes (JVM, CLJS, CLJD, Jolt).
9. Tests: do they assert the spec's requirements, or only their own implementation?

## Verification already run (do not re-run suites)
At `f5941e47`: JVM 318 tests, CLJS 380 tests, Jolt 194 tests (52,117 assertions), Metal readbacks (30 layout-2, 16 Phase 3, 11 Phase 4 cases), Dart 329 tests, all 0 failures. At `3932e691` (a superset): JVM 322, CLJS 386, Jolt 198, Dart 334, native 67 of 67 on Metal, Linux software Vulkan and Windows software D3D12, all 0 failures.

## Constraints
- Read-only. Do not modify files and do not run git write commands.

## Required output
Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

1. Verdict: `MERGE-READY` or `CHANGES REQUESTED`.
2. Findings in the format `severity | file:line | evidence | correction` with severity `BLOCKER`, `MAJOR`, `MINOR` or `NIT`, or `None`. A BLOCKER or MAJOR is something that would produce wrong pixels, wrong wire bytes, a crash, or a false capability claim in a supported configuration.
3. Two or three sentences on what you checked and how.
