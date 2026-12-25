⚠ SAFE MODE — all customizations disabled (hooks, extensions, skills, MCP servers, QWEN.md). Restart without --safe-mode to resume normal operation.
All updated files read, including the new `test-x11.sh` runner and the unchanged shared decoder (`events.cljc`). Here is the disposition of each prior finding against the current revision.

# Confirm review: Linux Earth/Moon GUI fixes

## P1 — X disconnect spin / uncontrolled teardown: **FIXED**
- `native/jolt-x11/x11_shell.c:80-87` (`dead()`): `poll(ConnectionNumber, …)` detects `POLLHUP|POLLERR|POLLNVAL` before any Xlib call; `dao_x11_poll` (`:262, :371-379`) emits a single kind-256 quit via `quit_sent`, so the post-budget wait in `demo/earth_moon_mac.jolt:262` now exits through the normal GPU-close → window-destroy chain instead of spinning or dying inside Xlib.
- `x11_shell.c:57-60, 69-78`: IO errors on owned displays route to `io_exit`, which writes a diagnostic and `_Exit(1)`. The comment documents why unwinding across Xlib locks/Vulkan is unsafe — a deliberate, bounded residual for disconnects discovered *inside* a blocking Xlib call. Acceptable.
- `x11_shell.c:90-97`: on disconnect, `dao_x11_destroy` intentionally skips `XCloseDisplay`/`free` to keep handler callback data valid until exit — documented, and the fixture proves the process still exits 0.
- Evidence: fixture phase 7 (`x11_fixture.c:99-101`, `x11_fixture.jolt:85-92`) shuts the socket down and asserts quit-once; observed `bb test:earth-moon-linux-x11` exit 0.

