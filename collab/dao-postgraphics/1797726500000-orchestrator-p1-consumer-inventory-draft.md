Completed-Local: 2026-12-20 20:30:00 +07
Coding-Agent: qwen
Session-ID: not-applicable (interactive seat)

# P1 CONSUMER INVENTORY — DRAFT (static half; runtime evidence + signature = owner)

Architect ruling 1797725200000 P1 requires: enumerate every Android feature/demo with RUNTIME
backend evidence — retired-consumer of the v10 texture plane / Canvas-covered / retained-GPU.
This draft supplies the STATIC half from the compiled cljd output (lib/cljd-out/datomworld/demo/,
lib/cljd-out/dao/postgraphics/flutter/); the owner's device run supplies the runtime half and the
signature.

## The demo menu (main.dart): 5 features
| Feature (button label) | Entry | Static classification | Evidence |
|---|---|---|---|
| Earth and Moon Demo | earth-moon.dart | **RETIRED CONSUMER (flutter_gpu-dependent)** | imports flutter/gpu.dart → `package:flutter_gpu/gpu.dart` |
| Solar System Demo | solar-system.dart | **RETIRED CONSUMER (flutter_gpu-dependent)** | imports flutter/gpu.dart |
| Voxel Demo | voxel.dart | **RETIRED CONSUMER (flutter_gpu-dependent)** | imports flutter/gpu.dart |
| dao.gui Prototype | dao-gui.dart | Canvas-covered / no GPU refs | 0 gpu/texture refs, 1672 lines of non-GPU UI |
| Glowing Artifact Demo | artifact.dart | Canvas-covered / no GPU refs | 0 gpu/texture refs |

continuation-handoff.dart (no menu button in main.dart): 0 gpu/texture refs — Canvas-class.

## The load-bearing fact
v10 `flutter/gpu.dart` imports **`package:flutter_gpu/gpu.dart`** — the experimental package the
retirement survey flagged: renders all zeros on Impeller OpenGL ES (#196045), opt-in only,
not viable as an Android fallback. The three flutter_gpu-dependent features are therefore
ALREADY non-functional on Android GLES-fallback devices; retirement deletes the remaining
(non-Android, e.g. macOS) flutter_gpu usage along with the baseline.

## The ratification question this crystallizes
Are the three flutter_gpu-dependent Android demo features (earth-moon, solar-system, voxel)
retired, or must they be migrated? Migration analysis: dart:ui/FragmentProgram cannot host
them (no vertex shaders, no compute, no UBO/SSBO — Flutter docs); flutter_gpu is not viable
on Android GLES (#196045). If retirement is ratified, these three Android demo entries break
— which the retirement accepts (they are demos, not production consumers).

## Runtime evidence required from the owner's device run (before signature)
1. Launch each of the 5 features on an Impeller-Vulkan Android device; record which render.
2. Record earth-moon/solar-system/voxel behavior on a GLES-fallback (MediaTek/Mali) device —
   expected per #196045: zeros or blank.
3. Confirm no PRODUCTION (non-demo) Android consumer of the v10 texture plane exists
   (the static scan found none; the runtime run confirms).

## Signature block
- Static half: orchestrator seat, this document, commit 1797726500000.
- Runtime half: ______________ (owner, device run per the 3 items above)
- P1 status: DRAFT — closes on the owner's runtime evidence + signature.
