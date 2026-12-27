Codex Architect (`1798269200-architect-review-p4-r4-gui-l1-l2-wiring.codex.findings.md`) verified **44 tests / 1,924 assertions / 0 failures**, **0 P0, 0 P1**, and closed canonical Jing digest, gradient source/interpolation separation, and paragraph `:id` preservation! Only **3 tiny P2s** remain in `/Users/sto/workspace/datomworld-p4-r4-wiring`:

1. **P2 #1 (`profile.cljc:1407-1433`, `ui.cljc:3298-3313`) — Exact Layer 1 descriptor & combination matching**:
   - Currently the coverage bridge treats unrelated isolation combinations as interchangeable and omits `:vector/rich-styling` for shadows/backdrops:
     - Shadow without `:vector/rich-styling`: Layer 1 refuses, Layer 2 returned `:ok`.
     - Opacity 0.5 with only `:shadow` combination: Layer 1 refuses, Layer 2 returned `:ok`.
     - Multiply blend with `:multiply` combination: Layer 1 covers, Layer 2 refused.
   - Fix: Read `world/node-descriptors` and `world/node-combinations` in `src/cljc/dao/postgraphics/world.cljc` and derive/enforce the exact required descriptors (including `:vector/rich-styling` for shadows/backdrops/rich paints) and exact requested combinations (`:multiply`, `:shadow`, `:backdrop`, etc. — no treating unrelated combinations as interchangeable!) while keeping existing `gui-semantics-test` / `gui-composition-test` tests green!
2. **P2 #2 (`ui.cljc:3224-3235`) — `resolve-node-ref` must validate reference root identity**:
   - Currently `resolve-node-ref` extracts only `(second ref)`, so `[:root/b :x]` against a `:root/a` World silently resolved to `:x`!
   - Fix: Validate that `(first ref)` matches the owning World's root (per `world.cljc:2176-2178`) and return a structured `:refused` on root mismatch!
3. **P2 #3 (`ui.cljc:3302-3315`) — Validate paint kinds BEFORE evaluating effect coverage**:
   - A `:conic` fill combined with a dashed stroke under a sink lacking `:vector/rich-styling` returned `:effect-unsupported` instead of `:unsupported-paint`.
   - Fix: Validate fill/stroke paint kinds FIRST before calling `gui-effect-coverage` so `:unsupported-paint` is always reported ahead of missing capability coverage!

Add targeted regression tests for all 3 P2s in `test/yang/postgraphics/wgpu/gui_composition_test.cljc`, do NOT commit/merge/push, and report exact file/line changes.
