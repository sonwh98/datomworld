Completed-GMT: 2026-12-16 14:46:56 GMT
Completed-Local: 2026-12-16 21:46:56 +0700 (Indochina Time)
Coding-Agent: codex (gpt-6.2-sol assignment)
Session-ID: 01a27f48-faae-74d0-bfe4-6ca71d52f697

# Jolt host admission performance r2

The bounded BLAKE3 call reduced isolated p95 from 241 µs to 93 µs for 15 digests. Sparse work showed no repeatable improvement in the short captures. Its timed hash phase spends most of its time producing canonical bytes. The bulk float scan reduced Game validation p95 from 2.902 ms to 0.634 ms in a harness that calls the P0 frame functions. Game adoption and quiet-host captures remain P2-Pre r3 work.

## Seam map and implementation

- `src/jolt/dao/host/hash.jolt` is the `:jolt` classpath override. `native/jolt-crypto/jolt_crypto.c` owns `jolt_crypto_blake3`. `native/jolt-crypto/CMakeLists.txt` links the static portable C build of the BLAKE3 1.8.7 release, built by `src/dev/jolt_native.clj` into `build/native/<platform>/jolt-crypto/lib`. Search of `native/jolt-wgpu/` found no hash wrapper. The fork under `build/tools/jolt` provides the loader, FFI and array backing. The relevant pinned sources are `host/chez/java/ffi.ss`, `host/chez/java/natives-array.ss` and `host/chez/scheme-adapter-runtime.ss`, where the existing plain `u8*` memcpy adapter documents Chez's GC rule.
- After the existing layout and libcrypto provenance gates, the override resolves the BLAKE3 entry by library handle. It submits a bytevector-backed input of at most 4 KiB and the backing of a fresh 32-byte result in one plain Chez `u8*` call. Chez keeps the thread active during this call, so GC waits for it to return. The C entry consumes both pointers synchronously. Inputs above the cap and boxed byte arrays use the existing blocking copy path. The cap bounds work during the GC exclusion window. The largest canonical payload observed on this Sparse sample was 808 bytes. SHA-256 continues to use the blocking path.
- A nonempty fast-path digest goes from seven native operations to one, counting the old two allocator calls, two frees, two boundary memcpys and one digest call. Each old empty digest omits one memcpy. The 15-digest synthetic sample has 8,757 input bytes and 480 digest bytes. It goes from 104 native operations and 9,237 boundary-copy bytes to 15 native calls and zero boundary-copy bytes. The old path also made an intermediate Chez-side copy of each input and output. Sparse still makes one hash call per digested node. Parents consume the children's digests, so one batch for the whole frame would change the caller interface and require a dependency-aware admission implementation.
- `dao.host.number/f32le-finite-in-range?` accepts a raw Chez bytevector of packed little-endian float32 values and an inclusive symmetric limit converted to double once. One Scheme traversal checks finite values and bounds, short-circuits, and leaves the buffer untouched. Empty buffers pass. Partial final floats return false. It uses the same representation and finite/range checks as the Game scan, including its integer limits and full-precision angle bound. The harness substitutes it in-process for measurement. P2-Pre can call it with the existing scratch bytevectors and their respective limits.
- A persistent native buffer would add mutable ownership, lifetime and concurrency requirements and still need buffer transfers. SIMD would change the qualified native build and would leave the dominant canonical encoding cost. A native C float scanner would add a wrapper and a borrowing or copy contract for the entire buffer. The Scheme scan already makes Game's absolute target plausible. The implementation uses the existing fork pin and wrapper ABI.

## Warm :spin direction only

Both Jolt captures used branch base `037dff54`, fork `45fe5194b76c25bb94175b9eb3bff122916c82a8`, Chez 10.4.1, the same darwin-arm64 native build and unchanged P0 frame functions. The harness used 200 warmup and 200 measured frames at 120 Hz per workload, with end checks outside the sample window. The two captures ran serially on the shared host, outside this session's test windows. Before load was 4.24/4.50/4.64 at entry and 4.01/4.44/4.61 at exit. After load was 3.04/4.01/4.43 at entry and 2.89/3.93/4.39 at exit. Both exceeded ruling §5.3's 1.0 pre-idle ceiling. These runs provide direction only. P2-Pre r3 owns the three-run quiet-host capture and gate anchor.

All phase cells give p50 / p95 / p99 in ms. The unchanged CLJS column is historical P2-Pre round B context from the pacing-ruling records. It uses the 10,000-frame final drivers on the shared host.

