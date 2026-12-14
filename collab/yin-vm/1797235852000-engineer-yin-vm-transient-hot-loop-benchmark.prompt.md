# Engineer Brief: Local `transient` Hot Loops & Before/After Benchmark for `yin.vm`

Read before starting:
- `docs/design/datom.world.md` (axioms, zero shared mutable state, observation-boundary immutability)
- `docs/agents/roles/engineer.md`
- `docs/agents/build-n-test.md`
- `src/cljc/yin/vm/docs/bytecode-vm-optimization.md` (historical design context only; do NOT resurrect deleted legacy VMs)

## 1. Objective & Evidence Standard
Investigate whether keeping local collection state as `transient` (and, where appropriate in `semantic.cljc`, comparing dense register storage) inside `loop`/`recur` hot loops in `yin.vm` genuinely speeds up VM execution across **all four runtimes: JVM (`clj`), Node (`cljs`), ClojureDart (`cljd`), and Jolt (`jolt`)**.

- **Hypothesis to test:** Threading linear owner-local `(transient ...)` collections through VM `loop`/`recur` hot loops and materializing `(persistent! ...)` only at observation/escape boundaries eliminates per-instruction persistent trie/map allocations and speeds up execution.
- **No blind wins:** Measure **before** and **after** on the same machine with reproducible multi-workload benchmarks. **Keep ONLY changes that demonstrate a clean, reproducible speedup without behavioral regression or unacceptable short-burst overhead.** If `(transient {})` map promotion (`PersistentArrayMap` → `TransientHashMap`) turns out slower on small register windows, report the negative result honestly and measure the dense-register alternative (`transient` vector / local mutable array).

## 2. Exact Targets & Escape-Boundary Invariants

### Target 1: `yin.vm.semantic` (`src/cljc/yin/vm/semantic.cljc`, `vm-hot*` lines 142–277)
- **`W` (register window `{reg -> val}`):**
  - Updated on `:const`, `:var`, `:closure`, `:define`, `:gensym`, `:store-get`, `:store-put`, non-tail `:call` return, `:host-fn` return, stream ops return, and `:current-continuation`.
  - Test Variant A: `(transient W)` with `assoc!` in `loop`/`recur` (creating fresh `(transient {})` on tail/non-tail `:closure` entry).
  - Test Variant B (A/B comparison if Variant A pays `ArrayMap -> TransientHashMap` tax): dense register window (e.g., `(transient (vec (repeat n nil)))` or cross-platform local array when register indices are dense `0..N-1`).
- **`K` (call stack vector):**
  - Updated via `conj`/`pop` on non-tail `:call` / `:return`.
  - Use `(transient K)` with `conj!`/`pop!`. Note that Clojure transients do **not** support `peek`: use `(let [n (count K)] (when (pos? n) (nth K (dec n))))`.
- **`E` (lexical environment) — DO NOT make transient:**
  - `:closure` (`line 168`) and return frames (`line 195`) capture `E` by reference. Mutating `E` breaks lexical capture and structural sharing.
