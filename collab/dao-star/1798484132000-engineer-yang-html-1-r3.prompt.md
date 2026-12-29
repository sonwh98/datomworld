# R3 Fix Prompt: `yang-html-1` — Resolve Remaining 8 Surgical R2 Review Items

The original BLOCKER is resolved and 3 of 11 items are clean. Codex (`gpt-6.2-sol`) identified 8 specific remaining MAJOR items in `collab/dao-star/1798483999000-reviewer-yang-html-1-r2.gpt-6.2-sol.findings.md`. Fix all 8 cleanly and add targeted regression tests for each:

1. **Row identity (`html.cljc:2770, 2803, 2876`):**
   - Qualify `:row/identity :index` row DOM IDs and action targets by the container's stable identity (so two sibling lists using `:row/identity :index` never emit identical first-row DOM IDs or action targets).
   - Key `<tr>` table row wrappers from their logical `:row/id` independently of any nested `:node-id` dispatch target.
   - Add regression tests with two `:row/identity :index` lists and a table row whose `:row/id` differs from its nested `:node-id`.

2. **Scoped traversal (`html.cljc:1117, 1274, 3580`):**
   - When `tab-step` is called without an explicit scope argument, derive the active scope/cycle from the current node's scope (so left A -> right B -> left C in focus order stays within left scope `[A, C]` when tabbing from A).
   - Make `scan-structural-traps` traverse sequence children along the exact same child paths the renderer uses (do not skip seqs/lists of child elements).
   - Add regression tests for scoped `tab-step` without explicit scope arg and traps nested inside sequence children.

3. **Declarative focus patches (`html.cljc:3677`):**
   - Always emit explicit clear values in `:signals` (`daoFocusOrder: []`, `daoActiveTrap: nil`, `daoFocusId: nil`) when empty/closed so Datastar merge patches do not retain stale prior values.
   - Derive/filter `daoFocusId` against the eligible candidates inside the active trap before serializing so a requested focus ID outside an active modal trap is never published as active.
   - Add regression tests verifying explicit clears and out-of-trap focus filtering.

4. **Virtual window & extent index (`html.cljc:965, 2117, 2985`, `html_test.cljc:425`):**
   - Clamp requested scroll offset to `[0, max-scroll]` *before* selecting visible rows (so a 100px list with a 40px viewport and requested offset 100 clamps to 60 and renders the visible rows at 60, NOT zero rows!).
   - Replace linear chunk scans on warm extent lookups with logarithmic binary search / indexed cumulative extent lookup.
   - Merge `daoScrollCorrections` by stable view key across sibling scrollable/virtualized views instead of overwriting.
   - Add regression tests verifying rendered rows at clamped offset `100 -> 60`, logarithmic/indexed lookup, and two sibling virtualized views preserving both entries in `daoScrollCorrections`.

5. **Editor observation binding (`html.cljc:2623, 2672`):**
   - HTML lowercases attribute names, so `data-bind:mixedCase` binds a different key from `:signals`! Emit `data-bind="<signal-key>"` (case-preserving attribute value) OR use canonical all-lowercase signal keys consistently everywhere — `data-bind="<signal-key>"` is cleanly case-stable and matches `:signals` and `data-dao-value-signal`.
   - Add a regression test asserting the parsed `data-bind` target matches the exact key in `:signals`.

6. **Native pseudo-class cascade (`html.cljc:1713, 2248`):**
   - Inline `style="..."` beats stylesheet `:hover`/`:focus-visible`/`:active`/`:disabled` rules! For any CSS property that has a pseudo-class override on a node, emit its base value in the scoped `<style>` base rule (instead of inline `style="..."`) so native `:hover` etc. actually take effect, while keeping protected structural layout declarations (`display`, `grid-area`, `z-index` on overlays, `visibility: hidden` on `:visible? false`) authoritative.
   - Add a regression test asserting that a button with base fill + `:hover` fill emits the base fill in the scoped `<style>` rule (not inline `style=`) alongside the `:hover` rule.

7. **Required surface fallback (`html.cljc:3330, 3345`):**
   - Validate contributor payloads (e.g. `{:mode :hiccup}` must have a valid hiccup tree; `<canvas>`/`<svg>`/`<table>` must have valid specs) *before* selecting the contributor branch. Route invalid/empty contributor descriptors through the existing fallback + `:realization :required` diagnostic branch.
   - Add a regression test for a required surface with `{:mode :hiccup}` and missing/invalid tree.

8. **Total rendering (`html.cljc:1556, 2044, 2200`):**
   - Validate shapes before destructuring, numeric comparison, or set conversion:
     - `:gui/style :elevation :offset` when scalar (not vector/map)
     - supplied extent index with nonnumeric `:count`
     - `:interaction-states` when scalar (not sequential/set)
   - Emit diagnostics and use safe fallbacks without throwing. Add regression tests for all three malformed shapes.

## Verification Requirements
1. Run `clojure -M:test -n yang.html-test` (0 failures, 0 errors).
2. Run `git diff --check` (exit 0).
3. Keep changes strictly in `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`.
4. Report exact test counts and a concise 1–8 mapping.
