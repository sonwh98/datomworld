Created-GMT: 2026-12-30 13:42:30 GMT
Created-Local: 2026-12-30 20:42:30 +07
Coding-Agent: glm
Session-ID: 6b7dc755-92e3-4b28-b466-22c63c901bb6
# Task: engineer-repin-layout-integration-goldens
Role: Engineer
Implementers:
- Model: glm-5.3 | Assigned: 1798638150000 | Status: active | Rationale: Re-pin the 7 stale golden BLAKE3 digests in test/dao/gui/layout_integration_test.cljc after wgsl-2/3/5 shader updates

# Task: Re-Pin Stale Golden BLAKE3 Digests in `test/dao/gui/layout_integration_test.cljc`

## Problem
`test/dao/gui/layout_integration_test.cljc` (around line 850–910, `deterministic-replay-and-golden-hash-parity`) has 7 pinned BLAKE3 digests (for scales `1.0`, `1.25`, `1.5`, `1.75`, `2.0`, `2.25`, `2.5`) that drifted when upstream `wgsl-2`/`wgsl-3`/`wgsl-5` updated emitted WGSL shader bytes in `yang.postgraphics.wgpu` (`draw2d.cljc` / `shaders/*`).

## Authorized Scope
- Edit ONLY `test/dao/gui/layout_integration_test.cljc`.
- Do NOT touch any production source file.

## Requirements
1. Confirm that running `dao.gui.layout-integration-test` produces identical deterministic BLAKE3 digests across repeated runs and across runtimes (JVM, Jolt, CLJS/Node, CLJD/Dart).
2. Update the 7 pinned golden BLAKE3 digests in `test/dao/gui/layout_integration_test.cljc` to match the deterministic post-`wgsl-5` (`master@c1911c023`) output, and add a brief 1-line comment noting the re-pin after `wgsl-5` shader emission migration.
3. Verify FOREGROUND (no backgrounding):
   - JVM: `clojure -M:test -n dao.gui.layout-integration-test`
   - Jolt: `sh -c '. build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj dao.gui.layout-integration-test'`
   - Targeted CLJS/Node: `clj -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "dao\\.gui\\.layout-integration-test"}'` + `NODE_PATH=/Users/sto/workspace/datomworld/node_modules node target/node-tests.js --test=dao.gui.layout-integration-test` (do NOT create untracked `node_modules` symlinks; if any tracked file like `.flutter-plugins-dependencies` is dirtied by CLJD, restore it with `git checkout -- <file>`)
   - CLJD/Dart: `bb src/dev/cljd_agg.clj --only dao.gui.layout-integration-test`
4. Run `git diff --check` and `git status --short`, and report exact diff + counts across all 4 runtimes.
