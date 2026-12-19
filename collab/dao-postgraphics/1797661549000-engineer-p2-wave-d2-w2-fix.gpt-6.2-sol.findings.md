Completed-GMT: 2026-12-19 07:32:07 GMT
Completed-Local: 2026-12-19 14:32:07 +0700
Coding-Agent: Codex (assigned gpt-6.2-sol)
Session-ID: 01a28cfa-ff4e-7c51-8ec6-c219d1de0c40 (`rollout-2026-12-19T13-26-31-01a28cfa-ff4e-7c51-8ec6-c219d1de0c40.jsonl`)

# Wave D2 W2 fix and P2 review follow-ups

**W2 verdict — ESCALATE.** Both ratified limits remain in force. The optimized encoder emits identical canonical bytes. P2-1 and P2-2 are closed.

## W2 final-byte runs

The harness pairs the frozen NWGP layout-2 encoder with the canonical encoder starting from the same warmed admitted 1,000-draw plan. Both arms execute the renderer up to the packing seam. The canonical arm also translates the actual ordered records into command maps. Each arm warms up once for 200 frames, then runs 2,000 measured frames in each of three pairs. The mix is 400 textured quads, 400 plain triangles and 200 lit triangles. Chez monotonic time stops at the final contiguous bytes. The p95 is nearest rank, the 1,900th ordered sample in each 2,000-frame run. Per-frame byte parity runs after each timer stops and falls inside the GC observation interval. FFI/GPU wait is absent on this route. End-to-end frame time is unmeasured.

Apple M1 Pro, MacBookPro18,3, 16 GB, macOS 26.7.3. The archived D2 capture and this round use the sibling checkout's Chez/Jolt setup, Chez 10.4.1 and Jolt `25c3a8b7`, with `-Srepro -M:jolt`. The repository declares `45fe5194b`. These runs establish direction on this host. Both arms of each pair use the same Jolt build.

| Capture | Pair | NWGP p95 (ms) | Canonical p95 (ms) | Ratio | Both bounds |
|---|---:|---:|---:|---:|---|
| D2 before, `dd95e020b` | 1 | 233.351 | 1105.487 | 4.737× | Fail |
| D2 before, `dd95e020b` | 2 | 225.994 | 1048.188 | 4.638× | Fail |
| D2 before, `dd95e020b` | 3 | 224.439 | 1057.665 | 4.712× | Fail |
| After, `338e8d577` | 1 | 185.426 | 384.127 | 2.072× | Fail |
| After, `338e8d577` | 2 | 182.283 | 401.096 | 2.200× | Fail |
| After, `338e8d577` | 3 | 194.431 | 415.703 | 2.138× | Fail |

Optimized steady-state canonical p95 was 384.127–415.703 ms, with paired ratios of 2.072–2.200×. Every pair missed both bounds. The full harness exited 1 after the Rust parity check.

The optimized pilot (2 warmup, 5 timed per arm) was 194.070 ms NWGP and 434.527 ms canonical (2.239×). The archived warm p95s were 232.487 and 1132.481 ms. The after warm p95s were 178.235 and 370.006 ms.

| Capture | Pair | NWGP GC collections / pause ms | Canonical GC collections / pause ms |
|---|---:|---:|---:|
| Before | 1 | 3825 / 29568.806 | 55011 / 36087.638 |
| Before | 2 | 4492 / 30095.471 | 58221 / 32477.880 |
| Before | 3 | 4579 / 30441.192 | 57548 / 33034.719 |
| After | 1 | 4291 / 35109.898 | 12934 / 31715.780 |
| After | 2 | 4273 / 34846.693 | 12686 / 32016.447 |
| After | 3 | 4290 / 37654.017 | 13973 / 32926.061 |

Raw samples and allocation counters are archived locally in `build/w2-fix/steady-after.edn` and `build/w2-fix/results.edn`. The independent Rust reader matched the same ordered 1,000 draws and the three mix counts. Babashka logged a sandboxed sysctl cleanup warning after the verdict. Running the Jolt gate directly against the same report confirmed exit 1. Direct pre/post comparison yielded identical payloads.

| Bytes | Length | SHA-256 |
|---|---:|---|
| Layout-2 NWGP | 122656 | `a7844a1767e585f22ea112dbf81caf5ac1a599864852a0bafa0a24c06b0d15d8` |
| Canonical CBOR | 1580926 | `29f53382bf35b04fde92b5b658df8cfcd7223dcf6a35a4d4636399158f26830f` |

## Profile and optimization

Isolated phases reuse the same admitted frame or its captured records. Each phase has three warmups and 15 timed samples. Their independent p95s are directional and cannot be summed into a frame p95.

| Phase | Before p50 / p95 (ms) | After p50 / p95 (ms) |
|---|---:|---:|
| Shared renderer to packing seam | 117.325 / 154.660 | 114.151 / 132.517 |
| Ordered records to command map | 2.143 / 4.505 | 2.098 / 3.946 |
| Closed-field validation and normalization | 12.733 / 17.645 | 9.003 / 10.376 |
| Canonical numeric normalization and collection traversal | 24.499 / 38.077 | 21.979 / 24.344 |
| Final CBOR byte emission | 807.100 / 833.782 | 200.025 / 214.135 |
| Whole canonical pack at the record seam | 844.443 / 872.382 | 234.447 / 257.264 |
| D2 frozen layout-2 packing at that seam | 48.442 / 62.192 | 51.769 / 55.924 |

