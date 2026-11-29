Created-GMT: 2026-11-28 20:47:00 GMT
Created-Local: 2026-11-29 03:47:00 +07
Coding-Agent: deepseek
Session-ID: 4d8a8e52-3f76-480c-adef-f1b8fe772ee5
# Task: adversarial review — W2 demo slice (worktree /Users/sto/workspace/datomworld-pt-w0a, uncommitted)

Role: Review (adversarial). Author: codex gpt-6.1-sol (independent family).

Review the working-tree diff vs HEAD (rebased at c0166266): NEW src/jolt/dao/postgraphics/wgpu.jolt
(18-defcfn Chez binding + layout gate), NEW src/jolt/dao/sdl3/sdl3.jolt + native/jolt-sdl3/shim.m
(ObjC shim: SDL3 init/window/poll + NSView extraction), demo/postgraphics_mac.jolt, additive
bb.edn task + tools/jolt-wgpu-build.sh edits. Spec: r4 §4.2 signatures, §7.2 binding rules
(layout gate, with-native, no pointers on stream), §2.2 mac window path.

Checklist (cite file:line):
1. defcfn signatures match §4.2 exactly (names/types/order; :blocking on the four; layout gate).
2. Memory discipline: every bytevector arg copied via with-native (alloc/free in finally); no GC
   pointers handed to Rust; last_error read into bounded buffer.
3. No raw pointers or native objects onto any stream — event/poll results are plain data.
4. Shim: NSView extraction chain (SDL_GetWindowProperties -> NSWindow -> contentView/CAMetalLayer
   route) is sound and documented; shim compiled additively (build script edits only additive).
5. Demo: bounded loop, event drain each frame, clean exit paths, readback self-check asserts
   BOTH rect and background; --layout-mismatch refusal path demonstrated.
6. bb.edn diff strictly additive (one task + build glue); no other task touched.
7. Run yourself: bb build:jolt-wgpu && bb demo:postgraphics-mac --frames 30 --auto-close (cd
   worktree; NOTE: export JOLT_HOME=/Users/sto/workspace/datomworld/build/tools/jolt and the
   JOLT_CHEZ/GAMBIT/PATCHES vars from that tree's build/tools/jolt-env.sh — the worktree's
   build/tools is not materialized). Report exact output + exit codes.
8. Known accepted caveat: readback uses an identical offscreen scene (swapchain textures
   released on present) — judge whether the demo documents this honestly.

Verdict: APPROVE (commit+merge — this completes the mac desktop terminal night goal) or
REQUEST-CHANGES. Do not edit files.
Begin with Completed-GMT/Completed-Local stamps.
