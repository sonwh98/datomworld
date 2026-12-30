Completed-GMT: 2026-12-29 23:25:01 GMT  
Completed-Local: 2026-12-30 06:25:01 +07  
Coding-Agent: codex (gpt-6.2-sol)  
Session-ID: `01a2c407-eb64-71d3-9bfd-449c09941b96`

Verified that text and rectangle placements are indexed once during normalization. Text matching consults only the exact and wildcard buckets, and both the 100- and 200-draw fixtures passed the `≤ 2 × N` candidate-check bound. I independently reran the JVM suite. All **27 tests and 928 assertions passed**, and `git diff --check` was clean.

**MAJOR — Wildcard consumption still makes a later ambiguity decision depend on sidecar order.** I reproduced two same-origin draws, `A` then `B`, with three placements: wildcard baseline `12`, exact `A` baseline `12`, and exact `B` baseline `14`. With the wildcard first, `A` consumes it and `B` snaps to `14`. Swapping only the wildcard and exact `A` entries leaves `B` unsnapped because it sees both conflicting baselines. Keep both buckets in the ambiguity check. When all matching candidates agree on geometry, claim an exact-text entry before a wildcard. Add a two-draw regression that reverses the entries. [src/cljc/yang/postgraphics/wgpu/draw2d.cljc:3905](/Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc:3905) · [src/cljc/yang/postgraphics/wgpu/draw2d.cljc:3927](/Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc:3927)

**REQUEST_CHANGES**