Completed-GMT: 2026-12-21 19:40:00 GMT
Completed-Local: 2026-12-22 02:40:00 +0700
Coding-Agent: agy
Model: Gemini 4 Neon (High)

# HDR Tier-3 & Post-Tonemap Calibration Experiment Package — Complete Execution Design

> **STATUS: RESEARCH / EXPERIMENTAL DESIGN ONLY — PINS NOTHING.**
> `docs/design/dao.postgraphics.v11.md` §9 (V:532) prohibits Tier-3 (multipass HDR effects, bloom, iterative/threshold filters) and post-tone-map parity runs until a post-U7 (P4) amendment pins empirically calibrated bounds. Per Architect Ruling 2 (`1797725200000`, Blocks T3-1..T3-5), **no numeric Tier-3 or post-tone-map bound is pinned here**. Every prospective gate threshold in this document is explicitly represented as `⟨TBD: from Exp n⟩` or `⟨TBD: pin at amendment time⟩`. Parameter grids inside Experiments 1–4 are *experimental sweep inputs*, never normative limits.

---

## 0. Provenance, Scope & Grounded Invariants

### 0.1 Authoritative Inputs & Repo Traceability
- **Normative Tier 0–2 HDR specification**: `docs/design/dao.postgraphics.v11.md` §3.3 (media colour facts) and §9 (V:505 skipped-platform rule, V:525 workload/probe definitions, V:532 HDR parity tiers).
- **Ratified colour-facts schema**: `test/fixtures/postgraphics/v11/p3/video/media/colour-facts.edn` (BT.709 linear working primaries, premultiplied alpha, `1.0 = 203 nits`, `[:bt2020 :bt709]` conversion matrix, exact ST 2084 PQ and BT.2100 HLG constants, Tier 0–2 tolerance block).
- **Architect plan-of-record (T3-1..T3-5)**: `collab/dao-postgraphics/1797725200000-architect-three-return-disposition.qwen4-max.findings.md` Block 2.
- **Prior calibration pre-research**: `collab/dao-postgraphics/1797723000001-gemini-desktop-hdr-tier3-calibration.gemini-4-neon.findings.md` *(note: prompt referred to timestamp `1797721600000`; on disk, `1797721600000-gemini-desktop-hdr-tolerances.gemini-4-neon.findings.md` holds the Tier 0–2 HDR tolerances study and `1797723000001-gemini-desktop-hdr-tier3-calibration.gemini-4-neon.findings.md` holds the Tier-3 calibration pre-research — both are read and reconciled here)*.
- **Existing replay & batch-ABI substrate**:
  - `native/jolt-wgpu/src/batch/flat.rs:160` (`"rgba16float" => 3`) and `src/cljs/dao/postgraphics/web/pipeline.cljs:79` (`:rgba16f {:code 3, :gpu "rgba16float", :bytes-per-pixel 8, :encode :linear, :blendable? true, :filterable? true}`) — confirms V:532's statement that `:rgba16float` readback is already in the portable vocabulary with zero host ABI additions.
  - `native/jolt-wgpu/src/batch/decode.rs:780-828` — texture readback (`source = 1`, `format ∈ 1..=12`, covering `rgba16float = 3`) and buffer readback (`source = 2`, `format = 0`, enabling fp32 storage-buffer diagnostic arms without ABI changes).
  - `native/jolt-wgpu/README.md:60` — **16 MiB single-readback record ceiling** (constrains RGBA16F capture extent: at 8 B/px, `512×512 = 2 MiB` and `1024×1024 = 8 MiB`, both well within the 16 MiB cap).
  - `tools/p3-replay.py:58-250` — existing lane runner (`metal`, `vulkan`, `chrome`, `jolt`, `warp`), host fingerprinting (`same_hardware`), `metrics(..., mask=None)` with non-overlapping clipped 32×32 tiles, and `judge()`. Currently `native_one()` (`tools/p3-replay.py:165`) enforces `fmt == 1` (4-Bpp `rgba8unorm`); lifting this to accept `fmt == 3` (8-Bpp `rgba16float`) is part of the V:532 fp16 plumbing prerequisite below.
  - `collab/dao-postgraphics/1797727600000-engineer-kraken-d3d12-parity.gpt-6.2-sol.findings.md` — records Kraken as WARP-scoped (`Microsoft Basic Render Driver / Dx12`); hardware D3D12 parity remains provisioned-or-OPEN per owner item 3 / V:505.

### 0.2 Already-Pinned Tier 0–2 Machinery Reused Verbatim
Nothing below is changed by Experiments 1–4; every experiment inherits these exact invariants:
1. **Working space & capture buffer**: Scene-referred linear light, IEEE 754 `binary16` (`RGBA16F`, wire format code `3`), BT.709 working primaries, premultiplied alpha, **`1.0 = 203 nits` reference white** (ITU-R BT.2408-9). Anchoring `1.0 = 10,000 nits` in fp16 is **forbidden** (subnormal collapse below `~0.61 nits`).
2. **Oracle rounding contract**: CPU oracle evaluates all declared transfers and operations in IEEE 754 `binary64`, rounds **once** to `binary16` (round-to-nearest-even, RNE) before diffing, and evaluates the comparison metric in `binary32` or wider (`binary64` recommended in Python/Clojure comparator).
3. **Per-pixel and spatial metric**:
   - Per-channel absolute error: $e_c(p) = |\text{cand}_c(p) - \text{ref}_c(p)|$ for $c \in \{R, G, B\}$ (alpha checked separately on premultiplied/composited probes).
   - Per-pixel max error: $d(p) = \max_{c \in \{R,G,B\}} e_c(p)$.
   - Per-pixel pass predicate (V:532): channel $c$ passes iff $e_c(p) \le \text{abs} + \text{rel} \cdot |\text{ref}_c(p)|$; pixel $p$ is an **outlier** iff $\exists c \in \{R, G, B\}$ failing this bound.
   - Diagnostic excess ratio (non-gating helper computed during calibration):
     $$r(p; \text{abs}, \text{rel}) = \max_{c \in \{R,G,B\}} \frac{e_c(p)}{\text{abs} + \text{rel} \cdot |\text{ref}_c(p)|}$$
     so $p$ is an outlier iff $r(p) > 1$. Recording the empirical empirical CDF of $(e_c(p), |\text{ref}_c(p)|)$ directly solves for candidate $(\text{abs}, \text{rel}, F)$ tuples without re-rendering.
   - Spatial tiling: non-overlapping `32×32` tiles (edge tiles clipped); tile mean $\bar{d}_{\text{tile}} \le T$; tile outlier fraction $\le 4F$.
4. **Pinned Tier 0–2 reference bounds** (used in Tier-3 dual-stage per-pass isolation per T3-1):
   - **Strict / Tier 0** (flat fills, clear/copy/blit, affine PQ/HLG decode): `abs = 1e-6`, `rel = 0.001` (~1 fp16 ULP), `F = 0%`.
   - **Tier 1** (pointwise shader math, colour matrix, PQ/HLG encode): `abs = 1e-4` (~0.02 nits), `rel = 0.002`, `F = 0%`.
   - **Tier 2** (textured 3D, filtering, mipmaps, blending): `abs = 2e-4` (~0.04 nits), `rel = 0.005`, `F = 0.2%`, `T = 0.002` (tile outlier cap `4F = 0.8%`).
5. **Secondary PQ 10-bit output gate** (when a run emits PQ delivery): exact ST 2084 encode in fp32 (no fast-`pow`), full-range `[0..1023]`, dithering OFF, RGB 4:4:4; flat/exact `max |dCV| = 0`; Tier 1–2 `|dCV| ≤ 1` for `≥ 99.5%` and `max |dCV| ≤ 2`. Encoding/plumbing check only; linear-light parity remains the primary release criterion.

---

## 1. Shared Execution Prerequisites & Comparator Extensions (Pre-Exp Gate)

Before any of Experiments 1–4 may execute, the post-U7 (P4) harness must satisfy four blocking prerequisites (inheriting V:532):

### 1.1 Prerequisite Checklist (P4-HDR-0)
1. **Verified `:rgba16float` capture per lane**:
   - Extend `tools/p3-replay.py` (or sibling `tools/p4-hdr-replay.py`) to accept `READBACK` `fmt == 3` (`rgba16float`, `row == width * 8`), validate `length == width * height * 8 <= 16 MiB`, and serialize raw IEEE 754 `binary16` bytes (little-endian) + SHA-256 + host/adapter fingerprint.
   - Verify round-trip bit-exact `rgba16float` clear/blit on every active lane via a Tier-0 strict smoke probe covering: `0.0`, `-0.0`, `2^-14` (min normal `6.1035e-5`), `0.18`, `1.0`, `49.26` (~10,000 nits), `1000.0`, `65504.0` (max finite fp16), and negative wide-gamut values (`-0.25`, `-1.0`) arising from `[:bt2020 :bt709]`.
2. **Working-unit comparator with NaN/Inf hard fail & mask partition**:
   - Decode `binary16` via `struct.unpack('<4e', ...)` (or `numpy.frombuffer(..., dtype=np.float16).astype(np.float64)`), preserving IEEE bit patterns so NaN / ±Inf are counted **before** any reduction.
   - **Unconditional finite-value gate**: `nan_count == 0` and `inf_count == 0` across every RGBA channel on every pass and final output. Any non-finite texel is an immediate hard FAIL regardless of outlier fraction $F$.
   - Reuse the `mask` boolean array pattern from `tools/p3-replay.py:203` to support two-population partitioned evaluation in Exp 2 (population A: away-from-threshold; population B: threshold band + dilated blur footprint), computing tile statistics **per population** plus mask-area percentage.
