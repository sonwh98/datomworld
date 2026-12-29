# R4 Fix Prompt: `yang-html-1` — Resolve Final 6 Surgical Edge Cases

Codex (`gpt-6.2-sol`) verified your R3 fixes and narrowed the remaining issues to 6 exact edge cases in `collab/dao-star/1798484450000-reviewer-yang-html-1-r3.gpt-6.2-sol.findings.md`. Fix all 6 cleanly and add a regression test for each:

1. **Row identity (`html.cljc:2931`):**
   - For `:row/identity :index`, require an explicit container `:node-id` (do NOT fall back to `:gui/id`) before emitting generated row dispatch targets. If `:node-id` is missing, emit a diagnostic and omit dispatch bindings (still rendering the row safely with a path-qualified DOM wrapper key).
   - Add a regression test with two sibling `:row/identity :index` lists without `:node-id` sharing the same `:gui/id`.

2. **Scoped traversal (`html.cljc:1363`):**
   - In `tab-step`, when no explicit scope is passed and a current entry exists (and no cycle-root overrides), filter candidates by `(= (:scope entry) (:scope current))` — including when `(:scope current)` is `nil`! Thus default-scope `[A, C]` will NOT tab into a named `:sidebar` node `B`.
   - Add a regression test with A and C in default (`nil`) scope and B in `:sidebar` scope, asserting `tab-step` from A returns C.

3. **Virtual window & extent index (`html.cljc:939, 1078, 3160`):**
   - Strictly validate supplied extent indexes at admission: accept only indexes with a valid non-empty balanced `:tree` (matching `build-extent-index` invariants: valid leaf/branch nodes with finite numeric `:total` and integer `:count`), or normalize valid `:extents` vectors into a real balanced tree; reject malformed indexes (`:tree {}` with positive `:count`, `:positions` with nonnumeric `:total`, etc.) with a diagnostic and fall back to the regular extent model so they NEVER throw or return row 0.
   - On the balanced tree path, implement **seek-once + sequential leaf enumeration** (`extent-index-window` / cursor walk across adjacent leaves) instead of descending from the root for every rendered row, meeting `O(log N + V + overscan)`.
   - Add regression tests for: (a) `:extents`-only index with 5×20px rows, 40px viewport, offset 100 -> renders rows at offset 60 (not row 0); (b) seek-once window enumeration on the tree; (c) malformed `:tree {}` with `:count 5` and `:positions` with nonnumeric `:total` emitting diagnostics without throwing.

4. **Native pseudo-class stylesheet (`html.cljc:3835`):**
   - Never inject `<style>...</style>` inside raw-text or void HTML elements (`<textarea>`, `<input>`, `<img>`, `<canvas>`, `<br>`, `<hr>`, `<svg>`, etc.)!
   - Instead, emit `<style>...</style>` *before* the root element (or inside a neutral `<div data-dao-style-host="true">` / sibling prefix `<style>...</style><textarea ...>...</textarea>`) whenever the root tag cannot safely contain `<style>`, so `<textarea>`'s initial text value is never polluted and the CSS applies properly.
   - Add a regression test for a root `:gui/text-area` with a `:hover` style verifying `<style>` is NOT inside `<textarea>...</textarea>`.

5. **Required surface fallback (`html.cljc:3475, 3567`):**
   - Before treating a `:hiccup` surface contributor as realized, validate that its root tag is a supported/lowerable `dao.gui` widget tag (and not an unknown/unsupported tag that would produce an unknown-widget wrapper). If invalid/unlowerable, route through the existing fallback + `:realization :required` diagnostic branch!
   - Add a regression test for a required `:gui/surface` with `{:mode :hiccup :tree [:gui/nonexistent-widget {}]}` verifying it renders the declared fallback and emits the required-realization diagnostic.

6. **Total rendering (`html.cljc:939, 2147`):**
   - Covered together with item 3: ensure strict structural validation of `:tree`, `:count`, `:total`, `:positions`, and `:extents` at admission so no malformed index shape can ever throw during traversal.

## Verification Requirements
1. Run `clojure -M:test -n yang.html-test` (0 failures, 0 errors).
2. Run `git diff --check` (exit 0).
3. Keep changes strictly in `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`.
4. Report exact test counts and a concise 1–6 mapping.
