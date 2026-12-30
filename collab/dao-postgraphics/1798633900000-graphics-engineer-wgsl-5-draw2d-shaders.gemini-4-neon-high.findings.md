Completed-GMT: 2026-12-30 12:31:18 GMT
Completed-Local: 2026-12-30 19:31:18 +07
Coding-Agent: agy
Session-ID: 6d51e7dd-1535-4205-85fc-77d940f641f9

# Engineering Findings — `wgsl-5`: Migrate `yang.postgraphics.wgpu.shaders.draw2d` onto `yang.wgsl`

Slice **`wgsl-5`** has been implemented in worktree `/Users/sto/workspace/datomworld-wgsl-5` (branch `feat/wgsl-5-draw2d-shaders`, base `master@3940cdbea`). No commits, merges, or pushes were made, and only the 3 strictly authorized files were modified or created.

---

## 1. Changed / Created Files (Strict Scope)

1. **MODIFIED:** [draw2d.cljc](file:///Users/sto/workspace/datomworld-wgsl-5/src/cljc/yang/postgraphics/wgpu/shaders/draw2d.cljc)
   - Migrated 100% of the 2D/UI shader corpus onto pure `yang.wgsl` v1 EDN (`draw2d-decls`, exported `draw2d-module`, and `emit` delegating to `(yang.wgsl/emit (draw2d-module ...) {:library source/srgb-library})`).
   - Eliminated 100% of raw `(str ...)` WGSL templates (zero `(str ...)` calls, zero raw WGSL string literals, zero syntax-quote; minimal requires `yang.postgraphics.wgpu.shaders.source` and `yang.wgsl`).
   - Preserved the exact public API: `(draw2d/emit opts)` with `{:keys [target premultiply?] :or {target :linear premultiply? true}}` returns the canonical WGSL string, and `(draw2d/draw2d-module opts)` returns the pure `[:wgsl/module ...]` EDN form.
   - Preserved all 8 structs (`Parameters` 192 B, `Stop` 32 B, `Paint` 560 B, `Paints` 1120 B, `Vertex`, `Fragment`, `Instance` 48 B, `Instances` 48 B header + runtime-sized `array<Instance>`), all 5 bindings (`[0 0]` `p`, `[1 0]` `atlas`, `[1 1]` `atlas_sampler`, `[2 0]` `paints`, `[3 0]` `instances`), `const UI_PREMULTIPLY = true|false;`, all 8 internal helpers (`rounded_distance`, `coverage`, `clipped`, `gradient`, `output_color`, `rectangle`, `glyph`, `normal_cdf`), `output_rgb`, and all 12 entry points (`vs_main`, `vs_instanced`, `fs_rrect`, `fs_gradient`, `fs_paint`, `fs_glyph`, `fs_msdf`, `fs_shadow`, `fs_stencil`, `fs_fill`, `fs_image`, `fs_blur`) with identical mathematical formulas, constants, and control flow.
   - Explicit WGSL integer literals used for array/integer positions (`[:u32 0]` for `stops[0u]`, `[:i32 0]` / `[:i32 32]` for `clamp(i32(ceil(3.0 * sigma)), 0i, 32i)`), and `[:& [:. :instances :entries]]` for `arrayLength(&instances.entries)`.
   - Splices Chebyshev/Clenshaw `srgb_decode_hi`, `srgb_decode`, `srgb_encode_hi`, `srgb_encode` once each in deterministic topological order via `{:library source/srgb-library}`, prunes unused `linear_rgb`, and emits zero `pow(` calls.

2. **NEW:** [draw2d_wgsl_test.cljc](file:///Users/sto/workspace/datomworld-wgsl-5/test/yang/postgraphics/wgpu/draw2d_wgsl_test.cljc)
   - Portable 4-runtime `.cljc` test suite (CLJ, CLJS, CLJD, Jolt; no vector-constant `case`, no `re-matches`, proper `#?(:cljd nil :clj ...)` static audit guard and `#?(:jolt Exception :cljd Object :clj Throwable :cljs :default)` error handling).
   - Verifies all 6 `{:target :premultiply?}` variants (`{:linear :srgb-target :srgb-unorm}` × `{true false}`), default options, invalid target rejection, exact binding & 12 entry-point metadata, pinned cross-runtime SHA-256 `content-hash` digests, WGSL host-shareable struct byte sizes and field offsets (`Parameters` 192 B, `Stop` 32 B, `Paint` 560 B, `Paints` 1120 B, `Instance` 48 B, `Instances` 48 B header + runtime-sized `entries`), Chebyshev sRGB helper splicing & pruning (zero `pow(`), helper/formula/constant preservation, and a JVM static audit confirming zero `(str ...)` calls, zero raw WGSL snippets, and zero syntax-quote in `shaders/draw2d.cljc`.

3. **REGENERATED:** [hashes.edn](file:///Users/sto/workspace/datomworld-wgsl-5/test/fixtures/postgraphics/p1/hashes.edn)
   - Regenerated via `clj -Sdeps '{:aliases {:p1 {:extra-paths ["test"]}}}' -M:p1 test/fixtures/postgraphics/p1/export.clj`.
   - Verified via `git status` and `git diff` that **zero** `.wgsl` mesh files and `mesh.txt` changed, and inside `hashes.edn` **only** `"ui"` and `"ui-straight"` changed:
     - `"ui"`: `a002093a787267418743549c69df97ddd5aeca67d927298595de40818e93464a` → `4b7db669910f999f10ac93c00272c536d9c7eb037112c587a0b6fe6082fa7b72`
     - `"ui-straight"`: `d1f726a949416a012eacf1d3adbe2b5d20ae0674b5be3432579b9b168642ee99` → `c2913b511d7a1d104f386b631ba971998ae88df262364e4f038ea7f0798d4963`

---

## 2. Pinned Cross-Runtime SHA-256 `content-hash` Digests (All 6 Variants)

Verified byte-for-byte identical on both JVM (CLJ) and Dart (CLJD):

| `:target` | `:premultiply?` | SHA-256 `:content-hash` |
|---|---|---|
| `:linear` | `true` | `4b7db669910f999f10ac93c00272c536d9c7eb037112c587a0b6fe6082fa7b72` |
| `:linear` | `false` | `9e56fca9eaed74d55db99cfed6bf008be0aaf6819943289cc6dda1c6e486e7a8` |
| `:srgb-target` | `true` | `eb3e4ef218dd8366c7262fe28bf2434584d4131d5df5126fbfa9fcaf3ccd1f6b` |
| `:srgb-target` | `false` | `c2913b511d7a1d104f386b631ba971998ae88df262364e4f038ea7f0798d4963` |
| `:srgb-unorm` | `true` | `4b3cfa00c7578e22841ce0402a7f3abec606c07b97e16c4439c80e7d9d5fee4d` |
| `:srgb-unorm` | `false` | `4c0b1ae7526cee38f3ef1f6f933ed980944426261978973a9095938396e7ca77` |

---

## 3. Semantic Diff Audit (Original Raw WGSL vs. `yang.wgsl`-Emitted WGSL)

A line-by-line `diff -u` of the original raw WGSL body against the emitted WGSL confirmed zero semantic, numerical, ABI, binding, or entry-point changes. The only textual differences are canonical `yang.wgsl` formatting:
1. WGSL comments stripped (`// Packed12F...`, `// One explicit pass...`).
2. `struct Stop` and `struct Paints` expanded to canonical multi-line 4-space indentation.
3. `0.000001` formatted canonically as `1e-6` (exact same IEEE-754 AbstractFloat).
4. `if cond { ... }` formatted canonically as `if (cond) {\n    ...\n}`.
5. Comparison call arguments (`select(..., x >= 0.0)`) parenthesized as `select(..., (x >= 0.0))` per `yang.wgsl` W3C WGSL template-list discovery protection.
6. Explicit WGSL integer literals `stops[0u]` and `clamp(i32(ceil(3.0 * sigma)), 0i, 32i)`.
7. Multi-line constructor calls (`vec4(...)`, `Fragment(...)`) formatted on single lines.

---

## 4. Verification Results

1. **`clj-kondo` lint (0 errors, 0 warnings):**
   ```sh
   clojure -M:kondo --lint src/cljc/yang/postgraphics/wgpu/shaders/draw2d.cljc test/yang/postgraphics/wgpu/draw2d_wgsl_test.cljc
   ```
   Result: `linting took 774ms, errors: 0, warnings: 0`.

2. **Standalone `yang.postgraphics.wgpu.draw2d-wgsl-test` (CLJ):**
   ```sh
   clojure -M:test -e :slow -n yang.postgraphics.wgpu.draw2d-wgsl-test
   ```
   Result: `Ran 5 tests containing 192 assertions. 0 failures, 0 errors.`

3. **5-namespace CLJ test suite (`draw2d-wgsl-test`, `draw2d-test`, `gui-composition-test`, `srgb-transfer-test`, `dependency-test`):**
   ```sh
   clojure -M:test -e :slow -n yang.postgraphics.wgpu.draw2d-wgsl-test -n yang.postgraphics.wgpu.draw2d-test -n yang.postgraphics.wgpu.gui-composition-test -n yang.postgraphics.wgpu.srgb-transfer-test -n yang.postgraphics.dependency-test
   ```
   Result: `Ran 53 tests containing 2346 assertions. 0 failures, 0 errors.`

4. **ClojureDart compile & `dart test`:**
   ```sh
   PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:$PATH" clojure -M:clojuredart:cljd compile yang.postgraphics.wgpu.draw2d-wgsl-test && PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:$PATH" dart test test/cljd-out/yang/postgraphics/wgpu/draw2d-wgsl-test_test.dart && git checkout -- .flutter-plugins-dependencies
   ```
   Result: `Compilation succeeded - Bravissimo! 👏`, `+4: All tests passed!`, and `.flutter-plugins-dependencies` cleanly restored.

5. **Dependency analyzer (`clojure ./bin/analyze-deps.clj`):**
   Result: `✓ No tightly coupled clusters (SCCs size > 1)`, zero new cycles, `yang.wgsl` retains `(in:4, out:4)`.

6. **`dao.postgraphics.p1-shaders-test` (6/7 pass; 1 pre-existing raw-syntax token assertion in unauthorized test file):**
   ```sh
   clojure -M:test -e :slow -n dao.postgraphics.p1-shaders-test
   ```
   Result: `Ran 7 tests containing 54 assertions. 1 failures, 0 errors.`
   - **Passing (6/7):** `raw-webgpu-depth`, `cpu-mesh-color-reference`, `frozen-shader-content` (matches regenerated `hashes.edn`!), `depth-contract`, `linear-texture-modulation`, `bilateral-grid-contract`.
   - **Single Failure (`ui-binding-contract`, [p1_shaders_test.cljc](file:///Users/sto/workspace/datomworld-wgsl-5/test/dao/postgraphics/p1_shaders_test.cljc#L108-L117)):**
     - 10 of 11 tokens in `ui-binding-contract` pass (`@group(0) @binding(0) var<uniform> p: Parameters`, `@group(3) @binding(0) var<storage, read> instances: Instances`, `min(instances.count.x, arrayLength(&instances.entries))`, `srgb_decode(mix(srgb_encode(previous.color.rgb)`, `output_rgb(color.rgb * color.a)`, `fn fs_fill(`, `fn fs_image(`, `fn vs_instanced(`, `fn fs_msdf(`, `fn fs_stencil(`).
     - Line 112 asserts the parenthesis-less pre-`yang.wgsl` string `"if paints.entries[paint].mode.z == 1u {\n                return color;"`, whereas `yang.wgsl/format-if-tail` (`src/cljc/yang/wgsl.cljc:2999`) canonically formats all `[:if ...]` statements with parentheses: `"if (paints.entries[paint].mode.z == 1u) {\n                return color;"`.
     - Because `test/dao/postgraphics/p1_shaders_test.cljc` is **outside the strict authorized file list** (and `yang/wgsl.cljc` is explicitly forbidden to modify), `p1_shaders_test.cljc` was left untouched.
     - **Required 1-line follow-up patch** for `test/dao/postgraphics/p1_shaders_test.cljc:112` (once authorized by reviewer/orchestrator):
       ```diff
       --- a/test/dao/postgraphics/p1_shaders_test.cljc
       +++ b/test/dao/postgraphics/p1_shaders_test.cljc
       @@ -109,7 +109,7 @@
          (let [wgsl (get (into {} (fixture/corpus)) "ui")]
            (doseq [token ["@group(0) @binding(0) var<uniform> p: Parameters"
                           "@group(3) @binding(0) var<storage, read> instances: Instances"
                           "min(instances.count.x, arrayLength(&instances.entries))"
       -                   "if paints.entries[paint].mode.z == 1u {\n                return color;"
       +                   "if (paints.entries[paint].mode.z == 1u) {\n                return color;"
                           "srgb_decode(mix(srgb_encode(previous.color.rgb)"
                           "output_rgb(color.rgb * color.a)"
                           "fn fs_fill(" "fn fs_image(" "fn vs_instanced(" "fn fs_msdf(" "fn fs_stencil("]]
       ```

7. **Environment Notes (Jolt & Naga):**
   - `jolt` CLI is installed (`/opt/homebrew/bin/jolt`) and supports 2-arity `read-string`, but this worktree has no prebuilt `build/native/darwin-arm64/jolt-crypto/lib/libjolt_crypto.dylib` (`bb bootstrap:jolt`), so full Jolt test execution and native Naga / Chrome WebGPU validation remain for the multi-runtime / reviewer gate.

8. **Git Status & Diff Stat:**
   ```text
    M src/cljc/yang/postgraphics/wgpu/shaders/draw2d.cljc
    M test/fixtures/postgraphics/p1/hashes.edn
   ?? collab/dao-postgraphics/1798633900000-graphics-engineer-wgsl-5-draw2d-shaders.gemini-4-neon-high.findings.md
   ?? collab/dao-postgraphics/1798633900000-graphics-engineer-wgsl-5-draw2d-shaders.gemini-4-neon-high.stdout.log
   ?? collab/dao-postgraphics/1798633900000-graphics-engineer-wgsl-5-draw2d-shaders.prompt.md
   ?? test/yang/postgraphics/wgpu/draw2d_wgsl_test.cljc

    src/cljc/yang/postgraphics/wgpu/shaders/draw2d.cljc | 528 ++++++++++++---------
    test/fixtures/postgraphics/p1/hashes.edn            |   2 +-
    2 files changed, 312 insertions(+), 218 deletions(-)
   ```
