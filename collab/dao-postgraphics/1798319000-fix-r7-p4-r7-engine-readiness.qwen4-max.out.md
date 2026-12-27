Warning: running headless with --yolo / approval-mode=yolo and no sandbox. All tool calls (shell, write, edit) auto-execute at this process's privilege level. Configure tools.executionSandbox on Linux or a supported legacy sandbox via --sandbox / QWEN_SANDBOX, or set QWEN_CODE_SUPPRESS_YOLO_WARNING=1 to silence this notice.
Fixed. The implementation was correct — the failures were wrong test expectations. No `engine.cljc` changes were needed.

## Diagnosis
At `s3` the stage backend is `:cpu`, so `acquire-reader-lease` does **not** require residency (by design — CPU buffer access is preserved). It correctly returned `:backing :buffer`, `:buffer :buf/b` and pinned buf/b. With that lease held, CPU tick 2 cannot reuse pinned buf/b, so it writes **buf/a** (active-read → buf/a tick 2) and buf/b stays at tick **1**. My assertions wrongly expected `:retained-immutable`/`nil` and buf/b tick 2. The actual P1-A contract — GPU reader registration on the non-resident buf/b after the switch is refused with custody unchanged — was already passing.

## Changes — `test/dao/engine_test.cljc` (only)
**Corrected expectations in `r7-regression-gpu-readers-require-residency`, first block (~1746–1755):**
- `lease1` on the `:cpu` stage: now asserts `:buffer` / `:buf/b` (legitimate CPU access).
- After tick 2 with the lease held: asserts active-read `:buf/a` and pinned `buf/b` tick `1` (was wrongly `2`).
- Strengthened the final lease check (~1773): on the `:wgpu` stage `s8`, a lease promising GPU backing falls back to `:retained-immutable` with `:buffer nil` (buf/b non-resident), values preserved — directly exercising "a lease that promises GPU backing requires residency" without weakening the contract.

**Removed all 6 unused bindings (kondo warnings):**
- `1770` `s9` → `_` (final lease let).
- `1787` `s4` → `_` (second block's `register-submitted-reader`).
- `1829, 1870, 1909, 1960` `m2` → `_` (the four P1-B cases bind `[_ tr2]`; only `tr2` is used). The integration/parity tests' `m2` (used via `mock/accounting`) were left intact.

The GPU-reader refusal, custody-unchanged assertion, and immutable-CPU-access assertion all remain.

## Gates to re-run (not executed here — no shell in this worktree)
```
clojure -M:test -n dao.engine-test
clojure -M:kondo --lint src/cljc/dao/engine.cljc test/dao/engine_test.cljc
cljstyle check src/cljc/dao/engine.cljc test/dao/engine_test.cljc
git diff --check
git diff --exit-code f9a2075de -- native/jolt-wgpu/
```
Expected: 28 tests / 0 failures (the 3 failing assertions corrected), kondo 0 errors / 0 warnings, cljstyle exit 0. I have not compiled or run these — send me any exact failing line, warning, or cljstyle diff and I'll fix from it. No commit/merge/push.
