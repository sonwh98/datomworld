Created-GMT: 2026-12-14 15:23:50 GMT
Created-Local: 2026-12-14 22:23:50 +0700 (ICT, Asia/Bangkok)
Coding-Agent: agy
Session-ID: pending (provider-generated)

# Task: transient-boundary mob — make the effect boundaries cheap (register + stack VMs)

Role: Yin.VM Runtime Engineer

Implementers:
- Status-Event: 2026-12-14 22:29:30 +0700 | Model: claude-opus-5-5-high | Status: failed | Rationale: agy claude lane RESOURCE_EXHAUSTED (429) at turn start, resets in ~128h; zero work done; dead conversation 340d1d80-1a33-4282-b043-62d41009c5c3
- Model: gemini-4-carbon-high | Assigned: 2026-12-14 22:29:30 +0700 | Status: active | Rationale: same agy destination, separate per-model quota window; mob-record precedent (seat 4 claude 429 → gemini-4-carbon-high); carbon is the strongest available Gemini tier for multi-file Clojure invariant work.

# Task: transient-boundary mob — make the effect boundaries cheap (register + stack VMs)

You are one of three independent mob lanes (deepseek-v4-pro, qwen4-max, claude-opus-5-5-high)
each implementing the same contract in its own worktree. Do not look for or wait on the other
lanes; produce your best independent implementation.

You are dispatched in worktree /Users/sto/workspace/datomworld-yinvm-mob-agy (branch transient-boundary-agy, base HEAD = 0c0c96e4, which includes
the round-2 benchmark harness under test/ and the full evidence archive under
collab/yin-vm/1797247858000-…r2.evidence/). Every path below is relative to that worktree
root — stay inside it.

## The experiment

Round 2 (collab/yin-vm/1797247858000-engineer-yin-vm-transient-hot-loop-benchmark-r2.gpt-6.2-sol.findings.md
— read it first) proved the compute win and priced the boundary tax:

- register/stack hot loops: 2.17–4.29× on W1–W4 across JVM/Node/Dart, ~800 MB less JVM allocation per run.
- W5 (effects + multi-shot call/cc) regressed: stack JVM 0.753×, Dart 0.582×; register Node 0.983×.

The independent review located the cost in the archived patches (evidence/<variant>/candidate.patch):

1. **step1 fallback**: effect-adjacent ops (:define, :current-continuation, :stream-*) fell back
   to the persistent single-stepper — materialize → persistent step → re-transient, per effect step.
2. **O(n) resume copies**: `(transient (into [] (:stack next-state)))` — `subvec` is not
   IEditableCollection, so every resume copied the whole operand stack.
3. **Container-level freezes and waste**: freezing whole windows/stacks where only escaping
   values needed freezing; one candidate allocated a frozen window at :continuation and discarded it.

Hypothesis to test: **with the boundaries made cheap, the hot-loop win survives effects** —
W5 ≥ 1.0× while W1–W4 keep most of their gains.

## Required mechanisms (apply all three)

- **M1 — inline the effect ops in the hot loop**: :define, :current-continuation, :stream-*
  park/resume, :host-fn, and FFI exits are implemented in the loop/recur body. The transient
  locals stay alive across an effect that does not park. Only genuine park/capture/halt/fuel-exit
  materializes.
- **M2 — O(1) park/resume round-trips**: every persisted snapshot type is IEditableCollection
  (PersistentVector, PersistentHashMap). Never snapshot subvec or array-map intermediates.
  Park = `(persistent! live-state)` once; resume = `(transient captured)` fresh from the
  immutable captured snapshot each invocation (multi-shot safe). No `into []` or
  whole-collection rebuilds anywhere on a boundary path.
- **M3 — selective freeze**: only containers that actually escape get `persistent!`:
  continuation capture (stack + window), parked state, halt/fuel-exit snapshots. Ordinary
  persistent *values* cross boundaries as-is — do not re-wrap them.

## Scope and invariants

