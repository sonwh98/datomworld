Created-GMT: 2026-12-04 07:13:55 GMT
Created-Local: 2026-12-04 14:13:55 +07
Coding-Agent: interactive
Session-ID: not-applicable (interactive seat)
# Task: dao.star Mode 2 implementation — handoff brief for the incoming orchestrator
Role: Lead Engineering Orchestrator
Implementers:
- Model: unassigned | Assigned: 2026-12-04 14:13:55 +07 | Status: pending | Rationale: this brief precedes staffing; every claim below is the outgoing seat's belief as of its date — re-derive from git, the specs, and the log before acting on any of it

> **ADDENDUM 2 (2026-12-04 14:35 +07) — GATE 1 RESOLVED.** The owner ruled
> "yes formally accept" today; executed as commit `7bddccd3` on master
> (pushed): `yin.vm.universal-continuation-format.md` now reads **"Status:
> Accepted (version 1), 2026-12-04, by owner ruling (r9)"**, and
> `yin.vm.ucf-revisions.md` §10 records the ruling plus the per-row 7.11.1
> closure evidence table (the acceptance-review artifact). Verified by this
> seat directly (header re-read; ancestor check; origin/master tip). The
> UCF seat's reply note is
> `collab/dao-star/1796369373203-ucf-accepted-v1-r9-resolves-q2-q3.md`.
> **Mode 2's custody work now waits on nothing from the UCF side.** Two
> items are explicitly composition duties, not format blockers (S7.11's own
> framing): the module fetch loop (14.2.3 step 2) and enrolled-consumer
> admission policy (`dao.space.transactor.md`) — they belong to Mode 2's
> slice design. Remaining Mode 2 gates: the carrier ruling's owner
> confirmation (unchanged), the `dao.jing.content` spec (softened —
> `dao.jing.md` has content-store primitives), and the browser glue. The
> successor's first UCF action is now: none — build. Coordination notes
> unchanged: `ucf/rows/` is semantic-track property; custody-over-star is a
> new scoped slice with its own architect round and must not reopen the
> accepted design.

You are taking over the dao.star Mode 2 track: making `yin.vm` continuations
run in the browser under exclusive custody, per `docs/design/dao.star.md`'s
Mode 2 sections. This brief gives you the state of the world, the gates, the
assets, the sequencing, and the operational lessons. The Mode 1 trail (14
rounds, review cycle, merge, G3) is filed under `collab/dao-star/` — read it
for depth, not for status.

## State of the world (2026-12-04)

- **Mode 1 is done and proven end to end**: merged at `b678374b`, G3 green on
  shiva, architect SIGNED OFF (2026-10-26). Beyond the library layer, two
  application tracks landed since: the **cart demo** (deployed on shiva,
  browser-verified, polyglot tutorial blog post) and the **standalone track**
  (`docs/design/dao.star-standalone.md` + `dao.stream.http.server.md`: portable
  HTTP/1.1 wire, multi-worker profile Proposed, jolt single-binary packaging;
  implemented `6dade147`, `848b7fd5`).
- **Mode 2 has not been started.** Its spec sections are unchanged since
  2026-10-07. The demo/standalone work is all Mode 1.
- **One open item to verify first**: an architect second-opinion review of
  `dao.star-standalone.md` was briefed for codex `gpt-6.2-astra` on 2026-12-02
  (`collab/dao-star/1796229915623-architect-dao-star-standalone-review.prompt.md`)
  — prompt only, no findings or stdout on disk. Either a codex thread is
  running somewhere (check for tmux sessions and codex threads), or it was
  never dispatched, or it died. This is exactly the failure mode the Mode 1
  seat hit (announced-but-never-dispatched round); verify before assuming.

## The gates, in dependency order (verified 2026-12-04)

1. **UCF version 1** — the hard gate. `yin.vm.universal-continuation-format.md`
   still carries the Proposed/Deferred warning with S7.11 acceptance blockers
   (r8 amendments landed; v1 acceptance has not). Owner ruling 2026-10-07:
   Mode 2 waits on fenced custody, `dao.space` transactor as arbitration
   authority. v0 is fork-only and cannot offer exclusivity.
   **Never implement Mode 2 export/handoff code against v0** — that is not a
   style preference, it is the owner ruling.
2. **Carrier ruling confirmation** — `dao.star.md` §Handoff carrier is marked
   "Architect ruling, not yet confirmed by the owner (2026-10-07)":
   notice-by-SSE, body-by-content-address over the browser's WebSocket
   channel, gated per-lineage. The reasoning is solid and the rejected
   alternatives are recorded. Route this to the owner for a one-line
   confirmation; do not decide it yourself.
3. **`dao.jing.content` spec** — the gated content pair the body fetch
   depends on. Deferred list says plainly: "a plan section, not a spec." A
   real spec slice is needed before the fetch path can be built or tested.
4. **Browser-side glue** — the handoff-notice adapter (deposits the notice on
   a browser-local stream the browser `yin.vm` reads) and local projection
   (browser `yin.vm` appends Datastar-format effects to a browser-local
   egress read by a browser-side adapter — a Deferred item in
   `dao.star.md`). Designable and buildable now; meaningful to test only
   once 1-3 land.

## Assets you can build on

- **CLJS `yin.vm`**: the `.cljc` engine passes 1341 tests on the Node CLJS
  lane; `src/cljs/yin/demo` and the shadow `:demo`/`:local` browser builds
  already run yin.vm code in a browser page. The interpreter half of Mode 2
  exists.
