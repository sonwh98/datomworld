All verification threads are complete. I now have everything needed for the review report.

---

# Independent Adversarial Review — `wgsl-6` (Semantic Paint Reference, 2D/3D Hooks & `compute.cljc` Migration)

- **Branch / Worktree:** `feat/wgsl-6-hooks-and-compute` @ `9a3c47d27` (= `master`), all changes uncommitted, `/Users/sto/workspace/datomworld-wgsl-6`
- **Mode:** Read-only review; zero tracked files modified
- **Spec authority:** `docs/design/yang.postgraphics.wgsl.md` §7.4, §9, §10 (`wgsl-6`)
- **Note on R1 history:** both prior reviewer dispatches for this round produced **empty** findings files — the `glm-5.3` dispatch died on a model-gateway error and the `gpt-6.3-astra` dispatch hit an OpenAI usage limit (both logs are in `collab/dao-postgraphics/1798639600000-*`). This is the effective R1.
- **Gates accepted as given** (per dispatch): CLJ 97/2386, Jolt 5/230, CLJS 4/225, CLJD 4/4, clj-kondo 0/0; author additionally ran `analyze-deps.clj` (0 SCCs, 0 layer violations), `world-test`, `gui-composition-test` (183/5343 total).

## 1. Independent verification performed

1. **`advect-wgsl` emission verified byte-for-byte without executing code.** I reconstructed the emitted WGSL for workgroup sizes 32/64/128/256 directly from `yang.wgsl.cljc`'s formatting passes (`format-decl`/`format-if-tail`/`format-expr`/`needs-parens?`, `yang/wgsl.cljc:2668-3142`) and hashed it: all four reconstructions match the pinned `:content-hash` digests in `wgsl6_hooks_and_compute_test.cljc:734-740` **exactly** (`30c8252b…`, `375b5905…`, `32f3fd7c…`, `2d0f7513…`). The emitted text is therefore known with certainty, not assumed.
2. **Semantic diff of the emitted kernel vs `git show master:src/cljc/yang/postgraphics/wgpu/compute.cljc`.** The only textual deltas are: struct field indent 2→4 spaces and `};`→`}`; single-statement `if`s expanded to braced blocks; three redundant parens dropped (`1.0 - params.drag * params.dt`, `v_damped + w * params.dt`, `pv.x + v_next * params.dt` — `*` binds tighter than `+`/`-` in WGSL, so evaluation order is identical). Bindings `[0 0]..[0 3]`, the 32-byte 8-field `Params` struct (field order/types byte-identical), the 64-iteration `wrap_f32` loop header (`for (var guard: u32 = 0u; guard < 64u; guard = guard + 1u)`), the wind/boundary guards, the fixed operation order, and `dst_field[i] = vec2<f32>(p_next, v_next)` are all preserved. **100% semantic & ABI equivalence confirmed**, and the operation sequence matches `dao.engine/advect-step-cpu` (`engine.cljc:249-278`: `drag-factor → v-damped → v-next → p-raw → wrap → store`) exactly.
3. **Layer 1 negative contract traced to closure.** `semantic-paint?` (`world.cljc:1714-1735`) is strictly closed: unknown/forbidden keys fail at `(every? semantic-paint-keys (keys p))`; sorted maps rejected in both arms; `:shader` accepts only `:segment/blake3-<hex>` content addresses (`jing.cljc:241-275`, keyword-only — strings impossible) or qualified keywords; `:inputs` accepts only qualified-keyword → finite safe-integer/host-float (NaN/Inf/strings/maps/nested/empty/>256-element vectors rejected); `:profile` must be a qualified keyword; `:space` any keyword (tightened later at `lower-semantic-fill` against `profile/working-color-spaces`). Solid and gradient paints are preserved (one P3 caveat below). `node-references` (`world.cljc:2454-2455`) places the semantic `:shader` under `:definitions` governance; the material `:model` was already collected by the pre-existing `collect-addresses` walk, and emissive `:definition` by the pre-existing special case — so all three hook addresses are governed at Layer 1.
4. **Governance lattice of both hooks traced to enforcement points.** Local catalog lookup → `untrusted-*-shader-def?` (raw WGSL strings, `[:wgsl/module …]` EDN, non-plain maps, `:wgsl`/`:wgsl-edn`/`:status` carriers all refused) → local `uast/admit` (`:stage :fragment` pinned locally, `uast.cljc:1626`) → derivative/implicit-LOD gate via `software/derivative-diagnostic` → approval pin verified inside `wgpu-uast/compile-wgsl` against the *locally re-admitted* graph address (`uast.cljc:2604` — a forged pin cannot match) → `pack-uniforms` enforces declared types/ranges/binary32 overflow → `command/normalize` + `command/valid?` over the **existing closed** `:dao.nao.wgpu/program` vocabulary (`command.cljc:473-482`; binding kinds/opts at `command.cljc:55,230-249` all in-enum, including the texture `{:sample :float :dim :2d}` and sampler `{:kind :filtering}` opts). Zero `dao.nao.wgpu` host ABI changes confirmed (no `dao/nao` file touched; digests computed with the pre-existing `jing/blake3-bytes`+`utf8-encode` pair). `evaluate-*-pixel` correctly merges static paint inputs under per-pixel params.
5. **External Naga 31.0.1 / Chrome WebGPU validation could not be run in this read-only session** (no `naga` binary installed; building a crate and driving headless Chrome are system changes). Mitigation performed instead: the advect module is byte-verified (above) and every grammar form it uses is in the wgsl-1/5 Naga-validated corpus; the 2D/3D hook fixtures (`heat-ramp-def`, `velvet-def`, `gradient-fill-def`) are the *same* definitions already pinned in `test/yang/postgraphics/wgpu/uast_test.cljc:66-333` from wgsl-3/4, lowered by the same `plan-packed-uniform-v1` code path. Residual risk is low but the acceptance gate's three-backend rendering parity is **not demonstrated** (see P2-3).
6. **Portability spot checks:** the hooks use only portable forms; `:shader` can never be a string (so `(name shader-id)` in prog-id construction is keyword-safe on all four hosts); CLJS's number model makes `(compute/advect-wgsl 64.0)` legal there and refused on CLJ/CLJD — host-consistent, emits the same valid WGSL as `64`; the `#?(:cljd nil :clj …)` static-audit gating matches the reported per-runtime test counts (Jolt takes the `:clj` arm, 5 tests).

