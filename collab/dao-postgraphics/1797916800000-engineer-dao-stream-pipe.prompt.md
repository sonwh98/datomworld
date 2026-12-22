Created-GMT: 2026-12-22 06:20:00 GMT
Created-Local: 2026-12-22 13:20:00 +07
Coding-Agent: qwen-cli
Session-ID: pending

# Task: Implement dao.stream.pipe — the unix-pipe ergonomics layer over dao.stream.flow

Role: DaoStream and Distributed Protocol Engineer (`docs/agents/roles/stream-engineer.md`)

## Purpose (owner directive, verbatim intent)

Unix pipes are the target ergonomics: `a | b | c`. dao.stream.flow has the pipe SYNTAX (the inert `(-> streams-and-callables ...)` topology) but lacks the SHELL — the component that creates the pipes, connects them, and blocks until completion. dao.stream.pipe IS that shell.

The law this layer must obey: flow stays payload-agnostic — pipe knows nothing about any payload (it never interprets domain values). Both compilation pipelines and rendering pipelines are instances of the same abstraction (pure functional transformation whose final state is interpreted as an algebraic effect at the boundary); pipe must serve both WITHOUT knowing either exists. Diagnostics are just a second output port. Domain verdicts (:premature-end etc.) stay in interpreters/consumers.

## Contract to implement (new namespace `dao.stream.pipe`, file `src/cljc/dao/stream/pipe.cljc`)

```clojure
(pipe/run input-writer-or-readable stage* output-sink-or-nil)
```

- Blocks until settlement (input writer closed + all outputs drained or faulted). Returns
  `{:disposition :complete | :partial :reason ... :outputs {:out-0 [...] :out-1 [...] ...} :runtime ...}`.
- Creates ALL wiring itself: intermediate memory logs, ingress boundary, egress logs, the lifecycle log,
  boundary-writers map, the full normalize/boot!/step!/close! protocol per the codex spec-review findings
  (collab/dao-postgraphics/1797914376161...spec-review.gpt-6.2-sol.findings.md — READ IT IN FULL; its
  topology, retry, and settlement corrections are binding for pipe's internals).
- Input: the caller passes something readable; pipe owns the writer and CLOSES IT = EOF (the
  `echo hi | wc` act). Accept the simplest input form that works (a collection to write-then-close,
  or a writer handle — state your choice).
- Output: if a sink (writer handle) is provided per port, emits stream there; otherwise collects in
  memory and returns in :outputs.
- Fault semantics = flow's own: a stage throwing settles downstream :partial :producer-fault
  (pipe adds nothing domain-specific).
- Bounds every internal loop; resumes from ::flow/pending on close!; returns ::flow/ok outcome or
  surfaces the fault.
- Payload-agnostic: NO domain keys, NO :on-end, NO interpreter-specific anything. Multi-input stages
  and feedback ports are OUT OF SCOPE for v1 (explicit boot! territory) — say so in the docstring.
- 4-runtime portability: no array-map (undefined in cljd.core); reader conditionals :cljd → :jolt →
  :cljs/:default order; no collection metadata anywhere (pure inert data).

## Required reading
1. docs/design/dao.stream.flow.md (whole)
2. src/cljc/dao/stream/flow.cljc (normalize, validate-ir, boot!, step!, close! — in full)
3. collab/dao-postgraphics/1797914376161-stream-engineer-wgpu-dao-stream-flow.spec-review.gpt-6.2-sol.findings.md
4. test/dao/stream/flow_test.cljc (the boot/step/close patterns that work)
5. docs/agents/roles/stream-engineer.md

## Tests (new file test/dao/stream/pipe_test.cljc) — TWO consumer instances, one abstraction

Design against BOTH shapes; the tests are the evidence pipe is payload-agnostic:

1. COMPILER-SHAPED: forms → check (validates, throws on bad form) → emit; diagnostics as the second
   output port. Cover: happy path (:complete, both ports collected), a throwing stage (:partial
   :producer-fault, downstream never commits, zero emit on the failed path), EOF-without-seal
   (whatever the interpreter defines as its verdict — pipe only reports flow disposition + collected
   outputs), backpressure retry via a host-bound full-emitting sink with :dao.stream/retry? true.
2. RENDERER-SHAPED (the wgpu usage pattern): a state accumulator stage that on a :seal item emits
   artifact+diagnostic and keeps consuming; trailing item after :seal faults (:partial
   :producer-fault); consumer-style commitment gate in the TEST (provisional → commit only on both
   outputs complete) proving the gate is a consumer-side pattern pipe supports without knowing it.

Also: input-as-collection shorthand, output-sink passthrough, close! outcome ::flow/ok, and one
multi-stage (3-stage) pipeline proving adjacent-stage sharing.

## Self-verification (report exact commands + results)
1. clojure -M:test -n dao.stream.pipe-test
2. clojure -M:test -n dao.stream.flow-test   (zero unintended impact)
3. CLJS/CLJD/Jolt lanes for pipe-test if configured in this checkout; report unavailable lanes individually.
4. git status -s / git diff --stat

## Constraints
- New files ONLY: src/cljc/dao/stream/pipe.cljc + test/dao/stream/pipe_test.cljc. Do NOT modify
  flow.cljc (v1 contract frozen for this round), yang.stage, or anything else.
- Do NOT commit or push — orchestrator verifies.
- If flow v1's public primitives cannot express something pipe needs, STOP and report it (that is a
  finding, not a license to edit flow).
