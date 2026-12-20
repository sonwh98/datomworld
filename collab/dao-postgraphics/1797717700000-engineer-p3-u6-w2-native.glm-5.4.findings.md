Completed-GMT: 2026-12-20 02:51:43 GMT
Completed-Local: 2026-12-20 09:51:43 +0700
Coding-Agent: glm
Model: GLM-5.4
Session-ID: pending (glm CLI; brief 1797717700000)

# P3 U6: W2 native codec qualification (2 ms absolute)

Role: Systems Engineer (performance qualification). Branch `feat/p3-u6-w2-native`,
harness commit `3b721e12` (`3b721e1205b46e4dc74b29b03dc2eacc438e1b35`), which is also the
commit every number below was produced at. The evidence is in
`bench/postgraphics/results/p3-u6/` on the same branch. The worktree was cut at
`aba8c119f` and fast-forwarded to the current `origin/master` tip `9e2601b8` before any
work; the difference is the U2 fast-follow (seam status mapping, its README, tests), and
the encoder, the layout table, the Rust reader and the boundary are byte-identical at
both commits.

## 1. Verdict

**The steady p95 ≤ 2 ms bound is NOT MET on both lanes, by more than two orders of
magnitude.** The other two conjuncts of the gate hold on every frame: the independent
Rust reader and the portable decoder agree on every frame, and every frame a capture
produced is byte-identical to the reference frame.

