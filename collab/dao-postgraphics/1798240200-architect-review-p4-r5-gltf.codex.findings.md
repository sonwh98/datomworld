**P1 — Blocking**

- `src/cljc/yang/postgraphics/wgpu/scene.cljc:2477,2483,2557` — Every draw clears color and depth. The five Fox draws erase preceding geometry. Batch draws into one pass or preserve attachments across passes.
- `src/cljc/dao/gltf.cljc:1221,1484` — Animation admission accepts duplicate key times and mismatched output counts. Confirmed that an admitted two-key, one-value track throws `IndexOutOfBoundsException` during evaluation. Require strictly increasing times and path-specific output cardinality.
- `src/cljc/dao/gltf.cljc:713,941` — Admission ignores declared buffer length and semantic accessor shapes. Confirmed acceptance of a 12-byte view against a declared 4-byte buffer. Enforce declared bounds and semantic component types and arities.
- `src/cljc/dao/gltf.cljc:1797`, `src/cljc/yang/postgraphics/wgpu/scene.cljc:2275,2542–2550` — Evaluation and lowering silently discard additional primitives, lowering ignores subsequent morph targets, and default placement ignores node transforms. Preserve admitted geometry and sampled transforms or explicitly refuse unsupported configurations.

**P2 — Correctness and portability**

- `src/cljc/dao/gltf.cljc:1420,1629` — Joint accumulation drops intervening non-joint ancestors. Cubic rotation interpolation also omits quaternion normalization.
- `src/cljc/yang/postgraphics/wgpu/scene.cljc:2354` — Instance normals use the placement matrix directly, violating §3.2 under nonuniform scale. Use inverse transpose and renormalize.
- `test/dao/gltf_test.cljc:6,10,364` — JVM-only fixture branches lack preceding `:cljd` exclusions. Existing `scene.cljc:42–92` conditionals also retain reversed precedence.
- `test/dao/gltf_test.cljc:430,451` — Golden comparisons iterate actual vertex counts without asserting completeness. Lowering exercises one pose through mock replay, leaving rendered six-pose parity unverified.

**Verified:** Both JVM suites passed, 15 tests and 100 assertions. All six CPU Fox golden poses passed their configured tolerances. Prototype sharing, morph-before-skin ordering, pure fixture injection, and closed command vocabulary are present. `native/jolt-wgpu/` is untouched. CLJS and CLJD execution remain unverified. No files edited.

COMMIT SIGN-OFF: REJECT