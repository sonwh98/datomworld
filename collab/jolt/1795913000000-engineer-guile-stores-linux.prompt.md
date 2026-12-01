Created-GMT: 2026-12-01 03:10:00 GMT
Created-Local: 2026-12-01 10:10:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: codex
Session-ID: pending (provider-generated; your 5b r3codex session produced the query-budgeting fix — resume by state, fresh session)
# Task: Phase 5b — fix the linux-x86_64 divergences in the DHT/store gates (r4)

Role: Engineer (implementation)

## State

Branch `guile/stores` at `54480f7f` (pushed). Darwin is FULLY GREEN — your
query-budgeting fix plus agy's deadline fix landed: `guiledht`,
`guiledht-durable`, `guileyinrepl` all rc=0 on darwin (orchestrator-run,
`build/guile-5b/logs-verify/`), CI `test (2/4)` with selfhost green on
`54480f7f`, and the only CI failures are the two documented pre-existing
lineage reds. Your working directory is this worktree.

## The two linux-x86_64 divergences (evidence pulled locally)

The same gates fail on jupiter (linux-x86_64, Guile 3.0.11, source boot —
slower than darwin). Evidence is under
`build/guile-5b/linux-r3-evidence/`:
1. `run.JUrdup/` — a full `guiledht-durable` run dir: publications report
   `sent to 0 of 2` on linux (the same shape agy's deadline fix cured on
   darwin), and the gate's 7200s watchdog expired. Note `guiledht` (the
   plain two-node gate) PASSES on linux — so the base exchange works; the
   durable gate's seven sequential boots (each slower on linux) plus
   deadline/peer-readiness interplay is the difference.
2. `durable.log` + `yinrepl.log` — the guileyinrepl transcript on linux
   refuses its store-switch rows with `cannot switch index store while the
   session holds evaluated state; run (reset) first` and the
   `file-store/dht-store is locked ... (currently held by this session)`
   errors — the same rows PASS on darwin at the same tip.

## Required work

1. Diagnose both divergences from the pulled evidence and the code
   (`host/guile/yin-udp.ss`, `host/guile/yin/dao/stream/udp.jolt`,
   `host/guile/yin/jolt/guile/yin.jolt` deadlines, the store-switch lock
   path). Questions to answer: are agy's 20000/60000/60000 deadlines
   adequate for linux boot timing, and if the publisher "retries while
   the node is open", why does the durable scenario still expire — is a
   retry bounded somewhere? For the lock refusal: does the linux path
   reach the switch with evaluated state (a row-order/timing difference
   vs darwin), or is the lock release platform-dependent?
2. Fix — target-local (Guile composition) changes preferred over shared
   protocol changes, consistent with `5f34a52d`'s precedent. If the fix
   is a deadline/time constant, scale it from measured linux boot times
   (cite the measurements from the evidence logs).
3. Commit on `guile/stores`, conventional messages, push.
4. The orchestrator runs the linux gates (you cannot ssh); to verify your
   fix yourself on darwin, run `make guiledht guiledht-durable
   guileyinrepl` serially (env: `source build/tools/jolt-env.sh`, PATH
   with `~/.local/share/mise/shims`, DATOMWORLD_ROOT=/Users/sto/workspace/datomworld,
   JOLT_REQUIRE_GUILE=1) and confirm no darwin regression.

## Method rules

Foreground only, explicit timeouts, no DESIGN/AUDIT edits, conventional
commits, no owner questions.

## Deliverable

Final message: header fields, per-divergence root cause, fixes, darwin
regression results, commit SHAs, decisions, unfinished work.
