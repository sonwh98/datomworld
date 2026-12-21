Completed-GMT: 2026-12-21 19:55:10 GMT
Completed-Local: 2026-12-22 02:55:10 +0700
Coding-Agent: qwen
Model: qwen3.8-max (engineer delegate, Android/Flutter QA Engineer role)
Session-ID: pending (qwen CLI, caller-UUID)
Branch: feat/p2-canvas-soak (worktree /Users/sto/workspace/datomworld-p2-soak, at origin/master tip 6f8c820d8)

# P2 — pinned-SDK + Canvas-peer physical soak (owner-authorized, packet 1797735000000)

Normative basis: packet `1797735000000-engineer-flutter-ratification-packet.qwen.findings.md`
§P2 (owner-signed P1, tracker `1797364200000-orchestrator-p2-gate-tracker.md:186`, 2026-12-22
07:15 +07 row); Architect disposition Block 1
(`1797725200000-architect-three-return-disposition.qwen4-max.findings.md:11-12`).

> Clock note: the brief's hand-written `Created-GMT: 2026-12-22 07:20:00 GMT` runs ~11 h ahead of
> the real clock at authoring (timeapi.io UTC reading 2026-12-21T19:55:10Z); the tracker's 07:15
> +07 signature row likewise precedes real time. Header times above are the real reading.

---

## STATUS — READ FIRST (honest handback)

**No device run, no build, no commit, no push happened in this session.**

This qwen session had **no shell tool**: `run_shell_command` and `monitor` were turned off at the
registry, whose explicit instruction is to report what could not be done rather than route around
the turned-off tools. I did not synthesize shell access through any other path. Consequently:

- **Zero adb commands executed.** Device enumeration could not be run; all three physical device
  classes are **EXECUTION-PENDING-HARDWARE** (and additionally pending a shell-equipped seat).
  No logcat, gfxinfo, screencap, or ANR observation is claimed.
- **No `git commit` / `git push`.** The seven deliverable files below are uncommitted working-tree
  files on `feat/p2-canvas-soak`; exact commit/push commands are in §Handback. **No master ops.**
- **No production change**: no `src/`, no `android/` manifest in the worktree, no `mise.toml` edit.
  The pin bump is an owner-signed act handed back, not performed (§1, §Handback step 0).

