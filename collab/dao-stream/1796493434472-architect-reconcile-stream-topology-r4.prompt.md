Created-GMT: 2026-12-05 17:57:14 GMT
Created-Local: 2026-12-06 00:57:14 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: pending (provider-generated)

# Task: Resolve round 4 DaoStream topology findings

Role: Lead System Architect

Implementers:
- Assignment pending | Intended coding agent: codex | Rationale: Reconcile round 4 review findings in docs/design/dao.stream.topology.md before independent review.

Revise [dao.stream.topology.md](/Users/sto/workspace/datomworld/docs/design/dao.stream.topology.md). Scope is documentation only.
The reviewed draft is untracked in the shared checkout. Its SHA-256 is
`f768e5f14b2604955699365ce0b0aafa5bdb39dfcf1eba14a2e0d33fe7157c59`. Check for
later edits and preserve them. See the
[round 3 brief](1796491748638-architect-reconcile-stream-topology-r3.prompt.md)
for prior acceptance cases.

Preserve all resolved Round 1–4 contracts: independent observers, explicit
`#dao/stream` DAG edges, composition-owned logical close with the companion
`:lifecycle` control stream, opaque cursors with `:wire :raw | :identified`,
the 5-state `:restartable` publication state machine, `:tx/commit` +
`:shop/retries` + `:tx/confirm-durable` and `:tx/confirm-replicated` joins,
strict `:logical-t` watermark exclusion, bounded per-tick work, and
conflict-preserving algebraic view merge laws (`⊕`).

## Findings and acceptance cases

1. **Medium · `Alias-Hidden Cycle Example` reads from write-only `:dao.stream/ws` (lines 243–257 vs. 426–429).**
   Host resolution explicitly states that a WebSocket handle supplies a writer
   surface and readers consume a separately composed ingress (lines 426–429).
   However, the `Alias-Hidden Cycle Example` wires `:orders/b`
   (`:dao.stream/type :dao.stream/ws`) as an input to `:step/second`. Switch
   the example's attached descriptors to a readable attached transport (or
   explicitly state that `:validate-ir` rejects the cycle before host surface
   checks) so the example does not contradict the transport surface contract.
2. **Medium · `:dao.stream.topology/wire` and per-port `:on-partial-upstream` missing from Normalization & Validation (lines 106–116, 146–236, 399–415, 742–750).**
   Lines 744–749 introduce `:dao.stream.topology/wire :identified` (default
   `:raw`), lowered to `:wire` on the IR stream record (omitting default
   `:raw`) and validated for agreement across aliases, producers, and
   consumers. Add `:dao.stream.topology/wire` / `:wire` to `Surface Syntax`,
   `Deterministic Defaulting Rules`, `Alias Canonicalization` conflict checks
   (`:alias-conflict`), and `Pure Validation` (`validate-ir`). Also update
   `Named reference` (lines 106–116) and the per-port normalization note
   (lines 199–204) to reflect per-port `:on-partial-upstream` alongside
   `:gap-policy`.
3. **Medium · Underspecified control-stream contracts for `:restartable` persistence and remote receipts (lines 417–420, 796–799, 854–889).**
   Unlike `:lifecycle` (which specifies record shape, ownership, and
   crash/failure transitions), the host-bound persistence request/result
   streams and remote receipt streams required by `:replay-policy :restartable`
   have no declared boot-binding keys, minimal correlation schema, or rule for
   handling a process-local vs. durable persistence result stream on crash.
   Specify the minimal boot-binding contract and correlation/durability
   requirements for these control streams (matching the clarity of `:lifecycle`).
4. **Medium · Implicit pending-candidate buffering in `:storage/jing-verify` under `:declaration-order` (lines 613–615, 1054–1059, 1152–1155).**
   `:storage/jing-verify` reads `:jing-intake` and `:storage/candidates` with
   `:fan-in-order :declaration-order` (per-port quantum = 32). A transaction
   emitting >32 blobs can deliver a candidate on `:storage/candidates` before
   all of its blobs are drained from `:jing-intake`. Walkthrough 2 steps 2–3
   imply that `:storage/jing-verify` retains unverified candidates and retries
   `index/verify-candidate` once remaining blobs materialize. State this
   pending-candidate queue behavior (in publication order, with explicit
   bounds/backpressure) explicitly in the storage owner contract.
5. **Low · Seam-written output port accounting on `:tx/commit` (lines 666–670).**
   `:tx/commit` declares `:commerce/tx-log` on `:port :tx` while calling
   `transactor/transact!` directly and having the runner stage only `:retries`
   and `:rejects`. State explicitly that host-seam bindings declare seam-owned
   output ports at `boot!` so the runner neither double-appends nor loses
   close-authority tracking on `:commerce/tx-log`.
6. **Low · Pure validation enum completeness (lines 194–196, 399–415).**
   Add explicit enum checks in `validate-ir` for `:replay-policy`
   (`:process-local | :restartable`), `:close-on-fault`
   (`:record-when-settled`), and per-port `:on-partial-upstream`
   (`:fault-downstream | :end-with-warning`).
7. **Low · Explicit `:fan-in-order` on 2-input commerce observers (lines 1061–1083).**
   Add `:fan-in-order :round-robin` explicitly on `:tx/confirm-durable` and
   `:tx/confirm-replicated` (matching `:storage/jing-verify`'s explicit
   `:fan-in-order :declaration-order`) so the commerce example is
   self-documenting.
8. **Low · Stray blank line in `Invariants` (line 67).**
   Remove the blank line splitting the `Invariants` bullet list between
   `Restart is a publication-level contract` and `Algebraic view composition`.

## Deliverables

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: codex
Session-ID: <exact initial Session-ID value, with provider-generated value promoted after capture>

Then return the updated SHA-256 of `docs/design/dao.stream.topology.md`, a
disposition table covering all 8 findings with revised line references, and
any unresolved owner decisions or unverified assumptions.
