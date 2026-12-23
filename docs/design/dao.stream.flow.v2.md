# DaoStream Flow v2 — The Pipe Spec

Status: DRAFT for Architect ratification. Author: orchestrator seat, recording an owner-driven
design session (2026-12-22). Supersedes nothing in v1 (`dao.stream.flow.md`, `flow.cljc` v1
contract frozen); v2 is a layer and a set of laws over v1. Implementation follows ratification.

## 1. Purpose

Unix pipes are the ergonomics target: `a | b | c`. v1 has the pipe *syntax* (the inert
`(-> streams-and-callables ...)` topology) but lacks the *shell* — the component that creates
the pipes, connects them, and blocks until completion. v2 specifies that shell as **`flow/evaluate`**
and codifies the laws that keep it simple.

**The DSL is two forms: `flow/pipe` — the expression; `flow/evaluate` — the runtime.**
Written literally, a `->` form would *evaluate* before any runner saw it (`inc` would be
applied to a stream keyword; `#(* 2 %)` reader-expands to an `fn*` form), so the wiring is
written as a **`flow/pipe` expression**: stream names and interpreter function values in
threading order, captured as an inert VALUE — never self-executing. `flow/evaluate` binds
the declared streams to that expression and runs it on the v1 engine. The pipe reads like
`|` runs in a shell; the inert `(-> ...)` list remains its compiled form, not the
user-facing syntax.

**Concept budget (owner law).** v2 may introduce no new concepts. Everything an interpreter
is or does must reduce to concepts the caller already has: an interpreter is a curried
function (A9); the pipe is `flow/pipe` (reads like a shell pipeline, expands to `->`
threading); `evaluate` is function application; settlement is `:complete`/`:partial` (exit
codes). The reducer contract is the declared escape hatch for stateful stages — the same
function with its state made explicit, not a new kind of thing. Any amendment that would add
a concept beyond this set must justify why an existing concept cannot express it. (Test: does
Rama-style ceremony creep in — module declarations, depot and topology types, var bindings,
partitioner ops? Reject.)

The whole DSL in one expression plus one runtime call — this is a complete program:

```clojure
(flow/evaluate {:streams {:numbers [1 2 3]}}
               (flow/pipe :numbers (partial * 2) inc :results))
;; => {::flow/disposition :complete
;;     :numbers [1 2 3] :results [3 5 7]}
```

`[1 2 3]` — a seqable under the `:streams` key (A10 auto-converts it to a settled
memory-log) — threads through `(partial * 2)` then `inc` into `:results`, exactly as
`echo 1 2 3 | times2 | inc > results` would in a shell: `evaluate` binds the declared
streams, pumps to settlement, and returns a map keyed by every named stream with its
disposition. Any unary function is a stage (A9); stateful stages take the reducer form
(§6.1). That is the entire DSL — everything else in this spec is laws about what `evaluate`
does inside. A `flow/pipe` used alone is a VALUE — the expression — held for later
evaluation; it never runs by itself.

Terminology: **pipe** is the verb (`flow/pipe` — the call); **pipeline** is the noun (the
assembled topology — the expanded `(-> ...)` list, its runtime, its durable form), as in "the
yin-yang compilation pipeline".

## 2. The three layers

Each layer exists only where the previous one's simplicity runs out.