3. **Diagnostic fp32 GPU arm (zero ABI addition)**:
   - Because `native/jolt-wgpu/src/batch/flat.rs:160` admits `rgba16float` (code `3`) but not `rgba32float`, diagnostic fp32-vs-fp16 attribution arms in Exp 1 and Exp 3 write compute-shader or storage-buffer copies (`array<vec4<f32>>`) read back through the existing buffer-readback wire op (`source = 2, format = 0`, `decode.rs:810`). This requires zero host ABI changes and cleanly separates **fp16 storage quantization** from **GPU shader math / bilinear-tap / FMA drift**.
4. **Backend leg matrix & V:505 open-leg accounting**:

| Leg ID | Execution Path | Hardware / Driver Class | Required Role in Exp 1–4 |
| :--- | :--- | :--- | :--- |
| `cpu-f64` | Portable binary64 CPU oracle (rounded once RNE to fp16 for diff; unrounded f64 retained for attribution) | Deterministic reference | Primary canonical oracle (all Exps) |
| `cpu-f32` | Portable binary32 CPU oracle (rounded once RNE to fp16) | Deterministic reference | Separates f32 arithmetic from GPU hardware drift |
| `metal` | `native/jolt-wgpu` C ABI (`backend = 2`) | Apple Silicon (M-series) | Primary native GPU leg |
| `vulkan` | `native/jolt-wgpu` C ABI (`backend = 1`) | Discrete/integrated Vulkan GPU (AMD/NVIDIA/Intel or MoltenVK flagged separately; same-HW vs cross-HW tracked) | Cross-vendor native GPU leg |
| `chrome` | Headless Chrome / Dawn WebGPU (`demo/p2_server.mjs --replay`) | Browser WebGPU leg (matches host GPU; records adapter & Dawn revision) | Browser parity leg |
| `jolt` | `dao.nao.wgpu.jolt` host seam over `native/jolt-wgpu` | Native host seam | Host-seam zero-divergence check against `metal`/`vulkan` |
| `warp` | `tools/kraken-d3d12-validation.ps1` (`backend = 3`, Agility SDK 1.621.0 + InfoQueue) | D3D12 software rasterizer (Kraken) | D3D12 API/HLSL translation + validation leg |
| `d3d12-hw` | Native D3D12 on physical GPU (`backend = 3`) | Physical DX12 GPU (if provisioned post-U7) | **Provisioned-or-OPEN per owner item 3 / V:505.** If absent at calibration time, record `d3d12-hw` explicitly as **OPEN** in the amendment ledger; WARP proves HLSL/D3D12 translation & InfoQueue cleanliness but does NOT close hardware D3D12 vendor drift. |

### 1.2 Standard Probe Frame Geometry & Manifest Format
- **Standard extent**: `512 × 512` pixels (`16 × 16 = 256` full `32×32` tiles; `2 MiB` per `RGBA16F` readback, `8×` under the 16 MiB ABI ceiling; divisible by `2^9` so mip chains up to `N = 9` hit exact power-of-two texel boundaries, plus one deliberate **non-power-of-two (NPOT) edge-clip probe at `500 × 300`** to exercise odd-dimension mip floor/ceil rounding and clipped edge tiles!).
- **Seed & determinism**: Every synthetic probe is generated by a pure deterministic `.clj`/Python generator from explicit mathematical formulas (zero unseeded RNG; any noise probe uses pinned PCG32/SplitMix64 seed `0xDA0_71E3_0001`). Every probe's `binary64` source, quantized `RGBA16F` input buffer, and oracle outputs carry SHA-256 digests in a Jing manifest.
- **Input parity rule**: Both GPU backends and the `cpu-f64` oracle read the **identical** `RGBA16F`-quantized input texture for isolated filter/tonemap probes (matching `rullino` practice), EXCEPT in explicitly labeled **end-to-end composed probes** (`E1-P4`, `E2-P3`, `E3-P4`) where each backend feeds its own upstream rendered scene into the Tier-3 chain to capture realistic error compounding.

---

## 2. Experiment 1 — Separability & Linear $N$-Pass Composition Sweep

### 2.1 Research Question & Hypothesis
- **Question**: Across target GPU backends, do linear non-expansive multipass HDR filters (normalized positive-weight convolutions and thresholdless Jimenez + Karis bloom pyramids) obey predictable $N$-pass error composition from Tier-2 single-pass bounds, and where does fp16 storage quantization, bilinear coordinate drift, or extreme specular energy cause super-linear drift or overflow?
- **Hypotheses**:
  - **H1a (Linear worst-case envelope)**: For normalized positive-weight linear passes ($w_i \ge 0, \sum w_i = 1$, hence $\|K\|_\infty = \|K\|_1 = 1$), worst-case composed $L_\infty$ error across $N$ passes is bounded by $\le N \cdot \delta_{\text{pass}}$ (additive) and $(1+\rho_{\text{pass}})^N - 1 \approx N \cdot \rho_{\text{pass}}$ (relative), with every intermediate pass $k \in [1..N]$ individually passing the pinned Tier-2 bound (`abs = 2e-4, rel = 0.005, F = 0.2%, T = 0.002`).
  - **H1b (Spatial RMS attenuation)**: Uncorrelated per-pass fp16 rounding noise is spatially attenuated by smoothing passes ($\sum w_i^2 < 1$), so empirical composed RMS and 32×32 tile means grow strictly slower than $\sqrt{N} \cdot \text{RMS}_{\text{pass}}$ (except where systematic rounding bias or bilinear texel-center offset accumulates coherently across mip levels).
  - **H1c (Karis firefly compression & fp16 accumulation hazard)**: Thresholdless Jimenez (2014) 13-tap downsample with Karis average $w_i = \frac{1}{1 + L_i}$ on mip `0 → 1` is $C^\infty$ for $L \ge 0$ and strictly compressive for high-energy 1-px emitters ($L \in \{10^2, 10^3, 10^4\}$), producing zero firefly amplification and zero fp16 NaN/Inf **provided** shader intermediate tap sums accumulate in `f32` before writing `rgba16float` (whereas naive `f16` tap accumulation overflows `65,504` when 13 taps at $L = 10^4$ are summed!).
  - **H1d (NPOT mip-dimension drift)**: On NPOT extents (`500×300`), odd-to-even mip floor transitions (`floor(w/2)`) introduce larger cross-vendor bilinear tap-position divergence than power-of-two (`512×512`) extents, potentially dominating `F` and `T` if unmeasured.

### 2.2 Independent Variables (Sweep Grid)
| Variable | Values | Notes |
| :--- | :--- | :--- |
| **Operator family** | 1. `sep-gaussian`: 9-tap separable H+V Gaussian ($\sigma = 2.0$, exact normalized weights $\sum w_i = 1$ in f32)<br>2. `dual-kawase`: Bjørge (2015) 5-tap downsample + 8-tap upsample pyramid<br>3. `jimenez-karis`: Jimenez (2014) 13-tap box-tent downsample with Karis average on mip `0→1` + 9-tap 3×3 tent upsample + additive blend (**T3-1 primary deterministic bloom probe**) | All shaders accumulate in `f32` (`vec4<f32>`) and write to `rgba16float` render targets; shader source identical across all backends via unchanged DWGB batches. |
| **Pass / mip depth $N$** | `N ∈ {4, 6, 8, 10}` | For `sep-gaussian`: $N$ full H+V pairs ($2N$ render passes). For `dual-kawase` and `jimenez-karis`: $N$ downsample + $N-1$ upsample passes (`512×512` reaches `1×1` at $N=9$; $N=10$ tested at `1024×1024` = 8 MiB to avoid sub-1px collapse). |
| **Bloom blend factor $\beta$** | `β ∈ {0.04, 0.08}` (and `β = 1.0` bloom-buffer-only isolation) | Isolates pure bloom pyramid error (`β = 1.0`) from final scene+bloom composite (`0.04`, `0.08`). |
| **Extent geometry** | `512×512` (POT, 256 full tiles) and `500×300` (NPOT, odd mip transitions + clipped edge tiles) | `1024×1024` used additionally for $N = 10$ mip chain. |
| **Intermediate storage precision** | Primary: `rgba16float` (`f16` target, `f32` ALU)<br>Diagnostic arm: `f32` storage buffer (`source = 2` readback) | Isolates fp16 storage rounding error from GPU filtering / ALU divergence. |

### 2.3 Exact Probe Set (Frames Rendered on All Backend Legs)
All probe inputs are stored as exact `RGBA16F` working-unit frames (`1.0 = 203 nits`, BT.709 linear, premultiplied alpha `A = 1.0`):

1. **`E1-P1` — Smooth HDR Log-Luminance & Chromatic Ramp (`512×512`)**:
   - Top half (`y ∈ [0, 255]`): neutral achromatic log ramp $R = G = B = 10^{-3 + 4.7 \cdot x / 511}$ spanning `1e-3` (`~0.20 nits`) to `~50.1` (`~10,170 nits`) working units.
   - Bottom-left (`y ∈ [256, 383]`): saturated BT.709 primaries (`R`, `G`, `B` bands at `0.18`, `1.0`, `10.0`, `49.26` working units).
   - Bottom-right (`y ∈ [384, 511]`): **wide-gamut BT.2020→BT.709 stress patch** containing valid negative BT.709 linear components (e.g., pure BT.2020 green `[0, 1, 0]` → `[-0.5876, 1.1329, -0.1006]` per `colour-facts.edn` `[:bt2020 :bt709]`) to test Karis luminance weighting $L = \max(0, \text{dot}(C, k_{\text{BT.709}}))$ and ensure negative working-space channels never cause $1 + L \le 0$ division explosions or NaN!
2. **`E1-P2` — High-Contrast Edges & Checkerboards (`512×512` and `500×300`)**:
   - Quadrant 1: tile-aligned step edges (`0.001` vs. `10.0`, `100:1` and `10,000:1` contrast).
   - Quadrant 2: non-tile-aligned diagonal (`23.5°`) step edges (`0.01` vs. `49.26` working units).
   - Quadrant 3: 1-px and 2-px high-frequency checkerboards (`0.0` vs. `10.0`) stressing bilinear downsample aliasing and half-texel alignment.
   - Quadrant 4: thin 1-px bright line (`L = 50.0`) on dark background (`0.001`), testing anisotropic/separable energy conservation.
