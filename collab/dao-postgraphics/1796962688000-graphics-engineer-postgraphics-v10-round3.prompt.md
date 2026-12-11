# Fix round 3 — after the cross-family review of the fix diff

You are the graphics engineer (`docs/agents/roles/graphics-engineer.md`) who fixed rounds 1 and 2 on this branch. Those rounds are committed as `4148cad9`. A cross-family engineer reviewed that commit and requested changes, and the Architect adjudicated. This round answers both. The Architect will see this diff again, and so will the reviewer.

## Where to work

- Worktree: `/Users/sto/workspace/wt-postgraphics-v10-mergefix`
- Branch: `fix/postgraphics-v10-merge-review`, HEAD `4148cad9`. The tree is clean. Your edits go on top, uncommitted.

## Hard constraints

- Do not commit, stage, stash, reset, or otherwise touch git state. Do not edit files outside this worktree.
- Do not add, move or delete anything under `.jolt/`.
- **`native/` must stay byte-identical to `3746f1b0`.** It is byte-identical now. Keep it so.
- **Do not change `assets/shaders/simple_mesh.shaderbundle`.** It is the rebuilt bundle, and a macOS GPU run in another worktree is using that exact file. If `bin/compile-shaders.sh` produces a bundle that differs from it, stop and report.
- Keep each change to its item. No refactors. Match the surrounding style and comment density.
- Code in `src/cljc` must stay correct on all four hosts: JVM, CLJS, ClojureDart and Jolt.
- Do not run the Dart lane. Your sandbox cannot write Flutter's cache. The orchestrator runs it.

## Records

- The review: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796961080000-reviewer-postgraphics-v10-merge-gate-fix-confirm.gemini-4-neon-xhigh.findings.md`.
- The Architect's adjudication: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796962207000-architect-postgraphics-v10-post-confirm-adjudication.glm-5.4.findings.md`.

## Item 1 — MAJOR, upheld by the Architect: a post draw under a stencil clip needs an explicit capability

Round 1 lifted the guard in `lowering.cljc`, so a `:draw/post` under a stencil clip is now accepted for every host. That is right for browser WebGPU and wrong for the native layout-2 path.

- The wire format cannot carry it. `src/cljc/dao/postgraphics/binary.cljc` around line 200 requires `depth_attachment 2` for any stencil mode, and lines around 204 to 206 require `depth_attachment 0` for post kinds 18 to 21. `native/jolt-wgpu/src/lib.rs` enforces the same around lines 287 and 300.
- `frame-supported?` in `src/cljc/dao/postgraphics/wgpu_renderer.cljc` tests `has-stencil?` (near line 120) and `has-post?` (near line 152) separately. A host with both capabilities admits the combination and fails later at encode.
- v10 §4.3 now says "Stencil clipping applies to meshes, lines, and fullscreen post draws". That section's heading names `wgpu_renderer.cljc` and `native/jolt-wgpu`, so it claims too much.

The Architect's ruling, which is binding:

1. A post draw under a stencil clip requires a **new capability**. It is true only in `src/cljs/dao/postgraphics/web/gpu.cljs`, where `:layout-2-post true` is declared near line 44. It is absent or false everywhere else.
2. **The default matters.** `cap?` in `wgpu_renderer.cljc` (around lines 74 to 77) treats a missing flag as true, and for layout-2-only flags as true on version-2 hosts. The new capability must therefore count as true only when it is explicitly true in the host's capability map. An absent flag means false on every host, including version-2 hosts. Do not route it through `cap?` as it stands.
3. **Not a blanket rejection.** Refusing every clipped post draw would also refuse on WebGPU and undo a fix that Chrome has verified (`gpu_test.cljs:1133`).
4. Tests: a clipped post draw is refused when the host has only `:stencil-clip true` and `:layout-2-post true`. It is admitted when the host also has the new flag. An unclipped post draw is unaffected. Cover the absent-flag case on a version-2 host.
5. v10 §4.3: say that meshes and lines take stencil clipping where both are supported, and that post draws take it only on browser WebGPU. Name the wire contradiction: layout-2 post kinds 18 to 21 carry `depth_attachment = 0`, while a stencil mode requires `depth_attachment = 2`. List the new capability where the neighbouring capability flags are described in v10.

Choose the capability name in the style of the existing ones.

## Item 2 — MINOR: the bundle stamp can pass with a stale bundle, and breaks under CRLF and outside the repository root

- `assets/shaders/simple_mesh.shaderbundle.sha256` hashes only the two shader sources. Neither the bundle nor its spec is covered.
- `bin/compile-shaders.sh` never writes the stamp.
- A CRLF checkout changes the raw bytes the Dart test hashes, and so fails it.
- The Dart test opens relative paths, so it throws when Dart tests run outside the repository root.

Required:

1. The stamp covers four files: `src/shaders/simple_mesh.vert`, `src/shaders/simple_mesh.frag`, `src/shaders/simple_mesh.shaderbundle.json`, and `assets/shaders/simple_mesh.shaderbundle`.
2. `bin/compile-shaders.sh` writes the stamp after a successful compile.
3. The test resolves its paths from the repository root, not from the working directory, and tolerates CRLF in the stamp file itself.
4. A new `.gitattributes`. The repository has none. It names exactly five paths and nothing else: the two shader sources, the bundle spec and the stamp with LF line endings only, and the bundle marked binary.
5. Keep the bundle byte-identical. See the hard constraints.

