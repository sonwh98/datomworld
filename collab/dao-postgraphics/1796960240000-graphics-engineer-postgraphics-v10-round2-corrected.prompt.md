# Fix round 2, corrected — Architect rulings applied

You are the graphics engineer (`docs/agents/roles/graphics-engineer.md`). Your round-2a run was stopped after the Architect ruled on the items. This brief replaces that one. Read it whole before you edit anything. An independent reviewer from another model family will check the result against the review tables.

## Where to work

- Worktree: `/Users/sto/workspace/wt-postgraphics-v10-mergefix`
- Branch: `fix/postgraphics-v10-merge-review`, HEAD `3746f1b0`
- All edits are uncommitted in the working tree.

## What changed since your last turn

These are the orchestrator's edits, already made.

- **Your float-target colour work is out of this round.** The Architect deferred it to a later slice so that `native/` stays byte-identical for the merge. I removed it:
  - `native/jolt-wgpu/probes/headless_readback.rs`, `native/jolt-wgpu/src/cascades.wgsl`, `native/jolt-wgpu/src/context.rs` and `src/cljs/dao/postgraphics/web/wgsl.cljs` are back at HEAD.
  - The `unlit-mesh-output-follows-target-encoding` test, its `clojure.string` require and the v10 float-target sentence are gone.
  - Your work is saved as a patch for that slice. Do not redo it.
- **Kept as you left them:**
  - Item 1: `src/shaders/simple_mesh.frag`, the rebuilt `assets/shaders/simple_mesh.shaderbundle`, and `test/dao/postgraphics/flutter_test.cljd`.
  - Item 3: `src/cljc/datomworld/demo/earth_moon_mac.cljd` and `test/datomworld/demo/earth_moon_mac_test.cljc`.
  - Every round-1 edit.

## Hard constraints

- Do not commit, stage, stash, reset, or otherwise touch git state. Do not edit files outside this worktree.
- Do not add, move or delete anything under `.jolt/`.
- `native/` and `src/cljs/dao/postgraphics/web/wgsl.cljs` must stay byte-identical to HEAD. Verification step 2 checks this.
- Do not edit `docs/agents/known-gaps.md`. The orchestrator records the deferred items there.
- Keep each change to its item. No refactors, no formatting of untouched code. Match the surrounding style and comment density.
- Code in `src/cljc` must stay correct on all four hosts: JVM, CLJS, ClojureDart and Jolt.
- Do not build a Flutter GPU test harness. See Item 1, step 4.

## Architect rulings

