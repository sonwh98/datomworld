# Independent adversarial review — `wgsl-4`

**7 findings — 3 P1, 4 P2.** No P0 findings.

I accepted the supplied green results for all four runtimes and clj-kondo. Additional read-only CLJ probes reproduced several failures outside the existing test coverage.

## P1 — Blocking findings

### 1. Surface rendering bypasses caller-supplied governance

**File:** `src/cljc/yang/postgraphics/software.cljc:754–761,869–874`

`render-visual-surface` discards caller-supplied admission limits and approval pins when constructing `surface-opts`. Layer options can also override `:expected-stage`.

Confirmed experimentally with `heat-ramp-def`:

| Input | Direct preparation | Surface rendering |
|---|---|---|
| Invalid approval pin | `:unapproved-specialization` | `:ok` |
| `{:limits {:max-nodes 1}}` | `:admission-refused` | `:ok` |
| Compute shader with layer override `{:expected-stage :compute}` | — | `:ok` |

This violates §1.4. Local re-admission occurs, but the renderer can discard the governing policy.

Preserve locally supplied governance options across layers and enforce the fragment stage after merging layer options.

### 2. Software texture sampling disagrees with WebGPU texel centers

**File:** `src/cljc/yang/postgraphics/shade.cljc:346–356,397–405,496–514`

`make-texture-sampler` uses the legacy mesh sampler, whose normalized coordinate mapping is `u × (width − 1)`. The existing WebGPU-compatible sampler uses `u × width − 0.5`.

A 2×1 black/white texture sampled at `(0.25, 0.5)` with explicit LOD 0 produced:

| Sampler | RGBA |
|---|---|
| New software UAST sampler | `[0.25 0.25 0.25 1.0]` |
| WebGPU-compatible `sample-texture-2d` | `[0.0 0.0 0.0 1.0]` |

The discrepancy exceeds §7.1 visual tolerance substantially. The constant-color fixture at `test/yang/postgraphics/software_test.cljc:677–721` masks this error.

Preserve legacy scene sampling while implementing WebGPU-compatible coordinate and filtering semantics for UAST samplers.

### 3. Runtime bindings are insufficiently validated

**File:** `src/cljc/yang/postgraphics/software.cljc:490–527,690–693,1014–1040`  
**Related:** `src/cljc/yang/postgraphics/shade.cljc:318–343`

Texture descriptors reach sampling without validating dimensions, storage length, mip levels or declared format. A 2×1 texture with an empty RGBA vector raised an uncaught `IndexOutOfBoundsException`.

Visual compute also accepts varying values for declared uniform parameters. Supplying `:sim/dt [0.0 1.0]` through `:element-params` returned `:ok` with different per-element results, despite `:sim/dt` being declared uniform.

Both violate §1.4 runtime binding requirements. Validate texture and field storage and enforce uniformity before evaluation.

## P2 — Required corrections

### 4. Derivation provenance can lose or misidentify the source

**File:** `src/cljc/yang/postgraphics/software.cljc:246–251,280,445–452,470–479,638–645,674–684`

Two reproduced defects undermine §5.2:

- Preparing a raw definition and subsequently evaluating the prepared program produces a different Stage-1 source derivation. Re-admission reconstructs a synthetic definition using `:software/re-admitted`.
- An unrelated canonical content address supplied as `:parent` is accepted without checking equality against the Stage-1 record address.

Both records can individually pass schema validation while their provenance chain is incorrect.

Preserve the original validated source derivation during prepared-program reuse and verify the parent address against that record.

### 5. Exact execution can report an incorrect backend or execute an unsupported kernel

**File:** `src/cljc/yang/postgraphics/software.cljc:1093–1095,1130–1149,1161–1165`

With both GPU availability and exact parity enabled, the function returned `:backend :wgpu` and `:exact-gpu-verified`, although it unconditionally computed every tick through `engine/advect-step-cpu`.

Changing the requested kernel to `:hash/other` also returned successful advect results.

The software runner should accurately report CPU execution and refuse unsupported kernels. It should never publish CPU-generated results as completed GPU work.

### 6. Malformed inputs can escape structured refusal

**File:** `src/cljc/yang/postgraphics/software.cljc:430,674–685,844–848`

Additional CLJ probes reproduced:

- A prepared-program envelope containing `{:prepared-opts {:features 42}}` raises `IllegalArgumentException`.
- Surface dimensions `4294967296 × 4294967296` raise `ArithmeticException` during pixel-budget multiplication.

The source graph's bounded walk does not protect prepared options. Validate option shapes before reuse and check dimensions with overflow-safe arithmetic.

### 7. Cross-backend visual parity remains unverified

**File:** `test/yang/postgraphics/software_test.cljc:422–470,505–532,603–625`  
**Specification:** `docs/design/yang.postgraphics.wgsl.md:481`

The visual parity tests compare software evaluation against the same `uast/evaluate` implementation it invokes internally. They establish wrapper consistency.

The §10 acceptance gate additionally requires empirical comparison against native `dao.nao.wgpu` and Chrome WebGPU. The reviewed tests and supplied verification results do not establish that comparison. The texture-coordinate discrepancy demonstrates why independent backend fixtures matter.

## Confirmed correct

- **Layer isolation:** Both new namespaces avoid direct WGPU dependencies. `dao.postgraphics.raster` retains zero upward Yang dependencies.
- **Scene extraction:** Existing public entry points and arities are preserved. No numerical regression was identified in the extracted lighting and transfer formulas.
- **Admission:** Raw WGSL, WGSL EDN, tampered graph digests, stale uniformity proofs and sorted or excessively nested source collections receive defensive checks.
- **Derivative policy:** The static traversal covers all expression child positions and every function body, including transitive helper invocations.
- **Frame atomicity:** Pixel evaluation completes before sink invocation. Static and mid-frame evaluation refusals produce zero `:put-pixel!` writes.
- **Software derivation schema:** Stage-2 records specify `:software` and omit `:wgsl-hash`.
- **Color compositing:** The straight and premultiplied source-over formulas operate in linear light, with final transfer applied after compositing.
- **Exact CPU fallback:** When exact GPU parity is unavailable, backend selection occurs before tick 0 and arithmetic remains owned by `dao.engine`.

No tracked files were modified.

VERDICT: CHANGES REQUESTED