Created-GMT: 2027-01-01 20:42:05 GMT
Created-Local: 2027-01-02 03:42:05 +07 (Asia/Ho_Chi_Minh)
Coding-Agent: agy
Session-ID: pending (provider-generated)
# Task: Earth/Moon Slice 0D — Executable Layer 2 GPU scene + HUD composition (Gate 4), round 2 (resume-by-state)
Role: Frontend & Graphics Engineer
Implementers:
- Status-Event: 2027-01-02 03:30 +07 | Model: glm-5.4 (ZCode Start Plan subagent) | Status: failed | Rationale: Start Plan balance exhausted mid-run ("Insufficient Start Plan balance") after ~110 min; substantial uncommitted partial work left in the worktree; no findings file produced.
- Model: gemini-4-neon-high (agy) | Assigned: 2027-01-02 03:42:05 +07 | Status: active | Rationale: owner-authorized lane with remaining budget (flat subscription); same-family review independence preserved (codex gpt-6.3-astra reviews this work).

You are completing **Slice 0D** of the Earth/Moon → Unified `dao.star` v3 track. A prior delegate died mid-run; its partial work is UNCOMMITTED in the worktree. Resume by state: inspect what exists, fix it, complete it. The architecture is SETTLED by a binding Architect ruling — implement it, do not re-litigate it.

## Workspace (hard bounds)

- Worktree: `/Users/sto/workspace/datomworld-earth-moon-0d` — ALL work here. Branch `feat/earth-moon-0d` (base `master@9f409ac20`, pushed). You MAY commit this slice's files and push the branch. NEVER touch master, never merge, never rewrite history.
- `/Users/sto/workspace/datomworld` is READ-ONLY for you (governing artifacts live there).

## State of the partial work (verified by the orchestrator at 03:45 +07)

Present and PARSE-CLEAN (clj-kondo: 0 errors, 22 warnings — fix the warnings you introduce):
- MODIFIED `src/cljc/yang/postgraphics/wgpu/scene.cljc`
- NEW `src/cljc/yang/postgraphics/wgpu/portal.cljc`, `src/cljc/yang/postgraphics/wgpu/scene_world.cljc`
- NEW tests: `test/yang/postgraphics/wgpu/scene_world_test.cljc`, `test/yang/postgraphics/wgpu/portal_test.cljc`, `test/dao/postgraphics/gate4_fixture.cljc`, `test/dao/postgraphics/gate4_portal_shaders_test.cljc`
- NEW Tier-4 fixture set: `test/fixtures/postgraphics/gate4/` (browser.mjs, mesh.wgsl, draw2d.wgsl, goldens.edn, hashes.edn, wire.json, export.clj)

