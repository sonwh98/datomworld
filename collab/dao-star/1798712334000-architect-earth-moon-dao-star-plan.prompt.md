Created-GMT: 2026-12-31 10:18:54 GMT
Created-Local: 2026-12-31 17:18:54 +07
Revised-GMT: 2026-12-31 10:41:00 GMT
Revised-Local: 2026-12-31 17:41:00 +07
Review-Baseline: collab/dao-star/1798712450000-reviewer-earth-moon-dao-star-plan.gpt-6.3-astra.findings.md (codex gpt-6.3-astra, Session-ID: 01a2cba7-fa91-7881-8297-4fc50c99a97d, master 53246d569)
# Task: architect-earth-moon-dao-star-plan
Role: Lead System Architect
Implementers:
- Model: TBD | Assigned: 1798712334000 | Status: pending | Rationale: Design a zero-regression, cross-platform refactoring plan to migrate the Earth/Moon demo onto the unified dao.star v3 architecture across Android, iOS, Linux, macOS, Windows, and Web, incorporating all Codex architecture-review blockers/majors and Owner-ratified decisions.

# Lead System Architect Brief: Refactoring Earth/Moon onto Unified `dao.star` v3 (6 Platforms + Dual Peer Views)

Perform a read-only architectural analysis and produce a concrete, falsifiable implementation plan (do **not** edit any source files) to refactor the Earth/Moon demo onto the unified `dao.star` v3 architecture (`docs/design/dao.star.v3.md`, `public/chp/blog/daostar-unified-app-development.blog`) so **one terminal-agnostic Stage 0 `yin.vm` application core** drives all six target platforms (**Android, iOS, Linux, macOS, Windows, Web**) through swappable peer views:

- **Peer View A (`dao.postgraphics` → `yang.postgraphics.wgpu` → `dao.nao.wgpu`):** 60–120 Hz 3D Earth/Moon/rings scene + semantic HUD across Desktop (macOS/Linux/Windows via Jolt/JVM/CLJD-Flutter), Mobile (Android/iOS via Jolt native adapters & CLJD-Flutter), and Browser WebGPU.
- **Peer View B (`yang.html` + `dao.html.router` over `dao.stream.http.server`):** Browser DOM HUD controls, accessibility, and declarative fallback / dual-attached WebGPU `<canvas>` slot observing the exact same `:dao.star/ui` stream.

**Explicit Scope & Isolation Constraints:**
- `dao.star.cart` is a separate shopping-cart demo. Earth/Moon must have **zero transitive dependency on `dao.star.cart`** and wire strictly to the generic `dao.star` runtime (`dao.star.driver`, `dao.star.facts`, `dao.star.lease`, `dao.star.custody`, `dao.star.ui`, `dao.gui`, `dao.postgraphics`, `yang.html`, `dao.html.router`).
- Preserve the `dao.nao.wgpu` device dependency closure (`test/dao/nao/wgpu/dependency_test.clj`, `e4ec0068d`). Generic device layers must remain unaware of Earth/Moon asset names or GUI/HTML layers.
- Treat `src/cljc/dao/star/dual_peer.cljc` as an integration reference example only—not reusable runtime infrastructure. Keep peer dependencies (especially `yang.html` / `dao.html.router`) injectable so native terminals do not load HTML compilers or routers.

---

## Read First
- **Architecture, Contracts & Review Baseline:**
  - `collab/dao-star/1798712450000-reviewer-earth-moon-dao-star-plan.gpt-6.3-astra.findings.md` (mandatory baseline: 5 BLOCKERs, 8 MAJORs, 5 MINORs, 3 NITs — every item below must be closed in the plan)
  - `docs/design/dao.star.v3.md` (Stage 0–4 pipeline, `:gui/viewport-3d`, Negative Contract §3, `star3-1`–`star3-5`)
  - `public/chp/blog/daostar-unified-app-development.blog` (unified app reframing, terminal-owned frame pacing, Peer View A & B)
  - `docs/design/dao.postgraphics.v11.md` (Layer 1 3D scene/materials/textures, Layer 2 `yang.postgraphics.*`, Layer 3 `dao.nao.wgpu` custody)
  - `docs/design/dao.gui.v2.md` & `docs/design/dao.gui.event.v2.md` (inline/external `:gui/viewport-3d` §9, declarative input/focus policies)
  - `docs/design/yang.html.md` & `docs/design/dao.star.mode2.md`
  - `docs/agents/malleability.md` & `docs/agents/roles/architect.md`
