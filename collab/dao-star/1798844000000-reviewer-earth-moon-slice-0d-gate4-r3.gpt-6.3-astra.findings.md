# Verdict — CONFIRMED-APPROVE

All six round-2 findings are resolved at `d1c775a9f`. Both Dart wire-parity fixes are sound. I found no new blocking or major defects within the architect’s Slice 0D disposition.

I independently inspected `git diff f7fc5fe4..d1c775a9f` and compared the revised preflight with the existing device boundary.

## 1. Finding-by-finding disposition

| Finding | Severity | Disposition | Evidence |
|---|---|---|---|
| N1 — Resource generation tracking | BLOCKER | **RESOLVED** | `composer_flow.cljc:1276–1323,1680–1708,1717–1792,1832–1841` seeds `:last-generation`, checks reference generations, validates replacement ownership, allocates fresh generations and preserves restored generations. `portal_test.cljc:808–827,881–892` covers both the mutated closed-plan generation and an intervening unrelated allocation. |
| N2 — Attachment-view validation | BLOCKER | **RESOLVED** | `composer_flow.cljc:1208–1260,1353–1428,1459–1478,1502–1544` validates texture kind, permitted view formats, mip/layer ranges, dimensions, aspect, usage and sample counts. `portal_test.cljc:776–792,893–920` covers both original counterexamples and missing `:sampled` usage. |
| N3 — Waiting-atlas predecessor chain | MAJOR | **RESOLVED** | `composer_flow.cljc:1688–1706,1807–1830` projects the pending predecessor revision specifically for eligible atlas patches. Ordinary references retain live writer backpressure handling. `portal_test.cljc:968–1030` constructs an actual waiting predecessor, rejects the duplicate revision and verifies the successor queues with `[3 0]`. |
| N4 — A3 ancestor canonicalization | MINOR | **RESOLVED** | `portal.cljc:590–602` canonicalizes admitted transforms on portal-path ancestor groups to `[:translate tx ty]`. `portal_test.cljc:398–439` exercises direct portal transforms, viewport ancestors and shared HUD/portal ancestors, including quaternion, matrix9 and empty compose identities. |
| N5 — Compute step-entry snapshot | MAJOR | **RESOLVED** | `composer_flow.cljc:1312–1350,1481–1485,1631–1640` evaluates operations against an unchanged step-entry state, records intra-step access and commits writes once after the step. `portal_test.cljc:1032–1112` covers valid inter-step chaining and invalid intra-step RAW/WAW cases. |
| N6 — Sampler negative-test isolation | MINOR | **RESOLVED** | `portal_test.cljc:762–770,837–839,858–864` binds the existing Earth texture to the sampler slot and explicitly verifies that it differs from both writable attachments. The previous overlap guard can no longer satisfy this test accidentally. |

**Disposition tally: 6/6 resolved.**

## 2. Preflight soundness sweep

| Check | Result |
|---|---|
| Pure virtual projection without device mutation | **PASS** |
| No host invocation during preflight | **PASS** |
| Generation allocation and replacement ownership | **PASS** |
| Restore generation preservation | **PASS** |
| Read/write generation and revision checks | **PASS** |
| Attachment view compatibility and subresource bounds | **PASS** |
| Render-attachment and sampled-texture usage | **PASS** |
| Resolve and multisample consistency | **PASS** |
| Render and compute step-entry snapshots | **PASS** |
| Waiting-atlas successor projection | **PASS** |
| Ordinary live writer backpressure preservation | **PASS** |
| Authored and closed-plan submission paths | **PASS** |
| Zero-dispatch refusal and immediate arbiter reuse assertions | **PASS** |

The shared refusal helper at `portal_test.cljc:726–753` checks the required refusal envelope, expected cause, nil plan, zero host calls, zero dispatched facts, unchanged accounting and request cursor, unfrozen arbiter, and successful reuse of the same arbiter.

### Residual scope observation

The preflight remains a bounded projection of the submission rules. For example, `composer_flow.cljc:1735–1751` verifies restore metadata and data presence, while `boundary.cljc:451–454` additionally recomputes the restored payload digest. Buffer byte-range and minimum-binding-size checks also remain authoritative at the boundary.

These checks fall outside the architect’s enumerated Gate-4 B1–B3 preflight requirements. I do not count them as unresolved N1 findings or new Slice 0D blockers. The implementation should not be characterized as a complete duplicate of device admission validation.

## 3. Dart wire-parity fixes

### Program deduplication — PASS

`portal.cljc:890–901` now accumulates unique program descriptors into a vector in first-occurrence order.

- The first descriptor for each program ID still wins.
- Duplicate IDs still contribute no additional setup commands.
- Existing small JVM and CLJS array-map ordering is preserved.
- Dart hash-map iteration no longer determines wire order.
- The result remains a vector.

For larger descriptor collections, the new implementation also makes ordering deterministic where the former map iteration had no ordering guarantee. The linear search per insertion is acceptable for this small, bounded program collection.

### Fixture namespace and JSON conversion — PASS

`gate4_fixture.cljc:10–39,719–747` correctly separates the host-specific branches.

| Host | Static inspection |
|---|---|
| CLJ | Retains `clojure.data.json` and JVM JSON parsing/serialization. |
| CLJS | Retains the common dependencies and `js/JSON` conversion path. No JVM or Dart imports enter this branch. |
| CLJD | Selects `:cljd` before `:clj`, imports native `List` and `Map`, and uses the built-in `dart/is?` with recursive conversion. JVM-only serialization remains excluded. |

The common dependency lists match across the three branches. I found no reader-conditional regression or conditional `deftest` introduction.

## 4. Scope and regression review

The reviewed range changes exactly four files.

| File | Change |
|---|---|
| `src/cljc/yang/postgraphics/wgpu/composer_flow.cljc` | Private submission preflight |
| `src/cljc/yang/postgraphics/wgpu/portal.cljc` | Ancestor canonicalization and deterministic program ordering |
| `test/dao/postgraphics/gate4_fixture.cljc` | Dart namespace and JSON conversion |
| `test/yang/postgraphics/wgpu/portal_test.cljc` | Regression coverage |

Confirmed unchanged in this range:

- `dao/nao/wgpu/**` and `composer.cljc`
- Scene lowering and shaders
- `goldens.edn` and `wire.json`
- Existing public function surfaces
- Forbidden subsystem boundaries

**New findings:** 0 BLOCKER, 0 MAJOR, 0 MINOR within the reviewed scope.

## 5. Verification limitations

This was a read-only static review. I ran no test suites, compilation, live GPU readback or remote gates, and wrote no files. The orchestrator’s reported runtime verification is consistent with the inspected changes. The final remote tri-host result and tip-level reruns remain independently unverified by me.

**Recommendation: accept the Slice 0D fix round and close the adversarial review.** The remaining in-flight verification belongs to the orchestrator’s existing gate process.