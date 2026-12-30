Created-GMT: 2026-12-30 05:03:20 GMT
Created-Local: 2026-12-30 12:03:20 +07
Coding-Agent: glm
Session-ID: e4a1b2c3-d4e5-4f6a-8b9c-0d1e2f3a4b5c
# Task: reviewer-star3-driver-peer-decoupling
Role: Code Reviewer
Implementers:
- Model: glm-5.3 | Assigned: 1798607000000 | Status: active | Rationale: Cross-family read-only review of star3-driver (Codex gpt-6.2-sol author, Session-ID 01a2c547-1284-7762-b470-feabb70c74a5)

# Review Prompt: `star3-driver` — Decouple `dao.star.driver` for Pluggable Multi-Peer Views

You are reviewing an engineer's implementation of **`star3-driver`** in this worktree (`/Users/sto/workspace/datomworld-star3-driver`, branch `feat/star3-driver-peer-decoupling`).

## Review Scope & Specs
Read:
1. `docs/design/dao.star.v3.md` (peer-view architecture, `:dao.star/ui`, `:dao.star/input`, Peer View A & Peer View B)
2. `docs/design/dao.star.md` (Mode 1 driver flow, lease custody, append-before-publish)
3. `collab/dao-star/1798606045000-engineer-star3-driver-peer-decoupling.prompt.md`
4. `collab/dao-star/1798606045000-engineer-star3-driver-peer-decoupling.gpt-6.2-sol.findings.md`
5. `src/cljc/dao/star/driver.cljc` (`git diff src/cljc/dao/star/driver.cljc`)
6. `test/dao/star/driver_peer_test.cljc`

## Review Checklist (Check Every Item Carefully)
1. **100% Backward Compatibility:**
   - Existing `dao.star.driver-test`, `dao.star.standalone-test`, and `dao.star.driver-peer-test` already passed JVM verification (**29 tests, 589 assertions, 0 failures, 0 errors**).
   - Check that existing single-SSE callers keep identical semantics.
2. **Multi-Peer Fan-Out & Invariants:**
   - Append-before-publish: if fact append fails (or is not `:dao.stream/ok`), ZERO peers receive the new projection.
   - Lease custody: lease expiry/lapse gates projection and consumption across ALL attached peers.
   - Subscribe/stale re-projection: re-projects latest `{:occurrence O :model m}` to any reconnecting peer without re-stepping the parked VM.
   - Input from either peer advances the VM once and updates ALL attached peers in lockstep; one-shot occurrence consumption is preserved.
   - Check edge cases: duplicate peer IDs, empty `:peers`, failing/full peer egress stream (does one peer's backpressure or error corrupt another peer or leak partial state?), malformed peer descriptors.
3. **Purity & Portability:**
   - Zero `atom`, `volatile!`, `array-map`, or hidden mutable state; `:cljd` before `:jolt` / `:cljs` / `:clj` in any reader conditionals.
   - Only `src/cljc/dao/star/driver.cljc` and `test/dao/star/driver_peer_test.cljc` modified/created.

## Output Format
Include header fields (`Completed-GMT`, `Completed-Local`, `Coding-Agent`, `Session-ID`).
- List every finding with severity (`BLOCKER`, `MAJOR`, `MINOR`, `NIT`), exact file path & line numbers, why it matters, and the concrete fix.
- If there are zero `BLOCKER` and zero `MAJOR` findings (and any `MINOR`/`NIT` items are strictly optional), conclude explicitly with **`CONFIRM: CLEAN`**.
- Otherwise conclude with **`REQUEST_CHANGES`** and a numbered action list for the engineer.
