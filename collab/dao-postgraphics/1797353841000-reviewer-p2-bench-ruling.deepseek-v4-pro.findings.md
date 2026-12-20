Completed-GMT: 2026-12-15 21:22:34 GMT
Completed-Local: 2026-12-16 04:22:34 +07 (Indochina Time)
Coding-Agent: deepseek
Session-ID: pending (provider-generated; ZCode reviewer-deep subagent)

# Adversarial Review — P2 bench-ruling implementation (Rulings 1–3)

Scope reviewed read-only, at `81c9a588` with uncommitted driver edits in
`/Users/sto/workspace/datomworld-pg-v11-p2-bench-ruling`:
`bench/postgraphics/{p0_common,p0_sparse,p0_game}.cljc`, the `SPEC.md` diff, and
`bench/postgraphics/results/pacing-ruling/**`. Deliverable under review is the
engineer's r2 report (untrusted, re-derived from repository evidence).
Governing: `1797321046236-architect-p0-pacing-ruling.qwen4-max.findings.md`
(Rulings 1–3) and v11 §9 `:525`/`:526`/`:545`.

Every number below was independently recomputed from the EDN raw rows or the
source; nothing is taken from the engineer's summary.

## Verdict

No P0/P1 code defects. The three drivers implement Rulings 1–3 correctly. The
engineer's Game boundary enumeration (38, not 21) is **correct**; the ruling's
21 was an undercount. Record integrity, provenance hashes, and the derived r5
splits all verify. The only substantive issue is data-quality/decision-level,
not code: the Jolt Sparse anchor was captured on a contended host, so its
*falsification* verdict is robust but its *exact p95* is not stable enough to
serve as a quantitative anchor-relative baseline without a quiet-host rule.
That is escalated to the architect below, not ruled here.

## Adjudication — Mandate 1 (Ruling 3 fidelity, Game enumeration)

- **Re-anchor, tag placement, predicate:** correct. `p0_common.cljc:73-75`
  `deadline-misses` is byte-identical (diff adds no change to it). The tag is
  written one slot before jitter (`p0_sparse.cljc:90`, `p0_game.cljc:187`), and
  `boundary-successor?` reads `(nth row (- (count row) 2))`
  (`p0_common.cljc:78-82`), so the frozen `(peek %)` jitter predicate
  (`p0_common.cljc:73-75`) is preserved. Successor deadline algebra
  `(+ (if boundary?' (common/now) start) frame-ms)` is evaluated after the
  untimed work (`p0_sparse.cljc:101`, `p0_game.cljc:204`).
- **Game boundary set, enumerated from the code and confirmed on the rows.**
  `p0_game.cljc:192` `audit? = (and (> f 1) (= 1 (mod f 500)))` → audit frames
  `f = 501,1001,…,9501` (19). `p0_game.cljc:194-195` `digest? = (zero? (mod f 500))`
  with `retain!` gated on `(zero? (mod f 100))` → pin-digest frames
  `f = 500,1000,…,10000` (20). Forced GC (`p0_game.cljc:196`, `#{1000 5000 10000}`)
  is a subset of the digest frames, so it adds no boundary. Total boundary
  frames = 39; successors = 39 − 1 (frame 10000 has no measured successor) =
  **38**. Raw rows confirm: tagged frame numbers are exactly
  `501,502,1001,1002,…,9501,9502` (38), matching digest successors
  `{501,…,9501}` ∪ audit successors `{502,…,9502}`.
- **Engineer's correction is right; the ruling's 21 is wrong.** Ruling 3 §4
  enumerated Game successors as audits `502…9502` (19) plus forced-GC
  `1001/5001` (2) = 21. That omits the 19 retain! pin-digest successors
  `{501,1001,…,9501}` and double-counts `1001/5001` (already digest
  successors). Correct set = 19 + 19 = 38. The reviewer's earlier split
  `58 = 19+39` is likewise undercounted; the correct r5 split is **58 = 38+20**
  (independently recomputed from `results/game-jolt-spin.edn`, below).
- **`:boundary-frames` convention:** game records `(dec f)` (`p0_game.cljc:206`),
  sparse records `f` (`p0_sparse.cljc:103`). Both are 0-based *row indexes*
  (game row index = frame−1 because the loop starts at f=1; sparse row index =
  frame because it starts at f=0). Verified: game `[499 500 999 1000 … 9999]`
  (39) and sparse `[499 999 … 9999]` (20) are the correct row-index sets, and
  SPEC.md documents "by row index". No defect.

## Record integrity — Mandate 2

Recomputed from `pacing-ruling/sparse-jolt-spin.edn` raw rows (nearest-rank,
matching `p0_common.cljc:123-129`):

