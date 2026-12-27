You are the Frontend & Graphics Engineer working in `/Users/sto/workspace/datomworld-p4-r4-wiring` (`feat/p4-r4-gui-l1-l2-wiring`).

CRITICAL:
- Work ONLY inside `/Users/sto/workspace/datomworld-p4-r4-wiring`.
- Do NOT commit, merge, or push. Do NOT touch `native/jolt-wgpu/`.
- Scope files ONLY:
  - `src/cljc/dao/postgraphics/profile.cljc`
  - `src/cljc/yang/postgraphics/wgpu/ui.cljc`
  - `test/dao/postgraphics/gui_semantics_test.cljc`
  - `test/yang/postgraphics/wgpu/gui_composition_test.cljc`
- `:cljd` MUST come before `:clj` in all `.cljc` reader conditionals.

Read `collab/dao-postgraphics/1798253000-stream-engineer-review-r2-p4-r4-gui.glm-5.4.findings.md` first and fix all 4 P2 findings cleanly (preserving all 18 existing `gui-semantics-test` / `gui-composition-test` and 24 `ui-test` tests):
1. **Replace host-specific `clojure.core/hash` in `:content-digest` (`ui.cljc`)** with a deterministic cross-host Jing canonical digest (via `dao.jing` or canonical deterministic hash so identical input produces identical backdrop prefix reuse keys across JVM, CLJS, CLJD, and Jolt).
2. **Unify `gui-effect-coverage` (`profile.cljc` & `ui.cljc`) with Layer 1 `world/projection` & `sink-coverage`**:
   - Ensure a Layer 1-admitted §3.1 card (`:combinations #{:shadow :backdrop}`, `:descriptors #{:text/outlined :vector/rich-styling}`) lowers `:ok` when the sink proves Layer 1 projection capabilities (not refused with `:mandatory-isolation-cannot-be-disabled`), and require `:vector/rich-styling` when lowering gradients + dashed strokes.
3. **Separate gradient `:space` (interpolation space) from untagged-stop source space (`ui.cljc`)**:
   - Per v11:152 and `world.cljc:1580-1586`, untagged RGBA stops are in the profile default source space, while `:space` (or `:interpolation-space`) is the interpolation space — so untagged `[0.5 0.5 0.5 1]` stops under `:linear-srgb` profile with `:space :srgb` decode to `0.5` in `:linear-srgb`, NOT `0.214`!
4. **Support dereferencing scoped Layer 1 admitted Worlds in `lower-ui-node` (`ui.cljc`)**:
   - Accept a `:nodes` / scoped World map in context (or a scoped World directly) so child references like `[:root/menu :panel]` resolve cleanly instead of being refused `:invalid-node`.

Add targeted regression tests for all 4 fixes, then run:
- `clojure -M:test -n dao.postgraphics.gui-semantics-test -n yang.postgraphics.wgpu.gui-composition-test -n yang.postgraphics.wgpu.ui-test -n dao.postgraphics.dependency-test`
- `clj -M:kondo --lint src/cljc/dao/postgraphics/profile.cljc src/cljc/yang/postgraphics/wgpu/ui.cljc test/dao/postgraphics/gui_semantics_test.cljc test/yang/postgraphics/wgpu/gui_composition_test.cljc`
- `mise exec -- cljstyle check src/cljc/dao/postgraphics/profile.cljc src/cljc/yang/postgraphics/wgpu/ui.cljc test/dao/postgraphics/gui_semantics_test.cljc test/yang/postgraphics/wgpu/gui_composition_test.cljc`
Report exact file/line changes and test counts.
