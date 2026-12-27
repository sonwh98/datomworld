Lead System Architect read-only review of `feat/p4-r4-gui-l1-l2-wiring` in `/Users/sto/workspace/datomworld-p4-r4-wiring` against `f9a2075de`.
Do NOT edit any files.

`qwen4-max` closed all 4 P2 findings from `1798253000-stream-engineer-review-r2-p4-r4-gui.glm-5.4.findings.md` across:
- `src/cljc/dao/postgraphics/profile.cljc`
- `src/cljc/yang/postgraphics/wgpu/ui.cljc`
- `test/dao/postgraphics/gui_semantics_test.cljc`
- `test/yang/postgraphics/wgpu/gui_composition_test.cljc`

Changes:
1. Replaced host-specific `clojure.core/hash` in `:content-digest` with a deterministic cross-host Jing canonical digest.
2. Unified `gui-effect-coverage` with Layer 1 `world/projection` & `sink-coverage` (admitted §3.1 card lowers `:ok` under a sink proving its projection; gradients + dashed strokes require `:vector/rich-styling`; unsupported paint kinds checked before coverage so `:unsupported-paint` is preserved).
3. Separated gradient `:space` (interpolation space) from untagged-stop source space (profile default).
4. Supported dereferencing scoped Layer 1 admitted Worlds in `lower-ui-node` (and preserved `:id` on `:text/paragraph` child result maps).

Verification already run green:
- `clojure -M:test -n dao.postgraphics.gui-semantics-test -n yang.postgraphics.wgpu.gui-composition-test -n yang.postgraphics.wgpu.ui-test -n dao.postgraphics.dependency-test`: **44 tests, 1,924 assertions, 0 failures, 0 errors**.
- `clj-kondo`: `errors: 0, warnings: 0`.
- `cljstyle check`: exit 0.
- `git diff --exit-code f9a2075de -- native/jolt-wgpu/`: exit 0.

Please inspect `git diff f9a2075de`, independently run `clojure -M:test -n dao.postgraphics.gui-semantics-test -n yang.postgraphics.wgpu.gui-composition-test -n yang.postgraphics.wgpu.ui-test -n dao.postgraphics.dependency-test` and `git diff --exit-code f9a2075de -- native/jolt-wgpu/`, audit for any P0/P1/P2 defects or regressions, and conclude with `COMMIT SIGN-OFF: APPROVE` or `COMMIT SIGN-OFF: REJECT`.
