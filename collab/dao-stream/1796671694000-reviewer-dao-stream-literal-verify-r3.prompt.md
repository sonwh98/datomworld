Created-GMT: 2026-12-07 19:28:14 GMT
Created-Local: 2026-12-08 02:28:14 +07

# Task: Verification Pass r3 — Final CLJD + Lint Confirmation for `dao.stream.literal`

Role: Reviewer (Cross-family final verification pass)
Mode: Read-only on tracked files (`Edit` and `Write` are disabled; do NOT modify or commit any tracked file, and clean up every temporary shim or test copy under `target/` before finishing).

## Changes Since Verify r2
Read `/Users/sto/workspace/datomworld/collab/dao-stream/1796669730000-reviewer-dao-stream-literal-verify-r2.glm-5.4.findings.md`.
The following surgical fixes were applied in `/Users/sto/workspace/datomworld-dao-stream-literal`:
1. `test/dao/stream/literal_test.cljc:101`: updated `#inst "2020-01-01T00:00:00Z"` to `"#dao/stream {:app/data #inst \"2020-01-01T00:00:00.000Z\"}"` so pinned `sonwh98/clojuredart` (`7d00ee2a`) parses the timestamp into a `DateTime` and exercises `dao.stream.literal`'s `:non-inert` rejection directly.
2. `docs/design/dao.stream.literal.md:48-51,185-196`:
   - Added `CLJD` (scoped `*data-readers*`) alongside CLJ, CLJS, and Jolt in the Explicit per-host reading invariant (`:48-51`).
   - Documented pinned CLJD's `#inst` fractional-second reader caveat (`:192-193`).
   - Added commit `45fe5194` alongside `v0.8.23` in the Pinned Jolt note (`:195`).
(No changes were made to `src/cljc/dao/stream/literal.cljc` or `src/dev/jolt_j2_lane.clj`.)

## Verification Scope (in `/Users/sto/workspace/datomworld-dao-stream-literal`)
1. Inspect `git diff` and the updated lines in `test/dao/stream/literal_test.cljc` and `docs/design/dao.stream.literal.md`.
2. Execute:
   - **CLJD** (offline pub cache shim under `target/`, cleaned up afterwards): `cljd compile dao.stream.literal`, `cljd compile dao.stream.literal-test`, and `bb src/dev/cljd_agg.clj --only dao.stream.literal-test`. Confirm all 5 deftests pass (and 90/90 assertions if verified).
   - **JVM**: `clojure -M:test -n dao.stream.literal-test`
   - **CLJS (Node)**: `clj -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^dao\\.stream\\.literal-test$"}'` and `NODE_PATH=/Users/sto/workspace/datomworld/node_modules node target/node-tests.js`
   - **Jolt**: `. /Users/sto/workspace/datomworld/build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj dao.stream.literal-test`
   - **Gates & Lint**: `bb test:jolt-j2-manifest`, `bb check:node-discovery`, `clj-kondo --lint src/cljc/dao/stream/literal.cljc test/dao/stream/literal_test.cljc`, `cljstyle check src/cljc/dao/stream/literal.cljc test/dao/stream/literal_test.cljc`
3. Clean up every temporary shim/file under `target/` and verify `git status --short` shows only the 4 expected files.

## Output Format
- **Summary & Verdict**: `READY`, `READY WITH MINOR FIXES`, or `NOT READY`
- **Verification Table** (CLJ, CLJS, CLJD, Jolt, manifest, `check:node-discovery`, `clj-kondo`, `cljstyle`) with exact observed counts and exits
- **Remaining Minor / Non-Blocking Items** (if any)
- **Cleanliness Proof** (`git status --short`)
