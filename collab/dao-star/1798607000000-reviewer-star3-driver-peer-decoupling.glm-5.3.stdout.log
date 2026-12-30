[claude-code:unrecognized_model] {"model":"glm-5.3","query_source":"sdk"}
We're changing auto mode to no longer charge for classifier requests in Claude Code. However, this session isn't eligible because your requests go through open.bigmodel.cn, which isn't compatible with this update. Auto mode works for now, and its classifier requests are billed as before. These classifier requests will end by February 16, 2027. After that, in sessions like this one, actions that need a check ask you first or don't run. Auto mode will need a Claude model. Otherwise, use another permission mode. To fix it and access the new version of auto mode, ask your gateway to implement: https://code.claude.com/docs/en/auto-mode-classifier-billing
All review reading is complete. Here is the review, per the output format required by the review prompt.

---

# Review: `star3-driver` — Decouple `dao.star.driver` for Pluggable Multi-Peer Views

- **Completed-GMT** 2026-12-30 05:09:58 GMT
- **Completed-Local** 2026-12-30 12:09:58 +0700
- **Coding-Agent** glm (reviewer lane, glm-5.3; cross-family review of Codex gpt-6.2-sol author)
- **Session-ID** `e4a1b2c3-d4e5-4f6a-8b9c-0d1e2f3a4b5c`

## Scope read

`docs/design/dao.star.v3.md` (§2.1 publication barrier, §2.5, §3 negative contract, §5 star3-5), `docs/design/dao.star.md` (Mode 1 flow, sessions, liveness, stale subscribe), the engineer prompt and findings, the full `git diff src/cljc/dao/star/driver.cljc` (292+/143−) and current file, `test/dao/star/driver_peer_test.cljc`, plus supporting reads of `dao.star.ui`, `dao.star.lease`, `dao.stream.ringbuffer`, `dao.star.standalone`, and the existing `driver_test`/`r2_test`/`r4_test` usage of the driver value.

## Verification status

| Item | Status |
|---|---|
| Requested JVM suites (29 tests / 589 assertions / 0 / 0) | Engineer-reported; suite arithmetic checks out (20 driver + 4 standalone + 5 peer deftests = 29). Not re-run: this is a read-only review; gates are the dispatcher's. |
| Jolt peer suite (5 / 49 / 0 / 0) | Engineer-reported, from a temporary project (`.jolt` cache untouched — verified by `git status`). |
| CLJS / CLJD lanes | Not exercised by the engineer (only JVM was mandatory, Jolt optional). Statically consistent (see checklist 3). |
| `git diff --check` | I ran it: exit 0. |
| File ownership | Verified: only `src/cljc/dao/star/driver.cljc` modified and `test/dao/star/driver_peer_test.cljc` created; collab files are dispatch artifacts. |
| Cart claim | `dao.star.cart-test` is indeed absent from this checkout; the "280 failures reproduce on the original driver" cart-demo claim is unverifiable here and does not gate this review. |

## Checklist audit

**1. Backward compatibility — confirmed by static audit.** Public API preserved (`make-driver`, `session-medium`, `sessions`, `latest`, `subscriptions`, `lineage-agent`, `retire!`, step fns, Mode 2 fns). The atom→`state-medium` swap (`driver.cljc:63-80`) keeps `@drv` working via the `IDeref` arm — `driver_test.clj:425-428` and `r2_test.clj:104-139` deref reach-ins keep their semantics; `r4_test.clj:64,76` reach `[:subs x]` with bare exchange keys, which legacy routes still produce (`subscription-key`, `:236-238`). Legacy inputs still decode via `signals/decode` (`consume!` `:470-472`), legacy stale/subscribe/halt replies still call `:project-fn` on the predecessor/current occurrence, `flush-begin!` still emits `begin-fn`. `standalone.cljc` and the router are untouched and compatible; the standalone loop (`standalone.cljc:111-122`) confirms the single-owner serialization the `state-medium` docstring relies on. Validation of a legacy-shaped config is unchanged. Two corner deltas are noted as NIT 8 and NIT 9.

