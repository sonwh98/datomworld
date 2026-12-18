Completed-GMT: 2026-12-18 11:28:15 GMT
Completed-Local: 2026-12-18 18:28:15 +07 (Indochina Time)
Coding-Agent: codex (gpt-6.2-sol)
Session-ID: 01a2874c-1309-7d11-baee-158dd55e8077
# Wave D1 atomic stream cutover

The pre-deletion gate passed on all four runtimes. The legacy wire implementation and batch entry path were then removed in the same feature-branch unit. Commit `b6647de6fdeab045721876c411d0e03384552824` was pushed to `origin/feat/postgraphics-v11-p2-wave-d1`.

The completion gate follows Architect ruling `1797573438000` Rulings 1–4 and the owner's deletion authorization. The Unit-1 plane oracle uses the actual bytes and pitches emitted by the composer and an independent P3 decoder. Four NV12 and three P010 SDR frames each had **0/255 maximum channel error**. The raster and material suites exercise the CPU references used by the later workload comparison. Full scene pixels belong to Unit 2.

## Focused verification

| Lane | Before deletion | Final tree |
|---|---|---|
| JVM | 272 tests, 2,497 assertions, zero failures/errors. | 246 tests, 2,211 assertions, zero failures/errors. |
| Node | 211 tests, 1,450 assertions, zero failures/errors. | 211 tests, 1,450 assertions, zero failures/errors. |
| Dart | 211 tests, zero failures. | 211 tests, zero failures. |
| Pinned Jolt | 224 tests, 1,493 assertions, zero failures/errors/load failures. | 224 tests, 1,493 assertions, zero failures/errors/load failures. |
| Cargo | Headless legacy probe compiled with `--locked --offline --features legacy-headless-readback --test headless_readback --no-run`. | Same Rust sources as the compile check. |
| Static | clj-kondo and `git diff --check`; JVM device and Yang transitive dependency audits. | clj-kondo, staged whitespace check, both dependency audits and forbidden-identity grep passed. |

Pinned Jolt uses `45fe5194b76c25bb94175b9eb3bff122916c82a8`. Its eight-suite precedent includes the unchanged CBOR conformance corpus. The focused runs include the CPU raster, material, math, packing, text and UI references. The orchestrator owns suite-scale remote verification.

All three checklists below are closed for Unit 1 on the recorded focused lanes.

## §5.1 invariant-to-test matrix

