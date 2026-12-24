# U7 held at GUI overlay placement

Keep the baseline at `ea2c05241`. The feature branch contains geometry commit `769044902` and incomplete trial `eb7e5255`. Do not merge. All 31 retirement paths remain.

## Stop condition

`clojure -M:test -n dao.gui.compiler-world-test -n dao.gui.compiler-test` passed on the aligned compiler.

```text
Ran 57 tests containing 388 assertions.
0 failures, 0 errors.
```

I changed compile-ui to return a World and separated measured layout from emission. Five assertions failed after migrating the flat output tests. I revised the clip checks to verify parent transforms and local rectangles and tried to account for the overlay parent translation. The rerun failed as follows.

```text
Loading initial Timbre config from: :default

Running tests in #{"test"}

Testing dao.gui.compiler-test

FAIL in (overlay-anchor-shifts-with-layout-placement) (compiler_test.clj:383)
an overlay called inside a layout-placed component should anchor at the placed screen position
anchor should reflect the column's placement of the overlay-emitting child
expected: (= [0 40] (reduce (partial mapv +) [0 0] (keep :translate (drop 1 result))))
  actual: (not (= [0 40] [0 80]))

Testing dao.gui.compiler-world-test

Ran 57 tests containing 388 assertions.
1 failures, 0 errors.
```

The new assertion sums translations across concatenated flow and overlay contributions. It can count a sibling outside the overlay ancestry. This does not establish a rendering regression. Trace only the overlay subtree in the emitted World on resumption. I stopped at this rerun.

## Partial gates before the hold

Stage, pipe and flow, then geometry including the constructed audit, then terminal accounting

```text
Testing dao.stream.flow-test

Testing dao.stream.pipe-test

Testing yang.postgraphics.stage-test

Ran 61 tests containing 535 assertions.
0 failures, 0 errors.
Loading initial Timbre config from: :default

Running tests in #{"test"}

Testing dao.postgraphics.constructed-audit-test

Testing dao.postgraphics.font-test

Testing dao.postgraphics.math-test

Testing dao.postgraphics.packing-test

Testing dao.postgraphics.path-test

Testing dao.postgraphics.raster-test

Ran 138 tests containing 870 assertions.
0 failures, 0 errors.
Loading initial Timbre config from: :default

Running tests in #{"test"}

Testing dao.postgraphics.terminal-async-accounting-test

Testing dao.postgraphics.terminal-test

Ran 25 tests containing 127 assertions.
0 failures, 0 errors.
```

The math test needed its EPSILON import changed as directed in the row note. Packing and raster tests are untouched.

`bb build:jolt-wgpu` passed outside the sandbox. The sorted jolt_wgpu symbol diff against exports.darwin was empty. Rust release results follow for the library, batch capability matrix and headless probe with test-readback and test-panic.

```text
    Finished `release` profile [optimized] target(s) in 0.10s
test result: ok. 15 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out; finished in 0.04s
test result: ok. 33 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out; finished in 1.54s
test result: ok. 16 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out; finished in 0.05s
```

`jolt -Srepro -M:jolt:jolt-test test/dao/nao/wgpu_batch_check.jolt` used the pinned Chez runtime and existing crypto wrapper from the stream-pipe worktree. Metal required running outside the sandbox.

```text
P3U2_JOLT_CHECK [:dao.nao.wgpu/ready :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/readback-ready :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/completed :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/presented :dao.nao.wgpu/completed :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/completed :dao.nao.wgpu/readback-ready :dao.nao.wgpu/closed]
```

`bb src/dev/cljd_agg.clj --only dao.postgraphics.flutter-test,dao.postgraphics.flutter-cljd-test,dao.postgraphics.v3-compliance-repro-test` passed after offline pub resolution changed 11 dependencies including the removed Flutter GPU package. This focused run still used the old lowering dependency.

```text
Compilation succeeded - All clear! 👌 @21:20:45
Running 3 test files in 3 shards
00:00 +16: All tests passed!
```

## Open work and audit

The trial switches native exports to batch, moves execution into replay.rs, replaces the headless probe, decouples SDL and removes Flutter GPU selection. Legacy launchers and consumers remain incompatible. Web, software projection, remaining test migrations, launcher bindings and deletion are open. No zero-hit grep or standalone rebuild claimed.

`python3 tools/u7-retirement-audit.py --audit ea2c05241 eb7e5255` refused the held tree. Gross manifest deletions are zero, 12,746 LOC and one binary below the dry run. The separate git diff includes rewrites and shows 4,930 fewer lines.

