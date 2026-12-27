# DaoStream Portable HTTP/1.1 & SSE Server

Status: Proposed.

Subordinate to [`datom.world.md`](./datom.world.md) and [`dao.stream.http.md`](./dao.stream.http.md).

## Overview

This document specifies a zero-dependency, application-agnostic HTTP/1.1 and Server-Sent Events (SSE) server architecture over `dao.stream.http` across all supported hosts: **JVM, JS (Node.js), Dart, and Jolt**.

All HTTP/1.1 wire parsing, RFC 9112 framing validation, and response encoding live in one pure, portable `.cljc` module (`dao.stream.http.wire`, planned at `src/cljc/dao/stream/http/wire.cljc`), mirroring `dao.stream.ws.upgrade` and `dao.stream.ws.rfc6455`. **Host differences exist strictly at the thin raw-TCP host effect boundary** (`dao.stream.http.<host>`), which owns non-blocking sockets, bounded write buffers, and event-loop/thread scheduling. Browsers have no TCP listener (`dao.stream.http.md`, *No privileged node*), though `dao.stream.http.wire` itself remains portable across all four hosts.

Because the server knows nothing about any application protocol above `dao.stream.http`, it can run standalone for REST/JSON/EDN APIs, static/embedded assets, webhooks, health endpoints, custom streaming feeds, or as the HTTP/SSE stream substrate for [`yang.html`](./yang.html.md) (including [`dao.star-standalone`](./dao.star-standalone.md)).

Out of scope at the wire edge: HTTP/2, HTTP/3, TLS termination, general reverse-proxying, streamed request-body uploads, and nested callback middleware stacks.

---

## Architecture

The server preserves a strict three-tier separation where **only the raw-TCP host effect edge varies by host**:

```
+-------------------------------------------------------------------+
|  Application & Stream Interpreters (Portable .cljc)               |
|  - Pipeline interpreters (auth, routing, CORS, rate limiting)     |
|  - Optional composition-owned exchange judge per incarnation      |
|  - Peer observers (logging, metrics, audit, dao.space.index)      |
|  - Peer views & handlers (e.g., yang.html, APIs, static assets)    |
+-------------------------------------------------------------------+
         ^ ingress stream                     | egress stream
         | (:http/request, :http/ended, :http/closed)      | (:http/head, :http/chunk, :http/end)
+-------------------------------------------------------------------+
|  dao.stream.http (Portable .cljc Core)                            |
|  - accept!, peer-closed!, egress-step, close-exchange             |
+-------------------------------------------------------------------+
         ^ socket seam (:head! :write! :end! :close!)
         |
+-------------------------------------------------------------------+
|  dao.stream.http.<host> (Thin Host Effect Edge)                   |
|  - Jolt: dao.stream.ws.tcp + owner-local readiness               |
|  - JVM:  java.nio.channels Selector/ServerSocketChannel (or jvm)  |
|  - JS:   Node.js net.Server / net.Socket                          |
|  - Dart: dart:io ServerSocket / Socket                            |
|  - Owns descriptors, bounded write queues, deadlines & wakeup     |
+-------------------------------------------------------------------+
         ^ pure host bytes (dao.host.bytes / dao.host.text)
         |
+-------------------------------------------------------------------+
|  dao.stream.http.wire (Portable .cljc: JVM, JS, Dart, Jolt)       |
|  - Incremental RFC 9112 HTTP/1.1 parser & response wire framer    |
+-------------------------------------------------------------------+
```

1. **Portable wire layer (`dao.stream.http.wire`)**: Pure HTTP/1.1 request parsing, validation, and response framing shared verbatim by every host. Malformed or over-limit requests are answered `400`, `413`, `414`, `417`, `431`, `501`, `503`, or `505` at the host edge and never deposited into the ingress stream.
2. **Host effect edge (`dao.stream.http.<host>`)**: The sole host-specific layer. Translates non-blocking TCP readiness into `wire/feed` calls and flushes `wire/encode-*` bytes under bounded write queues, deadlines, and the synchronous four-function socket seam.
3. **Boundary core (`dao.stream.http`)**: Portable `.cljc` across all hosts. Owns no sockets and knows no HTTP library; mints exchange ids, deposits `:http/request`/`:http/ended`/`:http/closed`, and drives effects through the socket seam.

