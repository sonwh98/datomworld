Completed-GMT: 2026-12-15 22:00:39 GMT
Completed-Local: 2026-12-16 05:00:39 +07
Coding-Agent: qwen
Session-ID: pending (provider-generated id not exposed to this delegate; ZCode qwen4-max architect session, brief 1797365100000)

# Architecture Ruling — Jolt §9 admission-bound semantics + boundary-set correction

Ruling ID: `1797365100000-architect-jolt-bound-semantics` · Role: Lead System Architect · Mode: read-only (`plan`); the only file written is this findings deliverable. No commits, merges, pushes, doc edits, or test-suite runs.
Author of pacing Rulings 1–3 (`1797321046236`) and blueprint R1–R20 (`1797353841000-architect-p2-blueprint-r2`). Every ruling below is **issued, not offered as a menu**, and is **subject to Owner override**. Items requiring Owner ratification carry an explicit **OWNER-DECISION** flag (§7).

Citation convention: `M:` = main checkout `/Users/sto/workspace/datomworld` (@ `81c9a588`); `W:` = bench-ruling worktree `/Users/sto/workspace/datomworld-pg-v11-p2-bench-ruling` (@ `81c9a588`, uncommitted driver edits). `docs/design/dao.postgraphics.v11.md` is byte-identical in M and W (both at `81c9a588`), so v11 line citations apply to both. Reviewer findings cited as `REV:` = `W:collab/dao-postgraphics/1797353841000-reviewer-p2-bench-ruling.deepseek-v4-pro.findings.md`; pacing ruling as `PR:` = `M:collab/dao-postgraphics/1797321046236-architect-p0-pacing-ruling.qwen4-max.findings.md`; blueprint as `BP:` = `M:collab/dao-postgraphics/1797353841000-architect-p2-blueprint-r2.qwen4-max.findings.md`.

## 0. Evidence inspected and re-verified

Read in full before ruling: the five brief evidence items — REV (Q1–Q5 at `REV:185-217`), PR (Rulings 1–3), the W drivers/SPEC/results/load, v11 §8/§9 (`M:docs/design/dao.postgraphics.v11.md:502-547`), and BP §4 + exit rows (`BP:258-318`). Also read the gate tracker (`M:collab/dao-postgraphics/1797364200000-orchestrator-p2-gate-tracker.md`) and the requirements ratification (`M:collab/dao-postgraphics/1797363858000-architect-r-requirements-ratification.qwen4-max.findings.md`) for the amendment-application convention and Wave C conditions.

**Quantitative re-verification (recomputed from the W records, not taken from the engineer's or reviewer's summary):**

| Claim | Source record | Recomputed | Verdict |
|---|---|---|---|
| Jolt Sparse `:spin` work p95 | `W:bench/postgraphics/results/pacing-ruling/sparse-jolt-spin.edn` `:work-ms :p95` | 3.987 ms | 2.66× over the 1.5 ms bound (`v11:525`) |
| Jolt Sparse hash phase p95 | same, `:hash-ms :p95` | 3.953 ms = **99.1%** of work | hash alone 2.64× the bound |
| Jolt Sparse assembly / validation p95 | same | 0.025 / 0.014 ms | zeroing them cannot reach 1.5 ms |
| Jolt Game `:spin` work p95 (r5) | `W:…/results/game-jolt-spin.edn` `:work-ms :p95` | 3.566 ms | 1.78× over the 2.0 ms bound (`v11:526`) |
| Jolt Game work / validation p95 (pacing check) | `W:…/results/pacing-ruling/game-jolt-spin.edn` | 3.692 / 3.111 ms | validation = **84.3%** of work; alone 1.56× the bound |
| CLJS Sparse / Game `:spin` work p95 (r5) | `W:…/results/{sparse,game}-cljs-spin.edn` | 1.249208 / 1.717708 ms | both **pass** comfortably |
| CLJS pacing-check work p95 | `W:…/results/pacing-ruling/{sparse,game}-cljs-spin.edn` | 1.391667 / 1.746166 ms | still pass under contention |
| Capture-to-capture noise (Sparse Jolt) | pre-r5 4.227 / round-a 3.884 / round-b 3.987 | spread **8.8%** (max/min); spin-to-spin 2.65% | > 1.10× margin only when pre-r5 included |
| Capture-to-capture noise (Game Jolt) | r5 3.566 / round-a 4.190 / round-b 3.692 | spread **17.5%** (max/min); round-a→round-b 13.5% | the "up to ~16%" of `SPEC.md:193` / `REV:126-128` |
| Contended host | `W:…/results/pacing-ruling/load.txt:1-2` (4.08→6.32), `round-a/load.txt:1-2` (2.91→4.08); 2.9–9.2 across rounds on 8 cores | confirmed | not quiet |
| Game boundary-successor set | `W:bench/postgraphics/p0_game.cljc:192-206` + raw `:boundary-frames` | **38** (digest successors {501…9501} ∪ audit successors {502…9502}) | engineer correct; PR §4's 21 wrong |
| r5 deadline-misses shape | `W:…/results/game-jolt-spin.edn` `:deadline-misses 58`; `sparse-cljs-spin.edn` `23` | **scalar** | new records are maps (`p0_common.cljc:85-94`) → type union |

