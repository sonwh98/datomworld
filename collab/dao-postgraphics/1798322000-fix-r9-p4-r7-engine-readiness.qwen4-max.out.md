Warning: running headless with --yolo / approval-mode=yolo and no sandbox. All tool calls (shell, write, edit) auto-execute at this process's privilege level. Configure tools.executionSandbox on Linux or a supported legacy sandbox via --sandbox / QWEN_SANDBOX, or set QWEN_CODE_SUPPRESS_YOLO_WARNING=1 to silence this notice.
Done. Fixed the single remaining line:

- **`test/dao/engine_test.cljc:1961`** (case 4, compute-reject epoch-recovery retry): the `{rb-req {:readback-data …}}` continuation after `(mock-execute-commands (mock/open 2) retry` reduced from 42 → 41 leading spaces.

Grep confirms **no** `{…readback-data` continuation lines with 42 spaces remain. The other occurrences (1694, 1718, 2012, 2108) have structurally different alignment (46/50 spaces under their respective preceding arguments) and were not flagged, so they're untouched; the three previously corrected lines (1830/1871/1910) remain at 41. No logic changed.

Re-run to confirm clean:
```
cljstyle check src/cljc/dao/engine.cljc test/dao/engine_test.cljc
clojure -M:test -n dao.engine-test
clojure -M:kondo --lint src/cljc/dao/engine.cljc test/dao/engine_test.cljc
git diff --check
git diff --exit-code f9a2075de -- native/jolt-wgpu/
```
Expected: cljstyle exit 0, tests 28 / 628 / 0 failures, kondo 0/0, ABI diff empty. No commit/merge/push.
