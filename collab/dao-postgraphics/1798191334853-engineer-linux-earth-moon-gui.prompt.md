Created-GMT: 2026-12-25 09:35:34 GMT
Created-Local: 2026-12-25 04:35:34 EST
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: linux-earth-moon-gui

Role: Frontend & Graphics Engineer

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-25 04:35:34 EST | Status: active | Rationale: Implement Linux X11 GUI shell and Earth/Moon demo parity with macOS/Windows

Implement animated GUI window support and `dao.gui.event` input parity for `bb demo:earth-moon-linux` in `/home/sto/workspace/datomworld-earth-moon-linux-gui`, following the Architect's design findings and completion criteria.

Read first:
- `collab/dao-postgraphics/1798191182585-architect-linux-earth-moon-gui-design.gpt-6.2-sol.findings.md`
- `native/jolt-wgpu/src/surface.rs`
- `native/jolt-win32/win32_shell.c`
- `src/jolt/dao/sdl3/sdl3.jolt`
- `src/cljc/dao/sdl3/events.cljc`
- `demo/earth_moon_mac.jolt`
- `tools/earth-moon-linux/run.sh`
- `tools/jolt-wgpu-build.sh`
- `bb.edn`

Bounded file ownership:
- `native/jolt-x11/x11_shell.c` (new)
- `src/jolt/dao/sdl3/sdl3.jolt`
- `tools/jolt-wgpu-build.sh`
- `tools/earth-moon-linux/run.sh`
- `demo/earth_moon_mac.jolt`
- `bb.edn`
- A focused Linux GUI verification fixture/test (e.g. `test/` or `tools/earth-moon-linux/`).
Keep `src/cljc/dao/sdl3/events.cljc`, `src/cljc/datomworld/demo/earth_moon_input.cljc`, `native/jolt-win32/win32_shell.c`, `native/jolt-sdl3/shim.m`, `demo/earth_moon_headless.jolt`, and `native/jolt-wgpu/` outside your edits unless a minimal host-boundary fix is strictly required and documented.

Key requirements from the Architect review:
1. `native/jolt-x11/x11_shell.c`:
   - Zero-hidden-singleton handle-taking entry points (an explicit `X11Shell*` / `X11Window*` handle owns `Display*`, `Window` XID, `WM_DELETE_WINDOW` atom, observed dimensions, key/button/modifier state).
   - Call `XInitThreads()` as the first Xlib call before `XOpenDisplay`.
   - Create window on screen 0, register `WM_DELETE_WINDOW`, emit 128-byte SDL 3.4 snapshots matching `src/cljc/dao/sdl3/events.cljc` (nanosecond timestamp at 8, key fields at 24/28/32/36/37, motion at 20/24/28/32, button at 20/24/25/28/32, resize dimensions at 20/24).
   - Map X11 physical keys via XKB (`XkbKeycodeToKeysym` / `XKeycodeToKeysym` or keycode/keysym -> SDL scancode for A-Z, 0-9, Space, Esc, Return, Backspace, Tab, Left/Right/Up/Down, L/R Shift/Ctrl/Alt/Super) and track repeat + left/right modifier masks.
   - Map pointer down/move/up (preserving release during drag outside window, window-relative coordinates, density `1.0`), `FocusIn`/`FocusOut` (reset held state on focus loss), `ConfigureNotify` (size-changing resize), `ClientMessage` (`WM_PROTOCOLS` + `WM_DELETE_WINDOW` -> close requested), and `DestroyNotify` (terminal).
   - Also expose a synthetic event / test helper or allow `XSendEvent` / `xdotool` / native snapshot verification so input + resize + close can be tested deterministically.
2. `src/jolt/dao/sdl3/sdl3.jolt`:
   - Add Linux branch loading `libjolt_x11.so` (via `JOLT_SDL3_LIBRARY` or `build/native/linux/jolt-x11/libjolt_x11.so`).
   - Implement `handle-blob` returning `window-descriptor 4 window display`.
   - Use explicit handle-taking Linux entry points for polling, metrics, resize, destroy/close, etc., preserving the existing macOS/Win32 API for `demo/earth_moon_mac.jolt`.
3. `tools/jolt-wgpu-build.sh`:
   - On Linux, if `pkg-config --exists x11` (and `x11` headers present), compile `native/jolt-x11/x11_shell.c` to `build/native/linux/jolt-x11/libjolt_x11.so` (`-shared -fPIC -O2 -Wall -Wextra`). Preserve headless-only build if X11 dev files are absent.
4. `demo/earth_moon_mac.jolt`:
   - Ensure safe teardown order: stop frame production, settle/close wgpu device/surface BEFORE destroying the window and closing the display, on both normal exit and startup failure.
   - Use one window drain throughout (including during scripted resize repoll and post-budget wait so `Esc` / `WM_DELETE_WINDOW` is honored everywhere).
5. `tools/earth-moon-linux/run.sh` and `bb.edn`:
   - `--headless` always runs `SURF_HEADLESS` offscreen (`demo/earth_moon_headless.jolt`) regardless of `DISPLAY`.
   - When `DISPLAY` is unset/empty, default to `SURF_HEADLESS` (preserving existing behavior).
   - When `DISPLAY` is nonempty (and `--headless` is not passed), run `demo/earth_moon_mac.jolt` in windowed `SURF_WINDOW` mode (`--frames N`, `--auto-close`, `--resize-at N W H`, or interactive until close/Esc). Report display-open or surface-attach failures with nonzero exit.
   - Scope python3 PNG conversion to headless capture mode.

Execution rules:
- Run all build/test commands in the FOREGROUND with explicit timeouts (do not background commands).
- Do NOT commit any changes.
- Verify in `/home/sto/workspace/datomworld-earth-moon-linux-gui`:
  1. `bb build:jolt-wgpu`
  2. `bb demo:earth-moon-linux --headless` (with `DISPLAY` unset and with `DISPLAY` set)
  3. `xvfb-run -a -s "-screen 0 1024x768x24" bb demo:earth-moon-linux --frames 20 --auto-close --resize-at 5 640 480` (check if Vulkan/Xvfb works on this host; if `VK_ERROR_INCOMPATIBLE_DRIVER` or llvmpipe/lavapipe behavior occurs on Xvfb, report the exact output!).
  4. Focused verification of X11 shell / SDL3 snapshot decoding / `dao.gui.event` input responsiveness.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then summarize changed files, exact commands run, observed outputs, and any open issues or host limitations.
