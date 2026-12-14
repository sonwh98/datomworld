# Checked graphics construction invariant

Implementation branch: `fix/i32-constructor-invariant`; implementation and test tip `1b5a7a267` (the findings commit follows it). No merge to master.

`dao.postgraphics.constructed/checked-record` derives signed field names from `binary/command-layouts`, validates `integer?` and inclusive i32 bounds, and returns the original record. Pixel conversions check their bounds before narrowing, preserving the renderer's floor and the demo's truncation. Validation errors use `:dao.postgraphics/reason :validation-failure` and identify producer, operation, field or row/component, expected representation, value and runtime type. The binary encoder remains independent and strict.

Inventory: the production source scan found five literal signed command builders: renderer draw scissor, stencil scissor and indexed draw, and demo scissor and indexed draw. All use the constructor. A JVM source audit checks these literal builders and future literals of the same form. The renderer validates text, 2D indexed, image, post, 3D and stencil Packed12F rows as consumed on cache miss. The shared `packing/pack-vertex-floats!` also validates its completed rows for the direct demo, Flutter and web mesh paths. Fractional components are retained. The separate web 2D draw backend does not build binary command records.

## Verification

- Jupiter JVM: path, renderer and demo namespaces together, twice, 153 tests / 52,675 assertions, 0 failures and 0 errors per run at `ca07ad273`. The following test-only commit gates JVM/Node fault injection from Dart; the focused JVM fault-injection test passed again (4 assertions).
- Shiva Node at `1b5a7a267`: the same three namespaces, 153 tests / 52,675 assertions, 0 failures and 0 errors. The test bundle was compiled with `:autorun false` and selected via `--test`.
- Jupiter source audit: 1 test / 5 assertions, 0 failures or errors. Kondo: 0 errors, 0 warnings; one pre-existing informational redundant multiplication notice.
- Direct portable tests cover signed endpoints, negative vertex offset, both overflow directions, missing and fractional values, integer-valued doubles where distinct, fractional UVs, an appended map and a map in a component slot, and diagnostic locations. Existing producer tests preserve decoded scissor, UV and deterministic wire bytes. Renderer fault injection exercises both malformed row shapes on JVM and Node; ClojureDart lacks `with-redefs`, so Dart covers these malformed rows through the shared direct constructor tests, plus actual renderer and demo production paths.
- Initial Dart compile exposed an unsupported `type` symbol; diagnostic formatting now uses Dart `runtimeType`. An initial test-only Dart compile exposed unsupported `with-redefs`; the host-specific injection test is gated as above.

- Shiva Dart at `1b5a7a267`: `bb src/dev/cljd_agg.clj --only` ran each requested namespace separately, twice. Both rounds: `dao.postgraphics.path-test` 23 passed; `dao.postgraphics.wgpu-renderer-test` 118 passed; `datomworld.demo.earth-moon-mac-test` 11 passed; all 0 failures. Logs are under `~/ci/i32-constructor-invariant/target/i32-gate/` on Shiva.
