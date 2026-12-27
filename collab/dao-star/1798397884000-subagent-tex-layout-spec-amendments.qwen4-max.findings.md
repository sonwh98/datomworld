All amendments are applied and verified. Final report:

```text
Completed-GMT: 2026-12-27 19:02:42 GMT
Completed-Local: 2026-12-28 02:02:42 Asia/Ho_Chi_Minh (+07)
Coding-Agent: qwen
Session-ID: 340b2b4c-7bb1-4ce5-bf37-ec7262c1c438
```

# TeX Layout Spec Amendments — Applied

Source of truth: `1798397133000-architect-tex-boxes-glue-layout-design.gpt-6.3-astra.findings.md` (§7–§8) + Owner ratifications 1–2 and visual-craft additions 1–2 (per dispatch and `humble-ui-and-datom-world.blog`). Only the 2 authorized docs were edited; no commits/pushes; no `src/`, `test/`, `collab/`, or `yang.html.md` changes. Clock read via timeapi.io (no shell/monitor in this session); brief's Created-GMT 18:58:04 precedes completion 19:02:42 — timeline consistent, no drift.

## Checklist — `docs/design/dao.star.v3.md` (195 → 200 lines)

| Amendment | Location |
|---|---|
| Status provenance note (amendments + 4 Owner decisions) | `dao.star.v3.md:3` |
| §2.2 `:gui/spacer` → empty flexible canonical child (elastic `:flex` intent → Stage 3 elastic glue; stays Stage 1 syntax, no new Stage 2 primitive) | `dao.star.v3.md:92` |
| §2.3 Layout & structure: primitives/`BoxConstraints` retained; packing tuples, selected break plans, glyph runs, cap-height/baseline measurements, pixel-snapped coords declared downstream Stage 3 derivations | `dao.star.v3.md:100` |
| §2.3 Text editing: filters retained; explicit transaction order (event → proposal → filters → canonical transition → undo-group → paragraph invalidation → layout/caret); composition/preedit semantics (provisional preedit, one entry per commit, clipboard origin); full undo-group boundary list | `dao.star.v3.md:105` |
| §2.4 TeX boxes/glue/penalties baseline-first packing; `:baseline-offset` retired (compat projection); `:content-bias` demoted to derived dependency info; v1 three-pass not the normal algorithm | `dao.star.v3.md:120` |
| §2.4 Cap-height optical centering (Owner addition 1) | `dao.star.v3.md:121` |
| §2.4 Fractional DPI pixel-grid snapping `round(coord * dpi-scale) / dpi-scale`, scales 1.0–2.5, logical `1e-6` preserved (Owner addition 2) | `dao.star.v3.md:122` |
| §2.4 Width-dependent directed sizing; one final paragraph layout per resolved width | `dao.star.v3.md:123` |
| §2.4 Bounded Knuth–Plass + greedy fallback/diagnostic (read-only) vs incremental greedy with frozen prefix (inputs) — Owner ratification 2; derived Stage 3 paragraph plan pinned between measurement and realization, accompanying World emission, Layer 1 untouched — Owner ratification 1 | `dao.star.v3.md:124` |
| §2.4 Virtualization: balanced persistent chunk tree, seek-once window enumeration, `[stable-row-id intra-row-offset]` anchor correction, expanded invalidation deps; **O(N)/O(log N)/O(log N + V + overscan) contract preserved verbatim** | `dao.star.v3.md:125` |
| §3 Negative Contract: new row excluding TeX tuples, glue orders, penalty costs, glyph runs, cap-height metrics, snapped coords, peer-specific line plans from Stage 2 | `dao.star.v3.md:156` |
| §5 `star3-2`: new deliverable, subslices `star3-2a`–`star3-2f` (no renumbering of star3-3–5), gates **G1–G7** with cap-height centering in G2 and fractional DPI edge snapping in G4; `<1 ms` retained as pinned benchmark gate with full publication requirements | `dao.star.v3.md:197` |

## Checklist — `docs/design/dao.gui.v2.md` (400 → 497 lines)

