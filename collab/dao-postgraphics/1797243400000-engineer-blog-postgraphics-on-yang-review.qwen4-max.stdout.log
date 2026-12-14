⚠ SAFE MODE — all customizations disabled (hooks, extensions, skills, MCP servers, QWEN.md). Restart without --safe-mode to resume normal operation.
# Engineer Review: `postgraphics-on-yang.blog` + pipeline SVG

## 1. Verdict: **CHANGES REQUESTED**

The technical content is largely faithful to `dao.postgraphics.v11.md`, and format/link rules pass cleanly. However, the post fails the critical anti-overclaiming audit: it narrates a **proposal** (v11 is explicitly "Architecture proposal for Owner and Architect review"; "All module moves and gates below describe future implementation work") in shipped past/present tense, and two SVG labels collide with box geometry.

## 2. Findings

### BLOCKER

**B1. Proposed v11 architecture presented as shipped code.**
- File: `public/chp/blog/postgraphics-on-yang.blog` lines 37 ("we applied … we split the stack"), 92 ("we renamed … `yang.postgraphics.terminal` to `yang.postgraphics.interaction`"), 282 ("v11 solves this cleanly"), plus present-tense throughout §§1–7 ("owns", "provides", "lowers", "mirrors").
- Evidence:
  - `docs/design/dao.postgraphics.v11.md` line 3: "Architecture proposal for Owner and Architect review"; line 9: "All module moves and gates below describe future implementation work." §7 marks `Y {wgpu,interaction,a11y,software}.cljc`, `dao/nao/wgpu/{stream,schema,codec,headless,remote}`, and `dao.postgraphics.{world,view,query}` as **Greenfield**.
  - Repo globs confirm **none exist**: no `src/**/yang/postgraphics/**`, no `src/**/dao/nao/**`, no `dao/postgraphics/{world,view,query}.cljc`, no `dao/engine*` anywhere in `src/`. `yang.postgraphics.terminal` never existed in code, so "we renamed" describes a draft-to-draft design change, not a code rename.
  - The only future markers are the P2–P4 paragraph (line ~261) and "potential future compute backends" (line ~87). A reader will conclude `yang.postgraphics.*`, `dao.nao.wgpu.*`, confined UAST→WGSL, and `dao.engine` exist today.
  - The sibling post sets the precedent: `a-tale-of-six-engines.blog` line 16 opens with "**The Dao Engine does not exist yet.**"
- Fix: add an explicit framing sentence early (e.g. "v11 is an architecture proposal; the namespaces below describe the planned P0–P4 implementation, not shipped code") and shift "we applied/we renamed/we split/v11 solves" to design tense ("v11 applies/renames/splits/solves"). State that only `yang.stage`, `yang.frontend`, and `dao.stream.flow` v1 are landed today.

### MAJOR

**M1. Flow generation swap + fenced terminal rebinding presented as a current `dao.stream.flow` capability.**
- File: `postgraphics-on-yang.blog` line 259: "Live topology changes prepare a fresh static Flow generation and atomically fence and rebind the terminal input rather than hot-splicing mutable graphs", inside the section "dao.stream.flow **provides** the declarative EDN topology DSL to wire `dao.postgraphics`, `yang.postgraphics.*`, and `dao.nao.wgpu` together".
- Evidence: `docs/design/dao.stream.flow.md` (Flow v1) has **zero** matches for swap/rebind/generation-swap/hot-splice; its fencing rules (lines 279–339) concern close-authority and teardown, not live generation handoff. `src/cljc/dao/stream/flow.cljc` has no `single-writer`, `generation`, or `rebind`. The handoff contract is v11 §4 ("For live handoff prepare a separate static topology generation … Flow has no implicit hot splice") and §4.2 ("Implement the reducer first. In P4 extend … `validate-ir` with `:single-writer?`"), i.e. future P4 work. The blog's own P2–P4 paragraph contradicts the present-tense bullet.
- Fix: mark the handoff sentence as the v11/P4 design contract ("v11's handoff contract will prepare…"), and clarify that Flow v1 today provides the DSL, retention classes, and `validate-ir`, while wiring the graphics namespaces is P4 work. (The `:input :event`, `:result :control`, `:complete`/`:halt`, `:evicting-snapshot`/`:adopt`, `:evicting-command-with-reconcile`/`:reconcile`, and `flow/validate-ir` claims all verify against flow spec lines 29, 149, 219, 234, 261–268 and are accurate.)