- **Live `dao.star` v3 & Layer 1/2/3 Stack (on `master` `53246d569`):**
  - `src/cljc/dao/star/driver.cljc`, `src/cljc/dao/star/ui.cljc`, `src/cljc/dao/star/dual_peer.cljc`
  - `src/cljc/dao/html/router.cljc`, `src/cljc/yang/html.cljc`
  - `src/cljc/yang/gui.cljc`, `src/cljc/dao/postgraphics/world.cljc`, `src/cljc/yang/postgraphics/wgpu.cljc`, `src/cljc/yang/postgraphics/wgpu/draw2d.cljc`, `src/cljc/yang/postgraphics/wgpu/scene.cljc`
  - `src/cljs/dao/postgraphics/web_ui.cljs`, `src/cljd/dao/postgraphics/flutter.cljd`
  - `src/dev/subsystems.edn`, `test/dao/nao/wgpu/dependency_test.clj`
- **Current Earth/Moon Stack:**
  - Shared `.cljc`: `src/cljc/datomworld/demo/earth_moon_{scene,input,session,vm,host,batch_core,mac}.cljc`
  - Tests: `test/datomworld/demo/earth_moon_{vm,host}_test.cljc`
  - Host shells:
    - Web: `src/cljs/datomworld/demo/earth_moon.cljs`
    - Flutter (CLJD): `src/cljd/datomworld/demo/earth_moon.cljd`
    - JVM Desktop: `src/clj/datomworld/demo/earth_moon_jvm.clj`, `src/clj/datomworld/demo/earth_moon_jvm_swing.clj`
    - Jolt Desktop & Mobile: `demo/earth_moon_{mac,linux,windows,android,ios}.jolt`, `tools/earth-moon-{linux,windows,android,ios,ios-app}/*`

---

## Owner-Ratified Architectural Decisions (Binding)

The following decisions from the Codex architecture review (§9) are **ratified by the Owner** and are binding inputs to the plan:

1. **Scene Representation (`B1`, `B2`, `m1`):**
   - Use a **stable external semantic scene identity** for reusable static geometry (especially the shared sphere), referenced via the executable `:gui/viewport-3d` syntax `:ops [{:portal/root <qualified-id>} cam-op]` (`yang/gui.cljc:2085–2105,3464–3475`, `test/yang/gui/world_test.cljc:154`), paired with an explicitly supplied, versioned World producer and scene-capable observer. Preserve inline `:gui/viewport-3d` coverage separately in tests.
   - Normalize all published numeric data into the portable domain (`dao.stream.codec/finite-number?`, **zero** JVM `clojure.lang.Ratio` in sphere/ring UVs or transforms).
   - Specify clear and depth behavior at the observation/composition boundary. **Never** copy legacy render-state ops (`:frame/clear`, `:state/depth-test`, `:state/depth-write`, `:state/lighting-enable`) into Stage 2.
2. **Material & Ambient-Light Contract (`B2`):**
   - Ratify the minimum Layer 1 appearance contract (ambient light + specular/shininess or equivalent semantic appearance descriptor) required to reproduce Earth/Moon without smuggling device/pipeline state into Layer 1.
3. **Executable GPU Scene + HUD Composition (`B1`):**
   - `yang.postgraphics.wgpu/lower-ui-fragment` currently delegates to `draw2d`, which admits only `:ui/group`, `:vector/shape`, `:text/paragraph`, and `:meta/region` and refuses `:view/portal` with `:children`.
   - A dedicated Layer 2 scene-and-UI composition milestone (**Slice 0D**) is mandatory before Earth/Moon integration: resolve the viewport's external/scoped scene and camera, lower geometry/lighting/textures/transforms/depth into executable device commands, compose the scene with sibling HUD nodes in declared order, preserve clipping/viewport translation/DPI/hit-region correspondence, and refuse unsupported combinations before submission.
