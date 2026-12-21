Created-GMT: 2026-12-20 15:59:16 GMT
Created-Local: 2026-12-20 22:59:16 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: 01a2937c-aec2-7711-8091-23a294cc2411
# Task: Reconcile HTTP upgrade r2 against the architecture and stream review
Role: Lead System Architect
Implementers:
- Model: gpt-6 | Assigned: 2026-12-20 15:59:16 GMT | Status: active | Rationale: User requested both architect and stream-engineer perspectives.

Completed-GMT: 2026-12-20 15:59:16 GMT
Completed-Local: 2026-12-20 22:59:16 Asia/Ho_Chi_Minh

## Decision — revise before commissioning

The ownership transition is coherent. Milestone 1 still needs a portable admission path, a lossless wait for the gate, and a correct refusal encoder. Keep milestones 2 and 3 independent. Their issues should not delay the HTTP work once M1 passes.

One reviewer applied both role guides. This is a design review, with no independent second sign-off. [R2 proposal](../../docs/design/dao.stream.http.upgrade.md), lines below, untracked on master at 3f3835d1d. SHA-256 `051a600c964559fd3902048ddb1b6fb6e1f9ba973501d7f27d4a8ecaf997c630`. [Previous review](1797781769295-architect-http-upgrade-stream-review.gpt-6.findings.md).

## Disposition of the nine earlier findings

| ID | Design disposition | Evidence in r2 |
|---|---|---|
| A1 | Partial | 95–120 scope the grant. Its creation, wire binding and participant provenance remain open. |
| A2 | Resolved | 158–178 separate reversible preparation, local commit and adopter-owned failure. |
| A3 | Resolved for browser bootstrap | 187–192 specify Origin, quarantine, deadline and refusal. Clarify the TLS path below. |
| S1 | Partial | 124–144 bind offers and define grammar. The 426 wire path still misses a required field option. |
| S2 | Resolved at design level | 128–156 preserve counts and split decision from encoding. Keep HTTP/1.1 validation at both parser entry points. |
| S3 | Partial | 239–244 require actual UDP registration and a matching probe. Candidate storage still conflates transports. |
| S4 | Partial | 245–252 specify direction, correlation, gaps and reclamation. Correlation alone cannot establish participant identity. |
| S5 | Partial | 208–217 bound length and define deposit failure. Codec profiles and pressure outcomes diverge. |
| S6 | Resolved | 69–82 cover flat immediate and parked terminals, with local custody semantics. |

## Milestone 1 — HTTP and WebSocket adoption

### R2-1 · High · Architect · 57–68, 95–114, 132, 165–168

