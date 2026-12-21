# DaoStream HTTP Protocol Upgrade & P2P Rendezvous

Status: Proposed (r5 — reconciled against architect & stream reviews `1797781769295`, `1797782356761`, `1797842010000`, and `1797860000000`).

Subordinate to [`dao.stream.md`](./dao.stream.md), [`dao.stream.http.md`](./dao.stream.http.md), [`dao.stream.ws.md`](./dao.stream.ws.md), [`dao.stream.remote.md`](./dao.stream.remote.md), and [`dao.lease.md`](./dao.lease.md). Extends [`dao.stream.http.server.md`](./dao.stream.http.server.md) and unifies `dao.stream.ws` onto the portable HTTP host effect edge.

## Overview

WebSockets demonstrate a durable internet transport pattern: initiate an ordinary HTTP/1.1 connection on port 80/443, negotiate a protocol switch via `101 Switching Protocols`, and hand the underlying bidirectional byte stream to an independent protocol framer.

This document specifies two composable layers qualified across three independent milestones so adopting WebSockets over `dao.stream.http` (Milestone 1) does not depend on proving native framing equivalence (Milestone 2) or P2P NAT traversal (Milestone 3):

1. **Part 1 — Generalized `101 Upgrade` Handoff (`dao.stream.http`)**: Portable gate decisions bound locally by the owning worker, tick-grounded lease validity through Commit, lossless waiting for early bytes across read boundaries with distinct pre/post-admission overflow rules, complete RFC 9110 §7.8 offer/`426`/`100-continue` semantics, strict boolean `:upgrade!` seam ownership, and shared portable WebSocket handshake decision logic.
2. **Part 2 — Bounded Native Framing, Browser Auth & P2P Rendezvous**: Registered codec profiles (`dao.stream.cbor` and `dao.stream.transit-json`), per-binding octet capacity validation and projected-occupancy writer equivalence, explicit TLS termination and browser opaque-failure auth policy, `/.well-known/datom.world` discovery, transport-separated UDP reflexive observation, and principal/correlation-verified `remote-meet` / `remote-route` relay readiness.

---

## Part 1: Generalized `101 Upgrade` Handoff

### Architecture

The three-tier separation of `dao.stream.http.server.md` remains intact, including *No privileged node* (`dao.stream.http.md`): the gate interpreter may run locally or on a remote peer over `:portable-values` media. Only the connection's owning worker writes to host-local connection state, resolves local table views, and executes the two-phase Prepare → Commit framer swap:

```
+-------------------------------------------------------------------+
|  Application & Protocol Gate Interpreters (Portable .cljc,        |
|  local or remote over :portable-values media)                     |
|  - Route / Origin / Shibi capability check / codec selection      |
|  - Emits :http/head (200..599) OR portable :http/upgrade decision |
+-------------------------------------------------------------------+
         ^ ingress (:http/request, :http/upgraded)     | egress (:http/upgrade)
+-------------------------------------------------------------------+
|  dao.stream.http (Portable .cljc Core)                            |
|  - Validates :new phase, claims exchange, strict :upgrade! seam   |
|  - Deposits single flat terminal :http/upgraded or :http/closed   |
+-------------------------------------------------------------------+
         ^ socket seam (:head! :write! :end! :upgrade! :close!)
         |
+-------------------------------------------------------------------+
|  dao.stream.http.<host> (Thin Host Effect Edge, serialized loop)  |
|  - Enters :awaiting-upgrade on eligible GET (suspends reads,      |
|    buffers early bytes under one aggregate :max-suffix-bytes cap) |
|  - Prepare (reversible): worker-local binder resolves exchange -> |
|    live gen + scoped table, derives 101 headers, reserves quota   |
|  - Final tick revalidation -> Commit (atomic): enqueue 101 behind |
|    any 100 Continue, detach HTTP, install adopter + its lease     |
|  - Feed early buffer once before re-arming reads; output after 101|
+-------------------------------------------------------------------+
         ^ pure host bytes (dao.host.bytes / dao.host.text)
         |
+-------------------------------------------------------------------+
|  dao.stream.http.wire (Portable .cljc)                            |
|  - Preserves header counts, RFC 9110 §7.8 offers & :rest slice    |
|  - Encodes 101 Switching Protocols & strict RFC 9110 §7.8 426     |
+-------------------------------------------------------------------+
```

### 1. Boundary Core (`dao.stream.http`)

- **Portable `:http/upgrade` egress effect**:
  ```clojure
  {:http/exchange [7 42]
   :http/effect   :http/upgrade
   :http/protocol "websocket"              ;; or "dao.stream.remote/1"
   :http/codec    "dao.stream.cbor"        ;; negotiated registered codec profile name
   :http/grant    {:grant/principal      principal-id   ;; verified Shibi identity or :pre-auth
                   :grant/scope          scope-id       ;; portable table-scope policy identifier
                   :grant/auth-window-ms 5000           ;; positive int ms from worker admission tick
                   :grant/lease          {:ms 120000}   ;; portable dao.lease duration map (lease/duration?)
                   :grant/bounds         bounds-spec}   ;; portable frame/queue bounds
   :http/extra-headers {}}                 ;; optional non-protocol response headers only
  ```
  - All fields are `:portable-values`, allowing the gate interpreter to run on another peer without shared memory.
  - Valid **only** when the exchange is in `:new` phase (mutually exclusive with `:http/head`). Any out-of-order `:http/upgrade` or post-upgrade effect follows existing close/ignore rules.
  - The gate never passes host-local handles, connection generations, or protocol-derived handshake headers (`Sec-WebSocket-Accept`, `Sec-WebSocket-Protocol`, `Dao-Stream-Codec`, `Connection`, `Upgrade`). Those are derived strictly by the worker-local binder from the validated decision and preserved original request.
