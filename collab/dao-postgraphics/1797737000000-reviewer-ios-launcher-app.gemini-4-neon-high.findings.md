Completed-GMT: 2026-12-21 20:36:57 GMT
Completed-Local: 2026-12-22 03:36:57 +0700 (Indochina Time)
Coding-Agent: agy
Model: Gemini Neon (High) (independent cross-family reviewer; GLM-5.4 author)

# Cross-family review — iOS launcher app (`origin/feat/ios-launcher-app` @ `faca0ad19`)

- **Delivered range**: `803b63aed..faca0ad19` (`250896d6e` M1 + `faca0ad19` M2; 64 files, +4236, all `A` / added)
- **Reviewed sources**: full diff against `origin/master`, all Swift/C/Obj-C/Jolt/test/tooling files, all committed evidence logs and screenshots, master shared-core contracts (`surface.rs`, `legacy.rs`, `exports-legacy.darwin`, `wgpu.jolt`, `earth_moon_input.cljc`, `earth_moon_scene.cljc`), and read-only cross-check of the author's untracked worktree build artifacts (`/Users/sto/workspace/datomworld-ios-app/build/ios-app/`).

## Verdict: READY — no P0/P1. Five P2 items (four small code/script defects + missing committed `xcodebuild` test logs in the evidence dir) recommended for cleanup; three P3 polish items optional.

---

## Binding law checklist (6/6 COMPLIANT)

