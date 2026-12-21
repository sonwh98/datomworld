Created-GMT: 2026-12-20 15:49:29 GMT
Created-Local: 2026-12-20 22:49:29 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: 01a2937c-aec2-7711-8091-23a294cc2411
# Task: Review dao.stream.http.upgrade for architecture and stream conformance
Role: Lead System Architect
Implementers:
- Model: gpt-6 | Assigned: 2026-12-20 15:49:29 GMT | Status: active | Rationale: Direct user request for one review covering architecture and stream engineering.

Completed-GMT: 2026-12-20 15:49:29 GMT
Completed-Local: 2026-12-20 22:49:29 Asia/Ho_Chi_Minh

**Decision — changes required before sign-off.** Keep the single listener and portable protocol gate. Specify the transfer of authority and socket ownership before commissioning the handoff. Qualify rendezvous separately so that adopting WebSockets does not depend on proving NAT traversal.

One reviewer applied both the Lead System Architect and DaoStream & Distributed Protocol Engineer guides. This is a single review, with no independent second sign-off.

Reviewed [the proposed design](/Users/sto/workspace/datomworld/docs/design/dao.stream.http.upgrade.md) in the main checkout, untracked at review time. SHA-256 `009d4defaa6c96b94488f86309f76318e745f5030b1f703d972d845510d0b618`. Line references below refer to that snapshot. Repository evidence uses `3f3835d1d`. All findings are open.

## Architecture

### A1 · High · Lines 56–65, 105–116, 160–165 — Preserve the gate decision through adoption

The gate verifies Shibi and promises a scoped table. The socket seam receives only protocol and response headers. Two requests can select the same WebSocket codec but have different routes, leases and permitted entries. The adopter has no specified way to distinguish those decisions. A protocol name chooses framing, and cannot by itself identify a served table.

