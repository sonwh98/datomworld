# P3 U6: native flat codec qualification

Evidence of the U6 round, which owns W2's 2 ms absolute bound (findings:
`collab/dao-postgraphics/1797717700000-engineer-p3-u6-w2-native.glm-5.4.findings.md`).
Produced by `bash bench/postgraphics/p3_u6.sh` at harness commit `3b721e12`,
2026-12-20 01:15 to 02:43 UTC, on shiva: AMD Ryzen Threadripper 2920X
(12 cores, 24 threads), Linux 7.0.0-44-generic, OpenJDK 21.0.13.1, Clojure CLI
1.11.3.1463, Jolt `45fe5194b` on Chez 10.4.1, cargo 1.95.0 (`tools.txt`).

- `summary.edn`: the gate arithmetic, frame and transcript agreement, and every
  workload row of every capture, without the raw samples.
- `jvm/run-N.edn`, `jolt/run-N.edn`: one capture each, with the raw sample of
  every timed frame, GC and allocation, and the runtime.
- `load.txt`: the pre-idle check and the start and end load of every capture,
  with the busiest processes. In this copy the account name of the other desktop
  session is replaced by `user`; the unedited log is in the run directory on shiva.
  `run.log`: the complete output of the run.
- `frames/`: the one frame that every capture of a workload produced.
  `frames/SHA256SUMS` holds their digests in the form `shasum -a 256 -c` reads. Its
  three `u1-*` lines equal the `mixed`, `blob` and `empty` lines of
  `test/fixtures/postgraphics/v11/p3-u1/SHA256SUMS`, so those frames are byte-identical
  to the frozen fixtures.
- `parity.txt`: per batch, the SHA-256 of the portable and the Rust transcript
  v1. `control.txt`: the one-byte sensitivity control.
- `reader.txt`: the Rust reader's decode rate on the gated frame, release and
  debug builds.
- `encoder-work.txt`: what the encoder does for one gated frame: call counts,
  exact and independent of the host.
- `verify.log`: focused verification at the harness commit.

Verdict: NOT MET on both lanes. Jolt, the lane of the U6 row: median p95
493.89 ms over three admissible captures (max/min 1.0165). JVM: median p95
111.19 ms (max/min 1.0741, above the 5% rule, so falsification only). Frames
agree across every capture and lane, and the portable decoder and the Rust
reader agree on every transcript.
