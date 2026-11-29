Created-GMT: 2026-11-29 08:25:00 GMT
Created-Local: 2026-11-29 15:25:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: input-gui — SDL3 keyboard/mouse through dao.gui.event on the mac terminal

Role: Clojure + Jolt engineer

Implementers:
- Model: gpt-6.1-sol | Assigned: 2026-11-29 15:25 +07 | Status: active | Rationale: authored the W2 demo stack being extended; jupiter pool

## Working directory

Jupiter scratch clone ~/ci/datomworld-input, branch input-gui (based on origin/master
57e5a400 — includes the W2 mac terminal: src/jolt/dao/postgraphics/wgpu.jolt,
src/jolt/dao/sdl3/sdl3.jolt, demo/postgraphics_mac.jolt). Use "bash -lc" for clojure/bb.
Do NOT push; commit on the branch and report the sha.

## Goal

Keyboard and pointer events flow: SDL3 → portable packets → the EXISTING shared interpreter
`datomworld.demo.voxel-input` → `dao.gui.event` → visible demo response. REUSE, do not
reinvent: read `src/cljc/datomworld/demo/voxel_input.cljc` (425 lines) first — its docstring
states the contract: "wrappers only translate a native key or pointer transition into the
fields of a portable packet; the runtime input stream, the focus record, the look
recognizer, the on-screen button regions, and held-key tracking live here so both frontends
share one interpreter." The Flutter wrapper (src/cljd/datomworld/demo/dao_gui.cljd) and the
cljs demos show the wrapper pattern to mirror.

Also honor r4 §2.1-5 (dao.postgraphics.gui-adapter): raw :input/* → canonical envelopes in
GUI logical y-up coordinates using the active DPI scale, :input-profile and
:coordinate-space publication, presented-geometry-before-pointer ordering. If voxel-input
already satisfies the envelope contract, wrap it rather than duplicating (cite what you
reused); if a §2.1-5 gap remains (e.g. DPI/y-up conversion), implement the minimal adapter.

## Scope (files you may create/edit)

- `src/jolt/dao/sdl3/sdl3.jolt`: ADD keyboard + pointer event extraction (SDL_PollEvent
  already bound? extend: SDL_KeyboardEvent scancode/keydown, SDL_MouseButtonEvent,
  SDL_MouseMotionEvent x/y) — additive edits to the existing namespace.
- `demo/postgraphics_input.jolt` (NEW): the interactive demo driver — extends the
  postgraphics_mac pattern: window + solid-2d pipeline + event loop; each frame: drain SDL
  events → translate to portable packets (voxel-input wrapper shape) → feed the interpreter
  → the rendered rectangle CENTERS on the pointer position (pointer-follow), and a keystroke
  (e.g. space) toggles the clear color between two colors (keyboard-visible).
- `demo/postgraphics_input.cljc` or extend an existing CLJC helper if the packet translation
  is CLJC-hostable (mirror how earth_moon_mac.cljc structures portable logic).
- `bb.edn`: additive task `demo:postgraphics-input-mac`.
- Self-check: --auto-close mode runs a scripted sequence (synthetic packets injected at the
  interpreter level for CI determinism: move-to-center packets + a space keypress) asserting
  the rect moved and the clear color toggled via readback (offscreen identical-scene pattern
  from the W2 demo), exit 0.

Do NOT touch: native/jolt-wgpu/src, src/cljc/dao/postgraphics/* (the W1/W2 renderer files),
src/cljc/datomworld/demo/voxel_input.cljc (REUSE as-is; if it has a genuine gap for mac use,
report it — do not edit), docs/, deps.edn (STOP if needed).

## Gates

1. bb build:jolt-wgpu still green (no ABI changes).
2. bb demo:postgraphics-input-mac --frames 300 --auto-close exit 0 with: scripted synthetic
   sequence assertions PASS (rect moved to center, clear color toggled) + live SDL event
   drain exercised. Paste the summary line.
3. Repeat run --frames 30: PASS.
4. JVM: any new CLJC compiles and its tests (if you add packet-translation tests) green.
5. Report: the voxel-input reuse inventory (what you reused vs wrapped vs added), the
   §2.1-5 gap analysis (what the adapter adds beyond voxel-input), exact gate outputs.

FOREGROUND only, explicit timeouts.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
