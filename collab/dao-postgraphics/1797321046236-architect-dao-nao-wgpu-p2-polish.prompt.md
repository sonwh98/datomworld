Created-GMT: 2026-12-15 07:50:46 GMT
Created-Local: 2026-12-15 14:50:46 +0700
Coding-Agent: glm
Session-ID: 3781846c-d649-4302-83ae-4a31b0ea6f22
# Task: dao-nao-wgpu-p2-spec-polish
Role: Lead System Architect
Implementers:
- Model: glm-5.4 | Assigned: 2026-12-15 14:50:46 +0700 | Status: active | Rationale: Resolve qwen4-max's 3 tracked P2 clarifications and 4 P3 nits in docs/design/dao.nao.wgpu.md ahead of P2 codec work

Worktree: `/Users/sto/workspace/datomworld-pg-v11-p1-spec` (branch `feat/postgraphics-v11-nao-wgpu-p2-polish`, at `a8f3b1b3`).

Read first:
- `docs/design/dao.nao.wgpu.md`
- `/Users/sto/workspace/datomworld-pg-v11-p0-arch/collab/dao-postgraphics/1797254803504-architect-dao-nao-wgpu-spec-review.qwen4-max.findings.md`
- `docs/design/dao.postgraphics.v11.md` (§2.1, §6)

Apply cleanly in `docs/design/dao.nao.wgpu.md` all 3 P2 clarifications and 4 P3 nits logged by `qwen4-max`:

1. **P2 — §2 notation + §8 golden vectors**:
   - State `"booleans encode as u32 0/1"` explicitly in §2 notation.
   - Add a new golden packet in §8 exercising **`render-pipeline`** (with fragment stage + color targets + depth/stencil state + blend state), **`sampler` with compare**, and **`shader-module`** (including `H` digest + `T` WGSL text), PLUS a **`facts` packet** exercising `frame-submitted` + `completed-prefix`!
2. **P2 — §3 limits vs §5 residency ledger**:
   - Clarify explicitly that the 32 MiB descriptor/pass-metadata cache is host memory, outside the 512 MiB device VRAM ledger.
3. **P2 — §6 `last_error` overflow rule**:
   - Pin the exact `last_error` overflow rule (copy first `cap` bytes vs `-7` + required byte length in `written`, never splitting a UTF-8 scalar boundary) and clarify `written` semantics on `-7` vs success.
4. **P3 (4 nits)**:
   - §8 Packet A prose: clarify `"blob at absolute 80, section-relative offset 0, length 4, four pad bytes"`.
   - §8 preamble: clarify each golden case boots a fresh session/epoch instance so the monotone-request rule isn't tripped by replaying A -> B -> C together.
   - §3 op 32: clarify `"when the color's resolve bit is set"`.
   - §7: add cross-reference to `dao.postgraphics.v11.md` §2.1 `"Ephemeral local publication"`.

After editing `docs/design/dao.nao.wgpu.md`, run an **in-memory `python3 -c` script** (do NOT leave scratch test files in the repo) verifying every single existing AND newly added hex golden packet byte-for-byte against the exact binary codec rules (header lengths, section offsets, 8-byte alignment, enum codes, boolean `u32` `0/1`, UTF-8 validity, `[lo hi]` `u64` encoding). Keep `git diff --check` clean (exit 0). Do NOT commit or push.

Begin your final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS Asia/Ho_Chi_Minh (+07)>