3. **`E1-P3` — 1-px Firefly Emitter Grid & Sub-Pixel Shift Pair (`512×512`)**:
   - Dark ambient field (`0.01` working units) with isolated 1-px emitters spaced 64 px apart (each centered inside its own 32×32 tile, 16 emitters total) spanning working-unit luminances:
     - Physical HDR range: $L \in \{0.5, 5.0, 20.0, 49.26\}$ (`101.5` to `10,000 nits`).
     - Extreme scene-referred specular spikes: $L \in \{10^2, 10^3, 10^4\}$ working units (stressing Karis weighting and verifying zero fp16 overflow below `65,504`).
   - Paired variant **`E1-P3-shift`**: identical emitters rendered via a sub-pixel textured quad shifted by `(+0.25, +0.25)` px and `(+0.5, +0.5)` px to measure cross-backend firefly temporal/spatial stability under Karis average vs. unweighted downsample.
4. **`E1-P4` — Mixed-Content HDR Composite Scene (`512×512`)**:
   - HDR variant of §9 Workload B/C (skinned PBR geometry with specular highlights reaching `~25` working units + emissive UI elements at `1.0` and `4.0` working units + BT.2020 PQ media plane decoded to working space), executed **end-to-end** on each backend so real Tier-2 upstream deltas enter the Tier-3 bloom pyramid.

### 2.4 Backend Legs & Capture Points
- **Legs**: `cpu-f64`, `cpu-f32`, `metal`, `vulkan`, `chrome`, `jolt`, `warp`, and `d3d12-hw` (if provisioned; else recorded OPEN per V:505).
- **Dual-stage capture (per T3-1)**:
  - **Stage A (Per-pass isolation)**: Read back each intermediate mip/pass output $k = 1 \dots N$ as `rgba16float`, and also run an isolated single-pass feed (where pass $k$ receives the exact `cpu-f64`-quantized mip $k-1$) to measure $\delta_{\text{pass}}(k)$ without upstream accumulation.
  - **Stage B (Composed chain)**: Read back the final bloom buffer (`β = 1.0`) and final bloom+scene composite (`β ∈ {0.04, 0.08}`).
  - **Cross-pairings**: Every GPU leg vs. `cpu-f64`, every GPU leg vs. `cpu-f32`, plus pairwise cross-hardware GPU legs (`metal ↔ vulkan`, `metal ↔ chrome`, `vulkan ↔ d3d12-hw/warp`) and same-hardware cross-API legs (`metal ↔ chrome`, `metal ↔ jolt`).

### 2.5 Comparator Machinery & Measured Variables
Reuses the Tier 0–2 working-unit comparator (`RGBA16F` readback → `f64` diff → `abs + rel·|ref|` + clipped `32×32` tile stats + finite guard):
- **Primary per-run telemetry**:
  - `nan_count`, `inf_count` (must be `0`).
  - Distribution of $d(p)$: `mean`, `rms`, `p50`, `p95`, `p99`, `p99.9`, `max`.
  - Distribution of channel-wise relative error $e_c(p) / \max(|\text{ref}_c(p)|, 10^{-3})$: `p99`, `p99.9`, `max`.
  - `32×32` tile telemetry: `max_tile_mean_d`, `p99_tile_mean_d`, `max_tile_outlier_pct` (evaluated at Tier-2 bounds and candidate composed bounds).
  - Pass-by-pass growth curves:
    - Worst-case ratio $\gamma_\infty(N) = \frac{\max_p d_{\text{composed}}(p)}{N \cdot \max_p d_{\text{single-pass}}(p)}$ (verifies whether $N \cdot \delta$ upper bound holds: $\gamma_\infty \le 1$).
    - Statistical attenuation factor $\alpha_{\text{rms}}(N) = \frac{\text{RMS}_{\text{composed}}}{\sqrt{N} \cdot \text{RMS}_{\text{single-pass}}}$ (quantifies smoothing contraction).
    - fp16-vs-fp32 attribution split: fraction of total error explained by `cpu-f64(fp16-intermediate)` vs. `gpu-f32-buffer` vs. `gpu-f16-target`.
  - Energy conservation delta on `E1-P3`: $\Delta E = \frac{|\sum_p \text{cand}(p) - \sum_p \text{ref}(p)|}{\sum_p \text{ref}(p)}$ (detects systematic fp16 round-to-zero bias across mip chains).

### 2.6 How Experiment 1 Feeds the Tier-3A Amendment Bounds
From the worst-case cross-hardware GPU leg pair (excluding any bug-failing leg, e.g., NaN or broken filter) across `E1-P1..E1-P4`:
1. **Per-pass gate verification**: Confirm whether 100% of isolated single linear passes pass the already-pinned **Tier-2 bounds** (`abs = 2e-4, rel = 0.005, F = 0.2%, T = 0.002`). If confirmed, Tier-3A adopts T3-1's dual-stage per-pass gate with zero new per-pass constants.
2. **Composed linear multipass bound derivation (Operation Class Tier-3A: thresholdless linear bloom / blur)**:
   - Solve empirically over the `(e_c(p), |ref_c(p)|)` scatter of all valid cross-host runs at each $N \in \{4, 6, 8, 10\}$ for the minimal envelope $(\text{abs}_{\text{3A}}(N), \text{rel}_{\text{3A}}(N))$ achieving outlier fraction $\le F_{\text{3A}}$ and tile mean $\le T_{\text{3A}}$ with a declared safety margin (e.g., `1.5×–2.0×` empirical worst-case cross-hardware leg, exact multiplier ratified by Architect at amendment time).
   - Determine whether Tier-3A should be pinned as a **fixed bound for $N \le N_{\max}$** (e.g., $N \le 8$) or an **$N$-parameterized formula** `abs_3A(N) = c_0 + c_1 · N` (all coefficients strictly `⟨TBD: from Exp 1⟩`).
   - Record whether NPOT extents require a separate outlier/tile note or fall inside the same envelope, and pin the shader invariant that **Karis luminance clamps $L = \max(0, \text{luma}(C))$ and accumulates tap sums in `f32`**.

---

## 3. Experiment 2 — Threshold-Band & Iterative Non-Linear Filter Sensitivity Sweep

### 3.1 Research Question & Hypothesis
- **Question**: Precisely where and how sharply do bright-pass thresholds ($b > T$), soft-knee prefilters, and iterative range-thresholded filters break linear $N \cdot \delta$ error composition? What threshold-band width $\delta_{\text{band}}$, post-blur dilation radius, and mask-area cap allow a **two-population bounded gate** (T3-1) that absorbs spec-compliant 1-ULP / Tier-2 contour flips without creating a blind zone that hides real bugs?
- **Hypotheses**:
  - **H2a (Hard-threshold catastrophe)**: At soft-knee $s = 0.0$ (hard binary threshold $C \cdot \mathbb{1}[b > T]$), a single 1-ULP fp16 perturbation ($\approx 9.77 \times 10^{-4} T$) or Tier-2 upstream delta crossing $b = T$ produces an unmasked `max_abs` jump of magnitude $\approx T$ (`0.5`, `1.0`, `2.0` working units), confirming that unmasked `max_abs` and unmasked `32×32` tile-max gates are mathematically invalid across hard thresholds.
  - **H2b (Soft-knee derivative scaling)**: With Unity's $C^1$ soft-knee prefilter ($k = T \cdot s$, $\text{soft} = \frac{\operatorname{clamp}(b - T + k, 0, 2k)^2}{4k + 10^{-5}}$), prefilter output divergence scales inversely with knee width $k$: increasing $s$ from `0.0 → 0.25 → 0.5 → 1.0` monotonically shrinks peak per-pixel error along $b \approx T$, while widening the iso-luminance sensitivity contour to $[T - k, T + k]$.
  - **H2c (Post-blur dilution vs. tile spillover)**: Passing threshold-band errors through $N_{\text{blur}} \in \{4, 6\}$ mip levels reduces peak per-pixel magnitude (energy dilution) while expanding the spatial footprint across adjacent `32×32` tiles, requiring a **dilated band mask** (or oracle-computed sensitivity mask) for post-blur partitioning.
  - **H2d (Upstream Tier-2 amplification)**: When threshold prefiltering consumes real Tier-2 rendered output (`E2-P3`) rather than exact quantized synthetic inputs (`E2-P1`), the effective threshold-crossing band widens from `~2–4 fp16 ULPs` to `~2 × (abs_T2 + rel_T2 · T)` — meaning $\delta_{\text{band}}$ MUST be calibrated on both isolated and upstream-composed inputs!
  - **H2e (Iterative range-threshold divergence)**: Multi-iteration edge-preserving filters (e.g., $I \in \{1, 3, 5\}$ iterations of bilateral luminance-range filtering) compound non-linearly near range edges $|\Delta L| \approx \sigma_r$, requiring an explicit iteration cap or dedicated Tier-3B outlier/tile budget.

