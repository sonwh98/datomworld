# Sign-off request — the combined rounds 3 to 8 diff over 4148cad9

You are the Lead System Architect for the dao.postgraphics v10 merge gate (glm-5.4). You wrote that your sign-off covers `4148cad9` and that the combined diff over it comes back to you once, before the commit. Here it is. This is read-only: change nothing.

## Records

All under `/Users/sto/workspace/datomworld/collab/dao-postgraphics/`:

- Your ruling on round 5 and on Flutter GPU: `1796980611000-architect-postgraphics-v10-flutter-gpu-and-round5-rulings.glm-5.4.findings.md`
- Cross-family reviews (gemini-4-neon), all APPROVED on the code: round 3, `1796963281000-*`. Rounds 4 to 6, `1796981760000-*`. The delta after round 7c, `1796982820000-*`, with no new finding. Round 8: ``1796984368000-reviewer-postgraphics-v10-round8-confirm.gemini-4-neon-xhigh.findings.md``: APPROVED on the code. Both MINORs RESOLVED, the path-clip addition RESOLVED, and it checked that the new preflight cannot refuse a lowered frame. It raised nothing new. It classes both ledger candidates as P3 and pre-existing..
- The finder (codex gpt-6.2-astra): closure pass `1796980200000-*`, six originals CLOSED, three new MAJORs and one MINOR, answered by round 5. Confirmation `1796981770000-*`, four CLOSED, one new MAJOR, answered by round 7. The last delta `1796982830000-*`, its finding CLOSED, two MINORs, answered by round 8. It has not confirmed round 8 itself, because codex is out of budget.
- Fixer reports, codex gpt-6.2-sol, rounds 3 to 7c: `1796962688000-*`, `1796979603000-*`, `1796980572000-*`, `1796981467000-*`, `1796981940000-*`, `1796982444000-*`, `1796982544000-*`. Codex refused round 8 on its usage limit: `1796983210000-*`. Round 8, by glm-5.3-flash: `1796983450000-graphics-engineer-postgraphics-v10-round8-b.glm-5.3-flash.findings.md`.

## Subject

- Worktree: `/Users/sto/workspace/wt-postgraphics-v10-mergefix`. Branch `fix/postgraphics-v10-merge-review`, HEAD `4148cad9`.
- `git diff` in the worktree is the whole fix over the signed commit: 17 modified files, +578/-180, plus the new untracked `.gitattributes`.
- The two untracked `.jolt/cpcache/*.edn` files are build cache and will not be committed.
- `native/` is byte-identical to `3746f1b0`. The bundle and the shader sources are byte-identical to `4148cad9`.

## What the diff does

| Area | Rounds | What |
|---|---|---|
| Capability | 3 | A clipped post-processing draw is refused unless the backend advertises `:stencil-clip-post`. The check runs before the `(nil? caps)` shortcut. Only `web/gpu.cljs` advertises it. |
| XR | 3, 5 | The presenter requests `depth24plus-stencil8` and reports `:depth-format`. The attachment preflight runs inside `:ready`, before an encoder exists, and rejects a missing `:view` or `:depth-view`. |
| Dash validation | 3 to 5 | `dash-phase` is public and validates its arguments. `check-dash-pattern!` rejects a non-finite effective period. |
| Canvas2D | 3 to 8 | Screen-space strokes. Near-singular transforms, empty instances and near-singular clips are elided as on WebGPU. `submit-software!` performs every refusal before `putImageData`: dash pattern and offset, draw, text and clip matrices that are not 2D-affine, a direct `:draw/mesh-2d`, an invalid circle radius, and malformed segments on a path draw or a path clip. |
| Flutter stamp | 3, 7b, 8 | A four-file SHA-256 stamp. `CHECK_BUNDLE=1` compares the bundle and the stamp, anchors its working directory to an absolute path, works under `${TMPDIR:-/tmp}`, and writes nothing inside the repository. The Dart test finds the files through the working directory. |
| v10 design doc | 3 to 7 | §4.3 scopes the stencil sentence. §6 names both Flutter lighting paths and states the Android-only Flutter GPU enablement. |

## What happened since your ruling

