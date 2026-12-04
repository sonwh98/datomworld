Created-GMT: 2026-12-04 09:00:29 GMT
Created-Local: 2026-12-04 16:00:29 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: Architect Scoping & Design Specification for dao.star Mode 2 (Slice 0, Gate 3 Content Contract, Slice 2 Custody Handoff)
Role: Lead System Architect
Implementers:
- Model: gpt-6.2-astra | Assigned: 2026-12-04 16:00:29 +07 | Status: active | Rationale: Lead System Architect scoping for dao.star Mode 2 after UCF v1 acceptance (7bddccd3) and owner confirmation of the Handoff carrier ruling (2026-12-04)

You are acting as Lead System Architect (see `docs/agents/roles/architect.md`) in `/Users/sto/workspace/wt-daostar-mode2` (branch `feat/dao-star-mode2`).

## Owner Rulings Established Today (2026-12-04)
1. **UCF version 1 is formally Accepted** (`7bddccd3`, `docs/design/yin.vm.universal-continuation-format.md`). Mode 2 custody work waits on nothing from the UCF side.
2. **Handoff carrier ruling confirmed by owner (2026-12-04)**: SSE carries only the notice (content address, arbitration descriptor, per-lineage gated content coordinate); the canonical CBOR body travels by content address over the browser's WebSocket channel.

## Coordination Constraints (Non-Negotiable)
- `src/cljc/yin/vm/ucf/rows/` is semantic-track property — do NOT reopen or modify the accepted UCF format or `ucf/rows/`. Mode 2 is a scoped composition over the accepted UCF v1 surface (`yin.vm.ucf.compose`, `yin.vm.ucf.holder.*`, `yin.vm.ucf.authority.*`, `yin.vm.ucf.remote`).
- Strictly enforce all 7 `datom.world.md` invariants (no hidden global state, no implicit control flow, no raw callbacks, no shared mutable state, no layer collapsing, no assumed graphs, unitarity).

## Read First
- `docs/design/datom.world.md`
- `docs/design/dao.star.md` (especially Mode 2, Handoff carrier, Admitting a continuation back, Deferred, Completion Criteria 2)
- `docs/design/dao.jing.md` and `docs/design/dao.jing.remote.implementation-plan.md`
- `docs/design/dao.stream.remote.md`
- `docs/design/yin.vm.universal-continuation-format.md` (header + §7.7 custody & §7.8 lower)
- `src/cljc/yin/vm/ucf/compose.cljc` (header/public API)
- `src/cljc/dao/star/driver.cljc`, `src/cljc/dao/star/router.cljc`, `src/cljc/dao/star/facts.cljc`, `src/cljc/dao/star/lease.cljc`
- `src/cljs/dao/stream/ws/browser.cljs`

## Deliverables
1. Update `docs/design/dao.star.md` to record:
   - UCF v1 acceptance (`7bddccd3`, 2026-12-04) in the Status header and Mode 2 header.
   - Owner confirmation (2026-12-04) of the `Handoff carrier` ruling.
2. Author `docs/design/dao.star.mode2.md` (Status: Proposed, subordinate to `datom.world.md`, `dao.star.md`, `yin.vm.universal-continuation-format.md`, `dao.jing.md`, `dao.stream.remote.md`, `dao.lease.md`) specifying the complete, buildable Mode 2 architecture broken into concrete, independently testable slices:
   - **Slice 0: Browser-local projection & notice adapter** (zero UCF dependency): exact browser-local `dao.stream` ingress/egress vocabulary, Datastar DOM-morphing local adapter boundary (keeping Datastar stateless and `yin.vm` beside it, never inside it), handoff-notice adapter, and in-browser park/resume verification criteria.
   - **Slice 1: Gated per-lineage `dao.jing.content` contract**: formalize the per-lineage `requests`/`answers` stream pair, pre-ShiBi lineage-token gate (`verify` admits `get` only for addresses named in the lineage's export facts), clock-free stepped browser content client, hash verification, and the three distinct absence outcomes (`:jing/found? false`, remote `not-found`, `:dao.stream/refused`).
   - **Slice 2: Mode 2 custody handoff, remote `attach!`, and migration back**:
     - Exact server exporting transition on `dao.star.driver` (detaching Mode 1 wait set, lifting UCF v1 body, publishing to content store, appending export fact on `session-facts`, offering on arbitration medium, emitting SSE notice, fencing server copy).
     - Exact browser custody transition (`{:yin.k/occurrence O}` subject, fetching body, verifying hash, proposing on arbitration medium, resuming only on observed grant).
     - Transparent remote `attach!` over `dao.stream.ws.browser` + `dao.stream.remote` (gated, leased; `channel-gone` vs `not-found`).
     - Migration back (allow-listed peers per 2026-10-07 owner ruling; custody check `:yin.k/not-holder`, hostile-bytes validation with size/step budgets, isolated store & delegated authority rebinding `:yin.k/unsatisfied`, no check survives the trip).
     - Explicit design of the two UCF §7.11 composition duties: module fetch loop (14.2.3 step 2) and enrolled-consumer admission policy (`dao.space.transactor.md`).
   - Exact namespaces/files to create or touch per slice, explicit error/refusal data shapes, lease/liveness interactions between Mode 1 lineage leases and Mode 2 custody leases, and concrete acceptance/test criteria per slice (including cart demo integration path).
3. Run `git diff --check` and confirm no whitespace issues.

Begin your final response with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS +07>
Coding-Agent: codex
Session-ID: <exact Session-ID>

Then summarize the deliverables and any architectural decisions or open questions that require owner sign-off.
