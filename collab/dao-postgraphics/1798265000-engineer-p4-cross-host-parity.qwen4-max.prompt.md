You are the QA & Verification / Portability Engineer working in `/Users/sto/workspace/datomworld-p4-cross-host` (`feat/p4-cross-host-parity`).

CRITICAL:
- Work ONLY inside `/Users/sto/workspace/datomworld-p4-cross-host`.
- Do NOT commit, merge, or push. Do NOT touch `native/jolt-wgpu/`.
- To avoid merge conflicts with concurrent tracks, do NOT edit `profile.cljc`, `ui.cljc`, `gui_semantics_test.cljc`, `gui_composition_test.cljc`, `engine.cljc`, `compute.cljc`, or `engine_test.cljc`.
- Scope files you MAY edit for cross-host portability fixes:
  - `src/cljc/dao/video.cljc`, `test/dao/video_test.cljc` (e.g. gate `with-redefs` at `video_test.cljc:735` for `:cljd` portability!)
  - `src/cljc/dao/nao/wgpu/remote.cljc`, `test/dao/nao/wgpu/remote_test.cljc`
  - `src/cljc/dao/gltf.cljc`, `src/cljc/yang/postgraphics/wgpu/scene.cljc`, `test/dao/gltf_test.cljc`, `test/yang/postgraphics/wgpu/scene_lowering_test.cljc`
  - `src/cljc/yang/postgraphics/wgpu/composer.cljc`, `src/cljc/yang/postgraphics/wgpu/composer_flow.cljc`, `test/yang/postgraphics/composer_flow_test.cljc`, `test/dao/postgraphics/p4_soak_test.cljc`
- `:cljd` MUST come before `:clj` in all `.cljc` reader conditionals.

Task:
1. Run the scoped P4 suites on **CLJS Node** (use `ln -sf /Users/sto/workspace/datomworld/node_modules node_modules && bb gen:antlr && clojure -M:cljs -m shadow.cljs.devtools.cli compile test` — use `clojure`, NOT `clj`, to avoid rlwrap hangs! Then run `node target/node-tests.js --test=dao.video-test --test=yang.postgraphics.wgpu.media-test --test=dao.nao.wgpu.remote-test --test=dao.gltf-test --test=yang.postgraphics.wgpu.scene-lowering-test --test=yang.postgraphics.composer-flow-test --test=dao.postgraphics.p4-soak-test`).
2. Run **CLJD Dart compilation** (unset proxy env vars first: `unset http_proxy https_proxy HTTP_PROXY HTTPS_PROXY all_proxy ALL_PROXY && clojure -M:clojuredart:cljd compile dao.video-test dao.nao.wgpu.remote-test dao.gltf-test yang.postgraphics.wgpu.media-test yang.postgraphics.wgpu.scene-lowering-test yang.postgraphics.composer-flow-test dao.postgraphics.p4-soak-test`).
3. Fix any CLJS or CLJD compilation/runtime portability issues found in the scoped files (including gating `with-redefs` in `video_test.cljc` for CLJD).
4. Re-verify JVM (`clojure -M:test` on all scoped namespaces), CLJS Node, and CLJD compile, then `rm -f node_modules` and `git checkout -- .flutter-plugins-dependencies` if modified.
5. Report exact file/line changes and JVM / CLJS / CLJD verification results.
