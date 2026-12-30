Completed-GMT: 2026-12-30 (time-of-day unavailable — shell disabled, `web_fetch` denied in this non-interactive run; date from runtime context)
Completed-Local: 2026-12-30 (Asia/Ho_Chi_Minh +07; time-of-day unavailable, same reason)

# Review: `paragraph-cljs-zero-fix` — glm-5.3 test fix on `fix/paragraph-cljs-zero-test`

Clock note: the mandated `date`/timeapi readings were both unreachable (no shell tool; `web_fetch` confirmation-denied), so I will not invent an HH:MM:SS or reconcile the brief's hand-written `Created-*` stamps. All line citations below are from the branch worktree (`B:`), read directly.

## Method / what was NOT RUN

No shell or monitor exists in this session, and reading `.git` metadata outside the workspace was permission-denied. Therefore: `git diff`, `git status`, and **all four test lanes were NOT re-run by me**. Run results below are the engineer's claims, statically corroborated, labeled *corroborated, not verified*. Diff scope was established by substitute evidence: the runtime git snapshot (single tracked modification), the engineer log's hunk content, the engineer brief's quoted failure, and line-number arithmetic. I did not read the sibling reviewer log (`…reviewer-…qwen4-max.stdout.log`) — this ruling is independent.

## Checklist 1 — Does the new check genuinely prove canonical `+0.0` on all four runtimes? YES

New block at `B:test/dao/gui/layout_paragraph_test.cljc:361–368`:

```clojure
(let [line (first (:lines (paragraph/break-lines [(box 0 -0.0)] 5)))
      width (:width line)]
  (is (== 0.0 width))
  (is (= ##Inf (/ 1.0 width))))
```