| Lane | Gated workload p95, three captures (ms) | Median p95 | max/min | Admissible | Median / 2 ms | Verdict |
|---|---|---:|---:|---|---:|---|
| Jolt (the lane of plan §3 U6, and the encoder's only production runtime) | 499.62 / 493.89 / 491.51 | **493.89 ms** | 1.0165 | yes | 246.9x | **NOT MET** |
| JVM (the test lane named in the brief) | 111.19 / 104.36 / 112.09 | **111.19 ms** | 1.0741 | no | 55.6x | **NOT MET**, falsification only |

- Jolt satisfies the quiet-host capture rule (spread 1.65%, limit 5%), so its three
  captures are admissible and the median is citable as a quantitative baseline for
  whatever comes next. It is 246.9 times the bound.
- The JVM spread is 7.40%, above the 5% rule, so the JVM numbers are falsification-only
  and are not a regression baseline. The margin makes the falsification unambiguous
  anyway: the lowest p95 of any JVM capture is 104.36 ms.
- No capture of either lane has a run within 2 ms (0 of 3 on each).

Which lane leads: the brief names the JVM lane for the cljc encoder tests, the
architect plan's U6 row names "Jolt quiet-host", and the native seam runs the encoder on
Jolt (`src/jolt/dao/nao/wgpu/native.jolt:153`). I measured both. The lead verdict is
Jolt; the JVM lane is reported as briefed.

## 2. What was measured

The span is the production encoder, `dao.nao.wgpu.flat-codec/encode`, from the batch the
native seam hands it to the owned contiguous batch bytes. Nothing else is timed:
admission, the seam's lowering, hashing and every parity check are outside the timer.
The FFI copy-in that follows (`copy-in` in `native.jolt`) is not part of the codec span
(W §9.6: "excluding FFI/GPU wait") and was not measured.

The gated workload is one presenting pass command whose render step holds 1,000 draws
in the W2 mix: 400 textured quads, 400 solid triangles, 200 lit triangles. Each draw has
the nine fields of the P2 W2 canonical arm (`bench/postgraphics/p2_w2.cljc:26`):
program, entry, stencil reference, pipeline state, bindings, vertex buffers, viewport,
scissor and the draw. How the batch is prepared (`p3_u6.cljc`, `prepare-w2`):

1. A mock device is opened and the setup commands are executed to completion through
   `dao.nao.wgpu.mock`: surface configure, three buffers, two textures, three programs.
   Each must be admitted (stream outcome ok, no refusal fact) or the capture aborts.
2. The frame command, with references to the committed generations read back from the
   device, is admitted by `dao.nao.wgpu.boundary/append!`. The capture aborts unless
   exactly one `:dispatch` effect comes back.
3. `dao.nao.wgpu.batch-abi/dispatch-bytes` is then run on that plan, as the native seam
   does, and its call of the encoder is captured. That captured argument is the batch:
   logical resource ids already lowered to physical backings, the surface slot already
   given its native name. Re-encoding the captured batch must reproduce the seam's own
   frame.

The resulting frame is 384,411 bytes, one command. Its SHA-256 is
`25efd15a83314e7d4174689bca5f749d55e52d61ac40e278269f1373ad03f4cc`.

Informational workloads, each timed in the same capture: the same mix at 250, 500 and
2,000 draws, and the three encodable U1 golden command sets
(`dao.nao.wgpu.flat-codec-test`). The golden workloads encode to bytes identical to the
frozen fixtures `mixed`, `blob` and `empty` under `test/fixtures/postgraphics/v11/p3-u1`.

Discipline: the gated workload takes 200 warm and 2,000 timed frames per capture
(the W2 discipline of W §9.6); informational workloads take 20 and 100. Frames run back
to back on a monotonic clock with nearest-rank percentiles. Every frame, warm or timed,
must equal the reference frame byte for byte; that comparison is outside the timer.
Three captures per lane, each a fresh process.

## 3. Host and idle-window evidence

**Host: shiva**, over ssh, not darkstar. darkstar's load average was 17.56 / 11.83 /
6.98 when the round began (other sessions), so it was never a candidate for evidence;
its only contributions were lint and a load-independent call count.

| | |
|---|---|
| CPU | AMD Ryzen Threadripper 2920X, 12 cores, 24 threads, one NUMA node, governor `schedutil` |
| Kernel | Linux 7.0.0-44-generic x86_64 |
| JVM | OpenJDK 21.0.13.1, default flags (max heap 16,040 MiB), Clojure 1.11.3 (Clojure CLI 1.11.3.1463) |
| Jolt | `45fe5194b76c25bb94175b9eb3bff122916c82a8`, the `jolt-toolchain.edn` pin, 7 submodules verified, on Chez 10.4.1 threaded |
| Rust | cargo and rustc 1.95.0 |

The Jolt toolchain was provisioned in the scratch clone for this round
(`bb bootstrap:jolt`, `bb gen:antlr --target cpp`, `bb build:jolt-native`). The
libcrypto gate passed against the qualified pin: `/usr/lib/x86_64-linux-gnu/libcrypto.so.3`,
SHA-256 `2785b623…b05e`, package `libssl3t64 3.0.13-0ubuntu3.18`.

The quiet-host capture rule (architect ruling 1797365100000, Q3/Q4) is enforced by the
script: before each capture, 60 s with nothing of the script running, then the 1-minute
load average must be at or below 1.0; load and the busiest processes are logged at the
start and the end.

| Capture | Pre-idle check (UTC) | Pre-idle load (1 min) | Load at start | Load at end |
|---|---|---:|---:|---:|
| jvm run 1 | 2026-12-20T01:16:12Z | 0.78 | 0.78 | 1.65 |
| jvm run 2 | 2026-12-20T01:21:44Z | 0.99 | 0.99 | 1.88 |
| jvm run 3 | 2026-12-20T01:27:17Z | 0.91 | 0.91 | 1.66 |
| jolt run 1 | 2026-12-20T01:32:56Z | 0.90 | 0.90 | 1.26 |
| jolt run 2 | 2026-12-20T01:56:19Z | 0.72 | 0.72 | 1.54 |
| jolt run 3 | 2026-12-20T02:19:32Z | 0.84 | 0.84 | 1.46 |

Every pre-idle check passed on the first try; none waited. Before this round ran
anything on the host its load average was 0.31 / 0.48 / 0.61. The pre-idle values in
the table are higher than that baseline because each one still carries the decaying
average of the capture before it.

Two things a reviewer should weigh:

- **The host was not exclusive.** Another user's desktop session was logged in
  throughout: Steam's web helper (5 to 8% of one core), Steam, the Epic Games launcher
  and a WebKit process, plus a libvirt virtual machine at about 4%. Every start and end
  snapshot in `load.txt` shows the same set, together under a quarter of one core (the
  account name is shown as `user` in the committed copy of that file). I ran
  nothing else on the host during the sequence; my only activity was `grep`, `uptime`
  and `ps` polls. The numeric precondition held; the rule's "no other user load" clause
  did not hold strictly.
- **Toolchain pins differ from the repository pins** on this host: Clojure CLI
  1.11.3.1463 against the pinned 1.12.4.1602, cargo 1.95.0 against 1.100.1.

## 4. Captures

Gated workload, one row per capture. Times in milliseconds.

| Lane | Run | Measured (UTC) | Warm | Timed | Min | p50 | p95 | p99 | Max | Mean | First-quarter p50 | Last-quarter p50 |
|---|---:|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| jolt | 1 | 2026-12-20T01:33:12 | 200 | 2000 | 474.59 | 483.83 | **499.62** | 513.93 | 548.44 | 485.90 | 484.23 | 483.02 |
| jolt | 2 | 2026-12-20T01:56:35 | 200 | 2000 | 470.96 | 481.23 | **493.89** | 502.93 | 523.92 | 482.38 | 482.75 | 479.19 |
| jolt | 3 | 2026-12-20T02:19:48 | 200 | 2000 | 464.05 | 477.87 | **491.51** | 495.75 | 518.45 | 479.14 | 479.05 | 476.89 |
| jvm | 1 | 2026-12-20T01:16:16 | 200 | 2000 | 96.60 | 98.43 | **111.19** | 112.83 | 141.03 | 100.48 | 99.56 | 98.08 |
| jvm | 2 | 2026-12-20T01:21:47 | 200 | 2000 | 98.35 | 99.95 | **104.36** | 111.17 | 123.89 | 100.70 | 100.14 | 99.67 |
| jvm | 3 | 2026-12-20T01:27:21 | 200 | 2000 | 98.32 | 101.60 | **112.09** | 113.68 | 124.23 | 103.12 | 101.15 | 101.50 |

The capture is steady: the median of the first quarter and of the last quarter of the
timed frames agree within 1.5% in every capture, and the Jolt captures drift slightly
faster towards the end.

Managed heap over the 2,000 timed frames of the gated workload:

| Lane | Run | Collections | GC time (ms) | Allocated bytes per frame |
|---|---:|---:|---:|---:|
| jolt | 1 | 29467 | 1806.0 | 123499447 |
| jolt | 2 | 29467 | 1750.5 | 123499447 |
| jolt | 3 | 29467 | 1730.3 | 123499447 |
| jvm | 1 | 379 | 508.0 | 112770822 |
| jvm | 2 | 358 | 485.0 | 106505038 |
| jvm | 3 | 361 | 493.0 | 107225638 |

The encoder allocates about 123 MB per frame on Jolt and about 107 to 113 MB on the
JVM. Collection time is about 0.2% of the span on Jolt (0.9 ms per frame against 481 ms)
and about 0.25% on the JVM, so the cost is the encoder's own work, not collection
pauses. The tail is modest and not explained by the GC counters alone: on the JVM p99 is
about 11 ms above p50 while the recorded collection time averages 0.25 ms per frame; I
did not attribute the rest.

### The gate

| Lane | p95 per run (ms) | Median p95 (ms) | max/min | Admissible (≤ 1.05) | Runs within 2 ms | Median / 2 ms | Verdict |
|---|---|---:|---:|---|---:|---:|---|
| jolt | 499.62 / 493.89 / 491.51 | 493.89 | 1.0165 | yes | 0 / 3 | 246.9x | **not-met** |
| jvm | 111.19 / 104.36 / 112.09 | 111.19 | 1.0741 | **no** | 0 / 3 | 55.6x | **not-met** |

### Every workload

Median over the three captures of each lane, in milliseconds. Only `w2-1000` is gated.

| Workload | Draws | Commands | Frame bytes | Timed frames | JVM p50 | JVM p95 | JVM p99 | Jolt p50 | Jolt p95 | Jolt p99 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| w2-1000 | 1000 | 1 | 384411 | 2000 | 99.95 | 111.19 | 112.83 | 481.23 | 493.89 | 502.93 |
| w2-250 | 250 | 1 | 96261 | 100 | 24.71 | 26.05 | 26.76 | 119.13 | 120.64 | 121.07 |
| w2-500 | 500 | 1 | 192311 | 100 | 49.14 | 51.51 | 52.57 | 238.76 | 241.62 | 242.90 |
| w2-2000 | 2000 | 1 | 768611 | 100 | 202.32 | 205.35 | 206.99 | 959.01 | 968.98 | 972.83 |
| u1-mixed | 0 | 7 | 1129 | 100 | 0.355 | 0.401 | 0.553 | 1.278 | 1.310 | 1.375 |
| u1-blob | 0 | 1 | 77 | 100 | 0.026 | 0.034 | 0.041 | 0.082 | 0.090 | 0.091 |
| u1-empty | 0 | 0 | 16 | 100 | 0.002 | 0.002 | 0.002 | 0.011 | 0.012 | 0.012 |

## 5. Reading the numbers

- **Cost per draw** (median p50 of the gated workload): Jolt 481.2 µs, JVM 100.0 µs. It
  is linear in draws, between 476 and 481 µs on Jolt and between 98 and 101 µs on the
  JVM at 250, 500, 1,000 and 2,000 draws. The frame is 384 bytes per draw.
- **What fits in the bound** (derived from those costs, not measured): about 4 draws in
  2 ms on Jolt and about 20 on the JVM. In a 120 Hz frame of 8.33 ms: about 17 draws on
  Jolt and about 83 on the JVM.
- **The fixed cost alone is large on Jolt**: the U1 golden batch of 7 commands and 1,129
  bytes, with no draw at all, takes 1.310 ms p95 on Jolt, 65% of the whole budget.
- **Warm-up is not the explanation.** The JVM pilot with 2 warm frames was already at
  about 100 ms; 200 warm frames and full JIT compilation change little. The compiled
  Jolt code is 4.8 times slower than the JIT-compiled JVM for this code.

## 6. Why the encoder is this slow

`encoder-work.txt` counts what one pass of the production encoder does for one gated
frame. Counts are exact and independent of the host.

| Per frame (1,000 draws, 384,411 bytes) | Count | Per draw |
|---|---:|---:|
| `write!` layout dispatches | 220,892 | 221 |
| `emit!` | 73,233 | 73 |
| `require!` validity checks | 377,600 | 378 |
| `write-record!` | 27,211 | 27 |
| `put-int!` integer writes | 207,907 | 208 |
| of which single-byte | 158,683 | 159 |
| `bytes/set!`, a checked host byte write | 355,583 | 356 |
| `reserve!` | 217,112 | 217 |
| `put-hex!`, one per float | 6,005 | 6 |
| `put-text!`, and `text/utf8-encode` | 5,004 | 5 |
| `write-dict!` | 2,000 | 2 |
| `writer`, nested key writers | 4,201 | 4 |
| `ordinal`, enum lookups | 6,006 | 6 |
| `put-bytes!` | 9,204 | 9 |

A 2 ms budget over 1,000 draws is 2 µs per draw, which is about 9 ns per layout dispatch
and 6 ns per byte written. I judge that beyond any table interpreter with checked
per-byte host writes. What the counts show, in order of weight:

1. **Every field is a generic dispatch.** `write!` looks the layout up in a map,
   destructures it, and switches on its kind: 221 times per draw.
2. **Every byte is a checked host write.** A 4-byte integer is four `bytes/set!` calls,
   each with a type check, an index check and a byte-range check: 355,583 per frame.
3. **Every record re-audits its field set.** `write-record!` accumulates a persistent
   set of present keys and compares it with `(set (keys value))`: 27,211 times per frame.
4. **Floats go through hex text.** `put-hex!` turns the 16 hex digits of the bit
   pattern into 16 one-byte writes, each with two `subs` and two map lookups.
5. **Text is re-encoded per use.** Every keyword and entry name is UTF-8 encoded again
   on every draw: 5,004 encodes per frame.
6. **Dictionaries build throw-away writers.** Each dictionary allocates a writer per
   key to sort the keys by their encoded bytes.

**The bound was calibrated on a different program.** `bench/postgraphics/SPEC.md`
(Bench 3) says the packing-only ≤ 2 ms discipline "was calibrated to the flat writer
rehearsal". That rehearsal (`results/w2-packing-jolt.edn`, 2026-12-14) compiles one
Chez writer per record layout, with fixed offsets and compiled field guards, for the
older layout-2 binary format; it packed 1,000 draws with a pooled p95 of 1.225 ms. The
U1 production encoder is a validating, table-driven interpreter of the new version 1
format. The bound was retained for the production codec, but the program it was
calibrated on was not. The result is a gate the production encoder cannot meet by about
two orders of magnitude, and that is a property of the encoder's design, not of the
host, the workload or the harness.

## 7. Per-frame byte parity (deliverable 2)

The proof has three links.

**Every frame is the reference frame.** In each capture, every frame the encoder
produced, warm or timed, was compared with the reference frame outside the timer; a
difference aborts the capture. Each capture checked 2,920 frames (2,200 of them the
gated workload) and found 2,920 identical. Over the six captures that is 13,200 gated
frames, all equal to the one gated frame.

**Both encoders produce the same frame.** The JVM encoder and the Jolt encoder agree
byte for byte on every workload, 6 of 6 captures each:

- w2-1000: 384411 bytes, 6/6 captures identical
- w2-250: 96261 bytes, 6/6 captures identical
- w2-500: 192311 bytes, 6/6 captures identical
- w2-2000: 768611 bytes, 6/6 captures identical
- u1-mixed: 1129 bytes, 6/6 captures identical
- u1-blob: 77 bytes, 6/6 captures identical
- u1-empty: 16 bytes, 6/6 captures identical

The three golden frames are byte-identical to the frozen U1 fixtures, and their SHA-256
values equal the ones pinned in `dao.nao.wgpu.flat-codec-test`.

**Both decoders read the same records.** Each frame was decoded by the portable decoder
and by the independent Rust reader, and their transcript v1 (a canonical line form of
the decoded records; defined in `p3_u6.cljc` and `dwgb.rs`) had to be identical text.
They were, for all fifteen batches: the seven U6 frames, the seven U1 fixtures, and a
control. The four refusal fixtures are refused by both decoders with the same reason.

| Batch | Bytes | Transcript lines | SHA-256 of the transcript (portable = Rust) | Transcripts |
|---|---:|---:|---|---|
| bad-enum | 1129 | 1 | `9e64fec6cf03cfaf67a8b08d29627af813ec266b96f6eeedd345c474a38e3c15` | identical (both refuse: bad-enum) |
| bad-version | 1129 | 1 | `39dd24e1958aba354ad24904d61c2c099954cf85774d5a95bd2b1b61986ab267` | identical (both refuse: bad-version) |
| blob | 77 | 33 | `6549c69437a0088ed749114ebdfa731276b28d2780f79637ed72908c865c7783` | identical |
| blob-bounds | 77 | 1 | `0986d7670114baf26e10c2c61e3299a81793e148b8ccf5def6a5c612017f9723` | identical (both refuse: bounds) |
| control | 384411 | 120069 | `e219cbdaef80910161c8c8d4851be80042ed69da3612b5e52e6963bce7e019c1` | identical |
| empty | 16 | 2 | `d46636aae09fb08084c8cb139e91a159f3507f302c394be797fb5ce2ca7239da` | identical |
| mixed | 1129 | 384 | `95be82d72e7ce2ddb82d6140a4ef62f98f92b7854811849772ae6559d6759a81` | identical |
| truncated | 1128 | 1 | `f13cd903fca0dac2cef797bacbda36d562e7942d3df1edff16dfdb72095c2788` | identical (both refuse: truncated) |
| u1-blob | 77 | 33 | `6549c69437a0088ed749114ebdfa731276b28d2780f79637ed72908c865c7783` | identical |
| u1-empty | 16 | 2 | `d46636aae09fb08084c8cb139e91a159f3507f302c394be797fb5ce2ca7239da` | identical |
| u1-mixed | 1129 | 384 | `95be82d72e7ce2ddb82d6140a4ef62f98f92b7854811849772ae6559d6759a81` | identical |
| w2-1000 | 384411 | 120069 | `3066f7407fb2597f5c250f04a9592c96e714fec8c18a58f05299a17b21585226` | identical |
| w2-2000 | 768611 | 240069 | `0aaad6735c4794979b41def88bae922ffb7ddabc4f57c7a70c4978947dff4930` | identical |
| w2-250 | 96261 | 30069 | `de3803e3eecdb88a83a6d8a806c0956e042ecd0d21d66584306c4ee619d9c416` | identical |
| w2-500 | 192311 | 60069 | `1c85e1cd193f032257b1fe63f249bf330d3fd43c7c103a0e19451f2d972b12ca` | identical |

The gated frame is 120,069 transcript lines, 120 per draw.

**The comparison is not vacuous.** It caught a real divergence while the harness was
being written (a missing line break in the portable transcript), and the run includes a
sensitivity control: byte 25 of the gated frame, the low byte of the request pair, was
changed from 10 to 11. Both decoders' transcripts changed by exactly one line
(`item num 10` to `item num 11`) and remain identical to each other (`control.txt`).

What "identical records" means here. The two decoders expose the same wire data in
different shapes, so the transcript compares what they agree on: an integer-valued
binary64 field is one integer (the portable decoder returns a long, the Rust reader an
`f64`), a u64 pair is a two-element sequence, and a blob, a digest and a text are all
the text the portable decoder returns. It does not compare wire type tags at the same
position; those are fixed by the shared layout table and are pinned by the U1 goldens.

## 8. Independent-reader throughput (deliverable 3, informational)

The Rust reader decoding the gated frame (384,411 bytes, 1,000 draws), on the same host
after its own idle check (load 0.86).

| Build | Warm | Iterations | Decodes with the expected shape | ns per decode p50 | p95 | p99 | MB/s p50 | p95 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| release | 200 | 2000 | 2000 | 11,396,145 | 13,320,229 | 13,472,758 | 33.7 | 28.9 |
| debug | 20 | 200 | 200 | 11,296,606 | 12,728,035 | 12,931,240 | 34.0 | 30.2 |

The reader decodes the gated batch in 11.40 ms (p50), 33.7 MB/s, which is 11.4 µs per
draw. Release and debug are the same within noise, which suggests a cost dominated by
allocation rather than by computation the optimizer can improve; by inspection of
`lib.rs` that is a `String` per field name and a `BTreeMap` per record. I did not
profile the reader. For scale: on the same host the encoder takes 42 times as long as
the reader on Jolt and 8.8 times as long on the JVM.

## 9. Verification at the harness commit

On shiva at `3b721e12`, before the captures (`results/p3-u6/verify.log`):

| Check | Result |
|---|---|
| `rustfmt --check` on the reader crate, pre-existing files and the new `dwgb.rs` | rc 0, no file changed |
| `cargo clippy --all-targets -- -D warnings` | rc 0 |
| `cargo test` (reader crate) | 7 passed, 0 failed: 1 layout parity, 4 new `dwgb` tests, 2 goldens |
| `cljstyle check` on `p3_u6.cljc` and `p3_u6.jolt` (pinned 0.17.642) | rc 0 |
| JVM focused tests: `flat-codec-test`, `command-test`, `batch-abi-test` | 9 tests, 1,372 assertions, 0 failures, 0 errors |

On darkstar: `clj-kondo` on `p3_u6.cljc` reports 0 errors and 0 warnings; the existing
`dao.nao.wgpu.flat-codec-test` passes there too (3 tests, 1,341 assertions, JDK 17.0.18).

Two kondo notes that are not new: the `p3_u6.jolt` driver gets the same "Unresolved
namespace" warning as the existing `p2_w2.jolt` and `p0_w2_jolt.jolt`, because Jolt
drivers receive their namespace through `load-file`; and `p2_w2.cljc:98` has a
pre-existing `spit` error in the cljs pass, which I left alone.

## 10. Deviations from the brief, caveats and gaps

1. **Evidence host is shiva, not darkstar.** The brief allowed either; darkstar was at
   load 17.56 when the round began.
2. **Two lanes, Jolt leading.** The brief's verify bullet names the JVM lane for the
   cljc encoder; the plan's U6 row names Jolt. Both are measured. If the JVM lane is
   taken as the gate lane, the verdict is the same (NOT MET, 55.6x) and additionally
   falsification-only by the spread rule.
3. **The workload is built in the canonical vocabulary and admitted by the real
   boundary; it is not derived from the frozen P2 W2 plan.** `bench/postgraphics/p0-w2.cljc`
   does not load off Jolt (`compile-writer` is declared but unbound there), and a P3
   harness that depends on the layout-2 renderer path would not survive the U7
   retirement. The match to the P2 W2 canonical arm is by field shape, mix and payload
   sizes (192-byte uniforms at 256-aligned offsets, 48-byte vertices, one sampled
   texture and sampler, no index buffer). Ids, offsets and values are synthetic. The
   cost per draw is therefore representative of that shape, not a measurement of P2
   W2's exact command.
4. **Admission uses the mock device.** The native seam opens the boundary with extra
   options (`:synchronous-presentation?`, `:aligned-upload-staging?`, real budgets);
   the harness does not set them. They change admission, not encoding: what is timed
   is the batch `dispatch-bytes` hands over for the admitted plan.
5. **Outside the measured span, by the brief's definition:** the FFI copy-in of the
   frame, the Rust reader's decode on the submit path, and execution.
6. **JVM capture is not admissible as a baseline** (spread 7.40%).
7. **The host was not exclusive** (section 3), and its Clojure CLI and cargo are older
   than the repository pins.
8. **Informational workloads use 100 timed frames**, enough for a p95 at the 95th rank,
   not for tails beyond that.
9. **Not run:** CLJS and ClojureDart lanes, the Jolt codec unit tests, and any
   suite-scale lane. The brief did not require them and none affects the verdict.
10. **Findings live on the branch.** This file is committed in the worktree's
    `collab/dao-postgraphics/`; it was not written into the main checkout.

## 11. What this asks of the Architect

The gate is NOT MET, and plan §3 holds U7 (retirement) until U6 passes. That needs a
decision. I do not see a tuning path inside the current encoder's design that closes a
247x gap, so the realistic options are:

- **A. Keep the 2 ms bound and open an encoder unit before U7.** The harness needs no
  change to qualify the result; the Rust reader and the U1 goldens stay as the oracles.
  The counts in section 6 name the levers, in order of weight: compile one writer per
  layout of the static table instead of dispatching on every field; write little-endian
  words instead of checked single bytes; drop the field-set audit from the hot path,
  since the boundary has already validated the admitted command (this changes what the
  encoder accepts when it is called on its own, so it is a contract decision); keep the
  UTF-8 bytes of interned keywords and static names; write float bits with bit
  operations instead of hex text. Whether that reaches 2 ms on Jolt is unproven. The
  precedent is the P0 rehearsal writer at 1.2 ms for 1,000 draws, for a simpler format.
- **B. Re-scope the bound** to what the production codec's design can meet while still
  fitting the cadence, for example a per-draw budget. That is an owner decision, like
  the W2 recalibration was.

Beyond the gate, the measured cost has a cadence consequence worth weighing in either
case: at 481 µs per draw on Jolt, one 120 Hz frame has room for about 17 draws of
encoding (derived in section 5).

## 12. For a reviewer

- Reproduce everything with one command on a quiet host:
  `bash bench/postgraphics/p3_u6.sh` (add `--jvm-only` without a pinned Jolt). It
  enforces the idle rule, runs three captures per lane, the parity and control checks,
  the reader rate and the summary, and exits 0 only for MET.
- Integrity, in a minute: every transcript digest in `results/p3-u6/parity.txt` appears
  twice with the same value; `results/p3-u6/frames/SHA256SUMS` matches
  `shasum -a 256 -c`; `results/p3-u6/load.txt` shows the pre-idle lines and the process
  snapshots; `summary.edn` carries the gate arithmetic and every row without samples.
- Questions I could not settle myself: whether shiva with its light desktop session is
  an acceptable quiet host for this gate; which lane is the gate lane; and whether the
  structural match to the P2 W2 canonical arm is sufficient, or a Jolt-only capture
  derived from the frozen P2 plan should be added (it can be, reusing the translation in
  `p2_w2.cljc`).

## 13. Artifacts and commands

**Harness commit `3b721e12`** (5 files, nothing under `src/` touched):

- `bench/postgraphics/p3_u6.cljc`: workloads, admission, the seam capture, timing, the
  portable transcript, the summary. Runs on the JVM and on Jolt.
- `bench/postgraphics/p3_u6.jolt`: the Jolt driver.
- `bench/postgraphics/p3_u6.sh`: the whole qualification in one command.
- `native/jolt-wgpu-codec/src/bin/dwgb.rs`: `transcript` and `bench` over the
  production `decode`; no decoder logic.
- `bench/postgraphics/SPEC.md`: Bench 4 section.

**Evidence** in `bench/postgraphics/results/p3-u6/` (`README.md` there describes each
file): `summary.edn`, `jvm/run-{1,2,3}.edn`, `jolt/run-{1,2,3}.edn`, `frames/` with
`SHA256SUMS`, `parity.txt`, `control.txt`, `reader.txt`, `encoder-work.txt`, `load.txt`,
`tools.txt`, `run.log`, `verify.log`.

**Commands that produced the evidence**, all on shiva in the scratch clone
`~/ci/datomworld-p3-u6-w2` at `3b721e12` (logs in `~/ci/logs/p3-u6-w2/`):

| Step | Command |
|---|---|
| Jolt toolchain | `MISE_NO_CONFIG=1 bb bootstrap:jolt`; `MISE_NO_CONFIG=1 bb gen:antlr --target cpp`; `MISE_NO_CONFIG=1 bb build:jolt-native` |
| Focused verification, in `native/jolt-wgpu-codec` | `rustfmt --edition 2021 --check src/lib.rs src/schema_parity.rs tests/goldens.rs src/bin/dwgb.rs`; `cargo clippy --all-targets -- -D warnings`; `cargo test` |
| Focused verification, repository root | `~/.local/share/mise/installs/cljstyle/0.17.642/cljstyle check bench/postgraphics/p3_u6.cljc bench/postgraphics/p3_u6.jolt`; `clojure -M:test -n dao.nao.wgpu.flat-codec-test -n dao.nao.wgpu.command-test -n dao.nao.wgpu.batch-abi-test` |
| Qualification | `U6_OUT=build/p3-u6 U6_PUBLISH=0 bash bench/postgraphics/p3_u6.sh` (exit 2: lead lane not met) |

One attempt does not appear in the evidence: I first launched the qualification
attached to my own session, saw that it could outlive that session's time limit, and
stopped it about two minutes into its first JVM capture. The evidence comes from the
relaunch, which started from a clean output directory and waited its own idle minute.

On darkstar, in the worktree: `clj -M:kondo --lint bench/postgraphics/p3_u6.cljc`;
`clojure -M:test -n dao.nao.wgpu.flat-codec-test`; and the call-count probe that wrote
`encoder-work.txt`.

## Addendum — 2026-12-20: gate re-scope per architect ruling 1797722400000

Appended by the amendment round (qwen CLI) on `feat/p3-u6-w2-native`, 2026-12-20
~03:24 GMT / 10:24 +07. Prior content is untouched; this section corrects and extends
it. Authority: `1797722400000-architect-u6-gate-rescope.qwen4-max.findings.md` (in the
main checkout's `collab/dao-postgraphics/`; the ruling postdates this worktree's cut).
Ruling 1 re-scopes the U6 perf conjunct to Jolt steady p95 ≤ 1.10× the frozen quiet-host
anchor (median 493.89 ms @ `ba591175e` / Jolt `45fe5194b` / Chez 10.4.1 / shiva, three
captures spread 1.65%, threshold ≈ 543.28 ms), correctness conjuncts absolute and
unchanged; 2 ms survives as a non-gated tracked goal of the Jolt performance track.
Ruling 3 declares the gate MET-at-anchor on the §1/§4 evidence (declared-cost
establishment, teeth prospective) and lists four merge conditions. Caveats riding the
anchor, per the ruling: synthetic shape-match (admissible for a self-anchor, not a
frozen-P2-trace measurement) and JVM lane falsification-only (no JVM baseline).

### A. The four edits applied

1. **Design docs.** `docs/design/dao.nao.wgpu.md` §9.6 item 6: the retirement sentence
   naming "a native encoder fed prepared admitted command objects" is replaced — the
   2 ms absolute is retired to a tracked, non-gated cross-runtime goal; the U6 gate
   bounds the encode-only span of the shared portable `dao.nao.wgpu.flat-codec/encode`
   (production encoder on every runtime; no native Rust encoder exists; the one
   sanctioned second implementation is the decode-only Rust verification peer) at
   ≤ 1.10× the frozen anchor with provenance and the invalidation rule; correctness
   conjuncts absolute; no folding into the W2 full-path bound; both seams green before
   baseline deletion; ruling cited. `docs/design/dao.postgraphics.v11.md:526` (W2 encode
   row): the "2 ms absolute is re-owned by the P3 native codec gate" sentence is replaced
   with the same re-scope as a one-liner. **Deviation disclosed:** the ruling's closing
   paragraph promises apply-ready verbatim amendment text, but the 17-line ruling
   artifact contains none (checked the artifact, the main checkout's design docs, the
   gate tracker and the reviewer findings). The replacement sentences were composed
   strictly from Ruling 1/2's operative clauses; the orchestrator may re-word them.
2. **Harness bound.** `bench/postgraphics/p3_u6.cljc`: `limit-ms` is now
   `(* anchor-ms anchor-ratio)` = 493.89 × 1.10 = 543.279 ms; new `anchor-ms`,
   `anchor-ratio`, `tracked-goal-ms 2.0` and `anchor-provenance`
   (`{:commit "ba591175e" :jolt "45fe5194b" :chez "10.4.1" :host "shiva"
   :ruling 1797722400000}`) are frozen into every run record (`bench!`) and into
   `summary.edn` (`summary!`); the ns/gate docstrings and `print-report` re-point from
   the 2 ms absolute to the 1.10× anchor bound with the 2 ms goal printed non-gated.
   Verdict structure (`:met`/`:inconclusive`/`:not-met`/`:incomplete`), the quiet-host
   5% spread rule, the lead lane (jolt) and the exit codes are unchanged.
   `bench/postgraphics/p3_u6.sh`: header comment re-pointed. `bench/postgraphics/SPEC.md`
   Bench 4: header and MET line now read Jolt steady p95 ≤ 1.10× the frozen anchor
   (493.89 ms, provenance, threshold ≈ 543.28 ms, invalidation rule), 2 ms reported as
   `:tracked-goal-ms 2.0` non-gated, JVM lane falsification-only. The committed
   `results/p3-u6/run-*.edn` and `summary.edn` still carry `:limit-ms 2.0` and the
   `:not-met` verdicts: they are the honest historical record against the retired bound
   and were NOT rewritten; a fresh qualification run regenerates them under the new
   bound. Under the re-scoped bound the ruling declares this evidence MET-at-anchor.
3. **Reader build/exec fix (reviewer P2, §8).** Chose the real-debug-binary path:
   `p3_u6.sh` `reader()` now executes `target/debug/dwgb` (`reader_debug`, built by the
   existing `cargo build --bin dwgb`) for the debug row; the release row is unchanged.
   Consequently §8's "Release and debug are the same within noise" conclusion is
   WITHDRAWN as unsupported — both committed `reader.txt` rows are release measurements
   (the debug row was a second release run). No replacement reader-perf claim is made;
   a fresh run produces a genuine debug row. The §8 table itself is left as the
   historical record, with this correction governing its interpretation.
4. **Counts (reviewer P3, §6).** Restored below; prior content not rewritten.

### B. Counts correction — `store-int!` restored to the encoder-work discussion

§6's call-count table omitted `store-int!`; `results/p3-u6/encoder-work.txt` lists it at
line 9 of the tallies. The restored row, in tally order between `reserve!` and
`put-int!`:

| Per frame (1,000 draws, 384,411 bytes) | Count | Per draw |
|---|---:|---:|
| `store-int!` little-endian integer stores | 207,909 | 208 |

`store-int!` is the raw width-byte store loop (`src/cljc/dao/nao/wgpu/flat_codec.cljc:103`);
`put-int!` is `reserve!` + `store-int!` (:111–114). The 2-call difference from `put-int!`
(207,907) is the two direct header stores per gated frame: the per-command length
backpatch (:492, one command) and the frame total-length word at offset 8 (:493).
Cross-check: `bytes/set!` 355,583 − `:put-int-bytes` 355,575 = 8 = those two 4-byte
stores. §6's weight ordering and conclusions are unchanged.

### C. Verification status — honest handback

This session had **no shell** (`run_shell_command` and `monitor` both disabled), so none
of the commanded runs could execute here. NOT RUN, with the exact handback commands
below: the script syntax check (no `.py` was touched; `bash -n` is the applicable check
for `p3_u6.sh`), `cargo build` of the reader binaries (real-debug-binary path), the JVM
focused lane, and the commit/push. Static checks performed instead: re-read of every
edited region; the cljc edits are confined to def constants, docstrings, map literals
and one `println` (4 format specifiers, 4 args) — no structural change to the gate
arithmetic; `dao.nao.wgpu.flat-codec-test` does not depend on the bench namespace (the
dependency runs bench → goldens), so the focused lane checks the encoder against master,
and a direct bench-load check is handed back as well.

```bash
# from the repo root on feat/p3-u6-w2-native
bash -n bench/postgraphics/p3_u6.sh
(cd native/jolt-wgpu-codec && cargo build --bin dwgb && cargo build --release --bin dwgb)
clojure -M:test -n dao.nao.wgpu.flat-codec-test
clojure -Sdeps '{:aliases {:bench {:extra-paths ["." "test"]}}}' -M:bench \
  -e "(require 'bench.postgraphics.p3-u6)"
git add docs/design/dao.nao.wgpu.md docs/design/dao.postgraphics.v11.md \
  bench/postgraphics/p3_u6.cljc bench/postgraphics/p3_u6.sh bench/postgraphics/SPEC.md \
  collab/dao-postgraphics/1797717700000-engineer-p3-u6-w2-native.glm-5.4.findings.md
git commit -m "fix(p3): u6 gate rescope per architect ruling 1797722400000"
git push origin feat/p3-u6-w2-native
```

### D. Residual items for the orchestrator (outside the dispatched four edits)

- **PLAN:47 disposition note.** The ruling's closing paragraph directs a disposition
  note citing 1797722400000 on the U6 acceptance cell of
  `1797694210000-architect-p3-planning.qwen4-max.findings.md:47`, which still reads
  "2 ms absolute re-owned … native encoder fed prepared admitted command objects /
  steady p95 ≤2 ms". Not edited here: it is an architect artifact and the dispatch
  scoped four edits; left to the orchestrator.
- **SPEC.md Bench 3 residual.** The Bench 3 paragraph still says the packing-only
  discipline "is retained as the P3 native-codec gate (native encoder fed prepared
  admitted command objects / prebuilt records)" — a third instance of the retired
  native-encoder wording, not named by merge condition (1); flagged for the same
  amendment pass.
- **Merge condition (4)** (review findings persisted to collab) is already satisfied in
  the main checkout: `1797721500000-reviewer-u6-w2.deepseek-v4-pro.findings.md`.