What IS delivered and verified: the **SDK-pin resolution** (web-verified ancestry + release-manifest
evidence, §1 — it **falsifies the brief's premise**), the complete executable soak harness +
per-class pass/fail checklist (§3), the evidence-directory index, and this report.

---

## 1. SDK pin — resolution: the pin does NOT satisfy ≥#195927 (premise corrected)

Full evidence chain: `1797736400000-p2-soak-evidence/sdk-pin-resolution.md`. Summary:

| Fact | Evidence |
|---|---|
| Repo pin = Flutter **3.47.8**, Dart 3.13.7, released **2026-10-23** (manifest lists it on **stable**; mise's URL templates say beta — noted, not load-bearing) | `mise.toml:44`; releases_macos.json; P1 `device-facts.txt` |
| #193428 ANR cluster affects the **3.47 line** (3.47.2/3.47.3/3.47.5 repro dumps; regression #186405, MediaTek Vulkan→GLES fallback at vendor SDK ≤31); closed 2026-11-10 "Fixed by #195927" | github.com/flutter/flutter/issues/193428 |
| #195927 "Read back images on the raster thread on OpenGLES" merged to **master only, 2026-11-10**, commit `031636eb697a…`; **no milestone, no `cp:` labels; cherry-pick explicitly declined 2026-12-02**; author points to **beta 3.52** "once it's released" | github.com/flutter/flutter/pull/195927 |
| **3.52.0-0.2.pre** (beta, 2026-12-19, Dart 3.15.0-235.1.beta) **contains the fix**: compare `031636eb…b351702d` = `ahead`, `behind_by 0`, merge_base = fix commit | api.github.com compare; releases_macos.json `current_release.beta` |
| **3.50.3 stable (newest 3.50.x) does NOT**: compare `031636eb…493b58a7` = `diverged`, `behind_by 504`, merge_base ≠ fix; with the cp decline, no 3.50.x carries it | api.github.com compare |

**Verdict:** 3.47.8 ❌, 3.50.0–3.50.3 ❌, **beta 3.52.0-0.2.pre ✅ (verified container)**.
`3.52.0-0.1.pre` (2026-12-12) is the same beta line but its ancestry was not individually checked —
not claimed.

**Corrections to this round's inputs (honest, load-bearing):**
1. The brief's "confirm the repo's Flutter pin (3.47.8 via mise) satisfies the ≥ #195927 … fix"
   **cannot be confirmed — it is false.** The resolution evidence is the falsification plus the
   verified containing release.
2. Tracker line 186's parenthetical "(Flutter 3.47.8 pin ≥ #195927)" is orchestrator framing, not
   owner verbatim (owner said only "I sign P1."), and contradicts the signed packet's P2.0. The
   packet's "SDK pin bumped to (exact ≥#195927 release)" signature field is **blank**.
3. Packet P2.0's remedy "bump to ≥3.50.x" is **insufficient** (3.50.x lacks the fix). The packet's
   own honesty boundary demanded this exact check; this round executed it.
4. Recorded contradiction, not silently resolved: the PR author's 2026-12-02 "stay on 3.47 where
   the issue is not present" conflicts with #193428's 3.47.x ANR dumps; the dumps win. It is not
   used to clear 3.47.8.

**Owner options** (engineer recommends A): **A** bump the pin to 3.52.0-0.2.pre (one-line
`mise.toml` change; beta templates already match), re-run the CLJD compile gate on Dart 3.15
(unverified here — no shell), fill the signature field, then soak. **B** written risk acceptance
(packet alternative; note the surviving Canvas peer's transfer is the `decodeImageFromPixels`
upload, `canvas.cljd:118-127`, not `toByteData` readback — residual exposure is
compositor-adjacent, but the disposition demands the fixed SDK unconditionally). **C** wait for
3.52 stable (date unknown) — blocks P2.

The soak script enforces this: it refuses to run on a 3.47.x/3.50.x pin unless
`FORCE_UNFIXED_SDK=1`, and stamps such runs `SDK-PRECONDITION-FAILED` (checklist row 0).

## 2. Device-class enumeration — what this session could actually drive

**Nothing.** No shell ⇒ no `adb devices`, no census. Honest status per class:

| Class | Representative (packet P2.1) | Drivable this session | Status |
|---|---|---|---|
| (a) Impeller Vulkan | Pixel 7/8 / Adreno 6xx-7xx | no | **EXECUTION-PENDING-HARDWARE** |
| (b) MediaTek-Mali ≤31 GLES | Dimensity 700–1200 / Helio G96, Mali-G52/G57/G68 | no | **EXECUTION-PENDING-HARDWARE** |
| (c) PowerVR | Moto G73 (BXM) / IMG8322 | no | **EXECUTION-PENDING-HARDWARE** |

The orchestrator owns **at most one** physical device (brief constraint): even a shell-equipped
round drives ≤1 class; the rest pend hardware. `tools/p2-soak/enumerate-devices.sh` is the census
(read-only getprop / SurfaceFlinger GLES renderer / vulkan feature → heuristic class). Suggested
rental for class (b): Firebase Test Lab **`austin`** = moto g 5G (2022), MT6833/Mali-G57,
**vendor SDK 31** — the #193428 repro device. The emulator is excluded by construction
(packet P2.3; script refuses `ro.kernel.qemu=1`).

## 3. Soak harness — design decisions (why it is shaped this way)

Delivered under `tools/p2-soak/`: `README.md`, `enumerate-devices.sh`, `soak-canvas-peer.sh`,
`CHECKLIST.md`. Per class × feature it executes packet P2.1 procedures 1–5: cold launch +
first-capture stamps, slow HOME→5 s→relaunch, **20 fast <700 ms pause/resume cycles** (#156488
trigger), scroll/drag leg, **≥10 min sustained** animation with 60 s gfxinfo/meminfo/thermal
samples; logcat dumped with `-b all` (ANR/system buffers preserved); markers grepped:
`Flutter selected :software for :auto` (`flutter.cljd:471`), `frame rejected` (`:487`),
`ANR in datomworld.demo`, `BufferQueue has been abandoned` (#151178), `osup_sync_object_wait` /
`nativeSurfaceDestroyed` / `glReadPixels` (#193428 class), Impeller backend line.

Load-bearing decisions, each grounded in code read this round:

1. **Canvas on physical hardware needs a variant build.** The shipped menu has no backend toggle
   (`main.cljd:24-135`); on physical devices the GPU probe succeeds (`gpu.cljd:178-205`) so `:auto`
   selects `:gpu` and the 3D demos run the **retired-consumer** `flutter_gpu` path — not the Canvas
   peer. Default `SOAK_VARIANT=canvas` builds in a **disposable `git archive HEAD` copy** with the
   single manifest meta-data `io.flutter.embedding.android.EnableFlutterGPU` flipped true→false
   (`AndroidManifest.xml:46-48`): probe then returns `{:reason :engine}` and `:auto` selects
   `:software` for all five features — the same executed render path the post-retirement tree will
   have. **Production worktree untouched**; copy deleted on exit. Optional `SOAK_VARIANT=shipped`
   documents current physical behavior; its Mali-GLES **#196045 zeros are EXPECTED-HAZARD**
   (retired-consumer), never a Canvas failure, and do not trigger the conditional GPU soak
   (P1: zero retained-GPU).
2. **Pixel taps, not uiautomator.** P1's label-tap harness failed exactly this way
   (`…flutter-consumer-evidence/run.log`: "button not found" ×5). Reference taps measured from the
   P1 menu screencap at 1080×2160 — (540,727) (540,960) (540,1192) (540,1423) (540,1654) — scaled
   by `wm size`; `CALIBRATE=1` and `MENU_TAPS` for per-device verification.
3. **Scroll leg honesty.** Menu is a centered non-scrollable `Column` → "scroll the menu" is
   **N/A by construction**; the leg drives dao.gui's `ListView` (`dao_gui.cljd:344`), whose content
   may fit tall viewports (zero scroll extent recorded, not faked). Drag-look exists via
   `m/Listener` in artifact/earth-moon/voxel (`artifact.cljd:268`, `earth_moon.cljd:174`,
   `voxel.cljd:204`); **solar-system has none → N/A**.
4. **No fabricated numeric gates** (packet discipline): FPS/memory baselines recorded per class;
   FAIL = any ANR, abandoned BufferQueue, blank/zero/partial Canvas render (human screencap
   review; earth-moon textures are the load-bearing proof), unbounded graphics-memory growth,
   class/backend mismatch, or missing `:software` marker in the canvas variant.
5. **SKIP_BUILD safety:** with `canvas`, a repo-root APK (a shipped build) is refused unless
   `VARIANT_APK` points at a prior canvas APK — the wrong peer can never be soaked silently.

## 4. Deliverables (this round's complete surface)

```
tools/p2-soak/README.md
tools/p2-soak/enumerate-devices.sh
tools/p2-soak/soak-canvas-peer.sh
tools/p2-soak/CHECKLIST.md
collab/dao-postgraphics/1797736400000-p2-soak-evidence/README.md
collab/dao-postgraphics/1797736400000-p2-soak-evidence/sdk-pin-resolution.md
collab/dao-postgraphics/1797736400000-engineer-p2-canvas-soak.qwen.findings.md
```

## 5. Handback — exact commands (orchestrator executes; engineer had no shell)

**0. Pin precondition (owner-signed act; option A recommended):**
```sh
cd /Users/sto/workspace/datomworld-p2-soak
sed -i.bak 's/flutter = { version = "3.47.8"/flutter = { version = "3.52.0-0.2.pre"/' mise.toml
mise trust && mise exec -- flutter --version   # record Dart 3.15.x + engine revision
mise exec -- clj -M:clojuredart:cljd compile   # CLJD compile gate on the new Dart (unverified here)
mise exec -- flutter build apk --debug
# fill packet signature field: "SDK pin bumped to (exact ≥#195927 release): 3.52.0-0.2.pre"
```
**1. Census + calibration + soak (per available physical class):**
```sh
bash tools/p2-soak/enumerate-devices.sh /tmp/device-census.txt
ANDROID_SERIAL=<serial> CALIBRATE=1 bash tools/p2-soak/soak-canvas-peer.sh <class>   # verify taps
ANDROID_SERIAL=<serial> bash tools/p2-soak/soak-canvas-peer.sh vulkan
ANDROID_SERIAL=<serial> bash tools/p2-soak/soak-canvas-peer.sh mali-gles
ANDROID_SERIAL=<serial> bash tools/p2-soak/soak-canvas-peer.sh powervr
# optional hazard leg: SOAK_VARIANT=shipped … (checklist row 10)
```
Review each run dir against `tools/p2-soak/CHECKLIST.md`; classes without hardware stay
EXECUTION-PENDING-HARDWARE in the checklist status table.

**2. Commit on the branch + push (NO master ops):**
```sh
cd /Users/sto/workspace/datomworld-p2-soak
git add tools/p2-soak/README.md tools/p2-soak/enumerate-devices.sh \
        tools/p2-soak/soak-canvas-peer.sh tools/p2-soak/CHECKLIST.md \
        collab/dao-postgraphics/1797736400000-p2-soak-evidence/README.md \
        collab/dao-postgraphics/1797736400000-p2-soak-evidence/sdk-pin-resolution.md \
        collab/dao-postgraphics/1797736400000-engineer-p2-canvas-soak.qwen.findings.md
git commit -m "tools(p2-soak)+docs(collab): Canvas-peer physical soak harness + checklist; SDK-pin resolution (3.47.8 lacks #195927, verified container beta 3.52.0-0.2.pre); physical runs EXECUTION-PENDING-HARDWARE (no-shell session)"
git push -u origin feat/p2-canvas-soak
```
The engineer performed **no** commit/push and **no** master operation.

## 6. Verify-criteria status

- "SDK pin … confirm satisfies ≥#195927; record resolution evidence" — **resolved honestly:
  NOT satisfied**, with web-verified ancestry/manifest evidence and the exact verified container
  (beta 3.52.0-0.2.pre); brief/tracker/packet-premise corrections recorded (§1).
- "Canvas-peer soak on three physical classes … capture frame stats, logcat, screencaps" —
  **NOT MET**: no shell, no hardware driven; harness + checklist delivered; all classes
  EXECUTION-PENDING-HARDWARE (§2–§3).
- "Soak scripts + checklist under tools/p2-soak/; evidence under …-p2-soak-evidence/" — **MET**
  (static half; runtime half pends execution, none fabricated).
- "Commit + push the branch; NO master ops" — **NOT performed** (no shell); exact commands handed
  back (§5.2); no master ops performed.

## Sources

- https://github.com/flutter/flutter/pull/195927
- https://github.com/flutter/flutter/issues/193428
- https://storage.googleapis.com/flutter_infra_release/releases/releases_macos.json
- https://api.github.com/repos/flutter/flutter/compare/031636eb697a7b8bdbc75e7eca61439ffb254a0f...b351702df555f55bce10eee760f8384477644750
- https://api.github.com/repos/flutter/flutter/compare/031636eb697a7b8bdbc75e7eca61439ffb254a0f...493b58a7f990b9f69491a0116208c713946ece77
- https://timeapi.io/api/time/current/zone?timeZone=UTC