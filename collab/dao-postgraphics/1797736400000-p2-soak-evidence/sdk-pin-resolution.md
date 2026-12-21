# P2.0 SDK-pin resolution — does the repo pin contain #195927?

Round: `1797736400000-engineer-p2-canvas-soak` (qwen seat, no-shell session).
All web facts below were fetched live on **2026-12-22** via `web_fetch` (URLs in §Sources).
Nothing was installed, bumped, or executed on a device in this round.

**VERDICT: the repo pin Flutter 3.47.8 does NOT satisfy "≥ the #195927 Nov-2026 readback-ANR
fix". Neither does any 3.50.x stable. The first released SDK verified to contain the fix is
beta 3.52.0-0.2.pre (2026-12-19).** The brief's premise ("confirm the pin … satisfies") and the
tracker's 07:15 parenthetical ("Flutter 3.47.8 pin ≥ #195927") are therefore **false as written**;
the packet P2.0 remedy ("bump to ≥3.50.x") is **insufficient**. Details and corrections below.

## 1. Requirement

Architect disposition Block 1 (`1797725200000-architect-three-return-disposition.qwen4-max.findings.md:11`)
and packet P2.0: pin the exact Flutter SDK **≥ the #195927 Nov-2026 readback-ANR fix**
(the `ui.Image.toByteData` / `1.io` `glReadPixels` Mali ANR cluster, issue #193428).

## 2. Repo pin (static, this worktree)

- `mise.toml:44` — `flutter = { version = "3.47.8", … }` with **beta-channel** archive URL
  templates and `version_list_url = …/releases_macos.json`.
- The manifest mise resolves against lists **3.47.8 on channel `stable`**, release_date
  **2026-10-23** (arm64: `2026-10-23T18:40:08Z`), framework hash
  `737ba8f885dc774b53b442759999a312c9461e4e`, Dart **3.13.7**, archive
  `stable/macos/flutter_macos_arm64_3.47.8-stable.zip`.
  (Observation, not a blocker: the mise URL templates point at `releases/beta/…-beta` paths for
  this stable-listed version; P1's build nonetheless ran on 3.47.8 —
  `1797735000000-flutter-consumer-evidence/device-facts.txt`, `build-apk.log`.)
- 3.47.8 (Oct 23) predates the fix merge (Nov 10) ⇒ cannot contain it.

## 3. Issue #193428 — affected range and closure

- Opened **2026-09-28**; regression introduced **between 3.44.9 → 3.47.2** by PR **#186405**
  (`kMinimumAndroidApiLevelForMediaTekVulkan` 31 → 32, gated on `ro.vendor.build.version.sdk`),
  pushing MediaTek/Mali vendor-SDK ≤31 devices onto Impeller OpenGLES.
- On GLES, `Image.toByteData(rawRgba)` readback runs `glReadPixels` on `1.io` while
  `Picture.toImage()` renders on `1.raster`; Mali driver deadlocks process-wide
  (`osup_sync_object_wait`, `libGLES_mali.so` mutex) → raster never services
  `Shell::OnPlatformViewDestroyed` → main thread blocks in `FlutterJNI.nativeSurfaceDestroyed` → ANR.
  ~85× `osup_sync_object_wait` and ~60× `nativeSurfaceDestroyed` ANR spikes vs 3.44.9.
- Affected versions evidenced on the issue: **3.47.2** (ANR dumps, engine `a804b261645e…`),
  **3.47.3** (crash report, engine `06a2e2a1`), reporter toolchain **3.47.5 stable**
  (framework `6a19cca564`, Dart 3.13.4); engine check "unchanged in 3.47.5".
  ⇒ the pinned 3.47.8 sits inside the affected 3.47 line.
- **Closed as completed 2026-11-10** by b-luk ("Fixed by #195927"); locked resolved 2026-12-07.
  Repro device: Firebase Test Lab `austin` = moto g 5G (2022), MT6833 / Mali-G57, API 33 but
  **vendor SDK 31** — the class-(b) representative for the soak.

## 4. PR #195927 — where the fix actually landed

- Title: **"Read back images on the raster thread on OpenGLES"** (b-luk). Opened 2026-11-03,
  **merged to `master` 2026-11-10** via merge queue, commit
  **`031636eb697a7b8bdbc75e7eca61439ffb254a0f`**.
- **Milestone: none. No `cp:` cherry-pick labels** (labels: CICD, `e: impeller`, engine).
- **2026-12-02, b-luk (verbatim):** "I've discussed this with the team and considering the risk
  vs impact of this change, we don't think this meets the bar for a cherry-pick. You could stay
  on 3.47 where the issue is not present, or try on the beta channel 3.52 once it's released."
  ⇒ **no cherry-pick into any release branch**; first intended release carrier = **beta 3.52**.
- Contradiction recorded, not silently resolved: the same comment's "stay on 3.47 where the
  issue is not present" conflicts with #193428's own 3.47.2/3.47.3/3.47.5 ANR evidence (§3).
  This resolution weights the repro dumps and the closed-issue attribution; the author comment
  is **not** used to clear 3.47.8.

## 5. Ancestry checks (GitHub compare API, fetched 2026-12-22)

| base (fix merge) | head (release commit) | status | ahead_by | behind_by | merge_base == base? | contains fix? |
|---|---|---|---|---|---|---|
| `031636eb…` | `b351702df555f55bce10eee760f8384477644750` = **3.52.0-0.2.pre** (manifest `current_release.beta`) | `ahead` | 678 | **0** | yes | **YES** |
| `031636eb…` | `493b58a7f990b9f69491a0116208c713946ece77` = **3.50.3** (manifest `current_release.stable`) | `diverged` | 62 | 504 | no (`0e4dea427d51…`) | **NO** |

3.50.3 is the newest 3.50.x; with the explicit cherry-pick decline (§4), **no 3.50.x release
contains #195927**. `3.52.0-0.1.pre` (2026-12-12, hash `4c0747575830…`) is the same beta line but
its ancestry was **not** individually checked — do not claim it as a verified container.

## 6. Manifest release facts (releases_macos.json, fetched 2026-12-22)

- **beta 3.52.0-0.2.pre** — release_date **2026-12-19**, Dart **3.15.0 (build 3.15.0-235.1.beta)**,
  arm64 archive `beta/macos/flutter_macos_arm64_3.52.0-0.2.pre-beta.zip`,
  sha256 `8427e2ff5d1ea169783c107bf618d3569556fafec8177a7449d95ea72134929e`.
  This is the manifest's current beta ⇒ mise's existing beta URL templates fit it unchanged.
- stable 3.50.3 — 2026-12-10, Dart 3.14.3 (no fix, §5).
- stable 3.47.8 — 2026-10-23, Dart 3.13.7 (no fix, §2/§3).

## 7. Corrections to the round's inputs

1. **Brief** (`1797736400000…prompt.md:13`): "confirm the repo's Flutter pin (3.47.8 via mise)
   satisfies the ≥ #195927 … fix" — **cannot be confirmed; it is false** (§2–§5).
2. **Tracker** (`1797364200000-orchestrator-p2-gate-tracker.md:186`, 07:15 +07 row): the
   parenthetical "(Flutter 3.47.8 pin ≥ #195927 …)" is orchestrator framing, **not** owner
   verbatim (the owner's words were "I sign P1."), and it contradicts the signed packet's own
   P2.0. The packet signature field "SDK pin bumped to (exact ≥#195927 release)" is **blank**.
3. **Packet P2.0** remedy "bump … (≥ 3.50.x)" — **insufficient**: 3.50.x lacks the fix (§5).
   The packet's own honesty boundary mandated exactly this check ("Do not fabricate the
   containing release number"); this document is that check, executed.

## 8. Resolution options (owner decision; engineer recommends A)

- **A (recommended):** bump `mise.toml` flutter pin to **3.52.0-0.2.pre**, re-run the CLJD
  compile gate on Dart 3.15 (unverified — no shell in this session), fill the packet's
  "SDK pin bumped to" signature field, then run `tools/p2-soak/soak-canvas-peer.sh` per class.
- **B:** owner accepts the readback-ANR risk **in writing** (packet P2.0 alternative). Note the
  surviving Canvas peer's pixel transfer is the `decodeImageFromPixels` **upload**
  (`canvas.cljd:118-127`), not `toByteData` readback; residual exposure is compositor-adjacent.
  The disposition nonetheless demands the fixed SDK unconditionally, so B is a risk acceptance,
  not a technical satisfaction of P2.0.
- **C:** wait for a **stable** release carrying #195927 (3.52 stable; date unknown as of
  2026-12-22). Blocks P2 indefinitely.

## Sources

- https://github.com/flutter/flutter/pull/195927
- https://github.com/flutter/flutter/issues/193428
- https://storage.googleapis.com/flutter_infra_release/releases/releases_macos.json
- https://api.github.com/repos/flutter/flutter/compare/031636eb697a7b8bdbc75e7eca61439ffb254a0f...b351702df555f55bce10eee760f8384477644750
- https://api.github.com/repos/flutter/flutter/compare/031636eb697a7b8bdbc75e7eca61439ffb254a0f...493b58a7f990b9f69491a0116208c713946ece77