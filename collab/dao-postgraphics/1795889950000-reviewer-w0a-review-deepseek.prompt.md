Created-GMT: 2026-11-28 18:52:00 GMT
Created-Local: 2026-11-29 01:52:00 +07
Coding-Agent: deepseek
Session-ID: 21fdfd1c-11b5-41b3-ac62-1cde2bd0a65c
# Task: adversarial review — W0a native wgpu scaffold (commit 7a408bfa)

Role: Review (routine correctness/portability review, adversarial flavor)

Implementers:
- Model: deepseek-flash | Assigned: 2026-11-29 01:52 +07 | Status: active | Rationale: standing independent-review family tonight (author was codex gpt-6.1-sol — different family)

## Working directory

You are reviewing the git worktree `/Users/sto/workspace/datomworld-pt-w0a`, commit `7a408bfa`
(head = the worktree's checked-out commit; parent f01ca034 = master). Review the DIFF
`git diff f01ca034..7a408bfa` — one commit, 13 files: new crate `native/jolt-wgpu` (18-symbol
C ABI over Rust wgpu 29.0.0, headless SURF_HEADLESS readback probe, catch_unwind + process-
scoped last_error), two bb tasks (build:jolt-wgpu, probe:jolt-wgpu), build script, README.
Do not edit files.

Governing spec: `docs/design/dao.postgraphics.wgpu.md` §4 (crate spec, 18-symbol ABI table,
error codes, process-scoped last_error rationale), §5 (binary formats the decoder must
parse), §9 W0a gate row. Read those sections first, then the diff.

Review checklist (verify each, cite file:line):
1. **ABI fidelity**: the 18 exported symbols match §4.2 names + parameter orders + return
   types; blocking set is exactly {create_context, create_pipeline, submit_frame, poll}.
2. **catch_unwind discipline**: every extern "C" body wrapped; panic -> -99 with message in
   last_error; no unwinding across the FFI boundary; no panics in drop paths.
3. **last_error contract**: process-scoped (no ctx param), readable after context-free
   failures (invalid ctx_id -> -1 + text), matches §4.2 row 2 and the design's rationale.
4. **cmd decoder soundness**: ordered pass segments per §5.2 (BEGIN/END_PASS nesting, -7 on
   malformed EOF/nesting/unknown opcode, zero submission on any -7); scissor clamped to
   target bounds; opcodes byte-accurate per §5.2 sizes.
5. **cfg decoder**: 16-byte §5.1 layout (version/kind/color_format/reserved-9..15-zero),
   unknown discriminators rejected -7; pipeline depth_attachment/depth_state/
   texture_sample_kind honored where implemented (note: scaffold subset — what's deferred
   must be in the README's limitations, not silently missing).
6. **Resource discipline**: :res/id registry monotonic never-reused; duplicate active id -2;
   destroy removes from registry; wgpu refcount safety for in-flight frames (§3.1).
7. **query_capabilities**: 37-byte v1 blob per §5.4 — enabled-device (not adapter) semantics,
   per-format renderable/blendable/filterable bits, both alignment limits.
8. **Probe honesty**: does the readback test actually assert ±1/255 on distinct pixels (not
   trivially-true assertions)? Is the injected-panic test feature-gated? Are README
   limitations accurate vs what the code does?
9. **Scope**: no changes outside the allowlist (crate, bb.edn two tasks, build script,
   probes); Cargo.lock committed; no secrets in the diff.
10. **Run the gates yourself**: `bb probe:jolt-wgpu` (use zsh -ic, cd to the worktree root
    first, mise is trusted). Report exact outcome. Do NOT modify anything.

Report: severity | file:line | finding | recommended fix for anything wrong; the checklist
matrix with CONFIRMED/DEVIATION per item; and the verdict (APPROVE merge to master / REQUEST
CHANGES with the blocking items). Note the deliberate scaffold subset (empty vertex layout,
provisional cfg encoding, Phase-2 corpus deferred) is acceptable IF documented in README.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
