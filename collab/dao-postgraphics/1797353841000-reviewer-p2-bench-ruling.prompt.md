Created-GMT: 2026-12-15 21:00:00 GMT
Created-Local: 2026-12-16 04:00:00 +07 (Indochina Time)
Coding-Agent: deepseek
Session-ID: pending (provider-generated; ZCode reviewer-deep subagent)
# Task: P2-Pre pacing-ruling implementation — adversarial review
Role: Adversarial Code Reviewer and Security Auditor
Implementers:
- Model: deepseek-v4-pro | Assigned: 2026-12-16 04:00:00 +07 | Status: active | Rationale: GLM-authored track requires non-GLM reviewer (team.md independence); deepseek family independent

## Scope

Read-only review in `/Users/sto/workspace/datomworld-pg-v11-p2-bench-ruling` (branch `feat/postgraphics-v11-p2-bench-ruling` @ `81c9a588`, uncommitted):
- `bench/postgraphics/{p0_common,p0_sparse,p0_game}.cljc` (diff vs `81c9a588`), `SPEC.md` diff
- `bench/postgraphics/results/pacing-ruling/**` (round B records, `round-a/` variance, `verify.log`, env maps, logs)
- Deliverable under review: `collab/dao-postgraphics/1797353841000-engineer-p2-bench-ruling-r2.findings.md` (untrusted claims)
- Governing: `collab/dao-postgraphics/1797321046236-architect-p0-pacing-ruling.qwen4-max.findings.md` (Rulings 1–3, including ITS OWN corrected citations), v11 §9 :525/:526/:545

## Mandates

1. **Ruling 3 fidelity**: re-anchor shape (post-boundary `common/now`), tag column placement (before `:jitter-ms`, `peek` compatibility), `deadline-misses` predicate byte-identical (`p0_common.cljc`), raw=boundary+adjusted algebra, boundary sets enumerated from code — **adjudicate the engineer's correction of the ruling's Game enumeration (38 vs 21; `retain!` pin-digest successors at f≡0 mod 500)**: verify against `p0_game.cljc` code yourself.
2. **Record integrity**: from `sparse-jolt-spin.edn`, recompute p50/p95/p99 work + at least two phase percentiles + the miss split independently from its raw rows (nearest-rank), check `:command`/`:measured-at`/`:pacing` presence, identity-gate first line in its `.log`, `:environment :source-sha256` ↔ actual `shasum` of the three driver files, and that r5 records under `results/` are byte-untouched (`git status` clean of them).
3. **Anchor consequence (flag 1)**: Jolt anchors falsify the §9 absolute bounds at P0 (3.987 vs 1.5; 3.566 vs 2.0). Confirm the numbers; assess whether hash-phase dominance makes the absolute bound unreachable on Jolt at P2 scale; frame the architect question precisely (absolute bound vs anchor-relative regression bound) WITHOUT ruling it yourself.
4. **Disclosure honesty**: the overlapping 20s digest probe during `game-cljs-spin` (flag 3) and shared-host load (flag 2): is round B still citable as the P2 anchor per Ruling 1 telemetry rules? Any record that should be quarantined/re-captured on a quiet host before P2 gate use?
5. **Flags 4/5/10**: the orchestrator pre-accepts `P0_RESULTS_DIR`, per-phase percentiles, `write-results!` map-guard fix, and keeping `round-a/`; challenge if evidence contradicts acceptance (behavior regressions on CLJS/Jolt paths).
6. **SPEC.md** (+175/−15): spot-check the added accounting/regime text matches the implemented behavior; no claim of unproven things (e.g., W2 gap note correctly restored per blueprint).

Constraints: read-only; targeted recompute commands allowed (`node`, `bb`, `clj`, python); never full `bb test`. Findings `P0-P3 | file:line | evidence | concrete fix`; end with explicit READY/NOT READY for merge of the bench-ruling track and the precise question set for the architect on the Jolt-bound semantics.

Report to `collab/dao-postgraphics/1797353841000-reviewer-p2-bench-ruling.deepseek-v4-pro.findings.md` beginning exactly with Completed-GMT / Completed-Local headers (actual times).
