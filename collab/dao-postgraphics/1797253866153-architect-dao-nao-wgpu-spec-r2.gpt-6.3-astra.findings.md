Created-GMT: 2026-12-14 13:23:29 GMT
Created-Local: 2026-12-14 20:23:29 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: 01a274b2-3dee-7aa3-a78f-faec14aa9ef0
# Task: dao-nao-wgpu-spec-r2
Role: Lead System Architect
Implementers:
- Model: glm-5.4 | Assigned: 2026-12-14 17:40:34 +07 | Status: active | Rationale: Track A P0 architecture specification for dao.nao.wgpu.md
- Status-Event: 2026-12-14 20:11:06 +07 | Model: glm-5.4 | Status: superseded | Rationale: Marathon thinking loop (~2h25m) without emitting docs/design/dao.nao.wgpu.md
- Model: gpt-6.3-astra | Assigned: 2026-12-14 20:11:06 +07 | Status: active | Rationale: Codex flagship Architect assignment to complete docs/design/dao.nao.wgpu.md cleanly

Completed-GMT: 2026-12-14 13:23:29 GMT
Completed-Local: 2026-12-14 20:23:29 Asia/Ho_Chi_Minh

Authored `docs/design/dao.nao.wgpu.md` (420 lines, 46,302 bytes), covering all four P0 Track A deliverables:

- Versioned stream schema, explicit layouts and single-writer custody state machine.
- 40-byte binary codec, complete opcode tables, validation rules and 18 C-ABI signatures.
- Device residency accounting, eviction, transient uploads, atlas barriers and external leases.
- Semantic and Yang manifests, static and cadence ports, frozen selections and presentation milestones.

**Golden-vector verification passed.** An in-memory `python3 -c` check reproduced all five hex packets byte-for-byte:

| Vector | Total bytes | Blob start |
|---|---:|---:|
| Offscreen | 88 | 80 |
| Two-surface selection | 128 | 128 |
| Readback | 96 | 96 |
| Invalid record length | 48 | 48 |
| Invalid UTF-8 | 72 | 64 |

Verified record offsets, alignment, little-endian encoding and 13 additional rejection patches. No scratch files were created.

**Cross-review remains** for the proposed residency estimates, memory ceilings, deadlines and HDR tolerances against measured workloads. Independent Rust decoder conformance remains an implementation gate.

`git status --short` confirms only `docs/design/dao.nao.wgpu.md` (plus collab artifacts). No commit was made.
