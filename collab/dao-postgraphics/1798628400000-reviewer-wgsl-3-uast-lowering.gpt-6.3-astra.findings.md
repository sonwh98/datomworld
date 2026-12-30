# Independent adversarial review — `wgsl-3` UAST lowering

**Branch:** `feat/wgsl-3-uast-lowering`  
**Base:** `master@1994da9b1`  
**Review mode:** Read-only, including independent compilation and validation  
**Result:** Changes requested

## 1. Executive summary

The implementation successfully consolidates WGSL generation through `yang.wgsl`, removes the legacy raw-string emitter, and correctly handles several difficult aspects of structured control flow and portable numerical lowering.

However, the implementation has **two independently reproduced admission and specialization identity failures that block acceptance**, alongside compute safety, WGSL validity, provenance, and compatibility defects.

The most consequential finding is that the legacy qualification adapter can cause `uast/admit` to verify a different expression from the one subsequently lowered. I reproduced successful generation of an out-of-bounds storage read through `wgpu/specialize`.

I also independently validated the generated shader corpus using native Naga and Chrome WebGPU. All 18 distinct modules captured from the submitted tests passed both validators. Additional adversarial fixtures exposed seven modules accepted by `compile-wgsl` that failed Naga validation, four of which also failed Chrome validation.

| Severity | Count | Assessment |
|---|---:|---|
| P0 | 2 | Admission bypass and specialization identity corruption |
| P1 | 7 | Safety, WGSL correctness, provenance and compatibility |
| P2 | 6 | Validation, portability of contracts and acceptance coverage |
| P3 | 1 | Maintainability |

**The `wgsl-3` acceptance gate in §10 is not satisfied.**

---

## 2. Independent verification

### 2.1 Test execution

| Runtime | Tests | Assertions | Result |
|---|---:|---:|---|
| CLJ | 15 | 262 | PASS |
| CLJS / Node | 14 | 258 | PASS |
| CLJD / Dart | 14 | — | PASS |
| Jolt | 15 | 262 | PASS |

The Node and Dart checks used the existing generated test builds. Node used the sibling checkout's installed dependencies. Jolt executed against this worktree's sources using an existing native runtime library from the sibling checkout, through an isolated temporary directory.

### 2.2 External WGSL validation

I built an offline validator using the locally cached **Naga 31.0.1** crate, with all validation flags enabled and no optional capabilities. I also submitted the captured shader sources to Chrome WebGPU using `createShaderModule`, `getCompilationInfo`, and validation error scopes.

These checks validate shader modules. They do not establish rendering accuracy or successful execution with every possible device pipeline configuration.

| Fixture | `compile-wgsl` | Naga | Chrome |
|---|---|---|---|
| All 18 distinct submitted test modules | OK | PASS | PASS |
| Encoded-sRGB scalar input | OK | FAIL | FAIL |
| Integer fragment input | OK | FAIL | FAIL |
| Matrix fragment interface | OK | FAIL | FAIL |
| Vertex output without position | OK | FAIL | FAIL |
| Uniform array of `mat2x2` after scalar | OK | FAIL | PASS |
| Integer vector division with zero lane | OK | FAIL | PASS |
| Integer vector modulo with zero lane | OK | FAIL | PASS |
| Compute index outside admitted range | OK | PASS | PASS |

The final row is particularly important. Shader validation cannot recover the UAST range assumptions invalidated by the lowering.

Additional native Naga checks passed for valid signed vector floor-mod and a two-output compute shader with an `i32` count parameter.

### 2.3 Scope

`HEAD` remains `1994da9b1`. The implementation is uncommitted.

The substantive working-tree changes are confined to the four authorized files.

- `src/cljc/yang/postgraphics/wgpu/uast.cljc`
- `src/cljc/yang/postgraphics/wgpu.cljc`
- `test/yang/postgraphics/wgpu/uast_test.cljc`
- `test/yang/postgraphics/wgpu_test.cljc`

The other observed files are collaboration prompts, reports, and logs. I found no unauthorized implementation changes and introduced no tracked repository changes during review.

---

# 3. P0 findings

## P0-01 — Legacy qualification allows verification and lowering of different programs

**Locations**

- `src/cljc/yang/postgraphics/wgpu/uast.cljc:575–579`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:648–688`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:757–801`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1962–1966`

**Violates:** §1.4, §5.1, §6.1, §9, §10.

### Failure

`qualify-legacy-kw` is not injective.

```clojure
(qualify-legacy-kw :out)
;; => :legacy/out

(qualify-legacy-kw :legacy/out)
;; => :legacy/out
```

The adaptation rebuilds `:bodies` and `:functions` using `into {}`. Distinct original definitions can consequently overwrite each other before local admission.

The legacy path then skips the re-admitted graph-address equality check at line 785 and returns the original graph at line 800. Expression lowering reads this original graph.

This permits the admission proof to describe a different body.

### Independently reproduced counterexample

Starting from the submitted legacy material fixture, use the following bodies in the indicated insertion order.

```clojure
:outputs [{:name :out :type :f32}]

:fields [{:name :f :type :f32 :length 1}]

