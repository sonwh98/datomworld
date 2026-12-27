# Round 3 Lead System Architect review

Reviewed the four tracked changes on `feat/p4-r4-gui-l1-l2-wiring` against `f9a2075de`. P2-B is closed. P2-A still permits a bypass. I found two additional compatibility regressions and one diagnostic regression. No P0 or P1 findings.

## P2-A remains open — Capabilities can substitute for explicit combinations

At `profile.cljc:1473–1474`, a matching capability returns true before the combination checks at lines 1483–1499. The feature guard in `effect-covered?` cannot prevent this. I compared `world/admission` and `ui/lower-ui-node` on the same scoped Worlds with painter ordering, linear sRGB, default refusal, `:features #{:ui/isolation}` and `:combinations #{}`.

| World | Sink capabilities | Layer 1 | Layer 2 |
| --- | --- | --- | --- |
| Group clipped to `[:rect [0 0 8 8]]` with a filled rect child | `#{:clip-rect}` | refused | ok |
| Filled rect with opacity 0.5 | `#{:opacity-group :ui/isolation}` | refused | ok |

Both bypasses also worked with `:combinations #{:shadow}`. These are misplaced evidence keys. The sink accepts them and silently treats them as proof. Check explicit combinations before generic capability membership, or reject misplaced evidence. Test both rows through admission and lowering. Keep descriptors and combinations in their respective evidence fields.

The original two Round-2 cases now refuse at both layers. Exact evidence succeeds at both layers. Omitting combinations and capabilities preserves the legacy opacity and rectangular clip cases.

## P2 — Blur alone loses mandatory isolation support

At `profile.cljc:1464–1467,1497–1499`, explicit combinations require a nonempty isolation request. A Layer 2 group with `:blur 4` and one inline filled rect requires isolation, but `world/node-combinations` produces no combination for blur. With `:features #{:ui/blur :ui/isolation}`, empty capabilities and empty combinations, the base returned `:ok`. The working tree refuses with `:mandatory-isolation-cannot-be-disabled`.

For isolation with no Layer 1 combination cause, honor explicit isolation feature support. Keep exact membership mandatory for every actual combination. Test blur alone, blur without isolation support and blur with opacity missing its combination.

## P2 — Legacy shadow support regressed

At `ui.cljc:2101–2130`, a shadow adds a separate rich-styling request. The legacy branch at `profile.cljc:1507–1517` cannot satisfy it. The shared full sink gained capabilities at `gui_composition_test.cljc:23–25`, so the existing success tests no longer exercise this input.

I lowered a filled rect with `:shadow {:kind :drop :offset [0 2] :blur 4 :color [0 0 0 0.5]}` using only `:features #{:ui/shadow :ui/isolation}` and `:output-spaces #{:linear-srgb}`. Base returned `:ok`. The working tree refused `:effect-unsupported` for `:vector/rich-styling`. Adding that capability restored success.

Preserve legacy coverage when shadow alone causes the descriptor and the sink supplies only features. Test the original sink alongside explicit empty capabilities and independent dashed-stroke or gradient requirements. Those independent requirements must remain enforced.

## P3 — Malformed clip diagnostic changed

At `ui.cljc:2108–2114,3586–3593`, `:clip 42` becomes a request for `:clip-rect` before parsing. With empty features, capabilities and combinations, a group with one inline rect now refuses `:effect-unsupported` for `:clip-rect`. Base returned `:unsupported-clip`. Validate the clip before checking coverage and add an empty-evidence regression.

## P2-B closed — Scoped references

A World with IDs `:nodes`, `:roots`, `:world`, `:root`, `:x` and `"nodes"` was admitted and lowered successfully even with a different outer root. Mixed World and bare-table contexts and wrapped tables each accepted 12 local lookups and refused 12 foreign lookups. The unscoped table accepted all 24. All 144 direct and nested conflicts across ordered pairs of the four ownership fields returned `:child-root-mismatch`.

## Verification

- Independently ran GUI semantics, GUI composition, UI and Yang dependency on JVM. All 48 tests and 2,197 assertions passed.
- Ran separate JVM probes, including an in-memory comparison with the base profile and UI sources for shadow, blur and malformed clips. No cross-host execution.
- Base-relative whitespace and native WGPU diff checks both exited 0. The separate Layer 1 normal alias issue remains out of scope.

COMMIT SIGN-OFF: REJECT