4. **Gesture Continuity & Mid-Drag Migration (`B5`, `M3`):**
   - Preserve active-gesture migration parity (`test/datomworld/demo/earth_moon_vm_test.cljc:379–457`: orbit, scrub, resized coordinate-space gestures) via **bounded portable semantic gesture checkpoints** in Stage 0:
     - Terminal owns pointer capture, raw pointer packets, and speculative high-frequency preview using existing orbit/scrub math (avoiding occurrence storms from pointer-move and preventing pointer-down focus commits from staling an active drag).
     - Ordinary drags emit one semantic commit on release; a Mode 2 migration barrier settles/records the accumulated semantic delta into a bounded Stage 0 gesture checkpoint before initiating handoff.
     - The receiving terminal establishes fresh capture and coordinate-space authority and deduplicates subsequent updates via gesture identity and sequence numbers.
     - Preserve existing keyboard and tap-to-toggle behavior with zero regression.
5. **Portable Time Model & Playback Synchronization (`M2`, `m2`):**
   - Define the explicit semantic sampling function:
     `sampled-seconds = base-seconds + elapsed-seconds * 1.134375 * rate`
     applied only when the semantic playback policy permits advancement (paused while scrubbing or unavailable; negative rates supported).
   - Never rely on raw host-local monotonic `:anchor-ms` across hosts: specify the authoritative clock domain, local monotonic baseline reconstruction per receiver, rebasing on pause/resume/rate-change/scrub/reconnect/migration, background-suspension behavior, and maximum permitted peer phase difference.
   - Scripted time (`:scripted-seconds`) is authoritative and bypasses all elapsed-time accumulation.
   - Keep all semantic playback state inside the closed `dao.star.ui` snapshot envelope (`:dao.gui/state`, `:dao.gui/clock-policy`) and declare actions strictly through `:dao.gui/actions` (zero ad-hoc root keys).
6. **Declarative Asset & Procedural Texture Contract (`M1`, `D3`):**
   - Define an injected **terminal asset provider** with: semantic asset address (`:earth-moon/earth`, `:earth-moon/moon`, `:earth-moon/ring`) and immutable revision; expected dimensions and color interpretation; pinned procedural ring generator identity, version, dimensions (`4×256`, resolving the `128×64` batch-fallback discrepancy), and sampling convention; explicit lifecycle states (`loading`, `ready`, `failed`, `retired`); device-generation-aware upload and disposal rejecting late completions from retired generations; and explicit fallback policy.
   - GPU handles and decoded RGBA bytes stay strictly downstream; Stage 0 may observe a semantic asset-failure state only if the HUD needs to display it.
7. **Generic `dao.star.driver` Mode 2 Custody Hardening & Dual-Peer Authority (`B4`, `M4`, `M5`, `m3`):**
   - Harden `src/cljc/dao/star/driver.cljc` in **Slice 0E** before Earth/Moon integration:
     - Export only from a verified, published, parked state (never mark exporting if `publish!` failed / `:unpublished` remains).
     - Fence every ordinary dispatch and yielded `:running-request` resume path against Mode 2 export state.
     - Preserve canonical `:input` across normal and held delivery in `admit-successor!` (fix the `(:event matching)` nil-payload bug).
     - Explicitly define cancellation, expiry, restart, and stale-request disposal; revalidate public occurrence, custody grant, and exchange lifetime before replay; prove post-hand-back publication obeys the same fact barrier.
     - Surface `dao.star.ui` snapshot admission rejections as observable diagnostics instead of silently dropping `:snapshot`.
   - Specify one authoritative fact publisher and ordered ingress topology (`GPU + HTML semantic actions → ordered ingress → driver → VM → committed facts → shared snapshot → GPU & HTML peers`), stream-peer `append!` overflow/resync policy, and single-successor race semantics.
   - Specify the browser Peer View B WebGPU `<canvas>` mount lifecycle inside `yang.html`'s `data-ignore-morph` viewport slot (sizing, DPR, pointer events, preservation across SSE morphs, device loss, reconnect, teardown).