## 2. Adversarial checklist — results

| Check | Result |
|---|---|
| `:kind :semantic` strictly closed; forbidden/unknown keys, sorted maps, nonfinite numbers, closures, GPU handles cannot slip past `paint?` | **PASS** (traced + tested; records pass but are value-equivalent and cannot arrive via normalized data) |
| Solid/gradient paints preserved | **PASS with P3-4** (sorted-map gradients now rejected — behavior delta vs the "100% preserved" claim) |
| 2D/3D hooks: local lookup, re-admission, approval pins, profile governance, zero host ABI changes | **PASS** |
| Peer WGSL / unapproved / unknown / derivative / malformed bypass | **PASS** — all refusal paths verified in code and tests (`:untrusted-shader`, `:unapproved-specialization`, `:unknown-shader`/`:unknown-semantic-shader`, `:derivative-unevaluable`, `:input-missing`, `:param-out-of-range`, `:unsupported-profile`, `:unsupported-coverage`) |
| Uniform packing & software parity align with `wgpu.uast` / `software` | **PASS** (`pack-uniforms` dual-shape `layout-or-result` accepted; `prepare-visual-program`/`evaluate-visual-pixel` contracts match) |
| `advect-wgsl` migration: 100% semantic & ABI equivalence | **PASS** (byte-exact, see §1.1-1.2) |
| Workgroup-size validation `1..256` | **PASS** (`check-workgroup-size!`, exact-integer, throws `:invalid-workgroup-size`; emitter re-validates `exact-int?` positive triples, `yang/wgsl.cljc:2008-2014`) |
| Zero raw `(str …)` WGSL templates in `compute.cljc` | **PASS** (static-audit deftest + manual read; docstring-stripping in the audit correctly avoids the new docstrings that merely *mention* WGSL types) |
| Scope: zero unauthorized files, zero upward `dao.* → yang.*` deps | **PASS** (`git status`: exactly the 4 authorized sources + 1 authorized test; world.cljc gained no requires; analyze-deps green) |

## 3. Findings

### P0 — none.

### P1 — none.

### P2

