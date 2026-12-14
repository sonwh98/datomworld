Completed-GMT: 2026-12-14 12:45:17 GMT
Completed-Local: 2026-12-14 19:45:17 +0700 (+07)

## Adversarial Review: `yin.vm` Transient Hot-Loop Benchmark No-Go (Round 2)

### 1. Verdict correctness (§5 criteria)
Cross-checking all 630 baseline and 840 candidate raw CSV samples under `target/bench/{before,semantic-map,semantic-dense,register,stack}/{jvm,node,dart}.log` confirms every reported median and speedup ratio in `collab/yin-vm/1797247858000-engineer-yin-vm-transient-hot-loop-benchmark-r2.gpt-6.2-sol.findings.md`.

Applying §5 (`collab/yin-vm/1797235852000-engineer-yin-vm-transient-hot-loop-benchmark.prompt.md:77-79`) literally:
- **Semantic A (transient map):** **Clean No-Go.** Benchmark-neutral on JVM W1 (`1.047× < 1.05×`), Node W2 (`1.046×`), and regresses on Dart W2 (`0.983×`), W3 (`0.940×`), and W4-W2-50 (`0.975×`).
- **Semantic B (dense transient vector):** **Clean No-Go under §5, low-priority judgment call.** Strong on Dart (`1.417×–1.644×`, W5 `1.200×`) and decent on Node W1 (`1.219×`), but regresses on Node W5 (`0.945×`), Node W4-W2-50 (`0.983×`), and JVM W5 (`0.986×`), is benchmark-neutral on Node W2 (`1.033×`) and JVM W4-W2-50 (`1.005×`), and lacks Jolt data.
- **De Bruijn register:** **Borderline — warrants Architect adjudication rather than outright rejection.** Core workloads gain `2.170×–2.995×` across JVM, Node, and Dart (with `-813.6 MB/run` on JVM W1); JVM W5 (`1.073×`) and Dart W5 (`1.078×`) also improve. The sole regression is Node W5 at `0.983×` (`6.393 ms → 6.505 ms`, a `1.7%` / `0.112 ms` difference on 7 serial laptop samples where baseline max is `6.654 ms` and candidate min is `6.403 ms`), plus missing Jolt measurements. Under §5's strict letter ("regresses on … W5" + four-runtime requirement), the engineer was right to revert rather than merge unilaterally, but the 2.2–3.0× speedup vs. a noise-level 1.7% Node W5 dip is an Architect call once Jolt is unblocked.
- **De Bruijn stack:** **Clean No-Go as implemented.** Despite `2.540×–4.292×` gains on W1–W4 across all three runtimes, W5 regresses on all three runtimes, severely on JVM (`0.753×`) and Dart (`0.582×`).

### 2. Candidate correctness (§3 invariants)
All four archived `candidate.patch` files were audited against §3:
- **Zero escaping transients & `E`/`frames` immutability:** Verified across all four patches. Lexical environments (`E` in `semantic-map`/`semantic-dense`, `frames` in `register`/`stack`) are never made transient. Every observation/escape boundary (`fuel == 0`, `:halt`, empty-`K` `:return`, `:host-fn` effect, `:continuation`, `:stream-*`, `:ffi-call`, `:current-continuation`, `:park`, `:resume`, and `step1` fallback) materializes via `persistent!` / `freeze-window!` / `hot-snapshot` before escaping, and re-wraps on resume.
- **No correctness taint on verdicts:** None of the four candidates has a correctness bug that invalidates its measurements.
- **Performance-biasing implementation details (non-correctness):**
  - In `target/bench/semantic-dense/candidate.patch:177`, `:continuation` calls `_ (freeze-window! W)` and discards the newly constructed persistent map instead of calling `(persistent! W)` or dropping `W`, slightly penalizing Semantic B on W5.
  - In `target/bench/stack/candidate.patch:29,88,101,131`, every `step1` fallback (`:define`, `:current-continuation`, `:stream-*` in W5) materializes `s` and then copies the entire stack via `(transient (into [] (:stack next-state)))` (needed because `subvec` is not `IEditableCollection` on JVM), and `:call` (`line 66`) allocates `(range (inc f-pos) total)` + `mapv`. This explains the severe W5 regression on `stack` (`0.753×` JVM, `0.582×` Dart) without invalidating the measurement of the patch as written.

