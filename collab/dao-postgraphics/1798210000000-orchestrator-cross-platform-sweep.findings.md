Completed-GMT: 2026-12-25 06:30 GMT
Coding-Agent: orchestrator (GLM-5.3-Flash)

# Cross-platform sweep on master b2a95b9c (post stale-resync)

| Platform | Gate | Result |
|---|---|---|
| macOS windowed | bb demo:earth-moon-mac --frames 5 | PASS 5/5 presented pixel=PASS (occlusion/stale resilience merged; see 1798208000000 confirm) |
| Android emulator (myandroid/emulator-5554) | bb demo:earth-moon-android --tick 4 --frames 6 --auto-close | PASS readback=PASS device-pull=ok, ticks 5-9 pass?=true, textures=real |
| iOS simulator (iPhone 17 Pro) | bb demo:earth-moon-ios --auto-close | PASS 30 frames, drag=orbit textures=real, screenshots in build/demo/earth-moon-ios-app |
| Linux (shiva, RTX 4070 SUPER, Vulkan) | bb demo:earth-moon-linux --frames 1 | PASS readback=PASS tick=0 hemisphere/texture-tint true (after building jolt-crypto: bb build:jolt-native; shiva checkout updated to master df4c00f2) |
| Windows | tools/earth-moon-windows/run.ps1 | BLOCKED — the lane still builds with --features legacy-abi, deleted by U7; rebase round dispatched |

Rust toolchain note: the Android lane requires the aarch64-linux-android rust-std component under the mise rust (bare rustup targeted a different toolchain).
Owner directive: emulator/simulator evidence suffices; no physical devices.
