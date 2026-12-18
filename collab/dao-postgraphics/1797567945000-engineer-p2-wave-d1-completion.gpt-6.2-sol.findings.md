Completed-GMT: 2026-12-18 05:49:22 GMT
Completed-Local: 2026-12-18 12:49:22 +07 (Indochina Time)
Coding-Agent: codex (gpt-6.2-sol)
Session-ID: 01a2874c-1309-7d11-baee-158dd55e8077
# Wave D1 completion round

**Round 2 remains incomplete.** The deletion gate in ratified §8.2 remains open. The worktree at `2eea763c` on `feat/postgraphics-v11-p2-wave-d1` has the round-1 migration plus the round-2 work below. No deletion, commit, push, or merge occurred.

Round 2 adds one provider charge and one eventual return across admitted planes, carries unresolved consumers through old-epoch teardown and provider fences, and schedules a shared child destruction once across all its backing parents. It also adds suspension, rejection, and pipeline identity negatives and covers all five command kinds with byte fingerprints. The mock reports a known pre-dispatch validation failure as correlated `:dao.nao.wgpu/refused` with `:dao.nao.wgpu/validation-failed` in its detail, preserving the closed fact family in §3.1.

## CPU-oracle evidence and gate disposition

The loader-free validator in the separate `datomworld-pg-v11-p3-fixtures` worktree passed **2,935 checks, zero failures**. The data are present there but absent from the D1 tree and the fixture branch tip. The observed glTF and video manifest fingerprints are `543da8545c78ef4a9c4f323f33a390a0a7b02b4748c38b1163061e6cc55a71ba` and `ae2e88466b87d002e90a481a9d1862021dea68f0357a17644c040eabeb669dd4`.

`clojure -M tools/wgpu_p3_plane_oracle.clj /Users/sto/workspace/datomworld-pg-v11-p3-fixtures` ran the P3 independent CPU decoder on the plane bytes and pitches carried by admitted composer commands. Four NV12 and three P010 SDR samples all had **maximum channel error 0/255** against the encoded reference. The probe exercises plane data and color conversion. It does not synthesize GPU output by feeding a reference image back into the mock.

**Deferred with reason.** The custody mock supplies zero-filled or caller-injected readback bytes and has no draw executor. The glTF fixture has pose, joint and skin goldens, but no rendered SDR frame to compare against Workload B. Workload A nested stencil and outlined text, Workload B skinned-PBR composition, and Workload C composition with 3D and overlapping UI still lack an independent final-pixel comparison from the retargeted sequence. The fixture validator and C plane probe do not close that proof. The browser leg is outside Unit 1. See `docs/design/dao.nao.wgpu.md` §8.2 and §9.5.

## Focused verification

| Lane | Observed |
|---|---|
| JVM | 172 tests, 1,464 assertions, zero failures/errors. The final material/composer-only rerun passed 17 tests, 105 assertions. |
| Node | 132 tests, 790 assertions, zero failures/errors. The final material/composer-only rerun passed 17 tests, 105 assertions. |
| Dart | 132 tests, zero failures after fixing a nested material test assertion that compiled to a Dart `void` value used as an assertion message. The final material/composer-only rerun passed 17 tests. |
| Pinned Jolt | 98 tests, 703 assertions, zero load failures/failures/errors at `45fe5194b76c25bb94175b9eb3bff122916c82a8`. Eight-suite precedent plus word arithmetic. The final material/composer-only rerun passed 17 tests, 105 assertions. |
| Cargo | The opt-in headless probe compiled with `--locked --offline --features legacy-headless-readback --test headless_readback --no-run`. The legacy ±1/255 check stays available. |
| Static | clj-kondo and `git diff --check` passed. Both transitive namespace audits passed on JVM. |

Suite-scale runs belong to the orchestrator chain and were not launched here.

## Slice B custody checklist

