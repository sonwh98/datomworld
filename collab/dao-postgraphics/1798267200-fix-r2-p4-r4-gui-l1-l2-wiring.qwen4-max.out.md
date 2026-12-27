All edits are complete and statically verified. Here's the handback.

## P4-R4 R2 — all 4 P2 fixes finished (source + tests)

### What changed since the wall-time cutoff

**The two `gui-composition-test` failures you saw are fixed:**

1. **`full-sink` now speaks the Layer 1 descriptor vocabulary** — added `:capabilities #{:vector/rich-styling :text/outlined}` (`gui_composition_test.cljc:22-25`). This is a fixture *enrichment*, not a weakened expectation: no existing test's expected status flips (all `:approximate`/refusal expectations use `:wgpu/min` sinks, verified by sweep). It also resolves the reviewer's "Layer 1 rejects the suite's full-sink" symptom.

2. **`:unsupported-paint` is no longer masked by coverage** — new `gradient-fill?` predicate (`ui.cljc:2089-2094`) gates the `:vector/rich-styling` request to fills actually lowered as gradients (`:linear`/`:radial`). A `:conic` fill requests no rich-styling, passes coverage, and refuses in `lower-gradient` with `:unsupported-paint` exactly as before (`ui.cljc:3300-3307`). Dashed strokes still request rich-styling regardless of fill.

### Exact file/line changes (all 4 fixes)

**`src/cljc/dao/postgraphics/profile.cljc`** (1488 → 1547 lines)
- `1381-1387` new `isolation-combinations` (Layer 1 combinations carrying mandatory isolation)
- `1389-1432` new `layer1-effect-covered?` — bridges `:capabilities` descriptors (requestable directly), `:shadow`/`:backdrop` combinations → `:ui/shadow`/`:ui/backdrop`, isolation-bearing combinations → `:ui/isolation`, closed shape grammar → `:ui/rounded-rect`
- `1435-1452` `gui-effect-coverage` docstring: new Layer 1 evidence bullet
- `1484-1486` `missing` now removes effects covered by `:features` **or** Layer 1 evidence; the `:ui/isolation` never-downgradable refusal and fail-closed evidence gate are unchanged

**`src/cljc/yang/postgraphics/wgpu/ui.cljc`** (3620 → 3730 lines)
- `6` require `[dao.postgraphics.world :as world]` (acyclic: ui → world → profile)
- `2089-2094` `gradient-fill?`; `2101-2104` **fix #3**: `stop-source-space` = profile default (v11:152), `:space`/`:interpolation-space` = interpolation only
- `3192-3201` **fix #1**: `content-digest` = `world/digest` (Jing canonical bytes + BLAKE3-256; normalizes −0.0→+0.0, integral floats→exact integers, so keys are identical across JVM/CLJS/CLJD/Jolt)
- `3204-3242` **fix #4** helpers: `scoped-node-ref?`, `context-nodes` (`:nodes` or `:world`), `resolve-node-ref`, `scoped-world-map?`
- `3300-3307` **fix #2**: base-effects requests `:vector/rich-styling` for gradient fills + dashed strokes
- `3382, 3390, 3510, 3574, 3594, 3630` all six `clojure.core/hash` sites → `content-digest`, gated on `(:prefix context)` (also addresses the reviewer's "~2% even when no backdrop consumes it" note)
- `3545-3561` group child loop dereferences scoped refs; unresolved → `:invalid-node`
- `3666-3700` `lower-ui-node` accepts a scoped World (lowered as its roots under an implicit pass-through group) and top-level `[root-addr node-id]` refs

**`test/yang/postgraphics/wgpu/gui_composition_test.cljc`** (2102 → 2348)
- `5,7` requires `dao.jing`, `dao.postgraphics.world`; `22-25` full-sink capabilities
- `2109-2348` new `p4-r4-r2-p2-fixes-regressions`: 64-hex BLAKE3 reuse keys + known-answer empty vector + normalization invariance (1.0≡1, −0.0≡0) + reuse/invalidation; §3.1 card through real `world/scoped` → `world/projection` (asserts `#{:vector/rich-styling :text/outlined}` / `#{:shadow :backdrop}`) → `world/sink-coverage` `:covered` → `lower-ui-node` `:ok` with `[:backdrop :drop-shadow :fill]`; rich-styling negative test (sink without it refuses gradient+dashed `:effect-unsupported`, with it `:ok`, conic keeps `:unsupported-paint`); untagged 0.5 gray under `:space :srgb` stays **0.5** (tagged `[:encoded :srgb …]` still 0.214); scoped World/`:world`/`:nodes`/group-ref dereferencing + unresolved refusal

**`test/dao/postgraphics/gui_semantics_test.cljc`** (280 → 340)
- `282-340` new `gui-effect-coverage-layer1-projection-bridge`: card effect set covered; descriptors via capabilities; isolation only via isolation-bearing combinations (`:clip-rect`-only still refuses `:mandatory-isolation-cannot-be-disabled`); shadow≠backdrop; rounded-rect grammar; features-only sinks keep refuse policy

### Test counts
- `gui-semantics-test`: **7** (6 original + 1 new) · `gui-composition-test`: **13** (12 original + 1 new) · `ui-test`: **24** (untouched) · all **18 original preserved**.

### Verification — honest status
**I could not run the gates**: `run_shell_command` and `monitor` are turned off in this session. Static verification done instead: anchored paren counts with negative controls on every deep closer touched (ui.cljc tails 5/12/18 exact; test tails 6/7 exact); forward-reference and dangling-reference sweeps (no `(hash`/`jing/` remnants, all helpers defined before use); alias-shadowing sweep (test local renamed `world`→`scoped-world`); dependency-rule trace (software has no requires; ui not in the `dao.nao.wgpu` closure); semantic trace of every affected existing test; BLAKE3 constant cross-checked against the repo's own jolt gate.

Please run (note: the dependency-test namespace is `yang.postgraphics.dependency-test`, not `dao.…`):
```
clojure -M:test -n dao.postgraphics.gui-semantics-test -n yang.postgraphics.wgpu.gui-composition-test -n yang.postgraphics.wgpu.ui-test -n yang.postgraphics.dependency-test
clj -M:kondo --lint src/cljc/dao/postgraphics/profile.cljc src/cljc/yang/postgraphics/wgpu/ui.cljc test/dao/postgraphics/gui_semantics_test.cljc test/yang/postgraphics/wgpu/gui_composition_test.cljc
mise exec -- cljstyle check src/cljc/dao/postgraphics/profile.cljc src/cljc/yang/postgraphics/wgpu/ui.cljc test/dao/postgraphics/gui_semantics_test.cljc test/yang/postgraphics/wgpu/gui_composition_test.cljc
```
No commits/merges/pushes; `native/jolt-wgpu/` untouched; only the 4 scope files modified.