```text
Projected gross deletion: 31 files, 12746 LOC, 1 binary
Execution requires owner ratification. Dry run only. Zero files changed.
 43 files changed, 3132 insertions(+), 8062 deletions(-)
Pow ledger verified at baseline: frozen browser baseline (exempt until retirement)
Pow ledger verified at baseline: baked legacy native WGSL (deletion-class)
U7 audit failed: retirement path still present: assets/shaders/simple_mesh.shaderbundle
retirement path still present: assets/shaders/simple_mesh.shaderbundle.sha256
retirement path still present: bin/compile-shaders.sh
retirement path still present: native/jolt-wgpu/exports-legacy.darwin
retirement path still present: native/jolt-wgpu/src/cascades.wgsl
retirement path still present: native/jolt-wgpu/src/legacy.rs
retirement path still present: native/jolt-wgpu/src/mesh.wgsl
retirement path still present: native/jolt-wgpu/src/mesh_unlit.wgsl
retirement path still present: native/jolt-wgpu/src/post.wgsl
retirement path still present: native/jolt-wgpu/src/ui.wgsl
retirement path still present: src/cljc/dao/postgraphics/binary.cljc
retirement path still present: src/cljc/dao/postgraphics/lowering.cljc
retirement path still present: src/cljc/dao/postgraphics/mock_wgpu.cljc
retirement path still present: src/cljc/dao/postgraphics/validation.cljc
retirement path still present: src/cljc/dao/postgraphics/wgpu_renderer.cljc
retirement path still present: src/cljc/dao/postgraphics/wgsl.cljc
retirement path still present: src/cljd/dao/postgraphics/flutter/gpu.cljd
retirement path still present: src/cljs/dao/postgraphics/web/gpu.cljs
retirement path still present: src/cljs/dao/postgraphics/web/gpu/device.cljs
retirement path still present: src/cljs/dao/postgraphics/web/gpu/draw.cljs
retirement path still present: src/cljs/dao/postgraphics/web/gpu/lifecycle.cljs
retirement path still present: src/cljs/dao/postgraphics/web/gpu/resources.cljs
retirement path still present: src/cljs/dao/postgraphics/web/pipeline.cljs
retirement path still present: src/cljs/dao/postgraphics/web/wgsl.cljs
retirement path still present: src/jolt/dao/postgraphics/wgpu.jolt
retirement path still present: src/shaders/simple_mesh.frag
retirement path still present: src/shaders/simple_mesh.shaderbundle.json
retirement path still present: src/shaders/simple_mesh.vert
retirement path still present: test/dao/postgraphics/binary_test.cljc
retirement path still present: test/dao/postgraphics/wgpu_dispatch_check.jolt
retirement path still present: test/dao/postgraphics/wgsl_test.cljc
```

## Section 9.5

Pending the owner's Mac demo readback against the surviving path. Batch dispatch and the headless probe do not establish demo pixel identity. No Mac demo run was performed.

## HOLD-#4 resolution — overlay placement

Resolved the migrated test in `test/dao/gui/compiler_test.clj`. The expected screen origin remains [0 40]. The compiler produced the same geometry on both revisions.

I extracted `src`, `test` and `deps.edn` from `ea2c05241` with git archive and ran the two compiler suites there. The baseline passed 57 tests and 388 assertions. Before the fix, `e34525659` reproduced the single failure and measured [0 80]. I used the same input on both revisions, with empty props, snapshot and capabilities.

```clojure
[:column [:rect {:width 0 :height 40}]
 [(fn [] (compiler/overlay [:rect {:width 5 :height 5}]))]]
```

I captured the two outer calls to world-lower-ops during compile-world, then printed the World and the public compile-ui result. The diff changed only the public return type. Both World lines, printed with `(prn :world world)`, had SHA-256 `3304728c2474460d34ee48c4a731d6df3aa949cc02ac7093f31cbe71c9938693`.

| Output | ea2c05241 | e34525659 |
| --- | --- | --- |
| Measured flow | zero-width rect, push [0 40], pop | identical |
| Measured overlay | push [0 40], absolute push [0 0], 5×5 rect, pop, pop | identical |
| World ancestry | root → overlay → group-3 translated [0 40] → group-2 → shape-1 | identical |
| compile-ui | flat frame with an empty push/pop followed by an absolute [0 40] overlay | scoped World above |

The baseline test read the absolute anchor directly. In both Worlds, emit-placed-children wraps the overlay in its own translation. The empty flow group-0 is a sibling of overlay under root. The migrated assertion flattened both lists and added every translation, including the already popped group-0. The corrected test follows the overlay from root to the fixture's only rectangle and transforms its local origin using the geometry library. No production change was needed.

`clojure -M:test -n dao.gui.compiler-world-test -n dao.gui.compiler-test`

```text
Ran 57 tests containing 388 assertions.
0 failures, 0 errors.
```

`clojure -M:test -n dao.postgraphics.geometry-test`

```text
Ran 23 tests containing 139 assertions.
0 failures, 0 errors.
```

This clears HOLD #4 only. The remaining retirement work and the owner's §9.5 Mac run are still pending.

## Completion check after HOLD #4 — HOLD #5 on surviving references

Keep `ea2c05241` as the baseline. Do not merge `2acddd10f`. This section supersedes the earlier path count. All 31 manifest paths are absent. Git detects a 75% rename from lowering to Canvas because the CPU plan code moved. The GUI gate remains green.

