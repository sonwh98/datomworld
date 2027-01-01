# Codex R4 Sign-Off Review: Earth/Moon → Unified `dao.star` v3 Implementation Specification

You are resuming review session `01a2cba7-fa91-7881-8297-4fc50c99a97d` on `/Users/sto/workspace/datomworld` (`master` @ `53246d56961e875308a6df43a10b98c36094c9cc`).

## Task
Audit the revised R4 implementation specification at:
- `collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`

against all 20 findings from your R3 review (`collab/dao-star/1798712450000-reviewer-earth-moon-dao-star-plan-r3.gpt-6.3-astra.findings.md`) and live repository contracts (`src/` and `test/`, which remain unmodified).

## Verification Checklist
Confirm that every R3 item is cleanly closed with no remaining contract mismatches:
1. **Blockers (B1–B6)**:
   - **B1**: `:dao.gui/actions` is a map keyed by `:action/id`; `dao.star.ui/snapshot` admission checks `:status :ok`; literal executable canonical snapshot fixture in Gate 1.
   - **B2**: `:gui/stack` root; `:gui/viewport-3d` and `:gui/row` HUD are siblings; DOM slot selector uses `yang.html.wire/encode-dom-key` / `[data-dao-slot]`; cross-compiler attributes verified for both `yang.gui` and `yang.html`; Gate 2 dual-compiler fixture.
   - **B3**: `dao/postgraphics/world.cljc` preserves qualified-keyword `:base-color` texture refs while adding numeric `:base-color-factor`, `:specular`, `:shininess`, `:model :material/blinn-phong`; `:light/directional` uses `:pose` + `:illuminance`; canonical `:transform` forms; external World `:datomworld.earth-moon/scene` declares `:scene/camera` (`:camera/main`) + immutable geometry prototype closure.
   - **B4**: Slice 0B split into **Slice 0B1** (existing stack + minimal test-local VM + Gate 1/2 fixtures + `check_no_cart_dep.clj`) and **Slice 0B2** (production 4-runtime portability after Slice 0C & Slice 1).
   - **B5**: `dao.star.driver` is sole fact publisher; `dao.html.router/observe-committed-snapshot` observes committed facts without independent `:facts` append; `answer!` + stale-head HTTP `409 Conflict` with framed SSE reprojection for late HTTP race losers.
   - **B6**: Gate 17 split into **Gate 17A** (pre-deletion authorization) and **Gate 17B** (post-deletion `rg` check exiting `1`, excluding permanent `:earth-moon/{earth,moon,ring}` asset IDs).
2. **Majors (M1–M8), Minors (m1–m4), Nits (N1–N2)**:
   - Portable `:authority-age-ms` + `:clock-epoch` sync (M1), full legacy keyboard & persistent `:drag-action` parity (M2), 7-state fenced gesture checkpoint machine (M3), Slice 0D `:less-equal` + isolated offscreen portal clear + painter order (M4), exact asset paths/dimensions/ring RGB + `(device-gen, req-id, rev)` fencing (M5), complete 42-row `M8` ledger with exact replacement ns + `deftest` var (M6), `[EXISTING]`/`[NEW in Slice X]` command inventory (M7), quantized micro-unit trig + separated perf metrics & evidence (M8/N2), public helpers + `ratio?` guard (m1), `session-step!` fresh-state + `answer!` + `begin-export!` compat (m2), 3-lane `dao.star` + Jolt commands (m3), full legacy consumer inventory (m4), fast vs `--slow` profiles (N1).

## Output Format
Write your findings concisely in your final message with:
1. **R3 Closure Verification Table** (`B1–B6`, `M1–M8`, `m1–m4`, `N1–N2` → `CLOSED` / `OPEN` with 1-line note).
2. **Any Remaining Findings** (if any; otherwise state `None`).
3. **Final Verdict**: Output either:
   - `CONFIRM: READY_FOR_IMPLEMENTATION`
   - or `REQUEST_SPEC_REVISIONS` (only if a concrete contract blocker remains).
