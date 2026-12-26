Completed-GMT: 2026-12-26 05:14:56 GMT  
Completed-Local: 2026-12-26 12:14:56 Asia/Ho_Chi_Minh

## Round-5 findings

All three original Round-4 counterexamples now pass. Independent probes uncovered remaining semantic defects.

| Severity | File:line | Finding |
|---|---|---|
| **P1** | `ui.cljc:2575–2582` | **Projective clip bleed.** Rounded clips retain an axis-aligned bounding rectangle and uniformly scaled radii. Under `w = 1 + 0.01y`, pixel `[85 30]` incorrectly renders red despite mapping outside the original clip. |
| **P1** | `ui.cljc:1725–1733,1785–1797` | **Projective gradient distortion.** A transformed linear gradient's local midpoint evaluates to `0.666667` instead of `0.5`. Projected endpoints alone cannot preserve perspective-correct interpolation. |
| **P1** | `ui.cljc:1761,1770` | **Gradient source-space regression.** Untagged constant gray `0.5` under a linear-sRGB profile with explicit sRGB interpolation becomes `0.214041`. Resolve untagged stops from the profile default before converting into interpolation space. |
| **P2** | `ui.cljc:1492–1496,2511` | **Behind-plane refusal incomplete.** A fully behind-plane rectangle returns `:ok` with empty vertices. Glyphs with failed projections are silently skipped. This contradicts the reported structured-refusal behavior. |

## Independent verification

- Requested Clojure command passed **15 tests, 571 assertions, 0 failures, 0 errors**.
- Original projective backdrop lowering completes successfully.
- sRGB black-to-white midpoint correctly produces `0.21404114`.
- Direct and pass-through Gaussian backdrop evaluations both produce `[0.599838 0 0.400162 1]`.
- Diff against `cc1771b37` inspected, including both untracked test files.
- `native/jolt-wgpu/` remains untouched. Reader conditional ordering is correct.
- No source files edited.

COMMIT SIGN-OFF: REJECT