**Noise-figure correction (for the record):** REV:126-128 and the brief state "~16% spread across the three Jolt *Sparse* captures (4.227/3.884/3.987)". Recomputed, that triple's work-p95 spread is **8.8%** (4.227 vs 3.884), not 16%; the two `:spin` rounds alone differ 2.65%. The **~16–17.5%** figure is real but belongs to **Game Jolt** (4.190 round-a / 3.692 round-b / 3.566 r5), matching `SPEC.md:193` ("the two rounds' work p95 differ by up to 16%"). The architectural conclusion is unchanged and in fact strengthened: the largest observed capture-to-capture spread (≈17.5%) exceeds any plausible anchor-relative threshold, and even the conservative Sparse spin-to-spin 2.65% sits on a host whose load reached 6.32. The exact p95 of neither Jolt anchor is admissible as a quantitative regression baseline as captured (Q3).

**Jolt is a first-class target, not a deferred leg.** v11 names Jolt co-equally across the verification matrix: semantic purity (`:520`), both admission gates (`:525`, `:526`), cache/custody (`:532`), native boundary (`:534`), W2 (`:537`); the u64 reducer discipline binds "CLJ, CLJS, CLJD and Jolt" (`:453`); §8 P0 takes a Jolt correctness fix (`:506`) and §7 greenfields `src/jolt/dao/nao/wgpu.jolt` + Jolt FFI (`:491`). Any ruling that effectively defers Jolt or sizes its gate to CLJS contradicts this. The rulings below preserve Jolt's first-class **semantic parity** while correctly classifying the absolute millisecond budget as a **performance** target rather than a P2 pacing falsifier.

## RULING Q1 — §9 :525/:526 warm-p95 falsifier semantics on Jolt

**Decision: anchor-relative regression bound on Jolt; absolute reference budget retained on CLJS; the absolute 1.5/2.0 ms carried as a tracked cross-runtime performance goal (not a Jolt P2 admission falsifier).** This is brief option (c), with a principled CLJS carve-out.

1. **CLJS leg (reference):** the absolute falsifier stands — warm `:spin` work p95 ≥ 1.5 ms (Sparse, `v11:525`) / ≥ 2.0 ms (Game, `v11:526`). CLJS is the browser-first leg the budget was sized for (`v11:508` "browser first"); it passes with margin (1.249/1.718 r5; 1.392/1.746 even under contention). The absolute bound is a meaningful, achievable release criterion there and is **not** weakened.
2. **Jolt leg:** the P2 admission falsifier becomes **no-regression** — warm `:spin` work p95 > **1.10 ×** that runtime's **quiet-host P0 `:spin` anchor** (Q3/Q4) falsifies; ≤ passes the perf conjunct. The absolute 1.5/2.0 ms is **retained in the row as a tracked cross-runtime performance goal**, owned by a separate Jolt performance track (§7 OWNER-DECISION), and is **not** a P2 admission falsifier on Jolt.
3. **Correctness falsifiers are absolute on BOTH runtimes, unchanged and non-negotiable:** unchanged-subtree rehash / full-recompute disagreement (`:525`); escaping transient or writable alias, changed retained data, lazy-digest mismatch, per-entity topology rebuild on motion alone, unbounded post-GC growth (`:526`). These are the architectural invariants (invariant 5 "separate interpretation, admission and execution", `v11:29`; semantic purity `:520`). Jolt must admit the **same** World/plan/digest as CLJS — that parity is absolute and is what "first-class" actually requires.

