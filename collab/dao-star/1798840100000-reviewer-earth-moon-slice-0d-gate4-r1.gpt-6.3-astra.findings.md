I’ll read the binding ruling and Gate 4 criteria first, then trace the committed lowering and tests against them. I’ll keep the review read-only and leave the test runs to the orchestrator.
I confirmed the 14-file scope and the unchanged default `:less` behavior. I found two cases to check against the tests next. The inline portal check accepts missing `:children`, and directional lighting uses a point transform that includes the light’s position.
The Tier 3 tests expose a blocking mismatch. For B2 and B3 format errors, they expect every setup command to dispatch and the arbiter to return `:failed`. The ruling requires `:refused` with zero dispatches. I also traced the live harness through Chrome’s WebGPU submission, mapped readback, and comparison with the frozen goldens.
I found a second integration gap in the HUD path. The canonical GUI emits `:font/default`, while the delegated draw2d path accepts only two monospace fonts. The Gate 4 fixtures use rectangles, so they never exercise those labels. I also checked the frozen wire’s shader bodies and decoded the lighting buffers to verify the packed values.
# Verdict: REJECT

Commit `1588c4b6dc01041611384c85189b8f3a2d3e04dc` implements the central Option A rendering strategy, and the live WebGPU harness genuinely exercises it. **Gate 4 is not satisfied.** The submission-refusal tests explicitly accept behavior prohibited by the ruling, and I found two independent portability blockers, along with rendering and validation defects.

## Findings

File references below are relative to the reviewed worktree. `portal`, `scene-world`, and `scene` refer to their respective WGPU namespaces.

