# Rulings needed: Flutter GPU is not enabled on macOS, and the finder's closure pass

You are the Lead System Architect for the dao.postgraphics v10 merge gate (glm-5.4). You gave the merge-head sign-off with conditions and you adjudicated the cross-family review. Two things need a ruling. This is read-only: change nothing.

## Records

All under `/Users/sto/workspace/datomworld/collab/dao-postgraphics/`:

- Your adjudication: `1796962207000-architect-postgraphics-v10-post-confirm-adjudication.glm-5.4.findings.md`. You upheld the MAJOR on the clipped post draw, approved round 3, and withdrew your source-evidence sign-off of the Flutter fix. The macOS Flutter-GPU run gates the merge again unless the owner waives it.
- Round-3 confirmation, APPROVED on the code with one MINOR and four NITs: `1796963281000-reviewer-postgraphics-v10-round3-confirm.gemini-4-neon-xhigh.findings.md`
- Round 4, all five of those closed: `1796979603000-graphics-engineer-postgraphics-v10-round4.gpt-6.2-sol.findings.md`
- The finder's closure pass: `1796980200000-reviewer-postgraphics-v10-finder-closure.gpt-6.2-astra.findings.md`

## State

Branch `fix/postgraphics-v10-merge-review`, HEAD `4148cad9`, worktree `/Users/sto/workspace/wt-postgraphics-v10-mergefix`. Rounds 3 and 4 are uncommitted on top. Round 5 is in flight with the same engineer (codex gpt-6.2-sol). Nothing is merged and nothing was pushed to `master`.

## Question 1 — I dispatched round 5 without waiting for you. Confirm or overrule.

The finder (codex gpt-6.2-astra) reviewed the whole fix read-only. It marked all six of its original MAJORs CLOSED, each with the test that pins it, and returned CHANGES REQUESTED with three new MAJORs and one MINOR:

| # | Finding | Introduced by |
|---|---|---|
| A | `check-dash-pattern!` accepts `[1.0e308 1.0e308]`: the sum is infinite, so the minimum-period check passes. On Canvas2D the stroke then calls `dash-phase`, which since round 4 rejects a non-finite period. That throws inside `paint`, after the frame image was blitted and before the matching restore. | Round 4 |
| B | Canvas2D paints one image for a 2D draw with `:instances []`. WebGPU elides it and a test pins it as a no-op. | Earlier, in the painter that rounds 3 and 4 touched |
| C | `apply-clips!` on Canvas2D traces a stencil clip with a near-singular matrix, where WebGPU emits no stencil vertices. Screen-space text has no glyph model matrix, so the round-4 guard does not elide it. | Earlier, same painter |
| D | The XR preflight accepts an eye target that has a `:depth-view` and no `:view`. | Round 3 |

I checked each against the source before sending it. Round 5 fixes all four: reject a non-finite effective period at validation, elide the empty-instance draw on Canvas2D, make the Canvas2D clip empty for a near-singular clip matrix, reject a missing `:view` in the preflight. My reasons for not waiting: A is a regression from a round you have not seen; B and C are elision parity in the painter whose parity the round-3 reviewer required; each is a few lines; and all of it is uncommitted and reversible.

Tell me whether all four belong in this gate, or whether any should be ledgered instead.

## Question 2 — the macOS Flutter-GPU run cannot pass as the repository is

### What happened

The owner stopped the run after its first few seconds, but the app had already painted. Its log is `/tmp/postgfx-flutter-smoke/out/gpu-new.log`:

```
[IMPORTANT:flutter/shell/platform/embedder/embedder_surface_metal_impeller.mm(53)] Using the Impeller rendering backend (MetalSDF).
flutter: SMOKE: backend gpu gpu-available true
flutter: Paint failed: Exception: Flutter GPU must be enabled via the Flutter GPU manifest setting. This can be done either via command line argument --enable-flutter-gpu or by adding the FLTEnableFlutterGPU key set to true in the Info.plist
```

The last line repeats for every frame. The app was built from `4148cad9` with the rebuilt shader bundle. It never reached the bundle.