- **Flat terminal event shape (`terminal-event` & `finish!`)**:
  - `dao.stream.http/terminal-event` (`src/cljc/dao/stream/http.cljc`) preserves exact existing keyword shapes for `:http/ended` and `:http/closed`, and merges structured terminal maps cleanly as top-level keys across both immediate and `:awaiting`-parked deposit paths:
    ```clojure
    {:http/exchange [7 42] :http/event :http/ended}
    {:http/exchange [7 42] :http/event :http/closed}
    {:http/exchange [7 42] :http/event :http/upgraded :http/protocol "websocket"}
    ```
  - Preserves the invariant that every admitted exchange produces **exactly one** terminal event.
  - `:http/upgraded` denotes **local custody transfer completed** on the owning event loop (not proof of peer receipt of `101`).
- **Strict boolean `:upgrade!` socket seam**:
  - Optional fifth function on the per-exchange seam:
    `:upgrade! (fn [upgrade-decision])` where `upgrade-decision` is `{:protocol ... :codec ... :grant ... :extra-headers ...}`.
  - `:upgrade!` MUST NOT use the permissive `seam-ok?` helper (which treats `nil` or any non-`false` value as success). Instead, `dao.stream.http` uses a dedicated strict invocation helper (`upgrade-committed?`) that recognizes **only literal `true`** (`(true? result)`) as a completed Commit. An absent `:upgrade!`, `nil`, `false`, an unexpected map/value, or a thrown exception is treated as a pre-commit failure.
  - Existing `seam-ok?` semantics remain unchanged for `:head!`, `:write!`, `:end!`, and `:close!`.
  - In `perform!`, on `:http/upgrade` in `:new` phase:
    1. Call `claim!` to acquire exclusive HTTP ownership of `id`.
    2. Invoke `(upgrade-committed? (:upgrade! socket) upgrade-decision)`.
    3. If it returns anything other than literal `true` (Prepare failed before Commit; socket remains HTTP-owned), call `close-claimed!` and deposit `:http/closed`.
    4. If it returns literal `true` (Commit succeeded; adopter owns the socket), call `finish!` with `{:http/event :http/upgraded :http/protocol protocol}` and **do not** call `:close!`. The `:http/max-open` slot is freed immediately.
  - Once Commit succeeds, the host MUST contain all subsequent errors (including failures during `early-buffer` replay) strictly inside adopter-owned handling; a post-commit failure MUST NEVER throw back into `dao.stream.http`, call HTTP `:close!`, or emit a second HTTP terminal.

### 2. Worker-Local Admission Binding, Lease Time Basis & Header Derivation

A protocol name chooses wire framing, never authorization, route, lease, or served table scope. Because the gate may be remote, **the owning worker is the sole writer of local admission bindings**, resolving portable `:http/upgrade` decisions in one step during Prepare:

- **Scope resolution**: Each worker is composed with an explicit, pure/local scope resolver `(fn [route principal scope] -> scoped-table-view | nil)` and an immutable adopter table `{protocol-key -> adopter}`. No global registry exists.
- **Single-step local binding (zero abandoned permits)**:
  - No local permit is pre-minted before `:http/upgrade` arrives on the worker's own egress step; a competing normal `:http/head`, a failed egress append, or an exchange timeout can never leak a local admission entry.
  - During Prepare, the worker binds the live `[exchange-id, conn-gen]` directly to the resolved `{:route :protocol :codec :principal :table-view :lease :bounds}` record, validates that `:http/codec` is supported by the adopter and matches the client's offered codec, and passes that binding directly to the adopter constructor.
