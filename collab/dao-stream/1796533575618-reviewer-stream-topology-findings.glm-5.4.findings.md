Created-GMT: 2026-12-06 05:06:15 GMT
Created-Local: 2026-12-06 12:06:15 +07
Coding-Agent: glm
Session-ID: 77214bfc-50a6-4da3-90b1-1a896292d6c7
# Task: Adversarial Review of Architect & DaoStream Engineer Findings on dao.stream.topology.md
Role: Adversarial Code Reviewer and Security Auditor
Implementers:
- Model: glm-5.4 | Assigned: 2026-12-06 12:06:15 +07 | Status: active | Rationale: Explicit owner instruction to dispatch glm-5.4 as an independent GLM-family reviewer of Gemini-authored Architect & Stream Engineer findings

Completed-GMT: 2026-12-06 05:23:13 GMT
Completed-Local: 2026-12-06 12:23:13 +07
Coding-Agent: glm
Session-ID: 77214bfc-50a6-4da3-90b1-1a896292d6c7

# Adversarial Review: gemini-4-carbon findings vs `docs/design/dao.stream.topology.md`

**Verdict: Request Changes upheld.** Of the 15 findings, 9 stand as filed, 2 stand at P1 but need reframing, 3 are downgraded, and one sub-claim is refuted. I add 12 findings gemini missed: 1 P1, 4 P2, 7 P3.

- **Scope:** the spec hash matches `fda41b02…9805`. The doc is an unimplemented design target (no `src/cljc/dao/stream/topology*` namespace, no `data_readers*` file), so every finding is specification-level.
- **Paths:** `topology.md` means `docs/design/dao.stream.topology.md`; `stream.md` means `docs/design/dao.stream.md`.
- **Plan mode:** no repo file was written. The only write was the plan file, which lists the follow-ups that need approval.

## 1. Finding-by-finding audit

**P1-1 | CONFIRMED (P1; sub-claim 3 is P2-grade) | `dao.stream.journal.md:51-52, 56-58, 91-96, 134-140`; `src/cljc/dao/stream/journal.cljc:25-30, 202-229, 232-261`; `topology.md:190, 203, 668-698, 802-815, 1065-1073` |** The journal has `open!` only, no `attach!`, and `JournalHandle` implements descriptor/reader/writer but not `IDaoStreamClosable`. Its `next` never answers `:dao.stream/end`, so clause 2 of the Port-Completion Rule cannot be met. Close Authority would call `close!` on a handle without that surface, which `stream.md:418-423` forbids. `:poisoned?` is reset only in `opened` (`journal.cljc:264-273`).
- *Sharpening:* after a `transport-error`, "new attempt at `k`" (`topology.md:1043`) hits a permanently poisoned handle (`journal.cljc:209-210`). The result is a reconcile/attempt/`transport-error` loop, not a crash.
- *Critique of fix:* the "exempt non-closable streams" option is unsafe. It would stall `:logical-t` merges and drain-to-completion forever. Use the tail-watermark option.
- *Critique of fix:* `open!` is O(history), and the file backend holds a directory lock (`dao.stream.journal.md:172-180, 220`). So one journal stream means one owner handle shared across ports. Define release as a backend close, not `close!`.

**P1-2 | PARTIALLY CONFIRMED (P1 kept) | `src/cljc/yin/vm.cljc:43-75`; `src/cljc/yin/vm/ast_walker.cljc:1051-1080`; `topology.md:487-501, 605-613, 1029-1046` |** The state vocabulary has no computing phase: ports have `:active`/`:blocked`/`:read-stalled`/…, and the publication table has no mid-call row. That hole is real.
- *Evidence correction:* a clean-yield fuel primitive does exist for the ast-walker (`run-fuel` returns the VM still active). The `IVM` protocol does not expose it. The register kernel named by the spec's own `:yin/kernel :register` (`topology.md:303`) has no fuel, budget or step definition in `debruijn/register.cljc`. The spec should say budgeting is per kernel.
- *Overstated:* sub-claims (a) and (b) are largely excluded by the spec's pure-fold model. Cursors advance only at promotion (`topology.md:1030-1032, 1044`). They stay open only for `:process-local`.
- *Critique of fix:* a per-call ceiling must be a positive-integer field in the defaulting table. Its counter must be persisted, or a crash mid-call resets the runaway guard.

