# Tri-host verification round — Track 2 `feat/p4-r4-gui-l1-l2-wiring`

Role: Verification Engineer (agy gemini-4-neon-high, shell allowed).

## Context
Worktree: /Users/sto/workspace/datomworld-p4-r4-wiring, branch feat/p4-r4-gui-l1-l2-wiring (baseline f9a2075de). Uncommitted working diff: src/cljc/dao/postgraphics/profile.cljc, src/cljc/yang/postgraphics/wgpu/ui.cljc, test/dao/postgraphics/gui_semantics_test.cljc, test/yang/postgraphics/wgpu/gui_composition_test.cljc.

Verified on JVM: 4 namespaces 51 tests / 2,447 assertions / 0 failures; kondo 0/0; cljstyle exit 0; native ABI diff 0; agy CONFIRM: CLEAN. Codex rounds did not run CLJS or CLJD. `bb test:changed:list` selects 30 CLJS and 28 CLJD namespaces (the full affected reverse-require closure of profile.cljc + ui.cljc) — list them yourself with `bb test:changed:list` in the worktree and verify the CLJS and CLJD lanes for the affected namespaces.

## Task
Run Node (CLJS) and Dart (CLJD) lanes in the worktree /Users/sto/workspace/datomworld-p4-r4-wiring and report exact results. Use the method from the Track 3/4 tri-host rounds (findings at collab/dao-postgraphics/1798318000-verify-track3-trihost.gemini-4-neon-high.findings.md and 1798336000-verify-track4-trihost.gemini-4-neon-high.findings.md for command shapes):
- Node: cd worktree; ln -sf /Users/sto/workspace/datomworld/node_modules node_modules; ensure antlr generated libs (bb gen:antlr if needed); `clojure -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "..."}'` with the cljs affected set (NOT `clj`); `node target/node-tests.js`; quote totals.
- Dart: `bb src/dev/cljd_agg.clj --only <ns>` for the cljd affected namespaces (one Dart lane at a time on this host); watch for `:cljd Exception` vs `cljd.core/ExceptionInfo` test-matcher pitfalls (the Track 4 round hit that) and for bare `#?(:clj ...)` reader conditionals; restore .flutter-plugins-dependencies if flutter rewrites it.
- If a lane is blocked by an environment gap, say exactly what is missing and what you tried; do not claim a run that did not happen.

## Deliverable
Write `collab/dao-postgraphics/1798367000-verify-track2-trihost.gemini-4-neon-high.findings.md` inside the worktree with: exact commands, per-lane totals, pass/fail, failures quoted verbatim, environmental blockers. Do not modify source or test files. Do not commit/merge/push.
__zcode_status=$?
if [ "$__zcode_status" -eq 0 ]; then pwd -P > '/var/folders/n0/xl3_1xkn0yd5trpq843l81840000gn/T/zcode-0806e180-d7be-4bcd-bf7d-e36717cf7795-cwd'; fi
exit "$__zcode_status"