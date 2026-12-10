Created-GMT: 2026-12-10 05:48:19 GMT
Created-Local: 2026-12-10 12:48:19 +07
Coding-Agent: codex
Session-ID: 01a25e71-fcd4-7b11-8a85-77231256bf84
Role: Frontend & Graphics Engineer
Model: gpt-6.2-sol
Prompt: collab/dao-postgraphics/1796880840000-graphics-engineer-postgraphics-v10-p1-p2-fixes.prompt.md

Implemented fixes and regression coverage for all 11 Round-1 findings. Changes remain uncommitted on `feat/postgraphics-v10-phase2` at `26311484`.

- Jolt now routes surface controls by slot, serializes control and poll operations per context, correlates reconfiguration and blocking-poll acknowledgments, and passes atlas patch dimensions as `:w` and `:h`. [wgpu.jolt](/Users/sto/workspace/wt-postgraphics-v10-p2/src/jolt/dao/postgraphics/wgpu.jolt:199) · [Dispatcher fixture](/Users/sto/workspace/wt-postgraphics-v10-p2/test/dao/postgraphics/wgpu_dispatch_check.jolt:9)
- The renderer validates atlas revision claims before queuing bytes, protects atlas readers suspended on eviction, tracks texture creation acknowledgments per allocation, and uses SHA-256 digests for anonymous texture cache keys. [Atlas claims](/Users/sto/workspace/wt-postgraphics-v10-p2/src/cljc/dao/postgraphics/wgpu_renderer.cljc:586) · [Texture keys](/Users/sto/workspace/wt-postgraphics-v10-p2/src/cljc/dao/postgraphics/wgpu_renderer.cljc:791) · [Allocation acknowledgments](/Users/sto/workspace/wt-postgraphics-v10-p2/src/cljc/dao/postgraphics/wgpu_renderer.cljc:1503) · [Eviction admission](/Users/sto/workspace/wt-postgraphics-v10-p2/src/cljc/dao/postgraphics/wgpu_renderer.cljc:2146)
- WebGPU now emits queue completion events with the accepted submission sequence and device epoch. The browser test covers presentation before completion and device loss while completion is pending. [web.cljs](/Users/sto/workspace/wt-postgraphics-v10-p2/src/cljs/dao/postgraphics/web.cljs:44) · [gpu.cljs](/Users/sto/workspace/wt-postgraphics-v10-p2/src/cljs/dao/postgraphics/web/gpu.cljs:262) · [Browser test](/Users/sto/workspace/wt-postgraphics-v10-p2/test/dao/postgraphics/web_test.cljs:1048)

| Check | Result |
|---|---|
| clj-kondo | 0 errors, 3 existing warnings |
| Clojure postgraphics | 295 tests, 52,487 assertions, 0 failures or errors |
| Changed CLJS | 328 tests, 53,365 assertions, 0 failures or errors |
| Rust library | 15 passed with `layout-2`, 15 passed with default features |
| Rust headless readback | 16 passed on Apple M1 Pro Metal, including both exact mip-color assertions |
| Jolt dispatcher | 9 native fixture assertions and 2 synthetic blocking-poll checks passed |

The [1,000-frame, 16-image workload](/Users/sto/workspace/wt-postgraphics-v10-p2/test/dao/postgraphics/wgpu_renderer_test.cljc:2633) emitted zero additional vertex buffers after warm-up. The [distinct-mip readback](/Users/sto/workspace/wt-postgraphics-v10-p2/native/jolt-wgpu/probes/headless_readback.rs:898) exercised both base-only and full-mip views. The [binary exception assertions](/Users/sto/workspace/wt-postgraphics-v10-p2/test/dao/postgraphics/binary_test.cljc:38) now select the exception type per host.

ClojureDart and real-window checks were unrun. The broader `bb probe:jolt-wgpu` wrapper did not complete in the sandbox. The direct native readback and Jolt dispatcher checks passed with host GPU access.
