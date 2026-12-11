# Fix round 4 — small items from the confirmation review of round 3

You are the graphics engineer (`docs/agents/roles/graphics-engineer.md`) who did rounds 1 to 3 on this branch. A cross-family engineer confirmed round 3: all six items RESOLVED, verdict APPROVED on the code. It added one MINOR and four NITs on the round-3 delta. This round fixes them so none needs a deferral. Keep it small.

## Where to work

- Worktree: `/Users/sto/workspace/wt-postgraphics-v10-mergefix`
- Branch: `fix/postgraphics-v10-merge-review`, HEAD `4148cad9`. The round-3 delta is uncommitted on top of it. Add to it; do not redo round 3.

## Hard constraints

- Do not commit, stage, stash, reset, or otherwise touch git state. Do not edit files outside this worktree.
- Do not add, move or delete anything under `.jolt/`.
- `native/` must stay byte-identical to `3746f1b0`.
- Do not change `assets/shaders/simple_mesh.shaderbundle`.
- Keep each change to its item. No refactors. Match the surrounding style and comment density.
- Code in `src/cljc` must stay correct on all four hosts: JVM, CLJS, ClojureDart and Jolt.
- Do not run the Dart lane or any Flutter or Chrome command that opens a window. The orchestrator runs Dart.

## Review being addressed

`/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796963281000-reviewer-postgraphics-v10-round3-confirm.gemini-4-neon-xhigh.findings.md`, section 3.

## Item 1 — MINOR: `CHECK_BUNDLE=1` overwrites the stamp instead of checking it

In `bin/compile-shaders.sh` (around lines 46 to 61): when the compiled candidate differs from the committed bundle and `CHECK_BUNDLE=1`, the script exits 1 without replacing the bundle. But the last `mv` runs unconditionally, so a check-mode run silently overwrites the committed `.sha256`.

Required: in check mode, write nothing. Compare the freshly generated stamp with the committed `assets/shaders/simple_mesh.shaderbundle.sha256` and exit 1 on a mismatch, naming the differing entries. Leave the bundle and the stamp as they are. Outside check mode, keep today's behaviour.

## Item 2 — NIT: the public `dash-phase` does not validate its pattern length

`dash-phase` in `src/cljc/dao/postgraphics/path.cljc` (around lines 652 to 659) rejects a non-finite offset but not a bad `total`. A direct caller with `total <= 0` loops in `dash-remainder`, and `(path/dash-phase Long/MAX_VALUE 3)` throws on `(+ d d)`.

Required: require `total` to be finite and positive, with a rejection in the same style as the offset check, and coerce both arguments to `double`. Test on every host.

## Item 3 — NIT: a private duplicate of `singular-2d-transform?` remains

`src/cljc/dao/postgraphics/wgpu_renderer.cljc` around line 1189 still has a private `singular-2d-transform?`, with callers around lines 1418 and 1554. Round 3 made the predicate public in `math.cljc`.

Required: delete the private copy and call `math/singular-2d-transform?` at both sites. No other change.

## Item 4 — NIT: Canvas2D elides near-singular transforms only for strokes

In `src/cljs/dao/postgraphics/web/canvas.cljs`, `stroke-current-path!` checks `math/singular-2d-transform?`. `paint-2d-draw!` (around line 256) and `paint-text!` (around line 339) do not. An exactly singular transform paints nothing under Canvas2D anyway, but a near-singular one (`0 < |det| <= 1e-12`) is elided on the GPU path (`draw.cljs:55`) and still painted here.

Required: elide at the top of both painters exactly what the GPU path elides. Test with a near-singular transform, in the existing command-level style and with pixels inside the existing Chrome pixel test.

## Item 5 — NIT: the unclipped missing-`:depth-view` rejection is untested

`eye-attachments!` in `src/cljs/dao/postgraphics/web/gpu.cljs` (around lines 160 and 161) rejects a missing `:depth-view`. `native-xr-eye-depth-stencil-contract` exercises that only on a clipped frame.

Required: add the unclipped case to `unclipped-xr-eye-defaults-to-depth24plus`.

## Not an item

The reviewer called the ordering of the `:stencil-clip-post` check "acceptable as-is". Do not move it.

## Verification

Run all of these from the worktree and report real output, not expectations. Put `export PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"` first.

1. `git diff --check`
2. `git diff --quiet -- native/; echo $?` — must print `0`.
3. `git diff --quiet 4148cad9 -- assets/shaders/simple_mesh.shaderbundle; echo $?` — must print `0`.
4. `cljstyle check src/cljc/dao/postgraphics src/cljs/dao/postgraphics test/dao/postgraphics`
5. `clj -M:kondo --lint src/cljc/dao/postgraphics src/cljs/dao/postgraphics test/dao/postgraphics`. The baseline is 0 errors and 4 warnings.
6. `bb test:sub:clj dao.postgraphics`. The baseline after round 3 is 14 namespaces, 328 tests, 0 failures.
7. `bb test:sub:cljs dao.postgraphics`. The baseline is 17 namespaces, 398 tests, 0 failures.
8. Jolt. If the dispatch check cannot reach Metal in your sandbox, report that and move on.
   - First `export JOLT_WGPU_LIBRARY="$PWD/build/native/macos/jolt-wgpu/lib/libjolt_wgpu_layout2.dylib"`.
   - `jolt -Srepro -M:jolt test/dao/postgraphics/wgpu_dispatch_check.jolt`
   - `jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj dao.postgraphics.binary-test dao.postgraphics.path-test dao.postgraphics.font-test dao.postgraphics.raster-test dao.postgraphics.lowering-test dao.postgraphics.terminal-test dao.postgraphics.terminal-async-accounting-test dao.postgraphics.wgpu-renderer-test dao.postgraphics.wgsl-test`. The baseline after round 3 is 257 tests, 52,549 assertions, 0 failures.
9. Prove Item 1: record the bundle's and the stamp's checksums, run `CHECK_BUNDLE=1 bin/compile-shaders.sh`, and show that both are unchanged and the exit code is 0. Then show what the check does on a mismatch, using a copy in a temporary directory rather than the repository's files.

## Report

For each item say whether it is done, and if not, why. Name the tests you added. Give the verification table with actual results and the output of steps 2 and 3. End with the list of files you changed in this round.
