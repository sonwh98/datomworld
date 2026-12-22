Created-GMT: 2026-12-22 08:00:00 GMT
Created-Local: 2026-12-22 15:00:00 +07
Coding-Agent: codex
Session-ID: pending

# Task: Migrate yang.postgraphics.wgpu onto dao.stream.pipe (flow/evaluate) — the first production consumer

Role: DaoStream and Distributed Protocol Engineer

## Context
dao.stream.pipe is MERGED on master (pipe/evaluate, 14/193 green; flow regression 27/211).
The ratified spec: docs/design/dao.stream.flow.v2.md (A1-A9; note §6.1 worked example).
The migration removes yang.postgraphics.wgpu's makeshift :prepared/EOF gate (yang.stage) in
favor of pipe's standard settlement, per the ORIGINAL brief
(collab/dao-postgraphics/1797914376161-stream-engineer-wgpu-dao-stream-flow.prompt.md +
.spec-review.gpt-6.2-sol.findings.md + the A-amendments in flow.v2.md) — re-targeted per A6/A8.

## The migration shape (A6/A8, binding)
1. `yang.postgraphics.wgpu/transform` becomes the REDUCER-FORM stage (the A9 escape hatch —
   wgpu is stateful/sealed: it accumulates members and emits tagged records [[:artifact a]
   [:diagnostic d]] at :seal/:complete; control items are VISIBLE to it). Keep every existing
   validation rule and reason (:after-seal, :generation, :generation-size, :membership,
   :closure, :complete) with wgpu.cljc:225-270's validation ORDER preserved.
2. The consumer-side gate (test only): records are PROVISIONAL until pipe/evaluate's disposition
   is :complete AND the expected record multiset is present; :partial commits nothing.
   `:premature-end` is the CONSUMER VERDICT on a :complete disposition with no artifact record
   (clean empty stream = :complete per flow; the application verdict stays in the consumer).
   Document this in the runner contract + the §5.0 follow-up note (do NOT edit v11 this round —
   list it as the follow-up).
3. Single-stream tagged records (A7): no two-port IR in the pipe surface. The old
   artifact/diagnostic PORT PAIR is re-tagged into one stream; the runner exposes a
   split-at-consumer helper (filter by tag) if useful.
4. The runner: replace open-stage/advance with pipe/evaluate + a thin options wrapper
   (:input collection/readable, the pipe, collect). NO manual :status :end interception, no
   :outbox injection. Topology: A1 expansion via pipe (lone-stage lists are expanded by pipe
   itself — verified in the interleave fix).
5. Plain functions remain legal stages in any pipe through this runner (A9 default) — test one
   mixed plain+reducer pipe through the wgpu runner.

## Authorized file scope
- src/cljc/yang/postgraphics/wgpu.cljc
- test/yang/postgraphics/stage_test.cljc
OUT OF SCOPE: flow.cljc, pipe.cljc, yang.stage.cljc, catalog.cljc (uses project/address only —
verified), v11 docs (follow-up listed, not edited).

## Tests (stage_test.cljc — preserve/strengthen; do NOT weaken or drop fault scenarios)
1. lossless-output: [complete] and [member seal] under backpressure; pipe's retry semantics
   (stable cursor, identical pending, one accepted item, ≥2 refusals); exact output parity with
   an uninterrupted run; disposition :complete.
2. finite-tail: [member seal seal] and [member seal member] → :partial :producer-fault, zero
   commits; unsealed premature end → clean :complete with ZERO artifact records and the
   consumer verdict :premature-end; unsealed-open after :seal → artifact emitted at seal,
   settlement only after input close; all validation faults (:membership/:closure/:generation)
   → :partial, both record kinds absent, reasons tested against the REDUCER directly.
3. lossless-gap: :dao.stream/gap under :retention :complete → :partial (pipe/flow semantics).
4. dependency-closure-before-publication: :indices after :mesh; :complete.
5. A9: one mixed plain+reducer pipe through the wgpu runner.

## Self-verification (exact commands + outputs in the report)
1. clojure -M:test -n yang.postgraphics.stage-test
2. clojure -M:test -n dao.stream.pipe-test   (zero unintended impact)
3. clojure -M:test -n dao.stream.flow-test
4. CLJS/CLJD/Jolt lanes for stage-test if configured; report unavailable lanes individually.
5. git status -s / git diff --stat

## Constraints
- Two files only. Do NOT commit or push — leave the worktree for orchestrator verification
  (worktree /Users/sto/workspace/datomworld-stream-pipe, branch feat/dao-stream-pipe — the same
  branch that already carries merged pipe work; commit your changes as a NEW commit on it).
- Preserve unrelated working-tree state. A failed gate: report verbatim, do not weaken assertions.
