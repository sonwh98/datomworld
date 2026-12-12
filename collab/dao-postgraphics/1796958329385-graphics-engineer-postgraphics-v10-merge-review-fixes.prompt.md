Created-GMT: 2026-12-11 03:05:29 GMT
Created-Local: 2026-12-11 10:05:29 +0700
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: Resolve the independent merge review of `dao.postgraphics` v10 Phases 3–4
Role: Graphics Engineer (fixer)
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-11 10:05:29 +0700 | Status: active | Rationale: owner directs codex use; the reviewer who found these is gpt-6.2-astra, and a different family will confirm the fixes

## Context
Before Phases 3 and 4 merge to `master`, an independent engineer review (codex gpt-6.2-astra) returned `CHANGES REQUESTED` with six MAJORs. The Architect had already approved both phases; the owner has made the merge conditional on both sign-offs, so these must be fixed and confirmed first.

Authoritative findings: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796957979876-reviewer-postgraphics-v10-phase3-4-merge-review.gpt-6.2-astra.findings.md`. Read it in full.

## Where to work
Worktree `/Users/sto/workspace/wt-postgraphics-v10-mergefix`, branch `fix/postgraphics-v10-merge-review`, based on `3932e691` (`feat/postgraphics-v10-phase5`). Dependencies, npm modules and the Jolt native wrappers are present and `mise` is trusted. Leave your edits uncommitted. Do not stage, commit, or touch `.jolt/cpcache/`. Do not touch other worktrees or `master`.

## What to fix
Resolve findings 1, 2, 4, 5 and 6 as the review recommends, each with the tests it names:
1. `src/cljs/dao/postgraphics/web/gpu/draw.cljs`: the mesh, line and post encoders drop the dispatched stencil mode and never set the stencil reference, so clipped draws paint outside the clip. Preserve the stencil mode in every encoder's pipeline plan, set the active reference on the draw, and add tests for a clipped triangle, a clipped line and a clipped fullscreen post draw, sampling inside and outside the clip.
2. `src/cljs/dao/postgraphics/web/gpu.cljs`: a clipped XR eye pass infers a stencil format when the provider omits `:depth-format`, while the built-in presenter (`web/xr.cljs`) creates a depth-only layer. Propagate the actual eye attachment format. Either allocate a stencil-capable layer when advertising stencil-clip support, or reject during preflight with zero effects. Add a test for the built-in presenter's attachment contract.
4. `src/cljc/dao/postgraphics/validation.cljc`: `check-font-atlas!` does not validate `:atlas/ascent`. Validate a supplied ascent as a finite number before normalization. Cover a non-numeric value and NaN.
5. `src/cljs/dao/postgraphics/web/canvas.cljs`: Canvas2D scales dash lengths and offset by the model's X scale only, so screen-space strokes dash wrongly under non-uniform scale. For screen-space strokes, transform the path before applying dash lengths, offset and width in screen pixels. Test horizontal and vertical segments under the same non-uniform transform.
6. `src/cljc/dao/postgraphics/path.cljc`: dash offset normalization (`offset - total * floor(offset / total)`) loses the phase for large offsets through cancellation on CLJS and through the `long` narrowing in `mfloor` on the JVM. Use a floating-point remainder followed by negative-remainder normalization. Assert the first visible interval for large positive and large negative offsets on each host.

## On hold (do not change in this round)
Finding 3 (the atlas validation memo in `lowering.cljc` keyed on `[id generation]`). The Architect accepted that memo earlier as consistent with the atlas immutability contract, and it conflicts with this review. The Architect will rule; leave the memo's semantics as they are.

## Constraints
- No new effect kinds and no new host API. Keep the changes limited to the five findings and their tests.
- Tri-host `.cljc` rules: `:cljd` first in reader conditionals, no `case` on sets, nothing that depends on double boxing.
- If a fix changes behaviour the spec describes, update `docs/design/dao.postgraphics.v10.md` minimally where it describes that behaviour (for example the dash offset rule and the Canvas2D screen-space stroke rule).
- Run `cljstyle fix` on files you edit.

## Verification you must run
- `git diff --check`; `cljstyle check` on the postgraphics source and test dirs; `clj -M:kondo --lint` with no new errors.
- `bb test:sub:clj dao.postgraphics`: 0 failures.
- `bb test:sub:cljs dao.postgraphics`: 0 failures.
- Jolt with `JOLT_WGPU_LIBRARY=$PWD/build/native/macos/jolt-wgpu/lib/libjolt_wgpu_layout2.dylib` (build it first with `bash ./tools/jolt-wgpu-build.sh build --layout-2` if that file is absent): `jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj` over `dao.postgraphics.binary-test dao.postgraphics.path-test dao.postgraphics.font-test dao.postgraphics.raster-test dao.postgraphics.lowering-test dao.postgraphics.terminal-test dao.postgraphics.terminal-async-accounting-test dao.postgraphics.wgpu-renderer-test dao.postgraphics.wgsl-test`: 0 failures.
- Put `$HOME/.local/share/mise/shims` and `/opt/homebrew/bin` on PATH first.
- Dart is not run locally.

## Required output
Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

1. Findings 1, 2, 4, 5, 6: fixed or skipped with the reason; file:line of each change; the tests added.
2. Spec text changed, if any.
3. Verification commands with exact counts.
4. Anything you could not resolve as specified, with the reason.
