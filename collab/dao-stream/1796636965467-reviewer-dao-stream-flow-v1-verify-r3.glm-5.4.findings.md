Created-GMT: 2026-12-07 10:01:50 GMT
Created-Local: 2026-12-07 17:01:50 +07
Coding-Agent: glm
Session-ID: 881d4fc1-a1a1-490d-aa68-7b49a81292a8

# Task: Verify Architect Reconciliation of dao.stream.flow v1 Spec Suite (r3)

Role: Independent Reviewer

Implementers:
- Model: glm-5.4 | Assigned: 2026-12-07 16:49:25 +07 | Status: completed | Rationale: Resumed same GLM-5.4 reviewer session for consensus verification after GPT-6.2-Astra r4 reconciliation.

Completed-GMT: 2026-12-07 10:01:50 GMT
Completed-Local: 2026-12-07 17:01:50 +07

# Verification pass r3: dao.stream.flow v1 spec suite

**Verdict: NEEDS REVISION (narrow).** All four P1s are resolved and no P1 remains. The reconciliation introduced three P2s in new text in `flow.md`, each a one-paragraph fix with no architectural rework. With those fixed, the suite is READY WITH MINOR FIXES.

The specs are unchanged since the reconciliation (modified 16:47–16:48). I created or edited no file.

Paths: `flow.md` is `docs/design/dao.stream.flow.md`, `durable.md` is `docs/design/dao.stream.flow.durable.md`, `literal.md` is `docs/design/dao.stream.literal.md`, `stream.md` is `docs/design/dao.stream.md`.

The findings file holds 21 P3 entries: 20 non-deferred plus the deferred pointers. The prompt's "19 non-deferred" undercounts by one; dispositions below follow the file in body order.

## 1. Disposition of r2 items

### P1: 4 of 4 resolved

| # | Item | Status | Evidence |
| --- | --- | --- | --- |
| 1 | CLJD `:readers` contract | Resolved | literal.md:48-50, 175, 205 now use a scoped `*data-readers*` binding on CLJD. At the pinned revision `7d00ee2a…` the var is dynamic (`cljd/core.cljd:8158`) and consulted at `cljd/reader.cljd:767`. |
| 2 | External input settlement | Resolved, one residual (P2-B) | flow.md:113, 382, 390-394 and durable.md:13 require a settlement binding for every producerless input in any mode. |
| 3 | Boundary handle handoff | Resolved | flow.md:298, 354, 386-389: `boot!` returns `:boundary` with ingress `{:writer h}` and egress `{:reader h :cursor c}`. |
| 4 | Quiescent-cycle settlement | Resolved | flow.md:273-284: settled members are exempt from probes; `:immediately-readable? true` is required at boot on every internal edge; settlement needs a complete unchanged probe pass. |

### P2: 20 entries

| # | Item | Status |
| --- | --- | --- |
| 1 | Halt false/nil and nil emit | Resolved (flow.md:161-164) |
| 2 | IR and `host-opts` schemas | Resolved (flow.md:369-384); residual P2-A |
| 3 | `:boundary-writers` schema in core | Resolved (flow.md:382, 390-392) |
| 4 | `:fan-in-order`, budgets, `now-ms` | Resolved (flow.md:183-191, 355) |
| 5 | Read-outcome transitions | Resolved (flow.md:396-403); residual P2-C |
| 6 | Process-local uncertain append | Resolved (flow.md:196-199) |
| 7 | Retention defaults, gap policies, delta class | Resolved (flow.md:213-216, durable.md:46-47); residual P3 |
| 8 | `:gaps-observed` | Resolved (flow.md:236-238) |
| 9 | Partial and warning propagation | Resolved (flow.md:254, 319); residuals P3 |
| 10 | Alias contract misquote | Resolved (flow.md:75-78, 98-101) |
| 11 | Metadata defaults JVM-only | Resolved (flow.md:136) |
| 12 | Read-side `^` metadata | Resolved (literal.md:144-152, flow.md:136); checklist residual P3 |
| 13 | Alias ordering | **Partial.** The wording is fixed (flow.md:89-90, "Clojure string `compare`"), but that order differs across hosts (P3 below). |
| 14 | Stream ID vs identity | Resolved (flow.md:317-318, 391; durable.md:330, 345) |
| 15 | Claim envelopes | Resolved (durable.md:8-12, 209-210) |
| 16 | `execution-id` provenance | Resolved (durable.md:155) |
| 17 | Journal reopen | Resolved (durable.md:254-259) |
| 18 | Snapshot and delta restore | Resolved (durable.md:42-47) |
| 19 | `:logical-t` liveness | Resolved as a stated obligation (durable.md:64); mechanism gap P3 |
| 20 | `close!` semantics | Resolved (flow.md:405-410); residuals P3 |

### P3: 20 non-deferred entries

- **Resolved in full (17):** `:computing`; guest-port terms; source turn; tick grouping; process-local restart; Admission fragment and backticks; walkthrough 5.1; remote evidence and `:code-identity`; boundary-feedback path check; value-mode reducer; unused declarations and closed SCCs; entry-point count; remote channel key; `clojure.edn` on CLJS; literal hygiene; canonical ordering and digests; anonymous-ID traversal and reserved namespace; lifecycle fault keys; `:retention-classes` wording and the domain key.
- **Partial (1):** the literal public-symbol count. literal.md:180 says the callback and accessor are private, but the API table at 184-193 still lists all eight unmarked.
- **Resolved with one leftover (1):** "source turn" is gone; "source progress" remains at durable.md:230.
- **Deferred (1):** landing pointers in `datom.world.md` and `stream.md`. Accepted, not a blocker.

### Re-run checks

