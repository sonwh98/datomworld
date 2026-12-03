# Phase 5b r4 — Linux Guile store gates

**Created GMT** 2026-12-01 03:10:00  
**Created local** 2026-12-01 10:10:00 +0700  
**Coding agent** Codex  
**Session ID** Unavailable  
**Role** Engineer

Pushed `45fe5194b76c25bb94175b9eb3bff122916c82a8` (`fix(guile): handle cold boots in Yin store gates`) to `origin/guile/stores`. All three Darwin gates passed in a fresh serial run.

- **`guiledht-durable`** — Linux completed witness replication and both DHT restarts. The 7,200-second watchdog then fired while waiting for the file-store scenario, whose restart reader inherited the time already spent on the owner and rival. Each process now gets its own 7,200-second deadline at launch, and the gate logs observed readiness times. The evidence includes the overall watchdog expiry but gives no reliable per-process Linux boot timings.
- **DHT deadlines and retries** — The existing 20,000/60,000/60,000 ms query/get/ack deadlines sufficed for the replication the gate asserts. Some code-index publications still reported `sent to 0 of 2` on both Linux and Darwin. Queries have up to three tries per peer per operation. Publication repair can continue with backoff while the node is open, and the gate closes the nodes after its checks. I kept the protocol deadlines and retry behavior as-is.
- **`guileyinrepl`** — Both platforms produced the expected evaluated-state refusal and same-directory lock refusals, then reopened both stores successfully after reset and a switch through memory. The Linux matcher rejected the earlier `jolt-target: chez (child identity verified)` bootstrap line. It now accepts that exact preamble before the Guile identity and checks publication digests without relying on awk interval syntax. Both captured transcripts pass, and the matcher still rejects a wrong child identity and a short digest.

**Darwin regression results** — `guiledht`, `guiledht-durable`, and `guileyinrepl` all passed, including the separate EOF session. The serial `make` exited `0`.

**Unfinished work** — The orchestrator’s Linux rerun at `45fe5194` is pending.
