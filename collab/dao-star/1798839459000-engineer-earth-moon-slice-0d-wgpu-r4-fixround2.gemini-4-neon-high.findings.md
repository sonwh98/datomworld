Completed-GMT: 2027-01-01 21:47:30 GMT
Completed-Local: 2027-01-02 04:47:30 +07 (Asia/Ho_Chi_Minh)
Coding-Agent: agy
Session-ID: c1d9c661-67f6-4fe9-b92a-a7d8487007ab
Model: gemini-4-neon-high

# Slice 0D Fix Round 2 Findings (r4 — Codex r2 STILL-REJECT N1–N6)

- **Branch**: `feat/earth-moon-0d`
- **Base commit**: `f7fc5fe4ca8596d0eac82fcc5b7a53e7d61e9c70`
- **Fix commit**: `fd19bbd2244262264bf6db0d5463bf86c84f0ca7` (`fix(yang.postgraphics): Slice 0D fix round 2 — codex r2 N1–N6 (preflight generation/view validation, atlas predecessor chain, per-step compute snapshot, A3 canonicalization)`)
- **Touched files (3 slice files only)**:
  - `src/cljc/yang/postgraphics/wgpu/composer_flow.cljc`
  - `src/cljc/yang/postgraphics/wgpu/portal.cljc`
  - `test/yang/postgraphics/wgpu/portal_test.cljc`
- **Public surface & boundaries unchanged**: `+0` new public `defn`s in `composer_flow.cljc`, `portal.cljc`, or `scene_world.cljc`; `dao/nao/wgpu/**`, `composer.cljc`, `draw2d.cljc`, `scene_world.cljc`, shaders untouched; `.flutter-plugins-dependencies` unstaged.
- **Goldens & wire corpus**: `test/fixtures/postgraphics/gate4/goldens.edn` and `test/fixtures/postgraphics/gate4/wire.json` are **UNCHANGED** (0 bytes modified).

---

## Finding-by-Finding Disposition Table (N1–N6)

