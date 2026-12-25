Completed-GMT: 2026-12-25 06:30 GMT
Coding-Agent: orchestrator (GLM-5.3-Flash)

# Cross-platform sweep on master b2a95b9c (post stale-resync)

| Platform | Gate | Result |
|---|---|---|
| macOS windowed | bb demo:earth-moon-mac --frames 5 | PASS 5/5 presented pixel=PASS (occlusion/stale resilience merged; see 1798208000000 confirm) |
| Android emulator (myandroid/emulator-5554) | bb demo:earth-moon-android --tick 4 --frames 6 --auto-close | PASS readback=PASS device-pull=ok, ticks 5-9 pass?=true, textures=real |
| iOS simulator (iPhone 17 Pro) | bb demo:earth-moon-ios --auto-close | PASS 30 frames, drag=orbit textures=real, screenshots in build/demo/earth-moon-ios-app |
| Linux (shiva, RTX 4070 SUPER, Vulkan) | bb demo:earth-moon-linux --frames 1 | PASS readback=PASS tick=0 hemisphere/texture-tint true (after building jolt-crypto: bb build:jolt-native; shiva checkout updated to master df4c00f2) |
| Windows (Kraken, DX12/WARP Microsoft Basic Render Driver) | tools/earth-moon-windows/run.ps1 on feat/windows-batch-abi 8021955c9 | PASS - tick0+tick120 readbacks pass?=true, motion=PASS, hashes tick0 71B539457864287A6B7CB7D2A0D8673E32F4FCC452ADC9C209DE9239F4AE709C / tick120 3D471FEDBBAB7CC2C1FAA3BBFADAF5754ECB19C9840D64DBA5F07F52BFC547E1; MSVC env via vcvars64 (cl.exe not on plain PATH - the .bat wrapper pattern is the documented way) |

Rust toolchain note: the Android lane requires the aarch64-linux-android rust-std component under the mise rust (bare rustup targeted a different toolchain).
Owner directive: emulator/simulator evidence suffices; no physical devices.

## Sweep addendum (2026-12-25 07:20 GMT)
- Windows lane rebased onto the post-U7 batch ABI: feat/windows-batch-abi 8021955c9 (MSVC cross-check, 8 export symbols, 79 tests/707 assertions, Metal shared-driver readback, mac orbit wiring audit unchanged since U7) - then EXECUTED on Kraken (DX12/WARP): both readbacks PASS, motion=PASS. 5/5 platforms green.
- Linux executed on shiva AFTER building jolt-crypto there (bb build:jolt-native) - provisioned, not just verified.
- Windows host detail for future rounds: MSVC is only on PATH inside vcvars64 - invoke the lane through a .bat that calls vcvars64 first; PowerShell-only invocation fails at cl.exe.
