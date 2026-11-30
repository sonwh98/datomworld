Created-GMT: 2026-11-29 (dispatched by the Gambit orchestrator seat, glm)
Coding-Agent: glm-5.3-flash (zcode subagent, round 3)
Session-ID: pending (subagent id)

# Engineer findings: round-3 lock-lifecycle P1s + indexed-datom crash leg

Worktree `/Users/sto/workspace/jolt-ffi-p2final`, branch `gambit-ffi-p2-final`,
one commit on top of `a825dcb6`. Review input:
`1796800000000-reviewer-p2final-p1fixes.gpt-6.2-sol-r2.findings.md`.
Worktree files changed: `host/gambit/yin/file.ss`,
`host/gambit/yin/dao/posix/file.jolt`, `test/gambit/yin-dht-durable.py`,
`test/gambit/fixtures/yin-durable.jolt`.

ONE CHANGE OUTSIDE THE WORKTREE (deliberate, reported here because the
deliverable commit cannot carry it): the shared release path lives in the
Datomworld repo, which the gates read live in source mode
(`Makefile` `DATOMWORLD_ROOT=../datomworld`,
`gambitdht-durable` runs `JOLT_GAMBIT_YIN_MODE=source`). So
`/Users/sto/workspace/datomworld/src/cljc/dao/space/store/fs.cljc`
(master checkout, uncommitted, `git diff` clean otherwise in `src/`) is
edited for R3-P1a's release-retry half. Everything else is in the commit.

## R3-P1a — public handle stays retryable after failed submissions

`host/gambit/yin/dao/posix/file.jolt` — the lock handle now carries an
explicit three-state lifecycle atom: `:open -> :closing -> :closed`.
`:closing` is an in-progress unlock RESERVATION, distinct from `:closed`.
`close!` CASes `:open -> :closing` before submitting, then:

- pre-start submission failure (worker never ran, fd still tracked):
  handle restored to `:open` — the caller can retry the disposal;
- post-worker outcome (negative close result; worker ran, fd consumed,
  Scheme tables already dropped it): handle goes to `:closed` and the
  error escapes — re-marking `:open` would invite a second close on a
  possibly-reused descriptor number;
- success: `:closed`.

The discriminator is the new Scheme proc `gambit-yin-lock-tracked`
(`file.ss`: 1 when the fd is still in `gambit-yin-held-lock-fds`, else 0)
— the same table the hold/alias refusals answer from, so "retryable" and
"held" can never disagree.

`src/cljc/dao/space/store/fs.cljc` (Datomworld master, uncommitted) — the
`:jolt` release closure no longer swallows the host exception
(`(try (posix-file/close! h) (catch Throwable _ nil))` -> plain close!)
and `lock!`'s release! wrapper now sets `released?` / drops the `held`
claim only AFTER `release!` returns normally. A throw leaves the release
pending, so a later `release!`/`unlock!` retries the disposal; the claim
also stays in `held` so this process cannot re-lock a directory it still
holds. Other platforms' release closures never throw, so their behavior
is unchanged; `unlock!` remains idempotent for the completed case.

## R3-P1b — retry restricted to pre-start failure

`host/gambit/yin/file.ss` gained `gambit-yin-file-submission-failure?`,
which matches the ONLY two errors the bridge raises when the worker never
started ("Gambit file worker submission failed" from the
`INT_MIN+errno` pre-start branch, "Gambit file worker allocation failed"
from the malloc failure). The old unlock catcher wrapped BOTH the await
and its own error on a negative close result; now the shared
`gambit-yin-submit-disposal` retries only a distinguishable pre-start
failure, and the table cleanup plus the negative-result hard error sit
OUTSIDE the retry catcher. A negative worker result is surfaced as
`Gambit unlock close failed for fd` and is never resubmitted — no
second submission can act on a reused descriptor number.

## R3-P1c — acquisition unwind is submission-aware, ownership preserved

The reviewer's probe (`unwind-calls 1 tracked 0` then `rival refused
after acquisition unwind`) came from the old unwind calling disposal once,
suppressing its exception, and rethrowing. Redesigned:

- Recording ownership can no longer strand the lock: a failed identity
  lookup falls back to the pre-open stat (`held`) and both table entries
  are registered together by `gambit-yin-register-lock` (all-or-nothing:
  `table-set!` cannot throw between them). The reviewer's injected
  second-stat failure therefore no longer reaches disposal at all — the
  kernel lock stays live, tracked, and rival-refused until a real unlock.
- When nothing can name the lock (identity lookup throws AND `held` is
  `#f`, e.g. absent-before creation with a failing post-open stat), the
  body raises `Gambit lock identity is unrecordable` and
  `gambit-yin-unwind-lock` disposes through the SAME submission-aware
  `gambit-yin-submit-disposal` as P1a/P1b: pre-start failure retried
  once, post-worker outcome never resubmitted (surfaced as a hard
  error); a successful disposal leaves zero entries. On a persistent
  pre-start failure unwind also re-registers recoverable ownership when
  an identity is known (defense in depth; unreachable today because the
  body only unwinds when no identity exists, but the invariant is stated
  in the code).