**Rationale (why not per-runtime absolute, why not CLJS-sized universal).** The dominant phase alone exceeds the absolute bound on Jolt — Sparse hash 3.953 ms (99.1%), Game validation 3.111 ms (84%) — so **no P2 pacing or regression change can reach 1.5/2.0 ms on Jolt** (`REV:106-118`). The cost lives in host seams **below** the v11 semantic layer: Sparse hashing is `dao.jing/content-hash` (`M:src/cljc/dao/jing.cljc:212`) → `dao.host.hash/blake3-bytes` (`M:src/cljc/dao/host/hash.cljc:32`), whose Jolt override is a `:blocking` FFI call into the vendored **C-reference** BLAKE3 with per-call copy-in/readback/free (`M:src/jolt/dao/host/hash.jolt`, ns docstring); CLJS instead uses `@noble/hashes` (`hash.cljc:17-18`). Game validation is a per-float Chez `bytevector-ieee-single-ref` scan (`W:bench/postgraphics/p0_game.cljc:86-92`, applied `:121-123`). Keeping a CLJS-sized absolute bound as a Jolt P2 falsifier would either (a) force a host-seam perf track into P2 semantic-layer scope, or (b) leave Jolt's gate permanently red and effectively defer a first-class runtime. Both are wrong. The honest decomposition is: **P2 admission verifies Jolt is semantically at parity and does not regress (pacing); reaching CLJS-sized absolute speed is a perf-parity goal for a dedicated track.** This mirrors the design's own separation of waits/work from cost (invariant 2, `v11:29`; PR Ruling 1 `PR:38`) and §9's "a skipped platform leaves its gate open" (`:516`) — Jolt is **not** skipped; it runs the full admission gate with correctness + no-regression, and the absolute goal is tracked separately, not abandoned.

**Why this is not W2's dual-bound.** W2 (`v11:537`) requires **both** ≤ 2 ms **and** ≤ 1.10× matched baseline because its two arms run on the **same runtime/host** (Jolt frozen packer vs generic flat packing) — both can meet 2 ms, so the dual bound is achievable. Jolt admission's absolute bound is a **cross-runtime perf-parity** target the semantic layer cannot deliver; importing W2's dual-bound here would make Jolt always fail. The 1.10× **factor** is reused (Q4); the dual-bound **structure** is not.

Proposed §9 row-text amendments: §5 below. **OWNER-DECISION (§7.1):** this re-characterizes a release criterion in the master design doc; the orchestrator applies the amendment only after Owner ratification. Pending ratification, Wave D dispatches under the pacing interpretation provisionally (BP §4 already binds Rulings 1–3; this ruling extends them).

## RULING Q2 — gate character: PACING (Jolt P2 admission) vs PARITY/PERF (separate track)

**Decision: the Jolt P2 admission gate is a PACING gate** — relative no-regression vs a quiet-host anchor plus absolute correctness parity. **The absolute millisecond gap opens a SEPARATE Jolt performance track (PARITY/PERF), which is not P2 semantic-layer scope.**

1. **P2 Jolt admission (pacing):** no-regression (Q1.2) + correctness parity (Q1.3) + full Ruling 1 telemetry (`PR:42-46`) + corrected Ruling 3 deadline accounting (Q5). This is what exit rows 6/8 verify at P2.
2. **Jolt performance track (parity/perf), OWNER-DECISION (§7.2):** close the absolute 1.5/2.0 ms gap via (a) the `dao.jing` content-hash **BLAKE3 seam on Chez** — replace/amortize the per-digest `:blocking` C-reference FFI + copy in `src/jolt/dao/host/hash.jolt` (e.g. SIMD/optimized BLAKE3, batched or one-shot hashing of the ≤15 ancestor digests per frame, reduced FFI crossings), and (b) the **Game validation scan** — replace the per-float Chez `bytevector-ieee-single-ref` loop (`p0_game.cljc:86-92`) with a bulk/vectorized finite+range check. Both are host-seam optimizations beneath Layer 1; neither changes the semantic contract, the wire vocabulary, or the admitted bytes. After the speedup, re-baseline the Jolt anchors (quiet-host) and track progress against 1.5/2.0 ms until the goal closes.
3. **Scope/placement:** the track is **distinct from Waves A/C/D** (it owns `dao.host.hash`/jolt-crypto/validation seams, not `dao.postgraphics.*`/`yang.*`). Recommended placement: **P3 perf track** (or P2-parallel only if explicitly staffed), because P2's critical path is the semantic-layer custody/compiler/executor work and the Jolt perf gap does not block P2 pacing admission. The Owner decides placement and staffing (§7.2). It must **not** be silently folded into Wave D's bench slice (R12 ownership split, `BP:45`).

**Effect on exit rows 6/8 semantics and P3 scope:** rows 6/8 become pacing gates (Q1); the absolute goal is a new tracked row (§6.2). P3 scope gains the Jolt perf track if the Owner opens it; P3 retirement/cutover gates (`v11:509`, `:537`) are unaffected — W2 still requires both its bounds at P3 deletion. The Jolt perf goal is **not** a cutover gate; it is a tracked performance aspiration with its own closure evidence.

## RULING Q3 — anchor admissibility: re-capture under a quiet-host rule (REQUIRED)

**Decision: the Jolt anchors as captured are admissible for the FALSIFICATION verdict only, NOT as quantitative anchor-relative baselines. Re-capture BOTH Jolt anchors (Sparse AND Game) under the quiet-host rule (§5.3) before any anchor-relative P2 comparison.**

