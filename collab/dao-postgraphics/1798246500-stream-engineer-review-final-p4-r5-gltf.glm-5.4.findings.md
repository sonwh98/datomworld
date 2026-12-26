Static review only; no builds or tests were run. I read the tree as it stands after architect r5. One finding blocks: the lowering cannot play a second frame on the same device. Admission also still has several holes. The CPU oracle and the single-frame command shapes are sound.

**P1**

1. **A second lowering on the same device is refused `:stale`.**
   - `src/cljc/yang/postgraphics/wgpu/scene.cljc:2385-2396` always emits a fresh-allocation put (`:next-revision [1 0]`, no `:generation` or `:expected-revision`) under stable ids `gltf-n<n>-p<p>/…` (`:2631`).
   - The boundary requires writes to existing resources to carry generation, expected-revision and the consecutive next-revision (`docs/design/dao.nao.wgpu.md:306-308`, `src/cljc/dao/nao/wgpu/boundary.cljc:424-428`).
   - So on frame 2 every buffer put is stale and the pass references miss: an animated asset renders once, then nothing. Attachment refs are pinned the same way (`:2399-2406`).
   - `:next-request` and `:next-generation` thread; revisions and identity do not.
   - Untested: every replay opens a fresh device (`test/dao/gltf_test.cljc:657`, `:821`). Fix: thread a versions table and add a two-frame replay test.

**P2**

2. **Generations are predicted, not resolved.**
   - Refs take `(next-gen!)` from `:generation-start` (`scene.cljc:2461-2477`). This holds only while the lowering is the epoch's sole generation-minting producer; any interleaved upload makes pass refs stale (`boundary.cljc:318`).
   - v11 §5.2 asks for symbolic resources with expected revisions and provenance keyed by plan address (`docs/design/dao.postgraphics.v11.md:372`). `composer/link` already does this (`src/cljc/yang/postgraphics/wgpu/composer.cljc:14-26`, `:68-76`, `:93-95`).
   - This lowering returns no address, correlation or derivation, so it does not fit the composer's contributor-fragment shape.

3. **Material factors bypass validation** (same class as r3's mesh-weights finding).
   - `src/cljc/dao/gltf.cljc:1288-1332` skips `emissiveFactor` and the KHR factors; projection then calls `double` on them (`:1556-1565`).
   - `##NaN` is admitted into the asset; `"bad"` throws a raw `ClassCastException` out of the non-throwing `admit`.

4. **Non-indexed primitives with vertex count not divisible by 3 are admitted.**
   - Arity is checked only for `:indices` (`gltf.cljc:1135`).
   - Lowering synthesises `(range vcount)` and draws the full count as triangle-list (`scene.cljc:2287`, `:2324`).
   - The mock accepts it; I expect a real device to reject it but did not verify.

5. **Duplicate names still collide outside nodes** (residual of r2's node fix).
   - `:mesh/id`, `:rig/id`, `:track/id` and `:material/id` come straight from `slug-keyword` (`gltf.cljc:1538`, `:1674`, `:1734`, `:1803`).
   - Two meshes named "Box" share one `:prototype` reference; `find-track` by id or name always returns the first (`:1890-1891`).

6. **`node.weights` cardinality is unchecked** (`gltf.cljc:865-868`), unlike mesh weights (`:1039`). Extra or missing weights are silently dropped.

7. **The lowering silently drops admitted appearance.**
   - It never reads `:materials` and hard-codes `:cull :back :front-face :ccw` (`scene.cljc:2494-2497`).
   - Double-sided meshes lose back faces and admitted negative-scale placements are culled inside-out.
   - No diagnostic marks the approximation (v11 §2.1.3).

8. **The `:jolt` portability claim does not hold** (`gltf.cljc:10`, `:154`).
   - `msqrt`, `msin`, `macos` and `round-f32` have no `:jolt` arm (`:110-128`, `:159-193`); Jolt matches `:clj` (as observed in the P3 U6 harness), so they hit `Math/…`.
   - The test namespace pulls JVM namespaces under `:clj` and is absent from `postgraphics-suites` (`src/dev/jolt_j2_lane.clj:142-150`).
   - Earlier rounds record no CLJS or CLJD run either.

**P3**

9. **Admission gaps that surface late or not at all.**
   - `:sparse` is ignored (`gltf.cljc:588-763`).
   - A zero-count POSITION is admitted, then rejected at pack with no node path (`scene.cljc:2276`).
   - `:matrix` is only checked for finiteness (`gltf.cljc:861-864`).
   - An unskinned node carrying `JOINTS_0` packs real joint ids against a one-element joint array, an out-of-bounds storage read (`scene.cljc:2284`, `:2441`, `:2359`).

10. **No single singularity policy.**
    - IBM and the oracle use 1e-12 (`gltf.cljc:1250`, `:541`).
    - Packing uses `approx-zero?` at 1e-6 with the untyped default reason (`scene.cljc:136-138`, `:248`, `:2195`); the shader falls back at 1e-12 (`:2372`).
    - Oracle-accepted poses with |det| in [1e-12, 1e-6) fail at lowering.

11. **Two rejection conventions.**
    - Scene `reject!` throws `:dao.postgraphics/reason` (`scene.cljc:26-33`); `admit!` throws `:dao.postgraphics/refusal` (`gltf.cljc:1840-1843`).
    - `src/cljc/dao/postgraphics/terminal.cljc:24-27` reads only the former, so typed glTF refusals collapse to `:validation-failure`. `gltf/refusal-reason` returns nil for lowering rejections (`:329-333`).

12. **Unchecked evaluation inputs.**
    - `evaluate` takes NaN or zero `:hz` and samples NaN poses (`gltf.cljc:2076-2077`).
    - `lower-gltf-scene` never checks that `evaluated` belongs to `asset`; a missing rig lowers as unskinned identity (`scene.cljc:2614-2626`).

13. **Packing and decoding edge cases.**
    - `f32-bits` emits ±Inf bits for finite doubles that round past 2^127, against its clamp comment (`scene.cljc:2103-2106`, `:2131-2133`). CLJD `round-f32` clamps where `fround` gives Infinity (`gltf.cljc:168`).
    - Malformed shapes such as `:targets [5]` crash instead of refusing (`gltf.cljc:1089-1091`).
    - The provider runs twice, in validate and again in projection (`:1783`, `:1794`).

14. **Test gaps.**
    - The 56-byte vertex pack is asserted by size only (`test/yang/postgraphics/wgpu/scene_lowering_test.cljc:33-40`), so layout/pack agreement is unpinned.
    - WGSL checks are string pins (`:179-183`).
    - "Preserves across passes" never replays a second pass (`:162-177`).

**Checked and sound (by reading):** morph-before-skinning in oracle and WGSL; inverse-transpose normals; column-major joint packing; single-pass batching; strict animation cardinality; unique node ids. Zero host ABI additions (ops limited to resource/program/pass, only portable `.cljc` touched). Layer 3 isolation holds (`dao.gltf` requires only `dao.host.bytes`; scene adds only `dao.jing`).

VERDICT: REJECT
