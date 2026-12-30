I have migrated `source.cljc` and `mesh_unlit.cljc` onto `yang.wgsl` and started running `yang.postgraphics.wgpu.srgb-transfer-test` to verify the Chebyshev tables, Clenshaw recurrence parsing, and transfer bounds. Waiting for the test run to complete.
`clj-kondo` passed with 0 errors and 0 warnings across `source.cljc`, `mesh_unlit.cljc`, and `mesh_unlit_wgsl_test.cljc`. Waiting for the focused CLJ test run to finish.
Fixed the static audit test assertions in `mesh_unlit_wgsl_test.cljc` (covering all three Clenshaw keyword builders and checking parsed forms for `syntax-quote` instead of raw docstring backticks). `clj-kondo` passed with 0 errors and 0 warnings; waiting for the focused CLJ test run to complete.
All 10 focused CLJ test namespaces passed (95 tests, 2,416 assertions, 0 failures, 0 errors), and `git diff --stat` confirms only the authorized files were modified/created. Waiting for the exhaustive binary32 slow test in `srgb_transfer_test` to complete.
Completed-GMT: 2026-12-30 06:33:21 GMT
Completed-Local: 2026-12-30 13:33:21 +07
Coding-Agent: agy
Session-ID: 98e87661-d2c6-4d14-aa8c-4263c5ccae48

Slice **`wgsl-2`** is complete on branch `feat/wgsl-2-source-mesh-unlit` (no commits or pushes made).

