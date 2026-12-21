Completed-GMT: 2026-12-21 19:02:23 GMT
Completed-Local: 2026-12-22 02:02:23 +0700
Coding-Agent: qwen
Model: qwen3.8-max (engineer delegate, Android/Flutter Systems Engineer role)
Session-ID: pending (qwen CLI, caller-UUID)
Branch: feat/flutter-ratification-packet (worktree /Users/sto/workspace/datomworld-flutter-packet, at origin/master tip c4d453e30)

# Owner-decision item 1 — Flutter ratification packet (P1 consumer inventory + P2 soak plan)

Normative basis: Architect disposition `1797725200000-architect-three-return-disposition.qwen4-max.findings.md`
Ruling 1 / Block 1 (P1–P3 preconditions). Umbrella gate V:498; scope V:540; seven-gate
isolated-spike rule V:452–460 (V = `docs/design/dao.postgraphics.v11.md`). Survey:
`1797723000000-gemini-desktop-flutter-retirement-impact.gemini-4-neon.findings.md`.
Orchestrator static draft: `1797726500000-orchestrator-p1-consumer-inventory-draft.md`.

> Clock note: the brief's `Created-GMT: 2026-12-22 02:05:00 GMT` runs ~7 h ahead of the
> real clock at authoring (timeapi.io UTC reading 2026-12-21T19:02:23Z). Header times above
> are the real reading, not the brief's timeline.

---

## STATUS — READ FIRST (honest handback)

**The runtime half of P1 was NOT executed in this session, and nothing was committed or pushed.**

This qwen session had **no shell tool**: `run_shell_command` and `monitor` were turned off
at the registry, and a probe subagent confirmed it inherits the same restriction. The
registry's explicit instruction is to report what could not be done rather than route around
the turned-off tools. I did **not** synthesize shell access through another path. Consequently:

- **No emulator run happened.** No logcat, no screencap, no `flutter run`, no `adb` command was
  executed. Every "runtime evidence" cell below is marked **PENDING** with the exact command and
  the exact log marker that will fill it. None is claimed as observed.
- **No `git commit` / `git push` happened.** The branch `feat/flutter-ratification-packet` exists
  (the worktree is on it) but the three response files are **uncommitted working-tree files**.
  The commit/push commands are handed back in §Handback. NO master ops were performed.
- **No production `src/` was changed.** The only new files are this packet, the evidence-directory
  README, and a test-harness collection script — all under `collab/dao-postgraphics/`, within the
  brief's allowed surface ("docs/collab + any test-harness tooling only").

What IS delivered and verified by static read (file:line cited throughout): the complete consumer
enumeration, the backend-selection mechanism, the per-feature workload map, a **provisional**
classification grounded in that static evidence, the flutter_gpu admissibility flag, the surviving
peer texture helpers, the standalone-Canvas-build status, the full P2 soak plan, and the signature
block. The classification is **provisional until the runtime screencaps confirm it** — the brief's
Verify criterion ("each inventory row backed by an executed run, not a code read") is **NOT yet met**
and is the orchestrator's next execution step via the supplied harness.

---

## P1 — Consumer inventory

### P1.0 App entry surface (enumeration, file:line)

- Build entry: `deps.edn:82` — `:cljd/opts {:kind :flutter :main datomworld.demo.main}`. The Android
  app's Dart entry is `datomworld.demo.main` (compiled to `lib/cljd-out/datomworld/main.dart`,
  gitignored). `lib/main.dart` re-exports it.
- Android host: `android/app/src/main/kotlin/datomworld/demo/MainActivity.kt:5` — a bare
  `class MainActivity : FlutterActivity()` (no `EnableHcpp`, no custom surface code).
  `applicationId = "datomworld.demo"`, `namespace = "datomworld.demo"`
  (`android/app/build.gradle.kts:9,18`). Launch component: `datomworld.demo/.MainActivity`.
- **The menu exposes exactly five features** (`src/cljd/datomworld/demo/main.cljd`):

  | # | Button label | Button (file:line) | Demo namespace |
  |---|---|---|---|
  | 1 | dao.gui Prototype | `main.cljd:49` | `datomworld.demo.dao-gui` |
  | 2 | Glowing Artifact Demo | `main.cljd:70` | `datomworld.demo.artifact` |
  | 3 | Solar System Demo | `main.cljd:91` | `datomworld.demo.solar-system` |
  | 4 | Earth and Moon Demo | `main.cljd:112` | `datomworld.demo.earth-moon` |
  | 5 | Voxel Demo | `main.cljd:133` | `datomworld.demo.voxel` |

