Completed-GMT: 2026-12-26 04:48:21 GMT  
Completed-Local: 2026-12-26 11:48:21 Asia/Ho_Chi_Minh

## Round-2 findings

| Severity | File:line | Finding |
|---|---|---|
| **P1** | `profile.cljc:1401–1407`, `ui.cljc:1250–1263` | **Admission remains bypassable.** `:features nil` is accepted for ordinary nodes. Explicit context `:space` overwrites the resolved profile default before compatibility checking. Both reproduced. |
| **P1** | `ui.cljc:1694–1697` | **Backdrop capture uses local coordinates.** A translation of `[50 20]` leaves capture bounds at `[0 0 10 10]`. Adding the corresponding translated clip incorrectly produces `:backdrop-prefix-invalid`. Transform bounds before intersecting device-space clips. |
| **P1** | `ui.cljc:1873–1892` | **Raw callback violates the architectural invariant.** `(shaper node context)` executes an arbitrary function supplied through context. Require immutable shaping evidence produced upstream. |
| **P1** | `ui.cljc:1843–1870`, `1932–1944`, `1993–1996` | **Malformed shaping evidence passes validation.** A one-character paragraph accepted cluster 99, run 99 and caret 100. A negative run index threw `IndexOutOfBoundsException`. Validate cross-references, logical bounds and pinned identity before lowering. |
| **P1** | `ui.cljc:1475–1484` | **Gradient rendering loses coverage and interior colors.** A centered red-to-blue radial gradient over a 100×100 rectangle produced exclusively opaque blue vertices. Replacing vertex alpha also destroys antialias coverage. |
| **P1** | `ui.cljc:2254–2259`, `2272–2278` | **Clip silently disappears.** A declared rectangular clip without `:surface-extent` returns `:ok` with `:clip-bounds nil`. Rounded clips also lose their radii. Preserve clip semantics or refuse. |
| **P2** | `ui.cljc:2338–2355` | **Portal dependency identity remains incomplete.** With explicit content revision, changing the parent prefix view or generation produces identical isolation keys. Both collisions reproduced. |
| **P2** | `gui_composition_test.cljc:67–94` | **Parity coverage remains limited.** The independent evaluator reads the first fill vertex and ignores masks, gradient sampling, shadows and backdrop passes. It cannot detect the reproduced rendering defects. |

## Fixes verified

- Wrong-root backdrop refusal and nested non-isolated prefix revision propagation.
- Required-feature refusal, missing-sink refusal and ordinary output-space mismatch detection.
- Affine group transform composition, rectangular clip propagation with supplied extent, and layer-blur plan emission.
- Non-isolated CPU compositing correction and independent solid-fill blend evaluation.
- Homogeneous near-plane clipping before division.
- Bounded Gaussian sigma and oversized-sigma refusal.
- Explicit color conversion functions and unsupported-paint refusal.
- Native ABI unchanged and reader conditional ordering preserved.

**Verification:** Independently reran both focused JVM namespaces — 15 tests, 429 assertions, zero failures or errors. The reported broader 151-test suite was not independently rerun. No files edited.

COMMIT SIGN-OFF: REJECT