### 3.2 Independent Variables (Sweep Grid)
| Variable | Values | Notes |
| :--- | :--- | :--- |
| **Prefilter threshold $T$** | `T ∈ {0.5, 1.0, 2.0}` working units (`101.5`, `203`, `406` nits) | Spans sub-white, diffuse-white, and highlight thresholds. |
| **Soft-knee factor $s$** | `s ∈ {0.0 (hard), 0.25, 0.5, 1.0}` | Uses exact Unity prefilter equation (`1797723000001` Q1): $b = \max(C_r, C_g, C_b)$, $k = T \cdot s$, $\text{soft} = \frac{\operatorname{clamp}(b - T + k, 0, 2k)^2}{4k + 10^{-5}}$, $C' = C \cdot \frac{\max(\text{soft}, b - T)}{\max(b, 10^{-5})}$; evaluated in `f32` shader vs. `f64` oracle. |
| **Downstream blur depth $N_{\text{blur}}$** | `N_blur ∈ {0 (prefilter only), 4, 6}` | Uses Exp 1's `jimenez-karis` mip chain downstream of the prefilter to measure tile footprint expansion. |
| **Candidate band half-width $\delta_{\text{band}}$** | **Isolated input**: `{1, 2, 4, 8} × ulp_16(T)`<br>**Upstream Tier-2 input**: `{1, 2, 4} × (2e-4 + 0.005 · T)` | Evaluated offline on captured frames (no re-render needed per $\delta_{\text{band}}$) to plot ROC/tradeoff curves of away-from-threshold leakage vs. mask area %. |
| **Iterative filter arm (Tier-3B non-bloom)** | Separable/5×5 bilateral filter with range $\sigma_r \in \{0.05, 0.20\}$ working units, spatial $\sigma_s = 2.0$ px, iterations $I \in \{1, 3, 5\}$ | Exercises the "iterative/threshold filters" clause in V:532 beyond bloom prefilters. |

### 3.3 Exact Probe Set (Frames Rendered on All Backend Legs)
All probes `512×512` `RGBA16F` working-unit frames:

1. **`E2-P1` — Ultra-Shallow Iso-Luminance Ramp Straddling $T$**:
   - Horizontal linear ramp centered at $T$: $b(x) = T + (x - 256) \cdot 0.25 \cdot \text{ulp}_{16}(T)$ (so the entire `512`-px width spans $\pm 64$ fp16 ULPs around $T$, maximizing contour occupancy).
   - Vertical rows split into 4 bands: neutral gray, pure Red, pure Green, mixed chromatic `[1.0, 0.6, 0.2]` scaled so $\max(R, G, B) = b(x)$, testing the $\max(C_r, C_g, C_b)$ channel-selection kink when two channels are nearly equal ($C_r \approx C_g \approx T$).
2. **`E2-P2` — Multi-Angle Contour & Natural Gradient Probe**:
   - Smooth radial HDR spotlights (Gaussian luminance profiles peaking at `4·T`, decaying to `0.05·T`) crossing $T$ at all angles `0°..360°`, plus diagonal straight gradients (`0°`, `30°`, `45°`) crossing multiple `32×32` tile boundaries. Represents realistic contour area fraction (`~1%–5%` of pixels).
3. **`E2-P3` — Upstream Tier-2 Rendered Scene Fed into Prefilter**:
   - Feeds each backend's own rendered `E1-P4` HDR PBR+UI+media frame directly into the prefilter (`s ∈ {0.0, 0.25, 0.5, 1.0}`, `T ∈ {0.5, 1.0, 2.0}`) and downstream blur (`N_blur ∈ {0, 4, 6}`). Measures real-world upstream Tier-2 error crossing the threshold contour!
4. **`E2-P4` — Adversarial Single-Tile Contour Concentration & Mutation Guardrail**:
   - Coils a high-frequency sinusoidal luminance contour $b(x,y) = T + 3 \cdot \text{ulp}_{16}(T) \cdot \sin(\dots)$ entirely inside **one** `32×32` tile `(4, 4)` while leaving all other 255 tiles well away from $T$ (`0.1·T` and `3.0·T`).
   - Paired with **3 synthetic falsifier mutants** (analogous to Sobel M1–M9 discipline) injected into the candidate buffer during comparator calibration:
     - `T3-M1`: Wrong threshold constant ($T_{\text{cand}} = T + 0.05$) — must be killed by the band/away-from-threshold gate.
     - `T3-M2`: Dropped bloom/prefilter pass (all-zero output above $T$) — must be killed by away-from-threshold Tier-2 gate.
     - `T3-M3`: Tile-localized corruption inside the threshold band (forcing `0.5·T` bias across tile `(4, 4)`) — verifies that Population B is **bounded**, never binary-excluded!

### 3.4 Backend Legs & Comparator Partition Machinery
- **Legs**: Same matrix as Exp 1 (`cpu-f64`, `cpu-f32`, `metal`, `vulkan`, `chrome`, `jolt`, `warp`, `d3d12-hw` provisioned-or-OPEN).
- **Two-population partitioned comparator** (reusing `tools/p3-replay.py`'s `mask` parameter, per T3-1):
  - **Reference-only mask derivation** (candidate NEVER influences the mask, preventing self-masking bugs):
    - Prefilter stage ($N_{\text{blur}} = 0$):
      $$M_{\text{band}}(p) = \mathbb{1}\big[|b_{\text{ref}}(p) - T| \le \delta_{\text{band}}\big]$$
      where $b_{\text{ref}}(p) = \max(\text{ref}_R, \text{ref}_G, \text{ref}_B)$ is computed strictly from the `cpu-f64` oracle input.
    - Post-blur stage ($N_{\text{blur}} > 0$): **Two candidate mask definitions compared experimentally**:
      1. *Geometric dilation*: $M_{\text{band}}^{(r)} = \operatorname{dilate}(M_{\text{band}}, r)$ for $r \in \{2, 4, 8, 16, 32\}$ px.
      2. *Oracle impulse-response mask*: pass $M_{\text{band}}$ (as a `[0, 1]` scalar field) through the exact `cpu-f64` blur pyramid and mask pixels where blurred band weight $w_{\text{band}}(p) > \tau_{\text{spill}}$ ($\tau_{\text{spill}} \in \{0.01, 0.05, 0.10\}$). *(This directly tracks actual bloom energy spillover into neighboring tiles!)*
  - **Population A (Away-from-threshold, $\neg M_{\text{band}}$)**: Judged strictly at Tier-2 (for $N_{\text{blur}}=0$) or Exp-1 Tier-3A composed linear bounds (for $N_{\text{blur}}>0$).
  - **Population B (Threshold band, $M_{\text{band}}$)**: Never binary-excluded; judged under its own bounded envelope: `band_abs`, `band_rel`, `band_F`, `band_tile_mean`, `band_tile_outlier_pct`, plus **unmasked whole-frame sanity cap** (`whole_frame_mean_d`) and **mask-area cap** (so $\delta_{\text{band}}$ cannot silently cover the frame).
- **Measured variables**:
  - Unmasked `max_abs`, `p99.9`, `F`, `max_tile_mean` across all `(T, s, N_blur)` (quantifying hard-threshold failure at `s = 0.0`).
  - For each candidate $\delta_{\text{band}}$ and post-blur mask definition:
    - Leakage rate into Population A (pixels failing Tier-2 / Tier-3A outside the mask — target `0` on `E2-P1/P2`, `≤ F` on `E2-P3`).
    - Population B empirical error distribution (`max_abs`, `p99`, `outlier_pct`, `max_tile_mean`).
    - Post-blur tile spillover count (number of additional `32×32` tiles touched beyond prefilter band tiles).
    - Kill rate on synthetic falsifiers `T3-M1`, `T3-M2`, `T3-M3` (must reach **100% kill rate**).
  - For the iterative bilateral arm: `max_abs`, `p99`, `F`, `max_tile_mean` as a function of iterations $I \in \{1, 3, 5\}$ and $\sigma_r \in \{0.05, 0.20\}$.

### 3.5 How Experiment 2 Feeds the Tier-3B Amendment Bounds
1. **Hard-threshold policy confirmation**: Empirically documents the magnitude of unmasked hard-threshold (`s = 0.0`) divergence, grounding T3-1's rule (*never unmasked `max_abs` across `b > T`*) and determining whether hard-threshold bloom is restricted to partitioned-band diagnostic probes while **thresholdless Jimenez+Karis** (Tier-3A) remains the primary deterministic bloom gate.
2. **Partition parameters (`⟨TBD: from Exp 2⟩`)**: Selects the smallest $\delta_{\text{band}}$ and post-blur mask rule (geometric dilation $r$ vs. oracle impulse-response $\tau_{\text{spill}}$) that eliminates spurious cross-hardware leakage into Population A while maintaining 100% kill rate on `T3-M1..T3-M3`.
3. **Tier-3B bounds (Operation Class: thresholded / soft-knee / iterative HDR filters)**: Produces empirical values for `band_abs`, `band_rel`, `band_F`, `band_tile_mean`, `mask_area_cap`, and iterative filter `(abs_iter, rel_iter, F_iter, T_iter)` — all held as `⟨TBD: from Exp 2⟩` until measured.

---

## 4. Experiment 3 — Tone-Map Operator Sensitivity & ACES 2.0 / OCIO v2.5.0+ Oracle Harness

### 4.1 Research Question & Hypotheses
- **Question**: What exact binary64 CPU oracle harness (OpenColorIO v2.5.0+ built-in ACES 2.0 config in `OPTIMIZATION_NONE` mode) and colour-scale bridge reproduces ACES 2.0 deterministically with zero NaNs across `aces-core` corner cases (`#166/#168/#169`), how sensitive is cross-backend GPU parity to operator choice, exposure EV, and display peak nits, and how much does tone-map highlight compression mask upstream linear errors?
- **Hypotheses**:
  - **H3a (ACES 2.0 GPU parity)**: An OCIO v2.5.0+ CPU `OPTIMIZATION_NONE` oracle provides a reproducible, cross-platform ground truth for ACES 2.0 Output Transforms, and GPU shader implementations (fp32 ALU → fp16 or PQ10 output) diverge primarily near the JMh gamut cusp / upper hull (`#168`/`#169`) and extreme luminance (`limit_J_max`, `#166`) rather than in neutral midtones.
  - **H3b (Scale-bridge necessity)**: §3.3 working space pins `1.0 = 203 nits` diffuse white (BT.2408-9), whereas ACES 2.0 Output Transforms expect scene-linear `ACES2065-1` (AP0) anchored at **18% middle gray = `0.18`** (which maps to ~10 nits on `SDR-100nit` and ~15–26 nits on HDR displays depending on target peak/surround, per BT.2408-9 where 18% grey = `26 nits = 0.128` working units). Therefore, a **single explicit pinned exposure scale factor $k_{\text{scale}}$** between §3.3 working units and ACES scene-linear AP0 must be tested and frozen in the amendment, or else SDR/HDR outputs shift by ~0.5–1.0 stops.
  - **H3c (Peak-nits & exposure sensitivity)**: Post-tonemap cross-backend error varies significantly with `L_peak ∈ {100, 300, 500, 1000, 2000, 4000}` nits and exposure `EV ∈ {-2..+2}` because higher `L_peak` extends the linear-like midtone region while lower `L_peak` compresses highlights harder (shrinking highlight deltas while increasing slope sensitivity in dark shadows).
  - **H3d (Highlight-compression masking falsifier)**: Injecting deliberate `+50%` and `+200%` pre-tonemap highlight errors at $L \in \{10, 50, 500\}$ working units compresses below nominal post-tonemap visibility thresholds on `SDR-100nit` and `HDR-1000nit`, quantitatively proving V:532's rule that **pre-tone-map linear parity MUST remain the primary gate** and post-tone-map parity is strictly an additive secondary gate.

### 4.2 Exact Oracle Harness Architecture (The Oracle Question)

To satisfy T3-2 with zero ambiguity at P4 execution time, the binary64/CPU reference oracle has the following exact shape:

```text
+-----------------------------------------------------------------------------+
|  ACES 2.0 / OCIO v2.5.0+ REFERENCE ORACLE HARNESS (CPU, DETERMINISTIC)      |
+-----------------------------------------------------------------------------+
| 1. Input: Scene-referred RGBA16F (linear BT.709, premul alpha, 1.0=203 nits)|
|    -> Unpack binary16 to binary64; unpremultiply where alpha > 0 (exact f64)|
|                                                                             |
| 2. Exposure & Scale Bridge (binary64, pinned constants):                    |
|    -> C_scene = C_work * k_scale * 2^(EV)                                   |
|    -> Matrix convert Linear Rec.709 (D65) -> ACES2065-1 (AP0, D60) using    |
|       exact Bradford CAT + primaries matrix from OCIO built-in config       |
|       (logged verbatim in oracle manifest; cross-checked against OCIO       |
|       ColorSpaceTransform "Linear Rec.709 (sRGB)" -> "ACES2065-1")          |
|                                                                             |
| 3. OCIO Evaluation Engine (Python `PyOpenColorIO` / C++ CLI wrapper):       |
|    -> Version pin: OpenColorIO >= 2.5.0 (exact release + wheel/build SHA    |
|       + `aces-core` patch level resolving #166/#168/#169 pinned at          |
|       amendment time)                                                       |
|    -> Built-in config URI:                                                  |
|       `ocio://studio-config-v4.0.0_aces-v2.0_ocio-v2.5` (or cg-config       |
|       equivalent; exact URI + config SHA-256 frozen at amendment time)      |
|    -> Transform: DisplayViewTransform(                                      |
|         src = "Linear Rec.709 (sRGB)",                                      |
|         display = <pinned display: e.g. "Rec.2100-PQ - Display" /           |
|                    "sRGB - Display">,                                       |
|         view = <pinned view: e.g. "ACES 2.0 - HDR 1000 nits" /              |
|                 "ACES 2.0 - SDR 100 nits">                                  |
|       )                                                                     |
|    -> Processor flags:                                                      |
|       `OptimizationFlags.OPTIMIZATION_NONE` (disables LUT baking, fast-pow, |
|       and SIMD approximations; executes exact analytical JMh path)          |
|    -> Precision note & cross-check:                                         |
|       OCIO's CPUProcessor `getOptimizedCPUProcessor(BIT_DEPTH_F32,          |
|       BIT_DEPTH_F32, OPTIMIZATION_NONE)` runs analytical ops in double      |
|       internally where implemented and outputs F32; harness ALSO verifies   |
|       against a pinned `aces-core` Apache 2.0 binary64 CTL/C++ reference    |
|       probe on the E3-P3 corner lattice to measure any F32-IO vs pure-F64   |
|       floor (logged as `oracle_f64_vs_ocio_f32_max_abs`).                   |
|                                                                             |
| 4. Output Reference Encoding (two parallel oracle outputs):                 |
|    (a) Linear Display-Referred RGBA16F (primary post-tonemap numeric ref):  |
|        Apply exact binary64 inverse display EOTF (ST 2084 for PQ targets,   |
|        IEC 61966-2-1 for SDR targets) -> normalize nits / 203.0 ->          |
|        re-premultiply alpha -> round ONCE (RNE) to IEEE 754 binary16.       |
|    (b) Delivery Encoded Ref (secondary plumbing check):                     |
|        For HDR PQ: exact binary64 ST 2084 full-range 10-bit [0..1023],      |
|        round-half-up once, dithering OFF, RGB 4:4:4.                        |
|        For SDR: exact piecewise IEC 61966-2-1 8-bit [0..255].               |
+-----------------------------------------------------------------------------+
```

