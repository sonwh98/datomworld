# Flutter GPU flagged-run evidence — 2026-12-12 07:29 local (+0700), orchestrator

Completed-GMT: 2026-12-12 00:35 GMT
Coding-Agent: glm
Session-ID: not-applicable (interactive seat)

## What was run

The macOS smoke app built from `4148cad9` content (the runs remain valid for `28cc5cc2`/`f2a07f6d`: rounds 3 to 8 touched no shader source, the bundle, `src/cljd/dao/postgraphics/flutter/`, or any runner), with two harness-only changes that are not in any commit and die with the throwaway worktree:

1. `FLTEnableFlutterGPU = true` in the worktree's `macos/Runner/Info.plist`. The `--enable-flutter-gpu=true` argv route was tried first (06:42) and demonstrably does nothing on a directly launched Release binary: the engine kept printing "Flutter GPU must be enabled via the Flutter GPU manifest setting". The Info.plist key is the engine's documented macOS route and it worked: the enablement error is gone.
2. A fix to the harness capture code (`(.currentContext key)` compiled a getter as a call; now `(.-currentContext key)`).

Three runs: `gpu-new` (rebuilt bundle), `software`, `gpu-old` (pre-fix bundle swapped into the same app).

## Results

### gpu-new and gpu-old: identical crash, both bundles

```
flutter: SMOKE: backend gpu gpu-available true
flutter: Paint failed: type 'Null' is not a subtype of type 'GpuContext' in type cast
-[MTLTextureDescriptorInternal validateWithDevice:]:1416: failed assertion `Texture Descriptor Validation
MTLTextureDescriptor has invalid pixelFormat (255).
'
Abort trap: 6  (exit 134)
```

Crash report `cljd_datomworld-2026-12-12-072940.ips`, faulting thread com.apple.main-thread:

```
Metal      -[MTLTextureDescriptorInternal validateWithDevice:]
AGXMetalG13X  -[AGXTexture initWithDevice:desc:isSuballocDisabled:]
FlutterMacOS  impeller::AllocatorMTL::OnCreateTexture(impeller::TextureDescriptor const&, bool)
FlutterMacOS  InternalFlutterGpu_Texture_Initialize
App        (Dart AOT frames — the adapter's createTexture call)
```

### software: capture pipeline works, write blocked by the app sandbox

```
flutter: SMOKE: backend software gpu-available true
flutter: SMOKE: image 480x480
Unhandled Exception: PathAccessException: Cannot open file, path = '/tmp/postgfx-flutter-smoke/out/software.rgba' (OS Error: Operation not permitted)
```

`RepaintBoundary.toImage` succeeded (480x480). The Release app is sandboxed and cannot write `/tmp`. No capture file was produced by any run.

## Reading of the evidence

1. **The engine switch works via Info.plist**; the argv flag does not reach a directly launched Release binary.
2. **The rebuilt shader bundle is not implicated.** Old and new bundles crash identically, and no "Failed to load shader library" or "GPU shaders not found in bundle." line was printed, so `ShaderLibrary.fromAsset` had not reported a failure before the abort.
3. **The abort is inside the Flutter engine's flutter_gpu texture path**, reached from the adapter's `createTexture` call. `src/cljd/dao/postgraphics/flutter/gpu.cljd` is byte-identical between the merge-base `45c383bb` and the merge `f2a07f6d`; the only `src/cljd` file the branch changes is `flutter.cljd` (widget/painter, lighting). The `Null is not a subtype of GpuContext` paint error is the adapter's documented "not ready while the library loads" window, where the hinted binding `^gpu/GpuContext context (:context state)` casts nil instead of tolerating it.
4. **The Architect's four evidence items cannot be produced** (frames presenting, capture versus software) without changing the adapter or the engine interaction. That is the "Flutter GPU enablement and fallback" slice, not this merge. One hypothesis worth testing in that slice: the adapter calls `(.createTexture ctx StorageMode.hostVisible w h)` with no pixel format; if Flutter 3.47.8's flutter_gpu needs an explicit `pixelFormat`, the uninitialized 255 would explain the assert.
5. The crash predates the merge in the sense that the crashing code and call pattern are identical on master; nobody has executed this path on macOS before today, per the ledger row "no automated lane executes the Flutter GPU backend on any platform".

## Artifacts

- `/tmp/postgfx-flutter-smoke/out/run-driver2.log`, `gpu-new.log`, `gpu-old.log`, `software.log` (transient; the two GPU logs are quoted in full above).
- Crash reports: `~/Library/Logs/DiagnosticReports/cljd_datomworld-2026-12-12-072940.ips` and `-073020.ips`.
- The earlier argv-flag run of 06:42 is archived at `collab/dao-postgraphics/1796979529000-orchestrator-postgraphics-v10-flutter-gpu-first-run.stdout.log`.
