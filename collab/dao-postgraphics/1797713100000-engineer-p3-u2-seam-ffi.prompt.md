Created-GMT: 2026-12-19 20:35:00 GMT
Created-Local: 2026-12-20 03:35:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (codex thread)

# Task: P3 U2 — native jolt seam FFI: the real batch ABI (8 symbols) + wgpu.jolt effect handler rewrite

Role: Systems Engineer (native seam)
Implementers:
- Model: gpt-6.2-sol | Status: active | Rationale: critical-path FFI unit; codex lane free; strongest graphics-systems lane

## OWNER DESIGN LAW (binds this unit verbatim)
"P2 and P3 should share common cljc and use algebraic effects for host differences."
Concretely for U2: ALL command semantics, admission, ledger, and fact reduction live in the
SHARED cljc (dao.nao.wgpu.boundary, command, flat_codec — the same code the web seam uses).
The jolt namespace (src/jolt/dao/nao/wgpu.jolt) is a THIN effect handler: encode admitted
commands via U1's flat codec, call the C ABI, decode returned facts, feed the SAME shared
boundary reducer the web seam feeds. Any logic you find yourself writing twice (web vs jolt)
is a defect — move it into shared cljc. Your review WILL include a shared-core divergence
audit (the D2-audit pattern that caught 31% web divergence pre-merge).

## Context — what exists now
- U0 (feat/p3-u0-abi-probe @ 1f60ea757, under review): Rust shape model of the 8 §6 entries
  (src/batch.rs, batch/decode.rs, batch/execute.rs) — behavioral reference, NOT transport
  (U2 swaps its reader for U1's codec and adds the real extern "C" symbols). U0 proved every
  ABI assumption on shiva Vulkan + darkstar Metal with endurance loops and zero kernel-line
  deltas.
- U1 (MERGED to master @ 82647ab02): flat codec v1 + portable decoder + independent Rust
  decoder crate (native/jolt-wgpu-codec) — THE reader for batch bytes.
- Current seam: layout-2, 22 production exports (src/jolt/dao/nao/wgpu.jolt + native/jolt-wgpu
  lib/context/replay). U2 REWRITES lib/context/replay internals; KEEP the surface/events shell
  (V:483-484).
- D2 consolidation rules (ingested into the architect plan §2, fed by the D2 shared-core
  audit 1797694193000): :dispatch carries the resolved plan + correlation token; same-task
  acquire→present = single handler op; quarantine/intra-step hazards, duplicate writes,
  dimension bounds, clear-value validation, unbounded stubs, close-time fence are the defect
  classes the web consolidation fixed — the native seam must not re-create them.
- w0a fix shape (b107709dc, in U0's branch): shared Instance+Device per feature set,
  serialized, poll-to-completion — the lifecycle pattern the seam must keep.

## Read-first
- ABI spec: docs/design/dao.nao.wgpu.md §6/§6.1 (the 8 entries, copy-in, bounded caller-owned
  output, one-crossing, no-unwind, rc→fact)
- U0 findings §1, §4, §9: collab/dao-postgraphics/1797708730377-engineer-p3-u0-abi-probe.glm-5.4-startplan.findings.md
  (six design inputs are MANDATORY: per-record offsets in poll_facts, watermark settled before
  closed, uploads-only batches get submitted facts, put-after-release survives / release-after-put
  wins, readback facts carry tight pitch + padded stride, capability-as-data with named-feature
  refusals)
- Codec: docs/design/dao.nao.wgpu.flat-codec.md + src/cljc/dao/nao/wgpu/flat_codec.cljc +
  native/jolt-wgpu-codec (U1)
- Shared reducer: src/cljc/dao/nao/wgpu/boundary.cljc (the post-D2 consolidated version on
  master) — the jolt handler feeds THIS, not a native fork
- Current seam: src/jolt/dao/nao/wgpu.jolt + native/jolt-wgpu/src/lib.rs (layout-2, 22 exports)
- Master plan: docs/design/dao.postgraphics.v11.md lines 427-440 (Native section)
- wgpu pin: U0 review CONFIRMED the facade-only bump is low-risk but flagged the changelog
  delta as unverified — re-confirm on crates.io before flipping to "=29.0.4"; if crates.io
  is unreachable, keep 29.0.0 and note it.
- U0 review (collab/dao-postgraphics/1797715520000-reviewer-u0-abi-probe.deepseek-v4-pro.findings.md):
  READY with 1×P2 + 3×P3. MANDATE from finding 1: the REAL ABI payload you define must carry
  wgpu::Features as two full u64 words in BOTH the `ready` fact and the `open` descriptor —
  never truncate to u32 low halves (U0's model did; bit 62 is a real feature on the 4070).
  Findings 2-4 (submitted-fact reservation vs documented best-effort, close busy-vs-invalid
  status split, probe case-counter accuracy): resolve in the real implementation or document
  the deliberate choice — state which per finding.

## Worktree + branch
Create worktree /Users/sto/workspace/datomworld-p3-u2-seam, branch feat/p3-u2-seam-ffi off
origin/master current tip.

## Deliverables
1. native/jolt-wgpu: real extern "C" batch ABI — the 8 §6 symbols, copy-in (memcpy inputs
   before effects), bounded caller-owned output (length-measure on capacity 0, per-record
   offsets, consume-nothing on short), one queue submission per accepted batch, thread-local
   bounded last_error, catch_unwind → PANIC status with bounded diagnostic, no unwinding
   across FFI, no retained Chez pointers, C-struct-free (bytes + handles only).
2. Batch decoding via U1's jolt-wgpu-codec crate (delete U0's shape-model reader from the
   production path — U0's batch.rs/execute.rs may be refactored into the real implementation
   or kept test-only, your call, state it).
3. src/jolt/dao/nao/wgpu.jolt: rewrite to the batch handler — encode via shared flat codec,
   submit_batch, poll_facts, feed facts to the SHARED boundary reducer; keep surface/events
   shell; same-task acquire→present as a single handler op (D2 rule).
4. rc→fact: every error path returns status codes that map to fact records — no silent
   failures, no exceptions across FFI.
5. The 22-export coverage audit: table of every layout-2 production export → its new-batch
   path or explicit retirement evidence (V:483-484, W:937-965).
6. Tests: dispatch/loss/prefix/present-after-acceptance (V:523) at the FFI level — loss
   INJECTION now required (U0 did not inject device loss; U2 must, at least simulated-loss
   via a test hook), strict-prefix refusal, short-output, capacity stall, close/reopen.

## Verify
- cargo test on shiva (ssh shiva.stigmergy.systems, PATH="$HOME/.cargo/bin:$PATH") — real
  Vulkan, both isolated and full-run, zero new NVRM/Xid lines (journalctl before/after)
- cargo test on darkstar (local, Metal)
- Jolt lane: the pinned jolt eight-suite lane (bb test:sub or the established recipe) — the
  cljc shared-core suites must stay green UNCHANGED (same counts as master; if a count moves,
  explain why in findings — the law is that shared-core behavior does not change)
- Crossings/bytes accounting per test (U0 §7 format)
- rustfmt/clippy clean on new code; no master ops

## Deliver
Commit feat(p3): u2 native batch ABI + jolt effect handler rewrite; push branch; findings ->
collab/dao-postgraphics/1797713100000-engineer-p3-u2-seam-ffi.gpt-6.2-sol.findings.md
(header Completed-GMT / Completed-Local / Coding-Agent: codex / Model: gpt-6.2-sol; include
the 22-export audit table, both hosts' adapter strings + counts, NVRM evidence, crossings
table, the reader-swap decision, and any place the law forced you to move logic into shared
cljc).
