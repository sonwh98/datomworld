Completed-GMT: 2026-12-21 19:00:00 GMT
Completed-Local: 2026-12-22 02:00:00 +0700
Coding-Agent: glm
Model: GLM-5.4
Session-ID: pending (glm CLI; brief 1797728200000)

# Sobel M1-M9 mutation suite in the comparator selftest (gate G1, pre-positioned)

The suite is in `tools/p3-replay.py` and the selftest is green with every mutant failing as its row requires: 13 mutants over the nine classes, 13 killed, `selftest PASS`, exit 0. Commit `156668871` on `feat/sobel-mutation-suite`, pushed, on master `23aae43a0`. Nothing touched master, `compare()`, or a file under `src/`.

**Staged, not delivered.** The write to `collab/dao-postgraphics/` in the main checkout was refused. This file sits at the worktree root under its intended name and needs copying to `/Users/sto/workspace/datomworld/collab/dao-postgraphics/`.

Two things to read before the tables.

- **The suite runs on constants the gate has not pinned.** To judge the edge population it needs a `t-edge` and an edge tier, so the selftest carries a scaffold for them (`SOBEL_SCAFFOLD`): `t-edge` 64, edge mean 16, edge outliers 8%, edge tile mean 32, edge area 20%. This is scaffolding for the adoption calibration, not a pin. Nothing outside the selftest reads it.
- **A shift of two pixels or less does not reach the interior population under the gate's own mask.** M3 can only be killed by the edge tier or by the shift guardrail G3 names. The suite holds every retune to that. It cannot make the 2px kill independent of the calibration. Section 5 has the numbers.

## 1. Result summary

| Question | Answer |
|---|---|
| Mutants | 13 in 9 classes: M1, M2, M3 at 1px and 2px, M4, M5, M6 at +3 and +4, M7 in 4/255 and 8/255 bands, M8, M9 in the flat interior and across the edge |
| Killed as the row requires | 13 of 13 |
| Full selftest | `selftest PASS`, exit 0: the 7 earlier cases print byte-identical lines, then one gradient self-check and the 13 mutants |
| Against a manifest carrying the pinned tiers | same output, exit 0 |
| Syntax | `py_compile` clean, `ast.parse(feature_version=(3, 9))` clean, on Python 3.9.6 |
| Wall time | 10.3 to 11.0 s. It was under a second. M9's four 1080p comparisons take most of it |
| Diff | `tools/p3-replay.py` only: 382 lines added, 2 docstring lines reworded |

## 2. What the suite does

`sobel_mutations()` runs after the seven existing cases and adds its failures to the selftest's count. It is a model of the design in the gemini specification and the architect's G1-G5. It adopts nothing: `compare()` is unchanged.

- **Mask (G2).** `M = dilate(G(ref) >= T_edge, radius 1)`, from the reference alone. G is the greatest `|Gx| + |Gy|` over the RGB channels of a standard 3x3 Sobel, in 1/255 units. A frame-border pixel carries no gradient, as in Skia Gold. A 9x7 probe checks the separable pass against the kernels written out, and that check is part of the suite.
- **Two populations (G3).** The interior is judged by the existing `judge()` under the pinned classes verbatim: strict, and every tier the manifest or `DEFAULT_TIERS` names. The edge population is judged by `judge()` under the scaffold's own tier, plus an area cap.
- **Flat and NV12 frames (G4).** Judged whole. NV12 is judged once per plane, Y, U and V, and as decoded RGB.
- **Per mutant.** The mutation must land where its row says. The class must fail on a bound the row names. The populations the row leaves clean must pass. The derivation the row forbids must be shown to swallow the mutation. A mutant counts as killed only when every check holds.

## 3. Per-case evidence

Limits in brackets are the scaffold's, or for strict and the tiers the pinned ones.

