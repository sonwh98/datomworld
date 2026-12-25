⚠ SAFE MODE — all customizations disabled (hooks, extensions, skills, MCP servers, QWEN.md). Restart without --safe-mode to resume normal operation.
# Phase 2 Review — Earth/Moon `dao.stream` effects boundary

Read-only inspection of the session/host/batch changes, both mobile drivers, both test suites, and the native relay (`host_shim.c`, `relay_protocol.h`) plus the iOS native surface contract (`dao_ios.c`, `dao_ios_native.h`). No shell tool is available in this session, so I could not run `git diff`; I inspected the touched native files directly and cross-checked the wire layouts against the Jolt readers. Gates were not re-executed (plan mode); I rely on the observed results you supplied.

## 1. Phase 1 findings — all resolved

| Item | Status | Evidence |
|---|---|---|
| **P3-1** close marks `:closed` on failure | **FIXED** | `earth_moon_session.cljc:80` — `:phase (if (= status :closed) :closed :close-failed)`. Asserted in `earth_moon_host_test.jolt:26` for both success/failure; failure case still retains `@target` and `@gpu` (release! throws before reset). |
| **P3-3** same-epoch surface metrics desync | **FIXED** | `earth_moon_session.cljc:97` — surface fact now gated `(> epoch (:epoch state))`, so equal-epoch metrics updates are rejected. Covered by `mobile-suspend-and-resume` (`session_test.cljc:147`, first block asserts metrics stay at the open extent after an epoch-0 surface fact). |
| **P3-4** purity regex blind to `mac?` | **FIXED** | `session_test.cljc:144` — pattern now `(?:windows|linux|mac|android|ios)\?|macos|windows|linux|android|os\.name|System/get`. Catches `mac?`; current source has no match (the `earth-moon-mac` require is not `mac?`/`macos`). |
| **P3-6** missing edge tests | **FIXED** | `mobile-suspend-and-resume` (`:147`) exercises unavailable-blocks-render, retired late completion, `:failed` render reply dropping pending without advancing counts, and stop-blocks-render. `capture-requires-a-current-offscreen-submission` (`:179`) exercises nil/wrong/stale `render-id` and epoch-bump clearing `last-offscreen`. |
| **P3-7** offscreen native configure | **FIXED** | `earth_moon_host.jolt:38` — offscreen branch now `(batch/put-depth! ctx extent)` + metrics update, no `configure!`; window branch unchanged. Headless `readback=PASS` / orbit `camera=PASS distinct=PASS` confirm. |

## 2. Mobile boundary purity — CLEAN

Both drivers keep ALL platform logic in the interpreter and drive the portable session only through the boundary:
- **Android** (`earth_moon_android.jolt`): FFI (`relay-facts`/`relay-input`, libc `open/pread/close`), surface-descriptor packing, and pointer-record decoding live in the driver. Session transitions go through `host/exchange!` (open/render/close), `host/load-assets!`, `host/publish!` (stop/input/tick), and `host/surface!`. No platform branch leaks into `session.cljc`.
- **iOS** (`earth_moon_ios.jolt`): UIKit FFI, descriptor packing, pointer-fact decode, gesture/camera evidence (`c-note-*`) and `--warm-only` live in the driver. Same boundary calls; `detach!`/`attach!` wrap `host/release!`/`host/open-gpu!`. `note-gestures!` only re-reads the dispatch stream (cursor path `[:input :runtime :cursors :dispatch]` verified valid against `earth_moon_input.cljc:456-482`), so evidence logging cannot fault the loop.

## 3. Mobile lifecycle hazards — handled

