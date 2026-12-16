Created-GMT: 2026-12-15 11:34:33 GMT
Created-Local: 2026-12-15 18:34:33 +0700
Coding-Agent: codex
Session-ID: 01a278af-f5a9-7300-8c8f-56a0259e75eb
# Task: dao-postgraphics-v11-p1-shared-shaders-r3
Role: Graphics Engineer
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-15 18:34:33 +0700 | Status: active | Rationale: Add live windowed native macOS Metal spot-check demo (bb demo:p1-shaders-mac) and fix qwen4-max N1/N2/N3 demo findings

Worktree: `/Users/sto/workspace/datomworld-pg-v11-p1-shaders` (branch `feat/postgraphics-v11-p1-shaders`).

Read first:
- `collab/dao-postgraphics/1797325965561-reviewer-p1-shared-shaders-r2.qwen4-max.findings.md` (`N1`, `N2`, `N3`)
- `src/jolt/dao/sdl3/sdl3.jolt` (macOS `libSDL3.dylib` library search paths and Metal view/window helpers)
- `native/jolt-wgpu/Cargo.toml` and `native/jolt-wgpu/src/surface.rs` (AppKit/Metal layer handling in `wgpu = "=29.0.0"`)
- `demo/p1_shaders_demo.clj`, `demo/p1_server.mjs`, `demo/p1_scene.js`, `demo/p1_shaders.html`, `bb.edn`

## Scope (R3 — Native Windowed P1 Metal Demo + Chrome Demo N1–N3 Fixes)

### 1. Fix `qwen4-max` `N1`, `N2`, `N3` on the Chrome WebGPU Demo (`demo/p1_*`)
- **`N1` (Eliminate projection math fork):** Export `(depth/perspective 1.5 2.4 1 30 mode)` and its exact inverse from `demo/p1_shaders_demo.clj` for both `:standard` and `:reverse`, and consume them in `demo/p1_scene.js` instead of hardcoding `a`/`b` projection math in JS.
- **`N2` (Verify all preview canvases in headless smoke check):** Extend `checkPixels` in `demo/p1_scene.js` (`bb demo:p1-shaders --headless`) to read back and verify non-blank pixel counts on the AO, bloom, and cascade preview canvases in addition to the main 960x600 scene canvas (printing per-canvas non-blank counts in JSON).
- **`N3` (Right-side-up P1 glyphs):** Fix the inverted UV `v` on the "P1" glyph quad (`demo/p1_scene.js:32-35`) so the "P1" letters render right-side-up on the top-first atlas.

### 2. Add Live Windowed Native macOS Metal Spot-Check Demo (`bb demo:p1-shaders-mac`)
The owner requested a visual native macOS window (not terminal-only output) to spot-check P1's consolidated shaders directly on Metal:
- **Hard constraints (non-negotiable):**
  - Keep `native/jolt-wgpu/Cargo.lock` **100% untouched** (zero new Cargo crate dependencies; `cargo test --locked` must keep passing cleanly).
  - Keep frozen v10 sources (`native/jolt-wgpu/src/*`, `src/cljc/dao/postgraphics/*`, `src/cljs/dao/postgraphics/*`, `src/jolt/dao/postgraphics/*`) **100% untouched** (`git diff --exit-code ede6506e -- ...` stays empty).
- **Binary target & macOS windowing:**
  - Add `[[bin]] name = "p1-shaders-mac-demo" path = "probes/p1_mac_demo.rs"` to `native/jolt-wgpu/Cargo.toml` with zero extra feature flags required. Provide a clean `#[cfg(not(target_os = "macos"))]` stub so non-macOS compilation stays clean.
  - Dynamically load `libSDL3.dylib` via `dlopen` (using `libc`/Unix `dlopen`/`dlsym` FFI directly without adding crates, matching `src/jolt/dao/sdl3/sdl3.jolt` search paths + `SDL3_LIBRARY` env override), create a resizable macOS window (`SDL_CreateWindow` + `SDL_Metal_CreateView` + `SDL_Metal_GetLayer`), and wrap the `CAMetalLayer` pointer via `wgpu::SurfaceTargetUnsafe::CoreAnimationLayer` (or `RawWindowHandle` if supported cleanly by `wgpu = "=29.0.0"`). Verify how `native/jolt-wgpu/src/surface.rs` attaches `CAMetalLayer` so surface configuration & resize stay safe!
  - Wire **`bb demo:p1-shaders-mac`** in `bb.edn` (`--frames N` default unlimited until closed/Esc, `--allow-occluded` for headless/sandboxed CI runs):
    - First run `clojure` (`demo/p1_shaders_demo.clj`) to emit the live WGSL modules from current `yang.postgraphics.wgpu.shaders.*` sources (including `mesh`, `mesh-linear`, `mesh-unlit`, `post`, `cascades`, `ui`), verify all 12 hashes against `test/fixtures/postgraphics/p1/hashes.edn`, and export the live WGSL bundle + perspective matrices (`depth/perspective` from CLJC!) for the Rust binary.
    - Launch `cargo run --manifest-path native/jolt-wgpu/Cargo.toml --locked --bin p1-shaders-mac-demo -- ...` (or release binary).
