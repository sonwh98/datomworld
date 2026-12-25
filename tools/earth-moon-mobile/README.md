# Earth/Moon demo program digests

The Android headless demo, iOS simulator app and Windows Earth/Moon launcher
put this directory's `dao/host/hash.jolt` first on their classpaths. They use the BLAKE3
program digest in `earth-moon-batch/install-program!` and the independent
recomputation in WGPU command admission. The C entry point finishes reading
the input before writing 32 bytes. The adapter copies into native storage
and checks the empty-input vector before the namespace finishes loading.

This profile cannot compile shaders that request a SHA-256 freeze, sign,
draw random bytes or run WebSocket crypto. Those operations require the
qualified desktop wrapper. An absent or broken desktop provider never
selects this profile. Keep any new EVP consumer behind
`dao.host.hash/qualified-library`.

The build scripts need `bb` on PATH. The first build fetches the archive in
`jolt-toolchain.edn` under `:native :blake3` unless already cached under
`build/native/src`. The script verifies the archive before extraction.
The portable C implementation uses no OpenSSL.

* On Windows run `tools/earth-moon-windows/run.ps1` with x64 MSVC on PATH.
  It builds `build/earth-moon-windows/earth_moon_hash.dll` and runs the probe
  before rendering. The windowed demo uses the same DLL by default.
* Android on macOS uses NDK 28.2.13676358 (or set `ANDROID_NDK_HOME`),
  the Rust `aarch64-linux-android` target and the launcher's existing Jolt
  runtime prerequisites. Set `ANDROID_WGPU_LIBRARY` to supply a batch ABI
  library with test readback instead of building it. Run
  `bb demo:earth-moon-android --hash-probe` for the abc vector, freshness,
  immutability and refusal tests. Run the render gate with
  `bb demo:earth-moon-android --tick 4 --frames 6 --auto-close`.
* Follow [the simulator instructions](../earth-moon-ios-app/README.md).
  Both build.sh and harness.sh prepare the static archive. For a direct
  Xcode build, run `bash tools/earth-moon-mobile/build.sh ios-sim` first.
  The simulator registers the symbol with Chez in the app executable.
