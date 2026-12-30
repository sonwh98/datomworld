Created-GMT: 2026-12-30 13:50:00 GMT
Created-Local: 2026-12-30 20:50:00 +07
Coding-Agent: qwen
Session-ID: 7bb78849-47bd-4312-b1a7-941b8d0e991e
# Task: reviewer-web-ui-browser-polish
Role: Code Reviewer
Implementers:
- Model: qwen4-max | Assigned: 1798638600000 | Status: active | Rationale: Cross-family read-only review of Codex (gpt-6.2-sol) browser-DOM & state-hardening polish for dao.nao.wgpu.web-ui

# Review Prompt: `web-ui-browser-polish`

You are performing a read-only cross-family code review of **`web-ui-browser-polish`** in `/Users/sto/workspace/datomworld-web-ui-polish` (branch `feat/web-ui-browser-polish`, authored by `codex` / `gpt-6.2-sol`, thread `01a2c731-331f-7063-9b09-cbe9e333c7b7`).

This change addresses the 5 optional MINOR findings from your earlier review (`collab/dao-star/1798612335000-reviewer-wgpu-web-ui-host.qwen4-max.findings.md`).

## Files to Read
1. `collab/dao-star/1798638150000-engineer-web-ui-browser-polish.prompt.md`
2. `src/cljs/dao/nao/wgpu/web_ui.cljs`
3. `test/dao/nao/wgpu/web_ui_test.cljs`

## Checklist
1. **MINOR-1:** Does `flush-frame!` cleanly roll back `:surface-configured?` and `:active-resources` on backend submit error so the next frame reconfigures and recovers without releasing un-submitted resources?
2. **MINOR-2:** Does clicking a non-focusable area emit a canonical `:dao.gui/blur` `:focus-commit` and cancel IME preedit, and does `ingest-ui-snapshot` cancel IME when `:dao.gui/focus` changes?
3. **MINOR-3:** Does `pointerup` match `:pointer-id` and prevent secondary pointer interference?
4. **MINOR-4:** Does `:input` refuse/no-op `:text-commit` when the target node is not `:editable?`?
5. **MINOR-5:** Does `mount-web-ui!` / `unmount-web-ui!` handle `<canvas tabindex>`, optional hidden `<input>` IME shim (compatible with mock canvases without a DOM document), `.preventDefault` on consumed Tab/Arrow/wheel events, and non-passive wheel listener registration + matching removal on unmount?
6. **Purity & Scope:** Core state machine stays 100% pure (zero `array-map`, zero global mutable state); only `web_ui.cljs` and `web_ui_test.cljs` modified. (Orchestrator independently verified 31 tests / 410 assertions / 0 failures on Node CLJS and `git diff --check` clean.)

## Output
Emit structured findings and an explicit verdict (`CONFIRM: CLEAN` or `REQUEST_CHANGES`) directly to stdout without waiting for human input.