| Invariant | Focused evidence |
|---|---|
| 1. Single writer, one queue | `writer-only-ingress-orders-competing-producers-and-retries` uses the writer/closable handle with interleaved display, compute and present producers, committed request assignment, dedup, stale floor and idempotent close. |
| 2. All-or-nothing admission | `metadata-pitch-attachment-and-stale-version-mutation-matrix` and `storage-writes-check-versions-usage-access-and-failure` assert unchanged state and no effects under bounds, metadata, usage and revision mutations. `drain-failure-refuses-waiter-without-certifying-reader` injects host failure. |
| 3. One ledger per device | `combined-surface-occupancy-and-pipeline-sublimit`, `surfaces-share-device-budget`, and `standalone-ledger-estimates` check overlapping limits and estimates. |
| 4. Pin-through-completion | `budget-suspended-pass-pins-transitive-closure`, `replacement-pins-the-old-generation`, `pending-and-unknown-planar-consumers-survive-epoch-loss`, and `planar-lease-remains-until-both-members-retire` cover reserved, suspended, unknown and submitted owners. |
| 5. Child-before-parent | `child-destruction-precedes-parent-debit`, `failed-child-or-backing-cleanup-remains-quarantined`, and the planar shared-bind-group trace check ordered and exactly-once destruction and unreclaimed failed charges. |
| 6. Deterministic eviction | `mixed-eviction-tie-break-and-exact-restore` checks a tied named resource and derived pipeline, correlated eviction, needs-upload refusals, and generation/revision/digest verification before restoration. |
| 7. Revision discipline | `storage-writes-check-versions-usage-access-and-failure`, `metadata-pitch-attachment-and-stale-version-mutation-matrix`, `epoch-cursor-and-alias`, and `planar-bindings-and-authored-mip-order` verify ordered writes, stale generations and unreadability after indeterminate non-atlas writes. |
| 8. External leases | `pending-thirty-second-import-rejection-and-fresh-credit-reuse`, `external-lease-returns-once-after-fence-and-destroy`, and both planar schedules verify capacity, lifetime, fence proof and old-epoch return. |
| 9. Acceptance evidence | `mock-transport-error-reconciles-or-isolates`, `early-prefix-and-unknown-acceptance`, `settled-acceptance-cannot-be-replaced-by-contradictory-evidence`, and `gap-fences-the-epoch-and-stale-evidence`. |
| 10. Transients and atlas | `failed-staging-and-rollover-retain-charges-until-cleanup`, `transient-staging-deduplicates-throttles-and-reaps`, `atlas-predispatch-refusal-cancels-descendants-before-competing-successors`, and `atlas-successors-wait-in-order-and-partial-write-isolates`. Rollover of the immutable backing cache does not reuse pending storage. |
| 11. Readback staging | `readback-unmap-and-delivery-failures-hold-staging`, `early-readback-is-delivered-once-after-certified-prefix`, `timeout-cancels-delivery-without-dropping-staging`, and `correlates-readback-and-execution-failure`. |
| 12. Determinism | `render-presentation-eviction-trace-golden` freezes the canonical bytes of normalized dispositions, render/presentation events, eviction and final accounting. `command-variant-goldens-and-provider-token` and `canonical-command-bytes` pin encoding across runtimes. |

## Slice B custody parity

| Legacy test | Replacement |
|---|---|
| `golden-mock-replay` | `render-presentation-eviction-trace-golden` and `correlates-readback-and-execution-failure`. |
| `resource-lifecycle-and-no-side-effects` | `zero-effect-refusals-and-duplicate-disposition`, `metadata-pitch-attachment-and-stale-version-mutation-matrix`, and `replacement-pins-the-old-generation`. |
| `presentation-retirement-and-epoch-fences` | `presentation-credit-fences-outdated-generation`, `resolved-surface`, and `gap-fences-the-epoch-and-stale-evidence`. |
| `early-prefix-and-deduplicated-acceptance` | `early-prefix-and-unknown-acceptance` and `settled-acceptance-cannot-be-replaced-by-contradictory-evidence`. |
| `readback-and-external-fences` | `timeout-cancels-delivery-without-dropping-staging`, `readback-unmap-and-delivery-failures-hold-staging`, and `planar-lease-remains-until-both-members-retire`. |
| `atlas-close-before-publish` | `atlas-successors-wait-in-order-and-partial-write-isolates` and `atlas-predispatch-refusal-cancels-descendants-before-competing-successors`. |
| `transient-arena-credits` | `transient-staging-deduplicates-throttles-and-reaps` and `failed-staging-and-rollover-retain-charges-until-cleanup`. |
| `reclamation-child-order-and-failure` | `child-destruction-precedes-parent-debit` and `failed-child-or-backing-cleanup-remains-quarantined`. |
| `sixteen-image-pan-stays-resident` | `thousand-frame-pan-reuses-image-vertex-and-pipeline-backing`. |
| `shared-two-surface-device-and-pipeline-budget` | `combined-surface-occupancy-and-pipeline-sublimit` and `presentation-credit-fences-outdated-generation`. |
| `standalone-compute-and-ledger-estimates` | `compute-without-visual-compiler`, `standalone-ledger-estimates`, and both dependency audits. |
| `persistent-revision-and-unknown-acceptance` | `storage-writes-check-versions-usage-access-and-failure`, `early-prefix-and-unknown-acceptance`, and `mock-transport-error-reconciles-or-isolates`. |
| `parent-destroy-is-charged-until-confirmed` | `failed-child-or-backing-cleanup-remains-quarantined` and `deterministic-eviction-waits-for-confirmation`. |
| `drain-only-reclamation` | `budget-admission-resumes-after-certified-retirement`, `budget-suspended-pass-pins-transitive-closure`, and `drain-failure-refuses-waiter-without-certifying-reader`. |
| `lease-identity-and-exactly-once-release` | `external-lease-returns-once-after-fence-and-destroy` and `pending-and-unknown-planar-consumers-survive-epoch-loss`. |
| `distinct-imports-hold-all-32-lease-credits` | `pending-thirty-second-import-rejection-and-fresh-credit-reuse` and `lease-count-ceiling-includes-all-resident-imports`. |
| `ordered-requirements-validate-each-field-before-issue` | `metadata-pitch-attachment-and-stale-version-mutation-matrix`, `storage-writes-check-versions-usage-access-and-failure`, and `binding-bijection`. |
| `plan-requirements-check-indirect-references-and-fresh-objects` | `transitive-plan`, `budget-suspended-pass-pins-transitive-closure`, `ordered-copy-steps`, and `planar-bindings-and-authored-mip-order`. |
| `import-requirement-matches-the-lease-not-the-provider` | `lease-is-not-provider` and `command-variant-goldens-and-provider-token`. |