## P2 — No protocol error handler / unchecked window creation: **FIXED**
- `x11_shell.c:44-65`: per-display tagging via `XAddToExtensionList`/`XFindOnExtensionList` with `SHELL_EXTENSION`, `pthread_once` installation, atomic `protocol_error` capture, and delegation to the previous handler for unowned displays (doesn't hijack other Xlib clients in-process).
- `x11_shell.c:127-131`: `XCreateSimpleWindow == 0` now destroys and returns NULL; `:150-154` adds `XSync` + `dead()` check at open; `dao_x11_show` returns `!dead(s)` (`:160-164`); `dao_x11_resize` on a dead shell returns 1 so the next poll delivers the terminal event (`:165-169`).
- Evidence: fixture phase 6 forces `BadWindow` after destroy and asserts exit-once (`x11_fixture.jolt:78-81`); observed PASS.

## P2 — Orphaned verification fixture: **FIXED**
- `bb.edn:74-76` adds `test:earth-moon-linux-x11`; `tools/earth-moon-linux/test-x11.sh` checks `pkg-config x11 xtst` (exit 3 with a clear message), compiles `x11_fixture.c` with `xtst` into a mktemp dir with trap cleanup, and runs under `xvfb-run` at 1280x800 with timeouts.
- The WM-position fragility I flagged is fixed: phase 3 now uses `XTranslateCoordinates` (`x11_fixture.c:72-80`) instead of assuming root origin.
- Coverage now includes held-before-focus modifiers (phase 5), protocol error (6), and disconnect (7). Observed exit 0 with the new PASS line.

## P2 — Pointer modifier desync: **FIXED**
- `x11_shell.c:224-251`: `pointer_mods` derives mods from the event's own `state` using `XkbKeysymToModifiers` mappings for Alt/Super/NumLock/CapsLock (incl. `ISO_Level3_Shift`), reconciled with tracked left/right identity via `modifier_pair`; `resync_modifiers` queries the server keymap on FocusIn (`:345-347`).
- Event-associated sample carried at offset 48 (private tail, outside the SDL 28–35 coordinate fields) for button/motion (`:325, :334`); `sdl3.jolt:171` reads `@48` per event on Linux only. Keyboard mod field gains lock bits from pre-event state (`:299`). Shared `events.cljc` is untouched — the architect's boundary held.
- Evidence: fixture phase 5 asserts `[8193 8194]` (Shift+Caps before focus, Shift_R identity recovered after FocusIn) — exactly the scenario I described; observed PASS.

## P2 — Resize bounds throw mid-drive: **FIXED**
- `sdl3.jolt:178-181`: Linux-only validation (integers 1..65535) throws a clear argument error before the FFI call; `run.sh:21-24` bound remains; C keeps its defense-in-depth check.
- Residual (minor): `--resize-at N` with N ≥ frame cap is still a silent no-op, now commented at `demo/earth_moon_mac.jolt:170` ("Request once at this frame"). Acceptable as documented.

## P3 dispositions
| Prior finding | Disposition | Evidence |
|---|---|---|
| `XInitThreads` ordering fragile | **FIXED (documented)** | `x11_shell.c:100` comment: host must call open before any other Xlib/GPU init; call order in `main!` unchanged and correct |
| Wheel buttons dropped | **WONTFIX (documented)** | `x11_shell.c:307` comment: no snapshot consumer in this shell; decoder boundary preserved |
| run.sh `--headless` + window opts silently ignored | **FIXED** | `run.sh:31` conflict check; observed exit 2 with the exact message |
| run.sh empty-array `set -u` on old bash | **FIXED** | `run.sh:49` `${window_args[@]+"${window_args[@]}"}` |
| run.sh wrong library in SURF_WINDOW line | **FIXED** | `run.sh:48` now prints `shim=$JOLT_SDL3_LIBRARY` |
| Build guard headers-only (partial dev install breaks build) | **FIXED** | `jolt-wgpu-build.sh:38-42` now compile+links a probe; `-pthread` added at `:44` |
| `close-runtime!` unguarded in finally | **FIXED** | `demo/earth_moon_mac.jolt:266` wrapped like `teardown!` |
| Minimize → 50-occlusion abort on physical desktop | **DEFERRED** | No `UnmapNotify` handling added; shared pre-existing policy. Still relevant to the untested physical session |
| `open-device!` context leak on exotic throw between `c-open` and attach | **DEFERRED** | `earth_moon_batch.jolt` unchanged; no UAF, leak only until process exit |
| Non-detectable autorepeat fallback untested (synthetic `time=0`) | **DEFERRED** | Fixture still uses `time=0`; Xvfb supports detectable repeat so the fallback path remains unexercised |

## Newly introduced issues (all minor, non-blocking)

1. **P3 — libX11 ≥ 1.7 now required for the windowed path.** `XSetIOErrorExitHandler` (`x11_shell.c:122`) and the build probe (`jolt-wgpu-build.sh:39-41`) gate on it. On older distros (libX11 1.6.x, e.g. Ubuntu 20.04) the probe fails and the build falls back to headless with the message "X11 development files unavailable" — misleading when files exist but are too old. Graceful degradation is correct; consider wording the fallback message to mention the version requirement.
2. **P3 — Xlib internal API dependence.** `Xlibint.h`, `display->ext_data`, `XAddToExtensionList`/`XFindOnExtensionList`, `_XDefaultError`/`_XDefaultIOError` (`x11_shell.c:1, 49-60`) are internal-but-stable Xlib interfaces shipped in libx11-dev. Works today; worth a comment noting the coupling (the ownership comment at `:42-43` partially covers it).
3. **P3 — `modifier_pair` left/right guess.** With no tracked transition yet (e.g. bare Xvfb, no WM FocusIn), a held Shift is reported as the left variant (`x11_shell.c:224-230`). Reasonable approximation; the FocusIn resync corrects it on real desktops.
4. **P3 — doc drift.** `events.cljc:46-48` still calls `keymods` "the host's drain-time fallback"; on Linux it is now an event-associated sample at `@48`. The C side documents the tail field; the shared docstring could note the Linux contract (no code change needed).

No new memory-safety, ABI, or cross-platform defects found: the `@48` field is read only under `linux?`, mac/win FFI paths and the deterministic `runner/tick!`/oracle paths are untouched, and the descriptor/event contracts still match `surface.rs` and `events.cljc` exactly.

## Verification assessment
Observed evidence covers: clean build (no warnings), headless capture with DISPLAY unset, windowed 20-frame run with mid-run resize (`presented=20 skipped=0 occluded=0`), the full fixture including the new focus-modifier/protocol-error/disconnect phases, and launcher conflict rejection (exit 2). Outstanding (unchanged scope, not regressions): macOS/Windows smoke after the shared-driver edits, and a physical Linux desktop session (where the deferred occlusion policy and WM-dependent focus behavior would get their first real exercise).

## Verdict

**CONFIRMED-FIXED** — all P1 and P2 findings are resolved with code-level fixes and matching fixture evidence; P3s are fixed, documented WONTFIX, or explicitly deferred with rationale. The four new notes are P3 polish items and do not block.
