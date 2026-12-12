# Flutter GPU adapter fix, round 2 — apply the Architect's ruling

You are the graphics engineer who made the first cut of this slice (depth format plus nullable state reads). The Architect ruled on the two open points. Apply the ruling exactly. Keep it small.

## Where to work

Same as round 1: worktree `/Users/sto/workspace/wt-postgraphics-gpu-fix`, branch `fix/postgraphics-flutter-gpu-depth` at `905d72bf`, your round-1 edit uncommitted in `src/cljd/dao/postgraphics/flutter/gpu.cljd`. Touch only that file. Same hard constraints as round 1: no git state, nothing under `.jolt/`, no other file, no `flutter`/`dart` commands (the orchestrator runs those), static checks only.

## The ruling

`/Users/sto/workspace/datomworld/collab/dao-postgraphics/1797036662000-architect-postgraphics-flutter-gpu-notready-ruling.glm-5.4.findings.md` — read it. In short:

### 1. Not-ready semantics: skip while the load is in flight; refuse once a load has failed

Your round-1 `when` (silent skip) stays for the in-flight window only. Record the failure in `gpu-state` at the four places the Architect names:

- the no-context branch of `ensure-gpu-ready!` (`gpu.cljd`, around lines 235 to 237);
- the nil-library branch (around 243 to 246);
- the error handler (around 249 to 254);
- the missing-shader branch of `install-gpu-state!` (around 212).

Then `submit-gpu!` (around line 381) has exactly three outcomes:

1. state present: render, as now;
2. failure recorded in `gpu-state`: `(v/reject! :unsupported-op "Flutter GPU is not available; Canvas fallback is disabled")` — the exact refusal that round 1 removed;
3. otherwise (load not finished, not failed): return nil.

Optional, the Architect's words: one log line when a load starts, so the warm-up is observable without per-frame noise. Take it only if it is one line.

Explicitly out of this slice: the per-frame retry after a failure, and the painter's catch that turns the refusal into a log line. Do not touch them.

Choose the `gpu-state` field name yourself (`:failed?`, `:load-error`, or similar); keep the existing keys' meaning unchanged. Note that `ensure-gpu-ready!`'s docstring says a transient failure is retried by the next caller because `gpu-ready-future` is cleared on both success and failure — your failure record must not change that retry behaviour; it only tells `submit-gpu!` what to do about the frame it is holding. If recording the failure and keeping the retry contradict each other in the code as written, stop and say so in the report instead of choosing.

### 2. Depth format: ask the engine

Do not hardcode `d32FloatS8UInt`. The engine reports a supported format per device: `GpuContext.defaultDepthStencilFormat` — see `context.dart` lines 34 to 41 and the binding around 297 to 300 in `/Users/sto/.local/share/mise/installs/flutter/3.47/bin/cache/pkg/flutter_gpu/lib/src/context.dart`. Read those lines first and use the right ClojureDart accessor form for what it actually is (getter or method). Use its answer, and fall back to `gpu/PixelFormat.d32FloatS8UInt` only when it reports `gpu/PixelFormat.unknown`.

## Verification — static only

1. `git diff --check`
2. `git status --short` — only `gpu.cljd`.
3. `cljstyle check src/cljd/dao/postgraphics/flutter/gpu.cljd`
4. `clj -M:kondo --lint src/cljd/dao/postgraphics/flutter/gpu.cljd` — 0 errors; the file's two pre-existing `unused binding verts` warnings may remain, no new one.

## Report

Show the final code of every changed site: the `gpu-state` shape, the four failure-recording sites, the three-outcome `submit-gpu!`, and the depth-format lines. Say what accessor form `defaultDepthStencilFormat` has and what you called. Say whether the retry behaviour and the failure record coexist cleanly, or flag the contradiction. Give the verification output.
