Created-GMT: 2026-11-30 01:35:00 GMT
Created-Local: 2026-11-30 08:35:00 +07
Coding-Agent: deepseek
Session-ID: 04c46a7f-b1d8-4a16-9956-6c1597d500de
# Task: adversarial review — W5-A Android cross-build + on-emulator GPU probe (worktree /Users/sto/workspace/datomworld-pt-android, commit 8939d9f7)

Role: Review (adversarial). Author: codex gpt-6.1-sol (independent family).

The W5-A slice: Android cross-build of the merged native crate (NDK 27, API 28,
aarch64-linux-android; cdylib + standalone probe) and an adb-pushed probe that initialized
wgpu ON THE EMULATOR: adapter "Apple M1 Pro" via Vulkan (MoltenVK 1.4.0 passthrough through
guest ranchu), 64x64 offscreen render PASS with checksum; GLES also enumerated. Mac gates
unchanged (build/probe, corpus 274/274, exports 22).

Review the commit (git show 8939d9f7 --stat + per-file). Spec: r4 §5/§8 Android row, the
merged native crate conventions, probes/android/README.md.

Checklist (cite file:line):
1. Build config: linker/API-level setup correct and minimal (no cargo-ndk dependency unless
   justified); the pinned wgpu 29 still builds for both mac + android targets.
2. Probe soundness: the probe actually initializes wgpu on the DEVICE (not falling back to
   software silently) — adapter name/backend evidence supports real GPU; the checksum
   assertion non-trivial; the 64x64 render a real clear/copy/readback path.
3. ABI discipline: exactly 18 exports in the cdylib; no accidental symbol additions on the
   Android target; mac build unaffected.
4. Scope: no forbidden-path edits (src/cljc, src/jolt, docs/, deps.edn untouched); the
   probes/android addition follows the existing probes conventions.
5. README: reproduction commands accurate.
6. The wgpu backend choice (Vulkan/MoltenVK passthrough) — any correctness concern for the
   later earth_moon phases (surface-less offscreen here vs windowed surface later) — flag
   gaps the W5-D windowed phase must cover.

Verdict: APPROVE (orchestrator merges to master) or REQUEST-CHANGES. Do not edit files.
Begin with Completed-GMT/Completed-Local stamps.
