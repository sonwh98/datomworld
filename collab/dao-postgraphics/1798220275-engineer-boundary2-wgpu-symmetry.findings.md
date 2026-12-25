# Boundary 2 implementation findings

The Web CLJS host opens through `dao.nao.wgpu`. Flutter CLJD opens the same facade's native stream using eight lazy Dart FFI bindings. The Jolt adapter and the adapter-direct browser harness and conformance test retain their entry points. The Jolt batch wrapper passes its current `send!` and `configure!` into the shared core. Its `with-redefs` regression passed.

Flutter opens one offscreen context per session, loads the scene textures, and presents tight RGBA8888 readback through a managed `RawImage`. It releases replaced and unmounted images and disposes a decode that finishes after teardown. The software fallback is selected when the native library is unavailable. Flutter declares **8,388,608 bytes each** for `:max-fact-bytes` and `:max-retained-bytes`, with 64 entries and a 4,096-byte diagnostic limit. Its physical extent is capped at 1024 pixels per dimension. Each command's poll loop uses an 8,000 μs wall-clock deadline. An in-flight readback keeps its request identity across ticks, so a timed-out turn can finish without issuing a replacement readback.

The 800×800 Flutter test reproduced a `StackOverflowError` in Dart's regex engine while validating the Base64 readback fact. The scoped exception in `boundary.cljc` adds a CLJD-first validation arm with the same alphabet, padding and length rules. The shared batch core uses Dart decoding for validated CLJD readbacks. The live smoke test exercises an aligned 832×800 readback as a regression. Debug Flutter testing also observed individual synchronous render turns above 8 ms. The deadline bounds the polling loop between calls. Synchronous command preparation and processing a single native fact can exceed it.

## Verification

Raw command output is under `target/boundary2-verification/`.

| Lane | Output |
| --- | --- |
| `cljstyle check`, all touched Clojure files | `1 files formatted incorrectly` (exit 2). The only diff is the two pre-existing zero-argument definition layouts in `src/cljs/dao/postgraphics/web.cljs`, verified against HEAD. The two-line Web migration preserves those layouts. |
| `clj -M:kondo --lint`, same files | `errors: 0, warnings: 11`. Exit 2. The warnings are host-conditional facade vars and unused bindings or forms. |
| JVM, all five named suites | `Ran 93 tests containing 856 assertions.` / `0 failures, 0 errors.` |
| Node, focused Shadow compile and autorun with the Earth/Moon preload | `Ran 72 tests containing 681 assertions.` / `0 failures, 0 errors.` The effective run also included `boundary-test`. |
| CLJD aggregate, dylib absent | `00:00 +29: All tests passed!` |
| CLJD Earth/Moon compile, `--offline` | `Compilation succeeded - Easy peasy! 😎 @00:50:57` |
| Generated demo Dart analysis | `1 issue found.` Existing `package:flutter/material.dart` deprecation info. Exit 0. |
| Dart FFI analysis | `No issues found!` |
| Dart/macOS native smoke, prebuilt Metal dylib | `00:00 +1: All tests passed!` Real adapter name, submission and completion, offscreen clear and full-frame RGBA readback, and idempotent close. |
| Dart/macOS native smoke, library absent | `SKIP native WGPU smoke test: library unavailable` / `00:00 +1: All tests passed!` |
| Jolt batch test | Direct script loaded successfully. The repository runner executed `3` tests, `10082` assertions, `10082` pass, `0` fail, `0` error. |
| Jolt live batch check, prebuilt dylib | `P3U2_JOLT_CHECK` reached `:ready`, `:submitted`, `:completed`, `:presented`, `:readback-ready` and `:closed` in its full event trace. Exit 0. |
| Jolt macOS windowed demo | `EARTH_MOON_MAC frames=120 presented=120 skipped=0 occluded=0 avg-present-ms=26.883333333333333 pixel=PASS readback=offscreen-identical-scene hemisphere=PASS texture-tint=PASS textures=procedural` |
| Flutter/macOS 800×800 pixel and widget test, prebuilt dylib | `BOUNDARY2_FLUTTER_PIXEL_ORACLE {:texture-tint true, :pass? true, :shadow [2.5 3.739130434782609 17.17391304347826], :lit [29.78619153674833 77.4988864142539 129.61692650334075], :hemisphere true}` / `00:03 +1: All tests passed!` The temporary Flutter harness used the demo's renderer and widget, verified image replacement and unmount disposal, and passed decoded pixels to `session/capture-oracle`. |
| Flutter desktop launch | `✓ Built build/macos/Build/Products/Debug/cljd_datomworld.app`, Impeller Metal initialized, and Flutter synced to macOS. Exit 0. The launcher also reported `Failed to foreground app; open returned 1`. The verified pixel capture came from the Flutter widget harness above. |

The Dart commands unset the six proxy variables and set both bypass variables to `localhost,127.0.0.1,::1`. They used the pinned Flutter SDK, cached packages with offline resolution, and the generated ANTLR Dart recognizers already present from Boundary 1. The initial sandboxed Flutter test failed binding `127.0.0.1`, and the sandboxed native Jolt check reported that Metal found no adapters. The loopback and live Metal retries ran with local runtime access. The smoke aggregator added `test/cljd` through a temporary `-Sdeps` override because the repo's `:cljd` alias supplies `test` only. Jolt used the pinned toolchain and prebuilt GPU, crypto, file and SDL3 artifacts from the neighboring checkout through ignored build paths. The Node retry used JDK 21 after JDK 17 rejected Closure Compiler's class-file version 65.

`git diff --check` passed. `git status -sb --untracked-files=all` shows `?? lib/jolt_wgpu/ffi.dart`. `git check-ignore -v` reports `lib/cljd-out/` and `lib/antlr/` as ignored. The checkout still contains its pre-existing Boundary 1 edits and collaboration files.