1. `sparse-jolt-spin` 3.987 ms (`W:…/pacing-ruling/sparse-jolt-spin.edn`, load 4.08→6.32, `load.txt:1-2`) and `game-jolt-spin` r5 3.566 ms / pacing 3.692 ms stand for the **load-independent falsification** of the absolute bound (dominant phase alone exceeds it; `REV:116-118`). They are **not** citable as the quantitative reference for a 1.10× regression bound: the host was contended (2.9–9.2 on 8 cores) and capture-to-capture work-p95 spread reaches ≈17.5% (Game) / 8.8% (Sparse) — larger than the threshold margin (§0).
2. The r5 Game Jolt anchor (3.566) is **also** noise-suspect: it sits at the low end of the 3.566/3.692/4.190 spread and has no quiet-host provenance. Ruling 2.3 (`PR:57`) already required a fresh Jolt **Sparse** spin anchor; this ruling **extends** the requirement to a **quiet-host** re-capture of **both** Jolt anchors. The CLJS r5 anchors (1.249208/1.717708) **stand** (`REV:131-134`): the CLJS absolute bound has ~20% margin and is load-robust (pacing checks still pass), so no CLJS re-capture is required.
3. **Ownership:** the quiet-host Jolt anchor re-capture is **P2-Pre's** job (it owns the `p0_*` anchors, R12 `BP:45`, `BP:272`); Wave D does **not** re-capture anchors. D captures its own `p2_*` Jolt comparison arm **quiet-host like-for-like** (§5.3 applies to both the anchor and the P2 arm, else the ratio is noise-dominated).
4. **Admissibility gate on the re-capture:** anchor = median work p95 of **3 independent quiet-host captures**; admissible only if max/min spread **≤ 1.05× (5%)**. If 5% cannot be achieved on a genuinely quiet host, **escalate to Owner** — do not silently widen the regression threshold to absorb noise (Q4).

Quiet-host rule text for SPEC: §5.3 below.

## RULING Q4 — threshold value and what P2 "pass" requires of Wave D

**Decision: threshold = 1.10× (the W2 matched-baseline factor, `v11:537`), applied ONLY against a quiet-host anchor whose capture-to-capture spread is verified ≤ 5% (Q3.4). Do NOT widen the threshold to absorb contended-host noise.**

1. **Why 1.10× and not 1.16×/1.20×.** 1.10× is below the **contended-host** noise (≈17.5%), so it is invalid on the captures as taken — but the correct remedy is to **control the measurement environment** (quiet-host re-capture, Q3), which reduces noise to ≤ 5%, **not** to loosen the bound. A 1.20× factor would tolerate a 20% regression in an admission pipeline that must stay cheap at 120 Hz (8.333 ms frame); that defeats the gate. Reusing W2's 1.10× keeps the perf-regime vocabulary consistent across §9. With quiet-host noise ≤ 5% (half the 10% margin), a ≥ 10% regression is detectable above noise. **The quiet-host rule is the precondition that makes 1.10× meaningful; it is not optional.**
2. **If quiet-host noise cannot reach ≤ 5%:** escalate to Owner (§7.3). Options the Owner may ratify: more captures (median of 5) to shrink the anchor's confidence interval, or a explicitly-justified wider factor. The architect does **not** auto-widen; silent widening hides regressions.

**What a P2 "pass" on exit rows 5–8 requires of Wave D's `p2_*` drivers** (binding on the Wave D bench brief):

| Row | Runtime | Perf falsifier (P2) | Correctness falsifiers (absolute, both runtimes) |
|---|---|---|---|
| 5 | Sparse CLJS | warm `:spin` work p95 **< 1.5 ms** (vs r5 1.249208 anchor, like-for-like) | no unchanged-subtree rehash; lazy digest == independent full recompute outside timing |
| 6 | Sparse Jolt | warm `:spin` work p95 **≤ 1.10 × quiet-host Jolt Sparse anchor** (Q3 re-capture); report absolute p95 vs the 1.5 ms tracked goal | same admitted World/root digest as CLJS; no unchanged-subtree rehash; lazy == full |
| 7 | Game CLJS | warm `:spin` work p95 **< 2.0 ms** (vs r5 1.717708) | no escaping transient/writable alias; retained snapshots byte-stable across scratch reuse; O(1) topology on motion alone; bounded post-GC growth; lazy == full |
| 8 | Game Jolt | warm `:spin` work p95 **≤ 1.10 × quiet-host Jolt Game anchor**; report absolute p95 vs the 2.0 ms tracked goal | same parity as row 7, cross-runtime identical admitted plan/digest |

