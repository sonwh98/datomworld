# Task: Fix Slice 1 Architect Review Findings (P1 & P2)

- Timestamp: 1796381025762 (2026-12-04T10:43:45.762Z)
- Worktree: `/Users/sto/workspace/wt-daostar-m2-s1`
- Branch: `feat/dao-star-mode2-s1`
- Role: Implementer (`gpt-6.2-sol`)

## Context
`gpt-6.2-astra` reviewed Slice 1 (`task-1085`) and issued **CHANGES REQUIRED** with two findings:

1. **P1 — Retrying a fetch can repeatedly start behind answer retention**
   - Locations: `src/cljc/dao/star/content.cljc:242-311` (specifically `:273`), `src/cljc/dao/stream/remote.cljc:829`, `test/dao/star/content_test.cljc:61`.
   - Problem: `fetch-step` currently asks `(:answers state)` for `:dao.stream/newest` on every fresh attempt. The remote reflection caches that cursor by anchor (`remote.cljc:829`). Once the answer ring evicts that position, an attempt can issue its `get`, encounter `:dao.stream/gap`, and finish with `:retry`. Retrying with the same attached `(requests, answers, events)` handles repeats the gap and re-issues `get` every time. (The test helper attached fresh reflections for every fetch, masking this path.)
   - Fix: Inspect `src/cljc/dao/stream/remote.cljc:820-870` and `src/cljc/dao/jing/content/step.cljc` to handle cursor recovery properly: preserve the recovered cursor across retries OR establish/advance cleanly without re-hitting the evicted cached `:dao.stream/newest` cursor on subsequent retry attempts.
   - Test: Add a test in `test/dao/star/content_test.cljc` reusing a SINGLE attached handle pair across answer-ring wraparound and asserting retry succeeds without repeating gaps.

2. **P2 — A closed answer handle is reported as a retryable deadline**
   - Location: `src/cljc/dao/star/content.cljc:290-307`.
   - Problem: If cursor establishment (`mint`) returns `{:dao.stream/outcome :dao.stream/closed}` (a bare `:closed` with no `:dao.stream.remote/reason`), no `get` is issued, and `fetch-step` currently falls through and polls until `deadline`, reporting `{:retry :deadline}` and losing the terminal cause.
   - Fix: Return a terminal `{:lost :dao.stream/closed}` completion for a closed mint (alongside `:dao.stream/refused`), and retain pending state only for retryable mint outcomes (such as `:dao.stream/blocked`).
   - Test: Add a test in `test/dao/star/content_test.cljc` exercising a closed answer handle during cursor establishment (`mint` -> `:dao.stream/closed`) and asserting immediate terminal `{:lost :dao.stream/closed}` (before `deadline`, with no `get` sent).

## Constraints
- Work ONLY in `/Users/sto/workspace/wt-daostar-m2-s1`.
- Do NOT touch `src/cljc/yin/vm/ucf/rows/`, `docs/design/*.md`, or Slice 2 namespaces.

## Verification Required Before Stopping
Run all checks cleanly and report exact observed outputs:
1. JVM tests:
   `clojure -M:test -n dao.star.facts-test -n dao.star.content-test`
2. Node CLJS tests (with Java 25 and autorun disabled so Shadow does not hang on unrelated suites):
   `PATH="/opt/homebrew/opt/openjdk@25/bin:$PATH" JAVA_HOME="/opt/homebrew/opt/openjdk@25" npx shadow-cljs --config-merge '{:builds {:test {:autorun false}}}' compile test && node target/node-tests.js --test=dao.star.content-test`
3. Linter:
   `clj-kondo --lint src/cljc/dao/star/facts.cljc src/cljc/dao/star/content.cljc test/dao/star/facts_test.clj test/dao/star/content_test.cljc`
4. Whitespace & untouched-rows check:
   `git diff --check` and confirm `git status -s -- src/cljc/yin/vm/ucf/rows/` is empty.
