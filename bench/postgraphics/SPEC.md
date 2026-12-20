# P0 baselines — benchmark driver spec (dispatch 1797249683562)

Worktree: `/Users/sto/workspace/datomworld-pg-v11-p0-bench`, git SHA `b663c49f`.
Authority: `docs/design/dao.postgraphics.v11.md` §2.1, §8, §9; brief
`collab/dao-postgraphics/1797249683562-graphics-engineer-p0-baselines.prompt.md`.

Hard rules:
- New files ONLY under `bench/postgraphics/` (plus gitignored `build/`, `target/`
  artifacts produced by existing build tasks). Never modify `src/`, `deps.edn`,
  `bb.edn`, root `shadow-cljs.edn`, `jolt-toolchain.edn`, or any production file.
- No `git commit`, no push, no full `bb test`.
- Every reported number comes from an actual run; raw samples and logs are kept
  under `bench/postgraphics/results/`. Unmeasurable metrics are recorded as gaps,
  never estimated.
- Hashing exclusively via `dao.jing/canonical-bytes` + `dao.jing/content-hash`
  (BLAKE3-256 default, hash registry). No new wire opcodes/kinds.

## Runtimes and toolchain

- CLJS: Node, shadow-cljs `:node-script` release build. Because root
  `shadow-cljs.edn` uses `:deps` (source paths fixed by `deps.edn`), the bench
  carries its OWN `bench/postgraphics/deps.edn` + `bench/postgraphics/shadow-cljs.edn`
  with `:paths ["." "../../src/cljc" "../../src/cljs"]` and the same pins as root
  (`thheller/shadow-cljs "3.3.5"`, `com.cognitect/transit-cljs "0.8.280"`).
  Run from `bench/postgraphics/`: `clj -M:cljs -m shadow.cljs.devtools.cli release <build>`.
  npm deps (`@noble/hashes` etc.): root `node_modules/` (created by `bb deps:npm`
  at repo root if absent); point shadow at it (`:node-modules-dir` or a symlink
  inside `bench/postgraphics/`). Node runs with `--expose-gc` for forced-GC live
  bytes; GC stats via `perf_hooks` PerformanceObserver('gc') + `v8.getHeapStatistics`.
- Jolt: pinned fork via `bb bootstrap:jolt` (build/tools/jolt), run
  `bb jolt <script.jolt>` (= `jolt -Srepro -M:jolt`, classpath src/jolt, src/cljc,
  src/clj). BLAKE3 on Jolt needs `bb build:jolt-native` (jolt-crypto wrapper) and
  the qualified Homebrew openssl@3 3.6.3; if the provenance gate refuses, STOP
  and report the exact refusal — do NOT requalify or edit jolt-toolchain.edn.
  Jolt drivers are `.jolt` files that `load-file` the portable `.cljc` bench
  namespaces (relative paths from repo root) and call their entry fn.
  Reader conditionals: `:jolt` feature is supported; verify empirically.
- Monotonic sub-ms clock seams (in `p0_common.cljc`):
  - `:cljs` `js/performance.now()`
  - `:clj` `System/nanoTime`
  - `:jolt` precompiled Chez form via `jolt.scheme/eval-string`:
    `(lambda () (let ([t (current-time 'time-monotonic)]) (+ (* (time-second t) 1000.0) (/ (time-nanosecond t) 1e6))))`
- Cadence: pace frame STARTS 8.3333 ms apart (120 Hz). Sleep seam: CLJS
  `Atomics.wait` on a `SharedArrayBuffer`. Jolt calls Chez `sleep` with a
  duration time object. Measure WORK time only (clock around the
  frame body); record start-time jitter and deadline misses separately.
  `P0_PACING=spin` sleeps before spinning for the last 4 ms.
  `P0_PACING=sleep` waits the full interval without a busy-spin.
  10,000 measured frames take about 83 s at the target cadence. Each admission
  run starts with 200 untimed warm frames.
- Allocation/GC seams:
  - CLJS: heapUsed deltas, GC count/pause via perf_hooks, and V8 used heap
    bytes and Node ArrayBuffer bytes at forced-GC checkpoints.
  - Jolt: Chez `(sstats)` difference via eval-string (bytes allocated,
    collections, GC time); `(collect)` for forced GC.
  - Cache misses: NOT measurable in Node/Chez without PMU access on macOS —
    record as an explicit gap in results (`:cache-misses :unmeasurable`).
- Percentiles: nearest-rank on sorted samples (p50/p95/p99), plus min/max/mean.
- Results: admission drivers write `results/<bench>-<runtime>-<pacing>.edn`
  with pacing and measurement start time. Set `P0_COMMAND` to the launch command
  for the result metadata. The EDN contains sample vectors, phase totals, GC
  and allocation stats, verification outcomes, toolchain versions, and the
  exact command line. Raw stdout logs live alongside the EDN (`*.log`). Capture
  environment metadata with
  `sh bench/postgraphics/capture-env.sh` from the repo root. This helper emits
  only an allowlisted set of machine and toolchain fields.