---

## Portable HTTP/1.1 Wire Core (`dao.stream.http.wire`)

HTTP/1.1 request parsing and response framing are implemented once in pure, portable `.cljc` (`src/cljc/dao/stream/http/wire.cljc`) over `dao.host.bytes` and `dao.host.text`, with zero C parser dependencies or host-specific I/O:

- **Explicit per-connection value state**: Each accepted TCP connection holds an immutable parser map `(wire/parser limits)` and, once `:head!` succeeds, a response framer map. There is no hidden global state and no foreign parser allocation to free.
- **No callbacks**: `(wire/feed state chunk)` is a pure step function returning `[state' result]` (`nil` for need-more, `:complete`, `:refused`, `:discarded`, or `:overflow`). Nothing invokes closures or deposits onto a `dao.stream` behind the polling owner's back.
- **Configurable method allowlist**: `wire/parser` accepts an optional `:allowed-methods` set (valid RFC 9110 tokens; unknown methods answer `501`, non-token methods answer `400`). Compositions decide routing and authorization; narrow profiles like `dao.star-standalone` restrict `:allowed-methods` to `GET`, `POST`, and `DELETE`.
- **Strict RFC 9110 / RFC 9112 incremental request validation**:
  - Accept origin-form targets (`/` prefix, visible ASCII, no `#` fragment) bounded by `:max-target-bytes` (`414` on overflow). Deposit `:http/path` as received. Percent-decoding belongs to a composition projection.
  - Require strict CRLF (`\r\n`) everywhere (bare CR or LF is `400`), single-SP request-line delimiters, `HTTP/1.1` (other HTTP versions receive `505`), RFC 9110 token field names with no whitespace before `:`, and no obs-fold.
  - Before normalizing header names into a map, require one valid `Host`, reject duplicate singleton headers (`Host`, `Content-Length`, `Transfer-Encoding`, `Content-Type`, `Authorization`) and conflicting framing, join other repeated header values with `, ` (`; ` for `Cookie`), and accept only a single valid `Content-Length` or a sole `chunked` transfer coding.
  - Reject trailers, invalid text encodings/control characters in decoded request fields, and malformed framing with `400`. Preserve body octets verbatim as host bytes.
  - At header completion, emit `100 Continue` for `Expect: 100-continue` (case-insensitive) and read the bounded body. Reject other expectations with `417` before waiting for the body.
  - Enforce incremental caps on head bytes (`431`), body bytes (`413`), total wire bytes including chunk metadata (`413`), chunk-size line bytes (`400`), and parser work per turn.
- **Post-completion pause & half-closed requests**:
  - The initial profile handles one request per socket and advertises `Connection: close`, including after a streaming/SSE exchange ends.
  - Pause the parser at first completion. Discard any same-buffer suffix and later input within a cumulative `:max-suffix-bytes` cap, closing on overflow (recording one `:http/closed` for an open exchange). Keep read interest until clean FIN, then disarm reads and preserve the response path (so half-closed `GET` requests receive their full response). Never parse or answer a second request. Idle streaming exchanges without definitive failure remain subject to their exchange lease.

---

## Host Effect Boundary Matrix

Every listening host implements the same `dao.stream.http` seam and wire-edge semantics using only its native raw-TCP and event-loop primitives (no third-party HTTP servers, no Ring dependency, no C parser):

