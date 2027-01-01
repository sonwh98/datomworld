# Codex R5 Final Sign-Off Review: Earth/Moon → Unified `dao.star` v3 Implementation Specification

You are resuming review session `01a2cba7-fa91-7881-8297-4fc50c99a97d` on `/Users/sto/workspace/datomworld` (`master` @ `53246d56961e875308a6df43a10b98c36094c9cc`).

## Task
Verify that all 12 remaining R4 findings and Section 3 regressions are cleanly closed in:
- `collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`

against live repository contracts (`src/` and `test/`, which remain unmodified).

## Targeted R4 → R5 Verification Checklist
1. **B1**: Literal canonical snapshot in §3.1 uses the exact closed `dao.star.ui` envelope (`src/cljc/dao/star/ui.cljc:9–12,114–144`) with zero unknown root keys; `:authority-age-ms` stays in the outer delivery envelope (§3.5).
2. **B3**: World `:transform` forms use scalar operands (`[:translate tx ty tz]`, `[:scale sx sy sz]`, `world.cljc:1633–1651`); Slice 0C extends `:scene/environment` (`world.cljc:1950`) with `:ambient` (`[0.08 0.1 0.14]`) and `:background` (`[0.015 0.018 0.04 1.0]`).
3. **B5**: Gate 10 specifies asymmetric race outcomes (GPU-win / HTTP-lose → HTTP 409 + SSE reprojection; HTTP-win / GPU-lose → stream-peer resynchronization, never HTTP 409).
4. **M1**: Restored `1.134375` multiplier (`earth_moon_scene.cljc:7–9`), migration epoch-age reconstruction, and delayed-attach / reconnect / stale-epoch / paused-scrub tests.
5. **M3**: Bounded post-cutoff retention (no silent delta drops), deterministic rollback on failed publication/export, and exactly-once `release`/`cancel` settlement.
6. **M5**: Complete `4×256` (4,096-byte) procedural ring spec (`v = y / 255.0`, legacy `ring-darkness`, integer truncation, exact 4-runtime byte equality).
7. **M6**: Kernel matrix corrected to `[:register :stack :semantic]` (`earth_moon_vm_test.cljc:60–64`); 42-row ledger retained.
8. **M7 / M8 / m3**: `:dao.star` subsystem registration scheduled in Slice 0B1; exact Jolt test-runner command (`bb jolt:run -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj <ns...>`); full 6-platform × 5-Flutter verification matrix (§9); single portable rounding algorithm (round-half-away-from-zero via portable `floor`/`ceil`); explicit startup, RSS, and mobile bundle-size pass thresholds (§8.2).
9. **m1**: Reader conditional precedence fixed to `#?(:cljd false :jolt false :clj (ratio? x) :default false)`.
10. **m4**: Added `earth_moon_scheme_assets.jolt`, `window_resize_test.clj`, `windowed_skip_test.clj`, and `tools/earth-moon-linux/x11_fixture.jolt`; Gate 17B `rg` scan covers `src test demo tools` and all retired namespaces.
11. **§3 Regressions**: Restored Slice 0A, Slice 0E (publication fencing, yielded-request guard, `admit-successor!` canonical `:input` fix at `driver.cljc:754`, cancellation/expiry/revalidation, observable snapshot rejection diagnostics, post-hand-back barrier), and all 17 mandatory gates (§7).

## Output Format
Provide a concise verification table (`OPEN`/`CLOSED`) and output:
- `CONFIRM: READY_FOR_IMPLEMENTATION` (if zero blockers/majors remain)
- or `REQUEST_SPEC_REVISIONS` (only if a concrete contract defect remains).
