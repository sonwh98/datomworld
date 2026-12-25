Created-GMT: 2026-12-25 09:58:00 GMT
Created-Local: 2026-12-25 04:58:00 EST
Coding-Agent: codex
Session-ID: 01a2ac8e-78eb-7922-9eee-cfa4b13c0570
# Task: fix-linux-earth-moon-gui

Address the adversarial review findings in `collab/dao-postgraphics/1798192339935-review-linux-earth-moon-gui.qwen4-max.findings.md` inside `/home/sto/workspace/datomworld-earth-moon-linux-gui`:

1. **P1 + P2 (`native/jolt-x11/x11_shell.c`) — Xlib error/IO error handlers & dead-window guards:**
   - Check `s->window != 0` after `XCreateSimpleWindow`; clean up and return `NULL` on failure.
   - Install `XSetErrorHandler` and `XSetIOErrorHandler` (or `XSetIOErrorExitHandler` if appropriate, noting Xlib's `XSetIOErrorHandler` contract: if it returns, Xlib still aborts, whereas `XSetIOErrorExitHandler` in Xlib >= 1.6.9 / `setjmp` or fatal flag + `dao_x11_poll` emitting kind 256 once when dead; check what Xlib headers on this host provide and handle safely without UAF).
   - Record protocol errors (`BadWindow`/`BadMatch`/etc.) on the shell/display state instead of aborting, guard `dao_x11_resize` and `dao_x11_destroy` against already-dead windows (`s->window == 0` / fatal state), and have `dao_x11_poll` emit quit (kind 256) once when fatal/dead.
   - Document the `XInitThreads()` first-call contract at `dao_x11_open`.

2. **P2 (`native/jolt-x11/x11_shell.c`, `src/jolt/dao/sdl3/sdl3.jolt`) — Pointer modifier sampling from X event state:**
   - Translate `x.xmotion.state` / `x.xbutton.state` (ShiftMask, LockMask, ControlMask, Mod1..Mod5 as appropriate) into SDL modifier bits and write/pass the per-event modifier sample on pointer events (and resync `s->mods` on `FocusIn` / key state via `XQueryKeymap` or event state) so held-before-focus and focus-regain modifiers do not desync.
   - Extend `tools/earth-moon-linux/x11_fixture.c` / `x11_fixture.jolt` to test pointer modifiers held before focus / across `FocusIn`!

3. **P2 (`tools/earth-moon-linux/x11_fixture.c`, `bb.edn` or `tools/earth-moon-linux/`) — Make verification fixture runnable:**
   - Wire a `bb` task (e.g. `test:earth-moon-linux-x11` or `demo:earth-moon-linux-fixture`) or build+run script that compiles `x11_fixture.c` (guarded on `pkg-config --exists x11 xtst`) and runs `x11_fixture.jolt`.
   - In `x11_fixture.c`, use `XTranslateCoordinates` to compute screen-absolute coordinates from window-relative `(750, 220)` so XTest drag-outside works even under a reparenting WM.

4. **P2 (`src/jolt/dao/sdl3/sdl3.jolt`) — Validate X11 resize bounds (1..65535):**
   - Validate `[w h]` is within `1..65535` in Linux `resize-window!` with a clear `ex-info` argument error before issuing `dao_x11_resize`.

5. **P3 batch:**
   - `tools/earth-moon-linux/run.sh`: reject `--headless` combined with `--auto-close` or `--resize-at` (`fail 2`); use `${window_args[@]+"${window_args[@]}"}` for bash < 4.4 compatibility under `set -u`; include `$JOLT_SDL3_LIBRARY` in the `SURFACE SURF_WINDOW X11` evidence line.
   - `tools/jolt-wgpu-build.sh`: add a trivial `-lX11` link probe to the X11 dev guard so missing `libX11.so` falls back cleanly to headless-only build.
   - `demo/earth_moon_mac.jolt`: guard `(em-input/close-runtime!)` in `finally` (like `teardown!`) so it never masks a primary exception; add a brief comment on the once-only resize re-poll.

Do NOT commit any changes. Re-run `bb build:jolt-wgpu`, `bb demo:earth-moon-linux --headless`, `xvfb-run` windowed `--frames 20 --auto-close --resize-at 5 640 480`, and the new `bb` fixture task, and report exact commands and outputs.
