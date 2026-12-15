Created-GMT: 2026-12-14 (see Completed stamps in the dispatch handback)
Lane: qwen (qwen4-max) — transient-boundary mob
Branch: transient-boundary-qwen, base HEAD 0c0c96e4
Targets: src/cljc/yin/vm/debruijn/register.cljc, src/cljc/yin/vm/debruijn/stack.cljc

# Transient boundary mob — cheap effect boundaries (register + stack)

## VERIFICATION LIMIT (read first)

This session had **no shell execution tool**. `tool_search` for
`run_shell_command` / `monitor` / `bash` / `exec` returns nothing; a
`general-purpose` subagent confirmed it has the same empty execution set; the
`codex` executor terminates with `status failed` (not authenticated/installed)
and the `claude-code` adapter is absent (`spawn claude-agent-acp ENOENT`).
**Therefore none of the mandated test commands were executed.** I will not
present hand-review as compiled-green. Everything below about correctness is
static reasoning against `step1`, plus delimiter/reference sweeps — not a test
run. The orchestrator (which has a shell) must run the commands in
"Commands to run" before trusting the W5 prediction.

The companion `…qwen.candidate.patch` was **reconstructed by hand** (no
`git diff` available). It is a single contiguous hunk per file built from the
exact replaced block. Because I could not `git apply --check` it, regenerate
the authoritative patch from the uncommitted worktree before transporting it:

```sh
git diff -- src/cljc/yin/vm/debruijn/register.cljc src/cljc/yin/vm/debruijn/stack.cljc \
  > collab/yin-vm/1797261830000-engineer-transient-boundary-mob.qwen.candidate.patch
```

The implementation itself is present, uncommitted, in the two src files.

## What changed

`IVM/step` and `step1` are **untouched** in both kernels (single-step debugging
and the equivalence reference). `semantic.cljc` untouched. Only the
`run-scheduler` hot path was replaced, plus a new public `run-fuel` entry point
(the native fuel entry the harness/orchestrator passes as a slicer). No new
requires; no config changes; no commits.

New private helpers per kernel: `hot-snapshot` (materialize), `hot-view`
(persistent view for payload builders), `hot-resume` (O(1) re-transient),
`hot-frame`/`hot-return-registers` (register) and `hot-top`/`hot-truncate!`/
`hot-effect` (stack). `run-active-continuation` is the loop/recur body.

## Mechanisms applied, per boundary, with complexity

### M1 — effect ops inlined in the loop/recur body

Both loops now dispatch **every** opcode in the `case`, including `:define`,
`:store-put`, `:gensym`, `:halt`, `:current-continuation`, `:stream-make`,
`:stream-cursor`, `:stream-close`, `:stream-put`, `:stream-next`, `:park`,
`:resume`, `:ffi-call`, and the `:call` `:host-fn` effect path. The round-2
"fall back to `step1` for anything not in the hot case" branch is gone (only a
truly unknown opcode throws). The transient register file / operand stack and
the transient return-frame continuation stay alive across an effect that does
not park.

Why this is cheap: the engine effect handlers (`engine/handle-effect` and
`handle-make/put/next/cursor/close`, `put-active`, `gensym`) read only
`:store`/`:module-stores`/`:resources`/`:heap`/`:id-counter`/gate/`:value` —
**never** `:registers`/`:stack`/`:continuation`/`:frames`/`:pc`/`:store-of`
(verified by grep across `engine.cljc`: the only mentions of those keys are in
`operator-kind` and comments). Telemetry `snapshot-datoms` reads
`:control/:env/:store/:k/:parked/:value/:resources`, none of which the de Bruijn
kernels carry transiently. So the loop passes its persistent base `state`
straight to the engine and keeps the live locals in loop bindings; no
materialize → persistent-step → re-transient round-trip per effect step.

- `:define` / `:store-put`: `engine/put-active` on the base, then `assoc!`/`conj!`
  the value into the live transient. **O(1)** register/stack edit, no freeze.
- `:gensym`: `engine/gensym` (counter only). **O(1)**, no freeze.
- `:stream-make` / `:stream-cursor` / `:stream-close`: never park; call
  `handle-effect` with nil park builders, write the result into the live
  transient. **O(1)** edit, no freeze.
- `:stream-put` / `:stream-next`: may park. The wait-entry payload is built
  **lazily** inside the park-entry builder, so a non-parking put/next keeps both
  transients alive (**O(1)**); only an actual park freezes (see M3).
