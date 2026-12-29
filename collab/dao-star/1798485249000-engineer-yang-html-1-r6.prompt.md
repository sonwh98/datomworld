# R6 Fix Prompt: `yang-html-1` — Resolve Final 3 Micro-Items

Codex (`gpt-6.2-sol`) verified all R5 fixtures and found 3 tiny remaining edge cases in `collab/dao-star/1798485120000-reviewer-yang-html-1-r5.gpt-6.2-sol.findings.md`. Fix all 3 cleanly in `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`:

1. **MAJOR — Admit raw index ONCE when anchor adjusts offset (`html.cljc:2247, 3272`):**
   - Admit/normalize the raw extent index once *before* computing the first window, then pass that already-admitted index into both the initial window and the anchor-adjusted window so a raw `:extents` index is admitted exactly ONCE per render (not twice!).
   - Add a regression test counting admission calls on a render where an anchor adjusts the offset for a raw `:extents` index, asserting exactly `1` admission.

2. **MAJOR — Unforgeable internal verified extent-index representation (`html.cljc:993`):**
   - A plain caller-supplied map can set `:tree` and `::validated-tree` to the same malformed object and bypass validation!
   - Replace the forgeable `::validated-tree` map key with an unforgeable internal representation: define a private sentinel object or `defrecord` (e.g., `(def ^:private verified-index-seal #?(:cljd (Object.) :jolt (gensym "seal") :cljs (js-obj) :clj (Object.)))` — wait, `gensym` is even better? No, `(gensym)` produces a fresh symbol with unique identity, OR `(defrecord ^:private ValidatedExtentIndex [count total tree])` where plain maps NEVER pass `(instance? ValidatedExtentIndex x)` — note: even with `defrecord`, check `(and (instance? ValidatedExtentIndex idx) (identical? (:tree idx) (:_tree idx)) (= (:count idx) (:count (:tree idx))) (= (:total idx) (:sum (:tree idx))))` so neither plain maps nor `(assoc idx :tree bad-tree)` can bypass validation!). That works identically across `:cljd`, `:jolt`, `:cljs`, and `:clj` with zero callbacks/atoms/mutable state.
   - Add a regression test supplying a plain map with `{:count 5 :total 100 :tree bad :yang.html/validated-tree bad}` verifying it is rejected with `:yang.html/invalid-extent-index` and never throws `NullPointerException`.

3. **MAJOR — Track surface cycles through EVERY contributor subtree including `:fallback` (`html.cljc:3726, 3768, 3778`):**
   - Install `::active-surface-contributors` (tracking the surface's contributor identity / `:surface/id` / `:node-id`) around EVERY contributor-provided subtree — including `:canvas`, `:svg`, `:table`, `:hiccup`, AND `:fallback`!
   - When a cycle is detected while rendering a fallback itself, terminate immediately with a safe non-recursive empty fallback container + `:yang.html/recursive-surface-contributor` (and `:yang.html/unsupported-surface-realization` if `:realization :required`) so it NEVER overflows the stack.
   - Add a regression test for a `:canvas` contributor whose `:fallback` references the same surface, asserting clean termination with diagnostics and zero `StackOverflowError`.

## Verification Requirements
1. Run `clojure -M:test -n yang.html-test` (0 failures, 0 errors).
2. Run `git diff --check` (exit 0).
3. Keep changes strictly in `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`.
4. Report exact test counts and a concise 1–3 mapping.
