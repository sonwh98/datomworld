Completed-GMT: 2026-12-29 23:16:09 GMT  
Completed-Local: 2026-12-30 06:16:09 +07  
Coding-Agent: codex (gpt-6.2-sol)  
Session-ID: `01a2c407-eb64-71d3-9bfd-449c09941b96`

I independently reran the JVM integration and WGPU stream tests. All **26 tests and 888 assertions passed**. Three targeted probes reproduced gaps in R1 items 1–3.

1. **MAJOR — Item 1: Malformed indexes still throw before delegation.** A root with `:rows :bad`, `:ticks 1`, and `:stride 1` under `:capacity 32` throws `ClassCastException` in both `window` arities and in `update-extent`. The capacity guard compares `:rows` before the shallow node validator checks its type. Validate the node fields before comparing them, and add this case to the malformed-index fixtures. The original zero-capacity loop is guarded. [src/cljc/dao/gui/layout.cljc:1585](/Users/sto/workspace/datomworld-star3-2f/src/cljc/dao/gui/layout.cljc:1585)

2. **MAJOR — Item 2: Same-origin text still takes the first matching baseline.** For the same 14-point `"Hi"` node and two self-consistent entries at the same origin, reversing the entries changed the emitted baseline from `24` to `12`. The matcher validates ascent against the sidecar’s own ascent, and its in-order branch bypasses ambiguity detection. Bind the placement to a verified draw occurrence and use the unsnapped fallback when identity is ambiguous. Add a repeated-text fixture with identical origins and reversed entries. [src/cljc/yang/postgraphics/wgpu/draw2d.cljc:3796](/Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc:3796) · [src/cljc/yang/postgraphics/wgpu/draw2d.cljc:3838](/Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc:3838)

3. **MAJOR — Item 3: Caller-supplied clips remain in logical coordinates.** The nested-group fixture passes. A direct `lower-ui-node` call at `2×` with `:clip-bounds [0 0 5 5]` still returned those bounds alongside snapped geometry at `[6 6 10 10]`. A caller-provided parent clip also enters group intersection as-is. Convert caller-supplied bounds and clip transforms once at the public lowering boundary, then keep inherited clips in physical coordinates throughout traversal. [src/cljc/yang/postgraphics/wgpu/draw2d.cljc:4050](/Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc:4050) · [src/cljc/yang/postgraphics/wgpu/draw2d.cljc:4191](/Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc:4191) · [src/cljc/yang/postgraphics/wgpu/draw2d.cljc:4421](/Users/sto/workspace/datomworld-star3-2f/src/cljc/yang/postgraphics/wgpu/draw2d.cljc:4421)

Items 4–7 passed the JVM regressions for path scaling, integer framebuffer projection and root clipping, sidecar validation and legacy pre-cull validation, and canonical indexed `:start`. Item 8 now has pinned golden expectations and a dual-peer fixture, both passing on JVM. CLJS, CLJD, and Jolt replay remain unverified.

**REQUEST_CHANGES**