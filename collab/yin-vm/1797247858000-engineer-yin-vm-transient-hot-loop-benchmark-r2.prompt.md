Created-GMT: 2026-12-14 11:30:58 GMT
Created-Local: 2026-12-14 18:30:58 +0700 (ICT, Asia/Bangkok)
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: yin.vm local `transient` hot loops & before/after benchmark (round 2)
Role: Yin.VM Runtime Engineer

Implementers:
- Status-Event: 2026-12-14 16:18:00 +0700 | Model: gpt-6.2-sol | Status: failed | Rationale: laptop codex pool exhausted at turn start (provider reset 18:28 +07); zero work done; dead thread 01a273da-d9fa-7e22-8af5-3a8bd200df12
- Model: gpt-6.2-sol | Assigned: 2026-12-14 18:30:58 +0700 | Status: active | Rationale: owner ruling — wait for provider reset and redispatch locally; same brief, fresh session

You are dispatched in the dedicated worktree
`/Users/sto/workspace/datomworld-yinvm-transient`
(branch `yin-vm/transient-hot-loop`, base and BENCHMARK BASELINE = commit b3662fa7).
Every path in this brief is relative to that worktree root — stay inside it.

## The task spec

The complete engineering contract is the tracked brief:

    collab/yin-vm/1797235852000-engineer-yin-vm-transient-hot-loop-benchmark.prompt.md

Read it first, in full, and follow it exactly: objective and evidence standard (§1),
the three targets and escape-boundary invariants (§2 — `src/cljc/yin/vm/semantic.cljc`
`vm-hot*`, `src/cljc/yin/vm/debruijn/register.cljc` `step1`/`run-scheduler`,
`src/cljc/yin/vm/debruijn/stack.cljc` `step1`/`run-scheduler`; `ast_walker.cljc` is a
non-target baseline), the non-negotiable correctness invariants (§3), the mandatory
before/after benchmark protocol with workloads W1–W5 (§4), the Go/No-Go criteria (§5),
and the deliverable format (§6). Also read `docs/design/datom.world.md` and
`docs/agents/build-n-test.md` sections cited there. Do NOT resurrect deleted legacy VMs.

## Operational constraints that modify HOW you work (binding)

1. **Baseline first.** Before editing anything, run the BEFORE benchmark sweep on the
   unmodified baseline (HEAD = b3662fa7). Save raw per-run outputs under
   `target/bench/before/`. Record `git rev-parse HEAD` in your findings. Note: the
   orchestrator has already verified the five focused JVM namespaces green on this
   baseline (semantic-engine, debruijn, parity, continuation-invoke, store-write-audit;
   101 tests / 597 assertions, 0 failures), so the tree starts healthy.
2. **Benchmark harness location.** Put the reproducible runner in NEW files under
   `test/` (e.g. `test/yin/vm/bench_runner.cljc` plus thin per-runtime entry points if
   needed). `test/` is on both the `:test` and `:jolt-test` alias classpaths; a
   namespace with no `deftest` forms is never auto-run by the test runner. Do not add
   benchmark code to production VM namespaces, do not modify existing test files, and
   do not touch `src/dev/` (not on the `:test` classpath).
3. **Laptop discipline (owner ruling 2026-11-04 — hard limit):** suite-scale runs are
   FORBIDDEN here. Never run `bb test`, `bb test:sub*`, `bb test:changed`,
   `bb test:quick-sharded`, or any multi-namespace lane. Allowed on this machine:
   - JVM single namespaces: `clojure -M:test -n <ns>` (single deftest: add `-v <ns>/<var>`)
   - Node single namespace: build once via `bb build:yin-repl-node`, then
     `node target/node-tests.js --test=<ns>`
   - Jolt single namespaces: `. build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj <ns>...`
   - Dart single namespace (flutter is installed): `bb src/dev/cljd_agg.clj --only <ns>`
   The full four-runtime verification (G1 `bb test:sub` lanes) is run later by the
   orchestrator on remote hosts — do not attempt it.
4. **Toolchain activation.** Bare non-interactive shells here lack mise: prefix shell
   commands with `zsh -ic` or run `mise trust && eval "$(mise env -s bash)"` first.
   Available: bb 1.13.225, clojure 1.12, java 17 (homebrew), node 26, flutter 3.47.8,
   and the Jolt toolchain after `. build/tools/jolt-env.sh` (pre-bootstrapped, pinned
   jolt 45fe5194, chez backend).
5. **Foreground only.** Run every benchmark and test in the foreground with an explicit
   timeout sized to the workload. Never background a lane and wait on it; a timed-out
   foreground run is a result — record it and move on.
6. **No network.** Your sandbox cannot reach the network. All maven/npm/jolt/antlr
   dependencies are prewarmed; if something is genuinely missing, stop that step,
   record it in your findings, and continue with the runtimes that work.
7. **No git commits, no pushes, no config changes.** Leave all work uncommitted in the
   worktree. The orchestrator owns staging and commits. `git status` / `git diff` /
   `git rev-parse` are fine.
8. **File ownership.** You may edit exactly: `src/cljc/yin/vm/semantic.cljc`,
   `src/cljc/yin/vm/debruijn/register.cljc`, `src/cljc/yin/vm/debruijn/stack.cljc`,
   plus NEW files under `test/` (harness) — nothing else. If a needed change falls
   outside this set, stop and report instead of expanding scope.
9. **Work target-by-target** (semantic → register → stack). After each target, append
   its interim results to the findings file (path below) so partial progress survives.
10. **Honest negative results are deliverables.** Per §1 and §5: a variant that fails
    the ≥1.05x bar or regresses on any runtime/workload is REJECTED and left unmerged
    (revert that variant's edits, or guard them behind a namespace you document); the
    measurements and the next data-backed step go in the findings either way. Do not
    keep neutral changes.

## Deliverables (all inside this worktree)

1. Edits per §2/§5 Go/No-Go (kept variants only; rejected variants fully reverted).
2. The reproducible benchmark harness as NEW files under `test/` covering W1–W5 on the
   three target VMs, runnable on JVM + Node + Jolt (Dart if available).
3. `collab/yin-vm/1797247858000-engineer-yin-vm-transient-hot-loop-benchmark-r2.gpt-6.2-sol.findings.md`
   — write this file yourself, containing everything §6 requires: baseline/candidate
   SHAs, machine/JVM/Node/Dart/Jolt versions (Jolt toolchain SHA/backend from
   `jolt-toolchain.edn` / `build/tools/jolt-env.sh`), the per-VM and per-variant
   Go/No-Go verdicts, the full before/after table (VM | Variant | Runtime | Workload |
   Before Median | After Median | Speedup | Alloc Delta | p95), warmup/repetition
   counts, verbatim targeted-test results per runtime, exact kept diff summary, and any
   unrun checks. If your sandbox blocks writing there, stage the file at the worktree
   root with the same name and say so in your final response.
4. Final response: begin exactly with
   Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
   Completed-Local: <YYYY-MM-DD HH:MM:SS +0700>
   then report changed files, exact commands with outcomes, what was kept/rejected and
   why, unresolved concerns, and incomplete work. Do not claim edits, tests, or
   measurements that did not occur.
