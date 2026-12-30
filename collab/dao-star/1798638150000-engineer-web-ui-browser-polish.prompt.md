Created-GMT: 2026-12-30 13:42:30 GMT
Created-Local: 2026-12-30 20:42:30 +07
Coding-Agent: codex
Session-ID: 01a2c731-331f-7063-9b09-cbe9e333c7b7
# Task: engineer-web-ui-browser-polish
Role: Engineer
Implementers:
- Model: gpt-6.2-sol | Assigned: 1798638150000 | Status: active | Rationale: Address the 5 optional MINOR browser-DOM & state-hardening findings from qwen4-max review of dao.nao.wgpu.web-ui

# Task: Browser-DOM & Hardening Polish for `dao.nao.wgpu.web-ui`

Address the 5 optional MINOR findings from `collab/dao-star/1798612335000-reviewer-wgpu-web-ui-host.qwen4-max.findings.md` in `/Users/sto/workspace/datomworld-web-ui-polish` (branch `feat/web-ui-browser-polish`).

## Authorized Scope
- Edit ONLY:
  - `src/cljs/dao/nao/wgpu/web_ui.cljs`
  - `test/dao/nao/wgpu/web_ui_test.cljs`
- Do NOT touch any other file.

## Requirements (All 5 MINOR Findings from `qwen4-max`)
1. **MINOR-1 — Submit failure rollback (`flush-frame!`):**
   - On backend submit `:error` in `flush-frame!`, reset `:surface-configured?` to `false` (and restore prior `:active-resources` so the next frame reconfigures the surface cleanly instead of releasing resources the GPU never received).
2. **MINOR-2 — Pointer-driven focus clear emits `:dao.gui/blur` + cancels IME:**
   - When `pointerdown` clicks a non-focusable area and clears `prev-focus` (`next-focus` nil), emit a canonical `:dao.gui/blur` `:focus-commit` input (mirroring `handle-focus-event`), alongside cancelling any in-flight IME preedit.
   - Also cancel in-flight IME preedit if `ingest-ui-snapshot`'s `:dao.gui/focus` changes away from the active preedit node.
3. **MINOR-3 — Multi-pointer isolation (`pointerup` matches `:pointer-id`):**
   - In `pointerup`, require `(= pid (:pointer-id active))` before firing a tap; ignore secondary `pointerdown` while an active pointer is already held (or track cleanly so pointer B's up never fires pointer A's tap).
4. **MINOR-4 — Guard `:input` `:text-commit` with `:editable?`:**
   - In `handle-input-event`, only emit `:text-commit` when `(get-in tree-index [:by-node-id target-node :editable?])` is truthy (refuse/no-op synthetic `:input` when a non-editable node such as a button is focused).
5. **MINOR-5 — Real-browser DOM integration prerequisites (`mount-web-ui!` / `unmount-web-ui!`):**
   - Ensure `<canvas>` has `tabindex` (set `"0"` if absent, restore/remove on unmount if we added it) so canvas can receive keyboard focus in real browsers.
   - Support an optional/automatic hidden `<input>` IME shim (e.g., when `:document` / `createElement` is available and `:ime-input` is not explicitly disabled, create/attach a hidden visually-offscreen input for `compositionstart`/`compositionupdate`/`compositionend`/`input` events and remove it cleanly on `unmount-web-ui!`, staying 100% compatible with existing mock canvases that lack a DOM document!).
   - Call `.preventDefault` on consumed `Tab` / `Arrow*` keydown and wheel events when present on the DOM event object, and register the `wheel` listener with `#js {:passive false}` so browsers allow `preventDefault` without passive-listener warnings (while passing matching capture/options on `removeEventListener` in `unmount-web-ui!`).
6. **Tests (`test/dao/nao/wgpu/web_ui_test.cljs`):**
   - Add targeted unit tests covering EVERY ONE of the 5 items above (submit failure rollback & recovery, pointer blur commit + IME cancel, multi-pointer isolation, non-editable `:input` refusal, `tabindex`/hidden IME shim/`preventDefault` + non-passive wheel listener + clean unmount).
   - Preserve 100% purity of the core state machine (zero `array-map`, zero global mutable state).

## Verification (FOREGROUND only, no backgrounding)
1. Targeted CLJS compile & run:
   - `clj -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "dao\\.nao\\.wgpu\\.web-ui-test"}'`
   - `NODE_PATH=/Users/sto/workspace/datomworld/node_modules node target/node-tests.js --test=dao.nao.wgpu.web-ui-test`
   (Do NOT leave untracked `node_modules` symlinks behind!)
2. `git diff --check` and `git status --short`.
3. Report exact test counts and summary to stdout.
