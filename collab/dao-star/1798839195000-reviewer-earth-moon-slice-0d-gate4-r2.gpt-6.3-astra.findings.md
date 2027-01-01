# Verdict — STILL-REJECT

The fix round resolves most of the original findings, including the lighting, CPU oracle, font realization, portability, and clipped offscreen allocation issues. **The submission preflight remains incomplete.** There are validly shaped closed plans that pass preflight and subsequently fail at the device boundary after setup commands have already been dispatched. There is also a backpressure regression involving queued atlas updates.

I reviewed `1588c4b6..f7fc5fe4`, including `dca37e637`, which Git confirms is the parent of `f7fc5fe4`. I applied the architect’s round-2 dispositions as binding.

## 1. Round-1 finding dispositions

The stated severity counts total 13 findings. I have separated the combined A7/instances and A3/A1 findings into individual entries to give 15 dispositions.

| # | R1 finding | Disposition | Evidence |
|---|---|---|---|
| B1 | B2/B3 submission refusals must dispatch nothing | **NOT-RESOLVED** | `composer_flow.cljc:1463–1545,1571–1576` introduces the correctly placed private preflight. `portal_test.cljc:695–820` substantially improves the original tests. However, stale generations and invalid attachment views still escape preflight. See N1–N2. |
| B2 | CLJD reader-conditional JVM leakage | **RESOLVED** | `gate4_portal_shaders_test.cljc:15,224,246` and `gate4_fixture.cljc:730` explicitly guard JVM-only branches with `:cljd nil` before `:clj`. The orchestrator’s fix is preserved. |
| B3 | CLJS integral-double negative fixture | **RESOLVED** | `scene_world_test.cljc:252` uses `[32.5 32]`, a genuinely fractional extent on all three hosts. |
| M1 | A5 inline/external portal children reconciliation | **RESOLVED** | `portal.cljc:443–453` checks field presence and exact inline child equality. `portal_test.cljc:329–354` exercises omitted, nil, empty, and extra children. |
| M2 | Explicit physical target extent diverges between HUD and portal | **RESOLVED** | `portal.cljc:166–211,714–715,942–974` preserves integer target dimensions. `portal_test.cljc:875–892` decodes both projection uniforms using the explicit `[100 80]` target. |
| M3 | Canonical GUI labels fail under `:font/default` | **RESOLVED** | `draw2d.cljc:4938–4939` makes the bounded allowlist change required by Q1. `portal_test.cljc:899–973` exercises compiled GUI labels, glyph order, atlas creation, mock settlement, serif and non-ASCII refusal. |
| M4 | Zero-light storage binding undersized | **RESOLVED** | `scene_world.cljc:677–699,725` emits the required dummy light and declares a 96-byte minimum. The frozen E-frame wire data contains 96 bytes, logical count zero, and an entirely zeroed trailing light. |
| M5 | Directional lights and cameras ignore or misuse transforms | **RESOLVED** | `scene_world.cljc:157–180,505–540,645–649,779–789` composes ancestor models with poses, transforms directions with homogeneous `w=0`, and derives the camera view and world position from the composed transform. |
| M6 | CPU oracle disagrees with GPU texture filtering and normal interpolation | **RESOLVED** | `scene_world.cljc:914–952,995–1016` decodes individual sRGB taps before interpolation and retains transformed normal magnitudes until fragment shading. The F-frame probes exercise both differences. |
| M7a | A7 shadowed unresolved texture references | **RESOLVED** | `scene_world.cljc:634–643,792–798` validates both declared references before selecting the effective texture. The negative fixture is present in `scene_world_test.cljc:261`. |
| M7b | Bulk `:scene/instances` support | **RESOLVED** | Under architect Q2, bulk instances are outside the revised Slice 0D scope. `scene_world.cljc:663` retains explicit fail-closed refusal. |
| M8 | Geometry silently accepts unsupported representations | **RESOLVED** | `scene_world.cljc:294–298,349–416,814` generates sequential triples for eligible unindexed geometry, shares resolved triangles with the CPU path, and refuses unsupported indices, colors, and sidedness. |
| M9 | Structurally invalid fixture node IDs | **RESOLVED** | `gate4_fixture.cljc:189` creates unqualified viewport IDs. `portal_test.cljc:387–396,933–934` checks structural diagnostics for the positive fixtures and compiled GUI world. |
| m1a | A3 explicit identity transforms | **NOT-RESOLVED** | `portal.cljc:295–368` accepts additional identity forms, but ancestors retain the original transform at `portal.cljc:591–594`. The HUD lowering path subsequently rejects some of them. See N4. |
| m1b | A1 embedded UI/portal classification | **RESOLVED** | `portal.cljc:456–535` distinguishes reachable embedded UI/portals from ordinary unsupported scene panels. The refusal table covers both classifications. |
| m2 | Tier-4 exact sentinels and overlapping portal probes | **RESOLVED** | `gate4_portal_shaders_test.cljc:140–150,257–271` requires exact sentinel equality. Frame D now includes uncovered overlap and exclusive portal probes. |

