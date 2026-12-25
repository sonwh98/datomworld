# Earth/Moon WebGPU boundary findings

The browser mounts a plain canvas and opens `dao.nao.wgpu/open-stream` when `navigator.gpu` is present. The Canvas2D widget is used when WebGPU is unavailable. The WebGPU host waits for the ready fact before installing the program, converts the Earth and Moon images and generated ring to RGBA bytes, and keeps one Earth/Moon frame in flight. It advances commands on GPU facts and correlates completion by queue sequence. Presentation replies require the browser handoff. The shared batch core retains the synchronous native entry point and exposes deferred frame settlement for the browser. Closing the session clears pending work and closes the GPU stream.

The runner was deleted, `ring-darkness` moved to the shared scene, and the touch scrub and reverse playback assertions now exercise the portable input runtime directly. At task start the smoke test was already at `test/dao/nao/wgpu/native_smoke_test.cljd` and `test/cljd/` was absent. Both aggregate runs below used that layout with the proxy variables unset and without any `-Sdeps` override.

## Verification

Raw output is in [the verification directory](../../target/boundary2-final/).

| Check | Result |
| --- | --- |
| `git grep earth-moon-runner src/ test/ demo/` | Empty stdout, exit 1, zero matches. |
| `cljstyle check` | Empty stdout, exit 0. The check excluded `src/cljs/dao/postgraphics/web.cljs`. |
| `clj -M:kondo --lint` | `linting took 1764ms, errors: 0, warnings: 7` (exit 2 for warnings). Five warnings are for host-conditional `gpu/open-stream` or `gpu/poll!` vars. The other two are unused `canvas` and `persistent-targets` bindings in the existing Postgraphics Web adapter. |
| JVM, seven requested namespaces | `Ran 104 tests containing 970 assertions.` / `0 failures, 0 errors.` |
| Shadow Node, JDK 21.0.12.1, Earth/Moon preload | `Ran 94 tests containing 899 assertions.` / `0 failures, 0 errors.` / `[:test] Build completed. (150 files, 10 compiled, 0 warnings, 11.45s)` |
| CLJD aggregate without dylib | `SKIP native WGPU smoke test: library unavailable` / `00:02 +41: All tests passed!` |
| CLJD smoke with the supplied dylib | `00:01 +1: All tests passed!` |
| CLJD Earth/Moon offline compile | `Compilation succeeded - All clear! 👌 @01:07:10` |
| Generated Earth/Moon Dart analysis | `1 issue found.` Existing `deprecated_member_use` info for `package:flutter/material.dart`, exit 0. |
| `git diff --check` | Empty stdout, exit 0. |
| `git status -sb` | [Exact output](../../target/boundary2-final/git-status.log). Changes remain in the worktree for review. |

## Live browser

Headless Chrome rendered the actual Earth/Moon component with WebGPU. The session loaded all three textures and reported four presented frames at 545×514. After a viewport resize, the configured canvas reached 445×426, the surface generation advanced from 1 to 2, and presentation continued. The test also exercised unmount, Canvas2D with `navigator.gpu` hidden, and a simulated missing adapter with WebGPU still advertised. In the last case the session closed with a logged failure and no uncaught exception. [Chrome log](../../target/boundary2-final/browser-smoke-final.log), [WebGPU screenshot](../../target/boundary2-final/browser-webgpu.png).

The full demo bundle also presented Earth/Moon frames and reconfigured on resize. It logged JavaScript parser-base reference errors in the linked Python and PHP ANTLR assets. The passing browser smoke used an isolated build of the same Earth/Moon component to exclude those unrelated namespaces.
