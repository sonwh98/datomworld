# Architect sign-off — merge head for Phases 3–5

You are the Architect for the `dao.postgraphics` v10 track (`docs/agents/roles/architect.md`), resuming your own session. Your sign-off of 2026-12-11 covers `3932e691`. The head that would merge into `master` is that plus the fix diff, and you listed "the merged head needs its own sign-off" as your first merge risk. This round asks for that sign-off. It is read-only: change nothing.

## What would merge

- `3746f1b0`, your seven tail items as doc markers, on branch `fix/postgraphics-v10-merge-review`.
- The uncommitted fix diff on top of it, in `/Users/sto/workspace/wt-postgraphics-v10-mergefix`: 19 modified files plus the new `assets/shaders/simple_mesh.shaderbundle.sha256`, +410/−116.
- A patch copy is at `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796961060641-orchestrator-postgraphics-v10-merge-gate-fix.diff`. The shader bundle shows there only as "Binary files differ". For whole files, read them in the worktree by absolute path.
- `native/` and `src/cljs/dao/postgraphics/web/wgsl.cljs` are byte-identical to `3746f1b0`.

## How the diff answers the two reviews

The reviews: Phases 3–4, `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796957979876-reviewer-postgraphics-v10-phase3-4-merge-review.gpt-6.2-astra.findings.md`. Phase 5, `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796957979875-reviewer-postgraphics-v10-phase5-merge-review.claude-sonnet-5-5-high.findings.md`.

The fixer's reports: round 1 at `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796958329385-graphics-engineer-postgraphics-v10-merge-review-fixes.gpt-6.2-sol.findings.md`. Round 2 at `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796960240000-graphics-engineer-postgraphics-v10-round2-corrected.gpt-6.2-sol.findings.md`.

| Finding | State |
|---|---|
| astra 1, 2, 4, 5, 6 | Fixed in round 1 |
| astra 3 | First half fixed in round 2 as your object-identity memo, with tests. Second half deferred to the ledger as a producer contract violation |
| Phase 5 MAJOR, Flutter light colour | Shader line, rebuilt bundle, SHA-256 source stamp with a Dart test, v10 §6 names both Flutter paths. Source-verified only |
| Phase 5 MINOR 1, depth remap | Documented in v10 §6; removal deferred to "native depth contract" |
| Phase 5 MINOR 2, float-target colour | Deferred; no code change. Your ruling arrived after I had sent it to the fixer, so I stopped the fixer and backed that work out. It is saved as a patch for the slice |
| Phase 5 NIT, demo zero-light | Fixed by reuse of `packed-lighting-block`, with a byte-level equivalence test against the previous packer |

## Your four merge risks, as they stand

1. **Its own sign-off and engineer review.** This round is the sign-off. A cross-family engineer, Gemini 4 Neon on agy, is reviewing the same frozen diff now. The Claude reviewer hit its five-hour usage limit. If that review is not clean, you will get its findings before anything merges.
2. **A real Chrome/WebGPU smoke.** Done. The browser-test build of the two web namespaces, compiled by the orchestrator from the final sources, passes in headless Chrome 158 with `--enable-unsafe-webgpu` on the Apple Metal adapter (`vendor=apple architecture=metal-3`): 46 tests, 270 assertions, including stencil pixel readbacks inside and outside the clip for a triangle, a line and a post draw. Not covered: a real WebXR session. The XR preflight test uses a fake `XRGPUBinding`.
3. **The merge result is untested.** It stays that way until the lanes and the Mac demo gates run on the merge commit itself, before the push. That is a condition of the merge, not of this sign-off, unless you want it otherwise.
4. **Dart on the final head.** Run by the orchestrator on the fix diff: 17 namespaces, 340 tests, 0 failures, 126 s. The Dart lane runs again on jupiter for the merge commit.

## Things to weigh

- **The Flutter fix has no GPU run.** You required one macOS Flutter-GPU run with a non-white light. It needs a harness that does not exist: all five Flutter demos are 2D, and no test executes GLSL. The orchestrator put the choice to the owner: merge on source evidence and record the gap in the ledger, or build the harness first. The owner has not answered.
- **Three deferrals are not yet approved by the owner.** The float-target colour item, the depth-remap removal, and the geometry-cache half of astra 3. The orchestrator's role needs user approval for deferrals. No ledger row is written yet.
- **One behaviour change is more than a repair.** `draw/post` under stencil clipping was rejected and is now accepted: the guard is gone from `lowering.cljc`, and v10 §4.3 has a new line.

## Verification

Run by the orchestrator on the final fix diff.

| Check | Result |
|---|---|
| kondo | 0 errors, the 4 known warnings |
| cljstyle, `git diff --check` | clean |
| `bb test:sub:clj dao.postgraphics` | 14 namespaces, 326 tests, 0 failures |
| `bb test:sub:cljs dao.postgraphics` | 17 namespaces, 394 tests, 0 failures |
| `bb test:sub:cljd dao.postgraphics` | 17 namespaces, 340 tests, 0 failures |
| Jolt dispatch check | passed on Metal |
| Jolt, 9 namespaces | 255 tests, 52,538 assertions, 0 failures, 0 errors |
| Browser test from the final sources | all passed, 46 tests, 270 assertions, real WebGPU on Metal |
| `shasum -a 256 -c assets/shaders/simple_mesh.shaderbundle.sha256` | both sources OK |
| Bundle provenance | the bundle equals an independent rebuild of the edited `.frag` with Flutter 3.47.8-stable's `impellerc`, and the unchanged source reproduces the previously committed bundle byte-for-byte |

Not run: the Metal probe (native code is byte-identical), the Mac window demos (they run on the merge commit), any Flutter GPU execution.

You do not need to rerun suites. Rely on these, or spot-check what you doubt.

## Output

Give the verdict first, in bold: SIGN-OFF, SIGN-OFF WITH CONDITIONS, or CHANGES REQUESTED on `3746f1b0` plus the fix diff. List any conditions and say whether each gates the commit, the merge, or the push. Then answer two questions in one line each:

1. Do you sign off the Flutter fix without a GPU run, with the ledger row, or do you withhold sign-off until a harness exists?
2. Do your deferral rulings stand as proposed for the owner's approval?

Then the evidence with file:line, and any risk you see that is not listed here. Keep it under 80 lines.
