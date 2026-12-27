Created-GMT: 2026-12-27 18:45:33 GMT
Created-Local: 2026-12-28 01:45:33 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)

# Task: Lead System Architect Design — TeX Boxes, Glue & Penalties Layout Kernel for `dao.gui.layout` & `star3-2`

Role: Lead System Architect

Implementers:
- Model: gpt-6.3-astra | Assigned: 2026-12-28 01:45:33 +07 | Status: active | Rationale: Architectural design reconciling `dao.gui.layout` and `dao.star.v3.md` `star3-2` with the TeX Boxes, Glue, and Penalties model in `public/chp/blog/why-game-engines-are-not-gui-toolkits.blog` before implementing `star3-2`.

## Owner Instruction

The Owner pointed to `public/chp/blog/why-game-engines-are-not-gui-toolkits.blog` ("Borrowing from TeX: Boxes, Glue, and Penalties as Pure Data") when reviewing `star3-2`, and authorized dispatching a Lead System Architect to redesign `dao.gui.layout` (and `star3-2` in `dao.star.v3.md`) around TeX boxes, glue, `(height, depth)` baselines, and Knuth-Plass penalties before code changes.

## Read First (Read-Only — Do Not Edit Any Files)

1. `docs/design/datom.world.md` & `docs/design/datom.world.abi.md`
2. `public/chp/blog/why-game-engines-are-not-gui-toolkits.blog` (especially "Borrowing from TeX: Boxes, Glue, and Penalties as Pure Data")
3. `docs/design/dao.star.v3.md` (especially §2.3, §2.4, §5 `star3-2`)
4. `docs/design/dao.gui.md`, `docs/design/dao.gui.v2.md`, `docs/design/yang.html.md`
5. Existing implementation:
   - `src/cljc/dao/gui/layout.cljc`
   - `src/cljc/dao/gui/text.cljc`
   - `src/cljc/yang/gui.cljc` (spot-check layout & text calls)

## Design Questions to Settle

Produce a concise, implementable architectural design & ruling covering:

1. **Pure-data TeX Box/Glue/Penalty kernel (`dao.gui.layout`):**
   - Canonical flat-data representation for **boxes** (`width`, `height` above baseline, `depth` below baseline), **glue** (`natural`, `stretch`, `shrink`, infinity order `0 | :fil | :fill | :filll`), and **penalties** (`width`, `cost`, `flagged?`, forced break `-\infty`, forbidden break `+\infty`).
   - Linear-time hbox/vbox packing algorithm (`set-glue` / badness / overfull & underfull diagnostics) as a pure `.cljc` function (portable across CLJ, CLJS, CLJD, Jolt; zero mutation, zero `array-map`, deterministic `1e-6` rounding).
2. **Unification with `dao.gui` primitives & `yang.html` symmetry:**
   - How `:gui/row`, `:gui/column`, `:gui/spacer`, `:gui/wrap`, `:gui/grid`, `:gui/stack`, and `BoxConstraints` (`:min-width`, `:max-width`, `:min-height`, `:max-height`) lower cleanly onto TeX boxes & glue in `yang.gui` (Stage 3 visual lowering), while `yang.html` lowers the **exact same semantic `dao.gui` IR** to CSS Flexbox/Grid without leaking TeX box/glue internals upward into Stage 2 `dao.gui` (preserving `dao.star.v3.md`'s negative contract).
   - How `(height, depth)` baseline-first composition supersedes bolted-on `:baseline-offset` and resolves wrapped content sizing cleanly.
3. **Knuth-Plass optimal line breaking vs. greedy breaking:**
   - Pure-data Knuth-Plass DP line-breaker over box/glue/penalty lists for read-only prose (`:gui/rich-text`, cards, docs), with bounded complexity and deterministic tie-breaking.
   - Explicit policy switch to **greedy line breaking** inside active text inputs (`:gui/text-input`, `:gui/text-area`) so typing never reflows lines above the caret.
   - Clean seam with host-pinned `:measure-text` / `:shape-text` capabilities (HarfBuzz/CoreText/monospace metrics produce shaped glyph-run boxes + break-opportunity glue/penalties; layout stays 100% pure).
4. **Revised `star3-2` scope & falsifiable acceptance gates:**
   - How this integrates with $O(\log N)$ variable-height virtualization (`dao.gui.layout/window` prefix-sum index in `cache-in`/`cache-out`) and `dao.gui.text` edit coalescing + `DocumentFilter` / `NavigationFilter`.
   - Exact surgical amendment plan for `docs/design/dao.star.v3.md` (and `dao.gui.v2.md` if needed) + crisp falsifiable acceptance gates for `star3-2`.
   - Identify any open decisions requiring Owner ratification (if any).

Begin your final response exactly with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: codex
Session-ID: pending
```
