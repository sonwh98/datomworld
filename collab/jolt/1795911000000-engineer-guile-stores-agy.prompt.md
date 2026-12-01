Created-GMT: 2026-11-30 12:25:00 GMT
Created-Local: 2026-11-30 19:25:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: agy
Session-ID: pending (provider-generated)
# Task: Phase 5b continuation — fix the DHT datagram delivery failure (r4-agy)

Role: Engineer (implementation, resume by state)

## State (verified by the orchestrator)

Worktree `/Users/sto/workspace/jolt-guile-stores`, branch `guile/stores`
(pushed; worktree clean at `25fe6234`). Original brief:
`build/guile-5b/1795891000000-engineer-guile-stores.prompt.md`.

The slice is one defect from done. Progress so far:
- `guileyinrepl` PASSES (full) on the tip — transcript rows 14–19 with the
  file:/dht: store switches.
- The java.io.File preflight is implemented (`94870485`); gate drivers
  fixed (`4d93e280`, `f83e78f6`); DHT query budgeting landed
  (`ba104119`) — the protocol state machine now runs and the publisher
  prints its completion line honestly.
- The latest `guiledht` run (`build/guile/guiledht/run.KYbIy8/`) shows:
  `dht: published :segment/blake3-… (10 blobs), NOT acknowledged: too few
  peers, sent to 0 of 2 before the acknowledgement deadline; 10 of 10
  blobs not sent; retrying while the node is open; the local copy is
  durable`.
- Two TEMP commits (`3384f8fa`, `5ebd9c80`) carry `dht-trace:` stderr
  instrumentation (send/recv/deposit/step) — still in the tree, revert
  after the fix. An earlier capture (run.cjt1ZF) showed datagrams DID flow
  between nodes in that run (3× 257B each way, deposited) — before the
  budgeting fix changed the state machine's behavior. Now sends to peers
  deliver 0 of 2.

## Required work

1. Diagnose why the publisher's blob sends deliver 0 of 2 with the peer
   configured and listening: read `run.KYbIy8/{source,peer}.stderr` (the
   TEMP traces), the send path in `host/guile/yin-udp.ss` /
   `host/guile/yin/dao/stream/udp.jolt`, and the address handling for the
   `--dht-peer` configuration. Candidates: sends attempted but refused
   (errno), sent to the wrong port, sent before the peer's bind, the
   socket's `limit` rejecting the blob datagram size (the earlier capture
   showed `limit 1200/1201` vs blob datagrams that may exceed it — the
   prior 257-byte datagrams fit, blob payloads may not).
2. Fix, commit on `guile/stores` in coherent conventional commits (keep
   the TEMP trace commits; they are reverted at slice end).
3. Run the gates serially — env first: `source build/tools/jolt-env.sh`,
   `export PATH=$HOME/.local/share/mise/shims:$HOME/.local/bin:$PATH`,
   `export DATOMWORLD_ROOT=/Users/sto/workspace/datomworld CHEZ=... `
   (mise paths as in the brief) — then `make guiledht` and
   `make guiledht-durable`, each to its own log file. Single simple
   commands; foreground; explicit timeouts. Expect: peer's content.jing
   receives the published segment; the driver's replication assertion
   passes; the durable restart reads the same bytes.
4. On green: `git revert` the two TEMP commits, rerun `make guiledht` once
   to confirm clean, push `guile/stores`.
5. Regression spot-check: `guilecheck` (141/0), `deadhost`, `emittedheads`.

## Method rules

Foreground only, explicit timeouts, doc-first, message-carrying refusals,
no DESIGN/AUDIT edits, conventional commits, no owner questions (6.13
conservative + record). Run gates with JOLT_REQUIRE_GUILE=1.

## Deliverable

Final message: header fields, root cause, the fix, gate verdicts with log
paths, TEMP-revert confirmation, regression results, commit SHAs,
decisions, unfinished work.
