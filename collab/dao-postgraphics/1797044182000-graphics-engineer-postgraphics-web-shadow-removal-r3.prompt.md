# Removal round 3 — the last inert references

Same worktree and constraints as rounds 1-2. Your round-2 report flagged three inert `:dummy-depth` references in `src/cljs/dao/postgraphics/web/gpu/device.cljs` (cache initialization and cleanup). The helper that populated that slot is gone.

1. Verify by grep across `src/` and `test/` that nothing else produces or consumes `:dummy-depth` or `dummy-depth`.
2. Remove the three inert references from `device.cljs`. If any is load-bearing (a consumer you missed), keep it and report instead.
3. Re-run: `git diff --check`; `git status --short`; `cljstyle check src/cljs/dao/postgraphics`; `clj -M:kondo --lint src/cljs/dao/postgraphics` (0 errors, no new warning); `bb test:sub:cljs dao.postgraphics` (baseline 421/0); headless Chrome on the two browser test namespaces (baseline 55/349).
4. Final grep: `grep -rn -i "dummy-depth\|:shadow?" src/ test/` must be empty; `grep -rn -i shadow src/cljs/dao/postgraphics/web/` should show only the two capability flags and the two emitted-shader strings you documented.

Report the removed lines, the grep results, and the verification table.
