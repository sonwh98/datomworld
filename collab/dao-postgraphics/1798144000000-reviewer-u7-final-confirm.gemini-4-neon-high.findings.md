# U7 retirement final deletion re-run — CONFIRM round

## Task

Independent Cross-family Reviewer (agy gemini-4-neon-high) on `origin/feat/u7-final-re-run`
@ 62b28bffc (tip bf03eb184+findings), branched off master ea2c05241.
Contract: `tools/u7-retirement-manifest.json` (all rows binding) + brief
`collab/dao-postgraphics/1798129600000-engineer-u7-final-rerun.prompt.md`.
Prior engineering findings: `collab/dao-postgraphics/1798129600000-engineer-u7-final-rerun.findings.md`
(codex, holds #4/#5 resolved).

## Confirm checklist results

### 1. Manifest completeness

- **31 deletions applied.** Every delete / owner-delete / test-delete path verified absent
  from the HEAD tree via `git cat-file -e HEAD:<path>` (all 31 return missing); no
  empty parent dirs remain in `git ls-tree`. Worktree is clean and `HEAD == origin/feat/u7-final-re-run`
  (62b28bffc).
- **28 rewrite rows** — all 28 files present in the branch diff. Spot-checked 12 across
  the required families:
  - Native Rust: `batch_abi_capability_matrix.rs` mesh.wgsl include replaced by
    `test/fixtures/postgraphics/p1/mesh-manual.wgsl` (line 1693); `events.rs`/`surface.rs`
    legacy-abi and legacy-headless-readback cfgs removed; `batch/ffi.rs` cfg_attr
    legacy-abi guards removed; `build.rs` legacy export path removed; `headless_readback.rs`
    rewritten over the batch ABI kit; `Cargo.toml` drops layout-2/legacy-abi/
    legacy-headless-readback features and the win32-wgpu-demo bin; `README.md` legacy
    instructions replaced with batch test instructions.
  - web/cljs: `web.cljs` — WebGPU dispatch removed, canvas-only backend, batch
    `open-device!` seam; `web/canvas.cljs` — validation deps moved to math/path/coverage.
  - cljd: `flutter.cljd` — flutter_gpu removed, honest `:gpu → unsupported!`,
    coverage/packing/canvas wiring; `flutter/texture.cljd` — gpu/Texture branches removed,
    CPU PgTexture with byte-size checks preserved.
  - sdl3: `sdl3/events.cljc` — read-uint/read-i32/read-f32 now locally defined (decoupled
    from retired binary ns); `sdl3.jolt` — binary/wgpu replaced by `dao.host.bytes`
    window-descriptor builder on the batch seam.
  - gui compiler: flat-op `compile-ui` producer, `emit-offscreen-passes` and
    `isolate-world-ops` removed; `compile-ui` now returns the scoped World
    (compile-world wrapper); `measure-layout` retained; the interaction
    dedup check survives as `world-check-region-duplicates!` and is invoked inside the
    compile-world reduce (line 2322).
  - docs: `docs/design/dao.gui.v2.md` adopts the World-emission contract language.
- **15 test-migrate rows** — spot-checked 5: `flutter_test.cljd` keeps explicit-backend
  selection/refusal, atomic -8 capability refusals, clear cases and last-image case while
  retiring Impeller/shaderbundle/GPU-availability cases; `font_test.cljc` keeps the
  nonfinite-ascent validation (retargeted to `font/check-font-atlas!`); terminal
  accounting test keeps deadline/retry/recovery/epoch cases; `w3_integration_test.cljc`
  gains `image-through-terminal-and-bitmap-recovery`; `w3_oracle_test.cljc` keeps
  bytecode/t45/bilinear/anisotropic oracles. The four git renames are tracked in the
  branch manifest's `test_replacements` (gpu_test→feature_test, lowering_test→
  canvas_projection_test, lowering_ordered_segments_test→canvas_ordered_segments_test,
  wgpu_renderer_test→batch_ownership_test). `terminal_test.cljc` retained unchanged
  (matches the row's keep-clause).
- **3 test-keep rows** — `packing_test.cljc` and `raster_test.cljc` are byte-identical
  to master; `math_test.cljc` differs only by the EPSILON import move
  (`dao.postgraphics.validation` → `math/EPSILON`), which the row note directs;
  all assertions retained.
- **Manifest integrity** — the only branch-side manifest change is
  `test_replacements: {} → 4 entries`; every action row is byte-identical to master.

### 2. Dangling-reference gate (scoped)

```
git grep -lE "postgraphics\.(binary|wgsl|lowering|validation|wgpu-renderer|mock-wgpu)|web/gpu|legacy-abi|exports-legacy|simple_mesh\.shaderbundle" -- src test native tools ':(exclude)tools/u7-retirement-manifest.json'
```

Exit 1, zero lines of output. PASS. (historical matches exist only under collab/**,
docs/** and *.md, which are exempt by design.)

### 3. Re-run gates (reproduced in the u7 worktree)

- `clojure -M:test -n dao.gui.compiler-world-test -n dao.gui.compiler-test`
  → `Ran 57 tests containing 388 assertions. 0 failures, 0 errors.` — matches 57/388.
- `clojure -M:test -n yang.postgraphics.stage-test -n dao.stream.pipe-test -n dao.stream.flow-test`
  → `Ran 61 tests containing 535 assertions. 0 failures, 0 errors.` — matches 61/535.
- `clojure -M:test -n dao.postgraphics.math-test -n dao.postgraphics.raster-test`
  → `Ran 96 tests containing 293 assertions. 0 failures, 0 errors.` — matches 96/293.

All three lanes replicate the expected totals exactly. (Native build, CLJD and Jolt
batch gates were not re-run here — hardware/platform lanes; the findings quote them
with per-gate evidence, and the quoted evidence is internally consistent with the code:
Cargo.toml feature set, eight batch exports registered in `ios/Native/dao_chez.c`,
empty sorted symbol diff vs exports.darwin.)

### 4. Regression watch — scope analysis

`git diff --name-only ea2c05241..HEAD`: 158 files (9 A / 57 D / 91 M / 1 R075).
Every non-manifest file is accounted for as consumer cutover, launcher/probe
retirement, or test inventory updates, matching the findings' per-consumer disposition
table and its "additional changes" paragraph:

- Consumer cutover: `.w5e/*` probes, W2 benchmarks, `demo/postgraphics_*`,
  `earth_moon_*.jolt` (batch driver added, mac layout demo retired),
  `datomworld.demo.payload` (byte helpers) + `earth_moon_batch.jolt`,
  `src/dev/jolt_j2_lane.clj` suite inventory, per-platform launcher scripts,
  `ios/Native/dao_chez.c` + `jolt_wgpu_abi.h` (eight batch exports),
  `tools/chez-ios-sim/registration.c` + `runtime-gates.ss`.
- New shared pieces required by retire/rewrite rows: `dao.postgraphics.coverage.cljc`
  (the frame-supported? predicate relocated out of the deleted wgpu-renderer),
  `font.cljc` check-font-atlas!/glyph validation relocated from the deleted
  validation ns.
- Test updates for the World-emission GUI contract: `compiler_test.clj` (HOLD-4),
  `compiler_world_test.cljc`, `interaction_test.cljc` (lowering→plan/project),
  `number_jolt_test.jolt`, `store_write_audit_test.clj` (path correction),
  demo test cutovers.
- Retired leftovers: `.gitattributes` shader bundle entries, `tools/jolt-wgpu-build.sh`
  legacy/demo images, `bb.edn` bench/demo tasks, packer docstrings.

No unexplained scope creep found. `git diff --check` clean.

### 5. HOLD-4 (overlay placement) — verified

Current `overlay-anchor-shifts-with-layout-placement` walks the World ancestry:
root → overlay node → first-child chain to the 5×5 rect shape, composes **only
ancestor** `:transform`s via `geometry/transform-matrix`, excludes the sibling empty
flow group, and asserts the transformed local origin `[0.0 40.0]`. Master-vs-branch
equivalence evidence exists in the findings (identical World prints with SHA-256
3304728c… at ea2c05241 and e34525659; "No production change was needed"). Commit
a7ec9ed48 contains only test + findings changes. Both compiler suites (57/388) green.
deftest count preserved at 35 on both sides.

### 6. Honesty check — §9.5 Mac readback

The findings state the Mac demo readback is pending the owner at four places
(lines 152, 292, 433, 546): "No Mac demo run was performed", "Batch dispatch and the
headless probe do not establish demo pixel identity", "**§9.5 is pending the owner's
Mac run against the surviving path.**" No pixel-identity claim is made. PASS.

## Verdict

CONFIRMED-FIXED

HOLD #4 and HOLD #5 are resolved with repository evidence; the two prior holds are not
regressed. The three binding gate lanes replicate the expected totals exactly and the
scoped dangling-reference gate is zero-hit. Presentation contract (findings format,
quoted gate outputs, §9.5 pending honesty) is respected.

## Findings

| Severity | Location | Finding | Evidence | Concrete fix |
|---|---|---|---|---|
| P2 | manifest row 80 (wgpu_renderer_test.cljc); findings row table "Partial" | The row's pre-retirement audit clause ("Audit each still-supported XR, external texture, MSAA and target lifecycle assertion before retirement") remains open while the 4148-line file is deleted and replaced by a 21-line boundary test. | `git diff ea2c05241..HEAD` shows D `test/dao/postgraphics/wgpu_renderer_test.cljc` (-4148) vs A `test/dao/postgraphics/batch_ownership_test.cljc` (+21); engineer's own table at findings "Partial. …case-by-case XR, external texture, MSAA and target lifecycle audit remains open." | Complete the case-by-case audit mapping surviving assertions to dao.nao.wgpu boundary/yang suites, or record an owner ruling that they are superseded; update the row disposition before merge. |
| P2 | manifest row 59 (native Cargo.toml); findings "Partial" | "Migrate dependent probe targets" was executed as deletion of w0a_capability_matrix.rs (1645 lines) and win32_demo.rs (1076 lines) with no replacement verification on Windows/Android; engineer marks the row Partial ("Platform probe migration remains unverified"). | bf03eb184 deletes both probes and removes the win32-wgpu-demo bin; Cargo.toml diff at HEAD. | Run the platform probe lane (the iOS simulator registration gate exists and was updated) or record an explicit owner deferral in the row disposition. |
| P2 | manifest row 68 (lowering_test.cljc); findings "Partial" | "Migrate pure predicates and independently map XR, TAA, SSAO, MSAA and validation refusal cases" is only partially satisfied: pure tests moved, full effect and XR refusal correspondence unverified. | lowering_test.cljc -1232 lines → canvas_projection_test.cljc +727. Findings: "Partial. Pure tests moved. Full effect and XR refusal correspondence remains unverified." | Complete the mapping table (which surviving suite covers each retired XR/SSAO/TAA/MSAA/refusal case) or record the correspondence ruling. |
| P3 | web.cljs / web_test.cljs / feature_test.cljs / web/canvas_test.cljs | Browser lanes unverified on the branch: the canvas-only shell rewiring has no browser run. | Findings mark web.cljs, web_test.cljs, web/canvas_test.cljs "Browser run pending" and web/gpu_test "Partial"; browser suites are listed in the browser-adapter owner inventory (jolt_j2_lane.clj). | Run the shadow-cljs browser lane (or node test lane) before merge, or defer explicitly through the browser-owned inventory. |
| P3 | sdl3.jolt row disposition | The row table's "Partial. Standalone input and Mac demo callers still require the old API" is stale after bf03eb184: demo/earth_moon_mac.jolt and demopostgraphics_input.* were cut over to batch dispatch and INPUT_GUI_HEADLESS passed on Metal. Residual pending item is only the owner Mac window run (§9.5). | bf03eb184 diff (demo/*, batch driver); findings gate quotes. | Refresh the row disposition to "Done pending §9.5 owner run" for the record. |
| P3 (informational) | tools/u7-retirement-manifest.json | Branch edits the manifest's `test_replacements` metadata ({} → 4 entries). All action rows are unchanged, and this matches the audit tool's rename tracking; flagging because the manifest is the binding contract. | git diff ea2c05241..HEAD -- tools/u7-retirement-manifest.json | No action needed; record that the metadata change is contract-conforming (rows untouched). |

No P0/P1 findings. No actionable security or invariant violations in the reviewed
diff (read-only review; nothing modified, committed, or pushed).