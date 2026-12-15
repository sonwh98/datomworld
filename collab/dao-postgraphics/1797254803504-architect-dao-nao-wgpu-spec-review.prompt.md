Created-GMT: 2026-12-14 13:26:43 GMT
Created-Local: 2026-12-14 20:26:43 +07
Coding-Agent: qwen
Session-ID: 1f6dfee4-2465-47ca-acbc-8410a85cb493
# Task: dao-nao-wgpu-spec-review
Role: Lead System Architect
Implementers:
- Model: qwen4-max | Assigned: 2026-12-14 20:26:43 +07 | Status: active | Rationale: Cross-family Architect review of docs/design/dao.nao.wgpu.md (authored by gpt-6.3-astra)

Perform a read-only architecture review of `docs/design/dao.nao.wgpu.md` in `/Users/sto/workspace/datomworld-pg-v11-p0-arch`.

Read first:
- `docs/design/datom.world.md`
- `docs/design/dao.postgraphics.v11.md`
- `docs/design/dao.nao.wgpu.md`
- `docs/design/dao.nao.md`
- `src/cljc/yang/frontend.cljc`
- `src/cljc/yang/stage.cljc`
- `native/jolt-wgpu/src/lib.rs`

Evaluate against v11 P0 Track A requirements and datom.world's 6 invariants:
1. **`dao.nao.wgpu.stream` & zero-dependency boundary**: Is the command/fact schema complete, single-writer custody total/pure, `layout: "auto"` rejected, and Layer 3 cleanly isolated from `dao.postgraphics.*`, `yang.*`, and `yin.vm`?
2. **40-byte LE binary codec & golden vectors**: Independently verify the arithmetic, field offsets, byte lengths, 8-byte alignments, enum indices, presence masks, validation bounds, `[lo hi]` u64 pair rules, 18 C-ABI signatures (`u32` epoch), and every hex byte of Golden Packets A, B, C, and D (all rejection patches + invalid UTF-8) using read-only inspection (or `python3 -c` arithmetic check if allowed under plan mode, otherwise verify every byte carefully by inspection).
3. **VRAM & pipeline residency accounting**: Check `prospective(needed) <= budget`, conservative module/pipeline estimates, block/mip texture formulas, child-view-before-parent destroy protocol, transient cap (16), atlas R->R+1 barrier, external leases, and P0-pinned ceilings/deadlines/SDR+HDR tolerances.
4. **Manifests & ports**: Check `dao.postgraphics/profile`, `yang.postgraphics/wgpu` (`yang.frontend` SPI 1), `yang.stage` static vs cadence multi-port reducer ports, frozen selection record, and surface milestone declarations.

Do NOT edit files.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then report: severity | section/line | invariant/evidence | recommended correction (using P0-P3 severity), and explicitly state whether you APPROVE or REQUEST CHANGES on `docs/design/dao.nao.wgpu.md` for P0 Track A exit.
