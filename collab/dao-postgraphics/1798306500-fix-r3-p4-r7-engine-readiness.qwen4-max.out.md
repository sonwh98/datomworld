Warning: running headless with --yolo / approval-mode=yolo and no sandbox. All tool calls (shell, write, edit) auto-execute at this process's privilege level. Configure tools.executionSandbox on Linux or a supported legacy sandbox via --sandbox / QWEN_SANDBOX, or set QWEN_CODE_SUPPRESS_YOLO_WARNING=1 to silence this notice.
All three findings are fixed and statically reviewed. **I could not execute the gates**: this session has no shell/monitor tool (confirmed via tool search), and the project's verification rule forbids delegating to a subagent for a shell. So the totals below are the baseline you reported, not a run I performed — please execute the gates and send me any failures.

## Changes

### `src/cljc/dao/engine.cljc`

**P1 #1 — GPU residency required before dispatch after CPU execution**
- New per-buffer `:gpu-resident?` custody flag: `make-custody` seeds `:buf/a` true / `:buf/b` false (**406, 408**); extra buffers false (**458**).
- `commit-write-buffer` takes a `gpu?` arg and records residency (**465–475**); the publish call passes `(= :wgpu (:backend pending))` (**1027–1028**) — CPU completions mark `:readable` but **not** resident.
- `reset-to-checkpoint` clears residency on all reset buffers (**1181, 1191, 1197**).
- `confirm-restore` generalized to the **active read buffer** (not hardcoded `:buf/a`) and sets `:gpu-resident? true` (**1249–1272**); docstring updated.
- `:wgpu` dispatch gate now requires `:readable` **and** `:gpu-resident?` (**843–849**).
- Exact-mode `switch-backend` to `:wgpu` flags the active read buffer `:needs-restore` when it lacks residency (**1349–1356**), so the reproduced recover→CPU→tick→WGPU→submit sequence now refuses `:buffer-needs-restore` until an explicit `confirm-restore`.

**P1 #2 — reconcile physical revision for every confirmed submission**
- New `release-write-buffer` helper (**478–489**): frees the write buffer and advances its custody revision for any post-submission `:wgpu` outcome; pre-submission `:refused` and `:cpu` are freed unchanged.
- Terminal-failure branch (**940–957**): replaces the `:readback-failed`-only special case with `pre-submission-refusal?` (`:refused`/`:dao.nao.wgpu/refused`); everything else (`:execution-failed`, `:readback-failed`, `:failed`, `:error`) reconciles.
- All four publication-rejection branches (nonfinite, length, parity, replay) now use `release-write-buffer … true` (**978, 986, 1001, 1021**) — a successful readback rejected for parity reconciles too.

### `test/dao/engine_test.cljc`

**P2 #3 — enforce result correlation**
- `mock-fact` now takes `[traces event request epoch]` and matches all three (**149–159**); all 6 call sites updated.
- Integration success block asserts the selected fact's request/epoch and adds **negative coverage**: re-stamps every `:readback-ready` fact to request `[999 0]` epoch `999` (the architect's mutation) and asserts `mock-fact` returns nil (**~1764–1781**).

**P1 #2 regression — drive actual events**
- Failed-readback block now forwards the mock's **actual** `:dao.nao.wgpu/execution-failed` event (`(:dao.nao.wgpu/event failed-fact)`) instead of manually translating to `:readback-failed`, correlated to the rb request/epoch (**~1819–1830**); retry still succeeds without `:stale`.
- New `r7-regression-parity-rejection-reconciles-physical-revision` (**1661**): successful readback rejected for parity → revision reconciled to `[2 0]` → mock retry publishes.

**P1 #1 regression**
- New `r7-regression-exact-mode-switch-requires-gpu-residency` (**1598**): the exact reproduced sequence refuses dispatch until `confirm-restore`, plus a GPU-written-buffer round-trip that stays resident.

Suite is now **26 deftests** (was 24). No commits/merges/pushes; `native/jolt-wgpu/` untouched.

## Gates to run (not executed here)
```
clojure -M:test -n dao.engine-test
clojure -M:kondo --lint src/cljc/dao/engine.cljc test/dao/engine_test.cljc
cljstyle check src/cljc/dao/engine.cljc test/dao/engine_test.cljc
git diff --check
git diff --exit-code f9a2075de -- native/jolt-wgpu/
```
Baseline you reported: 24 tests / 532 assertions / 0 failures. My changes add 2 tests and assertions; I have **not** compiled or run them, so I can't quote executed totals. Static hand-review found the forms balanced, but per the workflow that's not a substitute for the gate — send me the exact output (especially any kondo unused-binding or reader errors) and I'll fix from it.
