# Task: Implement `dao.star` Mode 2 — Sub-slice S2a (UCF Pluggable Kernel Seam, Candidacy Deferral, Remote-Holder Entry & Journal Reclamation)

- Timestamp: 1796382327599
- Worktree: `/Users/sto/workspace/wt-daostar-m2-s2`
- Branch: `feat/dao-star-mode2-s2`
- Role: Implementer (`gpt-6.2-sol`)

## Authoritative Specifications
- `docs/design/dao.star.mode2.md` (lines 40–65: kernel seam, 9-cell matrix, 5 layout limits, native module refusal, candidacy deferral, remote-holder entry, candidate journal retention/reclamation)
- `docs/design/yin.vm.semantic.continuation.md` (lines 630–655, 1134–1185)
- `docs/design/dao.star.md` (lines 95–145)

## Hard Guardrails
- **NEVER** modify `src/cljc/yin/vm/ucf/rows/` or `src/cljc/yin/vm/ucf/rows.cljc`.
- All existing UCF callers (when no explicit kernel option/config is supplied) MUST continue defaulting to `:semantic` with zero behavioral regressions across all existing `yin.vm.ucf.*` tests.
- Work **ONLY** in `/Users/sto/workspace/wt-daostar-m2-s2`. Do **NOT** implement `dao.star.custody` or `dao.star.{driver,router,lease}` Mode 2 routing/cart round-trip yet (that is Sub-slice S2b/S2c).

## First Read These Files
- `docs/design/dao.star.mode2.md`
- `src/cljc/yin/vm/semantic/layout.cljc`
- `src/cljc/yin/vm/debruijn/register.cljc` and `src/cljc/yin/vm/debruijn/stack.cljc`
- `src/cljc/yin/vm/ucf/compose.cljc`
- `src/cljc/yin/vm/ucf/holder/export.cljc` and `src/cljc/yin/vm/ucf/holder/driver.cljc`
- `src/cljc/yin/vm/ucf/remote.cljc`
- `test/yin/vm/ucf/compose_rows_test.cljc` and `test/yin/vm/ucf/holder/{driver,export}_test.cljc`

## Deliverables

### 1. Pluggable Kernel Operations (`src/cljc/yin/vm/ucf/holder/kernel.cljc` + wiring in `compose.cljc`, `holder/export.cljc`, `holder/driver.cljc`)
- Support `:register` (`yin.vm.debruijn.register`), `:stack` (`yin.vm.debruijn.stack`), and `:semantic` (`yin.vm.semantic`) via injected kernel operations on source and receiver holders (configured through `holder-config-keys` in `compose.cljc` and options/seams in `driver/source`, `driver/initial`, `export/*`).
- Dispatch `lift-task` and `lower-task` through `yin.vm.semantic.layout` for `:register` and `:stack`, and through `yin.vm.ucf.rows` for `:semantic`.
- Adapt `export/enter`, `export/freeze`, and `export/rehydrate-fenced` to operate cleanly on `:register`, `:stack`, and `:semantic` machine representations (keeping fenced writer and `target-reader` unchanged on authority media).
- Replace semantic-only `sr/run-fuel` (`driver.cljc:2161-2162`) for `:steps` budgeting with the selected kernel's fuel step so `:register`, `:stack`, and `:semantic` all honor `:steps` budgets cleanly.
- Enforce all five `layout.cljc` limits cleanly:
  - **Source `L`** (`:register`/`:stack` lift): refuses before serving with `:yin.k/non-portable` (`:ambiguous-image` — distinct addresses sharing a native image, `:free-env-value` — closure or continuation in free-env) and `:yin.k/unsupported` (`:installs`).
  - **Stack receiver `S`** (`:stack` lower): checks before attach, returns `:yin.k/unsupported` for `:ambiguous-image`, `:installs`, `:free-env-value`, `:retained-ffi` (and note a retained FFI wait requires its original response pair whereas native kernel re-parks on its own pair).
  - **Register receiver `R`** (`:register` lower): applies `S` plus refuses `:continuation-registers` (with payload path) when primitive functions appear in run or parked state, waits, or ready entries (including values, refusals, completion fields), while `:stack` accepts them.
  - **Native module refusal**: both `:register` and `:stack` receivers refuse module-requiring link/install tasks before any attach (`kernel-task` drops `:installs`). Canonical `:semantic` operations continue using semantic UCF checks without native layout limits.

