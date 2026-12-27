All five fixes verified in place; §9 boundary unchanged (still at line 233, file length identical — every r2 edit was a single-line replacement at line ≤197). Final report:

```text
Completed-GMT: 2026-12-27 19:07:51 GMT
Completed-Local: 2026-12-28 02:07:51 Asia/Ho_Chi_Minh (+07)
Coding-Agent: qwen
Session-ID: 340b2b4c-7bb1-4ce5-bf37-ec7262c1c438
```

# R2 Corrections — All 5 Defects Fixed

Source: `1798398285000-architect-tex-boxes-glue-layout-design-r2.gpt-6.3-astra.findings.md` §1. Only the two authorized docs edited; no commits/pushes; `dao.gui.v2.md` §9 untouched. Clock via timeapi.io (no shell in session); completion 19:07:51 GMT follows the r2 ruling's 19:05:34 GMT — timeline consistent.

## Checklist

| # | Sev | Defect → Fix | Location |
|---|---|---|---|
| 1 | HIGH | Demerit formula now `D = (L + b)² + P(p) + F + A` with `P(p)` = `p²` (nonnegative costs), `−p²` (negative costs), `0` (forced breaks); explicit clause that the `(L + b)²` line term applies to every selected break including forced — a forced break can no longer score zero regardless of line badness | `dao.gui.v2.md:169` |
| 2 | HIGH | Approximate-result alternative removed: when the bound removes viable alternatives or the transition budget is exhausted, the implementation **falls back deterministically to greedy with a diagnostic** — now consistent with the Owner ratification and `dao.star.v3.md:124` | `dao.gui.v2.md:169` |
| 3 | MED | Baseline propagation corrected: columns and stacks propagate the first eligible baseline; **baseline-aligned grid rows compute maximum ascent and depth across participating cells** — matches `dao.gui.v2.md:118` | `dao.star.v3.md:120` |
| 4 | MED | Exact/estimated totals reconciled: scroll-content height is exact for an exact index, an explicitly identified estimate for an estimated index (line 150); exact index maintains exact total of known extents, estimated index keeps its estimate explicitly identified and distinct, valid only with specified approximation, **deterministic correction, anchor preservation**, and invalidation semantics (line 152) | `dao.gui.v2.md:150`, `dao.gui.v2.md:152` |
| 5 | MED | Snapping semantics tightened in all three sites: **ties-to-even** physical rounding (`round-to-even(coord * dpi-scale) / dpi-scale`), applied **after composition into device coordinates** to **axis-aligned geometry**, with **shared snapped boundaries** between adjacent elements; sharpness guarantee scoped to supported pixel-aligned geometry (no claim under arbitrary transforms); **G4 now includes half-pixel ties** resolved ties-to-even | `dao.gui.v2.md:124`, `dao.star.v3.md:122`, `dao.star.v3.md:197` (G4) |

## Verification

- Stale-phrase sweep across both docs: zero remaining occurrences of `marked approximate`, bare `round(coord * dpi-scale)`, `columns/stacks/grid rows`, or `exact scroll-content height`; all 7 grep hits are the corrected text (plus the unchanged logical-rounding rule at `dao.gui.v2.md:94`).
- All edits were single-line replacements at line ≤197; file lengths unchanged (`dao.gui.v2.md` 497 lines, `dao.star.v3.md` 200 lines); §9 still spans lines 233–497 with heading positions identical to the r1-verified state — byte content untouched.
- Documentation-only change; no code/tests touched, no gates run (none applicable; no shell available). Commit sign-off remains the architect's/orchestrator's authority — nothing staged or committed.
