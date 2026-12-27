You are the Systems / Compute Engineer working in `/Users/sto/workspace/datomworld-p4-r7-readiness` (`feat/p4-r7-engine-readiness`).

CRITICAL:
- Work ONLY inside `/Users/sto/workspace/datomworld-p4-r7-readiness`.
- Do NOT commit, merge, or push. Do NOT touch `native/jolt-wgpu/`.
- Scope files ONLY:
  - `src/cljc/dao/engine.cljc`
  - `src/cljc/yang/postgraphics/wgpu/compute.cljc`
  - `test/dao/engine_test.cljc`
- `:cljd` MUST come before `:clj` in all `.cljc` reader conditionals.

Read `collab/dao-postgraphics/1798244700-stream-engineer-review-final-p4-r7-engine.glm-5.4.findings.md` first and fix all 7 P2 findings (#1–#7, plus #8 compile->enqueue->schedule-turn->mock integration test!) cleanly while preserving all 15 existing `dao.engine-test` tests:
1. **P2 #1 (`engine.cljc:531-536, 576-581`)**: Key buffer custody pins by `[revision lease-id]` (or refuse duplicate held lease-id across revisions) so releasing a lease on an older revision `[f 3]` never unpins `[f 5]` on the same A/B buffer!
2. **P2 #2 (`engine.cljc:862-872`)**: Map definite refusals (`:refused`, `:readback-failed`, and namespaced `:dao.nao.wgpu/*` terminal outcomes) onto the terminal `:execution-failed` path so an in-flight step and `:writing` buffer never stay wedged forever!
3. **P2 #3 (`engine.cljc:1069-1107`)**: Add an explicit `:needs-restore` custody state after reset/recovery, cleared by an explicit confirm (e.g. `confirm-restore`), so `:buf/a` is never marked `:readable` before physical checkpoint upload!
4. **P2 #4 (`engine.cljc:908-912, 1200-1223`)**: Compare retained-tick `:inputs` across generations (or invalidate prior-generation retained ticks at visual backend switch) so replaying tick 2 with altered `:inputs` after a generation switch cannot overwrite authoritative retained ticks!
5. **P2 #5 (`engine.cljc:958-959`)**: Add a declared history budget (`:max-retained-ticks` / `:max-published`) that backpressures cleanly (refusing without skipping) instead of growing `:retained-ticks` / `:published` unboundedly when checkpoint verification stalls!
6. **P2 #6 (`compute.cljc:222-241`)**: Validate entries at `enqueue` (reject non-maps), refuse `:dao.nao.wgpu/epoch` mismatch instead of silently overwriting it, and add a fence transition (`advance-epoch` / `reset-epoch`) requiring a strictly newer epoch and dropping stale queued commands!
7. **P2 #7 (`engine.cljc:42-50, 69-74, 87`)**: Hoist Jolt `scheme/eval-string` helpers out of `f32-bits` / `bits->f32` to top-level `def`s (matching `earth_moon_batch_core.cljc:17-18`), and add `:jolt` arm to `thrown?` in `engine_test.cljc:752,754`.
8. **P2 #8 (`engine_test.cljc`)**: Add an end-to-end `compile -> enqueue -> schedule-turn -> command/valid? + mock/execute` integration test plus targeted regression tests for P2 #1–#6!

Run:
- `clojure -M:test -n dao.engine-test`
- `clj -M:kondo --lint src/cljc/dao/engine.cljc src/cljc/yang/postgraphics/wgpu/compute.cljc test/dao/engine_test.cljc`
- `mise exec -- cljstyle check src/cljc/dao/engine.cljc src/cljc/yang/postgraphics/wgpu/compute.cljc test/dao/engine_test.cljc`
Report exact file/line changes and test counts.
