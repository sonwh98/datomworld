**MAJOR — The dependency audit can miss forbidden requires.** It silently skips list-form prefix specs such as `(:require (dao.host bytes))`. The JVM reader also keeps `:clj` active when another feature is supplied, so a `:clj` branch listed first can hide a later CLJS, CLJD, or Jolt require. Both mutations passed the audit in memory. Resolve reader conditionals with only the intended feature active, and expand or reject every require spec. [html_test.cljc](/Users/sto/workspace/datomworld-malleability-html/test/yang/html_test.cljc:20)

**MAJOR — The exact export audit covers only JVM forms.** Both the source export check and `ns-publics` check use the JVM view. A CLJS-only public `defn` passed the audit in memory. Compare source export sets for all four reader branches and retain the JVM runtime check. [html_test.cljc](/Users/sto/workspace/datomworld-malleability-html/test/yang/html_test.cljc:54)

**NIT — The SSE delegation docstring names `yang.wire`.** Both references should point to `yang.html.wire`. [router.cljc](/Users/sto/workspace/datomworld-malleability-html/src/cljc/yang/html/router.cljc:1640)

The current production code has the requested export sets and dependency direction. The extent-index tag and malformed anchor fallback are preserved, and the CSS, focus-trap, and viewport instrumentation tests exercise the intended paths. The seven JVM namespaces passed independently with 67 tests and 2,070 assertions. `git diff --check` passed. No files were edited. Node and Dart were reported green by the implementer and were not rerun for this review.

**REQUEST_CHANGES**