**P1-3 | PARTIALLY CONFIRMED (P1 kept on portability and code identity; Axiom-3 framing refuted) | `src/cljc/yang/io.cljc:6-31` (JVM and Node branches only); `topology.md:296-314, 455-465, 473, 1030, 1047`; `datom.world.md:21, 32` |** Line 473 is not contradicted. `boot!` degrades to `:unsupported-host-seam` (`topology.md:457-465`). The real defect is that the only documented `:source` form is `{:file …}`, so the "Yes | Yes | Yes" row is unreachable on CLJD and browser.
- *Refuted:* "violates Axiom 3". A source file is syntax the compiler turns into Universal AST; nothing is lost. This is a portability and identity gap.
- *Critique of fix:* the content-addressed fix is sound and matches `:component/address` (`topology.md:529-535`). Entry points must then be named inside the AST rather than as namespace symbols.

**P1-4 | CONFIRMED (P1) | `topology.md:287-289, 326-340, 1090-1096, 1222-1224, 1236-1238, 1275`; `src/cljc/dao/stream/http.cljc:26-37` |** `:http/in` and `:remote/orders` are `:mode :create` with no producer in `:interpreters`. "After all producers have settled" is then vacuously true on tick 1. The host-supplied "ingress writer" (`topology.md:1223`) has no declared settlement. Closing kills a boundary whose admission requires `:outlives-boundary`.
- *Critique of fix:* the `:mode :attach` alternative does not work. In-memory identities are runtime-minted UUIDs (`ringbuffer.cljc:27`, `memory_log.cljc:73`), so they cannot be written in a static document.
- *Critique of fix:* an `:external-writers` set without a stream signal is an ambient control path.
- *Better:* model each external writer as a zero-input `:kind :host` source seam and reuse the source protocol (`topology.md:732-746`).

**P1-5 | CONFIRMED (P1; sub-claim 3 is P2) | `topology.md:886-898, 1305-1310, 1322-1325, 1414-1417`; `src/cljc/dao/space/dht.cljc:16-31, 326-329, 375-381, 428-434, 559-564, 643-656, 675-712`; `src/cljc/dao/space/transactor.cljc:68-69, 195-205` |**
- *Sub-claim 1 (confirmed):* `:declaration-order` gives the runtime-owned drain a per-port quantum of 32 (`topology.md:758-760`). Up to 32 candidates per tick reach a capacity-one owner. No per-port read-eligibility signal exists in the seam result (`topology.md:608`).
- *Sub-claim 2 (confirmed, and worse than stated):* `announce` closes whatever puts went through `(dht/store node)` since the last announce. `:acknowledged` means `sent = blobs` (`dht.cljc:562`). A storage owner writing elsewhere yields a manifest-only publication. That still produces `:result :acknowledged` and a false `:witness/replicated` (`topology.md:916-918`).
- *Sub-claim 3 (confirmed, P2):* T16 forces a non-empty `:intake-pool`, and `:db/id` is caller-supplied. Hydration recovers only the `:t` allocator (`topology.md:1080-1082`).
- *Critique of fix:* prefer the manifest-closure walk. "Puts since last announce" mixes M2's blobs into M1's window while M1 awaits verification.

**P1-6 | SEVERITY-ADJUSTED -> P2 | `topology.md:75-142, 118-123, 154-181`; `src/cljc/dao/stream.cljc:287-309`; `src/cljc/dao/stream/memory_log.cljc:50-64`; `stream.md:281-289` |**
- *Confirmed (P2):* the parsed value of `#dao/stream` is undefined, so the "structurally disjoint" rationale (`topology.md:127-130`) does not hold in memory.
- *Confirmed (P2):* Form 3 overloads the contract-owned `:dao.stream/identity` with a `:streams` alias.
- *Refuted as a defect:* the `invalid-spec` sub-claim. `:port`, `:gap-policy` and `:on-partial-upstream` exist only on named references (`topology.md:110-113`). Those are never dispatched to a transport. The real gap is hardening inline envelopes.
- *Critique of fix:* the keyword shorthand `#dao/stream :alias` needs a wrapper too. `data_readers.cljc` is a process-global compile-time table. Per-host runtime readers are unnamed, and CLJD is unverified.

**P2-1 | CONFIRMED (P2) | `topology.md:203, 806-808, 963-975, 1006-1015, 1047-1048` |** The durable-input rule is stated only for `:logical-t`. The general section says only "recoverable input positions".
- *Sharpening:* on a `:wire :raw` edge with no domain key, "excluding a late effect from the old attempt" (`topology.md:1043`) is impossible. A fenced old owner can still append.
- *Critique of fix:* forcing `:wire :identified` changes what external peers see. An inert `:effect-key-path` is the general fix.