| Severity | File:line | What's wrong | Evidence | Suggested fix |
|---|---|---|---|---|
| **BLOCKER** | `portal_test.cljc:625–664` | B2 and B3 format failures dispatch setup commands and engage the device. | The tests assert `(dec (count commands))` dispatched commands and `:status :failed`, `:reason :command-refused`. The ruling requires `:refused` with **zero dispatches**. `composer_flow.cljc:1014–1037,1141–1171` confirms sequential execution and subsequent fencing. Zero in-flight is insufficient evidence. | Preflight the complete linked batch before host handoff. Assert zero dispatch facts, unchanged resource accounting and a reusable arbiter. Reconcile the architectural assumption about existing machinery with the actual implementation. |
| **BLOCKER** | `gate4_portal_shaders_test.cljc:15,205–228` | The JVM-only JSON require leaks into ClojureDart's hosted compilation pass. | The pinned ClojureDart compiler reads host forms with `#{:cljd :cljd/clj-host :clj}` at `compiler.cljc:4954–4955`. The standalone `#?(:clj [clojure.data.json ...])` therefore selects the JVM namespace. Its namespace compiler rewrites this to `cljd.data.json`, for which no Dart implementation exists in the reviewed dependencies. See also `docs/agents/build-n-test.md:766–772`. | Use `#?@(:cljd [] :clj [[clojure.data.json :as json]])`, following `dao.star.signals`. Give the JVM helper and live-test branch explicit `:cljd` exclusions as well. |
| **BLOCKER** | `scene_world_test.cljc:249` | A portable assertion necessarily fails on CLJS. | The test expects `[32.0 32]` to be refused. `scene_world.cljc:221–223` uses `integer?`. CLJS represents `32.0` and `32` identically, and its `integer?` accepts both. | Use a genuinely fractional extent such as `[32.5 32]`. Specify a portable mathematical-integer contract if integral doubles must be accepted consistently. |
| **MAJOR** | `portal.cljc:380–386` | A5 accepts inline portals without their required child. | `(some? children)` bypasses validation for missing or nil `:children`. Removing `:children` from `fixture/coplanar-ui-world` leaves the root and camera resolvable, so lowering proceeds. `world.cljc:2548–2549` requires the inline root to be the first child. | Require exactly `[(:root node)]` for inline portals and absence of the field for external portals. Add omitted, nil and empty-child rows. |
| **MAJOR** | `portal.cljc:166–201,812–835` | Explicit physical target dimensions can diverge between portal quads and HUD draws. | Validation converts the target extent to doubles. The shadowed `target-extent` passed into draw2d is consequently rejected by its JVM `integer?` check at `draw2d.cljc:3977–3979`. For logical `[64 48]`, DPR `1.5`, explicit `[100 80]`, the portal uses `[100 80]` while HUD projection derives `[96 72]`. | Preserve the original integer framebuffer extent or explicitly pass normalized integer dimensions to both paths. Test a target different from the DPR-derived extent. |
| **MAJOR** | `portal.cljc:662–680`; `gate4_fixture.cljc:171–218` | The canonical Earth/Moon HUD cannot traverse the supplied composition path as authored. | The canonical buttons contain unstyled `:gui/text`. `gui.cljc:3095–3102` emits `:font/default`, while `draw2d.cljc:4937–4948` accepts only `:font/monospace` and `:font/system-monospace`. The fixture substitutes solid rectangles, so the glyph path is never exercised. | Establish an explicit supported font realization for the canonical HUD and add a portable compiled-GUI integration fixture with actual button labels. |
| **MAJOR** | `scene_world.cljc:595–612,637–640` | Zero-light scenes produce an undersized lighting storage binding. | Without ambient or directional records, `lighting-bytes` emits only the 48-byte header. `mesh.wgsl:107–113` ends in a runtime-sized `array<Light>`. The repository explicitly requires a zeroed dummy light for logical count zero in `docs/design/dao.postgraphics.v10.md:251`. The untextured test at `scene_world_test.cljc:183–198` constructs this case without GPU validation. | Emit a 96-byte minimum binding containing one zeroed light with logical count zero. Declare the minimum binding size and exercise it in a live frame. |
| **MAJOR** | `scene_world.cljc:150–155,539–568,703` | Directional-light translation contaminates direction, and accumulated camera/light transforms are discarded. | `scene/pose-point` adds `:position` at `scene.cljc:903–909`. An identity orientation at `[0 0 1]` yields a zero direction for local `-Z`. The traversal computes `own-model` but passes neither that model nor its ancestors to camera/light lowering. | Transform directions with homogeneous `w=0`. Compose camera and light poses with their containing transforms, or explicitly refuse unsupported transforms. |
| **MAJOR** | `scene_world.cljc:817–823,891–899`; `gate4_fixture.cljc:108–118` | The CPU oracle disagrees with GPU texture filtering and normal interpolation for general meshes. | `shade.cljc:415–444` interpolates encoded bytes before the CPU applies sRGB decoding. Hardware sRGB sampling interpolates decoded texels. A black/white midpoint therefore produces approximately `0.214` versus `0.5` linear. All three fixture textures are constant. `scene/prepare-vertex` also normalizes before interpolation, whereas `mesh.wgsl:125,133` normalizes afterward. | Decode each texel before filtering and preserve unnormalized transformed normals until fragment shading. Add contrasting texels and nonuniform-scale fixtures. |
| **MAJOR** | `scene_world.cljc:555–562,582–583,708–710` | A7 can miss unresolved geometry texture references, and the ruled bulk-instance surface is absent. | A material `:base-color` overrides the prototype's `:texture` before validation. An absent prototype texture can therefore escape A7. `:scene/instances` is unconditionally refused despite the ruling explicitly naming `:scene/instance(s)` in §§4 and 5. | Validate both declared texture references before choosing the effective texture. Implement the ruled bulk placement subset or obtain an explicit scope correction. |
| **MAJOR** | `scene_world.cljc:316–363,758–772` | Accepted geometry can silently disappear or render with incorrect appearance. | Absent indices become `[]`, yielding a zero-count indexed draw. Per-vertex `:colors` are ignored, and `:cull :none` is unconditional even for explicit `:double-sided? false`. These fields are admitted by `world.cljc:1966–1969`. | Generate sequential indices where supported, honor vertex colors and sidedness, or refuse unsupported geometry before returning `:ok`. |
| **MAJOR** | `gate4_fixture.cljc:188–217` | The primary external-portal UI fixture violates Layer 1 node-ID rules. | `(keyword (name (:id p)) "viewport")` produces qualified IDs such as `:portal/viewport`. `world/node-id?` at `world.cljc:626–629` permits strings and unqualified keywords. The tests bypass structural validation. | Use valid unqualified IDs and assert `world/structural-diagnostics` is empty for every positive fixture. |
| **MINOR** | `portal.cljc:292–304,389–407`; `portal_test.cljc:286–287,343–344` | Some refusal classifications do not match the literal ruling. | The A3 rejection fixture is an identity matrix. A1 distinguishes panels embedding UI/portals, but the code classifies every panel without an explicit reachable portal as A6, without inspecting `:content`. | Accept identity transforms or clarify the syntactic restriction. Distinguish embedding panels from ordinary unsupported panels and add both cases. |
| **MINOR** | `gate4_portal_shaders_test.cljc:226–243`; `gate4_fixture.cljc:445–448` | Tier 4 weakens exact sentinel verification and incompletely separates multi-portal probes. | Live comparisons allow ±2 for sentinel bytes. All three portal-overlap probes in frame D fall inside the semi-transparent HUD rectangle `[30 24 8 8]`. | Require exact live sentinel equality and add an uncovered portal-2-over-portal-1 probe, plus a portal-2-exclusive probe. |

