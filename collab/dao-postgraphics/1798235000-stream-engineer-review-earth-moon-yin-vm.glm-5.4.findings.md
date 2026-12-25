# DaoStream & Protocol Engineer Review — `yin.vm` Earth/Moon (Post-R1 Hardening)

Static review only; nothing was executed, so each finding below is by inspection. No P0 or P1 found.

## P2 — Moderate

**1. UCF lift/lower only works when the receiver shares the sender's rings; every migration test does so.**
- The lift carries the sender's host cursor verbatim, ring uuid included (`src/cljc/yin/vm/ucf/rows.cljc:1626-1629`). The lower installs it as-is (`rows.cljc:2407`), and the default `attach!` hands back any local handle keyed by logical identity, with no cursor check (`src/cljc/datomworld/demo/earth_moon_vm.cljc:634-643`).
- On a fresh ring (`host/ring 64`, as `open-connection` builds) that reads as `:dao.stream/cursor-mismatch` (`src/cljc/dao/stream/ringbuffer.cljc:110`). The engine raises `Stream read failed` (`src/cljc/yin/vm/engine.cljc:2277-2281`), and it does so after the triggering fact was already appended (`earth_moon_vm.cljc:762-763`).
- All three migrations lower onto the sender's own `:facts`/`:requests` (`test/datomworld/demo/earth_moon_vm_test.cljc:280-285, 417-422`; `earth_moon_host_test.cljc:1212-1219`).
- `attach-vm-connection` defaults `:request-cursor` to oldest (`src/cljc/datomworld/demo/earth_moon_host.cljc:123-124`). On a shared ring that replays every retained, already-interpreted request (a duplicate `open`); the host test avoids it by reusing h1's cursor.
- Pending work is not re-driven after lower. `:vm/render-pending?` survives the lift (`earth_moon_vm.cljc:316-317, 330-331, 442`), so a session lifted mid-render never renders again on a receiver whose host did not issue that render.
- `extract-session-state` inspects only `(first (:wait-set machine))` (`earth_moon_vm.cljc:509`); any other entry order yields a nil state and an inert host.
- The register/stack lower needs the sender's `:semantic-template` out of band, and a nil one is unvalidated (`earth_moon_vm.cljc:630-633`).

Required: either fail fast in `lower-session` when the attached handle cannot honor the carried cursor, or re-anchor explicitly and document "same logical stream only". Default the request cursor to newest, add a fresh-ring migration test and a mid-flight one, and state the in-flight-request rule.

**2. `pump-requests!` settlement is not failure-isolated** (`earth_moon_vm.cljc:766-790`). Triggers are narrow today, but each one unsettles replies or bricks the session.
- `on-raw-reply` runs outside the `try` (776-784) and before `publish-fact!` (785). A throwing callback, such as `session/textures` on a `:failed` or mis-sized asset (`src/jolt/datomworld/demo/earth_moon_host_vm.jolt:67-73`, `earth_moon_session.cljc:13-26`), aborts the pump with that reply unsettled.
- The whole batch is drained before `doseq` (773-775), so any throw drops the remaining siblings while the cursor has already advanced.
- `publish-fact!` appends before stepping (762-763). If the step throws, the cursor never advances and every later `publish!` re-reads the same fact and throws again, including `:earth-moon/close`. One trigger: a manual command that `session/request` rejects (`earth_moon_vm.cljc:371-375`, `earth_moon_session.cljc:58-67`). The `:session` driver rejects the same call before emitting (`earth_moon_host.cljc:308-309`).

Required: wrap callbacks, publish each reply as it is produced, and settle before any throw.

## P3 — Minor

- **Linearized loop is not total over `stream/next!` values** (`earth_moon_vm.cljc:57-59`). `nil` on `:end` falls to the `case` default in `session/consume` and the loop spins under unbounded fuel (`yin/vm/ucf/holder/kernel.cljc:62-64`), hanging the host thread. Unreachable today only because closed facts reject appends.
- **Stage liveness gaps.**
  - `:vm/oracle-stage :oracle-render` has no exit when the oracle render replies `:skipped` or anything else non-failed (`earth_moon_vm.cljc:341-354, 426-428`); callers surface it only as "did not produce capture".
  - `:window-oracle? true` plus `:frames` without `:auto-close?` freezes rendering after `:done` (386-392, 443), while the `:session` driver keeps animating (`src/clj/datomworld/demo/earth_moon_jvm_swing.clj:291-292`).
- **Web VM teardown.**
  - `stop-vm!` has no `try/finally`; a throw from `host/stop!`'s pump skips GPU, timer and listener cleanup (`src/cljs/datomworld/demo/earth_moon.cljs:402-406`).
  - Async WebGPU failures go `gpu-fact!` → `stop!` without settling the owning render (`cljs:261-278`), so `:vm/failed-reply` is recorded on JVM only.
- **Sanitizer is silently lossy rather than fail-closed for commands.** A non-map `:args` becomes `{}`, nested binary is stripped and the request goes out mangled (`earth_moon_vm.cljc:239-243`). Any map without a known `:fact` is projected as a reply (245-246). Manual mode only.
- **`swap! vm* step-vm` performs stream appends inside the swap function** (`earth_moon_vm.cljc:763`). A retry under contention would duplicate puts; safe only while stepping stays single-threaded.

## Verified

| Area | Result |
|---|---|
| `:stream/cursor` / `:stream/next` / `:stream/put` lowering and park | Pass (`earth_moon_vm.cljc:45-79`). Put-park is unreachable on an evict-oldest ring; overflow surfaces as a `:gap` throw (751). |
| Epoch gating | Pass. Stale replies retire via `reply-for-pending?` (`earth_moon_vm.cljc:296-301, 330-331`); `:yin-vm` `surface!` supersedes each pending read once (`earth_moon_host.cljc:347-359`). |
| Machine-data boundary | Pass. Config checked at 539-541, facts sanitized and checked before `emit!` (758-762); the kernel uses the same predicate (`yin/vm/debruijn/register.cljc:505-507`); primitives close over no atoms. |
| Close | Pass. `close-connection!` is nested `try/finally` and CAS-idempotent (`earth_moon_host.cljc:162-187`); Jolt `close!` likewise (`earth_moon_host_vm.jolt:138-151`). |
| Submission ownership across resize | Pass. `:vm/render-pending?` survives the bump until the in-flight render settles; web `gpu-busy?` guards both drivers (`cljs:299-308`). |
| Jolt failed-reply settle-before-throw | Pass for interpret exceptions (`earth_moon_host_vm.jolt:59-83`); `pump!` closes streams before the deferred throw (`earth_moon_host.cljc:232-241`). |
| Bounded input | Pass. Jolt 256 with ordered carry-over (`earth_moon_host_vm.jolt:103-127`); web queue flushes per tick and per discrete event (`cljs:438-466`); contacts tracked incrementally (`earth_moon_vm.cljc:699-732`). |

VERDICT: APPROVE-WITH-NOTES