:bodies
(array-map
  :out
  {:type :read
   :field :f
   :index {:type :literal
           :value-type :i32
           :value 2}}

  :legacy/out
  heat)
```

Here `heat` is the valid varying expression from `wgpu_test.cljc`.

I recomputed the graph address, preserved the fixture's varying uniformity proof, and supplied matching approval pins and `:layout [:f]`.

`wgpu/specialize` succeeded and produced the following WGSL.

```wgsl
@group(0) @binding(0) var<storage, read> field0: array<f32, 1>;
@fragment fn material(@location(0) arg0: f32) -> @location(0) f32 {
    let v0: i32 = 2i;
    let v1: f32 = field0[u32(v0)];
    return v1;
}
```

The only declared field has length one. The emitted program accesses index two.

The independent `uast/admit` proof would have rejected this read. Instead it inspected the overwritten safe body.

The same qualification ambiguity applies to function definitions and references. The adapter also silently reconstructs the top-level graph using a selected subset of keys, defeating the normal closed-envelope check for unknown top-level keys.

This finding does not require a forged digest. It requires a graph whose approval address matches its actual original content.

### Required fix

1. Enforce a closed legacy graph envelope before transformation.
2. Require exact equality of original output names and original body keys.
3. Reject every non-injective qualification, including collisions among function names and references.
4. Prefer a reversible, explicitly constructed name mapping for the legacy profile.
5. Lower the locally verified normalized graph using the reversible mapping for external names.
6. Never skip semantic equivalence verification between the locally admitted graph and the graph used for lowering.

Add regression tests for both insertion orders, colliding `:functions`, unknown top-level keys, and mismatched references.

---

## P0-02 — Different emitted programs share the same canonical specialization key

**Locations**

- `src/cljc/dao/postgraphics/uast.cljc:1766–1781`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1383–1386`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1459–1468`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1489–1494`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1925–1931`
- `src/cljc/yang/postgraphics/wgpu.cljc:69–76`

**Violates:** §6.1, §6.4, §10.

### Failure

The delegated canonical specialization helper selects only four target options.

```clojure
[:output-transfer
 :alpha-mode
 :binding-realization
 :workgroup-size]
```

The new lowering compiler independently consumes four additional options that affect emitted code or binding layout.

| Option | Effect |
|---|---|
| `:input-realizations` | Adds or removes sRGB decoding |
| `:count-param` | Changes the generated compute guard |
| `:output-length` | Changes the guard and fixed storage array type |
| `:index-param` | Replaces a storage binding with the invocation index |

None of these is incorporated into the canonical specialization basis.

### Reproduction A — Color conversion

I compiled `gradient-fill-def` twice, first with default input realization and then with:

```clojure
{:input-realizations
 {:paint/start-color :encoded-srgb-unorm}}
```

Both returned the same specialization digest.

```text
5448846f8df643f57dafcd922b4f24f3481aca8443f69a5f8398e38d047f8756
```

The emitted source hashes were different.

```text
5988e5387c8dcd8edbd1fd8be3ab40a21c8f70f97e8f63bb8d3e941aeb36a697
59ed0f973b342fa844d80a3c1e7075591bb6bb80f35a911a21571e017e88cca1
```

### Reproduction B — Compute bound and storage layout

For the same admitted `advect-def`, packed realization, and workgroup `[64 1 1]`:

| Bound option | WGSL SHA-256 prefix |
|---|---|
| `:output-length 2` | `bf2f267be62341dc` |
| `:output-length 3` | `e4541dd1bad733b7` |
| `:count-param :sim/count` | `b489ba16aa8bf562` |

All three produced the same specialization digest.

```text
5f4269694ec2edc24854b9e75d2fd7b9f7c8b309db3b24631a52e3a1eb4a449c
```

This is a cache correctness failure involving different buffer layouts, different bounds, and potentially different binding counts. The separate WGSL source hash does not repair a cache lookup performed using the specialization key.

### Required fix

Extend the **single canonical specialization-key implementation** to include every effective code-generating option.

```clojure
[:output-transfer
 :alpha-mode
 :binding-realization
 :workgroup-size
 :input-realizations
 :count-param
 :output-length
 :index-param]
```

Normalize defaults consistently before hashing, reject incompatible option combinations, and use the identical resolved basis in `lower-wgsl` and `wgpu/specialization-key`.

The canonical helper resides outside the four-file implementation scope. This requires an explicit scope amendment or prerequisite correction. Introducing a second independent digest algorithm in `yang.postgraphics.wgpu` would recreate the architectural drift §6.1 is intended to eliminate.

Add pairwise specialization-key inequality tests for all four omitted options.

---

# 4. P1 findings

## P1-01 — Lowering uses noncanonical peer graph content after successful re-admission

**Locations**

- `src/cljc/yang/postgraphics/wgpu/uast.cljc:728–732`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:785–801`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1132–1138`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1930`
- `src/cljc/dao/postgraphics/uast.cljc:1521–1552`

### Failure

Ordinary admission normalizes the restricted graph. The new verifier recomputes its address and locally re-admits it, but returns the supplied graph instead of `(:graph re)`.

Address equality establishes canonical equivalence. It does not establish that the original values will be emitted identically.

