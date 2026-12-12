# Finder closure pass — your six MAJORs on the dao.postgraphics v10 Phases 3–5 merge

You are the engineer reviewer (codex gpt-6.2-astra) who reviewed the merge of `feat/postgraphics-v10-phase3` and `-phase4` into Phase 5 and returned CHANGES REQUESTED with six MAJORs. Your review is `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796957979876-reviewer-postgraphics-v10-phase3-4-merge-review.gpt-6.2-astra.findings.md`. Everything was fixed since. You have not seen the fixes. This pass asks you to confirm that each of your findings is closed, and to look for what the fixing broke.

You wrote none of the fixes, so this is an independent read. It is read-only: change nothing, create no files, run no suite and no git command that writes.

## Your six findings, as you wrote them

| # | Where | Finding |
|---|---|---|
| 1 | `src/cljs/dao/postgraphics/web/gpu/draw.cljs:392` | WebGPU dispatch sets `:stencil-mode 1` for clipped draws, but the mesh, line and post encoders rebuild their pipeline plans without it and omit the stencil reference. |
| 2 | `src/cljs/dao/postgraphics/web/gpu.cljs:129` | A clipped XR eye pass infers `depth24plus-stencil8` when the provider omits `:depth-format`, which the built-in presenter does. |
| 3 | `src/cljc/dao/postgraphics/lowering.cljc:567` | The validation memo trusts `[id generation]` before checking that a second draw supplied the same snapshot. |
| 4 | `src/cljc/dao/postgraphics/validation.cljc:176` | `check-font-atlas!` omits `:atlas/ascent`. |
| 5 | `src/cljs/dao/postgraphics/web/canvas.cljs:199` | Canvas2D divides every dash length and its offset by the model's X scale, which is wrong under non-uniform scale. |
| 6 | `src/cljc/dao/postgraphics/path.cljc:658` | Dash normalization loses precision for large valid offsets. |

## Subject

- Worktree: `/Users/sto/workspace/wt-postgraphics-v10-mergefix`. Run everything from there.
- Branch `fix/postgraphics-v10-merge-review`, HEAD `4148cad9`. Your review was of `3932e691`.
- `git diff 3932e691` is the whole fix. Part is committed and part is uncommitted on top: do not use `HEAD` as the base.
- One new untracked file belongs to the fix: `.gitattributes`.
- `.jolt/cpcache/k1392141558.edn` and `.jolt/cpcache/k1885010713.edn` are untracked build cache. Ignore them.
- `native/` is byte-identical to the tree before the fix, so a native regression is ruled out.

## What was done about each, by people other than you

The Architect (glm-5.4) ruled on each finding and signed the first fix diff. A graphics engineer (codex gpt-6.2-sol) implemented it in four rounds. An engineer from a third family (gemini-4-neon) reviewed each round, requested changes once, and approved round 3 on the code.

| # | What the fix does |
|---|---|
| 1 | The encoders carry the stencil mode into every rebuilt pipeline plan and set the stencil reference. A backend that cannot do it must say so: `frame-supported?` refuses a clipped post-processing draw unless the capability `:stencil-clip-post` is explicitly true, and only `web/gpu.cljs` advertises it. |
| 2 | The presenter requests `depth24plus-stencil8` and reports `:depth-format`. The XR attachment preflight runs inside `:ready`, before an encoder exists, and rejects a missing `:depth-view`. An omitted `:depth-format` means `depth24plus`, valid only without stencil clipping. |
| 3 | The validation memo keys on object identity of the atlas snapshot, not on `[id generation]`. |
| 4 | `check-font-atlas!` validates `:atlas/ascent`. |
| 5 | Canvas2D strokes screen-space paths, with the pen and dashes uniform. Dash normalization uses the new public `dash-phase` in `path.cljc`. Near-singular transforms are elided in strokes, fills, images and text, matching the GPU path. |
| 6 | Dash normalization computes an exact binary remainder. |

Three of the Architect's rulings are proposed deferrals to the known-gaps ledger, awaiting the owner's approval. They are not yours to judge here, but do not report them as open findings: float-target colour encoding, removal of the native depth remap, and geometry-cache aliasing of two valid atlas snapshots.

## Records, if you want the reasoning

All under `/Users/sto/workspace/datomworld/collab/dao-postgraphics/`:

- Architect rulings: `1796959280000-architect-postgraphics-v10-merge-gate-rulings.glm-5.4.findings.md`
- Architect sign-off: `1796961241000-architect-postgraphics-v10-merge-head-signoff.glm-5.4.findings.md`
- First cross-family review, CHANGES REQUESTED: `1796961080000-reviewer-postgraphics-v10-merge-gate-fix-confirm.gemini-4-neon-xhigh.findings.md`
- Architect adjudication: `1796962207000-architect-postgraphics-v10-post-confirm-adjudication.glm-5.4.findings.md`
- Round-3 confirmation, APPROVED on the code: `1796963281000-reviewer-postgraphics-v10-round3-confirm.gemini-4-neon-xhigh.findings.md`

## What I need

1. **Six rows, one per finding:** CLOSED, NOT CLOSED or REGRESSED. Give file:line for the fix and name the test that pins it. If you cannot find a test that would fail without the fix, say so.
2. **New findings**, as BLOCKER, MAJOR, MINOR or NIT, with file:line, evidence and correction. Look hardest at what changed after the first fix, since the first fix had less review:
   - (a) `frame-supported?` in `wgpu_renderer.cljc`: the `:stencil-clip-post` refusal runs before the `(nil? caps)` shortcut. A nil capability map used to mean "everything is supported". Is any host or caller now refused wrongly? Check every caller and every place that builds a capability map.
   - (b) The identity-keyed validation memo in `lowering.cljc`: a volatile holding atlas snapshots. Is it correct across threads and across frames, and can it grow without bound?
   - (c) `dash-remainder` and `dash-phase` in `path.cljc`, on each host, with a tiny positive `total` and a large offset.
   - (d) The Canvas2D painters: what is elided, against what the GPU path elides at `web/gpu/draw.cljs:55`.
   - (e) `bin/compile-shaders.sh`: both check-mode exits, the exit trap, and whether a check can ever modify the bundle or its `.sha256`.
   - (f) The XR preflight in `web/gpu.cljs` and `web/xr.cljs`.
3. **Verdict:** from you, for merging this branch with Phases 3–5 into `master`: APPROVED or CHANGES REQUESTED.

## Verification already run

By the implementer on this exact tree: cljstyle passed; clj-kondo 0 errors and the 4 known warnings; `bb test:sub:clj dao.postgraphics` 14 namespaces, 329 tests, 0 failures; `bb test:sub:cljs dao.postgraphics` 17 namespaces, 399 tests, 0 failures; the Jolt runner 258 tests, 52,561 assertions, 0 failures; headless Chrome on real WebGPU 48 tests, 296 assertions, passed.

The orchestrator is rerunning lint, JVM, CLJS, Jolt, the Metal dispatch check, Dart and Chrome on the same tree while you read. Dart has not run on the two most recent rounds yet.

## Output

The six-row table first, then new findings by severity, then the verdict. Say plainly anything you could not check. Keep it under 120 lines.
