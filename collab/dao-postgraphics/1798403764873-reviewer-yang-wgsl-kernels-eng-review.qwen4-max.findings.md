Completed-GMT: 2026-12-27 21:05:00 GMT
Completed-Local: 2026-12-28 04:05:00 WIB
Coding-Agent: qwen
Session-ID: 037fe63d-9765-4b5f-ac35-e474016b6f08

# Engineering Review: `yang.postgraphics.kernels.md` + `yang.wgsl.md`

Read-only adversarial review. Every claim checked against `uast.cljc` (1508 lines, read in full), `source.cljc`, `mesh_unlit.cljc`, `draw2d.cljc`, `mesh.cljc`, `post.cljc`, `cascades.cljc`, `media.cljc`, `depth.cljc`, `srgb_transfer_test.clj`, `subsystems.edn`, and `dao.postgraphics.v11.md` §2.1.2/§3.1/§3.2/§3.2.1/§6.1/§9. No files modified.

## Actionable findings

### P1 — blocks slice gates as written

**P1-1 | docs/design/yang.wgsl.md:145 | syntax-quote bug in `chebyshev-fn` pilot**
`[:return [:- [:+ [:call :vec3f [:f32-lit (nth series 0)]] ...]]` sits inside the backquote with `(nth series 0)` **not unquoted**. Syntax-quote turns it into the literal list `(clojure.core/nth <ns>/series 0)` (CLJ) / `(cljs.core/nth ...)` (CLJS) — data, not the coefficient string. The `:f32-lit` validator gets a list; cross-runtime EDN differs (`clojure.core` vs `cljs.core`), breaking the wgsl-1 byte-identity gate. The `~@(for ...)` body is fine (unquoted); only the return line is broken. Contrast `source.cljc:143` which evaluates `(series 0)` at runtime.
**Fix:** `[:f32-lit ~(nth series 0)]`; add a CLJ/CLJS golden-EDN fixture for `chebyshev-fn` to wgsl-1.

**P1-2 | docs/design/yang.wgsl.md:167,169 | pilot examples violate the doc's own grammar**
- Line 167: `[:call :sample_image [[:. :f :uv]]]` — extra vector. Grammar (line 93) is `[:call :fn-or-ctor arg ...]`; the arg must be `[:. :f :uv]`. Flattening applies to declaration/statement lists, not call args.
- Line 169: `[:. :f :color :rgb]` — ternary, but grammar (line 91) is binary `[:. expr :field]`. Must be `[:. [:. :f :color] :rgb]`.
As written the pilot cannot emit `sample_image(f.uv)` / `linear_rgb(f.color.rgb)` from `mesh_unlit.cljc:18-21`.
**Fix:** correct both forms; add grammar-conformance fixtures for every §4 example to wgsl-2.

**P1-3 | docs/design/yang.wgsl.md:118,206 ↔ src/cljc/yang/postgraphics/wgpu/shaders/source.cljc:9 | circular namespace dependency**
`yang.wgsl/emit` computes `:content-hash` via `source/content-hash` (line 118), while wgsl-2 (line 206) migrates `source.cljc` itself to `yang.wgsl` with "zero raw `(str ...)` templates". The test reads `source/srgb-functions`, `source/output-transfer`, `source/srgb-input` **as strings** (`srgb_transfer_test.clj:42-48,489-509,656-676`), and `mesh.cljc:15`, `draw2d.cljc:20` etc. compose those strings — so `source.cljc` must keep its string API, which without `str` templates requires calling `yang.wgsl/emit` → `source → yang.wgsl → source` require cycle; CLJ/CLJS compilation fails.
**Fix:** `yang.wgsl` should hash directly via `dao.host.{bytes,hash,text}` (the actual leaf deps of `content-hash`, `source.cljc:1-6,9-16`), or extract `content-hash` into a leaf ns (e.g. `yang.wgsl.hash`) that both require. State this in §3.4 and wgsl-2.

