Created-GMT: 2026-12-17 19:11:51 GMT
Created-Local: 2026-12-18 02:11:51 +07 (Indochina Time)
Coding-Agent: interactive
Session-ID: not-applicable (interactive seat)
# Task: Hold Wave D and route `docs/design/dao.stream.wgpu.md` for Lead System Architect review
Role: Lead Engineering Orchestrator
Implementers:
- Model: pending (active v11 orchestrator seat) | Assigned: 2026-12-18 02:11:51 +07 | Status: active | Rationale: Owner directive to pause Wave D NWGP v1 browser executor dispatch and route the drafted `dao.stream.wgpu` spec for Architect review before committing to Wave D implementation

## 1. Owner Directive (Verbatim)

Direct owner instructions from the 2026-12-18 design session:
- `"WGPU is complicated. I want to simplify it by exposing its functionality as a dao.stream"`
- `"Exposing WGPU as a dao.stream will make it simpler to implement dao.postgraphics.wgpu terminal"`
- `"No need to keep it intact if it conflicts with exposing WGPU as a dao.stream"` (regarding NWGP v1 + `dao.nao.wgpu.custodian`)
- Selected **Option 2** (a redesigned, declarative `dao.stream.wgpu` command/fact stream vocabulary rather than wrapping NWGP v1 + `custodian`) and authorized drafting `/Users/sto/workspace/datomworld/docs/design/dao.stream.wgpu.md` plus this companion hold and review brief.

**Paraphrase / operational meaning:** Do not spend Wave D engineering effort implementing an NWGP v1 host executor (`dao.nao.wgpu.web`) until the Lead System Architect reviews `docs/design/dao.stream.wgpu.md` and the owner ratifies whether Wave D (and Layer 3 of `dao.postgraphics.v11.md`) cuts over to `dao.stream.wgpu`.

---

## 2. Immediate Action 1 — Hold Wave D (Keep Unaffected Tracks Moving)

Re-derive live branch/worktree state from `git log`, `git status`, and `collab/dao-postgraphics/1797364200000-orchestrator-p2-gate-tracker.md` before acting. As of `collab/dao-postgraphics/1797418260000-orchestrator-postgraphics-v11-implementation-status.md`:

- **HOLD immediately:**
  - **Wave D** (`dao.nao.wgpu.web` Chrome terminal, Canvas/Flutter peer migration onto NWGP v1, custom material wiring against NWGP v1, and `p2_*` benchmarks targeting NWGP v1). Wave D has not been dispatched yet; keep it parked until the Architect review closes and the owner ratifies the Layer 3 cutover.
- **DO NOT revert yet:**
  - **Slice B** (`src/cljc/dao/nao/wgpu/{word,schema,ledger,custodian,mock}.cljc`, merged `261d4358` + `03bc13ff`) and **Slice C** (`yang.postgraphics.*`, merged `8d0f89a9` + `e538ffcb`). Leave both intact on `master` until Architect review + owner ratification specify the exact cutover and retirement sequence.
- **CONTINUE unaffected (no hold):**
  - **Slice A** (Layer 1 semantic Visual IR + `dao.gui.compiler/compile-world`, `3e83f56e` running `wave-a` gates on `jupiter`) — strictly upstream of Layer 3.
  - **P2-Pre** (`feat/postgraphics-v11-p2-bench-ruling` + r3 round once perf tree merges and laptop is idle) — pacing rulings and benchmark harnesses.
  - **DaoStar peer-demo** (`1797385000000`, queued behind Slice A landing) — orthogonal to NWGP v1 vs. `dao.stream.wgpu`.
  - **P3 §9 offline fixtures** (`datomworld-pg-v11-p3-fixtures`, data-only glTF / NV12 / P010) and **Jolt perf track** — orthogonal to the Layer 3 stream contract.

Record the Wave D hold in `collab/dao-postgraphics/1797364200000-orchestrator-p2-gate-tracker.md` and in your active orchestrator session log.

---

## 3. Immediate Action 2 — Dispatch Lead System Architect Review

