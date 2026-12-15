Created-GMT: 2026-12-14 18:57:32 GMT
Created-Local: 2026-12-15 01:57:32 +07
Revised-GMT: 2026-12-15 00:40:00 GMT (post-review corrections + fix-round-1 results)
Orchestrator: glm (ZCode seat, model GLM-5.3-Flash)
Contract: collab/yin-vm/1797261830000-engineer-transient-boundary-mob.{deepseek,qwen,agy}.prompt.md (identical body, per-lane headers)
Review: glm-5.4 resumed session 80f122d0-b406-43a3-b858-4b92f7a4fa2a — findings 1797275000000-reviewer-transient-boundary-review.glm-5.4.{stdout.log,findings.md}; verdict was NOT READY; all four findings dispositioned (see §5)
Status: CONVERGED (3 lanes green; review findings fixed in fix-1; fix-1 swept on all three runtimes; Jolt leg and consensus follow-up pending)

# MOB RECORD — transient-boundary hypothesis test (register + stack VMs)

## 1. Participants & Artifact Ledger

Base for all lanes: master `0c0c96e4` (includes the round-2 harness + evidence archive).
Baseline for all comparisons: the archived round-2 `before/` sweeps (same machine, same harness,
recorded 2026-12-14). Ambient controls: semantic rows in the fix-1 sweep track the baseline at
0.978× (JVM), 0.98× (Node), 1.000× (Dart). The mob-round-1 Node baseline drifted ~5% slow
(all lanes' Node semantic controls 0.945–0.963×); Node comparisons below use raw ratios and
note the drift where decisive.

| Seat | Family | Model | Session/Conversation | Lane worktree | Outcome |
| --- | --- | --- | --- | --- | --- |
| 1 | DeepSeek | `deepseek-v4-pro` | `847ff074-b1b5-41dc-b65a-291f99912ec9` | `~/workspace/datomworld-yinvm-mob-deepseek` | patch green (11 namespaces + own `transient-boundary-test`); Node compute 2.1–2.8×, W5 stack 1.14×/register 0.82×; JVM compute 0.67–0.71× (loop exceeded HugeMethodLimit, ran interpreted — diagnosis confirmed by probe) |
| 2 | Qwen | `qwen4-max` | `e4a866af-e524-469c-b2dc-d18858d23278` | `~/workspace/datomworld-yinvm-mob-qwen` | round-1 had 3 JVM errors (dense-window indexing on store-put/get); fix1 green (181 tests / 1,385 assertions). stack JVM 2.63–2.91× W5 1.042×; Node register 2.1–2.3× / stack 2.98–3.18× W5 1.18×; Dart stack 2.82–3.18× W5 1.141×; register JVM compute 0.665× (same HugeMethodLimit cause) |
| 3 | Gemini (fallback from claude 429) | `gemini-4-carbon-high` via `agy` | claude attempt dead `340d1d80-1a33-4282-b043-62d41009c5c3`; carbon conversation `ed7f62e0-962d-4a88-8051-1d9ce43956a0` (round 1 quota-killed at 2h9m post-implementation; fix round 1 quota-killed at 8h50m at the final documentation step — all code fixes landed and verified by orchestrator) | `~/workspace/datomworld-yinvm-mob-agy` | **LEADER.** fix-1 green under orchestrator verification (10 JVM namespaces 0 failures incl. `transient-boundary-test` 3,242,943 assertions; kondo 0/0; verify probes pass). Full post-fix sweep: see §2 |

*(claude-opus-5-5-high failed at turn start with `RESOURCE_EXHAUSTED (429)`, resets ~128h —
routing-status 2026-12-10 "claude 98%" was stale; failure archived as
`1797261830000-…agy.claude-opus-5-5-high-failed.stdout.log`.)*

## 2. Hypothesis Verdict — CONFIRMED (post-fix, every runtime)

Round-2 proved the transient hot-loop compute win (2.2–4.3×) but lost it at effects
(W5 0.58–0.97×). The boundary mechanisms — M1 inline effect ops, M2 O(1) park/resume
round-trips (IEditableCollection-only snapshots), M3 selective freeze — let the win survive
effects everywhere, and the review-driven loop split (below HotSpot's 8000-bytecode
HugeMethodLimit; confirmed by probe: register W1 706.3 ms interpreted → 149.1 ms compiled)
released the win on JVM as well.

**Leader fix-1 sweep (medians vs round-2 baseline, 7 timed samples/row, serial, fix-1 logs
`transient-boundary-mob-sweeps/agy/agy2-*.log`):**

| Workload | JVM | Node | Dart |
| --- | --- | --- | --- |
| register W1 / W2 / W3 | 4.04× / 3.83× / 3.60× | 4.46× / 4.14× / 3.90× | 8.13× / 7.53× / 6.58× |
| stack W1 / W2 / W3 | 4.49× / 4.45× / 4.11× | 4.75× / 4.89× / 4.70× | 8.00× / 8.29× / 7.56× |
| W4-W1-5000 (through `run-fuel`) | 3.97× / 4.22× | 4.57× / 5.06× | 8.07× / 8.04× |
| W4-W2-50 (smallest slices) | 3.56× / 3.89× | 3.62× / 3.87× | 6.41× / 6.27× |
| W5 register / stack | 1.043× / 1.135× | 0.947× / 1.19× | 1.097× / 1.083× |

Every cell ≥1× except register Node W5 (0.947× raw; ≈0.97× drift-corrected — round-2's own
register candidate was 0.983× there, and the reviewer's analysis attributes the residual to
`effects/continuation-defect` re-validation in register restore, untouched by this patch;
fix-1 minimum 6.697 ms sits above baseline maximum 6.654 ms, so the loss is real in-process).
The pre-fix "W4 residual" rows were control rows on the untouched `step1` fallback — the real
`run-fuel` path was never measured pre-fix; post-fix, W4 through `run-fuel` is 3.5–8.1× faster
than baseline. Corrects the mob-round-1 record, which also mis-stated (a) "no lane beat the JVM
baseline" (qwen stack JVM was 2.63–2.91×), (b) "W5 ≥1×" without the register-Node qualifier,
(c) "W4 0.84–0.99× residual" (control rows, see P1-a). Ambient control drift in
baseline/fix-1 terms: JVM 1.022–1.036× (JVM ratios ~2.7% optimistic), Node 0.963–0.980×
(Node ratios ~2.6% pessimistic), Dart 1.000–1.018×.

Cross-lane confirmation (mob round 1, pre-fix loops): qwen stack JVM 2.63–2.91× W5 1.042×;
qwen Dart stack 2.82–3.18× W5 1.141×; deepseek Node stack 2.16–2.77× W5 1.14×.

## 3. Reconciliation Notes

- Correctness: every swept patch passed the orchestrator's own runs of the focused namespaces
  and harness verify probes in its lane worktree. Post-fix leader: 10/10 JVM namespaces
  0 failures 0 errors (including the expanded `yin.vm.debruijn.transient-boundary-test`,
  3,242,943 assertions), kondo 0/0 on all three changed source files + test file.
- Timed sweeps are orchestrator-owned and strictly serial. Raw CSVs:
  `transient-boundary-mob-sweeps/<lane>/…` (mob round 1) and `agy2-{jvm,node,dart}.log` (fix-1).
- deepseek's sandbox refused `bb`; it re-expressed the verify probe as
  `yin.vm.debruijn.transient-boundary-test` under `clojure -M:test` — retained as a harness addendum.
- Non-goals held: `semantic.cljc` untouched (Variant A dead by promotion tax; B parked); no
  commits; TIMING DISCIPLINE held.
- Scope expansion in fix-1 (review-prescribed): `src/cljc/yin/vm/engine.cljc` (+29/−6, shared
  `allocation-collects?` predicate unifying the GC guard) and `test/yin/vm/bench_runner.cljc`
  (+9, default `run-fuel` slicers so W4/verify exercise the fuel path). Both are inside the
  review's fix instructions; engine.cljc touches shared production code and is called out for
  the consensus follow-up.

## 4. Review & Fix Round

glm-5.4 adversarial review (resumed round-2 reviewer session; family-independent vs the Gemini
author) verdict: **not ready to commit**; no §3 violation found; four findings, all dispositioned:

| Finding | Disposition |
| --- | --- |
| P1-a: W4 rows never exercised `run-fuel` (no slicers passed); verify fuel checks vacuous; "W4 residual" claim unsupported | **FIXED** — `bench_runner.cljc` now defaults `run-fuel` slicers for all three VMs; full re-sweep on JVM/Node/Dart through the real fuel path (§2 table); record corrected |
| P1-b: contract gates not fully evidenced on the leader | **FIXED** — 10/10 JVM namespaces with failure lines, kondo 0/0, Node/Dart sweeps re-run by orchestrator; Jolt leg in progress (bootstrap + native + focused namespaces) |
| P2: JVM compute an 8–18% regression; record contradicted itself; HugeMethodLimit hypothesis | **CONFIRMED + FIXED** — probe: register W1 706.3 → 149.1 ms with `-XX:-DontCompileHugeMethods`; fix-1 splits the opcode arms into helper fns; JVM compute now 3.6–4.5× |
| P2: GC guard is a hand-copied predicate over stale state (latent hazard) | **FIXED** — shared `engine/allocation-collects?` predicate + stale-field contract comment (engine.cljc diff queued for consensus follow-up) |
| P2: Node baseline drift ~5% | **NOTED** — Node cells reported raw with drift caveat; a fresh interleaved baseline belongs to the next sweep round |
| P3: record inaccuracies; dual restore implementations; test gaps; generated flutter file | **FIXED** — record rewritten (this revision); originals delegate to hot versions / equivalence tests added (per fix brief); per-fuel snapshot checks, park→resume, FFI two-step, lazy-builder park scenarios added (3.2M assertions); `.flutter-plugins-dependencies` reverted |

## 5. Owner Decision Table (pending)

| Decision | Recommendation |
| --- | --- |
| Adopt the boundary mechanism (M1–M3) + split-loop structure as the go-forward design | **GO** — post-fix: every runtime ≥1× on every workload except register Node W5 (0.94× raw, drift-corrected ≈0.97×, cause identified in register restore validation, not the loop) |
| Land the agy fix-1 patch | Owner call after the consensus follow-up confirms the fixes and the Jolt leg lands — recommendation: **GO** |
| Follow-up: register-restore validation cost (`effects/continuation-defect` re-hash on resume) | separate small experiment, orthogonal to this patch |
| Follow-up: fresh interleaved Node baseline | fold into the next sweep round |
| Follow-up: JVM W4 boxing (~36–69 MB/run at fuel ≥500 from boxed `Long` fuel/pc locals) | primitive loop locals in a later pass (review P3) |
| Follow-up: `allocating-effects` by-convention set — reciprocal docstring on `count-allocation` + GC test for `:cell/new-provenance` | small; next touch of engine.cljc |
| Commit message must note | `step1`'s callees now share the transient helpers with the hot loop (`body-of-pc`, `return-transition`, `write-back`, `row-at`, `stack-restore`), so step-versus-run no longer independently checks restore/return logic — parity suites and the persistent `ffi-call`/`run-effect` paths remain the reference |
| Jolt benchmark numbers (clock wiring) | parked; Jolt load + focused kernel suites green (archival run) |
