Completed-GMT: 2026-12-29 22:16:05 GMT
Completed-Local: 2026-12-30 05:16:05 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: 01a2be04-13f9-7ac3-8e1c-34bfb4da7d1e

# wgsl-0 R3 final sign-off review

**Verdict: BLOCKED — one reproducible JVM cast regression remains.**

All four original R2 counterexamples are addressed. However, the R5 binary32 conversion introduces an unchecked host exception for large floating-point operands.

Independent JVM verification completed with **53 tests, 866 assertions, 0 failures, 0 errors**. No files were edited.

## Disposition table

`U` = `src/cljc/dao/postgraphics/uast.cljc`  
`T` = `test/dao/postgraphics/uast_test.cljc`

| Finding | Final disposition | Evidence | Remaining action |
|---|---|---|---|
| R2-01 — Bounded structural validation | **CLOSED** | U:524–540, 1220–1299, 1337–1352, 1662–1691. Every expression child is visited, malformed children are refused, and envelope collections are bounded. T:1412–1460 covers the original bypass. | None. |
| R2-02 — Binary32 cast proof agreement | **Original bypass CLOSED; new regression OPEN** | U:732–742, 2184–2215. T:1497–1527 confirms literal and parameter casts agree with admitted intervals. JVM conversion still throws before clamping for oversized operands. | Resolve R3-01 below. |
| R2-03 — Canonical provenance digests | **CLOSED** | U:1857–1872, 1896–1903 enforces canonical algorithm-prefixed digest identities. T:1267–1271, 1302 onward covers placeholders, malformed payloads and namespaces. | None. |
| R2-04 — Signed-zero canonicalization | **CLOSED** | U:1508–1515, 2045–2065, 2509–2513 documents the literal canonicalization exception. T:1088–1110 verifies literal identity and runtime negative-zero preservation. | None. |

## New actionable finding

**R3-01 — P1 | U:741, 2193–2198, 2209–2214 | JVM binary32 conversion throws before saturation | Guard oversized operands before checked float conversion.**

The JVM branch of `f32-round` uses `(double (float x))`. Clojure's checked `float` conversion throws when the operand exceeds the representable binary32 range. Consequently, neither cast reaches its saturation checks.

Confirmed JVM counterexample:

```clojure
(let [a (u/admit
          (probe :i32
                 (call :i32 (call :exp (lits 90 :f32)))))]
  (u/evaluate a {}))
```

Admission returns `:admitted`. Evaluation throws:

```text
java.lang.IllegalArgumentException:
Value out of range for float: 1.2204032943178408E39
```

The same exception occurs for `:u32`. Additional probes reproduced it with a supplied finite `1.0e40` parameter and positive infinity from floating division.

**Concrete fix:** Perform saturation and nonfinite handling before checked JVM conversion, retaining binary32 rounding for operands inside the target integer bounds. Alternatively, implement IEEE binary32 conversion that permits overflow to infinity and apply the existing saturation checks afterward.

Add regression tests for both integer targets covering oversized positive and negative values, computed overflow, and nonfinite operands. No raw host exception should escape.

## Merge recommendation

The original structural-validation, provenance, and signed-zero findings are closed. The original discrete-index counterexample is also closed.

**BLOCKED pending R3-01.** After that correction passes JVM regression testing, CLJS, CLJD and Jolt verification remain the outstanding cross-runtime merge gate.
