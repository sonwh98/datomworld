Created-GMT: 2026-11-29 (dispatched by the Gambit orchestrator seat, glm)
Coding-Agent: codex (gpt-6.2-sol, round 2)
Session-ID: pending (capture from JSON output)

# Task: re-review the P1/P2 fix commit on gambit-ffi-p2-final

You (or a peer in your family) reviewed `4edb3460..060d0d43` and returned
REJECT with three P1s, two P2s and P3s. The report:
`/Users/sto/workspace/datomworld/collab/jolt/1796405000000-reviewer-p2final-consolidation.gpt-6.2-sol.findings.md`
Its header's Coding-Agent field is wrong (dispatch collision; the runtime
was codex). Read it first.

The fixes are now one commit: `a825dcb6` ("Fix durable-store lock stranding,
guard closed log handles, prove crash recovery and peer replication in the
durable gate"), parent `060d0d43`, on branch `gambit-ffi-p2-final` in
`/Users/sto/workspace/jolt-ffi-p2final`. 7 files, +265/-60. The implementer's
findings: `/Users/sto/workspace/datomworld/collab/jolt/1796500000000-engineer-p2final-p1fixes.glm.findings.md`.

## Your job

For each of your own findings, adjudicate the fix:

- **P1-1 lock stranding** — the fix retains ownership until the worker
  accepts disposal, retries submission failure once inline, marks the
  handle closed only after unlock succeeds, and unwinds the acquisition
  path. Check the retry's soundness claim (submission failure raised only
  where `close()` never ran), the unwind path, and the aliased-spelling
  `"held"` refusal branch.
- **P1-2 gate gap** — kill-and-reopen legs added. Check they SIGKILL the
  process GROUP, require `-SIGKILL`, reopen fresh, and verify the witness
  through the recovered index (not just manifest fields).
- **P1-3 replication** — implementer's root cause: cookie reply arrives,
  but the put's replication deadline (`::query-ticks 500` / `::tries 3`)
  expires under load and nothing re-drives it; fix = fixture announces the
  witness as a publication so the DHT's own bounded repair re-drives it,
  poll window matched, legs serialized. Adjudicate whether this root cause
  matches your compiled-retry observation and whether the fix is sound
  (no assertion weakened — the peer log must still carry the digest bytes).
- **P2-1** closed-handle truncate guard; **P2-2** stat-before/after-open
  identity binding (implementer probes say Gambit 4.9.8 has no fstat on
  ports — re-probe if you doubt it). P3s: comments, launcher patch,
  C4-safety comment, DIGESTS regeneration.

Then run the gates yourself:

    export JOLT_CHEZ=/Users/sto/.local/share/mise/installs/chezscheme/10.4.1/bin/scheme
    export GAMBIT_PREFIX=/Users/sto/.local/share/mise/installs/gambit/4.9.8
    GAMBIT_DHT_TIMEOUT_SECONDS=3600 make CHEZ="$JOLT_CHEZ" GAMBIT_PREFIX="$GAMBIT_PREFIX" gambitdht-durable
    make CHEZ="$JOLT_CHEZ" GAMBIT_PREFIX="$GAMBIT_PREFIX" gambityinrepl

Constraints: read-only on the worktree except `build/`; no commits, no
pushes; foreground commands with explicit timeouts, kill hung PIDs; do not
edit datomworld files except your findings file.

## Deliverable

Findings to
`/Users/sto/workspace/datomworld/collab/jolt/1796800000000-reviewer-p2final-p1fixes.gpt-6.2-sol-r2.findings.md`
(per-finding adjudication: FIXED / NOT-FIXED / PARTIAL, with evidence; new
findings by severity if the fixes introduced any; exact commands run and
gate outcomes). Final message ends `RECOMMENDATION: ACCEPT`,
`ACCEPT-WITH-NOTES`, or `REJECT`. Do not claim a label your output does
not support.
