Created-GMT: 2027-01-01 21:33:15 GMT
Created-Local: 2027-01-02 04:33:15 +07 (Asia/Ho_Chi_Minh)
Coding-Agent: codex
Session-ID: 01a2d309-b153-7211-8e04-af9e3b781a59 (resume of the r1 REJECT review thread)
# Task: Slice 0D review round 2 — confirm the fix round
Role: Reviewer
Implementers:
- Model: gpt-6.3-astra | Assigned: 2027-01-02 04:33:15 +07 | Status: active | Rationale: same reviewer thread per the reconciliation protocol (resume the exact thread to confirm fixes; reviewer family independence unchanged).

Your r1 review (this thread) returned REJECT on commit `1588c4b6` with 3 BLOCKER / 8 MAJOR / 2 MINOR. The fix round landed as commit **`f7fc5fe4ca8596d0eac82fcc5b7a53e7d61e9c70`** (diff: `git diff 1588c4b6..f7fc5fe4` in `/Users/sto/workspace/datomworld-earth-moon-0d`), followed by the orchestrator's own CLJD fix `dca37e637` (already reviewed-by-you in effect — it matches your BLOCKER-2). Work tree unchanged: `/Users/sto/workspace/datomworld-earth-moon-0d`.

Architect dispositions governing the fix (binding): `/Users/sto/workspace/datomworld/collab/dao-star/1798844000000-architect-slice-0d-review-dispositions-r2.gemini-4-neon-high.findings.md` — Q1 fonts = bounded `:font/default` realization (a); Q2 = `:scene/instances` scope correction to Slice 1, fail-closed refusal retained, A7 shadowed-ref fix mandatory (b); Q3 = private `preflight-display-batch!` in `composer_flow.cljc` `submit-display!` (b-strict). Implementer's disposition table: `/Users/sto/workspace/datomworld-earth-moon-0d/collab/dao-star/1798838011000-engineer-earth-moon-slice-0d-wgpu-r3-fixround.gemini-4-neon-high.findings.md`.

## Verification run by the orchestrator on `f7fc5fe4` (do NOT re-run suites; read code only)

- Gate-4 triple: 46 tests / 776 assertions / 0 failures, 0 errors (JVM).
- Regression 8-ns set (composer-flow, composer, p4-soak, wgpu-ui-stream, scene-lowering, raster, gui-composition, p1-shaders): 171 tests / 3856 assertions / 0 failures.
- Dependency closures: dao.nao.wgpu (99 assertions earlier at r1-tree; 3/160 yang.postgraphics at r3) green; Gate 16 `check_no_cart_dep` exit 0; clj-kondo 0 errors / 0 warnings on all touched files.
- LIVE WebGPU (orchestrator's own run, this MacBook): Apple Metal-3 real Chrome, 95 assertions, 0 failures — exact ±0 sentinel probes, new `:e-zero-light` and `:f-contrast-nonuniform` frames included.
- CLJD compile of the 4 Slice-0D namespaces: success. CLJS/Node: 46/776/0 (implementer run).
- Remote tri-host subsystem gate (`bb test:sub yang.postgraphics dao.postgraphics dao.stream`) IN FLIGHT on jupiter at dispatch time; r1 evidence: JVM lane 99 ns / 1,569 tests green at `1588c4b6`.

## Your task

For EACH of your 15 r1 findings (3 BLOCKER, 8 MAJOR, 2 MINOR): state RESOLVED (with the evidence you inspected) or NOT-RESOLVED (what remains, file:line). Then check the fix delta for NEW defects introduced by the fix itself (especially: the `preflight-display-batch!` pure fold — soundness of the virtual revision/format/extent checks, no `:pending` backpressure regression, no mutation of `device`; the `:font/default` admission — fail-closed guards intact; the `w=0` light direction + ancestor-transform composition — mathematical correctness; the CPU oracle sRGB pre-decode + post-interpolation normalization — consistency with the WGSL; the A4 clipped-allocator NDC sub-frustum crop — exactness; regenerated goldens — plausibility and consistency with `wire.json`).

## Deliverable (complete in your final response)

Verdict: `CONFIRMED-APPROVE` (all findings resolved, no new blockers) | `STILL-REJECT` (list what remains). Finding-by-finding disposition table + any new findings (BLOCKER/MAJOR/MINOR). Read-only; no test runs; no file writes.
