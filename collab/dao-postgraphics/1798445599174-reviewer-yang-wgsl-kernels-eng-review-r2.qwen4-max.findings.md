Completed-GMT: 2026-12-28 08:45:00 GMT
Completed-Local: 2026-12-28 15:45:00 WIB
Coding-Agent: qwen
Session-ID: 037fe63d-9765-4b5f-ac35-e474016b6f08

# R2 Sign-Off Review: `yang.postgraphics.kernels.md` + `yang.wgsl.md`

Both revised documents re-read in full (kernels 234 lines, wgsl 240 lines). Every new code citation re-verified against the repository: `wgpu.cljc:83–230` (`specialization-key`/`emit-expression`/`specialize`/`compile-member`, approval pin `approved = [graph-address manifest]`), `compute.cljc:41–114` (`advect-wgsl`/`advect-bindings`/`compile-program`), `engine.cljc:249` (`advect-step-cpu`) and `:362–380` (`select-backend` upfront CPU), `software.cljc:1–31` (coverage gate), `world.cljc:1684` (`defn- paint?`), `command.cljc:321` + `boundary.cljc:542–544` (`:specialization-digest`), `subsystems.edn` layers (dao.host 0, dao.postgraphics 1, dao.nao 1, yang.postgraphics 3), `bin/analyze-deps.clj` (exists), `v11.md:534` (W2 encode-only) and `:540` (HDR Tier 3 unpinned), `uast.cljc:722–725` (fold-acc uniform `true`), `:783` (fold range = body), `:891` (check-shape), `:1046` (admitted), `:1236` (mceil, no `:jolt` branch — `:jolt` is a distinct reader feature repo-wide, e.g. `dao/nao/wgpu.cljc:14`), and the closed builtin set vs the actual corpus (`@builtin` grep: exactly `position`, `vertex_index`, `instance_index`, `global_invocation_id`). All four kern-0 soundness claims reproduce against the code (no `count ≤ length` check in `:fold` admission; max-not-sum `work-of`/`fold-work`; unclosed descriptor keys; caller-supplied limits/stage).

## R1 finding dispositions

