Completed-GMT: 2026-12-12 02:55:22 GMT  
Completed-Local: 2026-12-12 09:55:22 +0700

Removed the remaining browser mesh shadow plumbing within the extended file scope. The browser still refuses shadowed meshes before GPU work. Both refusal tests passed, and no tests changed.

| Site | Change |
|---|---|
| `web/pipeline.cljs`, old lines 449–472 and 545–549 | Removed `:shadow?` from dispatch and dropped its slot from both color and depth-only module keys. The file is directly under `web/` in this checkout. |
| `web/wgsl.cljs`, round-one line 667 | Updated shader lookup to consume `[:mesh encode depth-source?]`. The module cache and pipeline cache use the new keys directly. All 48 checked descriptors matched the baseline after removing the legacy slot. |
| `web/gpu/draw.cljs`, round-one line 329 | Removed the `dissoc` shim. A fixed-string search found zero `:shadow?` references on the browser path. |
| `web/gpu/resources.cljs`, old lines 263–272 | Removed `dummy-depth!`. Before deletion, a search across `src/` and `test/` found only its definition. After deletion it found zero matches. |

`gpu/device.cljs` still has three inert `:dummy-depth` references in cache initialization and cleanup. That file was outside the named edit scope.

### Verification

| Check | Result |
|---|---|
| `git diff --check` | Exit 0. |
| `git status --short` | Only the four source files above and the round-one `docs/design/dao.postgraphics.v10.md` edit. |
| `cljstyle check` | Exit 0. |
| `clj -M:kondo --lint` | 0 errors, 0 warnings. |
| `bb test:sub:cljs dao.postgraphics` | Exit 0. 17 namespaces, 421 tests, 54,490 assertions, 0 failures, 0 errors. |
| Headless Chrome on `canvas-test` and `gpu-test` | **All Tests Passed**, 55 tests and 349 assertions, including WebGPU pixel readback. |
| Shader comparison against `f6727d54` | All four non-shadow mesh variants and all seven other browser shader sources were byte-identical. |

Shadow CLJS reported the same warning counts as round one, 24 for Node and 17 for the browser build. Babashka printed the same sandbox `sysctl` diagnostic during shutdown after the successful Node run.

### Remaining `grep -rn -i shadow` hits

- `web/canvas.cljs:47` and `web/gpu.cljs:43` advertise `:mesh-3d-shadowed false`.
- `web/wgsl.cljs:212` is the directional-light comment inside the emitted mesh shader.
- `web/wgsl.cljs:596` is the `shadow` member in the emitted glyph `Parameters` layout.

The two WGSL hits remain because removing either would change the required shader bytes.

---
Session-ID: codex thread 01a26824-603b-7913-8689-1d7bff0ca309
Usage: {"input_tokens": 4617770, "cached_input_tokens": 4515712, "cache_write_input_tokens": 0, "output_tokens": 14817, "reasoning_output_tokens": 2846}