The table contains 16 independently assessable entries because the implementer’s disposition table itself contains nine major rows, despite the stated count of eight. I retained every documented finding.

## 2. New findings and remaining defects

### N1 — BLOCKER — Resource generation and setup ownership escape preflight

| Field | Finding |
|---|---|
| Location | `composer_flow.cljc:1223–1243,1255–1269,1346–1370,1470–1519` |
| Defect | The virtual projection tracks revisions but does not validate resource-reference generations. It also fails to reproduce allocation and replacement ownership semantics. |
| Evidence | `preflight-check-read-rev!` and `preflight-check-write-rev!` never compare `:generation`. The virtual seed omits `:last-generation`. A `:put` records the supplied ownership generation or the previous generation instead of allocating the new backing generation. The actual boundary checks generation at `boundary.cljc:318` and enforces setup ownership and revision rules at `boundary.cljc:383–428`. |
| Impact | A stale closed plan can dispatch setup commands before failing the pass, violating Q3’s zero-dispatch requirement. |
| Suggested fix | Project the generation allocator and restoration semantics, check generation on every resource reference, and mirror put/patch/release ownership and revision prerequisites. Add authored and closed-plan zero-dispatch tests. |

**Concrete counterexample:** Start with `closed-base` from `portal_test.cljc:750`. Change only the sampled portal texture’s generation in the final pass.

```clojure
[:dao.nao.wgpu/steps 1 :ops 0 :bind [1 0] :generation]
```

Supply a different positive u32 and preserve the correct sampled revision.

- `command.cljc:184–205` accepts the field shape.
- `composer.cljc:49–75` finalizes the closed commands without relinking their resource generations.
- The new preflight accepts the matching revision.
- `boundary.cljc:318` rejects the mismatched generation as `:stale`.

The same class of failure can arise naturally when resource allocations occur between linking and submitting a closed plan while the surface generation remains unchanged.

### N2 — BLOCKER — Invalid attachment views bypass B3 validation

| Field | Finding |
|---|---|
| Location | `composer_flow.cljc:1246–1269,1290–1312,1371–1388,1474–1505` |
| Defect | Attachment format resolution trusts a target’s explicit `:format` without checking whether that view is permitted by its backing. Mip and layer bounds are also unchecked. |
| Evidence | `preflight-target` returns `(get target :format (:format desc))`. The virtual descriptors omit `:view-formats`. `boundary.cljc:258–274,600–607` validates the attachment view against the actual texture descriptor. |
| Impact | An invalid attachment can agree with its pipeline state and pass preflight, then fail after setup dispatch. |
| Suggested fix | Preserve the backing’s view formats and dimension. Validate attachment type, view compatibility, mip/layer ranges, and relevant sample-count constraints before deriving the effective format and extent. |

Two independent examples are sufficient to reproduce the discrepancy statically.

1. Set `:layer 1` on an offscreen attachment backed by a single-layer texture. The projected width and height remain unchanged. The boundary rejects the layer range.
2. Create an offscreen color texture with `:rgba8unorm`, provide no alternate view formats, and explicitly select `:rgba8unorm-srgb` on the attachment while retaining the sRGB pipeline format. The preflight compares two matching sRGB declarations. The backing does not permit that view.

There are related omissions in sampled-resource usage and type validation. For example, removing `:sampled` usage from the offscreen color texture leaves the preflight’s attachment and revision checks satisfied while the boundary’s reference validation at `boundary.cljc:321` can reject the subsequent sample.

