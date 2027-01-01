Created-GMT: 2026-12-31 10:20:50 GMT
Created-Local: 2026-12-31 17:20:50 +07
Coding-Agent: codex
Session-ID: 01a2cba7-fa91-7881-8297-4fc50c99a97d
# Task: reviewer-earth-moon-dao-star-plan
Role: Architecture Reviewer
Implementers:
- Model: gpt-6.3-astra | Assigned: 1798712450000 | Status: completed | Rationale: Adversarial read-only architecture review of the Earth/Moon -> dao.star v3 refactoring plan against the live codebase on master (53246d569) and ratified design specs.

# Review Prompt: Earth/Moon → Unified `dao.star` v3 Refactoring Plan

Perform an adversarial, read-only architecture review of the Earth/Moon refactoring brief/plan in `collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.prompt.md` against the actual codebase on `master` (`53246d569`) and the ratified design specifications.

Do **not** edit any files. Ground every finding in exact file paths, line numbers, and verified code/spec contracts.

## Files to Inspect
- **Plan Under Review:**
  - `collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.prompt.md`
- **Authoritative Specs:**
  - `docs/design/dao.star.v3.md`
  - `docs/design/dao.postgraphics.v11.md`
  - `docs/design/dao.gui.v2.md` (§9 inline/external `:gui/viewport-3d`)
  - `docs/design/dao.gui.event.v2.md`
  - `docs/design/yang.html.md`
  - `docs/design/dao.star.mode2.md`
  - `public/chp/blog/daostar-unified-app-development.blog`
- **Live Codebase to Cross-Check:**
  - `dao.star` v3 stack: `src/cljc/dao/star/driver.cljc`, `src/cljc/dao/star/dual_peer.cljc`, `src/cljc/dao/star/ui.cljc`, `src/cljc/dao/html/router.cljc`, `src/cljs/dao/postgraphics/web_ui.cljs`, `src/cljd/dao/postgraphics/flutter.cljd`, `src/dev/subsystems.edn`
  - Layer 1/2 3D stack: `src/cljc/yang/gui.cljc`, `src/cljc/yang/postgraphics/wgpu.cljc`, `src/cljc/dao/postgraphics/world.cljc`
  - Existing Earth/Moon stack: `src/cljc/datomworld/demo/earth_moon_{scene,input,session,vm,host,batch_core,mac}.cljc`, `src/clj/datomworld/demo/earth_moon_jvm*.clj`, `src/cljs/datomworld/demo/earth_moon.cljs`, `src/cljd/datomworld/demo/earth_moon.cljd`, `demo/earth_moon_{android,ios,linux,mac,windows}.jolt`

## Review Checklist
1. **Spec & Negative-Contract Fidelity (`D1`, `D3`):**
   - Verify whether emitting `:gui/viewport-3d` + semantic HUD onto `:dao.star/ui` satisfies `dao.star.v3.md` §3 (Negative Contract) and `dao.gui.v2.md` §9 (inline vs. external `:scene` ruling).
   - Confirm zero coupling to `dao.star.cart` and full alignment with current `master` namespaces (`dao.html.router`, `dao.postgraphics.web-ui`, `src/dev/subsystems.edn`, and the `dao.nao` dependency-closure boundary from `e4ec0068d`).
   - Check whether declarative Layer 1 texture/asset identities (`D3`) actually work with `yang.postgraphics.wgpu` and `dao.postgraphics.flutter` / `dao.postgraphics.web` today, or if asset lifecycle / procedural ring generation requires an explicit contract extension.
2. **Real 3D Feature & 4-Runtime Parity Audit (Verify Against Code):**
   - Compare `earth_moon_batch_core.cljc` + `earth_moon_scene.cljc` against `yang.postgraphics.wgpu` + `yang.gui` (`:gui/viewport-3d`) across JVM, JS, CLJD, and Jolt: indexed sphere/ring meshes, perspective camera, ambient + directional lighting, specular/shininess, RGBA textures, procedural ring texture, depth test/write, and offscreen RGBA8 readback oracle.
   - Identify any missing or mismatched features that **must** be closed in Slice 0 before Slice 1/2/3/4 can land.
3. **60–120 Hz Frame Pacing, Continuous Drags & Mode 1 / Mode 2 Custody (`D2`, `D4`):**
   - Audit the proposed split (discrete playback/camera state in Stage 0; 60–120 Hz vsync animation in Peer View A). Does it preserve deterministic `:scripted-seconds` oracle testing and dual-peer convergence?
   - Audit continuous pointer/touch orbit and scrub drags: how should local optimistic preview vs. `:dao.star/input` commits avoid Mode 1 occurrence storms while preserving lossless (or cleanly specified) Mode 2 UCF lift/lower mid-gesture?
   - Check whether `dao.star.driver` supports everything Earth/Moon needs or has subtle gaps for continuous/hybrid 3D+HUD apps.
4. **Six-Platform Host Shell Risks (`D5`):**
   - Inspect all 6 platform entrypoints (Android/iOS Jolt relays + Flutter CLJD, macOS/Linux/Windows Jolt SDL3 + JVM, Web WebGPU + `dao.html.router`) for hidden blockers: Jolt namespace/bundle loadability of `dao.star.*`/`yang.gui`/`yang.postgraphics.*`, Android/iOS `jolt_relay_*` FFI assumptions, CLJD type/closure constraints, macOS AppKit occlusion handling, and Windows D3D12 batch ABI constraints.
5. **Slice Sequencing, Malleability & Falsifiable Gates:**
   - Verify whether Slices 0–5 are properly ordered, independently reviewable, strangler-safe (zero regression to existing pixel-oracle and UCF migration tests), and aligned with `docs/agents/malleability.md`.
   - Flag any missing falsifiable gates or unstated Open Decisions that require Owner ratification before implementation starts.

## Output
Begin your response with:
`Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>`
`Completed-Local: <YYYY-MM-DD HH:MM:SS +07>`

Emit structured findings grouped by severity (**BLOCKER / MAJOR / MINOR / NIT**), concrete recommended plan amendments (with exact file/section citations), and an explicit final verdict (**`CONFIRM: READY_FOR_ARCHITECT`** or **`REQUEST_PLAN_REVISIONS`**) directly to stdout. Do NOT edit any files.
