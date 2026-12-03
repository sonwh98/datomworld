Created-GMT: 2026-12-02 16:45:15 GMT
Created-Local: 2026-12-02 23:45:15 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: Architecture Review & Second Opinion on docs/design/dao.star-standalone.md
Role: Lead System Architect
Implementers:
- Model: gpt-6.2-astra | Assigned: 2026-12-02 23:45:15 +07 | Status: active | Rationale: Independent Architect second opinion on docs/design/dao.star-standalone.md and the initial architecture/distributed-systems review findings below

Perform a read-only architecture and distributed-systems review of
`docs/design/dao.star-standalone.md` in `/Users/sto/workspace/datomworld`, and
give your independent opinion on the initial review findings below. Do not
edit, stage, or commit files.

Read first:
- `docs/design/datom.world.md`
- `docs/design/dao.star.md`
- `docs/design/dao.stream.http.md`
- `docs/design/dao.star-standalone.md`
- `src/cljc/dao/stream/http.cljc`
- `src/cljc/dao/star/router.cljc`
- `src/cljc/dao/star/driver.cljc`
- `src/jolt/dao/stream/ws/tcp.jolt`
- `src/jolt/dao/stream/ws/jolt.jolt`

Evaluate foundational invariants, ownership boundaries, explicit state and
control flow, concurrency and linearization, dynamic extension, host isolation,
macOS/Linux portability, HTTP/1.1 & SSE edge semantics, single-binary
packaging, completion criteria, and design contradictions. Distinguish
architectural defects from implementation gaps or intentionally deferred work.
Treat every finding in the initial review below as a claim to verify against
the documents and source files, not established fact.

---

## Initial Review Findings (for Second Opinion & Adjudication)

### High Severity (Blocking Architectural & Distributed-Systems Defects)

1. **Underspecified Multi-Worker Topology & Reflection Wakeup Contract** (`docs/design/dao.star-standalone.md:75-77`) — *Architectural defect*
   - **Evidence**: Each worker owns a distinct boundary incarnation, ingress, egress, and exchange judge (`:75`). In `dao.star.md` and `src/cljc/dao/star/driver.cljc:41-61,142-151`, the driver observes a single `:exchange-lease` medium for subscription grants/lapses and appends `:dao.lease/renewal` to a single `:egress` medium. The spec states replies travel to the originating boundary by exchange incarnation, but does not specify: (a) how the composition owner's router consumes $N$ ingress reflections (vs. `src/cljc/dao/star/router.cljc:42-69`'s single `:ingress`), (b) how the driver observes $N$ worker exchange-lease media and routes exchange-lease renewals back to the originating worker's egress medium, or (c) how cross-thread stream reflections wake a worker blocked in `epoll_wait`/`kevent` when the composition owner appends an egress batch. It also leaves the single composition owner's serialization ceiling unstated.
   - **Proposed correction**: Specify the per-incarnation ingress/egress/exchange-lease demux topology (keyed by `(first exchange-id)`), clarify that an ingress `gap` on worker $i$ affects only worker $i$, and specify an explicit readiness-only wakeup fd (`eventfd` on Linux, `EVFILT_USER`/self-pipe on macOS) registered on `jolt.io-poller` for cross-owner reflections.

2. **`SO_REUSEPORT` Portability & Semantics Trap (macOS vs. Linux) + Ephemeral Port `0`** (`docs/design/dao.star-standalone.md:71`, `:128`, `:130`, `:133`) — *Distributed-systems / OS portability defect*
   - **Evidence**: On Linux (3.9+), `SO_REUSEPORT` hashes incoming 4-tuples across listening sockets. On macOS (Darwin), `SO_REUSEPORT` allows multiple binds to the same port, but the kernel delivers all incoming connections to a single socket rather than load-balancing across workers—invalidating Completion Criterion 6 (`:133`, *"submit two actions naming the same occurrence through different workers"*) on macOS. Additionally, `:bind-port 0` per worker would allocate $N$ distinct ephemeral ports instead of one shared port, and closing a `SO_REUSEPORT` listener on Linux drops queued unaccepted connections.
   - **Proposed correction**: Define platform listener behavior explicitly (Linux `SO_REUSEPORT` vs. macOS shared listen socket or explicit fd distribution so Criterion 6 exercises multiple workers on both platforms) and specify port-`0` handoff (bind worker 0 first, read `local-port`, bind workers $1..N-1$ to that concrete port).