**P1-4 | docs/design/yang.wgsl.md:118,139,145,206 ↔ test/yang/postgraphics/wgpu/srgb_transfer_test.clj:481-509 | wgsl-2 "test passes unchanged" contradicts the pilot**
The test regex-parses emitted text with exact formatting: `step-pattern` (line 481) demands 4-space indent, `vec3<f32>(c) + w * bK - bJ;` with **no extra parentheses**; `return-pattern` (485) and `map-pattern` (489) likewise; `body` (492) locates functions by exact marker strings. But the pilot emits `vec3f(...)` (lines 139,145 — a legal WGSL alias, but not the regex spelling) and §3 pass 4 (line 118) promises "exact parenthesization", which would produce `(vec3<f32>(c) + (w * bK))` — no regex match. The gate "passes unchanged with identical Chebyshev error bounds" is unachievable with the doc's own pilot unless the emitter byte-reproduces legacy formatting.
**Fix:** either pin the canonical formatter to the legacy layout for these helpers (and use `vec3<f32>` spelling), or amend the wgsl-2 gate to permit test updates with re-proven bounds — explicitly, not silently.

**P1-5 | docs/design/yang.wgsl.md:72-93,186 | grammar cannot express the corpus it claims to unify**
§5 (line 186) claims one emitter for `draw2d, mesh, post, cascades, depth, media`, and §1 (line 31) claims barriers/atomics coverage. Missing forms, all used in production shaders:
- `continue` — `mesh.cljc:54`, `post.cljc:103,105,107,137`
- `while` + `index++` — `cascades.cljc:80-81`
- `switch`/`case`/`default` — `cascades.cljc:86-91`
- bitwise/shift `>>`, `<<`, `&` — `media.cljc:32-33,39,95`, `post.cljc:41` (note `[:& expr]` at line 89 is address-of; bitwise-and needs a distinct tag)
- expression statements (`textureStore(...);`, barriers, atomics) — `media.cljc:109`; §2.3 has no expression-statement form
- `texture_storage_2d<rgba8unorm, write>` type — `media.cljc:104`; absent from §2.2
- array type constructor `array<f32, 5>(...)` — `post.cljc:202`; `:call` takes a keyword ctor, not a type vector
- atomic types (`atomic<u32>`) — claimed at line 31, absent from §2.2
**Fix:** extend the grammar (or explicitly scope wgsl-3/§5 to the subset and defer the rest) before claiming corpus unification; add a corpus-coverage fixture enumerating every construct in all seven shader namespaces.

**P1-6 | docs/design/yang.wgsl.md:84-85,118,205 | cross-runtime float formatting unspecified**
The byte-identity gate assumes `1.0` prints as `1.0` everywhere. In CLJS `(str 1.0)` → `"1"`; CLJ → `"1.0"`. Exponent forms diverge too (CLJ `1.0E-6` vs JS `1e-6`/`0.000001`; the corpus uses `1e-6`, `draw2d.cljc:159`). `[:f32 2]` → `2.0` (line 85) needs the same rule. Without a pinned canonical algorithm the wgsl-1 gate is unachievable and `:content-hash` diverges per runtime.
**Fix:** specify the formatter in §3: shortest round-trip decimal of the binary64 value, force a `.0` when no fraction/exponent is present, lowercase `e`, no `+` in exponents, no leading-zero padding; golden fixtures on all four runtimes.

**P1-7 | docs/design/yang.postgraphics.kernels.md:87,106,113 | WGSL buffer-layout rules unaddressed**
`[:array t n]` → `array<t, n>` (line 87) is **illegal in the uniform address space unless element stride is a multiple of 16 bytes** (WGSL spec). UAST admits `[:array :f32 64]`, `[:array [:vec :f32 2] n]` fields (`uast.cljc:96-103,172-177`), and `max-field-length` is 1,000,000 (`uast.cljc:50-52`) — 4 MB, far beyond `maxUniformBufferBindingSize` (65536). The doc never assigns address spaces to `:fields`, never specifies params-struct packing (vec3 align 16, uniform array stride 16), and `field_F[u32(idx)]` (line 106) ignores the struct wrapper storage buffers require. The kern-1 Naga gate will fail on the first scalar-array field bound as uniform.
**Fix:** fields → `var<storage, read>`; params → uniform struct with an explicit deterministic WGSL layout algorithm plus a host-side packing mirror; add layout fixtures (scalar arrays, vec3 members, nested arrays) to kern-1.

**P1-8 | docs/design/yang.postgraphics.kernels.md:95 | `select` lowering illegal for matrix/array-typed `:if`**
WGSL `select(f, t, cond)` accepts scalar/vector `T` only. UAST `:if` requires only equal branch types (`uast.cljc:670-694`), so `[:mat :f32 4]` and array-typed branches are admissible (e.g. both branches `:read` of array fields). The rule "both branches pure value expressions … emit `select`" emits invalid WGSL for those. (Argument order `select(else, then, cond)` itself is **correct** — verified against `source.cljc:155,160`.)
**Fix:** restrict branchless `select` to scalar/vector result types; fall back to the `var`/`if` form for matrices and arrays.

