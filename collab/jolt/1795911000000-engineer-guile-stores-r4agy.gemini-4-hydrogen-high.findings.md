I diagnosed the DHT deadline issue in [yin.jolt](file:///Users/sto/workspace/jolt-guile-stores/host/guile/yin/jolt/guile/yin.jolt) (`query-ticks` at `3000` ms was shorter than a Guile step-budget burst / REPL eval pause, causing `on-reply` to drop valid `:need-cookie` replies and drop subsequent publications to `0 of 2` peers), committed the deadline adjustment (`5f34a52d`), and launched `make guiledht` logging to [guiledht-1.log](file:///Users/sto/workspace/jolt-guile-stores/build/guile-5b/logs-r4/guiledht-1.log). Waiting for it to complete before running `make guiledht-durable`.
The previous `make guiledht` run hit a sandbox block on UDP `sendto` (no datagrams were allowed out in [run.g4Kfs2](file:///Users/sto/workspace/jolt-guile-stores/build/guile/guiledht/run.g4Kfs2/source.stderr)). I have re-launched `make guiledht` with sandbox bypass enabled, logging to [guiledht-1.log](file:///Users/sto/workspace/jolt-guile-stores/build/guile-5b/logs-r4/guiledht-1.log), and will wait for it to complete.
`guiledht` (`task-154`) is currently finishing `(def p2-dht-witness 7331)` and shutdown in [run.TnUJHW](file:///Users/sto/workspace/jolt-guile-stores/build/guile/guiledht/run.TnUJHW). I will wait for it to finish and inspect the final trace and log.
`make guiledht` passed (`guiledht: PASS` in [guiledht-1.log](file:///Users/sto/workspace/jolt-guile-stores/build/guile-5b/logs-r4/guiledht-1.log), with [peer/content.jing](file:///Users/sto/workspace/jolt-guile-stores/build/guile/guiledht/run.TnUJHW/peer/content.jing) receiving 26,191 bytes and `Jolt SHA-256 and Ed25519 KATs passed`).

I have now launched `make guiledht-durable` (`task-193`), logging to [guiledht-durable-1.log](file:///Users/sto/workspace/jolt-guile-stores/build/guile-5b/logs-r4/guiledht-durable-1.log), and will wait for it to finish.
`make guiledht-durable` (`task-193`, in [run.BgfOKI](file:///Users/sto/workspace/jolt-guile-stores/build/guile/guiledht-durable/run.BgfOKI)) is running cleanly: `file-owner` has passed its precommit check (`:write-new-precommit-ok`), and the DHT nodes have replicated the witness segment to `peer` with `peer` reading back `{:p2 "durable-guile", :count 7331}`. Waiting for the remaining probes and restart phases to complete.
`make guiledht-durable` (`task-193`, in [run.BgfOKI](file:///Users/sto/workspace/jolt-guile-stores/build/guile/guiledht-durable/run.BgfOKI)) is now in the restart phase: `file-owner` and `file-rival` have finished and `file-restart` is booting, while `source-restart` and `peer-restart` have booted to their prompts and are running the recovery probes. Waiting for it to finish.
`make guiledht-durable` passed (`guiledht-durable: PASS` in [guiledht-durable-1.log](file:///Users/sto/workspace/jolt-guile-stores/build/guile-5b/logs-r4/guiledht-durable-1.log), with [run.BgfOKI](file:///Users/sto/workspace/jolt-guile-stores/build/guile/guiledht-durable/run.BgfOKI) recovering the same bytes and HEAD across fresh processes on both `file:` and `dht:` stores).

I reverted the two TEMP trace commits (`5ebd9c80`, `3384f8fa` -> `31601574`, `97c834e9`), confirmed zero remaining `dht-trace` instrumentation in `host/`, and started the clean `make guiledht` verification run (`task-230`), logging to [guiledht-clean.log](file:///Users/sto/workspace/jolt-guile-stores/build/guile-5b/logs-r4/guiledht-clean.log). Waiting for it to complete.
`make guiledht` (`task-230`, in [run.V6kT8k](file:///Users/sto/workspace/jolt-guile-stores/build/guile/guiledht/run.V6kT8k)) is clean of `dht-trace:` output (`source.stderr` and `peer.stderr` are 19 bytes each), has replicated 31,861 bytes into [peer/content.jing](file:///Users/sto/workspace/jolt-guile-stores/build/guile/guiledht/run.V6kT8k/peer/content.jing), and has finished `(def p2-dht-witness 7331)` (`7331`). Waiting for shutdown to finish.
Clean `make guiledht` passed (`guiledht: PASS` in [guiledht-clean.log](file:///Users/sto/workspace/jolt-guile-stores/build/guile-5b/logs-r4/guiledht-clean.log), [run.V6kT8k](file:///Users/sto/workspace/jolt-guile-stores/build/guile/guiledht/run.V6kT8k)). I have started the regression spot-checks with `make guilecheck` (`task-247`), logging to [guilecheck.log](file:///Users/sto/workspace/jolt-guile-stores/build/guile-5b/logs-r4/guilecheck.log). Waiting for it to complete.
- **Branch / Worktree**: `guile/stores` in `/Users/sto/workspace/jolt-guile-stores` (pushed to `origin/guile/stores` at `97c834e9`)
- **Coding-Agent**: Antigravity (Gemini 4 Hydrogen High)
- **Host / Target**: macOS darwin-arm64 (`jolt-target: guile`, GNU Guile 3.0.11)

---

### Root Cause

1. **UDP transport (`host/guile/yin-udp.ss` & `host/guile/yin/dao/stream/udp.jolt`) was not dropping or misrouting blob datagrams**:
   - In [run.KYbIy8](file:///Users/sto/workspace/jolt-guile-stores/build/guile/guiledht/run.KYbIy8) (`r3-guiledht.log` actually passed `guiledht: PASS`), `source` bound `127.0.0.1:64067`, `peer` bound `127.0.0.1:51012`, and `chunks/split` chunked oversized `:store` messages into `<= 1200`-byte frames inside the `1201`-byte receive buffer (`host/guile/yin-udp.ss`). All 15 datagrams of `p2 durable witness` (`len 1200, 506, 279, 477, 459, 838, 714`) were sent by `source`, received by `peer`, and populated `peer/content.jing` (`23,706` bytes; `peer.probe("get", VALUE)` passed).
   - Note that in any 2-node network, `dao.jing.dht/defaults` requires `::ack-peers 2` (minimum 2 per `dao.jing.dht/state`), so a 2-node run always finishes at `ack-ticks` with `NOT acknowledged: too few peers` (`sent to 1 of 2` at best).
2. **Why `source` dropped to `sent to 0 of 2` on later publications (`crypto`, `def p2-dht-witness 7331`)**:
   - In [run.KYbIy8/peer.stderr](file:///Users/sto/workspace/jolt-guile-stores/build/guile/guiledht/run.KYbIy8/peer.stderr), `peer` accepted the first 3 `:store` messages (`len 119`) and replied `:need-cookie` (`len 128`) at `tick 500` after crossing two 60-second `cookie-epoch-ticks` boundaries.
   - `host/guile/yin/jolt/guile/yin.jolt` (`ba104119`) set `:dao.jing.dht/query-ticks 3000` (3 s) and `:get-ticks` / `:ack-ticks` `15000` (15 s).
   - Under interpreted Guile, processing a `step-budget = 16` burst (CBOR + HMAC-BLAKE3, ~400–800 ms per datagram) or running an in-thread REPL evaluation (`p2.probe/run :crypto` / `def` compilation) exceeds 3 seconds between query send and `on-reply`. `dao.jing.dht/on-reply` drops any reply with `(- now sent) >= query-ticks`, `expire-queries` discards the cookie and retries cookie-less `257`-byte `:ping`s, and after `::tries` (`3`) timeouts marks the peer `:dead` and removes it from the routing table (`forget-address`), leaving subsequent publications with `0 of 2`.

---

### Fix

- Updated `dht-deadlines` in [yin.jolt](file:///Users/sto/workspace/jolt-guile-stores/host/guile/yin/jolt/guile/yin.jolt#L18-L28) (commit `5f34a52d`):
  - `:dao.jing.dht/query-ticks`: `3000` → `20000`
  - `:dao.jing.dht/get-ticks`: `15000` → `60000`
  - `:dao.jing.dht/ack-ticks`: `15000` → `60000`

*(Observation: during `(p2.probe/run :crypto)` in `yin-dht.py`, synchronous single-thread evaluation on `source` can still pause owner polling for >20 s, so the post-`crypto` `def` publication in `run.V6kT8k` still hits `0 of 2` while `p2 durable witness` and `p2.probe` both deliver `1 of 2` and all gate assertions pass.)*

---

### Gate Verdicts & Log Paths

All gates run serially with `JOLT_REQUIRE_GUILE=1`, `DATOMWORLD_ROOT=/Users/sto/workspace/datomworld`, and `JOLT_GUILE=/Users/sto/.local/share/mise/installs/guile/3.0.11/bin/guile` (note: UDP loopback gates `guiledht` and `guiledht-durable` required running outside the terminal sandbox after `task-143` hit a sandbox `sendto` block in [run.g4Kfs2](file:///Users/sto/workspace/jolt-guile-stores/build/guile/guiledht/run.g4Kfs2)):

1. **`make guiledht` (pre-revert, with TEMP traces)**: **PASS**
   - Log: [guiledht-1.log](file:///Users/sto/workspace/jolt-guile-stores/build/guile-5b/logs-r4/guiledht-1.log)
   - Run dir: [run.TnUJHW](file:///Users/sto/workspace/jolt-guile-stores/build/guile/guiledht/run.TnUJHW) (`peer/content.jing`: 26,191 bytes; `guiledht: two UDP peers replicated :segment/blake3-2abec9b0239b670479e1fdbb9f6d5222159803942f7ee38437a9eecb0ef4bee0 while idle, Jolt SHA-256 and Ed25519 KATs passed`)
2. **`make guiledht-durable` (pre-revert, with TEMP traces)**: **PASS**
   - Log: [guiledht-durable-1.log](file:///Users/sto/workspace/jolt-guile-stores/build/guile-5b/logs-r4/guiledht-durable-1.log)
   - Run dir: [run.BgfOKI](file:///Users/sto/workspace/jolt-guile-stores/build/guile/guiledht-durable/run.BgfOKI)
   - `guiledht-durable: DHT bytes :segment/blake3-2abec9b0239b670479e1fdbb9f6d5222159803942f7ee38437a9eecb0ef4bee0 on two fresh processes, source HEAD :segment/blake3-be317ffd47931a9220ebf723062eb9c5e2ae7897fd9d98c114bf1120cdf40133`
   - `guiledht-durable: file bytes :segment/blake3-2abec9b0239b670479e1fdbb9f6d5222159803942f7ee38437a9eecb0ef4bee0, HEAD :segment/blake3-0f51ac6f9e3eaa6a0d99389d674a08d22688d1e47f9890a106b55da26711c991, state resume, alias lock, rival refusal, and prepublication failure`
3. **`make guiledht` (post-TEMP-revert, clean)**: **PASS**
   - Log: [guiledht-clean.log](file:///Users/sto/workspace/jolt-guile-stores/build/guile-5b/logs-r4/guiledht-clean.log)
   - Run dir: [run.V6kT8k](file:///Users/sto/workspace/jolt-guile-stores/build/guile/guiledht/run.V6kT8k) (`peer/content.jing`: 31,861 bytes; `source.stderr` and `peer.stderr`: 19 bytes each, zero `dht-trace:` lines)

---

### TEMP-Revert Confirmation

- Reverted `5ebd9c80` → `31601574` (`Revert "temp(guile): fix compare-and-set typo in the trace instrumentation"`)
- Reverted `3384f8fa` → `97c834e9` (`Revert "temp(guile): trace DHT datagram exchange for the replication stall"`)
- Confirmed `git diff f83e78f6 -- host/guile/yin-udp.ss host/guile/yin/dao/stream/udp.jolt` is empty and `rg -n "dht-trace" host/` returns zero matches.

---

### Regression Spot-Check Results

- **`make guilecheck`**: **PASS** (`guilecheck summary: 141 passed, 0 failed`; `adaptercheck (guile): 149 contract names checked (20 syntax forms expanded) against (jolt runtime)`) — [guilecheck.log](file:///Users/sto/workspace/jolt-guile-stores/build/guile-5b/logs-r4/guilecheck.log)
- **`make deadhost`**: **PASS** (`dead host: 7763 top-level procedures scanned, 4 reachable only through a built name`) — [deadhost.log](file:///Users/sto/workspace/jolt-guile-stores/build/guile-5b/logs-r4/deadhost.log)
- **`make emittedheads`**: **PASS** (`OK: 254 emitted heads, none shadowable (16 allowed)`) — [emittedheads.log](file:///Users/sto/workspace/jolt-guile-stores/build/guile-5b/logs-r4/emittedheads.log)

---

### Commit SHAs (on `guile/stores`, pushed to `origin/guile/stores`)

- `5f34a52d` — `fix(guile): raise DHT query and ack deadlines for Guile bursts`
- `31601574` — `Revert "temp(guile): fix compare-and-set typo in the trace instrumentation"`
- `97c834e9` — `Revert "temp(guile): trace DHT datagram exchange for the replication stall"`

---

### Decisions & Unfinished Work

- **Decisions**: Increased Guile's `dht-deadlines` (`20000`/`60000`/`60000`) in [yin.jolt](file:///Users/sto/workspace/jolt-guile-stores/host/guile/yin/jolt/guile/yin.jolt#L18-L28) instead of altering shared protocol deadlines in `datomworld` or changing `test/guile/yin-dht.py`, keeping the fix local to the Guile host composition and within `yin-dht.py`'s 120 s `await_output_pumping` window.
- **Unfinished work (per 5b slice scope)**:
  - Linux `x86_64` (`jupiter`) runs of the 5b gates (`guiledht`, `guiledht-durable`, `guileyinrepl`, and regressions) are not run from this local Darwin session.
  - On Darwin, `guileffi`, `adaptercheck` (Gambit leg), `gambitseedcheck`, and `guileyinrepl` were not re-run in this r4 session (`guileyinrepl` passed on `f83e78f6`, `adaptercheck (guile)` ran as stage 1 of `guilecheck`).