| Legacy test | Status and migrated evidence |
|---|---|
| `golden-mock-replay` | Deferred. `command-variant-goldens-and-provider-token`, `correlates-readback-and-execution-failure` and two-surface evidence are green within the recorded lanes. The combined render/presentation/eviction trace byte golden is absent. |
| `resource-lifecycle-and-no-side-effects` | Deferred. Zero-effect and replacement coverage is in `zero-effect-refusals-and-duplicate-disposition`, `replacement-pins-the-old-generation`, and `child-destruction-precedes-parent-debit`. A post-release stale-version matrix remains. |
| `presentation-retirement-and-epoch-fences` | Closed by `presentation-credit-fences-outdated-generation`, `resolved-surface`, `early-prefix-and-unknown-acceptance`, and `gap-fences-the-epoch-and-stale-evidence`. |
| `early-prefix-and-deduplicated-acceptance` | Closed by `early-prefix-and-unknown-acceptance` and `settled-acceptance-cannot-be-replaced-by-contradictory-evidence`. |
| `readback-and-external-fences` | Closed by `timeout-cancels-delivery-without-dropping-staging`, `external-lease-returns-once-after-fence-and-destroy` and `planar-lease-remains-until-both-members-retire`. |
| `atlas-close-before-publish` | Deferred. `atlas-successors-wait-in-order-and-partial-write-isolates` covers ordinary FIFO retirement and partial write. Predispatch rejection followed by competing successors is still unproved. |
| `transient-arena-credits` | Deferred. `transient-staging-deduplicates-throttles-and-reaps` covers sharing, cap, credit recovery, and aged reclaim. Failed staging and rollover still need fault coverage. |
| `reclamation-child-order-and-failure` | Closed by `child-destruction-precedes-parent-debit` and `failed-child-or-backing-cleanup-remains-quarantined`. |
| `sixteen-image-pan-stays-resident` | Closed by `thousand-frame-pan-reuses-image-vertex-and-pipeline-backing`, which checks 16 image/vertex pairs through 1,000 changed frames, with one interning warmup and no new backing allocation. |
| `shared-two-surface-device-and-pipeline-budget` | Closed by `combined-surface-occupancy-and-pipeline-sublimit` and `presentation-credit-fences-outdated-generation`. |
| `standalone-compute-and-ledger-estimates` | Closed by `compute-without-visual-compiler`, `standalone-ledger-estimates` and both dependency audits. |
| `persistent-revision-and-unknown-acceptance` | Deferred. `pending-and-unknown-planar-consumers-survive-epoch-loss` and `early-prefix-and-unknown-acceptance` cover held readers. An indeterminate non-atlas destination under conflicting read attempts remains unproved. |
| `parent-destroy-is-charged-until-confirmed` | Closed by `failed-child-or-backing-cleanup-remains-quarantined`, `deterministic-eviction-waits-for-confirmation`, and `budget-admission-resumes-after-certified-retirement`. |
| `drain-only-reclamation` | Deferred. `budget-suspended-pass-pins-transitive-closure` proves suspension until a certified prefix, with a pinned module, pipeline and input. A host drain failure schedule remains unproved. |
| `lease-identity-and-exactly-once-release` | Closed by `external-lease-returns-once-after-fence-and-destroy`, `pending-and-unknown-planar-consumers-survive-epoch-loss`, and `planar-lease-remains-until-both-members-retire`. |
| `distinct-imports-hold-all-32-lease-credits` | Deferred. `lease-count-ceiling-includes-all-resident-imports` reaches the 32-credit ceiling. Simultaneous last-pending, rejection, and fresh-token credit reuse in one schedule remains unproved. |
| `ordered-requirements-validate-each-field-before-issue` | Deferred. Command/epoch, binding bijection, target signature, and mip-overlap negatives are covered. The full pitch/storage/attachment mutation matrix is incomplete. |
| `plan-requirements-check-indirect-references-and-fresh-objects` | Deferred. `transitive-plan`, `budget-suspended-pass-pins-transitive-closure`, and `planar-bindings-and-authored-mip-order` cover representative closure reads. Full bad view/copy/attachment transitive mutations remain. |
| `import-requirement-matches-the-lease-not-the-provider` | Closed by `lease-is-not-provider`, `command-variant-goldens-and-provider-token`, and both planar lease schedules. |

## Schema and caller checklist

| Legacy test or suite | Status and migrated evidence |
|---|---|
| `golden-packets` | Replacement fixtures ready. `canonical-command-bytes` and `command-variant-goldens-and-provider-token` cover all five command kinds, including buffer-pair offsets and u64 carry. NWGP A–F are retained until deletion. |
| `packet-e-canonical-blake3` | Replacement ready. The render pass golden hashes inline uploads, target/surface generation, stencil reference and the updated read revision. |
| `documented-rejections` | Deferred. `closed-envelope` and `ordered-copy-steps` cover malformed commands and indirect rejection. See the remaining boundary mutation matrix above. |
| `unsigned-pairs` | Closed by the exact eight-assertion port in `dao.nao.wgpu.word-test`. |
| `manifest-shapes` | Closed by Layer-1 `yang.frontend/valid-target-manifest?` with catalog tests, and existing `dao.postgraphics.profile-test`. |
| `canonical-descriptor-identity` | Closed for tested cache axes by `signatures-include-static-state-and-exclude-dynamic-stencil-reference`, `resident-descriptor-reuse`, and `compute-without-visual-compiler`. |
| `canonical-import-preserves-local-tokens` | Closed by the import byte fingerprint, map-order equivalence, and changed-token byte inequality in `command-variant-goldens-and-provider-token`. |
| Slice C generic, catalog, composer, and material | Migrated to commands. Ordered mip and planar binding tests exercise compiler-to-boundary admission. Full workload CPU pixels are separately deferred above. |
| Slice C dependency audit | Re-pointed to command, boundary, mock, ledger, and word. Retains transitive upward-import auditing. |