**GPU implementation modes evaluated against the OCIO oracle in Exp 3**:
1. **Mode G1 — Analytical WGSL ACES 2.0 port (pure shader, no 3D LUT)**: Direct WGSL translation of the pinned `aces-core` JMh algorithm in `f32` ALU (eliminating 3D-LUT tetrahedral interpolation error, testing cross-GPU transcendental `pow`/`atan2`/`sin`/`cos` drift).
2. **Mode G2 — OCIO-generated GPU Shader + 3D LUT (`GpuShaderDesc`, 65³ tetrahedral/trilinear LUT)**: Measures whether LUT-baked GPU tone-mapping can meet tight Tier-3 bounds or exhibits LUT-interpolation error near gamut cusps and dark shadows. *(Comparing G1 vs. G2 directly informs the Architect whether the P4 GPU shader contract must mandate analytical WGSL or permits a pinned LUT size.)*
3. **Mode G3 — Optional closed-form unit baselines (strictly labeled *approximations / non-ACES*, per T3-2)**:
   - **Reinhard Extended** (exact binary64 oracle: luminance mode $L_{\text{out}} = \frac{L(1 + L / L_w^2)}{1 + L}$, RGB scaled by $L_{\text{out}}/L$, pinned $L_w \in \{4.926, 20.0, 49.26\}$ working units; and per-channel mode compared separately).
   - **Stephen Hill ACES Fit** (SDR sRGB only, zero-LUT closed-form sanity baseline).
   - **AgX**: Explicitly **EXCLUDED** from Exp 3 and from any amendment unless a future proposal commits an exact OCIO config commit + LUT binary SHA-256 hashes (per T3-2).

### 4.3 Independent Variables (Sweep Grid)
| Variable | Values | Notes |
| :--- | :--- | :--- |
| **Operator / GPU Mode** | `aces2-wgsl-analytical` (G1), `aces2-ocio-lut65` (G2), `reinhard-ext-luma` (G3a), `hill-aces-sdr` (G3b, SDR only) | G1/G2 judged against OCIO v2.5.0+ `OPTIMIZATION_NONE`; G3a/G3b judged against exact binary64 closed-form equations. |
| **Exposure compensation `EV`** | `EV ∈ {-2.0, -1.0, 0.0, +1.0, +2.0}` stops | Centered on `EV = 0.0`; tests shadow lifting (`+2 EV`) and highlight pulling (`-2 EV`). |
| **Working-to-ACES scale bridge $k_{\text{scale}}$** | Two candidates compared on neutral/color charts:<br>(a) `k_scale = 1.0` (direct `1.0` working unit → `1.0` AP0 diffuse white; `0.18` working unit = `36.54 nits` before ODT)<br>(b) `k_scale = 0.18 / (26.0 / 203.0) ≈ 1.4054` (maps BT.2408 26-nit 18% grey card directly to ACES `0.18`) | Exp 3 quantifies the exact display nit mapping of `0.18` and `1.0` working units under both candidates so the Architect freezes ONE unambiguous $k_{\text{scale}}$ in the amendment. |
| **Display target & Peak Nits $L_{\text{peak}}$** | `SDR-100nit` (Rec.709), `HDR-300nit`, `HDR-500nit`, **`HDR-1000nit`** (ICC.1/ISO 22028-5 default per T3-3), `HDR-2000nit`, `HDR-4000nit` (each across Rec.2020 PQ and P3-D65 PQ where supported by OCIO v2.5.0+ config) | Freezes default `1000-nit` Rec.2020 PQ target and quantifies sensitivity if a caller selects 300/500/2000/4000 nits. |
| **Output capture format** | Primary: Display-referred linear `RGBA16F` (`1.0 = 203 nits`)<br>Secondary: Full-range 10-bit PQ (`[0..1023]`, dithering OFF, RGB 4:4:4) or 8-bit piecewise sRGB | Allows reusing Tier 0–2 working-unit comparator AND Tier 0–2 PQ secondary gate verbatim. |

### 4.4 Exact Probe Set (Frames Rendered on All Backend Legs)
1. **`E3-P1` — Neutral Log-Exposure Ramp & Middle-Gray Anchor Chart (`512×512`)**:
   - 25-stop log ramp from `-10 EV` to `+14 EV` around `0.18` (`~1.76e-4` to `~2949` working units), plus discrete constant patches at exact anchors: `0.0`, `0.001`, `0.01`, `0.128` (BT.2408 26 nits), `0.18` (ACES middle gray), `1.0` (203 nits), `4.926` (1000 nits), `19.70` (4000 nits), `49.26` (10,000 nits).
2. **`E3-P2` — 3D Gamut Lattice Cube (`33³ = 35,937` colors packed into `512×512`, 2×2 blocks)**:
   - Covers uniform log-encoded lattice across in-gamut BT.709, P3-D65, BT.2020, and saturated out-of-gamut AP0/AP1 primaries across luminances `1e-3` to `1000.0` working units. Tests gamut compression smooth-hull behavior across all hue angles.
