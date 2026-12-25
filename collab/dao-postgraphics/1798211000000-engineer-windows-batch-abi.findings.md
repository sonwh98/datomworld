# Windows Earth/Moon batch ABI

Branch `feat/windows-batch-abi` from `df4c00f2c`. Hold baseline, leave unmerged.
All verification here ran on macOS. **No Windows or WARP run.**

## What changed

The sweep's legacy build diagnosis describes `057795269`. U7 commits
`2acddd10f` and `bf03eb184` had already moved this checkout to
`--features test-readback` and the shared headless Jolt script. The Android
runner stages the library and a separate program digest helper. Its current
run.sh does not inspect exports.

The stock Jolt hash loader selects Darwin or Linux paths only. A local launch
without the desktop helper failed during namespace loading, before GPU open.
The Windows headless launcher now puts the Android demo hash namespace first
and builds its pinned, self-testing portable BLAKE3 helper with x64 MSVC.
The helper is separate from the GPU DLL. Other demos keep their classpath.

Both GPU library variables now point at the same Cargo output. Windows
gpu_instance reads WGPU_BACKEND=dx12. The script requires the ready fact's
DX12 tag 3 before configuration and prints the adapter, allowing hardware
or WARP. Shared batch submission, readback and pixel oracle remain in Jolt.
The runner clears prior raw captures. The JVM checks both sizes and restores
the original distinct-frame gate before writing PNGs.

## Local evidence

- `cargo check --manifest-path native/jolt-wgpu/Cargo.toml --locked --lib --features test-readback --target x86_64-pc-windows-msvc` passed.
- Cross-built the same target with `cargo rustc` and `--crate-type staticlib`.
  llvm-nm global definitions in jolt_wgpu.lib matched exports.darwin after
  stripping its leading underscores and matched native.jolt bindings exactly.
  The eight jolt_wgpu_ suffixes are abi_version, attach_surface, close,
  detach_surface, last_error, open, poll_facts and submit_batch.
  batch/ffi.rs has eight unconditional no_mangle C functions. build.rs only
  applies the Darwin list on macOS without test-readback. It generates no
  Windows list. This audit covers COFF definitions, not a linked PE DLL.
- `clojure -M:test -n dao.nao.wgpu.boundary-test -n datomworld.demo.earth-moon-input-test -n datomworld.demo.earth-moon-mac-test`
  passed 79 tests, 707 assertions, zero failures or errors.
- Built the host GPU dylib and the portable helper with Clang for the latter.
  Ran the Babashka Windows launcher with threaded Chez on Apple M1 Pro Metal,
  procedural ticks 0 and 120, --headless, without the DX12 requirement.
  Both 800x600 RGBA captures were 1,920,000 bytes and passed hemisphere and
  texture-tint checks. `clojure -Srepro -M:jolt tools/earth-moon-windows/render.clj`
  passed motion and PNG conversion. Identical and truncated fixtures each
  failed before PNG output. With --require-dx12 the launcher reported Metal
  tag 2 and failed as expected.

## Mac rotation

History since `bf03eb184` shows no edits to earth_moon_input.cljc or
earth_moon_mac.cljc. The two demo/earth_moon_mac.jolt changes
(`6ebe5fbd5`, `d0e332105`) leave orbit wiring unchanged. The shell still
opts into :drag-action :orbit, admits and pumps normalized pointer packets,
and passes normalized playback camera to :camera/orbit. The shared
:dao.gui.event/pan machine's start/update deltas turn the camera while
playback advances. No fix needed. No live mouse interaction tested.

## Windows host gate still open

Run `./tools/earth-moon-windows/run.ps1` from x64 VS Developer PowerShell
with Rust MSVC, tar.exe, bb, threaded Chez, Jolt and Clojure CLI.
The first run needs the pinned archive cached or reachable. Verify script
execution, helper compilation/loading, GPU DLL linkage and actual exports
(`dumpbin /exports native/jolt-wgpu/target/debug/jolt_wgpu.dll`), adapter
tag 3 and name, both DX12 readback oracles, motion and PNG hashes. Record
WARP only if the adapter identifies it. Prior WARP evidence predates U7.
