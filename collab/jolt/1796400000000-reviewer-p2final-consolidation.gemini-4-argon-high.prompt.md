Created-GMT: 2026-11-28 (dispatched by the Gambit orchestrator seat, glm)
Coding-Agent: agy
Session-ID: pending (capture conversation_id from the JSON output)

# Task: cross-family review of the p2final consolidation commit (durable Yin stores on Gambit)

Role: VM Runtime Engineer (adversarial cross-family review)

You are reviewing one commit on the owner's jolt fork that has never been
reviewed by a different model family. Its content is the delta:

    4edb3460..060d0d43        (single commit: "p2final: durable Yin stores consolidation — native-I/O file ops, DHT durable profile, gate")

in the worktree `/Users/sto/workspace/jolt-ffi-p2final` (branch
`gambit-ffi-p2-final`, HEAD `060d0d43`). Read it with `git show 060d0d43`
and `git diff 4edb3460 HEAD`. 16 files, ~1030 insertions. Do not edit
anything in the worktree except build artifacts under its `build/`.

## What is already reviewed and accepted (do not re-litigate, but DO check the merge did not mangle it)

- `bbd35983` memory-backed DHT sessions on Gambit (agy flash ACCEPT, 0 P0/P1/P2).
- `4edb3460` compiled session boot (agy flash ACCEPT; warm start to `yin>` in 51 s, byte-identical replies).
- The durable-store design itself was gate-run (`gambitdht-durable` PASS,
  `gambityinrepl` PASS, stage-1 matrix green, darwin-arm64) but its merge
  resolution and finishing fixes were not reviewed — that is your job.

## What the consolidation claims

1. Durable Yin stores (`file:<dir>`, `dht:<dir>`) work on Gambit via
   Gambit-native I/O (`host/gambit/yin/file.ss`, `host/gambit/yin/dao/posix/file.jolt`)
   — no blocking FFI, so it does not violate the owner's C4 ruling (blocking
   FFI / foreign-thread callbacks refused on Gambit 4.9.8).
2. The compiled-boot session (p2b) and the durable stores (p2) coexist:
   `(use-store ...)` semantics (quiesce gate, open-first ordering, no
   `state.edn` writes, local-driver-only) are preserved on the Gambit
   overlay (`host/gambit/yin/jolt/gambit/yin.jolt`).
3. The Gambit seed/images still mint as a byte-fixpoint and the new code is
   on the load path correctly.
4. The new durable gate (`test/gambit/yin-dht-durable.py`, fixture
   `test/gambit/fixtures/yin-durable.jolt`) actually tests durability: kill
   and reopen, recover from `<dir>/HEAD`, no silent index loss.

## Your review questions

Q1. Correctness of the native-I/O file ops: read `host/gambit/yin/file.ss`
    and `dao/posix/file.jolt` in the delta. Look for: partial writes on
    crash (is `<dir>/HEAD` written atomically — temp + rename?), directory
    creation races, closed-port handling, error paths that leave a lock
    held. Compare with the Chez implementation of the same layer
    (`host/chez/` side) for parity of semantics.
Q2. C4 compliance: confirm nothing in the delta requires blocking FFI or
    foreign-thread callbacks. Anything that calls into C from a Gambit
    thread that also runs the GC is a P0.
Q3. Merge fidelity: `git diff 4edb3460 HEAD -- host/gambit/eval-test.ss
    host/gambit/rt-core.ss host/gambit/yin-repl-driver.ss
    host/gambit/build-yin-session.py` — did the consolidation weaken or
    bypass anything the compiled-boot round added (cache, session build)?
    Did it change p1f's memory-DHT behavior (`test/gambit/fixtures/yin-dht-probe.jolt`,
    `test/gambit/yin-dht-probe.sh` changed — read the diffs)?
Q4. Gate quality: read `test/gambit/yin-dht-durable.py` end to end. Does it
    actually kill the process and reopen, or does it reuse the same
    process? Does it assert on recovered datoms, or only on exit codes?
Q5. Run the gates yourself (foreground, explicit timeout, kill by PID if a
    run hangs; Chez and Gambit come from mise):

        export JOLT_CHEZ=/Users/sto/.local/share/mise/installs/chezscheme/10.4.1/bin/scheme
        export GAMBIT_PREFIX=/Users/sto/.local/share/mise/installs/gambit/4.9.8
        make CHEZ="$JOLT_CHEZ" GAMBIT_PREFIX="$GAMBIT_PREFIX" gambitdht-durable gambityinrepl

    The toolchain provenance was re-recorded locally on 2026-11-28 (7
    inputs, source digests unchanged); if `gambitffi` digests fail, that is
    the first thing to check. Do NOT run `make ci` or the full unit gate.
Q6. Seed/compiled-session interaction: the delta touches
    `host/gambit/build-yin-session.py` and `yin.jolt`. Does a compiled
    session (the 51 s warm boot) that then runs `(use-store "file:<dir>")`
    rebuild correctly, or does the cache predate the durable modules?

## Constraints

- Read-only on the worktree except `build/`. No commits, no pushes.
- Foreground commands with explicit timeouts; leave no process running.
- Do not edit any file under `/Users/sto/workspace/datomworld` except your
  findings file (below).

## Deliverable

Write findings to
`/Users/sto/workspace/datomworld/collab/jolt/1796400000000-reviewer-p2final-consolidation.gemini-4-argon-high.findings.md`
(sandbox fallback: `/Users/sto/workspace/jolt-ffi-p2final/build/p2final-review-findings.md`, say so in your final message). Start with this
brief's header fields. Required content:

- Verdict per claim 1 to 4, each grounded in code or gate output you ran.
- Findings by severity: P0 (blocks landing), P1 (must fix before pin
  advance), P2 (follow-up), P3 (note). No invented severities: P0 means
  you reproduced or traced a real failure.
- The exact commands you ran and their outcomes, and which of Q1 to Q6 you
  did NOT run.
- Residual risks for the pin advance (datomworld would pin `060d0d43` in
  `jolt-toolchain.edn` after your ACCEPT).

Your final message ends with exactly one of `RECOMMENDATION: ACCEPT`,
`ACCEPT-WITH-NOTES`, `REJECT`, plus a one-line reason. Do not claim a
label your output does not support.