**P1-9 | docs/design/yang.postgraphics.kernels.md:117-120 | "one concrete numeric discrepancy" is false — further CPU↔WGSL parity gaps**
Verified against `uast.cljc` (all beyond `:round`/`:mod`):
- **Vector comparisons mistyped:** `:less` etc. over vectors are typed scalar `:bool` (`uast.cljc:268-273,348-357`) but `evaluate` lifts elementwise to a bool **vector** (`uast.cljc:1377-1382`), and WGSL `<` on vectors yields `vecN<bool>`. Worse, `check-output`'s `finite-value?` requires `number?` (`uast.cljc:1459-1463`), so **every `:bool`-typed output is refused `:nonfinite-output`**, and a vector-comparison `:if` test is a truthy vector in CLJ.
- **`:u32` cast clamps negatives to 0** (`uast.cljc:1386`); WGSL `u32(-1.0)` is indeterminate. `:i32` trunc (`:1385`) has no range clamp; WGSL out-of-range conversion is indeterminate.
- **`:normalize` at zero length returns the input unchanged** (`uast.cljc:1357-1358`); WGSL `normalize(0)` is indeterminate/NaN.
- **`:pow`** uses `Math/pow` (`uast.cljc:1360`), defined for negative bases with integer exponents; WGSL `pow(e1 < 0)` is indeterminate.
- **Integer overflow:** `:add/:sub/:mul` use arbitrary-precision host ints (no i32/u32 wrap); WGSL wraps modularly. `range-of-call` (`uast.cljc:528-549`) proves intervals but never rejects results outside i32/u32 range.
- **`:mod` by zero** throws on CPU (Clojure `mod`, `uast.cljc:1347`) vs indeterminate in WGSL; and the proposed `x - y * floor(x / y)` lowering (line 120) is **ill-typed for integer operands** — WGSL `floor` requires floats.
**Fix:** expand kern-1 into a full parity audit table; fix `evaluate` typing/bool handling or refuse these cases at admission; pin integer-overflow, cast-range, and zero-divisor policies; give an integer-safe `:mod` lowering.

**P1-10 | docs/design/yang.postgraphics.kernels.md:133,177 ↔ dao.postgraphics.v11.md:208, uast.cljc:1484-1487 | exact-mode bitwise parity unachievable with the binary64 oracle**
v11 §3.2.1 exact mode requires "binary32 rounding after each operation and no reassociation or contraction"; `evaluate` is binary64 throughout (`uast.cljc:1484-1487`). kern-2 cites §3.2.1 for `:hash/advect` but only the visual-mode tolerance. A binary64 oracle cannot certify bitwise exact-mode parity, and deep chains (56-term Clenshaw) can exceed 2 f32 ULP versus per-op binary32 rounding — the sRGB test itself measures binary32 execution separately (`srgb_transfer_test.clj:540-575`) rather than through `evaluate`.
**Fix:** add an f32-rounding evaluation profile (round each op to binary32, no contraction) for exact mode; state visual-mode 2-ULP as a per-fixture empirical bound, not a guarantee.

### P2 — design gaps to resolve before implementation

**P2-1 | docs/design/yang.postgraphics.kernels.md:70,113 ↔ uast.cljc:1203-1221 | `:output-transfer` absent from `specialization-key`**
`compile-wgsl`'s basis adds `:output-transfer`, but `specialization-key` folds only `:manifest/:entry/:attribute-signature/:precision/:features` plus the graph key. Two specializations differing only in transfer emit different WGSL yet share one digest, violating "two calls with equal answers name one specialization" (`uast.cljc:1207`). Pipeline identity also carries `content-hash` (v11 §6.1), so aliasing is mitigated but not by the key.
**Fix:** fold `:output-transfer` into `:features` or extend the key; add a kern-1 fixture asserting distinct digests for `:linear` vs `:srgb-unorm`.

**P2-2 | docs/design/yang.postgraphics.kernels.md:23,125-133,177 | `yang.postgraphics.software` is a coverage gate, not a pixel evaluator**
`software.cljc:1-33` only decides whole-frame coverage and projects ops — no per-pixel loop, no compositing, no `uast` hook. The software rasterizer lives in `dao.postgraphics.raster` (exists), and CPU shading math in `wgpu/scene.cljc:1122-1230` (Blinn-Phong). §4's "for each covered pixel … composites" describes unbuilt machinery; kern-2 "wire … to evaluate" understates the work.
**Fix:** name the real seams (`dao.postgraphics.raster`, `wgpu/scene` CPU shade) and budget the pixel-evaluation/compositing layer explicitly in kern-2.

