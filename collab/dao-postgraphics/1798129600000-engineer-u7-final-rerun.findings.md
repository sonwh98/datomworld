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