| # | Law | Status | Verification |
|---|---|---|---|
| 1 | **Two-column law** (Swift = host effects only; WGPU = all rendering) | **PASS** | Line-by-line audit + `git grep` across `ios/App`, `ios/Shared`, `ios/Native`: zero `SwiftUI`, `SpriteKit`, `import Metal`, `MTL*`, `CGContext`, `UIGraphics`, `draw(_:)`, CPU blits, or readbacks (`jolt_wgpu_test_readback` is only registered in `dao_chez.c`/`jolt_wgpu_abi.h`, never called). `RenderView.layerClass` is `CAMetalLayer.self` (`framebufferOnly = true`, `isOpaque = true`). Only Swift math is `location * scale` and `clamp(force / maximumForce, 0, 1)` in `PointerFact.swift`. Transient `bootLabel` (`UILabel`) is plain-text app chrome hidden once `presented > 0 || exit_code >= 0` (visually confirmed in `m1-rebased-803b63aed/02-launch-boot.png` vs `03-live-first-frames.png`). |
| 2 | **`dao.gui.event` gesture routing** | **PASS** | Zero `UIGestureRecognizer`s anywhere in `ios/`. `RenderView` forwards raw `UITouch` events (including coalesced `.move` samples) as `dao_ios_pointer_fact` packets into the C FIFO ring buffer. `demo/earth_moon_ios.jolt` pops them into `:input/pointer` maps (`:type :touch`) and feeds `(-> % (em-input/admit fact) em-input/pump!)`. `ready-gui` consumes master's `em-input/initial` with one argument (`{:drag-action :orbit}`) and passes `:camera/orbit` to `scene/frame-from-seconds`. Both `live-render.log` and `m2-orbit/status.log` match master's exact equations (`pi` rad/width, right decreases yaw, up decreases pitch, `+/- 1.2` pitch clamp, `1.134375x` animation rate throughout). *(See P2-2 for a queue-cap edge bug at >512 facts/tick.)* |
| 3 | **Architecture (archive-link)** | **PASS** | Correctly chosen and justified (iOS cannot spawn child processes; `JOLT_AOT_ASYNC=0` keeps compilation in-process; zero `fork`/`posix_spawn`/`Process` remnants). No duplication of Chez/Jolt/`jolt-wgpu`: `toolchain.sh` builds upstream libffi 3.4.7 + Chez 10.4.1 `tpb64l` (`--os=tarm64ios`) + repo's `native/jolt-wgpu` (`--crate-type staticlib --features legacy-abi,test-readback`, ABI-audited against `exports-legacy.darwin + jolt_wgpu_test_readback`), and `stage.sh` checks `jolt-toolchain.edn`'s pinned SHA. All 23 signatures in `ios/Native/jolt_wgpu_abi.h` match `native/jolt-wgpu/src/legacy.rs` 1:1 and are registered via `Sforeign_symbol` in `Sbuild_heap("scheme", dao_ios_register_symbols)`. `JOLT_WGPU_LIBRARY = dao_ios_executable_path()` is legitimate: `wgpu.jolt` unconditionally calls `(ffi/load-library library)` at load time, and `dlopen` of the running executable succeeds with zero `wgpu.jolt` changes while static registration resolves the symbols. Binary audit of built `DatomWorld.app/DatomWorld`: `23` `jolt_wgpu_*` exports, `37` `dao_ios_*` exports, `platform IOSSIMULATOR`, `minos 15.0`, `sdk 27.2`, `35` bundled AOT `.so` artifacts (`52M` bundle). |
| 4 | **Main-thread shape** | **PASS** | Confirmed `native/jolt-wgpu/src/surface.rs:363-388` requires `main_thread()?` on `#[cfg(target_os = "ios")]` before `objc_retain` + `create_surface_unsafe(UiKit)`. `SceneDelegate` dispatches `HostBoundary.run` on `DispatchQueue.main.async`; between frames (and during surface waits / background / submit retries), `demo/earth_moon_ios.jolt` calls `c-pump` (`dao_ios_pump`, `ios/Native/dao_ios_runtime.m:34-44`) with an 8 ms floor (`pump-floor-ms`), running `[[NSRunLoop mainRunLoop] runMode:NSDefaultRunLoopMode beforeDate:limit]` so UIKit delivers touches, lifecycle events, and status timers. |
| 5 | **Gates honesty** | **PASS (with P2-4 & P2-5)** | Cold launch latency (~170 s to 30–40 frames; 151–274 s hosted variance; ~187 s `LiveRenderTests` wall time) is stated plainly in the headline, status table, numbers, known limitations, and commit message. Machine-type line `EARTH_MOON_IOS_MACHINE tpb64l #t` is present in both `m1-base-f44ee7fbb/launch.log:6` and `m1-rebased-803b63aed/launch.log:6`. Cross-checking the untracked worktree logs (`/Users/sto/workspace/datomworld-ios-app/build/ios-app/{test-run-1..7*.out,xcodebuild-test.log,xcodebuild-build.log}`) confirms every claimed run, the exact failure history (Runs 1–4 + 5u), and the final `12/0` unit (`test-run-7u.out`, `xcodebuild-test.log`) + `1/0` UI (`test-run-6ui.out`) green results with zero weakened assertions. Every `m2-orbit/*.png` file size matches `status.log` byte-for-byte, and visual inspection of M1 (`02`, `03`) and M2 (`01`, `02`, `04`, `05`, `07`, `08`, `10`) confirms live WGPU rendering of Earth/Moon/rings, yaw rotation into the night side, lower pitch clamp held while Moon orbits, and upper pitch clamp over the pole. *(Gaps: `xcodebuild` logs were not committed to the evidence dir — P2-5; `probe-headless.log` predates the final broken `probe.clj` — P2-4.)* |
| 6 | **Shared-core purity** | **PASS** | `git diff --name-status origin/master...origin/feat/ios-launcher-app` lists 64 added (`A`) files and 0 modified files. Zero edits to `src/cljc`, `src/jolt`, `src/clj`, or `native/jolt-wgpu`. |

---

## Severity-ranked findings

### P0 — None
*(No law violations, no shared-core drift, no forbidden rendering/gesture paths, no fabricated evidence.)*

### P1 — None
*(M1 and M2 work end-to-end on the simulator and pass all 13 tests on the final base.)*

### P2 — Defects & evidence gaps (recommended to fix before follow-up / device work)

