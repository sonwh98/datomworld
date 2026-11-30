Created-GMT: 2026-11-30 00:45:00 GMT
Created-Local: 2026-11-30 01:45:00 +07
Orchestrator-executed gate evidence (plan mode blocks YOUR test runs; these are real runs
by the orchestrator on the patched worktree, post-3-way-apply, base 0930ee38):

clojure -M:test -n datomworld.demo.window-resize-test -> Ran 9 tests, 54 assertions, 0 failures, 0 errors
clojure -M:test -n datomworld.demo.earth-moon-mac-test -> Ran 8 tests, 58 assertions, 0 failures, 0 errors
clojure -M:test -n datomworld.demo.windowed-skip-test -> Ran 7 tests, 85 assertions, 0 failures, 0 errors
clojure -M:test -n dao.postgraphics.wgpu-renderer-test -> Ran 18 tests, 280 assertions, 0 failures, 0 errors

Live mac gates (orchestrator-run, Metal): RESIZE physical=[1000 700] marker present;
overlay/text re-rendered and asserted at 1000x700; READBACK PASS; exit 0. Earth_moon
120 frames presented=120 skipped=0.
