Created-GMT: 2026-12-15 21:32:00 GMT
Created-Local: 2026-12-16 04:32:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (provider-generated; ZCode qwen4-max architect session)
# Task: Architect ruling — Jolt §9 admission-bound semantics + boundary-set correction
Role: Lead System Architect
Implementers:
- Model: qwen4-max | Assigned: 2026-12-16 04:32:00 +07 | Status: active | Rationale: §9 falsifier semantics for the Jolt runtime is an architectural decision the bench reviewer explicitly declined to rule; you authored Rulings 1–3 and blueprint R1–R20

## Evidence base (read before ruling)
1. `collab/dao-postgraphics/1797353841000-reviewer-p2-bench-ruling.deepseek-v4-pro.findings.md` (main + bench-ruling worktree copies — the Q1–Q5 question set is at its end)
2. `collab/dao-postgraphics/1797321046236-architect-p0-pacing-ruling.qwen4-max.findings.md` (your Rulings 1–3; note §4's Game boundary enumeration = 21, contested)
3. `/Users/sto/workspace/datomworld-pg-v11-p2-bench-ruling/bench/postgraphics/` — drivers (`p0_sparse.cljc`, `p0_game.cljc`, `p0_common.cljc` uncommitted edits), `SPEC.md`, `results/pacing-ruling/{sparse-jolt-spin,game-jolt-spin,sparse-cljs-spin,game-cljs-spin}.edn` + `load.txt` + `round-a/`
4. `docs/design/dao.postgraphics.v11.md` §8 P0/P2 rows, §9 :525/:526/:545 (+ W2 :537 threshold precedent), §3.2.1/§6 context on Jolt being a first-class target
5. `collab/dao-postgraphics/1797353841000-architect-p2-blueprint-r2.qwen4-max.findings.md` §4 + exit rows 5–8

## Facts established by the independent review (re-verified by recomputation, not just claimed)
- Fresh Jolt Sparse `:spin` anchor p95 = 3.987 ms vs the §9 1.5 ms falsifier; hash phase alone = 3.953 ms (99.1%). Jolt Game anchor 3.566 ms vs 2.0 ms; validation phase 3.111 ms (84%) alone exceeds the bound. Absolute bounds are unreachable for Jolt at current Chez BLAKE3/validate performance; the bounds pass comfortably on CLJS (1.392/1.746).
- Capture host was contended (load 4–6 of 8 cores); work-p95 spread across three captures ≈16%, above the W2-style 1.10× threshold; the FALSIFICATION verdict itself is load-independent, the exact p95 is not stable as a quantitative baseline.
- The Game boundary-successor set is **38**, not your Ruling 3's 21 (ruling omitted `retain!` pin-digest successors f≡0 mod 500 and double-counted forced-GC frames). The engineer's correction verifies against code and raw rows.

## Questions to rule (answer each; rulings, not menus; all subject to Owner override)
Q1 §9 :525/:526 warm-p95 falsifiers on Jolt: per-runtime absolute (currently failing at P0), CLJS-sized universal budget, or anchor-relative regression bound with an absolute target carried as a tracked perf goal? State which and amend-plan the §9 row wording (proposed text, orchestrator applies).
Q2 Is the Jolt admission gate a PACING gate (relative no-regression vs anchor, quiet-host rule) or a PARITY/PERF gate (absolute, opens a separate Jolt performance track: `dao.jing` content-hash BLAKE3 seam on Chez, validation cost)? Affects exit rows 6/8 semantics and P3 scope.
Q3 Anchor admissibility: is `sparse-jolt-spin` at 3.987 ms citable as the P2 quantitative anchor as captured, or must it be re-captured under a quiet-host rule (define it in SPEC terms: load cap, time window, exclusivity)?
Q4 If anchor-relative: threshold value given the measured ~16% capture-to-capture noise (1.10× is below noise) — and what does a P2 "pass" on rows 5–8 then require of Wave D's `p2_*` drivers?
Q5 Corrections now binding: Game boundary set 38 (ruling §4 erratum — record it), `:deadline-misses` scalar→map with documented type union + optional schema marker; any §9 :545 deadline-policy pin consequence.

## Deliverable
Write to `collab/dao-postgraphics/1797365100000-architect-jolt-bound-semantics.qwen4-max.findings.md` (main checkout), beginning exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS +07>
Coding-Agent: qwen
Session-ID: <your session id>
Include: RULINGS Q1–Q5; proposed `dao.postgraphics.v11.md` §9 row-text amendment(s) if Q1 changes semantics (do not edit files — read-only); the quiet-host rule text for SPEC if Q3 requires re-capture; consequences for exit rows 5–8 + 24 + gate tracker + Wave C/D dispatch briefs; and a clear OWNER-DECISION flag for anything you deem requires Owner ratification (e.g., opening a Jolt perf track). No commits; no file edits.
