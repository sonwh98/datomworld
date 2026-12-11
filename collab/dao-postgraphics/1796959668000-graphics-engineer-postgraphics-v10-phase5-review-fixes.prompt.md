# Fix round 2 — Phase 5 engineer review findings

You are the graphics engineer (`docs/agents/roles/graphics-engineer.md`) who fixed round 1 on this branch. This round addresses the Phase 5 engineer review. An independent reviewer from another model family will check your fixes against the review table.

## Where to work

- Worktree: `/Users/sto/workspace/wt-postgraphics-v10-mergefix`
- Branch: `fix/postgraphics-v10-merge-review`, HEAD `3746f1b0`
- The round-1 edits are still uncommitted in the working tree. Leave them in place and add to them.

## Hard constraints

- Do not commit, stage, stash, reset, or otherwise touch git state. Do not edit files outside this worktree.
- Do not add, move or delete anything under `.jolt/`. If Jolt generates a cache entry there, leave it.
- Keep each change to its finding. No refactors, no formatting of untouched code. Match the surrounding style and comment density.
- Code in `src/cljc` must stay correct on all four hosts: JVM, CLJS, ClojureDart and Jolt.
- Update design docs only where a behaviour claim changes.
- **Out of scope this round, because the Architect is ruling on them:** the atlas validation memo in `src/cljc/dao/postgraphics/lowering.cljc`, and the native `z = (z + w) * 0.5` depth remap lines in `native/jolt-wgpu/src/*.wgsl`. Do not touch either.

## Review being addressed

`/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796957979875-reviewer-postgraphics-v10-phase5-merge-review.claude-sonnet-5-5-high.findings.md`

## Item 1 — MAJOR, required: Flutter's lit shader never linearizes light colour

Evidence, checked by the orchestrator:

- `src/shaders/simple_mesh.frag:54` reads `vec3 lc = colorIntensity.rgb;`. The shader already has `srgbToLinear` and uses it for `Kd` and `Ke`.
- The fragment uniform comes from `packing/packed-lighting-block` (`src/cljd/dao/postgraphics/flutter/gpu.cljd` around line 291). Its docstring says emissive and per-vertex colour stay sRGB-encoded and the shader linearises them. Light colours are supplied sRGB-encoded too.
- The other three hosts linearize light colours: CPU `raster.cljc`, native `mesh.wgsl`, WebGPU `wgsl.cljs`. A mid-grey `(0.5)` light is 0.214 linear there and 0.5 on Flutter, so any non-white light is too bright on Flutter.

Required:

1. Change the shader so the light colour is linearized before accumulation.
2. Rebuild `assets/shaders/simple_mesh.shaderbundle` with `bin/compile-shaders.sh`. The orchestrator verified that the local toolchain works: Flutter 3.47.8-stable's `impellerc` at `~/.local/share/mise/installs/flutter/3.47.8-stable/bin/cache/artifacts/engine/darwin-x64/impellerc` rebuilds the committed bundle byte-for-byte from the unchanged source. Run the script as it is. If it fails, report the error. Do not hand-edit the bundle and do not change the script.
3. Add a non-white light colour fixture that fails on the old shader and passes on the new one. Flutter GPU rendering cannot run headless in the Dart lane, so pick the strongest fixture that does run there: for example, read `src/shaders/simple_mesh.frag` as text and assert that the light-colour assignment goes through `srgbToLinear`. Add a numeric assertion at the packing level if one is meaningful. Do not weaken existing tests.
4. Make the spec true. `docs/design/dao.postgraphics.v10.md` §6 says all four implementations follow the lighting convention. Keep that statement and make it hold, or state exactly what Flutter does. Touch `docs/design/dao.postgraphics.flutter.md` only if it describes light-colour handling.

## Item 2 — MINOR: colour encoding on non-8-bit targets is inconsistent

Evidence:

- `native/jolt-wgpu/src/cascades.wgsl:74`: native kind 22 returns the raw sRGB vertex colour (`f.color.rgb * factor`). Native kinds 2 and 3 write linear values on `rgba16f` and `rgba32f` targets through `OUTPUT_COLOR`.
- `src/cljs/dao/postgraphics/web/wgsl.cljs:286-288`: the WebGPU unlit early return ignores `encode` and emits sRGB, while the lit path emits linear on float targets.

Required:

1. Route kind 22 and the WebGPU unlit path through the same target-dependent output encoding as the lit path.
2. Leave 8-bit sRGB output unchanged.
3. Add coverage. For native, a readback for kind 22 on `rgba16f`. For WebGPU, whatever the existing WGSL tests can assert.
4. This is a native shader change, so the Metal probe in the verification list is required, not optional.

## Item 3 — NIT: the Mac demo has no zero-light dummy slot

Evidence: `src/cljc/datomworld/demo/earth_moon_mac.cljc:36-49,116`. `light-floats` emits no slot when there are no lights. A lit draw with no lights would bind a 48-byte segment, below the shader's 96-byte minimum binding, and fail native validation. It is unreachable today because the scene always has lights.

Required: always emit at least one slot. The reviewer's suggestion is to reuse `packing/packed-lighting-block`, whose two-extra-arity form takes a logical limit and a physical slot count. Keep the demo's rendered output unchanged for its actual scene.

## Verification

Run all of these from the worktree and report real output, not expectations. Put `export PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"` first.

1. `git diff --check`
2. `cljstyle check src/cljc/dao/postgraphics src/cljs/dao/postgraphics test/dao/postgraphics src/cljc/datomworld/demo`
3. `clj -M:kondo --lint src/cljc/dao/postgraphics src/cljs/dao/postgraphics test/dao/postgraphics`. The baseline is 0 errors and 4 warnings.
4. `bb test:sub:clj dao.postgraphics`
5. `bb test:sub:cljs dao.postgraphics`
6. Jolt. First `export JOLT_WGPU_LIBRARY="$PWD/build/native/macos/jolt-wgpu/lib/libjolt_wgpu_layout2.dylib"`, then:
   - `jolt -Srepro -M:jolt test/dao/postgraphics/wgpu_dispatch_check.jolt`
   - `jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj dao.postgraphics.binary-test dao.postgraphics.path-test dao.postgraphics.font-test dao.postgraphics.raster-test dao.postgraphics.lowering-test dao.postgraphics.terminal-test dao.postgraphics.terminal-async-accounting-test dao.postgraphics.wgpu-renderer-test dao.postgraphics.wgsl-test`
7. `bash ./tools/jolt-wgpu-build.sh probe --layout-2`. Every readback must be within 2/255.
8. `bb test:sub:cljd dao.postgraphics`, once, at the end. This worktree may need to bootstrap its Dart project on first use. Run only one Dart lane at a time. If the lane cannot run locally for a reason unrelated to your change, report the exact error and stop; do not work around it.

## Report

For each item say whether it is fixed, and if not, why. List the files and the test names you added. Give the verification table with actual results. End with anything you noticed and did not change.