- **Interactive scene & visual controls (must genuinely render P1 shared shaders):**
  - Render the rotating lit textured checkerboard knot + lit scene using the exact live-emitted `yang.postgraphics.wgpu.shaders.mesh` (`mesh-manual`, `mesh-attachment`, `mesh-linear`) and `post` (`fs_tonemap_reinhard` / `fs_bloom_extract` / `fs_blur5` / AO or cascade view or UI MSDF `ui` overlay) WGSL shaders! Keep it responsive at 60+ FPS (`PresentMode::AutoVsync` / smooth animation).
  - Keyboard controls (also printed cleanly in window title & stderr banner at launch):
    - `D`: toggle `Standard-Z (less)` vs `Reverse-Z (greater)` (rebuilding/switching the live `(depth/perspective ...)` matrix and depth compare + clear value!)
    - `O`: cycle `Manual sRGB` (`Bgra8Unorm` + `mesh-manual`) / `sRGB Attachment` (`Bgra8UnormSrgb` + `mesh-attachment`) / `Linear HDR + Reinhard` (`Rgba16Float` intermediate + `post` tonemap)
    - `Space`: pause / resume rotation
    - `Esc` or window close button: quit cleanly
  - If `--frames N` is supplied and `presented == 0` without `--allow-occluded`, exit non-zero loudly (same honesty rule as P0 `postgraphics_mac.jolt`). Under `--allow-occluded` (or when occluded in sandboxed headless runs), render offscreen / check pipeline & readback pixels and print exact `DEMO_P1_MAC frames=N presented=P skipped=S ... pixel=PASS` so the binary stays testable in sandboxed runners too!

### 3. Re-Verify Everything After Final Edit
1. CLJ: `clojure -M:test -n dao.postgraphics.wgsl-test -n dao.postgraphics.math-test -n dao.postgraphics.raster-test -n dao.postgraphics.p1-shaders-test -n dao.postgraphics.constructed-audit-test`
2. CLJD (proxy unset): `env -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY -u http_proxy -u https_proxy -u all_proxy NO_PROXY=localhost,127.0.0.1,::1 no_proxy=localhost,127.0.0.1,::1 bb src/dev/cljd_agg.clj --only dao.postgraphics.p1-shaders-test`
3. CLJS: `bb test:sub:cljs dao.postgraphics`
4. Cargo (layout 1 & layout 2, `--locked`): `cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features test-readback,test-panic` and `layout-2,test-readback,test-panic`
5. Jolt: `bb test:jolt-postgraphics`
6. Chrome demo headless: `bb demo:p1-shaders --headless` (confirm `12/12` compiled/hashed + non-blank counts on main, AO, bloom, and cascade canvases)
7. Mac native Metal demo: `bb demo:p1-shaders-mac --frames 3 --allow-occluded` (and verify `--frames 1` without `--allow-occluded` if occluded, or note presented count if live)
8. `shasum -a 256 test/fixtures/postgraphics/p1/*.wgsl`, `cljstyle check`, `clj -M:kondo --lint` (`0 errors, 0 warnings`), `git diff --check`, and `git diff --exit-code ede6506e -- native/jolt-wgpu/Cargo.lock native/jolt-wgpu/src src/cljc/dao/postgraphics src/cljs/dao/postgraphics src/jolt/dao/postgraphics`.
9. Update `collab/dao-postgraphics/1797321046236-graphics-engineer-p1-shared-shaders.findings.md` with an **R3** section documenting the N1–N3 fixes, `bb demo:p1-shaders-mac` usage/controls, and verified outputs. Do NOT commit or push.
