Created-GMT: 2027-01-01 21:13:31 GMT
Created-Local: 2027-01-02 04:13:31 +07 (Asia/Ho_Chi_Minh)
Coding-Agent: agy
Session-ID: pending (provider-generated)
# Task: Earth/Moon Slice 0D fix round — codex r1 REJECT findings + Architect dispositions (round r3)
Role: Frontend & Graphics Engineer
Implementers:
- Model: gemini-4-neon-high (agy) | Assigned: 2027-01-02 04:13:31 +07 | Status: active | Rationale: same implementer family as commit 1588c4b6; fix round per codex r1 review + binding Architect dispositions.

You are fixing **Slice 0D** after an adversarial review REJECT. You wrote the original code (commit `1588c4b6` in this worktree). Work ONLY in `/Users/sto/workspace/datomworld-earth-moon-0d`, branch `feat/earth-moon-0d` (base now `dca37e637` — READ IT FIRST, it contains the orchestrator's CLJD reader-conditional fix for you to keep). You MAY commit and push the branch. Never touch master.

## Read first (absolute paths)

1. Review findings (your fix list): `/Users/sto/workspace/datomworld/collab/dao-star/1798840100000-reviewer-earth-moon-slice-0d-gate4-r1.gpt-6.3-astra.findings.md`
2. BINDING Architect dispositions (govern every open question): `/Users/sto/workspace/datomworld/collab/dao-star/1798844000000-architect-slice-0d-review-dispositions-r2.gemini-4-neon-high.findings.md`
3. Your prior findings + original ruling + survey: `1798836125000-...findings.md` (worktree collab), `1798829103000-architect-...findings.md`, `1798829103000-orchestrator-...findings.md` (main checkout collab/dao-star/)

## The fix list (ALL mandatory; dispositions cited inline)

**BLOCKER-1 / B2+B3 zero-dispatch preflight (Architect Q3 — Option b-strict)**: add private `preflight-display-batch!` in `src/cljc/yang/postgraphics/wgpu/composer_flow.cljc`, invoked inside `submit-display!`'s `number` closure immediately after link/finalize and before returning to hand-off. Pure virtual projection fold over `(:commands numbered)` from virtual tables seeded from `device` (`:surfaces`, `:resources`+`:backings`, `:programs`) — do NOT call `boundary/append!` or mutate `device`. Track setup commands (resource put/patch/release + program puts incl. bindings/formats/extents/revisions). Per `:render` step: (B2) refuse `:validation` on target aliasing (surface twice, overlapping texture subresources, depth-alias), write+sample overlap in-step, sampler-kind binding mismatches; verify existence + `:render-attachment` usage + exact expected-revision and consecutive `next-revision` chaining (advance virtual revisions per step; `:missing-dependency`/`:stale` otherwise). (B3) resolve color/depth formats (surface `:format` or virtual texture) and refuse `:validation` on mismatch when known; resolve render extent (surface `:extent` or texture `[w h]`) and bounds-check every `:scissor`/`:viewport` (`:extent-out-of-bounds`) when known. Surface slot: verify exists + `:generation` matches (`:stale`). NEVER convert live `:pending` backpressure into `:plan-refused` (async `:busy` tests must stay intact). Keep `composer/link`, `composer.cljc` publics, `portal.cljc` publics (3 defns), and `dao/nao/wgpu/**` untouched. Rewrite `portal_test.cljc:625-664`: for EVERY B1 (missing-dependency), B2 (write+sample on TEXTURE slot `[1 0]` — fix the `[1 1]` sampler-slot bug; target aliasing; stale revision), B3 (format mismatch; configured-surface shrink; one closed-plan `:commands` variant) via `submit-display!` assert: `:refused`/`:plan-refused`/expected `:cause`, `(nil? (:plan result))`, 0 host execute invocations + 0 `:dao.nao.wgpu/dispatched` facts, unchanged `(mock/accounting ...)` + `:last-request` before/after, `(false? (:frozen? @arbiter))` then a clean valid plan succeeds on the SAME arbiter. Run regression: `yang.postgraphics.composer-flow-test`, `yang.postgraphics.wgpu.composer-test`, `dao.postgraphics.p4-soak-test`, `dao.star.wgpu-ui-stream-test` (JVM) — all must stay green.

**BLOCKER-2 (CLJD reader trap)**: ALREADY FIXED by the orchestrator in `dca37e637` (`#?(:cljd nil :clj ...)` gates; verified compiling). Keep it working; you may align to `#?@(:cljd [] :clj [...])` only if you re-verify cljd compile + all tests. Do not regress it.

**BLOCKER-3 (CLJS integer?)**: `scene_world_test.cljc:249` — replace `[32.0 32]` extent with genuinely fractional `[32.5 32]` so the refusal test is portable across CLJ/CLJS/CLJD; document (in a comment) the mathematical-integer acceptance contract.

**MAJOR A5 (portal.cljc:380-386)**: inline portals require EXACTLY `[(:root node)]` children; external portals require the field ABSENT. Add omitted/nil/empty/extra-child refusal rows.

**MAJOR target-extent divergence (portal.cljc:166-201,812-835)**: preserve the original INTEGER framebuffer extent and pass the same integer dimensions to BOTH the portal-quad path and the draw2d HUD path (draw2d's JVM `integer?` at draw2d.cljc:3977-3979 rejects doubles). Add a test with explicit target extent ≠ DPR-derived extent.

**MAJOR fonts (Architect Q1 — Option a)**: admit `:font/default` in draw2d.cljc:4937-4948's `paragraph-vertices` alongside `#{:font/monospace :font/system-monospace}`, realized through the EXISTING embedded atlas (`text/atlas-rgba-bytes`, `text/measure-text-advance`, `text/text-quad-vertices`). ZERO new public defns; ZERO shader/atlas changes. Keep fail-closed: `:font/serif`, custom fonts, non-400 weight, `:italic?`, `:wrap?`, unsupported align, non-ASCII text still refuse `:unsupported-paragraph`. Add: (i) compiled-GUI canonical HUD integration test — build a canonical-shaped `:gui/stack` (`:gui/viewport-3d` external portal + sibling `:gui/row` with `:gui/button` + unstyled `[:gui/text {:value "Pause"}]`) via the yang.gui compile path, lower through `portal/lower-portal-fragment`, assert `:ok`, `:draw2d/glyph` ops + atlas texture put AFTER the portal quad in painter order, settle through `composer_flow/submit-display!` + mock; (ii) negative font-refusal test (`:font/serif`, non-ASCII) with zero commands.

**MAJOR zero-light binding (scene_world.cljc:595-612,637-640)**: when logical light count is 0, emit the 96-byte minimum binding with one zeroed light per `docs/design/dao.postgraphics.v10.md:251`; declare + test the minimum size.

**MAJOR light direction + transforms (scene_world.cljc:150-155,539-568,703)**: transform light DIRECTIONS with homogeneous w=0 (never `scene/pose-point`); compose camera and light poses with their accumulated ancestor transforms (own-model + ancestors) instead of discarding them. Tests: light under a transformed group produces a correct (non-zero, correctly-rotated) direction; camera under a translated group sees the translated view.

**MAJOR CPU oracle fidelity (scene_world.cljc:817-823,891-899 + fixture textures)**: decode sRGB texels BEFORE filtering interpolation; keep unnormalized transformed normals until fragment shading (normalize AFTER interpolation, matching mesh.wgsl:125,133). Add a fixture with CONTRASTING texels (not constant) asserting the CPU oracle matches the hardware sRGB sampling convention within tolerance, and a nonuniform-scale mesh case for post-interpolation normalization.

**MAJOR A7 + instances scope (Architect Q2 — Option b)**: validate BOTH declared texture refs (`:scene/geometry :texture` when present AND `:material :base-color` when present) against `:textures` BEFORE choosing the effective texture — shadowed prototype refs can never escape A7; negative test for the shadowed case. SCOPE CORRECTION: `:scene/instances` (bulk) stays FAIL-CLOSED refused (`:unsupported-scene-node` / `:node-kind-unsupported`) in Slice 0D — single `:scene/instance` (without `:skin`/`:morphs`/`:attributes`) + `:scene/geometry` remain the supported surface; document the amended contract in the ns docstring.

**MAJOR fail-closed geometry (scene_world.cljc:316-363,758-772)**: absent indices, per-vertex `:colors`, and `:double-sided? false` must be HONORED or FAIL-CLOSED REFUSED before `:ok` — no silent zero-count draws, no ignored colors, no unconditional `:cull :none` against explicit sidedness. Choose the minimal honest behavior per field (sequential index generation where supported; refuse what you do not implement) and add refusal/behavior tests.

**MAJOR fixture node IDs (gate4_fixture.cljc:188-217)**: replace qualified `(keyword (name (:id p)) "viewport")` IDs with valid unqualified ones; assert `(empty? (world/structural-diagnostics ...))` for every POSITIVE fixture world.

**MINOR A3/A1 (portal.cljc:292-304,389-407 + tests)**: accept explicit identity transforms in A3 (refuse only non-identity/non-translation); distinguish panels that EMBED a reachable portal/UI (A1 refusal) from ordinary unsupported panels (A6); add both cases.

**MINOR Tier-4 tightening (gate4_portal_shaders_test.cljc:226-243 + fixture)**: sentinel probes compare EXACT equality on the live path (±0); add an uncovered Portal-2-over-Portal-1 probe and a Portal-2-exclusive probe to frame D (outside the HUD rect). Regenerate `goldens.edn` via the live harness (export.clj + browser.mjs on this MacBook — verified working here); goldens must remain real device captures, never hand-written.

**A4 partial-clip allocation**: when a portal is partially clipped, allocate offscreen attachments to the CLIPPED destination extent (or document + verify clipped composite rect/scissor/UV mapping so Tier-1 clipped-extent assertions match).

## Portability law (unchanged, now proven twice)

Unconditional `deftest` in `.cljc`; JVM-only code inside deftest bodies behind reader conditionals; the cljd reader HONORS `:clj` — every `#?(:clj ...)` branch that pulls JVM-only deps or symbols needs a preceding `:cljd nil` (or `:cljd []` splice) gate. Verify with an actual `clj -M:clojuredart:cljd compile <ns>` (NOT the `:dbg` alias — it lacks the test classpath).

## Verification battery (report verbatim outputs)

1. `clojure -M:test -n yang.postgraphics.wgpu.scene-world-test -n yang.postgraphics.wgpu.portal-test -n dao.postgraphics.gate4-portal-shaders-test`
2. Regression (JVM): `clojure -M:test -n yang.postgraphics.wgpu.scene-lowering-test -n yang.postgraphics.wgpu.raster-test -n yang.postgraphics.wgpu.composer-test -n yang.postgraphics.wgpu.gui-composition-test -n yang.postgraphics.composer-flow-test -n dao.postgraphics.p4-soak-test -n dao.star.wgpu-ui-stream-test -n dao.postgraphics.p1-shaders-test`
3. `zsh -ic 'bb -f src/dev/check_no_cart_dep.clj'` (exit 0)
4. `clojure -M:test -n dao.nao.wgpu.dependency-test` ; `clojure -M:test -n yang.postgraphics.dependency-test`
5. `clj -M:kondo --lint` on every touched file (0 errors, 0 warnings)
6. `zsh -ic 'clj -M:clojuredart:cljd compile dao.postgraphics.gate4-portal-shaders-test'` (exit 0) + `dao.postgraphics.gate4-fixture`
7. `POSTGRAPHICS_GATE4_LIVE=1 clojure -M:test -n dao.postgraphics.gate4-portal-shaders-test -v dao.postgraphics.gate4-portal-shaders-test/live-browser-readback` (real Chrome; if the sandbox blocks the GPU process, rerun per how the environment allows — report exactly what you did)
8. G0 discipline: failing test → run ONLY that test (`-v ns/var`) until green, then re-run the namespace.

## Commit + report

- One commit (or a small sequence if cleaner): `fix(yang.postgraphics): Slice 0D fix round — codex r1 findings per Architect dispositions 1798844000000 (B2/B3 zero-dispatch preflight, fonts, lighting, oracle fidelity, portability)`
- Stage ONLY slice files; push `git push origin feat/earth-moon-0d`.
- Findings: `/Users/sto/workspace/datomworld-earth-moon-0d/collab/dao-star/1798838011000-engineer-earth-moon-slice-0d-wgpu-r3-fixround.gemini-4-neon-high.findings.md` with the standard header (`Completed-GMT/Local`, `Coding-Agent: agy`, `Session-ID: <conversation_id>`, `Model: gemini-4-neon-high`), a finding-by-finding disposition table (finding → what changed → test proving it), exact command outputs, live-goldens provenance statement, and remaining UNFINISHED items (report honestly, never claim unrun checks).
