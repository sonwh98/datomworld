Created-GMT: 2026-12-27 18:58:04 GMT
Created-Local: 2026-12-28 01:58:04 +07
Coding-Agent: qwen
Session-ID: 340b2b4c-7bb1-4ce5-bf37-ec7262c1c438

# Task: Apply TeX Boxes, Glue & Penalties Layout Spec Amendments to `dao.star.v3.md` and `dao.gui.v2.md`

Role: Scoped / Subagent (Documentation & Specification Editor)

Implementers:
- Model: qwen4-max | Assigned: 2026-12-28 01:58:04 +07 | Status: active | Rationale: Cross-family doc editor (Qwen) applying the Codex Lead System Architect's TeX layout kernel ruling + Owner's two visual-craft additions (cap-height optical centering & fractional DPI pixel-grid snapping) so the Codex Architect can verify the diff cross-family.

## Authorized Files (Bounded Write Scope — 2 Docs Only)

You may edit **ONLY** these 2 files inside `/Users/sto/workspace/datomworld-tex-layout-spec`:
1. `docs/design/dao.star.v3.md`
2. `docs/design/dao.gui.v2.md`

Do **NOT** edit any source files (`src/`), test files (`test/`), `yang.html.md`, or any other files. Do **NOT** run `git commit`, `git push`, or `git merge`.

## Source of Truth to Apply

Read the Lead System Architect ruling at:
`/Users/sto/workspace/datomworld/collab/dao-star/1798397133000-architect-tex-boxes-glue-layout-design.gpt-6.3-astra.findings.md`

Apply **all** surgical amendments specified in §7 and §8 of that ruling, **PLUS** the Owner's two ratified choices & visual-craft additions (from `public/chp/blog/humble-ui-and-datom-world.blog`):

1. **Owner Ratification 1 (Paragraph-plan custody):** Pin the selected line-break plan as a **derived Stage 3 plan** accompanying World emission (keeping Layer 1 `dao.postgraphics` schema untouched, no glue/penalties/line-plans in Layer 1).
2. **Owner Ratification 2 (Bounded Knuth–Plass):** Pin **bounded Knuth–Plass DP with deterministic greedy fallback + diagnostic** for read-only prose (`:gui/rich-text`, cards, docs), and **incremental greedy** (freezing completed lines preceding the edit/IME boundary) for active text inputs (`:gui/text-input`, `:gui/text-area`).
3. **Visual Craft Addition 1 (Cap-height optical centering):** Include pinned font **`cap-height`** metrics alongside typographic `(height, depth)` ascent/descent in Stage 3 text box metrics so buttons, badges, and single-line controls can optically center text on cap-height rather than em-square/ascender+descender bounds.
4. **Visual Craft Addition 2 (Fractional DPI physical pixel-grid snapping):** Keep logical layout deterministic at `1e-6` ties-to-even rounding, and specify final **physical pixel-grid edge snapping** (`round(coord * dpi-scale) / dpi-scale`) at physical placement time for fractional scales (`1.0, 1.25, 1.5, 1.75, 2.0, 2.5`) so 1px borders, dividers, and text baselines never blur.

### Specific Sections to Update
- **`docs/design/dao.star.v3.md`:**
  - §2.2: Clarify `:gui/spacer` expansion into an empty flexible canonical child.
  - §2.3 Layout & structure: Retain existing semantic primitives and `BoxConstraints`; explicitly identify packing tuples, selected break plans, cap-height/baseline measurements, and physical pixel-grid snapping as downstream Stage 3 derivations.
  - §2.3 Text editing: Retain `DocumentFilter` and `NavigationFilter` and specify the explicit editing transaction order, composition/preedit semantics, and undo-group break boundaries.
  - §2.4 Layout & Virtualization: Replace the `:content-bias` + `:baseline-offset` paragraph with the TeX boxes/glue/penalties baseline-first packing model, cap-height optical centering, fractional DPI pixel-grid snapping, width-dependent directed sizing, bounded Knuth–Plass vs. incremental greedy paragraph policy, and derived Stage 3 paragraph plan pinned between measurement and realization; preserve the $O(N)$ / $O(\log N)$ / $O(\log N + V + \text{overscan})$ virtualization complexity contract.
  - §3 Negative Contract: Add a row excluding TeX tuples (`:box`/`:glue`/`:penalty`), glue orders, penalty costs, measured glyph runs, cap-height/pixel-snapped coordinates, and peer-specific line plans from Stage 2 `dao.gui`.
  - §5 `star3-2`: Update the `star3-2` deliverable and gates to reflect the TeX layout kernel, subslices `star3-2a`..`star3-2f`, and falsifiable gates `G1`–`G7` (including cap-height optical centering and fractional DPI edge snapping in `G2`/`G4`).
- **`docs/design/dao.gui.v2.md`:**
  - §3.1: Add the normative internal Stage 3 TeX tuple grammar (`[:box id width height depth]`, `[:glue natural stretch stretch-order shrink shrink-order]`, `[:penalty width cost flagged?]`), pure function surface (`set-glue`, `hpack`, `vpack`, `break-lines`, `build-index`, `update-extent`, `window`), baseline-first propagation rules (retiring standalone `:baseline-offset`), cap-height optical centering, fractional DPI pixel-grid snapping, and primitive lowering onto boxes/glue (with $O(n \log n)$ bounded flex/grid allocation).
  - §3.2–3.3: Update variable-height virtualization to the balanced persistent chunk tree (`O(N)` cold build, `O(log N)` lookup/replacement, `O(log N + V + overscan)` window enumeration, `[stable-row-id intra-row-offset]` anchor preservation, invalidation dependencies).
  - §4: Update `:shape-text` to the two-step conceptual seam (shape/analyze → immutable facts; realize selected lines), bounded Knuth–Plass vs. incremental greedy breaking, derived Stage 3 paragraph plan agreement, and transactional `dao.gui.text` editing (`DocumentFilter`/`NavigationFilter` + coalescing).
  - Preserve §9 (Inline Viewport Scene Contract) completely untouched!

## Required Output Format

Begin your final response with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: qwen
Session-ID: 340b2b4c-7bb1-4ce5-bf37-ec7262c1c438
```

Then provide a concise checklist mapping each amendment item to exact `file:line` ranges in `dao.star.v3.md` and `dao.gui.v2.md`.
