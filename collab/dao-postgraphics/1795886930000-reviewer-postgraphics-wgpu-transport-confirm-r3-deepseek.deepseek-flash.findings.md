Completed-GMT: 2026-11-28 17:34:23 GMT
Completed-Local: 2026-11-29 00:34:23 +07

# N1–N3 fix-confirmation review — `docs/design/dao.postgraphics.wgpu.md` (r4, 616 lines)

**Verdict: N1–N3 and the poll wording are CONFIRMED. The poisoning transition composes correctly with §3.5 epoch-loss recovery; §5.1–§5.5 are byte-identical and every record size recomputes; headings and cross-references are intact. No blocking defect — ready for sign-off. Four non-blocking, implementation-time clarifications follow.**

Scope: I diffed the current file against the fixer's pre-r3 baseline `/tmp/wgpu-before-n1-n3.md`. The r3 diff is one added line (`§3.1:125`) plus in-place edits at `§2.2:107`, `§3.5:208`, `§3.5:216`, `§4.4:313`, `§5.6:417`, `W1:592`, and `W2:594`. No other content changed.

## Fix-by-fix

| Item | Verdict | Evidence |
|---|---|---|
| **N1** poisoning/tombstone | **CONFIRMED** | `:125` defines it: once a write resolves an existing buffer/texture, any upload failure — including a rejected chunked `:wgpu/write-buffer` chunk — atomically poisons that `:res/id` before later effects execute; the failed write reports its original error; subsequent uses, including views of a poisoned parent, resolve `-2`; poisoning is permanent for that ID; recovery mints a fresh ID and re-uploads the complete retained contents; already-submitted work keeps refcount-safe retirement. `:313` adds "poisoned by a failed upload" to the `-2` row. `:417` makes Phase 2 check non-poisoned state (incl. view-of-poisoned-parent → `-2`) and applies the poisoning transition before validating dependent submits. `:592` adds the W1 failed-chunk fixture (initial chunk ok, later chunk fails, dependent submit → Phase 2 `-2`, no `queue.submit`, no render, no `:wgpu/frame-presented`); `:594` repeats it through the live handler. All four elements of the requested fix are present. |
| **N2** duplicate in-flight submit | **CONFIRMED** | `:208` now says the handler replays "an already available terminal outcome," and for a duplicate `:wgpu/submit-frame` whose original outcome is still in flight, drops the duplicate and lets the original fact arrive; never synthesizes `:wgpu/ok`; duplicate presentation acks remain idempotent. Exactly the requested wording. |
| **N3** append retry vs. re-attempt | **CONFIRMED** | `:216` distinguishes an append retry (preserves `:req/id`) from an acquisition re-attempt (§4.4, fresh `:req/id` for the same `:submission-id`), and states that on acceptance the terminal replaces its pending submission's expected `:req/id` and restarts the ack deadline from the latest tick timestamp. `§4.4:327` supplies the fresh-`req/id`-per-attempt rule the sentence references. |
| **Poll wording** | **CONFIRMED** | `:107` now says "Explicit test polls with `:wait? true` are reserved …, never the SDL tick thread; the FFI `:blocking` annotation denotes collect-safety, not a promise to block." The nit is closed without changing the normal `wait=0` driver call. |

## Poisoning vs. §3.5 epoch-loss recovery

The interaction is sound. Poisoning is ID-scoped and permanent for that ID (`:125`); §3.5's epoch-loss recovery discards active `:res/id` state, requires a bumped `:device-epoch`, and re-mints from retained frozen bytes (`:219`, `§7.1:497`). Resource IDs are monotonic and never reused (`:123`), so a re-mint necessarily produces a fresh, unpoisoned ID; the old poisoned ID is prior-epoch and returns `-2` regardless, and stale old-epoch facts are ignored (`§4.5:331`). I found no path where a poisoned ID blocks recovery or where a re-minted ID inherits poison.

## Record sizes, headings, references

- **Record sizes unchanged.** §5.1–§5.5 are byte-identical to the pre-r3 baseline; only §5.6's semantic text changed. All 12 opcode sizes recompute (42/2/26/18/10/18/19/14/19/18/14/18) and all 11 header/descriptor sizes recompute (cmd header 12; context 24; texture 24; view 16; sampler 14; capabilities 37; surface blob 32; poll header 14; surface_reconfigured 27; device_lost 18; error `20 + msg_len`). The `-2` table edit is not a binary layout.
- **Headings/refs intact.** 41 headings; top-level 1–10 and every subsection sequence `x.1…x.n` consecutive. The new references (`§3.1:125`→§5.6; `§4.4:313`→§3.1; `§5.6:417`→§3.1/§5.1/§5.2) all resolve; external references remain exactly `§2.3`, `§2.4`, `§330`, `§500`, `§935`.

## Non-blocking observations (optional polish, not corrections)

1. **O1 (Low) — post-poison re-submit vs. N3's scope.** A submit that fails Phase 2 `-2` because its resource was poisoned also needs the terminal to replace the expected `:req/id` and restart the ack deadline. N3 names only an "acquisition re-attempt (§4.4)"; generalizing to "any re-attempt, including a post-poison re-submit" (or cross-referencing here) closes the gap. The current safe outcome is a spurious `:dao.terminal/frame-skipped`, never a stale render.
2. **O2 (Low) — "in Phase 2" is too narrow for direct effects.** `:125` says subsequent uses "resolve `-2` in Phase 2"; a later write or a `create-texture-view` on a poisoned parent fails synchronously through the ABI (`§4.4:313`, `§4.5:331`), not Phase 2. The behavior is already specified elsewhere; only the sentence's scope is imprecise.
3. **O3 (Low) — deterministic upload failures.** "Any upload failure" includes `-1`/`-8` policy rejections. The unconditional "recovery mints a fresh ID and re-uploads the complete retained contents" would re-poison the fresh ID if the payload/policy is the cause. A sentence distinguishing transient/device upload failures (poison + re-mint) from deterministic rejections (surface/reject; no re-mint loop), analogous to `§3.5:217`'s `invalid-value`/`refused` handling, would make the recovery policy complete. The renderer has the original error code, so this is a policy clarity item, not a contradiction.
4. **O4 (Low) — dependent views on texture poison.** Poisoning a texture invalidates its views; a same-epoch recovery should explicitly re-mint those views. The full §3.5 epoch recovery recreates them from retained descriptors/bytes, but the `:125` recovery sentence names only "a fresh ID and the complete retained contents."

None of these affects the transport-swap boundary, the FIFO/epoch rules, or the "no stale upload renders as success" guarantee. They are one-sentence clarifications if the owner wants them folded in before implementation.

## Final verdict

**Ready for sign-off.** All requested N1–N3 corrections and the poll wording are present, correctly placed, and consistent with the surrounding contract. The poisoning transition and §3.5 epoch-loss recovery compose without contradiction, record sizes are unchanged, and headings/cross-references remain intact. The four observations above are optional polish, not remaining corrections.
