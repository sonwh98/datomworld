# Fix round 5 — findings from the finder's closure pass

You are the graphics engineer (`docs/agents/roles/graphics-engineer.md`) who did rounds 1 to 4 on this branch. An independent reviewer confirmed that its six original findings are closed, and raised three MAJORs and one MINOR of its own. This round fixes them. Keep it small.

## Where to work

- Worktree: `/Users/sto/workspace/wt-postgraphics-v10-mergefix`
- Branch: `fix/postgraphics-v10-merge-review`, HEAD `4148cad9`. Rounds 3 and 4 are uncommitted on top of it. Add to them; do not redo anything.

## Hard constraints

- Do not commit, stage, stash, reset, or otherwise touch git state. Do not edit files outside this worktree.
- Do not add, move or delete anything under `.jolt/`.
- `native/` must stay byte-identical to `3746f1b0`.
- Do not change `assets/shaders/simple_mesh.shaderbundle` or `bin/compile-shaders.sh`.
- Keep each change to its item. No refactors. Match the surrounding style and comment density.
- Code in `src/cljc` must stay correct on all four hosts: JVM, CLJS, ClojureDart and Jolt.
- Do not move the `:stencil-clip-post` check in `frame-supported?`.
- Do not run the Dart lane or any Flutter or Chrome command that opens a window. The orchestrator runs Dart.

## Review being addressed

`/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796980200000-reviewer-postgraphics-v10-finder-closure.gpt-6.2-astra.findings.md`, section "New findings".

## Item 1 — MAJOR: a dash pattern whose period overflows passes validation and throws mid-paint

`check-dash-pattern!` in `src/cljc/dao/postgraphics/validation.cljc` (around lines 91 to 108) accepts `[1.0e308 1.0e308]`. Both entries are finite and the sum is infinite, so the minimum-period check passes. On Canvas2D the stroke later calls `path/dash-phase` (`src/cljs/dao/postgraphics/web/canvas.cljs`, around line 227), which since round 4 rejects a non-finite period. That throws inside `paint`, after the frame image was blitted and before the matching context restore. Round 4 introduced the throw.

Required: in `check-dash-pattern!`, reject a pattern whose effective period is not finite, for both the even and the odd (doubled) case, with a rejection message in the same style as the others. Then check every caller of `dash-phase`: each must be reachable only after `check-dash-pattern!` accepted the pattern, or tolerate the rejection. Report what you found for each caller. Test the validation on every host.

## Item 2 — MAJOR: Canvas2D paints one image for zero instances

A 2D draw with `:instances []` is a valid no-op. WebGPU elides it (`src/cljs/dao/postgraphics/web/gpu/draw.cljs`, around line 53) and `wgpu_renderer_test.cljc` pins it as a no-op. Canvas2D passes it through: `paint-2d-draw!` in `web/canvas.cljs` rejects only a non-empty `:instances`, then the image branch paints the resource once.

Required: in `paint-2d-draw!`, elide the whole draw when the op carries `:instances` and it is empty, exactly as the WebGPU path does. Keep the existing rejection of a non-empty `:instances`. Test with a draw that would be visible, in the existing command-level style and with pixels inside the existing Chrome pixel test.

## Item 3 — MAJOR: a near-singular stencil clip can expose pixels on Canvas2D

`apply-clips!` in `web/canvas.cljs` (around line 160) traces every stencil clip, whatever its matrix. For the same clip matrix the WebGPU path emits no stencil vertices (`web/gpu/draw.cljs`, around line 204), so the draw is masked out entirely. Example: an oriented clip rectangle `4.0e13` wide under an X scale of `1.0e-13` still covers four screen pixels on Canvas2D. Screen-space text has no glyph model matrix, so the round-4 guard in `paint-text!` does not elide it.

Required: when a stencil clip's `:model-m` is near-singular by the shared predicate `math/singular-2d-transform?`, make the Canvas2D clip empty, so nothing in that draw paints. Test with a visible draw whose own transform is not singular, in the existing command-level style and with pixels inside the existing Chrome pixel test.

## Item 4 — MINOR: the XR preflight accepts an eye target without a color view

`eye-attachments!` in `src/cljs/dao/postgraphics/web/gpu.cljs` (around lines 150 to 166) checks that the eye target and its `:depth-view` exist, but not `:view`. A provider that supplies a depth view and no color view opens a pass with zero color attachments.

Required: reject a missing `:view` for an eye target during the preflight, before any encoder is created, with a rejection in the same style as the two beside it. Extend `unclipped-xr-eye-defaults-to-depth24plus` to assert it.

## Verification

Run all of these from the worktree and report real output, not expectations. Put `export PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"` first.

1. `git diff --check`
2. `git diff --quiet -- native/; echo $?` — must print `0`.
3. `git diff --quiet 4148cad9 -- assets/shaders/simple_mesh.shaderbundle; echo $?` — must print `0`.
4. `cljstyle check src/cljc/dao/postgraphics src/cljs/dao/postgraphics test/dao/postgraphics`
5. `clj -M:kondo --lint src/cljc/dao/postgraphics src/cljs/dao/postgraphics test/dao/postgraphics`. The baseline is 0 errors and 4 warnings.
6. `bb test:sub:clj dao.postgraphics`. The baseline after round 4 is 14 namespaces, 329 tests, 0 failures.
7. `bb test:sub:cljs dao.postgraphics`. The baseline is 17 namespaces, 399 tests, 0 failures.
8. Jolt. If the dispatch check cannot reach Metal in your sandbox, report that and move on.
   - First `export JOLT_WGPU_LIBRARY="$PWD/build/native/macos/jolt-wgpu/lib/libjolt_wgpu_layout2.dylib"`.
   - `jolt -Srepro -M:jolt test/dao/postgraphics/wgpu_dispatch_check.jolt`
   - `jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj dao.postgraphics.binary-test dao.postgraphics.path-test dao.postgraphics.font-test dao.postgraphics.raster-test dao.postgraphics.lowering-test dao.postgraphics.terminal-test dao.postgraphics.terminal-async-accounting-test dao.postgraphics.wgpu-renderer-test dao.postgraphics.wgsl-test`. The baseline after round 4 is 258 tests, 52,561 assertions, 0 failures.
9. Headless Chrome on the two browser test namespaces, as you did in round 4. The baseline is 48 tests, 296 assertions, all passed.

## Report

For each item say whether it is done, and if not, why. Name the tests you added. Give the caller list for Item 1. Give the verification table with actual results and the output of steps 2 and 3. End with the list of files you changed in this round.