| Mutant | Frame and mutation | Where the changed pixels land | Required failure, measured | What would hide it |
|---|---|---|---|---|
| M1 `edge_interior_color_swap` | 128x128, red 64px square on black. Every reference Sobel edge pixel of the square's boundary recoloured green, one pixel outside and one inside | all 512 in the edge population (6.25% of the frame) | edge tier: mean 127.5 [16], tile mean 129.6 [32] | binary exclusion: the interior is 0 under strict, tight and loose |
| M2 `thin_stroke_drop` | white one-pixel stem, 96px long, on black; erased | all 96 in the edge population (3.05%) | edge tier: tile mean 85 [32] | binary exclusion |
| M3 `geom_shift_1px` | 200/255 bar, 64px wide, full height, on black; moved 1px right | all 256 in the edge population (6.25%) | edge tier: mean 50 [16], tile mean 50 [32] | binary exclusion |
| M3 `geom_shift_2px` | the same bar moved 2px right | all 512 in the edge population | edge tier: mean 100 [16], tile mean 100 [32] | binary exclusion |
| M4 `nv12_chroma_only_edge` | NV12 128x128, Y = 128 everywhere, U and V alternating (16, 240) and (240, 16) per sample; U and V traded on a 2x2 block of samples, a 4x4 luma block | never masked | strict max: U 224 [2], V 224 [2], decoded RGB 255 [2]; Y is 0 and passes | a Sobel mask on the decoded frame covers all 16 changed pixels; luma Sobel finds no gradient anywhere |
| M5 `nv12_chroma_bleed_at_luma_edge` | NV12, Y steps 16 to 235 at column 64 on neutral chroma; U -40 and V +40 on one sample column each side of the edge, two luma pixels each side | never masked | strict max: U 40 [2], V 40 [2], decoded RGB 81 [2]; Y passes | a luma-edge mask covers all 512 changed pixels |
| M6 `flat_interior_leakage`, +3 and +4 | the bar; a 3x32 patch lifted by 3 and by 4, 3 to 5 px from the left edge column, inside tile (1, 1), which holds no edge pixel | all 96 outside the edge population | strict max 3 [2] and 4 [2], whole frame and interior both | a dilation radius of 5 covers the patch |
| M7 `low_contrast_gradient_banding`, 4/255 and 8/255 | 256x64 ramp 64 to 96 over 256px, rounded to 8 bits, truncated to 4-level and 8-level bands | the ramp has 0 edge pixels at `t-edge` 64 | strict max 4 [2] and 8 [2] | a `t-edge` at the ramp's own gradient of 4 masks half the ramp, 8192 of 16384 pixels |
| M8 `mask_coverage_runaway_noise` | the bar; ±30 impulses on sixteen 2x2 clumps, 6.25% of flat tile (1, 2) | all 64 outside the edge population | strict max 30 [2] | a candidate-only mask and an ungated union mask each cover all 64; the noise grows the candidate's own edge population to 1.5 times the reference's |
| M9 `single_tile_defect_dilution`, interior square | 1920x1080, black left of column 960, white right; a 16x16 red square in the black half | all 256 outside the edge population (0.21% of the frame) | tile caps under tight and loose: tile mean 63.75 [4 and 8], tile outliers 25% [2% and 8%] | frame-wide bounds alone: mean 0.0315 and outliers 0.012% pass both tiers |
| M9, square across the edge | the same square at columns 952-967 | 64 in the edge population, 192 outside | interior tile mean 25.5 and tile outliers 10% under both tiers; edge tier tile mean 127.5 [32] | frame-wide bounds alone: mean 0.0237, outliers 0.0093% |

## 4. What each comparison measures

`pass` means no bound of that class failed. The last column is the scaffold's edge tier. The interior populations of M1 to M3 are all zero and are not listed.

