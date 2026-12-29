# R2 Fix Prompt: `yang-html-1` — Address All 11 Review Findings

Your `yang-html-1` implementation was reviewed by Codex (`gpt-6.2-sol`) in:
`collab/dao-star/1798483105000-reviewer-yang-html-1.gpt-6.2-sol.findings.md`

Read that review report carefully and fix **all 11 findings** (1 `BLOCKER` + 10 `MAJOR`s) in `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`:

1. **BLOCKER (Dart regex compatibility, `html.cljc:301`):**
   - Remove Java's inline `(?i)` flag from CSS validation regexes. Lowercase the input string before matching against flag-free regexes. Verify on JVM and (if available) CLJS/Dart/Jolt.
2. **MAJOR (URL validation, `html.cljc:199`):**
   - Reject ASCII control characters (`0x00`–`0x1F`, `0x7F`) on the raw input *before* any trimming.
   - Reject backslashes `\` in relative paths (preventing browser normalization into protocol-relative URLs like `/\evil.com`).
   - Add regression tests for image `src`, links `href`, and slot posters.
3. **MAJOR (Collision-free interaction & DOM IDs, `html.cljc:103, 148, 1450, 2189`):**
   - Use a reversible, collision-free, type-preserving encoding for DOM IDs and action URL targets (distinguishing `row/1` vs `row_2F1`, keyword `:a` vs string `"a"`, vector/number/symbol IDs).
   - Require a stable semantic `:node-id` before emitting interactive dispatch bindings (do not silently fall back to `:gui/id` or anonymous tag-derived IDs for dispatch). Test decoded target identity as well as DOM key uniqueness.
4. **MAJOR (Structural modal stack & active focus scope, `html.cljc:711, 734, 758`):**
   - Track trap/scope roots structurally during tree traversal (independent of focusable leaves) so inner modals always win over outer traps regardless of `:focus/order`, empty traps still trap focus, explicit scopes cannot bypass an active modal trap, and focus restoration respects active traps.
   - Update `tab-step` to honor non-trapped cycle roots, `:focus/consumes-keys` (e.g., claimed `Tab`), and reverse-entry default targets. Add tests for nested traps, empty traps, claimed `Tab`, and dismissal restoration.
5. **MAJOR (Effective focus & interception policy in pure HTML output, `html.cljc:1259, 1296, 1427`):**
   - For controls outside an active modal trap or under keyboard interception, emit `inert` (or `tabindex="-1"` / `aria-hidden="true"` as appropriate) so background/intercepted native controls are NOT natively tabbable.
   - Suppress pointer action bindings (`data-on:click`, `data-dao-action`, interactive `<button>`/`<a>` triggers) on descendants under `:event/intercept :pointer` (or `:all`).
   - Keep `yang.html` 100% pure (zero I/O or DOM side effects), while emitting the complete declarative attributes/signals (`data-dao-focus-target`, `inert`, `data-dao-focus-scope`, etc.) needed by the `html-2` browser boundary, and document the pure-compiler vs `html-2` browser-edge boundary clearly.
6. **MAJOR (Virtual row keys & child context, `html.cljc:1868, 1948, 2023`):**
   - Require a stable `:row/id` or explicitly declared `:row/identity :index` before emitting dispatch bindings (no anonymous `anon-row-*` dispatch bindings; emit a diagnostic if missing).
   - Always place the stable row DOM key on the `<li>` / `<tr>` wrapper that Datastar morphs, preserving distinct nested control identities.
   - Render virtualized rows with the container's propagated child context (focus scope, visibility, interception, theme).
7. **MAJOR (Virtualized extent index & anchor preservation, `html.cljc:1348, 2040`):**
   - Accept an optional precomputed immutable extent index (e.g., `dao.gui.layout.index`-compatible map or pure prefix-sum structure passed in node props / `session-ctx`) and `[stable-row-id intra-row-offset]` anchor so variable-height renders do not rebuild the entire prefix on every patch when an index is provided.
   - Emit explicit viewport bounding (`height`/`max-height` + `overflow-y: auto`) from `:viewport-height`, explicit estimated heights on unmeasured DOM rows, and structured clamped scroll-anchor correction data in `:signals` + `data-dao-scroll-anchor` / `data-dao-scroll-offset` for the `html-2` browser edge. Strengthen anchor tests to assert the computed numeric scroll offset and signal values, not just substring checks.
8. **MAJOR (Native trigger & observation lowering, `html.cljc:1526, 1615, 1815, 1838`):**
   - Lower tappable containers/nodes cleanly to accessible interactive triggers (native `<button>` / `<a href>` when declared as link or `:on-tap`, avoiding click-only non-keyboard `<div>`s where appropriate or adding full keyboard/button semantics).
   - Lower text nodes with link role/href to `<a href="...">` with sanitized URL.
   - Emit distinct, typed observation bindings (identifying event type + payload/value) for focus/blur, text input/change, IME composition (`compositionstart`/`update`/`end`), and scroll/viewport observations so `html-2` can normalize them cleanly.
9. **MAJOR (Layout & style semantics, `html.cljc:796, 1025, 1474, 1582`):**
   - For `:gui/stack`, use CSS Grid single-cell overlay (`display: grid` with children placed in `grid-area: 1 / 1`) instead of `position: absolute` on all children so intrinsically sized stacks preserve child size contribution while still supporting alignments and z-order!
   - Reserve structural declarations (`z-index` for `:gui/overlay` `:op/precedence`, `visibility: hidden` for `:visible? false`) so authored style maps cannot override them.
   - Emit validated scoped `<style>` rules (or return validated `:css` / `<style>` rules) for native CSS pseudo-classes (`:hover`, `:focus-visible`, `:active`, `:disabled`) from the shared theme/style cascade in addition to state-driven overrides.
10. **MAJOR (Declarative & attachment-specific `:gui/surface`, `html.cljc:2267, 2358`):**
    - Remove host callback (`:html-fn`) invocation from session data; keep `:gui/surface` lowering 100% declarative (verified built-in declarative contributors `<canvas>`/`<svg>`/summary `<table>` or declarative Hiccup/spec data, plus slot-keyed mount lookup in `session-ctx` e.g. `get-in session-ctx [:mounted-slots slot-id]`).
    - Explicit slot-keyed mount takes precedence over fallback/built-in contributor when that specific slot is mounted; never use a global boolean flag that marks unrelated surfaces as mounted.
    - Emit required-realization warning diagnostic ONLY when `:realization :required` (not for optional surfaces), and preserve common surface metadata (`:node-id`, `:a11y/*`, dimensions, classes/styles).
11. **MAJOR (Total-render contract, `html.cljc:91, 1852, 2280`):**
    - `render` must NEVER throw on malformed inputs: validate scroll axis before `name`, validate surface contributor specs cleanly, and guard finite numeric formatting against out-of-range floats (e.g. `1e30` overflowing `long`) by formatting/clamping or refusing with a diagnostic + safe fallback before narrowing.
    - Add regression tests for malformed scroll axis, missing surface contributor, and extreme finite numbers (`1e30`, `-1e30`, `NaN`, `Infinity`).

## Verification Requirements
After applying all fixes:
1. Run `clojure -M:test -n yang.html-test` (must pass with 0 failures/errors).
2. Run `git diff --check` (must exit 0).
3. Keep all changes strictly within `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc` (plus `src/dev/subsystems.edn` already clean).
4. Report exact test counts and a concise item-by-item mapping for findings 1–11.
