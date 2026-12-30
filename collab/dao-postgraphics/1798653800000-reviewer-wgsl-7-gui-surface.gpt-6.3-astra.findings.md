## Review findings

**Seven defects found — five P1 and two P2.** All emitted shader types passed external compilation, but GPU execution exposed parity and dispatch failures.

### P1 — Blocking defects

1. **Compute count bypass breaks SDR parity.** [surface.cljc:1087–1089](src/cljc/yang/postgraphics/surface.cljc#L1087), [1161–1162](src/cljc/yang/postgraphics/surface.cljc#L1161)  
   Set the fixture’s width range to `[1 4]` and supply `:count-param :heat/width` for a 2×2 surface. Both peers return `:ok`. Chrome renders only two pixels, while software renders four. The count parameter is also absent from the sealed payload.  
   **Fix:** Derive the bound exclusively from pixel dimensions, or seal and verify that the supplied count equals the pixel count on both peers.

2. **Previous-buffer substitution violates field custody.** [surface.cljc:1182–1193](src/cljc/yang/postgraphics/surface.cljc#L1182)  
   Supply the tick-7 buffer from `:field/compute-heatmap` when evaluating `:other` at tick 8 with the same owner. The result returns `:ok`, reports `[:other 8]`, and contains a buffer sealed as `[:field/compute-heatmap 8]`. Dimensions and encoding can similarly be inherited incorrectly.  
   **Fix:** Verify predecessor field, owner, dimensions, encoding and revision continuity before advancing the buffer.

3. **Transparent fragment colors diverge across peers.** [surface.cljc:525–541](src/cljc/yang/postgraphics/surface.cljc#L525)  
   Change the fragment fixture’s alpha literal from `0.75` to `0.0`. Chrome returns `[64 64 128 0]` for the first pixel. Software returns `[0 0 0 0]`. The software composition step discards straight-alpha RGB, exceeding the §9 strict tolerance.  
   **Fix:** Preserve straight-alpha output during single-shader software realization or establish identical transparent-color canonicalization on both peers.

4. **Presented-hit correlation accepts stale revisions.** [surface.cljc:1626–1646](src/cljc/yang/postgraphics/surface.cljc#L1626)  
   Publish tick 8 while retaining tick 7. A hit carrying tick 7 and its valid seal still returns `:ok` without a lease. Omitting both presentation identifiers also succeeds.  
   **Fix:** Require explicit presentation evidence and check it against authoritative custody. Permit historical presentation only through an explicitly validated lease contract.

5. **The negative GUI contract admits WGSL EDN.** [yang/gui.cljc:2248–2257](src/cljc/yang/gui.cljc#L2248), [surface_wgsl7_test.cljc:62–66](test/yang/postgraphics/surface_wgsl7_test.cljc#L62)  
   Insert `:wgsl-edn [:wgsl/module]` into `:surface/data`. Compilation returns zero diagnostics and preserves the WGSL EDN in the semantic region. This is a pre-existing boundary gap missed by the new acceptance audit.  
   **Fix:** Extend recursive realization-field rejection and add regression coverage for WGSL EDN and associated GPU realization keys.

### P2 — Additional defects

6. **Fragment semantic manifest stage is unchecked.** [surface.cljc:353–357](src/cljc/yang/postgraphics/surface.cljc#L353)  
   Set the fragment semantic manifest’s stage to `:compute`, recompute its legitimate pins and reseal. Both fragment peers return `:ok`.  
   **Fix:** Require any declared semantic stage to match `:fragment`, mirroring compute admission.

7. **Dispatch exceeds WebGPU device limits.** [surface.cljc:945–958](src/cljc/yang/postgraphics/surface.cljc#L945)  
   A 256×256 surface with workgroup `[1 1 1]` and index range `[0 65535]` returns `:ok` with dispatch `[65536 1 1]`. Chrome rejects execution because its per-dimension limit is 65,535.  
   **Fix:** Validate dispatch against target limits or implement bounded multidimensional dispatch with correct index reconstruction.

## External GPU validation

I extracted and validated **11 emitted WGSL variants** using Naga 31.0.1 and Chrome 159 WebGPU on Metal.

| Shader family | Naga | Chrome compilation |
|---|---|---|
| Fragment surface, including no-UV and transparent variants | PASS | PASS |
| Pixel-buffer blit | PASS | PASS |
| Compute kernels, including workgroup and count variants | PASS | PASS |
| Compute presentation, linear and sRGB | PASS | PASS |

Chrome `createShaderModule` and `getCompilationInfo` returned zero compilation diagnostics. Actual GPU readback matched the baseline linear and sRGB software fixtures byte-for-byte. The adversarial cases above exposed failures beyond compilation and mock replay.

## Remaining checks

- **Passed:** Zero raw WGSL templates or WGSL string concatenation in `surface.cljc`.
- **Passed:** Stage-2 provenance, derivative preflight, ordinary approval-pin rejection, workgroup bounds, lease pinning, retirement and delayed-reader recovery on covered paths.
- **Passed:** No changes to `dao.gui` or `dao.nao.wgpu` host ABI, and no new upward dependencies.
- **Verification scope:** Accepted the supplied four-runtime and lint results. Independent probes ran on JVM and Chrome WebGPU. Native `dao.nao.wgpu` execution was not independently exercised.

Repository status remained unchanged throughout the review. No tracked files were modified.

VERDICT: CHANGES REQUESTED