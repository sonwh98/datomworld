Created-GMT: 2026-12-10 12:12:00 GMT
Created-Local: 2026-12-10 19:12:00 +07
Coding-Agent: agy
Session-ID: pending
# Task: Resolve `dao.postgraphics` v10 Phase 3 Architect Review Findings
Role: Frontend & Graphics Engineer
Implementers:
- Model: gemini-4-pro | Assigned: 2026-12-10 19:12:00 +07 | Status: active | Rationale: codex cooldown / cross-family pairing with GLM-5.4 Architect

## Working Tree & Constraints
- Work ONLY in `/Users/sto/workspace/wt-postgraphics-v10-p3` (branch `feat/postgraphics-v10-phase3`, uncommitted Phase 3 diff on top of `45c383bb`).
- Do NOT modify `/Users/sto/workspace/datomworld` (`master`), and do NOT commit.
- Read first: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796902300000-architect-postgraphics-v10-phase3-review.glm-5.4.findings.md` and `/Users/sto/workspace/wt-postgraphics-v10-p3/docs/design/dao.postgraphics.v10.md` (§2.5.1, §4, §7).

## Required Fixes

### 1. MAJOR-1 (`src/cljs/dao/postgraphics/web.cljs:69,86`, `web/gpu/*`, `web/canvas.cljs`, `flutter.cljd`): Honest Phase 3 Capability Implementation & Whole-Frame Refusal
Make every backend's advertised capabilities and `frame-supported?` checks 100% honest:
- **WebGPU (`web/gpu`, `web/wgsl.cljs`, `web/pipeline.cljs`, `web/gpu/{resources,draw}.cljs`, `web.cljs`):**
  - Per `v10.md` §2.5.1, WebGPU advertises `:stencil-clip true`, `:instanced-2d true` (and add `:mesh-2d true` if checked in `frame-supported?`).
  - Implement WebGPU support for:
    1) `:draw/mesh-2d` (upload `Uint16`/`Uint32` index buffer cleanly with 2B pad when needed, bind vertex+index buffer, call `drawIndexed`),
    2) `:instanced-2d` (port `INSTANCED_2D` WGSL shader + `@group(1)` storage instance buffer offset binding per chunk + `draw(6, count)` / `drawIndexed(idxCount, count)`),
    3) `:stencil-clip` (`Depth24PlusStencil8` chain attachment when `:stencil-clips` / stencil ops appear, `fs_stencil` `kind 16`, `setStencilReference`, push/draw/pop `stencilFront`/`stencilBack` `increment-clamp`/`equal`/`decrement-clamp`).
  - Add WebGPU mock-device tests in `test/dao/postgraphics/web/gpu_test.cljs` covering `:draw/mesh-2d`, `:instances`, and `:stencil-clip` execution (verifying `setStencilReference`, `depth24plus-stencil8`, `drawIndexed`, and storage instance chunk binds!).
- **Canvas2D fallback (`src/cljs/dao/postgraphics/web/canvas.cljs`, `src/cljs/dao/postgraphics/web.cljs:86`):**
  - Implement real Canvas2D path clipping (`beginPath` + polygon/oriented-rect path + `.clip`) for `:stencil-clips` (so `:stencil-clip true` in §2.5.1 holds honestly!), AND implement `.lineJoin`, `.lineCap`, `.miterLimit`, `.setLineDash`, `:stroke-dash-offset` (`.lineDashOffset`), and `:fill-rule "evenodd"` in Canvas2D `paint-2d-draw!`.
  - Refuse `:draw/mesh-2d` and `:instances` cleanly upfront via `frame-supported?` (`:mesh-2d false`, `:instanced-2d false` in `canvas2d-capabilities`, plus explicit unsupported refusal if Canvas2D receives `:draw/mesh-2d`), and add tests in `test/dao/postgraphics/web_test.cljs` and `test/dao/postgraphics/web/canvas_test.cljs` asserting `:wgpu/unsupported` for `:draw/mesh-2d` and `:instances` on Canvas2D, plus verifying Canvas2D stroke styling / polygon clip!
- **Flutter (`src/cljd/dao/postgraphics/flutter.cljd` & `test/dao/postgraphics/flutter_test.cljc`):**
  - Check `flutter.cljd`'s capability map and `frame-supported?`: refuse `:draw/mesh-2d` (`:mesh-2d false`), `:instances` (`:instanced-2d false`), `:stencil-clip false` (`:clip/push-path`, `:clip/push-oriented-rect`), AND refuse unimplemented `:stroke-dash`/`:stroke-join`/`:stroke-cap`/`:miter-limit`/`:fill-rule :evenodd` explicitly (or implement them if trivial via Flutter `Paint`/`Path.fillType`, while still refusing `:draw/mesh-2d`/`:instances`/`:stencil-clip` cleanly!). Add assertions in `test/dao/postgraphics/flutter_test.cljc`.

### 2. MAJOR-2 (`src/cljc/dao/postgraphics/path.cljc:714` & `lowering.cljc:445-465`): Terminate Dash Walker on Arbitrarily Small Intervals
- Ensure `dash-subpath` NEVER enters an infinite loop or O(length / period) explosion on valid tiny dash intervals like `:stroke-dash [1e-13 1e-13]`:
  - Either enforce a sensible minimum dash interval/period in `check-stroke-style!` / `compile-dash-pattern` (e.g., total period `>= 1e-6`, OR floor sub-threshold intervals to `0.0` with total period `>= 1e-6` rejection) AND compute whole-period skips directly in `dash-subpath` arithmetic so tiny valid periods (`1e-5` on `1e6` length or huge offsets) don't loop millions of times (`O(1)` modulo skip when `seg-len > total-dash-len`? Note: if `total-dash-len` is tiny relative to `seg-len` with many sub-pixel dashes, check exact clamping/minimum period so stroke expansion doesn't emit millions of quads either — e.g. reject or enforce minimum total dash period if `(/ seg-len total-period)` or `(>= total-period 1e-4)` or document exact invariant cleanly without breaking any existing `path_test.cljc`!). Wait — check `path_test.cljc` first so no existing tiny dash test breaks, and add a dedicated termination test (e.g. `:stroke-dash [1e-13 1e-13]` rejected or terminating cleanly in milliseconds without hanging!).

### 3. Clean MINORs & NIT
1. **MINOR (`src/cljc/dao/postgraphics/wgpu_renderer.cljc:54`):**
   - In `frame-supported?`, treat absent layout-2-only capability flags (`:stencil-clip`, `:instanced-2d`, `:msdf-glyph`, `:mesh-2d`, `:write-texture-region`, `:mesh-3d-lit`, `:mesh-3d-shadowed`, `:layout-2-post`, `:lru-eviction`) as unsupported (`false`) unless `:version >= 2` / layout-2 profile (or explicitly present as `true`), so a layout-1 host emits clean `{:event :wgpu/unsupported :capability :stencil-clip ...}` rather than `"Unknown opcode"`. Note: check existing `wgpu_renderer_test.cljc` to ensure all legacy layout-2 mock/unit fixtures that expect support still pass (e.g. default `mock-wgpu` layout-2 caps advertise them `true`, or check `(= 1 (:version caps))`!).
2. **MINOR (`test/dao/postgraphics/wgpu_renderer_test.cljc:3141`):**
   - Add the owed §7 Phase 3 assertions:
     a) `:destroying-batch` failure-order test (covering the carried MINOR fix)
     b) `:draw/mesh-2d` `Uint16` at **exactly 65,535 vertices** (and `65,536` `Uint32`)
     c) `:fill-rule :evenodd` thin-feature recovery (`thin-quads`)
     d) closed dashed seam with `> 1` piece
     e) layout-1 host refusal of Phase 3 stencil/instanced ops with `:wgpu/unsupported`
     f) portable-encoded (from `wgpu-renderer`/`lowering`) stencil or instancing frame executed end-to-end against `native/jolt-wgpu` (e.g. in `wgpu_dispatch_check.jolt` on Metal) or tested through the encoder.
3. **MINOR (`tools/jolt-wgpu-build.sh:19,61`, `bb.edn:7`, `native/jolt-wgpu/README.md`):**
   - Update stale `18` / `22` export counts to `22` / `26`, add a `--layout-2` build option/target (or `libjolt_wgpu_layout2.dylib` alongside default), and add a `bb` task or document `wgpu_dispatch_check.jolt` if minimal (note: avoid touching `bb.edn` if it triggers huge repo-wide `bb test:changed` exit-2; actually `bb.edn` is a wide-trigger in `affected.clj`! Wait: check `docs/agents/build-n-test.md:97`! DO NOT touch `bb.edn` if it causes wide exit-2 unless needed, OR update `tools/jolt-wgpu-build.sh` and `native/jolt-wgpu/README.md` only and note `bb.edn` cleanly! Even better: update `tools/jolt-wgpu-build.sh` + `native/jolt-wgpu/README.md` without breaking `bb.edn`!).
4. **NIT (`src/cljc/dao/postgraphics/mock_wgpu.cljc:236`):**
   - Check `:instance-count` matches bound storage header `:count` on kind 4 draws, and reject `:instances` on non-instance draw kinds.

## Tri-Host Portability & Verification
- Maintain strict `.cljc` portability (`no case on sets`, `:cljd` first in reader conditionals, `trace/edn-compare` on heterogeneous `sort-by`).
- Run AFTER final edits & `cljstyle fix`:
  1. `cljstyle check` & `git diff --check`
  2. `clj -M:kondo --lint` on all modified `.cljc`/`.cljs`/`.jolt` files (0 errors)
  3. Clojure JVM: `clojure -M:test -r 'dao\.postgraphics\..*'`
  4. CLJS: `bb deps:npm && bb test:changed:cljs`
  5. Rust & Metal: `bb probe:jolt-wgpu` and `cd native/jolt-wgpu && cargo test --offline --features layout-2`
  6. Jolt: `JOLT_WGPU_LIBRARY=... jolt -Srepro -M:jolt test/dao/postgraphics/wgpu_dispatch_check.jolt` and `jolt -Srepro -M:jolt:jolt-test -e ...` on `dao.postgraphics.{binary,path,lowering,terminal,terminal-async-accounting,wgpu-renderer,wgsl}-test` (clean up untracked `.jolt/cpcache/*` afterward).
- Report exact file changes and exact test outputs/counts. Do NOT commit.
