Command exited with code 0.

Command output:
[claude-code:unrecognized_model] {"model":"glm-5.4","query_source":"sdk"}
Completed-GMT: 2026-12-04, time not readable in this session (no clock or shell tool), so not stated
Completed-Local: 2026-12-04 (+07), time unknown

# Architecture review: `dao.star.md` and `dao.star.mode2.md`

This was a static, read-only review; nothing was executed and no files were edited. Statements about driver behaviour come from reading the code and the composition's own tests.

| Slice | Verdict | Blocking findings |
|---|---|---|
| 0 | APPROVED WITH CHANGES (no re-review once written in) | none P1 |
| 1 | APPROVED AFTER CHANGES (targeted re-review of gate and credential paragraphs) | none P1 |
| 2 | NOT APPROVED, CHANGES REQUIRED, full re-review | S2-1, S2-2, S2-3, S2-4 |

## Slice 0 — project and park in one browser

**P2 · `docs/design/dao.star.mode2.md:7,15` — S0-1 no scheduler or pump is named**
- Invariant/evidence: no raw callbacks, no implicit control flow (`docs/design/datom.world.md:27-28`). "Only the scheduled controller reads input or steps the VM" names no scheduler, tick medium or pump. The listener rule covers DOM events only; nothing says who calls the controller or how a host timer becomes data. Other host edges deposit events for a composition step to read (`src/cljs/dao/stream/ws/browser.cljs:54-67`).
- Correction: name the pump. The host adapter owns one scheduled entry that deposits a tick value on a tick medium and then runs the controller pass; the pass drains tick before input. Assert that ordering in the test.

**P2 · `docs/design/dao.star.mode2.md:11,17` — S0-2 same-token replay during a yield is untested**
- Invariant/evidence: "delivers v once, then runs to park, halt or budget yield" has no in-progress retention, and the test replays only "the old click". A click carrying the current token during a forced yield still equals the current park, so a naive controller delivers it twice. Mode 1 avoids this with `:running-exchange` and `:unpublished` (`src/cljc/dao/star/driver.cljc:326-351,418-435`).
- Correction: state that an in-progress transition is retained across yields and the token rotates only when the successor park publishes. Treat a park on a full projection medium as a retained pending publication. Add "replay the same click during a forced yield; assert one increment and one successor".

**P2 · `docs/design/dao.star.mode2.md:7,17` — S0-3 no real DOM harness exists**
- Invariant/evidence: the only browser-named test is Node-run against a shimmed `js/WebSocket` (`test/dao/stream/ws/browser_test.cljs:1-10`). `shadow-cljs.edn:9-32` has no browser test target, and `package.json` has no DOM or automation dependency.
- Correction: name the harness and add it to the slice, or make Slice 0 a DOM-shim proof and move the real-DOM assertion to Slice 2's integration gate.

**P3**
- `mode2.md:12`: the projection medium reuses the HTTP egress grammar (`:http/effect`, `:http/chunk`, `:http/exchange`) outside any HTTP boundary. State that it reuses `dao.stream.http.md`'s egress values by reference, so one `project-fn` serves both sides.
- `mode2.md:15`: `{:dao.star/error …}` has no named medium or appender (listener on `full`, controller on `gap`). Say what "fresh projection" re-projects from.

## Slice 1 — Gate 3 content service

