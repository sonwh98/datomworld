# P2 Canvas-peer soak — pass/fail checklist (per device class × variant)

Dispatch `1797736400000-engineer-p2-canvas-soak.prompt.md`; plan packet `1797735000000` §P2.1.
One filled copy of this checklist per run dir
(`collab/dao-postgraphics/1797736400000-p2-soak-evidence/runs/<class>-<variant>-<stamp>/`).
Every verdict cites an evidence file from that run; **no verdict without its artifact**.
Marker-line counts in `run-summary.txt` are dump occurrences (the same ANR line appears in
several per-step dumps); dedupe by logcat timestamp before counting events.

## Execution status (this dispatch round)

| Class | Hardware available to this session | Status |
|---|---|---|
| (a) Impeller Vulkan | none — session has **no shell tool**, zero adb commands executed | **EXECUTION-PENDING-HARDWARE** |
| (b) MediaTek-Mali ≤31 GLES fallback | none — same | **EXECUTION-PENDING-HARDWARE** |
| (c) PowerVR | none — same | **EXECUTION-PENDING-HARDWARE** |

The orchestrator owns **at most one** physical Android device (brief's honest constraint): even
with a shell, at most one class is drivable per round; the other two stay
EXECUTION-PENDING-HARDWARE until hardware is borrowed/rented (Firebase Test Lab `austin` =
moto g 5G 2022, MT6833/Mali-G57/vendor SDK 31, is the #193428 repro device and covers class (b)).
Nothing below is claimed as observed in this round.

## Row 0 — SDK precondition (gate for the whole run)

- [ ] `build-info.txt` `pin=` is a release **verified to contain #195927** (verified container:
      beta **3.52.0-0.2.pre**, ancestry `ahead/behind_by 0`; evidence
      `../1797736400000-p2-soak-evidence/sdk-pin-resolution.md`). Any other version requires its
      own ancestry check before the run counts.
- [ ] `flutter-version.txt` matches the pin (installed SDK, Dart version recorded).
- [ ] `run-summary.txt` carries **no** `SDK-PRECONDITION-FAILED` stamp.
- FAIL = run on 3.47.x / 3.50.x without written owner risk acceptance: the `mali-gles`
  readback/ANR legs then measure the **unfixed** SDK and cannot satisfy P2.0.

## Row 1 — device class identity

- [ ] `device-census.txt` row for the serial: class column == requested class; model/SoC matches
      the packet's representative list (or an explicitly accepted substitute, recorded here).
- [ ] `run-summary.txt` carries no `CLASS-MISMATCH`.
- [ ] `ro.kernel.qemu` ≠ 1 (script refuses emulators; packet P2.3).

## Row 2 — Impeller backend matches class

- [ ] `impeller-backend.txt`: `vulkan` → "(Vulkan)"; `mali-gles` → "(OpenGLES)";
      `powervr` → record which (both acceptable, device-dependent).
- FAIL = backend line contradicts the class (e.g. Vulkan on a vendor-SDK ≤31 Mali device means
  the census/class assumption is wrong, not that the soak passed).

## Rows 3–9 — Canvas variant (`SOAK_VARIANT=canvas`), per feature f1…f5

Evidence names: `f<i>-<slug>-{cold,resume,fastcycles,scroll-*,drag,sustained-*}-{logcat,markers,gfxinfo,meminfo}.txt`,
matching `.png` screencaps, `f<i>-<slug>-sustained-NN.txt`.

- [ ] **3 Canvas selection observed:** `f<i>-*-markers.txt` contains
      `Flutter selected :software for :auto {…:reason :engine…}` (flag-off probe refusal,
      `gpu.cljd:178-192`; emitted once per failure-change, `flutter.cljd:471`) for **all five**
      features. Missing marker on any feature = FAIL (that feature did not run the Canvas peer).
- [ ] **4 Cold render correct (human screencap review):** `f<i>-*-cold.png` shows the whole scene,
      not blank/zero/partial. f4 earth-moon MUST show textured earth + moon (CPU-sampled via
      `texture.cljd:23 cpu-texture`) — the load-bearing Canvas-coverage proof from P1.
      Record time-to-first-present from `run.log` launch stamp vs first content screencap /
      startup-logcat timestamps (record, no numeric gate).
- [ ] **5 Slow background/resume:** `f<i>-*-resume.png` shows the live scene again (no stale/blank
      frame); `f<i>-*-resume-logcat.txt` has zero hard markers. Canvas `image-holder` re-decode
      after resume (`canvas.cljd:74 dispose-image!` / `:81 paint-3d!`) is asserted by the
      re-rendered screencap, not by a log line.
- [ ] **6 Fast <700 ms pause/resume ×20:** `f<i>-*-fastcycles-logcat.txt`: zero
      `ANR in datomworld.demo`, zero `BufferQueue has been abandoned` (#151178), zero
      `osup_sync_object_wait` / `nativeSurfaceDestroyed` stall traces (#156488 / #193428 class);
      `f<i>-*-fastcycles.png` live scene.
- [ ] **7 Scroll/drag leg:** f1 `scroll-mid/end` gfxinfo jank + screencaps recorded (ListView
      `dao_gui.cljd:344`; if content fits the viewport, record zero scroll extent — gesture-only,
      not a failure). f2/f4/f5 `drag` screencap shows the camera/scene responded
      (`m/Listener` handlers). f3 drag = **N/A** (no pointer handlers in `solar_system.cljd`).
      Menu scroll = **N/A by construction** (centered `Column`, `main.cljd:24-135`).
      White-flash check (#197775): screencaps mid-scroll show no white flash (Canvas peer uses
      `decodeImageFromPixels`, not `SurfaceTexture` — verify, don't assume).
- [ ] **8 Sustained ≥10 min (f2–f5):** `sustained-NN.txt` series: FPS p50/p95 from gfxinfo
      framestats recorded per class (baseline, no fabricated gate); graphics memory
      (`meminfo` GL/EGL mtrack) shows **no monotonic growth** across samples; battery temperature
      recorded (thermal throttling noted if FPS decays with temperature).
- [ ] **9 Readback/upload spot-check (class mali-gles especially):** across all
      `fastcycles`/`resume` logcats: zero `1.io` `glReadPixels` ANR signatures on the fixed SDK
      (#195927-adjacent surface; the Canvas peer's own transfer is the
      `decodeImageFromPixels` upload, `canvas.cljd:118-127`).
- FAIL anywhere in 3–9 = class run FAIL; file the marker/screencap, do not average it away.

## Row 10 — shipped variant (OPTIONAL, hazard documentation only)

- [ ] `vulkan`: 3D demos show **no** `:software` selection marker (they execute `flutter_gpu`,
      the retired-consumer path) — recorded as expected, not a Canvas result.
- [ ] `mali-gles`: 3D demo screencaps expected to show **#196045 zero-render** with
      `EnableFlutterGPU=true`. Record as **EXPECTED-HAZARD** (retired-consumer; retirement deletes
      it). NOT a Canvas-peer failure and NOT a trigger for the conditional GPU soak (P1 named
      zero retained-GPU features).
- [ ] Any ANR/abandoned-BufferQueue in the shipped variant is still a real defect report against
      the current app, filed separately from the Canvas verdict.

## Verdict line (fill per run)

```
Class: ____  Variant: ____  Serial/model: ____  SDK pin: ____  Date: ____
Rows 0-9: PASS / FAIL (list failing rows + evidence files)
Row 10 (if run): recorded hazards: ____
Overall: PASS / FAIL / EXECUTION-PENDING-HARDWARE
Reviewer (human screencap verdicts): ____
```