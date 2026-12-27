# R9 continuation — Round 5 P2 resolved

Branch `feat/p4-r4-gui-l1-l2-wiring`, baseline `f9a2075de`.

The interrupted edit in `profile.cljc` had already removed the early `:text/outlined` feature check. When the sink omits `:combinations`, `layer1-effect-covered?` now reaches the semantic descriptor check. The outer `effect-covered?` accepts feature evidence. No further production edits were needed.

## Regression results

Extended `gui_semantics_test.cljc` and added a scoped paragraph test in `gui_composition_test.cljc`. The paragraph uses shaped “A”, resolved `:font/ui`, a black one-pixel outline, required shaping and default refusal. Its projection requests only the outlined-text descriptor and no combinations.

The results below held with `:combinations` omitted, set to `#{}` and set to `nil`.

| Outline evidence | GUI effect coverage | World lowering | Paragraph lowering |
| --- | --- | --- | --- |
| Capability only | `:covered` | `:ok` | `:ok` |
| Feature only | `:covered` | `:ok` | `:ok` |
| Neither | `:refused` | `:effect-unsupported` | `:effect-unsupported` |

The review's capability-only sink also passed World admission and World sink coverage in all three variants. Without either form, World sink coverage refused and both lowering diagnostics identified only `:text/outlined`. The feature-only assertions exercise the GUI dual role. World projection coverage checks descriptors in `:capabilities`.

## Verification

- `clojure -M:test -n dao.postgraphics.gui-semantics-test -n yang.postgraphics.wgpu.gui-composition-test -n yang.postgraphics.wgpu.ui-test -n yang.postgraphics.dependency-test` ran 51 tests containing 2447 assertions. 0 failures, 0 errors.
- `clojure -M:kondo --lint` on the four requested files reported 0 errors, 0 warnings.
- `mise exec -- cljstyle check` on the same files exited 0. Mise reported sandbox cache-write warnings for Android SDK and Chez Scheme.
- `git diff --check` exited 0.
- `git diff --exit-code f9a2075de -- native/jolt-wgpu/` exited 0.

JVM verification only. No commit, merge or push.
