Created-GMT: 2026-12-07 09:41:26 GMT
Created-Local: 2026-12-07 16:41:26 +07
Coding-Agent: glm
Session-ID: 881d4fc1-a1a1-490d-aa68-7b49a81292a8

# Task: Independent Adversarial Review of dao.stream.flow v1 Spec Suite

Role: Independent Reviewer

Implementers:
- Model: glm-5.4 | Assigned: 2026-12-07 16:14:17 +07 | Status: completed | Rationale: Independent GLM family fallback review after qwen3.8-max timed out at 600s.

Completed-GMT: 2026-12-07 09:41:26 GMT
Completed-Local: 2026-12-07 16:41:26 +07

# Adversarial Review: dao.stream.flow v1 spec suite (r2)

**Verdict: NEEDS REVISION.** Four P1 gaps block implementation: the CLJD reader contract is false at the pinned revision, external inputs have no settlement source, boundary handles are never handed to the host, and quiescent-cycle settlement deadlocks on halt. Below them are 19 P2 and 17 P3 findings.

No repository file was created or edited, including the plan file.

Paths: `flow.md` is `docs/design/dao.stream.flow.md`, `durable.md` is `docs/design/dao.stream.flow.durable.md`, `literal.md` is `docs/design/dao.stream.literal.md`, `stream.md` is `docs/design/dao.stream.md`.

## Findings

### P1

P1 | literal.md:48-50, 171, 200 | The "explicit `:readers` on CLJ, CLJD, Jolt" contract is false on CLJD. `clojure.edn/read-string` is `[s]` only (`cljd/src/cljd/edn.cljd:13-19`, pinned `7d00ee2a…` at deps.edn:78). Tags resolve only through `*data-readers*`, `default-data-readers` or `*default-data-reader-fn*` (`reader.cljd:767`). A call as specified is a wrong-arity error. | Specify a CLJD arm: a scoped `(binding [*data-readers* (assoc *data-readers* 'dao/stream read-literal)] …)`, or a literal-owned parser. Correct the portability table.

P1 | flow.md:252-254, 293-302, 112-113 | Port completion needs a terminal disposition, but only `:mode :create` streams get one. Ingress settlement covers `:mode :create` only (durable.md:18-19), and the writer/reader rule is for created streams. An `:mode :attach` or `:mode :open` input with no in-topology writer never settles, so producers never settle and `:lifecycle` never fires. Walkthroughs hit this: durable.md:282 (read-only `:mode :open` journal input) and 366-370. | Require a settlement binding for every input stream with no in-topology producer, whatever its mode (generalise `:boundary-writers`). Or add a finite-input declaration whose disposition the owner publishes at boot tail. `boot!` rejects otherwise.

P1 | flow.md:348-360 | The host API has five entry points, none of which hands out the created stream handles. The dao.star adapter needs the writer handle for each `:boundary :ingress` stream and a reader handle plus cursor for each `:boundary :egress` stream. `boot!` returns only `:runtime`, and `:boundary-writers` takes only a settlement reader. Identities are runtime-minted, so the host cannot pre-create them. | Define the handoff: `boot!` success returns `:boundary {stream-id {:writer h :reader h}}`, or `host-opts` carries a deposit hook. Host cursors are minted at `:dao.stream/oldest` before producers are enabled.

P1 | flow.md:273-281 | Two concrete failures in quiescent-cycle settlement.
- **Deadlock on halt.** Quiescence demands "every `:in` port `:blocked`" and "zero unread records". A member that halts under `:dao.stream.flow/halt true` (flow.md:162-163) has non-`:blocked` ports and abandons unread records. The predicate never holds, so the remaining members block forever (flow.md:320-326).
- **Premature settle.** "No unaccepted `:staged` items" treats `ok` as landed. For deferred-acceptance transports `ok` is not readability (stream.md:599, 624-626). A loop through an attached `:dao.stream/remote` stream settles while a record is in flight, and the `:boundary-feedback-cycle` rule does not catch it. | Define quiescence as a final settlement probe pass: every live member is idle, every non-settled `:in` port answers `:dao.stream/blocked`, and no append occurred in the pass. Exempt settled members from the unread test. Reject a feedback edge on a stream whose writer `ok` does not imply local readability, or require a settle ack.

### P2

P2 | flow.md:162-165 | "Non-true halt values fault the stage" makes the natural form `{:dao.stream.flow/state s :dao.stream.flow/halt (done? s)}` fault whenever `done?` is false. An explicit `:dao.stream.flow/emit nil` is also undefined: "omitted" is not "nil". | Accept `true`, treat absent, `nil` and `false` as no halt, fault only on other values. State whether `nil` emit means nothing.