| Metric | Recompute | Record | Match |
| --- | --- | --- | --- |
| work p50/p95/p99 | 3.017000 / 3.987000 / 10.757000 | identical | yes |
| hash p50/p95/p99 | 2.994000 / 3.953000 / 10.048000 | identical | yes |
| assembly p95 | 0.025000 | 0.025000 | yes |
| validation p95 | 0.014000 | 0.014000 | yes |
| raw / boundary-successor / adjusted misses | 218 / 0 / 218 | `{:raw 218, :adjusted 218, :boundary-successor-misses 0}` | yes |
| tagged rows | 19 | 19 | yes |

Metadata present: `:pacing :spin`, `:measured-at "2026-12-15T19:50:21Z"`,
`:command "P0_PACING=spin P0_RESULTS_DIR=bench/postgraphics/results/pacing-ruling/ …"`,
`:runtime :jolt`, `:warmup 200`, `:frames 10000`, `:hz 120`.
`sparse-jolt-spin.log` first line is `jolt-target: chez` (identity gate).
`:environment :source-sha256` equals the actual `shasum -a 256` of the three
drivers (common `190edbfb…`, sparse `370889e9…`, game `8f2ead7d…`; `p0_w2.cljc`
`956e8729…` untouched). `git status` shows only the three driver files modified
and `results/pacing-ruling/**` untracked; no tracked file under
`results/` is modified (r5 byte-untouched).

Derived r5 splits, recomputed from the r5 records using the SPEC row-index sets:

| r5 record | raw = boundary-successor + adjusted | recorded scalar | match |
| --- | --- | --- | --- |
| `sparse-cljs-spin` | 23 = 19 + 4 | 23 | yes |
| `game-cljs-spin` | 3 = 0 + 3 | 3 | yes |
| `game-jolt-spin` | 58 = 38 + 20 | 58 | yes |

r5 work p95 anchors: sparse-cljs 1.249208 ms, game-cljs 1.717708 ms,
game-jolt 3.566 ms, pre-r5 sparse-jolt 4.227 ms (no `:pacing`/`:measured-at`,
`bb jolt` command — correctly superseded per Ruling 2).

## Anchor consequence — Mandate 3 (flag 1)

Confirmed: Jolt Sparse UI `sparse-jolt-spin` work p95 **3.987 ms** vs §9 `:525`
1.5 ms (2.66× over); Jolt Game `results/game-jolt-spin` (r5) work p95
**3.566 ms** vs §9 `:526` 2.0 ms (1.78× over).

Single-phase dominance makes the absolute bounds unreachable on Jolt at P2
pacing scale:
- Sparse: hash p95 3.953 ms = 99.1% of work p95 3.987 ms. Even with assembly +
  validation + publish reduced to zero, hash alone is 2.6× the 1.5 ms budget.
  The bound is out of reach without a cross-runtime `jing/content-hash` (Jolt
  BLAKE3 seam) speedup — a parity/perf task, not a pacing task.
- Game: validation p95 3.111 ms = 84% of work p95 3.692 ms (Chez
  `bytevector-ieee-single-ref` scan). Validation alone is 1.55× the 2.0 ms
  budget.

The falsification verdict is load-independent (the dominant phase alone exceeds
the bound), so the "red at P0" conclusion holds regardless of host contention.
Framed as questions for the architect below; not ruled here.

## Disclosure honesty — Mandate 4 (flags 2 and 3)