| Phase | Jolt before | Jolt after | Prior CLJS control |
| --- | --- | --- | --- |
| Sparse work | 2.661 / 3.403 / 6.813 | 2.681 / 3.734 / 6.600 | 0.926 / 1.392 / 3.824 |
| Sparse assembly | 0.005 / 0.016 / 0.022 | 0.005 / 0.023 / 0.048 | 0.007 / 0.024 / 0.040 |
| Sparse validation | 0.003 / 0.008 / 0.011 | 0.003 / 0.013 / 0.027 | 0.004 / 0.010 / 0.019 |
| Sparse hash phase | 2.652 / 3.386 / 6.767 | 2.672 / 3.724 / 6.558 | 0.911 / 1.371 / 3.564 |
| Sparse publish | 0.001 / 0.003 / 0.005 | 0.001 / 0.003 / 0.006 | 0.0005 / 0.0015 / 0.0030 |
| Game work | 3.300 / 3.439 / 3.549 | 1.225 / 1.306 / 1.343 | 1.516 / 1.746 / 5.736 |
| Game assembly | 0.500 / 0.529 / 0.610 | 0.655 / 0.669 / 0.735 | 0.167 / 0.201 / 0.527 |
| Game validation | 2.786 / 2.902 / 2.980 | 0.559 / 0.634 / 0.674 | 1.325 / 1.518 / 3.798 |
| Game seal | 0.009 / 0.019 / 0.151 | 0.010 / 0.014 / 0.087 | 0.012 / 0.039 / 0.094 |
| Game publish | 0.001 / 0.001 / 0.003 | 0.000 / 0.001 / 0.002 | 0.0003 / 0.0014 / 0.0032 |

The isolated sample times complete `blake3-bytes` calls over preallocated arrays. Before was 142 / 241 / 901 µs per 15 digests, or 9,467 / 16,067 / 60,067 ns per call when dividing each batch percentile by 15. After was 52 / 93 / 194 µs, or 3,467 / 6,200 / 12,933 ns per call by the same calculation. Those values include guest dispatch and output allocation, and are averages within each batch percentile.

To reproduce the short run, use `src/dev/jolt_admission_direction.jolt` with the direct launcher. Run against the original hash override with `JOLT_ADMISSION_SCAN` unset for the baseline, then set it to `bulk` with the optimized sources. Both runs gave 7 / 8 / 9 digest calls at p50 / p95 / p99 and the same Sparse root and Game digests.

## Remaining absolute gap

- **Sparse ≤1.5 ms.** The candidate direction sample is 2.234 ms above target. An extra instrumented 200-frame pass, with external load and timing wrappers, observed 2.708 ms p50 inside `jing/canonical-bytes`, 0.010 ms in `hash/blake3-bytes`, and 2.797 ms for the complete hash phase. Frame input was 4,255 / 5,063 / 5,870 bytes at p50 / p95 / p99. The original label “hash” includes CBOR encoding, hex rendering and graph bookkeeping. Further FFI reductions cannot cover a multi-millisecond gap. The next investigation would measure canonical CBOR emission and map ordering on the existing fixture and qualify any changes against the frozen corpus.
- **Game ≤2.0 ms.** The harness result has 0.694 ms of directional headroom. P2-Pre still has to replace the scalar scan in its driver, keep the same source-fixture pairing for the real comparison, and establish the quiet-host distribution with normal retention and audit cadence.

## Parity and probes

- `jing/content-hash {:a 1}` on the direct Jolt launcher returned `084ca53c33f6f8d3f9ce42810e947d7b0d68115edbb13955f723834fa13d2ce0`.
- The CBOR conformance test now checks `jing/content-hash` against the frozen per-vector BLAKE3 digest via independently checked canonical bytes. JVM, Node, ClojureDart and Jolt each printed the 208-row common canonical manifest digest `8268b4d38ae11743dc6fc9f36191c7e68077c84f4abcbc2a7392aabff6c9c299`. Targeted JVM tests passed 39 tests / 602 assertions. Node passed 37 / 597. ClojureDart passed all 37 generated tests through the Dart VM package:test runner using the proxy-unset environment. The Flutter runner requires a loopback listener, which the sandbox refused. Jolt passed 40 / 1,067. The latter includes 457 bulk-versus-scalar and partial-word assertions across signed zero, subnormals, boundaries, random raw words, NaNs and infinities.
- Raw BLAKE3 tests cover empty input, `abc` and the official 1,024 / 4,096 / 4,097-byte vectors, including the direct-to-blocking transition and independent digest arrays. The native allocation fault probe passed. It observed zero native allocations for small bytevector-backed input, verified boxed input parity through the fallback, and verified cleanup after a failing second allocation on the blocking path. The 256 MiB probe matched the public digest to the native digest and recorded a full collection completing at 66 ms while the native hash was still running until 342 ms.
- Sparse's incremental and full rebuild both ended at `93d7001332fc2d91bc5d34e770d926ef4f34c610f337ed639b959f591c3740ec`. Game kept topology `2819497df45569690e15a08d52b22fcb063db2709c305a1e90108da47ca5c21a` and retained motion digest `06958b6ee451dcd67cb8c1e9b1a561e0a4a09451ee4a93306f7f8cce5d014d4e` after another scratch reuse. These digests matched before and after.

The raw short captures, instrumented Sparse breakdown and targeted test logs are under `target/jolt-admission-r2/`.
