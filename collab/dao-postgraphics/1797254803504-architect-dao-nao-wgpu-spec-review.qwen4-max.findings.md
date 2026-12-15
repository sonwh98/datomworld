Created-GMT: 2026-12-14 13:26:43 GMT
Created-Local: 2026-12-14 20:26:43 +07
Coding-Agent: qwen
Session-ID: 1f6dfee4-2465-47ca-acbc-8410a85cb493
# Task: dao-nao-wgpu-spec-review
Role: Lead System Architect
Implementers:
- Model: qwen4-max | Assigned: 2026-12-14 20:26:43 +07 | Status: active | Rationale: Cross-family Architect review of docs/design/dao.nao.wgpu.md (authored by gpt-6.3-astra)

Completed-GMT: 2026-12-14 13:41:00 GMT
Completed-Local: 2026-12-14 20:41:00 Asia/Ho_Chi_Minh

# Architecture review — `docs/design/dao.nao.wgpu.md` (v1, 420 lines)

Verdict: **APPROVE for P0 Track A exit**.

The device contract is complete, internally consistent, and faithful to v11 §§2,4–6,8–9 and the six datom.world invariants. All four golden packets and all 15 rejection variants verify byte-for-byte by independent inspection. Zero P0/P1 defects.

Tracked P2 clarifications (3) and P3 nits (4) for resolution before P2 codec implementation:
- P2 | §2 notation (line 40) + §8 (357–414) | State "booleans encode as u32 0/1" explicitly; add a golden packet exercising render-pipeline (fragment+targets+depth+blend), sampler with compare, and shader-module (H digest + T WGSL), plus a facts packet (`frame-submitted` + `completed-prefix`).
- P2 | §3 limits (line 196) vs §5 (229) | Clarify explicitly that the 32 MiB descriptor/pass-metadata cache is host memory, outside the 512 MiB device VRAM ledger.
- P2 | §6 (249–281) | Pin `last_error` overflow rule (copy first `cap` bytes or `-7` + required length in `written`, never split a UTF-8 scalar) and `written` semantics on `-7` vs success.
- P3 | §8 A prose (361) | Clarify "blob at absolute 80, section-relative offset 0, length 4, four pad bytes".
- P3 | §8 (359) | Clarify each golden case boots a fresh session/epoch instance so monotone-request rule isn't tripped by replaying A→B→C together.
- P3 | §3 op 32 (117) | Clarify "when the color's resolve bit is set".
- P3 | §7 (306) | Add cross-reference to v11 §2.1 "Ephemeral local publication".
