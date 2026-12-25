⚠ SAFE MODE — all customizations disabled (hooks, extensions, skills, MCP servers, QWEN.md). Restart without --safe-mode to resume normal operation.
I've completed a full read-through of the implementation, the architect's design, the shared decoder/input model, the Rust surface/close paths, and the launchers. One constraint to note up front: **shell execution is disabled in this session**, so I could not run `git diff` against HEAD or re-run any builds/demos; cross-platform regression assessment below is from reading the current guarded code paths, and the verification context you supplied is taken as observed evidence.

# Adversarial review: Linux Earth/Moon GUI parity

## Summary

The core contracts are consistent: the 128-byte event encoding in `x11_shell.c` matches `events.cljc` field-for-field (keyboard @24/28/32/36/37, motion @20/24/28/32, button @20/24/25/28/32, resize @20/24, window-id @16), and the 32-byte `window-descriptor 4 window display` matches `surface.rs:xlib_handles` (version 1 @0, platform 4 @4, u64 slots @8/@16, zero reserved @24 — `bytes/alloc` zero-fills, `src/jolt/dao/host/bytes.jolt:59`). Teardown ordering in `demo/earth_moon_mac.jolt:283-300` (close device → verify `:dao.stream/ok` → only then destroy window) is sound, and `batch.rs:915-985` drops `windows` (Vulkan surfaces) before returning OK, with BUSY re-inserting the context so the demo's "window handles remain live" leak-on-failure path is correct.

The significant problems are: **no Xlib error handler (process `exit(1)` bypasses GPU teardown)**, **an unrunnable verification fixture**, **pointer modifier sampling that desyncs from real X state**, and **an unbounded present loop when the X connection dies**.

## Findings

### P1 — X server disconnect during post-budget wait spins forever at 100% CPU
- `native/jolt-x11/x11_shell.c:141` (`dao_x11_poll`), `native/jolt-x11/x11_shell.c:71-75` (`dao_x11_show`/`XSync`), `demo/earth_moon_mac.jolt:262` (post-budget wait loop).
- No `XSetIOErrorHandler` is installed. On X connection loss (logout, server crash, `xkill` on the client), Xlib's default IO handler calls `exit(1)` — but if the connection breaks while the demo is in the `--frames N` (no `--auto-close`) wait loop, the more likely observed behavior depends on where the break lands: any `XPending`/`XFlush` on a dead display triggers the IO handler → immediate `exit(1)` **without running the `finally` GPU-close/window-destroy chain**. That is an uncontrolled teardown of a live Vulkan surface borrowing the `Display*`. It happens to be safe only because the process dies immediately; any future change that installs a non-exiting IO handler (or a Scheme-level condition intercept) turns this into a use-after-free.
- Failure scenario: run `bb demo:earth-moon-linux --frames 20` on a desktop, kill the X server while it waits for close.
- Minimal fix: install an IO error handler in `dao_x11_open` that marks the shell dead (sets `s->window = 0`, flags a fatal state) and have `dao_x11_poll` emit kind 256 once so the driver exits through the normal teardown path; or explicitly document that the default `exit(1)` is the intended terminal behavior and keep it.

### P2 — No Xlib protocol error handler; any `BadWindow`/`BadMatch` aborts the process mid-frame
- `native/jolt-x11/x11_shell.c:39-64` (`dao_x11_open`), `:77-82` (`dao_x11_resize`), `:33-37` (`dao_x11_destroy`).
- `XCreateSimpleWindow`'s return is never checked: if it returns 0 (resource exhaustion), the code proceeds to `XSetWMProtocols`/`XSelectInput` on window 0 → `BadWindow` → default error handler `exit(1)`. Similarly, a WM or external client destroying the window between polls makes the next `XResizeWindow`/`XDestroyWindow` a `BadWindow` abort, skipping GPU close. `XSetWMProtocols` failure is handled, but nothing else is.
- Failure scenario: `xdotool search --name dao.postgraphics windowkill` while a scripted `--resize-at` is pending; or repeated open/close under XID pressure.
- Minimal fix: check `s->window != 0` after `XCreateSimpleWindow` (destroy+return NULL on failure); install an `XSetErrorHandler` that records the error code on the shell and let `dao_x11_poll` surface it as quit; guard `dao_x11_destroy`/`resize` against a window already known dead.