Every row additionally requires: full Ruling 1 telemetry (`PR:42-46`); corrected Ruling 3 deadline accounting (raw + adjusted + boundary-successor split, **Game set 38**, Q5); map-shaped `:deadline-misses` + schema marker (Q5); same hardware pin / fixture / driver-source hashes as the anchor (`PR:48`, `BP:278`); **quiet-host capture for the Jolt anchor AND the Jolt P2 arm** (§5.3); nearest-rank percentiles, warmup 200, frames 10,000, hz 120, pacing-qualified stems. D's `p2_*` drivers **enumerate their own boundary-successor sets from code** (the p2 audit/digest cadence may differ from p0's Sparse-19/Game-38) and document the row-index convention; they consume corrected `p0_common` **read-only** (R12). `demo:p2-headless` (R16, `BP:191`) asserts the corrected raw+adjusted accounting and the per-runtime gate semantics above.

## RULING Q5 — binding corrections: Game boundary set 38; `:deadline-misses` scalar→map; :545 pin

**Decision: BOTH corrections are BINDING immediately for all P2 comparisons and the §9 :545 deadline-policy pin.**

### Q5.1 — Game boundary-successor set = 38 (erratum to PR §4 and BP §4)

The correct enumeration, verified against `W:bench/postgraphics/p0_game.cljc:192-206` and the raw `:boundary-frames` rows (`REV:40-62`):
- `audit? = (and (> f 1) (= 1 (mod f 500)))` (`:192`) → audit frames f = 501,1001,…,9501 (19); successors {502,1002,…,9502} (19).
- `digest? = (zero? (mod f 500))` (`:194`) with `retain!` gated on `(zero? (mod f 100))` (`:195`) → pin-digest frames f = 500,1000,…,10000 (20); successors {501,1001,…,9501} (19; frame 10000 has no measured successor).
- `forced-gc? ∈ #{1000 5000 10000}` (`:196`) ⊂ digest frames → adds **no** boundary.
- `boundary?' = (or digest? audit? forced-gc?)` (`:198`) → 39 boundary frames; tagged successors = 39 − 1 = **38** = digest successors (19) ∪ audit successors (19).

**Erratum (recorded here, binding):** PR Ruling 3 §4 (`PR:67`) and BP §4 (`BP:274`) enumerated Game successors as "audit 502…9502 (19) + forced-GC 1001/5001 (2) = 21". That **omits the 19 `retain!` pin-digest successors {501,…,9501} and double-counts 1001/5001** (already digest successors). Correct = 19 + 19 = **38**. The engineer's correction is accepted; my own 21 was an undercount. The r5 split is **58 = 38 + 20** (not 19 + 39), independently recomputed (`REV:88-94`). The `:boundary-frames` row-index convention is per-driver and correct: Game records `(dec f)` (`p0_game.cljc:206`, loop starts f=1), Sparse records `f` (`p0_sparse.cljc:103`, loop starts f=0); both are 0-based row indexes, documented "by row index" (`SPEC.md:101`). Sparse's set remains 19 tagged successors (20 boundary frames). **No driver code change is required** — the drivers already enumerate 38 correctly; the erratum corrects the *ruling/blueprint prose*, and D's `p2_*` drivers must enumerate their own sets rather than copy 21 or 38.

### Q5.2 — `:deadline-misses` scalar→map: documented type union + schema marker (BINDING)

New records emit `{:raw :adjusted :boundary-successor-misses}` with `raw = boundary-successor-misses + adjusted` (`W:bench/postgraphics/p0_common.cljc:85-94`); r5 records keep their **scalar** raw count as captured (58, 23, …), never rewritten (`SPEC.md:102-103`). This is a **type union across the record corpus**. Binding requirements:
1. **Schema marker:** new map-shaped records carry `:deadline-misses-schema 2`; scalar records are implicitly schema 1. Implementer adds the marker in `write-results!` (`p0_common.cljc:183`, guarded on `(map? (:deadline-misses data))`) — additive, non-breaking, no r5 rewrite.
2. **Documented union:** SPEC "Gate records" (`SPEC.md:96-103`) and the archived baselines report (R14, `BP:284`) state the union explicitly: readers branch on the marker (or `map?`) and read `:raw` for the comparable count. The marker is the unambiguous discriminator; `map?` sniffing alone is the fallback.
3. The predicate itself is **unchanged** (`p0_common.cljc:73-75`, work + jitter > 8.3333 ms); the tag sits one slot before jitter (`p0_sparse.cljc:90`, `p0_game.cljc:187`) and `boundary-successor?` reads `(nth row (- (count row) 2))` (`p0_common.cljc:78-82`), preserving the frozen `(peek %)` jitter predicate. Re-anchor algebra `(+ (if boundary?' (common/now) start) frame-ms)` is evaluated after the untimed work (`p0_sparse.cljc:101`, `p0_game.cljc:204`). All verified (`REV:32-39`).

### Q5.3 — §9 :545 deadline-policy pin consequence