1. **Functions.** A stage applies an [interpreter](#interpreter) to each value.
   Flow lifts a plain function into a reducer unless the stage declares its own.
   Stages are applied by bare qualified symbol — function application, no declarations.
2. **Pipes.** The `(-> in stage stage out)` topology over named streams. Adjacent stages share
   the intervening stream; the same name read by multiple stages gives each an independent
   cursor (fan-out). This is the DSL; it composes like `->` because it *is* threading.
3. **Graphs.** Explicit ports at `boot!` for the non-pipe cases (joins, taps, feedback).
   Deliberately NOT expressible in the pipe surface. Rare by design.

## 3. Law 1 — the unary normal form

**A stage is one stream in, one stream out.** This is not a restriction; it is the normal
form, by currying: any n-ary computation decomposes into a pipeline of unary functions.

Consequences, binding:

- A "two-input stage" is a partially-applied function awaiting its other argument on another
  stream. When it fires on completion of its arguments, that is a **join** — a scheduling
  decision, not a transformation. Joins live at the graph layer, where the waiting is written
  down. They are forbidden in the pipe surface.
- A "two-output stage" is one function whose result is a structure: tagged records on the ONE
  output stream (e.g. `[:artifact …]` / `[:diagnostic …]`). The **split happens where the
  difference is consumed** — by the consumer's commitment gate, or by an explicit tap at the
  graph layer. The pipe never splits.
- Diagnostics are a consumer contract, not a port. The v1 two-port IR remains available at the
  graph layer; the pipe surface exposes one stream.

## 4. Law 2 — payload agnosticism (inherited, restated)

`run` and pipe know nothing about any payload. No domain keys, no `:on-end` or interpreter-
specific hooks (v1's hard invariant, restated), no split of "artifact" from "diagnostic" in
core. Domain verdicts (e.g. wgpu's `:premature-end`, a compiler's error caps) live in
interpreters and consumers. Boundary effects happen only at the boundary: the final state a
pipe produces is interpreted as an algebraic effect by the consumer that commits it.

## 5. The consumer commitment gate (a pattern, not core)

Consumers treat emitted records as **provisional** until settlement: commit only when the run's
disposition is `:complete` (all expected records received, both/all expected record kinds
settled). A `:partial` disposition (fault, `:producer-fault`) commits nothing. Flow discards
exception data; interpreters test their own reasons against the reducer. This pattern is
documented here and in tests; it is implemented by consumers, never by pipe.

Implementation-status note (2026-12-23): the PRIOR surface (`:input`/`:pipe`/`:fns` option
keys) is implemented and merged (dao.stream.pipe, tests 14/193 green; flow regression 27/211).
A11 (below) re-specifies the caller surface — declarations map + pipe expression, keyed
returns; the implementation rework to that surface is pending. The filed v1.1 seam stands:
settlement *publication* could become optional (trivial topologies where the caller observes
the end directly skip the lifecycle plumbing) — semantics unchanged either way.

## 6. `flow/evaluate` — the runtime; `flow/pipe` — the expression (A11 surface)

Two forms, two roles:

- **`flow/pipe`** is the EXPRESSION: stream names and interpreters in threading order. It
  constructs a pipe VALUE and never self-executes (standalone construction is legal at any
  time; it is evaluated only by `evaluate`).
- **`flow/evaluate`** is the RUNTIME: its first parameter is the streams map (the
  DECLARATIONS — what each named stream is), its second parameter is the pipe expression.
  It binds declarations to names, blocks to settlement, and returns a map KEYED BY EVERY
  NAMED STREAM in the expression — intermediate values stay debuggable — plus
  `::flow/disposition` (and `::flow/reason` on partial).

```clojure
(flow/evaluate {:streams {:numbers (from-seq [m1 seal])     ; seqable -> A10 settled stream
                          :results (memory-log)}            ; or a creation spec / handle
                }
               (flow/pipe :numbers yang.postgraphics.wgpu/transform #(* 2 %) :results))
;; => {:numbers [...] :results [[:artifact a] [:diagnostic d]]
;;     ::flow/disposition :complete}
```

- **Declarations**: each name maps to a creation spec (transport, durability, boundary), a
  pre-built handle, or a plain seqable value (auto-converted per A10). Names referenced by
  the pipe but absent from the map auto-create anonymous memory-logs. An empty/omitted map
  is legal when the pipe embeds its own data.
- **Input/settlement**: data-first embedding (a collection leading the pipe positions)
  writes the auto-ingress and settles it — the `echo hi | wc` act, A2/A3 rules unchanged.
  Pre-built stream values settle on the producer's signal.
- **Blocking**: `evaluate` pumps to settlement with bounded internal loops, resuming from
  `::flow/pending`. A single turn never proves settlement; the bounds are `evaluate`'s
  problem, not the caller's.
- **Output**: keyed by every named stream, as above. Sink delivery (a caller writer in
  place of collection) remains available and its failure folds into the disposition.
- **Faults propagate like SIGPIPE**: a throwing stage settles `:partial` with
  `::flow/reason :producer-fault`; downstream never commits; `evaluate` returns the
  disposition and the collected prefix.
- **Incremental mode** is out of scope for `evaluate`: callers who need live stepping use
  `boot!`/`step!` directly (the daemon form). `evaluate` is the batch form.

### 6.1 Worked example

A stage: a unary reducer (the escape-hatch form — this one accumulates members and emits at
`:seal`, which a plain function cannot express):

```clojure
;; yang/postgraphics/wgpu.cljc — pure, portable, stream-agnostic
(defn transform
  "state + item -> {state, emit}. Plain data in, plain data out."
  [{:keys [generation members sealed?] :as state} item]
  (cond
    (and sealed? (not= :complete (:kind item)))
    (throw (ex-info "item after seal" {:reason :after-seal}))

    (= :seal (:kind item))
    (let [artifact (compile-set generation (reverse members))]
      {::flow/state (assoc state :sealed? true :members [])
       ::flow/emit  [[:artifact artifact]
                     [:diagnostic {:generation generation}]]})

    (= :complete (:kind item))
    (let [artifact (compile-set generation (reverse members))]
      {::flow/state (assoc state :sealed? true)
       ::flow/emit  [[:artifact artifact]]})

    :else
    {::flow/state (-> state
                      (update :members conj item)
                      (update :bytes-used + (byte-size item)))}))
```

The pipe expression, and the runtime that evaluates it against the declared streams:

```clojure
(def p (flow/pipe :numbers yang.postgraphics.wgpu/transform))

(flow/evaluate {:streams {:numbers [:member m1 :member m2 {:kind :seal :count 2}]}}
               p)
;; =>
{::flow/disposition :complete
 :numbers           [:member m1 :member m2 {:kind :seal :count 2}]
 :results           [[:artifact #dao.postgraphics/artifact {...}]
                     [:diagnostic {:generation "g-42"}]]}
```

A fault propagates like SIGPIPE — a trailing item after `:seal` settles `:partial` and the
collected prefix is all the consumer sees:

```clojure
(flow/evaluate {:streams {:numbers [:member m1 :member m2 {:kind :seal :count 2} :member m3]}}
               (flow/pipe :numbers yang.postgraphics.wgpu/transform))
;; =>
{::flow/disposition :partial
 ::flow/reason      :producer-fault
 :results           []}
```

The consumer's commitment gate — the boundary effect, in the consumer (never in pipe), per §5:

```clojure
(defn present! [{::flow/keys [disposition] :keys [results]} surface]
  (when (= :complete disposition)                      ; provisional until settled
    (let [artifacts (filter #(= :artifact (first %)) results)  ; split where consumed
          diags     (filter #(= :diagnostic (first %)) results)]
      (doseq [[_ artifact] artifacts]
        (gpu/present surface artifact))                ; <- the algebraic effect
      (doseq [[_ d] diags]
        (log/diagnostic! d)))))
```

The same pipe shape, a different domain — pipe cannot tell them apart (§4):

```clojure
(flow/evaluate {:streams {:source source-forms}}
               (flow/pipe :source yang.compiler/parse yang.compiler/lower yang.compiler/emit :out))
```

The plain-function default (A9): bare functions are interpreters — `nil` drops, control
items (`:seal`/`:complete`) are consumed by flow itself and never reach them:

```clojure
(flow/evaluate {:streams {:numbers [1 2 3]}}
               (flow/pipe :numbers (partial * 2) inc :results))
;; => {::flow/disposition :complete :numbers [1 2 3] :results [3 5 7]}
```

A plain-function stage that returns nil for a value DROPS that value (the filter form).
Control items (`:seal`/`:complete`) reach only reducer-form stage maps — flow consumes them
itself and never delivers them to plain-function positions.

Mixed pipes — plain functions and reducer stages compose:

```clojure
(flow/evaluate {:streams {:numbers source-items}}
               (flow/pipe :numbers (partial map?->member) yang.postgraphics.wgpu/transform :results))
```

### 6.2 `flow/pipe` — the pipe expression (macro; A11 surface)

`evaluate` is a function, so a literal `(-> :numbers inc #(* 2 %) :results)` argument would
evaluate before the call (and quoted `#(...)` reader-expands to an `fn*` form, not a value).
`flow/pipe` is the thin **macro** that captures each argument once at call time. Keywords are stream
references. Functions such as `inc` and `#(* 2 %)`, qualified symbol values, and
`(flow/stateful reducer init)` positions reach `evaluate` through the same inert list as
programmatically supplied stages. A trailing `:options opts` supplies `:streams` and `:fns`.
One line, exactly like a shell pipeline:

```clojure
;; input data in the first position — pipe creates the ingress, writes, settles:
(flow/pipe [1 2 3] inc #(* 2 %) :results)

;; named streams — a keyword resolves to a DECLARED stream when one exists in a supplied
;; streams map; undeclared names auto-create anonymous memory-logs:
(flow/pipe :numbers inc #(* 2 %) :results)
```

**Resolution rule (binding).** A keyword position resolves to a declared stream if the call
supplies a streams map naming it; otherwise it auto-creates an anonymous memory-log. The FIRST
position may instead be input *data* (a collection or owned readable) — `pipe` writes it into
its ingress and settles it (the `echo hi |` act, A2/A3 rules apply unchanged). The LAST
position is the output: a declared stream name, a sink, or (absent both) collection returned
with the disposition.

**`|` is unreachable in Clojure** — the reader treats `|` as a symbol-quote delimiter
(`(a | b | c)` misparses; no user reader macros exist). The Jolt reader (yang-clojure) may
define `|` natively for `.jolt` pipeline sources as a runtime-specific affordance; the portable
surface is `flow/pipe`.

`pipe` is sugar over `evaluate` — same engine, same settlement, same laws (§3–§5). It adds
no concepts (§1 budget): positions are still just functions and stream names.


## 7. What stays v1

`normalize`, `validate-ir`, `boot!`, `step!`, `close!` are the engine; `pipe`/`run` compose
them. The two-port IR, feedback refs, durable extensions, and every capability the pipe
surface deliberately omits remain v1 graph-layer features. If a v2 need cannot be expressed
through v1's public primitives, implementation stops and reports — that is a v1 gap finding,
never a license to edit `flow.cljc` inside a consumer round.

## 8. Portability

Four runtimes (CLJ, CLJS, CLJD, Jolt). No `array-map` (undefined in `cljd.core`). Reader
conditionals in `:cljd` → `:jolt` → `:cljs`/`:default` order when required. No collection
metadata anywhere (pure inert data; the v1 Jolt EDN-list quirk keeps pipelines programmatic).
No new transport. No schema change to `:lifecycle` records.

## 9. Non-goals

Multi-input/multi-output in the pipe surface; feedback loops in the pipe surface; incremental
or interactive `run`; durability or distribution (see `dao.stream.flow.durable.md`); any
interpreter-specific hook; performance claims (v2 is ergonomics over v1's engine, measured
separately if ever needed).

## 10. Migration example (the wgpu re-target, for scale)

```clojure
;; stage options live at the stage (the reducer escape-hatch map; §6.1):
(flow/evaluate {:streams {:numbers source-items}}
               (flow/pipe :numbers yang.postgraphics.wgpu/transform :results))
;; consumer: split tagged records, gate on :complete, then commit (the boundary effect:
;; present to a surface / write a compilation database).
```

`defstage` (stage options declared at the stage, pipelines use bare names) is a candidate
 convenience in the same spirit as bare symbols; it composes and keeps the pipeline inert.
Its inclusion is optional and ratifiable separately from `evaluate`.

---

## Ratification (Architect ruling 1797917000000 — RATIFIED-WITH-AMENDMENTS; verified against flow.cljc + memory_log.cljc source, not docs)

Verdict: the v2 layer is feasible purely over v1's public primitives; no wall; v1 frozen. (Post-ratification rename: the runner is flow/evaluate — amendment texts below referred to it as flow/run.)
The following amendments (A1-A8) are folded with their exact ruling text; read the full
ruling at collab/dao-postgraphics/1797917000000-architect-flow-v2-pipe-spec-ruling.qwen4-max.findings.md
for the load-bearing source citations.

- **A1 — pipe surface + auto-wiring (replaces §6 "Pipe")**: a stage-only `(-> stage)` list is NOT a valid v1 pipeline (lowering requires even count ≥4); `run` expands a lone stage into `(-> ingress stage egress)` and creates ingress/egress/lifecycle memory logs itself (memory-log has no `attach!` — sink output is a post-settlement pipe-level copy).
- **A2 — input-writer ownership (replaces §6 "Input")**: the ingress writer has no `close!` in v1 (flow.cljc:474-491); "close IS EOF" is `run`'s internalized settlement: stop appending, signal the settlement stream `{::flow/stream id :dao.stream/identity (...) ::flow/writer-settled? true}`; flow owner-closes the created log.
- **A3 — input forms**: collection shorthand (written-then-settled) and owned readable (must be finite/ended — `:end` only when closed, memory_log.cljc:146-147); an infinite readable is refused at run.
- **A4 — output modes + disposition folding (replaces §6 "Blocking"/"Output")**: collect-or-sink per call; sink delivery is a post-settlement pipe-level copy whose failure folds into the disposition; termination predicate = input settled AND outputs drained; budget exhaustion folds into `:partial` so the consumer gate stays sound; return map pinned: {::flow/disposition, ::flow/reason, :out, ::flow/outcome, :runtime}.
- **A5 — layer claims corrected (§2/§3)**: v1 has no barrier-join scheduler (multi-input fires per item); fan-out is a v1 multi-pipeline `boot!` capability, not expressible through `run`'s single-pipe form.
- **A6 — defstage CUT from this spec (replaces §10)**: cannot remove host `:fns` portably (boot! resolves solely through `:fns`; no namespace loading per v1:367-372); the example must use explicit stage maps; §10.1 migration-completeness clause added (adapters re-tag port pairs into one-stream tagged records; `transform` adapts to the reducer contract; `:seal` emits at seal — no end callback; `:premature-end` is the consumer verdict on `:complete` + absent artifact; the gate is single-stream two-kind, superseding the two-stream gate).
- **A7 — commitment-gate precision (replaces §5)**: single-stream two-kind provisional records; commit requires disposition `:complete` AND the expected record multiset present; `:partial` commits nothing; the two-stream gate from the prior review is superseded.
- **A8 — migration completeness (§10.1)**: the wgpu adapter round must enumerate: transform→reducer adaptation, port-pair→tagged-record re-tagging, the seal-emission form, the consumer gate rewrite, and the §5.0 doc follow-up.

### A9 — plain unary functions are interpreters by default (owner directive 2026-12-22)

#### Interpreter

**An interpreter is a curried function.** Applied to a value it answers a value. A
partially-applied n-ary function is an interpreter for its remaining argument. Placed in a
pipe, an interpreter interprets a dao.stream: flow delivers each value of the stream to it
and publishes the state the pipe reaches at settlement. That final state is interpreted as
an algebraic effect only at the boundary (never inside flow or pipe). Returning nil drops
the value (filter form). Stateful or aggregating interpreters take the declared reducer
form `(state, item) → {state, emit}` as the escape hatch (A9); control items (:seal,
:complete) are visible only to reducer-form interpreters.
Instances: `inc` is an interpreter; a partially-applied parser awaiting its input is one;
the Jolt runtime is one (program → state → input → next state + boundary effects) — the
runtime executes interpreters; it is not a different concept.

`pipe` wraps bare functions automatically and faults on throws. The v1 forms
(`fn-with-:reducer-map` or reducer stage maps) pass through unwrapped. Declare a reducer
for stages such as wgpu or a compiler with an error cap. Flow owns cursors,
pumping, backpressure and settlement.

### A10 — any seqable value converts to a settled dao.stream (owner directive 2026-12-22)

A constructor (`from-seq`) takes any Clojure seq-able value — vectors, lists, lazy seqs,
maps (as k/v entry pairs), sets, Java Iterables, anything answering `(seq x)` non-nil — and
answers a dao.stream containing exactly those values, **already settled** (finite by
definition: a seq that fully realizes has an end, so the settlement record follows the last
append immediately — the A2 protocol applied by the constructor itself). `nil` yields an
empty settled stream. Inapplicable values (non-seqable: numbers, strings-as-scalars unless a
chars convention is chosen and documented, records without seq semantics) are refused or
conventioned explicitly in the docstring, never guessed. Infinite/lazy-unbounded seqs: the
constructor realizes on append, so the CALLER owns finiteness; an optional `:limit` bound
refuses beyond the cap rather than hanging. `flow/evaluate` {:streams {...}} seqable values and data-first
`flow/pipe` positions use this constructor for data-form inputs (§6/A11); it lives at the
dao.stream layer, not flow's —
data-becomes-stream is a stream fact, not a flow fact.

### A11 — the declarative surface: declarations + pipe expression (owner directive 2026-12-23)

The v2 surface is TWO forms, replacing the earlier `:input`/`:pipe`/`:fns` option-key surface
(which the merged `dao.stream.pipe` currently implements — rework required to land this):

```clojure
(def p (flow/pipe :numbers yang.postgraphics.wgpu/transform #(* 2 %) :results))
;; p is a VALUE — the pipe expression. Nothing runs. Never self-executes.

(flow/evaluate {:streams {:numbers (from-seq [m1 seal])
                          :results (memory-log)}}
               p)
;; binds the declarations to the expression, blocks to settlement, and returns
;; KEYED BY EVERY NAMED STREAM in the expression plus the disposition:
;; => {:numbers [...] :results [[:artifact a] [:diagnostic d]]
;;     ::flow/disposition :complete}
```

- **`flow/pipe`** is the EXPRESSION. Positions alternate stream names (keywords) and
  interpreters (any unary function value — `inc`, `#(* 2 %)`, a partial application; nil
  drops; control items reach only reducer-form stage maps). It constructs the expression
  value and never evaluates itself. Standalone construction is legal at any time; a data
  collection may lead the positions, embedding the values as an auto-ingress (A10).
- **`flow/evaluate`** is the RUNTIME. Its first parameter is the streams map — the
  DECLARATIONS: each name maps to a creation spec (transport, durability, boundary), a
  pre-built handle, or a plain seqable value (converted per A10). Names referenced by the
  pipe resolve against this map; undeclared names auto-create anonymous memory-logs. Missing
  map (or empty) is legal when the pipe embeds its own data. `evaluate` blocks to settlement
  and answers a map keyed by EVERY NAMED STREAM in the expression — intermediate values stay
  debuggable (owner rationale) — plus `::flow/disposition` and `::flow/reason` on partial.
- Engine semantics of A1–A10 (settlement internalization, bounded pumping, backpressure
  retry, fault propagation, unary normal form, payload agnosticism, concept budget) remain
  binding unchanged; this amendment re-specifies only the CALLER SURFACE. The prior
  `:input`/`:pipe`/`:fns`/`:collect`/`:sink` option keys are RETIRED from the surface and
  become internal construction details of `evaluate`'s implementation.
