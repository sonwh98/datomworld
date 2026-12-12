# Flutter GPU adapter fix — depth-stencil format and nil-tolerant state reads

You are the graphics engineer (`docs/agents/roles/graphics-engineer.md`) for a small, self-contained slice on `dao.postgraphics`. The owner has held the v10 merge until the Flutter GPU backend actually renders on macOS. The orchestrator reproduced the failure with a harness app and diagnosed it; this brief carries the full diagnosis. Your job is the minimal adapter fix. Keep it small.

## Where to work

- Worktree: `/Users/sto/workspace/wt-postgraphics-gpu-fix`
- Branch: `fix/postgraphics-flutter-gpu-depth` at `905d72bf` (current `master`).
- Touch only `src/cljd/dao/postgraphics/flutter/gpu.cljd`, and `test/dao/postgraphics/flutter_test.cljd` if you add a test.

## Hard constraints

- Do not commit, stage, stash, reset, or otherwise touch git state. Do not edit files outside this worktree.
- Do not add, move or delete anything under `.jolt/`.
- Do not change the shader bundle, the shader sources, `flutter.cljd`, `macos/Runner/`, or anything else. Enabling Flutter GPU for the harness run is the orchestrator's job, not this slice's.
- This file is ClojureDart (`.cljd`). It must keep compiling under `clj -M:clojuredart:cljd`.
- Do not run `flutter`, `dart`, or the Dart lane; the orchestrator runs those. Static checks only, as listed under Verification.

## Diagnosis, verified by the orchestrator

The harness app renders the shared earth-moon scene through `postgraphics-widget` with `:backend :gpu` on macOS, Flutter 3.47.8-stable, Flutter GPU enabled through the engine's `FLTEnableFlutterGPU` Info.plist key. The run aborts:

```
flutter: Paint failed: type 'Null' is not a subtype of type 'GpuContext' in type cast
-[MTLTextureDescriptorInternal validateWithDevice:]:1416: failed assertion `Texture Descriptor Validation
MTLTextureDescriptor has invalid pixelFormat (255).
'
Abort trap: 6
```

The crash report's faulting thread: `Metal -[MTLTextureDescriptorInternal validateWithDevice:]` ← `AGXMetalG13X -[AGXTexture init...]` ← `FlutterMacOS impeller::AllocatorMTL::OnCreateTexture` ← `FlutterMacOS InternalFlutterGpu_Texture_Initialize` ← Dart AOT frames of this adapter.

### Cause 1 — the depth format

`gpu.cljd`, around lines 392 to 398, creates the render target's depth texture with `gpu/PixelFormat.d24UnormS8Uint`. The engine maps that to `MTLPixelFormatDepth24Unorm_Stencil8`, which is **255**, and the macOS SDK declares that value `API_DEPRECATED("Use MTLPixelFormatDepth32Float_Stencil8 instead", macos(10.11, 27.0))` and `API_UNAVAILABLE(ios)`. Metal validation aborts the process on it. Facts checked:

- It is the only `d24UnormS8Uint` use under `src/cljd`.
- flutter_gpu's `PixelFormat` (Flutter 3.47.8, `bin/cache/pkg/flutter_gpu/lib/src/formats.dart`) provides `d32FloatS8UInt`, which maps to `MTLPixelFormatDepth32Float_Stencil8` (260), supported on Apple platforms; its counterparts on the other Impeller backends (`VK_FORMAT_D32_SFLOAT_S8_UINT`, `DXGI_FORMAT_D32_FLOAT_S8X24_UINT`, `GL_DEPTH32F_STENCIL8`) are equally universal.
- The pipeline carries no depth format: it is built with `(.createRenderPipeline ctx vert frag)` and the depth state is set on the render pass, so the texture format change is self-contained.

Required: use `gpu/PixelFormat.d32FloatS8UInt`. Update any adjacent comment that names the old format.

### Cause 2 — nil-intolerant reads of the GPU state

Before the abort, every frame logs `Paint failed: type 'Null' is not a subtype of type 'GpuContext' in type cast`. In `submit-gpu!` (around line 378) the state is read as:

```clojure
(let [state @gpu-state
      ^gpu/GpuContext context (:context state)
      ^gpu/RenderPipeline pipeline (:pipeline state)
      ^gpu/HostBuffer host-buffer (:host-buffer state)]
  (if (and context pipeline host-buffer) ...
```

Each type hint casts, and the cast throws on nil **before** the `if (and ...)` guard that exists precisely to tolerate the not-ready window while `ShaderLibrary.fromAsset` loads asynchronously. The same pattern is in `create-rgba-texture!` (around line 91): `^gpu/GpuContext context (:context @gpu-state)` followed by `(when context ...)`. The `init-gpu!` docstring says a still-nil `:context` is the intended "not ready" signal.

Required: make these reads nil-tolerant so the existing guards work as documented. A frame submitted before GPU init completes must be skipped, not throw. The minimal form is dropping or relocating the type hints; do not restructure `submit-gpu!`. Then scan the rest of `gpu.cljd` for other hinted reads of `gpu-state` fields that can be nil before ready, and fix only the same class. List what you found in the report.

## Tests

If you can pin the nil-tolerance contract without an engine — for example, `submit-gpu!` on a fresh (not-ready) `gpu-state` returns nil instead of throwing, in the style of the existing tests in `test/dao/postgraphics/flutter_test.cljd`, which run in the plain Dart lane — add that test. Check first how the existing tests handle `gpu-state`; if a meaningful unit test is not possible without a GPU context, say so in the report and the orchestrator's harness run will be the test. The depth-format change cannot be unit-tested without an engine; do not try.

## Verification — static only

Run these from the worktree and report real output. Put `export PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"` first.

1. `git diff --check`
2. `git status --short` — only the one or two files you were allowed to touch.
3. `cljstyle check src/cljd/dao/postgraphics/flutter/gpu.cljd` (and the test file if you changed it)
4. `clj -M:kondo --lint src/cljd/dao/postgraphics/flutter/gpu.cljd` (and the test file) — 0 errors, no new warning.

The orchestrator runs the Dart lane, rebuilds the harness app, and makes the macOS run.

## Report

Show the final code of each changed site. List any additional same-class fixes from your scan. Say what test you added, or why none was possible. Give the verification output.
