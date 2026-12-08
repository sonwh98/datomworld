# Lead System Architect Sign-Off: `dao.stream.flow` v1 (`feat/dao-stream-flow`, base `cb3e42ae`)

Architect: `agy` / `claude-opus-5-5-high`
Conversation-ID: `dccfce8b-2762-40b4-b64b-e3496fcf817c`
Duration: `237.67776s`
Source stdout log: `collab/dao-stream/1796755078000-architect-dao-stream-flow-signoff.claude-opus-5-5-high.stdout.log`

---

Completed-GMT: 2026-12-08 18:41:43 GMT
Completed-Local: 2026-12-09 01:41:43 +07

**Verdict: APPROVED FOR MERGE**

The orchestrator may rebase `feat/dao-stream-flow` onto `master` and land it. Nothing I found blocks the merge. I didn't edit any files.

Scope of the review: tracked diff against `cb3e42ae` (only [dao.stream.flow.md](file:///Users/sto/workspace/datomworld-dao-stream-flow/docs/design/dao.stream.flow.md) and [jolt_j2_lane.clj](file:///Users/sto/workspace/datomworld-dao-stream-flow/src/dev/jolt_j2_lane.clj) changed, 11 lines added and 3 removed), all of [flow.cljc](file:///Users/sto/workspace/datomworld-dao-stream-flow/src/cljc/dao/stream/flow.cljc), the relevant tests in [flow_test.cljc](file:///Users/sto/workspace/datomworld-dao-stream-flow/test/dao/stream/flow_test.cljc), the three stream specs, `jolt-toolchain.edn`, the commit the local Jolt checkout is actually on, and the glm-5.4 r3 `READY` report. I took the lane and test counts from the glm-5.4 report and didn't re-run them.

## Findings (all non-blocking)

severity | file:line | invariant/evidence | recommended correction
--- | --- | --- | ---
P2 (evidence gap, not a design flaw) | dao.stream.flow.md:35-39, 367-370; flow_test.cljc:119-120 | The caveat says the behaviour comes from Jolt commit `45fe5194`. But the local Jolt checkout (`build/tools/jolt`) is on `25c3a8b7`, which doesn't contain `45fe5194`. The r3 Jolt run (26/208) and the metadata probe both ran on `25c3a8b7`. The same claim is already in base `dao.stream.literal.md:196-199`, so this branch doesn't add the risk. The `:jolt` test branch will fail loudly if the real pinned Jolt behaves differently. | Run `bb bootstrap:jolt` in the main checkout so the local Jolt matches the pin, then re-run the Jolt lane. Do this before pushing, or as the first follow-up. If it differs, fix the commit attribution in both specs.
P3 (coupling) | flow.cljc:602-605 | `acquire!` knows the internal result shape of `dao.stream.journal.file` (its `::backend` and `::close!` keys) without requiring that namespace. It also reads `:dao.stream.journal/release!`, a key that `dao.stream.journal` never defines (only flow and its tests use it). The spec doesn't define the backend factory's return value (flow.md:386-387). This is accidental coupling to a leaf module, and it's the cause of P3-8. | Before the durable extensions are built, specify the factory's return value in the host-options table, e.g. an outcome map with `:backend` and an optional `:release!`. Or let each `:backends` entry carry `{:backend … :release! …}`, so journal.file's details live in the host adapter. Turn non-ok factory results into their own error code.
P3 (malleability) | flow.cljc:11-449 vs 451-1255 | One 1255-line namespace with about 55 private functions, well past the ~12-function point where malleability.md says to consider splitting. The spec requires six public functions (one above the 2-5 target), and all dependencies are foundational (`dao.stream`, `literal`, `host.bytes`/`text`, `clojure.set`). The pure lowering half and the runtime half are already separated in practice. | Accept for v1 ("start messy"). Split into a pure IR namespace and a runtime namespace when the durable extensions arrive.
P3 (docs) | dao.stream.flow.md:358-359 | The runtime value can only be used once. It holds live handles plus a count of how many pending appends were accepted, so stepping an old runtime again would re-append the accepted prefix. | Add one sentence: each `step!`/`close!` result replaces its argument, and old runtimes must not be stepped again.

## Disposition of the glm-5.4 minor items

- **P3-2** (direct `validate-ir` accepts arbitrary IDs in the reserved namespace): **accept and defer.** `normalize` already rejects reserved IDs written by users (flow.cljc:93, 153, 411). In IR supplied directly they are just keys, checked for consistency. Boot only resolves functions through `:fns`. I see no architectural risk.
- **P3-7** (flow.md:141, "resolve metadata only through the supplied binding table"): **accept; wording fix only.** `normalize-live` takes no binding table. The code reads metadata only from callables embedded directly (Var metadata takes precedence over function metadata, flow.cljc:143-148, CLJ test at 812-828). A bare symbol gets no metadata defaults, which matches "unavailable metadata is nil". Suggested rewording: "Bare symbols receive no metadata defaults."
- **P3-8** (non-ok result from the backend factory in `acquire!`): **accept.** It already fails closed: `journal/open!` turns the throw into a failure, which reports `::acquisition-failed`, and the reverse unwind still runs. The only problem is a less specific error code. The coupling fix above resolves it.
- **Several streams' `stream/close!` failing permanently when the control budget is smaller than the stream count:** **accept.** `pending-control-work?` keeps `:busy?` true, `close!` stops after 64 steps and returns `::pending` with the runtime and diagnostics. This is the bounded, retryable teardown the spec describes.
- **An idle external settlement signal beyond `control-scan` + budget:** **accept.** It is seen within ⌈n/16⌉ host turns. A `::pending` result from `close!` means "retry", and the retry settles `:complete`. Latency is bounded and depends on the host's explicit cadence; there is no hidden progress.

## Is the spec amendment sound? (flow.md:35-39, 367-370)

Yes. Keeping strict recursive rejection of collection metadata and documenting the Jolt workaround is the right v1 choice:

- **One truth.** Metadata isn't part of an EDN value's equality and doesn't survive dao.jing CBOR. If flow quietly accepted or stripped Jolt's `{:line :column}` metadata, either data that can't be exported would get into the IR, or flow would be silently rewriting its input. A special allowance for Jolt would build a host reader bug into a portable validator.
- **Precedent.** It mirrors the rule already accepted in `dao.stream.literal.md:196-199` and its conformance check (261-262).
- **Tripwire.** The test confirms the metadata is present and expects the exact `::flow/metadata` error at path `[:interpreters 0]` on Jolt, and `::ok` on every other host. When Jolt is fixed, that test fails and forces the docs to be updated.
- **Cost.** Unlike literals, where you can switch to vectors, flow pipelines must be lists. So EDN-read flow documents can't be validated on the pinned Jolt at all, and the "no namespace loading… required to read or validate" promise (L371-372) is in practice narrower there. That is acceptable because it is documented and has a programmatic `(list '-> …)` workaround. If the upstream fix stalls, put any stripping of reader-position metadata in a Jolt-only reader wrapper at the read step, never in `validate-ir`.

## Architectural properties confirmed

1. **Six invariants**
   - **No hidden global state:** only private constant `def`s.
   - **No implicit control flow:** validation exceptions are internal and caught at every public entry point (flow.cljc:397, 433, 695). Scheduling is driven only by the host calling `step!`.
   - **No raw callbacks:** stages are interpreters invoked synchronously, factories run once at boot, and settlement and lifecycle both travel on streams.
   - **No shared mutable state in the forbidden sense:** the `fenced`/`released` atoms (flow.cljc:474-517, 629-630) are the fenceable writer and closable reader the spec requires. Each has one writer, sits behind the `dao.stream` protocols, and works like the state inside a stream handle. `acquired` is local to one call.
   - **No collapsed layers:** `normalize`, `normalize-live` and `validate-ir` never touch handles; `boot!` validates IR and host options before acquiring anything.
   - **No assumed graphs:** the forward graph, strongly connected components and stream paths are built explicitly from the `:in`/`:out` port records (239-317).
2. **Ownership boundaries**
   - `dao.stream` stays passive.
   - Literals stay inert (`partition-keys` strips the flow and anchor keys before transport-envelope validation).
   - A closure never enters the IR: `validate-ir` re-checks inertness in non-live mode, so smuggled `:init`/`:args` callables are rejected.
   - Lifecycle records have a single writer (the topology owner), which is checked against data-stream identities (673).
   - Unwinding on boot failure runs in reverse order.
3. **Causality and lineage**
   - Cursors are explicit values; accepted prefixes are recorded and never repeated.
   - Uncertain appends fault the producer.
   - Alias canonicalization by identity happens before cycle and close-authority checks.
   - Datomic lineage: inert IR plus a separate interpreter. Plan 9 lineage: forwarding handles plus close/fence revocation. Lisp lineage: an inert `(-> …)` list that is never evaluated.
4. **Host isolation**
   - The only reader conditionals are standard `catch` types and the CLJD skip for Var metadata.
   - The J2 manifest entry is added in dependency order (after `dao.stream` and `literal`).
   - Per the glm-5.4 report: CLJ 27/211, CLJS 26/207, CLJD 26/207, Jolt 26/208 (on `25c3a8b7`, see P2), manifest 1/16, whole-tree JVM gates 50/7478, clj-kondo 0/0, cljstyle exit 0.
5. **Bounded execution**
   - Read, append and control budgets are separate and checked as positive integers.
   - Reattach attempts are capped at 16 and drain polls at 64; teardown runs at most 64 steps.
   - `::pending` results are retryable and keep the resources they still need.