3. **Chez Scheme `fork-thread` + Blocking `epoll_wait`/`kevent` GC Deadlock Hazard** (`docs/design/dao.star-standalone.md:70-72`) — *Runtime / concurrency defect*
   - **Evidence**: Chez Scheme's threaded runtime uses a stop-the-world (STW) GC requiring all active Scheme threads to reach a safe point. A worker entering blocking `epoll_wait(2)`/`kevent(2)` via `foreign-procedure` without `__collect_safe` (or `Sdeactivate_thread`/`Sactivate_thread`) will stall or deadlock any GC triggered on another worker or the composition owner until the poll timeout expires.
   - **Proposed correction**: Require `jolt.io-poller`'s blocking wait primitive to use Chez's `__collect_safe` (or explicit thread deactivation), keeping `llhttp_execute` non-blocking and bounded on the active thread.

### Medium Severity (Protocol, Boundary Contract & Packaging Gaps)

4. **Post-Request Readability & Idle SSE Peer-Disconnect Detection** (`docs/design/dao.star-standalone.md:79`, `:97`) — *HTTP/1.1 protocol gap*
   - **Evidence**: The initial profile handles one request per socket with `Connection: close` (`:79`) and relies on `read(2) == 0` / socket error to deposit `:http/closed` (`:97`). Disarming `POLLIN`/`EVFILT_READ` after `on_message_complete` loses idle SSE EOF detection; keeping `POLLIN` armed without handling unexpected post-request/pipelined bytes risks corrupting `llhttp` state or emitting a spurious `400`.
   - **Proposed correction**: Keep `POLLIN`/`EVFILT_READ` (plus `EPOLLRDHUP`/`EV_EOF`) armed for disconnect detection only; close on `read(2) == 0`/error and reject or bounded-discard unexpected post-request bytes without re-feeding `llhttp`.

5. **HTTP/1.1 Response Framing & Seam Re-Entrancy Edge Cases** (`docs/design/dao.star-standalone.md:87-92`, `:96-100`) — *Protocol / boundary contract gap*
   - **Evidence**:
     - Encoding an empty `:write!` chunk (`""` / 0 bytes) as `0\r\n\r\n` would prematurely end a chunked response.
     - `:head!` must match `content-length`, `transfer-encoding`, and `connection` case-insensitively, reject CR/LF in headers (response splitting), enforce `Connection: close`, and omit chunking on `204`/`304`.
     - Synchronous write failure inside `:write!` during `egress-step` must return `false` (letting `dao.stream.http/perform!` in `src/cljc/dao/stream/http.cljc:244-248` claim, `:close!`, and deposit `:http/closed`) and must never re-entrantly invoke `peer-closed!`.
     - After `:end!` returns `true`, the worker must detach the exchange id from the draining socket so later drain errors only release host resources.
   - **Proposed correction**: Make these seam invariants explicit in the *`dao.stream.http` Seam Mapping* and *Backpressure and Close Detection* sections.

6. **Embedded Browser Assets (`datastar.js`) Have No Architectural Route** (`docs/design/dao.star-standalone.md:108`, `:134`) — *Architectural gap (potential Invariant 5 violation)*
   - **Evidence**: Completion Criterion 7 (`:134`) requires loading embedded browser assets, and `dao.star.md` requires `/` to serve `datastar.js`, while `src/cljc/dao/star/router.cljc:25-39` marks every path other than `/`, `/s/<token>`, and `/k/<token>` as `:unrouted`. Serving assets inside `dao.stream.http.jolt` would violate Invariant 5 and `dao.stream.http.md`.
   - **Proposed correction**: State explicitly whether embedded assets are inlined into the `/` begin document or served via a pure asset route in the `dao.star` composition above `dao.stream.http`.

