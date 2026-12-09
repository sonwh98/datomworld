Created-GMT: 2026-12-08 19:13:44 GMT
Created-Local: 2026-12-09 02:13:44 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: not-applicable (interactive seat)
# Task: DAO Stream Flow Implementation Findings
Role: Lead Engineering Orchestrator
Implementers:
- Model: gpt-6.2 | Assigned: 2026-12-09 02:13:44 Asia/Ho_Chi_Minh | Status: complete | Rationale: Source-to-spec comparison requested by user

## Scope and method
Compared `docs/design/dao.stream.flow.md` with `src/cljc/dao/stream/flow.cljc` and `test/dao/stream/flow_test.cljc`. This is a read-only source review; no tests were run during this review.

## Verdict
The process-local core is substantially implemented, but it is not fully compliant with the v1 document. Durable/restartable features are explicitly scoped to `docs/design/dao.stream.flow.durable.md` and are not part of the process-local core verdict.

## Findings

1. **Retention declarations and gap policy validation are incomplete.** The specification requires input streams outside memory logs and journals to declare a retention class, and requires rejecting `:halt` on evicting transports before acquiring handles (`docs/design/dao.stream.flow.md:214-227`). The implementation checks that a provided stream retention class is supported by the transport (`src/cljc/dao/stream/flow.cljc:563-571`), but permits missing retention and does not ensure the transport's class is compatible with the required gap policy. `validate-stage!` validates the policy only against the declared retention class (`src/cljc/dao/stream/flow.cljc:346-357`). This leaves invalid or underspecified input edges bootable.

2. **Attachment alias canonicalization does not match the documented identity rules.** The spec groups attach declarations by `:dao.stream/identity` alone and compares transport, reachability fields, retention, boundary, and effective wire format (`docs/design/dao.stream.flow.md:79-112`). `alias-key` groups on both mode and identity (`src/cljc/dao/stream/flow.cljc:185-192`), and `canonicalize` compares whole declaration signatures (`src/cljc/dao/stream/flow.cljc:208-222`) rather than implementing the stated field checks. The normalization currently handles tested same-type conflicts and cross-transport identity collisions, but the broader declared rule set is not faithfully represented.

## Implemented areas observed
The source and focused test namespace contain implementations/tests for lowering and inert-data validation, live callables, alias and cycle checks, feedback scheduling, control publication, bounded reads/appends/control polling, retention-gap adoption/reconciliation, settlement, lifecycle dispositions, and bounded close/release. The focused tests are in `test/dao/stream/flow_test.cljc` (including `aliases-and-cycles`, `quiescent-feedback`, `retention-gap-policies`, `latched-prefix-and-uncertain-fault`, and `control-poll-budget`).

## Scope note
Restartable replay, durable checkpoints, identified wire, delta snapshot recovery, and logical-time fan-in are described by the separate durable extension document; they are not supported by the core's `:process-local` replay policy (`src/cljc/dao/stream/flow.cljc:113`, `:334`).

## Verification status
No commands/tests were run for this report. No implementation changes were made. Findings are based on source/spec inspection and are not an independent review or architectural adjudication.
