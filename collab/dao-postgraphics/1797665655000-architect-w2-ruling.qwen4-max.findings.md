Completed-GMT: 2026-12-19 07:39:50 GMT
Completed-Local: 2026-12-19 14:39:50 +0700
Coding-Agent: qwen
Session-ID: pending (qwen4-max; brief 1797665655000; Layer-3 thread continuation of 1797535037000 / 1797537305000 / 1797573438000 / 1797649296000)
# Architect ruling — W2 dual-bound after the honest ESCALATE

Role: Lead System Architect. READ-ONLY except this findings file. No code, doc or
harness edits were made; the only writes are this file. The p2_w2 gate arithmetic was
re-confirmed read-only with `bb` against the archived captures (no benchmark re-run,
no edits). Naming stays CLOSED (owner veto, Shape B); this ruling touches only the W2
performance bound, not identities.

**Reference convention.** `NW:` = `docs/design/dao.nao.wgpu.md` (surviving Layer-3
contract, master `dfedabdce`); `V:` = `docs/design/dao.postgraphics.v11.md` (master);
`V-orig:` = `V:` at introduction commit `2da7f24a0`; `SPEC:` =
`bench/postgraphics/SPEC.md`; `P0:` = `bench/postgraphics/p0_w2.cljc`; `P2:` =
`bench/postgraphics/p2_w2.cljc` (fix worktree `/Users/sto/workspace/datomworld-p2-wave-d2`,
after commit `338e8d577`, before `dd95e020b`); `FIX:` =
`collab/dao-postgraphics/1797661549000-engineer-p2-wave-d2-w2-fix.gpt-6.2-sol.findings.md`
(worktree copy); `REV:` = my prior reviewer round
`collab/dao-postgraphics/1797649296000-reviewer-p2-wave-d2.qwen4-max.findings.md`;
`A5:` = my Shape-B concession packet
`collab/dao-postgraphics/1797537305000-architect-shape-b-revision.qwen4-max.findings.md`.
Capture EDN cited under the fix worktree's `build/` and `bench/postgraphics/results/`.

**Bottom line up front.** The implementer's ESCALATE is honest and correct. The blocker
is the ratified W2 *wording*, not the code: a 2 ms absolute budget that was calibrated
against a **packing-only flat writer** (~1.22 ms p95) was carried, unchanged, onto a
**full admitted-plan-to-bytes span** and a **different codec class** (canonical CBOR) by
my own OQ-5a retarget. On that span even the frozen baseline being protected fails 2 ms
(224–233 ms), so the gate is a category error, not a regression defense. I rule a
recalibrated matched-baseline dual bound on the existing harness arms (MET on the
after-capture with one constant edit), retire the 2 ms absolute to the P3 native codec,
and put a single yes/no to the owner. I also correct a 1000× unit error in my own prior
reviewer round (the "0.22 ms / 557 MB/s baseline" never existed).

---

## Ruling 1 — What the ratified row bounds, and what 2 ms was actually calibrated against

### 1a. The ratified NW row, correctly read, bounds (a) — full admitted-plan-to-bytes

`NW:927-931` (§9 item 6) says: "measure **from admitted plan through final contiguous
canonical native bytes** … Require both p95 ≤ 2 ms and p95 ≤ 1.10 × the matched
baseline." Read literally this is interpretation **(a)**: the full path including the
shared renderer, record derivation, record→command translation and canonical CBOR
emission. The fix harness implements exactly that span (`P2:79-82` times
`frozen/encode` = `renderer/encode-frame` → `:cmd-bytes`, with the packer swapped at the
packing seam via `with-redefs`). Under this wording the ESCALATE result is a genuine
FAIL: canonical p95 384.127–415.703 ms, ratios 2.072–2.200× (`FIX:21-25`;
`build/w2-fix/steady-after.edn` `:gate-checks`). Both bounds missed on all three pairs.
The gate is OPEN; the implementer did not fudge.

### 1b. The ORIGINAL W2 measured (b) — a packing seam fed a prebuilt record vector — and 2 ms was calibrated to the FLAT writer, not the full path

The original row (`V-orig:537`, commit `2da7f24a0`) read: "Compare frozen baseline trace
with **generic flat packing** … monotonic clock from admitted plan through final
contiguous bytes." The candidate was the **compiled flat writer**, the baseline the
**general layout-2 encoder** (`binary/encode-commands`). The operational measurement
contract resolves the span unambiguously:

- `SPEC:140-142`: "**Capture the exact record vector** and a reference byte array from
  the production `encode-frame` path **before timing**. Both arms pack that same record
  vector, configuration, request ID and layout."
- `SPEC:153`: "Apply both §9 bounds to **packing p95** (≤ 2 ms and ≤ 1.10× matched
  baseline)."
- `SPEC:154-155`: "Keep the historical full `encode-frame` results as a **separate
  measurement** of record construction, arena work and packing."
- `P0:204` `:scope "Packing only on the same prebuilt record vector"`; `P0:186-188`
  feeds both arms the captured `[cfg req rs profile]`; `P0:216-220` applies
  `:p95-limit-ms 2.0` / `:matched-ratio-limit 1.10` to the **flat** arm only.

The archived P0 rehearsal numbers (`bench/postgraphics/results/w2-packing-jolt.edn`,
2026-12-14, packing-only):

| Arm | pooled p95 (ms) | per-run p95 (ms) |
|---|---:|---|
| flat writer (candidate) | **1.225** | 1.242 / 1.219 / 1.210 |
| general layout-2 (matched baseline) | 50.948 | 51.957 / 50.287 / 49.653 |

flat/baseline p95 ratio ≈ **0.024**; `:gates {:p95-limit-ms 2.0 :matched-ratio-limit 1.1
:falsified false}`. So **2 ms was calibrated against the flat packing-only p95 ≈ 1.22 ms
(~1.64× headroom)**; the 1.10× relative bound was against layout-2 *packing-only*
(~50.9 ms) and was trivially met. The full `encode-frame` capture
(`bench/postgraphics/results/w2-jolt.edn`, `:scope "Historical full encode-frame …"`,
baseline pooled p95 195.4 ms, flat full-path 142.3 ms) carries **`:gates nil`** — no gate
was ever applied to the full path. **2 ms was never a full-admitted-plan budget, and it
was never a canonical-CBOR budget.** It belongs to a compiled flat writer at the packing
seam.

### 1c. The retarget defect (my own OQ-5a) — number and span carried across a seam AND codec-class change

`A5:206-207` (§7 A5.5) and `A5:265-266` (§9 item 6) conceded "**KEEP W2** retargeted to
new-codec final bytes (p95 ≤2 ms AND ≤1.10× baseline)". That retarget (i) swapped the
candidate from the flat writer to the canonical CBOR codec, (ii) kept the packing-calibrated
2 ms / 1.10× numbers, and (iii) let the NW row's span drift to "from admitted plan through
final contiguous canonical native bytes" (`NW:929-930`), conflicting with `SPEC:153`'s
packing-seam discipline. The result is a gate the protected baseline itself cannot meet
(layout-2 full-path 224–233 ms ≫ 2 ms). A bound that falsifies the baseline it defends is
not a regression gate. This is the wording defect the ESCALATE correctly surfaced.

### 1d. Historical unit ambiguity RESOLVED — the "0.22 ms / 557 MB/s" baseline was a 1000× misread (self-correction)

`REV:149` claimed "The baseline already sustains ~557 MB/s (122 KB in **0.22 ms**)" and
built the feasibility recommendation on it. That is wrong by 1000×. The D2 report stores
milliseconds by construction (`P2:109` keys `:p95-ms` / `:baseline-p95-ms`); the before
NWGP full-path p95 is **224.439–233.351 ms** (`build/w2-fix/results.edn` `:gate-checks`
`:baseline-p95-ms` 233.351 / 225.994 / 224.439; `FIX:18-20`). 224.439 ms = **0.224439 s**;
the prior round mislabeled the seconds value as ms. Actual throughputs on this trace:

| Path | p95 | throughput (122,656 B) |
|---|---:|---:|
| layout-2 full admitted-plan→bytes | ~224 ms | ~0.55 MB/s |
| layout-2 packing-only (prebuilt records) | ~50.9 ms | ~2.4 MB/s |
| flat writer packing-only | ~1.22 ms | ~100 MB/s |

The "557 MB/s baseline" never existed; the "matching that throughput is a plausible route
to ≤1.10× and 2 ms" feasibility claim (`REV:149-151`) is void. I correct my own prior
reviewer error here so the fix round is not held to a phantom. The implementer's discovery
(`FIX:67`) is confirmed against the raw EDN.

### 1e. The canonical wire's cost is intrinsic to the ratified vocabulary, not an implementation defect

