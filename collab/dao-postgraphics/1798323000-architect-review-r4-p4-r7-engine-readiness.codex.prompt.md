Round-4 Lead System Architect read-only review of `feat/p4-r7-engine-readiness` in `/Users/sto/workspace/datomworld-p4-r7-readiness` against `f9a2075de`.
Do NOT edit any files.

Your Round-3 review (`collab/dao-postgraphics/1798313000-architect-review-r3-p4-r7-engine-readiness.codex.findings.md`) returned REJECT with 2 P1s (P2 resolved). Both have been fixed:

1. P1-A — GPU readers could bind a CPU-only revision: `buffer-matches-revision?` gained a `require-residency?` arity that also checks `:gpu-resident?` when required; `register-submitted-reader` now requires residency (refusal leaves custody unchanged, reports `:observed-gpu-resident?`); `acquire-reader-lease` promises `:buffer` GPU backing only when resident — required for `:wgpu` stages, not `:cpu`; otherwise falls back to `:retained-immutable` (CPU access preserved) and reports `:gpu-resident?`. New regression `r7-regression-gpu-readers-require-residency` covers the pinned-historical probe (refused on CPU-only buf/b, custody unchanged, immutable CPU access preserved) + a GPU-resident positive case.

2. P1-B — Terminal event type could not establish compute submission / buffer reuse: `release-write-buffer` now takes `[custody write-id backend compute-submitted? write-failed?]` — `compute-submitted?` advances the custody revision, `write-failed?` QUARANTINES the buffer (`:failed-write`, out of circulation) instead of freeing; `submit-tick` marks the `:wgpu` write buffer `:unreadable? true` while in flight; `apply-result-fact` accepts optional `:compute-submitted?` / `:write-failed?` evidence; failed `:wgpu` writes quarantine B and set `:halted-quarantine` (`:quarantined? true`); publication-rejection branches release with `true false`; `commit-write-buffer` and `reset-to-checkpoint` clear `:unreadable?`. New regression `r7-regression-terminal-failure-tracks-compute-submission` walks your four-case table (compute validation-failed B [1 0]; readback validation-failed B [2 0]; readback reject B [2 0]; compute reject B quarantined -> epoch-recovery retry) with custody-derived retries; helper `run-batch-to-failure` selects the actual terminal fact by event+request+epoch; the failed-readback integration test forwards correlated `:compute-submitted? true :write-failed? false`.

Verification run green by the orchestrator:
- `clojure -M:test -n dao.engine-test`: 28 tests, 628 assertions, 0 failures, 0 errors (was 26/574 at R3).
- `clj-kondo` both files: errors 0, warnings 0.
- `cljstyle check` both files: exit 0.
- `git diff --check`: exit 0. `git diff --exit-code f9a2075de -- native/jolt-wgpu/`: exit 0.

Please inspect the diff vs f9a2075de (src/cljc/dao/engine.cljc, src/cljc/yang/postgraphics/wgpu/compute.cljc, test/dao/engine_test.cljc), independently verify both P1s are resolved with zero regressions (run your own adversarial probes), and conclude with `COMMIT SIGN-OFF: APPROVE` or `COMMIT SIGN-OFF: REJECT`. Write findings to `collab/dao-postgraphics/1798323000-architect-review-r4-p4-r7-engine-readiness.codex.findings.md` (allowed; read-only otherwise).