### N3 — MAJOR — Valid queued atlas patches can become plan refusals

| Field | Finding |
|---|---|
| Location | `composer_flow.cljc:1470–1480,1507–1514` |
| Defect | Patch validation uses only the committed backing revision. It does not account for the existing boundary’s permitted atlas predecessor chain. |
| Evidence | `boundary.cljc:391–406` explicitly projects the predecessor’s pending write when an atlas is already `:waiting-atlas`. The new fold compares against the committed revision alone. |
| Impact | A valid chained atlas patch can be prematurely rejected as `:plan-refused/:stale`. This conflicts with Q3’s backpressure preservation requirement. |
| Suggested fix | Project the permitted waiting-atlas predecessor revision for atlas patches using the reserved immutable snapshot. Preserve ordinary busy handling at the existing boundary. Add an arbiter-level queued-atlas regression test. |

For example, a committed revision `[1 0]` with a waiting atlas writer advancing it to `[2 0]` permits a successor patch from `[2 0]` to `[3 0]` under the existing boundary semantics. The new preflight compares `[2 0]` against `[1 0]` and refuses it.

The fold’s avoidance of direct pending-occupancy checks is good, but insufficient to preserve this existing behavior.

### N4 — MINOR — A3 acceptance differs between portal nodes and ancestors

| Field | Finding |
|---|---|
| Location | `portal.cljc:295–368,591–594,763–800`, `draw2d.cljc:1453–1510,4984–4997`, `portal_test.cljc:398–409` |
| Defect | The expanded portal transform recognizer accepts forms that the retained HUD occurrence tree cannot lower. |
| Evidence | Identity quaternion and empty `:compose` are accepted by the portal recognizer. `draw2d/parse-transform` lacks the quaternion case and requires a nonempty compose. Matrix9 translation also has different interpretations across the two paths. |
| Impact | A supported portal identity transform works on the portal itself but can produce `:unsupported-ui-transform` when applied to its enclosing viewport. |
| Suggested fix | Canonicalize admitted portal-path group transforms to `[:translate tx ty]` in the occurrence tree. Exercise the identity table on both portal nodes and ancestor groups. |

The existing positive test attaches every identity form directly to `:portal`. That node is replaced by a no-draw occurrence during HUD masking. Its ancestor groups remain intact, so the test misses the second parser.

### N5 — MAJOR — Compute revision projection advances too early

| Field | Finding |
|---|---|
| Location | `composer_flow.cljc:1419–1436`, `boundary.cljc:314–337,725–730` |
| Defect | The new compute preflight advances virtual revisions after each operation within a compute step. The actual boundary evaluates operations against a step-entry version snapshot and tracks intra-step access. |
| Evidence | The preflight’s outer `reduce` returns a revised `vs` after each operation. The boundary establishes `:step-versions` and `:step-access` once for the entire step. |
| Impact | An operation reading another operation’s newly written revision within the same compute step can pass preflight and fail during submission. The change affects the shared display submission path beyond portal rendering. |
| Suggested fix | Validate all compute operations against a common step-entry snapshot, track intra-step accesses, and commit projected writes once at step completion. |

### N6 — MINOR — Sampler mismatch test does not isolate the intended guard

| Field | Finding |
|---|---|
| Location | `portal_test.cljc:736`, `composer_flow.cljc:1319–1344` |
| Defect | The sampler negative test binds the currently written color attachment to the sampler slot. |
| Evidence | The write/sample overlap loop executes before sampler-kind validation. Both failures have the same `:validation` cause. |
| Impact | Removing the sampler-kind guard could leave this test green. |
| Suggested fix | Bind an existing, non-overlapping texture resource to `[1 1]` so only the sampler-kind rule can reject it. |

## 3. Targeted fix verification