| Mutant | Comparison (pixels) | max | mean | p99 | outliers % | tile | tile outliers % | strict / tight / loose | edge tier |
|---|---|---:|---:|---:|---:|---:|---:|---|---|
| M1 | edge (1024) | 255 | 127.5 | 255 | 50 | 129.6 | 50.81 | max / mean,outliers,p99,tile,tile-outliers / mean,outliers,p95,p99,tile,tile-outliers | mean,outliers,tile,tile-outliers |
| M2 | edge (500) | 255 | 48.96 | 255 | 19.2 | 85 | 33.33 | max / mean,outliers,p99,tile,tile-outliers / mean,outliers,p95,p99,tile,tile-outliers | mean,outliers,tile,tile-outliers |
| M3 1px | edge (1024) | 200 | 50 | 200 | 25 | 50 | 25 | max / mean,outliers,p99,tile,tile-outliers / mean,outliers,p95,p99,tile,tile-outliers | mean,outliers,tile |
| M3 2px | edge (1024) | 200 | 100 | 200 | 50 | 100 | 50 | max / mean,outliers,p99,tile,tile-outliers / mean,outliers,p95,p99,tile,tile-outliers | mean,outliers,tile,tile-outliers |
| M4 | decoded RGB (16384) | 255 | 0.249 | 0 | 0.098 | 3.98 | 1.56 | max / pass / pass | - |
| M4 | Y (16384) | 0 | 0 | 0 | 0 | 0 | 0 | pass / pass / pass | - |
| M4 | U (4096) | 224 | 0.219 | 0 | 0.098 | 0.875 | 0.39 | max / pass / pass | - |
| M4 | V (4096) | 224 | 0.219 | 0 | 0.098 | 0.875 | 0.39 | max / pass / pass | - |
| M5 | decoded RGB (16384) | 81 | 2.27 | 81 | 3.13 | 5.06 | 6.25 | max / mean,outliers,p99,tile,tile-outliers / mean,outliers,p99 | - |
| M5 | Y (16384) | 0 | 0 | 0 | 0 | 0 | 0 | pass / pass / pass | - |
| M5 | U (4096) | 40 | 1.25 | 40 | 3.13 | 1.25 | 3.13 | max / mean,outliers,p99,tile-outliers / outliers,p99 | - |
| M5 | V (4096) | 40 | 1.25 | 40 | 3.13 | 1.25 | 3.13 | max / mean,outliers,p99,tile-outliers / outliers,p99 | - |
| M6 +3 | whole frame | 3 | 0.018 | 0 | 0.59 | 0.28 | 9.38 | max / outliers,tile-outliers / tile-outliers | - |
| M6 +4 | whole frame | 4 | 0.023 | 0 | 0.59 | 0.38 | 9.38 | max / outliers,tile-outliers / tile-outliers | - |
| M7 4/255 | whole frame | 4 | 1.94 | 4 | 34.4 | 1.94 | 34.4 | max / mean,outliers,p99,tile-outliers / outliers,tile-outliers | - |
| M7 8/255 | whole frame | 8 | 3.94 | 8 | 67.2 | 5.94 | 100 | max / mean,outliers,p99,tile,tile-outliers / mean,outliers,p95,tile-outliers | - |
| M8 | whole frame | 30 | 0.12 | 0 | 0.39 | 1.88 | 6.25 | max / tile-outliers / pass | - |
| M9 interior | interior (2069280) | 255 | 0.032 | 0 | 0.012 | 63.75 | 25 | max / tile,tile-outliers / tile,tile-outliers | - |
| M9 across | interior (2069280) | 255 | 0.024 | 0 | 0.0093 | 25.5 | 10 | max / tile,tile-outliers / tile,tile-outliers | - |
| M9 across | edge (4320) | 255 | 3.78 | 255 | 1.48 | 127.5 | 50 | max / mean,outliers,p99,tile,tile-outliers / mean,p99,tile,tile-outliers | tile,tile-outliers |

## 5. What the numbers say for an adoption

### 5.1 The interior population cannot see a shift of two pixels or less

The M3 bar moved by several offsets. Each count is changed pixels outside the reference edge population over all changed pixels.

| Move of the bar | Dilation radius 1, the gate's mask | No dilation |
|---|---:|---:|
| (1, 0) | 0 / 256 | 4 / 256 |
| (2, 0) | 0 / 512 | 260 / 512 |
| (-2, 0) | 0 / 512 | 260 / 512 |
| (2, 2) | 0 / 512 | 260 / 512 |
| (-2, -2) | 0 / 512 | 260 / 512 |
| (3, 0) | 256 / 768 | 516 / 768 |
| (3, 3) and (-3, 3) | 256 / 768 each | 516 / 768 each |

