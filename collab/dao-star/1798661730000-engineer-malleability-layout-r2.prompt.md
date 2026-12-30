Created-GMT: 2026-12-30 20:15:30 GMT
Created-Local: 2026-12-31 03:15:30 +07
Coding-Agent: glm
Session-ID: b7410649-d83c-46f0-bf05-b27ec30f87ef
# Task: engineer-malleability-layout-r2
Role: Engineer
Implementers:
- Model: glm-5.3-flash | Assigned: 1798661730000 | Status: active | Rationale: Fix Codex R1 findings (2 MAJOR dead-code branches + 1 MINOR arity forwarding) in Slice 2 (layout)

# Follow-Up R2: Address Codex Review Findings for Slice 2 (`layout`)

Read `collab/dao-star/1798661520000-reviewer-malleability-layout.gpt-6.2-sol.findings.md` and fix all 3 findings:

1. **MAJOR-1 (`pixel_grid.cljc`):** `snap-coord`, `snap-edge-span`, and `snap-rect` are dead private helpers never reached by `snap-device-geometry`. Either remove those uncalled dead private helpers (keeping only what `snap-device-geometry` and `add-coord` actually use) OR route `snap-device-geometry` through them so every retained helper is genuinely executed by the public tests while preserving exact one-snap-per-distinct-boundary behavior.
2. **MAJOR-2 (`layout.cljc`):** `cross-align-offset` handles invalid `cap-height` before calling `cap-height-center-offset`, leaving `cap-height-center-offset`'s invalid-cap fallback branch dead/unreached. Consolidate the invalid-cap handling into ONE place (e.g., delegate optical-center directly to `cap-height-center-offset` and let it own the fallback, or inline cleanly) so every retained branch is genuinely exercised by the public `cross-align-offset` tests.
3. **MINOR-1 (`layout.cljc`):** In `build-index` 1-arity, forward `(viewport/build-index extents)` directly instead of duplicating default options.

Re-run JVM (`clojure -M:test -n dao.gui.layout-tex-test -n dao.gui.layout-paragraph-test -n dao.gui.layout-index-test -n dao.gui.layout-lowering-test -n dao.gui.layout-integration-test -n yang.gui.stage1-test`), targeted CLJS/Node, CLJD/Dart, and `git diff --check`.
