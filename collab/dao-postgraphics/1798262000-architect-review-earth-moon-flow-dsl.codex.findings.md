Completed-GMT: 2026-12-26 14:32:36 GMT  
Completed-Local: 2026-12-26 21:32:36 Asia/Ho_Chi_Minh

# Lead System Architect Review

**Branch:** `feat/earth-moon-flow-dsl`  
**Baseline:** `f9a2075de`

## Independent verification

| Check | Result |
|---|---|
| Requested seven JVM test namespaces | PASS |
| Tests | 68 |
| Assertions | 4,898 |
| Failures / errors | 0 / 0 |
| Native `jolt-wgpu` diff | PASS — exit 0 |
| CLJD reader-conditional precedence | PASS |
| CLJS and CLJD compilation | Not independently executed |

## Findings

### P1 — VM request production bypasses Flow

[earth_moon_host.cljc:172–179](src/cljc/datomworld/demo/earth_moon_host.cljc#L172), [L393–410](src/cljc/datomworld/demo/earth_moon_host.cljc#L393)

`make-vm-stage-step` ignores its event, advances the mutable VM and always returns `::flow/emit []`. The VM independently consumes facts and writes requests directly into the same underlying ringbuffers.

Consequently, Flow declares an interpreter-to-requests edge that never publishes anything. The VM's initial request can even be produced before Flow boots. `attach-vm-connection` inherits the same architecture.

The runtime genuinely schedules VM advancement, but the declared request-production edge is effectively dead. Flow cannot govern publication through that edge.

**Correction:** Make the VM stage publish requests through Flow's control-result mechanism, or explicitly model the VM as an external producer with truthful boundary ownership. Preserve UCF cursor semantics and prevent duplicate publication.

### P1 — Flow interpreter faults are silently swallowed

[earth_moon_host.cljc:328–343](src/cljc/datomworld/demo/earth_moon_host.cljc#L328)

`step-flow!` consumes `:runtime` and `:busy?` while ignoring diagnostics and terminal interpreter faults.

I independently reproduced this with a ready session.

| Operation | Returned tick | Interpreter status |
|---|---:|---|
| `tick! 1` | 1 | `:active` |
| `tick! "bad"` | 1 | `:faulted` |
| `tick! 2` | 1 | `:faulted` |

The malformed tick produces `::flow/callable-exception`. The host returns stale state without throwing, and subsequent valid facts cannot advance the session.

**Correction:** Inspect interpreter faults and relevant diagnostics after stepping. Preserve the faulted runtime, propagate a meaningful failure, and prevent subsequent operations from reporting successful progress.

### P1 — Failed shutdown becomes permanently non-retryable

[earth_moon_host.cljc:432–491](src/cljc/datomworld/demo/earth_moon_host.cljc#L432)

`close-flow!` sets `streams-closed?*` before settlement succeeds. It ignores unsuccessful settlement appends and accepts `::flow/pending` after exhausting sixteen attempts.

I independently reproduced this by closing the facts settlement stream before teardown.

- `close-connection!` returned normally.
- `:flow-close-outcome` remained `::flow/pending`.
- The underlying facts ringbuffer still accepted appends.
- Repeated closure could not retry because the closed flag was already set.

This violates the documented cleanup guarantee.

**Correction:** Validate settlement outcomes, distinguish closing from successfully closed, retain retryable runtime state, and surface unresolved closure failures while preserving primary exceptions.

### P2 — Successful close loses final drained session state

[earth_moon_host.cljc:473–486](src/cljc/datomworld/demo/earth_moon_host.cljc#L473)

Successful `flow/close!` returns `::flow/ok` without a runtime. The fallback `(or (:runtime res) rt)` therefore retains the runtime from before the successful close operation.

I reproduced this by queuing a matching failed open reply immediately before closing. Closure reported `::flow/ok`, but the returned session remained `:opening` with request 1 pending and `:facts-ended? true`.

The baseline explicitly drained the facts stream during teardown.

**Correction:** Preserve the final reducer state by explicitly draining and synchronizing before releasing the runtime, or obtain the final state through an appropriate Flow lifecycle contract.

### P2 — VM admission validation was removed

[earth_moon_host.cljc:529–537](src/cljc/datomworld/demo/earth_moon_host.cljc#L529)

The previous `em-vm/publish-fact!` performed both sanitization and `vm/machine-data?` validation before stream admission. The replacement only sanitizes.

The current sanitizer handles ordinary supported payloads, but the explicit portable-data admission invariant has been weakened.

**Correction:** Restore validation before appending sanitized VM facts, preferably through a shared projection-and-validation function.

## Architectural properties that passed

- The `:session` driver genuinely uses declarative Flow ingress, reducer execution, command publication and egress.
- Both drivers normalize and boot valid live Flow IR.
- All declared Boundary 1 streams specify `::flow/single-writer? true`.
- The previous direct session request/drain pipeline has been removed.
- Existing UCF migration and settled-request replay tests pass.
- New reader conditionals correctly prioritize `:cljd` before `:clj`.
- No native Jolt/WGPU changes were detected.

The new lifecycle tests establish successful execution and closure, but do not establish exclusive Flow publication authority or cover the reproduced fault and shutdown cases.

## Verdict

| Severity | Count |
|---|---:|
| P0 | 0 |
| P1 | 3 |
| P2 | 2 |
| P3 | 0 |

The passing regression suite is valuable, but the VM publication bypass and independently reproduced failure-handling defects prevent architectural approval.

No files were edited by me. No commit, merge or push was performed. An unrelated `.flutter-plugins-dependencies` working-tree change appeared during the review and was left untouched.

**COMMIT SIGN-OFF: REJECT**