### Failed zero-reference gate

After removal I updated the Android relay and host to the eight batch calls, removed obsolete asset attributes, and corrected the store audit path, browser label and iOS loader comment. The relay stub passed a local Clang syntax check. No Android device run or full Android host build was performed. The second scan still found 38 matches in 16 files. The W2 benchmarks depend on old record layouts, the window tests mock an obsolete renderer, and platform encoders still produce predecessor commands. These require coordinated producer and host changes. I stopped implementation and left the branch unmerged.

The scan checks exact namespace names and deleted paths in tracked code and build files. Documentation, logs, collaboration records and the manifest are excluded. For example, the surviving wgpu.terminal namespace is distinct from the removed wgpu namespace. The following reproduces the grep on a clean checkout of the implementation commit.

```sh
git grep --cached -nIP 'src/cljs/dao/postgraphics/web/gpu\.cljs|src/cljs/dao/postgraphics/web/gpu/device\.cljs|src/cljs/dao/postgraphics/web/gpu/draw\.cljs|src/cljs/dao/postgraphics/web/gpu/lifecycle\.cljs|src/cljs/dao/postgraphics/web/gpu/resources\.cljs|src/cljs/dao/postgraphics/web/pipeline\.cljs|src/cljs/dao/postgraphics/web/wgsl\.cljs|src/cljc/dao/postgraphics/wgsl\.cljc|src/cljc/dao/postgraphics/binary\.cljc|src/cljc/dao/postgraphics/wgpu_renderer\.cljc|src/cljc/dao/postgraphics/mock_wgpu\.cljc|src/cljc/dao/postgraphics/lowering\.cljc|src/cljc/dao/postgraphics/validation\.cljc|src/jolt/dao/postgraphics/wgpu\.jolt|native/jolt\-wgpu/src/legacy\.rs|native/jolt\-wgpu/exports\-legacy\.darwin|native/jolt\-wgpu/src/ui\.wgsl|native/jolt\-wgpu/src/mesh\.wgsl|native/jolt\-wgpu/src/mesh_unlit\.wgsl|native/jolt\-wgpu/src/post\.wgsl|native/jolt\-wgpu/src/cascades\.wgsl|src/cljd/dao/postgraphics/flutter/gpu\.cljd|src/shaders/simple_mesh\.frag|src/shaders/simple_mesh\.vert|src/shaders/simple_mesh\.shaderbundle\.json|assets/shaders/simple_mesh\.shaderbundle|assets/shaders/simple_mesh\.shaderbundle\.sha256|bin/compile\-shaders\.sh|test/dao/postgraphics/binary_test\.cljc|test/dao/postgraphics/wgpu_dispatch_check\.jolt|test/dao/postgraphics/wgsl_test\.cljc|(?:dao\.postgraphics\.web\.gpu|dao\.postgraphics\.web\.gpu\.device|dao\.postgraphics\.web\.gpu\.draw|dao\.postgraphics\.web\.gpu\.lifecycle|dao\.postgraphics\.web\.gpu\.resources|dao\.postgraphics\.web\.pipeline|dao\.postgraphics\.web\.wgsl|dao\.postgraphics\.wgsl|dao\.postgraphics\.binary|dao\.postgraphics\.wgpu\-renderer|dao\.postgraphics\.mock\-wgpu|dao\.postgraphics\.lowering|dao\.postgraphics\.validation|dao\.postgraphics\.wgpu|dao\.postgraphics\.flutter\.gpu|dao\.postgraphics\.binary\-test|dao\.postgraphics\.wgpu\-dispatch\-check|dao\.postgraphics\.wgsl\-test)(?![\w.-])|legacy-abi|exports-legacy\.darwin|simple_mesh\.shaderbundle|wgpu_renderer\.|mock_wgpu\.|postgraphics/web/gpu[./]|postgraphics/flutter/gpu[.]|(?:src/|include_str!\(")(?:mesh|mesh_unlit|cascades|ui|post)\.wgsl' -- . ':!collab' ':!docs' ':!*.md' ':!*.log' ':!tools/u7-retirement-manifest.json' ':!orchestrator-logs'
```

Verbatim output

