Completed-GMT: 2026-11-28 17:27:40 GMT
Completed-Local: 2026-11-29 00:27:40 +07

# Fix-confirmation review — `docs/design/dao.postgraphics.wgpu.md` (r4) transport swap

**Verdict: T1–T8 and §3.5 are CONFIRMED; the transport abstraction itself is sound. Not ready for sign-off: the fix round introduces one Medium defect (failed-write resource poisoning, N1) plus two Low clarifications (N2, N3). N1 is one paragraph plus one test gate away from sign-off.**

Scope verification: I diffed the current file against the fixer's pre-fix baseline `/tmp/wgpu-before-transport-swap.md`. §1 and §§4–6 are byte-identical, §5 is identical, and the 14 removed / 55 added lines touch only §2, §3.1–§3.5, §7.1, §9-W2, and §10.1. The file is untracked, so this is the only available byte-level baseline.

## T1–T8 matrix

| # | Required fix | Verdict | Evidence |
|---|---|---|---|
| **T1** | Effects-out and GPU-outcomes FIFO/lossless within `:device-epoch` (or gap → epoch loss → frame-skipped + reset + re-mint); exhaustive `append!` handling | **CONFIRMED** | `dao.postgraphics.wgpu.md:202-203` (both stateful lanes FIFO, no unrecovered mid-stream loss; "gap is epoch loss"); `:207-208` (ringbuffer evicts/never `:full`; any stateful-reader gap is epoch loss); `:215-218` (all outcomes: ok/full/retry?/closed/transport-error/invalid-value/refused/unrecognized/blocked/end/gap; abort once; reset + re-mint from retained bytes); `:110-111`. Outcome vocabulary matches `dao.stream.md:107-128,579-604`. |
| **T2** | Demote `:wgpu/poll` from per-tick outbound effect to handler driver step; keep only as optional flush/test effect | **CONFIRMED** | `:107` (step 2 is `stream/next`; handler's driver calls `jolt_wgpu_poll(ctx,0,...)`; no per-tick effect); `:149` (marked optional flush/test only); `:212`; `:499`. The old "drain async GPU events via `:wgpu/poll`" sentence is gone (verified against baseline). |
| **T3** | FIFO effects-out + `:req/id` dedup; same-tick pipelining of create→write→submit; failed earlier effect → dependents Phase 2 `-2` | **CONFIRMED** (with N1 caveat) | `:125` (dedup before Rust); `:189` (pipelining, presentation awaits outcome); `:207` (stream-order execution, dedup, failed creation unregistered → Phase 2 `-2`); `:494` (old contradictory "may only be appended after `:wgpu/ok`" removed). *The added failed-write branch at `:207` is not backed by §5.6 — see N1.* |
| **T4** | Payload ceilings vs single-mip uploads; chunked buffer writes; datagram ~1.2 KB | **CONFIRMED** | `:153`, `:221-222`. Cross-checked real limits: `dao.stream.ws.md:326-331` (`:ws/max-frame-bytes`); `dao.stream.remote.md:624-637` (1200 B datagram, 64 KiB `:dao.stream.udp/max-message-bytes`); `dao.stream.datagram.md:168`. |
| **T5** | `:ack-timeout-ms` against `:surface/tick :timestamp-ms`, never ambient clock; disconnect recovery; remote lag `ceil(RTT/tick)` + coalescing | **CONFIRMED** | `:89` (tick deadline, no ambient clock); `:217` (ack-start-ms, initial-tick wait, expiry on next observed tick, no hidden timer); `:218` (abort once, disconnect, bumped-epoch ready, reset/re-mint); `:223` (`max(1, ceil(RTT / tick_interval))` + frame-skipped coalescing); `:497`. |
| **T6** | Signals share retain-and-retry queue (never dropped); geometry precedes pointer envelopes | **CONFIRMED** | `:90` (amends `emit-signal!`; six signals retained); `:100` (geometry before pointer packets even on `:full`); `:205`, `:209` (queue exhaustion stops production, never drops; per-destination FIFO). |
| **T7** | Events-in FIFO (or seq/epoch-bump); CBOR mandatory for serialized `:wgpu/*` effects | **CONFIRMED** | `:157` (FIFO choice stated with rationale, including `:req/id = 0` reconfigures); `:203` (FIFO orders same-epoch reconfigures); `:153`, `:221` (CBOR mandatory; transit-json excludes host byte arrays). Verified `dao.stream.cbor` is a real profile and the Transit domain excludes byte payloads: `dao.stream.ws.md:577-587,699-712`. |
| **T8** | Separate reader/writer surfaces; zero-copy, 1-tick turn-around, ≤2 ms labeled in-process-ringbuffer-only | **CONFIRMED** | `:61` (distinct `IDaoStreamReader`/`IDaoStreamWriter` per channel); `:193`; `:223` (three optimizations explicitly in-process-only); `:497` (1-tick minimum, not delivery guarantee); `:593` (W2 budget scoped to in-process ringbuffer). Protocol names verified in `src/cljc/dao/stream/*.cljc`. |
| **§3.5** | Five-channel obligations, poll demotion, exhaustive append/ack/disconnect, codec/size ceilings, in-process-only list | **CONFIRMED** | `:191-223`: five-row table `:199-205`; poll demotion `:211-212`; exhaustive rules `:214-218`; codec/size `:220-222`; in-process-only `:223`. The one deviation from the draft — FIFO events instead of an epoch bump — is the draft's own alternative and is consistent with `:157` and `:218`. |

## New-defect scan

**(a) T2 poll demotion vs §4.2 `:blocking` poll and W0a headless gates — no defect.**
§4.2 row 18 (`:288`) keeps the ABI symbol; `:blocking` is a `jolt.ffi` collect-safety annotation, not a promise to block, and the driver calls it with `wait=0`. §8.2 (`:555`) says all four `:blocking` defcfns are collect-safe and return. W0a headless probes are Rust cargo tests under `native/jolt-wgpu/probes/` (`:243`, "cargo tests; no Scheme") using the feature-gated `jolt_wgpu_test_readback` symbol (`:292`), so they never depended on the old per-tick `:wgpu/poll` stream effect; W1 is GPU-free and W2 uses autonomous deposit (`:593`). *Wording nit only:* `:107` says "Blocking explicit test polls … never the SDL tick thread" while the tick-thread driver calls the `:blocking`-annotated poll with `wait=0`; say "polls with `:wait? true`" to avoid the misread.

**(b) T3 pipelining vs the two-phase `-2` path — creation path correct; NEW Medium defect in the write path.**
- Failed **creation**: ID not registered → §5.6 Phase 2 "unknown → `-2`" (`:416`) — consistent.
- **N1 (Medium, new):** `:207` adds "a failed resource-affecting write likewise makes that resource unavailable to dependent commands, so stale upload contents cannot render as success." That clause is absent from the pre-fix baseline and has no implementing rule: §3.1 (`:124`) defines `-2` only for destroyed/prior-epoch IDs; §4.4 (`:308-324`) has no upload-failure state; §5.6 Phase 2 (`:416`) checks existence/kind/epoch/bounds only. An existing buffer with a failed upload therefore still validates and can submit, rendering stale or partially written contents. This is reachable with the newly blessed chunked `:wgpu/write-buffer` path (`:153`, `:221`). *Fix:* specify a poisoning/tombstone transition (a failed write makes dependent commands resolve `-2`, or unregisters the resource) in §3.1/§5.6, and add a W1/W2 fixture: failed chunked write → dependent submit `-2`, no render.
- **N2 (Low, new wording):** `:207` says a deduped retry "replays the prior outcome." For `:wgpu/submit-frame` the only success outcome is the asynchronous `:wgpu/frame-presented` (§3.2 `:148`); before it exists there is no prior outcome to replay. Define the duplicate case as "drop the duplicate and let the in-flight fact arrive," not a synthetic `:wgpu/ok`. Duplicate acks are already idempotent (`:87`).

**(c) Headings, cross-references, record sizes — no defect.**
- 41 headings, consecutively numbered; §3.5 sits between §3.4 and §4 (`:191`).
- §§4–6 byte-identical to the pre-fix baseline (independently diffed); §5 identical. All sizes recompute: cfg 16; cmd header 12; opcodes 42/2/26/18/10/18/19/14/19/18/14/18; context 24, texture 24, view 16, sampler 14, capabilities 37, surface blob 32; poll header 14 and records 14/27/18/`20 + msg_len`. No byte-count line changed.
- Cross-references all resolve: `:61`, `:107`, `:153`, `:157`, `:189`, `:494`, `:497`, `:593` → §3.5; internal §3.5 refs `:201`→§2.1-3, `:205`→§2.1-5, `:207`→§3.1, `:218`→§7.1/§3.1, `:221`→§3.2, `:223`→§3.4.
- *Additional Low clarification (N3):* §4.2 (`:326`) has retries mint a fresh `:req/id` per acquisition attempt, while §2.1-3 (`:87`) matches the ack on `:req/id` and §3.5 (`:215`) forbids a new ID only for the same *append* retry. These are different layers, but the doc never says the terminal updates its pending submission's expected `:req/id` on a re-attempt; otherwise the new ack deadline (`:217`) can expire and emit a spurious frame-skipped for a frame that was actually presented. One sentence distinguishing "append retry" from "acquisition re-attempt" closes it.

## Remaining corrections

1. **N1 (Medium, required):** define the failed-write resource state and its `-2` behavior in §3.1/§5.6; add the W1/W2 fixture.
2. **N2 (Low, recommended):** define deduped async-submit handling as drop-duplicate / let the original fact arrive.
3. **N3 (Low, recommended):** distinguish append retry from acquisition re-attempt and state that the pending submission's expected `:req/id` is updated on a re-attempt.

## Final verdict

The design is transport-agnostic at the API and contract level: all eight couplings are closed, the five-channel obligations are present and internally consistent, poll is correctly demoted, outcome handling is exhaustive, and the codec/size/in-process-only boundaries are explicit. **Not ready for sign-off until N1 is specified**; N2 and N3 are clarity fixes. Fix N1 and the transport-swap round can be signed off.
