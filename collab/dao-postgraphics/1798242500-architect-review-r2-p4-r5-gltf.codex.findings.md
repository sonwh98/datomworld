### Remaining findings

- **P1** — `src/cljc/dao/gltf.cljc:1474,2018`, `src/cljc/yang/postgraphics/wgpu/scene.cljc:2629` — Duplicate node names collapse evaluated results and generate conflicting resource IDs. Reproduced with two identically named mesh nodes, yielding one evaluation entry and four mock replay refusals. Use index-backed unique identities.
- **P1** — `src/cljc/dao/gltf.cljc:678,1396` — Binary CUBICSPLINE admission infers output cardinality from buffer-view capacity. Confirmed that two keys with a declared two-element output pass validation when the view holds six elements. Isolate the legacy Fox fixture convention from strict admission.
- **P2** — `src/cljc/dao/gltf.cljc:1731,1836,2011` — Mesh-level default morph weights are discarded. Confirmed that a mesh weight of `1.0` without a node override produces unchanged vertices. Preserve mesh defaults with node and animation overrides.

### Verified fixes

Single-pass batching, attachment controls, duplicate-time rejection, ordinary output cardinality checks, declared buffer bounds, semantic accessor shapes, multiprimitive lowering, morph-count refusal, sampled unskinned transforms, intervening ancestors, cubic rotation normalization, inverse-transpose normals, and reader conditional ordering are implemented.

All six Fox poses passed CPU golden comparisons, exact vertex counts, and mock replay. Across nine JVM test namespaces, **178 tests and 1,210 assertions passed** with zero failures or errors. Native ABI remains unchanged. CLJS and CLJD execution remain unverified.

COMMIT SIGN-OFF: REJECT