## §5.1 invariant-to-test matrix

| Invariant | Status and evidence |
|---|---|
| 1. Single writer, one queue | Deferred. Request-floor and prefix schedules are tested by `stale-dedup-floor-never-reexecutes` and `early-prefix-and-unknown-acceptance`. The host-composed writer-only stream handle and competing-producer conformance remain to verify. |
| 2. All-or-nothing admission | Deferred. Zero-effect and suspended recovery are tested by `zero-effect-refusals-and-duplicate-disposition` and `budget-suspended-pass-pins-transitive-closure`. Complete metadata-bound enforcement and the full mutation matrix remain. |
| 3. One ledger | Closed for the two-surface/pipeline and planar schedules by `combined-surface-occupancy-and-pipeline-sublimit`, `standalone-ledger-estimates`, and `planar-lease-remains-until-both-members-retire`. |
| 4. Pin-through-completion | Closed for pending, acceptance-unknown and suspended schedules by the two planar lease tests, `budget-suspended-pass-pins-transitive-closure`, and `replacement-pins-the-old-generation`. |
| 5. Child-before-parent | Closed for tested cleanup by `failed-child-or-backing-cleanup-remains-quarantined`, `child-destruction-precedes-parent-debit`, and the shared-bind-group planar test. |
| 6. Deterministic eviction | Deferred. `deterministic-eviction-waits-for-confirmation` and the suspended-pass test exercise victim choice and pinned exclusions. Mixed derived/named tie-break and exact restoration still lack combined evidence. |
| 7. Revision discipline | Deferred. Ordered copies, ordered mip transitions, and atlas FIFO are covered. Partial non-atlas destination failure and the full storage mutation matrix remain. |
| 8. External leases | Closed for tested normal and unknown consumers by the two planar lease tests, `external-lease-returns-once-after-fence-and-destroy`, and `lease-count-ceiling-includes-all-resident-imports`. |
| 9. Acceptance evidence | Deferred. Duplicate and contradictory accepts, early prefix, gap isolation and late provider fence are covered. Independent transport-error reconciliation remains unproved. |
| 10. Transients and atlas | Deferred for staging failure, rollover and atlas predispatch cancellation. Ordinary reuse, throttle, age, FIFO and partial-write loss are tested. |
| 11. Readback staging | Deferred for independent unmap and delivery-ownership failures. `early-readback-is-delivered-once-after-certified-prefix`, `timeout-cancels-delivery-without-dropping-staging` and `correlates-readback-and-execution-failure` cover prefix, timeout and correlation. |
| 12. Determinism | Deferred for the complete trace/fact/accounting workload differential. The command byte goldens and repeated mock replay run on the focused portable lanes. |

## Deletion manifest

No paths were removed. The preserved paths are `src/cljc/dao/nao/wgpu/schema.cljc`, `src/cljc/dao/nao/wgpu/custodian.cljc`, `test/dao/nao/wgpu/schema_test.cljc`, `test/dao/nao/wgpu/custodian_test.cljc`, and the batch entry path in `src/cljc/dao/nao/wgpu/mock.cljc`. Their replacement coverage and open proofs are listed above. No headless, remote, or stream namespace file existed under the device source root at dispatch.

## Attestations

- The focused source, test, tool, and ratified contract grep for `:dao.stream.wgpu/` and `deprecated-until` returned no matches.
- Command request, revision and wide offset predicates still enforce `word/pair?`. Boundary dispatch and prefix evidence also require pairs. Epochs and generations use u32 checks.
- The legacy wire files are intentionally still present. The source audit does not claim their deletion.
- Branch tip remained `2eea763c0f03fd581e62579dc91aaac1212daca9`. No Git remote mutation took place.
