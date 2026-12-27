Warning: running headless with --yolo / approval-mode=yolo and no sandbox. All tool calls (shell, write, edit) auto-execute at this process's privilege level. Configure tools.executionSandbox on Linux or a supported legacy sandbox via --sandbox / QWEN_SANDBOX, or set QWEN_CODE_SUPPRESS_YOLO_WARNING=1 to silence this notice.
All GPU-reader registrations are consistent with the new residency model (the pin test now opens GPU; the reset test confirms restore before registering; P1-3 and the new probes expect refusal). Both round-4 P1s are fixed. No commits/merges/pushes; `native/jolt-wgpu/` untouched. **I could not execute the gates** (no shell in this worktree; project rule forbids delegating for a shell), so totals below are your reported baseline, not a run I performed.

## Changes

### `src/cljc/dao/engine.cljc`

**P1-A — CPU-only opens grant no GPU residency**
- `make-custody` (**399–410**): new `gpu?` param; `:buf/a` `:gpu-resident?` is `(boolean gpu?)` instead of unconditional `true`.
- `open-stage` (**733**): passes `(= :wgpu backend)` — a CPU-only open (`:wgpu-available? false`) seeds tick 0 **without** residency.
- `reset-to-checkpoint` new-epoch (**~1225**): passes `false` (then forces `:needs-restore`).
- Effect: `register-submitted-reader` on tick 0 of a CPU-only open now refuses (`:buffer-reused`, `:observed-gpu-resident? false`, custody unchanged); an exact switch to `:wgpu` flags the non-resident `:buf/a` `:needs-restore`, so dispatch refuses `:buffer-needs-restore` until `confirm-restore`. CPU leases preserved.

**P1-B — ambiguous WGPU failures quarantine instead of guessing**
- Terminal-failure branch (**972–1000**): a `:wgpu` failure is resolved only when **both** `:compute-submitted?` and `:write-failed?` are present. Omitted/partial evidence → `quarantine-write-buffer … :failed-write` + `:halted-quarantine` (no stale/unreadable reuse). Full evidence: `write-failed?` → quarantine; else release, advancing revision iff `compute-submitted?`. `:cpu` failures always free unchanged (retryable). Removed the keyword-based defaults.
- `release-write-buffer` (**482–496**): simplified to `[custody write-id backend compute-submitted?]` (quarantine moved to caller); four rejection branches updated to `… true`.
- `apply-result-fact` docstring (**909–928**): describes the quarantine-on-ambiguity contract.

### `test/dao/engine_test.cljc`
- Pin-test positive fixture (**558–563**): now opens as a `:wgpu` stage (`{:wgpu-available? true :exact-f32-parity? true}`) so tick 0 residency is established explicitly.
- New `r7-regression-cpu-only-open-grants-no-gpu-access` (**1740**): the unavailable-device probe — GPU reader refused, CPU lease preserved, exact switch + dispatch refused until confirm.
- Extended `r7-regression-terminal-failure-tracks-compute-submission` with **omitted-evidence** (ambiguous readback refusal → quarantine, no stale retry, epoch-recovery completes), **partial-evidence** (one flag → quarantine), and **CPU-retryable** (no evidence → free + retry) blocks.

Suite is now **29 deftests** (was 28). No 42-space continuation lines; new `fn`/map forms use canonical indentation.

## Gates to run (not executed here)
```
clojure -M:test -n dao.engine-test
clojure -M:kondo --lint src/cljc/dao/engine.cljc test/dao/engine_test.cljc
cljstyle check src/cljc/dao/engine.cljc test/dao/engine_test.cljc
git diff --check
git diff --exit-code f9a2075de -- native/jolt-wgpu/
```
Baseline you reported: 28 / 628 / 0 failures. My changes add 1 test plus assertions; I have **not** compiled or run them. Static hand-review found forms balanced and the residency/quarantine logic consistent with the boundary, but that is not a substitute for the gate — send me any exact failing test/line, kondo warning, or cljstyle diff and I'll fix from it.
