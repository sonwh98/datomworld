Coding-Agent: codex
Model: gpt-6.3-astra
Session-ID: 01a29810-9feb-7a03-a45f-a3b3074973d1
Completed-GMT: 2026-12-21 10:07:01 GMT  
Completed-Local: 2026-12-21 17:07:01 Asia/Ho_Chi_Minh

# HTTP upgrade r3 — Architecture and stream engineering review

**Role:** Lead System Architect & Stream Engineer  
**Target:** [dao.stream.http.upgrade.md](../../docs/design/dao.stream.http.upgrade.md) (r3, including the Prepare lease expiry patch)  
**Prior review:** [HTTP upgrade r2 findings](1797782356761-architect-http-upgrade-stream-review-r2.gpt-6.findings.md)  
**Review type:** Read-only design reconciliation against existing implementations and governing contracts

## Decision — revise before commissioning

R3 substantially improves the design. The portable decision and worker-local binding, explicit waiting state, derived handshake headers, registered codec profiles, and transport-separated presence address the principal structural objections in r2.

Four of the seven previous findings are resolved at design level. Three remain partial. The new Prepare expiry check establishes an important requirement, but its clock domain and relationship to Commit remain underspecified.

The remaining issues are sufficiently localized that commissioning should remain independent by milestone.

| Milestone | Sign-off | Blocking findings |
|---|---|---|
| M1 — Generalized HTTP Upgrade & WebSocket adoption | **Withheld** | R3-1, R3-2, R3-3, R3-4 |
| M2 — Native framing, TLS & browser authentication | **Withheld** | R3-5, R3-6, R3-7 |
| M3 — Authenticated rendezvous & relay | **Withheld** | R3-8, R3-9 |

M1 can proceed independently once its four findings are reconciled. Native framing equivalence and authenticated rendezvous should not delay that work.

One reviewer applied both role guides. This report does not constitute an independent second sign-off.

## 1. Disposition of R2-1 through R2-7

Line references in this table refer to the reviewed r3 document.

| ID | Prior concern | Disposition | Evidence and assessment |
|---|---|---|---|
| R2-1 | Portable admission, local registration and wire binding | **Partial** | 59–73, 92–104, 150–159, 263. Worker-local binding removes the cross-peer registry problem and abandoned permits. Header derivation is explicit. Line 153 adds expiry validation, but the portable lease's time basis and validity through Commit remain unspecified. See R3-1. |
| R2-2 | Custody of early bytes across delayed decisions | **Resolved** | 106–120, 150–167, 264. Waiting begins before request publication, reads are suspended, queued deliveries have ordered custody, and the aggregate cap, refusal, timeout, EOF and replay paths are specified. R3-2 identifies a separate admission-boundary ambiguity. |
| R2-3 | Missing Upgrade connection option on `426` | **Resolved** | 132–134, 265. The named final-response encoder now explicitly emits `Connection: Upgrade, close` whenever advertising an upgrade. R3-3 covers additional RFC requirements beyond the original missing option. |
| R2-4 | Registered codecs, message kinds, profile selection and TLS termination | **Resolved** | 175–177, 185–194, 213–222, 270. Both registered profiles, native UTF-8 encoding, single-profile client offers, exact response selection and the TLS terminator are specified. |
| R2-5 | Queue saturation, uncarryable records and reader lag | **Partial** | 195–209, 271. Reader retention is correctly separated from pre-deposit buffering. The capacity formula and writer outcomes still fail to establish equivalent behavior for actual WebSocket wire sizes and partially occupied queues. See R3-5 and R3-6. |
| R2-6 | Participant provenance and authenticated readiness | **Partial** | 236–245, 277. Assigned-side verification and two-principal grants are specified. The source of the target principal, the meaning of `:meet/pair`, and binding of readiness correlation to the grant remain incomplete. See R3-8 and R3-9. |
| R2-7 | Cross-transport presence overwrite | **Resolved** | 229–235, 276. Trusted transport stamping, independent observation keys, freshness and UDP-specific confirmation are explicit. |

**Disposition totals:** 4 Resolved, 3 Partial, 0 Open.

Resolved denotes an adequate design requirement for the original finding. Implementation and acceptance-test evidence are still required.

---

## 2. Milestone 1 — Generalized HTTP Upgrade & WebSocket adoption

### R3-1 · High · Lead System Architect · Portable lease time basis and Commit validity

