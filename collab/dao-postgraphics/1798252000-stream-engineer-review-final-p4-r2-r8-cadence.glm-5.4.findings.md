**Bottom line:** the suite is green on the reviewed tree, but the r10 settlement guarantee does not hold. I reproduced a silent loss of `:bound` and `:settled` after a successful device presentation, plus two P2 liveness/correctness holes. One finding is P1, so this is a reject.

The round-10 architect run died on a usage limit before doing anything, so this is the first independent check of the r10 state.

## Verification

- **Suite:** I ran the three in-scope namespaces: `Ran 70 tests containing 1230 assertions. 0 failures, 0 errors.`
- **Diff scope:** `native/jolt-wgpu/` and `src/cljc/dao/stream/` have zero diff lines against `cc1771b37`.
- **Tree unchanged:** I ran the suite and all probes in-memory against the cached test classpath; scope-file hashes, `.cpcache` and `target/` are identical before and after.
- **Findings file:** I wrote nothing to disk, so `1798252000-…findings.md` is still empty and needs filling from this reply.
- **Lanes:** only the JVM lane was executed; cljs/cljd portability is by inspection.

## Findings

| Sev | Location | Finding | How verified |
|---|---|---|---|
| P1 | `composer_flow.cljc:1711-1760`, `3017-3100` | Queued `:admit` behind `dispatch!` silently drops `:bound` and `:settled` after device execution | executed |
| P2 | `composer_flow.cljc:2978` | Settlement estimate uses `:failed`, but `:outdated` is 2 bytes longer; `:settled` dropped at 0–3 bytes headroom | executed |
| P2 | `composer_flow.cljc:2358-2360`, `2650-2655`, `2888-2892` | Open tick plus saturated control caps: `:latch` refused forever, no rotation, wedged until epoch recovery or close | executed |
| P3 | `composer_flow.cljc:3091`, `3098-3100` | `dispatch!` releases the reservation while its settlement is still queued behind a backlog | mechanism executed |
| P3 | `composer.cljc:388-399` | A `:dispatched` event overwrites a linked attempt's final correlation | executed |
| P3 | `composer_flow.cljc:1753-1760` | Mandatory `:authored-plan` egress exceeds the combined cap (7633 B against 6144) | executed |
| P3 | `composer_flow.cljc:482-536`, `375-408` | Epoch advance on a shared lease skips the stream-identity check | executed |

### P1 — settlement outputs lost when an `:admit` is queued behind `dispatch!`

`admit-egress-output!` exempts `:settlement-reserves` only for `:bound`/`:settled`. The `:authored-plan` branches (hard at 1719, control at 1729, unconditional at 1753) never look at `all-res-bytes`. If a sealed frame's `:admit` is queued unpumped when the previous attempt is dispatched, its plan egress is processed inside `dispatch!`'s pump and takes the reserved bytes.

Reproduction (`:generation-events 100 :generation-bytes 2048`; frame 1 pending `[1 0]`, frame 2 sealed, padded to leave 600 bytes after the 923-byte reservation):

```
(cf/publish! s [:admit 202 {...}])   ;; unpumped
(cf/dispatch! s [1 0])
;; {:status :ok :outcome :ok}  outputs: [:authored-plan] only
;; that generation: {:bytes 6546 :control-bytes 1087 :dropped-outputs 2}   (hard 4096, combined cap 6144)
;; composer :pending => ([2 0]); device executed [1 0] exactly once
```

- **Control:** the identical construction with the admit pumped first gives `[:bound :settled]` and 0 dropped at 600, 200 and 0 bytes of headroom. The r9 P1s are fixed for that path.
- **Reachability:** it needs byte pressure plus this ordering. It held for every headroom from 200 to 1200 bytes, and fails whenever headroom is below the authored plan's size (2450 bytes here).
- **Impact:** the attempt is gone from the composer, so a retry answers `:no-pending-attempt`. This is the r9 "mandatory settlement outputs silently disappear" signature, and `dispatch!` reports success.
- **Fix:** honour `all-res-bytes` in every mandatory branch (defer rather than admit), or have `dispatch!` drain to idle before reserving. Add the ordering to the test at `composer_flow_test.cljc:2289`.