**P2-1. Advertised field-reference emissive inputs are silently dropped (no support, no refusal).**
`src/cljc/yang/postgraphics/wgpu/scene.cljc:2844-2852` (`lower-semantic-emissive` param-values filter) and `scene.cljc:2830-2836` (docstring).
The hook's own docstring, the author's findings §2.3, and the test fixture all advertise `{:definition :hash/heat-ramp :inputs {:sim/heat :field/heat}}`. The param filter keeps only finite numbers/numeric vectors, so `:field/heat` is silently discarded; `heat-ramp-def` declares no `:fields`, so nothing in the GPU program (whose `sim/heat` lowers to an `@location(0)` fragment input with no data source, `uast.cljc:2151-2163`) or the software evaluator (`:fields` is keyed by definition-declared field names) can ever honor that binding. Repro: `(scene/lower-semantic-emissive {:definition :hash/heat-ramp :inputs {:sim/heat :field/heat}} ctx)` returns `:ok` with `:uniforms {:size 0}` and no diagnostic mentioning the dropped binding; the suite's parity only passes because the test hand-feeds `{:params {:sim/heat u}}` (`wgsl6_hooks_and_compute_test.cljc:619-625`). This contradicts both the slice's fail-closed posture and the gate's "clean refusal for unsupported coverage." Fix (minimal): refuse non-numeric `:inputs` values in the emissive/material hooks with a structured `:unsupported-coverage {:cause :unresolved-field-binding}`, or actually lower the field→input binding, and change the docstring/test to the numeric form until field wiring lands.

