## BLUF

**Approve Wave 1 with two architectural corrections to R1 and R2.** Keep single-writer validation in Flow, enforce fencing at the resource boundary, and reserve `flow/evaluate` for finite pipelines. Zero backwards-compatibility requirements support a cleaner implementation, but do not eliminate the distinction between batch evaluation and live execution.

## D1–D6 — Recommended owner decisions

| Decision | Verdict | Concrete rationale |
|---|---|---|
| **D1 — Flow one-writer + fencing** | **Modify** | Ratify `:single-writer?` validation over canonical stream identities. Inject already-fenced writer handles through existing boot transport bindings. Keep lease management and atomic epoch enforcement at the resource boundary. |
| **D2 — Remote** | **Agree, tighten** | Use `dao.stream.remote` over existing transports. The executing device owns epoch authority and rejects stale writes. Negotiate before compilation. Keep D3D12 explicitly open. |
| **D3 — GUI semantics** | **Agree** | Pin blend space, Gaussian sigma, shadow placement, shaping and mandatory isolation as profile semantics. Default to refusal unless an explicitly authorized derivation exists. |
| **D4 — glTF/video** | **Agree** | Production interfaces and offline fixture parity in P4. Defer production importers and decoders. Exercise actual skinning, conversion ownership and lease pressure. |
| **D5 — HDR** | **Agree** | Block Tier 3 until calibrated bounds are ratified. Require verified fp16 capture and CPU goldens for every HDR lane. SDR remains sufficient for initial integration. |
| **D6 — `dao.engine`** | **Agree, tighten** | Adopt §3.2.1 directly. Default replay fixtures to exact mode, selecting CPU upfront when necessary. Retain the latest verified checkpoint plus all subsequent ticks until its successor is verified. |

### D1 clarification

`flow.cljc:189–223` already canonicalizes aliases. Its topology validation uses sets, which discard writer multiplicity. Add writer counting there. Existing ingress close-fencing cannot establish cross-topology exclusion, and internal stage appends bypass that wrapper (`flow.cljc:897`).

**Ratify a narrow Flow amendment.** Reuse transport bindings for fenced writers, with missing authority rejected at boot and stale authority rejected atomically on append. This satisfies v11 §4.2 and `dao.lease`’s resource-fencing requirement without introducing a new public Flow concept. Retain one execution engine beneath the v2 surface. No compatibility shim or wholesale rewrite.

## Top three corrections to R1–R8

1. **R2 has a fundamental execution-model mismatch.** `flow/evaluate` is finite, synchronous, complete-history batch evaluation. Live cadence needs `normalize-live` → `boot!` → bounded `step!` → `close!`. Keep the pure composer reducer. Use v2 `pipe`/`evaluate` for finite static compilation. Flow v2 §§2, 7 and 9 explicitly support this distinction.

2. **Prove gap handling and device arbitration before parallel integration.** Flow currently advances evicted cursors and emits diagnostics (`flow.cljc:829–835`), while the composer expects explicit gap events. Demonstrate snapshot adoption, command/fact freeze and reconciliation before further submissions. Establish one device writer shared by display and physics before assigning request IDs.

3. **Start R8 evidence collection in Wave 1.** Build the fault-injection and soak harness alongside R1/R2. The composer currently defaults missing snapshot byte counts to zero and bounds fragment counts without equivalent byte accounting. Prove bounded residency early. Keep R8 as the final integrated rerun and fold R0 into the relevant rounds.

**Recommended dispatch:** Start R1, the R2 live-cadence prototype, R4–R7 pure contracts, and the endurance harness concurrently. Gate downstream integration on the live-cadence and fencing proofs.

*Read-only review verified against `cc1771b37`. No files changed or tests run.*