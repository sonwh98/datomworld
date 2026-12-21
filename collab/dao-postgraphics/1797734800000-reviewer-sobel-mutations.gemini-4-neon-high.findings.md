Completed-GMT: 2026-12-21 18:59:00 GMT
Completed-Local: 2026-12-22 01:59:00 +0700
Coding-Agent: agy
Model: Gemini 4 Neon (High)

# Cross-family review — Sobel M1–M9 mutation suite (merged `8879c7083`)

**Verdict: READY** — **0 P0**, **0 P1**, **4 P2**, **6 P3**.

Merge `8879c7083` (`tools/p3-replay.py` selftest additions from `156668871`, authored by GLM-5.4) faithfully pre-positions gate G1's M1–M9 mutation suite as selftest-only scaffolding with zero production adoption (`compare()`, `metrics()`, `judge()`, and `src/` are untouched). All 13 mutants across the 9 defect classes implement their rows from the authoritative specification (`1797723000002` Q3 / §RECOMMENDED SPECIFICATION) and honor Architect Ruling 3 (G1–G5), every published metric in findings Tables 3–4 reproduces verbatim, and the two headline disclosures (unpinned `SOBEL_SCAFFOLD` constants; `<=2px` shifts geometrically unreachable by the interior population under `dilate(sobel(ref) >= T_edge, r=1)`) are mathematically verified. Four P2 hardening items (silent-pass hazard on missing `judged` keys, a hardcoded `True` in M8's `facts`, unexercised `area-percent` failure coverage, and G3's unmodeled shift guardrail) plus six P3 precision/code nits are logged for follow-up prior to or at Sobel adoption.

---

## Independent verification executed

