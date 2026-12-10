Created-GMT: 2026-12-10 17:35:40 GMT
Created-Local: 2026-12-11 00:35:40 +07
Coding-Agent: glm
Session-ID: ee6b955e-d156-4e7d-9e92-e67ec3106ffd
# Task: Confirm Phase 5 Remediation Round (Round 2)
Role: Lead System Architect
Implementers:
- Model: gpt-6.2-sol | fix round applied 2026-12-11 00:20–00:29 +07

## Context
Your Phase 5 review (CHANGES REQUESTED) returned 2 MAJORs + 7 MINORs + NITs (findings: `collab/dao-postgraphics/1796921606000-architect-postgraphics-v10-phase5-review.glm-5.4.findings.md`). A `codex` `gpt-6.2-sol` fixer round addressed them on the same uncommitted tree in `/Users/sto/workspace/wt-postgraphics-v10-p5` (branch `feat/postgraphics-v10-phase5`, base `f5941e47`).

## Constraints
- **Read-only (`--permission-mode plan`).** Inspect `git diff f5941e47` (now ~31 files) in `/Users/sto/workspace/wt-postgraphics-v10-p5`.

## Orchestrator verification already executed on the remediated tree (do not re-run)
- `git diff --check`, scoped `cljstyle check`: exit 0
- kondo: 10 errors = unchanged `flutter.cljd` baseline, 7 warnings pre-existing; 0 new
- JVM `bb test:sub:clj dao.postgraphics`: **14 ns, 322 tests, 0 failures**
- CLJS `bb test:sub:cljs dao.postgraphics`: **17 ns, 386 tests, 0 failures**
- Metal probe: exit 0 — `layout_two_phase5_metal_readback` now **14 cases, all pass** (<= 2/255), including YOUR confirmation probes: `lit-directional-positive-z` `[255,255,255,255]` (MAJOR-1), `real-caster-equal-depth-lit` `[255,255,0,255]` + `real-caster-behind-shadowed` `[0,0,0,255]` (MAJOR-2), `lit-mid-gray-with-linear-specular` `[92,127,0,255]` vs `[92,128,0,255]` (MINOR-3), `past-last-split-uses-final-cascade` `[0,0,0,255]` (MINOR-4). 22 ABI / 26 exports preserved.
- Jolt: `wgpu_dispatch_check.jolt` passed; 7 namespaces **198 tests, 52,138 assertions, 0 failures/errors**.
- Remote Dart: still pending, runs post-sign-off per Option A (your C1 finding).

## Fixer dispositions (verify each against the code)
1. MAJOR-1: negation removed in `mesh.wgsl:34` AND demo compensation removed at `earth_moon_mac.cljc:46`; directional readback added (`headless_readback.rs:1926`).
2. MAJOR-2: receiver depth remapped into caster's stored space in `visibility` (`cascades.wgsl:45`), caster shader + Phase 3 fixtures preserved; real-caster readback added (`headless_readback.rs:1995`).
3. MINOR-3: native keeps linear specular (`mesh.wgsl:43`), web now linearizes light colors (`web/wgsl.cljs:304`); mid-gray/specular readback added; 12-light oracle extended (`w0a_capability_matrix.rs:758`).
4. MINOR-4: cascade index clamped (`cascades.wgsl:59`); past-last-split readback added.
5. MINOR-5: WebGPU refusal kept; dead path retained with pending-owner-decision markers (`web/gpu.cljs:27`, `web/gpu/draw.cljs:340`, `web/wgsl.cljs:190`).
6. MINOR-6: rgba8-target acceptance + depth-only refusal tests (`wgpu_renderer_test.cljc:3797`).
7. MINOR-7: lighting + uniform arenas keyed by SHA-256 digest (`wgpu_renderer.cljc:1768, 1914`).
8. MINOR-8: demo emits opcode 10 only for lit draws (`earth_moon_mac.cljc:116`).
9. NITs: mock zero-count restriction removed (opcode 10/22 guard kept deliberately — is that acceptable?); shared capability maps between advertisement and submission checks (`canvas.cljs:30`, `web/gpu.cljs:27`); `bb.edn:7` ABI count; `packing.cljc:22` docstring. Skipped (recorded known-open): layout-1 `:wgsl-len` mock clause, XR multiview identity camera, 3-arity `logical-limit`.
10. Carried Phase 4 (a): Canvas2D `:custom-font-atlas` refusal host test (`canvas_test.cljs:436`). (b): `docs/design/dao.postgraphics.v10.md` updated (halo quantization, atlas flags, mesh limits/refusals, native-only shadowed meshes).

## Task
1. Verify MAJOR-1 and MAJOR-2 fixes in the shaders (sign and depth space) — this is the core of the round.
2. Verify MINOR dispositions 3–8 and the NIT set; accept or reject the deliberately-kept mock opcode guard.
3. Check the spec updates cover your carried note (b).
4. Verdict: `FIXES CONFIRMED` (clears commit; remote Dart remains the post-push condition) or remaining findings in standard format.

## Required Output Format
Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
1. Per-finding confirmation.
2. Verdict (`FIXES CONFIRMED` or remaining findings).
