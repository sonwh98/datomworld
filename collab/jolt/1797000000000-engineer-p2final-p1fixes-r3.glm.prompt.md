Created-GMT: 2026-11-29 (dispatched by the Gambit orchestrator seat, glm)
Coding-Agent: glm-5.3-flash (zcode subagent, round 3)
Session-ID: pending (subagent id)

# Task: round 3 — close the remaining lock-lifecycle P1s and the indexed-datom crash leg on gambit-ffi-p2-final

Worktree `/Users/sto/workspace/jolt-ffi-p2final`, branch `gambit-ffi-p2-final`.
Your round-2 commit `a825dcb6` sits on `060d0d43`. Amend NOTHING; commit round
3 as ONE new commit on top of `a825dcb6` (plain imperative subject, no AI
attribution). Do not push.

Read, in order:
1. `/Users/sto/workspace/datomworld/collab/jolt/1796500000000-engineer-p2final-p1fixes.glm.findings.md` (your round-2 findings)
2. `/Users/sto/workspace/datomworld/collab/jolt/1796800000000-reviewer-p2final-p1fixes.gpt-6.2-sol-r2.findings.md` (round-2 review; the spec below is its findings, probe-backed)

## Fixes, in order

### R3-P1a. Public handle must stay retryable after failed submissions
`host/gambit/yin/dao/posix/file.jolt:49-62` sets `:closed` true via
`compare-and-set!` BEFORE `unlock-file` runs; two failed submissions leave a
handle that reports `:held` but can never retry. Give the handle an explicit
`:closing` (in-progress reservation) state distinct from `:closed`; on
submission failure restore the retryable (open) state; only a successful
unlock transitions to `:closed`. Also give the shared release path
(`dao/space/store/fs.cljc:222-226,257-272`) a retry path for disposal
instead of swallowing the host exception into a completed state.

### R3-P1b. Retry must be restricted to pre-start failure
`host/gambit/yin/file.ss:121-140` catches BOTH the await's
allocation/pthread-start raise AND its own error on a negative close result,
so an injected `-9` close result produced a second submission after the
worker had already run — a descriptor-number-reuse hazard. Distinguish the
two outcomes (the bridge already returns errno negatives vs raising on
pre-start failure): retry ONLY the distinguishable pre-start failure; a
negative worker result (worker ran) must NOT be retried — surface it as a
hard error; process table cleanup outside the retry catcher.

### R3-P1c. Acquisition unwind must use submission-aware disposal
`file.ss:95-110` invokes disposal once, suppresses its exception, and
rethrows: reviewer probe `unwind-calls 1 tracked 0` then `rival refused
after acquisition unwind; rival acquired after owner exited`. Make unwind
use the same submission-aware disposal as P1a/P1b (retry pre-start failure,
do not double-submit post-worker outcomes), and preserve recoverable
ownership (table entries) until disposal is known to have happened or is
known impossible; a successful cleanup must leave consistent bookkeeping
(all-or-nothing table updates).

### R3-P1d. Crash gate must query the recovered code index
The crash legs only round-trip a blob through `jing/materialize!`/`jing/get`
— the recovered code index is never exercised. Before SIGKILL, evaluate a
distinct definition (or publish so the code index commits it, HEAD advances);
after restart, require HEAD changed AND query that definition through the
installed index/repl so an unindexed or stale-HEAD witness cannot pass. The
reviewer suggests adapting the `dao.space.query/q` history query from
`test/yin/repl/dht_process_test.clj:282-285` — use whatever the fixture can
express, but the recovered CODE INDEX must be the thing answering.

### R3-P2 + R3-P3 (cheap)
- P2-2 residual: absent-before (creation) path bypasses the
  stat-before/after identity comparison — record identity for the created
  file the same way (stat after create, refuse if it does not match the
  open's recorded creation), and correct the doc wording that overstates
  descriptor binding.
- P3: `yin-dht-durable.py:109-115` and `yin-durable.jolt:152-156` conflate
  the 600 s gate poll with the repair backoff cap (it is not a repair
  lifetime, `dao/space/dht.cljc:961-982`); distinguish them in the comments.
  Fixture `yin-durable.jolt:159-164` hides announcement errors unless debug
  is on — surface them (fail loudly, not a generic missing-peer timeout).

## Environment and verification (same as round 2)

    export JOLT_CHEZ=/Users/sto/.local/share/mise/installs/chezscheme/10.4.1/bin/scheme
    export GAMBIT_PREFIX=/Users/sto/.local/share/mise/installs/gambit/4.9.8

Write a standalone probe per R3-P1a/b/c modeled on the reviewer's
(`build/review-r2.vHgONq/probe.scm` in the worktree's build dir may still
exist; otherwise recreate: injected pre-start failure, injected negative
close result, injected second-stat + cleanup-failure, rival fcntl probe) and
show the new behavior. Then:
1. `gambitseedcheck gambitgencheck` (PASS or re-mint if you touch globbed files)
2. `GAMBIT_DHT_TIMEOUT_SECONDS=3600 gambitdht-durable` TWICE
3. `gambityinrepl` once (warm ok)
4. Do NOT rerun the redundant second cold capture — run the gates once each
   in sequence; if a gate hangs past its own bound, kill the PID and report.

## Deliverable

One commit on top of `a825dcb6`. Findings to
`/Users/sto/workspace/datomworld/collab/jolt/1797000000000-engineer-p2final-p1fixes-r3.glm.findings.md`:
per-finding what changed, probe outputs verbatim, gate outcomes with run
dirs, not-run list. End `FIX-VERIFIED` only if gates 1-3 pass (durable
twice), else `FIX-PARTIAL`. Do not claim a label your output does not
support.