## R3-P1d — crash gate exercises the recovered code index

`test/gambit/yin-dht-durable.py` kill leg, per store kind:

- before the SIGKILL, the kill writer evaluates a distinct definition
  (`(def p2-<kind>-crash-def "crash-index-<kind>-<pid>")`), and the gate
  pumps the owner until the on-disk HEAD actually advances past
  `head_before_kill` — a definition that failed to publish fails the leg
  BEFORE the kill;
- after the kill, the gate requires `kill_head != head_before_kill`;
- the kill-restart survivor — running on the recovered store — must
  answer a `dao.space.query/q` history query for that exact value
  through the installed index:
  `(dao.space.query/q (quote [:find ?s :where [?e :yin/value "<tag>" ?t ?m] [?m :yin.repl/session ?s ?t1 ?m1]]) {:view :history})`
  — the reviewer-suggested pattern from
  `test/yin/repl/dht_process_test.clj:282-285`. The expected
  `#{["<session-uuid>"]}` reply can only come from the recovered CODE
  INDEX (the session token of the killed writer's defining round), so an
  unindexed witness or a stale HEAD cannot pass. The blob round-trip
  checks (`put-kill`/`get-kill`) are unchanged and still asserted.
- Pre-verified the query expression standalone in a `--index-store mem`
  session before the gate: the def's string literal round-trips as
  `yin> #{["5c0b9ea0-28b9-4c0d-9060-e9fd4d1c93ba"]}` (rc 0). The
  survivor's teardown no longer goes through the offset-counting
  `reply()` (the `require`/`q` outputs would shift the offset); it sends
  `(quit)` and matches `Bye` + exit 0 directly.

## R3-P2 — creation path records identity, doc wording corrected

`gambit-yin-open-log`: the absent-before (creation) path no longer
bypasses the identity comparison. Since there is no pre-open stat, the
same observation runs twice AFTER the create — device/inode must agree
across two consecutive post-open stats, otherwise the open is retried
(bounded, then `Content log path was replaced while opening`), exactly
like the existing-file mismatch path. The comment block was rewritten to
stop overstating descriptor binding: identity is the PATH's observed
device/inode around the open (Gambit 4.9.8 exposes no fstat-on-a-port),
the residual windows are named (replace-then-restore inside one stat
pair; the unprovable path-inode -> port-descriptor step), and the
worker's own fstat recheck on every truncate is stated as the actual
enforcement.

## R3-P3

- `yin-dht-durable.py` (`await_durable_blob` comment) and
  `yin-durable.jolt` (announce comment) now distinguish the two 600 s
  quantities: this gate's poll window is a gate budget, whereas
  `:repair-max-ticks 600 s` (dao.space/dht.cljc section 5.5.4) caps the
  exponential BACKOFF between repair cycles, not the repair's total
  lifetime and not publication retirement.
- `yin-durable.jolt` no longer hides announcement errors behind the
  debug flag: `durable-test-dht/announce!` errors now propagate (fail
  loudly with the real cause) instead of surfacing later as a generic
  missing-peer timeout at the poll bound.

## Probes (standalone gsi + real bridge; source
`build/r3probe/probe.scm`, receipts verbatim)

    R3_PROBE="$PWD/build/r3probe/lock" gsi build/r3probe/probe.scm

```text
(pre-start-retried 2 0 0)
Gambit unlock close failed for fd 5 9
(post-worker-negative-calls 1 0 0)
Gambit file worker submission failed 2
(persistent-pre-start-calls 2 tracked 1)
(recovered-after-failures 0 0)
(stat-failure-cleanup-submissions 0 kind 5 tracked 1 held 1)
(rival-after-stat-failure refused)
(stat-failure-recovery 0 0)
Gambit file worker submission failed 2
(unwind-pre-start-submissions 2 tracked 0 held 0)
Gambit unlock close failed for fd 6 9
(unwind-post-worker-submissions 1 tracked 0 held 0)
(created-identity-length 7)
done
```

Reading, leg by leg:

- `pre-start-retried 2 0 0` — one injected pre-start failure is retried,
  the real close then succeeds, both hold tables end at 0 (P1b retry
  intact).
- `post-worker-negative-calls 1 0 0` — an injected `-9` close result
  (worker RAN) produces exactly ONE submission, both tables still drop,
  and `Gambit unlock close failed for fd 5 9` escapes as a hard error:
  the descriptor-reuse double-submit the reviewer demonstrated is gone.
- `persistent-pre-start-calls 2 tracked 1` + `recovered-after-failures
  0 0` — two persistent pre-start failures leave the fd tracked
  (retryable, "held" truthful), and a later real unlock recovers.
