I'll start with the ruling, the diff and the author's reports.
# Review: Flutter GPU adapter slice (`fix/postgraphics-flutter-gpu-depth`, uncommitted `gpu.cljd`, +30/-12)

I changed nothing and ran no tests. I read the diff, the full `gpu.cljd`, the pinned SDK (`context.dart`, `formats.dart`, `shader_library.dart`), the ClojureDart compiler and the painter in `flutter.cljd`.

## 1. Ruling compliance

| # | Ruling point | Status | Evidence |
|---|---|---|---|
| 1 | Skip while a load is in flight, refuse once a load has failed | IMPLEMENTED | `submit-gpu!` cond: ready, then `:failed?`, then nil (`gpu.cljd:390-458`). |
| 2a | Record failure: no-context branch | IMPLEMENTED, but unreachable in this SDK (finding M1) | `:241-244` |
| 2b | Record failure: nil library | IMPLEMENTED | `:250-254` |
| 2c | Record failure: error handler | IMPLEMENTED | `:257-262` |
| 2d | Record failure: missing shader entrypoints | IMPLEMENTED | `:217-218` |
| 3 | Refusal is exactly the old `v/reject! :unsupported-op "Flutter GPU is not available; Canvas fallback is disabled"` | IMPLEMENTED | The string is byte-identical to master (`:455-456`). |
| 4 | Depth format from `defaultDepthStencilFormat`, `d32FloatS8UInt` only when `unknown` | IMPLEMENTED | `:402-412` |
| 5 | Optional: one log line when a load starts | MISSING (optional) | None added. |
| 6 | Not for this slice: per-frame retry, painter catch | RESPECTED | Neither is touched. |
| 7 | Landing preconditions: cross-family review, green Dart lane, one macOS harness run | OPEN | This review covers the first. The other two are the orchestrator's runs, and no test was added. |

## 2. Correctness answers

- **`^gpu/GpuContext?` syntax:** valid. The compiler's `non-nullable` strips a trailing `?` and resolves the class with `:nullable true` (`compiler.cljc:452-456`, `:550`).
- **Does it stop the cast on nil:** yes. The old hint produced the observed `'Null' is not a subtype of 'GpuContext' in type cast`. For a dynamic value hinted nullable, the compiler's `magicast` branch emits `if (null != e) e as GpuContext else nil` (`compiler.cljc:1744-1752`). The hinted lets therefore bind nil safely.
- **Uses of the nullable locals inside the render branch:** these compile. `emit-dot` casts the object to its non-nullable type before the call (`compiler.cljc:2015, 2045`). The `and` guard makes that cast safe, as it does for the `RenderPipeline` and `HostBuffer` arguments to `render-mesh-gpu!` and `render-lines-gpu!`.
- **`defaultDepthStencilFormat`:** it is a getter on `GpuContext`, `PixelFormat get defaultDepthStencilFormat` (`context.dart:39`). It returns `unknown` when no format fits (`:37-38`), so `(.-defaultDepthStencilFormat context)` is right. `d32FloatS8UInt` is spelled correctly (`formats.dart:113`).
- **Stale `:failed? true` after a retry:** no. `install-gpu-state!` publishes the handles and `:failed? false` in a single `swap!` (`:211-216`). A frame never sees one without the other.
- **Failure landing after a successful install:** no. Failure sites only run while `:context` is nil, since `ensure-gpu-ready!` returns early otherwise (`:237`). Loads are serialised through `gpu-ready-future`, and Dart is single-isolate. The retry sequence is failure, `:failed?` stays true, a retry runs, then success clears it.
- **Is the retry window harmful:** no. Frames keep refusing until a retry succeeds. That is the ruled behaviour and the author documented it. The per-frame retry itself is out of scope.
- **`cond` ordering:** no wrong branch is reachable. A partial state cannot occur, because the handles are written in one `swap!`. State handles are non-nil together with `:failed? true` only if a success is followed by a failure, which cannot happen. After a hot reload, a `defonce` atom without the key reads as nil, which is falsy, so it is fine.
- **Other reads and pixel formats:** `create-rgba-texture!:95` is hinted nullable, and `:194` takes a non-nullable param only after a nil check. No other `d24` or deprecated format exists under `src/cljd`. The only other `PixelFormat` is `ui/PixelFormat.rgba8888` in `canvas.cljd:134`, which is Dart UI and not Metal.

