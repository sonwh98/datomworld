Created-GMT: 2026-12-17 19:17:17 GMT
Created-Local: 2026-12-18 02:17:17 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (ZCode CreateSession, qwen4-max$high)
# Task: Lead System Architect review — `docs/design/dao.stream.wgpu.md` (WGPU as a dao.stream)
Role: Lead System Architect
Implementers:
- Model: qwen4-max | Assigned: 2026-12-18 02:17 +07 | Status: dispatching | Rationale: dominant design-ruling seat per docs/agents/roles/; qwen family via ZCode channel (this seat's delegation policy)

## Owner directive (verbatim, from the 2026-12-18 design session)
- "WGPU is complicated. I want to simplify it by exposing its functionality as a dao.stream"
- "Exposing WGPU as a dao.stream will make it simpler to implement dao.postgraphics.wgpu terminal"
- "No need to keep it intact if it conflicts with exposing WGPU as a dao.stream" (regarding NWGP v1 + `dao.nao.wgpu.custodian`)
- Selected **Option 2**: a redesigned, declarative `dao.stream.wgpu` command/fact stream vocabulary rather than wrapping NWGP v1 + `custodian`. Drafted `docs/design/dao.stream.wgpu.md` (§§1–9). Companion owner hold brief: `collab/dao-postgraphics/1797534711960-orchestrator-dao-stream-wgpu-wave-d-hold.prompt.md`.

## Stack state you are ruling against (verified, 2026-12-18 02:17 +07)
- **Landed on master** (`3fc58823` includes): Slice B `dao.nao.wgpu.{word,schema,ledger,custodian,mock}` (`261d4358`, bfix `03bc13ff`); Slice C `yang.postgraphics.*` incl. cadence composer emitting NWGP-v1 closed plans + `:bindings`/`:requirements` through the real custodian (`8d0f89a9`+`e538ffcb`); §7.1 per-runtime §9 amendment (`d1e2553f`); R11 registry (`11ac11f0`); P1 shader corpus (`589271a8`).
- **Pending unmerged**: Wave A `3e83f56e` (Layer-1 IR, gates running on jupiter, review CLOSED READY); perf `perf/jolt-host-admission` (branch-only).
- **Ratified contracts your ruling may supersede**: requirements 7-tuple + epoch-local `{:bindings}` bijection interim contract (ratification `1797363858000`, tracker row 28 ☑ at C merge); Jolt-bound per-runtime admission semantics (ruling `1797365100000`, owner-ratified §7.1).
- **DO NOT revert** Slice B/C on master — the cutover/retirement SEQUENCE is what's being designed; retirement decisions await your ruling + owner ratification.
- **Held**: Wave D (NWGP v1 browser executor `dao.nao.wgpu.web`, Canvas/Flutter peer migration onto NWGP v1, custom materials against NWGP v1, `p2_*` benchmarks vs NWGP v1) until this review closes and owner ratifies the Layer 3 cutover.

## Read-first files
1. `docs/design/dao.stream.wgpu.md` — draft under review, §§1–9
2. `docs/design/dao.stream.md` — core dao.stream contract
3. `docs/design/dao.stream.host-boundary.md` — Test 2 + §4.1 host seams
4. `docs/design/dao.stream.datagram.md` — reference value-oriented non-blocking stream boundary
5. `docs/design/dao.postgraphics.v11.md` — master plan §§1–9
6. `collab/dao-postgraphics/1797418260000-orchestrator-postgraphics-v11-implementation-status.md` — current implementation snapshot (frozen ETAs aside, §§1–2 are accurate)
7. `src/cljc/dao/nao/wgpu/word.cljc`, `schema.cljc`, `ledger.cljc`, `custodian.cljc`, `mock.cljc` — merged Slice B, for cutover/retirement comparison

## Required Architect Rulings — concrete rulings, NOT open-ended option menus
1. **`dao.stream` & host-boundary conformance (draft §§1, 3, 4, 6):** Does the `#{:writer :closable}` command stream plus host-composed `:facts` stream satisfy `dao.stream.md` and `dao.stream.host-boundary.md` — Test 2, non-blocking `append!` outcomes `ok`/`full`/`invalid-value`/`closed`/`transport-error`, no blocking `drain`, pure-data `dao.stream.wgpu.descriptor`? Flag any violation or missing seam detail with exact amendment text where repairable.
2. **Command vocabulary sufficiency (draft §§2, 5):** Are the five declarative command kinds (`:dao.stream.wgpu/resource`, `:program`, `:pass`, `:readback`, `:surface`) sufficient for v11 P2–P4 workloads — UI quads/text/masks, 3D PBR/skinned scenes, post/composite, compute, offscreen readback, swapchain presentation, P3 NV12/P010 external/planar video textures? Name any missing or underspecified primitives (mipmap generation, dynamic offsets, indirect draw/dispatch, multi-planar/external textures, load/store ops, …) with the exact vocabulary addition.
3. **Boundary-owned residency & retirement safety (draft §§2, 5):** Moving resource residency, pipeline/bind-group caching, and in-flight retirement INSIDE the stream boundary supersedes Slice B's external `custodian`, 7-tuple `:requirements`, and u64 word codec. State the EXACT invariants the boundary must enforce to preserve v11's memory-budget, determinism, and zero-use-after-free guarantees (what replaces custodian admission? what replaces the epoch-monotone allocator? where does zero-effect refusal live?).
4. **WebGPU same-task swapchain presentation & backpressure (draft §§2, 4, 6):** `GPUCanvasContext.getCurrentTexture()` is valid only within the same JS task / `requestAnimationFrame` callback. Is the `:surface`/`:present` contract sound across BOTH Chrome WebGPU (`dao.stream.wgpu.web`) and native Jolt (`wgpu-native`) without leaking host-specific callbacks into portable code? Amend if a seam is implied but unstated.
5. **Cutover & retirement plan for v11 P2/P3 (draft §§7, 8, 9):** Rule on:
   - the EXACT amendment text needed in `docs/design/dao.postgraphics.v11.md` (§6 Layer-3 contract, §9 gates that cite NWGP v1 / custodian / requirements tuples, including the per-runtime admission rows this seat amended 2026-12-16);
   - Slice B disposition: retire immediately vs deprecate-until-`dao.stream.wgpu.mock` lands (with the concrete retirement sequence and which merged test suites migrate vs die);
   - Slice C composer re-targeting scope: `yang.stage.cadence` emitting `dao.stream.wgpu` commands instead of NWGP v1 batches — what survives unchanged (closed-plan discipline, `:bindings`/symbol resolution, CPU oracle) and what changes shape;
   - updated Wave D scope + verification gates (`dao.stream.wgpu.mock`, `dao.stream.wgpu.web`, portable `dao.postgraphics.wgpu` terminal, P2 visual spot-check demo) and how draft §9's gates map onto the existing P2 gate tracker rows.

## Constraints
- Read-only review: NO edits to code or specs; your findings FILE is the only write.
- Cite everything as `path:line`. Where you demand changes, give apply-ready text (your findings get applied verbatim by the orchestrator after owner ratification, per the established pattern of `1797363858000` / `1797365100000`).
- Do not run `bb test` suites; targeted read/probe of merged sources is permitted.
- A parallel cross-family ENGINEERING feasibility review (deepseek) is running on the same draft; do not wait for or reference it — rule independently.

## Deliverable
Findings at `collab/dao-postgraphics/1797535037000-architect-dao-stream-wgpu-review.qwen4-max.findings.md`, standard `Completed-GMT` / `Completed-Local` / `Coding-Agent` / `Session-ID` header, opening with the explicit verdict line:
`VERDICT: RATIFY` | `RATIFY-WITH-EDITS` (exact §-level edits inline) | `REJECT-WITH-COUNTERPROPOSAL` (counterproposal complete enough to draft from).
End with a table: one row per ruling 1–5 — `RULING: <decision>` + any `OPEN-QUESTIONS` the owner must answer before ratification.