```text
.w5e/e3-prod-abi.clj:1:(require (quote [dao.postgraphics.binary :as b]) (quote [dao.postgraphics.wgpu :as gpu]))
.w5e/e3-smoke.clj:1:(require (quote [dao.host.bytes :as bytes]) (quote [dao.postgraphics.binary :as b]) (quote [dao.postgraphics.wgpu :as gpu]))
.w5e/w5e-e3.clj:2:         (quote [dao.postgraphics.binary :as b])
.w5e/w5e-e3.clj:3:         (quote [dao.postgraphics.lowering :as lower])
.w5e/w5e-e3.clj:6:         (quote [dao.postgraphics.wgpu :as gpu])
bench/postgraphics/p0_w2.cljc:4:            [dao.postgraphics.binary :as b]
bench/postgraphics/p0_w2.cljc:5:            [dao.postgraphics.lowering :as lower]
bench/postgraphics/p0_w2.cljc:6:            [dao.postgraphics.mock-wgpu :as mock]
bench/postgraphics/p0_w2.cljc:7:            [dao.postgraphics.wgpu-renderer :as renderer]
bench/postgraphics/p2_w2.cljc:11:            [dao.postgraphics.binary :as binary]
bench/postgraphics/p2_w2.cljc:12:            [dao.postgraphics.wgpu-renderer :as renderer]
demo/postgraphics_input.cljc:11:            [dao.postgraphics.binary :as binary]
demo/postgraphics_input.jolt:6:    [dao.postgraphics.binary :as binary]
demo/postgraphics_input.jolt:7:    [dao.postgraphics.wgpu :as gpu]
demo/postgraphics_input_check.cljc:6:  (:require [dao.postgraphics.binary :as binary]
demo/postgraphics_input_check.cljc:10:            [dao.postgraphics.wgpu-renderer :as renderer]
demo/postgraphics_mac.jolt:5:  (:require [dao.postgraphics.wgpu :as gpu] [dao.sdl3.sdl3 :as sdl]
demo/postgraphics_mac.jolt:6:            [dao.postgraphics.binary :as binary]
demo/postgraphics_mac.jolt:8:            [dao.postgraphics.wgpu-renderer :as renderer]
test/datomworld/demo/window_resize_test.clj:3:            [dao.postgraphics.binary :as b]
test/datomworld/demo/window_resize_test.clj:8:            [dao.postgraphics.wgpu-renderer :as renderer]
test/datomworld/demo/windowed_skip_test.clj:5:            [dao.postgraphics.binary]
test/datomworld/demo/windowed_skip_test.clj:8:            [dao.postgraphics.wgpu-renderer :as renderer]
test/datomworld/demo/windowed_skip_test.clj:75:                              'lower 'dao.postgraphics.lowering
test/datomworld/demo/windowed_skip_test.clj:77:                              'renderer 'dao.postgraphics.wgpu-renderer
test/datomworld/demo/windowed_skip_test.clj:79:                              'binary 'dao.postgraphics.binary
tools/chez-android/live-encode.clj:2:         (quote [dao.postgraphics.binary :as b])
tools/chez-android/live-encode.clj:3:         (quote [dao.postgraphics.lowering :as lower])
tools/chez-android/live-encode.clj:6:         (quote [dao.postgraphics.wgpu :as gpu])
tools/earth-moon-android/render.clj:2:         (quote [dao.postgraphics.binary :as b])
tools/earth-moon-android/render.clj:3:         (quote [dao.postgraphics.lowering :as lower])
tools/earth-moon-android/render.clj:6:         (quote [dao.postgraphics.wgpu :as gpu])
tools/earth-moon-app/encode.clj:3:         '[dao.postgraphics.binary :as b] '[dao.postgraphics.lowering :as lower]
tools/earth-moon-linux/render.clj:18:         (quote [dao.postgraphics.binary :as b])
tools/earth-moon-linux/render.clj:19:         (quote [dao.postgraphics.lowering :as lower])
tools/earth-moon-linux/render.clj:22:         (quote [dao.postgraphics.wgpu :as gpu])
tools/earth-moon-windows/render.clj:3:         '[dao.postgraphics.binary :as b]
tools/earth-moon-windows/render.clj:4:         '[dao.postgraphics.lowering :as lower]
```

### Post-deletion verification

`clojure -M:test -n yang.postgraphics.stage-test -n dao.stream.pipe-test -n dao.stream.flow-test`

```text
Ran 61 tests containing 535 assertions.
0 failures, 0 errors.
```

`clojure -M:test -n dao.gui.compiler-world-test -n dao.gui.compiler-test`

```text
Ran 57 tests containing 388 assertions.
0 failures, 0 errors.
```

`clojure -M:test -n dao.postgraphics.math-test -n dao.postgraphics.packing-test -n dao.postgraphics.raster-test -n dao.postgraphics.font-test -n dao.postgraphics.path-test`

```text
Ran 137 tests containing 865 assertions.
0 failures, 0 errors.
```

`bb build:jolt-wgpu`

```text
   Compiling jolt-wgpu v0.1.0 (/Users/sto/workspace/datomworld-u7-final/native/jolt-wgpu)
    Finished `release` profile [optimized] target(s) in 6.42s
```

`"$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test test/dao/nao/wgpu_batch_check.jolt`

```text
P3U2_JOLT_CHECK [:dao.nao.wgpu/ready :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/readback-ready :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/presented :dao.nao.wgpu/completed :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/readback-ready :dao.nao.wgpu/closed]
```

`bb src/dev/cljd_agg.clj --only dao.postgraphics.flutter-test,dao.postgraphics.flutter-cljd-test,dao.postgraphics.v3-compliance-repro-test`

