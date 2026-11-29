# W3-b/c adversarial review — verdict (worktree datomworld-pt-w3bc, commit dc5570be)

Completed-GMT: 2026-11-29 12:33:53 GMT
Completed-Local: 2026-11-29 19:33:53 +0700
Coding-Agent: deepseek
Session-ID: 7434ed2a-38ce-45b7-ae5d-668903c97915

Reviewer: deepseek (independent family). Authors: W3-b/c codex gpt-6.1-sol
(jupiter + darkstar takeover); W3-a also codex. Neither author is related to the
reviewer.

Subject: commit `dc5570be` ("Complete W3 path/text rendering and publish readiness
before demo frames"), 21 files (+2374/−144), parent `c3225b9d`.
Spec: `docs/design/dao.postgraphics.w3.md` (r5) + `docs/design/dao.postgraphics.wgpu.md`
(r4) §5/§6/§7.

## Verdict: APPROVE (commit + merge to master)

All six reviewer-run gates are green, including the Jolt lane that the author's
report had not run (and the live demo). Every checklist item passes. Ten non-blocking
ledger observations are recorded below; none is a correctness regression introduced
by this slice. No source/worktree edits were made by this review — only gitignored
`build/` artifacts were produced by the gates; `git diff --check` is clean and the
worktree has zero tracked changes.

### Scope note

The prompt describes "diff vs 57e5a400 — 21+ files". `dc5570be` itself is exactly 21
files (W3-a foundations re-landed + W3-b/c + readiness). The 27-file diff versus
`57e5a400` additionally contains six input-gui files from the intervening commits
`76a2b57e`/`c3225b9d` (`demo/postgraphics_input.*`, `src/cljc/dao/sdl3/events.cljc`,
`src/jolt/dao/sdl3/sdl3.jolt`); those are prior-reviewed and **out of scope here**.
`e5b103af` (the W3-a branch commit) is not an ancestor of `dc5570be`; the W3-a files
are re-landed by `dc5570be`. No forbidden paths (docs/, input-gui, voxel_input,
deps.edn, cljs/cljd demos) appear in the commit.

## Static checklist matrix

| # | Requirement | Evidence (`file:line`) | Result |
|---|---|---|---|
| 1 | Blinn-Phong-free but §4-faithful WGSL transport via the Jolt boundary; 16-byte cfg preserved; no wire churn | `src/jolt/dao/postgraphics/wgpu.jolt:126-134` (`bootstrap-events!`), `:145-163` (`execute-effect!`), `:165-166` (`run-effects!`); `:90-93` (`pipeline!` concatenates cfg‖UTF-8 WGSL); `src/cljc/dao/postgraphics/wgsl.cljc:82-87` (`shader-for-cfg` by kind); `binary.cljc:116-130` (cfg unchanged, 16 B); `wgpu_renderer.cljc:51-57`; no new opcodes or cfg kinds. | PASS |
| 2 | Packed12F layout in `context.rs` matches §6 (48-byte, locations 0–3); empty-buffers init fixed | `native/jolt-wgpu/src/context.rs:45-59` (`packed_vertex_inputs`), `:461-466` (`array_stride 48`, Float32x3/2/3/4 at 0/12/20/32), `:486`, `:606` (`buffers: if vertex_inputs`); unit test `:750-761`. Probe/readback green. | PASS |
| 3 | Path tessellation per §2.2–2.5: 0.25 px flattening, snap-first 2⁻¹⁶, non-zero winding, K=8/K=4 corners, B6 trapezoid, erosion safeguards, union stroke + bevel/butt | `path.cljc:59-61` snap; `:84-94` coalesce; `:97-140` flatten; `:185-210` sweep; `:215-238` boundary loops; `:318-347` corner patch; `:350-371` fringe; `:405-464` thin strips; `:467-479` clearance; `:525-542` component; `:545-559` union; `:562-578` circle; `:603-646` stroke; `:656-694` shapes/image/texture-free dispatch. Gates `path_test.cljc:70-299` (flatness, snap, winding, 1.5×1.5, T45 phases, ribbons, dumbbell, islands, joins/caps, translucent union). | PASS (ledger L1–L2, L5) |
| 4 | Font atlas per §3.1–3.3: 96-glyph supersampled RLE, scalar advances via `dao.host.text/code-points`, v3 alignment, slot-95 tofu | `font.cljc:311-320` slot/advance; `:323-326` measure; `:334-355` expand + frozen delay; `:358-379` quads; `tools/gen_monospace_atlas.clj:64-105` (tofu frame + interior question mark, 16×16 sampling, `--check`). Tests `font_test.cljc:7-51`; atlas check reproduced exactly. | PASS |
| 5 | Lowering: `measure-text-advance` replaces `count*0.6`; `:draw/path` validation per §2.1 (unconditional, post-close grammar, non-negative width); white defaults; baseline fields | `lowering.cljc:94-99`, `:437-448` (validate every 2D op), `:702-717`; `validation.cljc:85-102` (`check-path-segments!`); `:73-82` (`check-color!`). Tests `w3_integration_test.cljc:58-74`, `path_test.cljc:216-228`. | PASS (ledger L6) |
| 6 | Renderer: 2D dispatch + atlas/white-texture caching + static-2D buffer memoization per §7.1; group-1 mock enforcement; `raster/render-2d!` oracle | `wgpu_renderer.cljc:51-57` (kind in key), `:79-101` (sampler/texture caching + re-mint), `:119-131` (geometry memo), `:141-166` (dispatch), `:208-214` (discard), `:322-330` (destroy); `mock_wgpu.cljc:88-100`; `raster.cljc:731-775`. Tests `w3_integration_test.cljc:31-55,77-84,97-111`, `w3_oracle_test.cljc:74-159`; G6 counters green on JVM and Jolt. | PASS (ledger L3, L7) |
| 7 | Readiness bootstrap: native publishes `:wgpu/ready` after surface config + capabilities; demo processes before encode; guard retained | `wgpu.jolt:126-134` (poll → last `:wgpu/surface-reconfigured` → append `:wgpu/ready` with decoded capabilities; throws if unconfigured); `demo/postgraphics_mac.jolt:98-100`; guard `wgpu_renderer.cljc:173`; spec §7.1 line 494 ("repeatable, after every successful context creation"). | PASS |
| 8 | Gates re-run | JVM 49 tests/863 assertions 0 fail; atlas reproducible; native 8 unit + 9 integration; probe 22 exports/corpus 274/274 + Metal readback; Jolt lane 13 ns/204 tests/1316 assertions, parity true; demo 120/120 PASS. Transcript below. | PASS |
| 9 | No forbidden-path edits; 22 exports; corpus 274/274 | `git show --name-only dc5570be` = the 21 W3 files only; `nm` and `bb probe:jolt-wgpu` both report 18 ABI + 4 runtime = 22; corpus 274/274 (`accepted 2, rejected 272`). | PASS |

## Reviewer-run gate transcript

Env: `. /Users/sto/workspace/datomworld/build/tools/jolt-env.sh` (main checkout's
bootstrapped toolchain; the worktree has no local `build/tools`).

```
$ clojure -M:test -n dao.postgraphics.w3-integration-test -n dao.postgraphics.w3-oracle-test \
    -n dao.postgraphics.path-test -n dao.postgraphics.font-test \
    -n dao.postgraphics.wgsl-test -n dao.postgraphics.wgpu-renderer-test
Ran 49 tests containing 863 assertions.
0 failures, 0 errors.

$ clojure -M:jolt tools/gen_monospace_atlas.clj --check
atlas reproducible: 96 glyphs, 23040 coverage bytes, 4728 runs

$ cargo build --release --locked --manifest-path native/jolt-wgpu/Cargo.toml \
  && cargo test --locked --manifest-path native/jolt-wgpu/Cargo.toml
running 8 tests ... test result: ok. 8 passed; 0 failed
running 9 tests ... test result: ok. 9 passed; 0 failed
    (includes abi_and_headless_readback with Metal: headless adapter: Apple M1 Pro (Metal))

$ bb build:jolt-wgpu && bb probe:jolt-wgpu
W0A_CHECK {"check":"validator_structure","status":"pass","cases":274,"accepted":2,"rejected":272}
W0A_CHECK {"check":"ordered_pass_readback_pixels","status":"pass","cases":2}
W0A_CHECK {"check":"dynamic_uniform_offset","status":"pass","cases":1}
W0A_CHECK {"check":"view_ranges_and_depth_poisoning","status":"pass","cases":7}
MESH_READBACK lit=[51, 85, 202, 255] shadow=[2, 19, 68, 255] hemisphere=PASS texture-tint=PASS
W0A_CHECK {"check":"lit_textured_indexed_sphere","status":"pass","cases":2}
W0A_CHECK {"check":"exports","status":"pass","abi":18,"runtime":4,"total":22}
Production exports: 18 jolt_wgpu symbols + 4 objc2 runtime globals = 22

$ bb test:jolt-postgraphics
J2 postgraphics manifest OK: {:namespaces 19, :files 19}
SUMMARY {:namespaces 13, :load-failures 0, :tests 204, :assertions 1316,
         :pass 1316, :fail 0, :error 0}      ; JVM baseline
PASS identity gate: child reported jolt-target: chez
POSTGRAPHICS ... :parity? true  (x13, every namespace JVM == Jolt)
POSTGRAPHICS-SUMMARY {:namespaces 13, :failed 0, :tests 204, :assertions 1316,
                      :pass 1316, :fail 0, :error 0}

$ bb demo:postgraphics-mac --frames 120 --auto-close
LAYOUT PASS actual= 1
OVERLAY title-glyph= [255 255 255 255] path-fill= [51 204 102 255] path-stroke= [51 102 255 255] assertion= PASS
READBACK offscreen-identical-scene rect= [204 102 51 255] background= [26 51 77 255] pixel= PASS
DEMO frames=120 skipped=0 avg-present-ms=68.9 pixel=PASS overlay=PASS readback=offscreen-identical-scene
```

`git diff --check` exit 0; `git status --porcelain` is empty after the gates (only
gitignored `build/` artifacts changed).

## Ledger (non-blocking; all accepted or deferred)

1. **L1 — K=8 at non-right convex corners vs frozen `K_c = 4`.** `path.cljc:326-329`
   uses K=4 at 90° and K=8 otherwise (K=2 for the thin-coverage footprint), with a
   code comment stating K=4 misses the r5 T45 12/255 phase bound. The review prompt
   itself anticipates "K=8/K=4 corners"; the T45 gate passes. This is a deliberate
   implementation deviation from the frozen text and should be recorded in the
   post-W3 doc sync (the author's report carried no ledger section).
2. **L2 — Centroid boundary-clearance safeguard.** `path.cljc:467-479`
   (`valid-core-cell?`) additionally requires the eroded-core cell centroid's
   clearance to every Pass-1 edge to be ≥ 0.5 − 2/GRID_SCALE. This is an
   implementation hardening beyond §2.3-4's literal Pass-2 sweep; the prompt names
   "boundary-clearance erosion safeguards", and all analytical fixtures pass.
3. **L3 — Design G2a/G3/G4-2 headless-GPU readback fixtures are not implemented.**
   `w3_oracle_test.cljc:12-47` is a CPU interpretation of the emitted bytecode
   through `raster/render-2d!`; it does not call `jolt_wgpu_test_readback`. The live
   demo provides a five-pixel GPU check only. The orchestrator's gate scoping used
   the JVM oracle suite, so this is a residual gate-scope gap vs §6, not a failing
   test. Recommend a W3-d/W4 headless 2D readback probe for the analytical battery.
4. **L4 — `:draw/image` `:target-texture` is refused** (`wgpu_renderer.cljc:145-146`,
   "requires W4") although §3.4-3 describes that realized-source shape. §1.2 assigns
   offscreen targets to W4; record as a boundary, not a defect.
5. **L5 — Two design fixture families lack direct tests:** G1-4's arbitrary
   sub-pixel-offset sweep of the 90° square (≤4/255 per pixel), and G1-1's explicit
   `P0 = P1` flattening loop (S-curves, cusps and anisotropic scales are covered).
   The K=4 90° construction and the T45 phase sweep are covered.
6. **L6 — `check-color!` strictness is now `(contains? op k)`** (`validation.cljc:73-82`):
   a present-but-nil color rejects instead of reading as absent. This is a shared
   namespace used by other backends; likely the intended strict validation, but it
   is a cross-backend behavior change introduced here.
7. **L7 — `initial-state` defaults `:supports-image? true`** (`wgpu_renderer.cljc:17`),
   so image validation is enabled for configs that never opted in. Correct for W3's
   feature set; note for backends that may want to disable it.
8. **L8 — Reproducibility: the Jolt lane fails closed in a fresh worktree without
   `build/tools/jolt-env.sh`.** `jolt_launch/toolchain-command` (`jolt_launch.clj:82-85`)
   re-sources the repo-relative env file in every child; a worktree without it makes
   the identity child exit before printing `jolt-target:`, and `preflight!` refuses
   with `observed nil` — even when `JOLT_HOME`/`JOLT_CHEZ` are exported in the parent.
   Materializing the orchestrator's env file at `build/tools/jolt-env.sh` (gitignored)
   makes the lane green. This is environment setup, not a commit defect, but the
   orchestrator should know the lane is not worktree-self-contained.
9. **L9 — The author's report counts are not reproducible from the committed tree.**
   The report claims "50 tests, 449 assertions"; the committed postgraphics family is
   204 tests / 1316 assertions (JVM and Jolt, identical), and the focused six-suite
   run above is 49 / 863. Reporting-only inaccuracy; the code is green.
10. **L10 — Demo frame count.** The run uses `--frames 120` vs design G5's 300; the
    engineer brief itself specified 120. Orchestrator-scoped, no behavioral effect.

## Post-verdict action

Approved for commit + merge; the merge is the orchestrator's action. This file is
the review deliverable. No source, doc, or worktree file was edited by the reviewer;
the only writes were the six gate runs' gitignored `build/` artifacts and this file.