### P2 — The verification fixture is orphaned: nothing builds or runs it
- `tools/earth-moon-linux/x11_fixture.c:4,73-76` (requires `X11/extensions/XTest.h`, `XTestFake*` → needs `libXtst`), `tools/earth-moon-linux/x11_fixture.jolt:5-6` (loads an inject library from argv).
- `tools/jolt-wgpu-build.sh:38-44` compiles only `x11_shell.c` with `pkg-config x11` (no `xtst`); `bb.edn` has no task referencing `x11_fixture` (grep confirms zero references outside `collab/`). The architect's completion criteria require injected-input verification (drag, release-outside, modifiers, focus loss, Escape vs `WM_DELETE_WINDOW`); as shipped, that evidence cannot be reproduced by any documented command.
- Additional fixture fragility even if compiled: phase 3 (`x11_fixture.c:72-77`) uses `XTestFakeMotionEvent(d, 0, 750, 220, …)` and the check `x > 640` (`x11_fixture.jolt:60-62`) assumes the window is at root origin with no WM decoration — true under bare Xvfb, false under a real desktop WM (the release could land inside the window or on another client). Phase 0's synthetic events all carry `time=0` and `state=0`, so the non-detectable autorepeat filter path (`x11_shell.c:146-153`) is never exercised with realistic timestamps.
- Minimal fix: add a build step (`pkg-config xtst` guarded, like the x11 probe) and a `bb` task that compiles the fixture and runs `x11_fixture.jolt` under `xvfb-run`; document the no-WM assumption or query the window's absolute position via `XTranslateCoordinates` before the XTest phase.

