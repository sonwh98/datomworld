Created-GMT: $(date -u '+%F %T') GMT
Created-Local: $(date '+%F %T %z')
Coding-Agent: qwen
Session-ID: pending (qwen4-max session)
# Task: P3 phase planning — unit breakdown under the owner's shared-core/effect-boundary directive
Role: Lead System Architect
## Owner directive (verbatim, 2026-12-19 — BINDING on all P3 design)
"the web implementation and the native implementation should share as much cljc code as possible. make sure there isnt redundant divergent implementations for the same features/functionalities. The difference between the web and the native version should be on the host boundary by algebraic effects"
## Inputs (read first)
1. docs/design/dao.nao.wgpu.md (ratified contract: §5.1 invariants, §6 host seams incl. minimal batch ABI, §8.2 cutover, §9 gates) + docs/design/dao.postgraphics.v11.md §§7-9 (P3 rows)
2. P3 scope digest: collab/dao-postgraphics/1797664151000-planner-p3-scope-digest.qwen-cli.stdout.log
3. wgpu-rs 29 audit + WGSL divergence (gemini): collab/dao-postgraphics/179769129800{0,1}-*.findings.md; ledger rows 543-545 + w0a defect
4. D2 shared-core audit: collab/dao-postgraphics/1797692*-reviewer-d2-shared-core-audit.gpt-6.2-sol.findings.md (may not exist yet at dispatch — if absent, plan to incorporate on arrival and say so)
5. Merged D1 code shape: src/cljc/dao/nao/wgpu/*
## Required deliverable sections
1. SHARED-CORE COHERENCE MAP: every P3 capability (native FFI seam, flat codec + independent Rust decoder, external/plane import fallbacks, headless readback, surface handling, replay) -> what is cljc-portable vs host-only. Hard rule: host files (cljs web, jolt native) contain ONLY effect handlers/marshaling; portable programs emit effect DESCRIPTIONS (mirroring boundary.cljc's existing effect model); any proposed logic duplication must be rejected with the consolidation alternative.
2. EFFECT-BOUNDARY SPEC: the shared effect-operation vocabulary (names, shapes, handler obligations both hosts must satisfy — same-task acquire, submit, present-as-implicit, map, poll, teardown fences); how wgpu-rs-side differences (no external texture, SurfaceError removal, depth-aspect readback) are expressed as handler capabilities + capability negotiation, NOT as portable branches.
3. P3 UNIT BREAKDOWN: ordered units (spike, codec+decoder, seam FFI, plane-upload media, probes on 4070/shiva + Metal/darkstar, v10 retirement checklist w/ owner gates), each with acceptance evidence, lanes, and dependency on P2 sign-off — retirement work stays blocked until parity + owner ratification; everything else may run concurrently with P2 close-out.
4. SHIVA PREP LIST: driver/toolchain checks, the w0a isolation defect fix, reboot-idempotent lane scripts.
5. OWNER-DECISION QUEUE for P3 sign-off (Flutter retirement, D3D12 provisioning, workload disposition) — pre-framed with recommendations.
## Constraints
READ-ONLY except findings; no re-litigation of ratified items; cite path:line; keep under ~200 lines, unit-table-first.
## Deliverable
collab/dao-postgraphics/${N2}-architect-p3-planning.qwen4-max.findings.md with standard Completed header.
