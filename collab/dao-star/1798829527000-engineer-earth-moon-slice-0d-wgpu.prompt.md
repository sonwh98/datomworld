Created-GMT: 2027-01-01 18:52:07 GMT
Created-Local: 2027-01-02 01:52:07 +07 (Asia/Ho_Chi_Minh)
Coding-Agent: glm
Session-ID: not-applicable (ZCode harness subagent on the Z.AI Start Plan lane; verify providerId=account:zai-start-plan from the child's model-IO rollout)
# Task: Earth/Moon Slice 0D — Executable Layer 2 GPU scene + HUD composition (Gate 4)
Role: Frontend & Graphics Engineer
Implementers:
- Model: glm-5.4 (ZCode Start Plan subagent `engineer-startplan`) | Assigned: 2027-01-02 01:52:07 +07 | Status: active | Rationale: multi-file Clojure graphics/systems implementation on the owner-authorized Start Plan lane; cross-family codex review follows.

You are the Engineer for **Slice 0D** of the Earth/Moon → Unified `dao.star` v3 track. The architecture is SETTLED by a binding Architect ruling — you implement it, you do not re-litigate it. Work ONLY in the named worktree/branch. Report honestly: unfinished work is named unfinished.

## Workspace (hard bounds)

- Worktree: `/Users/sto/workspace/datomworld-earth-moon-0d` — ALL reads/writes/tests happen here.
- Branch: `feat/earth-moon-0d` (based on `master@9f409ac20`, already pushed to origin). Never touch `master`, never merge, never rewrite history. You MAY commit to this branch and push the branch to origin (authorized).
- The main checkout `/Users/sto/workspace/datomworld` is READ-ONLY for you (reference artifacts live there under `collab/dao-star/`).

## Read first (absolute paths)

1. RULING (governs everything): `/Users/sto/workspace/datomworld/collab/dao-star/1798829103000-architect-slice-0d-portal-strategy-ruling.gemini-4-neon-high.findings.md` — Option A portal execution, refusal rules A1–A7/B1–B3, 4-tier Gate-4 test mapping, namespace placement, risk mitigations. Normative core is inlined below.
2. Baseline survey (what exists, file:line): `/Users/sto/workspace/datomworld/collab/dao-star/1798829103000-orchestrator-slice-0d-wgpu-baseline-survey.glm-5.3-flash.findings.md`
3. Governing plan §5 Slice 0D row + §7 Gate 4 row: `/Users/sto/workspace/datomworld/collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`
4. Key sources (in your worktree): `src/cljc/dao/postgraphics/world.cljc` (Layer 1 schema you lower FROM), `src/cljc/yang/postgraphics/wgpu.cljc` (`project` dispatcher), `src/cljc/yang/postgraphics/wgpu/scene.cljc` (CPU rasterizer + `lower-prototype-draw`), `src/cljc/yang/postgraphics/wgpu/draw2d.cljc` (UI lowering, `fs_image` composite path), `src/cljc/yang/postgraphics/wgpu/shaders/{mesh,draw2d,source}.cljc`, `src/cljc/dao/nao/wgpu/{command,boundary,mock}.cljc`, `src/cljc/yang/postgraphics/wgpu/composer.cljc`, `test/dao/postgraphics/p1_fixture.cljc` + `test/fixtures/postgraphics/p1/` (Tier-4 harness pattern), `test/yang/postgraphics/wgpu/scene_lowering_test.cljc` + `composer_test.cljc` (test conventions).

## Ruling — normative core (verbatim binding; full text at the path above)

**Option A**: every `:view/portal` lowers to its own isolated offscreen color (`:texture-use #{:render-attachment :sampled}`) + depth (`:depth32float`, `#{:render-attachment}`) render step with its own color/depth clear, followed by a single root composite render step compositing each portal's offscreen color as a clipped textured quad (`fs_image`, premultiplied-over) in exact painter order alongside 2D UI/HUD draws. Device layer needs ZERO changes (boundary/pass-plan + reference already chain revisions; web encode already does multi-step passes).

**Namespaces (malleability 2–5 public defns each)**:
- NEW `yang.postgraphics.wgpu.scene-world` (`src/cljc/yang/postgraphics/wgpu/scene_world.cljc`), exactly 3 public defns: `scene-programs`, `lower-scene-world`, `scene-world-cpu-draws`. Lowers a Layer 1 `:scene/group` World (3 indexed textured meshes, `:material/blinn-phong` with `:base-color` texture ref + `:base-color-factor` + `:specular` + `:shininess`, `:scene/camera` perspective, `:light/directional` `:pose`+`:illuminance`, `:scene/environment` `:ambient`+`:background`, parameterized `:depth-compare`) into canonical `dao.nao.wgpu` setup commands (incl. texture puts from `:base-color`/`:texture` qualified keyword refs) + one offscreen `:render` step, plus pure CPU-rasterizer draw descriptors from the same lowered state. Requires `dao.postgraphics.world`, `dao.nao.wgpu.command`, `yang.postgraphics.wgpu.scene`, `yang.postgraphics.wgpu.shaders.mesh`. Zero `draw2d` dependency.
- NEW `yang.postgraphics.wgpu.portal` (`src/cljc/yang/postgraphics/wgpu/portal.cljc`), exactly 3 public defns: `portal-programs`, `validate-portals`, `lower-portal-fragment`. Enforces refusal rules A1–A7 + surface bounds (`validate-portals`), resolves external/inline portals against `:worlds`, allocates isolated offscreen attachments per portal, delegates 3D steps to `scene-world/lower-scene-world`, emits the painter-order root composite step (portal quads + HUD draws). Requires `scene-world`, `draw2d`, `dao.postgraphics.world`, `dao.nao.wgpu.command`.
- MINIMAL EDIT `yang.postgraphics.wgpu.scene`: add optional `:depth-compare` (default `:less`) to `rasterize-triangle!`, `rasterize-line!`, `render-3d!`. Zero new public defns.
- NO EDITS: `src/cljc/dao/nao/wgpu/**` (all of it), `yang.postgraphics.wgpu.shaders.mesh` (reuse `shaders/mesh/emit` hash-identically; do NOT churn P1 frozen hashes), `yang.postgraphics.{interaction,a11y,software,shade}`, `yang.html`, `dao.html.router`, anything under `datomworld.demo.*`.

**Refusal rules** (lowering-time in `portal`, return `{:status :refused :reason <kw> :diagnostics [...]}`, ZERO commands emitted):
A1 `:nested-portal-unsupported`; A2 `:portal-in-isolated-group-unsupported` (isolated group, opacity<1, non-source-over blend, mask, backdrop/blur effects; also portal opacity<1); A3 `:unsupported-portal-transform` (anything beyond identity/pure-translation on portal or ancestor chain); A4 `:invalid-portal-extent` / `:portal-extent-out-of-bounds` / `:unsupported-portal-clip` (non-rect clip, out-of-bounds without confining rect clip, pw/ph<1); A5 `:portal-root-unresolved` / `:portal-root-kind` / `:portal-camera-unresolved` / `:unsupported-portal-children` (external portal carrying children; inline portal children ≠ [root-ref]; reconcile gui.cljc:3477 vs draw2d.cljc:4729 — validate in portal.cljc, don't blindly delegate inline portals to draw2d); A6 `:unsupported-portal-interleaving` / `:unsupported-node-field` / `:unsupported-ui-node` / `:unsupported-scene-node` / `:portal-limit-exceeded` (`:cache-layer? true`, disallowed fields `:mask :backdrop :shadow :portal`, `:scene/*` directly under `:ui/group` without portal boundary, 2D UI directly inside `:scene/group`, `:scene/panel` inside portal, >8 portals/frame); A7 `:unresolved-texture-ref` / `:unsupported-depth-compare` / `:unsupported-material-model` (no silent texture fallbacks, no `:material-appearance-approximated` shortcuts — unlike `lower-prototype-draw`).
Submission-time B1–B3 are enforced by EXISTING machinery (`composer/link`, `boundary/render-step`, `composer_flow/submit!` refusals) — your tests must PROVE they hold for portal graphs (B1 missing offscreen backing → `:missing-dependency`; B2 write+sample same subresource / stale revision → `:validation`/`:stale`; B3 extent/format mismatch → refused pre-dispatch).

**Offscreen color-format decision (Risk 1 mitigation — mandatory)**: standardize portal offscreen color attachments on linear-sampled formats (`:rgba8unorm-srgb` or `:rgba16float`, you pick per what `shaders/mesh {:target ...}` + `fs_image` sampling need) paired with the mesh shader's `:linear` target so hardware sRGB decode feeds true linear RGB into `fs_image` — avoid double-gamma. Lock the choice via Tier-4 golden readback assertions. Derive offscreen texture extents from the snapped physical destination rect (same rounding as `draw2d` `physical-placements` — Risk 4).

**Gate-4 tests** — one or more `deftest` per criterion (a)–(e), following the ruling's §3 mapping:
- Tier 1 (plan/command assertions, portable): emitted steps/ops/`command/valid?` per criterion; refusal table A1–A7 (PRIMARY proof for (e) lowering-time).
- Tier 2 (CPU reference rasterizer + compositor oracle, portable): sentinel pre-fill `[255 0 255 255]` outside sub-viewport portal rect untouched after composite; coplanar equal-z triangles B-wins-under-`:less-equal` vs A-wins-under-`:less`; HUD premultiplied-over exactness over portal pixels; 2 overlapping portals independent depth + painter order.
- Tier 3 (`dao.nao.wgpu.mock` + `composer/link` settlement, portable — mock IS portable .cljc per the ruling's correction): full multi-step sequences settle clean, revision chaining `[1 0] -> [2 0]`, B1–B3 refused with zero dispatched commands (`(= 0 (:in-flight (mock/accounting m)))`).
- Tier 4 (real-WebGPU golden pixels, p1-style): NEW fixture set (e.g. `test/fixtures/postgraphics/gate4/` + harness `.mjs` + `.cljc` comparison test mirroring `p1_fixture.cljc`/`p1_shaders_test.cljc`) covering (a) sentinel probes, (b) `"less-equal"` vs `"less"` coplanar frames, (c) HUD-over-portal probes, (d) 3-step 2-portal ordering probes. Do NOT modify existing p1 fixtures. Follow the p1 pattern for how goldens are produced; if real WebGPU execution is not achievable in your environment, land the harness + test with goldens marked pending and report Tier 4 UNFINISHED — never fake goldens.
- Test files (suggested, in your worktree): `test/yang/postgraphics/wgpu/scene_world_test.cljc`, `test/yang/postgraphics/wgpu/portal_test.cljc`, `test/dao/postgraphics/gate4_portal_shaders_test.cljc`. Portability law: `deftest` declarations UNCONDITIONAL in `.cljc` (put `#?(:clj ...)` INSIDE the body if needed, never wrap `deftest` — CLJD Dart shard generation fails otherwise). Fixture for tiers 1–3: a synthetic 3-mesh textured Blinn-Phong World mirroring Earth/Moon topology WITHOUT requiring any `datomworld.demo.*` namespace; texture data supplied in-test (no external image files needed for CPU/mock tiers).

## Non-negotiable constraints

1. Zero `dao.star.cart*` deps from protected namespaces (`bb -f src/dev/check_no_cart_dep.clj` exits 0).
2. `dao.nao.wgpu` closure: `clojure -M:test -n dao.nao.wgpu.dependency-test` green; also `clojure -M:test -n yang.postgraphics.dependency-test` green.
3. No `yang.html`/`dao.html.router` requires; zero touches to sibling-isolated namespaces.
4. Malleability: exactly the ruled public `defn` surfaces; `defn-` for everything else; no namespace exceeds its ruled surface.
5. No new raw-string WGSL where an emitter exists; reuse `shaders/mesh/emit` + `shaders/draw2d` as ruled.

## Verification (run these; report exact counts; single-line commands)

Iterate G0-focused on the JVM lane (laptop-legal): `clojure -M:test -n <your-test-ns> -v <ns>/<var>` while fixing.
Before reporting, run in the worktree (use `zsh -ic '...'` if `bb` doesn't resolve):
1. `clojure -M:test -n yang.postgraphics.wgpu.scene-world-test` and `clojure -M:test -n yang.postgraphics.wgpu.portal_test` and `clojure -M:test -n dao.postgraphics.gate4-portal-shaders-test` (adjust names to what you create)
2. `bb -f src/dev/check_no_cart_dep.clj`
3. `clojure -M:test -n dao.nao.wgpu.dependency-test`
4. `clojure -M:test -n yang.postgraphics.dependency-test`
5. `clj -M:kondo --lint src/cljc/yang/postgraphics/wgpu/scene_world.cljc src/cljc/yang/postgraphics/wgpu/portal.cljc src/cljc/yang/postgraphics/wgpu/scene.cljc <your test files>`
6. Node/CLJS sanity of the new portable namespaces: `bb build:yin-repl-node` prerequisite only if needed; otherwise `clojure -M:cljs -m shadow.cljs.devtools.cli compile test` is run by the orchestrator remotely — you may run the CLJS compile once locally if quick: report the outcome honestly either way.

## Commit + report

- Commit message: `feat(yang.postgraphics): Slice 0D executable Layer 2 GPU scene + HUD composition (Gate 4) — Option A isolated offscreen portal clear + painter-order composite per architect ruling 1798829103000`
- Commit ONLY your slice's files (never `git add -A`); push `git push origin feat/earth-moon-0d`.
- Write your final report to `/Users/sto/workspace/datomworld-earth-moon-0d/collab/dao-star/1798829527000-engineer-earth-moon-slice-0d-wgpu.glm-5.4.findings.md` starting with:
  `Completed-GMT: <actual>` / `Completed-Local: <actual +07 timezone>` / `Coding-Agent: glm` / `Session-ID: <harness subagent id or not-applicable>` / `Model: glm-5.4`
  Contents: what landed (paths), test outcomes (exact commands + assertion counts + failures verbatim), which Gate-4 criteria are proven at which tier, what is UNFINISHED (esp. Tier 4 status), residual risks, kondo/gate outputs.
- An exit code is not the artifact: inspect your own deliverable (read the diffs, re-read the findings file) before reporting.
