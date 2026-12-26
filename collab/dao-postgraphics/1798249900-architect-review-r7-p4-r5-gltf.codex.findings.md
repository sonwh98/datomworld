**Round-6 P1 resolved. No remaining findings.**

- `scene.cljc:2442–2446` correctly removes read-only `:revision` while preserving expected and next write revisions.
- Regression tests cover color and depth attachments through both lowering entry points.
- Independent two-frame replay confirmed all commands valid, zero refusals, and consecutive attachment revisions `[1 0] → [2 0] → [3 0]`.

**Independent JVM run:** 31 tests, 373 assertions, 0 failures, 0 errors.

No scoped regressions observed. `native/jolt-wgpu/` remains untouched against `cc1771b37`. No source files edited.

COMMIT SIGN-OFF: APPROVE