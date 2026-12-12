Completed-GMT: 2026-12-12 02:50:33 GMT  
Completed-Local: 2026-12-12 09:50:33 +0700

Removed the dormant browser WebGPU cascade shader and encoder wiring. The Canvas2D and WebGPU refusal tests passed. All four non-shadow mesh shader variants are byte-identical to HEAD, and all 48 tested mesh pipeline cache descriptors match.

### Removed code and wiring

Line numbers refer to `f6727d54`.

| File | Old lines | Removal |
|---|---:|---|
| `wgsl.cljs` | 7–8, 115–125 | Removed stale cascade references from the namespace and mesh documentation. |
| `wgsl.cljs` | 190–278 | Removed the pending-decision marker and `shadow-declarations`, including cascade depth bindings, the `Shadows` uniform, cascade selection, and PCF sampling. |
| `wgsl.cljs` | 290, 344–365, 774 | Removed the fragment placeholder, shadow shader assembly and visibility substitution, and forwarding of the shadow argument from the module key. |
| `gpu/draw.cljs` | 5, 318–330 | Removed the optional-shadow wording and `camera-view-matrix`, whose sole caller was the shadow uniform upload. |
| `gpu/draw.cljs` | 333–350, 353–370 | Removed the pending-decision marker, `shadow-uniforms`, and `shadow-bind-group!`. |
| `gpu/draw.cljs` | 378–379, 386, 401–409 | Removed cascade lookup, the shadow predicate, the plan assignment, group 2 binding, and group 3 uniform upload. The encoder now drops the dispatch-supplied `:shadow?` key before pipeline lookup. |
| `gpu/draw.cljs` | 549–552 | Reworded the depth-only pass docstring. Mesh and 3D line depth-only encoding is preserved. |

### Updated §6 line

> Shadowed meshes are native-only (browser WebGPU advertises `:mesh-3d-shadowed false`), with the earlier browser shadow pipeline removed by owner decision on 2026-12-12 and any future browser shadow support requiring a new slice against the settled native depth contract.

### Verification

| Check | Result |
|---|---|
| `git diff --check` | Exit 0, no output. |
| `git status --short` | Only the three requested files are modified. |
| `cljstyle check src/cljs/dao/postgraphics test/dao/postgraphics/web` | Exit 0, no formatting findings. |
| `clj -M:kondo --lint src/cljs/dao/postgraphics test/dao/postgraphics/web` | 0 errors, 0 warnings. |
| `bb test:sub:cljs dao.postgraphics` | Exit 0. 17 namespaces, 421 tests, 54,490 assertions, 0 failures, 0 errors. |
| Headless Chrome, `canvas-test` and `gpu-test` | Exit 0. **All Tests Passed**, 55 tests and 349 assertions, including WebGPU pixel readback. |
| `grep -rn -i shadow src/cljs/dao/postgraphics/web/` | 10 matching lines, listed below. |

The first Node run stopped on missing `react`. An offline `npm ci` supplied the dependencies, and the rerun passed. Shadow CLJS reported 24 compiler warnings for Node and 17 for the browser build. Babashka also printed a sandbox `sysctl` error during shutdown after the successful Node run.

### Remaining shadow hits

| Current file and line | Why it stays |
|---|---|
| `canvas.cljs:47`, `gpu.cljs:43` | Both capability maps advertise `:mesh-3d-shadowed false` and drive the existing refusals. |
| `gpu/draw.cljs:329` | `dissoc` removes the dispatch-supplied key before pipeline lookup. |
| `gpu/resources.cljs:264` | The dummy-depth helper docstring still mentions cascade slots. This helper has no remaining callers and lives outside the allowed edit scope. |
| `pipeline.cljs:451`, `pipeline.cljs:472` | The out-of-scope dispatch docstring and initial `:shadow?` entry remain. The encoder strips the entry before lookup. |
| `pipeline.cljs:545`, `pipeline.cljs:549` | The out-of-scope color and depth-only descriptors still carry the legacy module-key slot. An absent plan key yields the same `false` slot as before. |
| `wgsl.cljs:212` | The directional-light comment is inside the emitted mesh shader string. It remains to preserve exact output bytes. |
| `wgsl.cljs:596` | The `shadow` field is part of the separate glyph `Parameters` layout. |

### Files changed

- [web/wgsl.cljs](/Users/sto/workspace/wt-postgraphics-web-shadow/src/cljs/dao/postgraphics/web/wgsl.cljs)
- [web/gpu/draw.cljs](/Users/sto/workspace/wt-postgraphics-web-shadow/src/cljs/dao/postgraphics/web/gpu/draw.cljs)
- [dao.postgraphics.v10.md](/Users/sto/workspace/wt-postgraphics-web-shadow/docs/design/dao.postgraphics.v10.md:256)

---
Session-ID: codex thread 01a26824-603b-7913-8689-1d7bff0ca309
Usage: {"input_tokens": 2567529, "cached_input_tokens": 2481920, "cache_write_input_tokens": 0, "output_tokens": 9710, "reasoning_output_tokens": 1766}