### Why, checked against the source

- Flutter 3.47.8's engine refuses a default Flutter GPU context unless the host enabled it. The message is in `bin/cache/pkg/flutter_gpu/context.cc` of the Flutter install. It names three ways: the command-line argument `--enable-flutter-gpu`, the `FLTEnableFlutterGPU` key in `Info.plist` on iOS and macOS, and the `io.flutter.embedding.android.EnableFlutterGPU` metadata key on Android.
- The repository sets only the Android key: `android/app/src/main/AndroidManifest.xml:47`, since commit `c24678ec`. There is no such key in `macos/Runner/Info.plist` or `ios/Runner/Info.plist`, and no engine switch in the Linux or Windows runners. Nothing under `docs/` or `collab/` mentions it.
- `gpu-available?` in `src/cljd/dao/postgraphics/flutter/gpu.cljd:180` is `(and (some? gpu/gpuContext) (not (is-emulator?)))`. It is identical on `master` and on the branch, and it is true on this Mac.
- `resolve-backend-mode` turns the widget's default `:auto` into `:gpu` when that is true.
- The painter catches the exception at `src/cljd/dao/postgraphics/flutter.cljd:436`, prints `Paint failed`, and paints nothing else for that frame.

So in a macOS app built from the repository as it stands, `postgraphics-widget` on its default backend paints nothing. I expect the same on iOS, Linux and Windows, since none enables the switch, but I have run only macOS. The macOS `Info.plist`, the Android manifest and both demo files are identical on `master` and on the branch. I have not run an app built from `master`, so "this predates the v10 branches" is an inference from identical manifests and an identical `gpu-available?`, not an observation.

Two consequences:

1. The evidence you required for the Flutter fix (the demo on the GPU backend with the rebuilt bundle, the shader library loading, frames presenting, and a capture against the software backend at the same tick) cannot be produced without enabling Flutter GPU for the macOS app.
2. The rebuilt lit shader, which is the whole Flutter fix, is unreachable in the macOS app as configured. It is reachable today only on Android.

### Options

- **A. Harness only.** Launch the verification app with `--enable-flutter-gpu`, change no repository file, and produce the evidence you asked for. Ledger the platforms that do not enable the switch.
- **B. Enable it in this merge.** Add `FLTEnableFlutterGPU` to `macos/Runner/Info.plist`, and the equivalent for iOS, Linux and Windows. That changes what every desktop app built from this repository does by default, so it needs the owner's approval. Then run the real gate.
- **C. Both.** A now for the gate, B as its own slice with its own review.
- **D. The owner waives the run.**

I have not verified that launching the packaged macOS app with `--enable-flutter-gpu` works. The engine message says it does.

### What I need

1. Which option you recommend to the owner, and why.
2. Under option A, does a run with the harness flag satisfy your condition, or does the gate need the repository's own configuration?
3. Is enabling Flutter GPU on the other platforms inside v10's scope (a Phase 5 platform gap), or a separate track?

## Question 3 — ledger rows you want from this

Give me the gap, the owner seat and the severity for each row you want. My drafts:

| Gap | My severity |
|---|---|
| Flutter GPU is enabled only on Android. On macOS, and by inference on iOS, Linux and Windows, `postgraphics-widget` on its default backend selects `:gpu` and paints nothing, logging `Paint failed` every frame. The Flutter demos do not render there. | P1 |
| The same `gpu-available?` reports true when the engine has not enabled Flutter GPU, so `:auto` cannot fall back to software. | P2, or part of the row above |

One more observation, for you to say whether it needs a row: the default Flutter app entry `datomworld.demo.main` does not compile in a fresh worktree. `yang.python.antlr.parser` requires the generated Dart parser, which exists only after `bb gen:antlr`. With that step run first, the default app compiled on the branch in 44 seconds, so this is unrelated to v10 and documented in the namespace's own docstring.

## Output

Answer the three questions in order. Say plainly anything you could not check. Keep it under 100 lines.
