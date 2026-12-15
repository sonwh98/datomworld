Created-GMT: 2026-12-14 17:18:10 GMT
Created-Local: 2026-12-15 00:18:10 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: p0-baselines-r5
Role: DaoGUI and Postgraphics Frontend Engineer
Implementers:
- Model: qwen4-max | Assigned: 2026-12-14 19:01:23 +07 | Status: active | Rationale: Track B2 P0 admission and flat W2 packing baseline measurements in isolated worktree
- Status-Event: 2026-12-14 20:33:00 +07 | Model: qwen4-max | Status: timed-out | Rationale: Aborted twice on --max-wall-time (30m and 45m)
- Model: gpt-6.2-sol | Assigned: 2026-12-14 20:48:41 +07 | Status: active | Rationale: Complete Flat W2 packing rehearsal on Jolt, lint bench/postgraphics, and compile p0-baselines.md
- Status-Event: 2026-12-14 21:16:03 +07 | Model: gpt-6.2-sol | Status: failed | Rationale: Codex CLI hit usage limit until 11:32 PM
- Model: qwen4-max | Assigned: 2026-12-14 21:16:03 +07 | Status: active | Rationale: Fresh session compiled p0-baselines.md (blocked on shell execution)
- Model: gpt-6.2-sol | Assigned: 2026-12-15 00:18:10 +07 | Status: active | Rationale: Reconcile glm-5.4 review findings (P1 + P2-1..P2-6) on Track B2 drivers, re-run affected measurements, and update p0-baselines.md

Reconcile all actionable findings from `glm-5.4`'s cross-family review (`collab/dao-postgraphics/1797262379640-reviewer-p0-baselines.glm-5.4.findings.md`) in `/Users/sto/workspace/datomworld-pg-v11-p0-bench`.

Read first:
- `collab/dao-postgraphics/1797262379640-reviewer-p0-baselines.glm-5.4.findings.md`
- `collab/dao-postgraphics/1797249683562-p0-baselines.md`
- `bench/postgraphics/p0_common.cljc`
- `bench/postgraphics/p0_sparse.cljc`
- `bench/postgraphics/p0_game.cljc`
- `bench/postgraphics/p0_w2.cljc`

Reconcile every P1 and P2 finding cleanly (do NOT modify `src/`, `deps.edn`, `bb.edn`, or commit):

1. **P1 (Spin vs. Sleep pacing + `results/initial/` & `results/game-overlap/` disclosure)**:
   - Add an explicit `:pacing` mode (`:spin` vs `:sleep`) and `:measured-at` timestamp to `bench/postgraphics/p0_common.cljc`.
   - Rebuild CLJS release bundles (`sparse` and `game`) from `bench/postgraphics/`, run a `:sleep`-only CLJS pass for both Sparse UI and Heterogeneous Game (note: alongside the `:spin` pass already captured, or re-run `:spin` too if `p0_common.cljc` changed — keep each run's exact `:pacing` and `:measured-at` in its `.edn`/`.log`), and explicitly disclose both spin-paced and sleep-paced regimes in `1797249683562-p0-baselines.md` and mark `results/initial/` and `results/game-overlap/` as superseded.
2. **P2-4 (CLJS `arrayBuffers` in `force-live!`)**:
   - Update CLJS `force-live!` in `bench/postgraphics/p0_common.cljc` so it reports both `used_heap_size` AND `arrayBuffers` (`(.-arrayBuffers (.memoryUsage js/process))`, returning `{:heap-bytes ... :array-buffers-bytes ... :total-bytes ...}` or total bytes + breakdown) so the 66.56 MB retained typed arrays are never omitted! (The new CLJS runs from item 1 will capture this directly.)
3. **P2-1 (`p0_game.cljc` deferred independent digest & structural identity guard)**:
   - Fix `audit!` in `bench/postgraphics/p0_game.cljc`: store the lazy digest in the pin at retention time, and at a later audit frame after subsequent scratch reuse, recompute the full canonical digest independently from the retained byte snapshot and assert equality.
   - Replace the constant `scene` topology hash guard with a real check verifying that the published topology reference/identity is unchanged and no per-entity topology allocation/rebuild occurred on the motion path.
   - Re-run CLJS `game` (and Jolt `game` if feasible/fast, or note clearly if only CLJS re-ran with the fixed audit — wait: Jolt `game` is 10,000 frames at 120 Hz ≈ 83s, so re-running Jolt `game` too takes <2 min and makes both runtimes 100% clean!).
4. **P2-2 & P2-3 (`p0_w2.cljc` packing-only timing + per-arm parity + `bytevector=?` + P3 validation check)**:
   - In `bench/postgraphics/p0_w2.cljc`, measure **both**:
     - **Packing-only** (`encode-commands` vs flat `packer` on the exact same prebuilt record vector `rs` for 1,000 draws: 200 warm + 3×2,000 timed frames) — AND keep/check flat `packer`'s field validations (or measure both validated and raw flat packing, noting clearly) and report packing-only p50/p95/p99 and ratio against BOTH §9 bounds (`≤ 2 ms` and `≤ 1.10×`)! Note: packing-only for 1,000 draws runs in seconds/a couple minutes instead of 29 minutes!
     - Keep the already-measured whole `encode-frame` end-to-end numbers (`w2-jolt.edn` / `w2-jolt-orch.log`) clearly labeled as **full `encode-frame` (upstream record construction + packing)**.
   - Report per-arm parity counts (`6,000 / 6,000` flat vs baseline reference, not doubled to 12,000) and name Chez `bytevector=?` accurately.
   - Run `p0_w2_jolt.jolt` via `bb jolt` (or direct `$JOLT_HOME/bin/jolt` with `JOLT_TARGET=chez` and `(println "jolt-target: chez")` preflight, recording the EXACT command run in `:command`).
5. **P2-5 & P2-6 & P3 polish**:
   - Redact machine serial number, hardware UUID, provisioning UDID, and user name from `bench/postgraphics/results/env.log` immediately and ensure no script captures those fields again.
   - Update `collab/dao-postgraphics/1797249683562-p0-baselines.md` removing all stale "no completed run" / "14:44 GMT" / lint-578ms contradictions, adding SHA-256 of the bench driver `.cljc` sources, disclosing `results/initial/` and `results/game-overlap/`, and updating §1–§8 cleanly.
   - Run `clj -M:kondo --lint bench/postgraphics/p0_common.cljc bench/postgraphics/p0_sparse.cljc bench/postgraphics/p0_game.cljc bench/postgraphics/p0_w2.cljc` and verify `0 errors, 0 warnings`.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report every modified/re-run file, exact commands, updated baseline numbers, kondo outcome, and confirmation that `env.log` has zero PII/hardware IDs.
