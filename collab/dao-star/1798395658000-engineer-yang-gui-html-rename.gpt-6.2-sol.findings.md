Completed-GMT: 2026-12-27 18:24:25 GMT  
Completed-Local: 2026-12-28 01:24:25 Asia/Ho_Chi_Minh  
Coding-Agent: codex  
Session-ID: 01a2b8bc-5c0e-7303-8aee-8bb8abb6a707

Renamed the compiler to `yang.gui`, moved its four test suites, and updated callers and design references. Registered `yang.gui` under the existing `dao.gui` subsystem and preserved the semantic IR and diagnostic keywords. Renamed the HTML design spec to `yang.html.md` and updated its API, diagnostic names, and links.

The requested JVM run exited `1`. All 81 failure and error reports came from `dao.gui.interaction-test` and matched the base revision `230b4b897` by test name and report type. The other three suites passed. [Full JVM output](/Users/sto/workspace/datomworld-yang-gui-html/target/yang-gui-rename-verification/jvm.log) · [Baseline output](/Users/sto/workspace/datomworld-yang-gui-html/target/yang-gui-rename-verification/baseline.log)

```text
$ clojure -M:test -n yang.gui-test -n yang.gui.world-test -n dao.gui.interaction-test -n dao.gui.runtime-test
Ran 111 tests containing 743 assertions.
67 failures, 14 errors.
```

`git diff --check` exited `0` with no output. The requested `git grep` exited `1` with no matches.

```text
$ git status --short
 M docs/design/dao.gui.event.v2.md
 M docs/design/dao.gui.md
 M docs/design/dao.gui.v2.md
 M docs/design/dao.postgraphics.v11.md
 M docs/design/dao.star-standalone.md
 M docs/design/dao.star.md
 M docs/design/dao.star.mode2.md
 M docs/design/dao.star.v3.md
 M docs/design/dao.stream.http.server.md
 M docs/design/gui.v2.semantic-coverage.ruling.md
RM docs/design/dao.html.md -> docs/design/yang.html.md
 M src/cljc/dao/gui/runtime.cljc
RM src/cljc/dao/gui/compiler.cljc -> src/cljc/yang/gui.cljc
 M src/cljd/datomworld/demo/dao_gui.cljd
 M src/dev/subsystems.edn
 M test/dao/gui/interaction_test.cljc
 M test/dao/gui/runtime_cljd_test.cljc
 M test/dao/gui/runtime_test.clj
RM test/dao/gui/compiler_cljd_test.cljc -> test/yang/gui/cljd_test.cljc
RM test/dao/gui/compiler_cljs_test.cljs -> test/yang/gui/cljs_test.cljs
RM test/dao/gui/compiler_world_test.cljc -> test/yang/gui/world_test.cljc
RM test/dao/gui/compiler_test.clj -> test/yang/gui_test.clj
 M tools/u7-retirement-manifest.json
?? collab/dao-star/1798395658000-engineer-yang-gui-html-rename.gpt-6.2-sol.stdout.log
?? collab/dao-star/1798395658000-engineer-yang-gui-html-rename.prompt.md
```