**P2-2 | CONFIRMED (P2) | `topology.md:561-563, 761-762`; `src/cljc/dao/space/transactor.cljc:150` |** Two shapes are shown: nested `{:dao.space/transaction {:t n}}` and top-level `{:kind :delta :t t}`. Neither extraction nor classification of watermark records versus data is defined. The proposed `:t-path` is sound.

**P2-3 | PARTIALLY CONFIRMED (P2 for part 1; part 2 refuted) | `topology.md:561-566` |**
- *Part 1 (confirmed):* post-snapshot `t <= watermark` handling and any producer snapshot obligation are undefined.
- *Part 2 (refuted):* "the runtime replaces state" contradicts the spec's own pure `entry(state, event)` model (`topology.md:490-498`). It is not a defect in the text.

**P2-4 | CONFIRMED (P2) | `topology.md:433-438, 686-698, 700-727, 1136-1137`; `src/cljc/dao/stream.cljc:197-228`; `src/cljc/dao/stream/ringbuffer.cljc:40, 185-190` |** There is no `owner?` predicate, which is deliberate (`stream.md:675-676`). `h'` is closed only on identity mismatch. The single `:lifecycle` binding has "its writer surface reserved for the owner" (`topology.md:1121`), yet external dispositions need a writer. Tracking provenance at `boot!` is contract-consistent.

**P2-5 | SEVERITY-ADJUSTED -> P3 for part 1; part 2 stands at P2 | `topology.md:1196, 1157-1160, 1259-1261`; `src/cljc/dao/jing/cbor.cljc:212-220, 242-247, 929-944`; `dao.stream.journal.md:105-107`; `stream.md:843, 859-897` |**
- *Part 1 (overstated):* O(N²) growth is conditional on producers emitting full maps, which the spec never says. "Do not optimize prematurely" applies (`datom.world.md:124`). OD-4 is non-binding (`stream.md:843`) and covers transport reclamation, not fold state.
- *Part 2 (confirmed):* `encoded-compare` returns 0 for canonically equal values with different host carriers. The "strict" order claim fails, and so does convergence under host `=`.
- *Critique of fix:* normalising only at tie-break is too late. `:event-sum-map` uses `=` and set union (`topology.md:1169-1173`). Normalise at admission.

**P2-6 | CONFIRMED, SEVERITY-ADJUSTED -> P3 | `topology.md:467-477`; `src/cljc/dao/stream/http.cljc:1-19`; `src/cljs/dao/stream/http/node.cljs`; `src/cljd/dao/stream/http/dart.cljd`; `src/jolt/dao/stream/http/jolt.jolt`; `src/cljc/dao/space/dht.cljc:53-59`; `src/cljc/dao/stream/ws.cljc:1-21` |** `dao.stream.http` is a boundary over two media, not a `:dao.stream/type`. The support cells are right; the name is wrong. The `ws` and `journal` rows are missing. I did not verify per-host ws adapters.

**P3-1 | CONFIRMED (P3) | `topology.md:1142-1143, 1569-1571`; `docs/agents/malleability.md:74, 122` |** The five entry points sit at the limit. "Declared on the composer's schema" (`topology.md:1143`) names a mechanism the DSL never defines. No `dao.commerce.md` exists today.

**P3-2 | CONFIRMED (P3, speculative) | `topology.md:596-598, 1023-1024, 1121-1122` |** "Their turn budget" (`topology.md:1122`) is ambiguous. Starvation is unlikely in practice because no input is read while a publication is pending (`topology.md:1055`).

**P3-3 | CONFIRMED (P3) | `topology.md:204, 423` |** A single-valued enum should be marked as reserved.

## 2. Confirmed Properties 1–7