| Finding | Final disposition | Evidence | Remaining action |
|---|---|---|---|
| **P1-1** syntax-quote trap | **Resolved** | `yang.wgsl.md:176–195`: plain `into`/`mapv`/`conj`; `(nth series 0)` evaluated at runtime; recurrence (k=n→c_k, k=n−1→+w·b_{k+1}, else −b_{k+2}, return c_0+z·b1−b2) still matches `source.cljc:126–145` | None |
| **P1-2** pilot grammar violations | **Resolved** (new related gap → NF-4) | `yang.wgsl.md:219` `[:call :sample_image [:. :f :uv]]`; `:221–222` `[:. [:. :f :color] :rgb]` — both conform to §2.4 binary `[:.]` and `[:call]` | See NF-4 (`:vec4` ctor) |
| **P1-3** source↔yang.wgsl cycle | **Resolved** | `yang.wgsl.md` §1.2: `yang.wgsl/content-hash` directly over `dao.host.{bytes,hash,text}`; `source/content-hash` delegates; acyclic invariant + `analyze-deps` gate (wgsl-1 gate 4); layer claims match `subsystems.edn` | Confirm same-layer (3→3) edge passes `bin/analyze-deps.clj` during wgsl-1 |
| **P1-4** regex-pinned test formatting | **Resolved** | §3.4 minimal precedence-aware parens + 4-space indent + canonical `vec3<f32>` reproduces `step-pattern`/`return-pattern`/`map-pattern` (`srgb_transfer_test.clj:481–509`): `vec3<f32>(c) + w * bK - bJ` needs no parens under the stated rule; §4.3 makes any test amendment explicit with 100% assertion preservation | Pin exact fn-signature spacing in wgsl-1 goldens (NF-6) |
| **P1-5** grammar vs corpus | **Resolved** (enumeration gap → NF-4) | §2.3 adds `while`/`switch`/`break`/`continue`/`++`/`--`/`[:expr]`; §2.4 adds `:bit-and/:bit-or/:bit-xor/:bit-not/:shl/:shr` + type-vector ctors; §2.2 `[:texture-storage-2d]`; covers `cascades.cljc:80–91`, `mesh.cljc:54`, `post.cljc:41,103–141,202`, `media.cljc:32–39,95,104–109`; §2.5 defers atomics/barriers/bitcast explicitly | See NF-4 |
| **P1-6** cross-runtime floats | **Resolved** | §3.4: host-independent shortest round-trip, forced `.0`, lowercase `e`, no `+`/padding; per-runtime binary32 primitives (`float`/`Math/fround`/`Float32List`/Jolt); wgsl-1 gate 1 edge-float fixtures incl. negative zero | Pin exponent-vs-positional threshold (NF-6) |
| **P1-7** uniform layout | **Resolved** | kernels §3.3 rule 2: fields ALWAYS `var<storage, read>`; packed `UniformParams` + layout calculator + host packing mirror; kern-1 gate 1 scalar-array/vec3/matrix-if fixtures | None |
| **P1-8** matrix/array `select` | **Resolved** | kernels §3.3 rule 5: scalar/vector-only `select` + eager-evaluation semantics guard; structured `var`/`if` fallback | None |
| **P1-9** parity matrix | **Resolved in scope** (one soundness interaction → NF-1; cast symmetry → NF-7) | kernels §3.5 covers `:round` ties-to-even, float+int `:mod` + zero-divisor, vector-bool typing + bool outputs, i32/u32 wrap, casts, `:normalize(0)` guard `select(v, normalize(v), dot(v,v)>0.0f)` (correct arg order), `:pow(neg)`, literals | NF-1 (wrap vs interval proofs), NF-7 |
| **P1-10** exact-mode oracle | **Resolved in intent** (ownership tension → NF-3) | kernels §4.1 `:profile/visual` vs `:profile/exact-f32`; §1.3 retains `dao.engine` interpreter; kern-2 gate 2 bit-for-bit vs `advect-step-cpu` or upfront CPU (matches `engine.cljc:362–380`) | NF-3 |
| **P2-1** transfer in spec-key | **Resolved** | kernels §3.1: specialization includes `:output-transfer`, `:alpha-mode`, typed `attribute-signature`; kern-0 gate 3 distinct-digest fixture | None |
| **P2-2** software = coverage gate | **Resolved** | kernels §1.2 item 4 + §4.2 + kern-2 explicitly build pixel evaluation over `dao.postgraphics.raster` / `wgpu/scene.cljc:1122–1230`; citations accurate | None |
| **P2-3** `[:fn]` opts arity | **Resolved** | wgsl §2.1: explicit `(map? (nth form 4))` dispatch; both pilot arities conform | Empty-body edge (NF-8) |
| **P2-4** validator overclaim | **Resolved** | wgsl §3.3 "Honest Scope": closed tags/arities, identifiers, literals, duplicate name/binding/location, runtime-array placement; full typechecking explicitly delegated to Naga/WebGPU | None |
| **P2-5** suffix policy | **Resolved** | kernels §3.5 literals row + wgsl §2.4/§3.4: exact binary32 expansion + `f`/`i`/`u`; `:f32-lit` verbatim (no suffix) preserves test regexes | None |
| **P2-6** `:mod` lowering | **Resolved** | kernels §3.5: float `x−y·floor(x/y)`; integer branchless `%`+sign correction; zero-divisor refused/guarded; negative-divisor unproved range documented | None |
| **P3-1** per-call-site helpers | **Resolved** | kernels §3.3 rule 4: implicit-LOD helper never shared into `:compute` call site | None |
| **P3-2** closed builtins | **Resolved** | wgsl §2.1 builtin set = exact corpus set (verified by grep); `depth.cljc` correctly noted as pure matrix math | None |
| **P3-3** slice DAG | **Resolved** | Both docs: `kern-0 → wgsl-1 → wgsl-2 → kern-1 (absorbs wgsl-4) → {kern-2, wgsl-3} → kern-3 → kern-4 → kern-5`; no temporary raw-string emitter | None |

## New findings introduced by the revision

