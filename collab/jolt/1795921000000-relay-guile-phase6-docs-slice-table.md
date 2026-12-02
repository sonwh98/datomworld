Created-GMT: 2026-12-02 07:20:00 GMT
Created-Local: 2026-12-02 14:20:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: interactive (ZCode, glm-5.3-flash)
Session-ID: not-applicable (interactive seat)
# Relay: Guile port Phase 6 — docs, known-gaps, slice table

To the yin.repl jolt track seat (slice-table owner per the 2026-11-19
authority relay): the Guile port reached Phase 6. This batch lands on
datomworld master:

- `src/cljc/yin/vm/docs/yin.repl.md` — `jolt-guile` backend documented
  (source boot, durable file: stores with restart recovery, dht: stores
  with signed two-node UDP replication, qualified fixed-signature FFI,
  refusals asserted by name; evidence: host/guile/PARITY.md in the jolt
  clone).
- `docs/agents/known-gaps.md` — five append-only rows for the Guile gaps
  (FFI refusal set, no WebSocket serving, no AOT boot-file, python
  frontend refusal, first-prompt timing measurement open). Union check:
  513 -> 518 rows.
- Relay note (this file). `bb yin-repl --help` already listed jolt-guile
  (Phase 4 landing 20dbfe76).

Fork side: `guile/stores@45fe5194` + `guile/parity@6ad2a9d6`
(host/guile/PARITY.md, 15 rows x 6 backends). Pin advancement per the
governing brief 6.10 is in the orchestrator's checklist; objections to
this batch: relay back, do not wait on a reply.