| Amendment | Location |
|---|---|
| Status provenance note | `dao.gui.v2.md:3` |
| §3.1 normative kernel intro (constraints/packing/breaking separation; pure Stage 3 derivations) | `dao.gui.v2.md:60` |
| §3.1 tuple grammar `[:box …]`/`[:glue …]`/`[:penalty …]`, order ranking `0 < :fil < :fill < :filll`, `:forced`/`:forbidden`, validation rules | `dao.gui.v2.md:62–80` |
| §3.1 pure surface `set-glue`/`hpack`/`vpack`/`break-lines`/`build-index`/`update-extent`/`window`; `layout/box` not overloaded; purity + `1e-6` ties-to-even + safe numeric range | `dao.gui.v2.md:82–94` |
| §3.1 packing arithmetic (Δ/order/ratio, shrink cap, badness, over/underfull diagnostics, result map, linear complexity) | `dao.gui.v2.md:96–108` |
| §3.1 baseline-first propagation (7 rules, `(12,3)+(16,0)→(16,3)`); standalone `:baseline-offset` retired | `dao.gui.v2.md:110–120` |
| §3.1 cap-height optical centering (Owner addition 1) | `dao.gui.v2.md:122` |
| §3.1 fractional DPI pixel-grid snapping (Owner addition 2) | `dao.gui.v2.md:124` |
| §3.1 width-dependent directed sizing + content-bias as derived dependency info | `dao.gui.v2.md:126` |
| §3.1 primitive lowering table (incl. spacer/wrap/grid/stack/gap/align/BoxConstraints), alignment-glue weights, HTML peer symmetry + parity-fixture/zero-dependency statement | `dao.gui.v2.md:128–143` |
| §3.1 bounded flex/grid allocation: freeze/redistribute, track resolution, **O(n log n)** sorted-saturation allocator, unconstrained case linear | `dao.gui.v2.md:145` |
| §3.2 balanced persistent chunk tree: O(N) cold build, O(1) fixed lookup, O(log N) offset↔row/replacement, O(log N + V + overscan) seek-once enumeration, O(M log N) batch note | `dao.gui.v2.md:151` |
| §3.2 measured `height + depth` + row spacing; exact vs estimated totals | `dao.gui.v2.md:152` |
| §3.2 `[stable-row-id intra-row-offset]` anchor preservation + clamped offset correction via application-owned state path | `dao.gui.v2.md:153` |
| §3.2 invalidation dependencies (dataset/order, row identity/content, width, font/shaping, style, visibility/managed) | `dao.gui.v2.md:154` |
| §3.3 extent index threaded through `cache-in`/`:cache-out` as evictable derivation (historical v6/v7 cache-layer mechanics untouched) | `dao.gui.v2.md:160` |
| §4 two-step `:shape-text` seam (shape/analyze → immutable facts; realize selected lines), cluster/bidi rules, capability refusal, `:measure-text` retained, ABI effects boundary | `dao.gui.v2.md:168` |
| §4 bounded Knuth–Plass policy (demerit formula, initial policy map, O(B×K) budget, deterministic tie-break/fallback) vs incremental greedy — Owner ratification 2 | `dao.gui.v2.md:169` |
| §4 incremental greedy frozen-prefix editing + IME preedit preservation + declared mode transitions | `dao.gui.v2.md:170` |
| §4 pinned derived Stage 3 paragraph plan, measurement/realization agreement, Layer 1 untouched, v11-process escape hatch — Owner ratification 1 | `dao.gui.v2.md:171` |
| §4 transactional `dao.gui.text` (transaction order, both filters, coalescing boundaries, preedit/commit, clipboard origin, scalar offsets) | `dao.gui.v2.md:173` |
| **§9 Inline Viewport Scene Contract — completely untouched** (verified verbatim, now at lines 233–497; all 97 inserted lines precede it) | `dao.gui.v2.md:233–497` |

## Scope notes for the orchestrator

- **Ruling §7 `yang.html.md` item not applied to that file** — the dispatch's bounded write scope explicitly forbids editing `yang.html.md`. Its substance (parity fixture + exclusion of visual packing dependencies) is instead recorded in `dao.gui.v2.md:143` and gate G7/star3-2f (`dao.star.v3.md:197`). A separate dispatch is needed if `yang.html.md` itself must carry the exclusion.
- Historical v1 (`dao.gui.md`) left intact; no supersession pointer needed (v2 already declares evolution from v1).
- **Verification:** documentation-only change; no code/tests touched, so no test gates apply. None were run (no shell available in this session). Verified by full re-read: §9 byte-identical, tables/fences well-formed, no stale `:baseline-offset`/`:content-bias` requirements remain (only the intentional retirement/derived-info statements), cross-references between the two docs consistent. Nothing committed or pushed — staging/commit remains the orchestrator's authority.
