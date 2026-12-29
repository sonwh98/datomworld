# R9 Review Prompt: `yang-html-1` — Verify Constructorless Private-Protocol `reify` Token

The engineer has completed the R9 fix for the single remaining R8 item.
Read:
1. `collab/dao-star/1798581330000-engineer-yang-html-1-r9.gemini-4-neon-high.findings.md`
2. Updated `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`

Independent JVM verification by orchestrator already passed:
`clojure -M:test -n yang.html-test` → 12 tests, 452 assertions, 0 failures, 0 errors; `git diff --check` clean. (Engineer also ran Jolt: 12 tests, 449 assertions, 0 failures.)

Verify:
- `VerifiedExtentToken` `deftype` and `verified-extent-seal` are completely removed (zero public constructor, zero readable seal field).
- `make-verified-token` returns a constructorless `reify` of `^:private IVerifiedExtent`, and on JVM `verified-extent-match?` checks `(identical? (class tok) verified-token-class)` before calling `(-verified-extent-snapshot tok)` — closing even JVM public-interface `reify` / `extend-type` forgery while never invoking caller-supplied code.
- Real-token transfer onto a malformed `:tree`, tampered `:count`, or tampered `:total` fails admission (`:yang.html/invalid-extent-index`, zero NPE); caller-supplied functions and forged JVM `reify` are never invoked (`@fn-invocations == 0`).

## Output Format
If resolved with zero remaining `BLOCKER` or `MAJOR` issues, conclude explicitly with **`CONFIRM: CLEAN`**.
Otherwise conclude with **`REQUEST_CHANGES`** and list exact remaining items with file:line references.
