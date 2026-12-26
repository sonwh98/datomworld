Completed-GMT: 2026-12-26 04:58:03 GMT  
Completed-Local: 2026-12-26 11:58:03 Asia/Ho_Chi_Minh

## Round-3 findings

| Severity | File:line | Finding |
|---|---|---|
| **P1** | `ui.cljc:1337–1344`, `1732–1738` | **Projective backdrop capture throws.** Affine translations are fixed, but a valid invertible projective matrix raises a 2D-affine validation exception. Use homogeneous projection or return a structured refusal. |
| **P1** | `ui.cljc:1901–1904` | **Malformed shaping evidence still throws.** `:glyphs [42]` invokes `contains?` before `map?`, producing a host exception. Validate the element type first. |
| **P1** | `ui.cljc:1494–1495` | **Profile color semantics remain incorrect under override.** Untagged sRGB `0.5` lowered into linear sRGB remained `0.5` instead of approximately `0.214`. Resolve source colors against the profile default before conversion. |
| **P1** | `ui.cljc:2284–2287`, `2433–2436` | **Rounded clipping changes geometry.** Surface intersection replaces the original rounded rectangle's bounds. For `[-20 0 100 100]` with radius `20`, pixel `[1 1]` changes from covered to transparent when a surface extent is supplied. Preserve original geometry separately from scissor bounds. |
| **P1** | `ui.cljc:1389–1408`, `gui_composition_test.cljc:106–126` | **Off-center radial gradients ignore focal position.** Both samplers use center distance. A red-to-blue gradient evaluated at its declared focal point returned purple `[0.5 0 0.5 1]`. |
| **P2** | `profile.cljc:1419–1435` | Missing output-space evidence remains accepted when the supplied view lacks a target space. Direct `gui-effect-coverage` returned `:covered` with only `{:features #{}}`. |
| **P2** | `gui_composition_test.cljc:191–228` | **Independent evaluator remains incomplete.** Backdrop and shadow evaluation reduces normalized Gaussian weights to their sum. Bounding-box coverage cannot detect incorrect blur distributions or inner-shadow geometry. |

## Eight-fix verification

| Fix | Verdict |
|---|---|
| 1. Admission bypasses | Partial |
| 2. Device-space backdrop bounds | Partial |
| 3. Raw callback prohibition | **Pass** |
| 4. Shaping cross-references | Partial — specified index bounds fixed |
| 5. Gradient interior and AA coverage | Partial — centered gradient and coverage multiplication fixed |
| 6. Clip preservation | Partial |
| 7. Portal dependency identity | **Pass** |
| 8. Independent evaluator | Partial |

**Verification:** Independently reran the two focused JVM namespaces — 15 tests, 488 assertions, zero failures or errors. Additional probes reproduced the findings above. The broader reported 151-test suite was not independently rerun.

Read-only review completed. No files modified.

COMMIT SIGN-OFF: REJECT