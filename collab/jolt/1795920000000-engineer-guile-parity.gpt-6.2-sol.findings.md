# Phase 6 — `guile/parity`

- **Created-GMT** 2026-12-02 06:30:00 GMT
- **Created-Local** 2026-12-02 13:30:00 +0700 (Asia/Ho_Chi_Minh)
- **Coding-Agent** Codex
- **Session-ID** Pending provider assignment
- **Commit** `6ad2a9d6e97dd7f52c2438273fa7f30d240eff5d`, pushed to `origin/guile/parity`. The worktree is clean.

The [parity matrix](/Users/sto/workspace/jolt-guile-parity/host/guile/PARITY.md) has 15 capability rows across all six backends. It covers `mem`, durable `file:<dir>`, `dht:<dir>`, UDP replication, signed names, the head board and join token, Clojure, Python, PHP, TypeScript, the qualified FFI set, FFI refusals, WebSocket serving, first-prompt time, and source/compiled reply equivalence. The [fork README](/Users/sto/workspace/jolt-guile-parity/README.md) links to it.

JVM, Node, and Dart cells cite suite names and test namespaces. Chez and Gambit cells cite existing gates and fixtures. Guile cells cite the Darwin `build/guile-5b/logs-verify/` receipts, audit witnesses, and the orchestrator-verified Linux `~/ci/logs/jolt-5b-linux-r4-*/` run.

- **`guilecheck`** passed 141/0.
- **`deadhost`** passed.
- **`emittedheads`** passed with 254 heads checked.

**Unfinished.** The direct Guile timing probe was stopped before the first prompt. The matrix records an archived whole-session bound after child identity, so exact Guile first-prompt time remains open. Comparable Node and Dart timings and several exact frontend and WebSocket refusal assertions also remain open. The Datomworld help, manual, and known-gaps relay, Gambit re-merges, and exact-pin qualification remain with the orchestrator.

The first regression attempts triggered Make’s submodule clones and Chez source download. The final `deadhost` and `emittedheads` runs used pinned submodules populated from the local stores worktree and its existing patched Chez.