Bind a trusted, single-use admission decision to the exchange and connection generation. It should resolve the route, codec, authorized table view, lease and bounds inside the composition. Keep that authority out of the wire headers. Consume it before processing retained bytes and invalidate it on refusal, expiry or disconnect. Specify how newly granted relay entries inherit the intended participants’ access, including who may renew. The [meeting board](../../docs/design/dao.stream.remote.md#L723) is shared.

**Acceptance test.** Interleave two grants with identical protocol and codec, different table scopes and a third board reader. Verify scope on the first retained frame, after descriptor publication and after lease expiry.

### A2 · High · Lines 42, 78–82, 108–113, 165 — Choose one irreversible handoff point

The diagram and adoption narrative say flush. The numbered algorithm enqueues the head, switches owners, then initializes the adopter. If initialization throws, the core calls HTTP cleanup even though the queue may already contain a 101 and HTTP disconnect routing has been detached. [claim!](../../src/cljc/dao/stream/http.cljc#L142) arbitrates HTTP claims alone. The [existing JVM WebSocket implementation](../../src/clj/dao/stream/ws/jvm.clj#L299) installs its adapter before sending 101.

Prepare the adopter and reserve both capacity and queue space before publishing anything. On the owning event loop, commit the ordered 101 queue entry and transfer disconnect responsibility together. Define `:http/upgraded` as local custody transfer. Before commit, roll back reservations and close through HTTP. After commit, the adopter alone reports failures and releases resources. Feed the suffix once before later reads and keep all adopted output behind the 101. Express this in terms of serialized ownership so Node and Dart can use their event loops.

**Acceptance test.** Inject initialization failure, queue refusal, partial writes, disconnect on both sides of commit and a stale notification after descriptor reuse. Assert one terminal, one owner, ordered bytes and no leaked reservations.

### A3 · High · Lines 137, 160–165, 176 — Specify a browser-compatible authentication path

The browser tier expects a custom Authorization header during the upgrade. The [WebSocket constructor](https://websockets.spec.whatwg.org/#the-websocket-interface) exposes URL and subprotocols only. A browser cannot perform the specified header-based flow directly.

Define a browser binding with an explicit origin policy and a scoped bootstrap, or defer authenticated browser support. If authentication finishes after 101, keep the connection bounded and unable to access the served table until authorization succeeds. Distinguish transport incompatibility from authorization refusal when falling back. Document where TLS terminates, since [the HTTP server](../../docs/design/dao.stream.http.server.md#L16) excludes TLS at its raw TCP edge.

**Acceptance test.** Use a real browser client and verify denied origin, expired authorization and successful scoped attachment. Ensure a 403 does not trigger a second binding attempt.

## Stream engineering

### S1 · High · Lines 63–65, 86–101, 109 — Bind the selected protocol to the original offer

Eligibility currently governs suffix retention. The acceptance algorithm checks phase, syntax and the adopter registry. Those checks can accept a registered protocol absent from the request. [RFC 9110 §7.8](https://www.rfc-editor.org/rfc/rfc9110.html#section-7.8) requires an offered protocol and requires an Upgrade field on 426.

Preserve parsed eligibility and offers with the exchange. Require a matching offer before admission. Use the same protocol-name and optional protocol-version grammar everywhere. A single token validator would reject the proposal’s own `dao.stream.remote/1`. Compare names case-insensitively and preserve version semantics. State the mandatory refusal headers.

**Acceptance test.** Cover an ordinary GET, a body-bearing request, a WebSocket-only offer answered with native remote, a mixed-case list, malformed versions and a valid versioned offer.

### S2 · High · Lines 88, 115–117 — The current WebSocket validator cannot consume the HTTP event

[wire/feed](../../src/cljc/dao/stream/http/wire.cljc#L270) emits a keyword method and omits version and field counts. [header](../../src/cljc/dao/stream/http/wire.cljc#L135) combines repeat fields. [server-response](../../src/cljc/dao/stream/ws/upgrade.cljc#L265) expects a string method, HTTP version and occurrence counts. Passing the event directly rejects a valid GET. Reconstructing counts from a merged map loses evidence. The helper also returns encoded head text where the proposal expects structured fields.

Define a shared portable handshake decision over preserved request evidence, then encode exactly once. Keep existing WebSocket entry points as adapters during migration. Preserve the refusal behavior in [upgrade tests](../../test/dao/stream/ws/upgrade_test.cljc#L137).

**Acceptance test.** Run the existing valid and malformed handshake corpus through HTTP parsing, ingress, gate and response encoding. Include repeated keys and versions, split heads and a same-buffer first frame.

### S3 · High · Lines 170–175 — HTTP presence cannot establish a UDP reflexive endpoint

[reflexive-tag](../../src/cljc/dao/stream/remote_meet.cljc#L51) stamps the receiving channel identity. An HTTP or WebSocket registration gives M no observation of the UDP mapping. A locally advertised candidate cannot fill that gap.

Follow [remote §4](../../docs/design/dao.stream.remote.md#L699). Register over UDP from the socket used for promotion. Correlate that observation with the peer and incarnation. Require a matching outstanding descriptor response from the expected endpoint before promotion. Stay on relay when UDP evidence is absent or expires.

**Acceptance test.** Give a peer distinct TCP and UDP mappings. Verify HTTP-only registration cannot promote, an unrelated datagram cannot confirm the path and blocked UDP leaves relay usable.

### S4 · High · Lines 177–179, 199 — Relay descriptor publication does not establish readiness

The proposal stops at mirroring the descriptors. [remote-route](../../src/cljc/dao/stream/remote_route.cljc#L108) requires both sides’ readiness for the same board, lease, request and incarnation. [The route tests](../../test/dao/stream/remote_route_test.cljc#L85) reject one-sided and mismatched evidence. A board gap clears observations.

Specify complementary ring directions, correlated grant selection, both ready postings and the transition to usable routing. Define recovery on a board gap, refusal at capacity, renewal and reclamation. Reuse the existing meeting interpreter and route state machine.

**Acceptance test.** Delay one peer, replay readiness from an earlier incarnation, introduce a board gap and expire the lease. Check both directions only after fresh readiness and verify reclaimed entries disappear.

### S5 · High · Lines 107, 136–140, 192 — Bound native framing and define channel outcomes

A four-byte length permits values up to 4,294,967,295 bytes. Connection counts and outbound queue bounds do not bound inbound allocation. The proposed native transport also lacks the value-level contract needed for equivalence with [WebSocket projection](../../docs/design/dao.stream.remote.md#L549).

Specify a maximum encoded value size checked before allocation, aggregate pending bytes and values, partial-read state, truncated EOF, malformed codec behavior, and the writer’s full, retry and closed outcomes. Define how each binding delivers one decoded remote value and how loss of deposit admission closes the resource under [DaoStream](../../docs/design/dao.stream.md#L451).

**Acceptance test.** Run the same remote envelope corpus over both bindings. Fragment length prefixes, coalesce records, exceed the limit by one byte, truncate a payload and saturate the writer. Check bounded memory and distinguish local admission from remote execution.

### S6 · Medium · Lines 66–82 — Preserve the terminal event shape

[terminal-event](../../src/cljc/dao/stream/http.cljc#L118) wraps its argument as the value of `:http/event`. Passing the suggested map to `finish!` nests the event and hides the protocol from consumers expecting top-level fields. The same constructor serves parked and immediate deposits.

Extend the constructor consistently for structured terminal data. Preserve request-before-terminal ordering through the awaiting slot and retain the existing keyword shapes for ended and closed. Test both paths with peer-close contention and compare exact maps.

## What passes and what to commission

The composition-supplied adopter table avoids a global registry. Portable gate decisions, host-local socket ownership, bounded suffix retention and a distinct HTTP terminal fit the architecture. The existing HTTP claim mechanism is a useful foundation. Retiring http-kit remains a migration target until the replacement preserves endpoint admission, early-frame handling and disconnect behavior.

1. Resolve A1–A2 and S1–S2, S6 in the handoff contract. Demonstrate one WebSocket upgrade and one refusal on each supported host.
2. Specify S5 and verify native and WebSocket value equivalence. Record the TLS deployment and browser decision from A3.
3. Verify S3–S4 with separate direct UDP and forced-relay scenarios. The proposed relay-only end-to-end test cannot establish direct promotion.

**Verification scope.** Read-only comparison of the design, governing stream contracts, HTTP core and wire code, JVM WebSocket adapter, meeting and routing implementations, and relevant test sources. Checked RFC 9110 and the WebSockets Standard. No runtime tests, lint, network trials or cross-host builds were run. The acceptance tests above are proposed. No design or implementation files changed.
