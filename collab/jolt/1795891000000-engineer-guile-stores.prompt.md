Created-GMT: 2026-11-30 01:25:00 GMT
Created-Local: 2026-11-30 08:25:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: Phase 5b — `guile/stores`, durable file stores and DHT on Guile

Role: Engineer (implementation)

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-11-30 08:25 +07 | Status: active | Rationale: primary coding agent; 3a/3b/3c/4/5a rounds delivered green on this track

## Governing documents

1. `/Users/sto/workspace/jolt-guile-stores/host/guile/DESIGN.md` — slice 5b
   row, "Yin and stores" (durable `file:` stores, DHT `dht:` stores over
   Guile core UDP sockets with nonblocking mode + select readiness + native
   errno would-block checks, the wakeup/bounded-poll integration with Yin's
   owner, vendored portable BLAKE3 cross-checked against reference vectors
   and the Gambit implementation).
2. `host/guile/AUDIT.md` — the I/O rows the durable stores need: real
   `realpath` through symlinks, exclusive create, advisory locking,
   directory sync, mtime. W9 (sockets) and the durable-store witnesses
   are the evidence floor.
3. Gambit precedent: `host/gambit/yin/**` overlays (the Gambit-native
   store/DHT implementation), `test/gambit/yin-dht-durable.py` (the
   restart-survival gate), `test/gambit/yin-dht-probe.sh`, and the
   store-swap slice's honest-degradation pattern.

## Two riders from the accepted 5a review (do them here)

- P2: the jolt-layer gate row for the crypto overlays.
- P3: backstop message alignment (the exact finding text is in
  `/Users/sto/workspace/datomworld/collab/jolt/1795890000000-reviewer-guile-ffi.glm-5.3.findings.md`,
  copied to your sandbox as build/guile-5b/5a-review.md).

## Your sandbox

Worktree `/Users/sto/workspace/jolt-guile-stores`, branch `guile/stores`,
base `guile/ffi@8597bb9e`. Work and commit here; push `guile/stores` at
slice end. mise tools, explicit env vars, Gambit provenance re-record in
the fresh worktree if the digest check fires.

## Scope (slice 5b)

- The file-lock shim and the file-overlay capabilities the audit lists
  (realpath through symlinks, exclusive create, advisory locking,
  directory sync, mtime) — on Guile's POSIX surface with the fixed wrapper
  pattern where variadics would appear.
- Durable `file:` stores: implement + gate (`guiledht` and
  `guiledht-durable` per the design's gate inventory, watchdogged, with
  the restart-survival semantics of the Gambit durable gate: write, close,
  restart the process, read back the same bytes).
- DHT `dht:` stores: Guile core UDP sockets, nonblocking, select
  readiness, native errno for would-block; the two-node replication
  pattern from the Gambit `yin-dht-durable` gate.
- Signed names/heads integration per the design's "Yin and stores" —
  qualified against the 5a crypto surfaces.
- Extend `guileyinrepl`'s transcript with the design's 5b rows (file:
  store switch, dht: store switch, and their refusal/survival rows) —
  the existing mem-only refusal row updates honestly.
- Remote gate evidence: the durable/DHT gates are slow — run them on
  jupiter (shiva reachable again but jupiter has the warm scratch; give
  each gate a 7200s budget in tmux, one log directory per run).

## Milestone (slice exit criteria, per the design)

On darwin-arm64 AND linux-x86_64:

1. `guiledht` and `guiledht-durable` green (restart survival, two-node
   replication, same bytes back).
2. `guileyinrepl` extended transcript green on both platforms.
3. File-overlay capabilities qualified or honestly refused per the audit;
   refusals asserted by name in the gates.
4. Regressions green: `guileffi`, `guilecheck` 141/0, `adaptercheck` both
   legs, `deadhost`, `emittedheads`, `gambitseedcheck`.
5. The two 5a-review riders closed.

## Method rules

Unchanged: foreground, explicit timeouts, watchdogs, doc-first,
message-carrying refusals never fake success, no DESIGN/AUDIT edits,
conventional commits, no owner questions (6.13 conservative + record).

## Deliverable

Final message: header fields, capability disposition table (qualified /
refused / deferred with gate rows), both platforms' evidence paths, the
riders' closures, commands, commit SHAs, decisions, unfinished work.