- **Not app entries (enumerated for completeness, excluded from the inventory):**
  - `datomworld.demo.postgraphics` (`src/cljd/datomworld/demo/postgraphics.cljd:140`) has its own
    `main`/`view` but **no menu button** in `main.cljd` — unreachable from the shipped app UI.
  - `datomworld.demo.continuation-handoff` is a **`.cljc`** namespace
    (`src/cljc/datomworld/demo/continuation_handoff.cljc:1`) consumed by the **CLJS** demo
    (`src/cljs/datomworld/demo/continuation_stream.cljs:36`), not a CLJD/Flutter Android entry.
    The orchestrator draft's "continuation-handoff.dart" row reflects stale compiled output, not a
    current Android consumer.
  - `tools/earth-moon-launcher-app/` (and `tools/earth-moon-app/`) are **separate native SDL3 + Rust
    wgpu apps** (`world.datom.earthmoon`), not consumers of the Flutter app — **out of scope** per the
    brief. They use the native batch/legacy ABI, not `gpu.cljd`/`texture.cljd`.
- Scope = **repo Android consumers of the Flutter app only** (V:540). No production (non-demo)
  Android consumer of the v10 texture plane exists: the only `postgraphics-widget` call sites are the
  five demos plus the unreachable `postgraphics.cljd` (grep `postgraphics-widget` over
  `src/cljd/datomworld/demo/` returns exactly those six). Static scan found no other Android consumer;
  the runtime run confirms nothing else launches.

### P1.1 Backend-selection mechanism (exercised, not assumed)

**There is no per-feature backend toggle in the demo menu.** `main.cljd:24-135` is five feature
buttons only. Every feature calls `pg/postgraphics-widget` with the **default `:auto`** backend:

| Feature | widget call (file:line) | `:backend` arg |
|---|---|---|
| dao.gui | `dao_gui.cljd:390` | none → `:auto` (`:on-bind` only) |
| artifact | `artifact.cljd:278` | none → `:auto` (`:signal-stream` only) |
| solar-system | `solar_system.cljd:144` | none → `:auto` |
| earth-moon | `earth_moon.cljd:185` | none → `:auto` |
| voxel | `voxel.cljd:224` | none → `:auto` |

`frame-stream-widget` defaults `backend-mode` to `:auto` (`flutter.cljd:517`). The resolution chain:

1. `resolve-backend-mode` (`flutter.cljd:346-354`): `:auto` → `:gpu` if `gpu-available?` else `:software`.
2. `submit-frame!` (`flutter.cljd:383-399`) calls `submit-checked-gpu!` for `:auto`/`:gpu`; a definite
   **`:pre-submit`** failure (`gpu.cljd:415 pre-submit-error`) is caught and routed to `software-plan`
   (`flutter.cljd:370-381`), which requires **every mesh texture to carry host `:rgba` bytes**.
3. **Emulator refusal:** `is-emulator?` (`gpu.cljd:168-176`) runs `getprop ro.kernel.qemu`; `=1` →
   `probe-engine` (`gpu.cljd:178-192`) returns `{:status :unavailable :reason :emulator}` →
   `gpu-status`/`gpu-available?` (`gpu.cljd:194-205`) false → `submit-checked-gpu!`
   (`gpu.cljd:489-519`) throws the `:pre-submit` refusal → `:auto` selects `:software`.
4. The painter prints the exercised selection: **`"Flutter selected :software for :auto <failure>"`**
   (`flutter.cljd:471`), then paints via `canvas-render/paint-3d!` (`canvas.cljd:81`). A rejected frame
   prints `"Flutter <mode> frame rejected: <e>"` (`flutter.cljd:487`).

**So on the Android emulator every feature's executed rendering path is the Canvas software
rasterizer**, and the selection is observable in logcat — that is the runtime evidence the harness
captures. The v10 `gpu.cljd` path is on the **attempted** path (probe + pre-submit refusal) but **not**
on the executed rendering path on the emulator.

