Created-GMT: 2026-12-22 02:05:00 GMT
Coding-Agent: qwen
Session-ID: pending (qwen CLI, caller-UUID)

# Task: Build the owner-decision item-1 packet — P1 signed consumer inventory (runtime evidence) + P2 soak plan

Role: Android/Flutter Systems Engineer

## Context
U7 (retire the v10 CLJS/Flutter GPU path) is gated on the owner's ratification packet per the Architect disposition (Block 1 of collab/dao-postgraphics/1797725200000-architect-three-return-disposition.qwen4-max.findings.md — READ FIRST, it is normative). The owner chose: assemble the full packet, the owner reviews the artifact then signs. Your job is P1's technical half + the P2 plan. The signature is the owner's, NOT yours.

## P1 — consumer inventory with RUNTIME backend evidence (not a static code read)
For EVERY Android feature/demo in the repo — dao.gui prototype, artifact viewer, voxel, solar-system, earth-moon, and any other entry the Flutter app exposes (enumerate from the app's menu/router sources; cite file:line for each):
1. RUN it on the Android emulator (the established mise/flutter path; tools/earth-moon-launcher-app is a separate native app, not a consumer — note it as out of scope). Capture per feature: which renderer path actually executes at runtime (logs/screencaps; the demo menu's backend selection must be exercised, not assumed), and whether the v10 gpu.cljd/texture.cljd path is on that feature's executed path.
2. Classify each feature per the disposition's three buckets: retired-consumer (dies with the retirement) / Canvas-covered (survives on Canvas) / retained-GPU (would need migration — the disposition says the inventory must PROVE any dart:ui/FragmentProgram migration needs no vertex/compute/UBO/SSBO/custom-TileMode).
3. flutter_gpu is NOT admissible anywhere (Impeller GLES renders zeros, #196045) — flag if any feature would need it.
4. Name the surviving peer texture helpers (flutter/texture.cljd cpu-texture is a CPU sampler, not GPU) and confirm the standalone Canvas builds exist (V:498) as of current master.
5. Scope: repo Android consumers only (V:540).

## P2 — soak plan (plan only; execution is a later round)
Unconditional part: pin the exact Flutter SDK (must be ≥ the #195927 Nov-2026 readback-ANR fix — state which SDK the repo pins and whether it satisfies that) + a Canvas-peer soak plan (background/resume, scroll) across three device classes: Impeller Vulkan / MediaTek-Mali ≤31 GLES fallback / PowerVR. Conditional part: full GPU texture/readback soak ONLY if your P1 classifies any feature retained-GPU. Note honestly which device classes the emulator can and cannot represent.

## Deliver
- The packet: collab/dao-postgraphics/1797735000000-engineer-flutter-ratification-packet.qwen.findings.md — a single document the owner can review end-to-end: P1 inventory table (feature × runtime evidence × classification × file:line), P2 soak plan, explicit SIGNATURE BLOCK at the end stating the owner signs P1's accuracy and authorizes P2's execution.
- Runtime evidence artifacts (logs, screencaps) under collab/dao-postgraphics/1797735000000-flutter-consumer-evidence/.
- Commit the brief's response files on master via the established orchestrator-merge flow: commit on a branch feat/flutter-ratification-packet in a worktree, push; orchestrator verifies + merges. NO master ops yourself.
- State plainly anywhere evidence is emulator-only (the disposition's device classes are physical — P2 covers them).

## Verify
- Each inventory row backed by an executed run, not a code read.
- No production src/ changes; docs/collab + any test-harness tooling only.
