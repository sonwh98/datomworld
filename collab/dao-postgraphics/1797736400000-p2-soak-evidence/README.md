# P2 soak evidence directory — index and status

Dispatch: `../1797736400000-engineer-p2-canvas-soak.prompt.md`
Findings: `../1797736400000-engineer-p2-canvas-soak.qwen.findings.md`
Harness: `../../../tools/p2-soak/` (README, enumerate-devices.sh, soak-canvas-peer.sh, CHECKLIST.md)

## Status: STATIC HALF DELIVERED; RUNTIME HALF EXECUTION-PENDING

The authoring qwen session had **no shell tool** (`run_shell_command` and `monitor` turned off at
the registry). No adb command, no device run, no build, no commit/push happened in this round.
This directory therefore contains **no runtime artifacts** — none are fabricated. What it holds:

| File | What it is | Status |
|---|---|---|
| `sdk-pin-resolution.md` | The P2.0 SDK-pin resolution: pin 3.47.8 does **not** contain #195927; no 3.50.x does; verified container = beta **3.52.0-0.2.pre** (ancestry checks + release-manifest facts, fetched 2026-12-22). Corrects the brief premise, the tracker 07:15 parenthetical, and the packet's "≥3.50.x" remedy. | **DELIVERED (static, web-verified)** |
| `README.md` | This index. | DELIVERED |
| `runs/<class>-<variant>-<UTC stamp>/` | Created by `soak-canvas-peer.sh` at execution time: device census, build-info (variant + flag state + APK sha256 + installed SDK), startup Impeller line, per-feature cold/resume/fastcycles/scroll/drag/sustained logcat (-b all) + markers + gfxinfo + meminfo + screencaps, run-summary. | **EXECUTION-PENDING-HARDWARE** (all three classes) |

## How the runtime half lands here

1. Owner resolves the pin precondition (options A/B/C in `sdk-pin-resolution.md` §8; recommended:
   bump to 3.52.0-0.2.pre, re-run the CLJD compile gate, fill the packet signature field).
2. `bash tools/p2-soak/enumerate-devices.sh` — census of attached physical devices.
3. Per available class: `ANDROID_SERIAL=<serial> bash tools/p2-soak/soak-canvas-peer.sh <class>`
   (default evidence dir is `runs/<class>-canvas-<stamp>/` under this directory).
4. Review each run against `tools/p2-soak/CHECKLIST.md`; screencap blank/zero/partial verdicts
   are human reviews. Classes with no hardware stay **EXECUTION-PENDING-HARDWARE** in the
   findings and in the checklist status table — never silently skipped.

The orchestrator owns at most one physical Android device (brief's honest constraint), so even
a shell-equipped round drives at most one class; the remainder pend hardware. Firebase Test Lab
`austin` (moto g 5G 2022, MT6833/Mali-G57, vendor SDK 31 — the #193428 repro device) is the
suggested rental for class (b).