Created-GMT: 2026-12-10 17:20:32 GMT
Created-Local: 2026-12-11 00:20:32 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: `dao.postgraphics` v10 Phase 5 Remediation (Architect Round 1)
Role: Graphics Engineer (V10 Phase 5 Fixer)
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-11 00:20 +07 | Status: active | Rationale: codex quota 54%, owner directive to use codex; cross-family vs glm-5.4 reviewer

## Context
Your Phase 5 implementation in `/Users/sto/workspace/wt-postgraphics-v10-p5` (branch `feat/postgraphics-v10-phase5`, base `f5941e47`, uncommitted) received glm-5.4 verdict **CHANGES REQUESTED**. Findings file (authoritative, read in full): `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796921606000-architect-postgraphics-v10-phase5-review.glm-5.4.findings.md`.

## Constraints
- Work ONLY in `/Users/sto/workspace/wt-postgraphics-v10-p5`. Do NOT touch `master`, other worktrees, or `.jolt/cpcache/`. Leave edits uncommitted. Ensure `native/jolt-wgpu/src/mesh_unlit.wgsl` remains present (still untracked — that is fine).
- The reviewer gave concrete confirmation probes for both MAJORs — implement the suggested readbacks so the fixes are pinned by tests.

## Required fixes
1. **MAJOR-1** `native/jolt-wgpu/src/mesh.wgsl:34` — directional light sign inverted vs CPU reference (`raster.cljc:238`, `raster_test` `blinn-phong-directional-diffuse`) and web (`web/wgsl.cljs:316`). Remove the negation; ALSO drop the compensating negation in `datomworld/demo/earth_moon_mac.cljc:47` in the same change (else the demo inverts). Add a directional-light readback probe (kind.x=1, direction [0 0 1], normals [0 0 1] must be lit).
2. **MAJOR-2** `native/jolt-wgpu/src/cascades.wgsl:50` — casters store remapped depth (`mesh_unlit.wgsl:14` remap `(z+1)/2`), `fs_shadowed` compares unremapped `projected.z` ⇒ shadows under-trigger. Unify depth space (reviewer offers either direction; pick the smaller change and state it). Add a readback rendering an actual caster: z=+0.5 caster into a cascade map, receivers at z=+0.5 (lit) and z=+0.6 (must be shadowed/black). Mind Phase 3 probe fixtures that expect raw z=−0.5 → 0.25 (reviewer's note) — update fixture positions if you remove the remap.
3. **MINOR-3** lighting parity: native linearises `:material/specular` but CPU/web do not; web skips linearising light colours (CPU `raster.cljc:232` and native do). Take CPU as canonical — change native + web to match CPU; add mid-gray-light + specular readback.
4. **MINOR-4** `cascades.wgsl:60` — clamp cascade `index` to final split past the last split (match `raster.cljc:770-781` and web); add past-last-split readback.
5. **MINOR-5** `web.cljs:76` — WebGPU shadow maps flipped to refused, leaving dead code in `web/gpu/draw.cljs:340-415`, `web/wgsl.cljs:190-276`; `csm-cascaded-shadows-dispatch-and-uniforms` deleted. Reviewer flags this as an owner decision — do NOT delete; keep the refusal, add a code comment marking the dead path as pending owner decision (native-only shadowed meshes), and note it in your report.
6. **MINOR-6** add tests: rgba8-target albedo acceptance case + depth-only `:mesh-albedo-requires-color-texture` refusal case.
7. **MINOR-7** lighting/uniform arena buffers keyed on full frozen bytes with retained CPU bytes — switch key to a digest (e.g. existing hash util) so CPU bytes are not permanently retained; do NOT redesign into ring buffers this round.
8. **MINOR-8** `datomworld/demo/earth_moon_mac.cljc:110-116` — emit `:lights` (opcode 10) only for lit draws (builtin kind 3 unlit now rejects it).
9. **MINOR-9 (C1)** remote Dart — orchestrator handles; skip.
10. **NITs (fix the cheap, safe ones):** (a) `mock_wgpu.cljc` — align legacy-mock strictness with native where trivially safe (document any clause you keep stricter); (b) `canvas.cljs:392` / `gpu.cljs:320-322` capability-map defaults contradicting `canvas2d-capabilities` — make `{:version 2 ...}` semantics explicit/consistent and add `:mesh-3d-light-limit` to `webgpu-capabilities`; (c) `bb.edn:7` "eighteen-symbol ABI" → correct count; (d) stale `max-packed-lights` docstring `packing.cljc:22-26`. Skip: layout-1 `:wgsl-len` mock clause, XR multiview identity camera, 3-arity `logical-limit` (record as known-open).
11. **Carried Phase 4 note (a):** add a Canvas2D or Flutter host-level test for the `:custom-font-atlas` refusal.
12. **Carried Phase 4 note (b):** update `docs/design/dao.postgraphics.v10.md`: halo quantization rule (largest cent not exceeding limit), `:custom-font-atlas`/`:gpu-font-atlas` capability flags, `:mesh-3d-light-limit`, `:mesh-light-limit-exceeded`, `:mesh-albedo-requires-color-texture`, WebGPU `:mesh-3d-shadowed false`, shadowed-meshes-native-only status.

## Acceptance criteria (run these; orchestrator re-verifies)
- `git diff --check`, scoped `cljstyle check` exit 0; kondo no new errors.
- `bb test:sub:clj dao.postgraphics` and `bb test:sub:cljs dao.postgraphics` 0 failures.
- `bash ./tools/jolt-wgpu-build.sh probe --layout-2` exit 0 INCLUDING the new directional-light, real-caster-shadow, mid-gray/specular, and past-last-split readbacks; 22 ABI / 26 exports.
- `wgpu_dispatch_check.jolt` + Jolt 7 postgraphics namespaces 0 failures.
- BOTH cargo profiles if feasible (`--layout-2` at minimum, plus default profile since `context.rs` is shared).

## Required Output Format
Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
1. Per-finding disposition (fixed/skipped+reason), file:line of each change.
2. Verification commands with exact outcomes.