- **P2-1 | `ios/App/RenderView.swift:16` — Stored property initializer passes unbound method `RenderView.self` instead of instance `self` as `accessibilityContainer` (4 compiler warnings)**
  - `let statusElement = UIAccessibilityElement(accessibilityContainer: self as Any)` is evaluated before `self` is initialized, so Swift resolves `self` to the unbound `NSObject.self()` method (`xcodebuild-build.log` emits `warning: 'self' refers to the method 'RenderView.self', which may be unexpected` 4×).
  - Because `UIAccessibilityElement.accessibilityContainer` is `weak`, the temporary boxed closure is immediately deallocated, leaving `accessibilityContainer == nil`. `LauncherUITests` only discovers the element because `init(frame:)` assigns `accessibilityElements = [statusElement]` on line 36.
  - **Fix**: Make `statusElement` a `private(set) lazy var` or initialize it inside `init(frame:)` after `super.init(frame: frame)`.

- **P2-2 | `demo/earth_moon_ios.jolt:174-178` — `drain-pointer-facts!` pops and silently drops the 513th queued pointer fact**
  - In `drain-pointer-facts!`:
    ```clojure
    (loop [n 0]
      (when-let [fact (pop-fact p)]
        (when (< n max-facts-per-tick)
          (swap! gui #(-> % (em-input/admit fact) em-input/pump!))
          (recur (inc n)))))
    ```
  - When `n == 512` (`max-facts-per-tick`), `(pop-fact p)` pops the 513th fact from the C ring buffer *before* checking `(< n max-facts-per-tick)`, then silently discards it without admitting it to `em-input` and without incrementing `g_dropped`. Under a slow frame (~265–320 ms, or a multi-second first frame) with high-rate coalesced touch samples, dropping an `:up` or `:cancel` packet would strand an active contact in `em-input`.
  - **Fix**: Guard the pop: `(when (< n max-facts-per-tick) (when-let [fact (pop-fact p)] ...))`.

- **P2-3 | `demo/earth_moon_ios.jolt:349` — 4-argument `ex-info` arity bug on missing-presentation-fact error path**
  - Line 349 reads `(throw (ex-info "Missing presentation fact" {:events events} :req req))` (4 arguments; misplaced `}`), whereas siblings `demo/earth_moon_mac.jolt:157` and `demo/earth_moon_android.jolt:227` write `(throw (ex-info "Missing presentation fact" {:events events :req req}))`.
  - If WGPU ever fails to emit `:wgpu/frame-presented` for `req`, `ex-info` fails with an arity error instead of surfacing `{:events events :req req}`.
  - **Fix**: Move `}` to enclose `:req req`.