| Area | Assessment |
|---|---|
| Private preflight placement | **MET.** Both authored and closed plans enter preflight after numbering and before handoff. |
| Pure projection | **MET.** The new fold uses immutable virtual state. I found no mutation of `device`, host invocation, or `boundary/append!` call in the preflight. |
| B1 missing dependency | **MET** for the reviewed portal paths. |
| B2 aliasing, texture-slot hazard, sampled revision | **MET** for the explicit regression cases. General resource-version soundness remains incomplete under N1. |
| B3 ordinary configured format and shrink checks | **MET** for the added fixtures. Attachment view validation remains incomplete under N2. |
| Pending/backpressure preservation | **VIOLATED** under N3. |
| Q1 bounded default font | **MET.** Existing weight, italic, wrapping, alignment, font and character restrictions remain in place. |
| Q2 instances and shadowed textures | **MET.** |
| Light direction and camera composition | **MET.** Direction translation contamination is removed, and the tested ancestor composition is mathematically consistent. |
| CPU sRGB filtering | **MET.** Decode occurs per texel before bilinear interpolation. Alpha remains linear. |
| CPU normal interpolation | **MET.** Inverse-transpose transformed normals retain their magnitudes until fragment normalization. |
| A4 clipped allocator and crop | **MET.** |
| Public API and dependency boundaries | **MET.** No additional public functions or forbidden dependency edits were found. |
| Reader-conditional portability | **MET** for the reviewed fix delta. |

### A4 crop mathematics

I independently checked the crop in `portal.cljc:846–863,947–964` and `scene_world.cljc:505–530`.

For full destination dimensions \(D_w,D_h\), clipped dimensions \(C_w,C_h\), and top-left crop offset \(o_x,o_y\), the implemented mapping is consistent with

\[
x'=\frac{D_w}{C_w}x+
\frac{D_w-C_w-2o_x}{C_w}
\]

\[
y'=\frac{D_h}{C_h}y+
\frac{C_h-D_h+2o_y}{C_h}.
\]

The opposite signs on the offsets correctly account for the top-left screen origin. The full destination aspect is retained, and the crop leaves depth and homogeneous \(w\) unchanged.

The regression at `portal_test.cljc:411–436` checks clipped allocation, scissor, untouched margin and pixel agreement against the full portal.

## 4. Frozen corpus and golden authenticity

I inspected the frozen wire JSON as data, without executing the renderer or test suite.

| Frame | Wire probes | Golden probes | Assessment |
|---|---:|---:|---|
| `a-sentinel` | 10 | 10 | Consistent |
| `b-coplanar-less-equal` | 4 | 4 | Green winner |
| `b-coplanar-less` | 4 | 4 | Red winner |
| `c-hud-over-portal` | 5 | 5 | Consistent |
| `d-two-portals` | 12 | 12 | Includes uncovered overlap and exclusive probes |
| `e-zero-light` | 3 | 3 | Valid zero-count lighting storage and black interior |
| `f-contrast-nonuniform` | 2 | 2 | Expected contrasting filtering and normal probes |
| **Total** | **40** | **40** | **Consistent** |

Additional observations:

- Every embedded program’s WGSL matched its corresponding frozen shader file byte-for-byte.
- Frame E contains a 96-byte lighting buffer with zero logical lights and a zero-filled dummy record.
- Frame F contains 144-byte lighting buffers with two logical lights.
- Frame F’s `[188 188 188 255]` is consistent with encoding a linear-light midpoint into sRGB.
- Frame F’s second probe is `[128 128 128 255]`, consistent with the intended nonuniform-normal fixture.
- The live comparison path retains exact sentinel checks against the frozen expectations.

I found no static indication that the updated goldens bypass the live readback path or use a different corpus. Their generation provenance cannot be independently established from file contents alone. The orchestrator’s reported independent live run supplies the runtime evidence.

## 5. Scope and verification limitations

I independently confirmed the fix delta contains ten changed files. Production changes are confined to `composer_flow.cljc`, `draw2d.cljc`, `portal.cljc`, and `scene_world.cljc`. No `dao/nao/wgpu/**`, `composer.cljc`, mesh shader, or unrelated subsystem file was changed.

Per instruction, I performed no test runs and made no file writes. I did not independently execute the counterexamples, Chrome readback, CLJD compilation, or remote tri-host gate. The new counterexamples are derived from static comparison of the preflight and existing boundary implementations.

**Recommendation:** Keep Gate 4 closed pending N1 and N2. Resolve N3 and N5 before accepting the shared submission-path change, and complete the ancestor-transform and sampler regression coverage in the same round. The remaining rendering fixes are suitable to retain.