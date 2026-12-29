# R8 Review Prompt: `yang-html-1` — Verify Non-Executable `VerifiedExtentToken` Fix

The engineer has completed the R8 fix for the single remaining R7 item.
Read:
1. `collab/dao-star/1798581080000-engineer-yang-html-1-r8.gemini-4-neon-high.findings.md`
2. Updated `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`

Independent JVM verification by orchestrator already passed:
`clojure -M:test -n yang.html-test` → 12 tests, 440 assertions, 0 failures, 0 errors; `git diff --check` clean.

Verify:
- `::verified-ref` / `make-verified-ref` are completely removed; admission NEVER invokes any caller-supplied function.
- `VerifiedExtentToken` is an immutable, non-associative, non-executable `deftype` checked purely via `instance?`, `identical?` against `^:private verified-extent-seal`, exact tree `identical?`, `:count`, and `:total`.
- Hostile caller-supplied function under `::verified-token` / `::verified-ref`, forged `(->VerifiedExtentToken :fake-seal ...)`, tampered copy, and plain map are all rejected without executing caller code or throwing `NullPointerException`.

## Output Format
If resolved with zero remaining `BLOCKER` or `MAJOR` issues, conclude explicitly with **`CONFIRM: CLEAN`**.
Otherwise conclude with **`REQUEST_CHANGES`** and list exact remaining items with file:line references.
