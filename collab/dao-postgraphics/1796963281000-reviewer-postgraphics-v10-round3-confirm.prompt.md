# Engineer confirmation — round 3 of the dao.postgraphics v10 merge-gate fixes

You are the engineer reviewer who reviewed the merge-gate fix diff and said CHANGES REQUESTED. The Architect adjudicated your review. Round 3 answers both. This round asks you to confirm it. You are cross-family to the fixer (codex gpt-6.2-sol) and to the Architect (glm-5.4). It is read-only: change nothing and run no mutating commands.

## Records

- Your review: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796961080000-reviewer-postgraphics-v10-merge-gate-fix-confirm.gemini-4-neon-xhigh.findings.md`.
- The Architect's adjudication: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796962207000-architect-postgraphics-v10-post-confirm-adjudication.glm-5.4.findings.md`. It upheld your MAJOR on the stencil-clipped post draw, approved sending your other findings as round 3, and withdrew its sign-off of the Flutter fix on source evidence. The macOS Flutter-GPU run gates the merge again unless the owner waives it.
- The fixer's report: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796962688000-graphics-engineer-postgraphics-v10-round3.gpt-6.2-sol.findings.md`.

## Subject

- Worktree, added to your workspace: `/Users/sto/workspace/wt-postgraphics-v10-mergefix`. Branch `fix/postgraphics-v10-merge-review`, HEAD `4148cad9`, which is the diff you reviewed, now committed. The round-3 delta is everything uncommitted on top: 15 modified files plus the new `.gitattributes`, +208/−57.
- A patch copy of the delta is at `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796963281037-orchestrator-postgraphics-v10-round3-fix.diff`.
- `native/` and `assets/shaders/simple_mesh.shaderbundle` are byte-identical to `4148cad9`.

## What round 3 did

| Item | Source | Change |
|---|---|---|
| 1 | Your MAJOR, upheld | A new capability `:stencil-clip-post`. `frame-supported?` refuses a clipped `:draw/post` unless the capability is explicitly `true`. The refusal runs before the old `(nil? caps)` shortcut. Only `web/gpu.cljs` advertises it. v10 §4.3 scopes the sentence and names the wire conflict. |
| 2 | Your MINOR, the stamp | The stamp covers the two sources, the bundle spec and the bundle. `bin/compile-shaders.sh` compiles to a temporary candidate, replaces the bundle only if it differs, and writes the stamp. The Dart test resolves paths through the package URI and tolerates CRLF in the stamp. `.gitattributes` pins LF for four files and marks the bundle binary. |
| 3 | Your MINOR, XR | The attachment preflight moved inside `:ready`, before the encoder is created. A missing `:depth-view` is rejected. The options docstring says an omitted `:depth-format` means `depth24plus`, valid only without stencil clipping. `native-presenter` guards a null depth texture. |
| 4 | Your MINOR, Canvas2D | Strokes under a singular 2D transform are elided. `singular-2d-transform?` moved from `draw.cljs` to `math.cljc`. The dash offset is normalized through a new public `dash-phase` in `path.cljc`. |
| 5 | Your NIT | `dash-phase` rejects a non-finite offset before the remainder, so a direct call with an infinite offset no longer loops. |
| 6 | Your NIT | The two v10 §6 citations are corrected. |

## Settled since your review

- **Dart on `4148cad9`.** You marked three findings as awaiting it. The orchestrator ran it: 17 namespaces, 340 tests, 0 failures, 126 s.
- **The Flutter GPU run.** You were right that lit Flutter 3D demos exist, and the orchestrator was wrong to say they did not. The run is in flight now, in a separate worktree. Its evidence is not in this brief. If it fails, that is a new finding and it comes back to you.

## What I need

1. **Per round-3 item, six rows:** RESOLVED, NOT RESOLVED or REGRESSED, with file:line and the test that pins it.
2. **Your original ten findings:** which now stand RESOLVED, and which remain proposed deferrals awaiting the owner's approval.
3. **New findings in the round-3 delta**, as BLOCKER, MAJOR, MINOR or NIT, with file:line, evidence and correction. Pay particular attention to:
   - (a) `frame-supported?` now refuses a clipped post draw even when the capability map is `nil`. Before, a `nil` map meant every frame was supported. Is that the right reading of the Architect's "an absent flag means false on every host"?
   - (b) `dash-phase` and its use in Canvas2D, including the doubling of odd-length dash arrays and the pattern total it is given.
   - (c) The moved `singular-2d-transform?`, and whether Canvas2D now elides exactly what the GPU path elides.
   - (d) `bin/compile-shaders.sh`: the temporary candidate, `CHECK_BUNDLE`, the stamp, `sha256sum` against `shasum`, and the exit trap.
   - (e) `repo-file` in the Dart test: the package-URI resolution and the CRLF tolerance.
   - (f) XR: the preflight inside `:ready`, the missing-depth rejection, and the documented default.
   - (g) `.gitattributes`: its scope, and what the `binary` mark does to a tracked file.
4. **Verdict:** APPROVED or CHANGES REQUESTED for merging this branch with Phases 3–5 into `master`, on the code. The Flutter run is a separate gate.

## Verification

Run by the fixer on the round-3 delta: `git diff --check` passed; cljstyle passed; kondo 0 errors and the 4 known warnings; `bb test:sub:clj dao.postgraphics` 14 namespaces, 328 tests, 0 failures; `bb test:sub:cljs dao.postgraphics` 17 namespaces, 398 tests, 0 failures; Jolt 9 namespaces 257 tests, 0 failures; `CHECK_BUNDLE=1 bin/compile-shaders.sh` reproduced the bundle byte for byte; headless Chrome 48 tests, 291 assertions, all passed.

The orchestrator is rerunning lint, JVM, CLJS, Jolt and the rebuilt browser test on the same frozen delta while you review. Those numbers are not in this brief. Any failure stops this review.

The orchestrator checked: `git diff --quiet -- native/` and the same for the bundle both exit 0; `shasum -a 256 -c` verifies all four stamp entries; `.gitattributes` names exactly five paths.

You do not need to rerun suites. Rely on these, or spot-check what you doubt.

## Output

The six-row table first, then the status of the original ten, then new findings by severity, then the verdict. State plainly anything you could not check. Keep it under 120 lines.