P2 | flow.md:52-72, 356-360 | The IR and `host-opts` schemas are never given. The `:transports` table is used for `:clean-failure?` (durable.md:271-276), `:retention-classes` (flow.md:216) and `:durable-identity?` (durable.md:9), but is never defined. The path from `:dao.stream.journal/backend-id` to `journal/open!` is undefined; journals have no `create!` (journal.cljc:25-30). | Add two tables: IR keys (stream record, interpreter record, port entry, qualified on the surface vs unqualified in IR) and `host-opts` (`:fns`, `:transports` with create/attach/open plus the three capability flags, `:boundary-writers`, `:lifecycle`).

P2 | durable.md:18-23 | The `:boundary-writers` settlement record schema lives in the extensions doc. Core Close Authority depends on it (flow.md:298-302, 359). | Move the schema into flow.md.

P2 | flow.md:189-192, 184-187, 353 | The core never names the option key `:fan-in-order` (zero occurrences; five in durable.md). The placement and scope of the three budgets (per tick, per interpreter, or `boot!` option) are undefined. `now-ms` is used by no rule. | Name the key. State the budgets as `boot!` options and their scope. Define `now-ms` or drop it.

P2 | flow.md:203-207 | "Retryable read failures" is not mapped to outcomes. `:dao.stream/transport-error` on a read ("nothing was observed", stream.md:585) has no stated fate. The durable `:read-stalled` status has no core definition. | Add a read-outcome to port-transition table, mirroring the `append!` table at durable.md:263-269.

P2 | flow.md:197-198 | "An uncertain append suspends the writer for reconciliation", but reconciliation exists only in the extensions. Under `:process-local` on a journal, a `transport-error` poisons the handle (journal.cljc:205-210). The unresolved suspended attempt then blocks Close Authority forever (flow.md:306-308). | Define the core fate: the bounded local journal reopen, or a terminal fault after a bound.

P2 | flow.md:214-231 | `:complete` is the default "for memory logs and journals". No default is given for other transports, and the `:gap-policy` values are never enumerated. `:evicting-delta-with-snapshots` (durable.md:41-47) is a fourth class with no surface key and no relation to `:retention-classes`. | State that every other transport must declare its class and that `validate-ir` rejects an undeclared one. List the gap policies with their per-class defaults. Define the delta class's surface key and validation.

P2 | flow.md:236-238 | `:dao.stream.flow/gaps-observed n` is not computable portably. A gap outcome carries only an opaque recovery cursor (stream.md:581, 547-550). The emit channel for the diagnostic is also unstated: data output, `:lifecycle`, or `:diagnostics`. | Drop `n`, or make it transport-optional. Record the pre-gap and recovery cursors. Name the channel; if it is data, say whether it bypasses the callable.

P2 | flow.md:254 | "End-with-warning on evicting streams; a warning propagates partial disposition" contradicts "fault-downstream on complete streams". A benign snapshot source ends with warning, the derived complete stream becomes `:partial`, and the next hop faults by default one level later. | Carry a reason on the disposition (`:upstream-warning` vs `:producer-fault` vs `:evicted`) and define the default per reason.

P2 | flow.md:75-78, 86-101 | The contract is misquoted. stream.md:281-285 says "different endpoints of the same owning transport", not "or transports". Rule 4 rejects differing reachability fields as `:alias-conflict`, although the contract explicitly allows them to differ. The descriptor chosen for `attach!` is unstated. | Fix the quote. Either reject differing reachability as a documented v1 restriction, or pick the descriptor deterministically.

P2 | flow.md:132-137 | Var and function metadata defaults are JVM-only in practice.
- CLJS has no runtime Var metadata.
- On CLJD, `with-meta` on a function wraps it, changing identity, and `IMeta` falls back to nil (`cljd/src/cljd/core.cljd:1661-1672, 1680-1691`, pinned revision).
- Precedence with fn `:init` metadata on a stateless stage is undefined against "reject init on stateless stages". | Mark the metadata path optional per host and total (nil where unsupported). State that `:init` metadata is ignored when the effective `:reducer` is false, or reject it.

P2 | flow.md:136-137 | "Ignore metadata entirely" is a silent-misconfiguration hole. All three readers I tried accept `^` and attach it: JVM `(clojure.edn/read-string "^{:x 1} [1]")` gives `[1]` with meta `{:x 1}`; Jolt does the same (eval); CLJD has `read-meta` at `reader.cljd:828`. `pr-str` then drops it. A stage tagged `^{:dao.stream.flow/reducer true}` silently runs stateless. | `normalize` and `read-literal` must reject any collection with non-nil `meta`, with a path to the offender.