**M2. SVG: `:evicting World+View` label is painted over by the Compute box (text clipped).**
- File: `public/assets/postgraphics-on-yang-pipeline.svg`. Label `World+View` at `x=856 y=440` (12.5px, ~65–70px wide → spans ≈856–925). The Compute rect `x=892 y=436 width=148 height=202` is declared **later** in document order with opaque fill `#1d253d`, so it covers the label's tail (roughly "iew", x 892–925, y 436–443).
- Fix: move the two-line label above the Compute box top (e.g. baselines y=408/424), shift it left of x=892 with a shorter string, or place it along the rail below y=638.

### MINOR

**m1. SVG: `:complete defs` feed arrow strikes through the WGPU container header.**
- `path d="M664 310 V396"` runs vertically at x=664 through y≈378–388, exactly where the centered header `YANG.POSTGRAPHICS.WGPU (YANG.FRONTEND)` sits (`text x=664 y=388`, ~323px wide spanning ≈502–826). The teal line crosses the header text mid-glyph.
- Fix: land the tap on the container top edge (V366) and let the inner box connect separately, offset the tap x (e.g. 620) with a matching header shift, or move the header below the inner box top.

**m2. `dao.nao` "general compute umbrella" stated as established fact.**
- Blog line 85. Matches v11 §2 verbatim, but `docs/design/dao.nao.md` lines 1–60 frame `dao.nao` exclusively as a datomworld-native **inference runtime** (yin.vm + vLLM kernels); grep finds no "umbrella"/"wgpu" anywhere in that 837-line doc. v11 P0 explicitly defers the device contract to a "future `dao.nao.wgpu.md` review". The umbrella repositioning is proposed, not adopted.
- Fix: attribute the framing ("v11 positions `dao.nao` as the general compute umbrella") or note `dao.nao.md` still describes the inference runtime. The zero-dependency isolation claim itself matches v11 §2 (blog omits `yin.vm` from the exclusion list; v11 says "higher-level `yin.vm` and vLLM inference modules"; consider restoring it).

**m3. Scheme and Tao listed as housed yang frontends.**
- Blog line 124: "yang namespaces house syntax frontends (Clojure, Python, TypeScript, PHP, Scheme, Tao)". Landed code: `yang/clojure`, `yang/php`, `yang/python`, `yang/typescript` only. `yang.scheme` and `yang.tao` exist solely as design docs (`docs/design/yang.scheme.md`, `yang.tao.md`); no `ns yang.scheme`/`yang.tao` in `src/`.
- Fix: "Clojure, Python, TypeScript, PHP, with Scheme and Tao designed" or drop the two.

**m4. 350–450 LOC budget generalized to any-language adapters.**
- Blog line 332 and SVG terminals 1/4 ("~400 LOC navigator.gpu", "+ ~400 LOC stream adapter"). v11 §6.4 budgets "roughly 350–450 LOC in `dao.nao.wgpu.web`" (browser executor only) and §9 notes "The browser size target … are design budgets." No per-language estimate exists for Rust/C++/Python hosts.
- Fix: scope the number to the browser executor; describe other hosts as "a thin stream adapter" without a LOC promise.

**m5. Headless software-adapter claim absent from v11.**
- Blog line 382: "`dao.nao.wgpu.headless` can execute against software Vulkan or WebGPU adapters when present"; SVG "Software adapters in CI". v11 §6 says only "headless readback … Headless execution binds offscreen outputs"; grep finds no SwiftShader/lavapipe/software-Vulkan mention anywhere in v11.
- Fix: either soften to "headless execution against offscreen outputs (software adapters where the host provides them)" as an implementation possibility, or add the software-adapter provision to v11 first.

**m6. Six-engines citation overstates attribution.**
- Blog line 65: `dao.engine` "as outlined in [A Tale of Six Engines]". The link resolves and the `/blog/<slug>.blog` convention matches 377 sibling usages, but the target post never mentions `dao.engine` (zero grep hits), explicitly says the Dao Engine "does not exist yet", and sketches an older, conflicting architecture (its "Graphics VM (dao.postgraphics)" does scene lowering and flat buffers, which v11 §2 forbids in Layer 1). The yin.vm-continuation gameplay/physics theme (§4 of that post) is genuinely shared.
- Fix: cite it for the continuation-based simulation vision only ("the continuation-based simulation sketched in…"), not for `dao.engine`'s namespace or stream contract, which come from v11 §3.2.1.