```text
Compilation succeeded - I like when a plan comes together! 👨‍🦳 @21:38:22
00:00 +16: All tests passed!
```

The CLJD run covered the three listed files and emitted dynamic warnings. Browser tests and other platform launchers remain unverified. The §9.5 Mac demo readback is pending the owner’s Mac run against the surviving path. No new pixel identity claim is made.

### LOC evidence

`python3 tools/u7-retirement-audit.py --dry-run ea2c05241`

```text
Projected gross deletion: 31 files, 12746 LOC, 1 binary
```

`python3 tools/u7-retirement-audit.py --audit ea2c05241 2acddd10f`

```text
Pow ledger verified at baseline: frozen browser baseline (exempt until retirement)
Pow ledger verified at baseline: baked legacy native WGSL (deletion-class)
Audited commits: ea2c052419a0a175b88d2c4b0901609003467390 -> 2acddd10f3b385ad2facfb239fd58574c2659783
Manifest deletions: 31 files, 12746 LOC, 1 binary
Changed-file LOC: 58430 before, 35476 after
Actual whole-range LOC: -22954 net (1 binary changes)
Pow ledger deletion paths absent. Native jolt-wgpu WGSL inventory empty.
```

Gross deletions matched the projection exactly. The whole range removed another 10,208 net lines through other changes. The audit ends at the implementation commit, before this findings update.

### Manifest row status

Done records the file action. A deletion does not certify migration of its callers. Partial rows identify remaining checks or work. No manifest deletion was skipped.

