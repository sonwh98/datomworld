Created-GMT: 2027-01-01 21:02:00 GMT
Created-Local: 2027-01-02 04:02:00 +07 (Asia/Ho_Chi_Minh)
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: Adversarial review — Earth/Moon Slice 0D (Layer 2 GPU scene + HUD composition, Gate 4), round 1
Role: Reviewer
Implementers:
- Model: gpt-6.3-astra | Assigned: 2027-01-02 04:02:00 +07 | Status: active | Rationale: cross-family adversarial review (GPT reviews Gemini-authored code); fresh thread per orchestrator.md session-continuity (new slice = new thread; prior track thread 01a2cba7 closed R16b on earlier slices).

You are the independent adversarial reviewer for **Slice 0D**, commit `1588c4b6dc01041611384c85189b8f3a2d3e04dc` on branch `feat/earth-moon-0d` (based on `master@9f409ac20`). Work tree: `/Users/sto/workspace/datomworld-earth-moon-0d` (you are read-only; inspect the diff with `git show 1588c4b6` / `git diff 9f409ac20..1588c4b6` run in that directory).

Governing documents (read before judging):
- `/Users/sto/workspace/datomworld/collab/dao-star/1798829103000-architect-slice-0d-portal-strategy-ruling.gemini-4-neon-high.findings.md` — BINDING ruling: Option A (per-portal isolated offscreen color+depth with own clears → single root composite in painter order), refusal rules A1–A7 (lowering-time, exact `{:status :refused :reason <kw> :diagnostics [...]}`, zero commands) + B1–B3 (submission-time via existing machinery), namespace placement (scene-world 3 public defns / portal 3 public defns / scene.cljc minimal :depth-compare edit), 4-tier Gate-4 test mapping, offscreen format decision (linear-sampled + `{:target :linear}`), risk mitigations.
- `/Users/sto/workspace/datomworld/collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md` — §5 Slice 0D row, §7 Gate 4 row (the 5 exit criteria).
- `/Users/sto/workspace/datomworld/collab/dao-star/1798836125000-engineer-earth-moon-slice-0d-wgpu-r2.gemini-4-neon-high.findings.md` — implementer's claims (claims to verify, not authority).

Files under review (all in the worktree): `src/cljc/yang/postgraphics/wgpu/{scene,scene_world,portal}.cljc`, `test/yang/postgraphics/wgpu/{scene_world_test,portal_test}.cljc`, `test/dao/postgraphics/{gate4_fixture,gate4_portal_shaders_test}.cljc`, `test/fixtures/postgraphics/gate4/**`.

## Verification already run by the orchestrator (do NOT re-run heavy suites; focus your effort on reading code)

- Gate-4 combined JVM triple (`scene-world-test`, `portal-test`, `gate4-portal-shaders-test`): 37 tests, 558 assertions, 0 failures, 0 errors (orchestrator re-run, matches implementer).
- `dao.nao.wgpu.dependency-test` 1/99; `yang.postgraphics.dependency-test` 3/160; Gate 16 `bb -f src/dev/check_no_cart_dep.clj` exit 0; `clj-kondo` 0 errors 0 warnings.
- Tier-4 LIVE: `POSTGRAPHICS_GATE4_LIVE=1` → Apple Metal-3 real-Chrome readback, 75 assertions, 0 failures (orchestrator re-run).
- Remote tri-host subsystem gate (`bb test:sub yang.postgraphics dao.postgraphics dao.stream`, jupiter) IN FLIGHT at dispatch time.
- Commit scope verified: exactly 14 files; zero edits to `src/cljc/dao/nao/wgpu/**`, `shaders/mesh.cljc`, `interaction/a11y/software/shade`, `yang.html`, `dao.html.router`, `datomworld.demo.*`, p1 fixtures.

## Review focus (adversarial — hunt for defects, do not rubber-stamp)

1. **Ruling compliance**: Option A shape (per-portal offscreen steps + own clears; single root composite; painter order; `fs_image` premultiplied-over), all refusal rules A1–A7 present with the EXACT ruled `:reason` keywords and zero-command emission, A5 inline-portal children reconciliation (gui.cljc:3477 vs draw2d.cljc:4729), B1–B3 proven through existing machinery, offscreen format per the double-gamma mitigation, extents from snapped physical rects.
2. **Correctness of the lowering**: camera/lighting/environment math (pose→mat4, Blinn-Phong packing incl. `:specular`/`:shininess`), texture upload/bind path, revision chaining across steps, HUD run lowering, quad snapping/`physical-target-extent` rounding.
3. **Portability**: unconditional `deftest` in .cljc; every JVM-only construct (`System`, `ProcessBuilder`, `io/File`, JSON parsing) behind reader conditionals INSIDE deftest bodies; no `#?(:clj (deftest ...))` shapes; CLJD-safe file reads and `dart:convert` usage.
4. **Test authenticity**: do Tier-2 CPU-oracle assertions prove what they claim (exact sentinel equality, premultiplied-over exactness, coplanar equal-z semantics both directions)? Are Tier-4 frozen goldens genuine (compare `goldens.edn` vs the live readback path in browser.mjs; look for hand-written goldens that could mask a broken pipeline — the live test is the authenticity check: does it ACTUALLY execute Chrome/WebGPU and compare against the same goldens)? Table-driven A1–A7 coverage completeness vs the ruled table.
5. **Malleability**: public `defn` surfaces exactly as ruled (3+3+0); `defn-` hygiene; namespace coupling per the ruling's require lists.
6. **Boundary**: confirm yourself (don't trust the stat above) that no forbidden file is touched and no new cross-boundary require slipped in (e.g. `portal.cljc` must not require `yang.html`/cart; `scene_world.cljc` must not require `draw2d`).
7. **Regressions**: `scene.cljc` edits must be behavior-preserving for existing callers (default `:less`; old sinks without `:depth-compare`).

## Deliverable (complete in your final response — you are read-only; no file writes)

Verdict: `APPROVE` | `APPROVE-WITH-FINDINGS` | `REJECT`.
Findings table: severity (BLOCKER/MAJOR/MINOR), file:line, what's wrong, evidence, suggested fix.
Also state: ruling-compliance checklist (each ruled item: met/violated), portability checklist, and any checks you could NOT perform. Do not re-run test suites (the orchestrator owns those); static analysis + reading only.
