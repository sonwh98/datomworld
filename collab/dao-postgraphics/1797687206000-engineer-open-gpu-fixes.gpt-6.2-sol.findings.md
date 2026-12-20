Completed-GMT: 2026-12-19 13:36:40 GMT
Completed-Local: 2026-12-19 20:36:40 +0700 (Indochina Time)
Coding-Agent: codex
Session-ID: 01a28e65-a0b0-7701-9168-47b4e3343094
# open-gpu! review fixes

Commit `0fe2efc3` on `feat/postgraphics-v11-open-gpu` follows
`4e331fb7e`. Reviewed the findings in
`../datomworld/collab/dao-postgraphics/1797686341000-reviewer-open-gpu-impl.qwen4-max.findings.md`.

| Item | Closure | Verification |
|---|---|---|
| 1. Boundary accounting | The ready fact reads the device budget through `mock/accounting`. | The focused suite checks the 512 MiB default and a caller-selected 64 KiB limit. |
| 2. Diagnostic bounding and §3.1 | An oversized detail is replaced with `:dao.nao.wgpu/detail-omitted` and the bounded fact is checked against the declaration. §3.1 documents the sentinel. | A fixture goes through the deposit path and the default writer. It checks the full retained fact, including reason and detail, and verifies no append if the sentinel fact still exceeds the limit. |
| 3. Gap custody and cursor mismatch | The eviction test submits another command after an observer gap and then closes explicitly. A cursor from a separate default stream is rejected. | The suite checks successful append after the gap, a closed fact followed by end after explicit close, and `:dao.stream/cursor-mismatch` on a foreign cursor. |
| 4. Independent second reader | Ready and lost constructor fixtures open twice against one caller-supplied ring with two distinct attached reader handles. | The second handle reads its own constructor fact and independently reads the first handle's cursor. Both readers agree on the first fact. The reversed-order control still misses the pre-mint deposit. |
| 5. Target specialization | The facade docstring records future static WebGPU, Jolt and headless constructor wiring. | All four focused lanes check the three unavailable real-backend outcomes in the mock-first slice. |

| Focused lane | Tests | Passed assertions | Failures | Errors |
|---|---:|---:|---:|---:|
| JVM | 8 | 83 | 0 | 0 |
| Node | 8 | 83 | 0 | 0 |
| Dart | 8 | 83 | 0 | 0 |
| Jolt at `45fe5194b76c25bb94175b9eb3bff122916c82a8` | 8 | 83 | 0 | 0 |

All lanes selected `dao.nao.wgpu.open-gpu-test`. The Dart aggregator
passed and a separate Flutter run counted 83 executed matcher calls in the
generated test, which was restored afterward. Kondo reported zero errors and
warnings. The two existing dependency audit suites passed with 3 tests and
62 assertions. The commit also passed `git diff --check`.
