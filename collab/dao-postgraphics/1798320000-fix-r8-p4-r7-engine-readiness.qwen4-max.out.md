Warning: running headless with --yolo / approval-mode=yolo and no sandbox. All tool calls (shell, write, edit) auto-execute at this process's privilege level. Configure tools.executionSandbox on Linux or a supported legacy sandbox via --sandbox / QWEN_SANDBOX, or set QWEN_CODE_SUPPRESS_YOLO_WARNING=1 to silence this notice.
Done. Applied the one-space continuation corrections (42 → 41 leading spaces, aligning under the `[` above) in `test/dao/engine_test.cljc`:

- **~1829** (case 1): `{rb-req {:readback-data …}}` — fixed.
- **~1870** (case 2) and **~1910** (case 3): `{retry-rb {:readback-data …}}` — this byte-identical line occurs in two test cases, so both received the same 42→41 correction (cljstyle flags both identically; fixing only one would leave the gate red).
- **~1961** (case 4): left untouched — its call is `(mock-execute-commands (mock/open 2) retry …)` with different alignment and was not flagged.

No logic changed; only leading whitespace on those continuation lines. No commit/merge/push.

Re-run to confirm:
```
cljstyle check src/cljc/dao/engine.cljc test/dao/engine_test.cljc
clojure -M:test -n dao.engine-test
clojure -M:kondo --lint src/cljc/dao/engine.cljc test/dao/engine_test.cljc
```
Expected: cljstyle exit 0, tests 28 / 628 / 0 failures, kondo 0/0. If cljstyle still flags any line, paste its exact diff and I'll apply that indentation verbatim.