The interior is 0 under strict, tight and loose for both M3 mutants. So in this model the 2px kill is carried by the edge tier alone, and "2px fails unconditionally" is an assertion the suite makes about whichever constants are in force. Section 6 shows the suite going red when an edge tier admits a 2px shift. A guardrail is the other way to carry it, and none is modelled here.

### 5.2 The kill envelope of the edge tier

A mutant stays killed only while the calibration keeps at least one of its named bounds under the measured value.

| Mutant | Stays killed while |
|---|---|
| M2 | edge tile mean stays below 85 |
| M3 at 1px | edge mean stays below 50, or edge tile mean below 50 |
| M3 at 2px | edge mean stays below 100, or edge tile mean below 100 |
| M1 | edge mean stays below 127.5, or edge tile mean below 129.6 |
| M9 across the edge | edge tile mean stays below 127.5 |

The 1px shift is the weakest. Today's unmasked comparator fails that same mutant under every class: strict on max, tight on five bounds, loose on mean 3.125 against 2 and p99 200 against 8. Under the model its interior is 0 and the kill moves to the edge tier. On this frame the loose tier scaled onto the edge population, which gives mean 32, outliers 32% and tile mean 64, still kills it on mean alone.

### 5.3 The strict cap is the only kill for M4, and for M8 under the loose tier

- M4's decoded frame passes tight and loose: mean 0.249, outliers 0.098%, tile mean 3.98 against tight's 4. A 4x4 chroma block corrupted by 224 is invisible to both tiers. Only `max <= 2` fails it.
- M8 passes the loose tier: outliers 0.39% against 2%, tile outliers 6.25% against 8%. Tight fails it on tile outliers, 6.25% against 2%. Strict fails it on max, 30.
- M6 fails both tiers on tile outliers, 9.38%. M7 fails both on several bounds. For those the strict cap is not the only kill.

This is evidence for G5 in the direction the gate assumes: loosening the flat and NV12 cap to a tier would hide M4 and M8.

### 5.4 Two Sobel facts that shaped M8

- An isolated ±30 impulse on flat ground answers 60 in the eight pixels around it and 0 at its centre. That is twice the amplitude and below `t-edge` 64. Sparse salt-and-pepper at this amplitude would not swell a candidate-derived mask at this threshold.
- A perfect checkerboard answers 0: both Sobel kernels sum to zero against it. Only pixels whose 3x3 neighbourhood the pattern does not fill can answer.

M8's noise is therefore sixteen 2x2 clumps of one sign. Each clump's four pixels are themselves edge pixels, at 180, so the candidate-only and union masks swallow all 64. The impulses are still ±30 and still cover 6.25% of one flat tile.

### 5.5 `t-edge` and the ramp

The M7 ramp's largest gradient is 4. At `t-edge` 64 the ramp has 0 edge pixels. At `t-edge` 4 the mask covers 8192 of 16384 pixels. The suite asserts both, so a retune that lowers `t-edge` to the ramp's own gradient fails.

## 6. The suite goes red when the model is broken

Each row patches the module and runs the suite. The patches are scratch and are not committed.

| Broken model | Checks that go red |
|---|---|
| Edge tier with mean 200, outliers 90%, tile mean 200 | M1, M2, M3 at 1px, M3 at 2px, M9 across the edge: 5 mutants not killed |
| `t-edge` 4, the ramp's own gradient | M7 both bands: the edge population is 50% of the ramp |
| Dilation radius 3 | M6 +3, M6 +4, M8: changed pixels inside the edge population |
| No dilation | M2, M3 at 1px, M3 at 2px, M5, M6 +3, M6 +4 |
| Gradient one tap short beside each frame border | the gradient self-check, and both M7 rows |
| Tile caps never fire | M2, M9 interior, M9 across the edge |
| None, the suite as committed | 0 |

Through `selftest()` itself, the lax edge tier prints `M1-M9 mutation suite: 8 of 13 mutants in 9 classes`, then `selftest FAIL`, returns 1, and the process exits 1.

## 7. For the Architect