| Finding | Severity | What Changed | Proving Test(s) |
|---|---|---|---|
| **N1** — Resource generation & setup ownership | BLOCKER | Seeded `preflight-display-batch!` in `src/cljc/yang/postgraphics/wgpu/composer_flow.cljc` with `:last-generation` and `:evicted` from `device`. Added `preflight-check-gen!` (comparing `:generation` and `:unreadable?`, throwing `:stale` on mismatch) and unified `preflight-reference!` across all resource references (binds, targets, vertices, index, uploads, copy src/dst, readback, patch). Mirrored `boundary.cljc:383–428` in `:put` (fresh allocation increments `:last-generation`, replacement `:put` verifies `owned-version?` + `expected+1` and allocates a fresh backing generation, restore `:put` validates `:evicted` `[generation revision digest]` + descriptor and preserves generation without advancing `:last-generation`) and `:release` (`owned-version?` or omitted ownership). | `yang.postgraphics.wgpu.portal-test/submission-time-refusals-dispatch-nothing`: (1) Codex counterexample — closed plan with mutated `[:dao.nao.wgpu/steps 1 :ops 0 :bind [1 0] :generation]` (correct revision `[2 0]`) → `:refused` / `:plan-refused` / `:stale`, 0 host calls, 0 dispatched facts, unchanged accounting, unfrozen reusable arbiter; (2) Allocation-between-link-and-submit closed plan (`mock-after-alloc`) → `:refused` / `:plan-refused` / `:stale`, 0 host calls. |
| **N2** — Attachment view & sampled usage validation | BLOCKER | Seeded virtual texture descriptors with `:view-formats` and `:dimension`. Added `preflight-image-range!` mirroring `boundary.cljc:248–274` (texture kind, mip bounds, layer/origin/extent bounds, block alignment, `:view-formats` allowlist, creation vs view dimension compatibility, aspect) and invoked it in `preflight-target` BEFORE deriving effective format/extent. Added sample-count checks (`[4 1]` resolve, uniform sample count across attachments, op `:multisample :count`, depth/stencil format constraints) and `preflight-bind-resource!` mirroring `boundary.cljc:467–515` (enforcing `:sampled`, `:uniform`, `:storage`, `:storage-binding`, `:vertex`, `:index`, `:copy-src`, `:copy-dst` usage and resource kind/dim/sample-type checks). | `yang.postgraphics.wgpu.portal-test/submission-time-refusals-dispatch-nothing`: (i) `:layer 1` on single-layer offscreen attachment (authored + closed) → `:refused` / `:plan-refused` / `:validation`, 0 host calls; (ii) `:rgba8unorm` backing without `:view-formats` + explicit `:rgba8unorm-srgb` attachment view (authored + closed) → `:refused` / `:plan-refused` / `:validation`, 0 host calls; (iii) sampled read from texture lacking `:sampled` usage → `:refused` / `:plan-refused` / `:validation`, 0 host calls. |
| **N3** — Atlas predecessor chain | MAJOR | Seeded `:atlas-pending-revision` from `device`'s immutable `:options :atlas-ids`, `:writer-claims`, and `:pending` (`(= backing (:atlas claim-plan))` and `(= :waiting-atlas (:status claim-plan))`) plus `:busy-writer?` for live writer claims. In `:patch`, waiting-atlas patches validate against `:atlas-pending-revision` (advancing the projected pending revision on chained patches), while ordinary `:busy-writer?` resources (and non-patch references to busy/waiting-atlas resources) never turn live backpressure into `:plan-refused`. | `yang.postgraphics.wgpu.portal-test/preflight-n3-waiting-atlas-predecessor-chain-accepted`: committed `:atlas` `[1 0]`, pinned by incomplete readback, queued `:waiting-atlas` writer `[1 0]`→`[2 0]`; successor patch `[2 0]`→`[3 0]` accepted by preflight (`:status :ok`, queued as `:waiting-atlas` with `:writes {[4 1] [3 0]}`), while duplicate `[1 0]`→`[2 0]` refuses pre-dispatch (`:plan-refused` / `:stale`, 0 host calls). |
| **N4** — A3 canonicalization | MINOR | Updated `walk-ui` in `src/cljc/yang/postgraphics/wgpu/portal.cljc` so any `:ui/group` that is a portal ancestor (`(> (count (:portals acc')) (count (:portals acc)))`) with an admitted `:transform` is canonicalized to `[:translate tx ty]` in `:occurrence-world`, guaranteeing `draw2d/parse-transform` never sees `:quaternion`, empty `:compose`, or row-major `:matrix9` on portal-path ancestors while leaving sibling HUD groups untouched. | `yang.postgraphics.wgpu.portal-test/a3-accepts-explicit-identity-transforms` (exercises full identity & pure-translation table on `:portal`, ancestor `:portal-viewport`, and shared ancestor `:root`, asserting canonical `[:translate tx ty]` in `:occurrence-world` and `:ok` lowering) + `n4-canonicalized-ancestor-transforms-settle-through-arbiter` (settles `:quaternion`, `[:compose]`, and `:matrix9` on `:root` through `cf/submit-display!` + mock). |
| **N5** — Compute per-step snapshot | MAJOR | Refactored `preflight-compute-step` (and `preflight-render-step`) in `src/cljc/yang/postgraphics/wgpu/composer_flow.cljc` to evaluate ALL ops against the step-entry `vstate`, track intra-step `:access` (`:reads` / `:write` overlap) and deferred `:writes` via `preflight-reference!`, and commit projected writes once at step completion (`preflight-commit-writes`), mirroring `boundary.cljc:314–337,725–730`. | `yang.postgraphics.wgpu.portal-test/preflight-n5-compute-step-uses-step-entry-snapshot-and-tracks-intra-step-access`: intra-step read-after-write (authored + closed) and intra-step write-after-write refuse pre-dispatch (`:refused` / `:plan-refused` / `:validation`, 0 host calls); inter-step chaining (step 0 writes `[1 0]`→`[2 0]`, step 1 reads `[2 0]`) succeeds (`:status :ok`, 0 in-flight). |
| **N6** — Sampler test isolation | MINOR | Updated `hazard-sampler` in `test/yang/postgraphics/wgpu/portal_test.cljc` to bind an existing, non-overlapping texture resource (`earth-tex-id`, asserted `not=` `color-id` and `depth-id`) to sampler slot `[1 1]`, isolating the `:sampler`-kind guard from the write+sample overlap loop. | `yang.postgraphics.wgpu.portal-test/submission-time-refusals-dispatch-nothing` (`B2 / N6: sampler-slot binding kind mismatch on [1 1] with non-overlapping texture refuses pre-dispatch`). |

