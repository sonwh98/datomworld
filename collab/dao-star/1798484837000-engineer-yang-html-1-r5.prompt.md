# R5 Fix Prompt: `yang-html-1` — Resolve Final 3 Surgical R4 Items

Codex (`gpt-6.2-sol`) verified all prior fixes and narrowed the remaining items to **3 exact issues** in `collab/dao-star/1798484767000-reviewer-yang-html-1-r4.gpt-6.2-sol.findings.md`. Fix all 3 cleanly in `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`:

1. **MAJOR — Warm extent lookups must be strictly `O(log N + V + overscan)` (zero O(N) re-validation, `html.cljc:939, 1123, 1159, 2202`):**
   - Attach an immutable internal verification token/marker (e.g. `::validated-tree true` on the tree root or index produced by `build-extent-index` / `update-extent-index` / `normalize-extent-index`) AND validate raw/unverified maps **once** at admission (`admit-extent-index`).
   - Once admitted, pass the admitted index directly to internal `extent-index-find*`, `extent-index-offset*`, and `extent-index-window*` helpers that NEVER re-normalize or rescan the tree!
   - Even for a `build-extent-index` map that a caller tampers with at the top level (e.g., `(assoc idx :total 200)`), check top-level `(= (:total idx) (:total (:tree idx)))` and `(= (:count idx) (:count (:tree idx)))` in **O(1)** at admission so tampering is caught in O(1) without scanning all leaves!
   - Add a regression test verifying that warm `compute-virtual-window` / `render` on a 5,000-row `build-extent-index` does NOT scan all leaves (e.g. counting node visits or verifying O(log N + V) work).

2. **MAJOR — Reject inconsistent extent totals at admission (`html.cljc:949, 975, 2215`):**
   - In `valid-extent-tree-node?` (for raw/unverified indexes), verify that:
     - each leaf's `:total` equals the sum of its `:extents` (within `1e-6` rounding) and `:count` equals `(count (:extents leaf))`;
     - each branch's `:total` equals the sum of its children's `:total` and `:count` equals the sum of its children's `:count`;
     - the top-level `:total` equals `(:total (:tree idx))` and `:count` equals `(:count (:tree idx))`.
   - Note: if a caller takes a valid `build-extent-index` for five 20px rows and changes `:total` to `200`, admission MUST catch the mismatch (`200 != 100`), emit a diagnostic, and fall back cleanly (rendering visible rows at the clamped offset rather than zero rows!).
   - Add a regression test reproducing `(assoc (build-extent-index [20 20 20 20 20]) :total 200)` at offset `100` with a `40px` viewport.

3. **MAJOR — Prevent `StackOverflowError` on recursive surface contributors (`html.cljc:3556, 3671`):**
   - Track active surface contributor identities in `::active-surface-contributors` (a persistent set in the render `ctx`) as `:gui/surface` contributors are lowered.
   - If a `:gui/surface` resolves to a contributor key/spec already in `::active-surface-contributors` (direct self-cycle or mutual A→B→A cycle), stop recursion, emit a diagnostic (and the required-realization diagnostic if `:realization :required`), and route through the existing fallback branch!
   - Add a regression test for both a direct self-recursive `:hiccup` contributor and a mutual A→B→A cycle, asserting `render` returns cleanly with diagnostics and fallback (no `StackOverflowError`).

## Verification Requirements
1. Run `clojure -M:test -n yang.html-test` (0 failures, 0 errors).
2. Run `git diff --check` (exit 0).
3. Keep changes strictly in `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`.
4. Report exact test counts and a concise 1–3 mapping.
