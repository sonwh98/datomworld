Created-GMT: 2026-12-10 13:22:08 GMT
Created-Local: 2026-12-10 20:22:08 +07
Coding-Agent: glm
Session-ID: e35f7d37-10e9-4450-a09a-e4911b17eecb
Role: Lead System Architect
Model: glm-5.4
Prompt: collab/dao-postgraphics/1796907500000-architect-postgraphics-v10-phase3-review-r2.prompt.md

Completed-GMT: 2026-12-10 13:21:42 GMT
Completed-Local: 2026-12-10 20:21:42 Asia/Ho_Chi_Minh (+07)

## 1. Verdict

**CHANGES REQUESTED.** Round-1 MAJOR-1 is closed. The dash hang is fixed, but the fix silently truncates dashed strokes on ordinary inputs. That is a new MAJOR and it blocks commit.

This was a read-only source review. I took the orchestrator's suite counts as given. I re-ran `git diff --check` and `cljstyle check` (both exit 0), and ran small read-only probes of the dash walker against the working tree. The follow-up list is in `/Users/sto/.claude-glm/plans/read-users-sto-workspace-datomworld-coll-cached-wozniak.md`.

## 2. Findings

MAJOR | `src/cljc/dao/postgraphics/path.cljc:725` | `dash-subpath` stops after 128 dash pieces or 4096 steps per subpath and returns what it has, leaving the rest of the path unstroked with no error. The step count includes edge advances, so sparsely dashed paths with many edges are truncated too. Measured on the working tree (walker output, x extent of the pieces):
- `[8 8]` on a 2100 px line gives 128 pieces ending at x=2040; correct is 131 pieces to x=2088.
- `[4 4]` on 2100 px ends at x=1020; correct is x=2096.
- `[1 1]` on 600 px ends at x=255; correct is x=598.
- `[100 100]` on a 5000-edge polyline spanning 0..999.8 gives 3 pieces ending at x=409; correct is 5 to x=900.

Periods at or below 0.05 px are also rendered silently as a solid or empty stroke (line 643). | Never truncate. Reject explicitly, with a reason naming the limit, when a resource bound is exceeded. Make the sub-0.05 px collapse a validation rejection or document it. Add tests asserting the far end of a long dashed path is stroked and that overflow rejects.

MINOR | `src/cljc/dao/postgraphics/path.cljc:800` | Dashed strokes are far from interactive cost. The nonzero-union tessellation grows with the square of the edge count. Measured on the JVM: `[8 8]` with butt caps takes 138 ms at 20 pieces, 298 ms at 80 and 2,133 ms at 128 (52,992 vertices). With round caps, 20 pieces take 5,626 ms (201,306 vertices). | Add a disjoint-piece fast path and a perf budget.

MINOR | `src/cljs/dao/postgraphics/web/canvas.cljs:361` | Canvas2D `:stencil-clip true` is shape-accurate for 2D draws and text only. 3D draws go through `raster/render-3d!` and get only the clip's bounding rect. | Document or refuse 3D-under-stencil on Canvas2D.

MINOR | `src/cljs/dao/postgraphics/web/gpu/resources.cljs:49` | The WebGPU mesh-2d, instancing and stencil paths have mock-device tests only. The `create-buffer!` `.set` argument-order bug fixed this round had been present since `719e0b23`, which shows the browser backend has no real-device coverage. | Run one real-browser smoke before Phase 4.

MINOR | `src/cljc/dao/postgraphics/wgpu_renderer.cljc:1497` | Carried, unaddressed: unbounded buffer growth for dynamic content (instance buffers at 1497, mesh geometry at 1176–1180, clip geometry keyed by transform at 1303). | Retire or ring dynamic buffers; tessellate clip paths in local space.

MINOR | `docs/design/dao.postgraphics.v10.md:109` | Spec drift. The `:mesh-2d` and `:stroke-dash` capabilities and the dash bounds are not in the §2.5.1 table or §4.1. | Amend the spec.

NIT | `native/jolt-wgpu/README.md:4` | Names `create_sampler` among the four added symbols; it is `device_epoch`. `bb.edn:7` still says eighteen-symbol ABI (left alone by design). | Fix the README line.

MINOR | (verification) | ClojureDart has not run. Phase 3 now changes `flutter.cljd` (new `dart:ui` interop for `StrokeJoin`, `StrokeCap`, `strokeMiterLimit`, `PathFillType`) and adds a deftest in `flutter_test.cljd`. | Condition C1: run `bb test:sub:cljd dao.postgraphics` on jupiter before Phase 4 starts.

## 3. Confirmation

- **MAJOR-1 (capability honesty): closed.**
  - WebGPU now implements `:draw/mesh-2d`, instancing with aligned storage chunks, and stencil clipping, and the mock-device tests cover them.
  - Canvas2D implements path clips, join, cap, miter limit, dash and even-odd fill, and refuses mesh-2d and instances.
  - Flutter implements join, cap, miter limit and even-odd fill, and refuses dash, mesh-2d, instances and stencil clips.
  - `frame-supported?` now refuses absent layout-2-only flags on layout-1 hosts.
  - Flutter is verified by reading only (C1).
- **MAJOR-2 (dash termination): not closed.** `[1e-13 1e-13]` and `[1 1]` over 1e6 now terminate. The cost is the truncation above.
- **Round-1 MINORs and NIT:**
  - Closed: all six owed tests, the `--layout-2` build target and README counts, and the mock instance-count check.
  - Carried: buffer growth.
  - New: the perf and Canvas2D items above.
- **Tri-host portability:** holds by inspection. There is no `case` on sets and no new heterogeneous `sort-by`. It is green on JVM (314 tests), CLJS (350 tests in 15 namespaces; the selection matches `affected.clj --list`), Jolt (192 tests) and Rust (67 per profile). Dart has not run.
- **Commit readiness: not ready.** Fix the dash truncation, then send a round-3 review. C1 must be green before Phase 4 starts.