### 2. Sanctioned Candidacy Deferral (`src/cljc/yin/vm/ucf/holder/driver.cljc` + `compose.cljc`)
- Add optional deferral window configuration on source holder via `holder-config-keys` / `driver/source` (disabled/`nil` by default so existing tests/behaviors are unchanged).
- At offer acknowledgment (`K`), journal `K` and an absolute deadline on the source holder's `:clock`.
- While deferred, continue normal `control-step` pumps (renewals, fronts, judge, ledger observation) while suppressing source proposals for `K`.
- End deferral cleanly when `clock >= deadline` **OR** when the ledger shows `K`'s lease ended after a grant to another candidate (supporting the existing-protocol decline where another candidate proposes, obtains the grant inside the window, and releases without a report; source then re-proposes cleanly after lease end).
- Persist deferral state in the source holder's durable journal so restart/reopen preserves `K` and the deadline across source restarts.

### 3. Remote-Holder Entry & Server Candidate Journal Reclamation (`src/cljc/yin/vm/ucf/compose.cljc` / `remote.cljc`)
- Provide / expose a clean composition helper to create one server remote-holder entry (attributed request/reply media + authority front, no driver — check `yin.vm.ucf.remote` first and reuse rather than duplicating).
- Provide explicit reclamation for per-candidate server journals (`compose/file-journals` / `compose/memory-journals`) after durable terminal retirement of that candidate and fencing of retries under its identity (`dao.star.mode2.md:59`).

### 4. New Cross-Platform Test Suite (`test/yin/vm/ucf/holder_kernels_test.cljc`)
- Exercise all **9 cells** (`{:register :stack :semantic} x {:register :stack :semantic}`) through `compose` / `driver` / `export` end-to-end (export, offer, proposal/grant, run to completion / park / return).
- Assert all 5 layout limits (`L`, `S`, `R`, including `:continuation-registers` rejected on `:register` and accepted on `:stack`, and both `:register` & `:stack` refusing module-requiring tasks before attach).
- Assert kernel `:steps` fuel budgeting on `:register`, `:stack`, and `:semantic`.
- Assert candidacy deferral across all three outcomes in `mode2.md:61`:
  1. Delayed browser/competitor delivery wins a fresh export within the deferral window without artificial tick ordering.
  2. Decline via existing protocol (competitor proposes, obtains grant inside window, releases without report) ends deferral so source re-proposes and wins after lease end.
  3. Silent expiry past `clock` deadline ends deferral and lets source re-propose; also verify deferral survives source journal restart/reopen.
- Assert remote-holder entry (attributed media + front, no driver) and candidate journal reclamation after durable terminal retirement & retry fencing.

## Verification Required Before Stopping
Run ALL checks cleanly in `/Users/sto/workspace/wt-daostar-m2-s2` and report exact observed outputs:
1. JVM tests:
   `clojure -M:test -n yin.vm.ucf.holder-kernels-test -n yin.vm.ucf.compose-test -n yin.vm.ucf.compose-rows-test -n yin.vm.ucf.remote-test -n yin.vm.ucf.holder.driver-test -n yin.vm.ucf.holder.export-test -n yin.vm.ucf.holder.evidence-test -n yin.vm.ucf.holder.reader-test -n yin.vm.ucf.holder.writer-test`
2. Node CLJS build & tests (Java 25 + build-level `--config-merge '{:autorun false}'`):
   `PATH="/opt/homebrew/opt/openjdk@25/bin:$PATH" JAVA_HOME="/opt/homebrew/opt/openjdk@25" npx shadow-cljs --config-merge '{:autorun false}' compile test && node target/node-tests.js --test=yin.vm.ucf.holder-kernels-test --test=yin.vm.ucf.compose-test --test=yin.vm.ucf.compose-rows-test --test=yin.vm.ucf.remote-test --test=yin.vm.ucf.holder.driver-test --test=yin.vm.ucf.holder.export-test`
3. Linter:
   `clojure -M:kondo --lint` on every modified and newly created `.cljc`/`.clj` file.
4. Diff & `rows/` guard:
   `git diff --check` (empty, exit 0) and `git status -s -- src/cljc/yin/vm/ucf/rows/ src/cljc/yin/vm/ucf/rows.cljc` (empty).