3. **`E3-P3` — `aces-core` Bug-Quarantine & Numerical Edge-Case Probe (`512×512`)**:
   - Dedicated regression tiles targeting known 2026 `aces-core` issues (`1797723000001` Q2, T3-2):
     - **Tile block `#166` (`limit_J_max` NaN stress)**: Extreme high-luminance saturated primaries (`L ∈ [10^2 .. 65504]`) and near-black negatives.
     - **Tile block `#168` (upper-hull gamma lookup stress)**: Fine hue/lightness sweep right along the upper display gamut cusp boundary.
     - **Tile block `#169` (`remap_M` discontinuity stress)**: High-chroma sweep across the `remap_M` piecewise transition boundary.
     - **Tile block `IEEE`**: Exact `0.0`, `-0.0`, subnormal fp16 values (`2^-24 .. 2^-15`), negative working-space BT.2020→BT.709 components (`[-2.0, 0.0)`), and `65504.0`.
   - **Hard requirement**: `nan_count == 0` and `inf_count == 0` on both the OCIO oracle AND every GPU backend leg; any NaN on the OCIO oracle itself blocks pinning that OCIO patch version and requires bumping to a patched release!
4. **`E3-P4` — End-to-End Bloom + Tone-Map Composition & Highlight-Masking Falsifier (`512×512`)**:
   - Takes the composed outputs of `E1-P4` (thresholdless Jimenez+Karis bloom) and `E2-P3` (soft-knee bloom) and runs them through the tone-mapper on every leg.
   - **Masking falsifier sub-probe (`E3-P4-mask`)**: Perturbs a single `32×32` highlight tile in the pre-tonemap linear buffer by `+10%`, `+50%`, and `+200%` at $L \in \{10, 50, 500\}$ working units, then measures both the **pre-tonemap linear delta** (huge failure) and the **post-tonemap delta** (compressed), quantifying the exact compression attenuation ratio $\kappa(L, L_{\text{peak}})$.

### 4.5 Measured Variables & What Gets Frozen in the Amendment
- **Measured variables**:
  - `nan_count`, `inf_count` (must be `0` across `E3-P1..E3-P4`, especially `E3-P3`).
  - `oracle_f64_vs_ocio_f32_max_abs` (validates OCIO `OPTIMIZATION_NONE` precision floor against `aces-core` pure binary64).
  - Display-referred linear `RGBA16F` working-unit diff (`max_abs`, `p99`, `p99.9`, `rel_p99.9`, `F`, `max_tile_mean`, `max_tile_outlier_pct`) for G1 vs. G2 across every `(EV, L_peak, primaries)` cell and every backend leg pair.
  - Secondary PQ 10-bit code-value diff (`max |dCV|`, `% pixels with |dCV| ≤ 1`, histogram of `|dCV|`) and SDR 8-bit `max d(p)` in `1/255` units.
  - Sensitivity Jacobian across `EV` and `L_peak`: worst-case cell vs. default `(EV = 0.0, L_peak = 1000 nits)` cell.
  - Highlight-compression attenuation ratio $\kappa(L, L_{\text{peak}})$ on `E3-P4-mask`.
- **Items frozen in the post-U7 amendment (informed by Exp 3, ALL pinned at amendment time, NOT now)**:
  1. Exact **OpenColorIO release version** (`≥ 2.5.0`), **built-in config URI + SHA-256**, and **`aces-core` patch/commit** verified clean on `E3-P3` (`#166/#168/#169`).
  2. Exact **GPU shader contract** (analytical WGSL G1 vs. pinned LUT G2, determined by which meets tight cross-vendor parity without cusp artifacts).
  3. Exact **working-unit → ACES2065-1 scale bridge $k_{\text{scale}}$** and Bradford/primaries matrix (resolved from `E3-P1`).
  4. Default normative post-tonemap test configuration: `EV = 0.0`, `0.18` middle gray anchor, `203 nits` diffuse white, **`1000 nits` Rec.2020 PQ** default HDR display target (ICC.1/ISO 22028-5) + **`100 nits` Rec.709** SDR display target.
  5. Calibrated **Tier-3C (Post-Tonemap)** numeric bounds (`abs_tm`, `rel_tm`, `F_tm`, `T_tm`, PQ `|dCV|`) — strictly `⟨TBD: from Exp 3⟩`.

---

## 5. Experiment 4 — Strictly Advisory Perceptual Correlation Baseline (HDR-FLIP & `pycvvdp`)

> **NON-GATING CONSTRAINT (V:532 & T3-4)**: Neither NVIDIA HDR-FLIP nor ColorVideoVDP (`pycvvdp`) may become a CI release gate. Experiment 4 exists strictly to (a) establish reproducible per-fixture pinning for HDR-FLIP so directional reports do not drift across runs, (b) document `pycvvdp`'s cross-backend variance and proper physical-nit invocation, and (c) calibrate **informational / review-warning bands** correlating numeric Tier-3 working-unit errors with human visual perception.

### 5.1 Research Question & Hypotheses
- **Question**: Across the Exp 1–3 corpus and a controlled synthetic perturbation ladder, how do exposure-pinned HDR-FLIP and `pycvvdp` JOD scores correlate with working-unit numeric metrics (`d(p)`, `F`, `tile_mean`), what per-fixture `(cstart, cstop, numExposures)` pins prevent FLIP auto-exposure drift, and how large is `pycvvdp`'s own backend nondeterminism (`cpu` vs `mps` vs `cuda`)?
- **Hypotheses**:
  - **H4a (FLIP non-portability under auto-exposure)**: Widening `[cstart, cstop]` by $\pm 2$ stops monotonically increases or maintains per-pixel max HDR-FLIP, proving that auto-exposure or unpinned ranges invalidate cross-run comparability; pinning `(cstart, cstop, numExposures, tonemapper="aces", ppd=67.02)` per fixture makes HDR-FLIP deterministic across hosts.
  - **H4b (`pycvvdp` physical-nit & backend variance)**: Scaling linear working units to physical cd/m² (`L_nits = working_units * 203.0`) under `--display standard_hdr_linear` prevents the 1-nit-peak footgun, while comparing `pycvvdp` on CPU vs. Apple Silicon MPS vs. CUDA reveals non-zero tool-induced JOD variance $\Delta\text{JOD}_{\text{tool}} > 0$ (confirming why `pycvvdp` stays strictly advisory).
  - **H4c (Perceptual sanity of numeric Tier-3 candidates)**: Candidate numeric Tier-3A/3B/3C bounds derived in Exp 1–3 map to sub-threshold perceptual differences (low mean/p99 HDR-FLIP and minimal JOD drop), whereas real visual defects (e.g., `T3-M1..M3`, dropped bloom, wrong exposure, highlight clipping, banding) produce clear perceptual separation.

### 5.2 Exact Advisory Metrics Protocol

#### 5.2.1 NVIDIA HDR-FLIP Pinning Protocol
- **Tool pin**: Exact `NVlabs/flip` version (`≥ v1.7`, fixing zero-median auto-exposure edge case) or `oiiotool --flip` version + SHA recorded in the calibration manifest.
- **Fixed global parameters**: `tonemapper = "aces"`, `ppd = 67.02` (standard reference viewing geometry from Andersson et al. 2021).
- **Per-fixture exposure pinning procedure (frozen once per fixture in Jing manifest)**:
  1. Run HDR-FLIP auto-exposure **once** on the canonical `cpu-f64` (rounded to fp16) reference image (pair: reference vs. itself or reference + tiny `1e-4` probe) to inspect the auto-computed `(cstart_auto, cstop_auto, numExposures_auto)`.
  2. Verify coverage against the fixture's known dynamic range $[L_{\min}, L_{\max}]$ in working units so both dark shadow features (`~1e-3`) and highlight features (`~50+`) fall inside at least one exposure slice.
  3. Round `cstart` and `cstop` to clean `0.5`-stop boundaries and fix `numExposures = round((cstop - cstart) / step) + 1` (e.g., `step = 1.0` stop).
  4. Commit the exact tuple `{:cstart ..., :cstop ..., :num-exposures ..., :tonemapper "aces", :ppd 67.02}` into the fixture's Jing manifest. **Auto-exposure is FORBIDDEN during CI or cross-host comparison runs.**
- **Negative-channel preprocessing rule**: HDR-FLIP requires nonnegative linear RGB. Clamp `max(C, 0.0)` before passing to FLIP, and log `negative_channel_clamped_pixels` alongside the FLIP report so wide-gamut negative BT.2020→BT.709 errors are never silently hidden (numeric linear-light gates remain un-clamped!).
- **Sensitivity audit (run once in Exp 4)**: Re-evaluate a representative subset (`E1-P1`, `E1-P4`, `E3-P4`) with `[cstart - 2, cstop + 2]` and with unpinned auto-exposure to empirically document the exact score shift.
- **Logged outputs (advisory JSON row)**: `mean_flip`, `weighted_median_flip`, `p95_flip`, `p99_flip`, `max_flip`, `exposure_map_histogram`, `negative_channel_clamped_pixels`, plus full pinned parameter tuple.

#### 5.2.2 ColorVideoVDP (`pycvvdp`) Protocol
- **Environment pin**: Exact `pycvvdp` version (e.g. pinned `v0.5.7` or `v0.6.x` release wheel SHA), exact `torch` version, `ffmpeg`/`freeimage` versions, and execution backend (`cpu` / `mps` / `cuda`).
- **Physical-nit conversion & guard assertion**:
  - Input conversion: `L_nits = clamp_nonnegative(working_units) * 203.0` (exact §3.3 BT.2408 diffuse-white anchor), written as uncompressed linear float32/float16 OpenEXR (or in-memory float32 tensor in physical cd/m²).
  - Mandatory CLI/API flag: `--display standard_hdr_linear` (for pre-tonemap / HDR linear frames) and appropriate display spec for `SDR-100nit` vs. `HDR-1000nit` post-tonemap frames.
  - **Footgun guard assertion**: Harness asserts `max(L_nits) > 10.0` on HDR fixtures (aborting with a diagnostic error if someone accidentally passed `[0..1]` normalized values to `standard_hdr_linear`, which would silently interpret peak luminance as 1 nit!).
