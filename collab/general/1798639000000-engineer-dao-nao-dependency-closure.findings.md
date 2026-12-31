# dao.nao device dependency closure

Base: origin/master `34f63db8893d816febef799eab61d516d9aca57e`, on jupiter. A fresh local clone of that exact commit reproduced the red.

`device-roots` includes every ClojureScript namespace under `src/cljs/dao/nao/wgpu`. The browser UI composition `dao.nao.wgpu.web-ui` directly required `dao.gui.event.hit`, `dao.postgraphics.geometry`, `yang.gui`, `yang.gui.stage1`, and `yang.postgraphics.wgpu` and its draw2d/text namespaces; their transitive requires brought in the rest of the forbidden closure. The UI composition legitimately needs these layers, but its placement in the device namespace was accidental. It was introduced by `2205e517` and subsequently polished by `39164822`.

The design in `docs/design/dao.nao.wgpu.md` requires standalone compute and zero device dependencies on postgraphics, yang, yin.vm, or inference/vLLM. The closure test also bans GUI and application namespaces. Preserve that boundary: move the composition to `dao.postgraphics.web-ui` and its test to the matching package. There are no remaining non-historical tracked references to the old namespace. This changes the namespace consumers must require; it does not change the UI implementation or weaken the closure assertion.

## Verification

- Fresh clone, `clojure -M:test -n dao.nao.wgpu.dependency-test -v dao.nao.wgpu.dependency-test/device-source-import-closure`: rc 1, 1 test, 101 assertions, 1 failure, 0 errors; cljs closure contains 33 forbidden namespaces.
- Fixed tree, same focused command: rc 0, 1 test, 99 assertions, 0 failures/errors.
- `bb test:sub:clj dao.nao dao.gui yang.postgraphics`: rc 0, JVM quick selection, 61 namespaces, 928 tests, 19,155 assertions, 0 failures/errors. Slow tests excluded.
- `clojure -M:kondo --lint src/cljs/dao/postgraphics/web_ui.cljs test/dao/postgraphics/web_ui_test.cljs`: rc 0, 0 errors, 0 warnings.
- Initial `clojure -M:cljs -m shadow.cljs.devtools.cli compile test`: rc 1, missing npm `react` in fresh worktree. `bb deps:npm`: rc 0. The subsequent build generated the test bundle, but its configured full-suite autorun was interrupted to run the focused test instead.
- Subsequent compile command returned rc 0 after its autorun was interrupted; `node target/node-tests.js --test=dao.postgraphics.web-ui-test`: rc 0, 31 tests, 410 assertions, 0 failures/errors. A duplicate focused invocation was stopped after the build command had already launched the same focused test.
- `git diff --check`: rc 0.
