# P1 runtime consumer evidence — Flutter Android demo app

Dispatch: `1797735000000-engineer-flutter-ratification-packet.prompt.md`
Packet: `../1797735000000-engineer-flutter-ratification-packet.qwen.findings.md`

## Status: RUNTIME EVIDENCE PENDING (not yet executed)

The authoring qwen session had **no shell tool** (`run_shell_command` and `monitor`
were turned off; the registry instructs reporting the blocker rather than routing
around it). It therefore could **not** boot the emulator, run the app, capture
logcat/screencaps, or `git commit`/`push`. No runtime run is claimed. This directory
holds the **execution harness** that produces the runtime half of P1 in one pass;
the orchestrator (or any seat with a shell on the laptop that owns the `myandroid`
AVD) runs it and commits the resulting artifacts on `feat/flutter-ratification-packet`.

## Contents

| File | What it is |
|---|---|
| `collect-runtime-evidence.sh` | Runnable harness: builds the CLJD app, boots `myandroid -gpu host`, installs the debug APK, taps each of the 5 menu features, and captures per-feature logcat + screencap + uiautomator XML + gfxinfo, plus startup Impeller-backend and device facts. Changes no production `src/`. |
| `README.md` | This file. |
| *(after execution)* `00-menu.png`, `01-dao-gui*`, `02-artifact*`, `03-solar-system*`, `04-earth-moon*`, `05-voxel*`, `device-facts.txt`, `impeller-backend.txt`, `startup-logcat.txt`, `run.log`, build logs | The runtime artifacts the packet's P1 table cites. |

## Run

```sh
cd /Users/sto/workspace/datomworld-flutter-packet
bash collab/dao-postgraphics/1797735000000-flutter-consumer-evidence/collect-runtime-evidence.sh
```

Prerequisites (per `docs/demo/mac-terminal.md` §Android emulator and `mise.toml`):
mise-trusted toolchain (flutter 3.47.8 beta, android-sdk), the `myandroid` API 36
arm64-v8a AVD, adb/emulator on PATH. `SKIP_BUILD=1` reuses an existing
`lib/cljd-out` + APK; `ANDROID_SERIAL=…` targets an already-booted device.

## What the runtime markers prove

Every feature calls `pg/postgraphics-widget` with the default `:auto` backend
(there is **no** per-feature backend toggle in the menu — `main.cljd:24-135`).
On the emulator the GPU probe refuses (`gpu.cljd:168-176`, `ro.kernel.qemu=1` →
`{:status :unavailable :reason :emulator}`), so `:auto` attempts GPU submission,
catches the `:pre-submit` refusal, and selects `:software`. The line

```
Flutter selected :software for :auto {:status :unavailable, :reason :emulator, ...}
```

(`flutter.cljd:471`) is the **exercised** backend selection — observed, not assumed.
The screencaps show each scene actually rendered by the Canvas software rasterizer
(`canvas.cljd:81 paint-3d!` → `raster/render-3d!`), with earth-moon's real asset
textures sampled on CPU via `texture.cljd:23 cpu-texture`.

## Emulator-only honesty

The emulator forces `:software` for **all** features regardless of the host GPU
backend, so it can prove Canvas coverage but **cannot** represent the physical
device classes P2 names (Impeller Vulkan / MediaTek-Mali ≤31 GLES fallback /
PowerVR). With `EnableFlutterGPU=true` in the manifest (`AndroidManifest.xml:46-48`),
a physical Vulkan device would run the `flutter_gpu` path for the 3D demos, and a
GLES-fallback device would hit #196045 (zeros). That physical behavior is P2's
soak, not this emulator run. The packet states this boundary explicitly.
