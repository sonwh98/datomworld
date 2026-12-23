Created-GMT: 2026-12-22 07:05:00 GMT
Created-Local: 2026-12-22 14:05:00 +07
Coding-Agent: qwen-cli
Session-ID: pending

# Task: Implement dao.stream.pipe — the v2 shell over dao.stream.flow (RATIFIED spec)

Role: DaoStream and Distributed Protocol Engineer (`docs/agents/roles/stream-engineer.md`)

## Spec (RATIFIED — binding)

docs/design/dao.stream.flow.v2.md on origin/master, INCLUDING the ratification amendments A1-A8
at the bottom (they supersede the drafted text where they replace it). The full Architect ruling
with source citations: collab/dao-postgraphics/1797917000000-architect-flow-v2-pipe-spec-ruling.qwen4-max.findings.md.
Read the spec, the ruling, docs/design/dao.stream.flow.md, src/cljc/dao/stream/flow.cljc
(normalize/validate-ir/boot!/step!/close! in full), src/cljc/dao/stream/memory_log.cljc, and
test/dao/stream/flow_test.cljc (the working boot/step/close patterns) BEFORE writing code.

## Deliverable

New namespace `dao.stream.pipe` (src/cljc/dao/stream/pipe.cljc):

```clojure
(pipe/run opts)
;; => {::flow/disposition :complete|:partial  ::flow/reason ... (on partial)
;;     :out [...]                             ; the single output stream's records
;;     ::flow/outcome ::flow/ok | ...         ; close! outcome
;;     :runtime ...}                          ; present for advanced callers
```

Implement EXACTLY the ratified amendments:
- **A1**: `run` expands a lone stage into `(-> ingress stage egress)`; creates ingress/egress/lifecycle
  memory logs itself (no `attach!` on memory-log — sink output is a POST-SETTLEMENT pipe-level copy).
- **A2**: input settlement is internalized: `run` stops appending and signals the settlement stream
  `{::flow/stream id :dao.stream/identity (...) ::flow/writer-settled? true}`; flow owner-closes.
- **A3**: input = collection shorthand (written-then-settled) or owned readable (must be finite/ended;
  refuse infinite at run).
- **A4**: collect-or-sink per call; sink delivery = post-settlement copy whose failure folds into the
  disposition; termination predicate = input settled AND outputs drained; budget exhaustion folds into
  :partial; the return map is pinned exactly as the ruling states.
- **A5**: single-pipe form only (fan-out/multi-pipeline is boot! territory — not yours).
- **A7**: pipe knows nothing about commitment gates (consumer pattern) and nothing about payloads.
- **A6/A8 context**: the upcoming wgpu consumer (NOT this round) adapts transform to the reducer
  contract and re-tags port pairs into single-stream tagged records — your tests must include that
  consumer SHAPE (see below) but you implement no wgpu code.
- Bounded internal pumping with resume from ::flow/pending on close!; close host-owned logs separately;
  verify close! ::flow/ok.
- Portability: 4 runtimes; no array-map; no collection metadata; pure inert data.

## Tests (test/dao/stream/pipe_test.cljc) — two consumer INSTANCES, one abstraction

1. RENDERER-SHAPED (the wgpu pattern): a unary stage `(state, item) -> {state, emit}` emitting
   single-stream TAGGED records [[:artifact ...] [:diagnostic ...]]; consumer gate in the TEST
   commits only on :complete + expected record multiset present; :partial commits nothing;
   trailing-item fault settles :partial :producer-fault.
2. COMPILER-SHAPED: forms -> check (throws on bad form) -> emit; happy :complete with both kinds
   collected; throwing stage :partial :producer-fault zero-commit; backpressure retry via a
   full-emitting sink with :dao.stream/retry? true — assert stable cursor, identical pending emit,
   one accepted item, exactly one record, reducer invocation count via a host binding (the ruling's
   and prior review's retry corrections apply verbatim).
3. Plus: collection-input shorthand; sink-output mode (+ sink-failure folding into :partial);
   infinite-readable refusal; three-stage pipe (adjacent-stage sharing); close! outcome ::flow/ok.

## Self-verification (exact commands + results in your report)
1. clojure -M:test -n dao.stream.pipe-test
2. clojure -M:test -n dao.stream.flow-test   (zero unintended impact)
3. CLJS/CLJD/Jolt lanes if configured in this checkout; report unavailable lanes individually.
4. git status -s / git diff --stat

## Constraints
- New files ONLY: src/cljc/dao/stream/pipe.cljc + test/dao/stream/pipe_test.cljc. flow.cljc and all
  else FROZEN. If v1's public primitives cannot express something the ratified spec needs, STOP and
  report (a v1-gap finding, never an edit).
- Do NOT commit or push — leave the worktree for orchestrator verification.
