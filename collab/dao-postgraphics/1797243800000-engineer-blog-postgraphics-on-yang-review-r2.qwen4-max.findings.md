⚠ SAFE MODE — all customizations disabled (hooks, extensions, skills, MCP servers, QWEN.md). Restart without --safe-mode to resume normal operation.
All Round-1 items verified against both files on disk, plus fresh geometry, tone, format, and source-anchor checks. Report follows.

# Round-2 Sign-Off Review: `postgraphics-on-yang.blog` + pipeline SVG

## 1. Item-by-item Round-1 status

| ID | Status | Evidence (exact lines) |
|---|---|---|
| **B1** | **RESOLVED** | Blog L5 abstract now opens "An architectural proposal (v11, P0 through P4)"; L25–44 adds an explicit **Status:** paragraph: "v11 is an architecture proposal whose modules, compilers, and gates are planned P0 through P4 implementation work rather than shipped runtime code", names exactly what is landed today (`yang.stage`, `yang.frontend`, `dao.stream.flow` v1, v10 WGPU baseline) and marks `dao.postgraphics.{world,view,query}`, `yang.postgraphics.*`, `dao.nao.wgpu.*`, `dao.engine` as "clean-sheet target design". Shipped-tense narration gone: grep for `we applied|we renamed|we split|v11 solves` returns zero hits; L56 "v11 proposes splitting", L115–118 "v11 uses the name … instead of the earlier draft name `yang.postgraphics.terminal`" (correctly a draft-to-draft change). SVG subtitle L44 and `<desc>` L3 carry "Proposed v11" framing; blog alt/figcaption (L66–73) match. |
| **M1** | **RESOLVED** | Blog L252–258: "Landed `dao.stream.flow` v1 already provides the declarative EDN topology DSL, retention validation, and IR checker that v11 targets in P4 to wire…". Bullets L264 and L272 explicitly tagged "(available in Flow v1)" and contain only round-1-verified v1 features. L285–288: "Malleability and **P4 handoff contract** … Because Flow v1 has no implicit hot splice, v11's P4 handoff contract specifies preparing a separate static Flow generation and atomically fencing and rebinding…". L297–301 keeps `:single-writer?` as P4 extension. No current-capability claim remains. |
| **M2** | **RESOLVED** | SVG L81–82: `:evicting` / `World+View` moved to `x=854 y=330/346`, far above the Compute rect (`x=892 y=436`, L131). Label bottom ≈349 vs Compute top 436 (87px clearance) and vs WGPU container top 366 (17px clearance); label spans ≈854–920 at y 320–349, clear of the Layer-2 eyebrow (L88, ends ≈x560). No paint-over possible. |
| **m1** | **RESOLVED** | SVG L75: tap now `M664 310 V366`, landing exactly on the WGPU container top edge (rect L107 `y=366`). Arrowhead tip ≈366.7; header baseline 388 (glyph tops ≈378) is no longer crossed. Label `:complete defs` (L77, x=676 y=342) sits above the container and right of the Layer-2 eyebrow. |
| **m2** | **RESOLVED** | Blog L102–110: "v11 positions `dao.nao` (alongside the inference runtime described in `dao.nao.md` and a future `dao.nao.wgpu.md` contract review) as the general compute umbrella" — attributed, with both doc caveats. L136–141 restores `yin.vm` to the exclusion list: "`dao.nao`'s higher-level `yin.vm` and vLLM inference modules", matching v11 §2. |
| **m3** | **RESOLVED** | Blog L149: "(Clojure, Python, TypeScript, and PHP today, with Scheme and Tao designed)" — matches landed `yang/{clojure,php,python,typescript}` vs design-only Scheme/Tao. |
| **m4** | **RESOLVED** | Blog L359–361: "In P2, v11 budgets roughly 350 to 450 LOC for the browser executor (`dao.nao.wgpu.web`)" — matches v11 L449 ("Target roughly 350–450 LOC in `dao.nao.wgpu.web` … Report actual LOC in P2"). Other hosts get only "a thin stream replay adapter" (L366), no LOC promise. SVG L183 "~350-450 LOC budget" is inside Terminal 1 (Browser WebGPU / `dao.nao.wgpu.web`); Terminal 4 L205 "+ thin stream replay adapter" carries no number. |
| **m5** | **RESOLVED** | Blog L414–417: conditional "Where an offscreen or headless host exposes a software WebGPU or Vulkan adapter, `dao.nao.wgpu.headless` can bind offscreen outputs directly" — host-provided possibility, the exact softening Round 1 suggested; "bind offscreen outputs" matches v11 §6. SVG L197 now "Offscreen readback & CI" — software-adapter claim removed. |
| **m6** | **RESOLVED** | Blog L80–89: "Following the continuation-based simulation vision sketched in [A Tale of Six Engines], v11 places physics and gameplay simulation outside graphics in `dao.engine` … under the v11 §3.2.1 contract" — citation scoped to the shared vision; namespace/contract attributed to v11. Link target exists (`public/chp/blog/a-tale-of-six-engines.blog`, glob-verified). |
| **m7** | **RESOLVED** | Blog L175–181: "Because landed `yang.stage/step` transitions directly to `:status :end` on stream end without calling the transform, **v11 static transforms** commit multi-item batches atomically on an explicit in-band `:seal` item." Re-verified against `src/cljc/yang/stage.cljc` L82 (`:dao.stream/end (assoc stage :status :end)`, no seal). SVG L112 "explicit :seal commits" sits inside the explicitly "Proposed v11" diagram, so no shipped implication. |
| **n1** | **RESOLVED** | Blog L291–297: "gated at both `p95 <= 2 ms` and `<= 1.10x` matched baseline `p95` for 1,000 draws" — matches v11 L537 W2 falsifier ("p95 > 2 ms **or** > 1.10 × matched baseline p95"). |
| **n2** | **RESOLVED** | Blog L168 "pacing a 120 Hz or XR display", L184 "designed for 120 Hz or XR cadence" — matches v11 L348. Grep for `60 Hz|60 to` in the blog: zero hits. SVG L120 "120 Hz / XR multi-port pure reducer". |
| **n3** | **RESOLVED** | SVG L169–176: all four terminals now get opposed arrow pairs (down 163/413/663/913, up 187/437/687/937), matching the bus↔custodian style (L166–167) and the `<->` label (L177). |
| **n4** | **RESOLVED** | SVG L99 adds "Driver joins candidate + neutral outcome fact" above the `-> :dao.terminal/presented-geometry -> dao.gui.event` line (L100), restoring the presentation-driver join; consistent with blog prose L120–125. |
| **n5** | **RESOLVED** | SVG L2 `<title>` "dao.postgraphics on a yang compiler pipeline" is now character-identical to blog L1 `:title`. |