| Host | Effect Edge Namespace | Raw-TCP / Readiness Substrate | Concurrency Model |
|---|---|---|---|
| **Jolt** | `dao.stream.http.jolt` | `dao.stream.ws.tcp` + `wait-ready` (one fd per wait) / `poll(2)`, proposed per-owner kqueue/epoll for workers | Single listener owner + `fork-thread` workers (or 1-worker direct) |
| **JVM** | `dao.stream.http.nio` (alongside existing `dao.stream.http.jvm`) | `java.nio.channels.Selector` + `ServerSocketChannel` | Single selector or listener owner + NIO worker threads |
| **JS (Node.js)** | `dao.stream.http.node` | `net.createServer` / `net.Socket` (non-blocking `write` + `drain`) | Single event-loop owner (direct handles) |
| **Dart** | `dao.stream.http.dart` | `dart:io` `ServerSocket` / `Socket` (non-blocking bounded queue) | Single event-loop owner (direct handles) |

On callback-driven runtimes (Node.js `net.Socket`, Dart `Socket`), host socket events (`data`, `drain`, `end`, `error`, `close`) are confined strictly inside the host effect edge: they update connection buffers and readiness state and never cross the `dao.stream.http` boundary except through `accept!` and `peer-closed!` on the owner turn.

On the JVM, `dao.stream.http.nio` is a direct, zero-dependency replacement for the existing `http-kit`-backed `dao.stream.http.jvm` edge, providing explicit bounded write buffers and backpressure instead of `http-kit`'s opaque send buffering. Removing `http-kit` from `deps.edn` altogether remains separately gated on migrating the JVM WebSocket transport (`dao.stream.ws`) off `http-kit`.

---

## Listener, Worker & Non-Blocking I/O Model

- **Cross-platform listener & fd handoff**: On multi-worker hosts (Linux and macOS Jolt; optional multi-selector JVM), one owner binds a non-blocking listener and publishes its actual port (including for port zero) once all workers are ready. It assigns accepted descriptors round-robin across workers with available capacity through bounded handoff queues, skipping full workers so one saturated worker does not stall healthy ones. Successful enqueue transfers sole custody to the worker; reserve capacity before accepting. Only when no worker can accept a descriptor does the listener retain any pending descriptor and disarm listener interest until a worker signals capacity, then retry before accepting again. Close the pending descriptor on stop. Partial startup unwinds acquired resources; shutdown stops accepts and drains or closes every queued descriptor.
- **Per-worker isolation**: Each worker runs its own poller on its own OS thread (or event loop) and owns its connections, `dao.stream.http.wire` state, buffers, boundary incarnation, and any composition-installed exchange judge (above in dependency: the core knows no lease; each judge is stepped by the boundary owner on its own turn). Tag readiness with the connection generation and ignore stale reports after descriptor reuse. Multi-worker Jolt requires a new per-owner kqueue/epoll API to create, arm, disarm, wake, perform a timed `:blocking` wait, and release. The process-global fiber poller cannot provide this isolation. On Jolt, blocking poll must use a collection-safe foreign call (`__collect_safe`) or equivalent thread deactivation, with foreign-stable arguments throughout the wait.
- **Cross-owner mailboxes & wakeups**: Single-owner compositions wire ingress, egress, and lease handles directly. The host edge provides a bounded mailbox per source/receiver pair, distinct from a remote `ReflectionHandle`, with exactly one producer per mailbox and handoff queue. The producer publishes immutable sequenced batches, marks loss with `gap`, and publishes `end` on shutdown or reports transport failure. On gap recovery, triggered explicitly by a `gap` answer from the mailbox to its producer (never a callback), the boundary owner publishes an immutable inventory snapshot `{:http/inventory <set-of-open-exchanges> :http/cursor <ingress-cursor>}` on the ingress mailbox before subsequent events; other readers ignore it. Each receiver owns a pollable wake source (kqueue `EVFILT_USER` or Linux `eventfd`). Publish before signaling the receiver's pollable wakeup in either direction; the signal conveys readiness only. Drain notifications, recheck queues, then sleep only if empty with notification armed.
- **Turn scheduling & ticks**: Poll immediately for runnable work, otherwise until the earliest monotonic request, drain, or tick deadline. On waking, each owner supplies due judges and responders an explicit millisecond tick on its own tick stream at current monotonic time, coalescing overdue ticks.
- **Admission**: The adapter passes a complete request and its private seam to `accept!`. Retain the id on `:http/accepted`. Answer `:http/full` or `:http/stopped` with `503` and `:http/too-large` with `413`. On `:http/gone` the core has already closed the seam. Bound pre-admission sockets and incomplete-request lifetimes as well as headers, target, and body.

