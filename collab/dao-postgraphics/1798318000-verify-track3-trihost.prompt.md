# Tri-host verification round — Track 3 `feat/earth-moon-flow-dsl`

Role: Verification Engineer (agy gemini-4-neon-high, shell allowed).

## Context
Worktree: /Users/sto/workspace/datomworld-earth-moon-flow, branch feat/earth-moon-flow-dsl (baseline f9a2075de, uncommitted working changes: src/cljc/datomworld/demo/earth_moon_host.cljc, src/cljc/datomworld/demo/earth_moon_vm.cljc, test/datomworld/demo/earth_moon_host_test.cljc).

The round was verified on JVM only: 77 tests / 5,015 assertions, clj-kondo 0/0, cljstyle 0, ABI diff 0; Codex R6 APPROVE. The Codex review explicitly did not run CLJS or CLJD builds. build-n-test.md requires tri-host verification (Node + Dart) for every gate from G1 upward.

The 7 affected test namespaces (JVM list):
datomworld.demo.earth-moon-host-test, -session-test, -vm-test, -jvm-test, -mac-test, -input-test, -scene-test

## Task
Run the Node (CLJS) and Dart (CLJD) lanes for these namespaces in the worktree /Users/sto/workspace/datomworld-earth-moon-flow and report exact results.

Suggested commands (adapt per repo docs / what exists):
- Node: `cd /Users/sto/workspace/datomworld-earth-moon-flow` — ensure dependencies exist (a symlink to the main checkout's node_modules: `ln -sf /Users/sto/workspace/datomworld/node_modules node_modules`; `bb deps:npm` if needed); `bb gen:antlr` if generated parser sources are needed; then `clojure -M:cljs -m shadow.cljs.devtools.cli compile test` (NOT `clj` — non-TTY rlwrap hang) and `node target/node-tests.js --test=<ns> ...` for the 7 namespaces (or the scoped compile with --config-merge ns-regexp). Record what actually runs, exact totals.
- Dart: `bb src/dev/cljd_agg.clj --only <ns>` for the 7 namespaces (or compile-only proof: `clojure -M:clojuredart:cljd compile <namespaces>`); note flutter/Dart requirements (gen:antlr first; a fresh worktree needs `bb gen:antlr`; `rm -rf .clojuredart test/cljd-out lib/cljd-out build/cljd-agg*` if stale cache issues).
- If a lane is blocked by an environment gap (missing flutter/node_modules/antlr generated files), say exactly what is missing and what you tried; do not claim a run that did not happen.

## Deliverable
Write `collab/dao-postgraphics/1798318000-verify-track3-trihost.gemini-4-neon-high.findings.md` inside the worktree (/Users/sto/workspace/datomworld-earth-moon-flow/collab/dao-postgraphics/) with: exact commands run, the raw totals per lane/namespace, pass/fail per namespace, any failures quoted verbatim, environmental blockers. Do not modify source or test files. Do not commit/merge/push.