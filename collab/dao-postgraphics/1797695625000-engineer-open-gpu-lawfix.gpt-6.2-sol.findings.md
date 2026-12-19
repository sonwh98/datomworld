Completed-GMT: 2026-12-19 16:01:02 GMT
Completed-Local: 2026-12-19 23:01:02 +0700
Coding-Agent: codex
Session-ID: 01a28f02-59a8-7022-b836-8140e764dac3
# open-gpu! shared-core law fixes

Verified the LAW-FIXES anchors in `1797695250000-reviewer-open-gpu-law.qwen-cli.stdout.log`
against the live branch at `0fe2efc38`. The live declaration requires
`512 ≤ max-fact-bytes` and `1 ≤ max-diagnostic-bytes ≤ max-fact-bytes`.
The refactor retains those inequalities.

| Item | Before at `0fe2efc38` | After |
|---|---|---|
| 1. Fact deposition | `src/cljc/dao/nao/wgpu.cljc:90` measured fact sizes and `src/cljc/dao/nao/wgpu.cljc:172` bounded diagnostics. | `src/cljc/dao/nao/wgpu/boundary.cljc:61` owns canonical sizing and `src/cljc/dao/nao/wgpu/boundary.cljc:75` owns sentinel substitution and deposition. The existing fixture entry at `src/cljc/dao/nao/wgpu.cljc:92` delegates directly. |
| 2. Admission | `src/cljc/dao/nao/wgpu.cljc:24` reserved the envelope, `src/cljc/dao/nao/wgpu.cljc:37` checked the declaration, and `src/cljc/dao/nao/wgpu.cljc:198` and `src/cljc/dao/nao/wgpu.cljc:219` gated correlation before dispatch. | `src/cljc/dao/nao/wgpu/boundary.cljc:21` validates the declaration. `src/cljc/dao/nao/wgpu/boundary.cljc:804` and `src/cljc/dao/nao/wgpu/boundary.cljc:860` apply the correlation bound in shared ingress, before branching into any stale, duplicate, or new-request outcome. An oversized command leaves the state, facts, and effects untouched. |
| 3. Adapter fencing and sequencing | `src/cljc/dao/nao/wgpu.cljc:181`, `src/cljc/dao/nao/wgpu.cljc:191`, and `src/cljc/dao/nao/wgpu.cljc:203` controlled failure, overlapping append, and close for the mock. | `src/cljc/dao/nao/wgpu/boundary.cljc:84`, `src/cljc/dao/nao/wgpu/boundary.cljc:92`, and `src/cljc/dao/nao/wgpu/boundary.cljc:99` share fencing and close sequencing through `boundary/connect!`. The adapter settles ingress and deposits owed facts before closing an owned writer. |
| 4. Constructor and ready | `src/cljc/dao/nao/wgpu.cljc:155` capped readback and `src/cljc/dao/nao/wgpu.cljc:243` minted identity, epoch, and ready. | `src/cljc/dao/nao/wgpu/mock.cljc:158` initializes fresh mock state. `src/cljc/dao/nao/wgpu/boundary.cljc:30` clamps readback staging and `src/cljc/dao/nao/wgpu/boundary.cljc:138` publishes ready from initialized boundary state. |
| 5. Default facts ring | `src/cljc/dao/nao/wgpu.cljc:80`, `src/cljc/dao/nao/wgpu.cljc:97`, and `src/cljc/dao/nao/wgpu.cljc:100` implemented retention, cursors, and stream operations. | `src/cljc/dao/nao/wgpu.cljc:66` composes the existing local descriptor and cursor format with `src/cljc/dao/stream/ringbuffer.cljc:165`. The shared ring applies generic measured-byte and entry ceilings in one transition at `src/cljc/dao/stream/ringbuffer.cljc:46`. |

The facade still mints the startup cursor before construction and propagates
failure maps and close ownership under §1.2.
`test/dao/nao/wgpu/open_gpu_test.cljc` is byte-for-byte identical to the base.
New tests cover the precise admission thresholds, direct boundary deposition,
close during deposit, both ring ceilings, and the local cursor format.

## Verification

All focused lanes ran `dao.nao.wgpu.open-gpu-test`, `dao.nao.wgpu.boundary-test`,
and `dao.stream.ringbuffer-test`.

| Runtime | Unchanged contract tests | Contract assertions | Focused tests | Focused assertions | Failures | Errors |
|---|---:|---:|---:|---:|---:|---:|
| JVM | 8 | 83 | 70 | 615 | 0 | 0 |
| Node | 8 | 83 | 69 | 599 | 0 | 0 |
| Dart | 8 | 83 | 69 | 599 | 0 | 0 |
| Jolt | 8 | 83 | 70 | 615 | 0 | 0 |

The existing concurrent ring history fixture is JVM/Jolt-only and accounts
for the 1 test and 16 assertion difference. The Dart totals count executed
matcher calls in temporary generated fixtures, which were restored after the
run. Kondo reported 0 errors and 0 warnings. `git diff --check` passed.