---

## `dao.stream.http` Seam Mapping & Backpressure

Each host effect edge (`dao.stream.http.<host>`) delegates formatting and framing validation to `dao.stream.http.wire` and implements the four-function socket seam expected by `dao.stream.http`:

| Seam Function | Host Effect Edge Implementation (over `dao.stream.http.wire`) |
|---|---|
| `:head!` `(fn [status headers])` | Calls `wire/encode-head` to validate and format the HTTP/1.1 status line and headers, then enqueues the resulting bytes into the connection's non-blocking write buffer. |
| `:write!` `(fn [chunk])` | Calls `wire/encode-chunk` (handling UTF-8 strings or host bytes, empty no-ops, fixed-length bounds, and chunked framing) and enqueues the resulting bytes into the connection's write buffer, arming host writability (`POLLOUT`/`EVFILT_WRITE`, NIO `OP_WRITE`, Node `drain`, or Dart flush) if the kernel/runtime buffer is full. |
| `:end!` `(fn [])` | Calls `wire/encode-end` (rejecting premature fixed-length end, emitting `0\r\n\r\n` for chunked responses), enqueues the final bytes, detaches the exchange id, and marks the connection to close once the write buffer drains. |
| `:close!` `(fn [])` | Idempotently unregisters/destroys the socket handle, closes it, and releases per-connection buffers and wire state. |

### Response Framing Rules (`wire/encode-*`)

Validate the entire head before enqueue. Accept final statuses `200`–`599` (`101` Upgrade is out of profile) and valid field names and values without CR/LF or control characters. Match names case-insensitively, reject duplicate or conflicting framing, and replace any caller-supplied `Connection` header with `Connection: close`. For `204`, `205`, `304`, and `HEAD` responses, suppress body and chunk framing (omit `Content-Length` for this profile). Otherwise, a present `Content-Length` selects fixed-length framing and its absence selects chunked framing. Reject unsupported transfer codings, nonempty bodyless writes, fixed-length overflow, and premature end. Empty writes succeed without bytes. Only `:end!` emits a chunk terminator.

### Backpressure & Close Detection

- **Non-blocking writes**: `:head!` and `:write!` never block the owning thread/loop. If the socket cannot accept all bytes (`EAGAIN`/`EWOULDBLOCK` or host buffer pressure), remaining bytes are held in the connection's bounded write buffer and flushed on writability.
- **SIGPIPE & terminal reporting**: Use SIGPIPE-safe writes (`dao.stream.ws.tcp` on Jolt). Synchronous seam failure returns `false` to the core for closure and terminal publication—never re-entrantly invoking `peer-closed!`. Only asynchronous definitive failure of an associated exchange invokes `peer-closed!` on the owner turn. Successful `:end!` immediately detaches the exchange id.
- **Bounded write buffer & custody**: Reserve encoded and framed capacity before allocating temporary output. Queue admission is all-or-failure for each seam call; retain the exact unwritten suffix after a short write. If a slow client exceeds the per-connection write buffer cap, `:write!` returns `false`, signaling `dao.stream.http` to drop the exchange and deposit `:http/closed`. A successful `:end!` transfers the final bytes to host custody and the core emits `:http/ended`; later drain failure only releases host resources. Bound the drain lifetime and include draining sockets in the host connection limit. On shutdown stop admission, step boundary stop, then release remaining host resources once.