1. **No hidden global state — holds, with a caveat.** The seam step is step-shaped, which `stream.md:962-965` endorses. The `data_readers.cljc` tag table is process-global. The commerce example shares a DHT node across two seams (see P1-5).
2. **No silent fusion — holds.** Inline anonymous streams and `:seam-owned-out` direct writes both land on declared streams.
3. **Identity canonicalisation — holds, with a caveat.** The comparator for "lexicographically smallest alias" is undefined (new N8).
4. **Read-failure discipline — holds.** The citation `observer.cljc:227-246` is only loosely relevant. The real evidence is `observe.cljc:44-62, 141-161`. One gap: a mid-turn fault in `:fold-project` does not say whether `project` runs (new N11).
5. **`:clean-failure?` disjointness — holds.** It is vacuous for memory-log, which excludes `transport-error` (`memory_log.cljc:12-17`). The journal case is stronger than "unknown": the handle is poisoned.
6. **`:logical-t` schedule invariance — arithmetic holds; the operational claim does not.** The watermark inequalities are correct. Liveness depends on producers that emit watermarks, on single-writer inputs, and on unspecified peek accounting (new N3 and N7).
7. **Custody — holds, with a caveat.** Live functions stay inside the seam. `:component/address` has no allowlist (new N6).

## 3. Additional findings missed by gemini

**P1 | `topology.md:450-453, 668-698, 102-108`; `src/cljc/dao/stream/ws.cljc:252-298`; `stream.md:418-423, 449-458` |** `WsHandle` has writer and closable surfaces only. The rule's `next h' C` on a reattached ws handle is a non-existent operation, and the DSL has no way to declare a remote-readable input. **Fix:** a host-source seam construct owning the ingress stream; restrict reattach-and-drain to reader-surface handles; reject readerless `:attach` inputs at `boot!`.

**P2 | `topology.md:58-63, 817-826, 1558-1563`; grammar at `149-180` |** The host-boundary cycle exception cannot be checked. The IR has no marker for host-composed boundary streams. **Fix:** add `:dao.stream.topology/boundary` metadata, and reject any topology path from a host-read stream back to a host-written one.

**P2 | `topology.md:769-801, 596-598, 1337-1362`; `datom.world.md:50-60` |** Watermark provenance is undefined. The promise is per stream, yet `:view/fragments` has three writers. In-band control records are visible to peer observers. **Fix:** require one watermark-emitting producer per `:logical-t` input, or define runtime-derived watermarks; define record classification.

**P2 | `topology.md:191-192, 417-418, 553-554, 1067-1073`; `memory_log.cljc:43-64`; `ringbuffer.cljc:15-20` |** `:retention` is author-asserted and never cross-checked. `:complete` on a ringbuffer passes, and neither transport object is seen by the transports. **Fix:** have the host transport table declare retention, as it does `:clean-failure?`, and reject mismatches at `boot!`.

**P2 | `topology.md:1284-1286, 1295, 1319, 1334, 861-863, 909-911, 1558-1563` |** `:shop/confirms` has four writers and no reader. Receipts, rejections and retry responses are never delivered, and OD-1's boundary list omits it. **Fix:** declare the host reader (dao.star boundary or an `:edge/respond` seam), and reject written streams with no declared reader.

**P3 | `topology.md:526-537, 1373-1376`; `datom.world.abi.md:46-52` |** `:component/address` is compiled and run at the seam with no allowlist. **Fix:** restrict it to the seam's `:component-set`, compile at boot, and apply `:yin/budget`.

**P3 | `topology.md:686-694, 702-706, 1113-1116` |** `:blocked` polls after a successful reattach share the attempt counter. A healthy owner closing more than 16 ticks late faults its readers. **Fix:** separate attach failures from the close bound.

**P3 | `topology.md:224-228, 358-398, 471` |** The alias comparator is undefined. The IR `:interpreters` map has no `step!` order. **Fix:** bytewise order on `(str alias)`, and a persisted pipeline-order vector.

**P3 | `topology.md:561-566, 573, 671, 881-883, 1106-1109` |** In-band records mix unqualified keys (`:kind`, `:t`, `:disposition`) with qualified ones. **Fix:** qualify all topology-owned keys under `:dao.stream.topology/*`.

**P3 | `topology.md:169-173, 296-304, 405-412` |** `validate-ir` is told to check `->` alternation, which the IR no longer contains. `:yin/kernel` is used but never defined. **Fix:** move alternation to `normalize`, and define the kernel enum.

**P3 | `topology.md:495-498, 636-643` |** `project` behaviour on a mid-turn `:read-stalled` or terminal fault is unspecified. **Fix:** state whether `project` runs at turn end before a fault.

**P3 | `topology.md:1279-1280, 1226-1229` |** `:dao.commerce/verify-oauth` is modelled as a synchronous seam. **Fix:** state that it is local-only, or give it request and result streams.