7. **Missing Unitarity / Universal AST Embedding & Resolution Mechanism** (`docs/design/dao.star-standalone.md:106-109`, `:122`, `:134`) — *Contract / invariant gap*
   - **Evidence**: Invariant 7 (`:122`) and Criterion 7 (`:134`) require packaging each lowered application with its retrievable Universal AST by address or query, but *Single-Binary Packaging* (`:106-109`) only describes embedding boot files and the `yin.vm`/Scheme payload without specifying how the Universal AST datoms are embedded or resolved at runtime.
   - **Proposed correction**: Specify the embedded Universal AST artifact format and runtime query/address resolution surface verified by Criterion 7.

8. **Edge Request Handling Gaps (`SIGPIPE`, Duplicate Headers, Method Scope, `Expect: 100-continue`)** (`docs/design/dao.star-standalone.md:12`, `:50`, `:60-62`, `:79`) — *Implementation / server-engineering gap*
   - **Evidence**: Missing explicit `SIGPIPE` suppression (`SO_NOSIGPIPE`/`MSG_NOSIGNAL`, already implemented in `src/jolt/dao/stream/ws/tcp.jolt`); ambiguity on whether unsupported HTTP methods (`:12`) are rejected at the edge (`405`/`501`) or deposited unjudged per `dao.stream.http.md`; unspecified handling for repeated request header names, invalid UTF-8 bytes, and `Expect: 100-continue`.
   - **Proposed correction**: Reuse `dao.stream.ws.tcp` (extending `listen!` for optional `SO_REUSEPORT`) and define edge behavior for repeated headers, invalid UTF-8, `Expect: 100-continue`, and method admission.

### Low Severity (Clarifications)

9. **Tick & Deadline Driver** (`docs/design/dao.star-standalone.md:77`): Clarify that each owner derives its `jolt.io-poller` wait timeout from the earliest pending monotonic deadline (`jolt.io-poller/clock-ms`) across incomplete-request timeouts, drain deadlines, and explicit ticks.
10. **Foreign Memory Cleanup Verification** (`docs/design/dao.star-standalone.md:60`, `:100`): Mirror `dao.stream.ws.jolt/close-host!` so Criterion 5 deterministically asserts zero leaked fds, buffers, and `llhttp_t` structs.

### Properties Reported as Passing Review

- Layer separation & host isolation (Invariant 5): `llhttp`/TCP below `dao.stream.http`; routing/leases/`yin.vm` above.
- Synchronous C callback containment (Invariant 3): `llhttp` callbacks stay inside `llhttp_execute` and never cross into `dao.stream`.
- Explicit per-worker / per-connection state (Invariants 1 & 4): no C globals, thread-local parsers/buffers/pollers/boundary incarnations.
- All-or-failure seam admission & `:end!` custody handoff (`:100`), matching `src/cljc/dao/stream/http.cljc`.
- Observation order & explicit lineage graphs (Invariant 6): drain-before-classify, single composition owner for `session-facts`, lineage edges independent of socket/worker affinity.
- Intentionally deferred scope (`:16`): excluding HTTP/2, HTTP/3, TLS termination, reverse-proxying, and middleware.

---

## Questions for `gpt-6.2-astra`

1. For each finding (1–10) above, do you **confirm**, **refine**, or **dispute** it (including severity and classification as architectural defect vs. implementation gap)?
2. Did the initial review miss any architectural, distributed-systems, Chez/Jolt runtime, or HTTP/SSE protocol defects in `docs/design/dao.star-standalone.md`?
3. What concrete minimal spec amendments do you recommend before promoting `docs/design/dao.star-standalone.md` from `Proposed` to buildable?

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: codex
Session-ID: <exact Session-ID>

Then report: severity | file:line | invariant/evidence | recommended correction (plus your disposition on findings 1–10 and any new findings). Also confirm the requested properties that passed review.