---

## Verification Battery (Verbatim Outputs)

### 1. Slice 0D core suite
```
$ clojure -M:test -n yang.postgraphics.wgpu.scene-world-test -n yang.postgraphics.wgpu.portal-test -n dao.postgraphics.gate4-portal-shaders-test
Loading initial Timbre config from: :default

Running tests in #{"test"}

Testing dao.postgraphics.gate4-portal-shaders-test

Testing yang.postgraphics.wgpu.portal-test

Testing yang.postgraphics.wgpu.scene-world-test

Ran 49 tests containing 984 assertions.
0 failures, 0 errors.
```

### 2. Regression suite (8 namespaces)
```
$ clojure -M:test -n yang.postgraphics.wgpu.scene-lowering-test -n yang.postgraphics.wgpu.raster-test -n yang.postgraphics.wgpu.composer-test -n yang.postgraphics.wgpu.gui-composition-test -n yang.postgraphics.composer-flow-test -n dao.postgraphics.p4-soak-test -n dao.star.wgpu-ui-stream-test -n dao.postgraphics.p1-shaders-test
Loading initial Timbre config from: :default

Running tests in #{"test"}

Testing dao.postgraphics.p1-shaders-test

Testing dao.postgraphics.p4-soak-test

Testing dao.star.wgpu-ui-stream-test

Testing yang.postgraphics.composer-flow-test

Testing yang.postgraphics.wgpu.composer-test

Testing yang.postgraphics.wgpu.gui-composition-test

Testing yang.postgraphics.wgpu.raster-test

Testing yang.postgraphics.wgpu.scene-lowering-test

Ran 171 tests containing 3856 assertions.
0 failures, 0 errors.
```

### 3. No-cart dep check, dependency tests, and clj-kondo lint
```
$ zsh -ic 'bb -f src/dev/check_no_cart_dep.clj' && clojure -M:test -n dao.nao.wgpu.dependency-test -n yang.postgraphics.dependency-test && clj -M:kondo --lint src/cljc/yang/postgraphics/wgpu/composer_flow.cljc src/cljc/yang/postgraphics/wgpu/portal.cljc test/yang/postgraphics/wgpu/portal_test.cljc
No-cart dependency check OK: clj=1066ns/218protected, cljs=864ns/206protected, cljd=850ns/197protected, jolt=1095ns/229protected
Loading initial Timbre config from: :default

Running tests in #{"test"}

Testing dao.nao.wgpu.dependency-test

Testing yang.postgraphics.dependency-test

Ran 3 tests containing 160 assertions.
0 failures, 0 errors.
Loading initial Timbre config from: :default
linting took 1678ms, errors: 0, warnings: 0
```

### 4. ClojureDart compile verification
```
$ zsh -ic 'clj -M:clojuredart:cljd compile dao.postgraphics.gate4-portal-shaders-test dao.postgraphics.gate4-fixture yang.postgraphics.wgpu.portal-test yang.postgraphics.wgpu.scene-world-test'
Compiling cljd.core to Dart 3

Compiling to Dart... @04:46:43
  dao.postgraphics.gate4-fixture
  dao.postgraphics.gate4-portal-shaders-test
  yang.postgraphics.wgpu.portal-test
  yang.postgraphics.wgpu.scene-world-test
...
Compilation succeeded - You rock! 🤘 @04:46:54
```

### 5. Live WebGPU browser readback (goldens & wire unchanged)
```
$ POSTGRAPHICS_GATE4_LIVE=1 clojure -M:test -n dao.postgraphics.gate4-portal-shaders-test -v dao.postgraphics.gate4-portal-shaders-test/live-browser-readback
Loading initial Timbre config from: :default

Running tests in #{"test"}

Testing dao.postgraphics.gate4-portal-shaders-test
Gate 4 browser {:vendor apple, :architecture metal-3}

Ran 1 tests containing 95 assertions.
0 failures, 0 errors.
```