| Action | Path | Status |
|---|---|---|
| delete | `src/cljs/dao/postgraphics/web/gpu.cljs` | Done |
| delete | `src/cljs/dao/postgraphics/web/gpu/device.cljs` | Done |
| delete | `src/cljs/dao/postgraphics/web/gpu/draw.cljs` | Done |
| delete | `src/cljs/dao/postgraphics/web/gpu/lifecycle.cljs` | Done |
| delete | `src/cljs/dao/postgraphics/web/gpu/resources.cljs` | Done |
| delete | `src/cljs/dao/postgraphics/web/pipeline.cljs` | Done |
| delete | `src/cljs/dao/postgraphics/web/wgsl.cljs` | Done |
| delete | `src/cljc/dao/postgraphics/wgsl.cljc` | Done |
| delete | `src/cljc/dao/postgraphics/binary.cljc` | Done |
| delete | `src/cljc/dao/postgraphics/wgpu_renderer.cljc` | Done |
| delete | `src/cljc/dao/postgraphics/mock_wgpu.cljc` | Done |
| delete | `src/cljc/dao/postgraphics/lowering.cljc` | Done |
| delete | `src/cljc/dao/postgraphics/validation.cljc` | Done |
| delete | `src/jolt/dao/postgraphics/wgpu.jolt` | Done |
| delete | `native/jolt-wgpu/src/legacy.rs` | Done |
| delete | `native/jolt-wgpu/exports-legacy.darwin` | Done |
| delete | `native/jolt-wgpu/src/ui.wgsl` | Done |
| delete | `native/jolt-wgpu/src/mesh.wgsl` | Done |
| delete | `native/jolt-wgpu/src/mesh_unlit.wgsl` | Done |
| delete | `native/jolt-wgpu/src/post.wgsl` | Done |
| delete | `native/jolt-wgpu/src/cascades.wgsl` | Done |
| owner-delete | `src/cljd/dao/postgraphics/flutter/gpu.cljd` | Done |
| owner-delete | `src/shaders/simple_mesh.frag` | Done |
| owner-delete | `src/shaders/simple_mesh.vert` | Done |
| owner-delete | `src/shaders/simple_mesh.shaderbundle.json` | Done |
| owner-delete | `assets/shaders/simple_mesh.shaderbundle` | Done |
| owner-delete | `assets/shaders/simple_mesh.shaderbundle.sha256` | Done |
| owner-delete | `bin/compile-shaders.sh` | Done |
| rewrite | `native/jolt-wgpu/probes/batch_abi_capability_matrix.rs` | Done |
| rewrite | `src/cljc/dao/postgraphics/math.cljc` | Done |
| rewrite | `src/cljc/dao/postgraphics/path.cljc` | Done |
| rewrite | `src/cljc/dao/postgraphics/raster.cljc` | Done |
| rewrite | `src/cljc/dao/postgraphics/constructed.cljc` | Done |
| rewrite | `src/cljc/dao/sdl3/events.cljc` | Done |
| rewrite | `native/jolt-wgpu/src/batch/ffi.rs` | Done |
| rewrite | `native/jolt-wgpu/src/events.rs` | Done |
| rewrite | `native/jolt-wgpu/src/surface.rs` | Done |
| rewrite | `native/jolt-wgpu/probes/headless_readback.rs` | Done |
| rewrite | `native/jolt-wgpu/README.md` | Done |
| rewrite | `src/cljs/dao/postgraphics/web.cljs` | Done. Explicit batch device and default software shell. Browser run pending. |
| rewrite | `src/cljs/dao/postgraphics/web/canvas.cljs` | Done |
| rewrite | `src/cljd/dao/postgraphics/flutter.cljd` | Done |
| rewrite | `src/cljd/dao/postgraphics/flutter/canvas.cljd` | Done |
| rewrite | `src/cljd/dao/postgraphics/flutter/texture.cljd` | Done |
| rewrite | `pubspec.yaml` | Done |
| rewrite | `pubspec.lock` | Done |
| rewrite | `android/app/src/main/AndroidManifest.xml` | Done |
| rewrite | `src/jolt/dao/sdl3/sdl3.jolt` | Partial. SDL surface ownership retained. Standalone input and Mac demo callers still require the old API. |
| rewrite | `src/cljc/dao/gui/compiler.cljc` | Done |
| rewrite | `docs/design/dao.gui.v2.md` | Done |
| rewrite | `src/cljc/dao/postgraphics/terminal.cljc` | Done |
| rewrite | `native/jolt-wgpu/src/lib.rs` | Done |
| rewrite | `native/jolt-wgpu/src/context.rs` | Done |
| rewrite | `native/jolt-wgpu/src/replay.rs` | Done |
| rewrite | `native/jolt-wgpu/Cargo.toml` | Partial. Batch targets retained. Platform probe migration remains unverified. |
| rewrite | `native/jolt-wgpu/build.rs` | Done |
| test-delete | `test/dao/postgraphics/binary_test.cljc` | Done |
| test-migrate | `test/dao/postgraphics/flutter_cljd_test.cljd` | Done |
| test-migrate | `test/dao/postgraphics/flutter_test.cljd` | Done |
| test-migrate | `test/dao/postgraphics/font_test.cljc` | Done |
| test-migrate | `test/dao/postgraphics/lowering_ordered_segments_test.cljc` | Done |
| test-migrate | `test/dao/postgraphics/lowering_test.cljc` | Partial. Pure tests moved. Full effect and XR refusal correspondence remains unverified. |
| test-keep | `test/dao/postgraphics/math_test.cljc` | Done with the manifest EPSILON import change only. Assertions retained. |
| test-keep | `test/dao/postgraphics/packing_test.cljc` | Done |
| test-migrate | `test/dao/postgraphics/path_test.cljc` | Done |
| test-keep | `test/dao/postgraphics/raster_test.cljc` | Done |
| test-migrate | `test/dao/postgraphics/terminal_async_accounting_test.cljc` | Done |
| test-migrate | `test/dao/postgraphics/terminal_test.cljc` | Done. Existing cursor and transport cases retained unchanged. |
| test-migrate | `test/dao/postgraphics/v3_compliance_repro_test.cljd` | Done |
| test-migrate | `test/dao/postgraphics/w3_integration_test.cljc` | Done |
| test-migrate | `test/dao/postgraphics/w3_oracle_test.cljc` | Done |
| test-migrate | `test/dao/postgraphics/web/canvas_test.cljs` | Done. Browser run pending. |
| test-migrate | `test/dao/postgraphics/web/gpu_test.cljs` | Partial. Texture refusal checks moved. Browser coverage of GPU features remains unverified. |
| test-migrate | `test/dao/postgraphics/web_test.cljs` | Done. Browser run pending. |
| test-delete | `test/dao/postgraphics/wgpu_dispatch_check.jolt` | Done |
| test-migrate | `test/dao/postgraphics/wgpu_renderer_test.cljc` | Partial. Boundary and refusal checks moved. Case-by-case XR, external texture, MSAA and target lifecycle audit remains open. |
| test-delete | `test/dao/postgraphics/wgsl_test.cljc` | Done |

## HOLD #5 resolution attempt — blocked by the tracked-tree gate

At `dd8bac985` the unrestricted fixed-string scan returned status 0 (matches) and 582 distinct tracked files, including 545 under collab. The original 38 code matches remain open. This scan includes the binding inventory, the verbatim evidence above, and unrelated uses such as the browser capability predicate.

```sh
git grep --threads=1 -lF -e postgraphics.binary -e postgraphics.wgsl -e postgraphics.lowering -e postgraphics.validation -e postgraphics.wgpu-renderer -e postgraphics.mock-wgpu -e web/gpu -e legacy-abi -e exports-legacy.darwin -e simple_mesh.shaderbundle --
```

The first blocking contract reference is `tools/u7-retirement-manifest.json:77`. The audit reads the manifest from the after commit. Its load_manifest function requires the original source path `test/dao/postgraphics/web/gpu_test.cljs` in the set of exactly 21 tests at `2da7f24a0`. A test replacement changes the required destination only. The baseline check also requires the original filenames of the deleted browser modules.