**P2-2. Node `:opacity` is not applied to semantic fills on any path.**
`src/cljc/yang/postgraphics/wgpu/draw2d.cljc:2631-2640` (semantic branch of `lower-fill-paint`).
Solid fills bake opacity into the color (`scale-rgba-opacity`, draw2d.cljc:2621) and gradients scale their stops (draw2d.cljc:2646); the semantic branch only bakes it into the *placeholder* vertex color `[1.0 1.0 1.0 (double opacity)]`, which the semantic program never reads. Neither `evaluate-semantic-fill-pixel` (params merge only) nor the program command applies it, and no test exercises `:opacity ≠ 1` with a semantic fill. Repro: `(draw2d/lower-ui-node {:op/kind :vector/shape :shape [:rect [0 0 10 10]] :opacity 0.5 :fill {:kind :semantic :shader … :profile :profile/visual}} ctx)` → `:ok`; the GPU program and the software pixel output are identical to the `:opacity 1` case; the pre-existing reference compositor (`gui_composition_test.cljc:438-450`) would instead composite the placeholder **white** at 0.5 — three mutually inconsistent behaviors. Fix: define the composition rule (multiply the semantic program's output alpha by node opacity at composition, plumb `:opacity` into the pass and apply it in `evaluate-semantic-fill-pixel`), or refuse `:opacity < 1` for semantic fills until the composer defines it.

**P2-3. The wgsl-6 acceptance gate's native `dao.nao.wgpu` + Chrome WebGPU rendering parity is unexercised.**
`docs/design/yang.postgraphics.wgsl.md:483` requires the fixtures to "render within `v11.md` §9 SDR parity tiers **across native `dao.nao.wgpu`, Chrome WebGPU, and software peer**"; only the software peer is demonstrated (author findings §3 lists only the four runtime lanes, and does not flag the gap). This is a series-wide standing debt (wgsl-1 R4b and wgsl-3 shipped the same way; only wgsl-5's reviewer closed it locally with a `/tmp` cargo crate `naga = "=31.0.1"` + headless-Chrome `getCompilationInfo` harness, `1798634700000-…stdout.log:2246-2372`). This machine has cargo 1.100.1 with naga 31.0.1 in the registry cache and Chrome 159 — the harness is cheap to re-run. My advect byte-verification (§1.1) removes the migration itself from the risk envelope, but the gate as written is unmet. Fix: run the wgsl-5 harness pattern against `compute/advect-wgsl` (sizes 32/64/128/256) and the three hook fixtures before merge, or record an explicit deferral in the findings report as wgsl-3 did.

### P3

**P3-4. Gradient arm of `paint?` tightened beyond the "100% preserved" claim.**
`src/cljc/dao/postgraphics/world.cljc:1744-1745` — the added `(not (sorted? p))` means a sorted-map `:linear/:radial/:conic` paint that previously passed `paint?` now fails. Direction is consistent with the review checklist (sorted maps must not slip past `paint?`) and safe in practice (normalized Layer 1 data is never a sorted map), but it is an observable behavior change on a pre-existing arm that the author's report describes as "preserving 100% of existing … gradient validations." Fix: state the tightening explicitly in the docstring/findings, or split the sorted-map rejection so it only guards the semantic arm.

**P3-5. Default program ids conflate specializations of one shader.**
`draw2d.cljc:2559-2560`, `scene.cljc:2775-2779` — `:draw2d-semantic/<name>` / `:scene-material/<name>` ignore `:output-transfer`, `:alpha-mode`, `:input-realizations`, and `:entry`, which are all specialization-key inputs (`uast.cljc:2660-2669`). Two nodes lowering the same shader with different transfer modes in one plan produce the same `:dao.nao.wgpu/id` with different digests; `composer/link` then refuses `:stale` (`composer.cljc:104-109`). Fail-closed, but confusing and untested. Fix: derive the default id from `(:content-hash compiled)` (or entry+transfer), or document that callers must supply `:program-id` per specialization.

**P3-6. Semantic-paint strokes fall through to a silent white default stroke at the draw2d layer.**
`draw2d.cljc:2236-2255` (`paint-kind-error` extended only the fill arm) + `draw2d.cljc:2695-2711` (`lower-stroke-paint`'s `valid-stroke-spec?` does not reject semantic maps and defaults `:color` to white). Layer 1 refuses such nodes (`stroke?` requires `:color`, `world.cljc:1826-1834`), so this is defense-in-depth only — but the fill path got a guard and the stroke path didn't. Fix: add a `(world/semantic-paint? stroke)` guard refusing `:unsupported-stroke`.

**P3-7. Velvet fixture value is not Layer 1-expressible; alias-map docstring owes a note.**
`scene.cljc:2566-2572` maps Layer 1 `:sheen` → `:material/sheen`, but Layer 1 `material?` caps `:sheen` at `unitv?` 0..1 (`world.cljc:1826-1827`) while velvet declares range `[0 4]`. The fixture's `:sheen 1.2` (`wgsl6_hooks_and_compute_test.cljc:629-631`) can only arrive via ctx `:param-values`/`:inputs`, never through a world-validated `:material`. Not wrong (Layer 1 stays closed), but the fixture demonstrates a value the Layer 1 schema cannot carry. Fix: one docstring line on `material-scalar-param-aliases` stating the `(1, 4]` route.

**P3-8. Refusal-detail shape inconsistency between the two pixel evaluators.**
`draw2d.cljc:2597` uses `{:reason :software-program-unavailable}` inside `:detail`; `scene.cljc:2889-2893` uses `{:cause :software-program-unavailable}`. The 2D hook's `:derivative-unevaluable` uses `:cause` (`draw2d.cljc:2482-2486`) — so the same namespace mixes both spellings. Fix: standardize on `:cause` inside `:detail`.

**P3-9. `node-references` docstring drift.**
`world.cljc:2434-2438` enumerates what is collected but not the new semantic-fill `:shader` (or the pre-existing material/emissive `:definition` special cases). One-line docstring fix.

### Non-defect observations (for the record)

- The 3D hooks' lack of a color-output check (vs the 2D hook's `:color-output-required`, `draw2d.cljc:2475-2477`) is **by design**: `:material/velvet`'s output `:material/brdf` is a scalar `f32`, so the material role must not require vec3/vec4. If desired, an *emissive-role-only* radiance check would be the consistent tightening.
- `compile-field-step`'s caller-supplied `:workgroup-size` (`compute.cljc:191-194`) remains unvalidated (dispatch/program mismatch is caller-owned) — pre-existing seam, untouched by this slice, not worsened.
- The `wgsl6` test file duplicates ~200 lines of fixture definitions already in `uast_test.cljc:66-333` (they are currently identical; the duplication will drift). Acceptable for 4-runtime portability, worth a shared fixtures namespace someday.
- CLJS accepts `(compute/advect-wgsl 64.0)` where CLJ/CLJD refuse — inherent to the JS number model; the emitted WGSL and digest are identical to `64`, so no invalid WGSL is possible on any host.
- `semantic-sink-coverage-error` deliberately enforces nothing when `:sink` is absent, and the world layer independently requires `:vector/rich-styling` coverage plus `:definitions` declaration — the two-layer gating is coherent.

## 4. Assessment

The slice's core is sound and, for its highest-risk artifact, proven: the `advect-wgsl` migration is byte-exactly verified, semantically identical to `master`'s kernel, ABI-identical, and now guarded by exact workgroup validation; the Layer 1 semantic paint contract is strictly closed and fully governed; the 2D/3D hooks implement the full §1.4 governance lattice (local re-admission, untrusted-input refusal, approval pins against locally verified graph addresses, profile/sink/derivative gates) with only in-vocabulary command emission and zero host ABI changes; the refusal matrix is unusually well tested across all four runtimes. What keeps this from approval is small but real: the two P2 functional gaps (P2-1's silently-dropped advertised binding, P2-2's unapplied opacity) sit precisely on the acceptance gate's "render within SDR parity tiers" and "clean refusal for unsupported coverage" clauses, and P2-3 leaves the gate's native/Chrome rendering parity undemonstrated for this round. All three fixes are cheap and well-scoped.

**VERDICT: CHANGES REQUESTED**
