**Context.** Static review only — no tests were run (read-only session). The worktree was being edited by another session while I read it (02:34–02:36), so every finding below is against the hash-stable snapshot at 02:47–02:58 (`native.clj` f46c7d1a, `earth_moon_host.cljc` 4ccc81bc, `earth_moon_jvm.clj` 096beb2e, `earth_moon.cljd` feea631c). All five scope items were read in full at that snapshot.

## P2 — moderate

**1. A pending pass or readback has no terminal path except `submitted`/`refused`/`lost`, and no total age bound.**
- `earth_moon_host.cljc:400-437` and `:473-508` match no branch for `acceptance-unknown`, `execution-failed` or `closed`; every turn ends in `{:status :pending}`.
- Scenario: a contained native PANIC (rc −99) in `submit_batch` for the pass. `batch_abi.cljc:106-110` emits `dispatched` + `acceptance-unknown` with no `lost`, and the boundary parks the request at `:unknown` (`boundary.cljc:1349-1352`).
- Result: the request never settles, `on-render-failure` never fires, and the window freezes while spending an 8 ms poll every tick. A readback whose map callback never fires behaves the same.
- For comparison, `send-sync!` times out (`:328-331`) and the headless path has a 5 s bound (`:697-702`, `:727-732`); the windowed path has neither.
- Fix: fail on those terminal classes, and/or settle `:failed` once a pending entry exceeds a maximum age.

## P3 — minor / nit

- **Nested close reports `:failed`.** `native.clj:219-220` returns `:failed` while `closing?` is set, so the `[:device]` teardown raised from the boundary's own `closed` transition (`boundary.cljc:1497-1504`) records `:failed` and `teardown-proven` is never emitted. Jolt/Dart answer `:ok`. Return `:ok` when the lifecycle is already `:retired-pending-drain`/`:closed`.
- **"Already closed" (rc −2) is a dead end.** In `:open`, `native.clj:230-232` fails permanently and never drains; `cleanup-context!` (`:132-134`) also skips the drain. The native `retired` entry then leaks toward the 64-context registry cap. Treat −2 as already retired and drain.
- **Capacity and drain bounds.** `native.clj:203-207` stores the native size hint before `check-capacity` validates it, so an oversize hint throws on every `turn!` until close. The close drain loop (`:238-246`) has no iteration bound, unlike `drain-context!` (1024).
- **`facts-admission` keys are partly inert.** `earth_moon_host.cljc:195-201` declares `:retention`, `:max-entries` and `:max-retained-bytes`, but only the two byte ceilings are enforced (`boundary.cljc:110-117`). Retention rests entirely on the cooperative sweeps (`:236-286`) over the bare atom sink (`earth_moon_batch_core.cljc:41-51`).
- **Deadline starts before `append!`.** `earth_moon_host.cljc:300-303` computes the deadline first, yet `append!` dispatches synchronously and can block (first-pass pipeline compile), eating the poll budget.
- **Timeouts leave pending state set.** `earth_moon_host.cljc:697-702` and `:727-732` throw without clearing `:pending-pass`/`:pending-readback`; every other failure branch clears it. Latent today because the JVM exits on failure.
- **Readback failure reported as a skip.** `earth_moon_host.cljc:572-574` and `:593-595` settle `readback-failed` for a current frame as `:skipped`, with no `on-render-failure`. The docstring at `:544-550` says `:failed`.
- **Retry after a failed close is half-supported.** `exchange!` closes both Boundary 1 rings regardless of outcome (`earth_moon_host.cljc:129-130`), so a `:earth-moon/close` retry throws "stream rejected payload"; only `host/close-device!` directly can retry. Related nit: `reply!` (`:83`) returns the session's previous `:reply` when the new one was discarded.
- **CLJS first-command rejection wedges rendering.** `earth_moon.cljs:116-126` sets `:pending` before `append!`; a non-ok first append inside `gpu-render!` (`:237-243`) leaves it set, so the `render!` gate at `:287-288` blocks forever. Later `send!` calls are covered by the `gpu-fact!` catch.
- **JVM diagnostics.** `earth_moon_jvm.clj:330-331` closes inside `finally`, so a close error masks the primary failure. `:341-344` prints only `ex-message`, dropping the `:facts` ex-data.
- **Lost tick.** `earth_moon_jvm.clj:239-242` issues nothing after `:completed`, so a frame spanning two ticks costs three.
- **`open-gpu!` on JVM is mock-only.** `wgpu.cljc:127` passes `{}`, so `:wgpu-rs`/`:headless` are `not-found` on the JVM while selectable on Jolt/Dart. Document it or gate on `native/available?`.
- **Load failures are silent.** `native.clj:24-30`, `:49-50`, `native_ffm.clj:108-109`, `:256-257` and `native_jna.clj:144-145` swallow the cause; only "unavailable {path}" survives. Record it for diagnostics.
- **Per-frame cost on the JVM (unmeasured).** Each frame pays pure-Clojure base64 (`base64.cljc:39-137`) plus two regex validations of the multi-MB fact (`boundary.cljc:1397`, `base64.cljc:93`). Worth measuring against the "60 Hz" claim in `earth_moon_jvm_swing.clj:91`.

## Verified against the checklist

- **Boundary 1:** the cap-64 rings are drained on every publish, and a lag beyond 64 surfaces as `:gap` → thrown, never silently skipped. Superseded reads are removed before the epoch bump, reissued in the new epoch, and late replies are dropped by `asset-reply!` (`earth_moon_host.cljc:86-94`). Stale-epoch render replies are discarded by `consume`.
- **Boundary 2:** refs commit only on `submitted`. Originating-frame attribution, stale-epoch/resize discard, deferred failure settlement and close-error propagation each have a direct test. Idle facts stay at 0 after 1,000 commands, and diagnostics are capped at 16. The 8 MiB ceiling is consistent with the boundary's `limit-readback` (1024² clamp → ~5.6 MB fact).
- **Native lifecycle:** no double close on any path. `:retired-pending-drain` resumes polling without re-calling `:close`, and a third close is a no-op. Init failures close and drain while rethrowing the original. `u32`/`u32` reads use `Integer/toUnsignedLong` with a `written > cap` guard, lengths are bounded by `alength`, and zero-length slices are safe. All of this is covered in `native_clj_smoke_test.clj`.
- **`wgpu.cljc`:** conditional order is `:jolt → :cljd → :clj → :cljs`, so Jolt and Dart select their own arms. The CLJD branch in `earth_moon_host.cljc` also holds under `#{:cljd :clj}`.

## Behaviour and parity notes

- `earth_moon_session.cljc:92` now honours `:drag-action` from the open request (it was hard-coded `:orbit`), so the Dart and browser demos switch to scrub. `:116` epoch-gates `:earth-moon/stop`. Hosts that omit the key keep orbit.
- Dart/Jolt `close-context!` still null the handle before draining, so only the JVM has a retryable drain. That is pre-existing, not part of this change.

VERDICT: APPROVE-WITH-NOTES
