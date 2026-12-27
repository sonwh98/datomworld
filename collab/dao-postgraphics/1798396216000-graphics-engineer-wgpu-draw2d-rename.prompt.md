Created-GMT: 2026-12-27 18:30:16 GMT
Created-Local: 2026-12-28 01:30:16 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)

# Task: Rename `yang.postgraphics.wgpu.ui` → `yang.postgraphics.wgpu.draw2d` (and `shaders.ui` → `shaders.draw2d`)

Role: Graphics Engineer

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-28 01:30:16 +07 | Status: active | Rationale: Clean mechanical rename of 2D lowering submodule & shader namespace (`ui` → `draw2d`) with zero legacy shims before Phase B.

## Owner Instruction

The Owner selected `draw2d` to replace the overly generic `yang.postgraphics.wgpu.ui` name (UI semantics belong in `dao.gui`/`yang.gui`; this submodule lowers 2D screen-space path/vector/clip/blend geometry).

## Working Directory & Scope

Work strictly inside `/Users/sto/workspace/datomworld-wgpu-draw2d` (branch `refactor/wgpu-draw2d` off `master@230b4b897`). Do **NOT** run `git commit`, `git push`, or `git merge`. Do **NOT** touch `native/jolt-wgpu/`.

## Requirements

1. Use `git mv` (zero backward-compatibility shims):
   - `src/cljc/yang/postgraphics/wgpu/ui.cljc` → `src/cljc/yang/postgraphics/wgpu/draw2d.cljc` (`ns yang.postgraphics.wgpu.draw2d`)
   - `src/cljc/yang/postgraphics/wgpu/shaders/ui.cljc` → `src/cljc/yang/postgraphics/wgpu/shaders/draw2d.cljc` (`ns yang.postgraphics.wgpu.shaders.draw2d`)
   - `test/yang/postgraphics/wgpu/ui_test.cljc` → `test/yang/postgraphics/wgpu/draw2d_test.cljc` (`ns yang.postgraphics.wgpu.draw2d-test`)
2. Update all callers, tests, and docs (verify with `git grep`):
   - `src/cljc/yang/postgraphics/wgpu.cljc`
   - `test/yang/postgraphics/wgpu/gui_composition_test.cljc`
   - `test/dao/postgraphics/p1_fixture.cljc`
   - `test/yang/postgraphics/wgpu/srgb_transfer_test.clj`
   - `docs/design/dao.postgraphics.v11.md`
   - Any other references to `yang.postgraphics.wgpu.ui` or `yang.postgraphics.wgpu.shaders.ui` across `src/`, `test/`, `docs/design/`.
   - **Keep Layer 1 semantic keywords intact** (e.g., `:ui/group`, `:ui/image`, etc. in `dao.postgraphics` stay unchanged — this is strictly the `yang.postgraphics.wgpu.ui` / `shaders.ui` namespace rename!).
3. Verify with `git grep -n "yang\.postgraphics\.wgpu\.\(shaders\.\)\?ui"` across `src/`, `test/`, `docs/design/` that zero stale references remain.

## Verification (Foreground Only)

Run and report exact outputs:
- `clojure -M:test -n yang.postgraphics.wgpu.draw2d-test -n yang.postgraphics.wgpu.gui-composition-test -n yang.postgraphics.wgpu.srgb-transfer-test -n yang.postgraphics.wgpu-test`
- `git diff --check` and `git status --short`

Begin your final response with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: codex
Session-ID: <exact thread_id if known>
```
