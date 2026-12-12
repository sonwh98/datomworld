# Cross-family review — the Flutter GPU adapter slice

You are the engineer reviewer (`docs/agents/roles/reviewer.md` discipline: findings with file:line, evidence, and a correction each). The author is codex gpt-6.2-sol; you are cross-family to it. The Architect is glm-5.4. It is read-only: change nothing, run no mutating command, run no test suite.

## Background

The dao.postgraphics Flutter GPU backend has never executed on macOS. When the orchestrator finally ran it in a harness app (Flutter 3.47.8-stable, earth-moon scene through `postgraphics-widget`, `:backend :gpu`, engine enabled with the `FLTEnableFlutterGPU` Info.plist key), it aborted:

- Every frame: `Paint failed: type 'Null' is not a subtype of type 'GpuContext' in type cast`.
- Then SIGABRT inside the engine: `InternalFlutterGpu_Texture_Initialize → impeller::AllocatorMTL::OnCreateTexture → MTLTextureDescriptor has invalid pixelFormat (255)`.

255 is `MTLPixelFormatDepth24Unorm_Stencil8`: `API_DEPRECATED("Use MTLPixelFormatDepth32Float_Stencil8 instead", macos(10.11, 27.0))`, `API_UNAVAILABLE(ios)`. Evidence and crash report: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796986500000-orchestrator-postgraphics-v10-flutter-gpu-flagged-run.findings.md`.

The Architect ruled on the fix shape: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1797036582000-architect-postgraphics-flutter-gpu-notready-ruling.glm-5.4.findings.md`. Read it; the slice must implement it.

The author's two reports: `1797036347000-graphics-engineer-postgraphics-flutter-gpu-depth-fix.gpt-6.2-sol.findings.md` and `1797037094000-graphics-engineer-postgraphics-flutter-gpu-depth-fix-r2.gpt-6.2-sol.findings.md` in the same directory.

## Subject

- Worktree, added to your workspace: `/Users/sto/workspace/wt-postgraphics-gpu-fix`. Branch `fix/postgraphics-flutter-gpu-depth` at `905d72bf` (= current master). The whole slice is the uncommitted diff in `src/cljd/dao/postgraphics/flutter/gpu.cljd` (+30/-12): see it with `git diff`.
- The SDK to check interop against: `/Users/sto/.local/share/mise/installs/flutter/3.47/bin/cache/pkg/flutter_gpu/lib/src/` (`context.dart`, `formats.dart`, `texture.dart`).

## What the slice claims to do

1. Depth-stencil texture: ask the engine via `(.-defaultDepthStencilFormat context)`; use `d32FloatS8UInt` only when it reports `unknown`. Replaces the hard-coded `d24UnormS8Uint` (the only use under `src/cljd`).
2. Nullable type hints (`^gpu/GpuContext?` etc.) on the three `gpu-state` reads in `submit-gpu!` and the one in `create-rgba-texture!`, so the existing nil guards work instead of a cast throwing every frame during the async shader-library load.
3. `:failed?` recorded in `gpu-state` at the four failure sites the Architect named (no context; nil library; load error; missing shader entrypoints), cleared by a successful `install-gpu-state!`.
4. `submit-gpu!` is now a `cond` with three outcomes: render when ready; the exact previous `v/reject! :unsupported-op "Flutter GPU is not available; Canvas fallback is disabled"` when `:failed?`; nil otherwise (warm-up skip).

## What I need

1. **Does the diff implement the Architect's ruling?** One row per ruling point: IMPLEMENTED, DEVIATES (how), or MISSING.
2. **Correctness review of the diff itself**, in particular:
   - Is `^gpu/GpuContext?` valid ClojureDart nullable-hint syntax, and does it actually stop the cast on nil? Check how ClojureDart treats hinted lets (its docs are under `/Users/sto/.gitlibs/libs/sonwh98/ClojureDart/7d00ee2aa7fa9d990581e78ebc4a66b93cb70a31/doc/`).
   - Is `defaultDepthStencilFormat` a getter on `GpuContext` in the pinned SDK, making `(.-defaultDepthStencilFormat context)` right?
   - Concurrency: `gpu-state` is an atom; failure flags are set from Future callbacks while `submit-gpu!` reads a snapshot. Can a stale `:failed? true` persist after a successful retry, or a failure land after a successful install? Is either harmful?
   - The `cond` ordering: ready first, then `:failed?`, then nil. Any state combination that takes the wrong branch (e.g. partial state with `:failed? true`)?
   - Anything else in the file that still reads `gpu-state` with a non-nullable hint or uses a deprecated pixel format.
3. **New findings** as BLOCKER, MAJOR, MINOR or NIT, each with file:line, evidence and correction. Classify each: does it block landing this slice on master, or is it older/out-of-scope (the slice lands before the v10 merge; the v10 merge is held for it)?
4. **Verdict:** APPROVED or CHANGES REQUESTED for landing this slice on master.

## Verification status

Static only, by the author: `git diff --check` clean; cljstyle clean; kondo 0 errors and the file's two pre-existing warnings. The orchestrator is running the Dart lane and a macOS harness run in parallel with your review; their results are not in this brief. A finding that those runs would catch is still yours to raise from source.

## Output

The ruling-compliance table first, then the correctness answers, then findings by severity with their classification, then the verdict. State plainly anything you could not check. Keep it under 100 lines.