- Targets: `src/cljc/yin/vm/debruijn/register.cljc` and `src/cljc/yin/vm/debruijn/stack.cljc`
  ONLY (their `run-scheduler` hot loops). Keep `IVM/step` + `step1` untouched and immutable for
  single-step debugging and equivalence. `semantic.cljc` stays untouched this round.
- The original brief's §3 invariants bind
  (collab/yin-vm/1797235852000-engineer-yin-vm-transient-hot-loop-benchmark.prompt.md): zero
  escaping transients anywhere in returned state, continuation payloads, closures, stream datoms,
  wait-set/parked/store entries or ex-data; step vs run equivalence; store-write audit green;
  multi-shot continuations invoked 2+ times from the SAME capture behave identically; the lexical
  environment (E) and frames are never transient.
- You may start from the archived round-2 patches (`git apply
  collab/yin-vm/1797247858000-engineer-yin-vm-transient-hot-loop-benchmark-r2.evidence/register/candidate.patch`
  and `…/stack/candidate.patch`, then refactor per M1–M3) or implement fresh — the contract is
  the mechanisms + invariants, not diff lineage.
- File ownership: the two src files above plus NEW files under test/ only. No git commits, no
  pushes, no config changes; `git status`/`diff`/`rev-parse` are fine.

## Verification you must run (laptop-legal, individual namespaces only)

- JVM, each in its own foreground process with an explicit timeout:
  `clojure -M:test -n yin.vm.debruijn-test`,
  `-n yin.vm.debruijn.register-test`,
  `-n yin.vm.debruijn.stack-test`,
  `-n yin.vm.debruijn.stack-effects-test`,
  `-n yin.vm.debruijn.stack-parity-test`,
  `-n yin.vm.parity-test`,
  `-n yin.vm.continuation-invoke-test`,
  `-n yin.vm.store-write-audit-test`
- Harness equivalence probes (NOT timed runs):
  `clojure -Sdeps '{:aliases {:local-bench {:extra-paths ["test"]}}}' -M:local-bench -m yin.vm.bench-runner register verify`
  and the same with `stack verify`.
- Node (after one `bb build:yin-repl-node`): `node target/node-tests.js --test=<ns>` for
  `yin.vm.debruijn.register-test` and `yin.vm.debruijn.stack-effects-test`. Dart optional
  (`bb src/dev/cljd_agg.clj --only <ns>`).

## TIMING DISCIPLINE (binding)

Do NOT run `yin.vm.bench-runner` in timed mode (any selector without `verify`) on any runtime.
The orchestrator owns serial timed W1–W5 sweeps per lane after all patches land — concurrent
benchmarks would contend for CPU and corrupt cross-lane comparison. The comparison baseline is
the archived round-2 `before/` data (same machine, same harness, recorded today).

## Toolchain and discipline

- Bare non-interactive shells lack mise: prefix shell commands with `zsh -ic`, or run
  `mise trust && eval "$(mise env -s bash)"` first. bb 1.13.225, clojure 1.12, java 17, node 26,
  flutter 3.47.8 are installed; maven/npm/antlr caches are prewarmed; no network is available.
- Foreground only, explicit timeouts on every command; a timed-out run is a result — record it.
- Do not background test lanes and wait on them.

## Deliverables (all inside this worktree)

1. The implementation, uncommitted, in the two src files (plus any NEW test files).
2. `collab/yin-vm/1797261830000-engineer-transient-boundary-mob.agy.candidate.patch` —
   `git diff` of src/ vs HEAD covering both VMs, one file.
3. `collab/yin-vm/1797261830000-engineer-transient-boundary-mob.agy.findings.md` —
   mechanisms applied per boundary and why each is cheap (name the complexity, e.g. "O(1)
   edit-root flip, no copy"), verbatim focused-test results per runtime, honest limitations and
   confidence in the W5 prediction. If your sandbox blocks writing to collab/, stage the files
   at the worktree root with the same names and say so in your final response.
4. Final response begins exactly with:
   Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
   Completed-Local: <YYYY-MM-DD HH:MM:SS +0700>
   then changed files, exact commands with outcomes, unresolved concerns, incomplete work.
   Do not claim edits or tests that did not occur.
