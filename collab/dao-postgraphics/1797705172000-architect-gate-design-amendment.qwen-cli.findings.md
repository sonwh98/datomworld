
## 4. Ruling (4): apply-ready text

### 4.1 `docs/design/dao.postgraphics.v11.md` §9 — replace the "Three workloads" row (line 525) with:

```markdown
| Three workloads | Chrome and native render (A) nested stencil UI with outlined curved text, (B) animated skinned glTF PBR, (C) YUV planes plus 3D and overlapping UI. Include asymmetric orientation, near-plane and shadow probes. Parity probes pin `depth32float` for every non-stencil 3D, near-plane and shadow depth attachment; stencil passes keep `depth24plus-stencil8`. sRGB encode/decode uses the exact piecewise IEC 61966-2-1 curve with a bounded-error polynomial hi branch (≤ 2^-17 absolute), never WGSL `pow`. Use the offline bundles below and compare compute against CPU | Any workload-specific terminal change, wrong occlusion/order, or SDR sample error outside the pinned parity tiers below. Pin separate linear HDR tolerances before runs |
```

### 4.2 New paragraph after the §9 matrix (before or after "**P3 offline fixtures.**"):

```markdown
**SDR parity tiers.** Let d(p) be the per-pixel max per-channel absolute delta in 1/255 units on the encoded SDR frame, with matched transfer and alpha conventions. Strict probes — axis-aligned integer-snapped flat-color fills (including stencil-composited rects), affine NV12→RGB with matched chroma siting, range and filtering, and piecewise-exact sRGB ramps — and same-hardware cross-API-layer full-workload comparisons require zero outlier pixels: max d(p) ≤ 2/255 on every backend leg and against the CPU reference. Cross-hardware full-workload comparisons (peer and CPU reference) instead require all of: mean d(p) ≤ M; p99 ≤ P; fraction of pixels with d(p) > 2/255 ≤ F; and every non-overlapping 32×32 tile (edge tiles clipped) has tile mean ≤ T and tile outlier fraction ≤ 4F. Workload A: M = 1/255, P = 2/255, F = 0.5%, T = 4/255. Workloads B and C: M = 2/255, p95 ≤ 4/255, P = 8/255, F = 2%, T = 8/255. These tiers replace the zero-outlier max-delta for cross-hardware full frames because spec-compliant subpixel edge flips, 4× MSAA subsample flips and depth-resolve rounding produce 64–255/255 single-pixel deltas on valid implementations (architect ruling 1797705172000, grounded in the cross-backend parity findings 1797697445000). A display-linear FLIP mean ≤ 0.05 may be reported directionally but is not a gate.
```

### 4.3 `docs/design/dao.nao.wgpu.md` §9 — replace item 5 (lines 1004–1009) with:

```markdown
5. **Cross-host visual parity.** The v11 §9 workloads are nested stencil UI with outlined
   curved text, animated skinned glTF PBR and YUV planes plus 3D and overlapping UI. Parity
   probes pin `depth32float` for non-stencil 3D, near-plane and shadow depth attachments
   (stencil passes keep `depth24plus-stencil8`) and the exact piecewise sRGB curve with a
   bounded-error polynomial hi branch, never WGSL `pow`. Dedicated axis-aligned flat-fill
   and affine NV12→RGB probes, and same-hardware cross-API-layer comparisons, require
   deterministic SDR samples within 2/255 per channel with zero outlier pixels against the
   peer and available CPU reference, with matched transfer and alpha conventions under the
   same portable terminal. Cross-hardware full-workload comparisons use the v11 §9 SDR
   parity tiers (per-channel mean and percentile bounds, a bounded outlier-pixel fraction
   above 2/255, and a 32×32 tile local-error cap) instead of a zero-outlier max-delta.
   Unit 2 closes the Chrome leg. Cross-host parity stays open until the P3
   `dao.nao.wgpu.jolt` leg.
```

### 4.4 Consistency follow-ups outside §9 (flagged, not part of the requested row text)

These still say `≤2/255` and must be reconciled in the same amendment commit or the docs contradict themselves:

