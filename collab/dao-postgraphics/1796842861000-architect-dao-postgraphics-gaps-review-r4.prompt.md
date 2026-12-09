Created-GMT: 2026-12-09 19:22:30 GMT
Created-Local: 2026-12-10 02:22:30 +07
Coding-Agent: codex
Session-ID: 01a25c33-36a3-7fe2-90a7-c6b2cb515f62

# Task: dao-postgraphics-gaps-review-r4

Role: Lead System Architect

Implementers:
- Model: gpt-6.2-astra | Assigned: 2026-12-10 02:22:30 +07 | Status: active | Rationale: Resumed Lead System Architect thread for final sign-off verification of Revision 3 of docs/design/dao.postgraphics-gaps.md.

Re-review `docs/design/dao.postgraphics-gaps.md` (Revision 3) in read-only mode against all 16 findings from your r3 review (2 BLOCKER, 11 HIGH, 3 MEDIUM).

Verify specifically:
1. Both r3 BLOCKERs are cleanly resolved:
   - Poll `kind = 4` (`:wgpu/error`) and the 14-byte common header (`u16 kind, u64 req_id, u32 device_epoch`) are preserved intact; `:wgpu/submission-completed` uses negotiated `u16 kind = 5` (23B: `kind`, `req_id`, `device_epoch`, `u64 submission_seq`, `u8 status`).
   - Retirement is negotiated independently via `jolt_wgpu_extension_bits()` (never inferred from layout-2); native `Context` is the sole `submission_seq` authority returned synchronously on accepted submit (and never incremented on refusal); contiguous-prefix watermark is stored in a dedicated lossless `AsyncFacts` slot outside the 64 KiB diagnostic buffer.
2. All 11 HIGH and 3 MEDIUM findings are resolved cleanly:
   - Pre-attach `jolt_wgpu_device_epoch` / host epoch translation, `:wgpu/ready` creating zero surfaces, unified `:surface-epoch`, host-injected `0x1b` selector.
   - Whole-frame capability predicate (`:mixed-2d-3d-order`, `:offscreen-target-transitions`) + real GPU fence vs CPU-only retirement distinction.
   - `poll!` retry loop + 1-arg `decode-poll` compatibility wrapper.
   - Full-budget suspend/resume eviction admission state machine with quarantined `:evicting-resources`.
   - Role/usage/representation `:static-buffers` keys + full zero CPU-retention audit.
   - Linearized atlas read/patch ordering + explicit `:wgpu/atlas-lost` recovery event.
   - Single Cartesian 2D `ortho` matrix (`wgpu_renderer.cljc:599`).
   - Explicit `:instances` RGBA8 round-half-up quantization + independent aligned chunk segments.
   - Authoritative per-kind active bind-group table + `context.rs:819` `groups = [true, true, false]` override for `kind == 3`.
   - Whole-sequence `Depth24PlusStencil8` planning + balanced stencil-zero invariant (dropping unsupported reset draw) + restored push/draw/pop `STENCIL_REF`/mode rules.
   - Text geometry cache key including baked `:baseline-x`/`:baseline-y`/`:color`.
   - Exact MSDF halo UV/quad expansion derived from atlas dimensions, UV span, quad size, scale, and padding.
   - Android `:inherit` restricted to layout-1 + checked 32-bit Xlib XID conversion.
   - `:wgpu/frame-submitted` named as sole linearization event committing persistent-target revisions (immune to late `req_id=0` async errors).

Do NOT edit any files. Produce the complete verification review in your final response without waiting for human input.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then provide:
1. Verdict (`APPROVED`, `APPROVED WITH CONDITIONS`, or `CHANGES REQUESTED`).
2. Any remaining or newly introduced findings in exact format: `severity | file:line | invariant/evidence | recommended correction` (or explicitly state `None` if all findings are resolved).
3. Brief confirmation summary.
