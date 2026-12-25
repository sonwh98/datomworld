Warning: Tool "skill" requires user approval but cannot execute in non-interactive mode.
To enable automatic tool execution, use the -y flag (YOLO mode):
Example: qwen -p 'your prompt' -y

Warning: Tool "skill" requires user approval but cannot execute in non-interactive mode.
To enable automatic tool execution, use the -y flag (YOLO mode):
Example: qwen -p 'your prompt' -y

All evidence is gathered. Here is the complete review deliverable.

---

# Review: `fix/mac-surface-event-pump` — macOS AppKit event pump before surface attach

**Dispatch:** `1798216986000-reviewer-mac-surface-event-pump` · **Reviewer:** qwen4-max (independent cross-family review; author: Gemini Helium) · **Base:** `master@b186f3344` · **Mode:** read-only, no files modified

**Process notes (honest constraints):**
- The project workflow skills (`collab-prompt-dispatch`, `exception-track-reviewer-workflow`) could not be loaded — the Skill tool requires confirmation unavailable in this non-interactive run. The review follows the brief's explicit questions and verdict format instead.
- No shell tool exists in this session, so no literal `git diff` was produced. Diff-of-record: the conversation-start git snapshot shows exactly one modified tracked file (`M demo/earth_moon_mac.jolt`); the working-tree content matches the change described in the brief. All other cited files were read at their committed state.
- Live probes were **not** re-run (the brief forbids it); the live evidence below is the implementer's attested output, taken as given.

## The change

`demo/earth_moon_mac.jolt:7–19` — `open-window!` now wraps `sdl/open!`'s result in a try/catch, pumps 5 rounds of `sdl/drain-input!` + `sdl/delay-ms 16` (~80 ms) before returning the window, and on exception destroys the window, calls `sdl/quit`, and rethrows. The window is then handed to `earth_moon_host.jolt`'s `:earth-moon/open` handler, which calls `open-gpu!` → `batch/open-device!` (CAMetalLayer attach). The pump therefore runs exactly in the proven-critical interval: after `SDL_CreateWindow`/`SDL_ShowWindow`, before surface attach.

## Q1 — Is the placement clean, minimal, and safe (incl. cleanup on exception)?

**Yes.**

- **Placement is the narrowest correct seam.** The host's `:earth-moon/open` handler (`earth_moon_host.jolt`, `interpret!`) calls `(open!)` and only then `open-gpu!`, so a pump inside the mac demo's `open!` delegate lands precisely between window creation and surface attach. The alternative seams — shared `sdl3.jolt open!` or the host handler — would perturb the already-verified Windows/Linux paths. `demo/earth_moon_windows.jolt` and `demo/earth_moon_linux.jolt` pass `sdl/open!` directly and are untouched; `sdl3.jolt` is untouched. Blast radius is the mac demo entry point only.
- **Cleanup on exception is correct and leak-free.** Walked all failure paths:
  - `sdl/open!` failure: handled inside `sdl3.jolt open!` itself (destroy + quit on null window or show failure) — unchanged.
  - Pump failure (`drain-input!` can throw via `metrics` if pixel size/density query fails): catch at `earth_moon_mac.jolt:16–19` destroys the window and quits SDL, mirroring `open!`'s own failure convention, then rethrows. In `interpret!`, the throw happens **before** `(reset! target window)`, so the host's `release!` later sees `target = nil` and `gpu = nil` — no double-destroy, no double-quit, no leak. `main!`'s `finally (host/close! …)` still closes the streams cleanly.
  - Post-return failure (`open-gpu!` throws): pre-existing host path — `target` holds the window, `release!` destroys it via the desktop `destroy!` (destroy + quit). Unchanged by this diff.
- **Return value is correct:** `dotimes` returns nil but the try body explicitly yields `window` (line 15). Syntax/paren balance verified by inspection; the file also demonstrably loaded and ran in the attested full-script run.
- **Comment documents the why** (permanent occlusion without the pump), matching repo comment discipline.

## Q2 — P0–P3 defects and edge cases

**No P0/P1/P2 findings.** Two P3 nits, both optional:

| # | Sev | Location | Finding |
|---|-----|----------|---------|
| 1 | P3 | `earth_moon_mac.jolt:12–14` | **Startup pump discards quit/close events.** `drain-input!` decodes SDL quit (256) and window-close-requested (528) to `:input/quit` (`events.cljc:82`), but the pump drops its result. A Cmd+Q or close-button click during the ~80–100 ms pump is consumed and never reaches `observe!`, so no `:earth-moon/stop` fact is published and the app keeps running until the user quits again. Exposure is tiny, occurs before the `EARTH_MOON_READY` hint is printed, and cannot affect `--auto-close` test runs. Optional hardening: inspect the drained `:events` for `:input/quit` and abort/stop early. Not merge-blocking. |
| 2 | P3 | `earth_moon_mac.jolt:12–14` | **Empirical constants undocumented as to magnitude.** The comment explains *why* pump, not why `5 × 16 ms`. The count is proven on M1 Pro but is a heuristic: on a much slower/cold machine 80 ms could theoretically be insufficient (failure mode degrades to the old black screen, not a crash). Optional: note the ~80 ms rationale in the comment, or pump until an exposed/shown event is observed. The fixed pump is the minimal proven fix; no change required. |

Edge cases examined and dismissed:
- **`catch Exception` vs `Error`:** an FFI `Error` during the pump would escape cleanup, but this exactly matches `sdl/open!`'s own convention (`sdl3.jolt`), the process exits, and the OS reclaims. Not a defect against repo conventions.
- **Button-mask state:** pump starts from `{}` and discards masks; the main loop's `masks` atom also starts `{}` — consistent fresh start. A button held across startup is re-established on its next event. Negligible.
- **Determinism:** `fixed-ticks?` oracle mode uses `n*16` tick facts and `start` is sampled after open, so the pump affects neither oracle determinism nor `avg-present-ms`.
- **Main-thread safety:** `drain-input!`/`delay-ms` are main-thread SDL calls per `sdl3.jolt`'s ns docstring; `open!` runs on the main thread inside `interpret!`. `with-native` frees its 128-byte buffer in `finally` — no allocation leak across the 5 drains.
- **Security:** no new FFI surface, no untrusted input, no secrets, no path/permission changes.

## Q3 — Verdict

**`READY-WITH-NITS`** — the fix is minimal, correctly scoped to the mac demo, exception-safe with no window/SDL leak or double-free, and live-proven (1501/1501 occluded → 10/10 presented; full run `presented=5 skipped=0 occluded=0`, pixel/hemisphere/texture-tint PASS). Both nits are P3 and optional; neither requires action before merge.

## Verification record

- **Performed (static, read-only):** full read of `demo/earth_moon_mac.jolt`, `earth_moon_host.jolt`, `earth_moon_desktop.jolt`, `sdl3.jolt`; quit decode in `events.cljc`; sibling windows/linux demos; require-graph check confirming no other namespace consumes the demo's private `open-window!`; exception-path walkthrough against host `release!`/`destroy!`.
- **Attested, not re-run (per brief):** live occlusion probes and the full `--frames 5 --auto-close` worktree run on macOS M1 Pro/Metal.
- **Not performed:** literal `git diff` (no shell tool), test-suite execution (read-only review; brief says do not re-run live verification).