**Score: 15/15 resolved** (1 blocker, 2 major, 7 minor, 5 nit).

## 2. Fresh checks

**SVG geometry / bounding boxes** (re-measured, not assumed from Round 1):
- `:evicting World+View` (854, 330/346): clear of Compute box (top 436), WGPU container (top 366), and Layer-2 eyebrow (ends ≈x560). The x=846 rail runs down the container's right margin corridor (inner boxes end x=820, header text ends ≈x829) and lands `H820` on the composer box right edge at y=612 (inside 536–686). No text in that corridor.
- `:complete defs` tap terminates at y=366 container edge; header (y=388) untouched. x=966 tap lands on Compute top (436). All three bus cursors sit on the bus bottom edge (y=310).
- Text fits: static-stage line ":complete · anchor-oldest · explicit :seal commits" ≈300px in the 312px inner box (~6px side margins — tight but inside); interaction box lines ≤≈330px in 368px; terminal-3 `dao.nao.wgpu.{headless,remote}` ≈185px in 230px; bus headers ≈660/600px in 980px; footer (y=1148) inside 1180 canvas.
- New terminal up-arrowheads (tips ≈y965.3, bodies extending downward to ≈972) clear the distribution label (bottom ≈958) by ~7px; down-arrow tips land on terminal tops (998). Frozen-attempt link (508→428 at y=558) and its labels (459, 546/576) remain in the 80px inter-box gap. Left rail x=34 taps land inside query (410), interaction (524), sibling (653) boxes.
- Blog `:width 1100 :height 1180` still match the SVG root; alt text and figcaption accurately describe the (now proposal-framed) diagram.

**Anti-overclaiming tone:** abstract, Status paragraph, section openers ("In the v11 design", "v11 proposes/positions/specifies", "is designed to", "targeted release gates", "gated at") consistently frame v11 as planned P0–P4 work. Remaining present-tense verbs ("Defines", "It lowers", "attaches") describe the proposed design under that explicit framing — standard design prose, not shipped claims. Landed-code claims (`yang.stage/step` end behavior, Flow v1 ports/retention/`validate-ir`, v10 baseline) re-verified against source/spec. Gates are stated as gates, never as passing results.

**Format:** valid `#:blog{…}` with `:$blog-title`/`:$blog-date`, valid `#inst`, pure Hiccup; zero Markdown and zero em/en dashes in both files (grep-verified; the only `^#` hit is the EDN tag itself). Both links resolve.

**New issues introduced:** none found.

## 3. Final Verdict: **APPROVED**

All 15 Round-1 findings are cleanly resolved with no new technical, overclaiming, geometry, or format regressions. Both files are ready for publication as-is. (Optional, non-blocking observation: the static-stage inner-box line has only ~6px horizontal margin; if the font stack ever falls back to a wider face, that line is the first place to watch — no action needed now.)