P2 | flow.md:89-90 | "UTF-8 codepoint lexicographic `compare`" is false. JVM `compare` on strings is UTF-16 code-unit order: `(compare (str :k/\uD800\uDC00) (str :k/\uE000))` is -2048, the reverse of codepoint order. | Say "Clojure `compare` on `(str alias)`", or restrict aliases and IDs to an ASCII keyword class.

P2 | flow.md:311-317, durable.md:21 | `:dao.stream.flow/stream-identity "frag-7"` conflates the logical `:dao.stream/identity` with the IR stream ID. durable.md:21 binds it to `sid`, the `:boundary-writers` key. Ports match lifecycle records by one of the two, unstated. | Use two keys: `:dao.stream.flow/stream` (IR ID) and `:dao.stream/identity`.

P2 | durable.md:13-17 vs 226-227 | The claim envelopes break the "every control request and result carries `:execution-id`, `:interpreter-id`, `:owner-epoch`, `:request-id`, `:op`" rule. The claim request has no epoch, and the claim result has no `:request-id`, so it cannot be correlated on a shared results stream. | State the claim exception and require correlation keys on the claim result.

P2 | durable.md:168-171, 223, 259-261 | `execution-id` provenance at boot is undefined. Checkpoints are keyed `[execution-id i]`, and a "fresh runtime" or "independent rebuild gets a fresh `execution-id`". A fresh id orphans the old checkpoint, so the claim returns nil and outputs are duplicated. | Require a stable run identity in `host-opts`, with `execution-id` derived from it.

P2 | durable.md:269, 292 | The journal reopen rule is under-specified in three ways.
- The file backend must be closed first: `backend!` answers `:locked` while the directory lock is held (journal/file.cljc:99-122).
- Every `open!` builds a new private visible log (journal.cljc:264-273). Readers left on the old handle never see the persisted-but-invisible frame and block forever.
- Only the writer swap is stated. | Require backend close, one reopen, and swapping every port's handle on that journal.

P2 | durable.md:48-57 | Snapshot and delta restore semantics are undefined.
- Who applies `:dao.stream.flow/state` (runtime or callable) is unstated.
- Whether `:input :event` and `:reducer true` are required is not validated.
- A snapshot on one port of a multi-port interpreter mixes with other ports' later deltas.
- The consequence of a non-increasing admitted `t` is unstated. | Specify each. Reject `:await-snapshot` on multi-port interpreters unless state is per port.

P2 | durable.md:105-131 | `:logical-t` liveness depends on every producer emitting watermarks. Nothing mandates or derives them. A live port that is `:blocked` with no watermark withholds every other port's head until it settles. | Require a watermark obligation for `:logical-t` inputs, or derive one when a producer goes idle.

P2 | flow.md:354 | `close!` semantics are undefined. Whether it drains within a bound, publishes `:complete` or `:partial` dispositions for unsettled streams, fences ingress writers, and releases journals is all unstated. Egress readers need a disposition to know whether they saw everything. | Specify the teardown sequence and its dispositions.

### P3

