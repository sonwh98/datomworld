# Removal round 2 — finish the deletion end-to-end

You did round 1 of the browser shadow removal in this worktree. Your report flagged the related dead code outside the round-1 file scope. The orchestrator extends the scope: finish the deletion so no shadow plumbing remains on the browser path and no shim is needed. Same constraints otherwise.

## Where to work

Same worktree `/Users/sto/workspace/wt-postgraphics-web-shadow`, branch `fix/postgraphics-web-shadow-removal`, your round-1 edits uncommitted. Additionally allowed now: `src/cljs/dao/postgraphics/web/gpu/pipeline.cljs`, `src/cljs/dao/postgraphics/web/gpu/resources.cljs`, and `test/dao/postgraphics/web/` files ONLY where a test exercises the removed internals (report any such change and why).

## What to remove, per your own round-1 report

1. `pipeline.cljs` around 451 and 472: the dispatch docstring's shadow wording and the initial `:shadow?` plan entry. Nothing on the browser path consumes it any more.
2. `pipeline.cljs` around 545 and 549: the legacy shadow slot in the color and depth-only module-key descriptors. You verified an absent plan key yields the same `false` slot; now remove the slot itself. Check every consumer of those descriptors (cache keys, pipeline creation) so the shape change is consistent everywhere.
3. `gpu/draw.cljs` around 329: the `dissoc` that strips the dispatch-supplied `:shadow?` — once pipeline.cljs no longer emits the key, remove the shim. Verify by grep that no other producer of `:shadow?` remains on the browser path.
4. `resources.cljs` around 264: the dummy-depth helper whose docstring mentions cascade slots. FIRST verify it has no remaining callers anywhere under `src/` and `test/` (grep the definition name); if it truly has none, remove it; if it has callers, keep it and reword only the misleading docstring, and say so.
5. Any other browser-path shadow leftover your grep finds, of the same dead-plumbing kind. Do NOT touch: the capability maps' `:mesh-3d-shadowed false`, the refusals, lowering, native, the mock, or the emitted non-shadow shader strings (they must stay byte-identical).

## Verification

Same as round 1, from the worktree, real output:

1. `git diff --check`; `git status --short` (only allowed files).
2. `cljstyle check src/cljs/dao/postgraphics test/dao/postgraphics/web`
3. `clj -M:kondo --lint src/cljs/dao/postgraphics test/dao/postgraphics/web` — 0 errors, no new warning.
4. `bb test:sub:cljs dao.postgraphics` — baseline 17 namespaces, 421 tests, 0 failures. Report any test you had to change and why.
5. Headless Chrome on the two browser test namespaces — baseline 55 tests, 349 assertions, all passed.
6. Re-verify the four non-shadow mesh shader variants are byte-identical to `f6727d54`, as you did in round 1.
7. `grep -rn -i shadow src/cljs/dao/postgraphics/web/` — the only remaining hits should be the two capability flags and comments that describe the refusal or the native-only design. List them.

## Report

What you removed per site, the caller check for the dummy-depth helper, any test changes, the verification table, and the final remaining-hits list.
