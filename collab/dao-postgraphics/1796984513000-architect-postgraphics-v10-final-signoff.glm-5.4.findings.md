Completed-GMT: 2026-12-11 10:27:00 GMT
Completed-Local: 2026-12-11 17:27:00 Asia/Ho_Chi_Minh (+07)

**1. CONFIRMED, for one commit.** The commit is the 17 modified files plus `.gitattributes`, exactly as they stand in the worktree, with `.jolt/cpcache/*` left out.

- I read the whole source diff: the four portable files, the four WebGPU and Canvas2D files, the compile script, the stamp, `.gitattributes` and the spec.
- I checked myself:
  - the stamp passes `shasum -c` on all four files;
  - the script parses;
  - `git diff --check` is clean;
  - the four stamped text paths are `text eol=lf` and the bundle is binary;
  - `native/` is byte-identical to `3746f1b0`, and the bundle and shader sources to `4148cad9`;
  - no `.simple-mesh.*` directory is left anywhere.
- The capability check sits before the nil-caps shortcut (`wgpu_renderer.cljc:71-76`). Every Canvas2D refusal now runs before the blit (`canvas.cljs:410-441`, blit at `:471`).
- I did not run the suites, Chrome, or the script in check mode. I rely on your numbers for those.

**2. I confirm round 8 myself. No second reviewer is needed.**

- It is three hunks: `abs_dir` in the script (`compile-shaders.sh:37-43`, used at `:49` and `:52`), two preflight validations (`canvas.cljs:422-425` and `:434-435`), and two tests (`canvas_test.cljs:524`, `:540`).
- The preflight cannot refuse a lowered frame. It calls the same validators that lowering already runs (`lowering.cljc:543`, `:972`).
- Gemini's round-8 confirmation is the cross-family review the ledger rule requires, and it is approved with nothing new.

**3. What gates what.**

Gates the merge:
1. The ledger rows exist and the owner has approved the three deferrals.
   - Deferrals: float-target colour, the depth-remap removal, and geometry-cache aliasing for conflicting atlas snapshots.
   - Flutter: enablement (P1), the availability probe (P2), no GPU lane (P2).
   - WebXR: the stencil projection layer has never run on a real session.
   - The row from item 4.
2. The v10 §6 sentence on Flutter GPU cites `docs/agents/known-gaps.md`. That row must exist before the merge, or the spec points at nothing.
3. The macOS Flutter-GPU flagged run, or the owner's explicit waiver.
4. No open MAJOR from any reviewer. That holds now.

Gates the push:
1. The lanes on the merge commit itself: JVM, CLJS, Jolt and its dispatch check, Dart on jupiter, headless Chrome.
2. The Metal probe on the merge commit.
3. The Mac demo gates on the merge commit, because master's `2de17977` changed the demos.

**4. Ledger: one row, for the first case only.**

| Gap | Owner seat | Closing slice | Severity |
|---|---|---|---|
| Canvas2D `submit-software!` accepts a frame that lowering never validated. A `:stroke-join` or `:stroke-cap` that is not a keyword reaches `name` (`canvas.cljs:221-222`) after the blit and throws, so earlier draws stay visible and later overlays are lost. Lowering rejects both (`lowering.cljc:445-455`). | `dao.postgraphics` | "Canvas2D direct-submission boundary": require a lowered frame, or run the remaining shared validators in the preflight | P3 |

- The case is proven from source: ClojureScript's `name` throws on anything but a string or a named value (`core.cljs:9681-9688`).
- Write it as one row for the class, not one per field. Other fields lowering validates probably behave the same way.
- The text `:path` case gets no row until someone executes it. I agree with your proposal.

**5. The flagged harness run: yes, it is still the evidence I want.** It has not been run, so that merge gate is still open.

- It is cheap to try: the smoke build at `4148cad9` already exists, and only the launch differs.
- The §6 sentence rests on the engine's own text and on the tool's flag. Both are in the pinned SDK; neither has been exercised here.
- If the switch cannot be made to work, the choice is the owner's between waiting and waiving. I will not waive it. A waiver should leave the Flutter rows saying "source, bundle inspection and Dart test only".

What I could not check: any executed behaviour, the flagged run, and the text `:path` case.

Notes are in `/Users/sto/.claude-glm/plans/read-users-sto-workspace-datomworld-coll-cosmic-teapot.md`.
