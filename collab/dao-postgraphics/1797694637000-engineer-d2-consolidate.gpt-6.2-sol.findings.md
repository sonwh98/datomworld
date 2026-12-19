# Wave D2 shared-core consolidation

Implemented P1-1, P1-2, P1-3, and P2-1 on `feat/postgraphics-v11-p2-wave-d2` from `eca755c58`. The audit was available in the sibling `datomworld` checkout. The portable boundary issues the admitted plan and correlation token. Browser handlers execute the physical operations and return observations over the existing effect boundary.

| Finding | Implementation and regression evidence |
| --- | --- |
| P1-1 | The reducer schedules staging destruction after certified retirement, positive unmap evidence, and delivery or cancellation. It debits the quarantined backing only on a matching destruction acknowledgment. The browser copies immutable bytes before unmapping and distinguishes a failed unmap from a failed map. Portable tests cover both completion orders, cancellation, mismatched evidence, failure, and repeated return to ledger baseline. The CLJS test uses a stub GPU and checks the actual browser object table after two successful readbacks and after an injected unmap exception. |
| P1-2 | The admitted surface-use token carries the backing, generation, attempt, and configuration needed at dispatch. A matching expiration fences the generation, settles the reservation, and produces `presented :outdated` for a presenting pass or a `refused` fact with reason `stale` and detail `outdated` for a non-presenting pass. Tests cover both dispositions, mismatched tokens, and immediate admission of the next generation. |
| P1-3 | Shared admission supplies copy backing IDs, mip/origin/aspect, extent, and effective byte offsets. The combined buffer and layout offset is checked against the chosen backing before dispatch. Readback encoders also consume planned coordinates. Program admission bounds binding group indices to the portable range 0–3 before the browser expands the layout. Tests cover omitted mip extent, a nonzero layer and combined offset, out-of-range copies, and sparse group indices. |
| P2-1 | The browser reports the provisional objects it created. The reducer cancels unused rows and quarantines realized rows through scoped destroy results. After loss or closure, the reducer runs canvas cleanup followed by device teardown. A failed step preserves residency and allows later cleanup steps to run. Browser device teardown waits for the device-loss promise to confirm release. Tests inject provisional destroy and canvas cleanup failures, check that ingress is fenced, and exercise cleanup results arriving after a fresh epoch opens. |

## Verification

The focused suite covered `dao.nao.wgpu.boundary-test`, `dao.nao.wgpu.command-test`, `dao.nao.wgpu.word-test`, `dao.postgraphics.wgpu.terminal-test`, and `yang.postgraphics.wgpu.composer-test`. Node also ran `dao.nao.wgpu.web-test`.

| Runtime | Tests | Assertions | Failures | Errors |
| --- | ---: | ---: | ---: | ---: |
| JVM | 80 | 661 | 0 | 0 |
| Node | 81 | 676 | 0 | 0 |
| Dart | 80 | 661 | 0 | 0 |
| Jolt | 80 | 661 | 0 | 0 |

Jolt used the repository pin `45fe5194b76c25bb94175b9eb3bff122916c82a8` from the sibling toolchain build. The Dart assertion count came from a second run with an assertion counter in generated Dart code, which was restored after the run. Kondo reported zero errors and warnings. The JVM dependency, constructed artifact, host gate, and store-write audits passed with 19 tests and 355 assertions. `git diff --check` passed.

Browser verification used the CLJS stub GPU under Node. Live GPU and native hardware execution were outside this check. P2-2 and P2-3 remain in the P3 pack.