- `:current-continuation`: capture — see M3.
- `:call` `:host-fn` effect and `:call` `:continuation`, `:resume`, `:ffi-call`,
  `:park`: genuine effect/abort/park boundaries — materialize once (see M3).
  These are not on the W1–W5 compute hot path; W5 reaches effects through the
  `:stream-*` opcodes and `:current-continuation`, which are the cheap paths.

### M2 — O(1) park/resume round-trips

Every persisted snapshot is a `PersistentVector`: `hot-snapshot` calls
`persistent!` on the live transient register file / operand stack and on the
transient return-frame continuation. `persistent!` on a transient vector is an
**O(1) edit-root flip, no copy**. Resume (`hot-resume`, and the loop entry) calls
`transient` on those immutable `PersistentVector`s — also an **O(1) edit-root
flip**. There is **no `into []` and no whole-collection rebuild on any boundary
path**. The round-2 O(n) tax was `(transient (into [] (:stack next-state)))`
because `subvec` is not `IEditableCollection`; this implementation never
snapshots a `subvec` (the operand stack is truncated in place with
`hot-truncate!`/`pop!` and materialized with `persistent!`, always yielding a
plain `PersistentVector`). Multi-shot safe: a captured/parked entry is an
immutable persistent value; each invocation builds a **fresh** transient from
it, so two invocations of the same capture cannot alias editable state.

### M3 — selective freeze

Only containers that actually escape get `persistent!`:

- **Continuation capture** (`:current-continuation`): the payload escapes into
  the reified continuation value.
  - Register: the payload reads live registers **by index** (`nth` on the
    transient vector answers), so the register file is **not** frozen — only the
    return-frame continuation `k` is frozen (`persistent! k`), then re-transiented
    O(1) to continue. The sparse live-register pairs are read straight from the
    transient.
  - Stack: the whole operand stack escapes in the payload, so both the operand
    stack and `k` are frozen, then re-transiented O(1).
- **Park** (`:stream-put`/`:stream-next` actual park, `:park`, `:ffi-call`): the
  wait/parked entry carries the registers/stack and continuation, so they are
  frozen **once** into the entry and the blocked/halted state. The lazy builder
  freezes `k` (register) or stack+`k` (stack) only when the engine actually
  parks; the blocked state is then synced (`:pc :frames :registers/:stack
  :continuation :store-of`) to match `step1`'s blocked state exactly.
- **Halt / fuel-exit**: `hot-snapshot` materializes once.
- Ordinary persistent **values** (closures, refs, datoms) cross boundaries as-is;
  they are never re-wrapped. The lexical environment `:frames` and closure
  frames are never transient (carried as persistent loop bindings).

## Invariants argued (static, not test-proven)

- **Zero escaping transients**: every returned state goes through `hot-snapshot`
  or a persistent restore/effect result whose carried fields are synced before
  return. Transients live only in loop bindings and die at the boundary that
  materializes them. The lazy park builder freezes before the entry escapes.
- **step vs run equivalence**: each inlined case was written to mirror `step1`'s
  field updates exactly, including `:value` tracking (register carries a `value`
  binding updated on return/halt/effect; stack carries `:value` in the base
  state, updated by `handle-effect`/halt/return-halt). The pure-op call/return
  mechanics are identical to the round-2 candidate that passed parity.
- **store-write audit**: `:define`/`:store-put`/`:vm/store-put` still route
  through `engine/put-active` → `engine/store-put` (the one audited write).
- **multi-shot**: captured entries are immutable; fresh transient per invocation.
- **E/frames never transient**: `:frames` is a persistent loop binding.

## Static verification performed (in lieu of a compiler)

- Deepest closer of each `run-active-continuation` verified by anchored regex
  with negative control: `:pc pc\}\){7}$` matches both files; `\){8}$` does not.
  7 is correct for defn→loop→if→let→case→throw→ex-info.
- `run-fuel`/`run-scheduler` closers and the following `extend-type` read back
  balanced; `IVM/step` still calls `step1`.
- Dangling-reference sweep: every `hot-*` helper is defined before use; no
  forward references; all callees (`run-call-effect`, `write-back`,
  `check-format!`, `ffi-call`, `payload-of`, `registers`, `stack-restore`,
  `register-restore`) exist earlier in their files.
- Dead-import sweep: no requires added or orphaned.
- Fixed during review: a transient use-after-free in stack `:halt`
  (`hot-top s` was read after `hot-snapshot` had `persistent!`-ed `s`); now the
  value is bound before materializing.
- Line-count deltas cross-checked: register 964→1277 (+313 = 323 new − 10 old),
  stack 1019→1300 (+281 = 292 new − 11 old).

