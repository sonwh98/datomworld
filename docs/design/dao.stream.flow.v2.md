# DaoStream Flow v2 — Declarative pipelines

A1–A8 ratified with amendments. A9–A11 are owner directives. A11 implementation pending. v1 remains frozen.

## 1. Purpose

Unix pipelines (`a | b | c`) are the ergonomics target. Call `flow/pipe` to construct a pipeline expression. The pipeline is the assembled topology. A stream carries records. Only `flow/evaluate` runs the pipeline.

**Concept budget (owner law).** v2 may introduce no new concepts. Everything an interpreter
is or does must reduce to concepts the caller already has: an interpreter is a curried
function (A9); `flow/pipe` evaluates its arguments once in order and captures the pipeline expression; `evaluate` is function application; settlement is `:complete`/`:partial` (exit
codes). The reducer contract is the declared escape hatch for stateful stages — the same
function with its state made explicit, not a new kind of thing. Any amendment that would add
a concept beyond this set must justify why an existing concept cannot express it. (Test: does
Rama-style ceremony creep in — module declarations, depot and topology types, var bindings,
partitioner ops? Reject.)

**Names and calls**

Both the pipe expression and the runtime live in `dao.stream.flow` — use `[dao.stream.flow :as flow]`. Throughout the examples spell v1 keys with `::engine/`, including disposition, reason, state, emit, outcome and pending. Keep their actual namespace `dao.stream.flow`.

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

`flow/pipe` evaluates argument expressions once in order and captures their values. It never invokes stages, realizes a captured sequence, creates streams or runs evaluation. No trailing options. Evaluation accepts `{:streams declarations}` and an expression. With embedded input, omission or `{}` means empty declarations. Start with a name or finite data or ended readable. Follow with one or more stages, optionally naming each output. Insert anonymous logs between adjacent stages. Only the lowered v1 list strictly alternates. A missing final name or direct final writer implies `:results`. Reject collisions, repeated logical streams and reserved v1 names. Resolve undeclared names to fresh memory logs per evaluation. An unbound named ingress starts empty and is settled explicitly. Return each named stream's observed vector, including empty vectors on partial, plus disposition and reason on partial. Omit anonymous logs. Named auto-created streams are referenced through this keyed map — the name is the reference. The returned value also carries `:runtime` (the live engine handle) for advanced callers who need a stream's running handle rather than its collected records.

Evaluation writes the finite input to `:numbers`, signals writer settlement, doubles each value and increments it into `:results`. The owner closes the created ingress after lifecycle publication.

## 2. The three layers

1. **Functions.** A stage supplies a live unary function or declared reducer.
2. **Linear surface.** Evaluation inserts a shared stream between adjacent stages.
3. **Graphs.** Fan-out, taps and feedback require explicit v1 graph wiring. Each multi-input invocation receives one event at a time. A join buffers and matches inputs explicitly in application state. v1 supplies no barrier scheduler.

## 3. Law 1 — the unary normal form

Each stage has one input stream and one output stream. A reducer may emit multiple records on that stream. Evaluation reports published records and settlement. Reducer state stays internal unless explicitly emitted. No end callback runs.

The consumer distinguishes tagged records such as `[:artifact a]` and `[:diagnostic d]` on the same stream. The v1 two-port IR remains available at the graph layer.

## 4. Law 2 — payload agnosticism (inherited, restated)

**Interpreter boundary**

An interpreter is a curried function. Applied to a value it answers a value. Evaluation lifts plain unary functions. Only a nil return drops an item. A9 reserves exactly the bare values `:seal` and `:complete` in this adapter. It consumes them without invoking the function or forwarding them. Explicit reducers receive every item. Maps such as `{:kind :seal}` are ordinary payloads even upstream of a reducer. Neither the engine nor the adapter inspects domain fields. A caller needing literal keyword transparency must use an explicit reducer. Absolute opacity at the plain adapter would require changing A9.

## 5. The consumer commitment gate (a pattern, not core)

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

The merged `dao.stream.pipe` implements the prior calling convention. The A11 migration is pending. v1 requires lifecycle publication for every run. Optional publication remains an unratified v1.1 proposal.

## 6. `flow/evaluate` and `flow/pipe` (A11 surface)

Use the wrapped declarations argument from §1. The named intermediate remains observable.

