# Engineering Task — `wgsl-5`: Migrate `yang.postgraphics.wgpu.shaders.draw2d` onto `yang.wgsl`

You are acting as a **senior graphics & shaders engineer** implementing slice **`wgsl-5`** of `docs/design/yang.postgraphics.wgsl.md` in worktree `/Users/sto/workspace/datomworld-wgsl-5` (branch `feat/wgsl-5-draw2d-shaders`, base `master@3940cdbea`).

**Do NOT commit, merge, or push.** Leave all changes uncommitted in `/Users/sto/workspace/datomworld-wgsl-5` and write your findings report to:
`/Users/sto/workspace/datomworld-wgsl-5/collab/dao-postgraphics/1798633900000-graphics-engineer-wgsl-5-draw2d-shaders.gemini-4-neon-high.findings.md`

---

## Authoritative Specification & Required Reading
Read these files before writing code:
1. `/Users/sto/workspace/datomworld-wgsl-5/docs/design/yang.postgraphics.wgsl.md` — specifically **§2–§4 (`yang.wgsl` EDN grammar, library pruning, migrating existing WGSL modules)** and **§10 (`wgsl-5` deliverable & acceptance gate)**.
2. `/Users/sto/workspace/datomworld-wgsl-5/src/cljc/yang/wgsl.cljc` — inspect the exact v1 closed EDN grammar (especially `[:const ...]`, `[:struct ...]`, `[:var-decl ...]`, `[:for ...]`, `[:addr ...]`, `[:+= ...]`, `[:if ...]` with `else-if`, `[:call :vec4 ...]`, `@builtin(instance_index)`, runtime-sized `[:array :Instance]`, etc.).
3. `/Users/sto/workspace/datomworld-wgsl-5/src/cljc/yang/postgraphics/wgpu/shaders/source.cljc` and `/Users/sto/workspace/datomworld-wgsl-5/src/cljc/yang/postgraphics/wgpu/shaders/mesh_unlit.cljc` — follow the exact `wgsl-2` pattern (`draw2d-module` + `(yang.wgsl/emit ... {:library source/srgb-library})`).
4. `/Users/sto/workspace/datomworld-wgsl-5/src/cljc/yang/postgraphics/wgpu/shaders/draw2d.cljc` — the 235-line file to migrate (every single struct, binding, helper, entry point, constant, and numerical formula!).
5. `/Users/sto/workspace/datomworld-wgsl-5/test/yang/postgraphics/wgpu/draw2d_test.cljc` and `/Users/sto/workspace/datomworld-wgsl-5/test/dao/postgraphics/p1_shaders_test.cljc` — verify all downstream expectations.

---

## Authorized Files (Strict Scope)
You may ONLY create or modify:
1. **MODIFY:** `src/cljc/yang/postgraphics/wgpu/shaders/draw2d.cljc` — migrate completely onto `yang.wgsl` EDN (`draw2d-module` + `yang.wgsl/emit` with `{:library source/srgb-library}`), eliminating **100%** of raw `(str ...)` WGSL templates.
2. **NEW:** `test/yang/postgraphics/wgpu/draw2d_wgsl_test.cljc` — portable 4-runtime `.cljc` test suite (CLJ, CLJS, CLJD, Jolt) verifying all `target` × `premultiply?` variants (`{:linear :srgb-target :srgb-unorm}` × `{true false}` = 6 variants), pinned cross-runtime SHA-256 `content-hash` digests, exact struct layout & binding/entry-point metadata (`Parameters` 192 B, `Paint` 560 B, `Instance` 48 B, `Instances` header 48 B; all 11 entry points: `vs_main`, `vs_instanced`, `fs_rrect`, `fs_gradient`, `fs_paint`, `fs_glyph`, `fs_msdf`, `fs_shadow`, `fs_stencil`, `fs_fill`, `fs_image`, `fs_blur`), Chebyshev sRGB helper splicing (zero `pow(`), and a CLJ static audit verifying zero raw `(str ...)` WGSL templates in `shaders/draw2d.cljc`.
3. **REGENERATE (if needed for `p1-shaders-test`):** `test/fixtures/postgraphics/p1/hashes.edn` via `clj -Sdeps '{:aliases {:p1 {:extra-paths ["test"]}}}' -M:p1 test/fixtures/postgraphics/p1/export.clj` (verify that ONLY `"ui"` and `"ui-straight"` hashes change in `hashes.edn`, and zero `.wgsl` mesh files change!).

**Do NOT modify:** `yang/wgsl.cljc`, `shaders/source.cljc`, `shaders/mesh*.cljc`, `shaders/post.cljc`, `shaders/cascades.cljc`, `shaders/media.cljc`, `wgpu/draw2d.cljc`, or `srgb_transfer_test.clj`.

---

## Core Requirements (Design §4 & §10 `wgsl-5`)

