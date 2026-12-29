# R11 Fix Prompt: `yang-html-1` — Resolve Final 3 Micro-Hardening Items

Codex (`gpt-6.2-sol`) verified the pure-EDN simplification and found 3 tiny micro-hardening items in `collab/dao-star/1798581940000-reviewer-yang-html-1-r10.gpt-6.2-sol.findings.md`. Fix all 3 cleanly in `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`:

1. **MAJOR — Bound node counts before adding (`html.cljc:946`):**
   - Define `(def ^:private max-extent-count 1000000000)` (portable safe bound, well below `Long/MAX_VALUE / 2` and `2^53`).
   - Check `(and (integer? c) (<= 0 c max-extent-count))` on `:count`, `(:count left)`, and `(:count right)` BEFORE computing `(+ (:count left) (:count right))` so `Long/MAX_VALUE + 1` NEVER throws `ArithmeticException` and instead returns `::malformed` -> `:yang.html/invalid-extent-index` + regular fallback.
   - Add a regression test with child counts `Long/MAX_VALUE` (or `9223372036854775807` / `9007199254740991`) and `1`.

2. **MAJOR — Enforce canonical leaf-size limit in O(1) before inspecting extents (`html.cljc:938, 1005`):**
   - Check `(<= 1 (count extents) max-leaf-size)` (e.g. `max-leaf-size = default-extent-chunk-size` or `64`, and validate `:chunk-size` is a positive integer `<= max-leaf-size`) BEFORE calling `(every? ... extents)` or `(reduce + 0.0 extents)`.
   - Thus an oversized 5,000-element single root leaf is rejected in **O(1)** (zero scan of the 5,000 elements) with `:yang.html/invalid-extent-index` + regular fallback.
   - Add an oversized-leaf regression test (`5,000` extents in one root leaf).

3. **MAJOR — Construct canonical 5-key maps in `admit-extent-index` and `update-extent-index` (`html.cljc:1013, 1074`):**
   - Never `(assoc idx ...)` onto an arbitrary caller map; always construct the returned index map explicitly with only the 5 canonical keys `{:kind :yang.html/extent-index :chunk-size ... :count ... :total ... :tree ...}` so extra caller keys (like a caller-supplied function) are NEVER preserved in `update-extent-index` or `admit-extent-index` results.
   - Add a regression test calling `update-extent-index` on a valid index map with an extra `{:extra-fn (fn [] ...)}` key and asserting `(set (keys updated))` is exactly `#{:kind :chunk-size :count :total :tree}`.

## Verification Requirements
1. Run `clojure -M:test -n yang.html-test` (0 failures, 0 errors).
2. Run `jolt -Srepro -M:jolt:test -n yang.html-test` (0 failures, 0 errors).
3. Run `git diff --check` (exit 0).
4. Keep changes strictly in `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`.