- `stat-failure-cleanup-submissions 0 kind 5 tracked 1 held 1` — the
  reviewer's injected second-stat failure now registers recoverable
  ownership and submits NO cleanup (the old probe saw 1 call, 0
  tracked); `rival-after-stat-failure refused` proves the kernel lock is
  still held and rival-refused while this process lives;
  `stat-failure-recovery 0 0` proves a real unlock hands it back.
- `unwind-pre-start-submissions 2` — the unrecordable-identity unwind
  retries the pre-start failure once then hard-fails, no entries
  stranded (nothing can name that fd).
- `unwind-post-worker-submissions 1` + hard error — the unwind never
  resubmits a post-worker outcome.
- `created-identity-length 7` — the P2-2 creation path opens, records,
  and re-opens intact.

## Gate outcomes (darwin-arm64)

- `make gambitseedcheck gambitgencheck`: PASS — "gambit seed is current
  with the sources", "records-gambit.ss is current with the records
  files" (file.ss is not seed-globbed; the bridge and DIGESTS are
  untouched this round).
- `GAMBIT_DHT_TIMEOUT_SECONDS=3600 make gambitdht-durable`, TWICE, both
  PASS (`gambitdht-durable: PASS — persisted bytes and HEAD,
  exclusive-create refusal, alias lock held, state.edn resume, rival
  lock refusal, replicated peer bytes`, exit 0):
  - run 1 receipts `build/gambit-dht-durable/run.ilbmcb7s` — file leg:
    `file: :segment/blake3-8825cf13… survived restart with HEAD
    :segment/blake3-3884d4aa… and kill-reopen with HEAD
    :segment/blake3-1441e43d…`; crash-index history query answered by
    the recovered index in file-kill-restart.stdout:
    `yin> #{["ffa4cc01-99a4-474e-a7f2-ee422fbfff55"]}`; dht leg:
    dht-kill-restart.stdout `yin> #{["2e324343-cc61-4c2c-8660-1fb94d9a6540"]}`.
  - run 2 receipts `build/gambit-dht-durable/run._iw6cggs` — file leg:
    `file: :segment/blake3-8825cf13… survived restart with HEAD
    :segment/blake3-5ff0c27f… and kill-reopen with HEAD
    :segment/blake3-1d64ba04…`; file-kill-restart.stdout
    `yin> #{["db777cfb-6ab6-42c5-afe5-1c0498bf5107"]}`;
    dht-kill-restart.stdout `yin> #{["9eded013-b0fc-43a6-9848-ea424dfb378e"]}`.
  - In both runs the kill writer's def advanced the on-disk HEAD before
    the SIGKILL (the gate refuses to kill otherwise), kill_head differed
    from head_before_kill, and the survivor's `#{["<session-uuid>"]}`
    answers only from the recovered code index.
- `make gambityinrepl`: PASS, exit 0 — "gambityinrepl: PASS — Yin state,
  evaluation error, frontend refusal, FFI, blocking refusal, and clean
  quit". This invocation cold-captured the compiled startup
  (`build/gambit-yin/session-06kh46om`, first prompt 1519.714 s).

Iteration notes (honest record): one earlier gate attempt
(`run.sx6jxc6g`) FAILED at the new query step with
`missing '#\\{\\["[0-9a-f-]+"\\]\\}'` — in a source-mode session the
first `(require 'dao.space.query)` compiles the namespace and its
`yin.repl.query`/`yin.shell.query` support and takes MINUTES (observed:
ready at +166 s, then `yin.repl.query` ready ~200 s later; the dht
survivor needed ~20 CPU-min), far beyond the 120 s window the step
inherited. Fixed by depositing the require BEFORE the manifest/blob
probes (compilation overlaps them; the require's reply matches no
REPLIES alternative so the reply offset stays aligned) and widening the
query window to 1500 s. An even earlier `make` invocation
(`run.zoy6jcza`) was SIGTERMed externally by the agent harness after
~40 min (not a gate failure); it was relaunched. The measurements
`req.out`/`req2.out` under `build/r3probe/` document the require
timing; req2 was killed mid-capture to free the host.

## Not run

- Pre-rename interruption variant of crash recovery (unchanged from
  round 2; the brief's legs cover the post-acknowledgment kill).
- `gambityinequivalence`, `gambitdht` (memory probe), `gambitboot`/
  `gambitunbound`, full `make ci`, Chez-side gates — no kernel/records/
  seed input changed; seed/gen checks re-verified green.
- Cross-host reopen, Linux, network-FS latency, full power-loss.
- The R3-P1a fs.cljc retry path is exercised indirectly (the gates'
  store teardown runs the new release closure on every clean close and
  the `gambityinrepl` session closes its store cleanly); a dedicated
  injected-submission-failure teardown probe was not added.

FIX-VERIFIED
