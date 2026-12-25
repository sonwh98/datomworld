⚠ SAFE MODE — all customizations disabled (hooks, extensions, skills, MCP servers, QWEN.md). Restart without --safe-mode to resume normal operation.
I've completed a thorough read-only review of all changed/added files, the design reference, the reused seams (`earth_moon_batch.jolt`, `earth_moon_mac.cljc`, `earth_moon_input.cljc`, `earth_moon_scene.cljc`, `dao.posix.file`, `window_resize.cljc`), the platform wiring (`bb.edn`, `run.sh`, `jolt_win_demo.clj`), and both test suites. I could not execute gates (plan mode, no shell tool), so this is a static review cross-checked against the observed verification results you supplied.

# Review: Earth/Moon `dao.stream` effects boundary — Phase 1

## Verdict

The boundary is implemented correctly. The core invariants the task asks about — pure portable session, request/epoch correlation, retired-epoch late-completion rejection, skipped-present never advancing geometry, close rejecting in-flight work, GPU-close-before-window-destroy with retention on failure, complete-set asset fallback, and platform isolation — are all present and genuinely exercised by the tests. **No P0/P1/P2 defects found.** Findings below are P3 (minor/semantic/test-coverage).

## Per-area assessment

**1. Host-boundary leakage — CLEAN.**
`earth_moon_session.cljc` requires only `dao.host.bytes`, `dao.stream`, `earth-moon-input`, `earth-moon-mac`, `earth-moon-scene`. No FFI/file/platform imports, no OS branches, no direct host callbacks. Its transitive requires are portable: the `js/`/`dart:math` hits in `input`/`scene` are reader-conditional math shims, not OS dispatch; `mac.cljc`'s `step!` (terminal host path) is never invoked by the session — only the pure `pixel-oracle`/`hemisphere-samples`. Platform selection lives entirely in the four `demo/earth_moon_*.jolt` composition roots and `earth_moon_host.jolt`/`earth_moon_desktop.jolt`. `drain!` calling `input/pump!`/`open-runtime!` is the sanctioned portable `dao.gui.event`/`dao.stream` seam, not a host callback.

**2. Lifecycle/epoch/close — CORRECT.**
- `request` stamps `:epoch`/`:id` and stores the request in `:pending`; close clears pending into `:rejected` then re-adds only the close request (`session.cljc:55-72`), so late render replies find no pending entry and are dropped (`consume`, `:64-95`). Verified by `close-rejects-in-flight`.
- Retired-epoch late completions: reply epoch must equal both request and current state epoch to apply; otherwise the pending entry is dissoc'd without advancing `:last-presented`/counts (`:75-93`). Verified by `resize-and-retired-epoch`.
- `:skipped` only increments `:skipped-count`; `:presented` alone advances `:last-presented` and `input/presented` geometry (`:83-89`).
- `release!` closes the GPU device first and throws before `destroy!` on failure, retaining the window (`host.jolt:24-31`); `interpret!` close runs `close-input!` before `release!` (`host.jolt:84-88`). Verified by `close-order-and-retention` for both success and failure.

**3. Assets/fallback — CORRECT.** `textures` enforces exact RGBA byte length, throws on invalid/failed, and returns `{}` (procedural) unless the full earth+moon set is present (`session.cljc:11-23`). Windows uses the Scheme bytevector reader (`earth_moon_scheme_assets.jolt`), mac/linux use `dao.posix.file`; headless uses Scheme. Isolation is right.

**4. Cross-platform wiring — CORRECT.** `bb.edn demo:earth-moon-win` → `jolt_win_demo.clj demo/earth_moon_windows.jolt`; `run.sh` windowed → `earth_moon_linux.jolt`, headless → `earth_moon_headless.jolt`, markers preserved. Android/iOS require the shared `earth-moon-mac` **.cljc** and `earth-moon-batch` (both unchanged), not the thinned `demo/earth_moon_mac.jolt`, so the extraction doesn't break them; `x11_fixture.jolt` is independent.

**5. Test quality — GOOD, with gaps** (see P3-6).

## Findings (all P3)

**P3-1 — Close reply marks `:closed` even on `:failed` status.**
`src/cljc/datomworld/demo/earth_moon_session.cljc:80` — `:earth-moon/close (assoc state :phase :closed)` ignores `status`.
Scenario: GPU close fails → `release!` throws with GPU+window still live; `exchange!` publishes a `:failed` close reply, the session transitions to `:closed`, streams are closed, and the exception propagates. In the current desktop entrypoints the process exits, so this is benign and the host test codifies it. But the session state claims closed while native resources leak; if this host is later reused by a longer-lived interpreter (mobile, Phase 3), a caught close failure would leave an unrecoverable leaked window/device.
Minimal fix: branch on status — `(assoc state :phase (if (= :ready-or-closed status) :closed :close-failed))` (or retain `:closing` on failure) and update the host test's failure-case assertion accordingly.