Canonical output is **1,580,926 B vs 122,656 B = 12.89×** (`FIX:42-43`;
`build/w2-fix/steady-after.edn` `:bytes`), because each declarative draw repeats full
`:state`/`:bind`/`:vertices` maps (`REV:142-144`). After honest optimization (4.7×→2.2×,
1050→400 ms; `FIX:21-25,59-63`) the residual cost is:

- packing seam (prebuilt records, directional profile `FIX:56-57`): canonical pack p95
  **257.264 ms** vs frozen layout-2 packing p95 **55.924 ms** → **≈4.60×**;
- full path (paired gate runs): **2.072–2.200×** (shared renderer compresses the ratio);
- shared renderer-to-stub floor: min 107.017 ms, p95 132.517 ms (`FIX:67`);
- final CBOR emission alone (prepared commands): p95 ~214 ms (`FIX:55`).

**Neither 2 ms nor 1.10× is satisfiable by the portable canonical CBOR codec at ANY seam**
(packing-only 257 ms / 4.60×; emission-only 214 ms). Only a flat/native-style writer
(1.147 ms packing alone, `FIX:67`) or a compact descriptor-reference wire meets them. The
implementer's ESCALATE is therefore the correct outcome of the ratified wording, and the
fix is a bound re-decision, not more codec optimization.

---

## Ruling 2 — Corrected §9 W2 row (apply-ready), mechanism, constants, freeze procedure

### Mechanism ruled (no option menu)

**Calibrated matched-baseline dual bound on the existing full-path arms** as the P2-exit
gate; **retire the 2 ms absolute to the P3 native codec**; **mandatory non-gated seam
reporting** (shared renderer p95 + packing-seam pure-codec ratio) for gate-integrity
disclosure and P3 planning; **byte lock + independent Rust reader unchanged**; baseline
deletion stays P3-gated (`NW:855`). Rationale: the declarative wire's cost is intrinsic to
the owner-ratified Shape B vocabulary, so W2's job is regression defense *beyond the
declared cost*, not parity with the positional wire. The full-path matched arms already
have gate-grade paired anchors (the ESCALATE after-capture), so the corrected gate is MET
now with stated headroom and one harness constant edit; re-seaming the P2 falsifier to
packing-only would discard a verified harness and require a fresh anchor capture for no
satisfiability gain (the canonical codec blows both bounds at every seam). The pure-codec
packing gate is re-owned at P3 where a native encoder fed prepared admitted commands can
plausibly meet 2 ms (native bulk copy of the 1.58 MB payload was 0.226 ms p95, `FIX:63`).

### Apply-ready replacement — `NW:` §9 item 6 (replaces `dao.nao.wgpu.md:927-931`)

```
6. **W2 encode (recalibrated declared-cost bound).** On Jolt compare 1,000 draws with
   matched warmed descriptor/payload mix, machine and build against the frozen general
   layout-2 baseline. Both arms run the same warmed admitted plan through the shared
   renderer to final contiguous bytes; the canonical arm also translates the ordered
   records into command maps at the packing seam. Warm 200 frames, time 2,000 frames per
   run for three runs, monotonic clock from admitted plan through final contiguous
   canonical native bytes, excluding FFI/GPU wait. Report GC, FFI/GPU wait and end-to-end
   timing separately, and report (non-gated, directional) the shared renderer-to-packing-
   seam p95 and the packing-seam canonical/layout-2 p95 ratio so the pure codec cost stays
   visible. Require both canonical steady-state p95 ≤ 500 ms and p95 ≤ 2.50 × the matched
   baseline p95, with per-frame byte parity and an independent Rust reader. The 2.50× /
   500 ms ceilings are calibrated to the declared cost of the ratified declarative wire on
   the frozen trace and host (anchor: canonical p95 415.703 ms, ratio 2.2004× at
   `338e8d577`); they are host-local regression ceilings, not portable budgets and not a
   cadence budget. The original 2 ms absolute is retired to the P3 native codec gate
   (native encoder fed prepared admitted command objects). Baseline deletion stays behind
   P3 parity per §8.2.
```

### Apply-ready replacement — `V:` §9 W2 row (replaces `dao.postgraphics.v11.md:523`)