1. **wgpu §8.2, lines 919–921** — Unit-2 spot-check. Replace "the browser-leg ≤2/255 SDR Chrome spot-check" with "the browser-leg SDR Chrome spot-check at the v11 §9 parity tiers (strict ≤2/255 probes plus tiered full-workload bounds)". The **Unit-1** CPU-oracle NV12/P010 `≤2/255` (lines 914–915) is an affine strict probe — **keep unchanged** (correct per findings Q1e).
2. **v11 §8 P2 row (line 497)** — "run the three-workload Chrome spot-check at ≤2/255 SDR" → "run the three-workload Chrome spot-check at the §9 SDR parity tiers". The **P1 row's** "CPU-covered readbacks within 2/255" (line 496) covers frozen controlled traces already green — keep unchanged.
3. **`colour-facts.edn` `:tolerances`** — this ruling **ratifies** `:sdr-encoded-max-delta 2` as the strict-probe bound for the affine chain and pins the §9 tiers for composited C frames. The file is generated ("do not edit"); the ratification and any tier fields land via `tools/p3-fixtures/prepare.clj`. HDR proposed bounds still need P3 ratification.

## 5. Verification

**This dispatch changed no code and ran no gates** — it is a read-only ruling, and this session has no shell (`run_shell_command`/`monitor` absent), so nothing was executed. Verification of the eventual application:

1. **Text application:** after editing both docs, `grep -n "2/255" docs/design/dao.nao.wgpu.md docs/design/dao.postgraphics.v11.md` and reconcile every hit against §4.4 (Unit-1 affine probe and P1 frozen traces keep strict; Unit-2/P2/§9 move to tiers).
2. **Comparator implementation** (parity harness, P2/P3): implement d(p), mean/percentile/outlier-fraction and the 32×32 tile caps exactly as §4.2; pin the per-workload parameter table in the fixture manifest, not in ad-hoc test constants.
3. **Falsifier sanity checks** (must be run before the tiers are trusted):
   - Inject one 255/255 edge pixel into an otherwise identical B frame → tiered gate **passes** (within F), strict probe **fails** — confirms the deadlock is gone and strict probes stay strict.
   - Blank a 32×32 block (missing draw) → tile mean cap **fails** — confirms local regressions aren't diluted.
   - Apply a global +3/255 gamma shift → mean/p99 **fails** — confirms interior drift is still caught.
   - Run the affine NV12→RGB probe with mismatched chroma siting → strict probe **fails** — confirms the probe pins its conventions.
4. **Legs:** Chrome leg at Unit 2 (`dao.nao.wgpu.web` + portable terminal), native legs at P3 (`dao.nao.wgpu.jolt`); same-hardware M1 Pro Dawn-vs-Naga spot-check keeps zero-outlier ≤2/255 per findings Q4. Suite-scale runs go to shiva/jupiter per owner rulings, not the laptop.

## 6. Honest handback / blockers

- **Findings file not written:** `write_file`/`edit` are turned off in this session and no shell substitute exists; the report is delivered as chat text for the orchestrator to save at `collab/dao-postgraphics/1797705172000-architect-gate-design-amendment.qwen4-max.findings.md`.
- **Clock UNKNOWN:** no shell and `web_fetch` was confirmation-gated (non-interactive), so the header carries the session-context date with UNKNOWN time rather than a fabricated timestamp. The prompt's `Created-GMT: pending` gives no anchor either.
- **Skill tool unavailable:** `collab-prompt-dispatch` could not be invoked (confirmation-gated); its SKILL.md was read directly and followed.
- **Not read:** the sibling `1797705172000-architect-gate-design-amendment.qwen-cli.stdout.log` (a peer seat's output on this same dispatch) was deliberately not opened, to keep this ruling independent.
- **Open choice for the orchestrator:** the exact polynomial coefficients for the sRGB hi branch (minimax fit, error ≤ 2^-17) are an implementation detail for the shader seat; this ruling pins the error bound and the call sites, not the coefficients. If a workload later shows edge churn beyond F, the recorded fallback is Skia-Gold-style Sobel masking *plus* the count cap, not a looser global mean.
