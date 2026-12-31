## Independent review — `wgsl-8`

**Changes requested.** The reference shaders compile correctly and pass both external validators. Adversarial testing nevertheless exposed silent miscompilations and static-admission bypasses that violate §7.4.

### Validation results

| Check | Result |
|---|---|
| Live Clojure and Python ANTLR compilation | PASS |
| Normalized graphs, specialization digests, WGSL byte equality | PASS |
| Naga 31.0.1 | **23/23 passed** |
| Chrome 159 WebGPU, Metal 3 | **23/23 passed**, zero compilation messages or validation errors |
| Independent JVM rerun | 11 tests, 414 assertions, zero failures |
| Original AST retrieval and replay under identical policy | PASS |
| Tampered source, parent and target store entries | Correctly refused |
| Layer boundaries and tracked-file hygiene | PASS |

The 23 captured modules comprise four distinct WGSL payloads, each emitted by both frontends.

| Shader | SHA-256 prefix |
|---|---|
| Heat ramp, linear | `33537d36b9d90804` |
| Heat ramp, sRGB | `893ce56959bc5bb1` |
| Velvet | `1e9fb628c4e72e65` |
| Vector surface | `47da19b539319174` |

I relied on the supplied four-runtime and lint results and independently reran the focused JVM suite.

### P1 — Blocking defects

**1. Builtin names bypass recursion and lexical binding checks.**  
[yin_to_uast.cljc:1501–1596](src/cljc/yang/postgraphics/yin_to_uast.cljc#L1501)

Both examples were admitted as builtin `:abs` calls.

```clojure
(defn abs [heat] (abs heat))
(let [abs heat] (abs heat))
```

Python `def abs(heat): return abs(heat)` was also admitted.

Resolve lexical bindings and declared functions before builtin dispatch, or reject reserved-name collisions explicitly.

**2. Python module assignments disappear in function-entry mode.**  
[yin_to_uast.cljc:2059–2095](src/cljc/yang/postgraphics/yin_to_uast.cljc#L2059), [2160–2181](src/cljc/yang/postgraphics/yin_to_uast.cljc#L2160)

```python
x = print(1)
def f(heat):
    return heat
```

Admission returned `:ok`. The effectful initializer was never checked.

With `heat = 0.25` followed by `def f(): return heat`, evaluation returned the external input `0.4` instead of `0.25`.

Validate every initializer and preserve module bindings during function lowering, or refuse unsupported mixed modules.

**3. Python wrapper recognition silently discards effectful operands.**  
[yin_to_uast.cljc:886–905](src/cljc/yang/postgraphics/yin_to_uast.cljc#L886), [1696–1702](src/cljc/yang/postgraphics/yin_to_uast.cljc#L1696)

Both live Clojure frontend reproductions returned `:ok`.

```clojure
(py/global-get (print heat) "heat")
(py/local-get heat (print heat))
```

Validate the complete canonical wrapper shape, including globals, local cells and literal metadata. Refuse unexpected operands at their exact paths.

**4. Python division silently changes numeric semantics.**  
[yin_to_uast.cljc:565](src/cljc/yang/postgraphics/yin_to_uast.cljc#L565), [1306–1325](src/cljc/yang/postgraphics/yin_to_uast.cljc#L1306), [1544–1571](src/cljc/yang/postgraphics/yin_to_uast.cljc#L1544)

| Expression | Expected | Actual CPU oracle |
|---|---:|---:|
| `x = 1 / 2; return f32(x)` | 0.5 | 0.0 |
| `return -3 // 2` with i32 output | −2 | −1 |
| `return 3 / 2` with i32 output | 1.5 or refusal | 1 |

Implement true-division promotion and signed floor division correctly. Refuse cases whose source semantics cannot be represented.

**5. Immediate-lambda argument substitution violates lexical scope.**  
[yin_to_uast.cljc:1677–1694](src/cljc/yang/postgraphics/yin_to_uast.cljc#L1677)

```clojure
(let [x 0.25]
  ((fn [x y] y) heat x))
```

At `heat = 0.4`, the admitted shader returned `0.4`. The correct result is `0.25`.

Evaluate all immediate-call arguments in the original environment before binding parameters. Preserve sequential `let` semantics through their canonical nested representation.

**6. Unreachable Python statements escape static validation.**  
[yin_to_uast.cljc:1927–1941](src/cljc/yang/postgraphics/yin_to_uast.cljc#L1927)

```python
def f(heat):
    return heat
    print(heat)
```

Admission returned `:ok`. The first return terminates validation of the remaining statements.

Validate unsupported syntax independently of control-flow reachability.

### P2 — Additional correctness and hardening defects

**7. Trailing nil changes the program result.**  
[yin_to_uast.cljc:511–515](src/cljc/yang/postgraphics/yin_to_uast.cljc#L511), [2062](src/cljc/yang/postgraphics/yin_to_uast.cljc#L2062)

`(do heat nil)` was admitted as `heat`. Preserve final-expression position and refuse a missing typed result.

**8. Provenance persistence bypasses bounded validation.**  
[yin_to_uast.cljc:2204–2209](src/cljc/yang/postgraphics/yin_to_uast.cljc#L2204), [2446–2449](src/cljc/yang/postgraphics/yin_to_uast.cljc#L2446)

Replacing an admission result’s source AST with a 5,000-level nested literal and calling `store-provenance` raised an uncaught `clojure.lang.ExceptionInfo`.

Run bounded validation before provenance hashing and convert encoding failures into structured refusals.

**9. Replay reports verification despite a different Stage-1 identity.**  
[yin_to_uast.cljc:2551–2563](src/cljc/yang/postgraphics/yin_to_uast.cljc#L2551)

Replaying the heat ramp with `{:policy {:max-nodes 250}}` returned `:verified? true` while producing a different source-derivation address.

Distinguish restricted-graph equivalence from exact derivation verification. Check the recorded policy and Stage-1 address before claiming complete verification.

### P3 — Test coverage

**10. Exact diagnostic paths are insufficiently asserted.**  
[yin_to_uast_test.cljc:241–249](test/yang/postgraphics/yin_to_uast_test.cljc#L241)

The shared assertion checks only that the path is a nonempty vector. A generic `[:root]` would satisfy every fixture.

Assert expected paths or resolve each path against the original AST and verify the offending node. Add regression cases for all findings above.

### Repository integrity

The worktree remains at `ae95e4e39`. No tracked files were modified. Review harnesses, emitted WGSL and validator artifacts were confined to a temporary directory.

The golden shader equivalence and external WGSL validation gates pass. The reproducible admission bypasses and semantic errors block acceptance.

VERDICT: CHANGES REQUESTED