**P2-3 | docs/design/yang.wgsl.md:49 vs 133 | `[:fn]` opts arity ambiguity**
Grammar shows a required positional opts map (`[:fn name params ret opts & body]`, line 49), but `chebyshev-fn` (line 133) passes body statements with no opts. The emitter would misread `[:let :w ...]` as opts.
**Fix:** make opts optional (map?-dispatch) and document it; fixture both arities.

**P2-4 | docs/design/yang.wgsl.md:110-117 | "validated emitter" overstates the validator**
Pass 3 checks tags/identifiers/literals/duplicates only. No checks for runtime-sized-array placement (last struct member, storage only — the `draw2d.cljc:195-199` pattern), uniform stride, `@location` collisions, or entry-point IO rules. Naga gates catch these later, but §1's "validated" claim and the total-validation negative contract (§6) imply more.
**Fix:** add layout/placement checks, or explicitly delegate WGSL legality to Naga/WebGPU in the doc.

**P2-5 | docs/design/yang.postgraphics.kernels.md:89 ↔ docs/design/yang.wgsl.md:85 | literal-suffix policy inconsistent**
kernels.md claims "explicit type suffixes (`i32`, `u32`, `f32`)"; WGSL's f32 suffix is `f` (`2.0f`), and yang.wgsl emits `2.0` (AbstractFloat). AbstractFloat→f32 goes via f64 in Naga (double rounding) — bit-safe only when decimals are exact binary32 expansions (true for the pinned Chebyshev series, not for arbitrary frontend literals like `0.1`).
**Fix:** pin one policy across both docs: exact binary32 decimal expansion (via `Math/fround`-equivalent per runtime) plus `f`/`i`/`u` suffixes; specify the per-runtime binary32 rounding primitive.

**P2-6 | docs/design/yang.postgraphics.kernels.md:120 | `:mod` fix is CPU-side only; integer lowering missing**
"pin `:mod` semantics" — CPU already uses floor-mod (`uast.cljc:1347`, Clojure `mod`); the actual work is the WGSL lowering, which must be integer-safe (see P1-9) and handle `y = 0`. Also `range-of-call :mod` (`uast.cljc:541-543`) proves `[0, d-1]` only for positive single-value divisors — negative-divisor kernels admit but have no proved range, which the doc should state.
**Fix:** specify the lowering per operand type (float: `x - y*floor(x/y)`; integer: branchless floor-mod via truncated `%` plus sign correction), and the zero-divisor refusal policy.

### P3 — minor / clarifications

**P3-1 | docs/design/yang.postgraphics.kernels.md:93 | `:max-inline-depth` conflated with emission strategy**
The limit (8, `uast.cljc:470-476`) bounds nested `:invoke` proof depth (`uast.cljc:783-786`), not reuse. Emitting shared helper `fn`s is fine, but admission is per-call-site (inlined); a shared helper containing implicit-LOD `:sample` must not be reused across stages where one call site is compute. Clarify that helper emission preserves per-call-site specialization.

**P3-2 | docs/design/yang.wgsl.md:47 | builtin/attribute enumeration open-ended**
`{:builtin :position | ...}` should be a closed list or explicitly extensible; current corpus needs `position`, `vertex_index`, `instance_index` (`draw2d.cljc:203`), `global_invocation_id` (`media.cljc:107`) — all coverable. `depth.cljc` is pure matrix math (no WGSL), so no `frag_depth`/`@invariant`/`@interpolate` needed today; say so rather than implying coverage.

**P3-3 | docs/design/yang.postgraphics.kernels.md:176-179 | slice ordering implicit**
kern-1 ("implement `compile-wgsl`") precedes wgsl-4 ("wire `compile-wgsl` to emit via `yang.wgsl`"), so kern-1 must either build a temporary raw-string emitter (violating its own spirit) or depend on wgsl-1. Also wgsl-2 (source migration) should precede kern-1's sRGB splicing. Make the DAG explicit: wgsl-1 → wgsl-2 → kern-1 → {kern-2, wgsl-3, wgsl-4} → kern-3 → kern-4; kern-5 independent after kern-1.

## Verified items (no finding)

