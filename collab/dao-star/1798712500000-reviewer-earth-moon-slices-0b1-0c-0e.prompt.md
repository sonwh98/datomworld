# Codex Implementation Review: Earth/Moon → Unified `dao.star` v3 — Slices 0B1, 0C, and 0E

You are reviewing the first three implementation slices (**Slice 0B1**, **Slice 0C**, and **Slice 0E**) against the signed-off R7 specification:
- Spec: `collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`
- Repo: `/Users/sto/workspace/datomworld` (baseline `master` @ `53246d56961e875308a6df43a10b98c36094c9cc`)
- Read-only review: do **not** modify source or test files, and do **not** commit.

## Files Under Review

### Slice 0B1 — Subsystem Registration, Zero-Cart Static Gate & Gates 1–2 Contract Tests
1. `src/dev/subsystems.edn` — registered `{:name "dao.star" :prefixes ["dao.star"] :layer 3}`.
2. `src/dev/check_no_cart_dep.clj` — Babashka static zero-`dao.star.cart*` dependency gate scanning `src/` and `test/` across `:clj`, `:cljs`, `:cljd`, `:jolt` reader-conditional branches and checking transitive closures of protected namespaces.
3. `test/datomworld/demo/earth_moon_contract_test.cljc` — Gate 1 (`canonical-earth-moon-snapshot` closed admission, unknown root keys & target-leak refusals, legacy `:state/depth-test`/`:frame/clear` rejection in `yang.gui/compile`), Gate 2 (dual-compiler `yang.gui/compile-world` + `yang.html/render`, external `:view/portal` `:datomworld.earth-moon/scene`, `dao-slot-<encode-dom-key>` + `data-ignore-morph`, portable `ratio-value?` & round-half-away-from-zero `quantize-micro`), and minimal Yin VM + Mode 2 UCF `rows/lift-task`/`rows/lower-task` round-trip.

### Slice 0C — Layer 1 `dao.postgraphics.world` Appearance & Environment Extensions
4. `src/cljc/dao/postgraphics/world.cljc` — additive Blinn-Phong material properties (`:base-color-factor`, `:specular`, `:shininess`, preserving `:base-color` qualified-keyword texture refs), `:scene/environment` `:ambient` and `:background`, feature declarations (`:material/blinn-phong`, `:scene/ambient`, `:scene/background`), and `node-references` exclusion for numeric material fields.
5. `test/dao/postgraphics/world_test.cljc` — `blinn-phong-material-and-scene-environment-ambient-background-admission` (Gate 3 admission, `node-references` exclusion, Stage 2 negative rejections, Stage 3 sink-coverage refusals, and `:material/pbr` backward compatibility).

### Slice 0E — Generic `dao.star.driver` Mode 2 Custody Hardening
6. `src/cljc/dao/star/driver.cljc` —
   - Publication fencing & additive `begin-export-checked!` (preserving `begin-export!` return compatibility while refusing `:exporting` if `publish!` fails, `:unpublished` facts remain, lease is not held, or VM is not parked).
   - Fresh-state `session-step!` guard + yielded `:running-request` export guard + `consume!` Mode 2 fence.
   - Public `dao.star.driver/answer!` with explicit outcome statuses (`:ok`, `:stale-head`, `:rejected`).
   - Canonical held-`:input` preservation (`vm-input-payload`) across both `await/resume` and UCF `machine` replay branches (`driver.cljc:754` fix), plus post-hand-back fact barrier (`run-machine-replay!`).
   - Pending-input lifecycle & replay revalidation (cancellation via `:terminal` / `cancel-export!`, expiry via `:pending-input-max-age`, exchange lease & lineage lease revalidation, custody-occurrence matching, gap/lapse/past-bound disposal).
   - Observable `dao.star.ui/snapshot` admission rejection diagnostics (`dao.star.driver/diagnostics` + optional `:on-diagnostic` callback).
7. `test/dao/star/driver_mode2_test.cljc` — 7 `.cljc` test suites covering all Slice 0E invariants with zero `dao.star.cart*` dependency.

## Review Checklist
Please inspect the full `git diff` and new files, run verification commands, and check for:
1. **Spec Compliance**: Any gap or deviation from R7 §3.1, §3.4, §4.1, §5, and Gates 1, 2, 3, 9, 11, 16.
2. **Correctness & Edge Cases**:
   - `check_no_cart_dep.clj`: reader-conditional handling (`:cljd` / `:jolt` / `:clj` / `:cljs`), false positives or missed transitive edges, exit code behavior.
   - `world.cljc`: schema validation edge cases (NaN/Inf/Ratio/negative/out-of-range), `node-references` / Merkle hashing / sink coverage, backward compatibility with `:material/pbr`.
   - `driver.cljc`: race/ordering bugs in `session-step!`, `begin-export-checked!`, `mark-remote!`, `cancel-export!`, `admit-successor!`, `run-machine-replay!`, `answer!`, `pending-inputs` lifecycle, and `CLJS`/`CLJD` portability.
3. **Hard Constraints**:
   - Zero `dao.star.cart*` dependency (`bb -f src/dev/check_no_cart_dep.clj`).
   - `dao.nao.wgpu.dependency-test` green.
   - `bb test:sub:list dao.star` lists `dao.star` tests cleanly.

## Suggested Verification Commands
```bash
bb -f src/dev/check_no_cart_dep.clj
bb test:sub:list dao.star
clojure -M:test -n dao.nao.wgpu.dependency-test -n datomworld.demo.earth-moon-contract-test -n dao.postgraphics.world-test -n yang.gui.world-test -n dao.star.driver-mode2-test -n dao.star.driver-test -n dao.star.driver-peer-test -n dao.star.dual-peer-test
```

## Output Format
Report findings grouped by severity (**BLOCKER**, **MAJOR**, **MINOR**) with exact `file:line` references, verification command results, and conclude with either:
- `APPROVE_SLICES_0B1_0C_0E` (0 blockers/majors), or
- `REQUEST_CHANGES` (with concrete fixes needed before proceeding to Slice 0D).
