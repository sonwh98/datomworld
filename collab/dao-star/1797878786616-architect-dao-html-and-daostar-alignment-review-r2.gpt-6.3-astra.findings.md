Completed-GMT: 2026-12-21 19:20:43 GMT
Completed-Local: 2026-12-22 02:20:43 Asia/Ho_Chi_Minh

## 1. Verdict — CHANGES REQUESTED

The original BLOCKER is resolved. Nine of the thirteen r1 findings are closed. Four require further correction.

## 2. Disposition of all 13 findings

| # | r1 finding | Disposition |
|---|---|---|
| 1 | Session fact namespace and compatibility | **CLOSED** |
| 2 | Canonical event envelopes and IME causality | **OPEN** |
| 3 | Shipped Datastar click syntax | **CLOSED** |
| 4 | Context-aware escaping and SSE framing | **OPEN** |
| 5 | Identity, virtualization and closure custody | **CLOSED** |
| 6 | Scoped focus traversal and accessibility | **CLOSED** |
| 7 | Missing primitives and layout constraints | **CLOSED** |
| 8 | GPU peer identity and fallback slots | **CLOSED** |
| 9 | Postgraphics v11 negative contract | **CLOSED** |
| 10 | Complete history, serialization and custody | **OPEN** |
| 11 | Lease enforcement and gap reconciliation | **OPEN** |
| 12 | Mode 2 carrier compatibility | **CLOSED** |
| 13 | Slice prerequisites and acceptance oracles | **CLOSED** |

### Remaining findings

```text
MAJOR | docs/design/dao.html.md:134 | The proposed wheel envelope places dx, dy and delta-mode inside :payload. The implemented reducer at src/cljc/dao/gui/event/pointer.cljc:2236 emits top-level :delta {:x n :y n}, :delta/unit, :phase, :position, :target-path and sequencing metadata. The proposed envelope cannot satisfy the html-2 trace-parity gate. | Adopt the implemented wheel envelope and preserve innermost scroll-capable target selection. Compare complete normalized dispatch traces.

MAJOR | docs/design/dao.html.md:139 | Cancellation is tied to compositioncancel, which is not a standard browser composition event. The existing reducer explicitly cancels preedit on focus loss, reset and input loss (keyboard.cljc:51–61 and event.cljc:354). Treating compositionend unconditionally as a commit also leaves cancelled composition ambiguous. | Define cancellation from observable composition and focus lifecycle transitions, including reset and input loss. Gate cancelled composition with zero synthesized commits.

MAJOR | docs/design/dao.html.md:125 | The revised SSE rule omits the event: datastar-patch-elements field and says each projected update is preceded by :http/head. dao.stream.http.md:99–107 requires exactly one head per exchange and closes an exchange receiving a second head. | Restore the explicit element event name, emit one head when opening the exchange, and send subsequent framed events as chunks. Gate two consecutive multiline patches on one subscription using the shipped client.

MAJOR | docs/design/dao.html.md:168 | The Mode 1 driver custody recheck incorrectly names :dao.star/custody-occurrence. That key identifies Mode 2 custody occurrence K. The implemented Mode 1 driver compares the routed public token O against [:latest :occurrence] at src/cljc/dao/star/driver.cljc:461–469. Ordinary Mode 1 sessions have no K. | Require the serialized public occurrence comparison for Mode 1. Reserve custody-occurrence K for Mode 2 export and arbitration. Exercise the two-current-request race with Mode 2 disabled.

MAJOR | docs/design/dao.html.md:191 | Failed forwarding has been redefined as a failed response or patch append. The ratified rule at dao.star.md:106 concerns the router's append to the session medium (router.cljc:84–110). Line 193 also says to track open exchanges without explicitly granting fresh leases to unleased inventory entries. The html-2 gate omits that half of reconciliation. | Restore router-forward loss semantics, explicitly grant every unleased open exchange during reconciliation, and test both inventory directions. Retain the separate egress-failure rule and gate driver-wide subscription forgetting on any observed gap.
```

## 3. Readiness confirmation

The unified architectural framing, restored `:dao.star/*` compatibility, peer-view separation, v11 migration boundary, and optional projector scope are satisfactory.

**`dao.html.md` remains pending approval** until the five residual MAJOR findings across four r1 items are corrected. Each requires a localized specification change. The overall architecture is sound.

Verification was read-only, including direct inspection of both revised documents, the requested Git diff, and relevant implementation contracts. No files were modified or tests executed.
