Created-GMT: 2026-11-28 (dispatched by the Gambit orchestrator seat, glm)
Coding-Agent: glm-5.3-flash (zcode subagent)
Session-ID: pending (subagent id)

# Task: fix the three P1s (and two P2s) from the p2final consolidation review — durable Yin stores on Gambit

Role: VM Runtime Engineer (implementer)

Your worktree: `/Users/sto/workspace/jolt-ffi-p2final`, branch
`gambit-ffi-p2-final`, HEAD `060d0d43`. Commit your work as ONE new commit on
top of it (plain imperative subject, no AI attribution). Do NOT push. Do NOT
rebase or amend `060d0d43`. Do not touch any file outside this worktree.

The review that found these defects, read it first:
`/Users/sto/workspace/datomworld/collab/jolt/1796405000000-reviewer-p2final-consolidation.gpt-6.2-sol.findings.md`
(note: despite its header, this report's runtime was codex gpt-6.2-sol).
Its three P1s were independently confirmed by the orchestrator's gate runs:
the stock `gambitdht-durable` gate failed once at `(quit)` with no `Bye`
(the lock-strand symptom) and once at `await_durable_blob` with
`dht-peer: missing replicated :segment/blake3-…` (the replication symptom).

## Fixes, in priority order

### P1-1. Failed unlock submission must not strand the POSIX lock
`host/gambit/yin/file.ss:97-103` erases both ownership entries BEFORE
submitting the close; the submit path can fail before any worker runs
(allocation / pthread creation, `host/gambit/ffi/joltffi-bridge.scm:267-298,478-491`),
and the Jolt close marks the handle closed before calling unlock
(`host/gambit/yin/dao/posix/file.jolt:49-53`), so shared FS teardown
swallows the exception (`dao/space/store/fs.cljc:222-226,257-272`) and a
rival process stays locked out until Gambit exits. Required:
- Retain ownership entries until the worker accepts disposal (a
  submission-success handshake or equivalent), so a failed submission
  leaves the lock usable and retryable by this process.
- On submission failure, propagate an error the caller can retry (or
  retry inline once); do not leave the handle half-closed.
- Add unwind protection on the acquisition path's second identity lookup
  after the worker has handed over the fd (`file.ss:82-95`).
- Replace `#f` placeholder entries with real key deletion after successful
  disposal (review P3; same area).

### P1-2. Make the durable gate prove crash recovery
`test/gambit/yin-dht-durable.py` currently quits cleanly and restarts. Add
a leg that: acknowledges a publication, SIGKILLs the writer's process
GROUP, checks the signal status, reopens in a fresh process, and verifies
the expected witness datom in the recovered index (not just manifest
fields). Keep the existing clean-restart and UDP assertions. This gate is
Gambit-lineage test code, not the invariant fork unit tests — you are
expected to change it.

### P1-3. Isolate and fix the peer replication failure
Three runs show the source node's `content.jing` containing the witness
while the peer's stays empty: gate run 1 (source, before the quit hang),
gate run 2 (`await_durable_blob` timeout), codex's compiled retry (its
line 204). Find the actual cause — gate harness (pump/timing), transport
(UDP cookie exchange), or store layer — by instrumenting or reproducing
manually, and fix it. If the cause is environmental (loopback conditions
on this host), say so with evidence and make the gate robust to it
without weakening the assertion (e.g., bounded retry of the join), and
explain why the retry is sound.

### P2-1. Guard closed-handle truncation
`truncate!` skips `:closed`; the Scheme impl opens by path and checks only
inode/device (`host/gambit/yin/dao/posix/file.jolt:18-24,49-53`,
`file.ss:162-173`), so a closed handle can truncate a reopened inode.
Guard it (track the port lifecycle; reject operations on closed handles
before the inode check), matching Chez's `fd-of` behavior.

### P2-2. Post-open identity check should bind to the open port
`file.ss:114-126` stats the pathname after open (replacement window).
Record identity from the open port/fd instead, as Chez does.

### P3 (cheap, do them): correct the lexical-canonicalization comment in
`file.ss:41-54` and the overlay/README wording (observed behavior resolves
symlinks); update the stale launcher banner/manual capability text in
`host/gambit/yin/datomworld-launcher.patch`; add a short comment in
`joltffi-bridge.scm` documenting why the private start/poll/release
c-lambda path is C4-safe (no Scheme entry, no syscalls in wrappers,
detached worker, atomic polls) — the review's P0 was against the brief's
literal wording, not the owner's C4 definition.

## Environment

    export JOLT_CHEZ=/Users/sto/.local/share/mise/installs/chezscheme/10.4.1/bin/scheme
    export GAMBIT_PREFIX=/Users/sto/.local/share/mise/installs/gambit/4.9.8

The machine is under heavy load (other agents running). Use generous
timeouts: `GAMBIT_DHT_TIMEOUT_SECONDS=3600 make ... gambitdht-durable`, and
run gates in the foreground with explicit timeouts; kill hung PIDs. Re-run
`gambitseedcheck gambitgencheck` after ANY edit (the delta touches files the
seed mint globs; a stale seed will lie to you).

## Verification you must run (darwin-arm64)

1. `make CHEZ="$JOLT_CHEZ" GAMBIT_PREFIX="$GAMBIT_PREFIX" gambitseedcheck gambitgencheck`
2. `GAMBIT_DHT_TIMEOUT_SECONDS=3600 make ... gambitdht-durable` — including
   your new kill-and-reopen leg, TWICE.
3. `make ... gambityinrepl` and the compiled-session warm probe
   (`make ... gambityinequivalence` if it exists on this lineage).
4. The C4 refusal surface still refuses public blocking declarations.

## Deliverable

One commit on `gambit-ffi-p2-final`. Findings file:
`/Users/sto/workspace/datomworld/collab/jolt/1796500000000-engineer-p2final-p1fixes.glm.findings.md`
— root cause per P1, what changed, gate outcomes with the numbers, what
you did NOT run. End with `FIX-VERIFIED` only if gates 1-3 passed twice, or
`FIX-PARTIAL` with what remains. Do not claim a label your output does not
support.