1. **Dart.** It had not run on any delta after `4148cad9`. The orchestrator ran it: two Flutter shader tests failed in `repo-file`, a helper round 3 added, because `Isolate.resolvePackageUriSync` throws under the Dart test runner. Round 6 restored resolution against the working directory. That was the orchestrator's miss and it is in the work log.
2. **One more regression of the same class.** The finder found that a lowered frame supplied directly, with a valid dash pattern and an infinite dash offset, is blitted and then throws. The orchestrator asked for the class and not the example. Round 7 moved every Canvas2D refusal ahead of the blit. Round 7c made the circle-radius rule match lowering's.
3. **Round 8** closed the finder's last two MINORs. One was a regression from round 7b: the shader script kept a relative working-directory path. The other is older than these rounds: a malformed path segment, supplied directly, threw after the blit. The orchestrator fixed the second instead of ledgering it, because it was one line in a preflight this gate had already written.
4. **A severity disagreement that needs no ruling.** The cross-family reviewer rated the dash-offset gap a non-blocking NIT. The finder rated it a MAJOR. It is fixed.
5. **The v10 §6 sentence you asked for.** The orchestrator wrote it, then reworded it once. It now reads: "The repository enables Flutter GPU only for Android (`android/app/src/main/AndroidManifest.xml`), and nothing enables it on the other platforms: a macOS app reaches the Flutter GPU path only when handed `--enable-flutter-gpu`, and without it the default `:auto` backend selects `:gpu` and paints nothing (`docs/agents/known-gaps.md`)."
6. **Who wrote round 8.** Codex refused the dispatch on its usage limit. The roster's independent capacity besides codex is kimi, which is decommissioned, and glm. So round 8 went to glm-5.3-flash, with edits and static checks only; the orchestrator ran every lane. Its author is therefore of your own family. The cross-family reviewer for it is Gemini.

## One case for the ledger, for you to rule on

- Canvas2D, a frame supplied directly: a `:stroke-join` or `:stroke-cap` that is not a keyword. `stroke-current-path!` calls `name` on it, and `name` throws in ClojureScript for anything but a string or a named value. That happens after the blit. Lowering rejects both at `lowering.cljc`, around lines 450 to 455, and the call is unchanged since `3932e691`. No shared validator exists for the two fields, so closing it is a new check, not a one-line reuse.
- The round-8 fixer also named a text draw whose `:path` is not a list of points. It and the cross-family reviewer both read the ClojureScript source and say it throws. Nobody has executed that case. The orchestrator proposes no row for it until someone has.

## Verification on the tree after round 8, run by the orchestrator

cljstyle passed; clj-kondo 0 errors and the 4 known warnings; `bb test:sub:clj dao.postgraphics` 14 namespaces, 330 tests, 0 failures, 52 seconds; `bb test:sub:cljs dao.postgraphics` 17 namespaces, 407 tests, 0 failures, 143 seconds; the Jolt dispatch check passed on Metal; the Jolt runner 9 namespaces, 259 tests, 52,565 assertions, 0 failures, 0 load failures; `bb test:sub:cljd dao.postgraphics` 17 namespaces, 344 tests, 0 failures, 83 seconds; headless Chrome on the WebGPU and Canvas2D test namespaces 55 tests, 349 assertions, all passed, on the real adapter (vendor apple, architecture metal-3). `bin/compile-shaders.sh` in check mode, started from outside the repository: exit 0 with `TMPDIR=.`, with `TMPDIR` unset, and with an absolute `TMPDIR` that ends in a slash, with the bundle and its stamp unchanged each time and no temporary directory left behind. A normal build reproduced the bundle byte for byte. `git diff --check` is clean, and `git diff --quiet -- native/` against `3746f1b0` and the bundle against `4148cad9` both exit 0.

## What I need

1. **Your confirmation of the combined diff for one commit on `fix/postgraphics-v10-merge-review`:** CONFIRMED, or what must change first. That commit stays local until the merge gates are met.
2. **Round 8's author is of your family.** Confirm it yourself, or name a second reviewer of another family that you want first.
3. **Your list of what still gates the merge, and what gates the push,** as you see it now.
4. **The ledger:** which of the two cases above you want as a row, with gap, owner seat, closing slice and severity.
5. **The flagged harness run:** is it still the evidence you want for the Flutter fix, given that it has not been run?

## Output

Answer the five in order. Say plainly anything you could not check. Keep it under 90 lines.
