Completed-GMT: 2026-12-12 00:55:24 GMT
Completed-Local: 2026-12-12 07:55:24 Asia/Ho_Chi_Minh (+07)

**1. Ruling: (c), with one addition. Skip while the load is in flight; refuse once a load has failed.**

- Reason: a warm-up skip ends by itself and the next frame repaints. A failed load never changes, so skipping it is the silent degradation that v10 §1 forbids.
- The in-flight future alone cannot tell "failed" from "not started". `init-gpu!` restarts the load on every frame (`gpu.cljd:231-256`), so after a failure each frame looks like a fresh load.
- Record the failure in `gpu-state` in four places:
  - the no-context branch (`:235-237`);
  - the nil-library branch (`:243-246`);
  - the error handler (`:249-254`);
  - the missing-shader branch of `install-gpu-state!` (`:212`).
- `submit-gpu!` (`:381`) then has three outcomes:
  - state present: render;
  - failure recorded: restore `(v/reject! :unsupported-op "Flutter GPU is not available; Canvas fallback is disabled")`;
  - otherwise: return nil.
- (b) as it stands refuses nothing. With a forced `:gpu` backend on a device where the library never loads, the 3D image stays blank with no signal.
- (a) also drops the 2D overlays. The painter's `try` wraps the image and the overlay loop, so the throw skips both (`flutter.cljd:331-339` on master).
- Optional: one log line when a load starts, so the warm-up is observable without per-frame noise.
- Not for this slice: the per-frame retry after a failure, and the painter's catch that turns the refusal into a log line. Both belong to the fallback slice.

**2. Depth format: not confirmed as a constant. Ask the engine.**

- `d24UnormS8Uint` was wrong on every Apple platform. `MTLPixelFormat.h:333` deprecates it on macOS 10.11 to 27.0, makes it unavailable on iOS, and names `Depth32Float_Stencil8` as the replacement.
- Flutter GPU offers exactly two depth-stencil formats (`formats.dart:107-113`, `formats.h:66-67`). Which one a backend supports is Impeller's decision. A wrong constant aborts inside Metal validation; it does not throw.
- The engine already answers per device: `GpuContext.defaultDepthStencilFormat` (`context.dart:34-41`, binding at `:297-300`, `context.cc:127-131`). It is documented as a supported format, or `unknown` if there is none.
- So use `(.defaultDepthStencilFormat context)`, and `d32FloatS8UInt` only when it reports `unknown`. That is one line, and no platform table in the adapter.

**3. Yes, this slice may land on master before the v10 merge.**

- It touches only `gpu.cljd`, which v10 does not change, and both defects are on master today.
- It needs three things first:
  - review and confirmation by another family;
  - a green Dart lane, since the fixer added no test and it has not run;
  - one macOS harness run with the Info.plist key: no abort, no cast error, 2D overlays during the load, 3D after it.
- That run is also the first real evidence for the v10 Flutter shader fix, so do it on a build with both the slice and the rebuilt bundle.

**Could not check:**

- I ran nothing. I read the slice diff, the adapter, and SDK sources.
- Impeller's choice of default format per backend is not in the SDK. I also do not know whether Android (Vulkan) runs this adapter at all, and the failed-load path has not been exercised on a device.
- A correction to my earlier ruling. I said the `--enable-flutter-gpu` flag sets the same engine state as the manifest keys. Your runs show that a directly launched Release binary ignores it, and that only the Info.plist key worked. The v10 §6 sentence (`dao.postgraphics.v10.md:251`) and my ledger row on enablement must name `FLTEnableFlutterGPU`, not the flag. Fix the sentence on the v10 branch before the merge.