## Bench 1 — sparse UI admission (§9, P2 falsifier: warm p95 ≥ 1.5 ms)

Tree: exactly 10,000 nodes, 10-ary BFS fill (node i children 10i+1..10i+10 while
< 10000): 1,000 internal nodes (ids 0..999), 9,000 leaves at depth 3/4.
Node value (immutable): `{:id i :op/kind :ui/group|:ui/leaf :transform {:tx :ty :s}
(leaf) :children [ids] (internal)}`.

Merkle interning: node digest = `(jing/content-hash {:local local-facts :children
[ordered child digest hex strings]})`. Digest cache `{id hex}`; parent map
precomputed. Warm = full bottom-up build + 200 frames.

Per measured frame f (10,000):
1. Pick 3 distinct leaves round-robin: `leaf-ids[(3f+k) mod 9000]`, k=0..2.
2. Assemble new leaf nodes with drifted transforms (finite, bounded: base +
   0.01·f), batched in a transient, `persistent!`.
3. Validate: `dao.postgraphics.validation/finite-number?` + range on every
   changed field; structural children unchanged.
4. Incremental root hashing: recompute digests ONLY for the 3 leaves and their
   ancestor paths to root. Instrument the hash call counter; assert per-frame
   digest calls ≤ 3·(depth+1) = 15 (falsifier: unchanged-subtree rehash).
5. Publish new immutable root state.

Outside timing, every 500 frames: full canonical root recomputation from nodes
(no cache) must equal the incremental root digest (falsifier: disagreement).
Report: warm p50/p95/p99 frame ms, per-phase totals, digest-call counts,
allocations/GC, post-GC live bytes, cadence jitter, full-recompute checks,
comparison vs the 1.5 ms p95 falsifier.

## Bench 2 — heterogeneous game admission (§9, P2 falsifier: warm p95 ≥ 2.0 ms)

Scene: 10,000 nodes, FIXED topology — 2,000 dynamic entity transform nodes
(ids 0..1999), 100 skinned rigs × 32 joint pose nodes (ids 2000..5199), 4,800
static nodes (ids 5200..9999). Root references groups; motion never rebuilds
topology. Construct it once before warmup and assert that each publication
carries the original topology object.

Per measured frame (10,000, 120 Hz, 200 warm), owner-local scratch discipline:
1. ASSEMBLY: reusable owner-local f32 scratch — transforms 2000×16 f32 (mat4),
   poses 100×32×16 f32. CLJS `Float32Array`; Jolt Chez bytevector with
   `bytevector-ieee-single-set!` (LE) via precompiled scheme writers. Write
   deterministic motion (translation + rotation from frame index). Structural
   revisions accumulated in a transient, finalized `persistent!`.
2. VALIDATION: finite + range checks on computed values (all 2,000 transforms;
   joint-limit checks on poses) via validation helpers.
3. SEAL: copy scratch into fresh immutable storage (Uint8Array copy / bytevector
   copy); revoke writable aliases (drop scratch refs); scratch reuse only after
   publication. Assert published storage is NOT the scratch object (identity).
4. LOCAL PUBLICATION: `{:frame f :gen g :transforms sealed :poses sealed
   :topology topology :rev [g f]}` — generation-scoped revision reference; NO synchronous hashing
   of the float arrays on the frame path.

Time each phase + total. Outside timing:
- Every 100 frames retain a sampled snapshot (deep copy of sealed bytes). After
  later scratch reuse, verify retained snapshots byte-identical (falsifier:
  changed retained data / escaping writable alias).
- Every 500 frames, store the digest of the published bytes in the pin. After
  the next motion frame reuses scratch, independently canonicalize and hash the
  pin’s copied bytes and check the stored digest. Publish one untimed motion
  frame to audit the final pin.
- Forced GC at frames 1000/5000/10000: post-GC live bytes; report trend
  (falsifier: unbounded post-GC growth).
Report: warm p50/p95/p99 total + per-phase ms, allocations, post-GC live bytes,
verification outcomes, comparison vs the 2.0 ms p95 falsifier.

## Bench 3 — flat W2 packing rehearsal (§9 W2 encode gate, Jolt only)

Admitted plan: one pass, 1,000 draws, FIXED warmed descriptor mix + payload
(e.g. 400 textured quads, 400 solid meshes, 200 lit meshes; fixed vertex/index
payload sizes). Build a valid renderer state + lowered frame following the
fixture patterns in `test/dao/postgraphics/wgpu_renderer_test.cljc` (read it).
Same machine, same build mode for both arms.

Capture the exact record vector and a reference byte array from the production
`encode-frame` path before timing. Both arms pack that same record vector,
configuration, request ID and layout.