- Flag 2 (shared host): corroborated by `pacing-ruling/load.txt` and
  `round-a/load.txt` — load averages 2.9–9.2 on 8 cores during both rounds.
  The Jolt Sparse anchor itself ran under load 4.08→6.32. Its work p95 across
  the three captures is 4.227 (pre-r5) / 3.884 (round A) / 3.987 (round B):
  up to ~16% spread, i.e. larger than any plausible anchor-relative regression
  threshold (e.g. W2's 1.10×). Consequence: round B is citable for the
  *falsification* verdict, but is **not** a stable quantitative regression
  baseline; see architect Q3.
- Flag 3 (20 s overlapping digest probe during `game-cljs-spin`): that record
  is a "check against the r5 anchor", not a fresh anchor; its p95 1.746 ms is in
  line with r5 1.718 and round A 1.668, and the CLJS anchors remain the r5
  records. No quarantine is required for the admission gate, but the record must
  not be promoted to a normative CLJS anchor. No new Jolt anchor was overlapped.

## Flags 4/5/10 — Mandate 5

- Flag 4/5 (`P0_RESULTS_DIR`, per-phase percentiles, `write-results!` map-guard):
  sound, no CLJS/Jolt regression. `P0_RESULTS_DIR` is `(or … results-dir)`
  (`p0_common.cljc:179`), so unset → prior behavior on all three runtimes. The
  map-guard `(update :gc #(if (map? %) (dissoc % :events-ms) %))`
  (`p0_common.cljc:190-191`) fixes the JVM `:unmeasured` throw without changing
  CLJS (has `:events-ms`) or Jolt (no `:events-ms`) output. `sparse-clj-spin`
  now exits 0 (`verify.log :ALL-OK`); round A's `sparse-clj-spin.log` is the
  pre-fix failure. Per-phase percentiles add required Ruling 1 telemetry.
- Flag 10 (`round-a/` 10 MB): variance-only, no correctness issue. Acceptable to
  keep; drop at commit time if size matters (then also drop the round-A table
  and `round-a/` mentions in SPEC/README, as the engineer already offered).

## Findings

- **P2 | `bench/postgraphics/results/pacing-ruling/sparse-jolt-spin.edn`
  (+ `round-a/sparse-jolt-spin.edn`, `load.txt`) | evidence | concrete fix.**
  The sole new normative anchor was captured on a contended host (load 4.08→6.32
  during its run; 2.9–9.2 across rounds) with up to ~16% work-p95 spread across
  the three available Jolt Sparse captures (4.227/3.884/3.987). Its
  falsification verdict (hash p95 3.953 > 1.5) is robust, but its exact p95 is
  not admissible as a quantitative anchor-relative baseline. Fix: add a
  quiet-host rule to SPEC.md and re-capture the Jolt Sparse `:spin` anchor on a
  quiet host before it is used as the reference for any anchor-relative
  regression bound; or the architect fixes the anchor-relative semantics first
  (Q3). Not a code change.

- **P3 | `bench/postgraphics/p0_common.cljc:85-94` + SPEC "Gate records" | evidence | concrete fix.**
  `:deadline-misses` changes type from scalar (r5) to map (new records). Any P2
  gate tooling or the r5 baselines report (`1797249683562-p0-baselines.md`,
  engineer flag 8) that reads it as a number must branch on `map?`/read `:raw`.
  Fix: emit a schema marker (e.g. `:deadline-misses-schema 2`) or document the
  type union in the baselines report so downstream readers are unambiguous.

- **P3 | `bench/postgraphics/results/pacing-ruling/*.edn` `:environment :source-sha256` | evidence | concrete fix.**
  New records hash only the three modified drivers, omitting `p0_w2.cljc`
  (untouched). For full like-for-like provenance parity with r5, hash all four
  drivers (or explicitly record that `p0_w2.cljc` is out of the admission set).

- **P3 | `bench/postgraphics/p0_common.cljc:179-182` | evidence | concrete fix.**
  `P0_RESULTS_DIR` is string-concatenated (`(str dir bench "-" …)`), so a value
  without a trailing slash yields a mangled filename (consistent with the
  `results-dir` trailing-slash convention, but fragile). Fix: normalize with a
  trailing-slash guard or `(io/file dir …)`; document the trailing-slash
  requirement explicitly in SPEC.

No other actionable findings.

## Architect question set — Jolt absolute-bound vs anchor semantics

1. **Per-runtime or CLJS-normalized?** Are §9 `:525`/`:526` ("Warm p95 ≥ 1.5 /
   ≥ 2.0 ms") per-runtime absolute budgets, or a single budget the CLJS leg was
   sized for? Evidence: Jolt Sparse is 99.1% hash-phase (3.953 of 3.987) and
   Jolt Game 84% validation-phase (3.111 of 3.692); each dominant phase alone
   exceeds the absolute bound, so no P2 pacing/regression change can reach it.

2. **Disposition if Jolt keeps the absolute bound.** Is the Jolt leg (a)
   deferred with the gate left open (§9 "A skipped platform leaves its gate
   open"), (b) declared a known-falsified platform with a separate
   cross-runtime perf track (jing/content-hash BLAKE3 seam; Chez
   bytevector-ieee-single-ref), or (c) something else? This is a P2 scope
   decision: is the Jolt admission gate actually a pacing task or a parity/perf
   task?

3. **Anchor admissibility.** Given the anchor was captured under load 4–6
   (2.9–9.2 across rounds) with ~16% round-to-round work-p95 spread, is the
   exact p95 3.987 admissible as a quantitative anchor-relative baseline, or
   must it be re-captured on a quiet host first? (The falsification verdict is
   robust either way.)

4. **If an anchor-relative regression bound is adopted for Jolt** (instead of
   the absolute bound): what is the reference (the 3.987/3.566 anchors, or a
   quiet-host re-capture) and the threshold (W2's 1.10× from `:537`, or a
   different factor)? A 1.10× threshold is smaller than the observed 16% capture
   noise, so specify both the threshold and the required quiet-host condition.

5. **Deadline accounting as binding.** Is the corrected accounting
   (`raw = boundary-successor-misses + adjusted`, Game boundary set = 38, not
   the ruling's 21) now binding for the §9 `:545` deadline-policy pin and all P2
   comparisons, and must the scalar→map `:deadline-misses` type change carry an
   explicit schema marker?

## Ready / Not Ready

READY for the bench-ruling track merge on the code (drivers + SPEC + records);
NOT READY as a final P2 gate input for the Jolt Sparse anchor until the
architect answers Q1–Q4 and a quiet-host re-capture (or explicit ruling) fixes
the anchor's quantitative value. The engineer's Game enumeration correction is
accepted as correct.
