# R7 Fix Prompt: `yang-html-1` — Resolve Final 2 Tiny R6 Items

Codex (`gpt-6.2-sol`) verified all prior fixes and found 2 final tiny edge cases in `collab/dao-star/1798485442000-reviewer-yang-html-1-r6.gpt-6.2-sol.findings.md`. Fix both cleanly in `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`:

1. **MAJOR — Bind the verification seal to the exact validated tree inside an opaque closure (`html.cljc:951, 1005`):**
   - Right now, a caller can take a public `build-extent-index` map and `(assoc idx :tree bad ::validated-tree bad)` while keeping `::validated-seal`.
   - Fix this permanently with a 3-line pure lexical closure: in `build-extent-index` / `update-extent-index` / `admit-extent-index`, attach a single opaque verifier `::verified-ref (fn [seal] (when (identical? seal verified-extent-seal) {:tree tree :count cnt :total total}))` (and remove `::validated-tree` / `::validated-seal` map keys).
   - At admission, check `(when-let [vf (::verified-ref idx)] (when-let [v (and (fn? vf) (vf verified-extent-seal))] (and (identical? (:tree idx) (:tree v)) (= (:count idx) (:count v)) (= (:total idx) (:total v)))))`.
   - Now neither a plain map nor a tampered copy of `build-extent-index` can EVER transfer verification to a different tree or total!
   - Add a regression test taking a valid `build-extent-index`, replacing `:tree` (and any public tree keys) with a malformed branch while preserving all other keys, asserting admission rejects it with `:yang.html/invalid-extent-index` and falls back cleanly without `NullPointerException`.

2. **MAJOR — Reject `nil` contributor lookup & separate mounted-slot identity from contributor-expansion cycle tracking (`html.cljc:3753, 3773, 3802`):**
   - Never look up a `nil` contributor key in the contributor registry (only look up when `kind` / contributor key is non-nil).
   - Track active contributor expansion (`::active-surface-contributors`, keyed ONLY by non-nil contributor registry keys when expanding a contributor) SEPARATELY from active mounted slots (`::active-mounted-slots`, keyed ONLY by distinct mounted slot `:node-id`s).
   - Thus:
     - A `nil` registry key resolving to an anonymous `:gui/surface` is rejected cleanly (never causes `StackOverflowError`).
     - Two nested, explicitly mounted slots with distinct `:node-id`s and the SAME surface kind (e.g. `:chart`) do NOT trigger a false cycle diagnostic and both mount cleanly!
   - Add regression tests for both: (a) `{nil {:mode :hiccup :tree [:gui/surface {}]}}` with an anonymous `[:gui/surface {}]` (no `StackOverflowError`), and (b) two nested explicitly mounted `:gui/surface` slots with distinct `:node-id`s (`:outer-chart`, `:inner-chart`) and the same `:surface/kind :chart` (zero cycle diagnostics, both slots mounted).

## Verification Requirements
1. Run `clojure -M:test -n yang.html-test` (0 failures, 0 errors).
2. Run `git diff --check` (exit 0).
3. Keep changes strictly in `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`.
4. Report exact test counts and a concise 1–2 mapping.