**m7. `:seal` commits attributed to `yang.stage`.**
- Blog lines 145–152 place in-band `:seal` atomic commits under the "(yang.stage)" bullet. Landed `src/cljc/yang/stage.cljc` has no seal concept; `step` transitions to `:status :end` on `:dao.stream/end` without calling transform (verified). The `{:kind :seal …}` protocol is a v11 §5.0 **transform-level convention** built on the stage API.
- Fix: phrase as "v11 static transforms commit multi-item batches on an explicit in-band `:seal` item" so readers don't look for seal support in the landed stage.

### NIT

- **n1.** Blog line 263: W2 gate quoted as `p95 <= 2 ms` only; v11 §9 requires **both** "p95 > 2 ms **or** > 1.10 × matched baseline p95" as falsifiers. Add the relative bound or say "absolute gate".
- **n2.** Blog line 155: "60 to 120 Hz" composer; v11 §5.2 says "120 Hz or XR cadence" (60 Hz appears only as a display scenario in the §9 physics gate). Prefer "120 Hz or XR cadence".
- **n3.** SVG terminal distribution uses single downward arrowheads while the label says `:local/wgpu-cmds (down) <-> :local/wgpu-facts (up)`; the bus↔custodian pair correctly draws two opposed arrows. Consider matching that style (label does compensate).
- **n4.** SVG interaction box text `-> :dao.terminal/presented-geometry -> dao.gui.event` compresses away the presentation-driver join with the neutral outcome fact (v11 §4.1; the blog prose gets this right). Consider "+ presentation outcome" wording.
- **n5.** SVG `<title>` "…Yang Compiler Pipeline" vs blog title "…yang compiler pipeline" (case mismatch only).

## 3. Summary Checklist

| Audit area | Status | Notes |
|---|---|---|
| Anti-overclaiming (present vs planned) | **FAIL** | B1 (shipped-tense narration of a proposal; none of the v11 namespaces exist in `src/`), M1 (Flow handoff as current capability), m2–m5 |
| Technical accuracy vs v11/code | **PASS with notes** | Verified exact: `(transform state value) -> [state' [[port value] ...]]`, `stream/anchor-oldest`, outbox-first `step`, full/blocked semantics (`stage.cljc`); immutable manifests, `[id revision]` catalog, typed refusals (`frontend.cljc`); Flow v1 ports/retention/`validate-ir`; 40-byte header + zero-padded 8-byte records (§6.4); `[:field/dust 240]`/`[:field/poses 240]`, O(1) topology, lazy digests, transient/f32 scratch discipline (§§2.1, 3.2); gates correctly framed as gates ("gated at", not passing claims); shader suites match `native/jolt-wgpu/src/{ui,mesh,mesh_unlit,post,cascades}.wgsl`; `paint-3d!`, `:auto`/`:gpu` honesty, `surface.rs` all verified. Notes: m2, m3, m6, m7, n1, n2 |
| SVG geometry/layout | **FAIL** | M2 (label hidden under Compute box), m1 (arrow through header). All other box fits check out: `dao.nao.wgpu.{headless,remote}` ≈180px in 230px box, bus headers ≈660/600px in 980px, terminal/compute strings fit; rails, taps, frozen-attempt link, compute→bus feed, and bidirectional bus↔custodian arrows are geometrically sound |
| Format rules (`docs/agents/format.md`) | **PASS** | Valid `#:blog{…}`, exact title, valid `#inst`, `:$blog-title`/`:$blog-date`, pure Hiccup, zero Markdown, zero em dashes in **both** files (grep-verified) |
| Link resolution | **PASS** | `/blog/a-tale-of-six-engines.blog` exists and matches sibling convention; `/assets/postgraphics-on-yang-pipeline.svg` exists and matches `yin-yang.blog`'s `/assets/…svg` pattern; `:width 1100 :height 1180` match the SVG (attribution accuracy is m6, not a routing issue) |

**Bottom line:** the engineering substance is solid and unusually well-aligned with v11's details, but the post must reframe v11 as a proposal (B1), move the Flow handoff contract into the P4 column (M1), and fix the two SVG label collisions (M2, m1) before publication. The minor items are quick wording scoped fixes.
