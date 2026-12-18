Completed-GMT: 2026-12-16 15:15:49 GMT
Completed-Local: 2026-12-16 22:15:49 +0700 (Indochina Time)
Coding-Agent: codex (gpt-6.2-sol assignment)
Session-ID: 01a27f48-faae-74d0-bfe4-6ca71d52f697

# Jolt perf r3 — canonical byte emission

**Verdict.** Byte-identical changes brought Sparse work p95 from **3.614 ms to 1.394 ms** in the first 200-frame pair. The repeated pair went from **3.781 ms to 1.354 ms**. Persistent identity stays on the existing canonical profile. The short captures make 1.5 ms plausible and leave P2-Pre r3's quiet-host gate open. No owner ruling is needed for this patch.

## What the Sparse hash phase spends time on

The profiler records the values actually passed to `jing/content-hash` by 200 Sparse frames after 200 warmup frames. It replays those values without frame pacing or graph work and measures inclusive elapsed time around selected vars. Calls represent medians per frame. Elapsed cells are milliseconds per frame at p50 / p95. Nested rows overlap. Wrapper dispatch, clocks and accounting increase elapsed time, especially for small nested operations. The unwrapped replay p50 / p95 / p99 was 2.949 / 3.645 / 4.383 ms before and 0.951 / 1.161 / 1.209 ms after.

| Operation | Calls p50 before → after | Timed before | Timed after |
| --- | ---: | ---: | ---: |
| Canonical encoder, inclusive | 7 → 7 | 7.165 / 9.014 | 3.988 / 5.274 |
| Fragment assembly including copy and allocation | 284 → 120 | 2.955 / 4.034 | 1.741 / 2.551 |
| Byte-array copies through `bytes/copy!` | 832 → 668 | 0.827 / 1.411 | 0.356 / 0.433 |
| Byte-array allocations through `alloc` and `from-vector` | 682 → 518 | 0.354 / 0.475 | 0.270 / 0.333 |
| Keyword and symbol framing, inclusive | 47 → 47 | 3.304 / 4.413 | 2.027 / 2.787 |
| Separate Jing UTF-16 validation pass | 101 → 0 | 0.488 / 0.680 | eliminated |
| Host UTF-8 encoding | 157 → 157 | 0.503 / 0.661 | 0.051 / 0.069 |
| Map and set ordering comparator | 29 → 29 | 0.170 / 0.210 | 0.166 / 0.197 |
| Duplicate-key/element hex rendering | 40 → 0 | 0.374 / 0.520 | eliminated |
| Portable equality collision check | 17 → 17 | 0.121 / 0.193 | 0.087 / 0.136 |
| Number emission, inclusive | 16 → 16 | 0.520 / 1.128 | 0.410 / 0.535 |
| CBOR header emission, inclusive | 356 → 356 | 0.787 / 1.047 | 0.725 / 0.892 |
| Native BLAKE3 host entry | 7 → 7 | 0.018 / 0.030 | 0.013 / 0.019 |
| Final 64-character digest hex | 7 → 7 | 0.059 / 0.079 | 0.055 / 0.078 |

`bytes/copy!` moved 14,930 / 17,500 bytes per frame before and 12,793 / 15,152 after. The profiler counts actual lengths passed to this API. UTF-8's own copy is outside that count. The pinned sort comparator's call count held steady. The Sparse phase includes map ordering, but byte-buffer and identifier/text plumbing offered more room than comparison itself.

The paired profiler used 1-minute loads of 8.18 → 9.09 before and 9.09 → 9.01 after. The first profile, captured before the production edits, also showed fragment assembly and identifiers as the largest nested costs. The repeated profile added copy-length accounting. See `tools/jolt-admission-r3/breakdown.jolt` and `target/jolt-admission-r3/breakdown-*.log`.

## Byte identity and implementation

- **Map and set membership.** Encode each member in its original traversal order, then sort encoded keys with the existing unsigned lexicographic comparator. Compare adjacent keys for exact byte equality, which detects exactly the collisions detected by hex strings. The duplicate check still precedes portable equality collapse and follows member encoding. The comparator, decoded equality, refusal classes and frame headers retain their rules.
- **Fragment emission.** Named frames write the same tag, pair head, UTF-8 name and payload directly into one frame output. Identifier namespace and name headers and payloads feed that output without separately copying both strings and each intermediate array. Set framing also assembles into one output. The writer still sizes and allocates fresh outputs from the same component lengths and bytes. Explicit depth checks remain in the callers at the original depths.
- **Text and copies.** Each string uses the strict host encoder once. JVM, Node and Dart keep the existing host surrogate validation and Jing refusal translation. Chez strings are sequences of Unicode scalar values, so the extra UTF-16 views and surrogate scan had no failing input on Jolt. Jolt encodes with the same `string->utf8` and uses the pinned byte-array conversion for the block copy. Jolt's `bytes/copy!` retains its profile range checks before dispatching to the pinned overlap-safe `System/arraycopy` shim, including its boxed-array fallback. Both optimizations use the existing fork interfaces.
- **Alternatives considered.** Changing key order, tag layout, numeric representation or identifier spelling would change persistent identity and independently require an owner ruling. A general two-pass writer or growable buffer would touch recursion and ownership across all value types. The timings support the smaller fragment and host changes. Interning identifier encodings would add mutable cache state and lifetime management. The patch uses no cache, serialization version, fixture regeneration or pin request.