**2. Multi-peer fan-out & invariants — hold.** Append-before-publish: the fact append and `:latest` update precede every emission, and all peer output (input reply `:445-452`, stream-peer fan-out `:456-458`, `patch!` `:459`) sits inside the `ok` branch; a failed append keeps `:unpublished` staged for retry with the same successor id (`blocked-fact-publishes-to-neither-peer` covers exactly this, including zero output to both peers). Lease custody: `publish!` requires `holding?`, rechecks after `observe-subscriptions!` fail-closed, and the stream fan-out is additionally gated `(when (lease/holding? agent))`; per-peer HTTP one-shots get their own reply exchange agent, and each subscription agent is built against the peer's own `:egress`/`:exchange-lease` (`exchange-config`, `subscribe!` `:497-509`) — `lease-loss-gates-both-peers` covers both tick-past-bound and `:lapsed`. Subscribe/stale re-project `:latest` only; no `await/resume` on those paths — `reconnect-and-stale-replay-the-latest-occurrence` verifies identical replay payloads and no extra consumption. Lockstep/one-shot: the single ordered ingress plus the `current-input?` token check consumes exactly one request per occurrence and answers the loser with a re-projection; the one admitted snapshot feeds both peers from the same occurrence id (`one-parked-session-projects-both-peers` asserts the shared occurrence across the GPU fragment, the SSE chunk, and the consumption fact). Edge cases: duplicate `:peer/id` refused at config (`:123`), empty `:peers` is the pure legacy path (`zero-or-one-stream-peer`), malformed descriptors refused (`:119-122`), peer egress backpressure is isolated per peer (append outcomes are per-peer and non-`ok` stops nothing else), and a `[peer-id exchange]` subscription key keeps two HTTP peers' same-named exchanges from colliding.

**3. Purity & portability — compliant.** No new `atom`/`volatile!`/`array-map` in the driver; the driver's own state moved onto an explicit capacity-1 `dao.stream` ring (evict-oldest verified in `ringbuffer.cljc:49-60`), which is strictly more aligned with "no hidden state" than the atom it replaces. Remaining `swap!`/`@` touch only `dao.star.lease` agents (pre-existing substrate, unchanged by this diff). The file's single reader conditional (`:77-80`) is ordered `:cljd`, `:jolt`, `:cljs`, `:clj` with an arm for every host, per the CLJC rule. Only the two owned files changed.

## Findings

Zero `BLOCKER`, zero `MAJOR`. The `MINOR`/`NIT` items below are optional hardening; none violates this slice's requirements or regresses existing callers.

**MINOR-1 — Mode 2 `admit-successor!` publishes nothing to peers.** `src/cljc/dao/star/driver.cljc:745-747` calls `(patch! driver s nil)` and has no stream-peer fan-out, so with `:peers` configured, a returning successor updates `:latest` but attached peer views get no projection (web SSE subscriptions go stale until the next input; stream peers get no value for the admitted successor). The legacy path is preserved exactly (peer nil still reaches `:project-fn`). No composition combines peers + Mode 2 yet — `dao.star.v3.md` §5 star3-5 ("both observers remaining attached") is the slice that will need it — but the public API accepts the combination silently. *Fix:* after the `:latest` update, compute `(semantic-snapshot config s new-latest)` and pass it to `patch!`, adding the same fan-out loop as `publish!` — or refuse peers-configured drivers in the Mode 2 entry points until star3-5 lands.

**MINOR-2 — Halt publishes no final projection to peers.** `driver.cljc:440` computes the snapshot only `(when-not halted?)`; the peer HTTP input reply on halt is an empty event stream (`:449-451`, head+end) while the legacy reply still carries the predecessor projection through `:project-fn`; stream peers receive no final value (consistent with old behavior where subscriptions also got nothing on halt, but the legacy *input reply* did project). *Fix:* project `current` (predecessor occurrence + final model) through `semantic-snapshot` for the peer reply/fan-out on halt, matching the legacy answer.

**MINOR-3 — Snapshot admission refusals are silent.** `driver.cljc:201-208` discards `ui/snapshot`'s `:status`/`:diagnostics` and yields nil on refusal or a non-map model; every consumer then emits nothing: `publish!` has already appended the fact and advanced `:latest`, so the occurrence advances with zero UI on any peer; `flush-subscriptions!` (`:524`) keeps subs staged forever with renewals continuing; stale replays (`answer!` `:227`) drop silently. Fail-closed is correct; fail-silent is not — a composition whose `snapshot-fn`/model fails admission has no signal. *Fix:* surface the refusal the way this file already surfaces other refusals — stage `{:snapshot-refusal diagnostics}` on the session, or `throw (ex-info ... {:refused :snapshot :diagnostics ...})` — rather than discarding the verdict.