8. **Flutter Backend Strategy & Six-Platform Separation (`B3`, `N1`):**
   - Retain and adapt the **native WGPU offscreen submission/readback/presentation edge** for CLJD (`src/cljd/datomworld/demo/earth_moon.cljd`) where available; treat `dao.postgraphics.flutter` as an explicitly admitted **software fallback** (it currently refuses `:gpu`). Direct Flutter GPU presentation is out of scope unless scoped as a separate milestone.
   - Cover all five Flutter targets (Android, iOS, macOS, Linux, Windows) explicitly in the plan and acceptance matrix.
   - Keep runtime (`JVM`, `JS`, `CLJD`, `Jolt`), host OS (`Web`, `macOS`, `Linux`, `Windows`, `Android`, `iOS`), GPU backend (`WebGPU`, `Metal`, `Vulkan`, `D3D12`, `Software`), presentation mode, and evidence as **separate axes** in the verification matrix.
   - Retain distinct native mobile adapters behind a shared portable interface: Android uses `jolt_relay_host_facts` / `jolt_relay_input_poll`, while iOS uses static UIKit `dao_ios_*` bindings (`dao_ios_surface_get`, `dao_ios_pointer_pop`, `dao_ios_activity`).
   - Preserve macOS AppKit activation order + bounded occlusion recovery (`earth_moon_batch_core.cljc:174–183,201–209`), Windows DX12 batch ABI v1 (`src/jolt/dao/nao/wgpu/native.jolt:13–21,55–60`), and JVM Swing asynchronous UI-thread separation (`earth_moon_jvm_swing.clj`, noting its 60 Hz worker boundary if 120 Hz is targeted).
9. **Pixel Fidelity & Performance Budgets (`M6`):**
   - Separate four guarantees: (1) exact scripted semantic state, (2) repeatable geometry/camera/resource inputs, (3) existing hemisphere & texture-tint threshold oracle compatibility (`earth_moon_mac.cljc:151–169`), and (4) pinned backend-specific reference parity (same-backend exact comparison where feasible; explicit cross-backend tolerance policy), covering Moon-front/Moon-behind, ring visibility, non-default orbit, and resized viewport fixtures.
   - Specify supported hardware, resolution, refresh-rate targets, frame-time percentiles, missed frames, submission latency, startup-time, peak-memory, and mobile bundle-size budgets — verified via real presentation evidence, never callback counts.

---

## Mandatory Slice Plan & Module Architecture

Refine and flesh out the following mandatory slice sequence (from Codex review §7) with exact file scopes, interfaces, and exit criteria:

| Slice | Scope | Required Exit Condition |
|---|---|---|
| **0A** | Freeze current behavior & establish baseline artifacts | Existing oracle, gesture-migration, lifecycle, and host suites recorded against pinned `master` (`53246d569`) |
| **0B** | Four-runtime namespace & portability preflight | Cold load, app creation + first park, snapshot admission (incl. JVM fractional UV normalization), one viewport compile, one input transition, UCF lift/lower, and teardown on JVM, JS, CLJD, and Jolt (incl. restricted mobile bundle startup/memory/size metrics) |
| **0C** | Semantic scene, appearance & asset contract | Ratified external `:portal/root` representation, ambient/specular material contract, terminal asset provider lifecycle, and deterministic `4×256` procedural ring spec |
| **0D** | Executable Layer 2 GPU scene + HUD composition | `yang.postgraphics.wgpu` lowers 3 indexed textured meshes, perspective camera, lighting, depth, clipping, and ordered HUD composition into executable device commands; offscreen RGBA8 capture + pre-submission refusal tests pass |
| **0E** | Generic `dao.star.driver` Mode 2 custody hardening | Publication fencing, yielded-request export guard, held canonical `:input` preservation, cancellation/expiry/replay revalidation, snapshot rejection diagnostics, and hand-back barrier tests pass |
| **1** | Portable Earth/Moon core & dual-peer integration | Single ordered ingress, admitted snapshots, exact scripted state, dual-peer race tests, and bounded gesture-checkpoint migration verified across 4 runtimes |
| **2** | Browser realization (Peer View A + Peer View B) | Live WebGPU scene+HUD, DOM-only fallback gate, simultaneous DOM + WebGPU `<canvas>` slot attachment, HTTP/SSE recovery, DPR resize, device loss, detach/remount |
| **3A** | Desktop Jolt & JVM (macOS, Linux, Windows) | Native Metal/Vulkan/DX12 evidence, macOS occlusion recovery, Windows DX12 batch ABI v1 proof, JVM Swing async presentation, and offscreen oracle parity |
| **3B** | Shared CLJD/Flutter presentation (Desktop + Mobile core) | Native WGPU offscreen/readback edge + admitted software fallback; macOS, Linux, and Windows Flutter targets exercised with measured throughput |
| **4** | Mobile Jolt & Flutter (Android & iOS) | Android `jolt_relay_*` and iOS `dao_ios_*` UIKit lifecycle tests, surface loss/recreation, touch drag/tap, asset & device-generation recovery, shutdown |
| **5** | Legacy retirement | Every verification matrix cell green; legacy-to-replacement coverage ledger (`M8`) 100% closed before deleting legacy `:earth-moon/*` flat-`:frame` host/session/batch files |