```clojure
(def p (flow/pipe :numbers (partial * 2) :doubled inc :results))
(flow/evaluate {:streams {:numbers [1 2 3]}} p)
;; => {::engine/disposition :complete :numbers [1 2 3]
;;     :doubled [2 4 6] :results [3 5 7]}
```

**Binding and settlement**

Resolve handles by declared role before seq conversion. In declarations use a tagged v1 stream literal for creation specs to distinguish them from ordinary map data. Use finite A10 data only at ingress. A leading map is data. Convert during evaluation. An ended, complete-history readable can supply a finite copy. Stop writing the fresh ingress and signal its canonical ID and writer identity on its settlement stream. Closing an A10 source does not settle the new ingress. Never close borrowed handles.

Use supported complete-retention creation specs with compatible boundary roles and explicitly available host capabilities. A named final writer requests post-settlement delivery of the collected vector. Preserve that vector under its name even if delivery fails. It records pipeline output, not a receipt. Treat sink records as provisional. Retry only a known-unaccepted retryable item within bounds. Never replay accepted or uncertain writes. Sink failure makes the result partial with reason `:sink-fault`.

Pump bounded turns until input settlement, terminal stages, lifecycle dispositions and output tail coverage. Idle alone proves nothing. Release forwarding readers and resume `close!` from the runtime returned on pending. Budget exhaustion forces partial with reason `:interrupted`. Preserve responsibility for unfinished teardown and its resources. Never report successful release while pending. Batch evaluation drives nonblocking operations synchronously and cannot wait for callbacks on its own event loop.

A direct final writer receives the same provisional delivery under the implicit name `:results`. A throwing stage yields `::engine/disposition :partial` and `::engine/reason :producer-fault`. Consumers retain the accepted prefix for inspection only.

### 6.1 Worked example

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

