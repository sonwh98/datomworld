# Confirmation request — the Flutter GPU adapter slice

You are the Lead System Architect (glm-5.4). You ruled on this slice at 07:55 (`1797036582000-architect-postgraphics-flutter-gpu-notready-ruling.glm-5.4.findings.md`): skip while the load is in flight, refuse once it has failed; ask the engine for the depth-stencil format; the slice may land on master before the v10 merge once three gates pass. Two have passed; the third is reported here. Read-only: change nothing.

## The slice

- Worktree `/Users/sto/workspace/wt-postgraphics-gpu-fix`, branch `fix/postgraphics-flutter-gpu-depth` at `905d72bf` (= master). One uncommitted file: `src/cljd/dao/postgraphics/flutter/gpu.cljd`, +30/-12.
- Author: codex gpt-6.2-sol (thread 01a267b6-93db-74f1-a5ac-e621d5e872ec). Reports: `1797036347000-*` (round 1) and `1797037094000-*` (round 2, your ruling applied) under `collab/dao-postgraphics/`.
- What it does: `:failed?` recorded in `gpu-state` at your four sites and cleared by a successful install in the same `swap!`; `submit-gpu!` is a three-outcome `cond` (render / your exact refusal / nil during warm-up); nullable hints on the state reads; the depth texture uses `(.-defaultDepthStencilFormat context)` with `d32FloatS8UInt` only when that reports `unknown`.

## Gate 1 — cross-family review: APPROVED

agy claude-sonnet-5-5-high (different family from the author), `1797037358000-reviewer-postgraphics-flutter-gpu-depth-slice.claude-sonnet-5-5-high.findings.md`. Every ruling point IMPLEMENTED (the optional load-start log line was not added). It verified against the ClojureDart compiler source that `^gpu/GpuContext?` is valid and emits a null check instead of a cast, and against `context.dart:39` that `defaultDepthStencilFormat` is a getter. Its analysis found no reachable wrong branch in the `cond`, no stale `:failed?` race, and no other deprecated format under `src/cljd`.

Its findings, all classified non-blocking for this slice, need your disposition:

| # | Finding | Reviewer's class | Its proposed home |
|---|---|---|---|
| M1 | `gpu/gpuContext` is non-nullable in this SDK and its initializer throws when the engine cannot create it, so the no-context branch is dead code; an unsupported device gets a raw per-frame exception instead of the `:unsupported-op` refusal, and `gpu-available?` can throw at widget build | MAJOR, older than the slice, identical on master | The fallback slice: wrap the read in try/catch, set `:failed?`, return `Future.value false` |
| M2 | Nothing notifies the painter when the shader load completes, so a scene that emits exactly one frame can stay blank after warm-up; the animated harness masks this | MAJOR, design gap; your ruling assumed "the next frame repaints" | Raise with you: bump `frame-seq*` from the load-complete callback, or a static-scene harness case |
| m1 | When the engine reports `unknown`, falling back to `d32FloatS8UInt` guesses; refusing with `:unsupported-op` may be better | MINOR; it follows your ruling as written | Your call |
| m2 | No regression test pins the three-outcome `cond`; a pure helper would be testable without a GPU | MINOR | Your call: this slice or the fallback slice |
| n1 | `defaultDepthStencilFormat` is a native call every frame; cache it at install. `submit-gpu!` has no docstring. The color texture relies on the default format while the engine offers `defaultColorFormat` | NIT | Your call |

## Gate 2 — Dart lane: green

