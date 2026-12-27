# Round 5 Lead System Architect review

Reviewed the four tracked changes on `feat/p4-r4-gui-l1-l2-wiring` against `f9a2075de`. All three Round-4 reproductions pass. One P2 coverage mismatch remains.

## P2 — Omitting combinations hides a valid outlined-text descriptor

At `src/cljc/dao/postgraphics/profile.cljc:1550–1558`, the omitted-combinations branch returns the result of the feature check for `:text/outlined` before it can check the supplied descriptor. With explicit combinations, line 1538 accepts the same descriptor. The tests at `test/dao/postgraphics/gui_semantics_test.cljc:579–586,604–606` supply an empty combination set for both positive cases.

I used a single scoped paragraph with a shaped “A”, a resolved font, a black one-pixel outline, no combination requirements and default refusal. The profile declares `:capabilities #{:text/outlined}` and `:features {:text/shaping :required}`. The following sink reproduces the failure.

```clojure
{:sink :display/x
 :features #{:text/shaping}
 :capabilities #{:text/outlined}
 :resolved #{:font/ui}
 :ordering #{:painter}
 :output-spaces #{:linear-srgb}}
```

| Sink change | world/admission | world/sink-coverage | ui/lower-ui-node, World and paragraph |
| --- | --- | --- | --- |
| None | :admitted | :covered | :effect-unsupported |
| Add `:combinations #{}` | :admitted | :covered | :ok |
| Add `:combinations nil` | :admitted | :covered | :ok |
| Add `:text/outlined` to features only, retaining the descriptor | :admitted | :covered | :ok |

A sink proving the exact projection must be able to lower this paragraph without duplicating the descriptor in features or adding an unrelated field. Remove the early outlined-text branch so the semantic descriptor check runs. The outer feature path already covers feature evidence. Test both evidence forms with combinations omitted and empty, plus a negative control with neither form, through coverage and lowering.

## Independent JVM verification

- Dashed strokes and linear gradients refused misplaced and absent rich styling at both layers and succeeded with exact capabilities. Blur with isolation refused misplaced and absent blur support and succeeded with the feature. Direct lowering also passed the omitted-combinations variants.
- Standalone rectangles and scoped Worlds with rectangle and group roots agreed for 1 and 1.0. Partial opacity 0.5, both signed floating zeros and 0.9999999999999999 required opacity-group and succeeded with exact evidence. Empty legacy features accepted full opacity and refused the others.
- Legacy shadow succeeded with both evidence fields absent. Supplying 42, false, an empty map, nil, :all, a string or an empty set in either field refused. Independent gradient and dash requirements still refused.
- Replayed clip and opacity combination placement, exact shadow evidence, blur isolation, malformed clips and scoped ownership. Six collision-prone IDs admitted and lowered. Mixed and wrapped contexts each accepted 12 local and refused 12 foreign lookups. Unscoped lookup accepted 24. All 144 conflicting lookups refused with :child-root-mismatch.
- GUI semantics, GUI composition, UI and Yang dependency passed 50 tests and 2,396 assertions. Profile, world, composer, media, WGPU raster and scene lowering passed 182 tests and 2,454 assertions. Both runs had zero failures and errors. No cross-host execution.
- Base-relative whitespace and native WGPU diff checks passed.

COMMIT SIGN-OFF: REJECT
