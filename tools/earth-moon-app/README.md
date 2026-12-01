# Android Earth/Moon launcher

Build and usage are in [the Android demo guide](../../docs/demo/mac-terminal.md#android-emulator).
Run `bash tools/earth-moon-app/build.sh scene` from the repository root.
Use `smoke` for the SDL video-only gate. Generated state is under
`build/android-app`; keep the debug keystore there to preserve update signing.

The Activity is SDL's matching upstream Java shim plus a small subclass.
`main.c` owns a single serialized SDL event/render loop. No Java render callback
or embedded Chez interpreter is involved. `surface.rs` retains the native window
for the lifetime of the wgpu surface. Focus/background events retire the surface;
foreground events attach SDL's current window. Acquisition races with Android's
surface destruction are retryable. Back finishes the Activity and SDL's quit
path releases context/window resources.

`encode.clj` consumes the portable scene and the terminal demo's existing packers.
It emits a local record envelope around layout-1 ABI uploads and commands:

| Offset | Encoding | Meaning |
| --- | --- | --- |
| 0 | u32 LE | operation |
| 4 | u64 LE | resource ID |
| 12 | u32 LE | operation argument |
| 16 | u32 LE | payload byte length |
| 20 | bytes | payload |

Operations: 1 create buffer (argument = usage; payload length = allocation size),
2 write buffer, 3 create texture, 4 create texture view (argument = texture ID),
5 create sampler, 6 create pipeline, 7 submit frame, 8 write texture.
Descriptors, packed mesh/light/uniform data, and frame commands retain their
existing layout-1 encoding. This envelope is an app asset format, not a new GPU
ABI. Create-buffer records carry bytes only to convey the allocation length;
write-buffer records perform the actual upload. Assets are trusted build outputs;
the interpreter still checks record bounds and every ABI result.

`init.bin` creates and uploads static resources. `frame000.bin` through
`frame119.bin` contain dynamic vertex/light/uniform uploads and commands.
The scene already applies transforms on the CPU, so each recorded sample carries
transformed vertices. SDL monotonic ticks select a sample at 15 Hz; recording
wraps every eight seconds. Drag horizontally to scrub the 120 recorded samples;
a short tap pauses or resumes playback. Drag vertically with two fingers to
adjust playback speed from 0.25x to 4x. These controls select recorded frames.
Camera orbit and zoom need live scene encoding and remain a stage-3 follow-up.

SDL 3.2.28 is fetched from its official release archive and SHA256 checked by the
build script. Its Java source is compiled directly from that same release.
The APK includes `libSDL3.so`, production `libjolt_wgpu.so`, and `libmain.so` for
arm64-v8a. There are no Jolt runtime library dependencies. Texture decoding happens
on the host through the existing offline conversion task; the APK contains RGBA
uploads, never JPEGs. `icon.py` draws the included icon deterministically using
Python's standard library.
