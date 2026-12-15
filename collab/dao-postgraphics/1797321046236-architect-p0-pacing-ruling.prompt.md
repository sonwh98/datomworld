Created-GMT: 2026-12-15 07:50:46 GMT
Created-Local: 2026-12-15 14:50:46 +0700
Coding-Agent: qwen
Session-ID: 1169c199-637a-4b4c-93f1-e8c6684fd5b5
# Task: dao-postgraphics-p0-pacing-ruling
Role: Lead System Architect
Implementers:
- Model: qwen4-max | Assigned: 2026-12-15 14:50:46 +0700 | Status: active | Rationale: Bind §9 warm-p95 pacing regime ruling and deadline-miss accounting rule before P2 comparisons

Read first:
- `/Users/sto/workspace/datomworld/docs/design/dao.postgraphics.v11.md` (§8 P0–P2, §9 verification matrix — Sparse UI admission & Heterogeneous Game admission)
- `/Users/sto/workspace/datomworld-pg-v11-p0-bench/collab/dao-postgraphics/1797249683562-p0-baselines.md`
- `/Users/sto/workspace/datomworld-pg-v11-p0-bench/collab/dao-postgraphics/1797270637869-reviewer-p0-baselines-r2.glm-5.4.findings.md`
- `/Users/sto/workspace/datomworld-pg-v11-p0-bench/bench/postgraphics/p0_common.cljc`

Read-only ruling (`plan` mode — do NOT edit any files). Issue a clear, binding Architecture Ruling answering these three questions:

1. **§9 "warm p95" pacing regime for P2 admission gates:** In Track B2 P0 baselines, CLJS `--sleep` p95 is `4.891959 ms` (Sparse UI) and `4.003042 ms` (Heterogeneous Game) due to OS timer/wakeup jitter, whereas `:spin` p95 is `1.249208 ms` and `1.717708 ms` against §9 falsifiers (`>= 1.5 ms` Sparse UI, `>= 2.0 ms` Game). Should P2 gate falsifiers evaluate **`:spin`**, **`:sleep`**, or dual-reporting with one designated normative falsifier regime (and if `:spin` is normative for CPU-cost isolation, what cadence/deadline telemetry must still be recorded)?
2. **Jolt `:sleep` coverage:** Must Jolt also capture a `:sleep` run alongside `:spin` during P2 gates, or is `:spin` sufficient (or `:sleep` informational only)?
3. **Untimed audit/GC boundary rows in deadline-miss accounting:** `glm-5.4` noted that setting the next frame's deadline before untimed audit/GC work causes every post-audit frame (19 frames) to count as a deadline miss (`p0_common.cljc:57-58`). Rule on whether deadline-miss accounting should skip/re-anchor the frame immediately following an untimed audit or forced-GC boundary.

Cite exact file paths and line numbers from `dao.postgraphics.v11.md`, `1797249683562-p0-baselines.md`, `1797270637869-reviewer-p0-baselines-r2.glm-5.4.findings.md`, and `p0_common.cljc`.

Begin your final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS Asia/Ho_Chi_Minh (+07)>