### Reproduced counterexample

I admitted a fragment shader returning a literal `0` of type `:f32`, then replaced only the supplied graph's literal value with `-0.0`, preserving the existing key and approval.

Both compilations succeeded with specialization digest:

```text
0af183b377287f072f024df798c2d9eb294234b41d7b8d1da5c07cad27714384
```

One emitted:

```wgsl
let v0: f32 = 0.0f;
```

The other emitted:

```wgsl
let v0: f32 = -0.0f;
```

`world/normalize` deliberately collapses these values. The CPU reference documents the resulting canonical positive-zero literal semantics at `src/cljc/dao/postgraphics/uast.cljc:2519–2523`.

The result violates deterministic specialization identity even after correcting P0-02.

Additionally, unknown fields inserted into `:key` survive validation and enter the canonical basis. I confirmed that adding `[:key :extra] :bad` still produces `:ok`.

### Required fix

Use the locally re-admitted normalized graph and locally reconstructed key as the exclusive compilation inputs.

Require the supplied key to have exactly the supported fields and compare it with the reconstructed key after approved normalization. For legacy names, use the verified reversible mapping described in P0-01.

Add tests for signed-zero substitution, noncanonical numeric equivalents, and unknown key fields.

---

## P1-02 — `:index-param` can invalidate admitted storage-read bounds

**Locations**

- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1392–1397`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1490–1494`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1685–1689`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1751–1758`
- `src/cljc/dao/postgraphics/uast.cljc:874–904`

### Failure

The compute planners validate only that `:index-param` names a nonuniform integer input.

They then substitute `gid.x` without proving that its executed range satisfies the input's admitted range.

### Independently reproduced counterexample

```clojure
:inputs
[{:name :p/x
  :type :u32
  :uniform false
  :range [0 0]
  :units :scalar
  :domain :test}]

:fields
[{:name :p/f :type :u32 :length 1}]

:bodies
{:p/y {:type :read
       :field :p/f
       :index {:type :param :name :p/x}}}
```

With:

```clojure
{:index-param :p/x
 :output-length 2
 :workgroup-size [64 1 1]}
```

`compile-wgsl` produced:

```wgsl
let i: u32 = gid.x;
if (i >= 2u) {
    return;
}
let v0: u32 = i;
let v1: u32 = field_0_p_f[u32(v0)];
dst_field[i] = v1;
```

Invocation one accesses a one-element field at index one.

Both external shader validators accepted the module. This is a semantic proof failure.

### Required fix

For a static output length, prove that the entire executed index interval `[0, output-length − 1]` is contained in the declared parameter range.

For a dynamic count, require a suitably bounded count parameter and prove containment against its maximum. Otherwise refuse the realization.

Also validate signed conversion bounds when mapping `gid.x` to `i32`.

---

## P1-03 — `wgpu/specialize` permits callers to bypass the legacy material interface

**Locations**

- `src/cljc/yang/postgraphics/wgpu.cljc:69–73`
- `src/cljc/yang/postgraphics/wgpu.cljc:97–102`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1583–1600`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1934–1937`

### Failure

The compatibility entry point defaults to `:legacy-material-v1`, but accepts an explicit caller-selected realization.

```clojure
(get options :binding-realization :legacy-material-v1)
```

Choosing `:packed-uniform-v1` or `:advect-compute-v1` bypasses the legacy planner.

Consequently, the compatibility API no longer universally enforces:

- Fragment-only stage.
- Exactly one output.
- No texture bindings.
- `:material` entry.
- Exact declared layout.
- Maximum 32 bindings.
- Maximum 16 attributes.
- Maximum field length of 65,536.

### Independently reproduced counterexample

Using the valid admitted heat-ramp graph:

```clojure
{:binding-realization :packed-uniform-v1
 :entry :shader/main
 :layout [:bad]
 ...}
```

`wgpu/specialize` successfully returned:

```clojure
(:key :freeze :program)
```

The old implementation would reject the mismatched entry and layout with `:interface`.

This also affects `compile-member`, which passes member-provided options into the material specialization path at line 121.

### Required fix

Make both legacy public functions resolve exclusively to `:legacy-material-v1`.

Reject an explicitly conflicting profile with `:interface`, and preserve the same resolution in both specialization-key construction and compilation.

Use `wgpu.uast/compile-wgsl` directly for the general compiler API.

---

## P1-04 — Entry-point planning emits WGSL-invalid inter-stage interfaces

**Locations**

- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1314–1334`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1497–1509`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1580–1592`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1635–1637`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1994–2017`

### Failure A — Integer interpolation

An admitted nonuniform fragment input of type `:i32` produces:

```wgsl
@fragment fn main(@location(0) in_0_p_x: i32)
    -> @location(0) i32
