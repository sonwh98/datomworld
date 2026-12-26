### P1 — Blocking findings

- **`composer_flow.cljc:214,259,283,315`** — Device execution occurs inside retryable `swap!` functions. Concurrent submissions can execute commands multiple times before the atom commits. Serialize execution outside retryable state transitions.
- **`composer_flow.cljc:259–274,315–327,463`** — No command-channel gap bridge exists. Both submission paths unconditionally issue `[:dispatched :submitted]` receipts without checking boundary outcomes or refusal facts. Freeze on uncertain handoff and require explicit reconciliation.
- **`composer_flow.cljc:247–269`, `composer.cljc:302–305,324–328`** — Physics interleaving renumbers display requests while preserving the original plan address, derivation and pending correlation. A genuine completion can consequently fail to settle its attempt. Assign request IDs before finalizing identity and correlation.
- **`composer_flow.cljc:389–396,665–672`** — Ordinary `:loss` clears the composer freeze, while reconciliation unfreezes the arbiter before confirming composer recovery. Resetting `:seen-seq` without resetting publication counters also creates false gaps after recovery. Fence both components until the newer epoch is confirmed.
- **`composer_flow.cljc:103–106,458–461,605,636`** — Unbounded submission histories, complete memory logs, outputs and diagnostics violate §4.2 bounded residency. Rotate finite generations and bound retained histories.
- **`composer.cljc:119–128,250`, `composer_flow.cljc:489–498`** — Positive caller-supplied `:bytes` bypasses canonical sizing. An oversized fragment declaring `:bytes 1` defeats the cap. Enforce canonical size as the minimum charge.
- **`p4_soak_test.cljc:292–310,387–398,411–424`** — The soak synthesizes successful outcomes and explicitly tears down the mock before `close!`. Its residency metrics exclude accumulating Flow and arbiter histories. It cannot establish end-to-end bounded residency or teardown correctness.

### P2 — Additional finding

- **`composer_flow.cljc:84–107,110–133,241`** — Writer ownership is local to each arbiter instance, and duplicate detection trusts the supplied attempt ID independently of the submitted plan. Separate arbiters can claim the same device identity. Validate canonical ownership and bind attempts to plan identity.

**Verified by inspection:** Live `normalize-live → boot! → step! → close!` execution, bounded scheduling budgets, snapshot replacement bridging, canonical sizing when hints are absent, and unchanged `flow.cljc` and native host ABI.

Read-only review completed. No files edited or tests executed.

COMMIT SIGN-OFF: REJECT