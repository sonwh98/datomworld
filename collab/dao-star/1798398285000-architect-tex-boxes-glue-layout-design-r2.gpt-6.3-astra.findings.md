Completed-GMT: 2026-12-27 19:05:34 GMT
Completed-Local: 2026-12-28 02:05:34 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: 01a2b8d2-e154-7133-9c8c-13a816f97e1c

# Architect Verification — TeX Layout Specification

**VERDICT: CHANGES REQUIRED — Architect commit sign-off withheld.**

Reviewed the actual working-tree diff on `docs/tex-layout-spec` against `2d0828e36`. Qwen incorporated the architectural ruling comprehensively, including both Owner ratifications and both visual-craft additions. Five specification defects remain.

## 1. Remaining defects

| Severity | File:line | Issue | Required fix |
|---|---|---|---|
| HIGH | `dao.gui.v2.md:169` | The demerit formula ambiguously drops the base line demerit for negative and forced penalties. An implementation could incorrectly score a forced break as zero regardless of line badness. | State `D = (L + b)² + P(p) + F + A`, where `P(p)` is `p²` for nonnegative costs, `−p²` for negative costs, and `0` for forced breaks. |
| HIGH | `dao.gui.v2.md:169` | The normative paragraph policy permits an approximate result **or** greedy fallback after pruning. This contradicts the Owner-ratified deterministic greedy fallback and the corresponding `dao.star.v3.md:124` requirement. | Require deterministic greedy fallback with a diagnostic when viable alternatives are discarded or the transition budget is exhausted. Remove the approximate-result alternative. |
| MEDIUM | `dao.star.v3.md:120` | Grid rows are described as propagating the first eligible baseline, conflicting with the maximum ascent/descent rule in `dao.gui.v2.md:118`. | State that columns and stacks propagate the first eligible baseline, while baseline-aligned grid rows compute maximum ascent and depth across participating cells. |
| MEDIUM | `dao.gui.v2.md:150–152` | The existing unconditional exact scroll-content height requirement conflicts with the newly admitted estimated extent strategy for unseen rows. | Require exact totals for exact indexes and explicitly identified estimated totals with deterministic correction and anchor preservation for estimated indexes. |
| MEDIUM | `dao.gui.v2.md:124`, `dao.star.v3.md:122,197` | Physical snapping uses unspecified `round`, which has different half-tie behavior across runtimes. The unconditional claim that snapping prevents all blur also exceeds what edge snapping guarantees under arbitrary transforms. | Specify ties-to-even physical rounding, snapping after composition into device coordinates for axis-aligned geometry, and shared snapped boundaries. Scope the sharpness guarantee to supported pixel-aligned geometry. Include half-pixel ties in G4. |

## 2. Verification matrix

| Amendment | Result |
|---|---|
| §2.2 Stage 1 spacer expansion | PASS |
| §2.3 unchanged semantic vocabulary | PASS |
| §2.3 transactional editing and both filters | PASS |
| Canonical box/glue/penalty grammar | PASS |
| Linear packing and deterministic logical rounding | PASS |
| Baseline-first composition | FIX REQUIRED |
| Width-dependent directed sizing | PASS |
| Bounded flex/grid allocation | PASS |
| Independent HTML Flexbox/Grid lowering | PASS |
| Owner-ratified derived Stage 3 paragraph plan | PASS |
| Owner-ratified bounded Knuth–Plass fallback | FIX REQUIRED |
| Incremental greedy editing and IME prefix stability | PASS |
| Immutable logarithmic extent index | PASS |
| Exact versus estimated extent semantics | FIX REQUIRED |
| Cap-height optical centering and G2 | PASS |
| Fractional DPI snapping and G4 | FIX REQUIRED |
| §3 negative contract | PASS |
| `star3-2a` through `star3-2f` | PASS |
| G1–G7 inclusion and subsequent slice numbering | PASS |
| Layer 1 World schema custody | PASS |

## 3. Mechanical verification

| Check | Result |
|---|---|
| Branch | `docs/tex-layout-spec` |
| HEAD | `2d0828e36` |
| Tracked modifications | Exactly the two requested design documents |
| `git diff --check` | PASS |
| Markdown link targets | PASS — all 26 resolve |
| Markdown table column consistency | PASS |
| Stage 2 TeX or physical-coordinate leakage | None |
| `dao.gui.v2.md` §9 through EOF | **PASS — byte-for-byte identical to `2d0828e36`** |

## 4. Architect disposition

The architectural direction is approved. All requested substantive additions are present. The remaining defects require localized wording and mathematical corrections, with no architectural redesign or additional Owner ratification required.

**Commit authorization remains withheld pending the five corrections and verification of the resulting diff.**

No files were edited during this review.
