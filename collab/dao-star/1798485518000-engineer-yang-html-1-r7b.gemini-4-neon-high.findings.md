```text
Completed-GMT: 2026-12-29 21:49:49 GMT
Completed-Local: 2026-12-30 04:49:49 +07
Coding-Agent: agy
Session-ID: pending
```

Both R7 items have been resolved in [html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc) with targeted regression tests in [html_test.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/test/yang/html_test.cljc).

### Item-by-Item Mapping (R7 Items 1–2)

1. **Unforgeable, untransferable opaque lexical extent-index verifier (`::verified-ref`):**
   - Replaced `::validated-tree` / `::validated-seal` map keys with a single opaque lexical challenge-response closure `make-verified-ref` (`::verified-ref`) closing over `(tree, cnt, total)` and private `verified-extent-seal` / `verified-extent-response` sentinels ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L583-L632)).
   - `admit-extent-index` verifies `verified-extent-match?` in O(1) (catching exceptions from hostile closures, verifying the private response sentinel, exact tree `identical?`, `:count`, and `:total`) so neither plain maps, caller-supplied closures, nor tampered copies of a `build-extent-index` map can transfer verification to another tree.
   - Added regression tests covering a tampered copy of `build-extent-index` with `:tree` replaced by a malformed branch, a forged `::verified-ref` closure, and a forged plain map — all rejected with `:yang.html/invalid-extent-index` and zero `NullPointerException`.
2. **Reject `nil` contributor lookup & separate mounted-slot identity from contributor-expansion cycle tracking:**
   - Guarded `:surface-contributors` lookup with `(when (some? kind) ...)` in both `render-surface` and `surface-hiccup-cyclic?` so a `nil` registry key is never looked up ([html.cljc](file:///Users/sto/workspace/datomworld-yang-html-1/src/cljc/yang/html.cljc#L1890-L2095)).
   - Separated `::active-surface-contributors` (non-nil contributor expansion keys) from `::active-mounted-slots` (explicitly mounted slot `:node-id`s) and `::active-surface-nodes` (non-mounted fallback self-recursion), so nested mounted slots with distinct `:node-id`s sharing a `:surface/kind` never trigger false cycle diagnostics.
   - Added regression tests for `{nil {:mode :hiccup :tree [:gui/surface {}]}}` with an anonymous `[:gui/surface {}]` (no `StackOverflowError`) and two nested explicitly mounted `:gui/surface` slots (`:outer-chart`, `:inner-chart`) sharing `:surface/kind :chart` (zero diagnostics, both mounted).

### Verification Outputs

- `clojure -M:test -n yang.html-test`:
```text
Running tests in #{"test"}

Testing yang.html-test

Ran 12 tests containing 436 assertions.
0 failures, 0 errors.
```
- `git diff --check`: exited `0` (clean).
- Modified/created code files remain strictly bounded to `src/cljc/yang/html.cljc`, `test/yang/html_test.cljc`, and `src/dev/subsystems.edn`.