**MINOR-4 — No publication-order check between successive snapshots.** `driver.cljc:207` uses the one-arg `ui/snapshot` arity; the two-arg arity (`src/cljc/dao/star/ui.cljc:113-144`) exists precisely so the caller supplies the previous admitted snapshot (strictly older tx, distinct occurrence). The driver retains only `{:occurrence :model}`, so a `snapshot-fn` emitting equal/decreasing `:dao.gui/tx` is admitted and fanned out to every peer out of order. *Fix:* retain the last admitted snapshot in `:latest` and call `(ui/snapshot previous value)`.

**MINOR-5 — A throwing peer `:project-fn` aborts the remaining fan-out.** `publish!` `:456-458` and `answer!` `:227-228` call peer projectors unguarded inside the `doseq`/reply path; a defect in peer A throws after the fact append and after `:unpublished` was cleared, so peer B and `patch!` never run and never retry — the one-shot occurrence is already consumed. Backpressure is isolated (per-peer append outcomes are ignored), but errors are not; this is the one cross-peer corruption vector the checklist probes that is not contained. *Fix:* isolate per-peer projection (try/catch recording a per-peer refusal), or document the totality requirement on peer `:project-fn`s.

**MINOR-6 — `normalize-request` throws on non-map messages (CLJ/Jolt).** `driver.cljc:563` `(contains? m :dao.star/input)` throws `IllegalArgumentException` for string/number/keyword messages on CLJ and Jolt, crashing the whole `driver-step!` pass; CLJS `contains?` on a string returns false — a cross-host divergence, and the old `(:kind m)` dispatch was total. Reachable only via a composition routing a non-map into a session medium. *Fix:* guard with `(and (map? m) ...)` at `:563`.

**MINOR-7 — `make-driver` silently accepts a projection-less config.** `:project-fn` and `:begin-fn` are now optional with no requirement that `:peers` be non-empty (`:114-124`): a config with neither peers nor `project-fn` is accepted and every reply, patch, and begin page becomes a silent no-op (exchanges lapse). The old driver refused loudly. Related scope note: the begin page remains legacy-only — there is no peer-routed begin path, so a dual-peer composition must still supply `:begin-fn`. *Fix:* require `(or (seq peers) (fn? project-fn))` and, for compositions serving HTTP begins, `:begin-fn` — or document the headless mode.

**NIT-8 — Corner delta in `publish!` ordering.** `:443` now observes subscriptions before answering the input exchange (old order answered first). A subscription-holder gap revealed by that observe marks the lineage agent `:gapped?`, and the recheck at `:447` then suppresses the legacy input reply the old driver always sent. Fail-closed and convergent (client retry hits stale and is re-projected), but it is a legacy-visible corner change worth a docstring line in `publish!`.

**NIT-9 — `:event`-less pending input in the Mode 2 machine branch.** A direct (unrouted) canonical invocation held in `:pending-inputs` has no `:event`; `admit-successor!`'s machine branch (`:750`) would append `nil` to `:vm-in`. Reachable only with direct invocations plus machine-mode admission. *Fix:* append `(:input pending)` in that branch, mirroring `consume!`.

**NIT-10 — New file untested on CLJS/CLJD.** Within spec for this slice (JVM mandatory, Jolt optional and done), recorded so the next slice's cross-runtime replay (`star3-2f`-style) picks it up; the single reader conditional and the `reify`/protocol shape are statically consistent with the repo's CLJD conventions.

Positive notes worth recording: the `state-medium` (atom → explicit stream) is an invariant *improvement*, matching the "no hidden state" design line; `answer!`/`publish!` now guard nil exchanges the old code leaked as nil-exchange effects; peer-specific exchange-lease media per `:transport :http` peer are correctly wired through `exchange-config`; and the test file genuinely exercises the required cross-peer invariants (append-before-publish, both lease-loss modes, reconnect/stale without VM re-step, dual-peer lockstep with one-shot consumption) rather than sampling them.

## Verdict

**CONFIRM: CLEAN**