1. **The scaffold.** Confirm `SOBEL_SCAFFOLD` as scaffolding, or give provisional numbers. The suite changes in one place either way.
2. **No guardrail is modelled.** G3's shift-sensitive guardrail is unpinned and undesigned here. With 5.1 in view, the guardrail or the edge tier has to be tight enough for 5.2.
3. **Edge tier vocabulary.** The scaffold has mean, outlier share, tile mean and area. Tile outliers stay at four times the outlier share, as `judge()` already does for the pinned tiers. There is no p99 and no max, because an AA-tolerant bound on either is a number I would have invented. The specification lists both.
4. **Flat frames are judged two ways.** M6 to M8 are judged whole under G4, and again split with a strict interior. The second reading is the specification's "strict interior". Both must fail, and both do.
5. **Runtime.** The selftest went from under a second to about 11 s, and M9 at 1080p causes it. At 960x540 every frame-wide bound would still pass, with mean 0.126 and outliers 0.049%. I estimate about 4 s for that and have not measured it.
6. **Border pixels carry no gradient.** The specification does not say. This is Skia Gold's rule and the tighter one for the mask.

## 8. Notes on the brief

- **Specification file.** The brief points at `1797724100002-gemini-desktop-skia-sobel-internals` for the recommended specification. That file holds the retrieval status and Q1 to Q5 only. The mask derivation, the two-population bounds and the M1-M9 table are in `1797723000002-gemini-desktop-sobel-comparator.gemini-4-neon.findings.md`. I implemented from that one.
- **Selftest contents.** The brief lists mask-coverage and InfoQueue synthetic checks in the selftest. On master the selftest has neither. The oracle-mask row is in `compare()`, as "Strict deterministic samples", and the InfoQueue validation is `warp_queue()`, also in `compare()`. Neither is changed.
- **Base.** The worktree was created at `cef6bfbce`. Master moved 26 commits during the round, and one of them changed `tools/p3-replay.py` for the WARP lane. I rebased the single commit onto `23aae43a0`. The rebase was conflict-free and sections 1 to 6 were re-run on the rebased file.
- **Choices inside the rows.** M3 moves an object, not the whole frame. M4 corrupts a block and does not shift the siting, which the earlier siting case already covers. M1 recolours the reference Sobel pixels, which for a straight boundary is one pixel each side. The Sobel norm is L1, where the specification allows L1 or L2.
- **One decoder inside the selftest.** M4 and M5 carry a 15-line BT.601 nearest-neighbour NV12 to RGB decode, for the decoded-RGB witness. It reads no fixture tooling. The per-plane comparison needs no decoder.

## 9. Not verified

- The selftest under Python 3.12 on shiva. The file parses under the 3.9 grammar and ran on 3.9.6.
- `compare` on a replay directory. Its code is unchanged and the worktree holds no replay directory.
- No GPU lane was run. None is in scope.
- No `pyflakes`. It is not installed here.

## 10. Artifacts

| What | Where |
|---|---|
| Commit | `156668871` `test(p3): sobel m1-m9 mutation suite for the comparator selftest`, on `origin/feat/sobel-mutation-suite`, one commit ahead of master `23aae43a0` |
| Changed file | `tools/p3-replay.py`, sha256 `3d338cf82773c8a1524f7eaf4a7c2f27bec76e3eca64931ef89d6e86d1d1e7a6` at that commit |
| Scratch, git-ignored | `target/sobel/` in the worktree: `rebased1.log` (final default run), `rebased2.log` (manifest run), `base.log` (master's selftest), `meta.log`, `evidence.log`, `facts.log`, `cli_fail.log`, and the scripts `meta.py`, `evidence.py`, `facts.py`, `lint.py` |

## 11. To re-run or retune

```
python3 tools/p3-replay.py selftest
python3 tools/p3-replay.py DIR selftest      # DIR holds a manifest with the pinned tiers
```

A retune edits `SOBEL_SCAFFOLD` and runs the selftest. A mutant that survives prints `FAIL <name>, NOT killed as required` and names the bound that held. The checks go by bound name, so a tier that renames or drops a bound needs the matching entry in the `mutations` list. For a union-mask proposal under G5, change what `edge` is for each mutant. M8 asserts that its noise lies outside the reference population and inside both the candidate-only and the union populations.