Apply the [consumer gate](#5-the-consumer-commitment-gate-a-pattern-not-core) to both evaluations. Given the expected `a` and `d`, `verdict` returns `:commit` for the first and `:rejected` for the second, despite identical output records.

The same linear surface accepts unary compiler functions (§4).

```clojure
(flow/evaluate {:streams {:source source-forms}}
               (flow/pipe :source yang.compiler/parse yang.compiler/lower yang.compiler/emit :out))
```

The arithmetic stages use the plain adapter (A9).

```clojure
(flow/evaluate {:streams {:numbers [1 2 3]}}
               (flow/pipe :numbers (partial * 2) inc :results))
;; => {::engine/disposition :complete :numbers [1 2 3] :results [3 5 7]}
```

In a mixed pipeline, `prepare-item` preserves generation and terminal maps for the initialized reducer `render`.

```clojure
(flow/evaluate {:streams {:numbers source-items}} (flow/pipe :numbers prepare-item render :results))
```

### 6.2 `flow/pipe` — the pipeline expression (A11 surface)

The macro captures values as specified in §1. Only evaluation resolves names and inserts anonymous logs between adjacent stages.

```clojure
;; Capture data now. Evaluation creates and settles ingress.
(flow/pipe [1 2 3] inc #(* 2 %) :results)

;; At evaluation, keywords resolve to declared streams or fresh memory logs.
(flow/pipe :numbers inc #(* 2 %) :results)
```

Clojure supplies no built-in infix pipeline semantics for the vertical bar. The portable constructor is `flow/pipe`.

## 7. What stays v1

Evaluation uses `normalize-live` for live callables, `normalize` for inert documents, and v1 `validate-ir`, `boot!`, `step!`, `close!`.

If a v2 need cannot be expressed
through v1's public primitives, implementation stops and reports — that is a v1 gap finding,
never a license to edit `flow.cljc` inside a consumer round.

### 7.1 Feasibility decision

**Pass for the finite linear design.** Keyed results are observations by independent readers. They add no stage ports. Embedded data and fresh logs are per-call construction over existing stream concepts. No new scheduler, graph assumption, global registry or concept-budget exception is needed.

A local JVM probe of [v1](../../src/cljc/dao/stream/flow.cljc#L621) used public live normalization, boot, settlement, stepping, boundary reads and close. With input 1, an intermediate declared egress also read by the next stage yielded 2 after increment and the final egress yielded 4 after doubling. Both reached end and close returned ok. Record admitted ingress separately. This needs no private runtime handle access. The same probe confirmed cycle rejection for reused ingress. Bare unqualified references fail [literal validation](../../src/cljc/dao/stream/literal.cljc#L102). Map caller names injectively to legal qualified IDs and reverse that mapping for results. Keep functions out of IR (flow.cljc 134–183, 401–448, 587–594).

**Stop and report for unrestricted declarations.** A handle alone cannot supply missing reader or writer surfaces, an attachment operation, producer settlement or proof of complete retention. A writer's acceptance need not imply local readability. A closed attachment proves only its own end. A prebuilt memory log has no attach operation. An arbitrary interior handle cannot be promised as the actual topology stream by substituting a copy. A live producer needs explicit settlement evidence and a compatible host binding. A creation spec alone cannot install a transport or backend. See [v1 boot bindings](./dao.stream.flow.md#boot-bindings-and-runtime-records), flow.cljc 535–580, 597–641, 933–955 and [DaoStream surfaces](./dao.stream.md#surfaces). Reject unsupported combinations explicitly pending a binding decision. Escalate any requirement for universal direct binding under §7. Do not edit v1.

The old shell rejects declared interiors (pipe.cljc 288–312) and retries flagged sink transport errors without checking clean failure (224–248). Neither behavior establishes A11 semantics. The latter must respect [Writing](./dao.stream.md#writing) and flow.cljc 747–756. No frozen v1 amendment is required by the corrections above. Verification was source review and focused JVM probes, without a four-runtime A11 implementation test.

## 8. Portability

Four runtimes (CLJ, CLJS, CLJD, Jolt). No `array-map` (undefined in `cljd.core`). Reader
conditionals in `:cljd` → `:jolt` → `:cljs`/`:default` order when required.
No new transport. No schema change to `:lifecycle` records.

Construct metadata-free lists programmatically. The collection metadata restriction applies to topology and IR, including init. Payloads remain opaque.

## 9. Non-goals

Incremental evaluation, durable replay and distribution are outside the batch contract. The linear surface excludes multiple inputs, multiple outputs, feedback and interpreter-specific hooks. v2 makes no performance claims.

## 10. Migration example (the wgpu re-target, for scale)

With the verified inputs from §6.1, use the initialized reducer.

```clojure
(def render (flow/stateful yang.postgraphics.wgpu/transform
                           {:generation g :pins pins :members [] :bytes-used 0}))
(def pipeline (flow/pipe :numbers render :results))
(flow/evaluate {:streams {:numbers [m1 m2 seal]}} pipeline)
;; => {::engine/disposition :complete :numbers [m1 m2 seal]
;;     :results [[:artifact a] [:diagnostic d]]}
```

### 10.1 Migration completeness

Adapt transform to the initialized control reducer. Convert legacy port pairs to tagged records on one stream. Emit both records at seal or self-contained complete. Keep reading to detect trailing input. Apply the exact consumer gate and update Postgraphics v11 §5.0.

## Precedence

The following ruling cites line numbers in the reviewed A11 draft, before these corrections.

A11 controls invocation, binding and results. Earlier runner names, stage-only caller syntax, trailing options, the five retired option keys and A4's fixed output, outcome and runtime fields are historical. A1 expansion, A2 writer settlement, A3 finite inputs, A4 bounded pumping, drainage and sink failure, A5 graph limits, A6 explicit reducer migration, A7 consumer validation, A8 migration coverage, A9 lifting and A10 conversion remain binding. Preserve v1 publication retry and accepted prefixes. Live functions generate host bindings internally. A quoted symbol alone supplies no binding. Use live values or explicit stage maps with live functions. The only active retired-key leak in §§1–10 is `:fns` at 252. Line 101 is marked prior. Line 330 describes v1 host resolution.

---

## Ratification (Architect ruling 1797917000000 — RATIFIED-WITH-AMENDMENTS; verified against flow.cljc + memory_log.cljc source, not docs)

For the A1–A8 batch design, the v2 layer is feasible purely over v1’s public primitives. v1 remains frozen. The historical amendments below use the original runner names and namespace alias. See [Precedence](#precedence) for their binding scope.

The following amendments (A1-A8) are folded with their exact ruling text; read the full
ruling at collab/dao-postgraphics/1797917000000-architect-flow-v2-pipe-spec-ruling.qwen4-max.findings.md
for the load-bearing source citations.

- **A1 — pipe surface + auto-wiring (historical, pre-A11 wording; the binding rule stands)**: a stage-only expression is expanded by `evaluate` into `(-> ingress stage egress)` before lowering; ingress/egress/lifecycle memory logs are created by `evaluate` itself (memory-log has no `attach!` — sink output is a post-settlement pipe-level copy).
- **A2 — input-writer ownership (replaces §6 "Input")**: the ingress writer has no `close!` in v1 (flow.cljc:474-491); "close IS EOF" is `run`'s internalized settlement: stop appending, signal the settlement stream `{::flow/stream id :dao.stream/identity (...) ::flow/writer-settled? true}`; flow owner-closes the created log.
- **A3 — input forms**: collection shorthand (written-then-settled) and owned readable (must be finite/ended — `:end` only when closed, memory_log.cljc:146-147); an infinite readable is refused at run.
- **A4 — output modes + disposition folding (replaces §6 "Blocking"/"Output")**: collect-or-sink per call; sink delivery is a post-settlement pipe-level copy whose failure folds into the disposition; termination predicate = input settled AND outputs drained; budget exhaustion folds into `:partial` so the consumer gate stays sound; return map pinned: superseded by A11 keyed returns (Precedence). A11 supersedes collect-or-sink exclusivity and the fixed return map; writer delivery preserves the named vector (§6).
- **A5 — layer claims corrected (§2/§3)**: v1 has no barrier-join scheduler (multi-input fires per item); fan-out is a v1 multi-pipeline `boot!` capability, not expressible through `run`'s single-pipe form.
- **A6 — defstage CUT from this spec (replaces §10)**: cannot remove host `:fns` portably (boot! resolves solely through `:fns`; no namespace loading per v1:367-372); the example must use explicit stage maps; §10.1 migration-completeness clause added (adapters re-tag port pairs into one-stream tagged records; `transform` adapts to the reducer contract; `:seal` emits at seal — no end callback; `:premature-end` is the consumer verdict on `:complete` + absent artifact; the gate is single-stream two-kind, superseding the two-stream gate).
- **A7 — commitment-gate precision (replaces §5)**: single-stream two-kind provisional records; commit requires disposition `:complete` AND the expected record multiset present; `:partial` commits nothing; the two-stream gate from the prior review is superseded.
- **A8 — migration completeness (§10.1)**: the wgpu adapter round must enumerate: transform→reducer adaptation, port-pair→tagged-record re-tagging, the seal-emission form, the consumer gate rewrite, and the §5.0 doc follow-up.

### A9 — plain unary functions are interpreters by default (owner directive 2026-12-22)

#### Interpreter

An interpreter is a curried function. Applied to a value it answers a value. A partially applied function awaiting one argument qualifies. The [interpreter boundary](#4-law-2--payload-agnosticism-inherited-restated) in §4 defines the plain adapter’s nil and reserved-value rules.

Use `(flow/stateful reducer init)` for stateful or aggregating stages. Evaluation passes each item to the explicit reducer with its state. The reducer returns `::engine/state` and may supply `::engine/emit`. Only emitted records are published. Evaluation manages cursors, pumping, backpressure and settlement.

Settled outputs are interpreted as algebraic effects only at the boundary (never inside `flow/pipe` or `flow/evaluate`). Instances: `inc` is an interpreter; a partially-applied parser awaiting its input is one; the Jolt runtime is one (`program → state → input → next state + boundary effects`) — the runtime executes interpreters; it is not a different concept.

### A10 — finite seqable data converts to a settled dao.stream (owner directive 2026-12-22)

Finite seqables include empty collections and nil. Strings are refused. The caller guarantees finiteness unless a limit is supplied.

The dao.stream constructor `from-seq` appends values in sequence order (map entries for maps), refuses non-seqables other than nil and rejects input exceeding a supplied `:limit`. It signals writer settlement after the last append, including for empty input. Evaluation converts embedded data and ingress data in `{:streams declarations}` under §6. Copying an ended readable requires separate settlement of the fresh ingress.

### A11 — the declarative surface: declarations + pipe expression (owner directive 2026-12-23)

A11 supersedes the prior caller options `:input`, `:pipe`, `:fns`, `:collect` and `:sink`. See [Precedence](#precedence).

```clojure
(def p (flow/pipe :numbers (partial * 2) :doubled inc :results))
(flow/evaluate {:streams {:numbers [1 2 3]}} p)
;; => {::engine/disposition :complete :numbers [1 2 3]
;;     :doubled [2 4 6] :results [3 5 7]}
```

Construction captures the pipeline expression (§1, §6.2). Evaluation binds the wrapped declarations, observes every named stream and returns the keyed vectors with settlement (§6). The binding limits in §7.1 apply.