- **P2-4 | `tools/earth-moon-ios-app/probe.clj:13-18` & `probe-headless.log` — Unrun edit calls `scheme/eval-string` before requiring `jolt.scheme`, and committed `probe-headless.log` is stale**
  - `probe.clj:13` evaluates `(def runtime-up-ms (scheme/eval-string "(real-time)"))` before line 18 executes `(require ... '[jolt.scheme :as scheme])` (`scheme` is not pre-aliased in Jolt).
  - The committed `probe-headless.log` prints `PROBE_MACHINE #object[:object 0x39335777]` and omits `PROBE_RUNTIME_UP_MS` and `PROBE_REQUIRES_MS`, showing it came from an earlier version of `probe.clj` prior to adding `scheme-text` and timing lines. (Note: `tpb64l #t` is properly proven in both `m1-base-f44ee7fbb/launch.log` and `m1-rebased-803b63aed/launch.log`, so Law #5's `tpb64l` gate is still met by the app logs.)
  - **Fix**: Move `(require '[jolt.scheme :as scheme])` above line 13 (before requiring `dao.postgraphics.*` if measuring pure runtime boot), re-run `probe.sh`, and refresh `probe-headless.log`.

- **P2-5 | Committed evidence directory omits `xcodebuild` test/build logs**
  - `collab/dao-postgraphics/1797729000000-engineer-ios-launcher-app-evidence/` does not contain `xcodebuild-test.log` or `test-run-*.out` backing the `13 tests, 0 failures` claim (and there is no single combined 13/0 log on `803b63aed`, which the author honestly disclosed).
  - Read-only inspection of `/Users/sto/workspace/datomworld-ios-app/build/ios-app/` independently verified `test-run-1..4.out`, `test-run-5u.out`, `test-run-6u.out`, `test-run-6ui.out`, `test-run-7u.out`, `xcodebuild-test.log`, and `xcodebuild-build.log`, matching every number in the author's findings.
  - **Fix**: Have `build.sh`'s `export_evidence` also save the `xcodebuild` test summary lines into `$DAO_EVIDENCE_DIR` (or commit the trimmed `test-run-6ui`/`test-run-7u` summaries) so the branch remains self-verifiable once the worktree `build/` directory is cleaned.

### P3 — Optional polish & hardening

- **P3-1 | `ios/Native/dao_ios.c:79-102` — Redundant surface epoch bumps & post-unlock log reads**
  - `dao_ios_set_surface` unconditionally increments `g_surface.epoch++` even when `(view, width, height, scale)` are identical. Because `viewDidLayoutSubviews`, `sceneDidBecomeActive`, and `sceneWillEnterForeground` all call `handOffSurface()`, startup triggers a redundant detach/reattach right after frame 0 (observed in both `launch.log` files: `epoch=2 -> frames=0 -> epoch=3 -> SURFACE UIKit`). Skipping the epoch bump when `g_surface.state == 1` and all parameters match avoids unnecessary Metal swapchain teardown. Also copy `g_surface.{state,scale,epoch}` into locals before `os_unfair_lock_unlock(&g_lock)` prior to `fprintf`.
- **P3-2 | `ios/Native/dao_chez.c:103-106` — Bundled AOT cache is not refreshed on reinstall**
  - `copyfile(bundled_cache, cache, ...)` only runs when `$HOME/Library/Caches/dao-jolt-aot` does not exist. Reinstalling a build with a new Jolt cache generation (e.g., `JOLT_TRACE=1` → `0` or source changes) leaves the old directory in place and forces an in-process recompile (~5.5 min) instead of copying the bundle's fresh generation subdir. Copy missing generation subdirs individually.
- **P3-3 | Minor tooling/build nits**
  - `tools/earth-moon-ios-app/run.sh:16,42-43`: documents `[--keep-running]` in Usage without parsing it, and leaves `$LAUNCH_PID` (`xcrun simctl launch --console-pty`) and the app running on exit; line 30 greps `$SIM` in `simctl list runtimes` (empty `runtime=`, already disclosed).
  - `tools/earth-moon-ios-app/build.sh:94`: under `set -euo pipefail`, `grep -E "\*\* (BUILD|TEST) .* \*\*" ... | tail -2` aborts before `export_evidence` (line 108) if `xcodebuild` fails before printing a `** ... **` line.
  - `ios/Resources/Assets.xcassets/AppIcon.appiconset`: missing 1024×1024 icon triggers an Xcode asset warning (harmless for simulator-only scope).
  - `ios/App/SceneDelegate.swift:21`: stray `\r` (CRLF) on a comment line.

---

## Summary

The branch is clean, disciplined, and remarkably honest: zero shared-core changes, strict adherence to the two-column host-boundary law, genuine archive-linked Chez `tpb64l` + Jolt + WGPU rendering on the iOS 26.2 simulator, real `dao.gui.event` pan-to-orbit routing through master's `{:drag-action :orbit}` opt-in, and complete transparency on the ~170 s cold-launch bottleneck, 3.8 fps frame pacing, multi-run test history, and simulator-only scope. **Verdict: READY** (fix P2-1..P2-5 in a small follow-up pass or prior to the dev-boot / physical-device round).
