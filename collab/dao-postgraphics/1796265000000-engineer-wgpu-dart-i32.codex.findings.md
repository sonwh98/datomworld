# WGPU renderer Dart i32 fix

Base: `fix/wgpu-renderer-dart` at `19525163`; branch: `fix/wgpu-renderer-dart-i32`.

The baseline Dart run reproduced all three reported errors (15 passed, 3 errors). Temporary instrumentation at the command encoder reported `I32-DIAG scissor w 64 true` for each failing row: `:scissor` field `:w` is a non-integer Dart number equal to integer 64. The hypothesis about division was not the cause. `lowering/viewport` deliberately makes viewport dimensions doubles, and `wgpu-renderer/draw-records` passed those dimensions to `clamp-scissor`, which can select the double width even though the input scissor coordinates were converted to integers. The producing call now converts viewport bounds to integer pixel dimensions before clamping. The diagnostic was removed and `binary/i32` is unchanged.

Commands and return codes:

- Baseline `bb src/dev/cljd_agg.clj --only dao.postgraphics.wgpu-renderer-test`: rc=1, 15 pass, 3 errors.
- Diagnostic, same command with temporary instrumentation: rc=1, same 3 errors; each identified `scissor w` as non-integer equal to 64.
- Patched Dart run 1, same command: rc=0, 18/18 pass.
- Patched `clojure -M:test -n dao.postgraphics.wgpu-renderer-test`: rc=0, 18 tests, 280 assertions, 0 failures, 0 errors.
- `clojure -M:kondo --lint src/cljc/dao/postgraphics/wgpu_renderer.cljc`: rc=0, 0 errors, 0 warnings.
- Patched Dart run 2, same command: rc=0, 18/18 pass.