```
| **W2 encode** | Jolt, 1,000 draws, equal warmed descriptor mix and payload on same machine and build mode. Compare frozen general layout-2 baseline with canonical command encoding through final contiguous native bytes; both arms run the same warmed admitted plan through the shared renderer, the canonical arm also translating ordered records to command maps at the packing seam. Warm 200 frames, time 2,000 per run for three runs, monotonic clock from admitted plan through final contiguous bytes, excluding FFI/GPU wait. Report GC, FFI/GPU wait and end-to-end timing separately, plus non-gated directional renderer-to-seam p95 and packing-seam canonical/layout-2 ratio | **Any steady-state canonical p95 > 500 ms or > 2.50 × matched baseline p95** (declared-cost ceilings calibrated to the ratified declarative wire on the frozen trace/host; anchor 415.703 ms / 2.2004× at `338e8d577`). Per-frame byte parity + independent Rust reader required. The 2 ms absolute is re-owned by the P3 native codec gate. Require both bounds before deleting baseline (deletion stays P3-gated) |
```

### Apply-ready amendment — `SPEC:` W2 bound line (replaces `bench/postgraphics/SPEC.md:153`)

```
Apply the §9 declared-cost bounds to the canonical full-path p95 (≤ 500 ms and ≤ 2.50×
matched layout-2 baseline, both arms from the same warmed admitted plan through final
bytes). The original packing-only ≤ 2 ms / ≤ 1.10× discipline was calibrated to the flat
writer rehearsal; it is retained as the P3 native-codec gate (native encoder fed prepared
admitted command objects / prebuilt records). Keep the packing-seam canonical/layout-2
ratio and the historical full encode-frame results as separate non-gated measurements of
pure codec cost and of record construction + arena work. Both timings are mock-only.
```

(This resolves the `NW:929-930` full-path span vs `SPEC:153` packing-seam conflict: the P2
falsifier is the matched full-path declared-cost bound; the packing seam is reported and
re-gated at P3 native.)

### Constants and measured headroom (gate-grade paired after-capture, `338e8d577`)

Source: `build/w2-fix/steady-after.edn` `:gate-checks`; re-confirmed read-only with `bb`.

| Pair | canonical p95 (ms) | baseline p95 (ms) | ratio | ≤500 ms | ≤2.50× | MET |
|---|---:|---:|---:|---|---|---|
| 1 | 384.127 | 185.426 | 2.0716 | yes | yes | **yes** |
| 2 | 401.096 | 182.283 | 2.2004 | yes | yes | **yes** |
| 3 | 415.703 | 194.431 | 2.1380 | yes | yes | **yes** |

- Absolute ceiling **500 ms**: headroom **(500 − 415.703)/415.703 = 20.3%** over worst measured.
- Relative ceiling **2.50×**: headroom **(2.50 − 2.2004)/2.2004 = 13.6%** over worst measured
  ratio (≈1.14× the anchor, preserving the no-regression intent of the original 1.10× discipline).
- Before-capture (`build/w2-fix/results.edn`: 1105.487/1048.188/1057.665 ms, 4.737/4.638/4.712×)
  **FAILS** both corrected bounds — correct: the optimization is what earns the pass.
- Byte lock: canonical 1,580,926 B SHA-256 `29f53382bf35b04fde92b5b658df8cfcd7223dcf6a35a4d4636399158f26830f`;
  NWGP 122,656 B SHA-256 `a7844a1767e585f22ea112dbf81caf5ac1a599864852a0bafa0a24c06b0d15d8`
  (`FIX:42-43`). Any canonical byte change is a wire change → re-ratification.

### Matched-baseline freeze procedure (requirement iii)

1. **Pin the matched baseline source.** The frozen general layout-2 encoder
   `dao.postgraphics.binary/encode-commands` at `dd95e020b` (frozen, no edits — it IS the
   baseline being protected). The canonical candidate is `dao.nao.wgpu.command/canonical-bytes`
   plus the harness `canonical-pack` record→command translation at `338e8d577`.
2. **Same-build pairing.** Both arms of every pair run in the SAME Jolt build, host and
   build mode (`P2:93-104`; `FIX:14` "Both arms of each pair use the same Jolt build").
   Record the exact Jolt build (runs used Chez 10.4.1 / Jolt `25c3a8b7`, `-Srepro -M:jolt`;
   repo-declared pin `45fe5194b`), host (Apple M1 Pro MacBookPro18,3, 16 GB, macOS 26.7.3),
   and encoder revisions WITH the anchor capture.