- **Git & non-adoption audit**: verified `git show --stat 8879c7083`, `git diff -U3 5905fe7db..8879c7083 -- tools/p3-replay.py`, and `git diff --stat 23aae43a0..8879c7083 -- tools/p3-replay.py`. Confirmed only 2 files changed (`tools/p3-replay.py` +382/-2 and the author's findings file), zero `src/` changes, and `tools/p3-replay.py` sha256 `3d338cf82773c8a1524f7eaf4a7c2f27bec76e3eca64931ef89d6e86d1d1e7a6` matches findings §10 verbatim.
- **Selftest & Python 3.9 check**: ran `python3 tools/p3-replay.py selftest` on Python 3.9.6 (exit 0, ~10 s, 7 baseline cases + 9x7 gradient probe + 13/13 mutants killed, `selftest PASS`), plus `py_compile.compile` and `ast.parse(..., feature_version=(3, 9))` (clean).
- **Metric & table audit**: instrumented `metrics()` in memory (read-only) to dump all 33 `metrics()`/`judge()` evaluations across M1–M9 and cross-checked every cell of findings Tables 3 and 4 (100% match to reported precision).
- **Geometry & sensitivity meta-tests**: independently ran in-memory mutations against `sobel_mutations()` verifying:
  - lax edge tier (`mean=200, outliers=90, tile-mean=200`) -> `rc=5` (M1, M2, M3 1px/2px, M9 across fail, matching §6);
  - `t-edge=4` -> `rc=2` (M7 4/255 & 8/255 fail, matching §6);
  - `t-edge` in `{5, 10, 20}` -> `rc=0` (see P3-4);
  - `area-percent=100` -> `rc=0` (see P2-3);
  - `tiers={"tight": DEFAULT_TIERS["tight"]}` (omitting `"loose"`) -> `rc=0` with M8 still printing `RGB/unmasked/loose pass` (see P2-1);
  - shift reachability on both the vertical bar, a 2D 64x64 square with corners, and a 45° diagonal edge under `dilate(sobel(ref) >= 64, r=1)` (confirmed 0 interior pixels for all Chebyshev shifts `max(|dx|, |dy|) <= 2`).

---

## Checklist summary

| # | Area | Status | Notes |
|---|---|---|---|
| 1 | **Adoption-gate fidelity (CRITICAL)** | **PASS (2 P2)** | All 13 mutants faithfully implement M1–M9 from `1797723000002` and honor G1–G5 (ref-only per-channel RGB Sobel + 1px dilation; two-population bounded tiers; NV12/flat never masked; strict `<=2/255` never loosened; no mutant killed only by an unnamed bound). `area-percent` failure path is untested (**P2-3**) and G3's unmasked shift guardrail is unmodeled (**P2-4**, honestly disclosed). |
| 2 | **No adoption** | **PASS** | `compare()`, `metrics()`, `judge()`, native/jolt/warp paths, and `src/` are untouched. `SOBEL_SCAFFOLD` is read only at `tools/p3-replay.py:511` inside `sobel_mutations()` and documented as unpinned scaffolding. |
| 3 | **Kill assertions** | **PASS w/ hardening (2 P2, 1 P3)** | Multi-constraint checks (pixel placement, row-named bound failure, clean populations, forbidden-derivation swallows) work accurately under pinned tiers. `judged.get(key)` silently passes on missing keys (**P2-1**) and M8's `facts` growth check hardcodes `True` (**P2-2**). |
| 4 | **Honest disclosures** | **PASS (3 P3 nits)** | Both headline caveats are mathematically sound and verified; all Table 3/4 metrics and §6 numbers reproduce 100%. Three documentation precision nits (**P3-1**, **P3-2**, **P3-3**) plus one M7 calibration note (**P3-4**). |
| 5 | **Code quality** | **PASS (2 P3 nits)** | Separable `sobel()`, padded `dilate()`, disjoint population split, and Python 3.9.6 compatibility are clean and verified. Minor hardcoded `tile=32` assumptions (**P3-5**) and missing `min_edge_count` / input validation nits (**P3-6**). |

---

## Severity-ranked findings

### P0 — Blockers
None.

### P1 — Must fix before merge
None. All critical adoption-gate, non-adoption, and kill-integrity checks hold under the pinned tiers.

### P2 — Hardening recommended (before or at Sobel adoption)

#### P2-1 · `passes` and `clean` checks silently treat missing `judged` keys as passing (`tools/p3-replay.py:790-791, 809-814`)
In `sobel_mutations()`:
- Line 809 checks `all(not judged.get(key) for key in mutant["passes"])`. When `key` is absent from `judged`, `judged.get(key)` returns `None`, and `not None` evaluates to `True`.
- Line 813 checks `not bounds & names_of(key)`, where `names_of(key)` returns `set()` when `key` is missing from `judged`.

Reproduced live: invoking `sobel_mutations(2, 32, {"tight": DEFAULT_TIERS["tight"]})` (without `"loose"`) still exits with 0 failures, and M8 (`tools/p3-replay.py:711`, which hardcodes `("RGB", "unmasked", "loose")` in `passes`) prints `RGB/unmasked/loose pass` even though `"loose"` was never evaluated. Under the current pinned tiers (`tight` and `loose`), every key in `passes` and `clean` is present, so no current check is vacuous; however, any future typo in a `passes`/`clean` key or a custom manifest with renamed tiers will silently pass instead of failing.

**Fix:** Require `key in judged` in both checks (`all(key in judged and not judged[key] for key in mutant["passes"])` and `key in judged and not (bounds & names_of(key))`), and guard M8's `"loose"` check on `"loose" in tiers` (or assert `"loose" in tiers` up front).

#### P2-2 · M8 `facts` entry hardcodes `True` instead of asserting mask-area growth (`tools/p3-replay.py:714-715`)
```python
facts=[(f"the noise grows the candidate's own edge population to "
        f"{sum(noisy_edge) / sum(bar_edge):.1f} times the reference's", True)],
```
Every other `facts` entry in the suite is a real boolean predicate (`not any(ramp_edge)`, `sum(low_edge) * 2 == ramp_count`, `not any(sobel([y_flat], size))`), whereas M8 hardcodes `True` — turning a claimed assertion into a print-only no-op. M8's actual kill is still enforced by `lands="interior"`, `fails=strict_leak`, `passes`, and `hidden` (which proves `noisy_edge` swallows all 64 exterior noise pixels), so the mutant is not vacuously killed, but the growth fact itself is unchecked.

**Fix:** Replace `True` with `sum(noisy_edge) > sum(bar_edge)` (and guard division against zero if `bar_edge` were ever empty).

#### P2-3 · Edge `area-percent` cap (`|E|/N <= T_area`) is computed but never tested as a failure (`tools/p3-replay.py:776-779`)
Lines 776–779 append `f"area {coverage:.6g} > {edge_tier['area-percent']}"` when edge coverage exceeds `20%`, honoring G3's edge-area cap structurally. However, every masked mutant in M1–M9 has edge coverage `<= 6.25%` (`0%`–`6.25%`). Verified live: setting `SOBEL_SCAFFOLD["edge tier"]["area-percent"] = 100` (or deleting lines 777–779) still passes 13/13 (`rc=0`).

**Fix:** Add a small selftest check (alongside the 9x7 gradient probe or as an explicit negative check on a high-frequency reference frame whose edge mask exceeds `area-percent`) verifying the area cap fires when exceeded.

#### P2-4 · G3's unmasked shift-sensitive guardrail is unmodeled (disclosed adoption dependency)
Architect Ruling 3 (G3) requires the edge tier to be paired with *"an unmasked shift-sensitive guardrail (itself falsifier-tested)"*, and `1797723000002` §2 names it as the mechanism to kill M3's 2px geometry shift. As GLM-5.4 honestly discloses (§5.1, §7.2), no guardrail is modeled here, so M3's 2px kill currently relies solely on `SOBEL_SCAFFOLD["edge tier"]` (`mean=16`, `tile-mean=32`). Because G3 explicitly leaves guardrail choice and edge-tier constants unpinned until adoption, this is not a defect in the pre-positioning round, but it remains a mandatory adoption-time gate item: any Sobel adoption proposal must wire and falsifier-test the shift guardrail (and re-run M1–M9 against it).

---

### P3 — Minor nits & calibration notes

#### P3-1 · Unverified Skia Gold border-handling attribution (`findings §2, §7.6`)
Findings §2 states *"A frame-border pixel carries no gradient, as in Skia Gold"* and §7.6 repeats *"This is Skia Gold's rule and the tighter one for the mask."* In `1797724100002` Q2 (which the author cites in §8), Skia Gold's `sobel.go` border handling is explicitly flagged **UNVERIFIED** because primary source retrieval was blocked. Zeroing border gradients is a sound, explicit choice for the model, but attributing it to Skia Gold goes beyond the verified evidence base.

#### P3-2 · Diagonal shifts in findings Table 5.1 are vacuously tested on a vertically invariant bar (`findings §5.1`)
Table 5.1 lists shifts `(2, 2)`, `(-2, -2)`, `(3, 3)`, and `(-3, 3)` on the M3 bar (`30 <= x <= 93` for all `y`). Because the bar spans the full frame height, vertical translation leaves every pixel unchanged, so `(2, 2)` is pixel-identical to `(2, 0)` (512 changed px) and `(3, 3)` to `(3, 0)` (768 changed px). Note: the underlying geometric claim — that no shift with `max(|dx|, |dy|) <= 2` reaches the interior under 3x3 Sobel + `r=1` square dilation — **is genuinely true** on 2D shapes as well (independently verified on a 64x64 square with corners: `0/504` interior for `(2, 2)` and `(-2, -2)`, and on a 45° diagonal: `0/502` for `(2, 2)`). Only the Table 5.1 fixture choice for the diagonal rows was vacuous.

#### P3-3 · "Flat frame" phrasing for M6 and M8 (`tools/p3-replay.py:669`, `findings §7.4`)
Line 669 comments `# M6-M8: a flat frame, judged whole (G4)...` and §7.4 says *"Flat frames are judged two ways. M6 to M8 are judged whole under G4, and again split with a strict interior."* M6 and M8 actually use `bar_frame` (which has high-contrast vertical edges and a 6.25% edge population) to test flat *interior tiles* adjacent to edges; only M7 (`ramp_frame`) has 0 edge pixels. Evaluating M6–M8 both whole and split is strictly stronger than either alone, so this is purely a wording nit.

#### P3-4 · M7 calibration sensitivity vs Skia production thresholds `10–20` (`tools/p3-replay.py:595-603`, `findings §5.5`)
On the spec's literal `64->96` over `256px` 8-bit ramp, the maximum 3x3 Sobel L1 gradient is `4`. Verified live: `t-edge = 5, 10, 20` all still pass M7 (`rc=0`); only `t-edge <= 4` trips M7. The author reported `4` accurately in §5.5 and §6 (no overclaim), and faithfully implemented the spec's exact ramp formula. For future adoption calibration, note that if G1 is expected to reject Skia-style `t-edge = 10..20` on smooth gradients under unnormalized L1 Sobel, a steeper gentle ramp (e.g., `0->255` over `256px`, gradient `8`, or `0->255` over `128px`, gradient `16`) will be needed alongside the `64->96` ramp.

#### P3-5 · Minor M9 assertion asymmetries & hardcoded `tile=32` layout (`tools/p3-replay.py:513, 576-581, 717-722`)
- M9 (across, L720–722) applies `clean=frame_wide` to `interior` (`tight`/`loose`) only, not to `("RGB", "edge", "edge tier")` `{"mean", "outliers"}` (even though edge mean `3.78 <= 16` and edge outliers `1.48% <= 8%` are both clean under `SOBEL_SCAFFOLD`).
- M9 (interior, L717–719) omits `passes={("RGB", "edge", "edge tier")}` (unlike M6–M8).
- Unlike the 7 baseline selftest cases (`side = tile * 4`), `sobel_mutations()` hardcodes `side = 128` and 32px tile coordinates (`32..63`, `64..95`); harmless for the pinned `tile = 32` manifest, worth noting if `selftest DIR` ever loads a non-32 tile size.

#### P3-6 · Minor defensive nits (`tools/p3-replay.py:468-484`, Spec Q4 `min_edge_count`)
- `sobel()` does not assert `len(plane) == width * height` (unlike `metrics()`), and assumes `width >= 2` (`[0] + [...] + [0]`).
- Spec Q4 notes per-32x32-tile edge caps are evaluated for tiles where `|E ∩ tile| >= min_edge_count`. Untouched `metrics()` has no `min_edge_count` floor; we verified all winning edge tiles in M1 (124 px), M2 (96 px), M3 (128 px), and M9 across (64 px) are well above any reasonable floor, so the suite is unaffected today, though production adoption should remember `min_edge_count` to avoid 1-pixel edge-grazing tile false positives.
- Note on wall time: `selftest` grew from `<1 s` to `~10 s` due to M9's four pure-Python 1080p `metrics()` passes (honestly disclosed in §1 and §7.5; acceptable for a selftest).