Say in your report whether the bundle spec can be covered without defeating the purpose: the spec is what ties the entry names to the source files.

## Item 3 — MINOR: XR preflight ordering, the unclipped `:depth-format` default, and a null depth texture

1. `eye-attachments!` in `src/cljs/dao/postgraphics/web/gpu.cljs` (near lines 159 and 337) runs before the device-state case. So it rejects before the `:idle` and `:initializing` checks. Move it inside `:ready`, still before `createCommandEncoder`, so no GPU work begins before a refusal.
2. For an unclipped pass, an omitted `:depth-format` defaults to `depth24plus`. An external provider that supplies another format without declaring it fails open into WebGPU validation errors. Either document in the options docstring that an omitted `:depth-format` means `depth24plus`, or require the field for providers other than the built-in presenter. Pick the smaller change that keeps the built-in presenter working, and say which you picked.
3. `native-presenter` in `src/cljs/dao/postgraphics/web/xr.cljs` (around lines 264 to 268) calls `(.createView depth ...)` and `(.-format depth)` without checking that `depth` is non-null. Guard it, so that a missing depth texture reaches `eye-attachments!` and is rejected with `-8` instead of throwing.

Tests for each.

## Item 4 — MINOR: Canvas2D singular transforms and the raw dash offset

In `src/cljs/dao/postgraphics/web/canvas.cljs`, `stroke-current-path!` resets the transform to identity before stroking.

1. That revives strokes under singular transforms such as `scale [0 1]`. Before round 1 they were a Canvas2D no-op, and the GPU path elides them through `singular-2d-transform?`. Elide them before stroking, to match the GPU path.
2. The raw `:stroke-dash-offset` reaches `ctx.lineDashOffset` without the new `dash-remainder` normalization. Skia's float32 narrows `1.0e20`: the remainder of 3 comes out as 2 instead of 1, and `1.0e39` becomes infinity. Normalize the offset before setting `lineDashOffset`. Reuse `dash-remainder` or the phase the stroke pipeline already computes. Do not duplicate the algorithm.

Tests: command-level in Node, and pixels in Chrome inside the existing pixel test.

## Item 5 — NIT: an infinite dash offset in a direct call loops forever

`dash-remainder` in `src/cljc/dao/postgraphics/path.cljc` terminates for every finite offset. A direct caller of `expand-stroke` with `##Inf` or `##-Inf` hangs, because the divisor doubles to infinity and `(<= d magnitude)` never fails. Lowering validates finiteness, so only direct callers are exposed. Guard it in `compile-dash-pattern` or in the loop. Test it on every host.

## Item 6 — NIT: two citations in the v10 §6 depth-remap sentences

Both citations are wrong, and the Architect says they are its own.

- `web/wgsl.cljs:115–116` is a comment. `vs_main` is at lines 176 to 178.
- `native/jolt-wgpu/probes/headless_readback.rs:1555` is a comment on the quad's vertices. The probe infers the ordering from colour at lines 1736 to 1740. It never reads a depth of 0.25.

The conclusion stands. The wording must say what the probe actually shows.

## Verification

Run all of these from the worktree and report real output, not expectations. Put `export PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"` first.

1. `git diff --check`
2. `git diff --quiet -- native/; echo $?` — must print `0`.
3. `git diff --quiet 4148cad9 -- assets/shaders/simple_mesh.shaderbundle; echo $?` — must print `0`.
4. `cljstyle check src/cljc/dao/postgraphics src/cljs/dao/postgraphics test/dao/postgraphics`
5. `clj -M:kondo --lint src/cljc/dao/postgraphics src/cljs/dao/postgraphics test/dao/postgraphics`. The baseline is 0 errors and 4 warnings.
6. `bb test:sub:clj dao.postgraphics`. The baseline on `4148cad9` is 14 namespaces, 326 tests, 0 failures.
7. `bb test:sub:cljs dao.postgraphics`. The baseline is 17 namespaces, 394 tests, 0 failures.
8. Jolt. The dispatch check may need Metal, which your sandbox cannot reach. If it fails for that reason, report it and move on.
   - First `export JOLT_WGPU_LIBRARY="$PWD/build/native/macos/jolt-wgpu/lib/libjolt_wgpu_layout2.dylib"`.
   - `jolt -Srepro -M:jolt test/dao/postgraphics/wgpu_dispatch_check.jolt`
   - `jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj dao.postgraphics.binary-test dao.postgraphics.path-test dao.postgraphics.font-test dao.postgraphics.raster-test dao.postgraphics.lowering-test dao.postgraphics.terminal-test dao.postgraphics.terminal-async-accounting-test dao.postgraphics.wgpu-renderer-test dao.postgraphics.wgsl-test`. The baseline is 255 tests, 53,538 assertions, 0 failures.
9. Headless Chrome is optional. If you run it, report the command and the totals.

## Report

For each item say whether it is done, and if not, why. Give the capability name you chose. Name the tests you added. Give the verification table with actual results and the output of steps 2 and 3. End with the list of files you changed and anything you noticed and did not change.
