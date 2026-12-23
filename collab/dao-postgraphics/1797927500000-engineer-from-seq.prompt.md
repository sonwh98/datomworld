Created-GMT: 2026-12-23 03:10:00 GMT
Created-Local: 2026-12-23 10:10:00 +07
Coding-Agent: codex
Session-ID: pending

# Task: Implement A10 — from-seq: any seqable value becomes a settled dao.stream

Role: DaoStream Engineer

## Spec (binding)
docs/design/dao.stream.flow.v2.md amendment A10 (bottom of the file, on origin/master). Read it plus src/cljc/dao/stream.cljc, src/cljc/dao/stream/memory_log.cljc, and the A2 settlement protocol implementation in src/cljc/dao/stream/pipe.cljc (drain-input!/settlement signal — from-seq is the PUBLIC, reusable form of what pipe does internally for collection inputs).

## Contract
```clojure
(dao.stream/from-seq collable)          ;; -> settled stream handle (readable)
(dao.stream/from-seq collable :limit n) ;; optional bound
```
- Accepts anything answering `(seq x)` non-nil: vectors, lists, lazy seqs, maps (k/v entry pairs per `(seq map)` semantics), sets, Java Iterables. `nil` -> empty settled stream.
- Realizes lazily ON APPEND (no eager collection of the whole seq); the CALLER owns finiteness for infinite seqs; `:limit` refuses beyond the cap with a clear ex-info rather than hanging.
- The returned handle is a SETTLED stream: every value appended, then the settlement record applied (the A2 writer-settled protocol — reuse the exact mechanism, do not invent a new one).
- Refusals are explicit ex-info with a code; strings are refused (chars-convention is NOT defined yet — document that decision in the docstring); non-seqable values refused.
- Location: follow repo conventions — likely src/cljc/dao/stream/seq.cljc (new ns dao.stream.seq) so the CONTRACT ns (dao.stream.cljc) stays clean; state your choice.
- 4-runtime portability: no array-map; reader conditionals :cljd -> :jolt -> :cljs/:default if needed; pure inert data.

## Tests (new test file alongside)
Empty (nil and ()), vector, lazy seq, map (entry pairs), set (order disclosed), Iterable, :limit refusal, string refusal, non-seqable refusal, settle-visible (a reader on the handle sees all values then end), and one integration: pipe/evaluate consuming a from-seq handle as :input.

## Self-verification (exact outputs in report)
1. clojure -M:test -n dao.stream.seq-test (or your chosen ns)
2. clojure -M:test -n dao.stream.pipe-test  (14/193 must hold)
3. clojure -M:test -n dao.stream.flow-test  (27/211 must hold)
4. git status -s / git diff --stat

## Constraints
- New files only (dao.stream.seq.cljc + its test) PLUS the minimal pipe.cljc change to route collection inputs through from-seq (dedupe, keep behavior identical — 14/193 must stay green). Do NOT modify flow.cljc or memory_log.cljc.
- Do NOT commit or push — leave the worktree for orchestrator verification (worktree /Users/sto/workspace/datomworld-stream-pipe, branch feat/dao-stream-pipe).