Known defects to fix first:
1. `test/dao/postgraphics/gate4_portal_shaders_test.cljc:209` — unresolved `System` namespace (JVM-only reference inside a portable `.cljc` test). Portability law: `deftest` declarations UNCONDITIONAL; JVM-only code goes inside the deftest body behind `#?(:clj ... :default ...)` — never wrapping `deftest` (CLJD Dart shard generation fails otherwise).
2. kondo warnings: unused bindings (gate4_fixture.cljc:307, scene_world_test.cljc multiple), inline defs (scene_world_test.cljc:256/282/297/312/334), unused require (`dao.postgraphics.profile` in portal_test.cljc:18), assertion message should be a string (gate4_portal_shaders_test.cljc:100).
3. UNKNOWN completeness: the prior delegate died before running the full gate battery or writing findings. Treat every file as SUSPECT until you have read it against the ruling and run the tests. Its last note mentioned a missing `)` around "the A5 row line 304-306" — kondo reports no syntax errors now, but re-verify the A5 refusal-rule test row semantically (does the table-driven A5 case exist, match rule A5's reasons `:portal-root-unresolved`/`:portal-root-kind`/`:portal-camera-unresolved`/`:unsupported-portal-children`, and assert zero commands emitted?).

## Governing documents (read first, absolute paths)

1. RULING (binding): `/Users/sto/workspace/datomworld/collab/dao-star/1798829103000-architect-slice-0d-portal-strategy-ruling.gemini-4-neon-high.findings.md`
2. Baseline survey: `/Users/sto/workspace/datomworld/collab/dao-star/1798829103000-orchestrator-slice-0d-wgpu-baseline-survey.glm-5.3-flash.findings.md`
3. Plan §5 Slice 0D + §7 Gate 4: `/Users/sto/workspace/datomworld/collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`
4. Original brief (full contract, still in force): `/Users/sto/workspace/datomworld/collab/dao-star/1798829527000-engineer-earth-moon-slice-0d-wgpu.prompt.md`

## Normative core (binding; full detail in the ruling)

- **Option A**: each `:view/portal` → isolated offscreen color (`#{:render-attachment :sampled}`) + depth (`:depth32float`, `#{:render-attachment}`) render step with own clears → single root composite step, portal quads (`fs_image`, premultiplied-over) + HUD draws in exact painter order. Zero device-layer changes.
- **Namespaces**: `yang.postgraphics.wgpu.scene-world` (exactly 3 public defns: `scene-programs`, `lower-scene-world`, `scene-world-cpu-draws`); `yang.postgraphics.wgpu.portal` (exactly 3: `portal-programs`, `validate-portals`, `lower-portal-fragment`); scene.cljc minimal `:depth-compare` edit only. NO edits: `src/cljc/dao/nao/wgpu/**`, `shaders/mesh.cljc` (hash-preserved), `interaction/a11y/software/shade`, `yang.html`, `dao.html.router`, `datomworld.demo.*`.
- **Refusals**: A1–A7 lowering-time in `portal` returning `{:status :refused :reason <kw> :diagnostics [...]}` with zero commands; B1–B3 proven via existing composer/boundary machinery in Tier-3 tests.
- **Offscreen format**: linear-sampled (`:rgba8unorm-srgb` or `:rgba16float`) + mesh `{:target :linear}`; derive offscreen extents from snapped physical dest rect. Locked via Tier-4 golden readback.
- **Gate-4 tiers**: T1 portable command assertions (incl. table-driven A1–A7); T2 CPU-rasterizer sentinel/equal-depth/HUD-exactness/2-portal ordering; T3 `dao.nao.wgpu.mock` settlement + revision chaining `[1 0] -> [2 0]` + B1–B3 zero-dispatch refusals; T4 real-WebGPU goldens (NEW fixture dir; never fake goldens — if real WebGPU is unavailable in this environment, land the harness and report Tier 4 UNFINISHED).

## Verification (exact commands; report verbatim outputs; run from the worktree)

1. `clojure -M:test -n yang.postgraphics.wgpu.scene-world-test` ; `clojure -M:test -n yang.postgraphics.wgpu.portal_test` ; `clojure -M:test -n dao.postgraphics.gate4-portal-shaders-test`
2. `bb -f src/dev/check_no_cart_dep.clj` (must exit 0; use `zsh -ic '...'` if bb is not on PATH)
3. `clojure -M:test -n dao.nao.wgpu.dependency-test` ; `clojure -M:test -n yang.postgraphics.dependency-test`
4. `clj -M:kondo --lint` on all files you touched (0 errors required; fix the warnings you introduced)
5. G0-fix rule: when a test fails, re-run ONLY that test (`-v <ns>/<var>`), never the suite.
If the host sandbox denies ANY command, report the denial verbatim in your findings and continue with what you can — the orchestrator re-runs the full battery itself afterward. Do not claim a check you did not run.

## Commit + report

- Commit message: `feat(yang.postgraphics): Slice 0D executable Layer 2 GPU scene + HUD composition (Gate 4) — Option A isolated offscreen portal clear + painter-order composite per architect ruling 1798829103000`
- Stage ONLY this slice's files (never `git add -A`); commit; `git push origin feat/earth-moon-0d`.
- Write findings to `/Users/sto/workspace/datomworld-earth-moon-0d/collab/dao-star/1798836125000-engineer-earth-moon-slice-0d-wgpu-r2.gemini-4-neon-high.findings.md`, starting with:
  `Completed-GMT: <actual>` / `Completed-Local: <actual +07>` / `Coding-Agent: agy` / `Session-ID: <conversation_id>` / `Model: gemini-4-neon-high`
  Contents: state you found vs state you left (per file), exact test commands + counts + verbatim failures, Gate-4 criteria → tier proof matrix, UNFINISHED items (esp. Tier 4), kondo/gate outputs, residual risks.
- An exit code is not the artifact: inspect your own diffs and findings before reporting. If sandbox denials blocked writes to that path, stage the file at the worktree root under the same name and say so in the report body.
