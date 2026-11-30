Created-GMT: 2026-11-30 10:10:00 GMT
Created-Local: 2026-11-30 17:10 +07
Coding-Agent: deepseek
Session-ID: use a fresh uuidgen UUID
# Review request: W5-D Android windowed surface + portrait orientation fix

Role: independent reviewer (confirm/revise/reject verdict)

Repo: /Users/sto/workspace/datomworld-pt-apk, commits under review:
- a37a1b00 feat(jolt-wgpu): support Android ANativeWindow SURF_WINDOW and attach diagnostics
- fcc7dab7 fix(earth-moon-app): render upright in native 1080x2160 portrait (ROTATION_0)

Context briefs (read them): collab/dao-postgraphics/1795970000000-engineer-w5d-android-windowed-surface.prompt.md
and collab/dao-postgraphics/1795971000000-engineer-w5d-earth-orientation-followup.md (same directory).

Review focus:
1. surface.rs Android path: handle-descriptor kind code matches the design doc §5.4 platform
   table (docs/design/dao.postgraphics.wgpu.md — Android=3), no AppKit retain on Android,
   macOS behavior byte-identical, acquisition/skip policy untouched.
2. No C-ABI changes: frozen 18 + 4 runtime symbols intact (check the diff and any symbol
   lists in the report).
3. main.c descriptor construction + SDL property usage correct for SDL3; failure logging
   still explicit.
4. The orientation fix: removing forced landscape is the right call for a portrait-native
   emulator (verify no residual orientation assumptions in the app code).
5. Any regression risk to the mac path or the offscreen/headless readback oracle.

Verification already done by the implementer (you may trust but spot-check locally without
the emulator): cargo test green, bb probe:jolt-wgpu green, on-device logcat frames PASS,
screencap matches the mac ground-truth frame.

Read-only review — do not modify the worktree. Verdict line first: APPROVE / REVISE / REJECT,
then findings with file:line citations.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