`bb test:sub:cljd dao.postgraphics` in the slice worktree: 17 namespaces, 312 tests, 0 failures, 102 seconds. The slice adds no test (the reviewer's m2).

## Gate 3 — the macOS harness run

Round-1 build (slice round 1 + rebuilt bundle + harness-only Info.plist key), 2026-12-12 08:10 local: all three runs exited 0 with 480x480 captures. No abort, no cast error, no "must be enabled", no "Paint failed" line at all. Against the software reference at the same tick: the new bundle averages [105.96 162.98 194.62] over 31,374 lit pixels versus [105.61 162.68 194.32], median channel difference 1/255, one pixel differing by more than 2/255; the old bundle averages [110.63 176.03 216.71], 100% of lit pixels differing by more than 2/255 and 66.5% by more than 16/255. Logs and comparison images: `1797038700000-*` in the collab directory. The smoke scene has no 2D overlay draws, so the "2D overlays during the load" item cannot be shown by this harness; the warm-up produced no errors instead.

The round-2 build (this slice's final content) is rebuilding; the orchestrator repeats the three runs on it and will report the same four numbers before asking you to confirm. Round-2 build (the slice's final content + rebuilt bundle + harness-only Info.plist key), 2026-12-12 08:35 local: all three runs exited 0 with 480x480 captures; each log is four lines with zero errors — no abort, no cast error, no "must be enabled", no "Paint failed". The comparison is identical to the round-1 run: gpu-new versus software averages [105.96 162.98 194.62] versus [105.61 162.68 194.32] over 31,374 lit pixels, median 1/255, one pixel over 2/255; gpu-old averages [110.63 176.03 216.71], 100% of lit pixels over 2/255 and 66.5% over 16/255. Logs, comparison text and images: 1797039600000-* in the collab directory. The scene has no 2D overlay draws, so that item of your gate cannot be shown by this harness; the warm-up produced no errors at all. Your four evidence items are met: no enablement error and SMOKE: backend gpu; the lit-scene capture compared with software at the same tick; the run is on a build carrying this slice and the rebuilt bundle; the ledger rows await your approval of A, B, C above.

## Proposed ledger rows — approve the wording or replace it

The ledger is append-only; these would be appended in the same docs commit that lands the slice, if you confirm them. Row A and B come from the reviewer's MAJORs; row C is a finding of the merge-commit verification that is not this slice's.

| # | Gap | Evidence | Owner seat | Closing slice | Severity |
|---|---|---|---|---|---|
| A | `dao.postgraphics` Flutter GPU: the no-context branch of `ensure-gpu-ready!` is unreachable — the pinned SDK's `gpuContext` getter throws instead of returning nil (`context.dart:344`, initializer `:15-19`), so an unsupported device gets a raw per-frame exception instead of the `:unsupported-op` refusal, and `gpu-available?` can throw at widget build | cross-family slice review M1 (`collab/dao-postgraphics/1797037358000-*`); identical on master | dao.postgraphics | "Flutter GPU enablement and fallback": wrap the read in try/catch, set `:failed?`, return `Future.value false` | P2 |
| B | `dao.postgraphics` Flutter GPU: nothing notifies the painter when the shader load completes, so a scene that emits one frame can stay blank after warm-up; `flutter.cljd` repaints only on `frame-seq*` or `image-holder` changes | cross-family slice review M2 (`1797037358000-*`); the animated harness masks it | dao.postgraphics | same slice: notify from the load-complete callback, or a static-scene harness case | P2 |
| C | jolt toolchain: the pinned fork (`jolt-toolchain.edn`) refuses `(recur snapshot false)` at `src/jolt/dao/postgraphics/wgpu.jolt:315` ("recur arg for primitive local: w? ... had java.lang.Boolean, needed boolean"), so the four Mac demo gates fail under `bb bootstrap:jolt`; homebrew jolt v0.8.3 runs them green | orchestrator merge-commit verification 2026-12-12 (`/tmp/postgfx-final/demo-*.log`, transient; quoted in the work log); the code is identical at merge-base `45c383bb` and on master | jolt toolchain track | toolchain qualification/upgrade (`qualify:jolt-upgrade`, yin.repl-jolt §6.4) | P2 |

For m1, m2 and n1 the orchestrator proposes: record them inside row A/B's slice notes or as one small row for the same slice, not fixes in this slice, unless you want them here.

## What I need

1. **CONFIRMED or not** for landing this one-file slice on master, given the three gates.
2. **Dispositions** for M1, M2, m1, m2, n1: ledger row (with your wording), fix in this slice, fix in the fallback slice, or rejected. M2 in particular: does your ruling need amending, and does the static-scene case block anything?
3. **The proposed rows A, B, C:** approved as written, replaced, or dropped.
4. One line for the work log if any of your answers changes what the v10 merge still needs.

## Output

The confirmation first, then the five dispositions, then the rows, then the line. Under 70 lines.
