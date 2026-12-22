Created-GMT: 2026-12-22 11:00:00 GMT
Coding-Agent: agy
Session-ID: pending (agy)

# Task: Cross-family review — dao.stream.pipe implementation (qwen author; non-GLM reviewer required)

Role: Independent Reviewer (Gemini family).

## Read-first
- The RATIFIED spec: docs/design/dao.stream.flow.v2.md (incl. amendments A1-A8 at the bottom)
- The Architect ruling with source citations: collab/dao-postgraphics/1797917000000-architect-flow-v2-pipe-spec-ruling.qwen4-max.findings.md
- The implementation: origin/feat/dao-stream-pipe — src/cljc/dao/stream/pipe.cljc (292 lines) + test/dao/stream/pipe_test.cljc (322 lines); git diff origin/master...origin/feat/dao-stream-pipe
- The v1 engine: src/cljc/dao/stream/flow.cljc (normalize/boot!/step!/close!), src/cljc/dao/stream/memory_log.cljc
- Prior corrections that apply verbatim: collab/dao-postgraphics/1797914376161-stream-engineer-wgpu-dao-stream-flow.spec-review.gpt-6.2-sol.findings.md (terminal bare-full, retry?, validation reasons, topology)

## Review checklist
1. **Ratified-spec fidelity (A1-A8)**: input-settlement internalization (writer-settled signal, never close on the ingress writer — v1 forbids it); post-settlement sink copy with failure folding into disposition; termination predicate = input settled AND outputs drained; infinite-readable refusal; return map pinned exactly as A4 states.
2. **Semantics**: backpressure retry (:dao.stream/outcome :full :dao.stream/retry? true — bare full is TERMINAL); fault path settles :partial :producer-fault with zero commits by the consumer gate; bounded pumping with resume from ::flow/pending; close host-owned logs separately; close! ::flow/ok (resume on ::flow/pending).
3. **The interleave fix**: the orchestrator's verification fix replaced clojure.core/interleave (nil-on-empty-seq drops stages) with explicit position building — audit the replacement for the n-stage case (2+ stages, between-stage middles, trailing out) and any remaining seq-emptiness hazards elsewhere in the file.
4. **Payload agnosticism**: no domain keys, no :on-end, no commitment gate in core; the tests' consumer-side gate is the documented pattern (A7 single-stream two-kind).
5. **Portability**: array-map ban; reader-conditional order; pure inert data (no collection metadata anywhere, incl. :init).
6. **Test adequacy vs the ratified brief**: the two consumer instances (renderer + compiler shape), retry invocation counting, 3-stage sharing, sink-failure folding — anything missing or weakened?

## Deliver
Severity-ranked findings (P0/P1/P2/P3), verdict READY or CHANGES-REQUIRED, to
collab/dao-postgraphics/1797921000000-reviewer-dao-stream-pipe.gemini-4-neon-high.findings.md
in /Users/sto/workspace/datomworld. READ-ONLY otherwise.
