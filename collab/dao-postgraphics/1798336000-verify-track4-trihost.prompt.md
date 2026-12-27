# Tri-host verification round — Track 4 `feat/p4-r7-engine-readiness`

Role: Verification Engineer (agy gemini-4-neon-high, shell allowed).

## Context
Worktree: /Users/sto/workspace/datomworld-p4-r7-readiness, branch feat/p4-r7-engine-readiness (baseline f9a2075de). Uncommitted working diff: src/cljc/dao/engine.cljc, src/cljc/yang/postgraphics/wgpu/compute.cljc, test/dao/engine_test.cljc.

The round was verified on JVM only: `clojure -M:test -n dao.engine-test` 30 tests / 916 assertions / 0 failures; clj-kondo 0/0; cljstyle exit 0; native ABI diff 0; Codex R6 COMMIT SIGN-OFF: APPROVE. Codex did not run CLJS or CLJD builds; `bb test:changed:list` selects:
- cljs: dao.engine-test, dao.jing.cbor-conformance-test, dao.jing.hash-registry-contract-test, yang.postgraphics.catalog-test
- cljd: the same 4 namespaces
(this is the tri-host affected selection for the changed files).

## Task
Run the Node (CLJS) and Dart (CLJD) lanes for these namespaces in the worktree /Users/sto/workspace/datomworld-p4-r7-readiness and report exact results. Same method as the Track 3 tri-host round (findings at collab/dao-postgraphics/1798318000-verify-track3-trihost.gemini-4-neon-high.findings.md for the exact command shapes):
- Node: `cd /Users/sto/workspace/datomworld-p4-r7-readiness`; ensure node_modules exists (symlink to the main checkout's node_modules: `ln -sf /Users/sto/workspace/datomworld/node_modules node_modules`); `bb gen:antlr` if generated parser sources are needed; `clojure -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^(dao\\.engine-test|dao\\.jing\\.cbor-conformance-test|dao\\.jing\\.hash-registry-contract-test|yang\\.postgraphics\\.catalog-test)$"}'` (NOT `clj`), then `node target/node-tests.js` and record the exact totals.
- Dart: `bb src/dev/cljd_agg.clj --only <each of the 4 namespaces>` (or a combined run); note the worktree needs `bb gen:antlr` first if the Dart generated libs are missing; one Dart lane at a time on this host. Check specifically whether any .cljc file contains bare `#?(:clj ...)` reader conditionals (ClojureDart selects #?(:clj ...) unless a :cljd branch precedes it) — the Track 3 round hit exactly that failure.
- If a lane is blocked by an environment gap, say exactly what is missing and what you tried; do not claim a run that did not happen.

## Deliverable
Write `collab/dao-postgraphics/1798336000-verify-track4-trihost.gemini-4-neon-high.findings.md` inside the worktree (/Users/sto/workspace/datomworld-p4-r7-readiness/collab/dao-postgraphics/) with: exact commands, per-lane/per-namespace totals, pass/fail, any failures quoted verbatim, environmental blockers. Do not modify source or test files. Do not commit/merge/push.
__zcode_status=$?
if [ "$__zcode_status" -eq 0 ]; then pwd -P > '/var/folders/n0/xl3_1xkn0yd5trpq843l81840000gn/T/zcode-75819eeb-3f7c-448a-91a1-e776a3215604-cwd'; fi
exit "$__zcode_status"