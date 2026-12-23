Created-GMT: 2026-12-21 08:36:00 GMT
Created-Local: 2026-12-21 15:36:00 Asia/Ho_Chi_Minh
Coding-Agent: gemini
# Task: Re-review HTTP upgrade r3 against the r2 architecture and stream review
Role: Lead System Architect & Stream Engineer
Implementers:
- Model: gemini | Assigned: 2026-12-21 08:36:00 GMT | Status: completed | Rationale: Independent r3 reconciliation review against all seven R2 findings and live source files.

Completed-GMT: 2026-12-21 08:36:00 GMT
Completed-Local: 2026-12-21 15:36:00 Asia/Ho_Chi_Minh

## Decision — approve for commissioning (M1, M2, M3)

All seven open findings from the R2 review (`R2-1` through `R2-7`) are resolved in [R3 proposal](../../docs/design/dao.stream.http.upgrade.md) (after adding the explicit `:grant/lease` expiry check in Part 1 §6 Step 1 Prepare). Milestones 1, 2, and 3 remain cleanly decoupled and ready for phased implementation, with no blocking design conflicts against the live HTTP, wire, NIO, WebSocket, or remote-meet/route codebases.

Target: [`docs/design/dao.stream.http.upgrade.md`](../../docs/design/dao.stream.http.upgrade.md) on `01080b61f`. SHA-256 `1705179f49e14ec5b00663298bfeaf5e37f6e0ed53797f7ebcf9c48eb853fd82`.
Prior review: [`1797782356761-architect-http-upgrade-stream-review-r2.gpt-6.findings.md`](1797782356761-architect-http-upgrade-stream-review-r2.gpt-6.findings.md).

## Disposition of the seven R2 findings

| ID | Severity | R3 Disposition | Evidence in r3 & Code Alignment |
| :--- | :--- | :--- | :--- |
| **R2-1** | High | **Resolved** | Part 1 §1–§2 and §6: `:http/upgrade` is strictly `:portable-values`; owning worker is the sole writer of local bindings in one step during Prepare (no pre-minted permits to abandon on competing `:http/head`, failed egress append, or timeout); Prepare explicitly verifies `:grant/lease` expiry against the worker's monotonic clock, derives mandatory `101` headers from the validated decision and preserved request, and rejects conflicting `:http/extra-headers`. Fits [`http.cljc`](../../src/cljc/dao/stream/http.cljc) `perform!` + `claim!` + `finish!`. |
| **R2-2** | High | **Resolved** | Part 1 §3 and §6: host edge enters `:awaiting-upgrade` *before* calling `accept!`, immediately suspends socket reads (matching [`nio.clj`](../../src/clj/dao/stream/http/nio.clj) `refresh!` `OP_READ` disarm), buffers same-buffer `:rest` plus any already-queued host deliveries in order under one aggregate `:max-suffix-bytes` cap, explicitly specifies overflow/normal-head/timeout/`:early-eof?` ownership, and feeds `early-buffer` once before re-arming reads on Commit. |
| **R2-3** | High | **Resolved** | Part 1 §4: `wire/encode-head` (currently overwriting `"connection"` with `["close"]` in [`wire.cljc`](../../src/cljc/dao/stream/http/wire.cljc)) is specified to emit `Connection: Upgrade, close` whenever a final response includes an `Upgrade` header (such as `426 Upgrade Required`), preserving `Connection: close` on unrelated responses and `head-size` accounting. |
| **R2-4** | High | **Resolved** | Part 2 §1–§3: uses registered codec profiles `"dao.stream.cbor"` (`:binary`) and `"dao.stream.transit-json"` (`:text` on WS, UTF-8 length-prefixed with UTF-8 validation on `dao.stream.remote/1`), matching [`ws.cljc`](../../src/cljc/dao/stream/ws.cljc); enforces single-profile client offer and client rejection of missing/unoffered `101` selections; explicitly names a dedicated local TLS terminator after any TCP passthrough hop so `dao.stream.http.<host>` consumes cleartext TCP only. |
| **R2-5** | High | **Resolved** | Part 2 §2: enforces assembly-time capacity checks (`max-outbound-bytes >= 4 + max-value-bytes`, `outbound-high-water <= max-outbound-bytes`, `max-inbound-bytes >= 4 + max-value-bytes`), aligns `:invalid-value` / transient `:full` / hard-ceiling `:closed` outcomes with [`ws.cljc`](../../src/cljc/dao/stream/ws.cljc) `send-bounded!`, and scopes `max-pending-values`/`max-pending-bytes` strictly to pre-deposit adopter buffering while post-deposit retention follows the receiving medium's declared admission. |
| **R2-6** | High | **Resolved** | Part 2 §4: explicitly drops verbatim reuse of unauthenticated `:meet/ready` in [`remote_meet.cljc`](../../src/cljc/dao/stream/remote_meet.cljc); stamps `:meet/principal` from `:admission/principal`, binds `{:asker :target :sides {:in principal-a :out principal-b}}` at `grant-pair!` time, scopes ring access (`in`/`out` to both principals, `renewal` to holder only), and validates `:meet/principal` against `[lease-id side]` before publishing `:meet/ready`. |
| **R2-7** | Medium | **Resolved** | Part 2 §4: channel middleware stamps non-spoofable `:meet/transport` (`:udp`, `:http-upgrade`, `:ws`), and `remote-route/observe` (currently keying by `[:peer :board :incarnation]` in [`remote_route.cljc`](../../src/cljc/dao/stream/remote_route.cljc)) keys candidates by `[:peer :board :incarnation :transport]` (or separate per-transport `discovery` states) with independent refresh and freshness expiry. |

## Non-blocking implementation notes

- **Tier 1 `queued` vs. `level` check during Milestone 2**: In [`ws.cljc`](../../src/cljc/dao/stream/ws.cljc), `send-bounded!` checks current queued bytes (`level`) before adding the new payload against `:ws/max-outbound-bytes` and `:ws/outbound-high-water`, whereas [`nio.clj`](../../src/clj/dao/stream/http/nio.clj) `enqueue!` rejects when `(+ n queued) > cap`. Ensure the Tier 1 adopter applies the same high-water (`:dao.stream/full`) vs. hard-ceiling (`:dao.stream/closed`) transition consistently before `enqueue!` so an empty queue with a valid `<= max-value-bytes` record always succeeds and high-water never accidentally triggers hard-ceiling teardown.

## Verification

Static verification of `docs/design/dao.stream.http.upgrade.md` (r3, SHA-256 `1705179f49e14ec5b00663298bfeaf5e37f6e0ed53797f7ebcf9c48eb853fd82`) against `1797782356761-architect-http-upgrade-stream-review-r2.gpt-6.findings.md` and live source files (`src/cljc/dao/stream/http.cljc`, `src/cljc/dao/stream/http/wire.cljc`, `src/clj/dao/stream/http/nio.clj`, `src/cljc/dao/stream/ws.cljc`, `src/cljc/dao/stream/remote_meet.cljc`, `src/cljc/dao/stream/remote_route.cljc`). No runtime tests or builds executed. All seven R2 findings are closed; zero blocking R3 findings.
