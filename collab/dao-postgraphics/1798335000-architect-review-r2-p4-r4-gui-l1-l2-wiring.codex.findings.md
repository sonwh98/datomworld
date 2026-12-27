# Round 2 Lead System Architect review

Reviewed the four tracked changes on `feat/p4-r4-gui-l1-l2-wiring` against `f9a2075de`. All original reproductions now pass. Two P2 findings remain open under additional inputs. No P0 or P1 found.

## P2 — Explicit combination evidence can still be bypassed

In `profile.cljc:1451–1457` the default feature for a combination is `:ui/isolation`. In `ui.cljc:2102–2120` the request drops clip combinations altogether. With an empty capability set, painter ordering, linear-sRGB output and no fallback, I compared `world/admission` and `ui/lower-ui-node` on the same scoped Worlds and sinks.

| Input | Sink features and combinations | Layer 1 | Layer 2 |
| --- | --- | --- | --- |
| Filled rect with opacity 0.5 | `#{:ui/isolation}` and `#{:shadow}` | Refused, missing `:opacity-group` | `:ok` |
| Group with `:clip [:rect [0 0 10 10]]` and one rect child | Both empty sets | Refused, missing `:clip-rect` | `:ok` |

Require exact membership when the sink supplies a combination set, including an explicitly empty set. Preserve the legacy features-only path for sinks omitting that evidence. Include clip combinations in the request and check them independently of isolation. Test the two cases above with and without the exact evidence.

## P2 — Scoped lookup can lose an available root or misread a legal ID

In `ui.cljc:3354–3365`, the bare table branch ignores the owning World in the same context. Given World `w` rooted at `:root/a` with rect `:x`, adding `:nodes (:nodes w)` to a context already containing `:world w` changes the answer for `[:root/b :x]` from `:child-root-mismatch` to `{:status :ok :id :x}`. A group containing that reference also returns `:ok`.

The first branch also treats any table with a key named `:nodes` as a World. I scoped two valid rect roots with IDs `:x` and `:nodes`. Layer 1 admitted the World. Whole-World lowering returned `:invalid-node`, although looking up `:x` through `:world` succeeded. Whole-World lowering passes the bare table at `ui.cljc:3830–3835`.

Discriminate the World wrapper by its structure and preserve the owning root when both inputs are present. Refuse conflicting ownership. Retain ID-only lookup for genuinely unscoped tables. Add direct, nested and whole-World regressions.

## Round 1 and derivation checks

- The original shadow without rich styling and opacity with only a shadow combination both refused at both layers. Multiply with exact evidence was covered and lowered successfully.
- A foreign reference with only the owning World supplied refused with `:child-root-mismatch`. The mixed context above remains open.
- Conic fill with dashed stroke and missing rich styling returned `:unsupported-paint`. Paint precedence is closed.
- Authorized shadow removal returned only the shadow downgrade. Independent dashed stroke still refused without rich styling. Opacity still required its own combination. Joint shadow and backdrop removal returned both authorized downgrades.
- The five prior failures at `gui_composition_test.cljc:614–615,2036–2037,2039` are gone. The test diff is additive, including new capability evidence on the shared full sink. Passing suites alone do not establish parity across sink configurations.

## Separate Layer 1 follow-up

Confirmed a pre-existing alias defect in `world.cljc:2003`. With no blend combination, admission refused `:normal` while lowering succeeded. Explicit `:source-over` passed both checks. The profile defines the two as aliases. Fix the projection in a separate Layer 1 change by excluding the normal alias from combination requests while retaining unknown modes for validation. Add a parity test for both spellings. This issue alone does not block this change.

## Independent verification

| JVM suites or check | Result |
| --- | --- |
| GUI semantics, GUI composition, UI, Yang dependency | 47 tests, 2,024 assertions, zero failures or errors |
| Profile, World, WGPU | 104 tests, 1,941 assertions, zero failures or errors |
| Base-relative whitespace check and native WGPU diff | Both exit 0 |

Execution was JVM-only. Cross-host digest behavior remains unverified. Only this report was written.

COMMIT SIGN-OFF: REJECT
