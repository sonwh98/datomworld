# Cross-family review — removal of the dormant browser shadow pipeline

You are the engineer reviewer. The author is codex gpt-6.2-sol; you are cross-family to it. The owner decided on 2026-12-12 to DELETE the browser WebGPU shadow pipeline that has been unreachable since v10 (browser WebGPU advertises `:mesh-3d-shadowed false` and refuses shadowed frames before any GPU work; shadows are native-only, wire kind 22). This slice removes the dead code and records the decision in the design doc. Read-only: change nothing, run no mutating command, run no suite.

## Subject

- Worktree, added to your workspace: `/Users/sto/workspace/wt-postgraphics-web-shadow`. Branch `fix/postgraphics-web-shadow-removal` at `f6727d54` (= current master). The whole slice is the uncommitted diff: see `git diff`.
- Author's reports, under `/Users/sto/workspace/datomworld/collab/dao-postgraphics/`: ``1797043543000-graphics-engineer-postgraphics-web-shadow-removal.gpt-6.2-sol.findings.md``, ``1797043916000-graphics-engineer-postgraphics-web-shadow-removal-r2.gpt-6.2-sol.findings.md``, ``1797044182000-graphics-engineer-postgraphics-web-shadow-removal-r3.gpt-6.2-sol.findings.md`` (the three removal rounds).
- The design line it implements: `docs/design/dao.postgraphics.v10.md` §6, "Shadowed meshes are native-only..." — the diff rewords the pending-decision clause into the decision record.

## What the slice claims

1. `web/wgsl.cljs`: removed `shadow-declarations` (group-2 cascade depth bindings, group-3 Shadows uniforms, cascade selection and PCF fragment code), its shader-assembly branch, and stale comments. The shader lookup key dropped its shadow slot (`[:mesh encode depth-source?]`). All non-shadow shader sources byte-identical to `f6727d54` (the author checked all four mesh variants plus seven other sources).
2. `web/gpu/draw.cljs`: removed `shadow-uniforms`, `shadow-bind-group!`, `camera-view-matrix` (its only caller was the shadow uniform upload), the cascade lookup, the `:shadow?` plan wiring, and the temporary `dissoc` shim once the producer was gone.
3. `web/pipeline.cljs`: removed `:shadow?` from the dispatch plan and its slot from the color and depth-only module keys. The author checked 48 pipeline-cache descriptors against the baseline.
4. `web/gpu/resources.cljs`: removed `dummy-depth!` after verifying zero callers; `web/gpu/device.cljs`: removed the three inert `:dummy-depth` cache references (round 3).
5. Untouched by design: the capability maps (`:mesh-3d-shadowed false`), every refusal path in `wgpu_renderer.cljc`, lowering's shadow validation (native still uses shadows), native code, the mock, and all refusal tests. Two `shadow` strings remain inside emitted shader text (a directional-light comment and a glyph Parameters member) because removing them would change required shader bytes.

## What I need

1. **Completeness:** is any browser shadow plumbing left (producers, consumers, cache keys, bind-group layouts, uniform uploads, pass plumbing)? Is anything removed that was NOT dead — trace every removed definition's callers at `f6727d54` and confirm each was reachable only from the shadow path?
2. **Correctness of the key-shape change:** the module-key and shader-lookup lost a slot. Check every producer and consumer of those keys (pipeline cache, module cache, descriptor construction) for consistency, and that no non-shadow path's key value changed semantics.
3. **The refusals still hold:** `frame-supported?` and the capability maps are untouched; the browser still refuses shadowed frames atomically. Confirm from the diff that nothing weakened a refusal.
4. **The doc line:** accurate and consistent with the code after the removal?
5. **New findings** as BLOCKER, MAJOR, MINOR or NIT with file:line, evidence and correction. The slice lands under the owner's explicit instruction; classify anything older than the slice as non-blocking.
6. **Verdict:** APPROVED or CHANGES REQUESTED for landing on master.

## Verification

By the author across the rounds: cljstyle clean; kondo 0 errors 0 warnings on the web sources; CLJS lane 17 namespaces, 421 tests, 0 failures; headless Chrome 55 tests, 349 assertions, all passed; non-shadow shaders byte-identical.

By the orchestrator on the final tree: cljstyle clean; clj-kondo 0 errors and 0 warnings on the web sources and tests; `bb test:sub:cljs dao.postgraphics` 17 namespaces, 421 tests, 0 failures, 144 seconds; headless Chrome on the WebGPU and Canvas2D test namespaces 55 tests, 349 assertions, all passed, on the real adapter. `git diff --check` clean; only the six allowed files modified (wgsl.cljs, gpu/draw.cljs, pipeline.cljs, gpu/resources.cljs, gpu/device.cljs, and the v10 doc line). The JVM, Jolt and Dart lanes do not load these cljs-only files; the orchestrator confirmed the diff touches no cljc/cljd/jolt/native path.

## Output

Completeness and correctness answers first, then findings by severity, then the verdict. State plainly anything you could not check. Under 90 lines.
