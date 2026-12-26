All seven fixes are present and correct in the current tree, and I found no regressions in the fix round. I read the code only; I ran nothing. The bytes I read are the ones the architect's r7 run tested: sources were last written 13:06:42, before that run.

## Fix verification

| # | Finding | Status | Evidence |
|---|---|---|---|
| 1 | P1 second frame `:stale` | **Fixed** | Existing ids now get a replacement put with `:generation`, `:expected-revision` and the next revision (`src/cljc/yang/postgraphics/wgpu/scene.cljc:2412-2427`, `:2505-2512`). The table threads across draws and back to the caller (`:2766`, `:2778-2783`, `:2812`). Writable attachments drop `:revision` and advance 1→2→3 (`:2430-2451`). Replays on one device: `test/dao/gltf_test.cljc:965-1021`, `test/yang/postgraphics/wgpu/scene_lowering_test.cljc:277-359`, `:188-235`. |
| 2 | Appearance silently dropped | **Fixed** | `:cull :none` for double-sided, `:front-face :cw` for all-negative placements, structured `:diagnostics` (`scene.cljc:2532-2541`, `:2606-2632`). Tested at `scene_lowering_test.cljc:238-274`. |
| 3 | Material factors | **Fixed** | Emissive, KHR and texture-reference checks, plus non-map containers (`src/cljc/dao/gltf.cljc:1354-1473`). Tested at `test/dao/gltf_test.cljc:835-871`. |
| 4 | Non-indexed arity | **Fixed** | `:vertices-not-triangles` rejects zero and non-multiples of 3 (`gltf.cljc:1200-1204`). Tested at `gltf_test.cljc:874-890`. |
| 5 | Duplicate ids | **Fixed** | `unique-slug-ids` is applied to materials, meshes, rigs and tracks (`gltf.cljc:1744-1771`, `:1950-1973`). Tested at `gltf_test.cljc:893-929`. |
| 6 | `node.weights` cardinality | **Fixed** | Checked for finiteness and against the mesh's shared target count (`gltf.cljc:909-929`). Tested at `gltf_test.cljc:932-962`. |
| 7 | `:jolt` arms | **Fixed in source, unexercised** | Arms sit before `:clj` (`gltf.cljc:14-15`, `:111-153`, `:217`). No lane loads this namespace on Jolt. |

Zero host ABI additions still hold: only the four portable `.cljc` files differ from `cc1771b37`.

## Corrections to the summary

- **Four-frame replay is not a committed test.** It was the architect's ad-hoc r6 probe; both suites pin two frames.
- **Round 1 had seven P2s, not six.** "Generations are predicted, not resolved" was not addressed and is not recorded as deferred.

## Notes (non-blocking)

- **Round-1 P2 still open, now rated P3.** Fresh generations still come from `:generation-start` (`scene.cljc:2504`, `:2508`), and the return has no plan address, correlation or derivation (`:2637-2646`, `:2809-2815`). This is acceptable while the caller roots `:generation-start` in device facts, as `composer/link` does. Please record it as a deferral against v11 §5.2.
- **Cross-host lanes still unverified.** The test namespace and `scene.cljc:40-129` select JVM branches on Jolt, and `dao.gltf-test` is absent from `postgraphics-suites` (`src/dev/jolt_j2_lane.clj:142-150`). The r6/r7 logs show a JVM run only.
- **Static geometry is re-packed and re-uploaded every frame** (`scene.cljc:2513-2519`). Correct, but it churns backing storage on animated scenes.
- **The versions map carries no epoch.** After a device loss the caller must drop it; threading it into a new epoch fails closed with `:stale`.
- **Winding is judged from placement only** (`scene.cljc:2536`); a mirrored armature on a skinned node is still culled inside-out without a diagnostic.
- **Smaller items.**
  - The diagnostic path `[:nodes ni :primitives pi]` mixes a node with a mesh-owned primitive (`scene.cljc:2750`).
  - A meshless node with `:weights []` is refused as a count mismatch with `:expected 0 :observed 0` (`gltf.cljc:916-919`).
  - Jolt arms compile Scheme at namespace load inside a `dao.*` namespace (`gltf.cljc:111-130`).

## Carried Round-1 P3s, unchanged

- **Admission gaps.**
  - `:sparse` accessors are ignored (`gltf.cljc:614`).
  - An indexed primitive with empty indices is still admitted and rejected late at pack (`scene.cljc:2276`).
  - `:matrix` is checked for finiteness only (`gltf.cljc:905-908`).
  - An unskinned node carrying `JOINTS_0` still packs real joint ids against a one-element joint array (`scene.cljc:2294`, `:2494`, `:2359`).
- **Singularity thresholds still disagree** (`gltf.cljc:567`, `:1316`; `scene.cljc:248`, `:2372`).
- **Two rejection conventions remain** (`scene.cljc:26-33`; `gltf.cljc:355`, `:1998-2001`).
- **`evaluate` still accepts NaN time**, and `evaluated` is not checked against `asset` (`gltf.cljc:2226`; `scene.cljc:2721`).
- **Packing edge case:** `f32-bits` emits Inf past 2^127 (`scene.cljc:2104-2106`, `:2131-2133`).
- **Malformed `:targets` entries crash**, and the provider is called twice (`gltf.cljc:1150-1152`, `:715`, `:1946`).
- **The vertex pack test is still size-only** (`scene_lowering_test.cljc:22-42`).

VERDICT: APPROVE-WITH-NOTES
