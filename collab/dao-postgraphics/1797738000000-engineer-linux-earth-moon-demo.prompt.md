Created-GMT: 2026-12-22 10:00:00 GMT
Coding-Agent: qwen
Session-ID: pending (qwen CLI, caller-UUID)

# Task: Linux earth-moon demo — the portable program running on shiva (Vulkan), with visual evidence

Role: Linux Systems Engineer

## Owner directive
The earth-moon demo should run on FIVE platforms: android, ios, mac, linux, windows. The first three have launcher apps/runbooks. YOUR job: linux. This is a DEMO RUN round — no new architecture, no shared-core changes.

## Ground truth
- The shared program: demo/earth_moon_mac.jolt is the SDL3 interpreter driver (its header says "SDL/Metal/Win32"); shiva has a REAL GPU (RTX 4070 Super, Vulkan, driver 580.196.07) and the cargo suite with GPU probes already passes there (chain13: 166/0).
- The Android/headless pattern exists: demo/earth_moon_android.jolt + tools/earth-moon-android/run.sh do encode → attach → submit → readback → PPM capture without a window. tools/p3-replay-style readback oracles exist.

## Work (all on shiva via ssh; repo clone ~/ci/datomworld-d13 is at the verified tip; mise trusted)
1. Survey what linux needs: does dao.sdl3 support linux/X11/Wayland in this repo? Is there a display on shiva (echo $DISPLAY; shiva is a headless server — likely none)? Decide the honest path:
   - IF a display exists: windowed SDL run (bb demo:earth-moon-mac equivalent) + screenshot evidence.
   - IF headless (expected): the offscreen-surface path — the mac driver's variant with the Android-style readback: encode the shared program, attach an offscreen Vulkan/WGPU surface, submit N frames, readback, derive PNGs + the pixel oracle. Reuse tools/earth-moon-android/run.sh shape (fd-3 source-sync + PNG conversion lessons already folded in). Name it tools/earth-moon-linux/run.sh.
2. Run it on shiva: EARTH_MOON evidence — readback tick values, hemisphere/texture-tint PASS lines, PNG captures, sha256 of the frames.
3. Optional (only if trivial): drag/orbit exercise via injected pointer facts (the shared :camera/orbit path), proving M2 equivalence on linux.
4. Verify: no src/ production changes beyond what a linux run.sh requires (tools/ only); JVM tests untouched.

## Deliver
Worktree /Users/sto/workspace/datomworld-linux-demo (create, branch feat/linux-earth-moon-demo off origin/master). run.sh + any linux glue committed on the branch; push; findings -> collab/dao-postgraphics/1797738000000-engineer-linux-earth-moon-demo.qwen.findings.md with the evidence paths + sha256s + honest statement of windowed-vs-offscreen. NO master ops. If your session has no shell, deliver scripts + handback commands as prior rounds did.
