Completed-GMT: 2026-12-21 18:22:03 GMT
Completed-Local: 2026-12-22 01:22:03 +07
Coding-Agent: qwen
Model: gemini-4-neon (agy — first cross-family review on the owner's agy routing)

# Adversarial review — Android launcher app (feat/android-launcher-app @ 0e6b6d11a, merged 0a496a347)

## Verdict: READY — no P0/P1. Two P2 hardening items mandatory before any real-device or 16KB-device rollout; four P3 optional.

## What the reviewer RAN (not just read)
- JVM: 24 tests / 191 assertions green (three earth-moon namespaces, including the zero-orbit byte-identity through real lowering+arena encoding)
- Event machines: 31 tests / 99 assertions green (transform + pan)
- llvm-readelf on all 8 shipped jniLibs: every LOAD segment 0x4000-aligned (16 KB claim verified on artifacts)
- llvm-readelf -d on shipped libjolt.so: DT_NEEDED libncursesw_6.so correct, old string absent, new string exactly twice
- unzip -l on the final APK: all 8 libs + assets present
- Merge fidelity: no android-round file differs between branch and master merge

## Findings
P2-1 | host_shim.c:342-473 + legacy.rs:49-55 — relay length slots not cross-checked against the delivered payload: a malicious same-uid client sending in_len=4 with the length slot claiming 2 GiB leaves Rust holding a 2 GiB slice over 4 real bytes (heap OOB read/UB) before descriptor checks. Unreachable by the legitimate stub; required by the design's own malicious-local-process threat statement. Fix: cross-check the length slot vs in_len in serve_client before dispatch, refuse on mismatch.
P2-2 | host_shim.c:857-883 — surfaceDestroyed's 10 s timeout returns while the swapchain may still own the window (framework tears the Surface down; release deferred indefinitely; device-lost/UB). The round's own one-off ANR + dequeueBuffer timeout proves plausibility. Fix: on timeout, abort() — crash cleanly instead of presenting to a freed surface.
P3-1 | relay listen socket accepts unauthenticated reconnection after child death (same-uid confined; no SO_PEERCRED). Fix: close listen fd after first accept and/or verify SO_PEERCRED.pid == child.
P3-2 | relay.sock uses process umask — add chmod 0600 after bind (defense-in-depth).
P3-3 | spawn_child failure leaves half-started shim + crash dialog — set stopping=1 + wake_render before returning -1.
P3-4 | MainActivity zip-slip guard is prefix-based — compare root + File.separator or walk parents.

## Law-compliance statement
COMPLIANT. All Kotlin is host effects only (lifecycle, SurfaceView, raw MotionEvent→packet facts; grep-confirmed no Canvas/Bitmap/PixelCopy/GL, no gesture recognition, no camera/scene math). The mandated chain verified in code: Kotlin raw facts → host_shim queue → relay → jolt-interpreted earth_moon_input → dao.gui.event pan recognizer → :camera/orbit → earth_moon_scene → batch ABI → wgpu present. Orbit opt-in safe for all hosts (zero-orbit byte-identity proven on the JVM encode lane). step-transform rotation-value emission independently confirmed at recognizer.cljc:883-932.

## Honest-disclosure audit
File lists match the 38-file diff exactly. Verified: 23 cdylib exports, 0x4000 alignment, 2-occurrence ncurses rename, test counts, process model (child reaped on stop; on kill the child self-exits ~100 ms after transport loss), Back/Home behavior, one-finger-only, emulator-only. Nothing undisclosed found.

## Verdict summary
1. Merge stands: law-compliant, locally test-proven, disclosures complete — P2s are v1-transport hardening, not happy-path defects.
2. P2-1/P2-2 mandatory before any real-device or 16KB-device rollout; P3s optional.
3. Tracker's review-pending row closes on this report; shared-core orbit opt-in safe for all hosts.
