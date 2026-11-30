Created-GMT: 2026-11-28 10:33:20 GMT
Created-Local: 2026-11-28 17:33:20 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: codex (orchestrator relay)
Session-ID: pending (resumes agy conversation 833de471-02ef-4fe6-b211-3e38a60928f0)
# Task: Confirm resolution of your Phase 2b design review findings (r2)

Role: Reviewer (confirmation round)

You reviewed `/Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md`
(REJECT, 3xP1, 4xP2, 2xP3). The designer (codex gpt-6.2-astra) responded
with commit `e25811a0` on fork branch `guile/design` ("design(guile):
resolve review findings through parity qualification"), a single-file
change to DESIGN.md (50 insertions, 20 deletions). Its claimed
dispositions, from the designer's final report:

- P1-1: lock-table plan extended to the shared `host/chez/` read paths —
  `keyword-table-mu` held for lookup+intern on `keyword-table` /
  `keyword-table-bare`, `symbol-string-pool-mu` for the symbol pool,
  `meta-table-mu` for weak-key lookup/size (seqlock reads cannot protect
  traversal during rehash); callback-keyed tables use immutable-snapshot
  probe + private replacement + CAS retry; loader calls and user
  equality/hash kept outside locks. Slice 3a covers "all shared table and
  publication sites".
- P1-2: Phase 6 slice `guile/parity` added (six-backend matrix, D7 docs,
  relays, re-merges, exact-pin qualification); datomworld-side obligations
  (launcher, bb.edn, relays) per phase; 7 slice branches now named.
- P1-3: `GUILE_PREFIX`, `GUILE_GUILE`, `JOLT_REQUIRE_GUILE`, `JOLT_GUILE`
  per brief 6.5; `guilesourceload` added (19 distinct targets);
  `adaptercheck` wiring specified — shared driver with `guilecheck`,
  contract assertion against the captured Jolt boot module.
- P2-4: self-contained checks in public Linux CI-GATES, Darwin independent
  of required `test` graph, datomworld-dependent gates in private
  two-platform verification.
- P2-5: Phase 4 qualifies `(jolt.ffi/sizeof :int32)`; full ordered
  transcript includes the error, frontend refusal, inline refusal,
  survival and clean quit.
- P2-6: `mirrordrift`, `deadhost`, `portcheck`, `emittedheads` extended for
  Guile; `remint.sh` cross-mint at Chez seed convergence.
- P2-7: one-arg `eval` uses the module captured at boot; two-arg forwards;
  `(interaction-environment)` returns the captured module; checks after a
  module switch and from a worker.
- P3-8/9: emitter move to 3b noted as intentional; socket `:varargs` sites
  named; `free-callable` owner-detach + drain through trampoline return,
  synchronous reclamation, catchable self-free refusal; Linux
  `libcrypto.so.3` SONAME probe without dev symlink.

## Required work

1. Read the updated document in the worktree
   `/Users/sto/workspace/jolt-guile-design` (branch `guile/design` at
   `e25811a0`). Verify each of your nine findings is genuinely resolved —
   not papered over.
2. Foreground only, read-only, no file modifications, no long suites.
3. Do not re-open resolved findings except on concrete new evidence.

## Deliverable

Final message: standard header fields, then a per-finding disposition
(RESOLVED / NOT-RESOLVED with evidence) and a final verdict: **ACCEPT** or
**REJECT**. If REJECT, list exactly what still blocks.
