<!-- Promoted from the codex stdout log by the orchestrator. Role: graphics engineer (fixer). Model: gpt-6.2-sol. Thread: 01a26314-55cd-7963-aa67-57ca83433e0f. Subject: corrected round 2 on fix/postgraphics-v10-merge-review (Flutter light colour, bundle stamp, atlas memo, demo reuse, depth-remap doc). -->
I’ll check the Architect’s rulings and the current diff before editing. I’ll keep the deferred float-target work out and finish the Flutter stamp, atlas memo, demo assertion, and depth documentation.

The atlas regression now checks that an invalid second snapshot is rejected even when it declares the same ID and generation. The demo test also passed with byte-identical light payloads for the real scene. The Jolt dispatcher needed Metal access outside the sandbox and passed there.

The JVM and Jolt suites passed. The warmed JVM atlas probe measured 1.620, 3.849, and 11.951 ms for the three requested shapes. The full style check flagged two unchanged demo files. The files edited in this round passed the focused style check.

Completed-GMT: 2026-12-11 03:42:56 GMT  
Completed-Local: 2026-12-11 10:42:56 Asia/Ho_Chi_Minh

Implemented all four corrected-round items. The Dart lane stopped before running tests, and the required macOS Flutter-GPU evidence remains pending. All edits remain unstaged and uncommitted.

1. **Flutter light colour.** Kept the shader change and rebuilt bundle. Added a [SHA-256 source stamp](/Users/sto/workspace/wt-postgraphics-v10-mergefix/assets/shaders/simple_mesh.shaderbundle.sha256) with one digest per shader source. The Dart freshness test hashes the raw bytes of both sources and compares them with the stamp, independent of compiler-dependent bundle bytes. Added `flutter-mesh-bundle-source-stamp-is-current` alongside `flutter-mesh-linearizes-packed-light-color`. Updated v10 §6 to describe the software and GPU paths separately. The shader change is **source-verified only**. [Shader](/Users/sto/workspace/wt-postgraphics-v10-mergefix/src/shaders/simple_mesh.frag:54) · [Bundle](/Users/sto/workspace/wt-postgraphics-v10-mergefix/assets/shaders/simple_mesh.shaderbundle) · [Tests](/Users/sto/workspace/wt-postgraphics-v10-mergefix/test/dao/postgraphics/flutter_test.cljd:12) · [Spec](/Users/sto/workspace/wt-postgraphics-v10-mergefix/docs/design/dao.postgraphics.v10.md:249)
2. **Atlas validation.** The frame-local memo now stores validated objects and compares them with `identical?`. A distinct object with the same ID and generation is validated independently. If both snapshots are valid, lowering accepts both and uses their respective metrics. Added `atlas-validation-is-scoped-to-the-snapshot-object` and `repeated-text-draws-reuse-atlas-validation`. The call-count assertion passed on JVM, CLJS, and Jolt. [Implementation](/Users/sto/workspace/wt-postgraphics-v10-mergefix/src/cljc/dao/postgraphics/lowering.cljc:565) · [Tests](/Users/sto/workspace/wt-postgraphics-v10-mergefix/test/dao/postgraphics/lowering_test.cljc:1110)
3. **Demo zero-light slot.** Kept the shared packer and one zeroed slot for zero logical lights. Added `demo-scene-light-payloads-match-the-previous-packer`, which copies the previous packer into the test and compares encoded bytes for every actual scene draw. `zero-light-mesh-binds-one-dummy-slot` also passed. [Implementation](/Users/sto/workspace/wt-postgraphics-v10-mergefix/src/cljc/datomworld/demo/earth_moon_mac.cljc:36) · [Tests](/Users/sto/workspace/wt-postgraphics-v10-mergefix/test/datomworld/demo/earth_moon_mac_test.cljc:136)
4. **Native depth remap.** Documented the near-plane and depth-range effects, cited the existing 0.25 readback, and named the future `native depth contract` slice. [Spec](/Users/sto/workspace/wt-postgraphics-v10-mergefix/docs/design/dao.postgraphics.v10.md:246)

### Verification

| Check | Actual result |
|---|---|
| `git diff --check` | Passed |
| `git diff --quiet -- native/ src/cljs/dao/postgraphics/web/wgsl.cljs; echo $?` | Printed `0` |
| Requested `cljstyle check` | Exit 2 on two unchanged files, `earth_moon_runner.cljc` and `earth_moon_input.cljc`. Focused check on this round’s edited Clojure files passed. |
| Requested `clj -M:kondo --lint` | 0 errors, 4 warnings, matching baseline |
| `bb test:sub:clj dao.postgraphics` | 326 tests, 52,903 assertions, 0 failures, 0 errors |
| `bb test:sub:cljs dao.postgraphics` | 394 tests, 53,392 assertions, 0 failures, 0 errors |
| Jolt dispatcher check | Passed with Metal access. The sandboxed run found no suitable graphics adapter. |
| Jolt runner, nine requested namespaces | 255 tests, 52,538 assertions, 0 failures, 0 errors, 0 load failures |
| Mac demo JVM tests | 10 tests, 64 assertions, 0 failures, 0 errors |
| `shasum -a 256 -c assets/shaders/simple_mesh.shaderbundle.sha256` | Both sources reported `OK` |
| `bb test:sub:cljd dao.postgraphics` | Ran once, last. Exit 1 before tests. Flutter’s `update_engine_version.sh` reported `Operation not permitted` writing `bin/cache/engine.stamp.tmp.*` and `bin/cache/engine.realm`. ClojureDart then reported `Execution error at cljd.compiler/mk-live-analyzer-info (compiler.cljc:214). EOF while reading`. |

### JVM atlas cost

Each shape shared one atlas object. Current figures are medians of 31 measurements after 40 warm-up runs.

| Glyphs × text ops | Phase 4 key memo | Object-identity memo |
|---|---:|---:|
| 1,000 × 50 | 5 ms | 1.620 ms |
| 5,000 × 100 | 12 ms | 3.849 ms |
| 20,000 × 200 | 36 ms | 11.951 ms |

Float-target colour encoding, native depth-remap removal, and geometry-cache aliasing for conflicting valid atlas snapshots remain deferred. The ledger, `.jolt/`, and the unrelated formatting findings were left alone. No Metal probe or Chrome run was performed in this round.
