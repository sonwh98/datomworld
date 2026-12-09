Created-GMT: 2026-12-05 18:04:00 GMT
Created-Local: 2026-12-06 01:04:00 Asia/Ho_Chi_Minh
Coding-Agent: agy
Session-ID: not-applicable (interactive seat)

# Review Findings: DaoStream Topology DSL Design (Round 4 Reconciled)

Role: Independent Reviewer / Lead System Architect

Implementers:
- Model: gemini | Assigned: 2026-12-06 01:04:00 Asia/Ho_Chi_Minh | Status: completed | Rationale: Independent verification of Round 4 reconciliation updates in docs/design/dao.stream.topology.md.

## Target Reviewed

- **File**: `/Users/sto/workspace/datomworld/docs/design/dao.stream.topology.md`
- **SHA-256**: `4edfad5b442347bb982e7c1bca9d580ec42a57aa219527a22f0eb685d35cb95e`
- **Length**: 1,433 lines
- **Prior Brief**: `1796493434472-architect-reconcile-stream-topology-r4.prompt.md`
- **Syntax Check**: Zero `#dao.stream` reader-macro typos; internal anchor `#restartable-control-streams` (line 439) resolves cleanly to line 824.

## Verdict

**Approved — 0 blocking findings (0 High, 0 Medium, 0 Low).**
All 8 Round 4 findings are cleanly resolved with no regressions to Round 1–3 contracts. The specification is internally consistent, grounded in `dao.stream`, `dao.space.transactor`, `dao.space.index`, `dao.space.store`, and `dao.space.dht`, and ready for implementation.

## Round 4 Finding Verification

| # | Round 4 Finding | Verification Status | Verified Line References |
| --- | --- | --- | --- |
| 1 | **Medium · `Alias-Hidden Cycle Example` reads from write-only `:dao.stream/ws`** | **Resolved.** Replaced with readable/writable `:dao.stream/ringbuffer` attachments sharing `:dao.stream/identity "urn:dao:stream:orders-1"`, noting that pure validation catches the cycle before host resolution. | Lines 238–266, 1369–1370 |
| 2 | **Medium · `:dao.stream.topology/wire` and per-port `:on-partial-upstream` missing from Normalization & Validation** | **Resolved.** `:dao.stream.topology/wire` / `:wire` and per-port `:on-partial-upstream` are now documented and enforced consistently across `Named reference`, `Surface Syntax`, `Deterministic Defaulting Rules`, `Alias Canonicalization`, the Surface → Normalized IR golden example (`:view/fragments` lowers `:wire :identified`), `Pure Validation`, and conformance tests. | Lines 105–118, 149–154, 186, 199–204, 220–231, 277, 338, 413–415, 1366–1370 |
| 3 | **Medium · Underspecified control-stream contracts for `:restartable` persistence and remote receipts** | **Resolved.** Added `#### Restartable control streams` specifying `[:persistence i]` and `[:remote-receipts i out-port]` boot-binding shapes, owner-epoch fencing, `:read`/`:replace` (`:expected-revision`), `:op :lookup` (`:effect-key`, `:present`/`:absent`/`:unknown`), and crash recovery across both process-local and durable control streams, with matching conformance tests. | Lines 438–439, 824–874, 1387–1392 |
| 4 | **Medium · Implicit pending-candidate buffering in `:storage/jing-verify` under `:declaration-order`** | **Resolved.** Specified FIFO capacity-one pending candidate slot across turns, pausing `:candidates` while occupied, continuing `:intake` within its quantum, retrying after materialization progress, preventing candidate overtaking, and faulting on intake end with missing content. Updated Walkthrough 2 (33-blob / 32-quantum case) and conformance test 5. | Lines 734–746, 1246–1257, 1403–1406 |
| 5 | **Low · Seam-written output port accounting on `:tx/commit`** | **Resolved.** Host resolution and `:tx/commit` now specify `:seam-owned-out #{:tx}` with `:write-results {:tx receipt}`, single append authority, fault on duplicate runner staging for `:tx`, `:process-local` scoping in v1, and full producer close-authority tracking. | Lines 433–439, 682–689, 1406–1408 |
| 6 | **Low · Pure validation enum completeness** | **Resolved.** `validate-ir` explicitly checks `:replay-policy`, `:close-on-fault`, and per-port `:on-partial-upstream`, rejecting `nil` and unknown values with the offending field path. | Lines 416–419, 1368–1369 |
| 7 | **Low · Explicit `:fan-in-order` on 2-input commerce observers** | **Resolved.** Both `:tx/confirm-durable` and `:tx/confirm-replicated` now declare `:fan-in-order :round-robin` explicitly. | Lines 1147, 1162, 1408–1409 |
| 8 | **Low · Stray blank line in `Invariants`** | **Resolved.** Removed; `Invariants` bullet list is contiguous. | Lines 63–69 |

## Non-Blocking Notes

- **Wire format contrast between examples (verified consistent)**: The normalization golden example sets `:dao.stream.topology/wire :identified` on `:view/fragments` (lines 277, 338) to demonstrate IR lowering, whereas the `dao.commerce` example leaves `:view/fragments` at default `:raw` (line 1094) because `dao.commerce` uses `:process-local` publication and relies on commutative/idempotent `⊕` merge laws. Both examples are valid and mutually consistent.
- **Next step**: Documentation-only phase is complete; implementation can proceed against the Runtime Conformance Tests checklist (lines 1358–1433) covering `topology/normalize`, `topology/validate-ir`, `topology/boot!`, and `topology/step!`.