- **Transport**: `src/cljs/dao/stream/ws/browser.cljs` (WebSocket client),
  `src/cljs/dao/stream/waitset/driver.cljs` (stepping shape).
- **Lease machinery**: `dao.lease.cljc` judge/holder, and the Mode 1 layer's
  `dao.star.lease` wrappers (subscription caps, tenure-gated projection) —
  the composition reference for how holder discipline is done; its r1-r5
  review cycle is the cautionary tale (12 findings → SIGNED OFF; most
  findings were holder-discipline races).
- **Custody subjects**: `dao.star.md` names Mode 2's subject
  `{:yin.k/occurrence O}` on the arbitration medium, distinct from Mode 1's
  lineage subject. The arbitration-medium plumbing is UCF §7.7 territory.
- **Remote reflections**: `dao.stream.remote.md` (+ implementation plan §1
  content coordinates) for the `attach!` path; descriptors carry no
  authorization, entries are gated and leased.
- **A real Mode 1 app to hang Mode 2 off**: the cart demo is deployed and
  browser-verified — the natural host for the first handoff demo slice.

## Recommended sequencing

- **Slice 0 (no gates)**: browser-local projection + the local egress
  adapter, tested with a browser `yin.vm` park/resume demo — this is the
  Deferred "Local projection" item and it needs no UCF. It de-risks the
  browser runtime before custody work begins.
- **Slice 1 (owner actions, parallel)**: carrier confirmation; commission
  the `dao.jing.content` spec; ask the owner whether closing UCF S7.11 is
  commissioned to this track or another (it is a VM-track-sized effort).
- **Slice 2 (blocked on UCF v1)**: export/offer/notice on the server,
  custody proposal/grant in the browser, resume-in-browser, `attach!`
  reflection, migration back (allow-listed peers per the 2026-10-07 ruling
  until effect handlers honor delegated sets). Architect scoping first —
  same pattern as Mode 1: fable scoped, opus implemented, codex reviewed.
- Follow the Mode 1 review pattern: adversarial reviewer from a different
  family, architect re-rules anything its own rulings conflict with, honest
  limits go into the specs as they are discovered.

## Continuity and routing

- **Architect context**: fable session `C34FEBEA-30A9-4DC6-97C8-75FF6B67F0AD`
  (plain `claude` CLI) holds the full dao.star architecture history — six
  weeks stale, verify alive with a cheap prompt before trusting.
- **Reviewer context**: codex thread `01a16da3-9a45-7833-9880-09aef39b6a12`
  (`gpt-6.1-sol`) reviewed Mode 1 to SIGNED OFF — resume it only with
  `-m gpt-6.1-sol` passed explicitly (the documented silent-model-switch
  quirk).
- **Implementer context**: opus session `59B70221-8A9E-4D0F-91EF-0A9609418224`
  wrote Mode 1 + all fix rounds.
- **Routing status**: the entries in `docs/agents/routing-status.md` are from
  2026-10-24 — six weeks stale. Re-verify every destination (cheap sanity
  prompt) before committing a real task, and add a fresh entry when the owner
  relays status. Last known: fable via plain `claude`; codex review-only;
  `claude-cloud`/claude-api wrapper exhausted (re-check).
- The commit-authority rule (2026-10-26): architect sign-off on completed,
  review-reconciled work authorizes commit and merge — the Mode 1 sign-off
  (`collab/dao-star/1793022579714-*`) is the worked example.

## Operational lessons from the Mode 1 track (each one cost real time)

1. **Never report a dispatch you did not verify**: check the log file exists
   and the process is alive before saying "in flight." The Mode 1 seat once
   announced a round that was never dispatched; the owner caught it.
2. **Concurrent-claim code**: derive ownership from committed transitions
   (`swap-vals!`), never from flags set inside a retryable `swap!` — both
   HIGH races in the Mode 1 review were this pattern.
3. **Holder/lease discipline is where findings concentrate**: grants before
   action, fail-closed on invalid readings, gaps propagate to everything the
   holder reads, cursor advancement only when a usable reading exists.
   Budget review rounds for it.
4. **The pre-commit formatter hook reformats staged files**: rerun affected
   checks on the committed tree, and read the post-commit `--stat` against
   intent (the step-10 rule exists because a hook once swept an untracked
   file into another seat's commit).
5. **Lane collisions**: check for other seats' running lanes (`ps aux |
   grep clojure/flutter`) before heavy tests; one Dart lane per host; use
   shiva/jupiter clones per `build-n-test.md` when the laptop is busy.
6. **Journal timestamps**: read the clock; never estimate (a correction
   entry was needed in the Mode 1 log for exactly this).
7. **collab/ layout changed** (2026-10-28, `4c8d87eb`): artifacts live in
   subsystem subdirectories (`collab/dao-star/`), and the root is
   version-controlled — in-flight artifacts untracked, completed rounds
   committed.

## First actions

1. Verify the standalone-review dispatch state (tmux/codex threads); recover
   or re-dispatch it — it gates the standalone track, not Mode 2, but an
   orphaned brief is a loose end you now own.
2. Take the two owner decisions to the user: carrier confirmation, and
   whether UCF S7.11 closure is commissioned and to which seat.
3. Scope Slice 0 with the architect (resumed fable session), then dispatch
   per the routing table.
4. Re-read `dao.star.md` Mode 2 sections and the UCF amendments yourself —
   this brief compresses them; it does not replace them.