---

## Composing Cross-Cutting HTTP Concerns (Stream Interpreters vs. Middleware)

This server does **not** use Ring-style nested callback middleware `(wrap-a (wrap-b handler))`. Instead, cross-cutting HTTP concerns compose explicitly over `dao.stream` media above `dao.stream.http` using two patterns:

1. **Pipeline interpreters (in-band transformation & gating)**: An interpreter reads `:http/request` from `ingress` and forwards gated, routed, or enriched messages to a downstream medium (e.g., authentication/ShiBi capability checks, rate limiting, path routing), or sits between an application's egress and the boundary's egress to transform `:http/head`/`:http/chunk`/`:http/end` effects (e.g., CORS headers, security headers, content negotiation). A gate that forwards a request also forwards its later `:http/ended` or `:http/closed` to the same downstream medium. Short-circuiting (e.g., `401`/`403`/`429`) appends `:http/head` + `:http/end` directly to egress without forwarding the request downstream.
2. **Peer observers (out-of-band, zero hot-path wrapping)**: Logging, metrics, tracing, audit trails, replay, and `dao.space.index` attach as independent cursors to the same `ingress` and `egress` media. They observe the raw events and effects without wrapping, mutating, or coupling to application handlers.

Because coupling is strictly append-only data on streams, these stages remain inspectable, replayable, portable across all four hosts, and movable across threads or peers via `dao.stream.remote` reflections.

---

## Architectural Invariants

1. **No hidden global state**: All parser, framer, poller, and connection state is explicitly owned per-connection and per-worker instance.
2. **No implicit control flow**: Owners poll host readiness and `dao.stream` media explicitly; nothing wakes continuations behind the stream's back.
3. **No raw callbacks crossing the stream boundary**: `dao.stream.http.wire` is a pure step function with zero callbacks; host socket callbacks (on Node/Dart) remain confined below `dao.stream.http` and enter solely via `accept!` and `peer-closed!`.
4. **No shared mutable state**: Workers share no sockets, parsers, or buffers.
5. **No layer collapsing**: `dao.stream.http.wire` and raw-TCP I/O remain strictly below `dao.stream.http`; routing, auth, middleware-equivalent interpreters, and application logic remain strictly above it. Interpretation produces effect data and the socket edge executes it.

---

## Completion Criteria

1. `dao.stream.http.wire` passes pure incremental parsing, adversarial RFC 9112 framing, configurable method allowlists, and response-encoding tests across all four hosts (**JVM, JS/Node, Dart, and Jolt** on macOS and Linux) with zero third-party HTTP dependencies.
2. Each listening host effect edge (`dao.stream.http.jolt`, `dao.stream.http.nio`, `dao.stream.http.node`, `dao.stream.http.dart`) passes the shared `dao.stream.http` boundary contract (accept, bounded body/headers/wire limits, `:head!`, `:write!`, `:end!`, `:close!`, and `:http/closed` on definitive peer disconnect—socket error, failed write, or exchange lease lapse—while preserving the response path on clean FIN for half-closed requests).
3. On each host effect edge (and both macOS and Linux for Jolt), exercise fragmented and pipelined input (including a same-buffer suffix), malformed framing, a complete body with `Expect: 100-continue`, an unsupported expectation refused with `417` before body arrival, wire limits, a half-closed `GET` receiving its full response, empty writes, length mismatches, partial drains, slow readers, and shutdown. Verify ordered ingress and one core terminal per accepted exchange on healthy media, including failed writes and failure after end.
4. On Jolt, reuse an fd with stale readiness pending, check balanced owner allocation/release counts for descriptors, registrations, and buffers after startup failure, rejection, and repeated shutdown, and force GC on another thread while an idle worker remains parked.
5. Verify a standalone non-`yang.html` HTTP composition (with at least one pipeline gate interpreter and one independent peer observer) runs identically on JVM, Node.js, Dart, and Jolt.