## Commands to run (orchestrator; laptop-legal, individual namespaces)

JVM, each its own foreground process with an explicit timeout (prefix `zsh -ic`
or `mise trust && eval "$(mise env -s bash)"` first):

```sh
clojure -M:test -n yin.vm.debruijn-test
clojure -M:test -n yin.vm.debruijn.register-test
clojure -M:test -n yin.vm.debruijn.stack-test
clojure -M:test -n yin.vm.debruijn.stack-effects-test
clojure -M:test -n yin.vm.debruijn.stack-parity-test
clojure -M:test -n yin.vm.parity-test
clojure -M:test -n yin.vm.continuation-invoke-test
clojure -M:test -n yin.vm.store-write-audit-test
clojure -Sdeps '{:aliases {:local-bench {:extra-paths ["test"]}}}' -M:local-bench -m yin.vm.bench-runner register verify
clojure -Sdeps '{:aliases {:local-bench {:extra-paths ["test"]}}}' -M:local-bench -m yin.vm.bench-runner stack verify
```

Node (after one `bb build:yin-repl-node`):
```sh
node target/node-tests.js --test=yin.vm.debruijn.register-test
node target/node-tests.js --test=yin.vm.debruijn.stack-effects-test
```
Dart optional: `bb src/dev/cljd_agg.clj --only <ns>`.

**Do NOT run timed mode** — the orchestrator owns serial timed W1–W5 sweeps.

## Honest limitations and W5 confidence

- **Not compiled, not test-run here.** The parity argument is by construction
  against `step1`; a subtle field mismatch (e.g. a `:value` or telemetry counter
  divergence) would only surface in the `verify` probe's full-state `=` checks.
  The pure-op path matches the round-2 candidate that passed, which is the
  strongest evidence, but the new inlined effect cases are unexercised.
- The `:call` `:host-fn` **effect** path and `:call` `:continuation` still
  materialize (conservative, correct). They are genuine effect/abort boundaries
  and are not on the W5 hot path, so this does not weaken the W5 prediction; it
  does mean a workload dominated by non-parking host-fn effects would not get
  the full M1 benefit there.
- `run-fuel` is not directly exercised by `-main … verify` (the probe passes
  `slicers={}`, so its bounded slicer defaults to `step-slice`); `vm/run` is what
  the probe compares against `stepped`. The orchestrator's timed harness passes
  `run-fuel` as the slicer, so `run-fuel` correctness matters there.
- **W5 prediction: cautiously optimistic (≥1.0×).** The three round-2 taxes are
  removed on the W5 path: no per-effect step1 fallback (M1), no O(n) resume
  rebuild (M2), no whole-container freeze on non-parking effects (M3). W5's
  parks still freeze once (unavoidable — the entry escapes), and the two
  continuation invocations materialize, but those are O(1)-flip freezes, not
  O(n) copies. The compute win on W1–W4 is carried by the same pure-op dispatch
  as round 2, so it should survive. Confidence is bounded by the fact that none
  of this was executed; the stack JVM (0.753×) and Dart (0.582×) regressions were
  dominated by the resume rebuild this patch eliminates, so those are the rows
  most likely to flip positive.

---

# Fix round 1 (2026-12-14)

The orchestrator ran the JVM focused gates on the round-1 patch and routed back
3 errors. **Shell execution became available in this resume** (the `codex`
executor, which failed in round 1, now runs commands), so every fix below was
verified by actually running the gates — not by hand-review alone. The
authoritative `…qwen.candidate.patch` was regenerated with `git diff` (660
lines) and passes `git apply --check --reverse`. HEAD `0c0c96e4`; only the two
src files are modified.

## Root cause per error

### Errors 1 & 2 — register-test, `register.cljc:1018` (`:store-put`)

`store-operations-test` threw `ClassCastException: String cannot be cast to
Number`; `b0-parity-corpus-test` "store put then get" threw
`IndexOutOfBoundsException` at `TransientVector.nth`. Both at the hot loop's
`:store-put`.

Root cause: the hot loop read the value operand as a **register index** —
`(nth regs (nth inst 3))` — but `step1`'s register `:store-put` takes the value
as a **literal instruction operand**, `(nth inst 3)` (the instruction is
`[:store-put rd key val]`, `val` embedded). When `val` was a string the
transient `nth` got a non-integer index (ClassCast); when it was a number beyond
the register window it was out of range (IndexOutOfBounds). `:define` correctly
reads a register (`(nth registers (nth inst 3))`) and was left as-is.

