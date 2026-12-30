Created-GMT: 2026-12-30 04:47:25 GMT
Created-Local: 2026-12-30 11:47:25 +07
Coding-Agent: agy
Session-ID: pending
# Task: engineer-wgpu-web-ui-host
Role: Software Engineer
Implementers:
- Model: gemini-4-neon-high | Assigned: 1798606045000 | Status: active | Rationale: Implement OD-5A live browser WebGPU UI host bridging dao.star/ui -> yang.gui -> yang.postgraphics.wgpu -> dao.nao.wgpu.web with DOM input normalization

# Engineer Prompt: `wgpu-web-host` — Live Browser WebGPU UI Host (`dao.nao.wgpu.web-ui`, OD-5A)

You are implementing **`wgpu-web-host`** (OD-5A: Browser WebGPU as the first live GPU host for `dao.star` Peer View A) in this worktree (`/Users/sto/workspace/datomworld-wgpu-web-host`, branch `feat/wgpu-web-ui-host`).

## Authoritative Specs & Existing Code (Read First)
1. `docs/design/dao.star.v3.md` (OD-1A `:dao.star/ui` snapshots, OD-3A bounded terminal-local ephemeral state, OD-4 `:on-demand` idle + explicit `:cadence`, OD-5A browser WebGPU live host, Layer 1 World vs GPU boundary)
2. `docs/design/dao.gui.v2.md` & `docs/design/dao.gui.event.v2.md` (pointer/key/wheel/IME normalization, `:dpi-scale` / `:physical-placements`, `:cadence`)
3. `src/cljs/dao/nao/wgpu/web.cljs` and `test/dao/nao/wgpu/web_test.cljs` (existing WebGPU browser terminal!)
4. `src/cljc/dao/star/ui.cljc`, `src/cljc/yang/gui/stage1.cljc`, `src/cljc/yang/gui.cljc`, `src/cljc/yang/postgraphics/wgpu.cljc`, `test/dao/star/wgpu_ui_stream_test.cljc`

## Strict File Ownership (DO NOT Touch Other Files)
You may ONLY create/edit:
- `src/cljs/dao/nao/wgpu/web_ui.cljs` (new)
- `test/dao/nao/wgpu/web_ui_test.cljs` (new)

Do NOT modify `src/cljs/dao/nao/wgpu/web.cljs`, `yang/gui*`, `yang/postgraphics/*`, `dao/star/*`, or `native/`.

## Requirements (OD-5A Browser WebGPU UI Host)
1. **Clean Separation of Pure State Machine & Thin Browser Adapter:**
   - Keep the core host state machine 100% pure and testable in Node/CLJS without a real GPU or browser DOM (`init-host-state`, `ingest-ui-snapshot`, `compile-frame`, `handle-dom-event`, `tick-frame`, `next-cadence-action`):
     - Accepts canonical `:dao.star/ui` snapshots (Stage 1 or Stage 2 Hiccup via `yang.gui.stage1/expand` → `yang.gui/compile` with `:dpi-scale` producing `{:world ... :physical-placements ...}` → `yang.postgraphics.wgpu/lower-ui-fragment` consuming `:physical-placements` → `dao.nao.wgpu.web` command/batch submission).
     - Enforces **OD-4 scheduling**: `:on-demand` idle (zero frames submitted when neither UI snapshot, terminal ephemeral state, resize/DPI, nor explicit `:cadence` requires a redraw!) + explicit `:cadence` (`:vsync` / `:hz` / animation active) when declared by the snapshot.
     - Enforces **OD-3A bounded terminal-local ephemeral state**: 120 Hz scroll offset, hover target, and IME provisional preedit live in bounded terminal-local host state (triggering cheap local redraws without spamming `:dao.star/input`), while discrete semantic actions (tap/click, key action, IME commit, focus commit) emit canonical `:dao.star/input` events onto the output `dao.stream`!
     - Normalizes browser DOM events (`pointerdown`/`pointermove`/`pointerup`/`wheel`/`keydown`/`keyup`/`compositionstart`/`compositionupdate`/`compositionend`/`input`/`focus`/`blur`/`resize` + `devicePixelRatio` changes) into canonical `dao.gui.event` / `:dao.star/input` records, performing hit-testing via `dao.postgraphics.geometry/project`!
   - Provide a thin browser mount/unmount entrypoint (`mount-web-ui!`, `unmount-web-ui!`) that attaches listeners to a `<canvas>` / `window`, drives `requestAnimationFrame` strictly per OD-4 (`:on-demand` vs `:cadence`), and submits lowered command fragments through `dao.nao.wgpu.web` (accepting an injected mock WebGPU backend for deterministic headless testing!).
2. **Zero `array-map`, Zero Hidden Global Mutable State:**
   - All host state transitions are pure functions returning `{:state ... :inputs [...] :frame ... :diagnostics [...]}`; the thin `mount-web-ui!` shell holds only the single mounted instance's lifecycle handle and cleans up all listeners on `unmount-web-ui!`.
3. **Comprehensive Node/CLJS Tests (`test/dao/nao/wgpu/web_ui_test.cljs`):**
   - Full vertical pipeline on CLJS/Node with a mock `dao.nao.wgpu.web` backend:
     - `:dao.star/ui` snapshot (including Stage 1 `:gui/border-pane` / `:gui/button` / `:gui/text-input`) → `yang.gui.stage1/expand` → `yang.gui/compile` (`:dpi-scale 1.25` & `2.0`) → `yang.postgraphics.wgpu/lower-ui-fragment` → mock WebGPU frame submission!
     - OD-4 scheduling: verify idle `:on-demand` submits 0 redundant frames on repeated `tick-frame`, redraws on snapshot/resize/ephemeral change, and ticks continuously when `:cadence` is active.
     - OD-3A ephemeral vs committed: verify pointer hover & IME preedit stay terminal-local (zero `:dao.star/input` spam, bounded eviction), while button click (hit-tested via `dao.postgraphics.geometry/project`) and IME commit emit canonical `:dao.star/input` events.
     - DPI/resize updates re-compile with new `:dpi-scale` and viewport size, preserving Layer 1 World purity.
     - Negative contract: malformed snapshots, missing/invalid DOM events, and WebGPU submission errors degrade cleanly with diagnostics and never throw.

## Verification Requirements
1. Run the CLJS/Node test for `dao.nao.wgpu.web-ui-test` (check how `test/dao/nao/wgpu/web_test.cljs` is compiled and executed in `shadow-cljs.edn` / `bb.edn` — e.g. `npx shadow-cljs compile node-tests && node target/node-tests.js --test=dao.nao.wgpu.web-ui-test` or equivalent; do NOT leave untracked build artifacts).
2. Run `git diff --check` (exit 0).
3. Include Completed-GMT, Completed-Local, Coding-Agent, Session-ID, and exact test/assertion counts.
