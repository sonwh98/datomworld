Created-GMT: 2026-12-30 20:25:50 GMT
Created-Local: 2026-12-31 03:25:50 +07
Coding-Agent: glm
Session-ID: b7410649-d83c-46f0-bf05-b27ec30f87ef
# Task: engineer-malleability-layout-r3
Role: Engineer
Implementers:
- Model: glm-5.3-flash | Assigned: 1798662350000 | Status: active | Rationale: Fix Codex R2 finding (route snap-edge-span logical offsets through snap-coord so signed half-pixel tie tests cover snap-coord)

# Follow-Up R3: Fix Codex R2 Finding in `pixel_grid.cljc`

Read `collab/dao-star/1798662240000-reviewer-malleability-layout-r2.gpt-6.2-sol.findings.md`:
- `snap-edge-span` currently computes logical offsets directly without calling `snap-coord`, so negative half-pixel tie fixtures on `:x` never exercise `snap-coord`.
- Route `snap-edge-span`'s start/end logical offset computation through `snap-coord` (so mutating `snap-coord` on negative coords fails `layout_lowering_test.cljc` immediately!).

Re-run JVM (`clojure -M:test -n dao.gui.layout-lowering-test -n dao.gui.layout-integration-test`), targeted CLJS/Node, and `git diff --check`.
