Created-GMT: 2026-12-15 09:21:41 GMT
Created-Local: 2026-12-15 16:21:41 +0700
Coding-Agent: qwen
Session-ID: f6990253-f1ec-4b79-bbbe-e7be5e96d032
# Task: dao-nao-wgpu-p2-spec-polish-review
Role: Lead System Architect
Implementers:
- Model: qwen4-max | Assigned: 2026-12-15 16:21:41 +0700 | Status: active | Rationale: Cross-family Architect review of glm-5.4's P2/P3 polish edits to docs/design/dao.nao.wgpu.md

Worktree: `/Users/sto/workspace/datomworld-pg-v11-p1-spec` (branch `feat/postgraphics-v11-nao-wgpu-p2-polish`, base `a8f3b1b3`).

Read first:
- `/Users/sto/workspace/datomworld-pg-v11-p1-spec/docs/design/dao.nao.wgpu.md`
- `/Users/sto/workspace/datomworld-pg-v11-p0-arch/collab/dao-postgraphics/1797254803504-architect-dao-nao-wgpu-spec-review.qwen4-max.findings.md` (your prior Track A review listing the 3 P2 + 4 P3 items)
- `/Users/sto/workspace/datomworld-pg-v11-p1-spec/collab/dao-postgraphics/1797325102381-architect-dao-nao-wgpu-p2-polish-resume.glm-5.4.findings.md` (impl report incl. 4 changes beyond the 7 items)
- `/Users/sto/workspace/datomworld/docs/design/dao.postgraphics.v11.md` (§2.1, §6)

## Review Instructions (Read-Only `--approval-mode plan`)

Do NOT edit any files.
1. Verify all 3 P2 clarifications and 4 P3 nits from `1797254803504-architect-dao-nao-wgpu-spec-review.qwen4-max.findings.md` are cleanly resolved in `docs/design/dao.nao.wgpu.md`:
   - §2 `bool` encoding (`u32` `0/1`) + §8 new golden **Packet E** (`shader-module` H+T, `sampler` w/ compare, `render-pipeline` w/ fragment + 2 targets + blend + depth/stencil) and **Packet F** (`facts`: `frame-submitted` + `completed-prefix`)
   - §3 vs §5 host memory distinction for the 32 MiB descriptor/pass-metadata cache
   - §6 `last_error` overflow rule (`-7` + required `written`, scalar-boundary cut, no partial copy)
   - All 4 P3 nits (§8 A prose offsets, §8 fresh session/epoch preamble, §3 op 32 resolve bit, §7 "Ephemeral local publication" cross-ref)
2. Independently verify the hex arithmetic, field offsets, enum codes, BLAKE3/UTF-8 consistency, and alignment of all §8 packets (especially newly added Packets E and F and the 4 added rejection cases in D). Note any byte-level or prose discrepancy.
3. Explicitly adjudicate (`ACCEPT` vs `REVERT`/`ADJUST`) each of the **4 extra clarifications** `glm-5.4` added ("Changes beyond the seven items": depth masks clause in §2, 4 extra D rejection rows, full 9-ack + outcome reply in F, and MSAA pass in E).
4. Emit explicit **`APPROVE`** or **`REQUEST CHANGES`** verdict with severity-classified findings (P0/P1/P2/P3) and exact line citations.

Begin your final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS Asia/Ho_Chi_Minh (+07)>
