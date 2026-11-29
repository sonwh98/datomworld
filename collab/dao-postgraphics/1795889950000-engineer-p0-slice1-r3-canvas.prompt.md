Created-GMT: 2026-11-28 18:57:00 GMT
Created-Local: 2026-11-29 01:57:00 +07
Coding-Agent: codex
Session-ID: 01a22365-0c6a-7270-82cc-22c49bc28e03 (resume)
# Task: P0 slice 1 final cleanup — migrate legacy canvas fixtures

Your slice is green everywhere except `web/canvas_test.cljs` (2 failures: legacy clear-draw
fixtures predating the ordered-segment lowering). ALLOWLIST EXPANSION for this final pass:
you may now also edit `src/cljs/dao/postgraphics/web/canvas.cljs` and
`test/dao/postgraphics/web/canvas_test.cljs` — ONLY to migrate the legacy clear-draw fixtures
and their canvas replay to the new segment/attachment operations (mechanical reconciliation;
same pattern you used for gpu.cljs). Flutter (cljd) stays excluded — note it as deferred.
If canvas reconciliation turns out non-mechanical, stop, document, and leave the fixture
migration as the only goal.

Run: `timeout 120 clojure -M:cljs -m shadow.cljs.devtools.cli --config-merge '{:ns-regexp "^dao.postgraphics.web.canvas-test$"}' compile test` and re-run `-n dao.postgraphics.web.gpu-test` to confirm no regression. Report exact counts.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
