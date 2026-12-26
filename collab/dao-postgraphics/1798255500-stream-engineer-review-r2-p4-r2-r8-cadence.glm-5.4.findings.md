**Bottom line:** all three Round-1 findings are fixed as described, and no P1 remains. Two P2 residuals came out of the fixes, so this is an approve with notes.

## How I verified

- **Exact diff:** I rebuilt both Round-1 files byte-exactly from my Round-1 reads (SHA-256 match), so the diff is complete. `composer.cljc`, `composer_test.cljc` and `p4_soak_test.cljc` are unchanged by hash.
- **Source changes:** `composer_flow.cljc` has exactly four hunks, the ones you listed. `composer_flow_test.cljc` removes one assertion (the pinned latch refusal) and adds three tests.
- **Suite:** run independently: `Ran 73 tests containing 1273 assertions. 0 failures, 0 errors.`
- **Untouched:** `native/jolt-wgpu/` and `src/cljc/dao/stream/` have zero diff lines against `cc1771b37`.
- **Regression tests:** each of the three new tests fails when run against the Round-1 source loaded in memory.
- **Disk:** nothing was written; the Round-2 findings file is still empty and needs filling from this reply.

## The three findings

| Round-1 finding | Status | Evidence on current code |
|---|---|---|
| P1: queued `:admit` behind `dispatch!` drops `:bound`/`:settled` | Fixed | Headroom 1200 → 0 bytes: `[:authored-plan :bound :settled]`, 0 dropped, every time |
| P2: `:outdated` is 4 bytes larger than the estimate | Fixed | `:outdated` at 0 bytes headroom: both outputs, 0 dropped, occupancy lands exactly on the 6144 cap |
| P2: open tick cannot latch under control saturation | Fixed | Same construction: `:latch` publishes, tick closes, generation rotates |

- **P1 fix:** the drain-first `dispatch!` also resolves the Round-1 note about the reservation being released under a backlog. With 1300 queued events it now answers `:busy` with no reservation taken and nothing executed; the retry after draining gives `[:bound :settled]` with one device execution.
- **`dispatch!` `:busy`:** 64 drain steps clear only a few hundred events, because each costs a round-robin sweep of the ten in-ports. That backlog took four pumps, so callers must loop on `:busy`.

## New P2 — the fix now drops `:authored-plan` in the opposite ordering

The new branch at `composer_flow.cljc:1720-1727` drops `:authored-plan`/`:closed-plan` when a settlement reservation is active and the item does not fit beside it. A reservation is now active only for a directly published `[:dispatched …]` or `[:outcome …]`. So the trigger is an unpumped `[:admit …]` queued ahead of one of those, under byte pressure.

Same two events, about 600 bytes of headroom:

| Publish order | Outputs | Dropped |
|---|---|---|
| `[:dispatched]`, then `[:admit]` (the order in the new test) | `[:bound :authored-plan]` | 0 |
| `[:admit]`, then `[:dispatched]` | `[:bound]` | 1 |
| `[:admit]`, then `[:outcome :dropped]` | `[:settled]` | 1 |

- **Recoverable:** the attempt stays in `:pending` with its plan, and `dispatch!` by attempt id still returns `:ok` with `[:bound :settled]`. Nothing reaches the device, which is why this is P2 rather than P1.
- **Contract:** the docstrings at `1557-1560` ("must never be silently dropped") and `1649-1652` ("are admitted once committed") are now false for these two tags. Output consumers see a settlement for an attempt whose handoff never appeared.
- **Test gap:** the second `testing` block (`composer_flow_test.cljc:2526`) uses the safe order and also passes on the Round-1 source, so the dropping order is untested.
- **Suggested fix:** refuse the `:admit` before commit, since the plan size is known from the sealed barrier, or carry the pending handoff.

## New P2 — a sealed barrier can still be stranded

Fix 3 covers the open tick only. `:admit` stays `:general`-tier, and an open barrier blocks rotation the same way an open tick did. With a sealed frame, hard events full and the general control cap full:

- The frame's own `[:admit …]` is refused with `:control-budget-exhausted`, on retry too, and `rotate!` returns `false`.
- A new tick plus a latch is not an exit: the latch freezes a new selection and there is still no boundary.
- The exits are a deliberate three-step supersede (new tick, release the frame's credit, latch), which did rotate the generation, or epoch `[:loss]` plus `[:recover]`.

At default limits this needs hard events plus the general cap consumed between a barrier opening and its admit. Giving a barrier-closing `:admit` the recovery tier, as the latch now has, would close it.

## P3 notes

- The `dispatch!` docstring (`3017-3030`) does not mention the pre-drain, the `:busy` refusal, or `:outputs`/`:diagnostics` on refusals.
- The `:outdated` estimate is exact for the documented `:ok`/`:outdated`/`:failed` vocabulary, but `presented` passes the host's `:dao.nao.wgpu/result` through unvalidated.
- Unchanged from Round 1 because the code is untouched:
  - a `:dispatched` event rebinds a linked attempt's correlation (`composer.cljc:388-399`);
  - epoch advance skips the stream-identity check (`482-536`);
  - a mandatory output still overshoots the combined cap when no reservation is active (seen again at 7603 bytes against 6144).

VERDICT: APPROVE-WITH-NOTES