- **Mandatory reproducibility string**: Every run logs the verbatim `pycvvdp` provenance banner (version, `pix/deg`, display model name, peak luminance, device backend) into the advisory report.
- **Tool-variance audit (Exp 4 only)**: Run 20 selected Exp 1–3 pairs on `cpu`, `mps` (Apple Silicon), and `cuda` (if available) to record $\Delta\text{JOD}_{\text{tool}} = \max_{\text{dev}_1, \text{dev}_2} |\text{JOD}_{\text{dev}_1} - \text{JOD}_{\text{dev}_2}|$ and wall-clock ms/frame per device.

### 5.3 Controlled Perturbation Ladder & Correlation Corpus
Experiment 4 evaluates both metrics over **two** datasets:
1. **Real cross-backend corpus**: All `(GPU leg vs. cpu-f64)` and `(cross-hardware GPU vs. GPU)` image pairs collected in Experiments 1, 2, and 3 (both pre-tonemap linear and post-tonemap display-referred).
2. **Synthetic perturbation ladder** (applied to `E1-P4`, `E2-P2`, and `E3-P4` reference frames):
   - **P-Gain**: Uniform multiplicative scale errors `{+0.2%, +0.5%, +1%, +2%, +5%, +10%}`.
   - **P-Floor**: Uniform additive shadow lift `{1e-4, 5e-4, 2e-3, 1e-2}` working units.
   - **P-BloomTile**: Localized error inside a single `32×32` tile (`{1×, 2×, 5×, 10×}` candidate `T_3A`).
   - **P-Contour**: Threshold-band flip error on `E2-P2` at `s ∈ {0.0, 0.25, 0.5}` (testing visual salience of hard-threshold vs. soft-knee contour flips).
   - **P-Banding**: 10-bit PQ quantization (`±1 CV`, `±2 CV`, `±4 CV`) converted back to linear light (testing perceptual visibility of PQ code-value steps).

### 5.4 Measured Variables & Advisory Outputs
- **Correlation statistics**: Spearman rank correlation $\rho$ and scatter envelopes linking `(mean_d, p99_d, max_tile_mean_d, F)` to `(mean_flip, p99_flip, ΔJOD = 10.0 - JOD)` per operation class (Tier-3A, Tier-3B, Tier-3C).
- **Outputs fed to the post-U7 amendment (strictly advisory)**:
  1. Per-fixture frozen HDR-FLIP `(cstart, cstop, numExposures)` manifest entries.
  2. Advisory diagnostic bands (e.g., "nominal / inspect / anomaly" dashboard ranges for `mean_flip`, `p99_flip`, and `ΔJOD`) — strictly `⟨TBD: from Exp 4⟩` and explicitly labeled **non-gating**.
  3. Quantified `pycvvdp` cross-device drift $\Delta\text{JOD}_{\text{tool}}$ and runtime cost table justifying continued non-gating status.

---

## 6. Operation-Class Traceability Matrix (Experiments → Prospective Tier-3 Bounds)

| Operation Class | Scope | Primary Gate Stage | Source Experiment(s) | Bound Parameters to Calibrate (ALL Unpinned Now) |
| :--- | :--- | :--- | :--- | :--- |
| **Tier-3A (Linear Multipass HDR / Thresholdless Bloom)** | Separable Gaussian, Dual-Kawase, thresholdless Jimenez (2014) 13-tap + Karis average + tent upsample + blend | **Dual-stage**: (1) per-pass isolation at pinned Tier-2 bounds; (2) composed scene-referred linear `RGBA16F` | **Exp 1** | `abs_3A(N) = ⟨TBD: from Exp 1⟩`, `rel_3A(N) = ⟨TBD: from Exp 1⟩`, `F_3A = ⟨TBD: from Exp 1⟩`, `T_3A = ⟨TBD: from Exp 1⟩`, `N_max = ⟨TBD: from Exp 1⟩` |
| **Tier-3B (Thresholded / Soft-Knee / Iterative Non-Linear Filters)** | Bright-pass prefilter ($b > T$ or soft knee $s$), downstream blur spillover, iterative bilateral / range-threshold filters | **Two-population partitioned** scene-referred linear `RGBA16F` (ref-only mask; never unmasked `max_abs` across hard $b > T$) | **Exp 2** (using Exp 1 linear bounds for Population A) | `δ_band = ⟨TBD: from Exp 2⟩`, `post_blur_mask_rule = ⟨TBD: from Exp 2⟩`, `band_abs/rel/F/T = ⟨TBD: from Exp 2⟩`, `mask_area_cap = ⟨TBD: from Exp 2⟩`, `s_min = ⟨TBD: from Exp 2⟩`, `iter_bounds(I) = ⟨TBD: from Exp 2⟩` |
| **Tier-3C (Post-Tone-Map Composition)** | ACES 2.0 Output Transform (pinned OCIO v2.5.0+ oracle), optionally composed after Tier-3A/3B; optional closed-form baselines (labeled approximations) | **Additive secondary stage** (pre-tonemap linear parity ALWAYS gated first): display-referred linear `RGBA16F` + PQ 10-bit / SDR 8-bit delivery check | **Exp 3** | `OCIO_ver / config_URI / aces_core_patch = ⟨TBD: pin at amendment time⟩`, `gpu_mode (G1 vs G2) = ⟨TBD: from Exp 3⟩`, `k_scale = ⟨TBD: from Exp 3⟩`, `abs_tm/rel_tm/F_tm/T_tm = ⟨TBD: from Exp 3⟩`, `pq_post_tm_dcv = ⟨TBD: from Exp 3⟩` |
| **Advisory Perceptual Diagnostics** | HDR-FLIP (per-fixture pinned exposures) & ColorVideoVDP (`pycvvdp`, `standard_hdr_linear`) | **STRICTLY NON-GATING** (logged directionally only) | **Exp 4** | Per-fixture `(cstart, cstop, numExposures) = ⟨TBD: from Exp 4⟩`, advisory warning bands `flip_warn / jod_warn = ⟨TBD: from Exp 4⟩`, `pycvvdp_ver = ⟨TBD: pin at amendment time⟩` |

---

## 7. Proposed Amendment Text SKELETON (NON-NORMATIVE — FOR POST-CALIBRATION ARCHITECT RULING)

> **WARNING — DRAFT SKELETON ONLY, NOT IN FORCE.**
> Every `⟨TBD: ...⟩` slot below MUST be populated from recorded, SHA-anchored Experiment 1–4 evidence runs and ratified by an Architect ruling before amending `docs/design/dao.postgraphics.v11.md` §9 or `test/fixtures/postgraphics/v11/p3/video/media/colour-facts.edn`. Until then, V:532's prohibition on Tier-3 and post-tone-map runs remains strictly in force.

### 7.1 Draft Skeleton for `docs/design/dao.postgraphics.v11.md` §9 (Replacing the Tier-3 / Post-Tonemap Deferral Sentences of V:532)

```markdown
Tier 3 (multipass HDR effects, bloom, iterative/threshold filters) and post-tone-map
comparison are gated under three calibrated sub-classes, all inheriting the Tier 0–2
RGBA16F capture contract (linear BT.709, premultiplied alpha, 1.0 = 203 nits,
binary64 oracle rounded once RNE to binary16, metric in binary32+, 32×32 clipped
tiles, 4F tile-outlier cap, and unconditional zero NaN/Inf on every pass and output):

- **Tier 3A (linear non-expansive multipass HDR and thresholdless bloom):** Covers
  normalized positive-weight linear passes (separable Gaussian, Dual-Kawase) and the
  primary deterministic bloom probe (thresholdless Jimenez 13-tap downsample with
  Karis average on mip 0→1, f32 tap accumulation, clamped nonnegative Karis luma,
  9-tap tent upsample, and additive blend) up to N ≤ ⟨TBD: from Exp 1⟩ passes/levels.
  Enforces a dual-stage gate: (a) per-pass isolation of every linear pass against the
  pinned Tier-2 bounds (abs = 2e-4, rel = 0.005, F = 0.2%, T = 0.002); and (b)
  composed scene-referred linear RGBA16F parity with abs = ⟨TBD: from Exp 1⟩,
  rel = ⟨TBD: from Exp 1⟩, F = ⟨TBD: from Exp 1⟩, T = ⟨TBD: from Exp 1⟩.

- **Tier 3B (thresholded, soft-knee, and iterative non-linear HDR filters):** Never
  evaluated by unmasked max_abs across a hard binary threshold b > T. Thresholded
  and soft-knee (s ≥ ⟨TBD: from Exp 2⟩) bloom prefilters use a reference-only
  two-population partition derived strictly from the binary64 oracle input
  (|b_ref - T| > δ_band vs. ≤ δ_band, with δ_band = ⟨TBD: from Exp 2⟩ and post-blur
  footprint rule = ⟨TBD: from Exp 2⟩): the away-from-threshold population inherits
  Tier-2 (prefilter) or Tier-3A (post-blur) bounds verbatim; the threshold-band
  population is bounded (never binary-excluded) at band_abs = ⟨TBD: from Exp 2⟩,
  band_rel = ⟨TBD: from Exp 2⟩, band_F = ⟨TBD: from Exp 2⟩,
  band_T = ⟨TBD: from Exp 2⟩, with mask area ≤ ⟨TBD: from Exp 2⟩ and whole-frame
  unmasked mean ≤ ⟨TBD: from Exp 2⟩. Iterative range-thresholded filters up to
  I ≤ ⟨TBD: from Exp 2⟩ iterations require abs = ⟨TBD: from Exp 2⟩,
  rel = ⟨TBD: from Exp 2⟩, F = ⟨TBD: from Exp 2⟩, T = ⟨TBD: from Exp 2⟩.

- **Tier 3C (post-tone-map comparison — additive gate only):** Pre-tone-map
  scene-referred linear parity remains the primary release gate; post-tone-map
  comparison never substitutes for it. The canonical tone-map oracle is ACES 2.0
  Output Transform evaluated via OpenColorIO ⟨TBD: pin exact release ≥ v2.5.0 at
  amendment time⟩, built-in config `⟨TBD: pin config URI + SHA-256 at amendment
  time⟩`, `aces-core` patch `⟨TBD: pin patch resolving #166/#168/#169⟩`, CPU
  `OPTIMIZATION_NONE`, with working-unit→ACES2065-1 scale bridge
  k_scale = ⟨TBD: from Exp 3⟩, middle gray = 0.18, diffuse white = 203 nits,
  default exposure EV = 0.0, default HDR target = 1000 nits Rec.2020 PQ
  (ICC.1/ISO 22028-5) and SDR target = 100 nits Rec.709. GPU shader contract:
  ⟨TBD: analytical WGSL vs. pinned LUT size from Exp 3⟩. Post-tone-map display-
  referred linear RGBA16F bounds: abs = ⟨TBD: from Exp 3⟩, rel = ⟨TBD: from Exp 3⟩,
  F = ⟨TBD: from Exp 3⟩, T = ⟨TBD: from Exp 3⟩; secondary PQ 10-bit delivery check
  |dCV| ≤ ⟨TBD: from Exp 3⟩ for ≥ ⟨TBD: from Exp 3⟩% and max |dCV| ≤ ⟨TBD: from
  Exp 3⟩. Closed-form alternatives (Reinhard Extended with pinned luminance mode and
  L_white; Stephen Hill SDR fit) are permitted only as explicitly labeled
  approximations/baselines, never canonical ACES. AgX is excluded unless exact OCIO
  config commit and LUT binary hashes are pinned.

