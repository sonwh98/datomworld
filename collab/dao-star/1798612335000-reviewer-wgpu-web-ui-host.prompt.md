Created-GMT: 2026-12-30 06:32:15 GMT
Created-Local: 2026-12-30 13:32:15 +07
Coding-Agent: qwen
Session-ID: bbe87931-3dee-40f5-bcd1-ba51c3b1b79f
# Task: reviewer-wgpu-web-ui-host
Role: Code Reviewer
Implementers:
- Status-Event: 1798610082000 | Model: gpt-6.2-sol | Status: failed | Rationale: Codex hit usage limit until 4:31 PM
- Model: qwen-token-plan | Assigned: 1798612335000 | Status: active | Rationale: Cross-family read-only review of wgpu-web-host (Gemini gemini-4-neon-high + GLM-5.3 authors) after owner switched Qwen CLI to Token Plan

# Review Prompt: `wgpu-web-host` — Live Browser WebGPU UI Host (`dao.nao.wgpu.web-ui`, OD-5A)

You are reviewing an implementation of **`wgpu-web-host`** (OD-5A) in this worktree (`/Users/sto/workspace/datomworld-wgpu-web-host`, branch `feat/wgpu-web-ui-host`).

## Review Scope & Specs
Read:
1. `docs/design/dao.star.v3.md` (OD-1A `:dao.star/ui`, OD-3A bounded terminal-local ephemeral state, OD-4 `:on-demand` idle + explicit `:cadence`, OD-5A browser WebGPU live host, Layer 1 World vs GPU boundary)
2. `docs/design/dao.gui.v2.md` & `docs/design/dao.gui.event.v2.md`
3. `collab/dao-star/1798606045000-engineer-wgpu-web-ui-host.prompt.md`
4. `collab/dao-star/1798607000000-engineer-wgpu-web-ui-host-cont.glm-5.3.findings.md`
5. `src/cljs/dao/nao/wgpu/web_ui.cljs`
6. `test/dao/nao/wgpu/web_ui_test.cljs`

## Review Checklist (Check Every Item Carefully)
1. **Purity, Lifecycle & Scope:**
   - Core state machine (`init-host-state`, `ingest-ui-snapshot`, `compile-frame`, `handle-dom-event`, `tick-frame`, `next-cadence-action`) is 100% pure (zero `array-map`, zero hidden global mutable state; thin `mount-web-ui!` / `unmount-web-ui!` cleans up all listeners/timers/rAF handles idempotently).
   - Only `src/cljs/dao/nao/wgpu/web_ui.cljs` and `test/dao/nao/wgpu/web_ui_test.cljs` created.
2. **Vertical Pipeline & Layer 1 Purity:**
   - `:dao.star/ui` snapshot → `yang.gui.stage1/expand` → `yang.gui/compile` (`:dpi-scale`) → `yang.postgraphics.wgpu/lower-ui-fragment` (consuming `:physical-placements`) → `dao.nao.wgpu.web` command submission.
   - Layer 1 World remains logical and untouched; valid GPU commands (`command/valid?`) and surface reconfigure on resize/DPI changes.
3. **OD-4 Scheduling (`:on-demand` vs `:cadence`):**
   - Zero redundant frames submitted while idle in `:on-demand`; redraws on snapshot/resize/DPI/ephemeral changes; respects `:vsync` / `:hz` cadence pacing accurately.
4. **OD-3A Ephemeral vs Committed `:dao.star/input`:**
   - Hover, 120 Hz scroll offsets, and IME preedit stay bounded in terminal-local ephemeral state (no unbounded growth / subvec retention, zero `:dao.star/input` spam).
   - Discrete actions (hit-tested tap/click via `dao.postgraphics.geometry/project`, focus/blur, key actions, IME commit) emit canonical `:dao.star/input` events; keys during active IME composition do not leak as `:key-action`; disabled/canceled/moved-away pointers do not fire taps.
5. **Negative Contract & Error Degradation:**
   - Malformed snapshots, invalid DOM events, non-finite coordinates/DPI, and compile/backend failures degrade cleanly with diagnostics and never throw.
   - Independent Node/CLJS verification by orchestrator already passed: `node target/node-tests.js --test=dao.nao.wgpu.web-ui-test` → 27 tests, 331 assertions, 0 failures, 0 errors; clj-kondo 0/0; `git diff --check` clean.

## Output Format
Include header fields (`Completed-GMT`, `Completed-Local`, `Coding-Agent`, `Session-ID`). Deliver the full review report inline (do not wait for a human or attempt to write files in plan mode):
- List every finding with severity (`BLOCKER`, `MAJOR`, `MINOR`, `NIT`), exact file path & line numbers, why it matters, and the concrete fix.
- If there are zero `BLOCKER` and zero `MAJOR` findings (and any `MINOR`/`NIT` items are strictly optional), conclude explicitly with **`CONFIRM: CLEAN`**.
- Otherwise conclude with **`REQUEST_CHANGES`** and a numbered action list for the engineer.
