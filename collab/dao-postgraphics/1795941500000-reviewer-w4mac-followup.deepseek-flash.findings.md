# W4-mac follow-up review — light-sign packing + readback row mapping

Completed-GMT: 2026-11-29 16:14:11 GMT
Completed-Local: 2026-11-29 23:14:11 +0700
Coding-Agent: deepseek
Session-ID: bdd2ca2e-60d9-4399-883f-acb2b8dca894

Reviewer: deepseek (independent family). Fix work derived from the jupiter fix prompts
(`1795943000000-…-fix-jupiter`, `1795944500000-…-rowflip-jupiter`,
`1795945000000-…-lightfix-jupiter`, `1795944500000-…-readback-debug`); landed as commit
`fb090cac` (author Sonny To, orchestrator). Reviewer is independent of both authors.

Subject: worktree `/Users/sto/workspace/datomworld-pt-w4m`, detached and **clean** at
`fb090cac`. Requested range `ddb98cbd..HEAD`.

## Verdict: APPROVE (follow-up commit + merge)

Both fixes are correct and mutually consistent. The light-sign change makes the native
(Jolt/Metal) path agree with the web reference and with the CPU rasterizer while leaving
`mesh.wgsl:34`'s v4-normative negation untouched; the readback row mapping is correct
(top-first projection rows sampled top-first, no flip). No blocking defect. Seven
non-blocking observations follow.

## Scope & topology (read this before the diff)

`git log --oneline ddb98cbd..HEAD` contains `fb090cac` plus `57e5a400`, `98c1d17d`,
`ad5f854b`, … — the latter are the **W3 design r5 doc merge and its ancestors**, and
`git show --stat` confirms they touch only `docs/design/dao.postgraphics.w3.md`. The only
commit in the range touching the subject files is `fb090cac`; the two logical fixes are
both inside it:

```
57  4  demo/earth_moon_mac.jolt
16  9  src/cljc/datomworld/demo/earth_moon_mac.cljc
15  0  test/datomworld/demo/earth_moon_mac_test.cljc
```

`git diff ddb98cbd..HEAD -- <subject files>` is therefore exactly `fb090cac`.

## Fix 1 — light-sign packing / classification consistency: PASS

Derivation (same scene `:direction D = [-0.4 0.7 0.9]`, `earth_moon_scene.cljc:164-167`):

| path | packed directional vector | shader operation | effective diffuse term |
|---|---|---|---|
| Web reference (authority) | `+D` (`packing.cljc:80-82`) | `gpu.cljs:115` `Ldir=normalize(v)`, `nl=dot(N,Ldir)` | `N·D` |
| Native **before** fix | `+D` (`earth_moon_mac.cljc:47`, old) | `mesh.wgsl:34` `direction=-unit(v)` | `N·(-D)` — mirrored vs web |
| Native **after** fix | `-D` (`earth_moon_mac.cljc:47`) | `mesh.wgsl:34` `direction=-unit(v)` | `N·D` — web-matching |

The shader is unchanged and still applies the v4-normative `-normalize(direction)`. The
fix negates **only the encoder's packed vector**, so `-(-D) = D`; the physical light
position now matches the web image. The classifier likewise flipped to the scene's
positive direction-to-light: `direction (m/vec3-normalize (:direction light))`
(`earth_moon_mac.cljc:151`) with `shade (dot normal direction)`, lit `>0.45` and shadow
`<-0.15` (`:137-138`). That is exactly what the shader now computes (`max(dot(n,D),0)`),
and what `raster.cljc:237` already computed (`L = normalize(:direction)`, positive). The
docstrings say this explicitly (`:141-145`, `:164-165`). Consistency chain:
**packed `-D` → shader `-unit` → `N·D` ← oracle `N·D` ← web `N·D` ← CPU raster `N·D`.**

Independent evidence from my run of the committed tree (60 frames, Metal):

- Demo: `EARTH_MOON_READBACK tick=0 lit=[18.04 70.65 125.45] shadow=[0.52 2.22 14.74]
  hemisphere=PASS texture-tint=PASS`.
- GPU vs CPU tick-0 PPM dumps (`/tmp/earth-moon-{gpu,cpu}-tick0.ppm`): foreground sets are
  **identical** — 51,762 px each, IoU 0.999961, identical bbox `(279,72,713,542)`, ~2
  pixels differing across the 480,000-pixel frame. Quadrant mean luminance has the same
  ordering on both sides (GPU UL 75.7 > UR 70.7 > LL 66.1 > LR 47.7; CPU 97.9 > 76.9 >
  73.8 > 50.4) and Pearson luminance correlation over foreground is **r = 0.9139**.
- Orientation test on the dumps is decisive: identity is the only plausible mapping
  (±2/255 agreement 35.4 % vs horizontal flip 0.49 %, vertical flip 1.01 %, rot-180
  0.10 %). A residual sign/row error would collapse all four; it does not.

Caveat on the "99.72 % foreground agreement" figure: that is a foreground/classification
metric. My mask measurement is 99.9996 % (2 px). Color-level agreement is **not** 99.72 %:
the residual deltas are the known CPU-side defect — `raster.cljc:287` uses
`:material/specular` without sRGB linearisation, while `mesh.wgsl:43` linearises `Ks` — so
the CPU is brighter exactly on the lit side (e.g. pixel (400,300) GPU `(50,81,195)` vs CPU
`(117,137,218)`). That is a defect of the CPU oracle, not of the light sign, and the
hemisphere/tint oracle reads the GPU readback, so it is unaffected.

## Fix 2 — duplicate readback row flip removed: PASS