- **Advisory perceptual diagnostics (non-gating):** HDR-FLIP (`tonemapper="aces"`,
  `ppd=67.02`, explicit per-fixture `(cstart, cstop, numExposures)` pinned in Jing
  manifests; auto-exposure forbidden) and ColorVideoVDP (`pycvvdp`
  ⟨TBD: pin version at amendment time⟩, `--display standard_hdr_linear`, working
  units scaled by 203.0 cd/m², full reproducibility string logged) are reported
  directionally with advisory inspection bands ⟨TBD: from Exp 4⟩ and are NEVER
  release gates.

- **Platform coverage ledger:** Calibration evidence covers ⟨TBD: list executed
  legs at amendment time⟩; any unprovisioned leg (e.g., hardware D3D12 if only WARP
  was available) remains explicitly OPEN per §9 (V:505).
```

### 7.2 Draft Skeleton Extension for `test/fixtures/postgraphics/v11/p3/video/media/colour-facts.edn`

```edn
;; NON-NORMATIVE DRAFT SKELETON — DO NOT LAND BEFORE EXP 1–4 EXECUTION & RULING
:tier-3 {:status :tbd-pending-exp-1-4
         :finite-guard {:nan 0 :inf 0}
         :tier-3a-linear-multipass
         {:classes "separable Gaussian, Dual-Kawase, thresholdless Jimenez+Karis bloom"
          :per-pass-gate :tier-2
          :max-passes :TBD-from-Exp-1
          :abs :TBD-from-Exp-1
          :rel :TBD-from-Exp-1
          :outlier-percent :TBD-from-Exp-1
          :tile-mean :TBD-from-Exp-1}
         :tier-3b-threshold-iterative
         {:hard-threshold-unmasked-max-abs :forbidden
          :min-soft-knee :TBD-from-Exp-2
          :delta-band :TBD-from-Exp-2
          :post-blur-mask-rule :TBD-from-Exp-2
          :away-population-gate :tier-2-or-tier-3a
          :band {:abs :TBD-from-Exp-2
                 :rel :TBD-from-Exp-2
                 :outlier-percent :TBD-from-Exp-2
                 :tile-mean :TBD-from-Exp-2
                 :max-mask-area-percent :TBD-from-Exp-2
                 :whole-frame-mean-cap :TBD-from-Exp-2}
          :iterative {:max-iterations :TBD-from-Exp-2
                      :abs :TBD-from-Exp-2
                      :rel :TBD-from-Exp-2
                      :outlier-percent :TBD-from-Exp-2
                      :tile-mean :TBD-from-Exp-2}}
         :tier-3c-post-tonemap
         {:role "additive secondary gate; pre-tone-map linear parity remains primary"
          :oracle {:engine :opencolorio
                   :version :TBD-pin-at-amendment-gte-2.5.0
                   :config-uri :TBD-pin-at-amendment
                   :config-sha256 :TBD-pin-at-amendment
                   :aces-core-patch :TBD-pin-at-amendment-166-168-169
                   :optimization :OPTIMIZATION_NONE}
          :anchors {:middle-gray 0.18
                    :diffuse-white-nits 203
                    :working-to-aces-scale :TBD-from-Exp-3
                    :default-exposure-ev 0.0
                    :default-hdr-peak-nits 1000
                    :default-hdr-target :TBD-pin-at-amendment
                    :default-sdr-target :TBD-pin-at-amendment}
          :gpu-contract :TBD-from-Exp-3
          :linear-display-referred {:abs :TBD-from-Exp-3
                                    :rel :TBD-from-Exp-3
                                    :outlier-percent :TBD-from-Exp-3
                                    :tile-mean :TBD-from-Exp-3}
          :pq-10-bit {:within-code :TBD-from-Exp-3
                      :within-code-percent :TBD-from-Exp-3
                      :max-dcv :TBD-from-Exp-3}}
         :advisory-only {:gating false
                         :hdr-flip {:version :TBD-pin-at-amendment
                                    :tonemapper "aces"
                                    :ppd 67.02
                                    :auto-exposure :forbidden
                                    :fixture-pins :per-fixture-in-manifest
                                    :warning-band :TBD-from-Exp-4}
                         :pycvvdp {:version :TBD-pin-at-amendment
                                   :display "standard_hdr_linear"
                                   :nit-scale 203.0
                                   :log-repro-string true
                                   :warning-band :TBD-from-Exp-4}}}
```

---

## 8. Post-U7 (P4) Execution Sequence & Handoff Checklist

To execute this design cleanly as an execute-and-record P4 amendment cycle:

1. **Step 0 — Plumbing & Tier 0–2 Smoke (`P4-HDR-0`)**: Land `fmt == 3` (`rgba16float`) readback support + finite-value guard + working-unit comparator in replay tooling; prove Tier-0 strict fp16 smoke (`0.0`, `-0.0`, `2^-14`, `0.18`, `1.0`, `49.26`, `65504.0`, negative BT.2020→BT.709) passes with `abs = 1e-6, rel = 0.001, F = 0%` on every provisioned leg.
2. **Step 1 — Execute Exp 1**: Render `E1-P1..E1-P4` across all legs, archive raw `RGBA16F` captures + `f32` buffer diagnostics + SHA-256 manifests, verify isolated per-pass Tier-2 compliance, compute $\gamma_\infty(N)$ and $\alpha_{\text{rms}}(N)$, and tabulate candidate Tier-3A envelopes.
3. **Step 2 — Execute Exp 2**: Render `E2-P1..E2-P4` + iterative bilateral sweep, run offline $\delta_{\text{band}}$ and post-blur mask sweeps, confirm 100% kill rate on `T3-M1..T3-M3`, and tabulate candidate Tier-3B partition + iterative envelopes.
4. **Step 3 — Execute Exp 3**: Stand up pinned OCIO v2.5.0+ `OPTIMIZATION_NONE` harness, confirm `E3-P3` zero-NaN pass (`#166/#168/#169`), resolve $k_{\text{scale}}$ and G1-vs-G2 GPU mode, sweep `(EV, L_peak)`, record `E3-P4-mask` highlight compression ratios, and tabulate candidate Tier-3C bounds.
5. **Step 4 — Execute Exp 4**: Pin per-fixture HDR-FLIP `(cstart, cstop, numExposures)` tuples, run HDR-FLIP and `pycvvdp` (`--display standard_hdr_linear`, `× 203.0` nits) over the Exp 1–3 corpus + synthetic perturbation ladder, record `pycvvdp` cross-device drift $\Delta\text{JOD}_{\text{tool}}$, and tabulate strictly advisory warning bands.
6. **Step 5 — Amendment Ruling**: Deliver the complete evidence packet (raw metrics tables, manifests, open-leg disclosure for `d3d12-hw` if unprovisioned, and filled §7 skeleton) to the Architect for formal ratification into `docs/design/dao.postgraphics.v11.md` §9 and `colour-facts.edn`.

---

## Honest Handback & Explicit Non-Pinning Confirmation
- **Read-only compliance**: Only the requested findings file (`collab/dao-postgraphics/1797735800000-researcher-hdr-tier3-calibration-design.gemini-4-neon-high.findings.md`) was written; no source, spec, fixture, or tooling file was modified.
- **No fabricated pins**: Zero normative Tier-3 or post-tonemap numeric thresholds were pinned. All already-pinned Tier 0–2 numbers cited in §0.2 / §2.1 / §7.1 are reproduced verbatim from `docs/design/dao.postgraphics.v11.md` (V:532) and `test/fixtures/postgraphics/v11/p3/video/media/colour-facts.edn`; all prospective Tier-3 / post-tonemap bounds and advisory bands remain `⟨TBD: from Exp n⟩` pending post-U7 execution.
- **Filename note**: The prompt cited `1797721600000-gemini-desktop-hdr-tier3-calibration.gemini-4-neon.findings.md`; both `1797721600000-gemini-desktop-hdr-tolerances.gemini-4-neon.findings.md` and `1797723000001-gemini-desktop-hdr-tier3-calibration.gemini-4-neon.findings.md` were read from disk and reconciled here.
