Created-GMT: 2026-11-28 18:30:00 GMT
Created-Local: 2026-11-29 01:30:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: P0 slice 1 — normative v4 lowering + ordered pass segments + async terminal accounting

Role: Clojure/ClojureScript engineer (dao.postgraphics shared prerequisites)

Implementers:
- Model: gpt-6.1-sol | Assigned: 2026-11-29 01:30 +07 | Status: active | Rationale: design author (deepest context on r4 §2.1); implementation authorized by owner 2026-11-29

## Working directory

You are working in the git worktree `/Users/sto/workspace/datomworld-pt-p0` (branch: detached at
f01ca034). Make ALL edits there. The governing design lives at
`docs/design/dao.postgraphics.wgpu.md` in that worktree (committed at f01ca034).

## Scope (r4 §2.1 prerequisites 1–3 ONLY — files you may edit)

- `src/cljc/dao/postgraphics/lowering.cljc`
- `src/cljc/dao/postgraphics/terminal.cljc`
- their existing test files, plus NEW test files:
  `test/dao/postgraphics/lowering_ordered_segments_test.cljc` and
  `test/dao/postgraphics/terminal_async_accounting_test.cljc`
- If a test needs a shared test util, create `test/dao/postgraphics/p0_test_util.cljc`.

Do NOT touch: raster.cljc, packing.cljc, wgpu_renderer.cljc, gui-adapter, native/, bb.edn,
deps.edn (if you need a deps change, STOP and note it in the report instead).

## Required changes (full detail in design §2.1-1, §2.1-2, §2.1-3)

1. **Normative v4 target vocabulary (lowering.cljc)**: accept `:target/width`/`:target/height`
   and keyword `:target/id` references (currently `:target/size` + `[:target/id id]` per
   `lowering.cljc:391,465`); preserve `:target/clear`, `:target/mipmap`, target formats; resolve
   camera/clip/text against the ACTIVE render target's dimensions (not the outer viewport);
   intersect `:meta/region` with the active clip stack (`lowering.cljc:539`), publishing empty
   geometry when clipped away; resolve `:image/source`/`:texture/source` against an
   already-realized resource cache passed via opts (acquisition stays external).
2. **Ordered pass segments (lowering.cljc)**: replace per-target draw grouping
   (`lowering.cljc:487,583`) with an ordered sequence of pass segments retaining original op
   indices, exactly the r4 §2.1-2 shape:
   `[{:target :A :color {:load :clear :store :store} :depth {...} :draws [...]} ...]`;
   split on `:target/push`, `:target/pop`, mid-pass `:frame/clear`, and `:camera3d/set`
   (depth-clear-preserving-color); every segment start carries rebind state (pipeline,
   viewport, scissor, buffers, bind groups as declared by the draws).
3. **Async pending/ack accounting (terminal.cljc)**: four-state lifecycle
   (preparation -> outbound-pending -> awaiting-ack -> terminal-outcome) with immediate-ack path
   for synchronous terminals (existing behavior preserved behind the same API):
   `begin-submission!` records `{:submission-id :req-id :device-epoch :generation-id}` WITHOUT
   advancing `:presented-frame-id`; `ack-presentation!` advances it exactly once on the matching
   ack (match on generation + epoch + req-id), duplicate/obsolete acks are no-ops; retries retain
   `:submission-id`; final drops emit one `:dao.terminal/frame-skipped`; `:wgpu/device-lost`
   triggers `:dao.terminal/reset` with a new generation. "Presented" = submission/
   presentation-scheduling point, not GPU completion.
4. `:meta/region` text-advance handling is NOT in this slice (W3 prerequisite) — leave
   `lowering.cljc:641` untouched.

## Acceptance gates (all must pass; report exact commands + counts)

- `clojure -M:test -n dao.postgraphics.lowering-ordered-segments-test` (new): the A->B->resumed-A
  ancestor-sampling frame from r4 §2.1-2 lowers to exactly 3 segments in bytecode order with
  correct load/store ops; mid-pass clear and camera-set splits; op indices retained.
- Existing lowering tests still pass (normative vocabulary accepted; old `:target/size` form:
  update the existing tests/consumers to the normative form rather than keeping dual support —
  the design says reconcile the shared contract, not fork it).
- `clojure -M:test -n dao.postgraphics.terminal-async-accounting-test` (new): ack advances once;
  duplicates idempotent; drop emits exactly one frame-skipped; device-lost resets generation;
  immediate-ack path preserves all existing terminal test outcomes.
- Full existing suites you touched: `clojure -M:test -n dao.postgraphics.lowering-test`,
  `-n dao.postgraphics.terminal-test` (and anything else your grep shows consuming the changed
  APIs — update consumers, don't weaken tests).
- Run each focused namespace individually; report exact counts. If a suite is huge, name what
  you did NOT run.

FOREGROUND only, explicit timeouts. Report: changed files, exact test commands + counts,
consumer updates made, anything unspecified you had to decide (with the r4 citation you followed),
and any STOP items (deps.edn needs, cross-file dependencies beyond scope).

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
