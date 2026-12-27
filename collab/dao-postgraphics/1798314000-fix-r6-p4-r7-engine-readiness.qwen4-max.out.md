Warning: running headless with --yolo / approval-mode=yolo and no sandbox. All tool calls (shell, write, edit) auto-execute at this process's privilege level. Configure tools.executionSandbox on Linux or a supported legacy sandbox via --sandbox / QWEN_SANDBOX, or set QWEN_CODE_SUPPRESS_YOLO_WARNING=1 to silence this notice.
Both round-3 P1s are fixed. No commits/merges/pushes; `native/jolt-wgpu/` untouched. **I could not execute the gates** (no shell tool in this worktree; project rule forbids delegating for a shell), so the totals below are your reported baseline, not a run I performed.

## Changes

### `src/cljc/dao/engine.cljc`

**P1-A — GPU readers/leases require residency**
- `buffer-matches-revision?` (**531–543**): added a `require-residency?` arity; the physical match now also checks `:gpu-resident?` when required.
- `register-submitted-reader` (**~610–635**): requires residency (`… true`); refusal leaves custody unchanged and reports `:observed-gpu-resident?`.
- `acquire-reader-lease` (**~556–575**): promises `:buffer` GPU backing only when resident — required for `:wgpu` stages, not `:cpu`; otherwise falls back to `:retained-immutable` (CPU access preserved). Result carries `:gpu-resident?`.

**P1-B — track compute submission & failed-write validity separately from readback**
- `release-write-buffer` (**479–505**): new signature `[custody write-id backend compute-submitted? write-failed?]`. `compute-submitted?` advances the custody revision; `write-failed?` **quarantines** the buffer (`:failed-write`, out of circulation) instead of freeing; otherwise frees and clears the in-flight `:unreadable?` mark.
- `submit-tick` dispatch (**~875**): marks the `:wgpu` write buffer `:unreadable? true` while in flight.
- `apply-result-fact` (**928–930, 974–1003**): accepts optional `:compute-submitted?` / `:write-failed?` evidence (defaults from the keyword when absent); a failed `:wgpu` write quarantines B and sets `:halted-quarantine`, emitting `:quarantined? true`.
- Four publication-rejection branches (**1022, 1030, 1045, 1065**): `release-write-buffer … true false` (submitted, valid write).
- `commit-write-buffer` (**~475**) clears `:unreadable?` on publish; `reset-to-checkpoint` (**~1235–1248**) clears it on recovery.

### `test/dao/engine_test.cljc`
- New helper `run-batch-to-failure` (**164–178**): executes the batch through the failing command and selects its actual terminal fact by event+request+epoch.
- New `r7-regression-gpu-readers-require-residency` (**1736**): the pinned-historical probe (GPU reader refused on CPU-only buf/b, custody unchanged, immutable CPU access preserved) + a GPU-resident positive case.
- New `r7-regression-terminal-failure-tracks-compute-submission` (**1795**): all four table cases with custody-derived retries — compute validation-failed (B `[1 0]`), readback validation-failed (B `[2 0]`), readback reject (B `[2 0]`), compute reject (B quarantined → epoch-recovery retry).
- Updated the existing failed-readback integration test (**~1832**) to forward correlated `:compute-submitted? true :write-failed? false` (readback failed, compute submitted, write valid).

Suite is now **28 deftests** (was 26). New anonymous `fn` bodies use the canonical cljstyle indentation (body on its own line at +2).

## Gates to run (not executed here)
```
clojure -M:test -n dao.engine-test
clojure -M:kondo --lint src/cljc/dao/engine.cljc test/dao/engine_test.cljc
cljstyle check src/cljc/dao/engine.cljc test/dao/engine_test.cljc
git diff --check
git diff --exit-code f9a2075de -- native/jolt-wgpu/
```
Baseline you reported: 26 tests / 574 assertions / 0 failures. My changes add 2 tests plus assertions; I have **not** compiled or run them. Static hand-review found the forms balanced and the four mock cases consistent with the boundary's `failed-writes`/settlement behavior, but that is not a substitute for the gate — send me any exact failing test/line, kondo warning, or cljstyle diff and I'll fix from it.