- **Detach/reattach + GPU recreation (iOS):** `ios.jolt:231-235` — on loss or replacement, publishes an unavailable surface fact then `detach!` (GPU close, window retained by UIKit); on return `attach!` calls `open-gpu!`, which resets `batch-state` to `{:next-req 1}` so the next render re-uploads textures/depth/program. GPU resources are genuinely recreated.
- **Equal-size surface replacement (epoch bump):** iOS native bumps `epoch` on every `set_surface`/`clear_surface` (`dao_ios.c:86,98`); `replaced?` (`ios.jolt:230`) forces the detach+recreate path even when `available?` stays true. Android tracks `window_epoch` (bumped on adoption, `host_shim.c:236`); `replaced?` (`android.jolt:157`) dissocs `batch-state :metrics` (`:160`) and passes `replaced?` to `host/surface!` (`:161`), forcing an epoch bump + in-place reconfigure (the relay owns the native ANativeWindow detach/reattach).
- **Stale/retired completions:** session `consume` epoch gate (`session.cljc:75-95`) drops replies whose epoch ≠ current; both drivers read `(:epoch @session)` *after* `surface!` when stamping input/tick facts, so facts land on the live epoch.
- **Close-failure retention:** `release!` closes the GPU device first and throws before destroy/reset on failure (`host.jolt:24-31`); `interpret!` close runs `close-input!` before `release!`. Verified by host test.
- **Warmup/evidence:** iOS `--warm-only` loads the require closure and `c-finish 0`; `c-note-presented/tick/camera/gesture` and the frame/ready logs are intact.

**Native relay wire contract verified:** facts record is 8×u32 (`relay_protocol.h:90-95`); Jolt reads width@8, height@12, dpi@16, surface@20, attached@24, **window_epoch@28** (`android.jolt:64-69`) — exact match. Input record 32 bytes (phase@0, id@4, x@8, y@12, pressure@16, time_us@20) matches `pointer-packets!` and `RELAY_PHASE_*`. iOS `surface_get` writes 5×u64 (40 bytes); the driver reads low halves at 0/8/12/16/24/32 on little-endian arm64 — correct, view kept as exact `[lo hi]`.

## 4. New findings (all P3, non-blocking)

**P3-A — iOS recreates the entire GPU device on any surface epoch bump.** `ios.jolt:231-235`. Because the native epoch bumps on every `set_surface` (including an equal-size foreground re-set such as a layout pass), `replaced?` forces a full `detach!`+`attach!` (device close/reopen, program reinstall, texture re-upload) where Android merely reconfigures in place. Correct and safe, but heavier than necessary on UIKit. *Minimal fix (optional):* when the view pointer is unchanged and only metrics/epoch moved, reconfigure in place (dissoc `batch-state :metrics`) instead of recreating the device.

**P3-B — Mobile asset readers don't classify `:not-regular`.** `android.jolt` `read-rgba!` / `ios.jolt` `read-file-bytes`. A directory at the staged asset path opens successfully, then `pread`/`read` fails → throw → fault, rather than the procedural fallback. Same class as Phase 1 P3-2 (accepted), pre-existing, and only reachable under abnormal deployment (assets are regular files staged by the build). Normal missing-file → `:absent` → procedural works. *Minimal fix (optional):* stat regularity and return `:not-regular` to match `dao.posix.file`.

**P3-C — Purity regex is now over-broad.** `session_test.cljc:144` matches bare `windows|linux|android|macos` case-insensitively anywhere, so a future comment mentioning a platform name would fail the guard. Acceptable as a strict purity gate (passes today); noted only so a later docstring edit isn't surprising.

## 5. P0/P1/P2 / regressions

**None found.** The `>=`→`>` surface gate does not regress desktop (`earth_moon_desktop.jolt:42-46` only publishes on a metrics-driven epoch increment) or headless (no surface facts). The `:close-failed` phase blocks further requests except close, and `exchange!` closes both streams after any close op, so there is no reuse hazard. Offscreen depth/output revision handling in `batch.jolt` is consistent with the window path.

## Caveats
- APK/iOS app builds and on-device execution remain untested on this host (per your note); the mobile lifecycle is verified here by static trace + the portable `mobile-suspend-and-resume` test + the arm64 `-fsyntax-only` relay check, not by device runs. Those device gates still need to pass per the design acceptance table before final sign-off.
- I could not run `git diff` (no shell tool); native review was done by reading `host_shim.c`/`relay_protocol.h`/`dao_ios.c` directly.

## Verdict

**APPROVED** — P3-1, P3-3, P3-4, P3-6, P3-7 are **CONFIRMED-FIXED**; the mobile migration keeps platform logic in the interpreter and correctly handles detach/reattach, equal-size epoch bumps, retired completions, GPU recreation, warmup/evidence, and close-failure retention. No P0/P1/P2 defects or regressions. The three P3 observations above are optional polish, not blockers.
