Created-GMT: 2026-12-14 12:26:40 GMT
Created-Local: 2026-12-14 19:26:40 +0700 (ICT, Asia/Bangkok)

# Task: adversarial review — yin.vm transient hot-loop benchmark No-Go outcome (round 2)

Role: Adversarial Code Reviewer and Security Auditor

Implementers:
- Model: glm-5.4 | Assigned: 2026-12-14 19:26:40 +0700 | Status: active | Rationale: cross-family independent review (GPT-authored work must not be GPT-reviewed); glm-5.4 flat plan, off-peak, rated for multi-file Clojure/VM invariant work.

You are dispatched in the worktree
`/Users/sto/workspace/datomworld-yinvm-transient` (branch `yin-vm/transient-hot-loop`).
Every path below is relative to that worktree root. This is a READ-ONLY review:
do not edit, create, commit, or revert anything.

## What you are reviewing

An engineer round (codex gpt-6.2-sol) tested the hypothesis that local
`transient` collection state in `yin.vm` loop/recur hot loops speeds up the VM.
Its report claims **No-Go on all four variants**, with all production sources
reverted (the worktree's `src/` tree is byte-identical to baseline b3662fa7) and
only a benchmark harness retained under `test/`.

Documents:
- Governing brief (the contract): `collab/yin-vm/1797235852000-engineer-yin-vm-transient-hot-loop-benchmark.prompt.md` — especially §4 (benchmark protocol), §5 (Go/No-Go criteria), §2 (targets and escape-boundary invariants), §3 (correctness invariants).
- Report under review: `collab/yin-vm/1797247858000-engineer-yin-vm-transient-hot-loop-benchmark-r2.gpt-6.2-sol.findings.md`
- Raw evidence: `target/bench/` — `before/` (baseline sweeps), per-variant dirs `semantic-map/`, `semantic-dense/`, `register/`, `stack/` (each with `candidate.patch`, raw `*.log` CSV rows `BENCH,<vm>,<workload>,<sample>,<nanos>,<alloc-bytes>,<warmup>,<timed>,<iters>`), `register-initial-invalid/` (archived failed first attempt), `verdict.md`, `reproduction.md`, `benchmark-table.md`.
- Retained harness: `test/yin/vm/bench_runner.cljc`, `test/bench/yin_vm_transient.dart`
- Restored production sources (unchanged): `src/cljc/yin/vm/semantic.cljc`, `src/cljc/yin/vm/debruijn/register.cljc`, `src/cljc/yin/vm/debruijn/stack.cljc`

## Orchestrator verification already done (do NOT redo suites or full sweeps)

- `git diff HEAD -- src/` is empty (all four candidate patches reverted; fingerprints verified below).
- Each `candidate.patch` SHA-256 matches the report: semantic-map `e5e6ee74…`, semantic-dense `cd0490a6…`, register `dc0cdcc2…`, stack `767456dc…` (plus archived `register-initial-invalid`).
- Decisive rows recomputed from raw CSVs: register Node W5 median 6.447 ms vs baseline 6.393 ms = 0.983×; stack Dart W5 median 1.350 ms vs 0.785 ms = 0.582× — both match the report.
- An independent harness run by the orchestrator on the restored baseline reproduced stack W1 at ~688–702 ms (report: 708.3 ms median).
- Focused JVM namespaces re-run green post-round (semantic-engine 9/26; earlier the full five-namespace baseline set was 101 tests / 597 assertions, 0 failures).
- Harness kondo-clean, zero `deftest` forms.

## Review questions (adversarial; cite file:line or raw-data evidence for every finding)

1. **Verdict correctness.** Apply §5's exact criteria to the reported numbers. Is any No-Go wrong in either direction? In particular weigh semantic B (dense vector): JVM W1 1.098×, Node W1 1.219×, Dart 1.44–1.64× across W1–W4, versus Node W5 0.945× and Node W4-W2-50 0.983× — does §5's "regresses on … W4, or W5" / "severe regression" / "adds risk for negligible gain" language make this a clean No-Go, or is it a judgment call an Architect should make? Same check for the other three.
2. **Candidate correctness.** Inspect the four `candidate.patch` files for §3 invariant violations: any transient escaping to persistent/captured state, `E` (lexical env) made transient or mutated, missing `persistent!` before capture/park/effect/fuel-exit boundaries, broken multi-shot continuation reuse. If a candidate is subtly WRONG, its measurements are tainted — say which rows and which direction the taint biases the verdict.
3. **Methodology.** 8 warmup + 7 timed samples per row, serial laptop runs, one warmed process per variant+runtime, before/after in separate processes; debruijn W4 rows compare a batched experimental fuel entry against protocol `IVM/step` slicing (disclosed in the report). Are any reported comparisons unfair enough to change a verdict? Is the W5 design (12 invocations, 3 stream parks, continuation invoked twice, final `[20 3 30]`) a fair probe of boundary materialization cost?
4. **Harness retention quality.** Is `test/yin/vm/bench_runner.cljc` + `test/bench/yin_vm_transient.dart` safe and useful to keep on the branch (no deftest pollution, no production-namespace coupling, four-runtime reader-conditional correctness)? Any portability trap (e.g. `count`/`nth`/`peek` on transients, `select-keys` on transients) that would bite on Jolt/CLJS/CLJD?
5. **Report integrity.** Any claim in the findings file unsupported by the raw data or contradicted by the repository?

Do not re-run benchmarks or test suites. Static analysis + raw-data cross-checks only.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report actionable findings as:
P0-P3 | file:line | evidence | concrete fix
State "No actionable findings" when appropriate. Close with an explicit
statement of whether the No-Go outcome and the retained harness are
review-acceptable, and whether any variant deserves Architect adjudication
rather than outright rejection.
