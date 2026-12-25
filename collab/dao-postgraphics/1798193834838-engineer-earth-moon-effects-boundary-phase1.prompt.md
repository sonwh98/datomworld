Created-GMT: 2026-12-25 10:17:14 GMT
Created-Local: 2026-12-25 05:17:14 EST
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: earth-moon-effects-boundary-phase1

Role: Engineer (Implementer)

Implement **Phase 1** of the Architect's algebraic-effects host-boundary design in `collab/dao-postgraphics/1798192098897-architect-earth-moon-effects-boundary.gpt-6.2-sol.findings.md` inside `/home/sto/workspace/datomworld-earth-moon-effects-boundary` (branch `feat/earth-moon-effects-boundary`, branched from `master@fa7dc65b`).

Read first:
- `collab/dao-postgraphics/1798192098897-architect-earth-moon-effects-boundary.gpt-6.2-sol.findings.md`
- `src/cljc/dao/stream.cljc`
- `src/cljc/datomworld/demo/earth_moon_input.cljc`
- `src/cljc/datomworld/demo/earth_moon_mac.cljc`
- `src/cljc/datomworld/demo/earth_moon_runner.cljc`
- `src/jolt/datomworld/demo/earth_moon_batch.jolt`
- `demo/earth_moon_mac.jolt`
- `demo/earth_moon_headless.jolt`
- `src/jolt/dao/sdl3/sdl3.jolt`
- `tools/earth-moon-linux/run.sh`
- `bb.edn`
- `src/dev/jolt_win_demo.clj` (if present)

Scope for **Phase 1** (desktop + headless + shared session + focused stream trace tests):
1. **New `src/cljc/datomworld/demo/earth_moon_session.cljc`:**
   - Pure portable CLJC state machine and effect vocabulary over **Earth/Moon request and fact streams** using `dao.stream` (`append!`, `cursor`, `next`, `close!`).
   - Request & fact payloads correlated by request ID and tagged with surface epoch (plain qualified demo-scoped keywords, no new VM effect kinds or stream operations).
   - Cover: open session (window/offscreen, initial logical size), observe input/surface/ticks/stop facts (packets accepted by `earth-moon-input/admit`), read logical asset (`:earth`, `:moon` -> bytes/missing/error; shared code owns RGBA size check & complete-set procedural fallback), render frame (epoch + frame value -> presented/offscreen-submitted/skipped/failed), capture/write artifact (logical artifact name), close session (stop input, settle/reject in-flight, close GPU before releasing native target).
   - **Hard invariant:** ZERO `windows?`, `linux?`, `mac?`, `android?`, `ios?` branches or OS-name dispatch anywhere in `earth_moon_session.cljc`.
   - Preserve stale/skipped/occlusion semantics: skipped or stale-epoch completions MUST NOT advance last-presented frame or publish new hit geometry.
2. **Per-platform desktop & headless composition roots:**
   - Extract shared desktop loop/policy from `demo/earth_moon_mac.jolt` into the shared session + a minimal shared Jolt desktop stream interpreter helper (under `src/jolt/datomworld/demo/` if helpful).
   - `demo/earth_moon_mac.jolt`: macOS composition root (Cocoa/Metal target via `sdl3`, POSIX asset reader, host clock, output dir). No `windows?`, no Scheme bytevector reader, no `tmp-dir` Windows branch, no Linux X11 oracle branch.
   - **New `demo/earth_moon_windows.jolt`**: Windows composition root (Win32 target via `sdl3`, Scheme bytevector asset reader, `TEMP` dir). Update `bb.edn` `demo:earth-moon-win` (and `src/dev/jolt_win_demo.clj` if it dispatches to `demo/earth_moon_mac.jolt`). Keep `tools/earth-moon-windows/run.ps1` intact.
   - **New `demo/earth_moon_linux.jolt`**: Linux composition root (X11 target via `sdl3`, POSIX asset reader, X11 metrics/resize, `:x11?` oracle decision). Update only the windowed dispatch in `tools/earth-moon-linux/run.sh` to invoke `demo/earth_moon_linux.jolt` (preserving all launcher flags, exit codes, and output markers).
   - `demo/earth_moon_headless.jolt`: Offscreen interpreter wired through `earth_moon_session.cljc` (nil-window device open, offscreen output, deterministic ticks & scripted orbit over request/fact streams). Preserve exact output markers (`EARTH_MOON_READBACK`, `EARTH_MOON_LINUX`, RGBA byte count, pixel oracle).
   - Keep `demo/earth_moon_android.jolt` and `demo/earth_moon_ios.jolt` untouched in Phase 1 (they will migrate in Phase 2).
   - Keep `src/cljc/dao/sdl3/events.cljc`, `native/jolt-x11/x11_shell.c`, `native/jolt-win32/win32_shell.c`, `native/jolt-sdl3/shim.m`, and `native/jolt-wgpu/` untouched.
3. **Focused stream trace tests:**
   - Add a focused test file (e.g. `test/cljc/datomworld/demo/earth_moon_session_test.cljc` or Jolt/Clojure test matching repo conventions) covering:
     - Open -> ready -> tick/input -> render -> presented (and offscreen submit -> capture -> write artifact).
     - Resize followed by skipped presentation (last-presented frame & hit geometry unchanged).
     - Late completion from a retired epoch (ignored, never advances last-presented).
     - Close during in-flight work (stops input, rejects/settles, GPU close before native target destroy; desktop retains window if GPU close fails).
     - Asset read complete-set procedural fallback & invalid RGBA rejection.
     - Zero OS-branch invariant check.

Execution rules:
- Run all build/test commands in the FOREGROUND with explicit timeouts.
- Do NOT commit any changes.
- Verify in `/home/sto/workspace/datomworld-earth-moon-effects-boundary`:
  - The new focused `earth_moon_session` stream trace tests.
  - Existing scene/input/mac helper tests (if runnable via `bb` / `clojure` / `jolt`).
  - Copy or stage only the existing built native libs/assets from `/home/sto/workspace/datomworld/build/` if needed for local Linux verification (do not commit anything in `build/`), and run:
    - `env -u DISPLAY bb demo:earth-moon-linux --headless` (and with `--orbit` if supported)
    - `xvfb-run -a -s "-screen 0 1024x768x24" bb demo:earth-moon-linux --frames 20 --auto-close --resize-at 5 640 480`
    - `bb test:earth-moon-linux-x11`
  - `git diff --check`

Begin the final response with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then summarize changed files, exact commands run, observed outputs, and any limitations.