**P2 · `docs/design/dao.star.mode2.md:23` vs `:47` — S1-1 the gate refuses the module fetch the same document requires**
- Invariant/evidence: line 23 admits "only … A in S's export set", and the export fact names one pack address (line 21). Segment vectors travel inline, so they need no fetch (`src/cljc/yin/vm/ucf/rows.cljc:1783-1798`). The fetch duty (line 47, `yin.vm.universal-continuation-format.md:2876-2878`) fetches pinned manifests and images by address, which this gate refuses. A browser missing a module can never lower.
- Correction: choose whether module gets use the lineage pair (then admit the pack's `:yin.k/modules` addresses before the notice) or a separate code service with its own gate. Add "browser missing a module fetches it and lowers".

**P2 · `docs/design/dao.star.mode2.md:31`, `docs/design/dao.star.md:124` — S1-2 `:dao.stream/refused` is not observable with the named client**
- Invariant/evidence: a reflection's `append!` returns only outbound acceptance; the source's outcome reaches the link's event writer (`docs/design/dao.stream.remote.md:337-341`). `dao.jing.content.step` keeps no event input and documents "a refused request is the server's silence" (`src/cljc/dao/jing/content/step.cljc:14-16,276`). A denied read is therefore indistinguishable from the delayed answer the test list also requires.
- Correction: compose `:dao.stream.remote/events` and surface the source's append outcome by request id in a dao.star client wrapper. Alternatively authorize at cursor establishment on `answers`, where refusal is returned (`dao.stream.remote.md:418-420`).

**P2 · `docs/design/dao.star.mode2.md:23,40`, `docs/design/dao.star.md:124` — S1-3 the credential is contradictory and under-specified**
- Invariant/evidence: `dao.star.md:124` gates with "the lineage token"; `mode2.md:23` uses a private credential bound "separately from public occurrence IDs". Mint, delivery, the binding record and its medium are unspecified. The gate reads a decision medium private to its wrapped handle (`src/cljc/dao/stream/middleware.cljc:395-419`), so "await gate visibility" has no observable.
- Correction: adopt the separate credential and fix `dao.star.md:124`. Specify mint, delivery, rotation and the binding fact. Name the decision medium and its publisher, and define gate visibility as a published decision position the source can read. Note that the credential crosses in clear on every request.

**P2 · `docs/design/dao.star.mode2.md:23,53` — S1-4 the lease regime of the served pair is ambiguous**
- Invariant/evidence: entries are "per live lineage" under the lineage lease, yet "reject late renewals" implies a renewing holder. The accepted contract says an entry served for a remote party is held by that party (`dao.stream.remote.md:785-787,813-816`).
- Correction: per entry class, name holder, judge, renewal medium and reclaim. If only the lineage lease governs, delete the renewal language.

**P3**: size the pair's retention; each answer carries a base64 pack, and a `full` on `answers` silently drops it (`src/cljc/dao/jing/content.cljc:66-72`). State the re-issue.

## Slice 2 — exclusive movement

**P1 · `docs/design/dao.star.mode2.md:40,43,55` — S2-1 the Mode 1 session VM cannot be lifted by UCF v1**
- Invariant/evidence: `dao.star.driver` runs sessions through `dao.await` on the AST walker (`src/cljc/dao/star/driver.cljc:225,335`; `src/cljc/dao/await.cljc:231-243`). UCF v1 lifts semantic-kernel machines only (`src/cljc/yin/vm/ucf/rows.cljc:4,1860-1862`), and "the walker has no pc" (`docs/design/yin.vm.semantic.continuation.md:641-644`). The cart is `await/go*` (`demo/daostar-cart/src/cljc/dao/star_cart/program.cljc:52`), so "run the existing Mode 1 cart … export" is not buildable.
- Correction: decide that Mode 2 lineages run on the semantic kernel, porting the session VM off `dao.await`. That amends ratified Mode 1 and needs your decision plus owner awareness. A walker lifting lane would be a semantic-track change against the phase-6 ruling.

**P1 · `docs/design/dao.star.mode2.md:38,41,55` — S2-2 a fresh export is lost to the source before the browser can propose**
- Invariant/evidence: after its offer is admitted the source moves to `:proposing`, which advances under control ticks (`src/cljc/yin/vm/ucf/holder/driver.cljc:2389-2394`). `compose/control-step` steps every holder (`src/cljc/yin/vm/ucf/compose.cljc:923-943`). The composition's own test shows the source reaching `:running` and the competitor `:yin.k/not-holder` until the clock advances (`test/yin/vm/ucf/compose_rows_test.cljc:582-616`). The browser path is several network round trips behind. `driver/stop` is irreversible, and no per-holder deferral exists; `step-fronts` and `step-judge` are private (`compose.cljc:908-920`).
- Correction: obtain a ruling for a sanctioned candidacy deferral, in `yin.vm.ucf.compose` or the holder driver. Define the winner rule deterministically, and add "browser wins a fresh export without artificial tick ordering".

**P1 · `docs/design/dao.star.mode2.md:38,41` — S2-3 the ledger a browser holder must read discloses every lineage**
- Invariant/evidence: every active step runs `binding-check`, which re-reads the whole authority journal from origin, required dense from t=0 (`driver.cljc:680-698,814-823,2004-2032,2246`). That journal carries each holder's input values (`src/cljc/yin/vm/ucf/authority/input.cljc:6-16`) and admitted effect payloads (`src/cljc/yin/vm/ucf/authority/seam.cljc:51-56`). The design names only "request and outcome endpoints". Serving the journal to browsers contradicts the confidentiality argument against SSE-inline bodies (`dao.star.md:126`).
- Correction: require a lineage-scoped redaction at the served journal entry, preserving transaction identity and t-density. A value transform is expressible (`middleware.cljc:100-108`). Add "lineage S's reader never receives a record of T". If the from-origin rule cannot be met remotely within bounds, escalate it as a UCF composition duty.

**P1 · `docs/design/dao.star.mode2.md:43,55`, `docs/design/dao.star.md:143` — S2-4 "allow-listed browser" is undefined**
- Invariant/evidence: migration back is admitted "from allow-listed peers only" (owner, 2026-10-07). The browser is Mode 2's primary returning peer. `dao.stream.remote` has no peer identity or authentication (`dao.stream.remote.md:55,773-775`). What makes a browser allow-listed pre-ShiBi is unstated.
- Correction: get an owner ruling, for example that the lineage credential on the attributed channel is the allow-list. Record it before completion criterion 2 can be claimed.

**P2 · `mode2.md:41,42` — S2-5 the cost model is unstated**
- Evidence: the whole-ledger re-read (S2-3) happens per tick over a WebSocket. Separately, every observation is one authority round trip before it applies, one in flight (`src/cljc/yin/vm/ucf/holder/reader.cljc:23-33`; `input.cljc:44-48`). That undercuts "low-latency local interaction" (`dao.star.md:110`).
- Correction: state the per-tick and per-gesture authority traffic, and supply a `read-ledger!` with a kept cursor and retained prefix. Measure or drop the latency claim.

**P2 · `mode2.md:38` — S2-6 there is no accepted path to attach a remote holder**
- Evidence: `compose/holder` and `compose/source` always mint local media and a local driver (`compose.cljc:611-658,744-778`). The driver needs reply, outcome and ledger readers plus a progress journal and a synchronous `:store` (`driver.cljc:143-212,285-309`). Exclusive compositions refuse non-file journals (`compose.cljc:142-175`), which no browser has.
- Correction: specify a server-side "remote holder media and front, no driver" entry and a browser-side `driver/initial` assembly. Record that the browser's journal is non-durable, that exclusivity rests on the authority's ledger (`yin.vm.universal-continuation-format.md:2147-2153`), and get sign-off for that deviation.

**P2 · `mode2.md:42,43`, `dao.star.md:136` — S2-7 the return trip ignores that a browser cannot serve**
- Evidence: `dao.stream.remote.md:44`. The exit's lift serves every stream it reaches, and `serve!` answering nil refuses the lift (`src/cljc/yin/vm/ucf/holder/export.cljc:206-261`; `src/cljc/yin/vm/ucf/remote.cljc:40-48,328-345`). That includes the endpoints of an in-flight call. "The returning peer's own channel" has no defined verification.
- Correction: require every stream in the browser-resident task to be server-resident. Its `:serve!` re-answers the served descriptor and returns nil otherwise. Define the verification or drop that clause.

**P2 · `mode2.md:21,40,43,55` — S2-8 the token lineage and the custody occurrence chain are never related**
- Evidence: "Bind subject `{:yin.k/occurrence O}`" contradicts the driver, which mints the occurrence itself (`driver.cljc:341-343,1001-1033`). The export fact records no custody occurrence, so the lineage-agnostic authority can grant custody for a lapsed lineage. After a return nobody on the server is a candidate until a new holder is added, and each holder identity gets its own journal directory (`compose.cljc:289-319,744-748`).
- Correction: record the driver-minted occurrence with the export. State when token rotation is written after a return, the per-return candidate and its journal policy, and that a lineage lapse stops its holders.

**P2 · `dao.star.md:134` — S2-9 completion is misstated**
- Evidence: the text requires "the lease the ledger holds live" and answers `:yin.k/not-holder`. The accepted protocol refuses `:awaiting-completion` while the origin lease is live and `:orphan` otherwise (`yin.vm.universal-continuation-format.md:2580-2589`). `:yin.k/not-holder` is a lower-side status.
- Correction: restate per §7.7.8.

**P2 · `mode2.md:41,53` — S2-10 browser liveness is unaddressed**
- Evidence: custody needs renewal on a clock (`docs/design/dao.lease.md:209-215`), and background tabs are throttled. The adapter is `ws://` only (`src/cljs/dao/stream/ws/browser.cljs:36-38`; the descriptor has no scheme, `src/cljc/dao/stream/ws.cljc:62-74`). No duration sizing, `pagehide` hand-back, or thin/fat page switching is specified.
- Correction: size custody leases for throttling or hand back on `pagehide`. Define page mode as data in the projection. Add TLS to the plan or declare `ws://` an explicit limit.

**P2 · `mode2.md:40` — S2-11 inputs are lost while exported and unheld**
- Evidence: "A routed click sees current projection without consuming". The token is still current, so the click is dropped. The Mode 1 table has no case for an exported occurrence (`dao.star.md:62`).
- Correction: hold the exchange until a holder is observed, bounded by the exchange lease, or document the loss and test it.

**P3**
- `mode2.md:13,41`: pin the authority at session establishment and reject a notice naming another one; the pack is code and state. The notice's arbitration descriptor must be the remote descriptor, since `compose/arbitration` returns a type-only one (`compose.cljc:414-420`).
- `mode2.md:43`: "cumulative decode/lower instruction budget" names no existing seam; the only pre-allocation bound is the WebSocket frame bound.
- `mode2.md:49,55`: an enrolled write goes through the fenced writer's `:yin.k/admit` request, not a reflection append, and `compose/enroll!` takes no target.
- `mode2.md:41`: a reflection answers `blocked` while a request is pending, which the compose ledger reader takes as the end of history; the same argument as `dao.star.md:54`.
- `mode2.md:38,47`: define the browser reading source for `:clock` and the per-attempt lease.
- `mode2.md:55`: the integration gate needs a browser release build and a real-browser harness; neither exists.
- `dao.star.md:3-9,108,132`: the status header misplaces "(owner ruling 2026-10-07)" and omits the link to `dao.star.mode2.md`; "Version 0 is fork-only" is stale vocabulary; line 132 is garbled.
- `mode2.md:21,38`: state the host matrix for the new `.cljc` tests, since the Dart lane runs them.

## Properties that passed review
- **Slice 0**: no UCF imports; stream-mediated; the host edge only deposits; a dumb renderer; one-shot token-gated input consistent with Mode 1; backpressure and network-disabled proof.
- **Slice 1**: per-lineage pair with reader/writer surfaces; deny before touching the store; clock-free stepped client; address-directed verification; cursor established before issue; fail-closed on a stale projection; denied reads never invoke storage.
- **`dao.star.md`**: the carrier ruling is recorded; notice-only SSE avoids double encoding and egress disclosure; "Export is disclosure" and "No check survives the trip" are stated; the invariants section is consistent.
- **`mode2.md`**: one authority, never a browser ledger; custody leases alone govern execution; the three lease kinds are cleanly separated. The composition duties track UCF §7.11 and §7.7.8, and "never replay an uncertain external effect" matches `dao.stream.remote.md` §2.5.