- **Mandatory `persistent!` observation / escape boundaries (every exit from the linear local must materialize first):**
  1. `put-registers` (fuel exit, `:halt`, `:park`, `:resume`, `:ffi-call`, `run-effect`, `check-callee-effect!`).
  2. `act-payload` / `act-builders` / `tail-builders` (`:current-continuation`, `:park`, `:ffi-call`, `:host-fn` effects, stream effects).
  3. Non-tail `:closure` return frame (`line 196`): `(select-keys W ...)` — build the saved persistent map from the transient `W` (reading needed keys via `get` without invalidating `W`, or materializing cleanly before starting the callee's fresh transient window).
  4. Continuation capture (`:current-continuation`) and invocation (`:continuation` / `register-restore`): always re-wrap `(transient (:window restored))` and `(transient (or (:k restored) []))` on resume so multi-shot `call/cc` continuations remain 100% immutable!

### Target 2: `yin.vm.debruijn.register` (`src/cljc/yin/vm/debruijn/register.cljc`, `step1` lines 624–824 + `run-scheduler` line 830)
- `run-scheduler` currently calls `step1` via `engine/run-loop`, allocating a fresh `DebruijnRegisterVM` record and doing persistent `assoc` on `registers` + persistent `conj`/`pop` on `k` every step.
- **Keep `IVM/step` (`step1`) untouched and immutable** for single-step debugging and equivalence checking.
- Add a dedicated `loop`/`recur` hot loop (`vm-hot*` / `run-active-continuation`) for `run-scheduler` holding `pc`, `(transient registers)`, `env`, `(transient k)` (and required VM fields) in locals, materializing `(persistent! ...)` only on effects, FFI/stream parking, continuation capture/restore, fuel exhaustion, or halt.

### Target 3: `yin.vm.debruijn.stack` (`src/cljc/yin/vm/debruijn/stack.cljc`, `step1` line 679 + `run-scheduler` line 882)
- Same two-layer design: keep `IVM/step` (`step1`) untouched and immutable; add a dedicated `loop`/`recur` hot loop holding `pc`, `(transient stack)` (operand stack), `env`, and `(transient k)` (call stack) in locals, materializing only at observation/effect/capture/park/halt boundaries.

### Non-Target Baseline: `yin.vm.ast-walker` (`src/cljc/yin/vm/ast_walker.cljc`, `ast-walker-run-active-continuation` line 632)
- Do **not** blindly wrap tiny 3–4 key continuation frame maps (`k`) or shared `env` maps in `transient` (promotion overhead + shared capture). Keep `ast-walker` as a comparison baseline unless profiling shows a specific linear vector hotspot.

## 3. Non-Negotiable Correctness Invariants
1. **Zero escaping transients:** No `transient` may ever appear in any returned VM state, continuation payload, closure, stream datom, wait-set entry, parked entry, store entry, or `ex-data`.
2. **Step vs. Run equivalence:** Single-stepping via `IVM/step` and running via `IVM/run` / `vm-hot` / `run-fuel` must yield bit-identical results, effects, parked wait-sets, and multi-shot `call/cc` continuations (test invoking the same captured continuation 2+ times!).
3. **Store-write audit:** `test/yin/vm/store_write_audit_test.clj` must remain green.
4. **Four-runtime `.cljc` compatibility (JVM, Node/CLJS, Dart/CLJD, and Jolt):** All `transient` / `persistent!` / `assoc!` / `conj!` / `pop!` / `nth` / `count` patterns must behave identically on CLJ, CLJS, CLJD, and Jolt. Verify both ClojureDart and Jolt semantics explicitly: Jolt already uses `(transient [])`, `(transient {})`, and `(transient (vec (repeat n [])))` under `src/jolt/`, so check specifically whether `pop!` / `assoc!` on Jolt transient maps/vectors and `select-keys` / key lookup on transients match CLJ/CLJS/CLJD.

## 4. Mandatory Before-and-After Benchmark Protocol

Work in a clean isolated worktree/branch. Measure **BEFORE** (on the unmodified baseline commit) and **AFTER** (on your candidate change) under identical hardware, OS, JVM/Node/Dart/Jolt versions, and flags. Record git SHAs, Jolt toolchain SHA/backend (from `jolt-toolchain.edn` / `build/tools/jolt-env.sh`), and environment specs.

Keep the benchmark harness in a dedicated reproducible runner (e.g., `dev/` or `test/` benchmark namespace, runnable on JVM, Node, Jolt, and Dart) rather than polluting production VM namespaces.

### Required Workloads (Run on `semantic`, `debruijn.register`, `debruijn.stack`)
1. **W1 — Tight register/arithmetic loop:** iterative sum `1..100,000` (or tight loop counter + arithmetic) with minimal calls — isolates per-instruction `W` / `registers` / `stack` cost.
2. **W2 — Deep non-tail recursion:** e.g. naive recursive `fib(24)` or tree recursion — stresses `K` `conj!`/`pop!` + small register-window allocation/teardown (catches `ArrayMap -> TransientHashMap` overhead).
3. **W3 — Tail-recursive loop with closures / HOFs:** verifies zero `K` leak and tests closure capture of persistent `E`.
4. **W4 — Short-burst `run-fuel` slicing:** execute W1/W2 across fuel slices of `50`, `500`, and `5000` instructions — exposes entry/exit `transient`↔`persistent!` boundary tax.
5. **W5 — Effects + multi-shot `call/cc` capture & resume:** repeated continuation capture, effect parking/resumption, and re-invocation — verifies both correctness and boundary materialization cost.

### Statistical & Cross-Runtime Requirements
- **Warmup:** Perform sufficient warmup iterations on JVM (C2 JIT settled), Node (V8 TurboFan settled), and Jolt (Chez/host steady state) before timing.
- **Repetitions:** Collect at least **5 independent measured runs** per workload × variant × runtime after warmup.
- **Metrics to report:**
  - Median ns/op or ms/run, p95, min, max, and **Speedup ratio (`Before / After`)**.
  - **Allocation / GC delta** on JVM (`com.sun.management.ThreadMXBean/getCurrentThreadAllocatedBytes` or GC counts/bytes), heap delta on Node, and allocation/GC stats on Jolt where exposed (e.g. Scheme `statistics` / GC bytes or monotonic wall-clock delta).
- **Runtimes:** Measure **JVM (`clj`), Node (`cljs`), and Jolt (`jolt`, via `. build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt ...`)** at minimum (plus Dart `cljd` if available locally), because JVM `PersistentArrayMap`, JS objects, Dart collections, and Jolt's Scheme-backed persistent/transient maps & vectors respond very differently to `transient`.

## 5. Verification & Go/No-Go Decision Criteria

1. While iterating: targeted tests per `docs/agents/build-n-test.md`:
   - JVM: `clojure -M:test -n yin.vm.semantic-engine-test`, `-n yin.vm.debruijn-test`, `-n yin.vm.parity-test`, `-n yin.vm.continuation-invoke-test`, `-n yin.vm.store-write-audit-test`.
   - Jolt: `. build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj yin.vm.semantic-engine-test yin.vm.debruijn-test yin.vm.parity-test yin.vm.continuation-invoke-test`.
2. Before finalizing any kept optimization: full four-runtime `yin.vm` verification (`bb test:sub:clj yin.vm`, `bb test:sub:cljs yin.vm`, `bb test:sub:cljd yin.vm`, and Jolt `yin/vm` suites via `bb test:jolt-core` / `bb test:jolt-demo`).
3. **Go/No-Go per VM & variant:**
   - **KEEP** if all four-runtime tests pass AND benchmarks show a clear, reproducible speedup across core workloads without severe regression on Jolt, CLJS, CLJD, W4, or W5.
   - **REJECT / DO NOT MERGE** any variant that is benchmark-neutral (`< 1.05x`), regresses on Jolt/CLJS/CLJD/small-fuel workloads, or adds risk for negligible gain — document the measurements cleanly and recommend the next data-backed step (e.g., dense array register file for `semantic.cljc`).

## 6. Deliverable Format
Provide:
- Git SHAs (baseline vs candidate) and machine/JVM/Node/Dart/Jolt versions.
- Summary **Go / No-Go** verdict per VM (`semantic`, `debruijn.register`, `debruijn.stack`) and per `semantic` storage variant.
- Before-vs-After benchmark table (`VM | Variant | Runtime | Workload | Before Median | After Median | Speedup | Alloc Delta | p95`).
- Exact diff summary (if kept) and verbatim four-runtime (JVM, Node, Dart, Jolt) test results.
