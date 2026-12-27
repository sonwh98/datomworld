Completed-GMT: 2026-12-27 16:30:45 GMT  
Completed-Local: 2026-12-27 23:30:45 Asia/Ho_Chi_Minh  
Coding-Agent: codex  
Session-ID: 01a2b854-40dc-72b2-8c62-d3b27cfa7c1b

Moved `pipe`, `evaluate`, and `stateful` from `dao.stream.flow` into [dao.stream.pipe](/Users/sto/workspace/datomworld-dao-stream-pipe/src/cljc/dao/stream/pipe.cljc). Pipe uses Flow’s public operations and preserves the `:dao.stream.flow/*` keyword contract. Internal topology IDs are now allocated per evaluation.

- Updated `dao.nao.wgpu`, `yang.postgraphics.wgpu`, the `composer_flow.cljc` reference, and the Jolt J2 manifest. Updated the Flow, Pipe, Seq, and stage tests.
- Renamed `dao.stream.flow.v2.md` to [dao.stream.pipe.md](/Users/sto/workspace/datomworld-dao-stream-pipe/docs/design/dao.stream.pipe.md) with `git mv`. Updated Postgraphics v11, DaoStar v3, DaoStream, and both consistency rulings. The old filename appears only in historical text.

**Foreground JVM verification**

```sh
clojure -M:test -n dao.stream.flow-test -n dao.stream.pipe-test -n dao.stream.seq-test -n yang.postgraphics.stage-test
clojure -M:test -n dao.nao.wgpu.open-gpu-test -n dao.nao.wgpu.dependency-test -n yang.postgraphics.wgpu-test -n yang.postgraphics.composer-flow-test
```

The first command passed **73 tests and 722 assertions**. The second passed **68 tests and 1,398 assertions**. Both reported zero failures and errors. A direct JVM smoke check of `wgpu/pipe` through `wgpu/evaluate` passed two assertions.

`git diff --check` and `git diff --cached --check` passed. `git status --short` lists the new `pipe.cljc` as untracked and the document rename as staged, with subsequent edits in the worktree.

**Portability.** The `.cljc` split retains CLJS macro loading, puts `:cljd` first where reader branches overlap, and uses no `array-map`. CLJS, CLJD, and Jolt execution remain unverified.