- **Sign discrimination is real.** On JVM, CLJS (JS doubles), CLJD (Dart doubles), and Jolt (Scheme flonums), IEEE-754 gives `(/ 1.0 +0.0)` → `+Inf` and `(/ 1.0 -0.0)` → `-Inf`, and `=`/`eqv?`/`===`/Dart `==` all distinguish `+Inf` from `-Inf`. So a `-0.0` width fails the second `is` on every lane. The first `is` (`==`) accepts either zero sign on all four (JVM `clojure.lang.Numbers.equal` uses primitive `==` for doubles — the engineer's "old lore" correction is right), which is exactly why the division discriminator is needed; the comment states this correctly.
- **The test exercises the real canonicalization path.** `(box 0 -0.0)` passes `dimension?` (`0.0 <= -0.0`), then `microticks` → `round-even`'s `(if (zero? lower) 0 lower)` guard (`B:src/cljc/dao/gui/layout/paragraph.cljc:35`) and `units`' `(if (zero? ticks) 0.0 …)` guard (`paragraph.cljc:37–38`) produce `+0.0`. The exposed `:width` comes from `materialize-line` (`paragraph.cljc:341–388`) → `hpack` → `:width (layout-units … end)` (`B:src/cljc/dao/gui/layout.cljc:316`), whose own zero guard is `layout-units` (`layout.cljc:28–30`). With a single box and no other summands, a `-0.0` leaking to the API boundary would reach `:width` unmasked and fail the test. The invariant pinned is the public one — canonical `+0.0` at `:width` — same surface the old `pr-str` check pinned, now portable.
- **No weakening.** Old check rejected `-0.0` only meaningfully on JVM/CLJD/Jolt and *spuriously failed on CLJS* (`pr-str 0.0` → `"0"`, the failure quoted in the engineer brief at old line 362). New check rejects `-0.0` everywhere and accepts `+0.0` everywhere. Assertion count goes **up** by one (the new `is` pair sits outside any `doseq`, so exactly +1 runtime assertion: 829 → 830, consistent with the log).
- `##Inf` reader support on all lanes is already established by this file's pre-existing `##Inf`/`##NaN` usages (lines 343, 345) in tests reported green on all four runtimes.

## Checklist 2 — Only intended lines changed? YES (substitute evidence, not `git diff`)

- Runtime git snapshot at session start: exactly one tracked modification, `M test/dao/gui/layout_paragraph_test.cljc`; all other entries are untracked `collab/` dispatch files. This also corroborates the engineer's claim that the two lane-dirtied tracked files (`.flutter-plugins-dependencies`, `.jolt/cpcache/…`) were restored.
- The log's hunk **post-image matches the current file byte-for-byte** (read of lines 361–369). The **pre-image matches the engineer brief's quoted failure** (`(= "0.0" (pr-str (:width line)))` at old line 362).
- Line arithmetic reconciles exactly: old `(is …)` at 362 (brief's failure line) + 4 inserted comment lines → new `let` at 365, assertions at 367–368; 8 insertions / 2 deletions → net +6; current file measures 369 lines → old 363. ✓
- Coverage accounting: 14 `deftest` forms (matches "14 tests"), 112 `(is ` forms, no test deleted, no expectation relaxed.
- Minor log nit (not a code issue): the hunk *header* counts (`-358,5 +358,11`) don't match its own body (3 old / 9 new lines shown) and the block actually lands at 361–368; the hand-written header is approximate. The claimed 8+/2− and the content are correct.
- Residual limit: the other ~360 lines could not be byte-compare against the HEAD blob (no shell, `.git` reads denied). The single-file git snapshot plus the engineer's `git diff --check clean` claim are the available assurance.

## Checklist 3 — Side effects / style / portability? NONE FOUND

- Test-only change; no source touched; no runner/config touched.
- The 4-line comment is a justified *why* comment (non-obvious ±0.0 semantics + `pr-str` non-portability), consistent with repo comment policy.
- Every command shape the log cites exists on this branch: `-e :slow` is valid for `cognitect.test-runner` v0.5.1 (`B:deps.edn:32–54`); `--only` exists in `B:src/dev/cljd_agg.clj:186` (unlike the main-tree-only flags the dispatch skill warns about); there is indeed **no** bare `bb test:jolt` task, and the Jolt command matches `test:jolt-host`'s shape (`B:bb.edn:235–239`) with `src/dev/jolt_test_runner.clj` present; `:test` is `:node-test` → `target/node-tests.js` (`B:shadow-cljs.edn:28–29`), so `node target/node-tests.js --test=<ns>` is the right targeted form and the 90-min full build was correctly avoided.
- Engineer's out-of-scope latent-bug flag **corroborated**: `--script` mode passes `child-args` as one vector without `apply` (`B:src/dev/jolt_target_run.clj:51–54`) while the passthrough branch correctly uses `(apply jlt/run-child … child-args)` (`:80–82`). Recommend a separate dispatch; it does not affect this fix.
- Kondo was not run by the engineer (sandbox denial, per log); for a comment+assertion-only test change the risk is negligible, but it remains unrun.

## Verification handback (for a seat with a shell)

Merge bar for this fix branch is the previously-failing CLJS test re-running green — not a gate climb. Copy-pasteable:

```sh
cd /Users/sto/workspace/datomworld-paragraph-cljs-fix
git diff --stat && git diff test/dao/gui/layout_paragraph_test.cljc   # expect: 1 file, 8 insertions, 2 deletions
clojure -M:test -e :slow -n dao.gui.layout-paragraph-test             # expect: 14 tests, 830 assertions, 0F/0E
node target/node-tests.js --test=dao.gui.layout-paragraph-test        # if compiled; else targeted shadow compile per log
bb src/dev/cljd_agg.clj --only dao.gui.layout-paragraph-test
sh -c '. build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj dao.gui.layout-paragraph-test'
```

Prediction to falsify me: a real run should show **830** assertions (not the old 829) — the +1 is expected, not a regression; and `git diff` should show exactly the hunk above at lines 361–368.

## Verdict

The fix replaces a JVM-specific `pr-str` pin with a semantically equivalent-or-stronger, fully portable IEEE-754 canonical-`+0.0` check; scope is confined to the authorized lines; no coverage lost; all cited runner commands exist on this branch. Execution claims are corroborated statically, not re-run (no shell in this session).

**CONFIRM: CLEAN**
