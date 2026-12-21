# P2 — pinned-SDK + Canvas-peer physical soak harness

Dispatch: `collab/dao-postgraphics/1797736400000-engineer-p2-canvas-soak.prompt.md`
(owner-authorized post P1 signature, tracker 2026-12-22 07:15 +07 row).
Plan of record: packet `1797735000000-engineer-flutter-ratification-packet.qwen.findings.md` §P2.
Findings: `collab/dao-postgraphics/1797736400000-engineer-p2-canvas-soak.qwen.findings.md`.

## What this is

Executable soak harness for the **surviving Canvas peer** of the Flutter Android demo app
(`datomworld.demo`, five menu features) on the three **physical** device classes of packet P2.1:

| Class | Representative hardware | Impeller backend expected |
|---|---|---|
| `vulkan` | Pixel 7/8 (Tensor, API 33+), Adreno 6xx/7xx Vulkan | Vulkan |
| `mali-gles` | Dimensity 700–1200 / Helio G96, Mali-G52/G57/G68, `ro.vendor.build.version.sdk ≤ 31` | OpenGLES fallback |
| `powervr` | Moto G73 (PowerVR BXM, Android 14) / IMG8322 | Vulkan or OpenGLES (record which) |

The Android **emulator cannot represent any of these classes** (packet P2.3): `ro.kernel.qemu=1`
forces `:software` for every feature regardless of host GPU. `soak-canvas-peer.sh` therefore
**refuses emulator serials**.

## Contents

| File | Purpose |
|---|---|
| `enumerate-devices.sh` | Read-only adb census of every attached device; heuristic class assignment; writes `device-census.txt`. Run first. |
| `soak-canvas-peer.sh` | The soak: build (two variants), install, five features × {cold launch, slow background/resume, 20 fast <700 ms pause/resume cycles, scroll/drag leg, ≥10 min sustained load}, capturing logcat (all buffers), `dumpsys gfxinfo`/`meminfo`, screencaps per step. |
| `CHECKLIST.md` | Per-class pass/fail checklist, evidence-file map, and the EXECUTION-PENDING-HARDWARE status table. |

## PRECONDITION — SDK pin (read before running)

The soak is only valid on an SDK **≥ the #195927 Nov-2026 readback-ANR fix**. Verified resolution
(evidence: `collab/dao-postgraphics/1797736400000-p2-soak-evidence/sdk-pin-resolution.md`):

- The repo pin **3.47.8 does NOT contain #195927** (fix merged to master 2026-11-10; 3.47.8 is the
  2026-10-23 stable). The brief's and tracker's "3.47.8 pin ≥ #195927" premise is **false**.
- **3.50.x stable does NOT contain it either** (cherry-pick explicitly declined 2026-12-02;
  GitHub compare of the fix commit vs 3.50.3 = `diverged`). The packet's "bump to ≥3.50.x" remedy
  is insufficient.
- The first **released** SDK verified to contain the fix is **beta 3.52.0-0.2.pre** (2026-12-19;
  compare = `ahead`, `behind_by 0`).

So: bump `mise.toml`'s flutter pin to `3.52.0-0.2.pre` (owner-signed act; exact commands in the
findings §Handback), re-run the CLJD compile gate on Dart 3.15, **then** run this harness. Running
the `mali-gles` readback/ANR legs on 3.47.8 measures the unfixed SDK and does not satisfy P2.0.
The script records the installed SDK in `build-info.txt` and stamps `SDK-PRECONDITION-FAILED`
into `run-summary.txt` if the pin is still 3.47.x, so a premature run cannot be mistaken for a
passing soak.

## Variants — how "Canvas rendering" is reached on physical hardware

The shipped menu has **no backend toggle** (`main.cljd:24-135`); every feature uses `:auto`
(`flutter.cljd:346-354`). On physical hardware the GPU probe **succeeds** (`gpu.cljd:178-205`),
so `:auto` selects `:gpu` and the four 3D demos execute the `flutter_gpu` path — the
**retired-consumer** path, not the Canvas peer (packet P1.4). To soak the Canvas peer on physical
devices without touching production sources:

- `SOAK_VARIANT=canvas` (default): builds in a **disposable `git archive HEAD` copy** of the tree
  with the single manifest meta-data `io.flutter.embedding.android.EnableFlutterGPU` flipped
  `true → false` (`android/app/src/main/AndroidManifest.xml:46-48`). With the flag off,
  `gpu/gpuContext` acquisition fails, `probe-engine` returns `{:status :unavailable :reason :engine}`
  (`gpu.cljd:178-192`), and `:auto` selects `:software` for **all five features** — the same
  executed render path the post-retirement tree will have (Canvas peer `canvas.cljd:81 paint-3d!`
  + `texture.cljd:23 cpu-texture`). The production worktree is never modified; the copy is deleted
  on exit unless `KEEP_VARIANT=1`.
- `SOAK_VARIANT=shipped` (optional): builds the repo as-is. Documents current physical behavior:
  on `vulkan` the 3D demos run `flutter_gpu`; on `mali-gles` they hit the **#196045 zero-render**
  hazard. Those zeros are an **EXPECTED-HAZARD** observation about the retired-consumer path
  (checklist row 10), never a Canvas-peer failure. The conditional full-GPU soak is NOT triggered
  (P1 named zero retained-GPU features).

## Run

```sh
# 0. census (which physical devices exist, which class each is)
bash tools/p2-soak/enumerate-devices.sh /tmp/device-census.txt

# 1. optional: verify tap calibration on the target device (prints taps + menu screencap, exits)
ANDROID_SERIAL=<serial> CALIBRATE=1 bash tools/p2-soak/soak-canvas-peer.sh mali-gles

# 2. the soak (one class per invocation; ~75 min per class at defaults)
ANDROID_SERIAL=<serial> bash tools/p2-soak/soak-canvas-peer.sh vulkan
ANDROID_SERIAL=<serial> bash tools/p2-soak/soak-canvas-peer.sh mali-gles
ANDROID_SERIAL=<serial> bash tools/p2-soak/soak-canvas-peer.sh powervr
```

Env knobs: `SOAK_VARIANT=canvas|shipped`, `SKIP_BUILD=1` (reuse APK; with `canvas` also set
`VARIANT_APK=<prior canvas APK>` so a shipped build is never soaked as the Canvas peer; run the
first pass with `KEEP_VARIANT=1` so that APK survives the disposable-copy cleanup),
`SUSTAINED_MIN=10`,
`FAST_CYCLES=20`, `EVIDENCE_DIR=<path>`, `MENU_TAPS="x,y x,y x,y x,y x,y"` (override the scaled
reference taps), `CALIBRATE=1`, `KEEP_VARIANT=1`, `ADB=<path>`.

Default evidence dir:
`collab/dao-postgraphics/1797736400000-p2-soak-evidence/runs/<class>-<variant>-<UTC stamp>/`.
Review against `CHECKLIST.md`; screencap blank/zero/partial verdicts are **human reviews** (the
script captures, it does not guess pixel verdicts).

## Tap coordinates (why pixels, not uiautomator)

Flutter widgets are invisible to `uiautomator dump` without semantics — the P1 harness's
label-tap path failed exactly this way (`1797735000000-flutter-consumer-evidence/run.log`:
"button not found" ×5); the orchestrator's successful P1 run drove pixels. Reference taps are
measured from the P1 menu screencap at **1080×2160**: `(540,727) (540,960) (540,1192) (540,1423)
(540,1654)`, scaled by `wm size` per device. `CALIBRATE=1` + `MENU_TAPS` exist because physical
panels differ; verify once per device before trusting a run.

## Honesty boundaries

- Menu is a centered non-scrollable `Column` (`main.cljd:24-135`): a "scroll the menu" leg is
  **N/A by construction**; the scroll leg drives the dao.gui `ListView` (`dao_gui.cljd:344`).
  On tall panels that ListView's content may fit the viewport (P1 screencap shows spare space);
  swipes then exercise the gesture path with zero scroll extent — recorded, not faked.
- Drag-look exists via `m/Listener` pointer handlers in artifact (`artifact.cljd:268`),
  earth-moon (`earth_moon.cljd:174`), voxel (`voxel.cljd:204`); **solar-system has none** → its
  drag leg is N/A.
- No numeric FPS gate is fabricated (packet P2.1): baselines are recorded per class; fail
  criteria are ANRs, abandoned BufferQueues, blank/zero/partial Canvas renders, unbounded
  graphics-memory growth, and class/backend mismatch.
- This harness changes **no production `src/`, no manifest in the worktree, no `mise.toml`**.