Created-GMT: 2026-12-15 07:50:46 GMT
Created-Local: 2026-12-15 14:50:46 +0700
Coding-Agent: qwen
Session-ID: 1169c199-637a-4b4c-93f1-e8c6684fd5b5
# Task: dao-postgraphics-p0-pacing-ruling
Role: Lead System Architect
Implementers:
- Model: qwen4-max | Assigned: 2026-12-15 14:50:46 +0700 | Status: completed | Rationale: Binding §9 warm-p95 pacing regime and deadline-miss accounting ruling

---

Completed-GMT: 2026-12-15 08:05:00 GMT
Completed-Local: 2026-12-15 15:05:00 Asia/Ho_Chi_Minh (+07)

# Architecture Ruling — dao-postgraphics P0 pacing regime and deadline-miss accounting

Ruling ID: `1797321046236-architect-p0-pacing-ruling` · Role: Lead System Architect · Mode: read-only (`plan`); no files were edited.
Scope: binds the §9 "warm p95" falsifier regime for the P2 Sparse UI and Heterogeneous Game admission gates, Jolt `:sleep` coverage, and deadline-miss accounting at untimed audit/GC boundaries. Effective immediately for all P2 gate comparisons against the r5 P0 baselines.

Note on the header timestamp: this session has no shell/clock tool; the completion time is approximated from the dispatch epoch (`1797321046236` = 2026-12-15 07:50:46 GMT, per the prompt's `Created-GMT`). All technical citations below were verified against the live files.

## Evidence inspected

- `/Users/sto/workspace/datomworld/docs/design/dao.postgraphics.v11.md` — §8 at :502 (P0 row :506, P2 row :508); §9 at :514, Sparse UI admission :525, Heterogeneous game admission :526, W2 encode :537; deadline-policy pin requirement :545.
- `/Users/sto/workspace/datomworld-pg-v11-p0-bench/collab/dao-postgraphics/1797249683562-p0-baselines.md` — gate table :5–8; protocol :59; Sparse results :69–71, jitter :75–76; Game results :101–103, jitter :107–109; historical Jolt disclosure :55; interpretation §6 :204; superseded/provenance §7 :208.
- `/Users/sto/workspace/datomworld-pg-v11-p0-bench/collab/dao-postgraphics/1797270637869-reviewer-p0-baselines-r2.glm-5.4.findings.md` — P1 pacing row :10 (requests this ruling); P3 deadline-miss finding :20 (19 post-audit rows; splits 23 = 19+4, 58 = 19+39, 151 = 19+132).
- `/Users/sto/workspace/datomworld-pg-v11-p0-bench/bench/postgraphics/p0_common.cljc` — `pacing` :51–56; `frame-ms` :70; `deadline-misses` :73–75; `wait-ms!` :78–82; `pace!` :85–94 (final-4-ms spin at :91–94); `force-live!` :106–116.
- Drivers: `p0_sparse.cljc` measure loop :83–97 (row/jitter :89, untimed `verify!` :92, `force-live!` :93–94, successor deadline :95–96); `p0_game.cljc` measure loop :165–197 (row/jitter :185, `audit!` :188–190, `force-live!` :194–195, successor deadline :196).
- `bench/postgraphics/SPEC.md` :43–50 (cadence protocol, both pacing modes), :59–60 (pacing-qualified result stems).

**Citation correction (binding for implementers):** the reviewer's `p0_common.cljc:57-58` (findings :20) and `p0_common.cljc:40-44,65-73` (findings :10) do not match the r5 file whose SHA-256 the reviewer verified (baselines :18–24). In the current file, :57–58 are blank lines inside/after `pacing`. The deadline is actually set in the **drivers** (`p0_sparse.cljc:96`, `p0_game.cljc:196`), and the miss predicate is `p0_common.cljc:73-75`. The fix described in Ruling 3 lands in those locations, not at the reviewer's cited lines.

## Ruling 1 — `:spin` is the single normative falsifier regime; `:sleep` is mandatory dual-reporting, informational only

**Decision.** The §9 falsifiers "Warm p95 ≥ 1.5 ms" (`dao.postgraphics.v11.md:525`) and "Warm p95 ≥ 2.0 ms" (`:526`) evaluate the **work-time p95 of `:spin` runs only**, on both CLJS and Jolt. `:sleep` runs remain mandatory captures for CLJS at P0 and P2 but are **informational cadence telemetry, never gate inputs**. A gate verdict may not cite a `:sleep` percentile as falsifying or passing.

**Rationale.**
1. The gate text times the admission pipeline's CPU cost — "Include validation and root hashing" (:525), "Time assembly, validation, sealing and local publication" (:526). It does not time the host's wakeup behavior. The design already separates waits from work elsewhere: §9 W2 explicitly excludes "FFI/GPU wait" (:537), and §1 invariant (2) requires waits and deadlines to be named explicitly rather than folded into work cost.
2. The measured `:sleep` inflation is scheduler regime, not pipeline cost. Timed work excludes waiting (baselines :59, :204; `pace!` waits before the frame body, `p0_common.cljc:85-94`), yet sleep work p95 is 4.891959/4.003042 ms vs spin 1.249208/1.717708 ms (baselines :69–70, :101–102), with start-jitter p95 of 3.748667/3.248250 ms (baselines :76, :108). The inflation tracks the OS timer/wakeup regime (cache-cold restart and GC/observer interleaving after `Atomics.wait`), which v11's semantic layer cannot fix and which §9 assigns to the Cadence gate, not admission.
3. Falsifier direction: these are upper-bound budgets. Making `:sleep` normative would falsify CLJS for macOS timer coalescing on pinned hardware — a non-actionable, host-noise-dominated gate. `:spin` (sleep to the last 4 ms, then busy-spin to the exact start; `p0_common.cljc:91-94`, SPEC.md:47) is the correct isolation point: it is not a pure hot loop, but it bounds wakeup error to the spin window so the timed body measures the pipeline.

**Mandatory telemetry under the spin-normative regime** (per §9 :525–526 "Report …", the P0 deadline-policy pin at :545, and SPEC.md:43–50, :59–60). Every P2 gate record, per runtime and per pacing mode, must still carry:
- work p50/p95/p99 and per-phase (assembly/validation/hash-or-seal/publish) totals and percentiles;
- start-jitter p50/p95/p99/max and the deadline-miss count **as corrected by Ruling 3**, with raw and adjusted counts both reported;
- GC collections/pause, allocation metric, post-GC live bytes at frames 1,000/5,000/10,000;
- `:pacing`, `:measured-at`, `:command`, warmup 200, frames 10,000, hz 120, nearest-rank percentiles, and the pacing-qualified result stem.

The `:sleep` capture's work p95 and jitter must be reported alongside the spin result, explicitly labeled non-normative. Sleep-regime jitter drift between P0 and P2 on the same pinned hardware is a cadence observation to record (feeds §9 Cadence and the :545 deadline-policy pin), never an admission falsifier. P2 comparisons are like-for-like: spin-normative p95 against the P0 spin baseline, same hardware pin, warmup, fixture and source hashes; the absolute bounds at :525–526 remain the falsifiers.

**Consequence for the r5 table:** the "Falsified" labels on the CLJS sleep rows (baselines :70, :102) are reclassified as *informational, non-normative*; they do not falsify the admission gates. The spin rows (:69, :101) stand as the CLJS P0 gate verdicts (Pass).

## Ruling 2 — Jolt: `:spin` normative and sufficient; `:sleep` informational; Jolt Sparse spin re-baseline is a hard P2 prerequisite

**Decision.**
1. Jolt P2 admission falsifiers evaluate `:spin` work p95 only, symmetric with CLJS (Ruling 1). `:spin` is sufficient for the gate; a missing Jolt `:sleep` capture does **not** leave the admission gate open.
2. Jolt `:sleep` is **informational only**. Capture it once per gate round when feasible (Chez `sleep` is a real host seam, `p0_common.cljc:20-23`, SPEC.md:44–45) so cross-runtime cadence telemetry is symmetric with CLJS, but it can never falsify or pass the gate.
3. **Binding prerequisite:** the historical `sparse-jolt` baseline (baselines :71) predates timestamp and pacing metadata (baselines :55) and is effectively a pre-r5, sleep-regime capture. Its 4.227000 ms p95 "Falsified" label is regime-mismatched and **may not be carried into P2 as a spin-regime verdict**. Before any P2 Sparse UI comparison, Jolt Sparse UI must be re-captured under the r5 driver with `P0_PACING=spin`, full `:command`/`:measured-at`/`:pacing` metadata, and the direct Jolt launcher identity gate (as done for `game-jolt-spin`, baselines :47–48, :103). That fresh spin run becomes the Jolt Sparse P0 anchor. `game-jolt-spin` (3.566000 ms, Falsified under spin, baselines :103) already stands as a valid normative Jolt Game baseline.

## Ruling 3 — Deadline-miss accounting must re-anchor after untimed audit/GC boundaries; boundary-successor frames are excluded from the miss count, with raw data preserved

**Finding confirmed.** In both drivers the successor deadline is fixed from the frame's actual start **before** the untimed audit/forced-GC runs: `p0_sparse.cljc:89` records the row, `:92` runs `verify!` (every 500 frames), `:93-94` runs `force-live!` (1,000/5,000/10,000), and only then `:96` recurs with `(+ start common/frame-ms)`. Same structure in `p0_game.cljc:185,188-190,194-195,196`. The audit/GC duration therefore eats the next frame's interval, producing positive start jitter that `deadline-misses` (`p0_common.cljc:73-75`, work + jitter > `frame-ms` :70) counts as a miss even when the frame's own work met budget. This reproduces the reviewer's 19 post-audit rows (findings :20; audits at n = 500…9500; the 1,000/5,000 forced-GC boundaries coincide with audit frames in Sparse, and the 10,000 checkpoint has no timed successor).

**Decision.**
1. **Re-anchor (preferred fix):** compute the successor deadline from a fresh `(common/now)` taken **after** the untimed audit/forced-GC work completes, i.e. move the `(+ start common/frame-ms)` computation at `p0_sparse.cljc:96` and `p0_game.cljc:196` to after the boundary work, anchored on post-boundary `now`. This preserves the no-catch-up-burst intent already stated at `p0_sparse.cljc:95` and keeps the jitter distribution clean without discarding samples.
2. **Accounting rule (binds regardless of fix timing):** a frame immediately following an untimed audit or forced-GC boundary is a *boundary-successor frame* and is **excluded from `:deadline-misses`**. The exclusion must be explicit and auditable: tag boundary frames in the raw rows (or record a `:boundary-frames` count/list), and report **both** the raw miss count and the adjusted count, plus the boundary-successor split — mirroring the reviewer's recomputation (23 = 19+4, 58 = 19+39, 151 = 19+132, findings :20). Do not silently drop samples; §9 :516 requires the raw timing distribution to be recorded.
3. **Do not relax the predicate itself.** `deadline-misses` (`p0_common.cljc:73-75`) stays work + jitter > 8.3333 ms for all non-boundary frames. Genuine overruns (the +4, +39, +132 residuals) remain visible and are the real cadence signal.
4. **Provenance:** r5 records keep their original counts as captured; the adjusted counts are reported as a derived, labeled correction. Any P2 gate run uses the corrected accounting from the start. Note the Game boundary set must be enumerated from the code (audits at f ≡ 1 mod 500, f > 1 → successors 502…9502; forced-GC at 1,000/5,000 → successors 1,001/5,001), not assumed equal to the Sparse 19; the implementer must verify the exact boundary-successor set per driver when applying the tag.

## Binding summary for P2 dispatch

| Question | Ruling |
|---|---|
| §9 warm-p95 regime | `:spin` work p95 is the sole normative falsifier (CLJS + Jolt). `:sleep` mandatory for CLJS, informational only; full cadence/GC/jitter/deadline telemetry still recorded per Ruling 1. |
| Jolt `:sleep` | Informational only; `:spin` sufficient. Hard prerequisite: re-capture Jolt Sparse UI under r5 `:spin` with full metadata before P2; discard the pre-r5 `sparse-jolt` verdict as a gate input. |
| Deadline misses | Re-anchor successor deadline after untimed audit/GC; exclude boundary-successor frames from the miss count with explicit tagging and raw+adjusted dual reporting; keep the predicate unchanged for all other frames. |

No files were modified. The implementer actions above (driver re-anchor + boundary tagging, Jolt Sparse spin re-baseline, report reclassification of sleep rows) are the follow-up work this ruling authorizes; they are outside this read-only session.
