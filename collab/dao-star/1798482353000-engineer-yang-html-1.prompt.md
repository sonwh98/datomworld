Created-GMT: 2026-12-28 18:25:53 GMT
Created-Local: 2026-12-29 01:25:53 +07
Coding-Agent: agy
Session-ID: pending (provider-generated)

# Task: Phase C Slice `yang-html-1` — Pure `.cljc` `yang.html` Peer View Compiler (`html-1` Gate)

Role: Compiler & Web Frontend Engineer

Implementers:
- Model: gemini-4-neon-high | Assigned: 2026-12-29 01:25:53 +07 | Status: active | Rationale: Implement `yang.html` Peer View B compiler (`yang.html/render`, semantic HTML5/ARIA/CSS Flexbox & Grid, 4-boundary escaping, stable virtualized row identity, scoped focus total order without negative `tabindex`, `:gui/surface` / `:gui/viewport-3d` slots) per `docs/design/yang.html.md` (`html-1` gate).

## Authorities (Read First)

- `docs/design/datom.world.md` & `docs/design/datom.world.abi.md`
- `docs/design/yang.html.md` (FULL spec — especially §2 Negative Contract, §3.1 Outbound Lowering Table, Identity/Virtualization, Scoped Focus Traversal, 4-Boundary Context Escaping & Multiline SSE Framing, and §7 `html-1` Gate!)
- `docs/design/dao.star.v3.md` (§2.3, §2.4, §3 Negative Contract)
- `src/cljc/dao/star/ui.cljc` (Stage 2 `:dao.star/ui` snapshot & `:dao.star/input` contract)
- `src/dev/subsystems.edn`

## Working Directory & Bounded File Ownership

Work strictly inside `/Users/sto/workspace/datomworld-yang-html-1` (branch `feat/yang-html-1` off `master@3ab8f67fe`).
- **Authorized files to create/edit:**
  - `src/cljc/yang/html.cljc` (new)
  - `src/dev/subsystems.edn` (register `yang.html` at the appropriate layer — zero dependency on `dao.postgraphics`, `yang.postgraphics.*`, or `dao.nao.wgpu`!)
  - `test/yang/html_test.cljc` (new)
- **Do NOT touch:** `src/cljc/dao/gui/*`, `src/cljc/yang/gui.cljc`, `src/cljc/dao/star/driver.cljc`, `native/jolt-wgpu/`.
- **Do NOT** run `git commit`, `git push`, or `git merge`.

## Requirements (`docs/design/yang.html.md` §2, §3.1, §7 `html-1`)

1. **Strict Negative Contract (`yang.html.md` §2):**
   - Pure, portable `.cljc` (CLJ, CLJS, CLJD, Jolt); **ZERO** dependency on `dao.postgraphics`, `yang.postgraphics.*`, `dao.nao.wgpu`, or sockets/TCP/HTTP wire I/O.
   - Zero application state/business logic, zero callbacks, zero `array-map`, `:cljd` before `:jolt`/`:cljs`/`:clj`.
2. **Pure Outbound Compiler `(yang.html/render gui-tree session-ctx)`:**
   - Returns `{:html "..." :signals {...} :focus-order [...] :diagnostics [...]}` (total function — never throws on unsupported nodes).
   - Complete §3.1 lowering table:
     - `:gui/row`, `:gui/column`, `:gui/wrap`, `:gui/grid`, `:gui/stack`, `:gui/overlay` (explicit `:op/precedence` stacking), `BoxConstraints` (`:min-width`, `:max-width`, `:min-height`, `:max-height` omitting `:unbounded`, `:padding [t r b l]`, `:aspect-ratio`, intrinsic sizing).
     - `:gui/text`, `:gui/rich-text` (`<p>`/`<span>`/`<h1>`–`<h6>` for `:a11y/role :heading`), `:gui/image` (allowlisted URL schemes only!), `:gui/toggle`, `:gui/button` / `:on-tap` (`data-on:click="@post(el.dataset.daoAction)"` with `data-dao-action="/k/<pct-occurrence>?action=<pct-node-id>"`).
     - `:gui/text-input`, `:gui/text-area` (native `<input>`/`<textarea>` preserving browser IME/autofill/clipboard), `:gui/scroll`, `:gui/list`, `:gui/table`.
     - `:a11y/*` (`role`, `aria-label`, `aria-valuenow`/`aria-valuetext`, `aria-disabled`/`aria-checked`/`aria-expanded`/`aria-selected`/`aria-pressed`).
     - **Separate `:gui/surface` vs. GPU-only nodes (`yang.html.md:104–105`):**
       - `:gui/viewport-3d`, `:gui/diegetic-3d`, `:gui/world-anchor`, `:gui/foreign-surface` → emit `:yang.html/unsupported-gpu-node` diagnostic + stable `<div id="dao-slot-..." data-dao-slot="..." data-ignore-morph>` fallback.
       - `:gui/surface` → supported HTML contributor lowers cleanly with **zero** `:unsupported-gpu-node` diagnostic; mounted graphical uses `data-dao-slot`; unsupported required graphical emits diagnostic + fallback.
   - **Stable Virtualized Row Identity (`yang.html.md:113`):**
     - Key DOM elements and dispatch targets by **stable logical row identity** (app-supplied row id / stable semantic `:node-id`), NOT `[list-node-id row-index]`! Evaluate `:render-item` only for `[first-visible - overscan .. last-visible + overscan]` with top/bottom spacers.
   - **Scoped Focus Total Order (`yang.html.md:110–123`):**
     - **FORBIDDEN:** mapping `:focus/order` to negative HTML `tabindex`.
     - Compute exact `dao.gui.event.v2.md` §6.2 total order (non-nil ascending integers including negative safe ints, followed by `nil`, tie-broken by canonical `pr-str` of `:node-id`), emitting `tabindex="0"` + `data-dao-node` + `data-dao-focus-scope` + modal trap/cycle-root/restore-id attributes.
   - **4-Boundary Context Escaping & Multiline SSE Framing (`yang.html.md:120–128`):**
     - HTML text/attribute escaping, URL scheme allowlisting + percent-encoding, CSS property/value validation/sanitization (exclusive HTML CSS ownership), and multiline SSE `data:` framing (`format-sse-patch`).
3. **`html-1` Gate Tests (`test/yang/html_test.cljc`):**
   - Full lowering table coverage + negative-contract verification (no `dao.postgraphics`/`dao.nao.wgpu` requires).
   - **Reorder/sort fixture** on virtualized `:gui/table` / `:gui/list` proving selection, focus, editing state, and action attribution remain attached to the original stable logical row when rows reorder.
   - Negative, tied, and `nil` `:focus/order` total order test proving zero negative `tabindex` emitted.
   - 4-boundary XSS/injection tests (HTML breakout, `javascript:` URL rejection, CSS injection rejection, multiline `\r\n` SSE injection).
   - `:gui/surface` supported HTML contributor (0 `:unsupported-gpu-node`) vs `:gui/viewport-3d` (emits diagnostic + `data-ignore-morph` slot).

## Verification (Foreground Only)

Run and report exact outputs:
- `clojure -M:test -n yang.html-test`
- `git diff --check` and `git status --short`

Begin your final response with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: agy
Session-ID: pending
```