Source: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796959280000-architect-postgraphics-v10-merge-gate-rulings.glm-5.4.findings.md`.

- **A, astra finding 3:** UPHELD. The object-identity memo, and it belongs in this merge gate.
- **C, native depth remap:** document and ledger now, remove later in a slice named "native depth contract". No shader change.
- **D:** no objection to the Flutter fix, with changes. Add a bundle freshness stamp, correct the §6 sentence, defer the float-target item, and settle the demo NIT by reuse.

## Item 1 — finish the Flutter light-colour fix (MAJOR)

1. Keep the shader change, the rebuilt bundle and your fixture.
2. **Add a bundle freshness stamp.** The Architect's words: "the committed binary is loaded at `gpu.cljd:240`, and nothing ties it to the source. Record a hash of the two shader sources and test it."
   - Record a digest of `src/shaders/simple_mesh.vert` and `src/shaders/simple_mesh.frag`.
   - Add a test that fails when either source changes and the digest is not updated.
   - Hash the sources, not the bundle. Bundle bytes depend on the compiler version.
   - The test must run in `bb test:sub:cljd`. Running in the JVM lane too is welcome if it is cheap.
   - Choose the mechanism and explain it in your report.
   - Facts from the orchestrator: `bin/compile-shaders.sh` rebuilds the bundle. The committed bundle is byte-identical to a rebuild from the unchanged source with Flutter 3.47.8-stable's `impellerc`, and the bundle now in the working tree is byte-identical to a rebuild from the edited source.
3. **Correct v10 §6.** In `docs/design/dao.postgraphics.v10.md`, the lighting-convention bullet ends: "All four implementations (CPU `raster.cljc`, native `mesh.wgsl`, WebGPU `wgsl.cljs`, Flutter) follow this convention." That must name both Flutter paths and say what each does with a light's `:color`:
   - the software path, `flutter/canvas.cljd`, which uses the shared raster;
   - the GPU path, which uses `src/shaders/simple_mesh.frag` through the committed bundle.
   
   The Architect's own note is that its earlier line "Flutter follows via the shared raster" was wrong, because it never looked at the shader.
4. **Evidence you cannot produce.** The Architect requires one macOS Flutter-GPU run with a non-white light. No headless lane executes GLSL, and no Flutter demo in this repository draws a lit 3D mesh. State in your report that the shader change is source-verified only.

## Item 2 — astra finding 3: the atlas validation memo (MAJOR, upheld)

Where: `src/cljc/dao/postgraphics/lowering.cljc`, the memo near lines 566 to 569 and the volatile near line 883.

The Architect's finding:

- The memo key is built from fields that have not been validated. A second atlas that only claims the same `[atlas/id atlas/generation]` skips `check-font-atlas!`, and with it the only `:advance` guard (`validation.cljc:144-145`).
- On JVM the later numeric cast at `font.cljc:485` throws, and `terminal.cljc:271-278` turns that into a `:validation-failure` rejection. The Architect expects Dart to match but did not verify it.
- On CLJS `double` on a string is the identity, so the value becomes NaN and nothing rejects it. That fail-open on one host is the defect.

The shape, which is binding:

- Keep the validated atlas objects in the volatile.
- Validate an atlas when none of them is `identical?` to it.
- Drop the key.
- No deep content comparison.

Tests:

- A valid atlas followed by a distinct object with the same `[id generation]` and a string glyph `:advance` is rejected. It must pass on every host.
- N draws that share one atlas object lower as before and validate once.
- If your shape gives a different answer for a distinct object with valid but different content under the same pair, cover it and say so in the report.

Cost probe, not committed:

- Phase 4 measured lowering with the key-based memo at 5 ms (was 86 ms) for 1,000 glyphs × 50 text ops, 12 ms (was 271 ms) for 5,000 × 100, and 36 ms (was 1.57 s) for 20,000 × 200, with one shared atlas.
- Re-measure the same three shapes on the JVM with your change, sharing one atlas object.
- Report the three numbers next to the Phase 4 ones.

Out of scope: the second half of astra's finding 3, that two individually valid snapshots under one key can alias the geometry cache. The Architect ruled it a producer contract violation, and it goes to the ledger.

## Item 3 — finish the demo zero-light slot (NIT), by reuse

- v10 §6 already prescribes the rule for lit meshes: "For `logical_count == 0`, bind 1 zeroed dummy `Light` (`physical_count = max(1, logical_count)`, `header.camera_count.w = 0.0`)". Your reuse of `packing/packed-lighting-block` brings the demo in line with it. Keep it.
- Add one assertion that the demo's real scene is unchanged. Keep a literal copy of the previous `light-floats` in the test and assert that the new function equals it for the demo's actual draws.
- Do not state or rely on a "96-byte minimum binding" anywhere. The Architect checked `replay.rs` and wgpu: there is no count rule and no such recorded minimum. The zeroed dummy is the spec's rule, not a workaround.

## Item 4 — document the native depth remap (v10 §6 only)

The Architect's ruling is option (ii): document now, remove later in the "native depth contract" slice. Add two sentences to v10 §6 that say:

- `mesh_unlit.wgsl:14`, `mesh.wgsl:18` and `cascades.wgsl:36` apply `z = (z + w) * 0.5` to matrices that are already `[0, w]` (`math.cljc:486-501`). WebGPU (`web/wgsl.cljs:115-116`) and the CPU raster do not remap.
- So on native hosts, geometry between the eye and the near plane is not clipped, and half the depth range is spent. It is measured: `native/jolt-wgpu/probes/headless_readback.rs:1555` draws a quad at raw clip z = −0.5 and reads depth 0.25.
- Removal is planned in the "native depth contract" slice.

Make no shader or Rust change.

## Verification

Run all of these from the worktree and report real output, not expectations. Put `export PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"` first.

1. `git diff --check`
2. `git diff --quiet -- native/ src/cljs/dao/postgraphics/web/wgsl.cljs; echo $?` — must print `0`.
3. `cljstyle check src/cljc/dao/postgraphics src/cljs/dao/postgraphics test/dao/postgraphics src/cljc/datomworld/demo test/datomworld/demo`
4. `clj -M:kondo --lint src/cljc/dao/postgraphics src/cljs/dao/postgraphics test/dao/postgraphics`. The baseline is 0 errors and 4 warnings.
5. `bb test:sub:clj dao.postgraphics`
6. `bb test:sub:cljs dao.postgraphics`
7. Jolt. First `export JOLT_WGPU_LIBRARY="$PWD/build/native/macos/jolt-wgpu/lib/libjolt_wgpu_layout2.dylib"`, then:
   - `jolt -Srepro -M:jolt test/dao/postgraphics/wgpu_dispatch_check.jolt`
   - `jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj dao.postgraphics.binary-test dao.postgraphics.path-test dao.postgraphics.font-test dao.postgraphics.raster-test dao.postgraphics.lowering-test dao.postgraphics.terminal-test dao.postgraphics.terminal-async-accounting-test dao.postgraphics.wgpu-renderer-test dao.postgraphics.wgsl-test`
8. The Metal probe is not required, because `native/` is byte-identical.
9. `bb test:sub:cljd dao.postgraphics`, once, at the end. Run only one Dart lane at a time. If the lane cannot run locally for a reason unrelated to your change, report the exact error and stop. Do not work around it.

The headless Chrome tests are not required from you. The orchestrator runs them.

## Report

For each item say whether it is done, and if not, why. List the files and the test names you added. Give the verification table with actual results, the three cost-probe measurements, and the output of step 2. End with anything you noticed and did not change.
