# R10 Fix Prompt: `yang-html-1` — Pure EDN Extent Index with O(log N + V) Path-Guarded Validation (Zero Tokens / Zero Dispatch)

Codex (`gpt-6.2-sol`) pointed out in `collab/dao-star/1798581574000-reviewer-yang-html-1-r9.gpt-6.2-sol.findings.md` that JVM `reify` classes still have public constructors and non-JVM protocol dispatch calls caller-defined implementations.

The clean, idiomatic `datom.world` solution is **ZERO provenance tokens, ZERO protocols, ZERO `reify`, ZERO `deftype`, ZERO seals, ZERO caller dispatch** — 100% pure EDN data with **O(1)-per-visited-node defensive guards** during traversal!

Apply this clean simplification in `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`:

1. **Remove `IVerifiedExtent`, `make-verified-token`, `verified-token-class`, `verified-extent-match?`, and `::verified-token` completely.**
   - `build-extent-index` and `update-extent-index` return 100% pure EDN maps (`{:kind :yang.html/extent-index :count cnt :total total :tree tree}`) with zero hidden objects, functions, or protocols.
2. **O(1) Root Admission + O(1)-per-Visited-Node Guarded Traversal (`O(log N + V + overscan)`):**
   - At `admit-extent-index`:
     - If the input already has `:tree` (and valid `:kind`, non-negative integer `:count`, finite `:total`), validate ONLY the **root node** in **O(1)** (never scanning all N leaves!) — checking:
       - `(= (:count idx) (:count root))`
       - `(sums-match? (:total idx) (:sum root))`
       - root has valid `:leaf` (with `:extents` vector matching `:count` and valid sum) or `:branch` (with map `:left`/`:right`, valid finite sums matching `(:sum root)`, counts matching `(:count root)`).
     - If the input is a raw `:extents` or `:positions` map (without `:tree`), validate and build the balanced tree ONCE at admission (as before).
   - Inside **every** tree traversal helper (`tree-find`, `tree-offset`, `tree-get-extent`, `tree-collect-range`):
     - Validate **each visited node in O(1)** before recursing or reading children:
       - Branch node: `(and (map? n) (= :branch (:type n)) (map? (:left n)) (map? (:right n)) (finite-nonneg? (:sum (:left n))) (finite-nonneg? (:sum (:right n))) (sums-match? (:sum n) (+ (:sum (:left n)) (:sum (:right n)))) (= (:count n) (+ (:count (:left n)) (:count (:right n)))))` (using whatever exact field names `:left`/`:right`/`:sum`/`:count`/`:extents` the tree uses).
       - Leaf node: `(and (map? n) (vector? (:extents n)) (= (:count n) (count (:extents n))) (every? valid-extent? (:extents n)) (sums-match? (:sum n) (reduce + 0.0 (:extents n))))`.
     - Guard recursion depth (e.g., `max-depth 64`) so even a cyclic/degenerate malformed tree map cannot stack-overflow.
     - If ANY visited node fails validation, return `::malformed` immediately (never throwing `NullPointerException` or `ClassCastException`).
   - In `compute-virtual-window*` / `render-list-or-table`:
     - If any tree lookup (`find`, `offset`, `window`) returns `::malformed`, emit `:yang.html/invalid-extent-index` and fall back cleanly to the regular extent model!
3. **Update the regression tests in `test/yang/html_test.cljc`:**
   - Remove the obsolete `IVerifiedExtent` / `::verified-token` assertions and verify:
     - `build-extent-index` output is 100% pure EDN (no functions, no `reify`/`deftype` tokens).
     - Warm render on a 5,000-row index visits strictly `O(log N + V + overscan)` nodes (zero full-tree `valid-extent-tree-node?` scan).
     - Tampered top-level `:total 200`, tampered deep branch node (`{:count 5 :sum 100.0}` missing `:left`/`:right`), tampered deep leaf sum, and caller-supplied functions in any map key are ALL rejected cleanly with `:yang.html/invalid-extent-index`, zero NPE, and zero function invocations (`@fn-invocations == 0`).

## Verification Requirements
1. Run `clojure -M:test -n yang.html-test` (0 failures, 0 errors).
2. Run `jolt -Srepro -M:jolt:test -n yang.html-test` (0 failures, 0 errors).
3. Run `git diff --check` (exit 0).
4. Keep changes strictly in `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`.