`v11:545` requires P0 to pin "deadline policy". **Ruling 3 as corrected IS the pinned admission-bench deadline policy**, and the pin must record: (a) re-anchor successor deadline on post-boundary `(common/now)`; (b) boundary-successor exclusion with per-driver sets (**Sparse 19, Game 38** — the erratum reflected); (c) `raw = boundary-successor-misses + adjusted`, dual reporting, no sample dropped (`:jitter-ms` keeps all rows); (d) unchanged predicate for non-boundary frames; (e) the `:deadline-misses-schema` marker / type union. The pin is satisfied for the admission bench by this ruling; **measured-workload channel sizing remains open** (`:545`, `BP:349`) — P2 gate records must still report peak ledger values/occupancy for P3 sizing. Sleep-regime jitter drift P0→P2 feeds the §9 Cadence row and this pin, never an admission falsifier (PR Ruling 1, `PR:48`).

## 5. Proposed amendment text (for the orchestrator; DO NOT apply in this session)

### 5.1 v11 §9 :525 — Sparse UI admission, Falsifier cell

**Replace** the falsifier cell of `M:docs/design/dao.postgraphics.v11.md:525`

> Warm p95 ≥ 1.5 ms, unchanged subtree rehash or disagreement with periodic full recomputation outside timing

**with** (doc style, one cell):

```
Warm :spin work p95 ≥ 1.5 ms on CLJS (absolute reference budget). On Jolt, warm :spin work p95 > 1.10 × the quiet-host P0 Jolt :spin anchor (no-regression; quiet-host rule in bench/postgraphics/SPEC.md), with 1.5 ms retained as a tracked cross-runtime performance goal owned by the Jolt performance track, not a P2 admission falsifier. On both runtimes: unchanged subtree rehash or disagreement with periodic full recomputation outside timing.
```

### 5.2 v11 §9 :526 — Heterogeneous game admission, Falsifier cell

**Replace** the falsifier cell of `:526`

> Warm p95 ≥ 2.0 ms, escaping transient or writable alias, changed retained data, lazy digest mismatch, per-entity topology rebuild on motion alone or unbounded post-GC growth

**with**:

```
Warm :spin work p95 ≥ 2.0 ms on CLJS (absolute reference budget). On Jolt, warm :spin work p95 > 1.10 × the quiet-host P0 Jolt :spin anchor (no-regression; quiet-host rule in bench/postgraphics/SPEC.md), with 2.0 ms retained as a tracked cross-runtime performance goal owned by the Jolt performance track, not a P2 admission falsifier. On both runtimes: escaping transient or writable alias, changed retained data, lazy digest mismatch, per-entity topology rebuild on motion alone or unbounded post-GC growth.
```

**§9 preamble note** (append to `:516`, after "A skipped platform leaves its gate open."):

```
Admission warm-p95 budgets are per-runtime: CLJS carries the absolute reference budget; Jolt carries a no-regression bound against its quiet-host P0 :spin anchor, with the absolute millisecond value tracked as a cross-runtime performance goal (Jolt performance track, architect ruling 1797365100000). Correctness falsifiers are absolute on every runtime. Anchor-relative bounds require the quiet-host capture rule; a contended-host p95 is citable for falsification only, never as a quantitative regression baseline.
```

**:545 pin note** (append to the deadline-policy bullet at `:545`):

```
The admission-bench deadline policy is pinned by pacing Ruling 3 as corrected (architect ruling 1797365100000): re-anchor after untimed audit/GC; boundary-successor exclusion (Sparse 19, Game 38); raw = boundary-successor-misses + adjusted with dual reporting; unchanged predicate for non-boundary frames; :deadline-misses schema marker (scalar=1, map=2).
```

No other v11 line changes. `:537` (W2 dual bound) is **left untouched** — Q1 reuses its 1.10× factor, not its structure.

### 5.3 Quiet-host capture rule — proposed SPEC.md subsection (P2-Pre adds; binding for Jolt anchor + P2 Jolt arm)