```

Naga rejected it with `InvalidInterpolationForInteger`.

Chrome rejected it because the integer fragment input lacks `@interpolate(flat)`.

The same requirement applies to integer vertex outputs and integer vectors. See [WGSL interpolation rules](https://www.w3.org/TR/WGSL/#interpolation).

### Failure B — Matrices and arrays in `@location` interfaces

The packed planner accepts an admitted fragment input of type `[:mat :f32 2]` and attaches one `@location`.

Naga rejected this with `NotIOShareableType`. Chrome also rejected it.

A matrix or fixed array cannot be attached directly to a single user-defined numeric scalar/vector location.

### Failure C — Vertex entry without position

An admitted vertex shader with a scalar `:f32` result returns `@location(0) f32` and supplies no position builtin.

Naga reported `MissingVertexOutputPosition`. Chrome independently rejected it.

For multiple vertex outputs, the implementation only assigns the position builtin when output zero happens to be `vec4<f32>`. It does not establish an explicit position contract.

### Required fix

Introduce a stage-specific entry-interface validator before EDN construction.

- Require numeric scalar or numeric vector types for location interfaces.
- Refuse matrix and array interfaces until a defined flattening realization exists.
- Require an explicit, valid vertex position output.
- Require flat interpolation for integer vertex outputs and fragment inputs.

The v1 emitter currently defers `:interpolate`. Until that functionality exists, refuse affected integer interfaces with structured diagnostics.

---

## P1-05 — Uniform layout calculation can disagree with actual WGSL member offsets

**Locations**

- `src/cljc/yang/postgraphics/wgpu/uast.cljc:281–308`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:384–400`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1406–1415`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1604–1611`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1709–1717`

### Failure

The host layout calculator increases the required alignment of uniform arrays to a multiple of 16. The emitted WGSL struct contains only the member types, with no corresponding explicit alignment or padding.

For types whose natural alignment is smaller, the calculated layout and emitted layout diverge.

### Independently reproduced counterexample

```clojure
[{:name :p/x :type :f32}
 {:name :p/y :type [:array [:mat :f32 2] 2]}]
```

A `mat2x2<f32>` has natural alignment eight and size sixteen. Its array satisfies the implementation's stride check.

The host calculator assigns the array offset **16**.

The emitted struct is:

```wgsl
struct UniformParams {
    u_0_p_x: f32,
    u_1_p_y: array<mat2x2<f32>, 2>,
}
```

Naga computes the natural member offset as **8** and rejects it.

```text
Alignment(
  Uniform,
  MemberOffset {
    index: 1,
    offset: 8,
    alignment: Alignment(16)
  }
)
```

Chrome accepted the module in this environment. That does not establish agreement with the host packer or satisfy the required Naga gate.

The underlying distinction is between natural member alignment and address-space layout requirements. See [WGSL address-space layout constraints](https://www.w3.org/TR/WGSL/#address-space-layout-constraints).

The legacy profile has a related omission. It permits individual uniform array bindings without applying `uniform-array-stride-ok?`, allowing scalar arrays prohibited by the selected strict uniform layout profile.

### Required fix

Ensure every host-calculated offset is realized in the actual emitted struct.

Options include:

1. Emit explicit padding members through the closed v1 grammar.
2. Add supported alignment attributes to the emitter in an authorized prerequisite.
3. Refuse layouts whose natural offsets disagree with the required uniform offsets.

Apply uniform stride and alignment validation to legacy material uniform bindings too.

Add tests for arrays of `mat2x2`, nested arrays, and individual legacy uniform arrays.

---

## P1-06 — Integer division and modulo are unsound for vector lanes and unproved divisors

**Locations**

- `src/cljc/dao/postgraphics/uast.cljc:969–983`
- `src/cljc/dao/postgraphics/uast.cljc:2167–2180`
- `src/cljc/dao/postgraphics/uast.cljc:2285–2291`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:983–986`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:998–1016`

### Failure

The upstream arithmetic guard checks:

```clojure
(integer-types result)
```

That matches scalar integer results, while vector results such as `[:vec :i32 2]` bypass the check.

The lowerer emits `/` and `%` without establishing valid operands independently.

### Independently reproduced counterexample

```clojure
{:type :call
 :op :div
 :args [{:type :literal
         :value-type [:vec :i32 2]
         :value [7 8]}
        {:type :literal
         :value-type [:vec :i32 2]
         :value [0 2]}]}
```

Both `:div` and `:mod` versions passed admission and compilation.

Naga rejected both with `DivideByZero`.

Chrome accepted both modules. The CPU reference nevertheless refuses the zero divisor. The cross-backend semantic contract therefore fails regardless of Chrome's acceptance.

The scalar proof also only checks ranges when present. A runtime scalar integer divisor without a proved range can reach the lowering without a nonzero guarantee. Signed `INT_MIN / -1` requires equivalent treatment.

### Required fix

Implement component-aware integer division and modulo safety proofs.

- Reject statically invalid lanes.
- Require nonzero-divisor proofs or a defined guarded realization.
- Check signed overflow for every division lane.
- Conservatively refuse unsupported vector signatures until sufficient proofs exist.

Add cross-runtime tests for zero lanes, negative divisors, signed overflow, and runtime divisors with missing ranges.

**Positive result:** Valid signed vector floor-mod using boolean-vector `&` passed independent Naga validation. The sign correction itself is not the problem.

---

## P1-07 — Invalid input realization combinations generate ill-typed color conversions

**Locations**

- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1140–1150`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1473–1479`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1746–1768`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1891–1894`
- `src/cljc/yang/postgraphics/wgpu/shaders/source.cljc:182–184`

### Failure

The basis validator checks that realization values belong to the allowed enumeration. It does not establish whether the referenced semantic input exists or whether its type supports color decoding.

The parameter lowering treats every encoded input other than `vec4<f32>` as directly compatible with `linear_rgb`.

### Independently reproduced counterexample

```clojure
:inputs
[{:name :p/x
  :type :f32
  :uniform false
  :units :scalar
  :domain :test}]

