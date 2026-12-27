# Round 4 Lead System Architect review

Reviewed the four tracked changes on `feat/p4-r4-gui-l1-l2-wiring` against `f9a2075de`. The four Round-3 reproductions pass. Two P2 findings still block sign-off. No P0 or P1 findings.

## P2 — Feature and descriptor evidence still substitute for each other

`profile.cljc:1425–1433,1516–1523,1532–1535,1556–1569` and `world.cljc:2615`

I compared `world/admission` and `ui/lower-ui-node` on scoped Worlds with a single filled rectangle, painter ordering, linear sRGB, default refusal and a profile declaring `:vector/rich-styling`. The sink had `:capabilities #{}`, `:combinations #{}` and `:features #{:vector/rich-styling}`.

| Rectangle styling | Layer 1 | Layer 2 |
| --- | --- | --- |
| Stroke with width 2, black color and `:dash [4 2]` | `:descriptor-unsupported` | `:ok` |
| Linear fill from [0 0] to [10 0], `:space :linear-srgb`, red and blue stops at 0 and 1 | `:descriptor-unsupported` | `:ok` |

Removing the feature refused at both layers. Moving it to capabilities succeeded at both. The feature shortcut and the explicit-combinations fallback both accept the misplaced descriptor. In the opposite direction, a group with `:blur 4` and one filled rect lowered successfully with `:features #{:ui/isolation}`, `:capabilities #{:ui/blur}` and empty combinations. Removing that capability produced `:effect-unsupported`. The descriptor predicate accepts almost any qualified keyword.

Keep descriptor and feature evidence distinct in both coverage paths. Test these rows with misplaced, absent and correctly placed evidence. Preserve the documented dual role of `:text/outlined` and the narrow legacy shadow/backdrop exception.

## P2 — Full opacity as a double creates a spurious isolation requirement

`ui.cljc:2101–2119`, `world.cljc:2004,2719` and `profile.cljc:1485–1494`

I tested a filled rect and a group containing a scoped reference to that rect, with empty features, capabilities and combinations. Both gave the same results.

| Opacity | Layer 1 | Layer 2 |
| --- | --- | --- |
| `1` | admitted, no combinations | `:ok` |
| `1.0` | admitted, no combinations | `:mandatory-isolation-cannot-be-disabled` |
| `0.5` | `:combination-unsupported` | `:mandatory-isolation-cannot-be-disabled` |

Admission normalizes the World before projection. Lowering calls `world/node-combinations` on raw values, where JVM Clojure treats `(not= 1 1.0)` as true. Lowering `(world/normalize w)` succeeded for both failures. A standalone rect at `1.0` also regressed from `:ok` on the base to refusal with a features-only sink with empty features. Normalize full opacity before extracting combinations and test both numeric representations through both entry points. This is independent of the deferred `:normal` blend alias.

## P3 — Malformed capabilities activate the legacy shadow exception

At `profile.cljc:1549–1568`, invalid capability evidence becomes nil. Adding `:capabilities 42`, `false` or `{}` to the Round-3 legacy shadow sink produced `:ok` in every case, while `:capabilities #{}` correctly refused. Distinguish omitted evidence from malformed supplied evidence before applying the legacy exception.

## Round-3 replay

| Probe | Observed result |
| --- | --- |
| Rect clip with capabilities `#{:clip-rect}` | Both layers refused with empty combinations and with `#{:shadow}` |
| Opacity 0.5 with capabilities `#{:opacity-group :ui/isolation}` | Both layers refused with empty combinations and with `#{:shadow}` |
| Same rows with empty capabilities | Both refused missing combinations and accepted exact evidence. Legacy Layer 2 succeeded without either evidence field |
| Rich styling in combinations only | Both layers refused. Correct shadow evidence succeeded |
| Blur alone, without isolation, with opacity missing and then supplying `:opacity-group` | Success, mandatory isolation refusal, mandatory isolation refusal, success |
| Legacy shadow | Success. Explicit empty capabilities, combinations alone, independent gradient or dashed stroke all refused |
| Malformed clips under empty evidence | Scalar, circle, path and malformed rect returned `:unsupported-clip`. A valid rect proceeded to coverage |
| Scoped ownership | Six collision-prone IDs admitted and lowered. Mixed and wrapped contexts each accepted 12 local and refused 12 foreign lookups. Unscoped accepted 24. All 144 conflicting lookups returned `:child-root-mismatch` |

## Verification

- Independent JVM run of GUI semantics, GUI composition, UI and Yang dependency passed 49 tests and 2,280 assertions.
- Independent JVM run of profile, world, composer, media, WGPU raster and scene lowering passed 182 tests and 2,454 assertions.
- Separate JVM probes included in-memory loading of the base profile and UI for compatibility comparisons. No cross-host execution.
- Base-relative whitespace and native WGPU diff checks passed.

COMMIT SIGN-OFF: REJECT
