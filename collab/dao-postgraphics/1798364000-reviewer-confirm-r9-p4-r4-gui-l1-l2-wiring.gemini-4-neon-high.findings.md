# Independent Cross-Family CONFIRM Review — R9 Continuation (`feat/p4-r4-gui-l1-l2-wiring`)

**Baseline:** `f9a2075de`
**Tracked files reviewed:**
- `src/cljc/dao/postgraphics/profile.cljc`
- `src/cljc/yang/postgraphics/wgpu/ui.cljc`
- `test/dao/postgraphics/gui_semantics_test.cljc`
- `test/yang/postgraphics/wgpu/gui_composition_test.cljc`

**Reference reviews checked:**
- `collab/dao-postgraphics/1798356000-architect-review-r5-p4-r4-gui-l1-l2-wiring.codex.findings.md`
- `collab/dao-postgraphics/1798360000-fix-r9-continuation.codex.findings.md`

---

## 1. Round-5 P2 Resolution Verification

**Root cause & fix (`src/cljc/dao/postgraphics/profile.cljc:1553–1560`):**
In `layer1-effect-covered?`, the omitted-`:combinations` (`nil`) branch no longer short-circuits `:text/outlined` to a `:features` lookup before consulting `:capabilities`. It now falls through to `(and (contains? semantic-descriptors effect) caps (contains? caps effect))`, while `effect-covered?` (`profile.cljc:1581–1586`) continues to honor `:text/outlined` in `:features` (its documented dual role, excluded from `pure-descriptors`).

**Independent adversarial reproduction (JVM):**
Tested the exact Round-5 P2 scenario: a single scoped `:text/paragraph` with shaped `"A"`, resolved `:font/ui`, black 1px outline, no combination requirements, default refusal, profile `{:default-color-space :linear-srgb :capabilities #{:text/outlined} :features {:text/shaping :required}}` (both with explicit `:fallback {:default :refuse}` and with `:fallback` omitted), and sink:
```clojure
{:sink :display/x
 :features #{:text/shaping}
 :capabilities #{:text/outlined}
 :resolved #{:font/ui}
 :ordering #{:painter}
 :output-spaces #{:linear-srgb}}
```

| Evidence variant | `:combinations` | `world/admission` | `world/sink-coverage` | `profile/gui-effect-coverage` | `ui/lower-ui-node` (World / paragraph / scoped ref) |
| --- | --- | --- | --- | --- | --- |
| Capability only (`:capabilities #{:text/outlined}`) | omitted, `#{}`, `nil`, `[]` | `:admitted` | `:covered` | `:covered` | `:ok` / `:ok` / `:ok` |
| Feature only (`:features #{:text/shaping :text/outlined}`, `:capabilities #{}` or omitted) | omitted, `#{}`, `nil`, `[]` | N/A (L1 checks `:capabilities`) | N/A | `:covered` | `:ok` / `:ok` |
| Neither (`:capabilities #{}` or omitted) | omitted, `#{}`, `nil`, `[]` | `:refused` | `:refused` | `:refused` (`:effect-unsupported`) | `:refused` (`:effect-unsupported`, `[:text/outlined]`) |
| Malformed `:capabilities` (`42`, `false`, `{}`, `nil`, `:all`, `"text/outlined"`) without feature | omitted, `#{}`, `nil`, `[]` | N/A | N/A | `:refused` (`:effect-unsupported`) | `:refused` (`:effect-unsupported`, `[:text/outlined]`) |
| Misplaced `:text/outlined` in `:combinations` only | `#{:text/outlined}` | N/A | N/A | `:refused` (`:effect-unsupported`) | `:refused` (`:effect-unsupported`, `[:text/outlined]`) |

Additional interaction checks passed:
- Outlined paragraph + `:opacity 0.5`: passes with omitted `:combinations` + `:ui/isolation` feature; refuses (`:mandatory-isolation-cannot-be-disabled`) with `:combinations #{}` even when `:ui/isolation` is in `:features`; passes with `:combinations #{:opacity-group}` + `:capabilities #{:text/outlined}`.
- Authorized `:text/outlined` derivation (`[:derive :hash/no-outline]`) returns `:approximate` across omitted, `#{}` and `nil` `:combinations` when neither evidence form is supplied.

---

## 2. Regression Audit of Previously Verified Areas

All previously verified invariants were audited in code and exercised independently on the JVM:

- **Evidence separation:** All pure descriptors (`:ui/image`, `:vector/rich-styling`, `:scene/multilayer-pbr`, `:media/live-frames`) placed in `:features` refuse across omitted, `#{}` and `nil` `:combinations`. Profile features (`:ui/blur`, `:text/shaping`) placed in `:capabilities` refuse. Layer 1 combinations (`:clip-rect`, `:clip-path`, `:opacity-group`, `:shadow`, `:backdrop`, `:mask`, `:isolation-root`, non-normal blends) require exact membership in `:combinations` when supplied and cannot be bypassed via `:features` or `:capabilities`.
- **Blur isolation:** `:ui/blur` alone honors explicit `:ui/isolation` in `:features` when `:combinations` is `#{}`, refuses `:mandatory-isolation-cannot-be-disabled` when `:ui/isolation` is absent, and still requires `:opacity-group` in `:combinations` when combined with partial opacity.
- **Legacy shadow:** Legacy features-only sink (`:features #{:ui/shadow :ui/isolation}`, both `:capabilities` and `:combinations` omitted) succeeds when shadow alone carries `:vector/rich-styling`. Supplying any of `42`, `false`, `{}`, `nil`, `:all`, `"x"`, or `#{}` in either `:capabilities` or `:combinations` refuses fail-closed; independent gradients or dashed strokes refuse.
- **Malformed evidence:** Malformed `:capabilities` (`42`, `false`, `{}`, `nil`, `:all`, `"rr"`) also fails closed (`:effect-unsupported`) on `:ui/rounded-rect` because `valid-caps?` requires a valid set or sequential.
- **Full vs. partial opacity:** `normalize-node-opacity` (`ui.cljc:2099–2111`) aligns `1.0 -> 1` and `0.0 / -0.0 -> 0` before `world/node-combinations`. `1` and `1.0` require no `:opacity-group`; `0.5`, `0`, `0.0`, `-0.0`, and `0.9999999999999999` require `:opacity-group` / `:ui/isolation`.
- **Scoped ownership:** `context-nodes` (`ui.cljc:3371–3408`) discriminates World wrappers structurally via `scoped-world-map?` rather than key presence. Six collision-prone IDs (`:nodes`, `:roots`, `:id`, `:children`, `"nodes"`, `"roots"`) lower cleanly; mixed `:world` + bare `:nodes` and `:nodes` World wrappers accept local refs and refuse foreign refs with `:child-root-mismatch`; conflicting root ownership refuses `:child-root-mismatch`.
- **Clip parsing:** `pre-clip-err` (`ui.cljc:3594–3596`) validates `:clip` ahead of coverage so malformed clips refuse `:unsupported-clip` even under empty sink evidence.

---

## 3. Test Quality & Portability Audit

- **No vacuous tests:**
  - `test/dao/postgraphics/gui_semantics_test.cljc:589–605` iterates over 3 concrete `:combinations` variants (`{}`, `{:combinations #{}}`, `{:combinations nil}`), asserting `:covered` for both `:features` and `:capabilities` (capability-only would fail pre-R9 when omitted) and asserting both `:refused` and `:effect-unsupported` for the negative control (12 assertions).
  - `test/yang/postgraphics/wgpu/gui_composition_test.cljc:3128–3188` (`outlined-text-without-combination-requirements`) asserts exact projection (`#{:text/outlined}`, empty combinations), `world/admission`, `world/sink-coverage` (positive + negative), and `ui/lower-ui-node` for both the scoped World and standalone paragraph across all 3 `:combinations` variants, verifying capability-only (`:ok`), feature-only (`:ok`), and neither (`:refused`, `:effect-unsupported`, `[:text/outlined]`) (41 assertions).
- **Portability & reader conditionals:**
  - Scanned the full diff across all 4 `.cljc` files: zero JVM/JS/Dart-specific calls introduced; all existing reader conditionals cover `:cljd`, `:cljs`, and `:clj` symmetrically; `double`, `==`, `re-matches`, and `world/digest` (Jing canonical BLAKE3-256, replacing host-dependent `hash`) are portable across hosts.
  - Note: Runtime execution was performed on the JVM only (no CLJS/CLJD/native runner execution).

---

## 4. Independent Verification Commands Run

- Core 4 test namespaces (`dao.postgraphics.gui-semantics-test`, `yang.postgraphics.wgpu.gui-composition-test`, `yang.postgraphics.wgpu.ui-test`, `yang.postgraphics.dependency-test`): **51 tests / 2,447 assertions / 0 failures / 0 errors**.
- Broader postgraphics regression suite (`dao.postgraphics.profile-test`, `dao.postgraphics.world-test`, `yang.postgraphics.wgpu.raster-test`, `yang.postgraphics.wgpu.composer-test`, `yang.postgraphics.wgpu.media-test`, `yang.postgraphics.wgpu.scene-lowering-test`): **182 tests / 2,454 assertions / 0 failures / 0 errors**.
- Independent adversarial probe script covering all Round-5 P2 variants, malformed evidence, opacity boundaries, evidence separation, legacy shadow, and collision-prone scoped IDs: **0 failures**.
- `clojure -M:kondo --lint` on the 4 modified files: **0 errors, 0 warnings**.
- `mise exec -- cljstyle check` on the 4 modified files: **exit 0**.
- `git diff --check f9a2075de`: **exit 0**.
- `git diff --exit-code f9a2075de -- native/jolt-wgpu/`: **exit 0** (empty).

---

## Verdict

**CONFIRM: CLEAN**
