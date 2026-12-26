**Round-4 P2 finding resolved.** No remaining findings.

- `src/cljc/dao/gltf.cljc:1015–1042` correctly enforces consistent morph-target counts across all primitives and validates mesh weights against the shared count.
- `test/dao/gltf_test.cljc:578–601` covers all three requested regression cases.
- Additional independent probes confirmed correct handling of reversed counts, three-primitive mismatches, and shared two-target meshes.

**Independent test run:** 23 tests, 268 assertions, 0 failures, 0 errors.

No regressions observed in the scoped suites. `native/jolt-wgpu/` remains untouched against `cc1771b37`. No source files edited.

COMMIT SIGN-OFF: APPROVE