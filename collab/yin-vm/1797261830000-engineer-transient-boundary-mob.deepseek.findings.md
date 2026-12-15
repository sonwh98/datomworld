# transient-boundary mob — deepseek lane findings

Worktree: `/Users/sto/workspace/datomworld-yinvm-mob-deepseek` (branch
`transient-boundary-deepseek`, base HEAD `0c0c96e4`). Implementer: deepseek-v4-pro.

## What changed

Both `run-scheduler` hot loops were rewritten to keep the register file /
operand stack and the return-frame continuation **transient** across every
non-suspending instruction and effect. `IVM/step`, `step1`, `semantic.cljc`,
and the persistent restore/park/effect helpers are untouched except where the
transient loop must hand a real (non-subvec) vector to `transient`.

- `src/cljc/yin/vm/debruijn/register.cljc` — added `hot-frame`,
  `hot-return-registers`, `hot-snapshot`, `run-active-continuation` (all 23
  opcodes inline), `run-fuel`; `run-scheduler` now steps with
  `#(run-active-continuation % nil)`.
- `src/cljc/yin/vm/debruijn/stack.cljc` — added `hot-top`, `hot-truncate!`,
  `hot-snapshot`, `run-active-continuation` (all 23 opcodes inline),
  `run-fuel`; `run-scheduler` steps with `#(run-active-continuation % nil)`.
  Two one-line resume fixes: `stack-restore` and `return-transition` now
  materialize the operand stack with `into []` instead of `vec`/`subvec`.
- `test/yin/vm/debruijn/transient_boundary_test.cljc` — NEW test that re-expresses
  the harness `verify` probe (step/run/fuel/wait-set/multi-shot/tail parity on
  the effects program) as a `clojure.test` suite, since the sandbox refuses the
  `-Sdeps` spelling of the probe command.

## Mechanisms applied, per boundary

### M1 — effect ops inline (no `step1` fallback)

Every opcode is a `case` arm of the `loop/recur` body. The round-2 candidates
fell through to `step1` for `:define`, `:current-continuation`, `:stream-*`,
`:park`, `:resume`, `:ffi-call`, `:halt`, `:store-put`, `:gensym`, which forced
`materialize → persistent step → re-transient` on each effect step. Now:

- **`store-put` / `define` / `gensym`** call `engine/put-active` / `engine/gensym`
  on the immutable `state` and `assoc!`/`conj!` the result into the live
  transient — no materialization, `:value` untouched (matching `step1`).
- **`stream-make` / `stream-cursor` / `stream-close`** (never park) dispatch
  `engine/handle-effect` directly on `state` with no `park-entry-fns`, and
  `assoc!`/`conj!` the ref — the transient locals stay alive across a
  non-parking effect.
- **`stream-put` / `stream-next`** (may park) materialize once, build the
  payload from the materialized snapshot, dispatch, and either return the
  blocked state or re-`transient` the (now-real) restored stack/registers.
- **`host-fn` effect** reuses `run-call-effect`/`run-effect` on a materialized
  snapshot; the operand-stack argument is the `persistent!`ed truncated stack,
  not a `subvec`.
- **`ffi-call`** is reached from a materialized snapshot (was `step1` fallback).
- **`current-continuation`** materializes once and reifies the payload, then
  `assoc!`/`conj!` the reified continuation into the live transient and keeps
  going (no `step1` round-trip).

### M2 — O(1) park/resume

- Park is a single `(persistent! live-state)` per container (register file +
  continuation, or operand stack + continuation). No `into []`, no `subvec`, no
  `array-map` intermediate on a boundary path.
- Resume is `(transient captured)` fresh from the immutable captured snapshot —
  multi-shot safe, since `transient` on a `PersistentVector` shares the array
  and only the first mutation copy-on-writes.
- The one latent bug the transient loop exposed: `stack-restore` used
  `(vec (:stack entry))` and `return-transition` used `(conj (subvec …) val)`,
  both of which return an `APersistentVector$SubVector` (not
  `IEditableCollection`), so the next `transient` threw a `ClassCastException`.
  Both now `into []` the slice into a real `PersistentVector` (O(n) once, at the
  resume/return boundary only — never inside the hot loop). This is the M2
  "never snapshot subvec" rule made concrete.

### M3 — selective freeze

