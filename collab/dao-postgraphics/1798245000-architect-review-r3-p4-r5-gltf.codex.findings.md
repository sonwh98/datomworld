### Remaining findings

- **P1 — `src/cljc/dao/gltf.cljc:1011,1776`** — Mesh-level morph weights bypass admission validation. Confirmed that `[##NaN]` produces nonfinite evaluated vertices, `["bad"]` throws `ClassCastException`, and `[1 2]` is accepted for a single morph target. Validate finite values and matching target cardinality before projection.
- **P2 — `src/cljc/dao/gltf.cljc:1585–1589`** — `unique-node-ids` does not check whether its fallback ID is already reserved. Reproduced with names `["Dup" "Dup" "Dup-0" "Node-0"]`, yielding `[:node-0 :dup-1 :dup-0 :node-0]`. Continue disambiguation until the candidate is unused.

### Verified fixes

| Fix | Result |
|---|---|
| Integer-keyed evaluation and index-backed GPU resources | PASS |
| Duplicate-name regression with two draws and zero replay refusals | PASS |
| Strict CUBICSPLINE cardinality and explicit legacy opt-in | PASS |
| Animation > node > mesh weight precedence | PASS |
| Six-pose Fox golden parity and mock replay | PASS |

**JVM verification:** 180 tests, 1,228 assertions, zero failures or errors across nine namespaces. No files edited.

COMMIT SIGN-OFF: REJECT