### Changed / Created Files
- [source.cljc](file:///Users/sto/workspace/datomworld-wgsl-2/src/cljc/yang/postgraphics/wgpu/shaders/source.cljc):
  - Delegated `source/content-hash` directly to `yang.wgsl/content-hash` and removed duplicate SHA-256 code plus `clojure.string` and `dao.host.{bytes,hash,text}` imports.
  - Added pure `yang.wgsl` EDN builders (plain vector construction, zero syntax-quote): `chebyshev-fn`, `srgb-library` (`:srgb_encode_hi`, `:srgb_decode_hi`, `:srgb_encode`, `:srgb_decode`, `:linear_rgb`), `output-transfer-edn`, `mesh-bindings-edn`, and `mesh-image-edn`.
  - Preserved all existing public string exports (`srgb-functions`, `output-transfer`, `srgb-input`, `mesh-bindings`, `mesh-image`) via `yang.wgsl/emit` with zero raw `(str ...)` WGSL templates remaining.
- [mesh_unlit.cljc](file:///Users/sto/workspace/datomworld-wgsl-2/src/cljc/yang/postgraphics/wgpu/shaders/mesh_unlit.cljc):
  - Added `mesh-unlit-module` (`yang.wgsl` EDN) and migrated `emit` onto `(yang.wgsl/emit (mesh-unlit-module ...) {:library source/srgb-library})`.
  - Preserved exact public signature and string return shape across all 9 `{:target :image}` combinations, omitting unreachable `srgb_encode`/`srgb_encode_hi` when `:target` is `:linear` or `:srgb-target` and splicing reachable helpers once in topological order. Zero `(str ...)` calls remain.
- [mesh_unlit_wgsl_test.cljc](file:///Users/sto/workspace/datomworld-wgsl-2/test/yang/postgraphics/wgpu/mesh_unlit_wgsl_test.cljc):
  - New portable `.cljc` test suite covering `source/content-hash` delegation, `source.cljc` EDN and string exports, all 9 `{:target :image}` combinations with pinned cross-runtime SHA-256 digests and binding/entry-point metadata, reachable helper pruning & topological ordering, and a CLJ static audit confirming zero raw `(str ...)` WGSL templates, zero syntax-quote, and minimal imports.

### `srgb_transfer_test.clj` Status
- [srgb_transfer_test.clj](file:///Users/sto/workspace/datomworld-wgsl-2/test/yang/postgraphics/wgpu/srgb_transfer_test.clj) was kept **100% unchanged** and passed both its fast suite and exhaustive binary32 slow test:
  - Encode degree 56: greatest exact error `4.451991674912197E-6` (`0.5835` of `2^-17`); exhaustive binary32 max departure `4.971311535824363E-6` plain, `4.966529624832183E-6` fused (`≤ 4.98e-6`, `≤ 2^-17`).
  - Decode degree 8: greatest exact error `5.892382070791766E-7` (`0.0772` of `2^-17`); exhaustive binary32 max departure `7.315695427223545E-7` plain, `7.315695427223545E-7` fused (`≤ 7.4e-7`, `≤ 2^-17`).
  - Zero `pow(` calls in any sRGB transfer or emitted module.

### Verification Commands & Results
1. **clj-kondo lint (0 errors, 0 warnings):**
   ```sh
   clj -M:kondo --lint src/cljc/yang/postgraphics/wgpu/shaders/source.cljc src/cljc/yang/postgraphics/wgpu/shaders/mesh_unlit.cljc test/yang/postgraphics/wgpu/mesh_unlit_wgsl_test.cljc
   ```
   Result: `linting took 395ms, errors: 0, warnings: 0`.
2. **Standalone `mesh_unlit_wgsl_test`:**
   ```sh
   clojure -M:test -e :slow -n yang.postgraphics.wgpu.mesh-unlit-wgsl-test
   ```
   Result: `Ran 5 tests containing 240 assertions. 0 failures, 0 errors.`
3. **Focused CLJ test suite (10 namespaces):**
   ```sh
   clojure -M:test -e :slow -n yang.postgraphics.wgpu.mesh-unlit-wgsl-test -n yang.postgraphics.wgpu.srgb-transfer-test -n yang.postgraphics.wgpu-test -n yang.postgraphics.wgpu.scene-lowering-test -n yang.postgraphics.wgpu.draw2d-test -n yang.postgraphics.wgpu.media-test -n yang.postgraphics.wgpu.composer-test -n yang.postgraphics.dependency-test -n datomworld.demo.earth-moon-mac-test -n yang.wgsl-test
   ```
   Result: `Ran 95 tests containing 2416 assertions. 0 failures, 0 errors.`
4. **Exhaustive binary32 slow test (`srgb_transfer_test`):**
   ```sh
   clojure -M:test -i :slow -n yang.postgraphics.wgpu.srgb-transfer-test
   ```
   Result: `Ran 1 tests containing 4 assertions. 0 failures, 0 errors.`
5. **P1 frozen fixture check (informational):**
   ```sh
   clojure -M:test -e :slow -n dao.postgraphics.p1-shaders-test
   ```
   Result: `Ran 7 tests containing 54 assertions. 7 failures, 0 errors.` — 6 of 7 tests passed (`raw-webgpu-depth`, `cpu-mesh-color-reference`, `depth-contract`, `linear-texture-modulation`, `ui-binding-contract`, `bilateral-grid-contract`). Only `frozen-shader-content` failed against the pre-`yang.wgsl` byte snapshots in [hashes.edn](file:///Users/sto/workspace/datomworld-wgsl-2/test/fixtures/postgraphics/p1/hashes.edn) and `test/fixtures/postgraphics/p1/*.wgsl` (expected due to canonical multi-line formatting, parenthesized `(c <= vec3(...))` template-list protection, `0i` depth level literal, and dead-helper pruning in `mesh-unlit`; those fixture files are outside the authorized file list and were left untouched, and can be regenerated via [export.clj](file:///Users/sto/workspace/datomworld-wgsl-2/test/fixtures/postgraphics/p1/export.clj) when authorized).
6. **Git status & diff summary:**
   ```text
    .../yang/postgraphics/wgpu/shaders/mesh_unlit.cljc |  50 +++--
    .../yang/postgraphics/wgpu/shaders/source.cljc     | 205 ++++++++++++++-------
    2 files changed, 170 insertions(+), 85 deletions(-)
   ```
   Only the authorized files (`source.cljc`, `mesh_unlit.cljc`, and new `mesh_unlit_wgsl_test.cljc`) were modified/created.

Ready for independent cross-family review and 4-runtime + Naga verification.