## Direction captures

All pairs used the same worktree and P0 frame functions, the r2 host seams, macOS arm64, Jolt fork `45fe5194b76c25bb94175b9eb3bff122916c82a8` and Chez 10.4.1. Each workload used 200 warmup and 200 measured `:spin` frames at 120 Hz. Game used the bulk scan in both captures. The initial baseline was taken at `d4efc310` before production edits. The repeat used the original codec and host bytes/text files extracted from that revision into an extra classpath root.

| Stage | Initial before p50 / p95 / p99 ms | Initial after p50 / p95 / p99 ms |
| --- | ---: | ---: |
| Sparse work | 2.995 / 3.614 / 7.724 | 1.140 / 1.394 / 1.525 |
| Sparse hash phase | 2.965 / 3.605 / 7.689 | 1.123 / 1.378 / 1.498 |
| Sparse assembly | 0.012 / 0.026 / 0.032 | 0.006 / 0.021 / 0.023 |
| Sparse validation | 0.007 / 0.014 / 0.020 | 0.004 / 0.011 / 0.012 |
| Sparse publish | 0.002 / 0.004 / 0.006 | 0.001 / 0.002 / 0.003 |
| Game work | 1.041 / 1.249 / 4.234 | 1.029 / 1.137 / 1.306 |

Initial start and end load averages were 16.70/18.78/16.72 → 18.26/19.02/16.84 before and 26.36/17.85/16.60 → 23.74/17.57/16.52 after. The repeat started and ended at 9.01/12.84/14.68 → 7.80/12.39/14.49 before and 7.80/12.39/14.49 → 7.37/12.14/14.38 after.

| Stage | Repeat before p50 / p95 / p99 ms | Repeat after p50 / p95 / p99 ms |
| --- | ---: | ---: |
| Sparse work | 3.000 / 3.781 / 8.299 | 1.155 / 1.354 / 2.115 |
| Sparse hash phase | 2.959 / 3.741 / 8.259 | 1.117 / 1.311 / 2.097 |
| Game work | 1.088 / 1.393 / 2.113 | 0.995 / 1.217 / 2.615 |

All captures are directional and exceed the quiet-host pre-idle limit. Post-change p95 has 0.106–0.146 ms of directional headroom to 1.5 ms. Both p99s remain above 1.5 ms.

The incremental Sparse root matched an independent full rebuild in every run. The root was `93d7001332fc2d91bc5d34e770d926ef4f34c610f337ed639b959f591c3740ec`. Game kept the same retained payload digest `06958b6ee451dcd67cb8c1e9b1a561e0a4a09451ee4a93306f7f8cce5d014d4e` after scratch reuse. BLAKE3 calls stayed at 7 / 8 / 9 per frame at p50 / p95 / p99.

## Differential fuzz and parity

The opt-in test compares fresh bytes directly against the executable `d4efc310` encoder. On Jolt the reference also uses the original host bytes and text namespaces. Refusals compare class and diagnostic. Checked inputs include all constructible frozen Jing corpus rows for each host, including the common 208 canonical rows. Constructor-only refusals are checked against their frozen classes. The RFC Appendix A vectors exercise the Jing-compatible examples byte for byte and compare profile refusals on the other examples. The deterministic fuzz adds 1,500 datoms with recursive collections, heterogeneous map keys, metadata, Unicode identifiers, binary payloads, signed zero, integral floats, NaN, exact bignums and rich numerics. Hand-picked cases cover depth around 128, length heads around 24/256/65,536, unsafe integral JS Number above 2^53, duplicate byte keys/elements, and value-refusal precedence. [RFC 8949 Appendix A](https://www.rfc-editor.org/rfc/rfc8949.html#appendix-A)

| Runtime | Targeted result |
| --- | --- |
| JVM | 42 tests, 2,619 assertions, zero failures/errors |
| Node / CLJS | 40 tests, 2,613 assertions, zero failures/errors |
| Dart / CLJD | 40 tests passed with the proxy-unset Dart VM runner |
| Chez / Jolt | 54 tests, 2,781 assertions, zero failures/errors/load failures |

The Jolt differential passed 2,004 assertions with the shared Jing changes on the old host code, with the new byte copy added, and with the new text path added. The targeted Jolt host-byte and text suites also passed. All four runtimes reproduced common canonical manifest digest `8268b4d38ae11743dc6fc9f36191c7e68077c84f4abcbc2a7392aabff6c9c299`. Direct Jolt `(jing/content-hash {:a 1})` gave `084ca53c33f6f8d3f9ce42810e947d7b0d68115edbb13955f723834fa13d2ce0`.

Generate the baseline with `sh tools/jolt-admission-r3/prepare-reference.sh`. Supply the following EDN via `-Sdeps`, then include the `:r3-diff` alias in the normal target launcher and select `dao.jing.cbor-differential-test`.

```clojure
{:aliases {:r3-diff {:extra-paths ["tools/jolt-admission-r3"
                                 "target/jolt-admission-r3/reference"]}}}
```

For JVM discovery add `-d tools/jolt-admission-r3 -d test`. For Dart, compile the namespace and run the generated tests with the Dart VM's `package:test` runner under the proxy-unset environment. This works within the sandbox without the Flutter test launcher's loopback listener. Raw logs are under `target/jolt-admission-r3/`. P2-Pre owns the admission gate captures and the orchestrator owns wide G2 tri-host testing on shiva before merge.