**NF-1 | P2 | kernels.md §3.5 (int-wrap row) + §2.2 | modular wrap invalidates unwrapped interval proofs**
The matrix mandates 32-bit modular wrap in the CPU evaluator to match WGSL, but `range-of-call` (`uast.cljc:528–549`) computes **unwrapped** intervals (`:add (pair +)` etc.), and kern-0's eight-item list does not include making the interval arithmetic wrap-aware or refusing provable overflow. A proved `:read` index range can be wrong after wrap (e.g. `i32-max + 1` proves `[2147483648 2147483648]` but evaluates to `-2147483648`), re-opening an admission-soundness hole in the security gate.
**Remaining action:** add to kern-0 — either refuse at admission any integer operation whose proved interval leaves the target type's bounds, or make `range-of-call` modular; add the overflow-index counterexample to kern-0 gate 1.

**NF-2 | P2 | kernels.md §5 (compute row), §8 kern-1 gate 1 | compute lowering contract unspecified**
UAST forbids all write/effect nodes (`uast.cljc` `forbidden-types`: `:store/:write/:texture-store`), yet visual-mode `:hash/advect` is promised through admitted UAST → `yang.wgsl` with a content-hash fixture. Nothing specifies the emitter-owned scaffolding that `compute.cljc:41–100` demonstrates: `@compute @workgroup_size` selection, `global_invocation_id` → element-index mapping, the `if (i >= count) return` bounds guard, and the generated output write `dst[i] = <output expr>` (which the kernel itself cannot express), plus output→storage-binding assignment.
**Remaining action:** add a §3.3 rule pinning emitter-owned compute scaffolding and output-write generation, with `:workgroup-size` in the basis; add a visual-advect module fixture to kern-1.

**NF-3 | P2 | kernels.md §4.1 vs §1.3 | `:profile/exact-f32` ownership ambiguity**
§1.3 promises "zero competing authorities" and retains `dao.engine`'s exact-f32 interpreter; §4.1 describes `:profile/exact-f32` as if it were a `uast/evaluate` mode, and kern-2's deliverable says "implement … separation". If read as a second exact interpreter inside `uast/evaluate`, it must bit-match `engine.cljc:249` for arbitrary kernels — requiring pinned per-primitive binary32 semantics (incl. transcendentals) that the doc does not define, and duplicating the authority §1.3 forbids.
**Remaining action:** state explicitly that exact-mode stages are realized **only** by `dao.engine`'s pinned interpreter (`advect-step-cpu` + `select-backend`), and `uast/evaluate` serves `:profile/visual` only — or pin the full exact-f32 primitive semantics. One sentence resolves it.

**NF-4 | P2 | yang.wgsl.md:86,128,215,220 ↔ draw2d.cljc:58,61,203; post.cljc:161–164; cascades.cljc:66,70 | closed v1 grammar omits component-less constructors and AbstractInt literals**
The §4.2 pilot uses `[:call :vec4 ...]` (lines 215, 220), but §2.2/§2.4 enumerate only `:vecNf`/`[:vecN t]` — bare `:vec2/:vec3/:vec4` constructor keywords are unlisted, and the corpus uses them pervasively (`vec4(v.position, 1.0)`, `vec2(0.0)` …). Worse, integer-context forms like `vec2(0)` and `extent-1` (`post.cljc:161–164`, `cascades.cljc:70`) need **AbstractInt** literals; the grammar's bare numbers are AbstractFloat-only (forced `.0`), and `extent - 1.0` on `vec2<i32>` is a WGSL type error. Everything is expressible via `[:call [:vec2 :i32] [:i32 0]]` / `[:- :extent [:i32 1]]`, but the closed grammar + pilot don't say so.
**Remaining action:** enumerate component-less `:vec2/:vec3/:vec4` constructor targets (float-inferred) in §2.4, and document the AbstractInt→typed-literal normalization rule for integer contexts; normalize the pilot or add the keywords. Add both to wgsl-1 fixtures.

**NF-5 | P3 | kernels.md §3.3 rule 2 ↔ wgpu.cljc:196–200, kern-1 gate 4 | canonical binding order vs preserved legacy layouts**
pr-str-sorted binding order may reorder uniforms/fields relative to the legacy `layout` pin (`(= layout (mapv :name bindings))`, uniforms-then-fields), which kern-1 gate 4 requires to pass unchanged.
**Remaining action:** during kern-1, either prove existing fixture layouts already equal canonical order or explicitly amend the layout pins; state which in the doc.

