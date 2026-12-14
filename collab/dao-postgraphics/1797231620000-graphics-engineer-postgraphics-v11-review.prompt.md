Created-GMT: 2026-12-14 07:01:00 GMT
Created-Local: 2026-12-14 14:01:00 +07
Session-ID: b05aa2d1-2238-473b-8b04-3d1a5d0c5f3c
Author-Model: gpt-6.3-astra (Thread-ID: 01a2733c-be07-7473-921c-777d80872533)
Reviewer-Model: qwen4-max

# Task: Graphics & Systems Engineer Review — `docs/design/dao.postgraphics.v11.md`

Role: Graphics & Systems Engineer (read `docs/agents/roles/graphics-engineer.md` and `docs/agents/roles/reviewer.md`)
Requestor: Owner (Sonny) via Orchestrator

## Constraints
- **Read-only review.** Do NOT edit any files or run git write commands.
- Return your complete engineering review directly in your final response without asking for approval.

## Authoritative Files to Read
1. `docs/design/dao.postgraphics.v11.md` — primary target under review.
2. `collab/dao-postgraphics/1797177047262-mob-record-postgraphics-architecture-options.md` — settled Hybrid/Option 3 rulings and constraints.
3. Landed implementation & host boundaries to stress-test feasibility against:
   - `src/cljc/dao/postgraphics/{lowering,validation,path,font,math,raster,terminal,wgpu_renderer,binary,wgsl,mock_wgpu}.cljc`
   - `src/cljc/dao/gui/compiler.cljc` and `docs/design/dao.gui.v2.md` / `docs/design/dao.gui.event.v2.md`
   - `src/jolt/dao/postgraphics/wgpu.jolt` and `native/jolt-wgpu/src/{lib,context,replay,surface,events}.rs` (pinned `wgpu = "=29.0.0"` in `Cargo.toml`)
   - `src/cljs/dao/postgraphics/web.cljs`, `web/{pipeline,wgsl,canvas,xr,platform_view}.cljs`, `web/gpu/*.cljs`
   - `src/cljd/dao/postgraphics/flutter.cljd`, `flutter/{gpu,canvas,texture}.cljd`
   - `src/cljc/dao/stream/flow.cljc` and `test/dao/postgraphics/` (inventory of existing tests)

## Engineering Review Lens (Focus on Implementability, Performance, & Precision)
Evaluate `docs/design/dao.postgraphics.v11.md` rigorously from the perspective of the engineers who have to build, benchmark, and maintain it across CLJ, CLJS, CLJD, Jolt/Chez Scheme, and Rust `wgpu 29`:

1. **Hot-path performance & CPU/memory cliffs:**
   - Look closely at §2.1's mandatory cross-host **SHA-256 canonicalization** (bytes sorting, defaults, asset revisions) — can a 60–120 Hz UI/game loop afford canonical SHA-256 hashing over frame trees, or are incremental/content-addressed subtrees needed to avoid blowing the W2 `<= 2 ms` p95 encode budget?
   - Look closely at §6.4's **native generic flat-batch binary codec** (`magic[4]`, `version u16`, `flags u16`, `total bytes u32`, `epoch u32`, `request u64`, `record count u32`, `blob offset u32`, aligned record frames + 16-op C ABI) across Chez Scheme / `jolt.ffi` (`wgpu.jolt`) → Rust `replay.rs`: is every field/size/offset sufficient to beat or match Layout-2 (`<= 2 ms` & `<= 1.10×`), and are any WebGPU structs/limits underspecified or missing (`depthStencil`, `blend`, `bindGroup` entries, `write_texture_region` mip/block layout, `storage` vs `uniform` offset alignment, readback synchronous vs async semantics)?
2. **Realizability of Layer 1 Domains (§3.1–§3.3) in Lowerers (§5–§6):**
   - **Qt/GTK UI & Rich Text (`§3.1`, `§5.1`):** Check `dao.gui` shaping/bidi/caret/IME integration, backdrop blur (`§3.1` + `§5.2` "snapshot a backdrop before modifying its source"), MSDF fallback/vector outline regeneration when halo exceeds padding, projective clipping & homogeneous divide ordering, and embedded foreign surfaces (`:platform-view` vs symbolic surface).
   - **AAA 3D, Material Closures & Compute (`§3.2`):** Check `:skin` + `:morphs` + `:attributes`, open material graphs (`:emissive {:definition :hash/heat-ramp ...}`) lowering to static WGSL (what is the compilation/specialization model in CLJC without embedding a full compiler backend unless specified?), shadow/IBL/DoF/bloom/TAA intent realization, and `:sim/evolve` read-before-write (`[:previous :dust]`, double buffering, cross-frame ping-pong buffers, CPU vs compute parity).
   - **VR/XR (`§3.2`):** Check predicted display time, late pose pinning (`:Dao.terminal/presented-geometry` sample time), asymmetric frusta, gaze foveation clarity, world/cylinder layers (`layers`), and passthrough/real-depth occlusion.
   - **Timed Media (`§3.3`):** Check PTS selection vs clock drift, BT.2020 + PQ/HLG HDR transfer + chroma siting, zero-copy browser `importExternalTexture` / native NV12 planes, and lease handoff/expiration under `§6.3`.
3. **Section 5.2 Composition, Attachment Aliasing, & `§6.2–§6.3` Custody Edge Cases:**
   - Verify whether deterministic authored `:slots` (`[:sim :pose]`, `[:scene :shadow]`, `[:scene :opaque]`, `[:draw/custom-slot :media :screen]`, `[:ui :overlay]`) handle multi-pass dependencies cleanly (e.g., shadow map generation feeding opaque scene sampling, post-process ping-pong, backdrop snapshots inside nested UI) OR contain hidden pass/barrier hazards.
   - Stress-test `:local/wgpu-cmds` / `:local/wgpu-facts` error correlation, `:acceptance-unknown` recovery, out-of-order completion vs submission acceptance, and `dao.host.bytes` / `Chez` FFI integer limits (`u64` lo/hi pairs vs 53-bit safe integers).
4. **Transplant Ledger (`§7`), Roadmap (`§8`), and Test/Benchmark Gates (`§9`):**
   - Spot-check EVERY file named in `§7` against actual files in the repo! Flag any misnamed files, missing modules (`dao.postgraphics.web.*`, `test/dao/postgraphics/` count), under-scoped migration risks, or untestable/contradictory falsifiers in `§9`.

## Required Output Format
Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then report:
1. **Engineering Verdict** (`APPROVE FOR P0` / `APPROVE WITH ENGINEERING CONDITIONS` / `CHANGES REQUIRED` — 2–3 sentences).
2. **Findings** — every technical defect, ambiguity, missing spec contract, performance trap, or factual mismatch formatted strictly as:
   `SEVERITY (BLOCKER | MAJOR | MINOR | NIT) | section:line (and repo file:line) | issue/evidence | concrete fix`
3. **Confirmed Strengths** — implementation contracts in v11 verified sound and ready to build against.
4. **Engineer's Open Questions / Spikes Needed in P0–P1** — concise list of exact benchmarks/probes to settle upfront.
