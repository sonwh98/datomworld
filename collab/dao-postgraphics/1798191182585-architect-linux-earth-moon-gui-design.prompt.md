Created-GMT: 2026-12-25 09:33:02 GMT
Created-Local: 2026-12-25 04:33:02 EST
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: linux-earth-moon-gui-design

Role: Lead System Architect

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-25 04:33:02 EST | Status: active | Rationale: Cross-family Architect review of Linux GUI shell design

Perform a read-only architecture review and design evaluation for bringing `bb demo:earth-moon-linux` to parity with `demo:earth-moon-mac` / `demo:earth-moon-win`: an animated GUI window on Linux that is responsive to `dao.gui.event`.

Read first:
- `docs/design/datom.world.md`
- `native/jolt-wgpu/src/surface.rs`
- `native/jolt-win32/win32_shell.c`
- `src/jolt/dao/sdl3/sdl3.jolt`
- `src/cljc/dao/sdl3/events.cljc`
- `demo/earth_moon_mac.jolt`
- `tools/earth-moon-linux/run.sh`
- `tools/jolt-wgpu-build.sh`
- `bb.edn`

Context:
- `native/jolt-wgpu/src/surface.rs` already implements `SURF_WINDOW` for Linux Xlib (`platform = 4`, `Window` XID + `Display*`) and Wayland (`platform = 5`).
- SDL3 is not installed on this Linux host (`shiva`), whereas X11 (`libX11`, `x11` pkg-config) and `Xvfb` (`xvfb-run`) are installed.
- `native/jolt-win32/win32_shell.c` is a zero-dependency C shell exporting the exact SDL 3.4 ABI subset consumed by `src/jolt/dao/sdl3/sdl3.jolt` and `src/cljc/dao/sdl3/events.cljc` (128-byte `SDL_Event` snapshots).

Evaluate:
1. Whether `native/jolt-x11/x11_shell.c` (mirroring `native/jolt-win32/win32_shell.c`, built to `build/native/linux/jolt-x11/libjolt_x11.so` by `tools/jolt-wgpu-build.sh`) + a Linux branch in `src/jolt/dao/sdl3/sdl3.jolt` (using `window-descriptor 4 window display`) is the right architectural boundary, or if there are better alternatives.
2. Foundational invariants, ownership boundaries (X11 Display/Window lifetime vs wgpu surface lifetime), explicit state/control flow, and `dao.gui.event` input parity (pointer down/move/up, keyboard scancodes/modifiers, resize, focus, close/quit).
3. How `bb demo:earth-moon-linux` (`tools/earth-moon-linux/run.sh` and `demo/earth_moon_mac.jolt`) should handle windowed mode (`--frames`, `--auto-close`, `--resize-at`) vs `--headless` (`SURF_HEADLESS`) when `DISPLAY` is set vs unset.
4. Any ABI/layout pitfalls on Linux x86_64 (e.g. `SDL_Event` 128-byte offsets, `XInitThreads`, `Atom WM_DELETE_WINDOW`, `ConfigureNotify` resize, `libjolt_wgpu.so` Xlib surface creation/drop ordering).

Do not edit files.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then report: severity | file:line | invariant/evidence | recommended correction (or design recommendation), plus concrete completion criteria and bounded file ownership for the implementer.
