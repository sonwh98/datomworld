Created-GMT: 2026-11-30 09:50:00 GMT
Created-Local: 2026-11-30 16:50 +07
Coding-Agent: agy (resume same conversation)
# Follow-up: earth is rotated 90 degrees on the emulator (owner-observed)

The owner launched the freshly installed APK and CONFIRMS the animation now renders
(windowed-surface fix works). Remaining defect, owner quote: "the earth has been rotated
90 degrees."

Diagnose the texture-orientation/axis convention mismatch between the mac path (renders
correctly; readback PASS) and the Android windowed path. Candidates to check, in order:
1. Texture upload vs UV convention: earth .rgba is 1024x512 top-row-first; verify the
   Android path uploads with the same orientation (no accidental width/height swap or
   v-flip) — the mac demo's readback is the reference.
2. Scene y-up vs Android surface orientation: dao.postgraphics is mathematical-cartesian
   (y-up); the ANativeWindow/Swapchain on this emulator may be interpreted y-down, rotating
   the scene 90° visually. Compare the on-device screencap against the mac window.
3. The pole axis: if the sphere geometry maps the texture with poles along screen-x instead
   of screen-y, the fix belongs in the geometry/UV, not the texture upload.

The mac demo (bb demo:earth-moon-mac) is the ground truth — the Android frame must match
it modulo viewport aspect. Fix, rebuild, reinstall, launch, screencap, and compare against
a mac-rendered reference frame (or the checked-in readback expectations) before reporting.

Constraint reminder: no C-ABI symbol changes; surface.rs policy untouched unless the
orientation fix requires the descriptor (it should not — this is a render-path fix).
