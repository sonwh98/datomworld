Completed-GMT: 2026-12-26 15:21:48 GMT  
Completed-Local: 2026-12-26 22:21:48 Asia/Ho_Chi_Minh

# Round-2 Lead System Architect Review

**Branch:** `feat/earth-moon-flow-dsl`  
**Baseline:** `f9a2075de`

## Independent verification

| Check | Result |
|---|---|
| Requested seven JVM test namespaces | PASS |
| Tests | 73 |
| Assertions | 4,944 |
| Failures / errors | 0 / 0 |
| Native `jolt-wgpu` diff | PASS — exit 0 |
| `git diff --check` | PASS |
| CLJD reader precedence | PASS |

The reported JVM results are independently confirmed. CLJS and CLJD compilation, clj-kondo and cljstyle were not independently rerun.

## Round-1 findings

| Finding | Round-2 assessment |
|---|---|
| P1 — VM request production bypasses Flow | **Resolved** |
| P1 — Interpreter faults silently swallowed | **Resolved** |
| P1 — Failed shutdown permanently non-retryable | **Resolved** |
| P2 — Final drained session state lost | **Resolved** |
| P2 — VM admission validation removed | **Resolved** |
| GLM — Eviction diagnostics | **Resolved** |
| GLM — Safe sender closure after UCF handoff | **Partially resolved** |

I also independently injected a temporary settlement failure and confirmed that the first close reported `::flow/pending` and a subsequent successful retry reported `::flow/ok`.

## Outstanding findings

### P1 — Hidden global mutable ownership registry

[earth_moon_host.cljc:132–137](src/cljc/datomworld/demo/earth_moon_host.cljc#L132), [L393–413](src/cljc/datomworld/demo/earth_moon_host.cljc#L393)

`active-facts-owner*` introduces a namespace-global mutable registry. Opening or attaching one connection can silently mutate another connection's retirement state.

This directly violates two non-negotiable architectural invariants.

- No hidden global state.
- No shared mutable state.

Additionally, `register-facts-owner!` performs `reset!` inside a `swap!` function, introducing externally visible side effects into a potentially retried operation.

**Correction:** Make ownership transfer explicit through the connection or handoff data. Remove the global registry and establish a clear linearization point for successful transfer.

### P1 — Retired senders retain live ingress and dispatch authority

[earth_moon_host.cljc:456–458](src/cljc/datomworld/demo/earth_moon_host.cljc#L456), [L780–786](src/cljc/datomworld/demo/earth_moon_host.cljc#L780), [L799–824](src/cljc/datomworld/demo/earth_moon_host.cljc#L799)

Retirement suppresses Flow stepping, but `publish-fact-via-flow!` appends before checking retirement. Likewise, `pump!` continues draining requests after `step-flow!` returns for a retired connection.

I independently reproduced both failures after a UCF lift/lower and attachment.

| Probe | Observed result |
|---|---|
| Sender marked retired | `true` |
| Pump retired sender | Interpreted `:earth-moon/open` |
| Close retired sender, then publish through sender | Receiver facts cursor advanced |

This compromises single-writer ownership and allows a stale sender to consume requests or inject facts into the receiver's live pipeline.

**Correction:** Fence retired connections before ingress admission and request dispatch. Add regression tests covering stale sender operations both before and after sender closure.

### P1 — Failed attachment retires a functioning sender

[earth_moon_host.cljc:508–530](src/cljc/datomworld/demo/earth_moon_host.cljc#L508)

The predecessor is retired and ownership registered before receiver boot succeeds.

I independently forced attachment failure using an invalid request handle. Attachment threw during descriptor acquisition, but the original sender was already retired. Closing that sender subsequently left its facts stream writable.

**Correction:** Complete receiver validation and boot before committing ownership transfer. A failed attachment must preserve the sender's operational authority and release partially acquired receiver resources.

### P2 — Nil payload conflated with stream termination

[earth_moon_vm.cljc:54–62](src/cljc/datomworld/demo/earth_moon_vm.cljc#L54), [L820–831](src/cljc/datomworld/demo/earth_moon_vm.cljc#L820)

The new VM termination guard treats `nil` as end-of-stream, while `sanitize-and-validate-fact` accepts `nil` as valid machine data.

I independently reproduced a VM halting after `host/publish!` with `nil`, leaving its session in `:opening`.

**Correction:** Reject nil Boundary 1 facts before admission, or distinguish transport termination from ordinary payloads explicitly.

## Architectural conclusion

The revised Flow topology is genuine. Both drivers now publish requests through Flow's declared output port, including initial VM request flushing. Fault propagation, settlement retry, final draining, admission validation and eviction reporting are materially improved.

However, UCF ownership transfer introduces new architectural and operational defects. The successful regression suite does not cover stale sender authority or failed attachment rollback.

| Severity | Outstanding |
|---|---:|
| P0 | 0 |
| P1 | 3 |
| P2 | 1 |
| P3 | 0 |

All five original architect findings are resolved. The new ownership defects prevent approval.

Review remained read-only. No files were edited, staged, committed, merged or pushed.

**COMMIT SIGN-OFF: REJECT**