- `math/project` → `clip->screen` maps NDC y-up to **top-first rows**:
  `:screen-y (* (- 1.0 ndc-y) 0.5 height)` (`math.cljc:497`). The native GPU readback
  (`copy_texture_to_buffer`) is also top-first. So the correct sampling is **no flip**.
- Committed form: `pixel-oracle` indexes `(+ (* 4 (+ x (* row width))) %)` with `row = y`
  (identity; `earth_moon_mac.cljc:169-170`), and a comment says why (`:168`). A full-tree
  grep finds no remaining `(H-1)-y` / `dec height` flip in either subject file.
- **Topology caveat:** the failing row-flip was an *uncommitted* intermediate patch layer
  (the debug prompt says it was "JUST APPLIED" on top of `57e5a400` and still failed).
  Because it never entered `ddb98cbd` or `fb090cac`, `git diff ddb98cbd..HEAD` contains no
  `(H-1)-y` removal hunk; the commit's contribution is the no-flip form plus a regression
  test. What is committed is correct and flip-free.
- Regression test `pixel-oracle-uses-top-first-rows`
  (`earth_moon_mac_test.cljc:215-229`): a 1×2 frame with the lit sample at row 0
  (`[20 80 140 255]`, normal `[0 1 1]`) and shadow at row 1 (`[1 2 14 255]`, normal
  `[0 -1 1]`), light `[0 1 0]`, identity mvp; asserts the exact
  `{:lit [20.0 80.0 140.0] :shadow [1.0 2.0 14.0] :hemisphere true :texture-tint true
  :pass? true}`. It passes (8 tests / 58 assertions).
- Independent confirmation: the vertical-flip comparison of the live dumps above.

## Gate transcript (reviewer-run at HEAD `fb090cac`)

Env: `. /Users/sto/workspace/datomworld/build/tools/jolt-env.sh`.

```
$ cd native/jolt-wgpu && cargo test --locked
running 7 tests
test result: ok. 7 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out
     Running probes/headless_readback.rs
running 8 tests
test result: ok. 8 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out; finished in 0.08s

$ clojure -M:test -n datomworld.demo.earth-moon-mac-test
Testing datomworld.demo.earth-moon-mac-test
Ran 8 tests containing 58 assertions.
0 failures, 0 errors.

$ bb demo:earth-moon-mac --frames 60 --auto-close
LAYOUT PASS actual= 1
EARTH_MOON_DUMPS gpu=/tmp/earth-moon-gpu-tick0.ppm cpu=/tmp/earth-moon-cpu-tick0.ppm
EARTH_MOON_READBACK tick=0 lit=[18.042316258351892 70.64810690423162 125.4543429844098] shadow=[0.5217391304347826 2.217391304347826 14.73913043478261] hemisphere=PASS texture-tint=PASS
EARTH_MOON_MAC frames=60 presented=60 occluded=0 avg-present-ms=74.71666666666667 pixel=PASS readback=offscreen-identical-scene hemisphere=PASS texture-tint=PASS textures=procedural
DEMO_EXIT=0
```

My run had 0 occluded frames (the window was never obscured). The orchestrator reports a
120-frame run that did exercise the skip path (`occluded>0`) with hemisphere/tint PASS; I
did not reproduce the occlusion branch myself.

## Non-blocking observations (ledger only)

1. **The packed directional sign is lane-relative and undocumented.** Native now packs
   `-:direction`; the web packs `+:direction` (`packing.cljc:80-82`) for the same scene.
   Both are correct against their own shader (`mesh.wgsl:34` negates, `gpu.cljs:115` does
   not), but §5.3 says only "v = direction for directional". The contract should name the
   convention (light-direction vs direction-to-light). This ambiguity is the root-cause
   class of the mirrored-light bug.
2. **Runtime source coupling.** `demo/earth_moon_mac.jolt:15-22` `slurp`s
   `native/jolt-wgpu/src/mesh.wgsl` from the source tree and re-implements the native
   `MESH_LIT`/`OUTPUT_COLOR` substitution; it diverges from `context.rs:429-439` and fails
   if the demo is run from a different `user.dir`.
3. **Debug scaffolding runs on every demo invocation.** `dump-frame!` / `dump-oracle!`
   (`.jolt:128-161`) write `/tmp` PPMs and re-render the scene through
   `dao.postgraphics.raster` (`:195-198`), adding the whole CPU rasterizer to the Jolt
   demo and doing work the production path does not need. Gate behind a flag if kept.
4. **Surface-format detection is a hard dependency.** `drive!` reads the last
   `:wgpu/surface-reconfigured` event and throws if absent (`.jolt:164-166`). Correct for
   the current attach flow and verified by the run, but the demo now cannot start if that
   event is ever coalesced/elided.
5. **CPU dumps are geometric, not color, evidence.** Because of item 1's caveat (the known
   `raster.cljc:287` Ks defect), do not quote the dump comparison as pixel-accurate
   lighting agreement; quote disc bounds / mask agreement.
6. **Stale `pipeline-cfg` docstring.** `earth_moon_mac.cljc:123-126` still says color
   format 0 defers to the surface; the demo now always passes the concrete 1-4 format.
7. **Test seam still not on the jolt seat.** `earth_moon_mac_test.cljc:12-22` has no
   `:jolt` `:f32-bits` branch and is not registered in a `test:jolt-*` task (carried over
   from the prior review); the new row test runs on JVM only.

## Closing

No source/worktree edits and no commit/merge were performed by this review. The worktree
is clean at `fb090cac`; the requested verdict is **APPROVE (commit + merge)**.
