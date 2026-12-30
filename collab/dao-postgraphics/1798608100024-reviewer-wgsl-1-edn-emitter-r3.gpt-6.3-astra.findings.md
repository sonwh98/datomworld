Completed-GMT: 2026-12-30 05:23:16 GMT
Completed-Local: 2026-12-30 12:23:16 ICT
Coding-Agent: codex
Session-ID: 01a2c3fa-4166-7c01-bd7c-a5b244418e76

# `wgsl-1` — R3 final sign-off

**Verdict: BLOCKED.** Three findings are fully closed. The fourth fixes the original counterexamples but introduces a valid-helper rejection and retains a constructor bypass.

## Disposition

| R2 finding | Status | Verification evidence |
|---|---|---|
| P1 — Exponent saturation | **Closed** | `src/cljc/yang/wgsl.cljc:316–328,356–404`. Mantissa-dependent cap and corrected effective exponent. Both long-literal regressions covered at `test/yang/wgsl_test.cljc:607,1051`. |
| P2-1 — Empty return-attribute bypass | **Closed** | `src/cljc/yang/wgsl.cljc:2539–2584`. Struct return validation follows the underlying type. Independently confirmed legal `:S` and `[:S {}]` produce identical digests. |
| P2-2 — Duplicate builtins and compute locations | **Closed** | `src/cljc/yang/wgsl.cljc:2267–2308,2476–2536`. Direct and struct-propagated interfaces checked. Regression coverage at `test/yang/wgsl_test.cljc:839–858`. |
| P2-3 — Constructor and must-use statements | **Partially closed** | `src/cljc/yang/wgsl.cljc:535–575,1612–1626,2115–2124`. Original regressions pass, but two additional probes fail below. |

## Remaining actionable findings

**P2 | `src/cljc/yang/wgsl.cljc:536–575,1617–1623,3151–3157` | Valid user-defined helpers shadowing builtins are rejected | Resolve declaration names before applying builtin exclusions.**

Independently reproduced with:

```clojure
[:wgsl/module
 [:fn :run [] nil [:expr [:call :abs]]]
 [:fn :abs [] nil]]
```

R3 returns `:yang.wgsl/invalid-statement`. The same failure occurs when `:abs` is supplied through `:library`.

[WGSL scope rules](https://www.w3.org/TR/WGSL/#scope) explicitly permit module-level functions to shadow predeclared builtins.

Move name-dependent must-use checks into cross-declaration validation after library splicing. Preserve constructor refusal and distinguish user-defined functions from predeclared builtins.

**P2 | `src/cljc/yang/wgsl.cljc:449–461,565–575,1498–1509` | Inferred matrix constructors bypass statement refusal | Include inferred constructor names in statement-capability validation.**

Independently reproduced:

```clojure
[:wgsl/module
 [:fn :f [] nil
  [:expr [:call :mat2x2 1.0 2.0 3.0 4.0]]]]
```

R3 returns `:ok` and emits:

```wgsl
fn f() {
    mat2x2(1.0, 2.0, 3.0, 4.0);
}
```

The [WGSL matrix constructor](https://www.w3.org/TR/WGSL/#mat2x2-builtin) requires its result to be used. The current check covers `:mat2x2f` and vector-form type targets but misses `:mat2x2`.

Reject inferred matrix constructors in statement position and cover other inferred constructor names, including `:array`. Add standalone and `:for` regression fixtures.

## Verification

| Gate | Result |
|---|---|
| CLJ | Independently reran **11 tests, 1,211 assertions, zero failures/errors** |
| CLJS | Independently reran compiled suite **10 tests, 1,197 assertions, zero failures/errors** |
| CLJD | Orchestrator-reported 10/10 passing |
| Jolt | Orchestrator-reported 1,211/1,211 passing |
| Lint | Orchestrator-reported clean |
| Native Naga / Chrome WebGPU | External validation remains unverified |

**Final disposition: BLOCKED — zero remaining P1 findings, two P2 defects within the fourth remediation.**

Read-only review complete. No files modified.