### P2 — reservation is 4 bytes short for `:outdated`

`settlement-sequence-cost` sizes the outcome with `:result :failed`. The documented vocabulary (`dao.nao.wgpu.md:491`) also has `:outdated`, which adds 2 bytes on ingress and 2 on egress.

| Headroom after reservation | `:ok` presentation | `:outdated` presentation |
|---|---|---|
| 4 B | `[:bound :settled]` | `[:bound :settled]` |
| 3, 2, 1, 0 B | `[:bound :settled]` | `[:bound]` only, `:dropped-outputs 1` |

The composer clears the attempt and `dispatch!` returns `:ok`. Size the estimate with the widest result or add slack.

### P2 — open tick cannot close under control saturation

`:latch` is critical-tier only, with no access to the 4-event / 256-byte recovery reserve. The suite's own construction (`composer_flow_test.cljc:2087`) leaves that reserve free and then asserts the refusal at 2123–2127:

```
(cf/publish! s [:latch …])  => :control-budget-exhausted
(cf/pump! s)                => idle, generation index unchanged, tick still open
(cf/rotate! s)              => {:rotated? false}
new [:cadence tick] + latch => refused again
exits: reconcile-session! on a new epoch, or close!
```

This contradicts the `control-ingress-ports` docstring ("must always be able to close an open frame", 1542–1546) and v11 §4.2. At default limits it needs both general and critical control caps exhausted while a tick is open. Let the latch use the recovery reserve or abort-and-rotate the open frame, and replace the pinned assertion.

### P3

- **Early reserve release:** with 1300 queued `[:candidate]` events, `dispatch!` returned `{:status :ok :outcome :ok :busy? true :steps 64}` with the composer entry still undispatched and `:settlement-reserves` already empty. The byte-pressure consequence is by inspection.
- **Correlation rebinding:** for a linked entry with correlation `[4 [3 0] :main 7]`, a `:dispatched` carrying `[4 [99 0] :main 7]` answered `:bound` and replaced it. The genuine outcome was then ignored and the foreign one settled. Require equality when the entry already has a correlation, and mirror it in `active-settlement-event?`.
- **Cap overshoot:** the unconditional branch admits the plan regardless of limits. `residency`/`limits` do not expose this exception.
- **Stream identity:** `advance-lease-epoch!` and `confirm-lease-recovery!` check only writer-id and device. An arbiter with the same writer-id but a different `:stream-identity` moved the lease to epoch 5 and rewrote the lease's `:stream-identity`; the original holder then got `:stale-epoch`. Every other lease transition enforces stream identity.

## What holds

- **Arbitration:**
  - Device work runs only between the reserve and settle phases, outside every atom.
  - Every append rechecks writer, stream, device, epoch, freeze and fence against both the device value and the lease.
  - There are no nested atom swaps.
  - Recovery is strictly newer-epoch, idempotent, and resumable from either side, with the arbiter confirmed last.
  - Cross-arbiter deduplication uses the lease's attempt high-water mark and resets per epoch.
- **Plain dispatch under pressure:** both settlement outputs are emitted at 0 bytes of headroom.
- **Transport discipline:**
  - The three §4.2 channel classes are wired as specified and validated at boot.
  - Tails are signalled and drained before close.
  - Rotation happens only at a frame boundary with a checkpoint, and sequence numbers restart with `:seen-seq`.
- **Release high-water:** preserved across coalescing, pumping, rotation and recovery.
- **Portability:**
  - All reader conditionals put `:cljd`/`:jolt` before `:clj`, and host calls sit only in `:clj` arms.
  - The core functions used exist in the project's cljs.core jar and in ClojureDart's core.
- **Tests:** `composer_test.cljc` loses no assertions; the diff is reformatting plus additions.

## Notes

- The Flow scheduler gives lifecycle ports no reserved headroom; the reserved events from design §7 exist only in the unused `composer/turn`.
- A Flow-diagnosed device-fact eviction fences the arbiter at once but the composer stage only on the next fact or dispatch.
- v11 §4.2's `:single-writer?` IR validation is not in `flow.cljc`; one-writer is enforced by the arbiter and lease cell.
- The soak is happy-path only: no byte pressure, control saturation or recovery.

VERDICT: REJECT