:input-realizations
{:p/x :encoded-srgb-unorm}
```

The compiler returned `:ok` and emitted:

```wgsl
let v0: f32 = linear_rgb(in_0_p_x);
```

Both Naga and Chrome rejected the call. `linear_rgb` accepts `vec3<f32>`.

The same problem applies to `vec2`, integer, matrix and array inputs.

The advect planner additionally hardcodes `:decode-srgb? false` for every parameter, silently ignoring requested encoded realizations.

### Required fix

Validate the realization map against actual declared inputs and textures.

- Require known semantic names.
- Accept encoded conversion only for compatible RGB/RGBA inputs.
- Reject invalid semantic domains and incompatible texture formats.
- Reject unsupported conversion options on the advect profile, or implement them consistently.
- Include the resolved realization map in the canonical specialization key.

---

# 5. P2 findings

## P2-01 — Provenance validation accepts unrelated parent and lowering identities

**Locations**

- `src/cljc/yang/postgraphics/wgpu/uast.cljc:804–860`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:2041–2056`
- `src/cljc/dao/postgraphics/uast.cljc:1879–1914`

### Failure

The generated target record passes `uast/derivation-record?`. That predicate establishes well-formedness, not provenance integrity.

The implementation has three gaps.

1. `:parent` takes precedence over `:source-derivation`, suppressing validation of a simultaneously supplied source record.
2. Any syntactically valid `:lowering` digest is accepted independently of the approved manifest.
3. The default direct-EDN source record is constructed, hashed, and discarded. The public result provides no corresponding stage-one record for the caller to retain.

I reproduced `:ok` with:

```clojure
{:parent (world/address {})
 :source-derivation {}}
```

The source record is plainly invalid, yet the target derivation is accepted.

The default policy digest also describes a fixed label rather than the effective admission limits.

### Required fix

- Validate every supplied provenance field.
- Require `:parent` to equal the address of the supplied verified source record when both exist.
- Require externally supplied parent addresses to come from a locally resolved and verified provenance source.
- Bind `:lowering` to the locally approved lowering manifest.
- Return the generated direct-EDN stage-one record alongside the target record, or require the caller to provide a retained verified parent.
- Derive the policy digest from the actual local admission policy.

Add negative tests for mismatched valid-looking addresses and simultaneous conflicting provenance fields.

---

## P2-02 — Advect realization does not preserve the existing compute ABI and drops excess resources

**Locations**

- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1665–1667`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1695–1717`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1737–1769`
- `src/cljc/yang/postgraphics/wgpu/compute.cljc:44–64`
- `test/yang/postgraphics/wgpu/uast_test.cljc:433–464`

### Failure A — Uniform block mismatch

The existing `compute.cljc` uniform layout has eight 32-bit fields totaling 32 bytes.

| Existing field | Offset |
|---|---:|
| `dt` | 0 |
| `drag` | 4 |
| `wind` | 8 |
| `count` | 12 |
| `boundary_mode` | 16 |
| `wind_mode` | 20 |
| `bound_lo` | 24 |
| `bound_hi` | 28 |

The new pinned advect fixture emits:

```wgsl
struct Params {
    u_0_sim_count: u32,
    u_1_sim_drag: f32,
    u_2_sim_dt: f32,
}
```

This block is twelve bytes, with `count` at offset zero.

The binding coordinates match. The parameter representation does not.

The actual `compute.cljc` migration is deferred to `wgsl-6`, but the submitted profile cannot safely be described as preserving that existing layout.

### Failure B — Resource truncation

The advect planner selects the first source and at most one wind resource. Additional fields or nonuniform element inputs are not rejected.

A graph declaring three fields can return a plan with only two field bindings. A reference to the third resource subsequently produces an invalid expression or an emitter failure.

### Required fix

Define and enforce the exact advect profile contract.

- Use a manifest-defined parameter order and layout if the profile promises compatibility with the existing compute ABI.
- Otherwise explicitly version the distinct physical layout.
- Validate all resource roles, cardinalities and types.
- Refuse any unconsumed field or element input.
- Test concrete offsets and packed bytes alongside binding coordinates.

---

## P2-03 — Compatibility refusal codes have changed

**Locations**

- `src/cljc/yang/postgraphics/wgpu.cljc:79–88`
- `src/cljc/yang/postgraphics/wgpu.cljc:103–107`
- `test/yang/postgraphics/wgpu_test.cljc:130–136`

### Failure

The refusal adapter translates only a small subset of admission failures into the original public vocabulary.

I independently tested three existing malformed material fixtures.

| Invalid expression | Previous reason | Current reason |
|---|---|---|
| `{:type :effect}` | `:unsupported-node` | `:effect` |
| Read missing field | `:field-bounds` | `:unbound-field` |
| Add `f32` and `bool` | `:operand-types` | `:type` |

The existing tests only require `some?` for these fixtures. They consequently remain green despite the compatibility change.

The legacy address helper has also changed from its local normalization implementation to `world/address`, which uses a different refusal-data vocabulary for invalid numbers and duplicate keys.

### Required fix

Implement a complete compatibility translation at the legacy boundary, using the diagnostic path, node kind and operation where the admission reason alone is ambiguous.

Keep detailed UAST diagnostics in exception data.

Replace the permissive `some?` assertions with exact expected refusal codes for every historical fixture, including malformed calls, branches, fields, operands and interface violations.

---

## P2-04 — Malformed peer data can escape the structured refusal path

**Locations**

- `src/cljc/yang/postgraphics/wgpu/uast.cljc:631–688`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:728–732`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:757–769`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1920–1931`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:1971–1974`

### Failure

The verifier performs operations on untrusted collections before establishing their shape.

For example:

```clojure
(lower-wgsl
  {:status :admitted
   :key {}
   :graph {:constants 1}}
  {})