- All 11 fenced `edn` blocks parse (flow 4, durable 1, literal 6).
- Zero `^{` metadata and zero forbidden `:runner`/`:exec` keys.
- Both cross-doc anchors (`#boot-bindings-and-runtime-records`, `#port-completion-rule`) and all relative links resolve.
- `datom.world.md` and `stream.md` are unmodified.

## 2. Remaining and new findings

### P2

P2 | flow.md:381 | The `:transports` row names mode keys `:create! :attach! :open!`. The contract's dispatch table uses `:dao.stream/create` and `:dao.stream/attach` (stream.md:378-384). Those are the keys `host-dispatch-create!` and `-attach!` read (src/cljc/dao/stream.cljc:378, 392), and literal.md:75 and 86 route envelopes to those helpers. `:open!` has no contract key, because journal `open!` is not `create!` (journal.cljc:25-26). A host reusing its existing table would get `:dao.stream/not-found`. | Reuse `:dao.stream/create` and `:dao.stream/attach`, add one named open key, and say whether this is the same host dispatch table.

P2 | flow.md:382, 392-394 | The settlement path cannot work for a producerless `:mode :open` journal input, the shape in durable.md:272. The record must carry `:dao.stream/identity` and a `:tail-cursor`, but the host holds no handle.
- Boot performs the open.
- The file lock refuses a second handle (journal/file.cljc:99-122).
- The identity exists only after open (journal.cljc:294-299).
- Cursors may not be fabricated (stream.md:547-550).

"A finite preloaded journal can signal its boot tail" names no signaler. | Let the binding mark the input finite (for example `{:finite true}`). The owner mints the boot tail with `(stream/cursor h :dao.stream/newest)` before enabling producers and publishes it on signal.

P2 | flow.md:402 | The read table sends every `transport-error` to read-stalled and ignores `:dao.stream/retry?`, though it honors it for `refused`. This contradicts stream.md:117-124. After remote channel loss, reads answer `transport-error` naming `channel-gone`, "not retryable" (remote.cljc:547-553, 1050-1052, 1060-1061). The port would stall forever instead of faulting. Retryable reads do carry the flag (remote_route.cljc:139, 147). | Branch on `:dao.stream/retry? true` for both outcomes; otherwise fault at the current cursor.

### P3

P3 | flow.md:89-91 | "Clojure string `compare`" is not uniform across hosts for supplementary characters. Measured: JVM `(compare "𝀀" "")` gives -2048; Jolt gives 1. The canonical `:id`, and so the IR digest, would diverge. | Restrict alias and ID keyword names to printable ASCII at `normalize`, or compare UTF-8 bytes.

P3 | flow.md:356 vs 410 | `close!` with unresolved evidence is stated two ways. The API row says bounded teardown retains diagnostics; the Release row says "return pending with runtime for retry". No such outcome exists. | Add `:dao.stream.flow/pending` with `:runtime` to the API table.

P3 | flow.md:409 | "Partial with producer-fault for interrupted work" reuses a fault reason for host-initiated teardown, outside the reason set at flow.md:254. | Add a teardown reason such as `:interrupted`.

P3 | flow.md:410 | "Reader release" has no defined signal, and dao.stream has no `closed?` (stream.md:675-676). | Define release as the adapter closing its forwarding reader handle.

P3 | flow.md:213-216 | Retention must be declared "outside memory logs and journals" with no reader-side scope, so writer-only ws or remote outputs have no fitting class. The delta class says "default `:await-snapshot`" while core policies are "only valid". | Scope the requirement to streams read in-topology. Say `:await-snapshot` is the only valid policy for that class.

P3 | flow.md:254 | `:evicted` has no writer: ports handle gaps as step diagnostics and the owner never observes eviction. `:on-partial-upstream` appears zero times in core, only at literal.md:124 and durable.md:335. | Say who writes `:evicted`. Name the option and its values in core.

P3 | flow.md:396-403 | The port status vocabulary is not enumerated; `:read-stalled` appears only in durable.md:56, 109 and 117. | Add the status list to core.

P3 | durable.md:64 | "Every live producer must advance watermarks even while idle" has no mechanism. Callables run only on input, so an idle stage cannot emit. | Specify runtime-synthesized idle watermarks, or state that consumers wait until the producer settles.

P3 | flow.md:382 | A `:mode :attach` input written by both the topology and the host needs no binding, so the owner would publish before the host's close. | Require the binding for any input with an external writer.

P3 | literal.md:180 vs 184-193 | The text says six public operations with the callback and accessor private; the table lists all eight unmarked. | Mark `read-literal` and `payload` private.

P3 | literal.md:216-218, 233 | The checklist is stale. The rejects list omits metadata and unqualified references. The round-trip test still calls two-argument `edn/read-string`, which is absent on CLJD (cljd/edn.cljd:13-19). | Use the per-host read and extend the rejects list.

P3 | flow.md:373-376, 381, 384; durable.md:155 | Several keys are described but not named: the IR anchor key, the pipeline and hop index keys, the host option holding backend factories, the scheduling budget keys, `:run-id`, and the code-version map. | Name them in the host-option and IR tables.

P3 | durable.md:5, 230 | Two leftovers. "Admission" now holds only the claim envelope and a link. "source progress" survives at line 230. | Rename the section; replace with "input cursor progress".

P3 | literal.md:29, 165, 228 | Three stale wordings. "Extension metadata" is now ambiguous with rejected `^` metadata. "Topology key" is the old name. "Preserving all `:dao.stream/*`" contradicts stripping `:dao.stream/anchor`. | Say "extension keys", "flow keys", and "all other `:dao.stream/*` keys".

## 3. Final verdict

**NEEDS REVISION**, narrow. The three P2s (flow.md:381, 382 with 392-394, and 402) need one more architect pass. No P1 remains, and every r2 P1 and 18 of 20 P2 entries are fully resolved.
