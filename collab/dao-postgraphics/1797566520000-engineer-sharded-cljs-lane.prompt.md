Created-GMT: 2026-12-18 04:02:00 GMT
Created-Local: 2026-12-18 11:02:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (ZCode CreateSession, deepseek-v4-pro)
# Task: Examine + prototype sharding the serial CLJS/CLJD test lanes
Role: Build & Test Infrastructure Engineer
Implementers:
- Model: deepseek-v4-pro | Assigned: 2026-12-18 11:02 +07 | Status: active | Rationale: read-heavy infra investigation + measured prototype; codex pool busy on Wave D1, glm weekly quota blocked; ZCode channel per seat policy

## Context
jupiter full-lane runs: JVM lane sharded (`bb test:quick-sharded --workers 8`: ~5 h → 82 min). The **CLJS lane is the remaining serial wall**: `test:cljs` = one `shadow-cljs compile test` JVM + one node process running ~5,400 tests sequentially, ~3.5 h at ~3 cores of 48. CLJD (`bb src/dev/cljd_agg.clj`) already aggregates generated Dart tests into a few shard files but runs them sequentially. Goal: examine whether the serial legs can be chunked into concurrently-run test groups, PROTOTYPE it with measurements, and deliver a recommendation — do NOT change bb.edn/CI without the follow-up gate.

## Phase 1 — Analysis (read-only, safe NOW; a live chain5 cljs lane runs on jupiter until ~06:00Z — do NOT add load to jupiter yet)
1. Read `bb.edn` (test:cljs, test:sub:cljs, check:node-discovery, build:yin-repl-node, quick-sharded task), the quick-sharded JVM implementation it shells to (`-m quick-sharded` — find the ns), `src/dev/cljd_agg.clj`, and `shadow-cljs.edn` (:test build: :ns-regexp? :runtime :node? output-dir).
2. Decompose the 3.5 h from the CURRENT live lane's logs on jupiter (read-only): `~/ci/logs/perf-gates/cljs.log` + sub-cljs.log + bb timings — compile vs test-execution split (look for phase markers/timestamp gaps), biggest contributors.
3. Assess three designs with a cost table:
   - **(A) compile-once / run-many**: after one `shadow-cljs compile test`, split test namespaces into N chunks each executed as a separate `node` invocation against the same `target/` artifacts. Verify shadow's node-test entry supports namespace selection (`-m`/`--only`, or per-build `:test` vars); state exactly how.
   - **(B) sharded builds**: N concurrent `test:sub:cljs`-style invocations (subsystem-scoped ns sets), DISJOINT shadow output dirs to avoid cache races; memory per build (measure via wave-a logs / a single local probe on the LAPTOP is allowed); duplicated compile cost vs wall-clock win.
   - **(C) CLJD**: parallelize the existing `flutter test` shard invocations (how many shards exist? measured per-shard cost? any shared build-dir state — dart tool caches?).
4. Correctness constraints to respect in any design: node-lane dependency on `build:yin-repl-node` artifacts; `check:node-discovery` gate once per run; dao.test-slow guards; test isolation assumptions (shared globals? ordering sensitivity — grep for cross-ns fixtures in the worst offenders); the lane's exit-code contract used by chain scripts.

## Phase 2 — Measured prototype (ONLY on jupiter AFTER `test -f ~/ci/logs/chain5.DONE` becomes true — poll it; expected ~06:00-06:30Z; if it hasn't appeared by then, re-check hourly, max 4 h, then deliver analysis-only findings)
- Scratch clone `~/ci/datomworld-shard-proto` (branch: current master; NEVER touch `~/ci/datomworld-wa` or chain dirs).
- Implement the winning design's MINIMUM runnable form OUTSIDE bb.edn (standalone `tools/shard-proto/*` scripts in the scratch clone — do not commit, do not touch the repo).
- Measure: full-lane baseline (from chain5 logs) vs prototype wall-clock at N=4/8 (and the achieved load), plus an integrity check — same test count both sides (expect ~5,300–5,500; report exact delta) and forced-failure spot check (one deliberately failing ns is CAUGHT in a sharded run, not lost).
- CLJD: prototype C trivially if cheap (parallel `flutter test` over existing shards); otherwise spec it.

## Deliverables
Findings → `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1797566520000-engineer-sharded-cljs-lane.deepseek-v4-pro.findings.md`: standard Completed header; phase-1 cost table + the exact mechanism chosen; phase-2 measurements (baseline vs N=4/N=8 wall-clock, load achieved, test-count parity, failure-detection check); recommendation (implement as `bb test:quick-sharded --lane cljs`-style task? CI integration sketch: chain script changes, memory bounds, one-lane-per-host rule impact); honest limits (why any design fails to scale, ordering hazards found). NO repo changes. Two failed prototype attempts → deliver analysis + partial measurements honestly.