### 3. Methodology
- **Sampling:** 8 warmup + 7 timed samples per row in a single warmed process per variant×runtime, before/after in separate processes, serial on one laptop. Adequate to detect the large (`2×–4×`) and clear (`0.58×–0.75×`) effects, though 7 samples in separate processes cannot cleanly distinguish `1%–2%` differences (such as `register` Node W5 `0.983×`).
- **De Bruijn W4 disclosure:** Baseline W4 uses protocol `IVM/step` slicing while candidates use a new batched `run-fuel` entry point. This is accurately disclosed in the report (`findings.md:24,58,76`). Because `register` and `stack` were both rejected on W5, this asymmetry does not bias the No-Go verdicts.
- **W5 design:** `test/yin/vm/bench_runner.cljc:60-75,119-130,186` runs 12 iterations per sample, each doing 1 continuation capture, 2 multi-shot invocations, and 3 stream parks (`[20 3 30]`). This is a fair and well-targeted probe of boundary materialization cost.
- **Jolt gap:** `target/bench/before/jolt.log:1-3` confirms Jolt failed at namespace load due to missing `build/native/darwin-arm64/jolt-crypto/lib/libjolt_crypto.dylib`; the standalone transient probe (`target/bench/before/jolt-transients.log`) passed. This is an environment blocker, not a harness defect, and prevents any Go decision until resolved.

### 4. Harness retention quality
- `test/yin/vm/bench_runner.cljc` and `test/bench/yin_vm_transient.dart` contain zero `deftest` forms, do not pollute production namespaces, and are kondo-clean.
- **One portability defect found (P2 below):** `clock` (`test/yin/vm/bench_runner.cljc:144-149`) has `:cljd`, `:cljs`, and `:default (fn [] (System/nanoTime))` — missing a `:jolt` reader-conditional branch, unlike `byte-counter` (`lines 151-159`) which explicitly handles `:jolt`.
- No transient portability traps in the harness itself (`transient-probe` and `report-transient-selection` safely test `get`/`nth`/`count`/`pop!`/`persistent!` and wrap `select-keys` in a cross-platform `try/catch`).

### 5. Report integrity
- All reported medians, speedups, sample counts (`210` baseline / `70` per candidate per runtime), patch SHA-256s, and Jolt/Dart blocker descriptions match the raw files in `target/bench/` and the clean `git diff HEAD -- src/`. No unsupported or contradicted claims were found.

---

### Actionable Findings

- **P2** | `test/yin/vm/bench_runner.cljc:144-149` | `clock` falls through to `:default (fn [] (System/nanoTime))` on Jolt (whereas `byte-counter` at lines 151–159 explicitly defines a `:jolt` branch), which will fail when Jolt VM benchmarking is unblocked. | Add a `:jolt` reader-conditional branch to `clock` using Jolt's monotonic host clock (or `jolt.time`/Scheme clock) before running Jolt benchmarks.
- **P3** | `target/bench/semantic-dense/candidate.patch:177` | `:continuation` invokes `(freeze-window! W)` and discards the allocated persistent map. | If Semantic B is revisited, replace `_ (freeze-window! W)` with `(persistent! W)` (or drop `W` directly).
- **P3** | `target/bench/register/candidate.patch:154-160` & `target/bench/stack/candidate.patch:128-134` | Delegating `:define`, `:current-continuation`, and `:stream-*` to `step1` forces full `persistent!` + re-`transient` (and full `into []` stack copy in `stack`) on every effect/capture step in W5. | If `register` or `stack` is revisited, handle `:define` inline in the hot loop and avoid full `into []` stack copies on resume/effect boundaries.

---

### Closing Verdict

- **No-Go outcome:** **Review-acceptable** under §5's strict criteria (and because Jolt could not be benchmarked). Production sources are cleanly reverted and all measurements are reproducible and verified against raw CSVs.
- **Retained harness:** **Review-acceptable** to keep on the branch (safe, no `deftest` pollution, kondo-clean), with one minor follow-up (`P2`: add `:jolt` branch to `clock` in `test/yin/vm/bench_runner.cljc:144-149` before Jolt runs).
- **Architect adjudication:** **`debruijn.register` deserves Architect adjudication** rather than outright rejection once Jolt is unblocked — it delivers `2.17×–3.00×` speedups across W1–W4 on all three runtimes (`-813.6 MB/run` on JVM W1) and improves W5 on JVM (`1.073×`) and Dart (`1.078×`), with only a noise-level `0.983×` (`0.112 ms`) dip on Node W5. **`semantic` A, `semantic` B, and `debruijn.stack` (as-is) are clean No-Go decisions** (`debruijn.stack` warrants a targeted follow-up only if its W5 boundary copy penalty is eliminated).