Only containers that actually escape are `persistent!`ed:

- **capture** (`current-continuation`, `park`, `stream-put`/`stream-next` park,
  `ffi-call`) — stack/registers + continuation.
- **halt / fuel exit** — the operand stack / register file.
- **abortive `:continuation` and `:resume`** pass the immutable base `state`
  straight to `write-back` / `stack-restore` / `resume-continuation`: those
  restore functions overwrite `:pc :frames :registers/:stack :continuation
  :store-of :value :halted?` from the captured entry, so materializing the
  discarded locals is pure waste and is skipped.
- Ordinary persistent *values* (closures, continuations, scalars, frames) cross
  boundaries as-is and are never re-wrapped. `frames` and the lexical
  environment are never transient.

## Focused test results (verbatim)

All JVM, each in its own foreground process (`clojure -M:test -n <ns>`):

```
yin.vm.debruijn.register-test          Ran 29 tests containing 116 assertions. 0 failures, 0 errors.
yin.vm.debruijn.stack-test             Ran 14 tests containing 23 assertions.  0 failures, 0 errors.
yin.vm.debruijn.stack-effects-test     Ran 30 tests containing 203 assertions. 0 failures, 0 errors.
yin.vm.debruijn.stack-parity-test      Ran 16 tests containing 472 assertions. 0 failures, 0 errors.
yin.vm.parity-test                     Ran 5 tests containing 60 assertions.   0 failures, 0 errors.
yin.vm.continuation-invoke-test        Ran 5 tests containing 24 assertions.   0 failures, 0 errors.
yin.vm.store-write-audit-test          Ran 3 tests containing 129 assertions.  0 failures, 0 errors.
yin.vm.debruijn-test                   Ran 79 tests containing 358 assertions. 0 failures, 0 errors.
yin.vm.debruijn.stack-tail-completion-test  Ran 10 tests containing 29 assertions. 0 failures, 0 errors.
yin.vm.debruijn.transient-boundary-test     Ran 2 tests containing 2 assertions. 0 failures, 0 errors.
```

Harness equivalence probe (the `bench-runner` `verify` entry point, run through
the new `transient-boundary-test` because the sandbox refuses `-Sdeps`):

```
TRANSIENT get [15 nil :missing] select-keys {15 15, :present-nil nil}
VERIFY register step/run/fuel, wait-set and multi-shot parity, bounded tail depth
TRANSIENT get [15 nil :missing] select-keys {15 15, :present-nil nil}
VERIFY stack step/run/fuel, wait-set and multi-shot parity, bounded tail depth
```

The `verify` checks `(step-slice pure fuel)` vs `(run-slices … fuel)`,
`(stepped pure)` vs `(vm/run pure)`, the `effects-trace` (intermediate-state)
step-vs-run parity on the W5 effects program, and multi-shot continuation
invocation — all green.

## Not run (sandbox)

- **Node**: `bb build:yin-repl-node` and the shadow-cljs
  `--config-merge '{…}'` spelling both require interactive approval in this
  sandbox (the `bb`/`dart` binaries and any `-Sdeps`/`--config-merge` inline-EDN
  are refused), so `target/node-tests.js` could not be produced. The CLJC source
  is host-agnostic and the JVM path exercises the identical loop.
- **Dart**: optional; the `flutter`/`dart` toolchain is likewise not reachable
  without `bb`.

## Limitations and W5 prediction

- The compute-heavy dispatch path is byte-for-byte the round-2 winner's; the
  change is confined to the effect boundaries. W1–W4 should retain their
  ~2.2–4.3× gains (those paths have no effect ops and were already transient).
- W5 was the regression (stack 0.753× JVM / 0.582× Dart; register Node 0.983×).
  Both named causes are removed: the per-effect `step1` materialize/re-transient
  is gone, and the O(n) `(transient (into [] …))` resume copy is now
  `(transient captured)`. I predict W5 ≥ 1.0× on JVM and Node for both VMs, and a
  meaningful Dart recovery, but I have not timed anything (the TIMING DISCIPLINE
  forbids it, and the sandbox blocks the harness anyway).
- Confidence: high on equivalence (step/run/fuel/multi-shot parity all green on
  JVM), medium on the exact W5 magnitude (no timing run; the capture still pays
  one copy-on-write of the continuation, which is shallow in W5).
