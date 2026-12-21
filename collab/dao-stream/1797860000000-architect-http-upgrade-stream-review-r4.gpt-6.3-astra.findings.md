Coding-Agent: codex
Model: gpt-6.3-astra
Session-ID: 01a29810-9feb-7a03-a45f-a3b3074973d1
Completed-GMT: 2026-12-21 15:03:16 GMT  
Completed-Local: 2026-12-21 22:03:16 Asia/Ho_Chi_Minh

# HTTP upgrade r4 — Architecture and stream engineering review

**Role:** Lead System Architect & Stream Engineer  
**Target:** [dao.stream.http.upgrade.md](../../docs/design/dao.stream.http.upgrade.md) (r4)  
**Prior review:** [HTTP upgrade r3b findings](1797842010000-architect-http-upgrade-stream-review-r3b.gpt-6.3-astra.findings.md)

## Decision — revise before commissioning

R4 resolves seven of the nine previous findings at design level. The remaining two are partial. One additional integration blocker concerns the representation of the post-upgrade lease.

| Milestone | Commissioning | Remaining blocker |
|---|---|---|
| M1 — Generalized HTTP Upgrade & WebSocket adoption | **Withheld** | R4-1 |
| M2 — Native framing equivalence, TLS & browser authentication | **Withheld** | R4-2 |
| M3 — Authenticated rendezvous & relay | **Withheld** | R4-3 |

All three corrections are localized. The architecture, milestone separation and ownership model can remain intact. Each milestone may be commissioned independently once its corresponding blocker is corrected.

## 1. Disposition of R3-1 through R3-9

All line citations refer to the reviewed r4 document.