I ran the existing audit functions with independent in-memory copies of the manifest. I removed row 77, renamed its path to web/device_test.cljs, then tried the same destination through test_replacements with the original source key. Finally I substituted web/device.cljs for the first deletion path and checked the baseline. The output was

```text
unchanged inventory accepted, literal web/gpu present: True
remove manifest test rows differ from the historical 21-file inventory
rename manifest test rows differ from the historical 21-file inventory
replace inventory accepted, literal web/gpu present: True
drop deletion inventory accepted, literal web/gpu present: True
drop deletion missing baseline paths: src/cljs/dao/postgraphics/web/device.cljs
```

The unchanged contract passed `python3 tools/u7-retirement-audit.py --audit ea2c05241 dd8bac985`.

```text
Pow ledger verified at baseline: frozen browser baseline (exempt until retirement)
Pow ledger verified at baseline: baked legacy native WGSL (deletion-class)
Audited commits: ea2c052419a0a175b88d2c4b0901609003467390 -> dd8bac98504babfb4e9e2fffed7a31314058a4c1
Manifest deletions: 31 files, 12746 LOC, 1 binary
Changed-file LOC: 58430 before, 35684 after
Actual whole-range LOC: -22746 net (1 binary changes)
Pow ledger deletion paths absent. Native jolt-wgpu WGSL inventory empty.
```

I stopped at the contract conflict before changing consumers or rerunning the runtime suites. Editing the audit to accept a different inventory, disguising the strings, or excluding records from the requested grep would not demonstrate the required result. Keep the baseline unmerged. The owner’s §9.5 Mac run remains pending.

## HOLD #5 resolution — executable consumer cutover

The orchestrator refined the scope to executable code. The reference hold clears at `bf03eb184` on `feat/u7-final-re-run`. The historical inventory and all action rows remain intact. The manifest's test_replacements map tracks four test renames and the Jolt runner uses the new names. No master or merge operation was performed.

### Scoped grep proof

The command below ran from the repository root after the implementation commit. It includes comments, strings and build inputs. The exact retired Jolt namespace is qualified to distinguish it from the surviving Yang module and terminal subnamespace.

```sh
git grep -nE 'postgraphics\.(binary|wgsl|lowering|validation|wgpu-renderer|mock-wgpu|web\.(gpu|pipeline|wgsl)|flutter\.gpu)|dao\.postgraphics\.wgpu([^[:alnum:]_.-]|$)|web/gpu|legacy-abi|legacy-headless-readback|exports-legacy\.darwin|simple_mesh\.(shaderbundle|vert|frag)|compile-shaders\.sh|postgraphics/(binary|wgsl|lowering|validation|wgpu_renderer|mock_wgpu|wgpu\.jolt|flutter/gpu)|wgpu[_-]dispatch[_-]check|jolt_wgpu_(create_[[:alnum:]_]+|destroy_[[:alnum:]_]+|write_[[:alnum:]_]+|layout_version|extension_bits|enable_extensions|device_epoch|query_capabilities|submit_frame|resize|poll|test_readback)\b' -- src test native tools ':!tools/u7-retirement-manifest.json' ':!*.md' ':!*.edn'
```

Standard output was empty (0 bytes). Git returned 1 for no matches.

```text
```

A separate scan using the deleted paths and namespaces derived from the manifest also returned no matches in executable files, including the demos and benchmarks.

### Disposition of the original 38 matching lines

Each count refers to a line in the original failure list. A line with multiple imports counts once. Removal counts include imports used only by obsolete mock drivers. The replacement tests still exercise the portable behavior.

| Original file | Ported | Deleted | Reworded | Disposition |
|---|---:|---:|---:|---|
| .w5e/e3-prod-abi.clj | 0 | 1 | 0 | Superseded export probe |
| .w5e/e3-smoke.clj | 0 | 1 | 0 | Superseded dispatch probe |
| .w5e/w5e-e3.clj | 0 | 3 | 0 | Retired descriptor experiment |
| bench/postgraphics/p0_w2.cljc | 0 | 4 | 0 | Retired command layout benchmark |
| bench/postgraphics/p2_w2.cljc | 0 | 2 | 0 | Retired comparison arms, reader and task |
| demo/postgraphics_input.cljc | 1 | 0 | 0 | Shared scalar payloads and portable frame loop |
| demo/postgraphics_input.jolt | 2 | 0 | 0 | Batch program, render pass and readback |
| demo/postgraphics_input_check.cljc | 1 | 1 | 0 | SDL payloads ported, renderer stub removed |
| demo/postgraphics_mac.jolt | 0 | 3 | 0 | Retired layout-specific window demo and task. The input demo keeps live SDL and pixel checks |
| test/datomworld/demo/window_resize_test.clj | 1 | 1 | 0 | SDL fixtures ported, encoder mock removed. Verify actual resize, input deferral and frame extents |
| test/datomworld/demo/windowed_skip_test.clj | 0 | 5 | 0 | Removed native stubs and aliases. Test retry, quit, recovery, skip limits and terminal geometry directly |
| tools/chez-android/live-encode.clj | 0 | 3 | 0 | Retired wire capture |
| tools/earth-moon-android/render.clj | 3 | 0 | 0 | Shared headless Jolt driver |
| tools/earth-moon-app/encode.clj | 0 | 1 | 0 | Removed precomputed command pack and C player. Build delegates to the live Android launcher |
| tools/earth-moon-linux/render.clj | 3 | 0 | 0 | Shared headless driver, orbit checks and RGBA output |
| tools/earth-moon-windows/render.clj | 2 | 0 | 0 | Shared batch readback with JVM PNG conversion |
| Total | 13 | 25 | 0 | 38 |