```

I reproduced an uncaught JVM exception.

```text
java.lang.IllegalArgumentException:
Don't know how to create ISeq from: java.lang.Long
```

The cause is that:

```clojure
(safe-world-normalize
  (uast/constants-of (:constants graph)))
```

evaluates `constants-of` before entering the protected normalization helper.

The legacy adaptation also recursively traverses supplied expression trees before the established admission shape and complexity budgets are applied.

### Required fix

Perform bounded container and envelope validation before normalization, qualification, lookup or sequence operations.

Reuse the upstream admission shape protections wherever possible. Make malformed data return structured diagnostics consistently across all four runtimes.

Add malformed descriptor containers, excessive nesting and invalid function maps to the refusal suite.

---

## P2-05 — Uniform packing accepts finite binary64 values that become nonfinite binary32

**Locations**

- `src/cljc/yang/postgraphics/wgpu/uast.cljc:92–150`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:408–431`
- `src/cljc/yang/postgraphics/wgpu/uast.cljc:524–551`

### Failure

`:f32` validation checks whether the host double is finite.

The binary32 conversion correctly implements overflow to infinity, but the packer subsequently accepts the resulting nonfinite representation.

### Independently reproduced counterexample

```clojure
(pack-uniforms
  (uniform-layout [{:name :a :type :f32}])
  {:a 1e40})
```

Actual result:

```clojure
{:status :ok
 :size 4
 :bytes [0 0 128 127]}
```

These bytes encode positive infinity.

A successful host binding should not introduce a nonfinite shader parameter from a value accepted as finite.

### Required fix

Validate that floating-point values remain finite after binary32 conversion. Apply this recursively to vectors, matrices and arrays.

Where admitted proofs depend on range bounds, validate the actual represented binary32 value against the relevant contract.

Add overflow, maximum finite binary32, subnormal and rounding-boundary tests.

---

## P2-06 — Acceptance tests omit several required identity and semantic checks

**Locations**

- `test/yang/postgraphics/wgpu/uast_test.cljc:312–327`
- `test/yang/postgraphics/wgpu/uast_test.cljc:539–558`
- `test/yang/postgraphics/wgpu/uast_test.cljc:565–623`
- `test/yang/postgraphics/wgpu/uast_test.cljc:626–665`
- `test/yang/postgraphics/wgpu/uast_test.cljc:695–788`
- `test/yang/postgraphics/wgpu/uast_test.cljc:888–973`
- `test/yang/postgraphics/wgpu_test.cljc:130–136`

### Failure

The submitted suite exercises many useful positive cases, but several acceptance requirements are verified only indirectly.

1. Encoded and hardware-sRGB input tests compare helper presence without comparing specialization keys. This misses P0-02.
2. Compute tests vary workgroup and realization simultaneously with the bound. They do not isolate the effect of `:count-param` or `:output-length`.
3. The dedicated matrix-if and layout edge fixtures lack pinned cross-runtime specialization and source hashes.
4. Operator parity tests predominantly inspect substrings. The existence of `%`, `floor`, `round`, or `inverseSqrt` does not establish numeric equivalence.
5. Governance tests omit legacy qualification collisions, unknown key fields and noncanonical signed zero.
6. There are no dedicated branch-local or loop-local SSA dominance regression fixtures.
7. The test suite does not incorporate external validator checks for the newly exposed edge cases.

The author's report explicitly acknowledges that external validation was not performed. The independent failures in this review demonstrate why that gate matters.

### Required fix

Add the counterexamples from this report and introduce a generated-module validation lane for Naga and Chrome.

Pin dedicated edge-fixture digests across all four runtimes. Add table-driven semantic comparisons against `uast/evaluate` for valid integer and floating-point operand combinations.

The existing independent legacy scalar oracle should remain in place.

---

# 6. P3 finding

## P3-01 — Duplicated structured branch lowering increases maintenance risk

**Location:** `src/cljc/yang/postgraphics/wgpu/uast.cljc:1206–1236`