**NF-6 | P3 | yang.wgsl.md §3.4, §4.3 | formatter threshold and signature spacing unpinned**
"Shortest round-trip, lowercase e" doesn't pin positional-vs-exponent notation (`1e-6` → `"0.000001"` or `"1e-6"`?), and the test's `body` markers require exact `fn srgb_encode_hi(z: vec3<f32>) -> vec3<f32> {\n    let w = 2.0 * z;\n` spacing. Byte identity holds by construction (one shared pure formatter), but reviewability and the no-amendment path need goldens.
**Remaining action:** pin the exponent threshold and exact declaration/signature spacing; add golden vectors (`1e-6`, `0.000001`, `12.92`, `-0.0`, `0.0031308`) to wgsl-1 gate 1.

**NF-7 | P3 | kernels.md §3.5 (casts, vector-bool rows) | CPU-side symmetry implicit**
If lowered WGSL clamps float→int casts, CPU `:i32`/`:u32` (`uast.cljc:1385–1386`, trunc / max-0-trunc) must clamp identically — the row only mentions the WGSL side. And `[:vec :bool n]` requires extending `vector-type?` (`uast.cljc:78–83`, numeric-component-only) plus the `one-numeric-vector` guard in `primitive-type`.
**Remaining action:** state both-side clamp symmetry and the `vector-type?`/`primitive-type` extension explicitly in kern-0.

**NF-8 | P3 | yang.wgsl.md §2.1; kernels.md §3.3 rules 2/6 | two small edges**
(a) `[:fn name params ret]` with empty body: `(nth form 4)` throws before arity validation — check arity first. (b) Rule 6's direct `[:nth :field_F ...]` conflicts with rule 2's "wrapped in a struct" option; pin the bare storage-array realization already used by `wgpu.cljc:209–213` and `compute.cljc:51–54`.
**Remaining action:** one-line fixes in each doc.

## Verified-accurate revision claims (spot checks)

- All four kern-0 soundness bugs reproduce in `uast.cljc` (fold length unproven; fold-acc uniform `true` at `:722–725`; max-not-sum work at `work-of:1005`/`fold-work`; zero-count range = body at `:783`); ingress gaps real (unclosed descriptor keys `:166–191`, caller limits/stage `:1128,1147`, non-aborting `check-shape:891`, no `:jolt` in `mceil:1236`).
- Baseline audit citations all land: `wgpu.cljc:83–230`, `compute.cljc:41–114`, `engine.cljc:249,362–380`, `software.cljc:1–31`, `world.cljc:1684`, `command.cljc:321`, `boundary.cljc:542–544`, `v11.md:534,540`, `subsystems.edn` layers, `bin/analyze-deps.clj`.
- Closed v1 builtin set exactly covers the corpus; `advect-wgsl`'s `break`, `read_write` storage, `global_invocation_id`, `@workgroup_size` are all expressible in the extended grammar; wgsl-2's "9 combinations" is correct (3 targets × 3 images).
- Governance additions (§2.1 re-admission, peer `{:status :admitted}`/EDN rejection, derivation records for unitarity, local sampler custody) are consistent with `adr/0002` and v11 §2.1.1/§2.2 and introduce no layer violations.

## Overall engineering readiness verdict

**All 19 Round-1 findings (P1-1…P1-10, P2-1…P2-6, P3-1…P3-3) are cleanly resolved.** The revision is materially stronger: honest baseline audit, real soundness fixes前置 (kern-0), closed versioned grammar, explicit parity matrix, dual profiles, and a single unified DAG. No P0/P1 defects remain.

**Sign-off: APPROVED WITH REQUIRED AMENDMENTS.** Both documents are ready to commit and proceed to `kern-0` / `wgsl-1` **provided the four new P2 items are folded in first** (all are small, localized doc edits, ~1 page total): NF-1 (wrap-aware interval proofs or overflow refusal in kern-0 — this is a soundness gate, do not skip), NF-2 (emitter-owned compute scaffolding contract), NF-3 (one sentence pinning exact-f32 ownership to `dao.engine`), NF-4 (enumerate component-less constructors + AbstractInt normalization). NF-5…NF-8 are P3 implementation-time notes that can be tracked as wgsl-1/kern-0/kern-1 exit criteria rather than blocking commit. With those amendments, the design is implementable as sliced and the acceptance gates are falsifiable.