- Baseline calls production `binary/encode-commands`.
- Flat packing writes into a contiguous byte array, with size from the command
  layouts computed before timing. Request ID, layout, opcodes, field domains,
  float conversion and final width are checked. The flat writer implements the
  fixture’s IEEE float conversion directly.

Warm 200 frames per arm and time three alternating 2,000-frame runs per arm.
Compare each output using Chez `bytevector=?` outside the timer. Record parity
per arm, per-run and pooled p50/p95/p99, GC and flat-to-baseline p95 ratios.
Apply the §9 declared-cost bounds to the canonical full-path p95 (≤ 500 ms and ≤ 2.50×
matched layout-2 baseline, both arms from the same warmed admitted plan through final
bytes). The original packing-only ≤ 2 ms / ≤ 1.10× discipline was calibrated to the flat
writer rehearsal; it is retained as the P3 native-codec gate (native encoder fed prepared
admitted command objects / prebuilt records). Keep the packing-seam canonical/layout-2
ratio and the historical full encode-frame results as separate non-gated measurements of
pure codec cost and of record construction + arena work. Both timings are mock-only.

## Bench 4 — native flat codec qualification (§9.6, the P3 U6 gate: Jolt steady p95 ≤ 1.10× the frozen quiet-host anchor)

`bench/postgraphics/p3_u6.sh` runs the whole qualification on one host: three independent
captures per lane (`p3_u6.cljc` on the JVM, `p3_u6.jolt` on the pinned Jolt), the frame
and transcript checks, the Rust reader's rate and the summary. The measured span is the
production encoder, `dao.nao.wgpu.flat-codec/encode`, from the batch the native seam hands
it to the owned batch bytes; admission, the seam's lowering and every check are outside
the timer. The gated workload is one admitted presenting pass with 1,000 draws in the W2
mix (400 textured quads, 400 solid triangles, 200 lit triangles), admitted by
`dao.nao.wgpu.boundary` and captured as the argument of `batch-abi/dispatch-bytes`. The
same mix at 250, 500 and 2,000 draws and the U1 golden command sets are informational.

- Discipline: the gated workload takes 200 warm and 2,000 timed frames per capture, the
  informational workloads 20 and 100; back to back, monotonic clock, nearest-rank
  percentiles. Every frame, warm or timed, must equal the reference frame byte for byte.
- Quiet host: before each capture, 60 s with nothing of the script running and a 1-minute
  load average at or below 1.0; load and the busiest processes are logged at the start
  and end. Three captures are admissible only when max/min of their p95 is within 5%
  (the quiet-host capture rule, architect ruling 1797365100000 Q3/Q4). The capture's
  reference is its median p95. MET needs an admissible Jolt capture with a median p95 at
  or below 1.10× the frozen anchor; a wider spread never establishes MET and is reported
  as falsification-only. The bound is
  1.10× the frozen quiet-host U6 anchor: median p95 493.89 ms at `ba591175e` / Jolt
  `45fe5194b` / Chez 10.4.1 / shiva (threshold ≈ 543.28 ms), invalidated by any
  encoder/layout/workload/host/build change (architect ruling 1797722400000). The retired
  2 ms absolute is reported as a non-gated tracked cross-runtime performance goal
  (`:tracked-goal-ms 2.0`, Jolt performance track). The Jolt lead lane carries the gate;
  the JVM lane is falsification-only (no JVM baseline established).
- Parity: one frame per workload across every capture; each frame decoded by the portable
  decoder and by the independent Rust reader (`cargo run --bin dwgb -- transcript`), whose
  transcripts v1 must be identical text, as must those of the seven U1 fixtures. A control
  with one changed byte of the gated frame must change exactly one transcript line on
  each side.
- Artifacts under `U6_OUT` (default `build/p3-u6`): `LANE/run-N/run-N.edn` with the raw
  samples, GC and allocation per workload, the decoded frames, the transcripts, the Rust
  reader's distribution, `load.txt`, `tools.txt` and `summary.edn`. Published evidence
  lives under `results/p3-u6/`.
- Exit status: 0 when the lead lane (`U6_LANE`, default `jolt`) is MET, 2 when it is not,
  1 for a harness failure, 3 when the host never became idle.


## Lint + verification

`clj -M:kondo --lint bench/postgraphics/p0_common.cljc bench/postgraphics/p0_sparse.cljc bench/postgraphics/p0_game.cljc bench/postgraphics/p0_w2.cljc` (from repo root) must pass on all new
`.clj/.cljc/.cljs` (`.jolt` drivers: lint the `.cljc` logic they load; note any
kondo config exclusions needed — do not edit `.clj-kondo/` config; if kondo
chokes on `.jolt` extension, lint only the cljc/cljs files explicitly).
Every command quoted in the final report must have actually run cleanly in this
worktree; keep the logs.
