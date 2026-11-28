Created-GMT: 2026-11-27 22:40:55 GMT
Created-Local: 2026-11-28 05:40:55 +07
Coding-Agent: glm
Session-ID: 52a920b5-fa63-48ab-a33f-f64c91abe27d (resume of the restoration session)
# Task: apply the argon reviewer's corrections to the restored r4 (dao.postgraphics.wgpu)

Your restoration completed and was independently reviewed (gemini-4-argon-high,
conversation 8b2f5e2b-4a80-4a91-a4b4-fce9d813e679). Verdict: feasible with corrections, NOT yet
ready for sign-off. Read the full review at
collab/dao-postgraphics/1795818731000-reviewer-postgraphics-wgpu-r4-review.gemini-4-argon-high.findings.md
first, then apply ALL of its corrections to docs/design/dao.postgraphics.wgpu.md. You own only
that file. Apply exactly these (details/evidence in the review):

1. **Restore §3.2 (Outbound Effects), §3.3 (Inbound Events), §3.4 (Freezing-Publication Law)**
   after §3.1: exact EDN keys for every `:wgpu/*`, `:surface/*`, `:input/*` message; `:wgpu/ready`
   payload must carry `:device-epoch`, `:surface-epoch`, `:surface-format`, decoded capabilities
   (incl. `min_storage_buffer_offset_alignment`); state whether resource-creation effects carry
   frozen descriptor bytevectors authored by `dao.postgraphics.binary`; §3.4 restates the
   freezing-publication law (host-boundary §2.4) as applied to this vocabulary.
2. **`0x0008 BIND_UNIFORMS` gains `buffer_id: i64`** (§5.2), validated for existence/epoch/
   UNIFORM usage and offset alignment in §5.6.
3. **Light storage alignment + field order** (§5.2/§5.3/§5.4): add `u32
   min_storage_buffer_offset_alignment` to `query_capabilities`; pad per-draw light segments to
   that alignment (or bind whole buffer at offset 0 with vec4-indexed BIND_LIGHTS offset — pick
   one, state it); correct §5.3's header/light field parentheticals to match
   `packing.cljc:52-54` verbatim (12-float header incl. `kind 0 0 0` per light).
4. **`req_id` across the C ABI**: add `req_id: u64` to the `cmd` frame header (or
   `jolt_wgpu_submit_frame` signature); REMOVE `u64 generation_id` from the raw §5.5 poll record;
   `wgpu.jolt` correlates `req_id` -> pending submission to attach the portable string/UUID
   `:generation-id` when emitting `:wgpu/frame-presented`.
5. **`cfg` bytes 9-11** (§5.1): `depth_attachment: u8`, `depth_state: u8` (bit0 test `<=`, bit1
   write), `texture_sample_kind: u8` (0 filterable color, 1 depth/unfilterable); bytes 12-15
   stay reserved 0. §6.1: pipelines declared inside a pass with a depth attachment must state a
   `DepthStencilState` (`Always`/no-write when disabled); `DEPTH_ONLY` honors test `<=` + write.
6. **Medium gaps**: §5.2 mip loop `1 .. (mip_count - 1)`; `BEGIN_PASS` `color_id = -1`
   (u64::MAX) depth-only sentinel (reject both -1 with `-7`) + explicit view-ID vs texture-ID
   typing; static textures with `:texture/mipmap true` (DOWNSAMPLE passes or per-mip
   write_texture uploads — pick one); §5.4 sampler `address` gains `2 = mirror`; §7.4/§8/§10.1
   change iOS static-symbol + machine-type proof from "W5" to pre-freeze "W0b" (W5 keeps only
   full-app soak + interpreter-mode packing perf); §4.2/§4.4/§5.5: non-destructive `poll` when
   needed > cap (no records consumed) + non-evictable `device_lost` slot, `attach_surface`
   initial width/height + `SURF_WINDOW` handle blob layout + auto-resize of default
   `depth_id = 0` texture on attach/resize/reconfigure, and `Suboptimal`/`Timeout`/`Occluded`
   acquisition mappings in §4.4; §5 states the 1-byte tightly-packed, zero-padding record
   convention with per-record byte sizes; §5.6 pins the `-7` (out-of-domain ID, Phase 1) vs
   `-2` (in-domain unknown/stale, Phase 2) split; §7.2 `:f32-bits` Jolt variant coerces
   `(inexact x)` before `bytevector-ieee-single-set!` and all variants explicitly canonicalize
   NaN (`isNaN`/`flnan?` -> `0x7fc00000`).

Constraints: edit ONLY docs/design/dao.postgraphics.wgpu.md; keep every other byte of §1-§3.1
except where a correction above touches it (the §3.2-§3.4 insert); keep numbering consistent
and cross-references resolving; where a correction offers options, pick one and state the
choice in one parenthetical. When done, verify all `## `/`### ` headings and emit a completion
report listing each correction with its new line number.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