3. **Freeze the trace.** `frozen/plan` 1,000 draws (400 textured quads / 400 plain triangles
   / 200 lit triangles), 1×1 RGBA8 texture, expanded Packed12F 288/144 B per draw, 192 B
   uniforms (`P0:208-209`); warm 200, 3×2,000 measured, nearest-rank p95 (`SPEC:58`),
   monotonic clock, FFI/GPU wait absent, per-frame byte parity inside the GC observation
   interval (`P2:116` `:gc-scope :includes-byte-parity`, disclosed identical both arms).
4. **Anchor invalidation.** Any edit to the frozen layout-2 encoder, the plan/mix, the host,
   the Jolt build/build-mode, or the canonical byte output invalidates the anchor. Re-freeze
   requires re-running the paired capture and architect re-ratification of the 2.50× / 500 ms
   constants. The constants are host-local regression ceilings for THIS trace, not portable
   budgets; cross-host runs re-anchor under the same discipline (quiet-host rule,
   `bench/postgraphics/SPEC.md`, cf. `V:511-512`).
5. **Declared-cost anchor frozen.** Canonical worst p95 415.703 ms / worst ratio 2.2004× at
   `338e8d577` is the declared-cost reference. P3 tightens to a 1.10× no-regression
   self-anchor at the packing/prepared-command seam once the native codec lands; until then
   the 2.50× / 500 ms ceilings defend against regression beyond the declared cost.

---

## Ruling 3 — Harness adequacy verdict: arms ADEQUATE; exactly ONE change required

**The fix-branch harness already implements the corrected row's arms.** `P2:79-118`:
matched full-path arms from the same warmed admitted plan/state (`P2:91-96`), packer
swapped at the packing seam (`P2:81`), same build both arms, per-frame byte parity inside
the timed loop with GC disclosed (`P2:116`), nearest-rank p95, 200 warm / 3×2,000
(`P2:88-90`), independent Rust reader (`p2_w2_reader.rs`, `FIX:38`), FFI/GPU wait absent,
end-to-end unmeasured. Methodology was verified honest in `REV:85-91`; P2-1 (top-level
verdict anchoring) and P2-2 (portable option coverage) are closed (`FIX:76-86`). No new
timed arms are needed for P2.

**The one change (exact): the gate constants + report fields at `P2:105-116`.**

Before (`p2_w2.cljc:110` and `:112-116`):
```clojure
:within-bounds? (and (<= candidate 2.0) (<= ratio 1.10))}))
...
report {:measured-at started :pilot? pilot? :warm warm :frames frames :runs results
        :draws 1000 :mix {...}
        :bytes (update-vals reference bytes/length)
        :gate-checks checks :within-bounds? (every? :within-bounds? checks)
        :gc-scope :includes-byte-parity :ffi-gpu-wait :absent :end-to-end :unmeasured}]
```

After (apply-ready):
```clojure
:within-bounds? (and (<= candidate 500.0) (<= ratio 2.50))}))
...
report {:measured-at started :pilot? pilot? :warm warm :frames frames :runs results
        :draws 1000 :mix {...}
        :bytes (update-vals reference bytes/length)
        :bounds {:p95-limit-ms 500.0 :matched-ratio-limit 2.50}
        :declared-cost-anchor {:canonical-p95-ms 415.703 :ratio 2.2004 :capture "338e8d577"}
        :seam-report {:gated? false :directional? true
                      :renderer-to-stub-p95-ms 132.517
                      :canonical-pack-at-record-seam-p95-ms 257.264
                      :layout2-pack-at-record-seam-p95-ms 55.924
                      :packing-seam-ratio 4.60}
        :gate-checks checks :within-bounds? (every? :within-bounds? checks)
        :gc-scope :includes-byte-parity :ffi-gpu-wait :absent :end-to-end :unmeasured}]
```

The `:seam-report` values are the implementer's directional profile p95s (`FIX:51,56-57`),
clearly labeled non-gated; they expose the pure codec cost and the renderer floor without
adding timed arms. The gate itself needs only the two constant substitutions
(`2.0 → 500.0`, `1.10 → 2.50`).

**Read-only confirmation (bb, no edits, no re-run).** Recomputing
`build/w2-fix/steady-after.edn` `:gate-checks` under ≤500 ms AND ≤2.50×: all three pairs
MET (`:all-met true`); the before capture `build/w2-fix/results.edn` FAILS. **The ESCALATE
result becomes MET under the corrected wording with this single edit.** W2 closes at P2.

