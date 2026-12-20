Completed-GMT: 2026-12-19 13:17:27 GMT
Completed-Local: 2026-12-19 20:17:27 +0700 (Indochina Time)
Coding-Agent: codex
Session-ID: 01a28e65-a0b0-7701-9168-47b4e3343094
# Mock-first `dao.nao.wgpu/open-gpu!`

Commit `4e331fb7ec3b5286f9231927d6a251991d4d2c8e` is on
`origin/feat/postgraphics-v11-open-gpu`, directly above `2c6a4e506`.
The feature commit contains the facade and its portable test namespace.
The active session JSONL is
`/Users/sto/.codex/sessions/2026/12/19/rollout-2026-12-19T20-02-37-01a28e65-a0b0-7701-9168-47b4e3343094.jsonl`.

## Default admission

| Limit | Value | Rationale |
|---|---:|---|
| Retained entries | 64 | Bounds metadata and gives a lagging reader room for several groups of command and lifecycle facts. |
| Retained payload | 524,288 bytes | Gives readback a fixed memory ceiling independent of the entry count. |
| Individual fact | 131,072 bytes | Accommodates Base64 for the mock's 64 KiB staging block with room for correlation and readback metadata. |
| Individual diagnostic | 4,096 bytes | Leaves room for diagnostic context while limiting pressure on other retained facts. |

The single admission declaration measures canonical CBOR bytes including envelopes.
The ring evicts oldest positions until both retention ceilings hold. The mock
reserves 512 bytes for fixed fields and translates the remaining fact budget
to a padded Base64 input cap before dispatch. With 64 KiB ledger rounding,
the largest default readback is 64 KiB of raw data. An explicit staging
budget can lower that cap. Oversized diagnostic detail is omitted if the
remaining envelope fits. An unexpected failed deposit fences the device and
attempts the terminal deposit.

## §1.2 conformance

| Requirement | Implementation and evidence |
|---|---|
| Optional composition overrides | Uses the supplied writer, reader and admission declaration. It trusts the caller's claim that the handles refer to the same sequence. The mock receives the surface and import maps and the mapped device, readback and count budgets. |
| Cursor before creation | Mints `:dao.stream/newest` on the selected reader before calling the constructor. Separate synchronous ready and lost fixtures are visible from that cursor. Two reads agree and the reversed-order control skips the deposits. |
| Default facts stream | Every default open constructs an independent `:local/wgpu-facts` sequence. Tests force entry and byte eviction independently, check the recovery cursor and exercise fact, diagnostic and readback limits. |
| Nonblocking outcome map | On success returns only the outcome, GPU handle, facts reader and cursor. Malformed selection returns `:dao.stream/invalid-spec`. The failure fixture checks unchanged facts-create, cursor and constructor outcomes, checks that failed facts creation and minting never invoke the constructor, and checks cleanup by ownership. |
| Static host dispatch | Recognizes the four declared backends. The committed target sources select the mock on all four runtimes. Each unavailable case returns `:dao.stream/not-found`. Validates a named slot's binding and the headless surface constraints. |
| Fresh identity | UUID strings identify distinct logical devices. Each device has independent mock state. The ready fact and descriptor agree on identity. Binding exclusivity is the host caller's responsibility. |
| Close ownership | GPU close fences ingress and finishes deposits from the active append before the final close fact. Owned facts read through the closed tail. Caller facts remain usable after GPU close. Reader lag does not release custody. The writer failure test proves that failed deposition fences subsequent appends. |

## Verification

| Lane | Tests | Passed assertions | Failures | Errors |
|---|---:|---:|---:|---:|
| JVM | 7 | 68 | 0 | 0 |
| Node | 7 | 68 | 0 | 0 |
| Dart | 7 | 68 | 0 | 0 |
| Jolt, pinned `45fe5194b76c25bb94175b9eb3bff122916c82a8` | 7 | 68 | 0 | 0 |

All four lanes selected `dao.nao.wgpu.open-gpu-test` only. Dart passed the
standard focused aggregator. A second Flutter run counted actual calls to
the assertion matcher in the generated Dart test and restored the generated
file afterward. Kondo reported zero errors and warnings. Both unchanged
dependency audit suites passed together on JVM with 3 tests and 62 assertions.
A separate run rooted the same source graph at the parent facade and found
zero forbidden dependencies across the JVM, CLJS, CLJD and Jolt target
graphs. The respective closure sizes were 18, 18, 18 and 22 namespaces.

Production is **284 physical LOC**, within the review's **210–330** production
estimate. The test file is **171 physical LOC** against a **70–110** estimate.
It includes separate failure propagation, retention-limit, deposit failure,
readback admission and close cases in addition to the ordering fixtures.

## Decisions where §1.2 leaves details open

- The override declaration names the two size limits `:max-fact-bytes` and
  `:max-diagnostic-bytes`. They use the default policy's byte metric. The
  mock requires 512 bytes of per-fact envelope capacity and accepts additional
  retention metadata from callers. Ledger rounding can prevent readback with
  very small override ceilings even when the result would fit on its own.
- The mock reports requested feature and limit data as simulated capabilities
  at epoch 1 and marks the ready milestone `:none`. Power is an optional
  hint. Mock import bindings use the map consumed by the existing reducer.
- An append competing with an append that has begun depositing facts receives
  retryable `:dao.stream/full`. Close fences new appends immediately and lets
  any active append publish its owed facts before the close fact and owned tail.
- The interpreter that receives a gap is responsible for freezing ingress
  and initiating teardown and rebuild under §4.1. Independent readers may lag
  at different positions and callers can use their own reader directly.
