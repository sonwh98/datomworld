# Engineer review — merge-gate fix diff (confirmation round)

You are an engineer reviewer (`docs/agents/roles/reviewer.md`). Two engineer reviews asked for changes on the `dao.postgraphics` v10 Phase 5 head `3932e691`. The fixes are now in an uncommitted working tree. Confirm them against both review tables, and review the fix diff itself as new code. You are cross-family to both the fixer (codex gpt-6.2-sol) and the Architect (glm-5.4). This round is read-only: change nothing and run no mutating commands.

## Subject

- Worktree, added to your workspace: `/Users/sto/workspace/wt-postgraphics-v10-mergefix`. Branch `fix/postgraphics-v10-merge-review`, HEAD `3746f1b0`. HEAD is the Phase 5 head `3932e691` plus the orchestrator's doc-only commit `3746f1b0` (the Architect's seven tail items).
- The fix diff is everything uncommitted there: 19 modified files plus one new file, `assets/shaders/simple_mesh.shaderbundle.sha256`.
- A patch copy is at `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796961060641-orchestrator-postgraphics-v10-merge-gate-fix.diff`. The shader bundle shows there only as "Binary files differ".
- `native/` and `src/cljs/dao/postgraphics/web/wgsl.cljs` are byte-identical to HEAD.

## The two review tables

- **Table A**, Phases 3–4, by codex gpt-6.2-astra, six MAJORs: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796957979876-reviewer-postgraphics-v10-phase3-4-merge-review.gpt-6.2-astra.findings.md`.
- **Table B**, Phase 5, by claude-sonnet-5-5-high, one MAJOR, two MINORs and one NIT: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796957979875-reviewer-postgraphics-v10-phase5-merge-review.claude-sonnet-5-5-high.findings.md`.

The Architect's rulings on the disputed and deferred items: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796959280000-architect-postgraphics-v10-merge-gate-rulings.glm-5.4.findings.md`.

The fixer's reports: round 1 at `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796958329385-graphics-engineer-postgraphics-v10-merge-review-fixes.gpt-6.2-sol.findings.md`, round 2 at `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796960240000-graphics-engineer-postgraphics-v10-round2-corrected.gpt-6.2-sol.findings.md`.

## Dispositions as they stand

| Finding | State |
|---|---|
| A1 WebGPU stencil for mesh, line and post draws | Fixed in round 1 |
| A2 XR eye attachments | Fixed in round 1 |
| A3 atlas validation memo | First half fixed in round 2 as an object-identity memo, the Architect's shape. Second half, geometry-cache aliasing under one key: the Architect ruled it a producer contract violation. It goes to the ledger with no deep compare. |
| A4 `:atlas/ascent` | Fixed in round 1 |
| A5 Canvas2D dash under non-uniform scale | Fixed in round 1 |
| A6 large dash offsets | Fixed in round 1 |
| B MAJOR, Flutter light colour | Shader line changed, bundle rebuilt, SHA-256 source stamp with a Dart test, v10 §6 names both Flutter paths. **Source-verified only.** |
| B MINOR 1, native depth remap | Documented in v10 §6. Removal deferred to a slice named "native depth contract". |
| B MINOR 2, float-target colour encoding | Deferred to the same slice so that `native/` stays byte-identical. No code change. |
| B NIT, demo zero-light slot | Fixed by reuse of `packed-lighting-block`, with an equivalence test |

Two facts you should weigh:

- **No Flutter GPU run exists.** The Architect required one macOS Flutter-GPU run with a non-white light as acceptance evidence for B MAJOR. Nothing in the repository drives Flutter's lit 3D GPU path: all five Flutter demos are 2D, and no test executes GLSL.
- **The deferrals are not yet approved by the owner.** They are recorded here as proposed.

## What I need

1. **Per finding, ten rows:** RESOLVED (name the test that pins it), NOT RESOLVED, or REGRESSED, with file:line.
2. **New findings in the fix diff**, as BLOCKER, MAJOR, MINOR or NIT, each with file:line, evidence and correction. Pay particular attention to:
   - (a) `draw/post` under stencil clipping was rejected and is now accepted: the guard is gone from `lowering.cljc` and v10 §4.3 has a new line. Is the post encoder's stencil path correct for every kernel, including fullscreen draws and targets without stencil?
   - (b) `dash-remainder` in `path.cljc`: exactness of the binary subtractions, termination, overflow, and behaviour when the pattern length is tiny or the offset is huge, on JVM, CLJS, Dart and Jolt.
   - (c) Canvas2D `stroke-current-path!` resets the transform to identity before stroking: its interaction with clips, with fills on the same path, with `:transform-mode :local`, and with any later use of the transform inside the same draw.
   - (d) XR: `eye-attachments!` runs before any GPU work, and the presenter now requests `depth24plus-stencil8`. A provider that omits `:depth-format` is now rejected in stencil-clipped passes. Is that the right contract for unclipped passes, and for providers other than the built-in presenter?
   - (e) The object-identity memo: `identical?` on the four hosts, the lifetime of the volatile, the cost when a caller rebuilds an equal atlas for every draw, and any path where one object is validated and later mutated.
   - (f) The bundle freshness stamp: its mechanism, its relative paths, its sensitivity to line endings and to the working directory, and whether it can pass while the bundle is stale.
   - (g) The demo `light-floats` reuse: the coverage of the equivalence test, and the `:count (max 1 ...)` binding.
   - (h) The spec edits in v10: the §4.1, §4.3 and §5.1 lines, the §6 lighting-convention sentence and the depth-remap sentences. Are they accurate against the code?
3. **Your view on B MAJOR:** would you merge the Flutter change without a GPU run? Say why.
4. **Verdict:** APPROVED or CHANGES REQUESTED for merging this diff with Phases 3–5 into `master`.

## Verification already run

The orchestrator ran these on the final fix diff.

| Check | Result |
|---|---|
| kondo | 0 errors, the 4 known warnings |
| cljstyle, `git diff --check` | clean |
| `git diff --quiet -- native/ src/cljs/dao/postgraphics/web/wgsl.cljs` | exits 0 |
| `bb test:sub:clj dao.postgraphics` | 14 namespaces, 326 tests, 0 failures |
| `bb test:sub:cljs dao.postgraphics` | 17 namespaces, 394 tests, 0 failures |
| Jolt dispatch check | passed on Metal |
| Jolt, 9 namespaces | 255 tests, 52,538 assertions, 0 failures, 0 errors |
| Browser test, built from the final sources | headless Chrome 158 with `--enable-unsafe-webgpu` on the Apple Metal adapter (`vendor=apple architecture=metal-3`): all passed, 46 tests, 270 assertions |
| `shasum -a 256 -c assets/shaders/simple_mesh.shaderbundle.sha256` | both sources OK |
| Bundle provenance | the bundle in the tree equals an independent rebuild of the edited `.frag` with Flutter 3.47.8-stable's `impellerc` |
| Dart | in flight while you review; its result is not in this table |

Not run: the Metal probe (native code is byte-identical), the Mac window demos (they run on the merge commit), and any Flutter GPU execution.

You do not need to rerun suites. Rely on these, or spot-check what you doubt.

## Output

The ten-row table first, then new findings by severity, then your answer on B MAJOR, then the verdict. State plainly anything you could not check. Keep it under 120 lines.
