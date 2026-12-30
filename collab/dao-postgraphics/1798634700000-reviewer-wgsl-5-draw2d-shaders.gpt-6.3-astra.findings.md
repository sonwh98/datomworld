## Independent review — `wgsl-5`

**No P0, P1, P2, or P3 findings.**

### External GPU validation

| Target | Premultiply | Naga 31.0.1 | Chrome WebGPU |
|---|---|---|---|
| `:linear` | true | PASS | PASS |
| `:linear` | false | PASS | PASS |
| `:srgb-target` | true | PASS | PASS |
| `:srgb-target` | false | PASS | PASS |
| `:srgb-unorm` | true | PASS | PASS |
| `:srgb-unorm` | false | PASS | PASS |

**Zero errors and zero warnings** across all six variants in both validators. Chrome 159.0.8154.113 used a non-fallback Apple Metal 3 adapter.

### Review findings

- **Semantic equivalence:** All six emitted shaders compared against `master@3940cdbea`. No mathematical or control-flow regressions.
- **ABI:** Naga independently confirmed all required buffer sizes and field offsets, including the 48-byte `Instances` header.
- **Shader interfaces:** All five bindings, twelve entry points, locations and built-ins preserved.
- **sRGB:** Chebyshev helpers emitted exactly once in dependency order, with zero `pow(` calls.
- **Scope:** Zero raw WGSL templates. Only `ui` and `ui-straight` fixture hashes changed. The canonical parenthesis assertion update is correct.
- **Portability:** Accepted the supplied green four-runtime and clj-kondo results. All six independently generated hashes matched their pins.

The separate Workload A cross-backend pixel-parity gate in [§10](docs/design/yang.postgraphics.wgsl.md#L482) was not independently rerun in this shader review.

No tracked files were modified.

VERDICT: APPROVED