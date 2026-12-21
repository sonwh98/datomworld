# Earth/Moon on Kraken, 2026-12-22

**PASS for offscreen Windows D3D12/WARP.** The shared scene ran at 800 x 600 with procedural textures at ticks 0 and 120 (0 and 2 seconds). In the first PNG the Moon sits to the right of Earth. In the second it passes in front of Earth. Both show the ring. These are native surface readbacks. No desktop screenshot, interactive orbit, window presentation, hardware GPU or performance claim.

## Window survey

The driver calls the SDL API. On Windows, `src/dev/jolt_win_demo.clj` binds that API to `jolt_win32.dll`, a Win32 implementation of the required SDL3 subset. No SDL build is needed. VS 2022 x64 compiled and linked `native/jolt-win32/win32_shell.c` with the command in its header. Threaded Chez 10.4.1 is installed. `bb demo:earth-moon-win --frames 1 --auto-close` stopped at the missing `build/tools/jolt` checkout. SSH runs in session 0. The Jolt window path remains unverified. For a future desktop run the wgpu build needs `legacy-abi` to export the layout-1 functions as well as `test-readback`.

## Reproduce

Kraken ran in `C:/Users/sto/ci/datomworld-d13` at ae9cf34f39c224de6d88961fbd16acd99507be9c with the tools directory copied by SCP. Compared with branch base 51249975edf69da2ad0b1e88b43a06c994ca4a51, only collab files and mise.toml differed. No rendering source changes.

PowerShell 5.1 on the trusted checkout, with mise, Cargo MSVC, Java 21 and Clojure CLI installed:

```powershell
cd ~/ci/datomworld-d13
$env:JAVA_HOME="$env:LOCALAPPDATA\mise\installs\java\21"
$env:PATH="$env:LOCALAPPDATA\mise\shims;$HOME\.cargo\bin;$HOME\scoop\apps\mingit\current\cmd;$HOME\scoop\shims;$env:JAVA_HOME\bin;$env:PATH"
powershell -NoProfile -ExecutionPolicy Bypass -File tools/earth-moon-windows/run.ps1
```

The script selects DX12 and builds the locked debug DLL. JVM Clojure uses JNA 5.16.0 for the native boundary. Each tick gets a fresh layout-1 context and kind-2 surface. The shared scene, lowering, mesh packing, arenas and commands use actual device limits and built-in mesh pipelines. The runner checks the presentation fact for request 1, rejects GPU errors and device loss, reads RGBA, applies the shared pixel oracle and writes PNG. Motion checks that the two pixel arrays differ.

Adapter evidence came from the separate headless test using the same context selection with WGPU_BACKEND=dx12. The DLL does not report the adapter name directly.

```text
cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features legacy-headless-readback --test headless_readback abi_and_headless_readback -- --nocapture
headless adapter: Microsoft Basic Render Driver (Dx12)
```

## Demo evidence

```text
EARTH_MOON_READBACK tick=0 lit=[29.171492204899778 77.19153674832963 129.51670378619153] shadow=[0.5217391304347826 2.217391304347826 14.73913043478261]
EARTH_MOON_WINDOWS tick=0 presented=PASS hemisphere=PASS texture-tint=PASS pixel=PASS
EARTH_MOON_READBACK tick=120 lit=[24.19209809264305 73.4141689373297 127.94141689373296] shadow=[0.4444444444444444 2.074074074074074 15.703703703703704]
EARTH_MOON_WINDOWS tick=120 presented=PASS hemisphere=PASS texture-tint=PASS pixel=PASS
EARTH_MOON_WINDOWS motion=PASS frames=2 readback=offscreen textures=procedural
```

PNG paths relative to both the Kraken checkout and the local Windows demo worktree. SHA-256 verified after SCP. Captures stay in ignored build output.

```text
71b539457864287a6b7cb7d2a0d8673e32f4fcc452adc9c209de9239f4ae709c  build/earth-moon-windows/tick0.png
3d471fedbbab7cc2c1faa3bbfadaf5754ecb19c9840d64dba5f07f52bfc547e1  build/earth-moon-windows/tick120.png
```

The formatted runner reproduced both hashes on a second Kraken run. Local clj-kondo reported zero errors and warnings.
