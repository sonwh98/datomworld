Created-GMT: 2026-12-14 17:40:53 GMT
Created-Local: 2026-12-15 00:40:53 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: 01a27594-8330-72c3-b786-303f96e4368d
# Task: p0-baselines-r5
Role: DaoGUI and Postgraphics Frontend Engineer
Implementers:
- Model: qwen4-max | Assigned: 2026-12-14 19:01:23 +07 | Status: active | Rationale: Track B2 P0 admission and flat W2 packing baseline measurements in isolated worktree
- Status-Event: 2026-12-14 20:33:00 +07 | Model: qwen4-max | Status: timed-out | Rationale: Aborted twice on --max-wall-time (30m and 45m)
- Model: gpt-6.2-sol | Assigned: 2026-12-14 20:48:41 +07 | Status: active | Rationale: Complete Flat W2 packing rehearsal on Jolt, lint bench/postgraphics, and compile p0-baselines.md
- Status-Event: 2026-12-14 21:16:03 +07 | Model: gpt-6.2-sol | Status: failed | Rationale: Codex CLI hit usage limit until 11:32 PM
- Model: qwen4-max | Assigned: 2026-12-14 21:16:03 +07 | Status: active | Rationale: Fresh session compiled p0-baselines.md (blocked on shell execution)
- Model: gpt-6.2-sol | Assigned: 2026-12-15 00:18:10 +07 | Status: active | Rationale: Reconcile glm-5.4 review findings (P1 + P2-1..P2-6) on Track B2 drivers, re-run affected measurements, and update p0-baselines.md

Completed-GMT: 2026-12-14 17:40:53 GMT
Completed-Local: 2026-12-15 00:40:53 Asia/Ho_Chi_Minh

Reconciled P1 and P2-1 through P2-6 in `collab/dao-postgraphics/1797249683562-p0-baselines.md`.

| Admission p95 | CLJS spin | CLJS sleep | Jolt spin |
|---|---:|---:|---:|
| Sparse UI, < 1.5 ms | 1.249208 ms (pass) | 4.891959 ms (falsified) | 4.227000 ms (historical, falsified) |
| Heterogeneous Game, < 2.0 ms | 1.717708 ms (pass) | 4.003042 ms (falsified) | 3.566000 ms (rerun, falsified) |

All three Game reruns passed 100/100 retention checks, 10,001/10,001 published-topology identity checks, and 20/20 deferred digest comparisons. CLJS frame 10,000 reported 66,930,855 ArrayBuffer bytes alongside V8 used heap.

| Jolt W2 scope | Baseline p50 / p95 / p99 | Flat p50 / p95 / p99 | p95 ratio |
|---|---:|---:|---:|
| Validated packing only | 47.808 / 50.948 / 57.237 ms | 1.146 / 1.225 / 1.279 ms | 0.024044× |
| Historical full `encode-frame` | 162.961 / 195.388 / 218.688 ms | 115.643 / 142.258 / 159.769 ms | 0.728080× |

Packing-only passes both §9 bounds (`≤ 2 ms` and `≤ 1.10×`) across all three runs and pooled; Chez `bytevector=?` verified 6,000/6,000 timed outputs per arm. `results/env.log` redacted of all PII/hardware IDs; `clj -M:kondo --lint` passed in 450 ms (and independently verified by Orchestrator in 587 ms) with 0 errors, 0 warnings; zero changes to `src/`, `deps.edn`, or `bb.edn`.
