Created-GMT: 2026-12-11 02:42:15 GMT
Created-Local: 2026-12-11 09:42:15 +0700
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: Independent review — direct-encoder scripts must ask for the raw context handle (`dao.postgraphics`)
Role: Reviewer (cross-family: the author is the glm orchestrator seat)
Implementers:
- Model: glm (orchestrator seat, direct mechanical edit) | Assigned: 2026-12-11 09:42:15 +0700 | Status: active | Rationale: six identical one-line edits; needs an independent reviewer

## What changed and why
Since v10 Phase 1 (commit `403b45d7`, already on `master`), `dao.postgraphics.wgpu/create-context!` returns a context map. The raw FFI functions (`gpu/c-write-texture`, `gpu/c-write-buffer`, `gpu/c-buffer`, `gpu/c-sampler`, `gpu/c-destroy-resource`, `gpu/c-detach`, `gpu/c-resize`, `gpu/c-destroy-context`) take an integer handle. Five scripts pass `ctx` to those raw functions, so they abort with "invalid foreign-procedure argument {:ctx 1 :layout 1 ...}". The host already offers `{:raw? true}` for this case (same commit) and it had no caller.

The change: `(gpu/create-context!)` becomes `(gpu/create-context! {:raw? true})` at six call sites in five files:
- `demo/earth_moon_mac.jolt:383`
- `demo/postgraphics_input.jolt:257`
- `demo/postgraphics_mac.jolt:99`
- `tools/chez-android/live-encode.clj:253`
- `tools/earth-moon-android/render.clj:179` and `:197`

## Where to look
- Worktree: `/Users/sto/workspace/wt-postgraphics-rawctx`, branch `fix/postgraphics-direct-encoder-raw-context`, based on `master` at `7b8a5a37`. The change is the uncommitted diff (`git diff`: 6 lines in 5 files).
- Host: `src/jolt/dao/postgraphics/wgpu.jolt`.

## Questions
1. For each of the six sites: does the script, or any host function it calls with `ctx`, rely on behavior that only the map provides (surface registry, surface-slot injection, extension bookkeeping, device-epoch translation)? Read the host functions each script calls.
2. Are these scripts always run against layout-1 libraries (check the `bb.edn` tasks and the `tools/*` scripts)? If any can run against a layout-2 library, does a raw context break it?
3. Did I miss a caller? Look for any other place that passes a map context to a raw `gpu/c-*` or `wgpu/c-*` function.
4. Is `{:raw? true}` the right fix, or should each raw call wrap its argument in `(gpu/ctx-id ctx)` instead? Give your reasons.
5. The two Android tools were not run in this pass (no emulator). Review them by reading: is the change correct and sufficient there?

## Evidence from runs on `master` code (macOS, Metal, layout-1 demo library)
Before the change:
- `bb demo:earth-moon-mac --frames 30 --auto-close`: rc=1, the crash above, before any frame.
- `bb demo:postgraphics-input-mac --headless --frames 30`: rc=1, the same crash after its input checks passed.
- `bb demo:postgraphics-mac --frames 30 --auto-close`: the same crash inside its pixel check, then the process hung until a watchdog killed it.

After the change:
- earth-moon: rc=0, `frames=120 presented=120 skipped=0`, `hemisphere=PASS texture-tint=PASS`, `textures=real`.
- input, headless: rc=0, `frames=30 skipped=0`, `pixel=PASS`.
- input, windowed: rc=0, `frames=30 skipped=1`, `pixel=PASS`.
- postgraphics-mac: rc=0, `overlay=PASS pixel=PASS`; its window frames were skipped because the window was reported covered (`code -13 "surface occluded"`) in an unattended run.

## Constraints
- Read-only. Do not modify files or run git write commands.

## Required output
Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

1. Verdict: `APPROVED` or `CHANGES REQUESTED`.
2. Findings in the format `severity | file:line | evidence | correction`, or `None`.
3. One-paragraph answer to question 4.