### P2 — Pointer modifier state desyncs from the X server (held-before-focus, focus regain, lock mods)
- `native/jolt-x11/x11_shell.c:196-204` (MotionNotify/ButtonPress encode no modifier field), `:214-219` (FocusOut clears `s->mods`, FocusIn never resyncs), `src/jolt/dao/sdl3/sdl3.jolt:171` (`(x11-mods window)` drain-time fallback).
- `s->mods` is a pure transition accumulator. It is wrong whenever a modifier was pressed before the window gained focus, or is still held across FocusOut→FocusIn (alt-tab with Ctrl held): pointer events then report `keymods 0` while `x.xmotion.state`/`x.xbutton.state` carry the truth. CapsLock/NumLock are never reported at all, though `earth_moon_input.cljc:107-110` decodes masks 4096/8192. The architect explicitly required "carry an event-associated sample through the Linux drain"; instead the sample is the accumulator, and the authoritative X state field is discarded.
- Failure scenario: hold Shift, click into the window, drag — orbit drag modifiers read empty; the fixture only covers modifiers pressed *after* focus (`x11_fixture.jolt:31-35`), so this passes CI-style checks while being wrong.
- Minimal fix: translate `x.xmotion.state`/`x.xbutton.state` (ShiftMask/LockMask/ControlMask/Mod1..Mod5) into SDL mod bits and write them at offset 32 for pointer events too (the decoder already prefers the in-struct field for keyboard; extend `decode-input`'s pointer branch or pass the per-event sample), and resync `s->mods` from `x.xfocus`/key state on FocusIn.

### P2 — `--resize-at` larger than 65535 throws mid-drive when invoked outside run.sh
- `src/cljc/datomworld/demo/window_resize.cljc:27-31` (accepts W/H up to 2147483647), `native/jolt-x11/x11_shell.c:78` (rejects >65535), `src/jolt/dao/sdl3/sdl3.jolt:178-182` (throws on 0 return).
- `run.sh:21-24` validates ≤65535, but the demo is also invoked directly (`jolt demo/earth_moon_mac.jolt --resize-at 5 100000 100000`, and the mac/win launchers share `resize-at`). On Linux the resize throws after the window is live; teardown runs, but the run fails with an opaque "X11 window operation failed" instead of an argument error. Also `--resize-at N` with N ≥ the frame cap silently never fires (`demo/earth_moon_mac.jolt:171-175`: the frames-cap check precedes the resize check, and `n` only equals N once).
- Minimal fix: validate the X11 1..65535 bound in the Linux `resize-window!` path before issuing (or clamp in `resize-at` per platform), and either warn or document that N ≥ frames is a no-op.

### P3 — `XInitThreads` placement is correct for the demo but fragile as a library contract
- `native/jolt-x11/x11_shell.c:40`.
- It is the first Xlib call in `dao_x11_open`, before `XOpenDisplay`, and GPU attach happens after `sdl/open!` in `main!` — so the architect's ordering invariant holds on every current path (including the fixture). But the invariant "first Xlib call in the process" is enforced only by call order in the demo; any future code that touches Xlib before `open!` (or a second shell opened after GPU init on another thread) silently loses thread safety. The comment at `:33` documents only the destroy ordering, not this one.
- Minimal fix: document the first-call requirement at `dao_x11_open`, or move `XInitThreads` to a library constructor.

### P3 — Scroll wheel (buttons 4–7) silently dropped; back/forward remap is asymmetric
- `native/jolt-x11/x11_shell.c:184-186`.
- Buttons 4/5 (wheel) are discarded with no `SDL_EVENT_MOUSE_WHEEL` (1027) equivalent; 8/9 are remapped to 4/5 and then treated as held state bits. The demo doesn't consume wheel today, so this is parity debt, not a live bug — but the decoder/drain have no wheel kind, so adding it later touches the shared contract the architect fenced off.
- Minimal fix: document the omission in the shell; if wheel is needed, emit kind 1027 with the SDL wheel layout and extend `events.cljc` in a separate bounded change.

### P3 — `run.sh` option-conflict and portability edges
- `tools/earth-moon-linux/run.sh:44-47`: `--headless --auto-close` / `--headless --resize-at …` are silently ignored (headless branch wins, window args discarded). Should `fail 2` on the conflict.
- `run.sh:49`: `"${window_args[@]}"` under `set -u` errors on bash < 4.4 when no window flags were given (the plain interactive invocation) — relevant on older LTS hosts; use `${window_args[@]+"${window_args[@]}"}`.
- `run.sh:48`: `SURFACE SURF_WINDOW X11 library=$JOLT_WGPU_LIBRARY` prints the wgpu library, not `$JOLT_SDL3_LIBRARY` — misleading evidence line.
- `run.sh:40`: empty `DISPLAY=` is treated as unset (headless). That matches the architect's "nonempty" rule, but worth stating explicitly since the task asked about unset vs empty.
- Positive: invalid nonempty `DISPLAY` correctly reaches `x11-open` → NULL → `ex-info` with the DISPLAY value (`sdl3.jolt:84-87`) → nonzero exit; `--headless` overrides DISPLAY; headless never loads the shim (`demo/earth_moon_headless.jolt` has no sdl3 require).

### P3 — Build script: partial X11 dev installs break the whole build; probe evidence line is stale
- `tools/jolt-wgpu-build.sh:38-44`: the guard checks `pkg-config --exists x11` plus header preprocess only. If headers exist but `libX11.so` (dev symlink) is missing, the `-shared` link fails and `set -e` aborts `build:jolt-wgpu` entirely — defeating the "headless-only build path when X11 development files are absent" requirement for that intermediate state. Add a link probe (compile+link a trivial `-lX11` object) to the guard.
- `tools/jolt-wgpu-build.sh:53`: probe still prints `"real_window_tested":false` unconditionally; fine as a probe statement, but it is now the only recorded Linux window evidence besides the demo run — keep them distinct.
- Positive: macOS branch is untouched (Linux `exit 0` at `:55` precedes it); `--locked`, watchdogs, and export checks preserved.

### P3 — Teardown niceties in the demo
- `demo/earth_moon_mac.jolt:265-268`: `em-input/close-runtime!` in the `finally` is not exception-guarded (unlike `teardown!`); if it throws it masks the primary exception. Wrap it like `teardown!`.
- `demo/earth_moon_mac.jolt:283-300`: if `batch/open-device!` throws *after* `c-open` succeeded but before attach (e.g. native alloc failure in `native.jolt:56-64`), the native context leaks (never closed) while the window is destroyed. No UAF — no surface was attached yet — but the device handle leaks until process exit. Bounded follow-up: have `open-device!` close the device on any throw after `open-stream` returns.
- `demo/earth_moon_mac.jolt:171-175`: the resize branch's re-poll result is only honored for exit; when it returns false the resize is still observed later via the loop-head poll (verified by the observed `RESIZE physical= [640 480]` run), so this is correct but subtle — a comment noting the once-only issue + later observation would prevent a future "fix" that re-issues the resize every frame.

### P3 — Minimize/occlusion on a real desktop hits the shared 50-refusal abort
- `native/jolt-x11/x11_shell.c:139-235` (no `UnmapNotify`/`VisibilityNotify` handling), `src/jolt/datomworld/demo/earth_moon_batch.jolt:150-156` (throws after 50 persistent occlusion refusals).
- On a physical desktop, minimizing the window for ~1 s at 60 fps produces >50 occluded acquisitions → "Persistent occlusion refusals" throw → nonzero exit. This policy is pre-existing shared code (macOS has the same bound), but Linux is the first platform where the shell delivers *no* occlusion/unmap signal at all, so the driver can't distinguish "minimized, wait" from "broken surface". Flagging for the untested physical-desktop session; minimal fix is to treat `UnmapNotify` as an occlusion hint and pause presentation rather than counting refusals.

## Contract/ABI verification (no mismatch found)

- Event kinds: 768/769 key, 1024/1025/1026 mouse, 519 pixel-resize, 526/527 focus, 528 close, 256 quit — all match `events.cljc:44-77` and `exit-requested?` (`events.cljc:80-88`). `DestroyNotify`→256 is terminal and stops the poll loop (`x11_shell.c:228-231`), satisfying the architect's terminal requirement.
- Modifier masks `{0x40,1,0x100,0x400,0x80,2,0x200,0x800}` for scancodes 224–231 match SDL `KMOD_L*`/`KMOD_R*` exactly; scancode table matches SDL USB HID values used by `scancode->code` (`earth_moon_input.cljc:88-98`).
- Descriptor: `sdl3.jolt:104-115` writes version/platform/u64 LE slots into a zeroed 32-byte buffer; `surface.rs:91-107` validates exactly that; screen 0 is hardcoded on both sides (`x11_shell.c:48` `RootWindow(dpy,0)`, `surface.rs:415` `XlibDisplayHandle::new(display, 0)`), consistent per the design.
- `WM_DELETE_WINDOW` acceptance checks target window (via `xany.window` filter at `x11_shell.c:144`), `WM_PROTOCOLS`, format 32, and delete atom (`:222-226`) — matches the architect's requirement.
- Teardown: `batch.rs:977-983` drops surfaces before device; `native.jolt:165-178` maps close failure to `:dao.stream/transport-error`; `earth_moon_mac.jolt:292-296` refuses to destroy the window unless close returned ok. The BUSY path (`batch.rs:933-937`) re-inserts the context, so the intentional leak is recoverable in-process.

## Cross-platform assessment (read-only; mac/win untested here)

All new Linux behavior is gated on `linux?`/`:x11?`: `sdl3.jolt` keeps the SDL FFI signatures and mac shim activation untouched; `drain-input!`'s mods source and `metrics` scale branch only on Linux; the deterministic `runner/tick!` auto-close path and the offscreen oracle are preserved for mac/win (`earth_moon_mac.jolt:185-187, 210-258`). Shared-path changes that *do* affect mac/win and need the smoke test the architect required: (1) the resize re-poll now honors exit via the unified `poll-window!`, (2) the post-budget wait now admits input instead of exit-only drain, (3) close-result-gated window release (safer, but changes teardown on BUSY). None looks regressive from reading; **macOS/Windows smoke runs remain outstanding evidence**, as does the physical Linux desktop session.

## Recommended priority

1. P1 IO-error/teardown path and P2 protocol-error handling + window-creation check (same small C patch).
2. P2 fixture build/run entry point (otherwise the input-verification completion criterion is unmet).
3. P2 pointer modifier sampling from X event state.
4. P2 resize bound validation; P3 launcher/build hardening as a batch.

No files were modified.
