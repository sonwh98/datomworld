You are resuming as Lead System Architect (`docs/agents/roles/architect.md`) on `docs/design/dao.postgraphics.v11.md` (currently Revision 2, 477 lines).

The project owner approved incorporating a key architectural framing into v11 before Round-2 cross-family sign-offs:

> Reframe the lowering pipeline as a `yang` compiler (`yang.postgraphics.wgpu`, under `yang.postgraphics.*`) that takes `dao.postgraphics` streams and lowers them into `dao.wgpu` streams that any WGPU terminal can render.

Read `src/cljc/yang/stage.cljc`, `src/cljc/yang/frontend.cljc`, `docs/design/datom.world.md`, and the current `docs/design/dao.postgraphics.v11.md` (read-only) so your updates match actual repository conventions and preserve all 32 Revision 2 fixes cleanly.

## Hard Constraints
- Edit **ONLY** `/Users/sto/workspace/datomworld/docs/design/dao.postgraphics.v11.md`.
- Do **NOT** undo, weaken, or regress ANY of the 32 Round-1 resolutions already landed in Revision 2 (3-algebra World × Observation × Custody split, independent stateful sim stream interpreter, symbolic swapchain acquire inside `execute_batch`, deleted `:draw/custom-slot`, `dao.jing` + CLJS numeric normalization + Merkle DAG sharing, `Font` cent-boundary & halo UV wording, `dao.gui.event` coordinate/occurrence reconciliation + Layer-1 spatial picking, 40-byte codec header with surface slot/gen, canonical `[lo hi]` u64 reducer, greenfield `dao.gltf`/`dao.video` + P3 fixtures, v10 baseline isolation until P3 gates).
- Do **NOT** modify `docs/design/dao.postgraphics.v10.md` or any source/test/doc/collab file.
- Do **NOT** run any git write commands (`git add`, `git commit`, `git checkout`, `git reset`, etc.).

## Required Reframing Updates
Update `docs/design/dao.postgraphics.v11.md` end-to-end (§§1–9, diagrams, EDN examples, module/namespace inventory, phase roadmap, and verification gates) around the clean 3-tier compiler/IR/terminal split:

1. **`dao.postgraphics.*` — Universal Semantic Visual IR (Backend-Agnostic)**
   - Observer-independent World algebra (`dao.postgraphics.world`), Observation/Viewing algebra (`dao.postgraphics.observation` or `dao.postgraphics.view`), spatial query/raycast semantics (`dao.postgraphics.query`), and semantic stream simulation/clocks — parallel to `yin` UAST.
   - Zero GPU, WGPU, WebGPU, WGSL, or host-window implementation leakage.

2. **`yang.postgraphics.*` — Pure `dao.stream` Lowering Compilers (`yang.postgraphics.wgpu` + Siblings)**
   - Document the **explicit architectural clarification**: `yang` traditionally houses syntax frontends (`syntax -> yin UAST`), whereas v11 widens `yang`'s charter to **"pure `dao.stream`-to-`dao.stream` compilers (`IR_A -> IR_B`)"**, directly leveraging `yang.stage` (`src/cljc/yang/stage.cljc`: `(transform state value) -> [state' [[port value] ...]]`) and `yang.frontend` (`src/cljc/yang/frontend.cljc`: immutable portable-data capability/lowering manifests and typed refusal outcomes).
   - **`yang.postgraphics.wgpu`** lowers `dao.postgraphics` World + Observation streams (+ portable `:dao.postgraphics/profile` manifest) into `dao.wgpu` command streams.
   - Sibling target compilers (`yang.postgraphics.terminal`, `yang.postgraphics.a11y`, `yang.postgraphics.software`) attach cleanly to the same `dao.postgraphics` stream topology.
   - **Critical Stage Boundary (No Semantic Blur):** Explicitly distinguish:
     - **Lossless single-input `yang.stage` compiler stages** (`anchor-oldest` / sealed-generation streams): schema & closure elaboration, restricted `yin.vm` UAST → WGSL specialization, static asset/mesh/font lowering, and static render-graph / pipeline compilation.
     - **Cadence-paced multi-input / evicting-snapshot composition stage** (`yang.postgraphics.wgpu.composer` — an explicit multi-port / evicting composer stage sitting between compiled static artifacts / latest World snapshot + latest Observation tracking sample + `dao.wgpu` swapchain/lease telemetry): clarify that real-time 120 Hz/XR frame assembly uses bounded evicting/ringbuffer joins rather than blocking on lossless `anchor-oldest` queues, while still keeping `dao.wgpu.custodian` completely graphics-agnostic.

3. **`dao.wgpu.*` — Universal WGPU Terminal & Device Custodian Runtime**
   - `dao.wgpu.stream`, `dao.wgpu.custodian`, `dao.wgpu.schema`, plus host terminals (`native` `wgpu-rs`, browser WebGPU, headless test terminal, or remote WGPU terminal over `dao.stream`).
   - Completely graphics-agnostic: any WGPU terminal can render any well-formed `dao.wgpu` stream without knowing `dao.postgraphics`, UI, scenes, cameras, or shaders' semantic origin.

4. **Check All Secondary Consistency Points**
   - Ensure the §2 pipeline diagram, Layer-1/Layer-2/Layer-3 naming, EDN namespace-qualified keys/profiles/refs, §5 interpreter & composer decomposition, §7 existing/new/retired namespace inventory table (`src/cljc/dao/postgraphics/*`, `src/cljc/yang/postgraphics/*`, `src/cljc/dao/wgpu/*`), §8 phase dependencies (including `dao.gui.compiler` targeting `dao.postgraphics` IR and `yang.postgraphics.wgpu` lowering), and §9 checks are 100% internally consistent.
   - Verify all EDN examples parse cleanly and all relative Markdown links resolve to real files in the repo.
   - Verify `git status --short docs/ src/ native/ test/ tools/ bb.edn` shows only `docs/design/dao.postgraphics.v11.md` changed/added among workspace dirs.

Provide a concise structured summary listing every updated section/line range and confirming all EDN/link checks plus zero regressions to Revision 2's 32 fixes.
