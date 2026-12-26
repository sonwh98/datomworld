**P2 — `src/cljc/dao/gltf.cljc:1018–1029`** — Mesh weight cardinality is checked against the first primitive only. Confirmed that primitives with respective morph-target counts `[1 0]` and mesh weights `[1.0]` are admitted. Require consistent morph-target counts across all primitives.

**Verified fixes**

- All five specified invalid weight cases produce the expected typed refusals.
- Unique node IDs survive both the reported collision and additional reserved fallback names.
- JVM suites passed **23 tests / 259 assertions / 0 failures / 0 errors**.

The original round-three reproductions are resolved. The remaining cross-primitive admission gap prevents full D4 sign-off. No files edited.

COMMIT SIGN-OFF: REJECT