**The portable gate cannot perform the specified local registration through the documented interface.** [HTTP](../../docs/design/dao.stream.http.md#L12) allows the responder on another peer. The request supplies an exchange ID, while the grant requires a host connection generation and local table view. A remote responder cannot populate a worker’s map through the upgrade effect alone. The effect also supplies headers independently of the approved codec. The present checks allow wire and adopter to disagree.

Make the owning worker the sole admission registry writer. Specify how a trusted decision reaches it, how it resolves the exchange to a live generation and scoped table, and how the resulting key returns to the gate. Alternatively, have a declared local interpreter consume the portable decision and perform the binding in one step. Derive handshake fields from the validated decision and original request. Reject conflicting caller fields. Bound abandoned decisions, including a competing normal head or failed egress append.

**Gate test.** Drive the gate through separate media without shared memory. Change the selected codec header, expire a grant during preparation, and complete another request normally after minting. Assert no mismatched 101, stale permit or leaked capacity.

### R2-2 · High · Stream engineer · 129–133, 175–177, 273–275

**Only the same-buffer suffix has custody while the decision is pending.** A head can finish in read A, a later read B can arrive while the gate is delayed, and commit can follow B. The [JVM selector](../../src/clj/dao/stream/http/nio.clj#L173) can keep read interest enabled after completion. [parse!](../../src/clj/dao/stream/http/nio.clj#L114) feeds later chunks back into the completed [HTTP parser](../../src/cljc/dao/stream/http/wire.cljc#L266). Re-arming after commit implies a pause but never specifies when it starts or how queued host deliveries are handled.

Enter a waiting state before publishing the request. Suspend reads and retain already-delivered bytes in order under one aggregate suffix cap. Define overflow, refusal, timeout and EOF ownership. An alternative is an explicit protocol refusal for unsupported early data. Chunk boundaries must not decide which bytes survive.

**Gate test.** Delay the gate for multiple event-loop turns. Split identical early input at every position around the head terminator, including a separate read before commit. Assert identical ordered delivery or explicit bounded failure on every host.

### R2-3 · High · Stream engineer · 144, 154, 272

**The required 426 response cannot be produced by the named encoder as written.** [RFC 9110 §7.8](https://www.rfc-editor.org/rfc/rfc9110.html#section-7.8) requires an Upgrade connection option whenever Upgrade is sent. [encode-head](../../src/cljc/dao/stream/http/wire.cljc#L346) overwrites Connection with close. Adding Upgrade to the refusal map alone leaves the encoding nonconformant.

Have the encoder include the Upgrade option alongside close for an advertised upgrade. Test final bytes for 426, including the WebSocket version field where applicable, and retain normal close behavior on unrelated responses.

## Milestone 2 — transport equivalence

### R2-4 · High · Stream engineer · 186, 200–204, 224–230

**Discovery and framing disagree with the existing codec contract.** [WebSocket profiles](../../docs/design/dao.stream.ws.md#L575) and [Transit](../../src/cljc/dao/stream/transit.cljc#L108) use `dao.stream.transit-json` with text messages. R2 advertises `dao.stream.transit`, prescribes binary WebSockets and shows multiple profiles from a client whose governing contract selects one. A Transit-only existing endpoint cannot satisfy that example.

Use registered profile names and message kinds, or scope the first release to CBOR. Specify native encoding for text profiles, the selected response field, and client rejection of missing or unoffered selections. Test each supported profile end to end from discovery. Also name the TLS terminator after any TCP passthrough hop. The raw HTTP listener cannot consume TLS records.

### R2-5 · High · Stream engineer · 208–217, 279

**Queue saturation and reader lag have incompatible interpretations.** [send-bounded!](../../src/cljc/dao/stream/ws.cljc#L185) returns transient full at high water and closes at the hard ceiling. R2 assigns retryable full to saturation generally. A configured write queue smaller than one permitted frame can reject that frame forever. The pending-values limit also depends on reader consumption, which [DaoStream retention](../../docs/design/dao.stream.md#L701) does not track.

Separate temporary pressure, permanently uncarryable values and terminal failure. Validate queue and inbound capacities against maximum record size, including framing overhead. Count pending values before deposit only. Declare the receiving medium’s retention separately. Test empty-queue oversize, drain and retry, hard limit, and an inactive observer. State which outcomes must coincide across bindings.

## Milestone 3 — rendezvous

### R2-6 · High · Architect · 115–120, 237, 246–248

**Two side labels do not prove two participants initialized projections.** [Meeting handling](../../src/cljc/dao/stream/remote_meet.cljc#L369) republishes syntactically valid readiness. [ready?](../../src/cljc/dao/stream/remote_route.cljc#L108) checks both labels and correlation. Neither verifies the sender’s assigned side. Restricting ring access leaves the shared meeting request path unchanged. The current grant call also receives a holder without the target principal.

Bind authenticated principals to peer names, grant and assigned sides at M. Validate each ready posting against that binding before publication. Specify whether an upstream interpreter supplies these checks or revise the claim of verbatim reuse. Test one participant submitting both labels, an unrelated board reader posting readiness, and a valid pair. Only the last should become ready.

### R2-7 · Medium · Stream engineer · 237–244, 284

**One presence observation can replace another.** [observe](../../src/cljc/dao/stream/remote_route.cljc#L78) keys candidates by peer, board and incarnation. An HTTP heartbeat following a UDP registration on the same board replaces the UDP endpoint. The inverse ordering can lose the HTTP advertisement. The posted fact has no specified trusted transport discriminator.

Preserve transport provenance at M and retain candidates per transport, or compose separate observation states. Test both arrival orders, periodic refresh and independent expiry. Keep the existing source, identity, request and deadline checks in punch.

## Verification

Static comparison against the earlier report, HTTP core, NIO and wire implementations, WebSocket profiles, remote meeting and route code, relevant test sources and RFC 9110. Findings describe missing design requirements or conflicts with existing behavior. No implementation changes, runtime tests, builds or lint. All seven R2 findings remain open.
