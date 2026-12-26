Completed-GMT: 2026-12-26 00:26:55 GMT
Completed-Local: 2026-12-26 07:26:55 Asia/Ho_Chi_Minh

# Engineer R2 Fixes — P4-R3 Remote Session Fencing

**Status: DONE.** All 4 P1 + 3 P2 findings from the architect review
(`1798240100-architect-review-p4-r3-remote.codex.findings.md`) are fixed and covered by
regression tests. One further defect found while verifying is fixed too (item 7). Uncommitted
in `/Users/sto/workspace/datomworld-p4-r3-remote`, branch `feat/p4-r3-remote-fencing`, HEAD
still `cc1771b37`. Nothing committed, merged or pushed. `native/jolt-wgpu/` untouched; no
tracked file modified.

## Starting state (please read)

The tree I was dispatched to did not match the tree Codex reviewed. Codex reviewed a
1092-line `remote.cljc` and edited nothing (completed 05:58:37). `remote.cljc` was then
modified at 06:03:08 by a writer that is not recorded in this worktree's session logs; the
test file was not touched. I kept that state and verified it instead of trusting it:

- Already present and sound: the device-side capability check, the tagged physical-ID
  vector, `resolve-submit-policy` (declarative), `:lost`/`:ready` facts on `reconnect!`.
- Still live when replayed: P1 handshake replay, P1 same-epoch renegotiation clearing
  quarantine, P1 replayed epoch-1 `:acceptance-unknown` quarantining epoch 2, P2 `:lost`
  ignored, P2 facts gap skipped silently, and the client still forwarding commands that
  violate the contract.
- Not in the review: a tagged physical-ID vector with its tail cut off was accepted as a
  logical ID and a resource was minted from it; a malformed nested submit-policy was
  accepted at composition.

The parallel `1798240100-stream-engineer-review-p4-r3-remote.glm-5.4.findings.md` holds
only an API 429 error; that review did not run.

Pre-round copies: `target/p4-r3-r2/remote.before.cljc`, `remote_test.before.cljc`.

## Changed files

- `src/cljc/dao/nao/wgpu/remote.cljc` — 1350 to 1855 lines.
- `test/dao/nao/wgpu/remote_test.cljc` — 397 to 1111 lines; 5 to 17 deftests.
  `setup-pair` gained a `:facts-capacity` option; small helpers added.

## Fixes for the review's findings

1. **P1 — Handshake replay** (`request-negotiation!`, `consume-handshake-reply`,
   `poll-negotiation!`, `rebind-channel!`, `apply-handshake-reply`). A handshake is one
   pending record with id `[instance-id n]`. The cursor advances past every reply, but only
   the reply whose handshake-id equals the pending one changes session state; a correlated
   reply naming an epoch below the highest device epoch already observed is discarded. A
   rebind drops the pending handshake. Quarantine recorded for an epoch is retired only when
   a handshake negotiates a strictly newer epoch.
   Tests: `handshake-replies-correlate-with-the-pending-handshake`,
   `another-clients-historical-reply-is-never-consumed`,
   `a-delayed-reply-naming-a-superseded-epoch-is-discarded`.

2. **P1 — Uncertainty scoped to device epochs** (`mark-request-uncertain`,
   `recover-uncertainty`, `quarantined?`, `consume-fact`, `handle-control-message!`).
   `:uncertain-epoch?` is derived from epoch-keyed records against the negotiated epoch
   instead of being a flag any `:negotiated` reply clears. An `:acceptance-unknown` fact is
   recorded under the epoch it carries. The handshake reply states the device's own
   `:dao.nao.wgpu.remote/quarantined-epochs`, which the client adopts.
   Tests: `same-epoch-renegotiation-preserves-quarantine`,
   `stale-epoch-uncertainty-never-quarantines-a-newer-epoch` (replayed and delayed forms,
   plus a fresh epoch-2 uncertainty quarantining epoch 2).

3. **P1 — Negotiated capabilities enforced** (`capability-violations`, `submit!`). The
   device-side check from the unattributed pass was kept and extended: buffer `:patch` now
   checks offset plus data bytes, and buffer uploads and buffer copies are checked. `submit!`
   validates against the client's negotiated contract and refuses `:capability-refused`
   before transmission.
   Tests: `negotiated-capabilities-are-enforced-before-execution`,
   `capability-violations-cover-every-command-kind` (limits, slots, features, leases, bind
   groups, residency, on both sides).

4. **P1 — Physical identifiers** (`physical-id-vector?`, `explicit-handle-violations`,
   `mint-handle`, `reconnect!`). Any vector led by the reserved tag is refused, so a
   truncated one no longer passes. A map carrying any handle-only key is refused, so a
   stripped handle record is typed `:cross-epoch-handle`. Every physical ID minted in an
   epoch is retained after the epoch advances, released resources included, and reported as
   `:prior-physical-id`.
   Test: `physical-identifiers-are-never-logical-ids`.