Fix: `:store-put` now binds `val (nth inst 3)`, matching `step1` exactly.

### Error 3 — stack-effects-test, `installed-handlers-round-trip-test`

"the result feeds the instructions after the call site" threw
`ClassCastException: APersistentVector$SubVector cannot be cast to
IEditableCollection` at `clojure.core/transient`, from the hot loop **entry**
(`s (transient (:stack vm))`).

Root cause: `ffi-call` snapshotted `stack' = (subvec stack 0 (- total argc))`
into the parked record, the wait entry, and the blocked state's `:stack`. A
`subvec` is **not** `IEditableCollection`. `ffi/maybe-run` re-enters the runner
after `bridge-step`, and `stack-restore` propagates the subvec — empirically
`(vec subvec)` returns the subvec unchanged and `(conj subvec v)` stays a
subvec — so the loop entry (and `hot-resume`) hit a non-editable `:stack`.
Round 2 had masked this with `(transient (into [] (:stack vm)))` at every
entry/resume; removing that copy (M2) exposed the subvec at its source. This is
exactly the M2 violation "never snapshot a subvec".

Fix: `ffi-call` now materializes `stack'` once at the park boundary —
`(into [] (subvec stack 0 (- total argc)))` — a plain `PersistentVector`. The
parked/wait/blocked `:stack` are therefore editable, `stack-restore` yields a
plain vector, and both the loop entry and `hot-resume` stay O(1) edit-root
flips. `ffi-call` is a helper shared with `step1`; `step1` itself is untouched,
and the change is value-identical (`subvec` and the materialized vector compare
equal and EDN-round-trip equal), so step/run parity is preserved (confirmed by
the parity gates below). An earlier attempt to normalize with `vec` in the hot
`:ffi-call` case was ineffective (`vec` keeps a subvec) and was reverted in
favor of this source fix.

### Additional alignment (stack `:call` host-fn effect path)

The hot loop passed the loop base `state` (stale `:pc`/`:frames`/`:store-of`) to
`check-callee-effect!`/`handle-effect`, whereas `step1` passes the live synced
VM; `handle-effect`'s `:vm/store-put` arm reads `store-context` (`:store-of`).
Now a synced base `(assoc state :pc pc :frames frames :store-of store-of)` is
passed (the engine never reads `:stack`/`:continuation`, so those stay the stale
persistent values and no transient enters the base). This removes a latent
module-store divergence; it was not the reported error but matches `step1`.

## Verbatim re-run results (all foreground, explicit timeouts, via codex)

```
clojure -M:test -n yin.vm.debruijn.register-test
  Ran 29 tests containing 116 assertions. 0 failures, 0 errors.
clojure -M:test -n yin.vm.debruijn.stack-effects-test
  Ran 30 tests containing 203 assertions. 0 failures, 0 errors.
clojure -M:test -n yin.vm.debruijn-test
  Ran 79 tests containing 358 assertions. 0 failures, 0 errors.
clojure -M:test -n yin.vm.debruijn.stack-test
  Ran 14 tests containing 23 assertions. 0 failures, 0 errors.
clojure -M:test -n yin.vm.debruijn.stack-parity-test
  Ran 16 tests containing 472 assertions. 0 failures, 0 errors.
clojure -M:test -n yin.vm.parity-test
  Ran 5 tests containing 60 assertions. 0 failures, 0 errors.
clojure -M:test -n yin.vm.continuation-invoke-test
  Ran 5 tests containing 24 assertions. 0 failures, 0 errors.
clojure -M:test -n yin.vm.store-write-audit-test
  Ran 3 tests containing 129 assertions. 0 failures, 0 errors.
clojure … -m yin.vm.bench-runner register verify
  VERIFY register step/run/fuel, wait-set and multi-shot parity, bounded tail depth
clojure … -m yin.vm.bench-runner stack verify
  VERIFY stack step/run/fuel, wait-set and multi-shot parity, bounded tail depth
```

Aggregate: 181 tests, 1,385 assertions, **0 failures, 0 errors**. No timed
sweeps were run. Node/Dart were not re-run this round (the fix dispatch lists
JVM gates only); the fix is in shared CLJC and the JVM parity gates cover the
changed semantics.

## Updated confidence

The round-1 "not executed" caveat is lifted for the JVM: all focused gates and
both harness verify probes are green against the actual patch. The W5 prediction
(≥1.0×) stands on the same mechanism argument, now backed by passing
step/run/fuel, wait-set, multi-shot, and store-write-audit parity. The orchestrator
still owns the serial timed W1–W5 sweeps.