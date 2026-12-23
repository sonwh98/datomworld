# DaoStream Flow v2 consistency ruling

**INCONSISTENT — withhold sign-off on the text as written.** The two-form design survives review. The opening program writes back to its input, §6.2 still executes the expression, and §6.1 could commit an invalid generation. A11 also promises bindings for which the required capabilities and settlement evidence are absent. The A1–A8 feasibility ruling covers the finite batch engine. It does not establish universal binding of existing handles.

This is a design ruling against [v2](./dao.stream.flow.v2.md) through A11. Keep [v1](./dao.stream.flow.md) frozen. Preserve the historical rulings. The current [shell](../../src/cljc/dao/stream/pipe.cljc#L314) takes one options map and its macro calls the runner (375–408). That is the acknowledged pending migration, excluded from the defect count.

## Section corrections

Locations are inclusive lines in the reviewed v2 file unless another file is named. **Blocker** changes observable behavior or feasibility. **Major** resolves a contract conflict. **Minor** corrects terminology or evidence. The replacement blocks below are part of the corrections.

Where the text admits two readings, this ruling chooses the **wrapped** declarations argument shown in A11's own example and §6, including A10. It keeps the implicit `:results` shown in §6.1. These are resolutions of ambiguity. Do not implement two map dialects. A stream called `:streams` would make them ambiguous.

| Section and lines | Severity and evidence | Exact correction |
|---|---|---|
| Header 1–5, ratification 318–323 | Minor. Draft, ratified baseline and pending implementation are conflated. | “DaoStream Flow v2 — Declarative pipelines. A1–A8 ratified with amendments. A9–A11 are owner directives. A11 implementation pending. v1 remains frozen.” Qualify line 320 with “For the A1–A8 batch design”. |
| §1 14–26, 33–48, §6 119, A11 384–386 | Blocker. Repeated `:numbers` creates feedback and leaves `:results` unexplained. The aliases for the calls and qualified keys cannot both be `flow`. | Use **Names and calls** below. Replace 42–45 with “Evaluation writes the finite input to `:numbers`, signals writer settlement, doubles each value and increments it into `:results`. The owner closes the created ingress after lifecycle publication.” |
| §1 19–26, 47–52, §§2–5 61–65, 81–91, 99, §6.1 205, 218, 238, A9 339–352 | Minor. The topology, constructor, runtime and carrier are called “pipe” interchangeably. | “Call `flow/pipe` to construct a pipeline expression. The pipeline is the assembled topology. A stream carries records. Only `flow/evaluate` runs the pipeline.” Use “pipeline” for the topology, “pipeline expression” for the value, “evaluate” for the executing subject and “linear surface” for the DSL throughout current prose. Keep the API spelling and historical titles. |
| §2 58–65, §3 74–77, A5 329 | Major. Bare symbols, fan-out and waiting for all arguments are attributed to the wrong layer. | “A stage supplies a live unary function or declared reducer. Evaluation inserts a shared stream between adjacent stages. Fan-out, taps and feedback require explicit v1 graph wiring. Each multi-input invocation receives one event at a time. A join buffers and matches inputs explicitly in application state. v1 supplies no barrier scheduler.” |
| §3 78–83, §4 87–91, A9 338–345 | Major. Publishing final state suggests an automatic flush. The value-mode reducer in v1 emits nothing. | “Each stage has one input stream and one output stream. A reducer may emit multiple records on that stream. Evaluation reports published records and settlement. Reducer state stays internal unless explicitly emitted. No end callback runs.” |
| §4 87–91, §6.1 225–236, A9 340–352, A11 389–391 | Major. Unqualified payload opacity conflicts with A9 filtering. A map with a domain tag differs from a bare keyword. | Use **Interpreter boundary** below. |
| §5 95–106, §6.1 205–215, A7 331 | Blocker. Disposition alone neither proves domain completeness nor justifies presenting the first artifact. Optional lifecycle publication is outside frozen v1. | Use **Consumer gate** below. Replace 104–106 after “pending” with “v1 requires lifecycle publication for every run. Optional publication remains an unratified v1.1 proposal.” |
| §6 115–136, §6.2 264–269, A10 357–369, A11 394–400 | Blocker. Two map grammars, ambiguous map data, unspecified endpoint roles and missing evidence for live sources. | Use **Names and calls** and **Binding and settlement** below. Replace A10's non-nil seq test with “Finite seqables include empty collections and nil. Strings are refused. The caller guarantees finiteness unless a limit is supplied.” |
| §6 137–146, A4 328, A11 398–405 | Blocker. Pending belongs to close. Sink-only collection and the fixed A4 envelope conflict with keyed observation. Retry safety is unstated. | Use **Binding and settlement** and **Precedence** below. |
| §6 121–128, A11 376–387 | Blocker. A binary reducer is used as unary, then tagged vectors are multiplied by two. | Replace both examples with the named-intermediate example in **Names and calls**. Use the reducer example below for wgpu. |
| §6.1 150–191 | Blocker. Missing init, flattened member tokens, incomplete self-contained branch, allowed trailing complete, and invented diagnostic shape disagree with v11 §5.0. | Replace the local reducer and success example with **Generation example** below. |
| §6.1 193–203 | Blocker. Missing named input and erased accepted prefix. | Use the second evaluation in **Generation example**. |
| §6.1 220–243 | Major. The compiler form already uses A11. The arithmetic form switches map shape. Mixed stages fail to declare reducer state. | Keep 220–223 for unary functions. Use the first example below for 229–231. Replace 241–242 with `(flow/evaluate {:streams {:numbers source-items}} (flow/pipe :numbers prepare-item render :results))` where `prepare-item` preserves generation and terminal maps. |
| §6.2 245–269, 276–277, A11 389–398 | Blocker. Trailing options revive caller bindings. Construction writes and settles. Strict alternation excludes adjacent functions. | Replace with **Names and calls**. At 256 write “Capture data now. Evaluation creates and settles ingress.” At 259–261 retain the form and prefix the comment with “At evaluation”. |
| §6.2 271–274 | Minor. JVM Clojure reads `(a \| b \| c)` as five symbols. | “Clojure supplies no built-in infix pipeline semantics for the vertical bar. The portable constructor is `flow/pipe`.” |
| §7 282–286, §8 290–293, §9 297–300 | Major. Missing live lowering, stale runner and overbroad metadata ban. Durability in declarations exceeds the non-goals if interpreted as recovery. | “Evaluation uses `normalize-live` for live callables, `normalize` for inert documents, and v1 `validate-ir`, `boot!`, `step!`, `close!`. Construct metadata-free lists programmatically. The collection metadata restriction applies to topology and IR, including init. Payloads remain opaque. Incremental evaluation, durable replay and distribution are outside the batch contract.” Retain §7's stop rule and §8's host rules. |
| §10 304–314, A6 330, A8 332 | Major. Bare transform contradicts the comment. The cut declaration form returns and §10.1 is missing. | Replace the example with the first generation call below. Delete 312–314. Add “§10.1 Migration completeness. Adapt transform to the initialized control reducer. Convert legacy port pairs to tagged records on one stream. Emit both records at seal or self-contained complete. Keep reading to detect trailing input. Apply the exact consumer gate and update Postgraphics v11 §5.0.” |
| Ratification 320–332, A9 350–353, A11 401–405 | Major. Retiring five keys leaves A4's fixed result, symbol resolution and migration references ambiguous. | Insert **Precedence** before A1 and reference it from A11. |
| [Postgraphics v11 §5.0](./dao.postgraphics.v11.md#50-selection-and-lossless-static-compilation) 297–315, 317–321 | Major. A9 quote and anchor are correct. The shown frontend manifest pins a lowering profile. The runner sentence describes the merged adapter without A11's expression or result. | Use **Cross-reference** below. Keep the exact gate at 321 and the separately scoped legacy `yang.stage` rules at 323–339. |
| [DaoStream §Composition](./dao.stream.md#composition) 792–795 | Minor. The carrier is called a pipe. | “In a pipeline, Flow reads with its cursor, applies the interpreter and appends emitted values to an ordinary output stream. Streams carry the values between stages.” |

## Names and calls

Use `[dao.stream.pipe :as flow]` and `[dao.stream.flow :as engine]`. Throughout the examples spell v1 keys with `::engine/`, including disposition, reason, state, emit, outcome and pending. Keep their actual namespace `dao.stream.flow`.

```clojure
(flow/evaluate {:streams {:numbers [1 2 3]}}
               (flow/pipe :numbers (partial * 2) inc :results))
;; => {::engine/disposition :complete :numbers [1 2 3] :results [3 5 7]}

(def p (flow/pipe :numbers (partial * 2) :doubled inc :results))
(flow/evaluate {:streams {:numbers [1 2 3]}} p)
;; => {::engine/disposition :complete :numbers [1 2 3]
;;     :doubled [2 4 6] :results [3 5 7]}

(flow/evaluate (flow/pipe [1 2 3] inc))
;; => {::engine/disposition :complete :results [2 3 4]}
```

`flow/pipe` evaluates argument expressions once in order and captures their values. It never invokes stages, realizes a captured sequence, creates streams or runs evaluation. No trailing options. Evaluation accepts `{:streams declarations}` and an expression. With embedded input, omission or `{}` means empty declarations. Start with a name or finite data or ended readable. Follow with one or more stages, optionally naming each output. Insert anonymous logs between adjacent stages. Only the lowered v1 list strictly alternates. A missing final name or direct final writer implies `:results`. Reject collisions, repeated logical streams and reserved v1 names. Resolve undeclared names to fresh memory logs per evaluation. An unbound named ingress starts empty and is settled explicitly. Return each named stream's observed vector, including empty vectors on partial, plus disposition and reason on partial. Omit anonymous logs.

## Interpreter boundary

An interpreter is a curried function. Applied to a value it answers a value. Evaluation lifts plain unary functions. Only a nil return drops an item. A9 reserves exactly the bare values `:seal` and `:complete` in this adapter. It consumes them without invoking the function or forwarding them. Explicit reducers receive every item. Maps such as `{:kind :seal}` are ordinary payloads even upstream of a reducer. Neither the engine nor the adapter inspects domain fields. A caller needing literal keyword transparency must use an explicit reducer. Absolute opacity at the plain adapter would require changing A9.

## Generation example

With verified pins, valid member maps and a matching seal for generation g, use the existing [wgpu implementation](../../src/cljc/yang/postgraphics/wgpu.cljc#L239) as the reducer definition. Here a and d denote its expected artifact and matching diagnostic.

```clojure
(def render (flow/stateful yang.postgraphics.wgpu/transform
                           {:generation g :pins pins :members [] :bytes-used 0}))
(def pipeline (flow/pipe :numbers render :results))
(flow/evaluate {:streams {:numbers [m1 m2 seal]}} pipeline)
;; => {::engine/disposition :complete :numbers [m1 m2 seal]
;;     :results [[:artifact a] [:diagnostic d]]}

(flow/evaluate {:streams {:numbers [m1 m2 seal m3]}} pipeline)
;; => {::engine/disposition :partial ::engine/reason :producer-fault
;;     :numbers [m1 m2 seal m3] :results [[:artifact a] [:diagnostic d]]}
```

A self-contained complete item supplies its own members with no accumulated members. Both terminal forms emit both records. Every subsequent item faults. Accepted publications survive the fault (flow.cljc 867–907, test/dao/stream/pipe_test.cljc 89–100).

## Consumer gate

Settlement describes execution. The consumer separately validates the whole expected multiset before any effect. For wgpu, require exactly one expected artifact and its matching diagnostic, with no extra records. Clean completion without an artifact means `:premature-end`. Partial commits nothing.

```clojure
(defn verdict [{::engine/keys [disposition] :keys [results]} a d]
  (cond
    (not= :complete disposition) :rejected
    (not-any? #(and (vector? %) (= :artifact (first %))) results) :premature-end
    (= (frequencies results) (frequencies [[:artifact a] [:diagnostic d]])) :commit
    :else :rejected))
```

Only on `:commit` may the consumer publish presentation and diagnostic effects via streams. Direct GPU or logging calls require an explicitly installed local, non-migratable boundary ([host-boundary §2.2](./dao.stream.host-boundary.md#22-statement)). Published mutable storage stays frozen per §2.4.

## Binding and settlement

Resolve handles by declared role before seq conversion. In declarations use a tagged v1 stream literal for creation specs to distinguish them from ordinary map data. Use finite A10 data only at ingress. A leading map is data. Convert during evaluation. An ended, complete-history readable can supply a finite copy. Stop writing the fresh ingress and signal its canonical ID and writer identity on its settlement stream. Closing an A10 source does not settle the new ingress. Never close borrowed handles.

Use supported complete-retention creation specs with compatible boundary roles and explicitly available host capabilities. A named final writer requests post-settlement delivery of the collected vector. Preserve that vector under its name even if delivery fails. It records pipeline output, not a receipt. Treat sink records as provisional. Retry only a known-unaccepted retryable item within bounds. Never replay accepted or uncertain writes. Sink failure makes the result partial with reason `:sink-fault`.

Pump bounded turns until input settlement, terminal stages, lifecycle dispositions and output tail coverage. Idle alone proves nothing. Release forwarding readers and resume `close!` from the runtime returned on pending. Budget exhaustion forces partial with reason `:interrupted`. Preserve responsibility for unfinished teardown and its resources. Never report successful release while pending. Batch evaluation drives nonblocking operations synchronously and cannot wait for callbacks on its own event loop.

## Precedence

A11 controls invocation, binding and results. Earlier runner names, stage-only caller syntax, trailing options, the five retired option keys and A4's fixed output, outcome and runtime fields are historical. A1 expansion, A2 writer settlement, A3 finite inputs, A4 bounded pumping, drainage and sink failure, A5 graph limits, A6 explicit reducer migration, A7 consumer validation, A8 migration coverage, A9 lifting and A10 conversion remain binding. Preserve v1 publication retry and accepted prefixes. Live functions generate host bindings internally. A quoted symbol alone supplies no binding. Use live values or explicit stage maps with live functions. The only active retired-key leak in §§1–10 is `:fns` at 252. Line 101 is marked prior. Line 330 describes v1 host resolution.

## Cross-reference

“The frontend manifest's `:yang.frontend/lowering-profile` pins the lowering profile. The selected local lowering function serves as the [Flow interpreter](./dao.stream.flow.v2.md#interpreter).” Retain the A9 quotation.

“Under A11 the adapter constructs a pipeline expression with `dao.stream.pipe/pipe`, placing any upstream stages before the initialized wgpu reducer. It passes declarations and that value to `dao.stream.pipe/evaluate`. Consumers inspect the named output and settlement disposition. A final writer receives a provisional copy. The merged adapter still uses the prior calling convention.” Use “a seal item with `:kind :seal` or a self-contained item with `:kind :complete`” at 320. See [current adapter](../../src/cljc/yang/postgraphics/wgpu.cljc#L276).

## §7 feasibility decision

**Pass for the finite linear design.** Keyed results are observations by independent readers. They add no stage ports. Embedded data and fresh logs are per-call construction over existing stream concepts. No new scheduler, graph assumption, global registry or concept-budget exception is needed.

A local JVM probe of [v1](../../src/cljc/dao/stream/flow.cljc#L621) used public live normalization, boot, settlement, stepping, boundary reads and close. With input 1, an intermediate declared egress also read by the next stage yielded 2 after increment and the final egress yielded 4 after doubling. Both reached end and close returned ok. Record admitted ingress separately. This needs no private runtime handle access. The same probe confirmed cycle rejection for reused ingress. Bare unqualified references fail [literal validation](../../src/cljc/dao/stream/literal.cljc#L102). Map caller names injectively to legal qualified IDs and reverse that mapping for results. Keep functions out of IR (flow.cljc 134–183, 401–448, 587–594).

**Stop and report for unrestricted declarations.** A handle alone cannot supply missing reader or writer surfaces, an attachment operation, producer settlement or proof of complete retention. A writer's acceptance need not imply local readability. A closed attachment proves only its own end. A prebuilt memory log has no attach operation. An arbitrary interior handle cannot be promised as the actual topology stream by substituting a copy. A live producer needs explicit settlement evidence and a compatible host binding. A creation spec alone cannot install a transport or backend. See [v1 boot bindings](./dao.stream.flow.md#boot-bindings-and-runtime-records), flow.cljc 535–580, 597–641, 933–955 and [DaoStream surfaces](./dao.stream.md#surfaces). Reject unsupported combinations explicitly pending a binding decision. Escalate any requirement for universal direct binding under §7. Do not edit v1.

The old shell rejects declared interiors (pipe.cljc 288–312) and retries flagged sink transport errors without checking clean failure (224–248). Neither behavior establishes A11 semantics. The latter must respect [Writing](./dao.stream.md#writing) and flow.cljc 747–756. No frozen v1 amendment is required by the corrections above. Verification was source review and focused JVM probes, without a four-runtime A11 implementation test.
