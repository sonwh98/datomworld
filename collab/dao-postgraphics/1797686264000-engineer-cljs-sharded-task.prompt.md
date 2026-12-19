Created-GMT: 2026-12-19 13:17:00 GMT
Created-Local: 2026-12-19 21:17:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (ZCode CreateSession, deepseek-v4-pro)
# Task: Implement formal `bb test:cljs-sharded` per closed study — repo change
Role: Build & Test Infrastructure Engineer
Implementers:
- Model: deepseek-v4-pro | Assigned: 2026-12-19 21:17 +07 | Status: active | Rationale: study (1797648577000) closed with measured design + prototype on jupiter; implementation is mechanical follow-through

## Inputs (read first)
1. Study findings: collab/dao-postgraphics/1797648577000-engineer-sharded-cljs-r3.claude-opus-5-5.findings.md (design A: compile-once/run-many via --test=ns,list; parity/coverage/reconciliation contract; runner2.sh semantics; integration bullets: CLJS_WORKERS override, inventory-authority, one-lane-per-host slot held across stages, immutable per-run log dir, serial entry KEPT)
2. Prototype scripts (reference, do not copy verbatim): jupiter ~/ci/datomworld-shard-proto/tools/shard-proto/{runner2.sh,plan.clj,r3-compile.sh}
3. Existing precedent for sharding: bb.edn quick-sharded task + its -m quick-sharded runner ns; src/dev/node_shard.clj selector precedent (study §27 note: fast lane must NOT force DATOM_SLOW_TESTS)
4. docs/agents/build-n-test.md (lane rules: suite-scale remote, one-lane-per-host, tmux)

## Deliver (branch feat/cljs-sharded-task off origin/master; NOTE: D2 branch will merge tonight adding demo:* tasks to bb.edn — keep your bb.edn change minimal/local so the later merge is clean; rebase before final push and re-run focused verification post-rebase)
1. `bb test:cljs-sharded [--workers N]` (+ CLJS_WORKERS env default 8): prerequisites once (deps, antlr, REPL build per existing test:cljs :depends), compile :test bundle once with autorun disabled, inventory via the emitted runner --list, static partition WHOLE namespaces (never split a namespace), N concurrent node processes, per-shard logs under an immutable run dir, reconciliation gate (ns union == inventory, no dupes, every shard summary present, aggregate count parity vs the serial baseline constant updated per current master counts, any child rc!=0 => lane rc!=0), 6 MiB V8 stack preserved.
2. Keep `test:cljs` serial untouched. G2/quick wiring: leave existing callers alone (chain scripts adopt via the new task name) — note adoption in build-n-test.md as a short section (tmux-compatible, one-lane-per-host caveat).
3. Qualification per study rule: run serial test:cljs and sharded on the SAME commit in a jupiter scratch clone (tmux session named cljs-qualify; NO touching ~/ci/datomworld-d8 — chain8 is mid-run; use ~/ci/datomworld-shard-proto or a fresh clone); compare totals/coverage/failure-signatures; then a forced-failure probe (temp broken ns in the scratch clone, never in the repo) proving the sharded lane goes red. Record both walls.
4. Findings -> collab/dao-postgraphics/${N}-engineer-cljs-sharded-task.deepseek-v4-pro.findings.md: Completed header; task diff; qualification evidence (serial vs sharded counts + walls + forced-failure red); commit+push branch; no master merges.