## Ruling-compliance checklist

| Ruled item | Status | Assessment |
|---|---|---|
| Option A isolated offscreen color and depth | **Met** | Distinct attempt-scoped attachments, own clears and one render step per portal. |
| Single painter-order root composite | **Met** | Interleaved HUD runs and textured portal quads, subject to the HUD and extent defects above. |
| `fs_image`, premultiplied-over | **Met** | Correct shader entry, white modulation, blend factors and scissor. |
| Linear-sampled offscreen format | **Met** | `:rgba8unorm-srgb` with mesh `{:target :linear :image :linear}`. |
| Snapped physical extents | **Violated** | Ordinary snapping works. Explicit framebuffer dimensions can diverge across the two lowering paths. |
| A1 nested portals | **Violated in part** | Direct nested portals are refused correctly. Embedded-panel classification is incomplete. |
| A2 isolation and opacity | **Met** | Ancestor isolation, opacity, blend, mask and effects checks are present. |
| A3 transforms | **Violated in part** | Nontranslation cases are refused, but explicit identity matrices are also rejected. |
| A4 invalid extents and clipping | **Met in part** | Nonpositive, empty, unconfined and nonrectangular cases are covered. Partial clipping retains the full destination allocation, leaving the ruling's clipped-extent Tier 1 requirement unproven. |
| A5 roots, cameras and children | **Violated** | Root and reachable-camera checks work. Missing inline children escape validation. |
| A6 interleavings and cap | **Met** | Forbidden fields, cross-domain placements and default cap of eight are checked. |
| A7 textures, compare and materials | **Violated** | Direct missing references and invalid enums/models are refused. Shadowed geometry references escape validation. |
| Exact lowering refusal envelope | **Met for detected cases** | Refusals contain status, reason and diagnostics without a fragment or emitted setup. |
| B1 missing backing | **Met** | The linker refuses before handoff with `:plan-refused` and `:missing-dependency`. |
| B2 alias and stale revision | **Violated** | The pass is refused after setup dispatch. The hazard test also replaces sampler slot `[1 1]` instead of texture slot `[1 0]`, making the negative case ambiguous. |
| B3 surface extent and format | **Violated** | Caller-supplied bounds receive some pre-link validation. Format mismatch engages the device. No configured-surface extent cross-check exists in `boundary/render-step`. |
| Public function counts | **Met** | Exactly 3 + 3 + 0 new public `defn`s. Helpers are private. |
| Namespace and forbidden-file boundaries | **Met** | Required dependencies present. Additional utility dependencies remain within allowed boundaries. No forbidden edits or direct cross-boundary imports. |
| Existing `scene.cljc` behavior | **Met** | Omitted and nil comparators retain `:less`. Existing hardcoded prototype pipeline behavior is unchanged. |

