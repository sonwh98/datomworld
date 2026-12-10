Created-GMT: 2026-12-10 16:00 GMT
Created-Local: 2026-12-10 23:00 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: Implement `dao.postgraphics` v10 Phase 5 — General `:draw3d/mesh` & Mixed 2D/3D Rendering
Role: Graphics Engineer (V10 Phase 5 Engineer)
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-10 23:00 +07 | Status: active | Rationale: owner directs codex use (54% quota, resets ~20h); cross-family vs glm-5.4 reviewer

## Context
`dao.postgraphics` v10 Phases 1–4 are done: `feat/postgraphics-v10-phase5` at `f5941e47` (includes Phase 4 + remediation, review-confirmed by glm-5.4). Worktree: `/Users/sto/workspace/wt-postgraphics-v10-p5`.

## Authoritative Specification
`docs/design/dao.postgraphics.v10.md` **§6 Phase 5** (read it in full) and the **§7 Verification Matrix** Phase 5 rows. Summary (spec is authoritative where these differ):
- Lift `:external-texture`-only and `:lighting-enabled false`-only rejections in `wgpu_renderer.cljc`.
- **Material/pipeline matrix:**
  - **Unlit (`kind 3`, builtin):** dedicated `mesh_unlit.wgsl` with zero static reference to `@group(2)`/`lighting`; `inverse_model`; `@group(1)` albedo view/sampler or 1×1 white `:placeholder`; scoped to builtin `kind == 3` in `context.rs` (no `@group(2)` layout element).
  - **Lit (`kind 2`):** `mesh.wgsl` (`MESH_LIT=true`), `inverse_model`, `@group(1)` albedo (or `:placeholder`), `@group(2)` `Lighting` via opcode `10` aligned to negotiated `min_storage_buffer_offset_alignment`; `max_lights = floor((max_storage_buffer_binding_size - 48) / 48)`; `logical_count == 0` binds 1 zeroed dummy `Light` (`physical_count = max(1, logical_count)`, `header.camera_count.w = 0.0`).
  - **Shadowed (`kind 22`):** `cascades.wgsl` (`fs_shadowed`), untextured vertex-colored only (`:texture nil`, `:lighting-enabled false`), `world_to_view` in matrix slot 2, `@group(1)` + `@group(2)` via opcode `0x1d`.
  - **Textured or lit + shadowed:** reject before submission with `:wgpu/unsupported` (`:reason :shadowed-mesh-requires-untextured-unlit`).
- Update `mock_wgpu.cljc` storage-limit validation (offset alignment + binding size against negotiated limits).

## Constraints
- Work ONLY in `/Users/sto/workspace/wt-postgraphics-v10-p5` on `feat/postgraphics-v10-phase5`. Do NOT touch `master`, other worktrees, or `.jolt/cpcache/`. Leave edits uncommitted for orchestrator verification.
- Preserve Phases 1–4 invariants (retirement accounting, eviction buckets, stencil clipping, instancing, MSDF typography). §1 boundary contract applies (explicit `:wgpu/unsupported` refusals, no silent degradation, mock parity, tri-host honesty: `web/gpu/*`, `canvas.cljs`, `flutter.cljd` refuse unimplemented Phase 5 capabilities explicitly).
- Native: `native/jolt-wgpu/src/` WGSL + `context.rs` pipeline scoping; extend `native/jolt-wgpu/probes/headless_readback.rs` with §7 Metal readback cases (record `[backend format sample-count adapter]`, tolerance `<= 2/255`); keep the 22-ABI export surface unchanged.
- Portable `.cljc` rules: `:cljd` first in reader conditionals, no `case` on sets. Run `cljstyle fix` on edited files.
- Web WGSL mirror (`src/cljs/dao/postgraphics/web/wgsl.cljs`) must stay in sync with native WGSL or handle boundaries explicitly.

## Tests (§7 Phase 5 rows)
Add renderer tests per material class (unlit placeholder albedo, lit zero-light dummy binding + negotiated alignment, shadowed untextured acceptance + textured/lit rejection reason), mock storage-limit checks, `binary`/`lowering` coverage for new opcodes as spec requires, and web/canvas/flutter refusal tests.

## Acceptance criteria (orchestrator will re-run; you must run these first)
- `git diff --check` exit 0; scoped `cljstyle check` exit 0; `clj -M:kondo --lint` no new errors in `.cljc`/`.cljs`.
- `bb test:sub:clj dao.postgraphics` and `bb test:sub:cljs dao.postgraphics`: 0 failures.
- `bash ./tools/jolt-wgpu-build.sh probe --layout-2`: exit 0 including new Phase 5 readback cases; 22 ABI / 26 exports preserved.
- `wgpu_dispatch_check.jolt` + Jolt 7 postgraphics namespaces: 0 failures.

## Required Output Format
Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
1. Per-requirement implementation summary (§6 bullets) with file:line.
2. Verification commands run with outcomes (exact counts).
3. Anything intentionally skipped or refused, with reasons.
