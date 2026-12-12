# Remove the dormant browser shadow pipeline — owner decision: delete

You are the graphics engineer (`docs/agents/roles/graphics-engineer.md`) for a small removal slice on `dao.postgraphics`. The owner decided on 2026-12-12 to DELETE the browser WebGPU shadow pipeline that has been unreachable since v10. Shadows stay native-only. This is dead-code removal plus the doc line that recorded the pending decision — not a feature change.

## Where to work

- Worktree: `/Users/sto/workspace/wt-postgraphics-web-shadow`
- Branch: `fix/postgraphics-web-shadow-removal` at `f6727d54` (current master).
- Touch only: `src/cljs/dao/postgraphics/web/wgsl.cljs`, `src/cljs/dao/postgraphics/web/gpu/draw.cljs`, `docs/design/dao.postgraphics.v10.md`, and a test file ONLY if a test exercises the removed internals (none is known to).

## Hard constraints

- Do not commit, stage, stash, reset, or otherwise touch git state. Do not edit files outside this worktree.
- Do not add, move or delete anything under `.jolt/`.
- Do not touch `native/`, `src/cljc/`, `src/cljd/`, `src/jolt/`, the mock, or the capability maps. The refusal stays exactly as it is.
- Do not run the Dart lane or any Flutter command. Do not open a window. Headless Chrome is allowed.

## Background

v10 made shadowed meshes native-only: wire kind 22, untextured-unlit, `cascades.wgsl`. Browser WebGPU advertises `:mesh-3d-shadowed false` (`web/gpu.cljs:43`), so `frame-supported?` refuses any shadowed frame before GPU work. The browser renderer nevertheless still carries a complete pre-v10 shadow pipeline that can never execute. Both sites are marked "Pending owner decision". The owner's decision is now: delete.

## What to remove

1. `src/cljs/dao/postgraphics/web/wgsl.cljs`:
   - `shadow-declarations` (around lines 190 to 240): the group-2 cascade depth bindings, the group-3 `Shadows` uniform struct, and the cascade-selection/PCF fragment code.
   - Every use of it: find where the shadow variant is spliced into shader assembly and remove that branch. The non-shadow shader output must be byte-identical to today's.
   - The stale comments at around lines 115 and 121 to 122 that describe the shadow variant, and the "Pending owner decision" marker.
2. `src/cljs/dao/postgraphics/web/gpu/draw.cljs`:
   - `shadow-uniforms` (around 334) and `shadow-bind-group!` (around 353).
   - The mesh-encoder wiring: `cascades`/`shadow?` (around 378 to 379), the `:shadow?` plan key (around 386), the group-2 bind and the shadow uniform upload (around 401 to 407). Remove the `:shadow?` key from the plan entirely; check any pipeline-cache key that consumed it so the cache stays consistent.
   - The namespace docstring's "meshes (with optional cascaded shadows)" (around line 5) and the comment around line 320 about cascaded shadows needing the camera derivation — reword to what remains true.
   - Around line 551: a comment mentions "a shadow-map target". Read the surrounding code: if the pass handling there is generic depth-target handling, KEEP the code and reword the comment only if it is now misleading. Do not remove generic depth-target support.
3. `docs/design/dao.postgraphics.v10.md`, the §6 line "Shadowed meshes are native-only. Browser WebGPU advertises `:mesh-3d-shadowed false`, with its earlier shadow pipeline pending an owner decision." Replace the pending-decision clause with the decision: the earlier browser shadow pipeline was removed on 2026-12-12 by owner decision; browser shadows, if ever wanted, are a new slice against the settled native depth contract. One sentence, same style.

## What must NOT change

- `:mesh-3d-shadowed false` in `web/gpu.cljs` and `web/canvas.cljs`; the refusals in `wgpu_renderer.cljc` (`shadow-material-unsupported?`, the capability check, the legacy-profile forcing).
- Lowering's shadow validation and normalization (native still uses shadows).
- Every test that pins the refusal of shadowed frames on the browser.
- The non-shadow shader output and the non-shadow encode path: byte-identical behaviour.

## Verification

Run from the worktree; report real output. Put `export PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"` first.

1. `git diff --check`
2. `git status --short` — only the allowed files.
3. `cljstyle check src/cljs/dao/postgraphics test/dao/postgraphics/web`
4. `clj -M:kondo --lint src/cljs/dao/postgraphics test/dao/postgraphics/web` — 0 errors, no new warning.
5. `bb test:sub:cljs dao.postgraphics` — baseline 17 namespaces, 421 tests, 0 failures. If a test counted removed internals, say which and why it changed.
6. Headless Chrome on the two browser test namespaces, as the previous engineers did (shadow-cljs browser-test build into a temp dir, patch `/js/` to `./js/`, Chrome `--headless --disable-crash-reporter --enable-unsafe-webgpu --virtual-time-budget=15000 --dump-dom`). Baseline 55 tests, 349 assertions, all passed.
7. `grep -rn -i shadow src/cljs/dao/postgraphics/web/` — report every remaining hit and why it stays (capability flags, refusal-related comments, generic depth handling).

## Report

List every removed definition and wiring site with its old line range. Show the reworded doc line. Give the verification table. Give the remaining-shadow-hits list. End with the files you changed.