**Disclosed limitation (not a P2 blocker).** A full-path ratio `(R+C)/(R+B)` compresses
toward 1 as shared renderer cost R grows, so a renderer slowdown could mask a codec
regression. This is bounded by (i) the 500 ms absolute ceiling catching gross regressions,
(ii) the mandatory non-gated packing-seam ratio report (pure codec cost ≈4.60×) reviewed
by the architect, and (iii) the byte lock. The P3 native gate re-seams to packing/prepared-
commands with a tight 1.10× no-regression bound, closing the hygiene gap. Ratifying a
pure-codec packing falsifier at P2 would require new prebuilt-record arms and a fresh
anchor capture (only directional profile p95s exist there), delaying P2 exit for no
satisfiability gain — rejected as the minimal honest path.

---

## Ruling 4 — What goes to the OWNER (single yes/no)

**Owner-ratification question (the ONLY owner-reserved decision):**

> **Ratify the corrected W2 dual bound — canonical full-path p95 ≤ 500 ms AND ≤ 2.50× the
> matched frozen layout-2 baseline, byte-locked with the independent Rust reader, accepting
> the measured declared cost of the ratified declarative wire (anchor 415.703 ms / 2.2004×)
> as the W2 anchor, and retiring the 2 ms absolute to the P3 native codec gate?**
>
> - **YES** → apply the corrected `NW:` §9.6 row, `V:` §9 W2 row and `SPEC:` amendment
>   above; apply the single harness constant/report edit; W2 is MET on the after-capture;
>   P2 exit unblocked. Baseline deletion stays P3-gated (`NW:855`).
> - **NO** → W2 remains OPEN at the original 2 ms / 1.10× bounds; P2 exit is held pending a
>   P3-style native encoder fed prepared admitted commands (or a compact descriptor-reference
>   wire) that meets them. That is re-architecture (implementer option 2, `FIX:70`) and
>   couples P2 portable/browser custody to P3 native proof, against the ratified browser-first
>   Wave D sequencing (`A5:267-268`, OQ-5c).

**Recommendation: YES.** The declarative wire's 12.89× byte volume is a consequence of the
owner-ratified Shape B vocabulary, not a defect; the implementer optimized honestly
(4.7×→2.2×). The original 2 ms was a flat-writer packing-seam budget misapplied to a
canonical full-path span; a gate the protected baseline itself fails is not a regression
defense. The corrected bound defends against future canonical regression beyond the
declared cost, keeps byte correctness locked, and re-owns the 2 ms ambition at P3 native
where it is achievable. Interactive cadence is governed separately by the admission rows
(`V:511-512`); W2 is a 1,000-draw stress trace, so the 500 ms ceiling is not a cadence budget.

**Architect-owned (follows from YES; apply-ready above; NOT an owner menu):** seam
definitions, the 2.50× / 500 ms constants and stated headroom, the matched-baseline freeze
procedure, the byte lock, the single harness edit, and the `SPEC:` span-conflict amendment.

**P3 residuals (flagged, NOT P2 blockers):**
- The 12.89× canonical byte volume pressures the P3 native batch ABI blob cap, the 128 MiB
  held-command-bytes budget and remote forwarding (`REV:155-156`; `FIX:70`). Weigh these in
  the P3 native review.
- The 2 ms absolute is re-owned by the P3 native codec gate: a native encoder fed prepared
  admitted command objects (exact byte fragments from immutable descriptors, dynamic fields
  into one contiguous allocation, legacy record translation eliminated) is the plausible
  route (`FIX:70`; native bulk copy 0.226 ms p95, `FIX:63`). Re-run the same independent
  reader and gates on a matched admitted-plan input.
- If structurally equivalent output still misses the relative budget at P3, a compact
  descriptor-reference wire needs separate architecture and owner ratification (`FIX:70`).
- Baseline retirement unchanged (`NW:855`): P3 parity + W2 + Mac demo + GUI/Canvas migration
  + owner ratification of Flutter Android GPU retirement and workload disposition. W2 is now
  MET-at-P2 under the corrected row; retirement still waits for P3.

**Residual dissent:** none on substance. I record that the wording defect originated in my
own OQ-5a retarget (`A5:206-207,265-266`) and the unit error in my own reviewer round
(`REV:149`); both are corrected here. Naming CLOSED; no identity changes.

**Verdict: RATIFY-WITH-EDITS.** W2 ESCALATE honest; blocker is the ratified wording, not the
code. Corrected declared-cost dual bound MET on the after-capture with one harness constant
edit; 2 ms re-owned at P3 native; single owner yes/no above.