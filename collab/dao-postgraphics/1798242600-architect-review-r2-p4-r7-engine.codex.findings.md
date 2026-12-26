Completed-GMT: 2026-12-26 04:46:31 GMT  
Completed-Local: 2026-12-26 11:46:31 Asia/Ho_Chi_Minh

## Round-2 findings

### P1 — Blocking

- **`src/cljc/dao/engine.cljc:867–870,1123`** — Parity verification remains bypassable. A result supplying identical `:result` and `:reference-values` passes regardless of CPU correctness. Custom replay explicitly constructs this self-comparison. Require an independently trusted reference.
- **`src/cljc/dao/engine.cljc:1112,1126–1127`** — Failed replay restores the original state but returns accumulated `:revision-published` events from earlier successful replay steps. Consumers can observe revisions that were rolled back. Discard provisional publication events on failure.
- **`src/cljc/dao/engine.cljc:951–965,1068–1074,1177–1185`** — Preserved history allows checkpoint promotion beyond the restored execution cursor or from a previous field generation. After resetting from tick 5 to checkpoint 3, verifying retained tick 5 can prune the current tick 3 revision. Require checkpoint eligibility against current generation and committed cursor.
- **`src/cljc/dao/engine.cljc:1071–1073`** — Reset discards previously seen source generations. After rotating `:gen/a → :gen/b`, checkpointing B and resetting, a handoff back to A becomes admissible. Preserve authoritative generation lineage across recovery.

### P2 — Remaining gaps

- **`src/cljc/dao/engine.cljc:681,703–709`** — Generic `:retention` still substitutes for missing `:source-retention`, contrary to the requested explicit provenance contract.
- **`test/dao/engine_test.cljc:74–115,637–686`** — WGSL parity tests compare CPU execution against a handwritten Clojure simulation. Generated shader execution and numerical readback remain unverified.

## Verified fixes

| Requirement | Verdict |
|---|---|
| Same-epoch quarantine, reader and in-flight reset guards | PASS |
| Immutable historical reads and stale GPU reader refusal | PASS |
| Mandatory request ID, completion status and field length | PASS |
| D6 retention and replay digest mismatch detection | PARTIAL |
| WGSL wrap and conditional wind implementation | PASS by inspection |
| Source-generation continuity | PARTIAL |
| Visual checkpoint identity reconstruction | PASS |
| Scheduler reserve validation and display fairness | PASS |

Read-only static verification. The reported 17 tests and 403 assertions were not independently rerun. No files edited.

COMMIT SIGN-OFF: REJECT