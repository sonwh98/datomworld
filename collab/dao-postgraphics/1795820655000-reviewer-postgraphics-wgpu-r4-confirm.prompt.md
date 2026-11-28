Created-GMT: 2026-11-27 22:50:00 GMT
Created-Local: 2026-11-28 05:50:00 +07
Coding-Agent: agy
Session-ID: 8b2f5e2b-4a80-4a91-a4b4-fce9d813e679 (resume of your r4 review)
# Task: confirm the fix round on docs/design/dao.postgraphics.wgpu.md (r4)

The fix round you requested was applied by a codex gpt-6.1-sol delegate (independent family from
you). It reports all corrections applied; §1–§3.1 remains byte-identical; the file is now 574
lines. Re-read docs/design/dao.postgraphics.wgpu.md and verify each of your 6 sign-off
requirements (§5 of your review) plus the five Medium gaps:

1. §3.2/§3.3/§3.4 restored with exact EDN keys, `:wgpu/ready` caps payload, freezing law
2. `BIND_UNIFORMS` with `buffer_id: i64` + §5.6 validation
3. Light-storage alignment (choice: aligned per-draw segments) + field order vs packing.cljc:52-54
4. `req_id` across the C ABI (frame header), generation correlation moved to wgpu.jolt
5. cfg bytes 9-11 depth/sample-kind; §6.1 depth states incl. DEPTH_ONLY `<=` + write
6. The five Mediums: mip loop bound, BEGIN_PASS sentinels/view typing, static-texture mips,
   mirror sampler, W0b-vs-W5 reconciliation, poll non-destructive + device_lost slot,
   attach_surface extent/handle layout + default-depth resize, Suboptimal/Timeout/Occluded
   mappings, packed-record convention, -7/-2 split, f32 inexact/NaN canonicalization.

For each: CONFIRMED / NOT CONFIRMED with file:line evidence. Flag any NEW defects the fix round
introduced. Then give the final verdict: ready for architectural sign-off, or the remaining
corrections.

Do not edit files. Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