The matrix fallback and unsafe-branch lowering paths separately implement nearly identical cache restoration, variable allocation, declaration and branch assignment logic.

The current implementations restore the incoming cache correctly. Maintaining two copies makes future divergence more likely.

**Recommended fix:** Extract one pure helper that lowers isolated branch blocks and reconstructs the dominating state. Keep select eligibility and result-type selection separate.

---

# 7. Explicit checklist results

## 7.1 SSA cache and lexical scoping

**No branch-local or loop-local SSA binding leak found.**

This was examined specifically because the current compiler threads a mutable-looking state value through nested expression lowering.

### Structured `:if`

At lines 1209–1217 and 1227–1235:

- The then branch receives the dominating cache.
- The else branch receives the incoming cache from `s1`, excluding then-local definitions.
- The merged state restores the incoming cache.
- The fresh-variable counter advances across both branches.

A binding defined only inside one branch cannot be retrieved from the sibling or following straight-line scope through this cache.

### `:fold`

At lines 1264–1285:

- The loop body starts with an empty cache.
- The loop has a distinct environment identity.
- Direct expression caching is disabled while the fold environment is nonempty.
- The outer cache is restored after the loop.

The emitted loop-local declarations execute on each iteration. The compiler does not accidentally reuse the runtime value from a prior iteration.

### `:invoke`

At lines 1246–1252, each invocation receives a fresh environment identity and a parameter map populated by previously evaluated argument SSA bindings.

The invocation environment resets its fold context consistently with admission's invocation inference at `src/cljc/dao/postgraphics/uast.cljc:1150–1160`.

**Recommendation:** Add regression tests covering identical nested expressions in both branches, identical expressions after a structured branch, and repeated invocations inside and outside folds. The implementation is currently sound in these specific respects.

---

## 7.2 `select` eligibility

The guard at `src/cljc/yang/postgraphics/wgpu/uast.cljc:921–950` correctly excludes the explicitly enumerated dangerous operations, including transitive invocation bodies.

| Construct | Assessment |
|---|---|
| Scalar and vector values | Eligible subject to branch analysis |
| Matrix and array results | Structured branch |
| `:sample` | Structured branch |
| `:fold` | Structured branch |
| `:read` | Structured branch |
| `:div` and `:mod` | Structured branch |
| Derivatives | Structured branch |
| Excessive inspection depth | Conservatively structured |

The result-type fallback is correct.

The implementation still permits domain-sensitive floating-point operations such as `sqrt`, `log`, and `inverseSqrt` to participate in eager selection. These operations deserve additional domain-oriented regression tests, particularly where the CPU evaluator would leave the corresponding branch unevaluated. I did not establish a separate concrete incorrect-result counterexample for this behavior.

---

## 7.3 Operator and type parity

| Operator | Assessment |
|---|---|
| Float modulo | Correct floor-mod formula for valid operands |
| Unsigned integer modulo | Correct `%` for valid divisors |
| Signed integer modulo | Correct sign correction for valid operands |
| Signed vector modulo | Valid boolean-vector `&`, independently accepted by Naga |
| Integer division | Correct truncating operator, incomplete exceptional-operand proofs |
| Unsigned negation | Correct zero-minus-operand lowering |
| `:rsqrt` | Correct `inverseSqrt` mapping |
| `:round` | Correct WGSL built-in |
| Zero-vector normalization | Matches prescribed §6.5 select guard |
| Float-to-`i32` and `u32` | Correct binary32 predecessor and saturation thresholds for finite inputs |
| Integer-to-integer casts | Consistent with CPU modular conversion |
| Vector casts | Refused upstream by scalar-only cast signatures |
| Mixed scalar/vector `add`, `mul` | Refused upstream by same-type signatures |
| Mixed `clamp` | Appropriate scalar splatting |
| Mixed `mix` | Appropriate second-argument splatting and scalar interpolation factor |
| Mixed `step` | Appropriate edge splatting |
| Vector comparisons | Correct boolean-vector result |
| Matrix multiplication | Correct WGSL `*` mapping |
| `:pow` | Relies on upstream domain proof, separate from sRGB helpers |

The signed floor-mod expression is mathematically correct for nonexceptional inputs. Replacing its boolean-vector `&` with scalar short-circuit `&&` would introduce a WGSL typing error.

The normalization guard follows the explicit design requirement. Its eager `normalize` call remains subject to the WGSL floating-point rules, so execution-based numerical verification is still appropriate.

---

## 7.4 Buffer layout and storage ownership

| Type or rule | Assessment |
|---|---|
| `f32`, `i32`, `u32` | Correct four-byte alignment |
| `vec2<f32>` | Correct eight-byte alignment |
| `vec3<f32>` | Correct sixteen-byte alignment and twelve-byte occupied size |
| `vec4<f32>` | Correct sixteen-byte alignment and size |
| `mat2x2<f32>` | Correct eight-byte alignment and sixteen-byte size |
| `mat3x3<f32>` | Correct sixteen-byte column stride and 48-byte size |
| `mat4x4<f32>` | Correct 64-byte size |
| Struct rounding | Correct for ordinary scalar, vector and matrix members |
| Column-major packing | Correct |
| Boolean buffer refusal | Correct |
| General declared storage fields | Correctly use read-only storage |
| Uniform arrays | Incomplete, P1-05 |
| Binary32 overflow | Incorrectly accepted, P2-05 |
| Advect physical compatibility | Incomplete, P2-02 |

