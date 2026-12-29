# Review Prompt: `yang-html-1` — Pure Peer View B Compiler (`yang.html`)

You are reviewing an engineer's implementation of **`yang-html-1`** (`html-1` gate) in this worktree (`/Users/sto/workspace/datomworld-yang-html-1`, branch `feat/yang-html-1`).

## Review Scope & Specs
Read:
1. `docs/design/yang.html.md` (definitive spec for Peer View B HTML/CSS/Datastar compiler)
2. `docs/design/dao.star.v3.md` (specifically Peer View B / `yang.html` / `:gui/surface` vs GPU-only nodes)
3. `docs/design/dao.gui.event.v2.md` (§6.2 & §8 scoped focus total order, traps, restore-id, consumes-keys, intercept)
4. `collab/dao-star/1798482353000-engineer-yang-html-1.prompt.md` (the engineer's original prompt)
5. `collab/dao-star/1798482353000-engineer-yang-html-1.gemini-4-neon-high.findings.md` (the engineer's self-report)
6. `src/cljc/yang/html.cljc`
7. `test/yang/html_test.cljc`
8. `src/dev/subsystems.edn` (`git diff src/dev/subsystems.edn`)

## Review Checklist (Check Every Item Carefully)
1. **Purity & Dependency Boundary:**
   - Zero dependency on `dao.postgraphics`, `yang.postgraphics.*`, `dao.nao.wgpu`, or HTTP/socket/DOM I/O.
   - Zero `array-map`, zero callbacks, zero hidden mutable state (`atom`, `volatile!`).
   - Four-runtime `.cljc` portability (`:cljd` before `:jolt`/`:cljs`/`:clj` in any reader conditionals; no unguarded JVM/JS interop).
2. **HTML / CSS / Datastar Lowering & Escaping (4 Boundaries):**
   - HTML text & attribute escaping (`&`, `<`, `>`, `"`, `'`), no raw HTML injection vectors.
   - URL sanitization (`http:`, `https:`, single-`/` relative paths; blocks `javascript:`, `data:`, `vbscript:`, protocol-relative `//`, control chars, whitespace obfuscation).
   - CSS declaration validation (blocks `url(...)`, `expression(...)`, `;`, `}`, `\`, `<`, `>` or injection escapes in values/properties).
   - SSE framing (`format-sse-patch`, `format-sse-signals`) handles multiline payloads and `\r\n`/`\r`/`\n` line breaks without SSE header injection!
   - Datastar action URL percent-encoding (`data-dao-action="/k/<pct-occurrence>?action=<pct-node-id>"`).
3. **Layout & Widget Lowering (§3.1):**
   - `:gui/row`, `:gui/column`, `:gui/wrap`, `:gui/grid` (`:px`, `:fr`, `:auto`, `[:minmax a b]`), `:gui/stack`, `:gui/overlay` (`:op/precedence`), `BoxConstraints` (omitting `:unbounded`), `:visible?`/`:managed?`, `:gui/text`, `:gui/rich-text`, `:gui/image`, `:gui/toggle`, `:gui/button`, `:gui/text-input`, `:gui/text-area`, `:gui/scroll`, `:gui/list`, `:gui/table`, `:a11y/*`.
   - Virtualized `:gui/list` & `:gui/table`: evaluates `:render-item` only for visible+overscan window, top/bottom spacers, stable logical row identity (`:row/id`/`:node-id`, never `[list-node-id row-index]`).
4. **Scoped Focus Order Parity (`dao.gui.event.v2.md` §6.2 & §8):**
   - Non-nil ascending safe integers (including negative ints) followed by `nil`, tie-broken by canonical `pr-str` of `:node-id`.
   - Emits `tabindex="0"` (never negative `tabindex` from `:focus/order`).
   - Check `scoped-focus-order`, `tab-step`, `restore-focus-target`, nested traps, and `:focus/restore-id` edge cases.
5. **`:gui/surface` vs GPU-Only Nodes:**
   - `:gui/surface` with HTML contributor (`<canvas>`, `<svg>`, summary `<table>`, custom contributor) emits zero `:unsupported-gpu-node` diagnostics; mounted dual-attach uses `data-dao-slot`.
   - GPU-only nodes (`:gui/viewport-3d`, `:gui/diegetic-3d`, `:gui/world-anchor`, `:gui/foreign-surface`) emit `:yang.html/unsupported-gpu-node` + `data-ignore-morph` slot.
6. **`src/dev/subsystems.edn` & Scope Discipline:**
   - Verify `subsystems.edn` entry matches project conventions and has no syntax or schema drift.
   - Independent JVM test run already executed by orchestrator: `clojure -M:test -n yang.html-test` → 10 tests, 244 assertions, 0 failures, 0 errors.

## Output Format
Produce a concise, concrete review report:
- List every finding with severity (`BLOCKER`, `MAJOR`, `MINOR`, `NIT`), exact file path & line numbers, why it matters, and the concrete fix.
- If there are zero `BLOCKER` and zero `MAJOR` findings (and any `MINOR`/`NIT` items are strictly optional), conclude explicitly with `CONFIRM: CLEAN`.
- Otherwise conclude with `REQUEST_CHANGES` and a numbered action list for the engineer.