## 3. Findings

**M1 (MAJOR, older, non-blocking): the "no context" site is dead code, and the unsupported-device path never refuses.**
- Evidence: in the pinned SDK, `final GpuContext gpuContext = GpuContext._createDefault();` is non-nullable (`context.dart:344`), and its initializer throws `Exception(error)` (`:15-19`) when the engine cannot initialise it.
- Consequence: `(nil? ctx)` at `gpu.cljd:241` is never true. The read at `:240` throws synchronously out of `ensure-gpu-ready!`.
- Effect on `submit-gpu!`: the throw escapes `init-gpu!` before `:failed?` is set. The painter logs a raw `Paint failed: Exception: …` every frame, not the `:unsupported-op` refusal.
- Effect on `create-rgba-texture!`: a function documented to return a Future throws synchronously. `gpu-available?` (`:190`, called at `flutter.cljd:408`) throws at widget build under `:auto`.
- Not silent, and identical to master, so it does not block this slice.
- Correction: wrap the `gpu/gpuContext` read in `try`/`catch`, set `:failed?` and return `Future.value false`. Do the same in `gpu-available?`. Put this in the fallback slice.
- Not checked: the engine's behaviour when `FLTEnableFlutterGPU` is absent (`context.cc` is not in the SDK).

**M2 (MAJOR, design gap, non-blocking): a static scene can stay blank after warm-up.**
- Evidence: the nil path only ends when something repaints. The painter repaints on `frame-seq*` or `image-holder` changes (`flutter.cljd:445`), and nothing notifies it when shader load completes.
- Consequence: a scene that emits one frame in `:on-bind` paints nil once and never retries. The animated earth-moon harness will mask this.
- Correction: bump `frame-seq*` or notify the widget from the load-complete callback, or at least add a static-scene case to the harness run. Raise it with the Architect, since the ruling assumed "the next frame repaints".

**m1 (MINOR, non-blocking): the `unknown` fallback guesses a format.**
- `d32FloatS8UInt` is used when the engine reports no supported depth-stencil format (`:409-412`).
- Where `unknown` really means none, this may throw or abort as the old constant did.
- It follows the ruling. Consider refusing with `:unsupported-op` instead.

**m2 (MINOR, non-blocking): no regression test.**
- The Architect required a green Dart lane, and nothing exercises the nil guard or the three-way `cond`.
- A pure helper such as `(gpu-outcome state)` would be testable without a GPU.

**n1 (NIT):**
- `defaultDepthStencilFormat` is a native call made every frame (`:402`). Cache it in `gpu-state` at install.
- `submit-gpu!` has no docstring, so the three outcomes are undocumented.
- The color texture relies on the default `r8g8b8a8UNormInt` (`:398-401`) while the engine offers `defaultColorFormat` (`context.dart:24`). Metal accepts it, so this is only a symmetry note.

## 4. Could not check
- Everything dynamic: the Dart lane, the harness, Impeller's per-backend default depth format, and whether the render pipeline takes its depth format from the attachment.
- The M1 behaviour when the engine flag is absent.
- Per-frame texture allocation in `submit-gpu!`, which is older and out of scope.

## 5. Verdict
**APPROVED** for landing on master, conditional on the Architect's two remaining gates: a green Dart lane and one macOS harness run with the Info.plist key (no abort, no cast error, 2D overlays during the load, 3D afterwards).

M1 and M2 are older or design-level and non-blocking. Hand them to the fallback slice and the Architect.


---
Session-ID: agy claude-sonnet-5-5-high conversation f587237d-7042-4200-b5e4-ca23850a5948