- **Portable lease time basis (`dao.lease.md` compliance)**:
  - A remote gate's monotonic clock has no comparability with the owning worker's clock (`dao.lease.md`). Time for upgrade authorization and post-upgrade leases is supplied strictly through the worker's composed `dao.lease` tick stream (milliseconds):
    - **Authorization validity window (`:grant/auth-window-ms`)**: When a connection enters `:awaiting-upgrade` and is admitted by `accept!`, the owning worker records its current tick reading `:admitted-tick` from its composed `dao.lease` tick stream. Before authorization arithmetic, unit-tagged tick readings are normalized to scalar millisecond magnitudes (`current-ms`, `admitted-ms`) using the composition's declared unit table. During Prepare and immediately before Commit, authorization is valid iff `(and (pos-int? auth-window-ms) (< (- current-ms admitted-ms) auth-window-ms))` (or, if a composition supplies an explicit shared tick stream and `:grant/auth-deadline-ms` on that exact stream, `(< current-ms auth-deadline-ms)`).
    - **Post-upgrade resource lease (`:grant/lease`)**: Portable single-entry `dao.lease` duration map (`{:ms n}`, validated directly by `lease/duration?` against the composition's unit table and magnitude bound) representing the adopter's post-commit resource lifetime. The post-upgrade lease is **not** started until Commit; at Commit, the adopter activates its lease anchored to the Commit tick reading and owns all subsequent renewal and lapse reclamation exclusively.
- **Derived `101` headers (no wire/adopter mismatch)**:
  - The worker-local binder derives all protocol-mandatory `101` headers directly from the validated decision and the connection's preserved original request:
    - For `"websocket"`: computes `Sec-WebSocket-Accept` from the request's validated `Sec-WebSocket-Key` + injected SHA-1, and sets `Sec-WebSocket-Protocol` to `:http/codec`.
    - For `"dao.stream.remote/1"`: sets `Dao-Stream-Codec` to `:http/codec`.
  - Any caller-supplied `:http/extra-headers` entry naming `connection`, `upgrade`, `sec-websocket-accept`, `sec-websocket-protocol`, `sec-websocket-extensions`, `dao-stream-codec`, `content-length`, or `transfer-encoding` (case-insensitive) is **rejected** during Prepare so wire headers and adopter configuration can never disagree.

### 3. Lossless `:awaiting-upgrade` State (Early Bytes Across Read Boundaries)

Chunk boundaries must never decide which post-head bytes survive.

- **Entering `:awaiting-upgrade`**: The instant `wire/feed` completes an upgrade-eligible `GET` request—**before** calling `accept!` to deposit `:http/request`—the host edge transitions the connection to `:awaiting-upgrade`:
  1. **Immediately suspends socket reads** (`OP_READ` disarmed on JVM NIO, `EVFILT_READ`/`POLLIN` disarmed on Jolt, `socket.pause()` on Node.js, `StreamSubscription.pause()` on Dart).
  2. Checks the same-buffer `:rest` slice against `:max-suffix-bytes`:
     - **Pre-admission overflow**: If `(bytes/length rest) > max-suffix-bytes`, no exchange has been admitted yet; discard `:rest`, close the socket immediately, and **do not** deposit an orphan `:http/closed`.
     - Otherwise, initialize one per-connection `early-buffer` containing `:rest` and invoke `http/accept!`.
  3. **Unsuccessful `accept!` cleanup**: If `accept!` returns `:http/full`, `:http/stopped`, `:http/too-large`, or `:http/gone`, immediately discard `early-buffer`, leave `:awaiting-upgrade`, and run the existing HTTP refusal/close path (`503`, `413`, or silent close on `:http/gone`) with no orphan terminal.
  4. **Admitted waiting**: When `accept!` returns `:http/accepted`, record `:admitted-tick` (current worker tick reading) and `:id` on the connection. On callback-driven runtimes (Node.js / Dart) where an already-queued host data delivery may fire after pause is requested, append those bytes in exact arrival order to `early-buffer` (never feeding them back into the completed HTTP parser) under the same aggregate `:max-suffix-bytes` cap.
- **Outcomes after admission in `:awaiting-upgrade`**:
  - **Post-admission overflow** (queued delivery pushes `early-buffer` past `:max-suffix-bytes`): discard `early-buffer`, close the socket, and reclaim via the existing idempotent `peer-closed!` / `close-exchange` ownership path so exactly one `:http/closed` is deposited.
  - **Normal HTTP response (`200`–`599` `:http/head`)**: discard `early-buffer` and proceed with normal HTTP response framing and close semantics.
  - **Timeout / lease reclaim (`close-exchange`)**: discard `early-buffer`, close the socket, and deposit `:http/closed`.
  - **Peer EOF while waiting**: record `:early-eof? true` on the connection and keep reads disarmed without discarding the response path (so a normal HTTP `401`/`403`/`426` refusal can still be sent). If `:http/upgrade` later commits with `:early-eof? true`, deliver `early-buffer` to the adopter followed immediately by clean EOF so truncation/close handling is identical regardless of read timing.
  - **Commit (`:http/upgrade`)**: feed `early-buffer` **once** in exact arrival order to the adopter before re-arming socket reads.

### 4. Portable Wire Layer (`dao.stream.http.wire`), RFC 9110 §7.8 Offers, `426` & `100 Continue`

- **Shared RFC 9110 §7.8 protocol grammar**:
  - Both request parsing and `wire/encode-upgrade` / `wire/encode-head` validate `protocol = protocol-name [ "/" protocol-version ]`, where `protocol-name` and `protocol-version` are RFC 9110 tokens.
  - Matching compares `protocol-name` case-insensitively (`ascii-lower`) and `protocol-version` case-sensitively (exact match; `"dao.stream.remote/1"` does not match `"dao.stream.remote"` or `"dao.stream.remote/2"`).
- **Preserved request evidence in `wire/feed`**:
  - `wire/feed` records `:header-counts` (map of lower-case header name → occurrence count) alongside merged `:headers`, and enforces `HTTP/1.1` at both parser entry points.
  - When a completed request has `:method :get`, no body (`Content-Length` absent or `0`, no `Transfer-Encoding`), `Connection` containing the `upgrade` token, and a syntactically valid `Upgrade` header, `wire/feed` parses the ordered `:upgrade-offers` vector (`[{:name lower-name :version version-or-nil :raw token} ...]`) and returns any same-buffer trailing bytes as `:rest` (never discarding them).
  - `accept!` exposes `:http/header-counts` and `:http/upgrade-offers` on `:http/request`, while the host edge retains `:upgrade-offers`, `:header-counts`, `:headers`, and `early-buffer` for Prepare validation.
- **Offer binding**: Prepare requires that `:http/protocol` matches an entry in the exchange's preserved `:upgrade-offers`. Accepting an unoffered protocol—even if registered—fails Prepare before Commit.
- **Interim `100 Continue` ordering (RFC 9110 §7.8)**:
  - If an upgrade-eligible request carried `Expect: 100-continue`, `wire/feed` sets `:continue? true`. Every host MUST enqueue `HTTP/1.1 100 Continue\r\n\r\n` **before** processing `:complete` / `:awaiting-upgrade` (failing the connection if enqueue fails).
  - Any still-queued interim `100` bytes remain counted in the connection's write-buffer occupancy during Prepare's `101` capacity reservation, guaranteeing strict wire order `100 Continue → 101 Switching Protocols → adopter output` even across partial writes.
- **Response encoding (`wire/encode-upgrade` and `wire/encode-head`)**:
  - `wire/encode-upgrade` encodes `HTTP/1.1 101 Switching Protocols\r\nConnection: Upgrade\r\nUpgrade: <protocol>\r\n<derived-and-validated-headers>\r\n\r\n`, rejecting `Content-Length`, `Transfer-Encoding`, duplicate `Connection`/`Upgrade`, and CR/LF/control chars.
  - **Strict `426 Upgrade Required` in `wire/encode-head` (RFC 9110 §7.8)**:
    - A `426` response MUST include a syntactically valid, nonempty `Upgrade` header listing acceptable protocol(s) in descending preference order; `wire/encode-head` throws an invalid-framing error if `status = 426` lacks a valid nonempty `Upgrade` advertisement.
    - Whenever a final response carries an `Upgrade` header (including `426`), `wire/encode-head` preserves the advertised preference order and emits `Connection: Upgrade, close` (accounting for the full field length in `head-size`). Unrelated responses continue to emit `Connection: close` unchanged.
    - WebSocket version refusals (`426`) include `Upgrade: websocket`, `Sec-WebSocket-Version: 13`, and `Connection: Upgrade, close`.

### 5. Shared Portable WebSocket Handshake Decision (`dao.stream.ws.upgrade`)

- Extract a pure `.cljc` decision function `(ws-upgrade/decide-upgrade request {:keys [sha1 codecs]})` operating on the normalized `:http/request` shape (`:http/method`, `:http/headers`, `:http/header-counts`, `:http/upgrade-offers`), validating `GET`, `HTTP/1.1` (enforced by `wire/feed`), single `Host`, `Connection: upgrade`, `Upgrade: websocket`, single 16-byte `Sec-WebSocket-Key`, single `Sec-WebSocket-Version: 13`, and exact subprotocol match against `codecs`.
- Returns structured data only:
  - `{:outcome :accept :protocol "websocket" :codec codec-name :subprotocol codec}`
  - `{:outcome :refuse :status 400|426 :headers {...} :reason kw}`
- Wire head encoding happens **once**: in `wire/encode-upgrade` on `:accept` and `wire/encode-head` on `:refuse`.
- Keep `dao.stream.ws.upgrade/server-response` as a thin compatibility adapter over `decide-upgrade` during migration so `test/dao/stream/ws/upgrade_test.cljc` passes unchanged.
- `dao.stream.ws.rfc6455` plugs into `dao.stream.http.<host>` as the `"websocket"` adopter; JVM `http-kit` retirement stays gated on verifying endpoint admission, early-frame replay, and disconnect parity.

### 6. Irreversible Prepare / Commit Handoff (`dao.stream.http.<host>`)

All transitions for a connection run on its **serialized owning event loop**:

1. **Prepare (reversible — zero socket or queue mutation)**:
   - Verify the connection is in `:awaiting-upgrade` and matches its live generation tag.
   - Verify `:http/protocol` matches the exchange's preserved `:upgrade-offers` (RFC 9110 §7.8).
   - Validate `:grant/auth-window-ms` (unexpired using normalized scalar ms from the worker's current tick reading minus `:admitted-tick`) and `:grant/lease` (validated directly by `lease/duration?`, e.g., `{:ms 120000}`, compatible with the composition's unit table and magnitude bound).
   - Resolve `:grant/scope` + `:grant/principal` via the worker's scope resolver into a concrete local table view; verify `:http/codec` is supported by the adopter and offered by the client; reject any forbidden keys in `:http/extra-headers`.
   - Derive protocol-mandatory `101` headers from the validated decision and preserved request.
   - Reserve one slot against the adopter's connection cap.
   - Encode the `101` head via `wire/encode-upgrade` and reserve its byte length in the connection's bounded write buffer (accounting for any still-queued `100 Continue` bytes).
   - Construct and initialize the adopter's pure `.cljc` state from the resolved local binding (without feeding `early-buffer`, starting the post-upgrade lease, or touching the socket).
   - **Final pre-commit revalidation**: Re-read the worker's composed tick stream at this last reversible point and verify the authorization validity window has not expired during Prepare.
   - On **any** failure, expiry, or exception: release adopter capacity and write-buffer reservations and return literal `false`. Socket stays HTTP-owned and `dao.stream.http` runs `close-claimed!` → `:http/closed`.
2. **Commit (single atomic transition on the owning event loop)**:
   - Append the encoded `101` bytes strictly behind any queued `100 Continue` bytes in the connection's write buffer (arming writability if needed).
   - Activate the adopter's post-upgrade `dao.lease` anchored to the Commit tick reading (adopter now exclusively owns lease renewal and lapse reclamation).
   - Transition connection state from `:awaiting-upgrade` to `:upgraded`, detaching the HTTP exchange id and routing all subsequent readiness, error, and disconnect events exclusively to the adopter.
   - Return literal `true` to `dao.stream.http` (which deposits flat `:http/upgraded`).
3. **Post-commit I/O ordering & failure containment**:
   - Feed `early-buffer` **once** in exact arrival order to the adopter (followed by clean EOF if `:early-eof?`), then re-arm socket reads. Any failure during replay is handled strictly as an adopter error/close—never propagating back to `dao.stream.http`.
   - All adopter outbound bytes enqueue strictly **behind** `100 Continue` (if any) and `101 Switching Protocols` in the same write buffer.
   - After Commit, the adopter alone owns disconnect reporting, lease lapse reclamation, error handling, and resource release; stale notifications with an older connection generation are ignored.

---

## Part 2: Bounded Native Framing, Browser Auth & P2P Rendezvous

### 1. TLS Deployment Topology & Browser-Compatible Authentication

- **TLS termination boundary**: `dao.stream.http.<host>` consumes **cleartext raw TCP only** (`dao.stream.http.server.md` excludes TLS at the wire edge). Production deployments always terminate TLS ahead of `dao.stream.http.<host>`:
  - **L7 HTTPS reverse proxy** (Envoy, nginx, Caddy, CDN, or a tunnel proxy fronting a private NAT IP): terminates TLS and forwards cleartext HTTP/1.1 to `dao.stream.http.<host>` (supports Tier 2 `websocket`, and Tier 1 `dao.stream.remote/1` where HTTP/1.1 `Upgrade` passthrough is configured).
  - **TCP passthrough load balancer**: forwards raw TLS bytes to a **dedicated local TLS terminator** (e.g., sidecar Envoy, Caddy, or stunnel) on the node, which decrypts TLS and forwards cleartext HTTP/1.1 TCP to `dao.stream.http.<host>` (preserving Tier 1 `Upgrade: dao.stream.remote/1` end-to-end). The raw HTTP listener never consumes TLS records directly.
- **Browser WebSocket authentication**: Because WHATWG `new WebSocket(url, protocols)` cannot attach custom `Authorization` headers:
  - **Origin enforcement**: The pipeline gate enforces an explicit `Origin` allowlist before `101`, returning `403 Forbidden` on missing or disallowed `Origin`.
  - **Quarantined post-`101` auth**: Browser clients upgrade on Tier 2 (`Upgrade: websocket`, `Sec-WebSocket-Protocol: <single-selected-profile>`) with `:grant/principal :pre-auth`, an **empty** table view, a strict auth-deadline lease (e.g. `5000 ms`), and bounded pre-auth input: at most **1 complete authentication message** (reassembled across RFC 6455 fragments), a strict **byte ceiling** (`max-pre-auth-bytes`, e.g. `4096` UTF-8/binary octets across all fragments), and a bounded **control-frame cap** (e.g. at most 4 ping/pong frames before auth completes). All `dao.stream.remote` operations are refused until `{:dao.stream.remote/auth :shibi :shibi/token <token>}` validates and promotes the connection's scoped table view in place; any excess bytes/fragments/control frames, non-auth message, invalid token, or deadline expiry closes the socket. Long-lived `Shibi` tokens never appear in URL query strings.
- **Transport fallback vs. policy refusal (native vs. browser)**:
  - **Native HTTP clients** (which inspect HTTP status codes): `400` / `426` / stripped `Upgrade` header on Tier 1 → transport incompatibility; client may fall back to Tier 2 (`websocket`) or Tier 3 (HTTP POST + SSE). `401` / `403` / `429` → terminal policy refusal; client MUST NOT retry on a secondary binding.
  - **Browser `WebSocket` clients** (WHATWG WebSockets intentionally hides HTTP `403` and other opening-handshake statuses from scripts): treat any opaque `WebSocket` handshake failure as **terminal for automatic fallback**. A browser client may attempt an alternative binding (e.g., Tier 3 HTTP POST + SSE) only when a separately authorized discovery/bootstrap HTTP exchange (`GET /.well-known/datom.world`) explicitly authorized that alternative and returned a non-policy transport signal.

### 2. Registered Codec Profiles, Per-Binding Octet Bounds & Writer Equivalence

Both upgrade bindings use the exact registered codec profiles of `dao.stream.ws` / `dao.stream.codec`:

| Registered Profile Name | `dao.stream.ws` Frame Kind (Tier 2) | `dao.stream.remote/1` Payload Encoding (Tier 1) |
|---|---|---|
| `"dao.stream.cbor"` | `:binary` (RFC 6455 binary frame) | 4-byte unsigned big-endian `L` + `L` raw CBOR bytes |
| `"dao.stream.transit-json"` | `:text` (RFC 6455 UTF-8 text frame) | 4-byte unsigned big-endian `L` + `L` UTF-8 bytes of Transit-JSON text (validated UTF-8 before decode) |

- **Single-profile client offer (matching `dao.stream.ws`)**: A client offers **exactly its one selected codec profile** (`Dao-Stream-Codec: <profile>` on Tier 1, or `Sec-WebSocket-Protocol: <profile>` on Tier 2). The server echoes that profile in `Dao-Stream-Codec` (Tier 1) or `Sec-WebSocket-Protocol` (Tier 2). A client rejects any `101` response whose codec header is absent or does not exactly match its offered profile.
- **Consistent octet units & per-binding capacity validation**:
  - `max-value-bytes` (default `65536`) measures the **encoded application-value payload in octets** (raw CBOR bytes for `"dao.stream.cbor"`, encoded UTF-8 bytes for `"dao.stream.transit-json"`), excluding binding-specific envelopes and framing headers.
  - Commission updating `dao.stream.ws/payload-size` to measure **encoded UTF-8 byte length** (not character `count`) for `:text` profiles so pending, inbound, and outbound accounting use consistent octets across every profile and binding.
  - Each binding computes its own `max-wire-record-bytes(binding, role)` in octets:
    - **Tier 1 (`dao.stream.remote/1`)**: `4 + max-value-bytes`.
    - **Tier 2 (`websocket`)**: `ws-header-bytes(env-bytes, masked?) + env-bytes`, where `env-bytes` is the encoded byte length of `{:ws/frame :ws/value :ws/value <max-value-bytes payload>}`, `ws-header-bytes` is `2` (`<= 125` B), `4` (`126..65535` B), or `10` (`>= 65536` B), plus `4` bytes when client-masked (`+10` unmasked / `+14` masked at `65536` B).
  - At composition time, require `max-outbound-bytes >= max-wire-record-bytes`, `outbound-high-water <= max-outbound-bytes`, and `max-inbound-bytes >= max-wire-record-bytes` for each binding; violations throw an assembly defect so a permitted record is never permanently uncarryable on an empty queue.
  - Cross-binding equivalence applies to application values up to `max-value-bytes`; binding-specific framing/envelope overhead is accounted for per binding.
- **Inbound framing & pre-deposit bounds (`dao.stream.remote/1`)**:
  - Read the 4-byte unsigned big-endian length `L` into a fixed 4-byte header accumulator. Validate `1 <= L <= max-value-bytes` **before allocating** any payload buffer; `L = 0` or `L > max-value-bytes` closes the socket immediately.
  - Maintain explicit incremental read state (`:reading-len` / `:reading-payload`) across arbitrary TCP fragmentation and coalesced records. Clean EOF mid-frame or codec/UTF-8 decode failure is terminal: close the socket without emitting a partial value.
  - `max-pending-values` and `max-pending-bytes` bound **pre-deposit** decoded values buffered inside the adopter before deposit (matching `dao.stream.ws` `:pending`/`:replaying` bounds), never downstream reader lag. Pre-deposit overflow tears down the connection consistently with `dao.stream.ws` (`1013` / `:ws/pending-overflow` on Tier 2; immediate socket close + terminal diagnostic on Tier 1). Once deposited into the receiving medium, retention is governed solely by that medium's declared admission (`:evict-oldest`, explicit `:capacity`), independent of inactive observers.
  - **Observably gone on deposit loss**: Any non-`:dao.stream/ok` deposit into the receiving medium immediately closes the socket (`dao.stream.md`, *Surfaces*).
- **Accounting capability classes & shared atomic writer admission rule**:
  - Outbound backlog counters must declare their accounting basis; capacity validation and projected-occupancy admission MUST use the same unit basis:
    - **Framed-octet drain-sensitive** *(required for full Tier 1/Tier 2 bounded-writer equivalence)*: the seam reports all currently unsent framed/masked wire octets (or maintains a conservative framed-byte reservation ledger with reliable release evidence). Raw `dao.stream.remote/1` and framed-byte WS adopters qualify for this class.
    - **Payload-only drain-sensitive** *(separate capability class)*: seams whose counter excludes framing/masking overhead (such as `WebSocket.bufferedAmount` in browsers or the current JVM WS client's submitted payload counter). They do **not** claim framed-octet equivalence unless paired with an explicit conservative framed-byte reservation ledger covering previously queued records.
    - **Cumulative-only**: seams lacking drain evidence (`:queued-bytes` absent); excluded from drain-retry equivalence.
  - On **framed-octet drain-sensitive** seams, Tier 1 (`dao.stream.remote/1`) and Tier 2 (`dao.stream.ws`) share this exact atomic admission sequence over `(queued-framed-octets, wire-size)`:
    1. Already closed → `:dao.stream/closed`.
    2. Outside portable value domain or `encoded-value-bytes > max-value-bytes` → `:dao.stream/invalid-value` (permanent; zero queue mutation; socket stays open).
    3. `queued >= max-outbound-bytes` (hard ceiling reached) → tear down socket and return `:dao.stream/closed` (terminal).
    4. `queued >= outbound-high-water` **or** `(+ queued wire-size) > max-outbound-bytes` (permitted record will not fit in remaining capacity) → return `:dao.stream/full` (transient backpressure; retryable after drain; **zero** partial bytes admitted).
    5. Otherwise admit the **entire** framed record atomically (`:dao.stream/ok`) or none of it (synchronous seam failure → `:dao.stream/transport-error`).
  - `:dao.stream/ok` signifies local outbound queue admission only, never remote execution.

### 3. Node Discovery (`GET /.well-known/datom.world`)

A reachable node advertises its transport bindings, supported registered codec profiles, endpoints, and auth policy via an ordinary HTTP/1.1 `GET` returning portable EDN or CBOR (selected by `Accept`):

```clojure
{:datom.world/node-id   "<self-certifying-node-id>"
 :datom.world/protocols ["dao.stream.remote/1" "websocket"]
 :datom.world/codecs    ["dao.stream.cbor" "dao.stream.transit-json"]
 :datom.world/endpoints {:meet "/dao/meet"
                         :udp  {:host "203.0.113.10" :port 4433}}
 :datom.world/auth      {:shibi/required? true
                         :shibi/browser-mode :post-101-auth}}
```

### 4. Authenticated Rendezvous, Transport-Separated Presence & Relay Readiness

Authenticated multi-tenant meeting over `dao.stream.http` **extends** `dao.stream.remote-meet` and `dao.stream.remote-route` with three explicit provenance, identity, and correlation bindings:

1. **Trusted transport provenance on `:meet/seen` (no cross-transport overwrite)**:
   - `M`'s channel middleware keeps **channel attachment provenance** (`:meet/from`), **trusted transport kind** (`:meet/transport` ∈ `#{:udp :http-upgrade :ws}`, derived strictly from the receiving channel, never payload claims), **authenticated principal** (`:meet/principal`, stamped from `:admission/principal`), and **advertised peer identity** as distinct facts.
   - HTTP/WS `:meet/here` establishes HTTP/WS reachability only and provides **zero** UDP reflexive evidence. Direct UDP promotion (`dao.stream.remote.md` §4) requires registering `{:meet/here peer-id :meet/incarnation inc}` over the actual UDP socket used for promotion.
   - `remote-route/observe` keys candidates by `[:peer :board :incarnation :transport]` (or compositions wire separate per-transport `remote-route/discovery` states) so an HTTP/WS heartbeat never overwrites a UDP reflexive observation and vice versa, with independent refresh and freshness expiry.
2. **Direct peer promotion**:
   - **Direct HTTP Upgrade**: When Peer B advertises a reachable `:http` endpoint (including a public reverse proxy fronting a private NAT IP) passing Peer A's policy, Peer A dials Peer B directly over port 443.
   - **Direct UDP promotion (`remote-route/punch`)**: Only when a fresh `:transport :udp` `:meet/seen` exists for the target peer and incarnation does Peer A send a descriptor probe to that reflexive UDP address. Promotion requires `remote-route/punch` confirmation (matching `:source`, `:request` id, and `:identity` before `:deadline`). Absent, unconfirmed, or expired UDP evidence keeps the peer on relay.
3. **Distinct requester/target identity semantics & correlated active-grant readiness**:
   - **Requester vs. target authority**:
     - Requester principal (`principal-a`) and authorized requester peer identity come strictly from `:admission/principal` via `M`'s trusted principal-to-peer directory.
     - `:meet/here` identifies the **announcing peer**: `M` verifies that `:meet/here` is a peer identity authorized for `principal-a` (rejecting spoofed self-announcements).
     - `:meet/pair` identifies the **requested target counterparty peer** and MUST carry non-nil `:meet/request` and `:meet/incarnation` for authenticated pair allocation (uncorrelated `:meet/pair` requests are refused with zero ring/lease/capacity allocation). `M` resolves `:meet/pair` through an explicit, trusted peer-to-principal binding at `M` to obtain `principal-b`, checks pair authorization policy between `principal-a` and `principal-b`, and requires **distinct principals** (`principal-a != principal-b`) for the two-principal profile—**before** allocating any ring buffer, renewal medium, lease, or active-pair slot. Unknown, stale, ambiguous, same-principal, or unauthorized target bindings are refused with zero resource allocation.
   - **Complete active-grant binding at `grant-pair!` time**:
     `M` records the authoritative correlation and principal binding in its active-grant table:
     ```clojure
     {:grantor             self
      :grantor-incarnation grantor-inc
      :board               board-id
      :lease               lease-id
      :request             pair-req-id      ;; original :meet/pair :meet/request (non-nil)
      :correlation-inc     pair-req-inc     ;; original :meet/pair :meet/incarnation (non-nil)
      :asker               principal-a
      :target              principal-b
      :sides               {:in principal-a :out principal-b}
      :status              :active}         ;; :active | :lapsed
     ```
     Ring access is scoped accordingly: `in`/`out` (`#{:reader :writer}`) to `#{principal-a principal-b}`, and `renewal` (`#{:writer}`) to `principal-a` (the holder) only. Both peers echo the grant's published `:meet/request` and `:meet/incarnation` (`correlation-inc`) on `:meet/ready` regardless of their own local peer incarnations.
   - **Canonical published `:meet/ready` shape & verification**:
     - Before publishing `:meet/ready` to `:meet-board`, `M` validates the request against the complete active-grant binding: `:status = :active`, matching `:grantor-incarnation`, `:board`, `:lease`, `:request`, `:meet/incarnation = correlation-inc`, and `:meet/principal = (get-in grant [:sides side])`.
     - `M` constructs the published readiness fact directly from its authoritative active-grant binding and the authorized side (matching the fields consumed by `remote-route/observe` and `remote-route/ready?`):
       ```clojure
       {:meet/ready               lease-id
        :meet/side                side
        :meet/request             pair-req-id
        :meet/incarnation         correlation-inc
        :meet/grantor             grantor
        :meet/grantor-incarnation grantor-inc}
       ```
     - Duplicate posts for the same `[lease side]` are idempotent no-ops.
     - **Refusal boundary**: Synchronous refusal (`:dao.stream/refused`) is enforced only by request middleware reading a live grant-table snapshot before append admission; refusals detected asynchronously inside `step!` emit a correlated `:meet/ready-refused` fact on `:meet-board` (an interpreter processing an already-admitted append never retroactively alters that append's outcome).
   - **Local projection initialization, gaps & reclamation**:
     - Asker attaches `{:dao.stream.remote/in in :dao.stream.remote/out out}`; target mirrors to `{:dao.stream.remote/in out :dao.stream.remote/out in}` (`dao.stream.remote-pair`).
     - An authenticated `:meet/ready` proves that the authorized principal declared readiness for its side; it is distinct from local projection initialization. Both sides initialize owned pair projections first (`remote-route/dial`), and `remote-route/acknowledge-ready` independently verifies local `:dependencies` are `:initialized?` alongside `remote-route/ready?` observing both `:in` and `:out` for `[board lease-id req-id correlation-inc]` before transitioning to `:attached`.
     - Capacity refusals (`bound-gate` `:dao.stream/refused` or `:meet/refused :dao.stream.remote-meet/past-bound`) are present answers; `:meet-board` `:dao.stream/gap` clears unconfirmed `:candidates`/`:ready` and releases in-flight candidates (`:reason :board-gap`); renewal uses `remote-route/holder` + `holder-step`; lease lapse marks `:status :lapsed`, publishes `:meet/lapsed`, reclaims `[in out renewal]` from `M`'s table, and purges lapsed readiness so no stale publication can restore readiness.

---

## Architectural Invariants Preserved

1. **No hidden global state**: Adopters, scope resolvers, and worker-local bindings are supplied and owned explicitly per worker.
2. **No privileged node**: Gate interpreters remain portable `.cljc` over `:portable-values` media and may run remotely; only the owning worker mutates host connection state.
3. **No implicit control flow or leaked callbacks**: `:awaiting-upgrade`, Prepare/Commit, and adopted framers run on the connection's serialized owning event loop.
4. **Explicit causality & tick-grounded time**: Lease expiry uses composed `dao.lease` tick evidence; `:upgrade!` requires literal `true`; refusal timing distinguishes synchronous middleware gates from asynchronous interpreter facts.
5. **Single flat terminal event per admitted exchange**: Pre-admission drops emit zero HTTP terminals; every admitted exchange emits exactly one of `:http/ended`, `:http/closed`, or `:http/upgraded` with top-level fields.
6. **Bounded resources on both sides of commit**: Aggregate `:max-suffix-bytes` bounds early bytes across reads; per-binding octet capacity validation, projected-occupancy admission, and `dao.lease` bound post-commit channels.

---

## Phased Commissioning & Acceptance Criteria

### Milestone 1: Generalized `101 Upgrade` Handoff & WebSocket Unification (R3-1 – R3-4, R4-1)

1. **Portable gate, tick-grounded lease & Commit revalidation (R3-1, R4-1)**: Drive the gate through separate media with no shared memory using independently controlled gate and worker clocks with different monotonic origins. Pass the exact documented `:grant/lease {:ms 120000}` through `lease/duration?` and Prepare, and reject malformed durations, unsupported units, and excessive magnitudes. Attempt to override a derived codec header in `:http/extra-headers`, complete a sibling request with normal `200` `:http/head`, and exercise delayed decision delivery, expiry before Prepare, expiry during adopter init, expiry at the final pre-Commit check, and valid admission followed by post-commit lapse. Assert zero `101` bytes, zero leaked quota/reservations, and exactly one `:http/closed` for every pre-commit expiry; post-commit lapse reclaimed exclusively by the adopter.
2. **Lossless `:awaiting-upgrade` & pre/post-admission overflow (R3-2)**: Delay the gate across multiple event-loop turns. Split identical early input at every byte boundary around `\r\n\r\n` (including a separate read before Commit), plus pre-admission same-buffer overflow, post-admission queued overflow, early EOF, and unsuccessful `accept!` (`:http/full`, `:http/stopped`, `:http/too-large`, `:http/gone`). Assert no orphan terminal pre-admission, exactly one terminal post-admission, no duplicate close, and no retained `early-buffer` on every host (JVM, Node.js, Dart, Jolt).
3. **Complete RFC 9110 §7.8 offers, `426` & `100 Continue` (R3-3)**: Test ordinary `GET`, body-bearing `POST`, unoffered protocol rejected before Commit, mixed-case/versioned offers, malformed versions, rejection of `426` lacking a valid nonempty `Upgrade` header, preserved descending preference order for multiple advertised protocols, WebSocket `426` (`Upgrade: websocket`, `Sec-WebSocket-Version: 13`, `Connection: Upgrade, close`), ordinary response `Connection: close`, and an upgrade request with `Expect: 100-continue` under a partial interim write asserting exact wire order `100 → 101 → adopter output`.
4. **Strict `:upgrade!` seam & shared WebSocket corpus (R3-4)**: Run the full `test/dao/stream/ws/upgrade_test.cljc` corpus through `wire/feed` → ingress → `ws-upgrade/decide-upgrade` → single-pass wire encode. Inject absent `:upgrade!`, `nil`, `false`, unexpected map, Prepare exception, explicit `true` Commit, and post-commit replay failure across both immediate and `:awaiting`-parked terminal paths. Assert only literal `true` yields `:http/upgraded` and post-commit failures never produce an HTTP close or second HTTP terminal.

### Milestone 2: Native Framing Equivalence, TLS & Browser Auth (R3-5 – R3-7, R4-2)

1. **Registered codec profiles & per-binding octet capacity (R3-5)**: Test `"dao.stream.cbor"` (`:binary`) and `"dao.stream.transit-json"` (`:text` on WS, UTF-8 length-prefixed on `dao.stream.remote/1`) end-to-end from `/.well-known/datom.world` through single-profile client offer and rejection of missing/unoffered `101` selections. Exercise boundaries `125`/`126` and `65,535`/`65,536` with multibyte Transit-JSON strings and both WebSocket roles (masked/unmasked). Verify minimum valid queue carries max record while empty, insufficient configs throw at assembly, and 1-byte-over values return `:invalid-value` without consuming queue capacity.
2. **Framed-octet accounting, projected-occupancy writer equivalence & pre-deposit bounds (R3-6, R4-2)**: Run a common writer corpus across Tier 1 and Tier 2 **framed-octet drain-sensitive** seams: queue multiple small masked and unmasked records without draining, measure outstanding payload vs. framed octets independently, verify refusal before the framed budget is exceeded and retry after drain, record exceeding remaining capacity while below high water (`:full`, zero partial bytes), exact-fit admission, high-water `:full` → drain → retry, hard-ceiling teardown (`:closed`), repeated send-and-drain cycles exceeding queue cap, payload-only seams (`WebSocket.bufferedAmount`, JVM WS client) classified separately unless paired with framed-byte reservation accounting, seams without `:queued-bytes`, fragmented/coalesced length prefixes, truncated EOF, invalid UTF-8/codec bytes, pre-deposit pending-value/byte overflow, deposit-loss closure, and an inactive observer on an `:evict-oldest` medium.
3. **Browser client, opaque failure & TLS edge (R3-7)**: Against a TLS-terminated `dao.stream.http` listener with a real browser `WebSocket` client, verify denied `Origin` (`403`), auth denial, unavailable upgrade path, and successful post-`101` Shibi promotion. Verify server-side that opaque browser handshake failures never trigger unauthorized automatic fallback, denied clients cannot reach any served table, and fragmented auth messages, oversized pre-auth bytes/control frames, and auth-deadline expiry are enforced.

### Milestone 3: Authenticated Rendezvous, Direct UDP & Forced-Relay (R3-8 – R3-9, R4-3)

1. **Transport-separated presence & direct UDP promotion**: Give a peer distinct TCP and UDP NAT mappings. Interleave HTTP/WS heartbeats and UDP `:meet/here` registrations in both arrival orders, verify independent refresh/expiry, verify HTTP-only presence cannot promote, verify an unrelated datagram fails `remote-route/punch`, verify confirmed UDP promotes to `dao.stream.udp`, and verify blocked UDP leaves relay usable.
2. **Distinct requester/target identity & canonical correlated readiness (R3-8, R3-9, R4-3)**: Authenticate A and B independently with distinct local incarnations. Verify `{:meet/pair B :meet/request req-id :meet/incarnation pair-req-inc}` from A binds `{:asker A :target B :sides {:in A :out B} :request req-id :correlation-inc pair-req-inc}` and rejects missing `:meet/request`, missing `:meet/incarnation`, spoofed `:meet/here`, unknown/stale target, same-principal aliases, and unauthorized pair requests with zero ring/lease/capacity allocation. Drive the canonical published `:meet/ready` shape (`:meet/ready`, `:meet/side`, `:meet/request`, `:meet/incarnation`, `:meet/grantor`, `:meet/grantor-incarnation`) through `remote-route/observe` and `ready?`, exercising wrong `:meet/request`, stale `:meet/incarnation`, stale grantor epoch, repeated readiness from one side, one participant submitting both sides, unrelated board reader submitting readiness, third-party ring/renewal access, delayed second peer, lapse between admission and readiness interpretation, `:meet-board` `:dao.stream/gap`, and readiness observed before local dependency initialization. Only the active, correctly correlated pair with initialized local dependencies reaches `:attached`.