## Gate 4 evidence assessment

| Exit criterion | Assessment |
|---|---|
| **(a) Outside-portal sentinel** | CPU checks exact equality across the populated root outside portal/HUD rectangles. Frozen sentinel probes are exact. Live tolerance needs tightening. |
| **(b) Equal-depth semantics** | **Convincing.** Both comparison directions are exercised with identical coplanar geometry. The CPU checks all 256 pixels, and the real GPU harness checks both winner colors. |
| **(c) HUD above portal** | Solid HUD composition is demonstrated, including an analytic linear-blend check. Canonical text HUD compatibility remains unproven and currently fails the font contract. |
| **(d) Multi-portal ordering** | Distinct attachments, two cameras, revision chaining and CPU overlap probes provide good evidence. Tier 4 needs an uncovered overlap probe. |
| **(e) Unsupported interleavings refused pre-submission** | **Failed.** The A5/A7 omissions and B2/B3 dispatch behavior prevent acceptance. |

### Golden authenticity

I found **no evidence of fabricated GPU results**.

- `browser.mjs:78–225,228–240,251–317` launches Chrome, requests a WebGPU adapter and device, creates actual pipelines and resources, executes render passes, submits a command buffer, copies the root texture into a mapped readback buffer and returns pixel bytes.
- `gate4_portal_shaders_test.cljc:205–243` supplies freshly lowered wire data and compares returned pixels against both the CPU oracle and the same `goldens.edn`.
- I independently inspected the frozen JSON. Its embedded shader sources match the checked-in WGSL files, and `mesh.wgsl` is byte-identical to P1's `mesh-linear.wgsl`.
- The decoded lighting buffers contain the expected camera position, two light records, directional illuminance `1.55`, and distinct Earth/Moon/ring specular values and shininess `20`, `8`, and `4`.

The remaining weaknesses concern fixture coverage and oracle fidelity. The live execution path itself is genuine.

## Portability checklist

| Check | Result |
|---|---|
| All 37 `deftest` declarations unconditional | **Pass** |
| No reader-conditional wrapping of `deftest` | **Pass** |
| JVM `System`, `ProcessBuilder`, JSON dependency isolation | **Fail** — ClojureDart hosted-reader exposure |
| CLJD `dart:io` file reading | **Pass** by inspection |
| CLJD `dart:convert/jsonDecode` and recursive conversion | **Pass** by inspection |
| CLJS Node file access and JSON parsing | **Pass** by inspection |
| Cross-host numeric assertion semantics | **Fail** — integral-double extent test |
| Forbidden dependencies and scope | **Pass** |

## Verification limits

I inspected the committed diff, all reviewed source and test files, relevant existing composer/device/GUI implementations, frozen artifacts, and the pinned compiler's reader behavior. The reviewed files match HEAD. The diff independently confirms exactly 14 changed files.

The implementer's findings document was located in the **0D worktree's** `collab/dao-star/` directory, rather than the supplied master-worktree location.

As requested, I performed no test-suite runs, compilation, live browser execution or file writes. The portability failures are static findings. I did not independently observe the orchestrator's remote tri-host result or establish the historical provenance of the original golden capture.

**Recommendation: return for correction and require a second adversarial review before Gate 4 sign-off.** The B2/B3 zero-dispatch contract is the highest-priority architectural issue.