| ID | Disposition | R4 evidence and assessment |
|---|---|---|
| R3-1 | **Resolved** | [66–70](../../docs/design/dao.stream.http.upgrade.md#L66), [105–108](../../docs/design/dao.stream.http.upgrade.md#L105), [125](../../docs/design/dao.stream.http.upgrade.md#L125), [170–180](../../docs/design/dao.stream.http.upgrade.md#L170), [308](../../docs/design/dao.stream.http.upgrade.md#L308). Worker-owned admission ticks, separate authorization and resource lifetimes, final reversible revalidation and adopter-owned lapse resolve the temporal issue. R4-1 identifies a separate representation mismatch. |
| R3-2 | **Resolved** | [119–131](../../docs/design/dao.stream.http.upgrade.md#L119), [299](../../docs/design/dao.stream.http.upgrade.md#L299), [309](../../docs/design/dao.stream.http.upgrade.md#L309). Pre-admission overflow produces no terminal. Unsuccessful admission clears the buffer. Post-admission overflow follows idempotent exchange reclamation. |
| R3-3 | **Resolved** | [135–151](../../docs/design/dao.stream.http.upgrade.md#L135), [174–185](../../docs/design/dao.stream.http.upgrade.md#L174), [310](../../docs/design/dao.stream.http.upgrade.md#L310). Mandatory nonempty ordered `426` advertisement, Upgrade connection option, interim response ordering and outstanding-byte accounting are explicit. |
| R3-4 | **Resolved** | [85–95](../../docs/design/dao.stream.http.upgrade.md#L85), [176–186](../../docs/design/dao.stream.http.upgrade.md#L176), [311](../../docs/design/dao.stream.http.upgrade.md#L311). Dedicated literal-`true` success recognition preserves ordinary seam semantics and contains post-commit failures within the adopter. |
| R3-5 | **Resolved** | [214–221](../../docs/design/dao.stream.http.upgrade.md#L214), [315](../../docs/design/dao.stream.http.upgrade.md#L315). Application-value octets, UTF-8 measurement, envelope overhead, variable WebSocket headers and role-dependent masking are covered. |
| R3-6 | **Partial** | [225–235](../../docs/design/dao.stream.http.upgrade.md#L225), [316](../../docs/design/dao.stream.http.upgrade.md#L316). Atomic projected occupancy, exact fit, drain retry, cumulative-only exceptions and pending overflow are defined. Existing drain-sensitive host counters do not uniformly measure framed wire occupancy. See R4-2. |
| R3-7 | **Resolved** | [194–202](../../docs/design/dao.stream.http.upgrade.md#L194), [317](../../docs/design/dao.stream.http.upgrade.md#L317). Browser opaque failure handling is separated from native HTTP status classification. Quarantine covers message reassembly, byte and control-frame bounds, and expiry. |
| R3-8 | **Resolved** | [256](../../docs/design/dao.stream.http.upgrade.md#L256), [263–266](../../docs/design/dao.stream.http.upgrade.md#L263), [322](../../docs/design/dao.stream.http.upgrade.md#L322). Authenticated requester identity, trusted target resolution, distinct principals and authorization before allocation are explicit. |
| R3-9 | **Partial** | [267–289](../../docs/design/dao.stream.http.upgrade.md#L267), [322](../../docs/design/dao.stream.http.upgrade.md#L322). Complete grant binding, canonical correlation incarnation, duplicate handling, refusal timing and local dependency checks are specified. The authenticated pair-request admission and published correlation fields still need an explicit mapping to the existing protocol. See R4-3. |

**Totals:** 7 Resolved, 2 Partial, 0 Open.

Resolved means that the original design objection has been addressed. Runtime implementation and acceptance evidence remain outstanding.

---

## 2. Remaining commissioning blockers

### R4-1 · High · Lead System Architect · M1 — Lease representation fails the named validator

**Design:** [69](../../docs/design/dao.stream.http.upgrade.md#L69), [107–108](../../docs/design/dao.stream.http.upgrade.md#L107), [170](../../docs/design/dao.stream.http.upgrade.md#L170), [180](../../docs/design/dao.stream.http.upgrade.md#L180), [308](../../docs/design/dao.stream.http.upgrade.md#L308)

**Evidence:** [dao.lease.md:54–70](../../docs/design/dao.lease.md#L54), [lease.cljc:78–92](../../src/cljc/dao/lease.cljc#L78), [lease.cljc:577–586](../../src/cljc/dao/lease.cljc#L577)

R4's example supplies:

```clojure
:grant/lease {:duration {:ms 120000}}
```

Lines 108 and 170 direct the implementation to validate the lease with `lease/duration?`. That predicate accepts a single-entry map whose value is a positive integer within the magnitude bound.

Consequently:

```clojure
(lease/duration? {:duration {:ms 120000}}) ; false
(lease/duration? {:ms 120000})             ; true
```

A literal implementation rejects the document's valid example during Prepare.

The authorization arithmetic at line 107 also needs to identify the scalar millisecond magnitude extracted from the composed tick reading. The governing tick constructor carries a unit-tagged reading.

**Concrete fix**

Choose one representation consistently. The simplest is:

```clojure
:grant/lease {:ms 120000}
```

Alternatively, retain the wrapper and explicitly validate `(:duration grant-lease)`.

Require compatibility with the composition's unit table and extract normalized millisecond readings before authorization arithmetic. Preserve the final pre-Commit check and Commit-anchored resource lifetime.

**Gate test**

Pass the exact documented valid upgrade decision through the real lease predicate and Prepare validator. Exercise malformed durations, unsupported units, excessive magnitudes, expiry at the final reversible point and successful Commit followed by adopter-owned lapse.

**Sign-off consequence:** M1 is otherwise ready for commissioning.

### R4-2 · High · Stream Engineer · M2 — Drain-sensitive counters and framed occupancy use different units

**Design:** [214–221](../../docs/design/dao.stream.http.upgrade.md#L214), [227–235](../../docs/design/dao.stream.http.upgrade.md#L227), [315–316](../../docs/design/dao.stream.http.upgrade.md#L315)

**Evidence:** [dao.stream.ws.md:481–508](../../docs/design/dao.stream.ws.md#L481), [ws.cljc:175–208](../../src/cljc/dao/stream/ws.cljc#L175), [ws/jvm.clj:94–97](../../src/clj/dao/stream/ws/jvm.clj#L94), [ws/browser.cljs:92](../../src/cljs/dao/stream/ws/browser.cljs#L92)

R4 correctly computes the complete proposed wire-record size and requires drain-sensitive `:queued-bytes`.

However, drain sensitivity alone does not establish that the existing backlog includes framing overhead.

- The JVM WebSocket client counts submitted payload sizes.
- The browser seam directly exposes `WebSocket.bufferedAmount`.
- WHATWG defines that property using queued application-data bytes. WebSocket framing and masking overhead are outside that measurement. [WHATWG WebSockets — bufferedAmount](https://websockets.spec.whatwg.org/#dom-websocket-bufferedamount)

Adding the complete next wire-record size to a backlog measured in payload bytes undercounts the framing overhead of previously queued records. Repeated small records make the discrepancy cumulative.

The capacity guarantee at line 300 therefore does not follow from the proposed admission rule on every currently eligible seam.

**Concrete fix**

Declare the accounting basis required for framed-byte equivalence.

- Require a drain-sensitive counter covering all outstanding framed octets, or an equivalent conservative reservation ledger with reliable release evidence.
- Explicitly classify seams exposing payload-only backlog as a separate capability unless they supply the additional accounting.
- Apply capacity validation and projected admission against the same accounting basis.
- Preserve the existing cumulative-only classification for seams without drain evidence.

**Gate test**

Queue multiple small masked and unmasked records without draining. Measure outstanding payload and framed bytes independently. Verify refusal before the framed budget is exceeded, followed by successful retry after drain.

Exercise the actual JVM client and browser seam, alongside a raw framed-byte adopter. Require demonstrated accounting equivalence before granting the same bounded-writer classification.

**Sign-off consequence:** M2 remains withheld. The codec, browser authentication and TLS design can proceed independently of this correction.

### R4-3 · Medium · Lead System Architect & Stream Engineer · M3 — Canonical correlation needs an explicit wire mapping

**Design:** [266–285](../../docs/design/dao.stream.http.upgrade.md#L266), [288–289](../../docs/design/dao.stream.http.upgrade.md#L288), [322](../../docs/design/dao.stream.http.upgrade.md#L322)

**Evidence:** [remote_meet.cljc:354–397](../../src/cljc/dao/stream/remote_meet.cljc#L354), [remote_route.cljc:87–110](../../src/cljc/dao/stream/remote_route.cljc#L87), [remote_route.cljc:512–521](../../src/cljc/dao/stream/remote_route.cljc#L512)

R4 establishes the correct authority model. Both participants echo the original pair request's correlation incarnation, independently of their own local incarnations.

Two interface details remain unresolved.

1. The existing meeting implementation accepts an uncorrelated `{:meet/pair B}` request. R4's grant requires an original request ID and correlation incarnation, while its acceptance example still uses the uncorrelated form.
2. Existing `remote-route/observe` consumes `:meet/request` and `:meet/incarnation`. R4 introduces `:correlation-inc` in the active grant and requires peers to echo it, without explicitly defining its mapping into the published readiness fact.

A literal implementation can allocate an authenticated pair whose correlation cannot satisfy `remote-route/ready?`, or publish a readiness fact that the existing observer ignores.

**Concrete fix**

Require non-nil request ID and incarnation before authenticated pair allocation, or explicitly specify authoritative correlation minting and its return path.

Define the canonical published readiness shape, preserving the existing observer vocabulary where practical:

```clojure
{:meet/ready               lease-id
 :meet/side                side
 :meet/request             pair-req-id
 :meet/incarnation         correlation-inc
 :meet/grantor             grantor
 :meet/grantor-incarnation grantor-inc}
```

Construct those fields from the validated active grant. Keep the authenticated principal check at M and local projection initialization at the receiving route.

**Gate test**

Drive an authenticated pair request through the actual meeting interpreter, board and `remote-route/observe` using two different participant incarnations. Verify both canonical readiness facts produce the expected `ready?` result and subsequent attachment.

Exercise missing request ID, missing incarnation, conflicting correlation, duplicate readiness and stale grantor epoch. Invalid requests must allocate no pair resources.

**Sign-off consequence:** M3's identity and authorization model is accepted. The remaining blocker concerns the portable correlation interface.

---

## 3. Properties accepted without further design revision

- Worker-local binding preserves portable gate interpretation and exclusive socket ownership.
- Authorization validity is grounded in worker tick evidence, with final reversible revalidation and separate post-Commit custody.
- Pre-admission drops and admitted-exchange reclamation have distinct terminal semantics.
- The proposed `426`, offer-selection and interim-response rules satisfy the reviewed obligations of [RFC 9110 §7.8](https://www.rfc-editor.org/rfc/rfc9110.html#section-7.8).
- Literal-`true` Commit recognition closes the permissive seam-result issue.
- Registered codec profiles, UTF-8 octet measurement and role-dependent WebSocket framing are correctly distinguished.
- Browser failure classification respects the information available to scripts under [WHATWG WebSockets](https://websockets.spec.whatwg.org/#feedback-from-the-protocol).
- Pre-deposit bounds remain independent of downstream reader retention.
- Transport-separated presence and UDP confirmation remain intact.
- Requester authority, target resolution, two-principal grants and synchronous versus asynchronous refusal semantics are coherent.

## 4. Verification

**Reviewed artifact**

- Path: `docs/design/dao.stream.http.upgrade.md`
- Revision: r4
- Length: 322 lines
- SHA-256: `e6ff6fc518cf38900509cd9f4f91920b1f791d0b8baf16574c40093476ad835f`

The digest was unchanged across the review.

**Checked**

- Full r4 document and all nine findings in the specified r3b report.
- Governing contracts [dao.lease.md](../../docs/design/dao.lease.md), [dao.stream.md](../../docs/design/dao.stream.md), [dao.stream.http.md](../../docs/design/dao.stream.http.md) and [dao.stream.ws.md](../../docs/design/dao.stream.ws.md).
- RFC 9110 §7.8 and WHATWG WebSockets, including handshake failure observability and buffered-byte semantics.
- Live lease validation and tick constructors.
- HTTP core, wire encoder/parser and JVM NIO host.
- WebSocket core, handshake, RFC 6455 framing, Transit profile, JVM, Node and browser queue seams.
- Remote meeting grant/request handling and route observation/readiness logic.

**Scope:** Static architecture and source review. No runtime tests, builds or lint were executed. The gate tests above are proposed acceptance criteria.

**Repository changes:** None.

## Final disposition

**Revise before commissioning.** Seven previous blockers are resolved. The remaining corrections concern the lease validator input, framed-byte queue accounting and canonical rendezvous correlation. No architectural redesign is required.