**Design:** [65–68](../../docs/design/dao.stream.http.upgrade.md#L65), [94–99](../../docs/design/dao.stream.http.upgrade.md#L94), [150–163](../../docs/design/dao.stream.http.upgrade.md#L150), [263](../../docs/design/dao.stream.http.upgrade.md#L263)

**Evidence:** [dao.lease.md:54–70](../../docs/design/dao.lease.md#L54), [105–117](../../docs/design/dao.lease.md#L105)

The patch at line 153 requires the worker to verify that `:grant/lease` is well formed and unexpired against its current monotonic clock.

Two issues remain.

First, the portable gate may execute on another peer. An absolute deadline derived from that peer's monotonic clock has no established relationship to the owning worker's clock. A duration alone also cannot establish how much authorization time elapsed before the decision reached the worker.

The governing lease contract explicitly supplies time through composed tick streams. Its comparability guarantee applies to readings on the relevant stream.

Second, expiry is checked before scope resolution, quota reservation, encoding and adopter initialization. The lease can expire during those operations. The serialized event loop prevents competing connection transitions, but elapsed time can still advance.

The acceptance criterion at line 263 explicitly requires expiry during Prepare to be handled.

**Concrete fix**

- Define the portable lease representation, units, authority and time basis.
- Distinguish the authorization validity window from the post-upgrade resource lease if they have different starting events.
- Derive the local deadline from explicitly comparable evidence or a worker-owned admission epoch.
- Supply time to lease interpretation through the composition's declared tick evidence.
- Revalidate authorization at the last reversible point immediately before Commit. Reject expiry at that boundary and release every reservation.
- Specify the adopter's lease ownership and reclamation activation at Commit.

**Gate test**

Use independently controlled gate and worker clocks with different monotonic origins. Exercise delayed decision delivery, expiry before Prepare, expiry during adopter initialization, expiry exactly at Commit, and valid admission followed by post-commit lapse.

For every pre-commit expiry, assert zero `101` bytes, exactly one `:http/closed` for the admitted exchange, and no retained quota or write reservation. Post-commit lapse must be reclaimed exclusively by the adopter.

### R3-2 · Medium · Stream Engineer · Overflow before HTTP admission has no exchange to terminate

**Design:** [81–90](../../docs/design/dao.stream.http.upgrade.md#L81), [110–119](../../docs/design/dao.stream.http.upgrade.md#L110), [254–255](../../docs/design/dao.stream.http.upgrade.md#L254), [264](../../docs/design/dao.stream.http.upgrade.md#L264)

**Evidence:** [http.cljc:213–263](../../src/cljc/dao/stream/http.cljc#L213), [http/wire.cljc:238–280](../../src/cljc/dao/stream/http/wire.cljc#L238), [http/nio.clj:114–133](../../src/clj/dao/stream/http/nio.clj#L114)

The transition into `:awaiting-upgrade` intentionally occurs before `accept!`. This is correct for byte custody.

However, an oversized same-buffer `:rest` can exceed the suffix cap during that transition. Line 116 unconditionally requires dropping the exchange and depositing `:http/closed`.

At that point, the existing HTTP boundary may not have minted an exchange ID or deposited a request. `accept!` creates the exchange internally. It also distinguishes `:http/full`, `:http/stopped`, `:http/too-large` and `:http/gone` from successful admission.

The current NIO parser already handles pre-admission overflow separately.

**Concrete fix**

Specify two overflow transitions.

- Before successful admission, close the connection without synthesizing an HTTP terminal for an exchange that never existed.
- After successful admission, reclaim through the existing idempotent exchange ownership path and produce exactly one terminal.

Define cleanup of the waiting buffer for every unsuccessful `accept!` outcome, including failed request deposit.

**Gate test**

Deliver an oversized suffix with the terminating request-head bytes, then repeat with the overflow occurring in a queued delivery after successful admission. Include full, stopped and failed-ingress cases.

Assert no orphan terminal, no missing terminal for an admitted request, no duplicate close, and no retained early buffer.

### R3-3 · Medium · Stream Engineer · Complete the RFC 9110 §7.8 response obligations

**Design:** [124–134](../../docs/design/dao.stream.http.upgrade.md#L124), [150–167](../../docs/design/dao.stream.http.upgrade.md#L150), [265](../../docs/design/dao.stream.http.upgrade.md#L265)

**Evidence:** [http/wire.cljc:149–167](../../src/cljc/dao/stream/http/wire.cljc#L149), [246–289](../../src/cljc/dao/stream/http/wire.cljc#L246), [327–355](../../src/cljc/dao/stream/http/wire.cljc#L327), [http/nio.clj:114–124](../../src/clj/dao/stream/http/nio.clj#L114)

R3 correctly specifies protocol grammar, case-insensitive protocol-name matching, offer binding, and the Upgrade connection option on final responses.

Two additional obligations from [RFC 9110 §7.8](https://www.rfc-editor.org/rfc/rfc9110.html#section-7.8) deserve explicit coverage.

1. Every `426` must advertise acceptable protocols in descending preference order. Line 134 determines the connection option when an Upgrade field exists, but leaves a generic `426` without that field admissible.
2. A received Upgrade request carrying `Expect: 100-continue` requires an interim `100` before a subsequent `101`.

The current wire parser and NIO implementation already carry the interim-response signal. The generalized handoff must preserve its ordering, including when the interim response remains partially queued.

**Concrete fix**

Require `wire/encode-head` to reject a `426` lacking a valid, nonempty acceptable-protocol advertisement. Preserve ordered preferences.

Require every host to honor `:continue?` before processing the successful upgrade outcome. Include any outstanding interim bytes in write-capacity accounting and preserve the queue order `100 → 101 → adopter output`.

**Gate test**

- Reject `426` without Upgrade and malformed or empty advertisements.
- Verify multiple advertised protocols retain preference order.
- Verify the final WebSocket `426` includes all three required fields specified at line 134.
- Feed an eligible request containing `Expect: 100-continue` and force a partial interim write. Assert the exact wire order and absence of adopter bytes before the complete `101`.
- Retain ordinary response `Connection: close` behavior.

### R3-4 · Medium · Stream Engineer · Upgrade success must require an explicit positive seam result

**Design:** [83–90](../../docs/design/dao.stream.http.upgrade.md#L83), [159–167](../../docs/design/dao.stream.http.upgrade.md#L159), [266](../../docs/design/dao.stream.http.upgrade.md#L266)

**Evidence:** [http.cljc:104–109](../../src/cljc/dao/stream/http.cljc#L104), [123–157](../../src/cljc/dao/stream/http.cljc#L123), [287–322](../../src/cljc/dao/stream/http.cljc#L287)

The proposed `perform!` invokes the existing `seam-ok?` helper and defines success as `:upgrade!` returning `true`.

The existing helper accepts every return value except literal `false`. A missing explicit return, `nil`, or an unintended result map therefore becomes success when routed through that helper.

For response writes, the existing permissive convention may be intentional. For an irreversible custody transfer, it permits `:http/upgraded` to be deposited without positive evidence that the adopter owns the connection.

**Concrete fix**

Give `:upgrade!` a strict boolean contract and a dedicated invocation path that recognizes only literal `true` as successful Commit.

Require every failure before Commit to return `false` or throw before ownership changes. Require the host to contain all failures after the irreversible transition inside adopter-owned handling, including failures during early-buffer replay.

Preserve the existing helper's semantics for ordinary HTTP operations unless separately commissioned.

**Gate test**

Inject an absent seam, `nil`, `false`, an unexpected result map, a Prepare exception and an explicit successful Commit. Exercise both immediate and parked terminal deposition.

Only explicit successful Commit may produce `:http/upgraded`. An adopter failure after Commit must never produce an HTTP close or a second HTTP terminal.

### M1 properties accepted

- Portable decisions contain ordinary values and no host-local handles.
- The worker owns connection generation, local scope resolution and adopter construction.
- Caller-controlled protocol and framing headers cannot override derived handshake fields.
- The HTTP core retains exclusive claim ownership and flat terminal deposition.
- Immediate and parked terminal paths are both covered.
- The waiting state gives queued early bytes explicit custody.
- The protocol grammar supports versioned offers without collapsing version distinctions.
- HTTP/1.1 validation is specified at both parser entry points.
- The shared WebSocket decision separates semantic validation from wire encoding.
- Post-commit disconnects belong exclusively to the adopter.

---

## 3. Milestone 2 — Native framing equivalence, TLS and browser authentication

### R3-5 · High · Stream Engineer · Capacity validation does not cover actual WebSocket wire sizes

**Design:** [189–205](../../docs/design/dao.stream.http.upgrade.md#L189), [255](../../docs/design/dao.stream.http.upgrade.md#L255), [270–271](../../docs/design/dao.stream.http.upgrade.md#L270)

**Evidence:** [ws.cljc:125–142](../../src/cljc/dao/stream/ws.cljc#L125), [270–283](../../src/cljc/dao/stream/ws.cljc#L270), [390–426](../../src/cljc/dao/stream/ws.cljc#L390), [ws/rfc6455.cljc:205–210](../../src/cljc/dao/stream/ws/rfc6455.cljc#L205), [transit.cljc:108–117](../../src/cljc/dao/stream/transit.cljc#L108)

The formula `4 + max-value-bytes` is appropriate for the native length-prefixed record when the value limit describes its complete encoded payload.

It does not establish sufficient capacity for the WebSocket binding.

The existing WebSocket implementation introduces three distinct differences.

- The codec encodes a `{:ws/frame :ws/value :ws/value value}` envelope.
- RFC 6455 frame headers have variable size and client masking adds four bytes.
- `payload-size` currently counts characters for text payloads. UTF-8 byte length can exceed this count.

For the proposed default payload limit of 65,536 bytes, a single unmasked WebSocket frame requires 65,546 bytes and a masked frame requires 65,550 bytes, even before accounting for any application envelope outside the stated limit.

A queue complying with the proposed minimum of 65,540 bytes can therefore reject a permitted WebSocket record while empty.

**Concrete fix**

Define the exact object measured by `max-value-bytes`, including whether transport-specific envelopes are inside that budget.

Derive capacity requirements independently for each binding.

- Native records include the four-byte prefix.
- WebSocket records include the encoded transport envelope where applicable, RFC 6455 framing and role-dependent masking.
- Text byte budgets use encoded UTF-8 octets.
- Pending, inbound and outbound accounting use declared, consistent units.

Specify which envelope or framing overhead is excluded from cross-binding application-value equivalence.

**Gate test**

Exercise both profiles at framing boundaries 125/126 and 65,535/65,536, including multibyte Transit-JSON strings and both WebSocket roles.

For each binding, verify the smallest permitted queue carries its maximum permitted record while empty. Reject insufficient configurations at assembly. Verify one-byte-over-limit values fail permanently without consuming queue capacity.

### R3-6 · High · Stream Engineer · Writer equivalence omits projected occupancy and queue observability

**Design:** [195–209](../../docs/design/dao.stream.http.upgrade.md#L195), [271](../../docs/design/dao.stream.http.upgrade.md#L271)

**Evidence:** [ws.cljc:156–208](../../src/cljc/dao/stream/ws.cljc#L156), [270–283](../../src/cljc/dao/stream/ws.cljc#L270), [504–506](../../src/cljc/dao/stream/ws.cljc#L504)

The revised pressure table correctly distinguishes high water from the hard ceiling. It leaves the next record's admission ambiguous.

Consider a queue with capacity 100, high water 80, current occupancy 70 and an encoded record requiring 40 bytes. The existing occupancy is below both thresholds, but admitting the entire record would exceed capacity.

R3 does not determine whether this operation returns `:full`, closes the connection, or partially admits bytes.

There is a second incompatibility. Existing `ws/send-bounded!` uses the host's `:queued-bytes` when available. Otherwise it uses cumulative sent bytes and does not implement transient high-water signaling. A healthy, fully drained connection can therefore reach its cumulative limit.

The present WebSocket sender also does not impose the proposed encoded-size rejection before `send-bounded!`.

**Concrete fix**

Specify a shared admission rule over the current queued bytes and complete proposed wire size.

1. Reject permanently oversized values before queue mutation.
2. Preserve terminal handling for already-closed connections and the declared hard-ceiling condition.
3. Return transient `:dao.stream/full` when a permitted record cannot fit in the remaining capacity.
4. Admit the entire record atomically or admit none of it.
5. Require observable, drain-sensitive queue accounting for bindings claiming equivalent high-water behavior.

Explicitly commission the required WebSocket changes or limit the equivalence claim to host seams providing those guarantees.

Define pre-deposit overflow behavior consistently with the existing WebSocket teardown path.

**Gate test**

Run a common writer-outcome corpus covering:

- A record exceeding remaining capacity while backlog is below high water.
- An exact-fit record.
- High-water refusal, drain and successful retry.
- Hard-ceiling teardown.
- Repeated send-and-drain cycles whose cumulative traffic exceeds the configured queue limit.
- A seam without `:queued-bytes`.
- Pending-value and pending-byte overflow.
- An inactive observer after successful deposit.

Assert identical declared outcomes, bounded occupancy, and zero partial record admission.

### R3-7 · Medium · Lead System Architect · Browser fallback cannot depend on an observable handshake status

**Design:** [178–183](../../docs/design/dao.stream.http.upgrade.md#L178), [272](../../docs/design/dao.stream.http.upgrade.md#L272)

**Evidence:** [WHATWG WebSockets — Feedback from the protocol](https://websockets.spec.whatwg.org/#feedback-from-the-protocol)

The policy correctly prohibits fallback following `401`, `403` or `429`. Native HTTP clients can inspect those statuses.

Browser JavaScript using the standard WebSocket API cannot reliably distinguish an HTTP `403` handshake rejection from other opening-handshake failures. The browser deliberately limits the failure details exposed to scripts.

The acceptance criterion requiring a real browser to establish that a `403` never triggers fallback therefore needs an explicit client policy that works with the available evidence.

**Concrete fix**

Separate native HTTP status classification from browser WebSocket failure classification.

For browsers, treat an opaque handshake failure as terminal for automatic fallback unless a separately authorized discovery or bootstrap exchange has established a safe alternative. Maintain the Origin restriction and the quarantine until successful authentication.

Define the pre-auth allowance in terms of bounded authentication messages and bytes, including the handling of fragmented WebSocket messages and control frames.

**Gate test**

Use a real browser against endpoints producing an Origin denial, authentication denial, unavailable upgrade path and successful authenticated upgrade.

Observe actual server-side requests to subsequent bindings. Verify opaque failures do not cause unauthorized fallback, denied clients cannot reach a served table, and a valid authenticated client can proceed.

Exercise fragmented authentication messages, oversized pre-auth input and authentication deadline expiry.

### M2 properties accepted

- Discovery uses the existing registered codec names.
- CBOR remains binary and Transit-JSON remains text over WebSocket.
- Native Transit-JSON requires validated UTF-8.
- A client offers one selected profile and rejects a missing or mismatched selection.
- Both deployment topologies identify a TLS termination boundary.
- The raw HTTP listener receives cleartext HTTP/1.1.
- Browser authentication starts with an empty table view and bounded quarantine.
- Native record length is checked before payload allocation.
- Pre-deposit buffering is independent of downstream reader consumption.
- Failed receiving-medium deposits cause observable transport closure.

The existing client's permissive missing-subprotocol behavior at [ws/upgrade.cljc:366–380](../../src/cljc/dao/stream/ws/upgrade.cljc#L366) is an implementation delta already covered by r3 lines 194 and 270. It is not an additional design blocker.

---

## 4. Milestone 3 — Authenticated rendezvous, direct UDP and relay

### R3-8 · High · Lead System Architect · Pair requests need distinct requester and target identity semantics

**Design:** [229–241](../../docs/design/dao.stream.http.upgrade.md#L229), [277](../../docs/design/dao.stream.http.upgrade.md#L277)

**Evidence:** [remote_meet.cljc:51–70](../../src/cljc/dao/stream/remote_meet.cljc#L51), [280–330](../../src/cljc/dao/stream/remote_meet.cljc#L280), [354–397](../../src/cljc/dao/stream/remote_meet.cljc#L354), [remote_meet_test.cljc:259](../../test/dao/stream/remote_meet_test.cljc#L259), [886–892](../../test/dao/stream/remote_meet_test.cljc#L886)

Line 237 requires rejecting `:meet/here` and `:meet/pair` claims that do not match the authenticated principal's authorized peer identity.

Those fields have different meanings in the existing protocol.

- `:meet/here` identifies the announcing peer.
- `:meet/pair` names the requested counterparty.

The existing tests explicitly show an asker requesting a pair for another peer.

Applying the same identity equality test to both fields would reject an ordinary A-to-B pair request. Relaxing it without defining an authoritative lookup leaves `principal-b` at lines 238–240 unexplained.

The existing `:meet/from` is a channel attachment identity. It cannot generally stand in for a portable authenticated principal.

**Concrete fix**

Declare separate authority for each field.

- Derive the requester principal and requester peer from the authenticated admission.
- Validate the announcing peer against that principal for `:meet/here`.
- Interpret `:meet/pair` as the target peer identifier.
- Resolve the target through an explicit trusted peer-to-principal binding at M.
- Apply pair authorization before allocating rings or authoring a grant.
- Require distinct principals for the two-principal profile.
- Define the outcome for unknown, stale, ambiguous or unauthorized target bindings.

Keep attachment provenance, authenticated principal and advertised peer identity as distinct facts.

**Gate test**

Authenticate A and B independently. Request `{:meet/pair B}` from A and verify the resulting grant binds the correct principals and complementary sides.

Exercise an unauthorized self-announcement, an unknown target, two peer aliases belonging to the same principal, stale target evidence and an unauthorized pair request.

Rejected requests must allocate no ring, renewal medium, lease or active-pair capacity.

### R3-9 · High · Lead System Architect & Stream Engineer · Readiness correlation must be bound to the active grant

**Design:** [238–245](../../docs/design/dao.stream.http.upgrade.md#L238), [277](../../docs/design/dao.stream.http.upgrade.md#L277)

**Evidence:** [remote_meet.cljc:354–397](../../src/cljc/dao/stream/remote_meet.cljc#L354), [remote_route.cljc:63–110](../../src/cljc/dao/stream/remote_route.cljc#L63), [512–521](../../src/cljc/dao/stream/remote_route.cljc#L512)

R3 correctly requires an authenticated principal to match its assigned side before readiness publication.

The proposed grant record at line 239 contains the lease, principals and sides. Line 241 verifies `[lease-id side]`. The receiving route, however, requires correlated observations for `[board lease-id req-id inc]`.

The design does not explicitly establish where M obtains the authorized request and incarnation values for readiness verification. It also leaves unclear which incarnation the target must echo when the two peers have different incarnations.

The existing implementation simply republishes a syntactically valid readiness value. `remote-route/ready?` subsequently checks label presence and correlation among observations. `acknowledge-ready` checks locally initialized dependencies.

These mechanisms require M to establish the authoritative correlation before publication. The stale-incarnation test at line 277 cannot be derived completely from the proposed grant shape.

The design should also distinguish an authenticated peer's readiness declaration from independently established proof that the peer initialized its projections.

**Concrete fix**

Extend M's local active-grant binding, or its explicitly associated correlation state, with:

- Grantor and grantor incarnation.
- Board identity and lease ID.
- Original pair request ID.
- The defined correlation incarnation and any required participant incarnations.
- Both authenticated principals and assigned sides.
- Active or lapsed status.

Validate readiness against the complete binding immediately before publication. Construct the published readiness fact from validated grant evidence and the authorized side. Define duplicate handling and reject stale or conflicting correlation.

Specify whether refusal occurs synchronously through request middleware or asynchronously through a correlated refusal fact. An interpreter processing an already successful append cannot retroactively change that append's outcome.

Retain local projection initialization as an independent prerequisite for `acknowledge-ready`.

**Gate test**

Use two authenticated peers with distinct incarnations and one active grant.

Exercise:

- Correct principals and sides with valid correlation.
- Correct principal and side with an incorrect request ID.
- A stale incarnation and a stale grantor epoch.
- Repeated readiness from one side.
- A delayed second peer.
- Lapse between request admission and readiness interpretation.
- A board gap before confirmation.
- Readiness observed before local dependency initialization.

Only the active, correctly correlated pair may reach `:attached`. No stale publication may restore readiness after lapse or gap.

### M3 properties accepted

- The receiving channel supplies trusted transport provenance.
- HTTP and WebSocket presence provide no UDP reflexive evidence.
- Transport-separated candidates prevent cross-transport replacement.
- Registration must occur through the UDP socket used for promotion.
- `remote-route/punch` retains source, request, identity and deadline checks.
- Relay remains available when UDP confirmation fails.
- Ring and renewal permissions are explicitly scoped.
- Complementary pair directions are correct.
- Local dependency initialization remains a prerequisite for attachment.
- Gap handling, capacity refusal and lease reclamation are retained as acceptance requirements.

The existing candidate key at [remote_route.cljc:78–86](../../src/cljc/dao/stream/remote_route.cljc#L78) still lacks transport. R3 line 232 explicitly commissions its replacement or equivalent separated observation states. That is a resolved design issue awaiting implementation.

---

## 5. Architectural assessment

| Invariant | Assessment |
|---|---|
| No hidden global state | Pass. Adopters, scope resolvers and connection-local bindings are explicitly composed. |
| Portable behavior through streams | Pass. The remote gate emits a portable decision and the owning worker performs local effects. |
| Explicit causality | Conditional. Admission, lease time evidence and readiness correlation require the refinements above. |
| Exclusive socket ownership | Pass at the transition-model level. Strict seam-result handling remains necessary. |
| No implicit callback coupling | Pass. Host deliveries are interpreted through serialized connection state. |
| Exactly one HTTP terminal per admitted exchange | Conditional on R3-2 and R3-4. |
| Bounded resource use | Conditional on R3-1, R3-5 and R3-6. |
| Independent commissioning | Pass. The three design milestones remain separable. |

The existing `claim!` and `finish!` architecture is an appropriate foundation. No additional global registry, shared permit store, protocol-specific HTTP core or privileged responder is justified by this review.

## 6. Recommended commissioning order

1. **M1:** Resolve R3-1 through R3-4, retain the existing four acceptance groups at lines 263–266, and add the corresponding gate cases from this review.
2. **M2:** Resolve R3-5 through R3-7 before claiming native/WebSocket transport equivalence or browser fallback compatibility.
3. **M3:** Resolve R3-8 and R3-9 before commissioning authenticated multi-tenant meeting and relay readiness.

Retain the JVM `http-kit` retirement gate at line 144 until endpoint admission, early-frame replay and disconnect parity have been demonstrated.

## 7. Verification

**Reviewed artifact**

- Path: `docs/design/dao.stream.http.upgrade.md`
- Revision: r3, including the Prepare `:grant/lease` expiry check at line 153
- Length: 277 lines
- SHA-256: `1705179f49e14ec5b00663298bfeaf5e37f6e0ed53797f7ebcf9c48eb853fd82`

The SHA-256 was checked before and after the source comparison and remained unchanged.

**Prior review reconciled**

- `collab/dao-stream/1797782356761-architect-http-upgrade-stream-review-r2.gpt-6.findings.md`
- All seven findings, R2-1 through R2-7, were individually assessed.

**Implementation evidence checked**

| Source | Review coverage |
|---|---|
| `src/cljc/dao/stream/http.cljc` | Exchange admission, seam results, exclusive claims, terminal parking, reclamation and effect dispatch. |
| `src/cljc/dao/stream/http/wire.cljc` | Request validation, header merging, Expect handling, completion, suffix accounting and final-response encoding. |
| `src/clj/dao/stream/http/nio.clj` | Socket seam, parser integration, interim responses, selector interest, EOF and write capacity. |
| `src/cljc/dao/stream/ws.cljc` | Registered profiles, payload sizing, sender pressure, pending queues, decoding and deposit loss. |
| `src/cljc/dao/stream/ws/upgrade.cljc` | Request and response validation, refusal encoding, optional subprotocol behavior and client selection. |
| `src/cljc/dao/stream/transit.cljc` | Registered Transit-JSON name, text message kind and codec profile. |
| `src/cljc/dao/stream/remote_meet.cljc` | Reflexive tagging, pair allocation, grant ownership, requester correlation and readiness publication. |
| `src/cljc/dao/stream/remote_route.cljc` | Observation keys, freshness, readiness correlation, UDP confirmation, gap handling and dependency initialization. |

**Additional evidence checked**

- [Architectural foundations](../../docs/design/datom.world.md)
- [Lease contract](../../docs/design/dao.lease.md)
- [RFC 6455 framing implementation](../../src/cljc/dao/stream/ws/rfc6455.cljc)
- [WebSocket upgrade test corpus](../../test/dao/stream/ws/upgrade_test.cljc)
- [Remote meeting tests](../../test/dao/stream/remote_meet_test.cljc)
- [RFC 9110 §7.8 — Upgrade](https://www.rfc-editor.org/rfc/rfc9110.html#section-7.8)
- [WHATWG WebSockets — Feedback from the protocol](https://websockets.spec.whatwg.org/#feedback-from-the-protocol)

**Verification scope:** Static design review and source comparison. No runtime tests, builds, lint, cross-host execution or independent implementation validation were performed. Gate tests above are proposed acceptance requirements.

**Repository changes:** None. No findings file was created.

## Final disposition

**Revise before commissioning.**

R3 closes four previous findings and substantially advances the other three. The worker-local architecture and custody transition are sound foundations. The remaining corrections concern enforceable lease timing, admission boundaries, strict ownership evidence, complete HTTP response obligations, measurable transport bounds, browser-visible failure semantics and authenticated rendezvous correlation.

M1 may be reconsidered independently after R3-1 through R3-4 are reconciled.
