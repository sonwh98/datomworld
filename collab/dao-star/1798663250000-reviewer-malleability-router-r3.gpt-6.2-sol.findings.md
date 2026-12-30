**CONFIRM: CLEAN**

Both R2 findings are resolved. The unused keepalive arity and subscription fallback are gone, and the shape test checks every `:require` clause across all four reader branches. The router, request, and ingress namespaces still expose exactly 16, 9, and 10 public `defn`s, respectively.

I reran JVM and Node tests. Both passed all 17 tests with zero failures or errors, with 419 JVM assertions and 380 Node assertions. The engineer reported 17 passing Dart tests. `git diff --check` passed. No files were edited.