```
## Quiet-host capture rule (architect ruling 1797365100000, Q3/Q4)

An anchor-relative regression bound (Jolt admission, 1.10×) is valid only against a
quiet-host anchor. A contended-host p95 is citable for the absolute-bound
falsification verdict only, never as a quantitative regression baseline.

- Exclusivity: the capture host runs no other CPU-heavy work during the window —
  no parallel bench lane, build, CI, or other user load. One capture at a time on
  an otherwise idle host (strengthens "one at a time on a shared host").
- Idle precondition: in a ≥ 60 s window immediately before the capture (bench not
  running), the 1-min load average must be ≤ 1.0 on the 8-core pin. If higher,
  wait and re-check; do not start. Record the pre-idle uptime in load.txt.
- Load cap during capture: record uptime at start AND end (as load.txt already
  does). The bench's own ~1-core spin+GC contributes ~1.0; if the 1-min load
  exceeds ~2.0 above the verified idle baseline at start or end, quarantine the
  record and re-capture.
- Time window: ≥ 60 s pre-idle verification; the capture itself (200 warm +
  10,000 measured frames ≈ 83 s at 120 Hz); post-capture load check.
- Repeatability/admissibility: capture 3 independent quiet-host runs; the anchor
  is the median work p95. Admissible only if max/min work-p95 spread ≤ 1.05× (5%).
  If 5% is not achievable on a genuinely quiet host, STOP and escalate to the
  Owner — do not widen the 1.10× regression threshold to absorb noise.
- Like-for-like: the P2 Jolt comparison arm is captured under the same rule on the
  same hardware pin, fixture and driver-source hashes as the anchor. The CLJS r5
  anchors stand (absolute bound, ~20% margin, load-robust); quiet-host is
  recommended but not required for the CLJS absolute leg.
- Provenance: each quiet-host record carries :pacing :spin, :measured-at,
  :command, the pre-idle/start/end load lines, and the 3-run spread; the anchor
  record cites the median and the admissibility spread.
```

## 6. Consequences

### 6.1 Blueprint §5 exit rows (status tracked in the gate tracker, not the immutable blueprint)

- **Row 5 (Sparse CLJS, `BP:296`):** semantics unchanged — absolute < 1.5 ms vs 1.249208. ☐ open. Evidence: gate record + full telemetry; quiet-host recommended (margin makes it load-robust).
- **Row 6 (Sparse Jolt, `BP:297`):** semantics **change** to ≤ 1.10 × quiet-host Jolt Sparse anchor + correctness parity; 1.5 ms tracked goal. **Blocked on P2-Pre quiet-host re-capture** (the contended 3.987 is not an admissible quantitative anchor). ☐ open, blocked. New evidence: quiet-host 3-run median + spread ≤ 5% + schema marker.
- **Row 7 (Game CLJS, `BP:298`):** unchanged — absolute < 2.0 ms vs 1.717708. ☐ open.
- **Row 8 (Game Jolt, `BP:299`):** semantics **change** to ≤ 1.10 × quiet-host Jolt Game anchor + correctness parity; 2.0 ms tracked goal. The r5 3.566 stands for falsification only; quiet-host re-capture required (Q3.2). ☐ open, blocked.
- **Row 24 (P2-Pre prerequisites, `BP:315`):** **add** quiet-host re-capture of BOTH Jolt anchors + `:deadline-misses-schema 2` marker + Game-set-38 erratum reflected in SPEC/pin. The current P2-Pre output satisfies re-anchor/tagging/dual-reporting and the contended-host falsification anchor, but **not** quiet-host quantitative admissibility. Row 24 is partially satisfied; the quiet-host re-capture is a new binding sub-requirement. ◐.
- **Row 16 (W2, `BP:307`):** unaffected — W2 keeps both bounds at P3 (`v11:537`); the 1.10× factor reuse does not change W2.

### 6.2 Gate tracker (`M:collab/dao-postgraphics/1797364200000-orchestrator-p2-gate-tracker.md`)

Orchestrator adds/annotates (one row flip per verified event, dated, never delete rows — tracker :15):
1. Annotate rows 6/8: semantics → Jolt anchor-relative (1.10× quiet-host) + absolute correctness parity; **pending Owner ratification of the §9 amendment (§7.1)**; blocked on P2-Pre quiet-host re-capture.
2. **New tracked perf-goal row** (legend ⏸ deferred-with-open-gate): "Jolt absolute admission perf goal — Sparse < 1.5 ms / Game < 2.0 ms via Chez BLAKE3 seam + validation-scan speedup; re-baseline quiet-host anchors after speedup; closure = absolute bound met on quiet host." Owner: Jolt performance track (§7.2). Source: v11:525/:526 (amended); ruling 1797365100000.
3. Annotate row 24: quiet-host re-capture of both Jolt anchors + schema marker + Game-38 erratum.
4. **Erratum record:** Game boundary-successor set = 38 (PR §4 / BP §4 prose corrected); r5 split 58 = 38 + 20; `:deadline-misses` scalar→map union + schema marker binding (Q5).

### 6.3 Wave C dispatch brief

Wave C (Layer 2 catalog/stages/siblings/composer) is **unchanged in scope** by Q1–Q4: the admission bench is Wave D's. Binding carry-throughs: (a) the **correctness-parity falsifiers remain absolute** — C's composer must emit cross-runtime-identical closed plans/digests (semantic purity `v11:520`, compiler boundaries `:521`); C must **not** assume Jolt perf-parity or size any gate to CLJS speed. (b) C's plan-emission gate already requires `:requirements` + epoch-local `:bindings` against the real custodian (requirements ratification `1797363858000`, Wave C conditions 1–6); the Jolt perf track does not touch Layer 2/3 contracts. (c) The Game-38 erratum (Q5) affects only admission-bench drivers, not C's composer tests. No new C ownership.