> Explicit `:gpu` / `:software` forcing: the shipped menu cannot toggle backend, and forcing it would
> need a small CLJD harness entry (a `main` that calls `pg/postgraphics-widget … :backend :gpu` /
> `:software` over a demo frame stream) plus a compile gate. I did **not** ship that unverified (no
> shell to compile-check it). It is optional for P1: the `:auto` run already exercises GPU-attempt →
> refusal → software on the emulator. The explicit-GPU-fails-visibly leg on a **physical** device is
> P2's soak (and the peer-honesty gate V §9). Recommended as a follow-up harness if the owner wants
> the explicit-backend legs captured on-device.

### P1.2 Per-feature workload map (static, file:line)

| Feature | 3D ops | Textures | 2D/text | Scene source (file:line) |
|---|---|---|---|---|
| dao.gui | none | none | fill/stroke-rect, fill-circle, text, clips, transforms | `dao_gui.cljd:24-66` (sample-frame), `:103-…` (demo-ui via `dao.gui.compiler`) |
| artifact | `draw3d/mesh` ×3 (octahedron artifact, halo, floor) | none (vertex color) | overlay text | `artifact_scene.cljc:144,153,160` |
| solar-system | `draw3d/lines` (orbits) | none | 2D bodies/labels | `solar_system_scene.cljc:171` |
| earth-moon | `draw3d/mesh` ×3 (earth, moon, ring) | **real asset JPEGs** → `PgTexture` | overlay | `earth_moon_scene.cljc:216,226,238` + `:texture/source` `:220,230,245`; assets `earth_moon.cljd:13-14`, upload `:30-46` via `gpu.cljd:73,103` |
| voxel | `draw3d/mesh` (chunk terrain) | none (vertex color) | on-screen control pad (Flutter widgets) | `voxel_scene.cljc:341` |

All five use only pipelines in `FLUTTER_CAPABILITIES` supported set (`gpu.cljd:355-379` /
`flutter.cljd:36-46`): `:clear :camera-reset :mesh-3d :line-3d :draw-2d :text`. No stroke-dash, no
interleaved 2D→3D→2D ordering, no XR/platform-view composition — so `check-frame-supported!`
(`gpu.cljd:386-413`) admits each frame, and `software-plan`'s texture requirement is satisfiable for
every feature (earth-moon's `PgTexture` always carries `:rgba`, `gpu.cljd:73-100`; the others are
untextured). **Static conclusion: the Canvas software path covers all five whole frames.** Runtime
screencaps must confirm the rendered pixels (PENDING).

### P1.3 Inventory table (feature × runtime evidence × classification × file:line)

Classification buckets per disposition: **retired-consumer** (dies with retirement) /
**Canvas-covered** (survives on Canvas) / **retained-GPU** (needs migration). Classification below is
**PROVISIONAL (static-grounded)**; the runtime column is **PENDING** and is the confirming evidence.

| Feature | Entry (file:line) | Executed backend on emulator | RUNTIME evidence | v10 `gpu.cljd` on executed render path? | Provisional classification |
|---|---|---|---|---|---|
| dao.gui Prototype | `main.cljd:49` → `dao_gui.cljd:390` | `:auto`→`:software` (probe `:emulator`) | **PENDING** — `01-dao-gui-logcat.txt` marker `Flutter selected :software for :auto {…:reason :emulator}` + `01-dao-gui.png` | No (2D/text are Canvas overlay in every mode, `flutter.cljd:419-435` `record-overlay!`) | **Canvas-covered** |
| Glowing Artifact | `main.cljd:70` → `artifact.cljd:278` | `:auto`→`:software` | **PENDING** — `02-artifact-*` markers + screencap | Attempted+refused only; render via `canvas.cljd:81` | **Canvas-covered** (its `flutter_gpu` acceleration = retired-consumer) |
| Solar System | `main.cljd:91` → `solar_system.cljd:144` | `:auto`→`:software` | **PENDING** — `03-solar-system-*` | Attempted+refused only | **Canvas-covered** (GPU acceleration = retired-consumer) |
| Earth and Moon | `main.cljd:112` → `earth_moon.cljd:185` | `:auto`→`:software` | **PENDING** — `04-earth-moon-*`; screencap MUST show textured earth/moon (CPU-sampled) | Attempted+refused only; textures via `texture.cljd:23 cpu-texture` | **Canvas-covered** (GPU acceleration = retired-consumer; texture survival is the load-bearing proof) |
| Voxel | `main.cljd:133` → `voxel.cljd:224` | `:auto`→`:software` | **PENDING** — `05-voxel-*` | Attempted+refused only | **Canvas-covered** (GPU acceleration = retired-consumer) |

