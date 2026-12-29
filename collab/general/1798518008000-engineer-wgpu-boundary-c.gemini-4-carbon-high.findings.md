Completed-GMT: 2026-12-29 13:35:08 GMT
Completed-Local: 2026-12-29 08:35:08 EST (-0500)
Coding-Agent: agy
Session-ID: b622a719-b553-4bc1-9a6e-2867a27fab80

# Task: dao.postgraphics.web clear contract fix (narrowed from 1798518008000-engineer-wgpu-boundary-c)

Role: Implementation Engineer

Implementers:
- Status-Event: 2026-12-29 08:13:00 EST (-0500) | Model: codex-gpt-6.1-terra | Status: reassigned | Rationale: Third-party quota exhausted (HTTP 429 RESOURCE_EXHAUSTED in run1.log); orchestrator narrowed scope via addendum to Node dao.postgraphics.web-test only and reassigned to agy Gemini Carbon (High) on branch fix/web-clear-contract
- Model: gemini-4-carbon-high | Assigned: 2026-12-29 08:13:13 EST (-0500) | Status: active | Rationale: Reassigned implementation seat on jupiter for fix/web-clear-contract

Base: `1e0d7bd4` (`origin/master`); fix commit: `b7a10757` on branch `fix/web-clear-contract`.

## Root cause per red in `dao.postgraphics.web-test`

Direct reproduction of `dao.postgraphics.web-test` on Node at `origin/master` (`1e0d7bd4`) produced 4 failures across 15 tests / 145 assertions (`rc=1`), all introduced in commit `2acddd10` (`Stage U7 peer and batch cutover and remove 31 manifest paths under reference hold`) when retiring `src/cljs/dao/postgraphics/web/gpu.cljs` per `docs/design/dao.postgraphics.v11.md` section 7:

1. `platform-view-iframe-lifecycle-bounds-split-and-3d-refusal` (`test/dao/postgraphics/web_test.cljs:403`, 1 failure):
   - Production clear contract did not drift; the test migration in `2acddd10` drifted from the Canvas2D software specification.
   - Per `docs/design/dao.postgraphics.software.md` (Backends `web/canvas.cljs` and Cross-cutting decision 1: pixel buffer + single `putImageData` blit), `dao.postgraphics.web.canvas/submit-software!` allocates a full-canvas `ImageData`, initializes it to `(pack/clear-color lowered)` via `clear!`, and blits once with `(.putImageData ctx image 0 0)` before painting any `:draw-2d` or `:text` draws. Neither `web.cljs` nor `web/canvas.cljs` has ever called `ctx.clearRect`, and `fake-canvas` in `web_test.cljs` does not define `:clearRect` on its mock 2D context.
   - In `src/cljs/dao/postgraphics/web.cljs` (`bind-frame-stream!`), when `(:over-canvas platform-host)` is mounted and a frame produces no `:over-layer` pass (`upper` is `nil`), the host submits `[{:target :default :color {:load :clear :clear-value [0 0 0 0]}}]` to `over-canvas` through `present-software!`. Under HTML Canvas2D semantics, `putImageData` at `(0, 0)` across the full `200x100` backing dimensions unconditionally replaces all destination pixels (ignoring composite mode, alpha, transform, and clip) with transparent `[0, 0, 0, 0]`, with zero subsequent draw calls.
   - When `2acddd10` migrated `platform-view-iframe-lifecycle-bounds-split-and-3d-refusal` from `mock-gpu-canvas` (`(is (= 4 (count @passes)) "normal pass + transparent clear pass on over-canvas")`) to `fake-canvas`, it guessed `(is (some #(= :clearRect (first %)) @over-calls))` without executing `dao.postgraphics.web-test` on Node. (In the nightly log, the 80,000-byte zeroed `Uint8ClampedArray` printed in this failure's `actual:` line obscured the remaining 3 failures below.)

2. `canvas2d-refuses-mesh-2d-and-instances-atomically-and-paints-phase3-styles` (`test/dao/postgraphics/web_test.cljs:720-722`, 3 failures + 1 `clj-kondo` unresolved-var warning + 3 `shadow-cljs` `:undeclared-var` warnings):
   - In `2acddd10`, `(def webgpu-capabilities gpu/capabilities)` was removed from `src/cljs/dao/postgraphics/web.cljs` alongside the deleted `dao.postgraphics.web.gpu` namespace, leaving `web/canvas2d-capabilities` (`dao.postgraphics.web.canvas/capabilities`: `:mesh-2d false`, `:instanced-2d false`, `:stencil-clip true`) as the host capability map.
   - Three assertions in `web_test.cljs:720-722` still referenced `web/webgpu-capabilities`, evaluating to `nil` at runtime (`(true? nil)` failing 3 times) and causing `clj -M:kondo --lint test/dao/postgraphics/web_test.cljs` to exit with `rc=2` (`Unresolved var: web/webgpu-capabilities`).

Note on the remaining 2 of the 6 failures in the nightly `dao.postgraphics` Node shard: targeted execution of `dao.postgraphics.web.feature-test` confirmed those 2 failures reside in `dao/postgraphics/web/feature_test.cljs:153` (`unsupported-textures-are-refused-before-paint`), outside the orchestrator addendum's `dao.postgraphics.web-test` scope; `feature_test.cljs` was left untouched.

## Fix applied (`test/dao/postgraphics/web_test.cljs`, commit `b7a10757`)

- No production or design-doc changes were needed because `src/cljs/dao/postgraphics/web.cljs` and `src/cljs/dao/postgraphics/web/canvas.cljs` already implement the documented pixel-buffer + single `putImageData` clear contract (`docs/design/dao.postgraphics.software.md`, `docs/design/dao.postgraphics.v7.md` section 4.3.2).
- Strengthened the non-platform-view frame clear assertions in `platform-view-iframe-lifecycle-bounds-split-and-3d-refusal` without weakening:
  - Snapshots `over-before (count @over-calls)` before ticking the non-platform-view frame so Frame 1's earlier `:putImageData` cannot satisfy Frame 2's clear check.
  - Asserts `(= 1 (count clear-calls))` on `(subvec @over-calls over-before)` (proving a single clear blit with zero overlay draw calls).
  - Asserts `(= [:putImageData 200 100 0 0 (* 200 100 4)] [op (.-width img) (.-height img) x y (.-length (.-data img))])` and `(zeroed-bytes? (.-data img))` across all 80,000 RGBA bytes (returning a boolean so any failure diagnostic stays concise).
- Replaced the three orphaned `web/webgpu-capabilities` assertions in `canvas2d-refuses-mesh-2d-and-instances-atomically-and-paints-phase3-styles` with `(is (true? (:stencil-clip web/canvas2d-capabilities)))` alongside `:mesh-2d false` and `:instanced-2d false` (matching `test/dao/postgraphics/flutter_test.cljd`'s Phase 3 capability assertions).
- Added `^js` type hint on `c` in `mock-dom-container`'s `:remove` helper (`web_test.cljs:95`), eliminating the remaining `shadow-cljs` `:infer-warning` so `dao.postgraphics.web-test` compiles with 0 warnings.

## Verification receipts (every command and `rc`)

- Initial sandbox tool probe:
  - `clj -M:cljs ...` inside sandbox: `rc=1` (`rlwrap` could not create `/home/sto/.clojure_history` on read-only `/home/sto`). Switched to `clojure` with `CLJ_CONFIG=/tmp/clj-config` and `/home/sto/.nvm/versions/node/v26.12.1/bin` on `PATH`.
  - `npm ci --offline --cache /home/sto/.npm --logs-dir /tmp/npm-logs`: `rc=0` (70 packages installed from local cache).
- Pre-fix reproduction on Node (`1e0d7bd4`):
  - `clojure -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^(dao\\.postgraphics\\.web-test)$"}'`: compile exited `rc=0` (4 compiler warnings) with autorun reporting fail; direct `node target/node-tests.js`: `rc=1`, `Ran 15 tests containing 145 assertions. 4 failures, 0 errors.`
  - Pre-fix `clojure -M:kondo --lint src/cljs/dao/postgraphics/ test/dao/postgraphics/web_test.cljs test/dao/postgraphics/web/`: `rc=2` (`test/dao/postgraphics/web_test.cljs:720:26: warning: Unresolved var: web/webgpu-capabilities`).
  - Exploratory shard check (`clojure -M:cljs ... --config-merge '{:autorun false :ns-regexp "^dao\\.postgraphics\\..*-test$"}'` + `node target/node-tests.js`): cancelled during `p4-soak-test` after confirming 0 failures in the preceding 22 namespaces; targeted `node target/node-tests.js --test=dao.postgraphics.web.canvas-test` (`rc=0`, 23 tests, 116 assertions, 0F/0E) and `--test=dao.postgraphics.web.feature-test` (`rc=1`, 7 tests, 20 assertions, 2F/0E) accounted for all 6 nightly shard failures (`4 + 2 = 6`).
- Post-fix lint and whitespace checks:
  - `clojure -M:kondo --lint test/dao/postgraphics/web_test.cljs`: `rc=0` (`errors: 0, warnings: 0`).
  - `git diff --check`: `rc=0`.
- Post-fix Node `dao.postgraphics.web-test` fresh compile + run #1 (`rm -rf .shadow-cljs target/node-tests.js` first):
  - `clojure -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^(dao\\.postgraphics\\.web-test)$"}'`: `rc=0` (`138 files, 137 compiled, 0 warnings`, autorun `Ran 15 tests containing 145 assertions. 0 failures, 0 errors.`).
  - `node target/node-tests.js --test=dao.postgraphics.web-test`: `rc=0` (`Ran 15 tests containing 145 assertions. 0 failures, 0 errors.`).
- Post-fix Node `dao.postgraphics.web-test` fresh compile + run #2 (`rm -rf .shadow-cljs target/node-tests.js` first):
  - `clojure -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^(dao\\.postgraphics\\.web-test)$"}'`: `rc=0` (`138 files, 137 compiled, 0 warnings`, autorun `Ran 15 tests containing 145 assertions. 0 failures, 0 errors.`).
  - `node target/node-tests.js --test=dao.postgraphics.web-test`: `rc=0` (`Ran 15 tests containing 145 assertions. 0 failures, 0 errors.`).
- Post-fix JVM suite:
  - Initial sandboxed `clojure -M:test ...`: `rc=1` (sandbox lacked `/home/sto/.gitlibs` mount for `cognitect-labs/test-runner`).
  - Unsandboxed run including out-of-subsystem `dao.gui.interaction-test`: `rc=1` (all 25 `dao.postgraphics.*` namespaces passed 0F/0E; `dao.gui.interaction-test` had 68F/14E at master).
  - Canonical `dao.postgraphics` JVM subsystem suite (`clojure -M:test -e :slow` across all 25 `dao.postgraphics.*` JVM test namespaces: `batch-ownership-test`, `canvas-multiview-test`, `canvas-ordered-segments-test`, `canvas-projection-test`, `constructed-audit-test`, `derive-test`, `font-test`, `geometry-test`, `gui-semantics-test`, `math-test`, `p1-shaders-test`, `p4-soak-test`, `packing-test`, `path-test`, `profile-test`, `query-test`, `raster-test`, `terminal-async-accounting-test`, `terminal-test`, `uast-test`, `view-test`, `w3-integration-test`, `w3-oracle-test`, `wgpu.terminal-test`, `world-test`): `rc=0` (`Ran 445 tests containing 4993 assertions. 0 failures, 0 errors.`).
