Created-GMT: 2026-11-28 19:30:00 GMT
Created-Local: 2026-11-29 02:30:00 +07
Coding-Agent: deepseek
Session-ID: ad85cd42-16b4-4dc3-b139-2af9c766a136
# Task: adversarial review — W1 mock encoder slice (worktree /Users/sto/workspace/datomworld-pt-p0, uncommitted)

Role: Review (adversarial). Author: codex gpt-6.1-sol (independent family).

Review the working-tree diff vs HEAD: four NEW files (src/cljc/dao/postgraphics/{binary,mock_wgpu,wgpu_renderer}.cljc, test/dao/postgraphics/wgpu_renderer_test.cljc). Spec: docs/design/dao.postgraphics.wgpu.md §5 (binary formats), §7.1 (renderer state rules), §9-W1 gate row.

Checklist (cite file:line):
1. binary.cljc byte fidelity vs §5.1/§5.2/§5.4/§5.5: cfg 16B layout incl. reserved-zero enforcement; cmd opcodes per §5.2 sizes (BEGIN_PASS 42, SET_PIPELINE 2, SET_SCISSOR 26, BIND_UNIFORMS 14 [buffer_id i64 + arena_offset], BIND_LIGHTS 18, BIND_VERTEX/INDEX/TEXTURE, DRAW/DRAW_INDEXED, END_PASS, SET_VIEWPORT 26, DOWNSAMPLE variants, CLEAR_BUFFER 26); little-endian; injected :f32-bits with NaN -> 0x7fc00000; capabilities 37B decode; poll records 14/27/18/20+msg_len.
2. Uniform arena: per-draw 192B binding, slot stride align-up(192, min_uniform_buffer_offset_alignment), immutable snapshots per draw (§5.3) — check the encoder emits arena_offset = draw_index * stride.
3. Renderer state per §7.1: monotonic never-reused :res/id; repeatable :wgpu/ready handling; resource-readiness rule (or documented pipelining per §3.5 FIFO); pipeline cache keys include resolved surface format; frozen-byte retention for device-lost re-mint; static-buffer caching (unchanged geometry -> no re-upload; identical bytes across runs).
4. Mock handler: validates bytes via the SAME decoders; delayed/failed injection; :wgpu/frame-presented on submit; no host objects on the stream.
5. Async path integration with the P0 terminal (begin-submission/ack/reset) actually exercised.
6. Golden fixtures: hex-exact and NON-TRIVIAL (multi-field, not single-byte); cross-check at least one fixture byte-for-byte against your own independent encoding of the spec.
7. Engineer's STOP claim: "create-bind-group has no §3.2 effect; bind opcodes implement binding" — verify against §3.2 and judge whether that's spec-faithful or a gap to ledger.
8. Run yourself: timeout 120 clojure -M:test -n dao.postgraphics.wgpu-renderer-test (zsh -ic, cd worktree). Report counts.

Verdict: APPROVE (commit+merge) or REQUEST-CHANGES. Do not edit files.
Begin with Completed-GMT/Completed-Local stamps.