A pre-change counterfactual that reused encoded keyword fragments reduced CBOR p50 to 482.638 ms and p95 to 544.724 ms. It implicated keyword frame construction and repeated concatenation. The production cache validates depth on each occurrence and keys fragments by the exact namespace and name. A second encode-local cache remembers the sorted key positions for repeated keyword-only map and set shapes. Distinct encoded keywords imply distinct namespace/name pairs, so one verified order can also bypass structural equality hashing on subsequent occurrences. Mixed key collections retain the duplicate-byte and portable-equality checks. All dynamic values are encoded on every call. Both caches are bounded and live within one encode. No frame, input map or caller-visible array is retained.

Small native integers and headers use the same shortest CBOR form directly. Map assembly appends the same ordered fragments without a lazy flattening walk. WGPU validation reuses the static resource, binding and render field maps. Its canonical pass forwards safe native integers through to the codec and preserves the existing signed-zero and float64 normalization rules.

Instrumenting four repetitions of the same normalized frame confirmed where work disappeared. Per frame, identifier construction fell from 48,236 calls to 64, byte-fragment concatenations from 78,251 to 30,079, canonical key comparisons from 50,034 to 2,480, and portable equality checks from 13,206 to 2,000. The four profiled passes put exclusive key comparison at roughly 260–271 ms before and 2.6–2.9 ms after, equality checking at 65–79 ms before and 12–13 ms after, and generic number dispatch at 42–55 ms before and around 1.1 ms after. Instrumentation adds overhead to those durations. A fresh native bulk copy of the entire 1,580,926-byte payload took 0.226 ms p95. The remaining gap on this host is primarily the work of deriving those bytes and the shared renderer, with output volume still relevant to native and remote budgets.

## Architect escalation

The optimized encoder's minimum observed time was 231.844 ms at the packing seam, before the shared renderer. The renderer to a prebuilt-byte stub measured a minimum of 107.017 ms and p95 of 132.517 ms. Those measurements are floors for the tested paths, with both already above 2 ms. The profile's frozen P0 flat writer, `p0-w2/packer`, produced the same NWGP bytes in 1.147 ms p95 for packing alone. Installed at the same renderer seam, its full-path p95 was 122.509 ms. The historical D2 comparison uses the frozen general layout-2 encoder and is more permissive on the relative limit. The reviewer cited roughly 0.22 ms for that baseline. In the raw D2 report, the numbers are already in milliseconds and are approximately 224–233 ms.

1. **Bound interpretation.** If the 2 ms budget was intended for a native encoder fed a prepared, admitted command object, specify that input explicitly and re-freeze both matched arms from that point. Retain a separately measured admitted-plan-to-byte budget for renderer and record creation. This requires an owner decision because the ratified row currently includes that work. The present canonical pack also misses 2 ms even at the narrower seam.
2. **Structural change.** Preserve the existing wire first and prototype a direct encoder from admitted commands in the P3 native path. Prepare exact byte fragments from immutable descriptors, encode dynamic fields into one contiguous allocation, and eliminate the legacy record translation from the candidate production path. Re-run the same independent reader and gates on a matched admitted-plan input. Canonical output is 12.89× larger than NWGP for this trace. If structurally equivalent output still misses the relative budget, any compact descriptor-reference wire needs separate architecture and owner ratification. Account for the native blob cap, held-command budget and remote forwarding in that review.

## P2-1 and P2-2 closure

The fast-follows are from `1797649296000-reviewer-p2-wave-d2.qwen4-max.findings.md`.

- **P2-1.** The harness runs the Rust reader before parsing the benchmark EDN with Jolt. The top-level verdict must be boolean true. A report with a passing pair and aggregate false exited 1. All-pass exited 0. Missing aggregate and string `"true"` both exited 1. Pilot behavior is unchanged.
- **P2-2.** Portable tests cover the 16/17-byte buffer sizing edge and 256/260-byte texture row pitch over multiple rows and layers. They pin packed versus aligned transient staging accounting and identical dispatch. A matched budget-pressure sequence compares default suspension with synchronous presentation's retryable full response, checks unchanged ingress state, and verifies the original request dispatches after retirement.

| Runtime | Focused result |
|---|---|
| JVM | 128 tests, 4963 assertions, 0 failures, 0 errors |
| CLJS / Node 25.6.1 | 126 tests, 4958 assertions, 0 failures, 0 errors |
| CLJD / Flutter | 126 tests, 0 failures. The Flutter reporter counts tests. |
| Jolt / Chez, pinned `45fe5194b` | 128 tests, 4976 assertions, 0 failures, 0 errors, 0 namespace load failures |

All four lanes ran command, boundary, composer and terminal tests plus the four Jing CBOR suites. The Jolt build used for timing also passed the four graphics suites with 72 tests and 582 assertions. A direct old/new Jolt differential also matched 263 values or refusals on the pinned `45fe5194b` build, including cached-key depth enforcement, cache saturation, numeric widths and map/set ordering. The JVM device import-closure audit passed separately with 1 test and 28 assertions.