Additional changes outside those 38 lines include rewording the asset conversion comment, removing unlinked predecessor probes and the Win32 layout demo, and switching the iOS build to the live launcher. The simulator registration gate now checks eight exports, initial facts and GC controls. The old fixed-record poll and pipeline readback cases are retired. The iOS launcher uses its own capture and test modes. The old frame-count option is no longer available. Windows headless capture now needs Babashka and Jolt.

### Gate results

`clojure -M:test -n yang.postgraphics.stage-test -n dao.stream.pipe-test -n dao.stream.flow-test`

```text
Ran 61 tests containing 535 assertions.
0 failures, 0 errors.
```

`clojure -M:test -n dao.gui.compiler-world-test -n dao.gui.compiler-test`

```text
Ran 57 tests containing 388 assertions.
0 failures, 0 errors.
```

`clojure -M:test -n dao.postgraphics.math-test -n dao.postgraphics.packing-test -n dao.postgraphics.raster-test -n dao.postgraphics.font-test -n dao.postgraphics.path-test`

```text
Ran 137 tests containing 865 assertions.
0 failures, 0 errors.
```

`clojure -M:test -n datomworld.demo.window-resize-test -n datomworld.demo.windowed-skip-test -n dao.postgraphics.canvas-projection-test -n dao.postgraphics.canvas-ordered-segments-test -n dao.postgraphics.batch-ownership-test`

```text
Ran 52 tests containing 263 assertions.
0 failures, 0 errors.
```

The requested JVM suites total 255 tests and 1,788 assertions. Including adjacent coverage gives 307 tests and 2,051 assertions.

`bb build:jolt-wgpu`

```text
   Compiling jolt-wgpu v0.1.0 (/Users/sto/workspace/datomworld-u7-final/native/jolt-wgpu)
    Finished `release` profile [optimized] target(s) in 3.27s
```

`"$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test test/dao/nao/wgpu_batch_check.jolt`

```text
P3U2_JOLT_CHECK [:dao.nao.wgpu/ready :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/readback-ready :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/presented :dao.nao.wgpu/completed :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/readback-ready :dao.nao.wgpu/closed]
```

Nine submissions completed with one presentation and two ready readbacks.

`bb src/dev/cljd_agg.clj --only dao.postgraphics.flutter-test,dao.postgraphics.flutter-cljd-test,dao.postgraphics.v3-compliance-repro-test`

```text
Compilation succeeded - Bravissimo! 👏 @21:49:13
00:00 +16: All tests passed!
```

`clojure -M demo/postgraphics_input_check.cljc`

```text
INPUT_GUI_DRIVER_CHECK PASS retry-exit frame-budget close
```

The first headless input pass lacked the required stencil reference. After setting it to zero, `"$JOLT_HOME/bin/jolt" -Srepro -M:jolt demo/postgraphics_input.jolt --headless --frames 2` passed.

```text
INPUT_GUI_HEADLESS frames=2 skipped=0 surface=SURF_HEADLESS sdl-polls=0 sdl-events=0 rect-moved=PASS clear-toggled=PASS pixel=PASS readback=offscreen-identical-scene avg-present-ms=1595.0
```

The new shared file helpers also passed a four-byte RGBA round trip under Jolt. Platform launchers and browser tests were not run. The input check does not establish Earth/Moon pixel identity. **§9.5 is pending the owner’s Mac run against the surviving path.**

### LOC audit

`python3 tools/u7-retirement-audit.py --audit ea2c05241 bf03eb184`

```text
Pow ledger verified at baseline: frozen browser baseline (exempt until retirement)
Pow ledger verified at baseline: baked legacy native WGSL (deletion-class)
Audited commits: ea2c052419a0a175b88d2c4b0901609003467390 -> bf03eb1842e572f493d2b92c8453a157170e8c78
Manifest deletions: 31 files, 12746 LOC, 1 binary
Changed-file LOC: 66102 before, 37257 after
Actual whole-range LOC: -28845 net (1 binary changes)
Pow ledger deletion paths absent. Native jolt-wgpu WGSL inventory empty.
```

Projected and actual gross manifest deletions match at 12,746 LOC, 31 files and one binary. The whole range removes another 16,099 net lines. This measurement ends at the code commit before this report.
