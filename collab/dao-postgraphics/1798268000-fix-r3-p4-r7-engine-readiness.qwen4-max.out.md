All eight review items are addressed. No commits/merges/pushes were made. Per this worktree's edit-only workflow, I have **not** executed the suite — verification is handed off below.

## Changes

### `src/cljc/dao/engine.cljc`

**P1 #1 — Gate GPU dispatch on readable custody; preserve `:needs-restore`**
- `submit-tick` (new clause at **828–833**): when `:backend` is `:wgpu` and the active read buffer's custody state is not `:readable`, refuses `{:event :dao.engine/refused :reason :buffer-needs-restore :buffer … :buffer-state …}` before acquiring a write buffer. `:cpu` is unaffected.
- `replay-from-checkpoint` (**1266–1290**): removed the internal `confirm-restore`; the loop now starts from `restore-events` only. `:cpu` replay recomputes from checkpoint `:values`; `:wgpu` replay hits the new dispatch gate and returns the refusal cleanly. Docstring updated (**1255–1259**).
- `switch-backend` (**1333–1357**): removed the internal `confirm-restore` and its `confirm-ev` from the emitted events; `:needs-restore` survives the generation switch. Docstring updated (**1303–1305**).

**P1 #2 — Reconcile physical revision on post-submission readback failure**
- `apply-result-fact` terminal-failure branch (**926–944**): distinguishes `:readback-failed` / `:dao.nao.wgpu/readback-failed` (compute already committed) from pre-submission refusal. On readback failure it frees the write buffer **and** advances its custody `:revision` by `word/one`, so a fresh retry's `:expected-revision` matches the boundary instead of `:stale`. Pre-submission refusals free at the current revision (unchanged).

**P2 #1 — Same-generation replay input continuity**
- `apply-result-fact` digest gate (**992–1011**): restructured into a `cond`. Digest mismatch still emits `:replay-digest-mismatch` (existing tests preserved); when the digest matches but `(:inputs pending)` ≠ retained `:inputs`, it now rejects `:replay-inputs-mismatch` instead of overwriting authoritative inputs. The pre-dispatch inputs check remains generation-gated (**778–786**), so same-generation tampering with differing output still routes through the digest gate.

**P2 #2 — Finite default budgets; reject `:max-published < 2`**
- New `default-history-budget` = `1024` (**306–309**).
- `open-stage` defaults both limits (**687–688**).
- `validate-stage` now requires `:max-published` integer ≥ 2 (**341–344**).

### `test/dao/engine_test.cljc`
- Requires: added `dao.nao.wgpu.word`, `dao.stream.base64`.
- New helpers: `f32-values->readback-b64`, `readback-b64->f32-values`, `advect-command-batch`, `mock-execute-commands`, `mock-fact`.
- **Lint fix**: the unused `s3` (history-budget replay test) now asserts `(is (= s2 s3))` (~**1505**).
- **P2 #1**: new testing block — f32-identical output (`:wind 1.000000001`) with altered inputs → `:replay-inputs-mismatch`, retained inputs/digest preserved (~**1353**).
- **P1 #1**: new `r7-regression-wgpu-dispatch-requires-readable-custody` (**1375**) covering the dispatch gate, replay/switch preserving the obligation, and `:cpu` replay working directly. Updated the fenced-recovery leg of `ab-ping-pong…` (~**640**) to assert the gate then `confirm-restore` before dispatching `:wgpu`.
- **P2 #2**: new `r7-regression-finite-default-history-budgets` (**1449**).
- **P2 #3 + P1 #2**: reworked `r7-integration-compile-enqueue-schedule-turn-mock-execution` (**1592**): supplies deterministic mock readback bytes, consumes the correlated `:readback-ready` evidence (decodes actual bytes, audits them against the CPU reference), and publishes from that evidence. Added a second testing block proving that after a post-submission `:readback-failed`, the custody revision reconciles to `[2 0]` and a fresh mock retry succeeds with no `:stale`/refusal.

## Verification handoff (not executed here)
```
clojure -M:test -n dao.engine-test
clojure -M:kondo --lint src/cljc/dao/engine.cljc test/dao/engine_test.cljc
cljstyle check src/cljc/dao/engine.cljc test/dao/engine_test.cljc
```
Suite should now report **24 tests**. Risk areas to watch in the run output: the mock `:submit :reject` readback path (no `:refused`/`:stale` facts, `buf/b` stays readable at `[2 0]`), and the `:cpu` replay custody assertion (`buf/b` `:readable` after publication). I did not run these gates; send me any failing test/line and I'll fix from the output.