- **Schema/limits claims accurate:** `:version 1`, stages `#{:vertex :fragment :compute}`, `:fold/:read/:sample/:invoke/:constants/:fields/:textures`, `:dpdx/:dpdy/:fwidth`, `:max-inline-depth 8`, `:loop-bound 64`, `:max-work 4096` all match `uast.cljc:33-46,470-476,288-303,414-427`. `evaluate` signature/return `{:outputs {name value}}` and refusal reasons match `uast.cljc:1479-1508,1229-1234`.
- **"Zero callers" claim true:** grep for `dao.postgraphics.uast` across `src/` hits only `uast.cljc` itself.
- **`:round` discrepancy real:** `round-half-up` (`uast.cljc:1262-1265,1372`) vs WGSL ties-to-even; kern-1 fix direction correct.
- **`select(else, then, cond)` order correct** (matches `source.cljc:155,160`); `for` loop sketch and `u32(idx)` indexing are valid WGSL; `textureSample`/`textureSampleLevel` stage rules match admission (`uast.cljc:700-720`).
- **`chebyshev-fn` recurrence indexing correct** against `chebyshev-wgsl` (`source.cljc:126-145`): k=n → c_k; k=n−1 → +w·b_{k+1}; else −b_{k+2}; return c_0 + z·b1 − b2; degree guard matches; series lengths 57/9. Only P1-1/P1-4 mar it.
- **`const UI_PREMULTIPLY = true;` legal** (module-scope const, `draw2d.cljc:21`); `override` not required. `[:u32 1]`→`1u`, `[:i32 0]`→`0i` legal. `vec3f` is a legal WGSL alias (but see P1-4). `var<storage, read>` correct for the read-only corpus.
- **draw2d layouts verified:** Parameters 192 B; Paint 560 B (Stop stride 32, storage); Instance 48 B; Instances header 48 B with runtime-sized `entries` last (`draw2d.cljc:22-48,188-200`) — wgsl-3 byte-for-byte layout gate achievable if member order is preserved.
- **Column-major matrix convention consistent:** `mat-vec`/`mat-mat` (`uast.cljc:1301-1318`) index `m[row + i*n]`, matching WGSL column-major scalar constructors; `mesh-bindings` comment matches (`source.cljc:186-198`).
- **Hook namespaces exist:** `yang.postgraphics.software`, `wgpu/draw2d.cljc`, `wgpu/scene.cljc` all present; custom-fill refusal seam at `wgpu/draw2d.cljc:2236-2243`, emissive/material handling at `wgpu/scene.cljc:1224-1228,2406-2616`. `subsystems.edn:36-37,85-86` registers both prefixes. (But see P2-2 on what `software` actually is.)
- **star3-4 / `:gui/surface` claims match** `dao.star.v3.md:94,111,128,199`; kern-4 gate wording is faithful.
- **SHA-256 available on all runtimes:** `dao.host.hash` uses `@noble/hashes` (synchronous) on CLJS, dart crypto on CLJD (`hash.cljc:15-18,47-55`) — cross-runtime hashing feasible.
- **v11 citations faithful:** §3.2.1 exact/visual bounds, §9 SDR/HDR tiers and "never WGSL pow", §6.1 pipeline identity — all quoted correctly.

## Overall engineering readiness verdict

**Not ready to implement as written.** The architecture (single admitted UAST → dual WGSL/CPU backends, CHP-style EDN emitter, shared sRGB/SHA-256 utilities) is sound and well-grounded in the existing code, and the baseline audit is honest. But both docs contain concrete defects that would fail their own acceptance gates: a syntax-quote bug and two grammar violations in the `yang.wgsl` pilots (P1-1/2), a namespace cycle and a regex-formatting contradiction in wgsl-2 (P1-3/4), a grammar too small for the corpus it claims to unify (P1-5), unspecified cross-runtime float formatting (P1-6), and — most seriously — the kernels doc's claim of "one" parity discrepancy is false: vector-comparison mistyping, bool-output refusal, cast clamping, zero-length normalize, negative-base pow, and integer overflow all diverge from WGSL (P1-9), and the binary64 oracle cannot serve v11's exact-mode bitwise gate (P1-10). Uniform-layout rules (P1-7) and matrix `select` (P1-8) would fail Naga on first contact.

**Recommended path:** amend both docs to resolve P1-1…P1-10 and P2-1…P2-6, make the slice DAG explicit (P3-3), then proceed wgsl-1 → wgsl-2 → kern-1. The kern-1 parity audit should be a table-driven fixture suite (one row per primitive × edge case) rather than the two examples currently listed.