5. **P2 — Declarative submit-policy** (`policy-data?`, `declarative-submit-policy?`,
   `check-submit-policy!`). `open-device` and `reconnect!` refuse a policy that is not an
   options map with `:default`, `:by-op` and `:by-request` option maps, or that holds any
   callable value.
   Test: `submit-policy-is-declarative-evidence-data`.

6. **P2 — `:lost` invalidation and facts gaps** (`consume-fact`, `consume-facts-gap`,
   `lose-negotiation`). A session-scoped `:lost` (no request) for the negotiated or a later
   epoch, or a `:ready` for a newer epoch, moves the client to status `:lost`; compile and
   submit then refuse `:not-negotiated` with the loss as detail. A `:lost` carrying a
   request (the boundary's atlas validation loss) does not. A facts gap quarantines the
   negotiated epoch with `:facts-gap` and is recorded in `:facts-gaps` with both cursors.
   Tests: `lost-and-newer-ready-facts-void-the-negotiation`,
   `facts-gaps-freeze-the-epoch-for-reconciliation`.

## 7. Additional fix, outside the review's list

**Malformed commands raised instead of answering a typed outcome.** This was there before
this round and is in the same file; I found it while checking a claim in my own draft
report. `pass-references` (run on the device before the capability check) called `reduce`,
`vals` and `keep` on whatever a `:pass` command carried under `:steps`, a step's `:ops`,
`:colors`, `:vertices` and `:uploads`, so one malformed `:pass` from a peer threw
`IllegalArgumentException` out of the device's `append!` and broke the mirror step. `submit!`
threw the same way on a non-map command. Both are now total: `pass-references` reads only the
maps inside those fields, and `submit!` forwards a non-map command verbatim. Results for
well-formed commands are unchanged. The device now answers `:dao.stream/invalid-value`.
Test: `malformed-commands-are-answered-with-a-typed-outcome`. Please confirm this is wanted.

## Verification (final tree, foreground, from the worktree)

1. `mise exec -- cljstyle check src/cljc/dao/nao/wgpu/remote.cljc test/dao/nao/wgpu/remote_test.cljc` — exit 0, no output.
2. `clj -M:kondo --lint src/cljc/dao/nao/wgpu/remote.cljc test/dao/nao/wgpu/remote_test.cljc` — errors: 0, warnings: 0.
3. `git diff --check` — exit 0. This is vacuous here because both files are untracked, so I
   also ran `git diff --no-index --check /dev/null <file>` on each: clean.
4. `clj -M:test -n dao.nao.wgpu.remote-test -n dao.nao.wgpu.dependency-test` —
   `Ran 18 tests containing 509 assertions. 0 failures, 0 errors.` (before: 6 tests, 201).

**Mutation check.** With the pre-round `remote.cljc` swapped back in and the final tests:
`Ran 18 tests containing 507 assertions. 119 failures, 1 errors.` Every one of the 12 new
deftests fails there; the one error is the old `IllegalArgumentException` escaping the
device's mirror loop. The 5 original deftests and the dependency test still pass on that
source. The fixed source was then restored and confirmed byte-identical. Log:
`target/p4-r3-r2/mutation-before-fix.log`.

## Decisions for the Architect to confirm

- **`admit-compile!` refusal order.** It now reports `:not-negotiated` before
  `:uncertain-submission-no-retry`, matching `submit!`. This differs from before only for a
  session that is both unnegotiated and quarantined.
- **Wire shapes inside this namespace.** The handshake id changed from an integer to
  `[instance-id n]` (a second client's handshake 1 must not match the first client's
  retained reply). The reply gained `:dao.nao.wgpu.remote/quarantined-epochs`. No other
  namespace requires `dao.nao.wgpu.remote`.
- **Facts gap means quarantine, not `:lost`.** Reading dao.postgraphics.v11 §4.2 and
  dao.postgraphics.wgpu §3.5 ("a lost fact freezes submissions, isolates the epoch"), the
  session stays negotiated and submissions freeze until a strictly newer epoch is
  negotiated.
- **Physical identifiers are never operands**, in their own epoch as well as a later one.
- **Not enforced by this layer:** `:max-in-flight` (the boundary's own back-pressure owns
  it) and `:max-resources` on the client (residency is the device's to count).

## Not verified, and open points

- **Only the JVM lane was run.** CLJS, CLJD and Jolt were not. New code uses only core
  functions I found in the generated ClojureDart core and patterns already in the file;
  that is care taken, not a compile check.
- Any facts-ring overrun now quarantines the epoch, so a consumer that falls behind must
  reconnect; ring sizing is now load-bearing for availability.
- A rebind resets the facts cursor, so retained facts are delivered again (unchanged
  behaviour, and harmless for fencing now that every fact is scoped by epoch).
- A control-replies gap keeps the pending handshake and is recorded in `:reply-gaps`; the
  caller must request again.
- The client forwards malformed commands for the device to judge; it does not pre-validate
  command shape. That is intentional. The one change is item 7: a non-map command used to
  raise in `submit!` and is now forwarded like the rest.
- Scratch under `target/p4-r3-r2/` (gitignored): probes, logs, backups, and `parts/`, which
  are stale assembly inputs — the two source files are the truth. Safe to delete.
