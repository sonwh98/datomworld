Created-GMT: 2026-12-14 13:11:06 GMT
Created-Local: 2026-12-14 20:11:06 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: dao-nao-wgpu-spec-r2
Role: Lead System Architect
Implementers:
- Model: glm-5.4 | Assigned: 2026-12-14 17:40:34 +07 | Status: active | Rationale: Track A P0 architecture specification for dao.nao.wgpu.md
- Status-Event: 2026-12-14 20:11:06 +07 | Model: glm-5.4 | Status: superseded | Rationale: Marathon thinking loop (~2h25m) without emitting docs/design/dao.nao.wgpu.md
- Model: gpt-6.3-astra | Assigned: 2026-12-14 20:11:06 +07 | Status: active | Rationale: Codex flagship Architect assignment to complete docs/design/dao.nao.wgpu.md cleanly

Author `docs/design/dao.nao.wgpu.md` in `/Users/sto/workspace/datomworld-pg-v11-p0-arch` to satisfy Track A of P0 (§8 and §9) of `docs/design/dao.postgraphics.v11.md`.

Read first:
- `docs/design/datom.world.md`
- `docs/design/dao.postgraphics.v11.md`
- `docs/design/dao.nao.md`
- `src/cljc/yang/frontend.cljc`
- `src/cljc/yang/stage.cljc`
- `src/cljc/dao/postgraphics/binary.cljc`
- `native/jolt-wgpu/src/lib.rs`

Produce the complete specification in `docs/design/dao.nao.wgpu.md`, pinning all four P0 architecture deliverables:

1. **`dao.nao.wgpu.stream` schema & single-writer state machine**:
   - Versioned command and fact vocabulary (§6.1), interned descriptor and pass tables, flat positional command vectors, explicit `BindGroupLayout` / `PipelineLayout` / `VertexLayout` canonicalization (explicitly rejecting `layout: "auto"`).
   - Control transactions (`configure`, `readback`, `drain`, `release`), single-writer state transitions (§6.2), neutral presentation-outcome facts, async readback contract (§6.4), and strict zero-dependency boundary (zero direct or transitive dependency on `dao.postgraphics.*`, `yang.*`, or `yin.vm`).
2. **40-byte little-endian binary codec + golden vectors**:
   - Exact 40-byte header (`magic[4]`, `version u16`, `flags u16`, `total_bytes u32`, `epoch u32`, `surface_slot u32`, `surface_generation u32`, `request u64`, `record_count u32`, `blob_start u32`), 8-byte alignment rules, record framing (`op u16`, `flags u16`, `aligned_byte_len u32`), complete enum tables, scalar widths, presence bits, and per-version limits.
   - Fail-closed validation rules (unknown versions/tags/flags, invalid UTF-8, overflow, truncation, out-of-range IDs, misalignment, overlapping sections, trailing junk, impossible counts).
   - `u64` `[lo hi]` `u32`-pair arithmetic rules across CLJ/CLJS/CLJD/Jolt (no flattening through JS Number).
   - Exact 18 native C-ABI symbols (`abi_version`, `last_error`, `open`, `close`, `capabilities`, `epoch`, `attach_surface`, `configure`, `detach`, `import`, `release`, `define`, `upload`, `execute_batch`, `destroy`, `poll`, `drain`, `readback`) with exact signatures (including `u32` epoch).
   - Concrete hex golden vectors covering: (a) offscreen batch, (b) two-surface selection batch, (c) control/readback batch, and (d) malformed/rejection vectors. Verify all byte lengths, offsets, alignments, and little-endian encodings arithmetically using an in-memory `python3 -c '...'` check (do NOT write scratch files to `/tmp` or leave untracked scripts in the repo).
3. **VRAM & pipeline residency accounting rules**:
   - Single per-device ledger (§6.3) with `prospective(needed) = live + pending-create + quarantined-destroy + reserved + needed <= budget`.
   - Conservative residency estimates for shader modules and compiled pipeline binaries, mip/block-rounded texture sizing, victim eviction (`[last-used-frame alloc-seq]`), child-view-before-parent destroy protocol, transient upload keying/reaping/cap (default 16), atlas `R -> R+1` barrier, and external import leases.
   - P0-pinned limits: per-device memory limits, max frame and blob sizes, deadline policy, and supported SDR/HDR color tolerances per v11 §9.
4. **`dao.postgraphics` and `yang.postgraphics` manifest schemas & port contracts**:
   - Portable semantic profile schema (§2.1.1) and contributor interface.
   - Yang frontend manifest (`:yang.frontend/id :yang.postgraphics/wgpu`, SPI 1, §5.0).
   - Static (`yang.stage` `:complete` generations + in-band `:seal`) vs. cadence-paced multi-port reducer ports (§4.2, §5.2), frozen attempt selection record, and surface adapter presentation-milestone declarations.

Work only in `docs/design/dao.nao.wgpu.md`. Produce the complete deliverable without waiting for human interaction. Do not commit or run `git commit`.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then summarize the pinned schemas, golden vector byte/offset verification, any open notes for cross-review, and confirm `git status --short` shows only `docs/design/dao.nao.wgpu.md` (plus collab artifacts).
