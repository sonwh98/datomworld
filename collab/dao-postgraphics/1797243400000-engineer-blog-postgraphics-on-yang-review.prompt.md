You are reviewing `public/chp/blog/postgraphics-on-yang.blog` and its architecture diagram `public/assets/postgraphics-on-yang-pipeline.svg` as an **Engineer** (`docs/agents/roles/engineer.md`).

This is a **read-only review**. Do NOT edit any files or run any git write commands.

## Primary Artifacts Under Review
1. `public/chp/blog/postgraphics-on-yang.blog`
2. `public/assets/postgraphics-on-yang-pipeline.svg`

## Ground-Truth Sources to Verify Against
- `docs/design/dao.postgraphics.v11.md` (authoritative v11 architecture proposal)
- `docs/design/dao.stream.flow.md` (Flow v1 spec — verify current v1 capabilities vs P4 planned `:single-writer?` and generation swaps)
- `docs/design/dao.nao.md` (lines 1–60 — verify `dao.nao` compute umbrella vs `dao.nao.wgpu` isolation claims)
- `public/chp/blog/a-tale-of-six-engines.blog` (check `dao.engine` attribution and link accuracy; note `:a {:href ...}` paths in other `.blog` files under `public/chp/blog/` such as how `/blog/...` links are resolved)
- `src/cljc/yang/stage.cljc` and `src/cljc/yang/frontend.cljc` (verify landed API signatures & behaviors cited in the blog)
- `docs/agents/format.md` (blog EDN+Hiccup format, zero Markdown syntax, zero em dashes `—`)

## Required Audit Checklist

### 1. Technical Accuracy & Anti-Overclaiming
Verify every technical claim in the blog and SVG against the spec and actual repository code:
- **Namespaces & ownership:** `dao.postgraphics.{world,view,query}`, `dao.engine` (physics/gameplay continuations in `yin.vm`), `yang.postgraphics.{wgpu,interaction,a11y,software}`, `yang.postgraphics.wgpu.composer`, `dao.gui.event`, `dao.nao.wgpu.{stream,custodian,web,headless,remote}`.
- **Present vs. planned status (CRITICAL):** Check whether any reader could mistakenly conclude that v11 features (`yang.postgraphics.*`, `dao.nao.wgpu.*`, confined UAST → WGSL, Flow `:single-writer?`, `p95 < 1.5 ms` / `< 2.0 ms` / `<= 2 ms` gates, or `dao.engine`) already exist as shipped code today rather than being part of the proposed v11 design and P0–P4 roadmap (note what actually exists in `src/cljc/yang/{stage,frontend}.cljc` and `dao.stream.flow` v1 vs what is future v11/P0–P4 work).
- **`yang.stage` & `yang.frontend` claims:** Exact signature `(transform state value) -> [state' [[port value] ...]]`, `anchor-oldest`, `:seal` commits, immutable manifests.
- **`dao.stream.flow` claims:** Multi-port `:input :event`, `:result :control`, `:complete`/`:evicting-snapshot`/`:evicting-command-with-reconcile`, `flow/validate-ir`, static generation swap + fenced terminal rebinding, P2–P3 → P4 `:single-writer?` sequencing.
- **Shader authoring, local-transient/lazy-digest churn, GPU-less devices, and generic WebGPU terminal adapter:** Check exact match with `docs/design/dao.postgraphics.v11.md` §§2.1, 2.1.2, 3.2, 3.2.1, 4, 4.1, 5, 6, 7, 8, 9.

### 2. SVG Architecture Diagram Audit (`public/assets/postgraphics-on-yang-pipeline.svg`)
Inspect the SVG geometry, coordinates, typography, and semantics line by line:
- **Text overflow / box fit:** Compute/check approximate character widths vs `rect` widths (`148`, `230`, `308`, `312`, `368`, `980`) at `12px–18px` font sizes. Flag any string likely to clip or touch a border (for instance `dao.nao.wgpu.{headless,remote}` at `13.5px` inside a `230px` box, or bus headers).
- **Arrow directions, crossings & clarity:** Check every connector (`path`) and label (`Layer 1 -> Layer 2`, `frozen attempt` between `composer` and `interaction`, `:complete defs`, `:evicting World+View`, `Compute Compiler` feeding `Layer-3 Stream Bus`, `:local/wgpu-cmds` / `:local/wgpu-facts` bidirectional cues vs single downward arrow heads on terminals).
- **Consistency with prose & v11:** Verify `dao.engine (yin.vm)` ownership, `yang.postgraphics.interaction` -> `:dao.terminal/presented-geometry` -> `dao.gui.event`, and GPU-less path placement.

### 3. Format, Style & Link Verification
- Parse `public/chp/blog/postgraphics-on-yang.blog` conceptually & against `docs/agents/format.md`: valid `#:blog{...}` EDN map, exact title `"dao.postgraphics on a yang compiler pipeline"`, valid `#inst` timestamp, `:$blog-title`, `:$blog-date`, pure Hiccup vectors, **zero** Markdown syntax inside strings, and **zero** em dashes (`—`, U+2014) in both the `.blog` and `.svg`.
- Check every internal link (`href` / `src` like `/blog/a-tale-of-six-engines.blog` and `/assets/postgraphics-on-yang-pipeline.svg`) against existing `.blog` / CHP routing conventions in `public/` or `src/` (check how sibling `.blog` files format links to other blog posts!).

## Output Format
1. **Verdict:** `APPROVED`, `APPROVE WITH MINOR NOTES`, or `CHANGES REQUESTED`.
2. **Findings Table / Itemized List:** Group by severity (`BLOCKER`, `MAJOR`, `MINOR`, `NIT`), with exact file path, line numbers, verified evidence from repo files, and concrete fix recommendation for each item.
3. **Summary Checklist:** Concise pass/fail status for anti-overclaiming, technical accuracy, SVG geometry/layout, format rules, and link resolution.