## Schema and Slice C parity

| Legacy test or suite | Replacement or disposition |
|---|---|
| `golden-packets` | Retire NWGP A–F and pin five command kinds via `command-variant-goldens-and-provider-token` and `canonical-command-bytes`. |
| `packet-e-canonical-blake3` | Render command fingerprint in `command-variant-goldens-and-provider-token`; trace fingerprint in `render-presentation-eviction-trace-golden`. |
| `documented-rejections` | Retire positional-wire-only defects. `closed-envelope`, `ordered-copy-steps`, the metadata mutation matrix and the storage mutation matrix replace semantic refusals. |
| `unsigned-pairs` | Eight-assertion port in `dao.nao.wgpu.word-test`. |
| `manifest-shapes` | Layer-1 `yang.frontend/valid-target-manifest?` in `pinned-catalog`, and `dao.postgraphics.profile-test` for semantic profiles. |
| `canonical-descriptor-identity` | `signatures-include-static-state-and-exclude-dynamic-stencil-reference`, `resident-descriptor-reuse`, and `compute-without-visual-compiler`. |
| `canonical-import-preserves-local-tokens` | Import fingerprint, reordered map equivalence and changed-token inequality in `command-variant-goldens-and-provider-token`. |
| Slice C generic, catalog, composer, WGPU material, dependency audit | Require command maps and moved target predicate. Preserve cadence, frozen attempts, slot ordering, credits, CPU material and generic compute. The dependency test names all five surviving device namespaces. |

## Deletion manifest and attestations

| Removed | Coverage established before deletion |
|---|---|
| `src/cljc/dao/nao/wgpu/schema.cljc` and `test/dao/nao/wgpu/schema_test.cljc` | Seven schema dispositions above, command encoding/validation, word arithmetic, Layer-1 manifests and dependency audit. |
| `src/cljc/dao/nao/wgpu/custodian.cljc` and `test/dao/nao/wgpu/custodian_test.cljc` | All 19 custody behaviors mapped above to boundary/mock tests. |
| Old batch branch of `src/cljc/dao/nao/wgpu/mock.cljc` | Command-only mock execute/replay, writer ingress, injected facts and faults, canonical trace and final-accounting golden. |

- No references to the deleted implementation remain in device runtime or migrated callers. No `:dao.stream.wgpu/*` or `deprecated-until` was found in the audited implementation, tests, or ratified device design.
- Requests, sequences, revisions, byte accounting and wide offsets use checked u64 `[lo hi]` pairs. Epochs and generations use u32 checks.
- The legacy Rust layout-2 probe is a feature-gated regression until P3; its ±1/255 pixel idiom remains available. No headless, remote or stream implementation file was present in the legacy Layer-3 family.
- `dao.nao` retains its existing registry shard and layer. Only the comment changes.
