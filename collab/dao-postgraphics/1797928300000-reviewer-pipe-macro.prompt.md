Created-GMT: 2026-12-23 03:35:00 GMT
Coding-Agent: agy
Session-ID: pending (agy)

# Task: Cross-family review — flow/pipe macro implementation (codex author)

Role: Independent Reviewer (Gemini family; author is codex).

## Read-first
- The spec section: docs/design/dao.stream.flow.v2.md §6.2 (flow/pipe — the ergonomics macro, owner-approved) + §1 concept budget
- The delivery: origin/feat/pipe-macro head 527f005eb — git diff origin/master...origin/feat/pipe-macro (src/cljc/dao/stream/pipe.cljc + test/dao/stream/pipe_test.cljc)
- The engine it expands to: src/cljc/dao/stream/pipe.cljc pipe/evaluate (function form, merged)
- A9 + A1-A3 semantics: flow.v2.md amendments

## Checklist
1. MACRO CORRECTNESS: capture-at-expansion — stage positions evaluated at macroexpansion into fn values (inc -> var value, #(* 2 %) -> fn value), keywords pass through as stream refs; NO accidental evaluation of stage bodies at the call site; the emitted expansion calls pipe/evaluate with an inert list.
2. INPUT FORMS (A1-A3): input-data first position (collection written-then-settled; owned readable finite-or-refused) and keyword stream refs (declared-or-anonymous resolution rule) — both forms from §6.2 tested.
3. A9 WRAPPING: bare fn stages wrapped (nil drops, control items consumed outside), reducer maps pass through, mixed plain+reducer tested.
4. HYGIENE: no double-expansion hazards (macro hygiene: gensym/local capture), no metadata leakage into the inert list (flow's inert! rejects meta), Jolt/CLJS/CLJD macro-expansion claims verified or honestly documented as unverified, pipe/evaluate function behavior unchanged (its tests unmodified — diff check).
5. CONCEPT BUDGET (§1 law): the macro adds no new concept — sugar only; docstring/spec alignment.

## Deliver
Verdict READY or CHANGES-REQUIRED with severity-ranked findings to
collab/dao-postgraphics/1797928300000-reviewer-pipe-macro.gemini-4-neon-high.findings.md
in /Users/sto/workspace/datomworld. READ-ONLY otherwise.
