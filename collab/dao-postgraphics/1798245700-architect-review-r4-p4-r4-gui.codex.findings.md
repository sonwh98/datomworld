Completed-GMT: 2026-12-26 05:07:32 GMT  
Completed-Local: 2026-12-26 12:07:32 Asia/Ho_Chi_Minh

## Round-4 findings

| Severity | File:line | Finding |
|---|---|---|
| **P1** | `ui.cljc:1009,2325,2378` | **Projective lowering still throws.** Direct `lower-backdrop` succeeds, but the same valid projective matrix through `lower-ui-node` throws an affine-validation exception. Projective rounded clips also throw. |
| **P1** | `ui.cljc:1525–1544,1561–1571` | **Gradient interpolation ignores the declared color space.** Stops are converted before interpolation. An sRGB black-to-white gradient evaluated at its midpoint in linear sRGB produced `0.5` instead of `0.214041`. |
| **P2** | `gui_composition_test.cljc:317–331,392–404` | **Backdrop evaluator loses spatial prefix information inside groups.** A direct Gaussian backdrop produced `[0.5998 0 0.4002 1]`. Wrapping it in a non-isolated pass-through group produced `[1 0 0 1]`. This leaves composition parity unverified. |

## Verified fixes

- Malformed glyph evidence returns structured refusal.
- Missing output-space evidence is rejected.
- Untagged solid colors respect the profile default.
- Rounded geometry survives surface scissoring.
- Off-center radial gradients evaluate correctly at the focal point.
- Shadow evaluation performs spatial Gaussian convolution.

## Independent verification

- Requested Clojure command completed successfully — **15 tests, 548 assertions, 0 failures, 0 errors**.
- Inspected the diff against `cc1771b37` and both untracked test files.
- `native/jolt-wgpu/` has no tracked or untracked changes.
- Reader conditional ordering remains correct.
- No source files edited.

The remaining projective and interpolation defects prevent D3 completion.

COMMIT SIGN-OFF: REJECT