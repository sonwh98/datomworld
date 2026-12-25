Created-GMT: 2026-12-25 09:52:19 GMT
Created-Local: 2026-12-25 04:52:19 EST
Coding-Agent: qwen
Session-ID: 5ac71cce-578e-4d2c-b8a4-4c4f3c4a1d1a
# Task: review-linux-earth-moon-gui

Role: Adversarial Reviewer (read-only / plan mode)

You are performing an independent adversarial review of the Linux Earth/Moon GUI parity implementation in `/home/sto/workspace/datomworld-earth-moon-linux-gui` (implemented by `gpt-6.2-sol`, not yet committed).

Read and inspect:
1. Architect design findings:
   - `collab/dao-postgraphics/1798191182585-architect-linux-earth-moon-gui-design.gpt-6.2-sol.findings.md`
2. All modified and newly added files in the working tree:
   - `native/jolt-x11/x11_shell.c`
   - `src/jolt/dao/sdl3/sdl3.jolt`
   - `demo/earth_moon_mac.jolt`
   - `tools/jolt-wgpu-build.sh`
   - `tools/earth-moon-linux/run.sh`
   - `tools/earth-moon-linux/x11_fixture.c`
   - `tools/earth-moon-linux/x11_fixture.jolt`
   - `bb.edn`
   - Also check `src/cljc/dao/sdl3/events.cljc`, `src/cljc/datomworld/demo/earth_moon_input.cljc`, and `native/jolt-wgpu/src/surface.rs` for contract/ABI consistency.

Verification context (already observed on this exact revision):
- `bb build:jolt-wgpu` built `libjolt_x11.so`.
- `env -u DISPLAY bb demo:earth-moon-linux --headless` exited 0 (`SURF_HEADLESS`, `readback=PASS`, RGBA + PNG generated).
- `xvfb-run -a -s "-screen 0 1024x768x24" bb demo:earth-moon-linux --frames 20 --auto-close --resize-at 5 640 480` exited 0 (`RESIZE physical= [640 480]`, `EARTH_MOON_LINUX surface=SURF_WINDOW presented=20 skipped=0 occluded=0`).
- Physical desktop session, macOS, and Windows remain untested on this host.

Check specifically for:
1. **Memory safety / lifetime / teardown bugs** in `native/jolt-x11/x11_shell.c`, `sdl3.jolt`, and `demo/earth_moon_mac.jolt` (use-after-free, `XCloseDisplay` before GPU surface/device close, null/error handling, `XInitThreads()` ordering, leak on error paths).
2. **ABI / struct layout / event encoding** mismatches between `x11_shell.c` 128-byte SDL 3.4 snapshots, `sdl3.jolt`, `events.cljc`, and `native/jolt-wgpu/src/surface.rs` (`window-descriptor 4 window display`).
3. **Input / event-loop / resize edge cases** (lost pointer release outside window, modifier state desync, focus loss, `ConfigureNotify` storm or non-resize events, `WM_DELETE_WINDOW` vs `DestroyNotify`, post-budget wait drain, `Esc` quit).
4. **Cross-platform regressions** on macOS or Windows in `demo/earth_moon_mac.jolt` and `src/jolt/dao/sdl3/sdl3.jolt`.
5. **Launcher & build script edge cases** in `tools/earth-moon-linux/run.sh`, `tools/jolt-wgpu-build.sh`, and `bb.edn` (missing X11 dev packages fallback, unset vs empty vs invalid `DISPLAY`, `--headless` override, exit codes).

Report findings with exact `file:line`, severity (`P0`..`P3`), concrete failure scenario, and minimal fix. Do NOT edit any files.