P3 | flow.md:278, durable.md:253 | `:computing` survives the r2 cleanup. It is unobservable, since callables complete within one invocation. | Replace with `:idle`, `:publishing` or `:awaiting-input`.
P3 | durable.md:62-63, 68, 70 | `eligible input ports` and "guest interpreters" are undefined pre-rescope terms. | Replace with "all `:in` ports".
P3 | durable.md:172 | "a source turn" has no referent. Flow has no source stages. | Replace with "one invocation's control emission".
P3 | durable.md:33-34 | "Intermediate projections depend on tick grouping" is stale. The new grammar emits only what a callable returns per event, so tick grouping is invisible. | Delete the clause.
P3 | durable.md:138-147 | "`:process-local` restart … discards and re-initialises on a new identity" contradicts flow.md:200-201 (process-local keeps no saved state) and durable.md:259-261 (suspend on mismatch). Memory-log is already banned for restartable. | Delete.
P3 | durable.md:7-11, 53 | The Admission bullet is a subject-less fragment that duplicates durable.md:198-210. Line 53 has unbalanced backticks. | Merge and fix.
P3 | durable.md:353-356 | Walkthrough 5.1 has the owner handle publishing on `:lifecycle` and closing. With `:boundary-writers` only the topology owner writes `:lifecycle` (flow.md:304-306). | Restate as host signal, then owner publish and close.
P3 | durable.md:224, 171 | The "requires remote evidence" criterion is unstated. `:code-identity` is undefined in all three docs. | Tie the criterion to a transport-table flag. Define or remove `:code-identity`.
P3 | flow.md:288-291 | The `:boundary-feedback-cycle` check covers "forward paths" only. An egress stream read through a `:feedback true` edge and written to an ingress stream escapes it. | Check all `:in` edges.
P3 | flow.md:152 | A `:result :value` reducer never emits and has no end-of-stream flush, so its final state is unobservable. | State that this is write-only, or flush on settlement.
P3 | flow.md:112-113, 273-281 | Unreferenced `:attach`/`:open` declarations are not covered by the writer/reader rule. An SCC with no external input settles vacuously on tick 1. | Reject both.
P3 | flow.md:346 vs 124, 296 | The "five public entry points" table omits `normalize-live` and `release!`. | Count six and mark `release!` private.
P3 | literal.md:177-188 | Eight public symbols exceed the 2–5 target (docs/agents/malleability.md:74). | Privatise `payload` and `read-literal`, or document the exception.
P3 | literal.md:102 | `:dao.stream.remote/channel` is the request-context key (remote.cljc:234). The descriptor key is `:dao.stream/channel` (remote.cljc:1150). The example would be rejected as `invalid-descriptor`. | Fix the key.
P3 | literal.md:172 | `clojure.edn` is not a CLJS namespace. The repo uses `cljs.reader` (src/cljs/datomworld/demo/equation_plotter.cljs:26). | Name `cljs.reader/read-string` only.
P3 | literal.md:65-71, 144-150, 51-53 | Three literal hygiene gaps.
- Unqualified keyword refs (`#dao/stream :events`) are allowed while map keys must be qualified.
- The `ex-info` data has one `:cause` and no path.
- "Pure EDN" overstates the domain: chars, `#inst` and `#uuid` are refused by the canonical codec (dao/jing/cbor.cljc:886-910). | Require qualified refs. Add a cause enum and path. Define inert as the codec domain.
P3 | literal.md:188, flow.md:91 | `pr-literal` "deterministic" is undefined across hosts: map order is host-dependent. `:aliases #{…}` makes `pr-str` of the IR non-canonical. The `:code-identity` hash method is unstated. | Define canonical key order, and hash via canonical CBOR.
P3 | flow.md:61-63 | "Traversal order" for `anon-<k>` is undefined next to a hash-ordered `:streams` map. User IDs in the `dao.stream.flow` namespace are not reserved. | Define as pipeline index then position. Reserve the namespace.
P3 | flow.md:316-317 | Lifecycle `:faults` entries use unqualified `:producer` and `:outcome`. | Qualify them.
P3 | flow.md:216, 39 | "`:retention-classes` of the transport" could be read as a handle query, which stream.md:458-460 and 835-839 forbid. `:tx/correlation-id` is a domain key in normative text. | Say "host `:transports` entry". Move the key to an example.
P3 | datom.world.md:65, stream.md | Neither doc links to the three new specs, and the three are untracked. The deleted topology doc leaves no dangling references. | Add the pointers.

## Properties that passed

- **Metadata in the specs.** Zero `^` in all three docs. Zero `:runner`, `:exec`, `:yin`, `:yang` in flow.md. None of the r2-listed leftovers remain. All 11 fenced `edn` blocks parse with the `dao/stream` reader.
- **Return contract in `:value` mode.** `nil` is always a value, so there is exactly one emission per output. Control keys are qualified at the top level, and `:value` mode never inspects them. The whole result is validated before any append. A throwing callable is not retried.
- **`dao.stream.md` consistency.**
  - `closable?` is a surface predicate (src/cljc/dao/stream.cljc:209-212), not the forbidden `closed?`.
  - The non-closable path never calls `close!` (stream.md:418-423).
  - Citations 604, 615–617 and 622 are line-exact. `journal.cljc:209-210` is line-exact.
  - The `:clean-failure?` set matches stream.md:615-617.
- **Literal examples vs code.** The ws descriptor shape and identity format match ws.cljc:62-75. `WsHandle` has no reader surface (ws.cljc:252-299). The ringbuffer capacity key matches (ringbuffer.cljc:7). memory-log rejects unqualified and own-namespace keys (memory_log.cljc:43-64).
- **`:logical-t` arithmetic.** The `(t, p)` sort key and the watermark inequalities, including the `t_A - 1` case, are correct.
- **Lowering.** Alias canonicalisation before cycle detection is sound. Kahn ties break by hop order. Symbols resolve through `:fns` only, with no namespace loading.
- **Jolt host.** `clojure.edn/read-string` honours `:readers`, and an inert `(-> …)` list reads as a list with a symbol head (verified by eval).
- **Links.** All relative links and the `#port-completion-rule` anchor resolve.