**P3-2 — Windows Scheme reader never classifies `:not-regular`.**
`src/jolt/datomworld/demo/earth_moon_scheme_assets.jolt:16-22` vs `src/jolt/dao/posix/file.jolt:568` and `host.jolt:71-74`.
Scenario: a directory (or fifo) at `build/assets/earth_1024.rgba`. POSIX `read-all` → `:not-regular` → `{:status :failed}` → `textures` throws "RGBA asset read failed". Scheme `file-exists?` is true for a directory; `open-file-input-port`/`get-bytevector-all` either throws (→ generic `:failed`) or yields a 0-length bytevector (→ "Invalid RGBA asset size"). Both platforms fail, and the normal missing-file case aligns (`:absent` → procedural), so this is a message/failure-point divergence, not a pass/fail regression. Pre-existing in the old Scheme reader.
Minimal fix (optional): stat regularity in `read-all` and return `:not-regular` to match POSIX semantics.

**P3-3 — Same-epoch surface metrics update can desync hit geometry from the presented frame.**
`src/cljc/datomworld/demo/earth_moon_session.cljc:97-100` accepts a surface fact with `epoch == state epoch` but new `metrics`, and `:86` publishes `input/presented` using `(:metrics state)`.
Scenario: a host emits a same-epoch metrics change between a render request and its `:presented` reply; geometry would be published at metrics the presented frame wasn't rendered at. Not reachable today — `desktop/observe!` (`earth_moon_desktop.jolt:42-46`) always bumps epoch on any metrics change, and headless emits no surface facts. Defensive only.
Minimal fix: in the surface branch, only update `metrics` when `epoch > state epoch`, or carry the request's metrics into the `:presented` geometry update.

**P3-4 — Purity guard regex is blind to `mac?` and transitive requires.**
`test/datomworld/demo/earth_moon_session_test.cljc:144` — pattern `windows|linux|macos|android|ios\?|os\.name|System/get` matches `macos` but not a `mac?` OS branch, and scans only `session.cljc` text.
Scenario: a future `(mac? ...)` dispatch in the session would pass the guard. No such branch exists now.
Minimal fix: add `mac\?` (and optionally `linux\?|windows\?|android\?`) to the alternation.

**P3-5 — Generic Windows launcher `--headless` DLL-skip doesn't match the Earth/Moon desktop driver.**
`src/dev/jolt_win_demo.clj:40,49` skips the `jolt_win32.dll` requirement when `--headless` is present, but `earth_moon_desktop.jolt:92 main!` has no headless mode (always opens `:window`).
Scenario: `bb demo:earth-moon-win --headless` passes the launcher preflight, then `sdl/open!` fails late without the DLL (or opens a window unexpectedly). `--headless` isn't a documented flag for `demo:earth-moon-win` (offscreen capture is the separate `tools/earth-moon-windows/run.ps1` route), so this is unsupported-input ergonomics, not a regression. The same launcher correctly serves `postgraphics-input-win`, which does implement `--headless`.
Minimal fix: either reject `--headless` for the earth-moon script in the launcher, or have `main!` fail fast on unknown flags.

**P3-6 — Test-coverage gaps for failure/edge paths.**
`test/datomworld/demo/earth_moon_session_test.cljc`, `test/datomworld/demo/earth_moon_host_test.jolt`.
The suites cover the headline invariants well, but don't exercise: a `:failed` render reply mid-session (consume drops pending, counts unchanged — `session.cljc:88` default); capture with a wrong/stale `render-id` (`host.jolt:78-80` throws "Offscreen frame is unavailable"); the `request` guard rejecting render while `:available?` false or `:stop?` true (`session.cljc:48-54`); and open `:unavailable` (a vocabulary the host never emits — `interpret!` open only returns `:ready` or throws). These are low-risk given the guards are simple, but adding them would lock the behavior.
Minimal fix: add three small `deftest`s mirroring the existing `trace`/`reply!` helpers.

**P3-7 (informational) — Offscreen render issues a surface `configure!` on a nil window.**
`src/jolt/datomworld/demo/earth_moon_host.jolt:36-37` calls `batch/configure!` whenever metrics change, including the first offscreen render where the device was opened with a nil surface. The design states shared rendering needs no explicit native configure. It works empirically (headless PASS on Vulkan), but configuring a non-existent surface is backend-dependent dead work.
Minimal fix (optional): skip `configure!` when `mode` is `:offscreen`.

## Notes on verification
I did not run any gates (read-only plan mode; no shell tool available). The static review is consistent with your observed results: 27 CLJC tests / 243 assertions green, host test 9 assertions green, Linux headless `readback=PASS` and orbit `camera=PASS distinct=PASS`, X11 resize `presented=20 skipped=0 occluded=0`, and `test:earth-moon-linux-x11` PASS. macOS/Windows full GUI presentation and the mobile routes were not executed in this revision and remain to be gated per the design's acceptance table (Phase 1 scope is desktop + headless; mobile migration is step 3).