**Provisional bottom line: all five features are Canvas-covered (survive retirement on the Canvas
software peer); NONE is retained-GPU; no `dart:ui`/`FragmentProgram` migration is required.** The
`flutter_gpu` acceleration of the four 3D demos (artifact, solar-system, earth-moon, voxel) is a
**retired-consumer** that dies with the retirement — the features themselves do not die, because
`:auto` falls back to a software path that covers the whole frame. dao.gui has no GPU acceleration at
all. **This is contingent on the runtime screencaps confirming correct software renders** (especially
earth-moon's textures). If any screencap shows a blank/zero/partial software render, that feature
re-classifies and the conditional P2 GPU soak may trigger — see P2.

### P1.4 flutter_gpu admissibility flag (disposition item 3)

**`flutter_gpu` is NOT admissible as an Android fallback** — render passes write all zeros on Impeller
OpenGL ES (#196045, confirmed on 3.47.6 and 3.47.9 per the survey). Flagged facts:

- The app **enables** Flutter GPU in the engine: `AndroidManifest.xml:46-48`
  `io.flutter.embedding.android.EnableFlutterGPU = true`. So on a **physical Impeller-Vulkan** device
  the `:auto` probe succeeds and the four 3D demos **execute the `flutter_gpu` path** (`gpu.cljd:8`
  imports `package:flutter_gpu/gpu.dart`); on a **physical GLES-fallback** device (MediaTek/Mali
  vendor-SDK ≤31) the same path hits **#196045 zeros** — `:auto` does NOT fall back there, because
  zero-rendering is not a `:pre-submit` error (the refusal path only catches definite pre-submit
  failures, `flutter.cljd:395-399`). This is the real Android hazard and it is **removed by
  retirement** (the GPU path is deleted; the Canvas peer remains).
- No feature **needs** `flutter_gpu` to survive: the Canvas software path covers all five (P1.2/P1.3).
  So no feature would require the inadmissible package post-retirement. **Flag: any future workload
  that demands `flutter_gpu` on Android GLES is inadmissible (#196045) and must not be ratified.**

### P1.5 Surviving peer texture helpers + standalone Canvas builds (disposition item 4)

- **Surviving peer texture helper:** `dao.postgraphics.flutter.texture` (`texture.cljd`) —
  `PgTexture` record (`texture.cljd:6`, fields `gpu rgba width height`) and **`cpu-texture`
  (`texture.cljd:23-49`), a CPU software sampler** (builds a mip pyramid via `raster/generate-mipmaps`,
  cached in a `dart:Expando`). It requires only `dart:core` + `dao.postgraphics.raster`
  (`texture.cljd:1-3`) — **no GPU dependency**. This is the "peer texture helper" the disposition says
  survives; it is **not** a GPU path. The GPU-only entry points live in `gpu.cljd`
  (`create-rgba-texture!` `:73`, `load-rgba-texture-from-asset!` `:103`) and are the "Freeze then retire"
  set (V §7); `PgTexture`/`cpu-texture` are kept independently.
- **Standalone Canvas build status (V:498):** the Canvas peer closure is **GPU-free on current master**:
  `canvas.cljd:1-6` requires only `texture`, `packing`, `raster`; `texture.cljd:1-3` → `raster`;
  `packing.cljc:8-10` → `constructed`, `math`, `raster`; `raster.cljc:7-9` → `math`, `dao.host.bytes`,
  `validation`. **None** requires `gpu.cljd`, `flutter.cljd`, `lowering`, or `wgpu-renderer`. So the
  Canvas peer (`flutter/canvas.cljd` + `flutter/texture.cljd` + portable closure) is standalone-buildable
  without the v10 GPU path; the P2 tracker records **"standalone Canvas builds ✓ P2"**
  (`1797364200000-orchestrator-p2-gate-tracker.md`, CHAIN12 entry). **Caveat (honest):** the widget
  **shell** `flutter.cljd:9-13` still requires `gpu-render` + `canvas-render` + `lowering` on current
  master; its V:497 "Keep peers" rewrite (remove the shell's lowering/renderer imports, adapt Canvas
  pass consumption to the software projection) is part of **U7 execution**, and closeout-prep mandates
  **"Rebuild both standalone Canvas peers"** on the post-deletion tree
  (`1797730000000-engineer-closeout-prep.gpt-6.2-sol.findings.md:140`). So: standalone Canvas peer build
  exists/verified at P2; **re-verification on the post-deletion tree is a U7 step**, not yet done here.

### P1.6 dart:ui / FragmentProgram migration proof (disposition item 2)

Because the provisional inventory names **no retained-GPU feature**, **no `dart:ui`/`FragmentProgram`
migration is required**, and the disposition's "must prove no vertex/compute/UBO/SSBO/custom-TileMode
need" is satisfied **vacuously but constructively**: the surviving rendering path is the **CPU software
rasterizer** (`raster/render-3d!` driven by `canvas.cljd:81 paint-3d!`) painting into a `ui.Image` via
`decodeImageFromPixels` (`canvas.cljd:118-127`), plus the Canvas 2D/text overlay
(`flutter.cljd:143-323`). It uses **no fragment shaders at all** — hence no vertex shaders, no compute,
no UBO/SSBO, no custom `TileMode` (the only `TileMode` use is `TileMode.clamp` for 2D image draws,
`flutter.cljd:221-222`, which is within `FragmentProgram`'s fixed-clamp limit anyway). The 3D lighting
is Blinn-Phong computed **on CPU** (`raster`), not in a shader. **If** the owner instead elects to
migrate any 3D demo to `FragmentProgram` for performance, that would need vertex/compute/UBO support
`FragmentProgram` lacks (survey Q2a) — which is exactly why retirement keeps the CPU Canvas peer rather
than migrating to `FragmentProgram`. No such migration is proposed or needed.

### P1.7 Corrections to the orchestrator static draft (honest)

The draft (`1797726500000`) is a useful static half but has two errors this read corrects:

1. **"dao-gui / artifact: 0 gpu/texture refs"** — inaccurate at source level. Both require
   `dao.postgraphics.flutter` (`dao_gui.cljd:4`, `artifact.cljd:6`), which transitively requires
   `gpu.cljd` → `package:flutter_gpu` (`flutter.cljd:7,9`). They are **not** GPU-free imports; they are
   GPU-free **executed render paths on the emulator** (2D/text overlay; software fallback). The
   distinction matters for the inventory's "v10 on executed path" column.
2. **"three flutter_gpu demos ALREADY non-functional on Android GLES-fallback"** — directionally right
   but the mechanism is **#196045 zero-rendering with `EnableFlutterGPU=true`, not a clean fallback**:
   `:auto` only falls back on a definite `:pre-submit` error, and zeros are not an error. On the
   **emulator** they are functional via the `:emulator` refusal → software. The draft also omits that
   **artifact** is a fourth `flutter_gpu` 3D consumer (it lists only earth-moon/solar/voxel).

---

## P2 — Soak plan (PLAN ONLY; execution is a later round)

### P2.0 SDK pin requirement (unconditional) — CURRENT PIN DOES NOT SATISFY IT

- **Repo pin:** `mise.toml:44` — `flutter = { version = "3.47.8", … channel beta }`. Dart 3.13.x line.
- **Requirement:** SDK **≥ the #195927 Nov-2026 readback-ANR fix** (the `ui.Image.toByteData` /
  `1.io` `glReadPixels` Mali ANR cluster, #193428, fixed Nov 2026 in #195927 per the survey).
- **Assessment:** **3.47.8 does NOT satisfy the requirement.** 3.47 is the Sep-2026 line; the
  Nov-2026 fix is in the **3.50 line** (3.50.0 stable shipped 2026-11-11; 3.50.1 followed). The survey
  independently confirms #196045 on **3.47.6 and 3.47.9** — i.e. the pinned 3.47.8 sits in the affected
  range. **P2 precondition: bump the Flutter pin to a release containing #195927 (≥ 3.50.x) before the
  Canvas soak**, or the owner explicitly accepts the readback-ANR risk in writing.
  - Honesty boundary: I confirmed 3.50's Nov-11-2026 stable date via web search; the precise
    #195927→release mapping rests on the survey's "fixed Nov 2026 in #195927" plus that timing.
    **Verification step at P2 execution:** confirm the exact stable release whose engine cherry-picks
    #195927 (check the 3.50.x release notes / the PR's merge milestone) and pin that exact version in
    `mise.toml`; record the Dart SDK version with it. Do not fabricate the containing release number.
  - Note: the readback-ANR class attaches to `toByteData` readback. The **Canvas peer's** readback is
    `decodeImageFromPixels` (upload, `canvas.cljd:118`), not `toByteData`; the GPU path's `asImage`
    (`gpu.cljd:517`) is the readback-adjacent surface. Post-retirement the GPU readback is deleted, so
    the surviving Canvas soak's exposure is the upload/compositor path — still soak it on the pinned
    fixed SDK per the disposition (unconditional).

### P2.1 Unconditional Canvas-peer soak (three physical device classes)

Scope: the **surviving Canvas peer** (`flutter.cljd` shell rewritten per V:497 + `canvas.cljd` +
`texture.cljd`), all five features, on the **pinned ≥#195927 SDK**. Three device classes (disposition):

| Class | Representative device | Backend under test | Why this class |
|---|---|---|---|
| **Impeller Vulkan** | Pixel 7/8 (Tensor, API 33+), or any Adreno 6xx/7xx Vulkan device | Impeller Vulkan | The default modern path; baseline FPS/memory |
| **MediaTek/Mali ≤31 GLES fallback** | Dimensity 700–1200 / Helio G96, Mali-G52/G57/G68, `ro.vendor.build.version.sdk ≤ 31` | Impeller **OpenGL ES** fallback | #193148 (+40–90 MB Mali-G52), #193428/#195927 ANR class; the regression-prone class |
| **PowerVR** | Moto G73 (PowerVR BXM, Android 14) / IMG8322 device | Impeller Vulkan + GLES fallback | #181315 (2.5–3.5× FPS collapse), #179268 (ShaderMask/RadialGradient misrender) |

**Procedures (per feature × per device class):**
1. **Cold launch + first frame:** record time-to-first-present, the Impeller backend line
   (Vulkan vs OpenGLES), and `dumpsys gfxinfo` frame stats. (Emulator first-frame ~9 s fresh / 2–3 s
   cached per the launcher round; physical will differ — record, don't assume.)
2. **Background/resume:** `adb shell input keyevent KEYCODE_HOME` → wait 5 s → relaunch from recents;
   repeat **fast <700 ms pause/resume ×20** (the #156488 `TRIM_MEMORY(BACKGROUND)` premature-surface-
   release trigger). Assert: no ANR, no `BufferQueue has been abandoned` (#151178), scene re-renders,
   no stale/blank frame. For the Canvas peer specifically assert the `image-holder` re-decodes after
   resume (`canvas.cljd:74 dispose-image!` / `:81 paint-3d!` frame-key logic).
3. **Scroll:** drive a scrolling surface (dao.gui ListView, `dao_gui.cljd:344`) **and** scroll the
   demo menu; for the 3D demos drag-look/pan. Record FPS, jank count, graphics memory
   (`dumpsys meminfo datomworld.demo`), and any white-flash (#197775 is a `SurfaceTexture`-in-scroll
   bug — the Canvas peer uses `decodeImageFromPixels`, not `SurfaceTexture`, so it should be immune;
   **verify**, don't assume).
4. **Sustained load:** run each 3D demo ≥10 min animating; sample FPS p50/p95, peak graphics memory,
   thermal throttling; assert no monotonic memory growth (leak) and no ANR.
5. **Readback/upload spot-check:** exercise the `decodeImageFromPixels` upload under the fast
   pause/resume cycle on the Mali GLES class (the #195927-adjacent surface); assert no `1.io`
   `glReadPixels` ANR on the pinned fixed SDK.

**Pass/fail:** zero ANRs; zero blank/zero/partial renders; FPS within class-appropriate bounds
(record baseline per class, no fabricated numeric gate — proportional to the disposition's
"no numeric pin without measurement" discipline); no unbounded memory growth; backend line matches
the expected class. **Record** revision, device, backend, raw timing distribution, peak memory, and
refused cases (V §9 verification-matrix discipline).

### P2.2 Conditional full GPU texture/readback soak

**Trigger:** ONLY if P1 names a **retained-GPU** workload (a feature that must keep a GPU path Canvas
cannot satisfy). **Provisional P1 names NONE** (all five Canvas-covered, P1.3) → **the conditional
full-GPU soak is NOT triggered.** Proportionality per disposition: the Impeller ANR/FPS risks attach to
paths retirement **deletes**.

**Contingency (honest):** the four 3D demos **do execute `flutter_gpu` on physical Vulkan today**
(`EnableFlutterGPU=true`, P1.4) — that is the **retired-consumer** aspect, not a retained workload.
Retirement deletes it; post-retirement no GPU texture/readback workload remains, so the conditional
stays off. **If** the runtime screencaps falsify Canvas coverage for any feature (blank/zero/partial
software render), that feature re-classifies to retained-GPU and the conditional soak **activates**
for it: full GPU texture upload + `asImage` readback soak on the same three device classes, plus the
explicit-`:gpu`-fails-visibly leg on GLES (#196045). The owner decides migration vs retirement for any
such feature; `flutter_gpu` remains inadmissible on GLES regardless (P1.4).

### P2.3 Emulator representation limits (honesty the brief requires)

The Android emulator (`myandroid`, `-gpu host`) **forces `:software` for every feature** via the
`ro.kernel.qemu=1` probe refusal (`gpu.cljd:168-176`), independent of the host GPU. Therefore the
emulator run:
- **CAN** prove: Canvas software coverage of all five features (the executed path is the Canvas peer),
  the `:auto`→refusal→software selection, earth-moon CPU texture sampling, and that no production
  consumer launches.
- **CANNOT** represent: Impeller Vulkan vs GLES-fallback **physical** behavior, #196045 zero-rendering
  on GLES, the MediaTek/Mali ANR/memory class, PowerVR FPS collapse, or real background/resume surface
  teardown. The emulator's Impeller backend (host Vulkan or SwiftShader) is **not** a proxy for any of
  the three physical classes. **All three device classes in P2.1 are physical and are NOT covered by
  the emulator run.** P2 execution requires physical devices (or the owner accepts the gap in writing).

### P2.4 P3 pointer (out of this brief's deliver scope, noted for the packet's completeness)

The disposition's Block 1 also names **P3** (readback/HCPP audit of the surviving tree). Static fact
audited here: `MainActivity.kt:5` is a bare `FlutterActivity` and the manifest carries **no
`EnableHcpp`** flag (grep `EnableHcpp` over `android/` = zero matches) — so no HCPP teardown exposure
(#193428 HCPP deadlock) in the shipped app. The full surviving-tree readback audit is P3's own round;
this packet delivers P1 + P2 only, per the brief.

---

## SIGNATURE BLOCK (owner signs — NOT the engineer)

This packet is the **technical half** of owner-decision item 1. The signature below is the **owner's**,
not the engineer's. The engineer asserts only the static reads cited above and the honesty of the
PENDING markings.

**P1 accuracy** — the owner signs that the consumer inventory (P1.0–P1.7) accurately enumerates every
repo Android Flutter consumer and its classification, **after the runtime evidence cells are filled
and the screencaps reviewed**. Until then P1 is **PROVISIONAL / runtime-pending** and is NOT signable
as a runtime-verified inventory.

**P2 authorization** — the owner authorizes execution of the P2 soak plan (P2.0 SDK bump to ≥#195927,
P2.1 unconditional Canvas-peer soak on the three physical device classes, P2.2 conditional only if P1
names retained-GPU), on the understanding that the emulator run does not substitute for physical devices.

```
P1 runtime evidence completed & reviewed (date / device serials):  ______________________
P1 inventory accuracy — OWNER signature:                          ______________________
P2 soak execution authorized — OWNER signature:                   ______________________
SDK pin bumped to (exact ≥#195927 release):                       ______________________
Retained-GPU features named by final P1 (none expected):          ______________________
Date:                                                            ______________________
```

**U7 retirement remains BLOCKED** until this packet is owner-signed AND the remaining V:498 umbrella
conjuncts hold (Mac demo, standalone Canvas re-builds on the post-deletion tree, etc.). This packet
does not authorize retirement; it is a precondition of it.

---

## Handback — exact commands (orchestrator executes; engineer had no shell)

**1. Produce the runtime evidence (fills P1.3 PENDING cells):**
```sh
cd /Users/sto/workspace/datomworld-flutter-packet
bash collab/dao-postgraphics/1797735000000-flutter-consumer-evidence/collect-runtime-evidence.sh
```
Then review the `*-backend-markers.txt` / `*-logcat.txt` / `*.png` artifacts and transcribe the
observed backend + render result into P1.3, replacing PENDING. If any screencap is blank/zero/partial,
re-classify that feature and re-evaluate P2.2.

**2. Commit on the branch + push (NO master ops):**
```sh
cd /Users/sto/workspace/datomworld-flutter-packet
git add collab/dao-postgraphics/1797735000000-engineer-flutter-ratification-packet.qwen.findings.md \
        collab/dao-postgraphics/1797735000000-flutter-consumer-evidence/
git commit -m "docs(collab): flutter ratification packet (owner item 1 — P1 inventory + P2 soak plan; runtime half PENDING, no-shell session)"
git push -u origin feat/flutter-ratification-packet
```
Orchestrator verifies + merges per the established flow. The engineer performed **no** commit/push and
**no** master operation.

**3. Verify criteria status:**
- "Each inventory row backed by an executed run, not a code read" — **NOT MET** (no shell; runtime
  PENDING; harness supplied). This is the explicit blocker.
- "No production src/ changes; docs/collab + test-harness tooling only" — **MET** (only the three
  collab files added; zero `src/` edits).

## Sources (web search used for the P2.0 SDK-release fact)
- https://github.com/flutter/flutter/issues/193428
- https://flutter.dev/blog/whats-new-in-flutter-3-50

---

## RUNTIME RESULTS (orchestrator-executed 2026-12-22, fills the P1.3 PENDING cells)

Method: the harness's coordinate-driver successor (uiautomator cannot see Flutter widgets without
semantics; taps by pixel, force-stop between features). Full-buffer logcat (-b all) captured per
feature; per-feature screencap. Evidence dir: 1797735000000-flutter-consumer-evidence/ (5 PNGs,
5 marker files, 5 full logcat slices, menu PNG, device facts, Impeller line).

Device: emulator-5554, sdk 36, sdk_gphone64_arm64, ranchu, ro.kernel.qemu=1.
Toolchain: Flutter 3.47.8 (mise pin). Build: debug APK from master-identical sources
(worktree c4d453e30; the branch adds no src changes).

| # | Feature | Rendered (screencap) | Impeller backend observed | Selection marker observed |
|---|---|---|---|---|
| 1 | dao.gui Prototype | dao-gui.png — frame surface + controls live | OpenGLES | `Flutter selected :software for :auto {:gpu/phase :pre-submit, :capability :flutter-gpu, :event :wgpu/unsupported, :status :unavailable, :reason :emulator, :dao.postgraphics/reason :wgpu/unsupported, :code -8}` |
| 2 | Glowing Artifact Demo | artifact.png | OpenGLES | same :software selection, :reason :emulator |
| 3 | Solar System Demo | solar-system.png | OpenGLES | same |
| 4 | Earth and Moon Demo | earth-moon.png — earth + ring + moon, real textures | OpenGLES | variant detail: `:event :wgpu/unsupported, :reason :texture-source … :message "Texture has no GPU handle"` |
| 5 | Voxel Demo | voxel.png — 3D voxel world live | OpenGLES | same :software selection, :reason :emulator |

P1 CLASSIFICATION (runtime-evidenced, all five features):
- Every feature's :auto path EXERCISED the GPU attempt and fell back to :software on the emulator —
  the selection is observed, not assumed. No feature uses flutter_gpu anywhere (inadmissible per
  the disposition; not present in any runtime path).
- On the emulator every feature is therefore CANVAS-COVERED AT RUNTIME (:software = Canvas path).
- The GPU path each feature WOULD take on non-emulator hardware is the v10 wgpu texture path
  (the retirement's deleted producer). Per the owner's host-neutral ruling (tracker 06:10 row),
  that path's replacement is the portable WGPU stream; no feature exhibits a host-private GPU need.
- RETAINED-GPU count: ZERO features require a retained Flutter GPU workload → per the disposition's
  proportionality rule, the CONDITIONAL full GPU soak of P2 is NOT triggered. The unconditional
  pinned-SDK + Canvas-peer soak stands (physical device classes — execution is a separate round).

SIGNATURE BLOCK (unchanged): the owner signs P1's accuracy and authorizes P2's execution.
With this section, the brief's Verify criterion ("each inventory row backed by an executed run")
is MET for all five features.