1. **Exact Semantic & ABI Preservation:**
   - Preserve exact struct field names, types, and order:
     - `Parameters` (192 bytes): `transform: mat4x4<f32>`, `rect: vec4<f32>`, `radii: vec4<f32>`, `fill: vec4<f32>`, `stroke: vec4<f32>`, `effects: vec4<f32>`, `shadow: vec4<f32>`, `clip_rect: vec4<f32>`, `clip_radii: vec4<f32>`.
     - `Stop`: `color: vec4<f32>`, `offset: vec4<f32>`.
     - `Paint` (560 bytes): `geometry: vec4<f32>`, `mode: vec4<u32>`, `padding: vec4<f32>`, `stops: array<Stop, 16>`.
     - `Paints`: `entries: array<Paint, 2>`.
     - `Vertex`: `@location(0) position: vec3<f32>`, `@location(1) uv: vec2<f32>`, `@location(3) color: vec4<f32>`.
     - `Fragment`: `@builtin(position) position: vec4<f32>`, `@location(0) uv: vec2<f32>`, `@location(1) local: vec2<f32>`, `@location(2) color: vec4<f32>`.
     - `Instance` (48 bytes): `position_scale: vec4<f32>`, `uv_rect: vec4<f32>`, `rotation: f32`, `color: u32`, `padding: vec2<u32>`.
     - `Instances` (48-byte header + runtime-sized entries): `count: vec4<u32>`, `padding: array<vec4<u32>, 2>`, `entries: array<Instance>`.
   - Preserve exact `@group` / `@binding` numbers:
     - `[0 0]` `var<uniform> p: Parameters`
     - `[1 0]` `var atlas: texture_2d<f32>`
     - `[1 1]` `var atlas_sampler: sampler`
     - `[2 0]` `var<storage, read> paints: Paints`
     - `[3 0]` `var<storage, read> instances: Instances`
   - Preserve exact `const UI_PREMULTIPLY: bool = true|false;` (or untyped `const UI_PREMULTIPLY = true|false;` per `yang.wgsl` grammar).
   - Preserve ALL 12 entry points (`vs_main`, `vs_instanced`, `fs_rrect`, `fs_gradient`, `fs_paint`, `fs_glyph`, `fs_msdf`, `fs_shadow`, `fs_stencil`, `fs_fill`, `fs_image`, `fs_blur`) and ALL helpers (`rounded_distance`, `coverage`, `clipped`, `gradient`, `output_color`, `rectangle`, `glyph`, `normal_cdf`) with 100% identical mathematical formulas, constants (`0.000001`, `6.283185307`, `0.2316419`, Abramowitz-Stegun `normal_cdf` coefficients, `1e-6`), control flow, and `output_rgb` / `srgb_encode` / `srgb_decode` calls!
   - Note: `gradient` calls both `srgb_encode` and `srgb_decode`, so `yang.wgsl/emit` with `{:library source/srgb-library}` will splice both Chebyshev/Clenshaw helpers cleanly in topological order with zero `pow(` calls!
2. **Preserve Exact Public API:**
   - `(draw2d/emit opts)` (taking `{:keys [target premultiply?] :or {target :linear premultiply? true}}`) MUST still return the emitted WGSL string!
   - Also export `(draw2d/draw2d-module opts)` returning the pure `yang.wgsl` EDN module map so tests and tools can inspect/validate the EDN directly.
3. **Zero Raw `(str ...)` WGSL Templates:**
   - `src/cljc/yang/postgraphics/wgpu/shaders/draw2d.cljc` MUST have zero `(str ...)` WGSL templates and zero syntax-quote.
4. **4-Runtime Portability (`test/yang/postgraphics/wgpu/draw2d_wgsl_test.cljc`):**
   - No vector-constant `case`, no `re-matches` in portable sections, proper reader conditional ordering `#?(:cljd nil :clj ...)` for JVM-only static audits.
   - Pin hard-coded SHA-256 `content-hash` digests for all 6 `{:target :premultiply?}` variants so CLJ, CLJS, CLJD, and Jolt verify byte-for-byte identity!

---

## Mandatory Verification Before Finishing
1. `clj -M:kondo --lint src/cljc/yang/postgraphics/wgpu/shaders/draw2d.cljc test/yang/postgraphics/wgpu/draw2d_wgsl_test.cljc` (0 errors, 0 warnings).
2. `clj -M:test -e :slow -n yang.postgraphics.wgpu.draw2d-wgsl-test -n yang.postgraphics.wgpu.draw2d-test -n yang.postgraphics.wgpu.gui-composition-test -n dao.postgraphics.p1-shaders-test -n yang.postgraphics.wgpu.srgb-transfer-test -n yang.postgraphics.dependency-test` (0 failures, 0 errors).
3. `PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:$PATH" clojure -M:clojuredart:cljd compile yang.postgraphics.wgpu.draw2d-wgsl-test && dart test test/cljd-out/yang/postgraphics/wgpu/draw2d-wgsl-test_test.dart` (0 failures, 0 errors; restore `.flutter-plugins-dependencies` afterward).
4. `git status --short` and `git diff --stat` confirming only authorized files were modified/created.
