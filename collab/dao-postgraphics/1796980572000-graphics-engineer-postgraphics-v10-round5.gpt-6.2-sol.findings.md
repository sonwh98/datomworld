Completed-GMT: 2026-12-11 09:23:44 GMT  
Completed-Local: 2026-12-11 16:23:44 Asia/Ho_Chi_Minh

Fixed all four round-5 findings. The edits are unstaged and uncommitted on top of rounds 3 and 4.

1. **Dash period overflow.** Frame validation rejects non-finite effective periods for both even patterns and doubled odd patterns. Added `dash-period-overflow-is-rejected-at-frame-validation` and `submit-software-refuses-overflowing-dash-period-before-blitting`.
   - **`compile-dash-pattern`** validates the pattern before calling `dash-phase`, including when called through direct stroke expansion.
   - **Canvas2D `stroke-current-path!`** receives patterns validated during lowering or by the Canvas2D submit preflight, which also covers directly supplied lowered frames. Both callers sum the effective pattern in the same order as validation.
2. **Zero image instances.** Canvas2D skips the entire draw for `:instances []` and still refuses non-empty instancing. Extended `screen-space-dashes-under-nonuniform-scale` to check commands and pixels for a visible placeholder with zero instances.
3. **Near-singular stencil clips.** Canvas2D intersects these clips with an empty path. The same test now checks the clip commands and confirms that an independently transformed draw leaves the sampled pixel clear.
4. **XR colour attachment.** Preflight rejects a missing eye colour view with `-8` before GPU work. Extended `unclipped-xr-eye-defaults-to-depth24plus` to verify the right-eye rejection and zero GPU effects.

### Verification

| Check | Actual result |
|---|---|
| `git diff --check` | Passed |
| `git diff --quiet -- native/; echo $?` | `0`. Comparison against `3746f1b0` also returned `0`. |
| `git diff --quiet 4148cad9 -- assets/shaders/simple_mesh.shaderbundle; echo $?` | `0` |
| Requested `cljstyle check` | Passed |
| Requested `clj -M:kondo --lint` | 0 errors, 4 baseline warnings |
| `bb test:sub:clj dao.postgraphics` | 14 namespaces, 330 tests, 52,930 assertions, 0 failures, 0 errors |
| `bb test:sub:cljs dao.postgraphics` | 17 namespaces, 401 tests, 53,447 assertions, 0 failures, 0 errors |
| Jolt dispatcher check | Exit 1. The sandbox reported `metal found no adapters`. |
| Jolt runner, nine requested namespaces | 259 tests, 52,565 assertions, 0 failures, 0 errors, 0 load failures |
| Headless Chrome, both browser test namespaces | 49 tests, 304 assertions, all passed |

Dart execution remains with the orchestrator.

### Files changed in round 5

- `src/cljc/dao/postgraphics/validation.cljc`
- `src/cljs/dao/postgraphics/web/canvas.cljs`
- `src/cljs/dao/postgraphics/web/gpu.cljs`
- `test/dao/postgraphics/lowering_test.cljc`
- `test/dao/postgraphics/web/canvas_test.cljs`
- `test/dao/postgraphics/web/gpu_test.cljs`

---
Session-ID: codex thread 01a26314-55cd-7963-aa67-57ca83433e0f
Usage: {"input_tokens": 42362139, "cached_input_tokens": 41455488, "cache_write_input_tokens": 0, "output_tokens": 72784, "reasoning_output_tokens": 15845}
