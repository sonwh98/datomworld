Created-GMT: 2026-12-11 02:51:27 GMT
Created-Local: 2026-12-11 09:51:27 +0700
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: Implement transient upload buffers for `dao.postgraphics` v10 (bounded, pin-checked retirement)
Role: Graphics Engineer
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-11 09:51:27 +0700 | Status: active | Rationale: owner directs codex use; the independent reviewer will be glm-5.4, which wrote the design

## Authoritative design
Implement the Lead System Architect's decision exactly:
`/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796955865750-architect-postgraphics-v10-arena-buffer-retirement-design.glm-5.4.findings.md`
It is the contract: Decision, rejected alternatives, 10 invariants, 14 acceptance criteria (named tests), 8 spec amendments. Where the brief below and that record differ, the record wins.

## Context
This closes the Phase 5 review's MINOR-7 and carried item (e): the uniform arena, the lighting arena and instance chunk storage in `src/cljc/dao/postgraphics/wgpu_renderer.cljc` create one GPU buffer per distinct payload and never destroy it, and the default retention mode also keeps a CPU copy of every payload. GPU memory therefore grows without bound when content changes every frame.

## Where to work
- Worktree `/Users/sto/workspace/wt-postgraphics-v10-p5`, branch `feat/postgraphics-v10-transient-buffers`, based on `3932e691` (`feat/postgraphics-v10-phase5`). The worktree already has its dependencies, npm modules and native libraries, and `mise` is trusted.
- Leave your edits uncommitted. Do not stage, commit, or touch `.jolt/cpcache/`. Do not touch other worktrees or `master`.

## Scope (from the record)
- A `:transient-buffers` ledger holding the uniform arena, the lighting arena and instance chunk storage; write once; pins follow the command stream; reap after `:transient-grace-frames` (default 4); the three host-model behaviours at the in-flight cap; the failure orders.
- The XR uniform arena becomes transient and `xr-uniform-buffer` goes away.
- The `:draw3d/mesh` geometry key no longer includes `:model-m`.
- Mock parity in `mock_wgpu.cljc` (acceptance criterion 13).
- Spec amendments 1 to 8, including the notes in `dao.postgraphics.wgpu.md`.
- Tests for acceptance criteria 1 to 12.

## Out of scope
- A byte-bounded cache for transform-baked geometry (`:screen-aa` paths, clip paths under non-translation transforms). Record it as an open follow-up in the spec; do not implement it.
- Static vertex and index buffers other than the mesh key change.
- New effect kinds, and any change to a host handler (Jolt, CLJS, CLJD). Invariant 9.

## If the record is ambiguous or conflicts with the code
Do not redesign. Implement the parts that are clear, leave the conflicted part unchanged, and report the conflict precisely with file:line so the Architect can rule on it.

## Verification you must run
- `git diff --check`; `cljstyle check src/cljc/dao/postgraphics src/cljs/dao/postgraphics test/dao/postgraphics`; `clj -M:kondo --lint` with no new errors.
- `bb test:sub:clj dao.postgraphics`: 0 failures.
- `bb test:sub:cljs dao.postgraphics`: 0 failures.
- Jolt, with `JOLT_WGPU_LIBRARY=$PWD/build/native/macos/jolt-wgpu/lib/libjolt_wgpu_layout2.dylib`: `jolt -Srepro -M:jolt test/dao/postgraphics/wgpu_dispatch_check.jolt` passes, and `jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj` over `dao.postgraphics.binary-test dao.postgraphics.path-test dao.postgraphics.font-test dao.postgraphics.raster-test dao.postgraphics.lowering-test dao.postgraphics.terminal-test dao.postgraphics.terminal-async-accounting-test dao.postgraphics.wgpu-renderer-test dao.postgraphics.wgsl-test` has 0 failures. (`bb test:jolt-postgraphics` fails its manifest guard for a pre-existing reason; do not use it.)
- Put `$HOME/.local/share/mise/shims` and `/opt/homebrew/bin` on PATH first.
- Dart is not run locally; the orchestrator runs it after push.

## Required output
Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

1. Acceptance criteria 1 to 14: fixed, or skipped with the reason; file:line for each change.
2. Spec amendments 1 to 8: where each landed.
3. Verification commands with exact counts.
4. Any conflict or ambiguity you left for the Architect.