*(Slices 0C–0D and 0E may execute in parallel once their contracts and fixtures are pinned.)*

### Target Application Namespace Boundaries (`docs/agents/malleability.md`: 2–5 public `defn`s per focused namespace)
Evaluate and refine this proposed decomposition under `datomworld.demo.*` (keeping generic scene lowering in `yang.postgraphics.*` and device execution in `dao.nao.wgpu`, and verifying `src/dev/subsystems.edn` test-selection coverage for `dao.star.*`):

| Namespace | Responsibility | Target Public Surface |
|---|---|---|
| `datomworld.demo.earth-moon-model` | Portable semantic transitions & time sampling | `initial`, `transition`, `sample` |
| `datomworld.demo.earth-moon-star` | Stage 0 VM application & Stage 2 snapshot projection | `program`, `snapshot`, `open` |
| `datomworld.demo.earth-moon-world` | Semantic external scene & immutable geometry | `scene`, `observation` |
| `datomworld.demo.earth-moon-assets` | Asset manifest & deterministic procedural ring spec | `manifest`, `ring-spec` |
| `datomworld.demo.earth-moon-preview` | Terminal-local gesture preview & reconciliation | `begin`, `update`, `commit`, `cancel` |
| `datomworld.demo.earth-moon-peers` | Generic driver & injectable peer composition | `attach`, `step`, `detach` |

---

## Required Deliverables in Your Plan

1. **Exact Specifications for Slices 0A–0E and 1–5:**
   - Concrete data schemas (Stage 2 `:dao.gui/state`, `:dao.gui/clock-policy`, `:dao.gui/actions`, external `:portal/root` World ops, Layer 1 appearance attributes, terminal asset provider protocol, gesture checkpoint record, and single-authority dual-peer ingress topology).
   - File-by-file ownership boundaries, allowed requires, and exact public `defn` caps.
2. **Legacy-to-Replacement Coverage Ledger (`M8`):**
   - Map every existing `earth_moon_host_test.cljc` and `earth_moon_vm_test.cljc` invariant (retirement, nested dispatch fencing, resize during async render, settled-request non-replay, ownership transfer, busy handoff guard, outstanding reads during surface handoff, bounded input overload, retryable close, active-gesture migration) to its exact replacement owner and test gate.
3. **Six-Platform × Four-Runtime Verification Matrix (`N1`):**
   - Separate columns for **Runtime**, **Host OS**, **GPU Backend**, **Presentation Mode**, **Exact Command**, and **Falsifiable Exit Evidence**.
4. **Mandatory Falsifiable Gates (Executable Commands + Pass Criteria):**
   - Provide exact commands and pass criteria for all 17 gates from the Codex review §8: Negative contract, Portable mesh (incl. JVM fractional UVs), World coverage, GPU submission (3 indexed meshes + textures + camera + lighting + depth + HUD), Scripted oracle, Presentation cadence (real presented frames/percentiles), Occurrence isolation (0 new occurrences during idle animation), Drag boundedness, Dual-peer race, Publication backpressure, Held input, Active gesture migration, SSE recovery, Asset lifecycle (generation fencing), Native lifecycle (occlusion/resize/background/surface recreation), Dependency isolation (`dao.nao.wgpu.dependency-test` + transitive `dao.star.cart` exclusion), and Retirement completeness.
5. **Residual Risks & Verification Notes:**
   - Flag any remaining unknowns that can only be settled empirically in Slice 0B/0D (e.g., DX12 batch validation on Kraken, mobile Jolt bundle memory footprint, 120 Hz Swing presentation feasibility).

Begin your final response with:
`Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>`
`Completed-Local: <YYYY-MM-DD HH:MM:SS +07>`

Output the complete structured plan directly to stdout without waiting for human input. Do NOT edit any files.