### 6.4 Wave D dispatch brief (binding additions)

- `p2_*` drivers consume corrected `p0_common` read-only (R12); **enumerate their own boundary-successor sets from code** (do not copy Sparse-19/Game-38); document the row-index convention; emit map `:deadline-misses` + `:deadline-misses-schema 2` (Q5).
- Per-runtime gate semantics per Q4 table: CLJS absolute (< 1.5 / < 2.0); Jolt anchor-relative (≤ 1.10 × quiet-host anchor) + absolute correctness parity; **report both the anchor-relative ratio AND the absolute p95** so the tracked perf goal is visible.
- **Quiet-host capture** (§5.3) for the Jolt P2 comparison arm, like-for-like with the P2-Pre quiet-host anchor; D does not re-capture anchors (P2-Pre owns them).
- `demo:p2-headless` (R16) asserts corrected raw+adjusted accounting and the per-runtime semantics; exit nonzero on any failure.
- D does **not** own the Jolt perf track (Chez BLAKE3/validation seams); if the Owner opens it (§7.2), it is a separate host-seam track, not D's bench slice.

## 7. OWNER-DECISION flags (ratification required)

- **§7.1 — §9 release-criterion amendment (Q1).** Re-characterizing the `:525`/`:526` Jolt falsifier from absolute to anchor-relative amends a master-design release criterion. **Owner ratification required before the orchestrator applies §5.1/§5.2.** The architect issues the ruling + proposed text; pending ratification, Wave D dispatches under the pacing interpretation provisionally. Owner may override (e.g. keep per-runtime absolute and accept a red Jolt gate, or make both runtimes anchor-relative with absolute as a tracked goal for both).
- **§7.2 — Open the Jolt performance track (Q2).** Opening a dedicated host-seam perf track (Chez `dao.jing` content-hash BLAKE3 seam + Game validation scan) to close the absolute 1.5/2.0 ms goal, and its placement (recommended P3; P2-parallel only if staffed) and staffing, is a scope decision. **Owner ratification required.** Recommended: open as a tracked perf goal distinct from P2 admission; do not fold into Wave D.
- **§7.3 — Threshold/noise escalation (Q4).** 1.10× is ruled against a quiet-host anchor with spread ≤ 5%. **If a genuinely quiet host cannot achieve ≤ 5% spread, escalate to Owner** before adopting any wider factor or more-capture scheme; the architect does not auto-widen the bound.

The quiet-host rule (§5.3), the binding corrections (Q5), and the pacing interpretation of Rulings 1–3 are within architect authority (measurement methodology + errata, not release-criterion changes) and are effective immediately for P2 gate comparisons; only §7.1–§7.3 require Owner ratification.

## 8. Binding summary

| Question | Ruling |
|---|---|
| Q1 §9 falsifier semantics | CLJS absolute (< 1.5 / < 2.0 ms) stands; Jolt → anchor-relative no-regression (≤ 1.10× quiet-host anchor); absolute value carried as a tracked cross-runtime perf goal. Correctness falsifiers absolute on both runtimes. §9 amendment proposed (§5), OWNER-DECISION §7.1. |
| Q2 gate character | Jolt P2 admission = PACING (no-regression + correctness parity). Absolute gap = separate Jolt PARITY/PERF track (Chez BLAKE3 seam + validation scan), recommended P3, OWNER-DECISION §7.2. Not W2's dual-bound structure. |
| Q3 anchor admissibility | Contended-host Jolt anchors (3.987 / 3.566 / 3.692) citable for falsification only. Re-capture BOTH Jolt anchors quiet-host (§5.3); median of 3, spread ≤ 5%. CLJS r5 anchors stand. P2-Pre owns re-capture. |
| Q4 threshold | 1.10× (W2 factor, v11:537), valid only vs quiet-host anchor (spread ≤ 5%). Do not widen to absorb noise; control the environment. Escalate if 5% unachievable (§7.3). Rows 5–8 pass requirements tabulated (Q4). |
| Q5 corrections | BINDING: Game boundary set = 38 (erratum to PR §4 / BP §4; r5 split 58 = 38+20); `:deadline-misses` scalar→map union + `:deadline-misses-schema 2` marker; predicate unchanged; :545 deadline-policy pin records the corrected accounting. |

No files other than this findings deliverable were modified; no commits, merges, pushes, doc edits, or full `bb test` runs were performed. The proposed §9/SPEC amendments (§5) are text for the orchestrator to apply in a separate authorized commit after the §7.1 ratification; the driver schema-marker and quiet-host re-capture are P2-Pre/D implementer follow-up work this ruling authorizes, outside this read-only session.

*End of ruling. All rulings Q1–Q5 are subject to Owner override.*