Per `docs/agents/roles/orchestrator.md` (Scope of judgment) and `docs/agents/team.md`, route the design review of `docs/design/dao.stream.wgpu.md` to the Lead System Architect (check `docs/agents/routing-status.md` and run `<cli> models` before naming the model in the Architect's prompt).

### Read-first files for the Architect
1. `/Users/sto/workspace/datomworld/docs/design/dao.stream.wgpu.md` (draft under review, §§1–9)
2. `/Users/sto/workspace/datomworld/docs/design/dao.stream.md` (core `dao.stream` contract)
3. `/Users/sto/workspace/datomworld/docs/design/dao.stream.host-boundary.md` (Test 2 + §4.1 host seams)
4. `/Users/sto/workspace/datomworld/docs/design/dao.stream.datagram.md` (reference value-oriented non-blocking stream boundary)
5. `/Users/sto/workspace/datomworld/docs/design/dao.postgraphics.v11.md` (master plan §§1–9)
6. `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1797418260000-orchestrator-postgraphics-v11-implementation-status.md` (current P2/P3 status)
7. `/Users/sto/workspace/datomworld/src/cljc/dao/nao/wgpu/{word,schema,ledger,custodian,mock}.cljc` (merged Slice B for cutover/retirement comparison)

### Required Architect Rulings (answer with concrete rulings, not open-ended option menus)
1. **`dao.stream` & host-boundary conformance (§§1, 3, 4, 6):** Does the `#{:writer :closable}` command stream plus host-composed `:facts` stream satisfy `dao.stream.md` and `dao.stream.host-boundary.md` (Test 2, non-blocking `append!` outcomes `ok`/`full`/`invalid-value`/`closed`/`transport-error`, no blocking `drain`, and pure-data `dao.stream.wgpu.descriptor`)? Flag any violation or missing seam detail.
2. **Command vocabulary sufficiency (§§2, 5):** Are the five declarative command kinds (`:dao.stream.wgpu/resource`, `:program`, `:pass`, `:readback`, `:surface`) sufficient for `dao.postgraphics.v11` P2–P4 workloads (UI quads/text/masks, 3D PBR/skinned scenes, post/composite, compute, offscreen readback, swapchain presentation, and P3 NV12/P010 external/planar video textures), or are any required primitives missing or underspecified (e.g., mipmap generation, dynamic offsets, indirect draw/dispatch, multi-planar/external textures, load/store ops)?
3. **Boundary-owned residency & retirement safety (§§2, 5):** Moving resource residency, pipeline/bind-group caching, and in-flight retirement inside the WGPU stream boundary supersedes Slice B's external `dao.nao.wgpu.custodian`, 7-tuple `:requirements`, and u64 word codec. What exact invariants must the boundary enforce to preserve v11's memory-budget, determinism, and zero-use-after-free guarantees?
4. **WebGPU same-task swapchain presentation & backpressure (§§2, 4, 6):** On Chrome WebGPU (`dao.stream.wgpu.web`), `GPUCanvasContext.getCurrentTexture()` is valid only within the same JS task / `requestAnimationFrame` callback. Is the `:surface` / `:present` contract sound across both Chrome WebGPU and native Jolt (`wgpu-native`) without leaking host-specific callbacks into portable code?
5. **Cutover & retirement plan for v11 P2/P3 (§§7, 8, 9):** Specify:
   - The exact amendment needed in `docs/design/dao.postgraphics.v11.md`;
   - Whether Slice B (`dao.nao.wgpu.{word,schema,ledger,custodian,mock}`) is retired immediately or deprecated until `dao.stream.wgpu.mock` lands;
   - The exact re-targeting scope for Slice C's cadence composer (`yang.postgraphics.*`) to emit `dao.stream.wgpu` commands instead of NWGP v1 batches;
   - The updated Wave D scope and verification gates (`dao.stream.wgpu.mock`, `dao.stream.wgpu.web`, portable `dao.postgraphics.wgpu` terminal, and P2 visual spot-check demo).

### Expected Architect Deliverable
- Findings file at `/Users/sto/workspace/datomworld/collab/dao-postgraphics/<unix-ms>-architect-dao-stream-wgpu-review.<sanitized-model>.findings.md` beginning with the standard `Completed-GMT` / `Completed-Local` / `Coding-Agent` / `Session-ID` header.
- Explicit verdict: `RATIFY`, `RATIFY-WITH-EDITS` (with exact §-level edits), or `REJECT-WITH-COUNTERPROPOSAL`.
- Read-only review; no code or spec edits during the review pass.

---

## 4. Exit Criteria to Lift the Wave D Hold

Wave D may be dispatched only after all three conditions are met:
1. Lead System Architect findings on `docs/design/dao.stream.wgpu.md` are delivered and any open questions are reconciled.
2. Owner ratifies the Architect's ruling and any resulting edits to `docs/design/dao.stream.wgpu.md` and `docs/design/dao.postgraphics.v11.md`.
3. `collab/dao-postgraphics/1797364200000-orchestrator-p2-gate-tracker.md` is updated with the ratified Layer 3 contract, Slice B/C cutover tasks, and updated Wave D acceptance criteria.
