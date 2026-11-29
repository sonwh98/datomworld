Created-GMT: 2026-11-29 09:55:00 GMT
Created-Local: 2026-11-29 16:55:00 +07
Coding-Agent: deepseek
Session-ID: cc5bca5b-aaa7-4c34-b6e2-391df805f8be
# Task: adversarial review — input-gui slice (worktree /Users/sto/workspace/datomworld-pt-input, uncommitted, 9 files)

Role: Review (adversarial). Author: codex gpt-6.1-sol on jupiter (independent family), with an
r1->r3 fix loop (occluded-frame skip, SDL event misparse 526/528/534, headless gate mode) —
all orchestrator-verified on the mac (headless 60 frames + windowed 300 frames PASS).

Review the working-tree diff vs HEAD: bb.edn (additive task), demo/postgraphics_mac.jolt
(skip-path audit), demo/postgraphics_input.{cljc,jolt} (NEW), demo/postgraphics_input_check.cljc
(NEW), src/cljc/dao/sdl3/events.cljc (NEW), src/jolt/dao/sdl3/sdl3.jolt (additive extraction),
tools/jolt-wgpu-build.sh (additive Linux headless support).

Spec: r4 §2.1-5 (gui-adapter: dpi/y-up, profile/coordinate-space publication,
geometry-before-pointer, retain-retry), §3.2/§3.3 (event vocabulary), docs/design/dao.gui.event.md
(canonical envelopes), the REUSED interpreter src/cljc/datomworld/demo/voxel_input.cljc
(reuse-as-is contract), SDL 3.4 SDL_events.h (event layout ground truth).

Checklist (cite file:line):
1. Event-parse correctness vs SDL 3.4 SDL_events.h: type discriminators (526 focus-gained,
   528 close-requested, 534 occluded), keyboard/motion/button offsets, timestamp/physical-pixel
   fields. The 526->528 misparse fix is the crux — verify the offsets against the real header
   struct layouts.
2. §2.1-5 adapter completeness: dpi/y-up, coordinate-space + profile publication order,
   geometry-before-pointer, retain-retry queue bounded.
3. voxel_input.cljc REUSE-AS-IS honored (git status shows it unmodified); the wrap point is
   clean (packet framing only).
4. Skip semantics per r4 §4.4: skipped frames don't publish presented geometry, don't consume
   scripted budget; consecutive-skip cap + clear abort.
5. --headless mode: SURF_HEADLESS path exercises the same interpreter; no SDL loading in
   headless mode (per the author's claim); Linux build support additive only.
6. No pointers/native objects on streams; with-native discipline in new sdl3.jolt calls.
7. Run yourself: JVM checks via bash -lc (INPUT_GUI_CHECK/SDL_CHECK lines) in the worktree.
8. Scope: no forbidden-path edits; bb.edn strictly additive.

Verdict: APPROVE (commit+merge) or REQUEST-CHANGES. Do not edit files.
Begin with Completed-GMT/Completed-Local stamps.