The scalar-after-`vec3` layout at offset 28 in the submitted test is valid WGSL. A `vec3<f32>` has alignment sixteen and occupied size twelve. Automatically padding every instance to sixteen occupied bytes would introduce a separate layout error.

---

## 7.5 Compute scaffolding

The following requirements are correctly implemented.

- Positive integer workgroup size with `Y = Z = 1`.
- Refusal of missing and malformed compute workgroups.
- `global_invocation_id.x` as the linear index.
- Early return before storage reads and output assignments.
- Separate packed-profile output buffers.
- Single-output refusal for the advect profile.
- Missing-bound refusal.
- Signed count conversion to an unsigned comparison operand.

I independently compiled a two-output packed compute shader with an `i32` count. Its relevant WGSL was:

```wgsl
let i: u32 = gid.x;
if (i >= u32(max(params.u_0_p_count, 0i))) {
    return;
}
let v0: u32 = in_buf_0_p_x[i];
dst_field_0[i] = v0;
dst_field_1[i] = v0;
```

Naga accepted this program.

The remaining compute defects concern the omitted specialization options, invalidated index proofs, resource completeness and advect ABI identified above.

The host must separately enforce one-dimensional dispatch and actual buffer capacities. A one-dimensional shader workgroup annotation alone cannot enforce dispatch dimensions.

---

## 7.6 Color transfer

For valid RGB/RGBA inputs, the tested implementation correctly distinguishes:

- `:linear`
- `:hardware-srgb`
- `:encoded-srgb-unorm`

It applies premultiplication before the final output conversion and uses the approved Chebyshev helpers for sRGB conversion. I found no sRGB `pow()` implementation.

Two limitations remain.

1. The realization map is omitted from the specialization identity.
2. Realization eligibility is insufficiently validated.

The legacy profile also bypasses output-transfer construction for linear outputs at lines 1950–1953. This preserves historical material behavior, but means the legacy default `:alpha-mode :premultiplied` does not itself guarantee multiplication for linear `vec4` output. The compatibility semantics should be explicitly documented and tested before this option is treated as uniform across profiles.

---

## 7.7 Prohibited raw templates and dependencies

**PASS.**

I found no remaining raw WGSL string emitter in the two implementation files.

The remaining uses of `str` construct identifiers, digests, or diagnostic text. The shader module is built through the closed EDN grammar and emitted through `yang.wgsl/emit`.

No new upward dependency was introduced into `dao.postgraphics.uast`, `dao.nao.wgpu`, or `yang.wgsl`.

The implementation imports existing lower-level host, semantic and emitter namespaces. The local `volatile!` accumulators used during binding planning do not escape the call or create shared global state.

---

## 7.8 Legacy test migration

**Partial pass.**

The migration preserves the existing positive material tests, program digest verification, independent numerical evaluation, binding identity and bounded-fold refusal checks.

The updated oracle successfully executed the canonical assignments and generated loop in all four tested runtime lanes.

The changes extend beyond formatting through the addition of a loop interpreter and explicit digest round-trip checks. These are justified by the change from unrolling to structured loops.

However, the existing permissive refusal assertions allow the compatibility regressions identified in P2-03.

---

# 8. Required remediation and acceptance gate

I recommend the following order of correction.

### First — Restore admission and identity integrity

1. Eliminate legacy qualification aliasing.
2. Lower only locally verified canonical graph content.
3. Reconstruct and validate the complete specialization key.
4. Include every effective code-generating option in the shared canonical helper.
5. Restrict the compatibility API to the legacy material realization.

### Second — Restore semantic and WGSL validity

6. Prove compute index ranges against actual dispatch bounds.
7. Validate every stage-specific input and output interface.
8. Correct uniform-array physical alignment.
9. Resolve integer division and modulo exceptional cases.
10. Validate color realization names, types and domains.
11. Enforce resource completeness and explicit advect layout compatibility.

### Third — Complete governance and regression coverage

12. Validate provenance relationships and retain stage-one provenance.
13. Restore exact legacy refusal codes.
14. Make malformed-input handling total.
15. Reject binary32 packing overflow.
16. Add the missing cross-runtime identity, semantic and validator fixtures.

### Re-review requirements

Acceptance should require:

- All four runtime suites passing.
- No regression in historical semantic, approval, binding and bounds tests.
- Distinct specialization keys for every demonstrated code-generating variation.
- Canonical-equivalent input graphs producing byte-identical shader programs.
- Structured refusal of every invalid adversarial fixture identified above.
- Native Naga and Chrome WebGPU validation of all successfully emitted acceptance fixtures.
- No unauthorized layer changes or temporary raw WGSL templates.

The existing passing test corpus is useful evidence for the intended common paths. The reproduced counterexamples establish that the public compiler currently accepts programs outside those paths for which its admission, identity, and WGSL correctness guarantees do not hold.

**VERDICT: CHANGES REQUESTED**