Created-GMT: 2026-11-29 17:30:00 GMT
Created-Local: 2026-11-30 00:30:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: author docs/demo/mac-terminal.md — the mac wGPU terminal build/run guide (fresh session)

Role: Docs engineer

The jolt toolchain IS materialized in this worktree (build/tools/jolt + jolt-env.sh exist;
the orchestrator bootstrapped them). Author docs/demo/mac-terminal.md per the original brief
(collab/dao-postgraphics/1795948500000-docs-mac-terminal.prompt.md — read it) and verify
EVERY command as written: mise trust; bb bootstrap:jolt (should report materialized); bb
build:jolt-wgpu; bb assets:earth-moon-rgba; bb demo:postgraphics-mac --frames 30 --auto-close;
bb demo:earth-moon-mac --frames 30 --auto-close; bb demo:postgraphics-input-mac --headless
--frames 30; bb demo:postgraphics-mac --layout-mismatch. Paste real outputs into the guide.
~150 lines, no marketing, doc-fixes-not-code or STOP.
