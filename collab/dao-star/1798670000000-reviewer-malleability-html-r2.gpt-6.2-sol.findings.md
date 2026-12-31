**MAJOR — Both dependency audits skip one-element require vectors.** Adding `(:require [clojure.set])` passed both audits in memory. Clojure accepts this libspec, but the audit treats it as a prefix list with no suffixes and drops it. [html_test.cljc](/Users/sto/workspace/datomworld-malleability-html/test/yang/html_test.cljc:114), [router_test.cljc](/Users/sto/workspace/datomworld-malleability-html/test/yang/html/router_test.cljc:251)

**MAJOR — Both branch resolvers give the target feature priority over an earlier `:default`.** Clojure selects the first matching branch in source order. A forbidden require in an earlier `:default` passed both audits even though the JVM reader selected it. [html_test.cljc](/Users/sto/workspace/datomworld-malleability-html/test/yang/html_test.cljc:33), [router_test.cljc](/Users/sto/workspace/datomworld-malleability-html/test/yang/html/router_test.cljc:160)

**MAJOR — Both export audits miss declarations inside a top-level `do`.** A standalone CLJS-only public `defn` now fails both audits. Wrapping that declaration in `do` inside the same reader branch passed both. [html_test.cljc](/Users/sto/workspace/datomworld-malleability-html/test/yang/html_test.cljc:172), [router_test.cljc](/Users/sto/workspace/datomworld-malleability-html/test/yang/html/router_test.cljc:297)

Both SSE docstring references are fixed. The independent JVM run passed with **67 tests and 2,100 assertions**, and `git diff --check` passed. Node was not rerun. No files were edited.

**REQUEST_CHANGES**