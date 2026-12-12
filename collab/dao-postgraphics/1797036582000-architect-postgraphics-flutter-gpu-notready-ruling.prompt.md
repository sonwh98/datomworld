# Ruling needed — not-ready semantics of the Flutter GPU submit path

You are the Lead System Architect (glm-5.4). The owner held the v10 merge and asked for the Flutter GPU adapter to be fixed first. A slice is now in flight on branch `fix/postgraphics-flutter-gpu-depth` (worktree `/Users/sto/workspace/wt-postgraphics-gpu-fix`, base `905d72bf` = master). One design question needs your ruling before review. Read-only: change nothing.

## The crash and its fix

The harness run of 2026-12-12 07:29 (+0700) aborted inside the engine: `InternalFlutterGpu_Texture_Initialize → impeller::AllocatorMTL::OnCreateTexture → MTLTextureDescriptor has invalid pixelFormat (255)`. 255 is `MTLPixelFormatDepth24Unorm_Stencil8`, which the SDK marks `API_DEPRECATED("Use MTLPixelFormatDepth32Float_Stencil8 instead", macos(10.11, 27.0))` and `API_UNAVAILABLE(ios)`. Evidence: `collab/dao-postgraphics/1796986500000-orchestrator-postgraphics-v10-flutter-gpu-flagged-run.findings.md`.

The fixer (codex gpt-6.2-sol, report `1797036347000-graphics-engineer-postgraphics-flutter-gpu-depth-fix.gpt-6.2-sol.findings.md`) changed, in `src/cljd/dao/postgraphics/flutter/gpu.cljd` only:

1. The render-target depth texture from `gpu/PixelFormat.d24UnormS8Uint` to `d32FloatS8UInt` — `MTLPixelFormatDepth32Float_Stencil8` on Metal, and `D32_SFLOAT_S8_UINT` / `D32_FLOAT_S8X24_UINT` / `DEPTH32F_STENCIL8` on the other Impeller backends. It is the only use of the old format under `src/cljd`.
2. The nil-intolerant type hints (`^gpu/GpuContext` and friends) that threw a cast error before the guards that exist to tolerate the not-ready window, to nullable hints (`^gpu/GpuContext?`).

## The question

Change 2 also replaced the not-ready branch of `submit-gpu!`:

```clojure
;; before
(if (and context pipeline host-buffer)
  (let [...] ... (.asImage texture))
  (v/reject! :unsupported-op "Flutter GPU is not available; Canvas fallback is disabled"))

;; after
(when (and context pipeline host-buffer)
  (let [...] ... (.asImage texture)))
```

So a frame submitted while the shader library is still loading — or forever, on a device where it never loads — now returns nil and paints no 3D image (2D overlays still paint), instead of rejecting the frame explicitly. The orchestrator's brief steered the fixer here by describing the intended behaviour as "skipped, not thrown"; that description was the orchestrator's error, and the question is yours now.

v10 §1 requires explicit refusals and no silent degradation. The `init-gpu!` docstring calls a still-nil `:context` "the pre-existing not-ready signal". The ledger already carries a P2 row that the painter turns a GPU failure into one log line per frame with no refusal and no software fallback.

Options:

- **(a)** Keep `v/reject!` (restore the else branch). Explicit; every frame during the async load window logs a refusal through the painter's catch.
- **(b)** Keep the fixer's `when` — silent skip. Quiet during the load window; a forced `:backend :gpu` on a device where the library never loads paints nothing with no refusal at all.
- **(c)** Distinguish the two: skip while the load is in flight (`gpu-ready-future` non-nil), reject once the load has definitively failed.
- **(d)** Something else you prefer.

Also confirm, if you can from source: is `d32FloatS8UInt` the right single format for every backend this adapter can meet, or do you want a per-platform choice?

## What I need

1. The ruling: (a), (b), (c) or (d), with one line of reasoning.
2. The depth format: confirmed, or what you want instead.
3. Whether this slice may land on master before the v10 merge once reviewed and confirmed, as the owner directed.

## Output

Three answers, then anything you could not check. Under 40 lines.
