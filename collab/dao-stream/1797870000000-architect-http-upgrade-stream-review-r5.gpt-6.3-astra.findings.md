Completed-GMT: 2026-12-21 16:42:13 GMT  
Completed-Local: 2026-12-21 23:42:13 Asia/Ho_Chi_Minh

# HTTP upgrade r5 — Final architecture and stream engineering sign-off

**Role:** Lead System Architect & Stream Engineer  
**Target:** [dao.stream.http.upgrade.md](../../docs/design/dao.stream.http.upgrade.md) (r5)  
**Prior review:** [HTTP upgrade r4 findings](1797860000000-architect-http-upgrade-stream-review-r4.gpt-6.3-astra.findings.md)

## Decision — approved for commissioning

R5 resolves all three outstanding r4 blockers at design level. The revised requirements are consistent with the existing implementation boundaries and explicitly identify the changes required during commissioning.

| Milestone | Commissioning decision | Remaining blockers |
|---|---|---|
| M1 — Generalized HTTP Upgrade & WebSocket adoption | **Approved** | None |
| M2 — Native framing equivalence, TLS & browser authentication | **Approved** | None |
| M3 — Authenticated rendezvous & relay | **Approved** | None |

The three milestones remain independently commissionable.

## 1. Disposition of R4-1 through R4-3

| ID | Disposition | R5 evidence and assessment |
|---|---|---|
| R4-1 | **Resolved** | [69](../../docs/design/dao.stream.http.upgrade.md#L69), [105–108](../../docs/design/dao.stream.http.upgrade.md#L105), [170](../../docs/design/dao.stream.http.upgrade.md#L170), [176–180](../../docs/design/dao.stream.http.upgrade.md#L176), [320](../../docs/design/dao.stream.http.upgrade.md#L320). The lease now uses `{:ms 120000}` directly. Tick readings are normalized to scalar milliseconds before arithmetic. Unit compatibility, magnitude bounds, final authorization revalidation and Commit-anchored lease activation are explicit. |
| R4-2 | **Resolved** | [214–221](../../docs/design/dao.stream.http.upgrade.md#L214), [227–238](../../docs/design/dao.stream.http.upgrade.md#L227), [328](../../docs/design/dao.stream.http.upgrade.md#L328). Three accounting capability classes distinguish framed-octet, payload-only and cumulative counters. Full writer equivalence requires framed occupancy or conservative reservations with reliable release evidence. |
| R4-3 | **Resolved** | [269–284](../../docs/design/dao.stream.http.upgrade.md#L269), [285–301](../../docs/design/dao.stream.http.upgrade.md#L285), [334](../../docs/design/dao.stream.http.upgrade.md#L334). Authenticated pair allocation requires non-nil request and incarnation fields. Canonical readiness publication maps the authoritative grant correlation directly into the existing observation vocabulary. |

**Totals:** 3 Resolved, 0 Partial, 0 Open.

## 2. Source reconciliation

### M1 — Lease representation

The revised duration map satisfies the structural predicate in [lease.cljc:78–92](../../src/cljc/dao/lease.cljc#L78). The tick normalization requirement is consistent with the unit-tagged reading produced at [lease.cljc:577–586](../../src/cljc/dao/lease.cljc#L577).

**Implementation note:** `lease/duration?` checks structural validity and raw magnitude. Composition-specific unit compatibility and tighter per-unit magnitude bounds require the additional validation described in [lease.cljc:278–288](../../src/cljc/dao/lease.cljc#L278). R5 already requires those outcomes in its acceptance criteria.

### M2 — Accounting capabilities

The classification accurately reflects the existing implementations.

- [ws.cljc:175–208](../../src/cljc/dao/stream/ws.cljc#L175) distinguishes observable backlog from cumulative sent bytes.
- [ws/jvm.clj:134–164](../../src/clj/dao/stream/ws/jvm.clj#L134) accounts for submitted payload size and releases it upon completion.
- [ws/browser.cljs:88–92](../../src/cljs/dao/stream/ws/browser.cljs#L88) exposes `bufferedAmount`.

R5 correctly excludes the latter two from framed-octet equivalence until additional accounting is demonstrated. The existing JVM text counter also requires UTF-8 octet accounting during implementation.

### M3 — Canonical readiness correlation

The revised authenticated admission rule explicitly tightens the optional correlation behavior in [remote_meet.cljc:354–397](../../src/cljc/dao/stream/remote_meet.cljc#L354).

The canonical published readiness fact matches the fields consumed by [remote_route.cljc:87–93](../../src/cljc/dao/stream/remote_route.cljc#L87) and the correlation key checked by [ready?:108–110](../../src/cljc/dao/stream/remote_route.cljc#L108).

The independent local projection initialization requirement remains consistent with [acknowledge-ready:512–521](../../src/cljc/dao/stream/remote_route.cljc#L512).

## 3. Remaining blockers

**None identified within the requested review scope.**

The acceptance criteria at [lines 316–334](../../docs/design/dao.stream.http.upgrade.md#L316) cover the three corrected findings. Retain them as implementation qualification gates.

The JVM `http-kit` retirement gate at [line 161](../../docs/design/dao.stream.http.upgrade.md#L161) also remains in force.

## 4. Verification

- **Artifact:** `docs/design/dao.stream.http.upgrade.md`
- **Revision:** r5
- **Length:** 334 lines
- **SHA-256:** `8d20d564234d079b10d1ffbe5976dfc36821b35d8e6b3171f2290d5d999ecf75`

The digest was unchanged across the review.

The full r5 document, all three filed r4 blockers and the relevant sections of all six requested live source files were checked.

**Scope:** Static design sign-off. Implementation correctness, runtime behavior and cross-host qualification remain subject to the commissioned acceptance tests. No builds, tests or lint were executed.

**Repository changes:** None.

## Final sign-off

**M1 Approved. M2 Approved. M3 Approved.**

R5 is approved for commissioning from both the system architecture and stream engineering perspectives. No further design revision is required for the three reviewed blockers.
