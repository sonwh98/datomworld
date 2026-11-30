Created-GMT: 2026-12-01 03:45:00 GMT
Created-Local: 2026-12-01 10:45 +07
Coding-Agent: agy
Session-ID: pending (capture conversation_id)
# Review request: W0a pre-freeze capability fixture matrix (commit 25a5a6c4)

Role: independent reviewer (verdict first: APPROVE / REVISE / REJECT)

Repo: /Users/sto/workspace/datomworld-pt-w0a (detached at 25a5a6c4, one commit on top of
master 19b025ec). Read-only — do not modify the worktree.

Brief: collab/dao-postgraphics/1796020000000-engineer-w0a-fixture-matrix.prompt.md
Engineer report: collab/dao-postgraphics/1796020000000-engineer-w0a-fixture-matrix.gemini-4-neon-high.stdout.log
(same directory). Spec: docs/design/dao.postgraphics.wgpu.md §9 W0a.

Review focus:
1. Each §9 W0a matrix item has a real, falsifiable probe asserting the DESIGN's
   criterion (not a weakened version): disjoint-mip passes + overlapping-range -7;
   depth-pattern round-trip; dynamic uniform offsets — two draws in ONE submission each
   observing its own 192-byte snapshot; >8-light storage buffer vs CPU shading;
   non-sRGB blend 0.5 ± 1/255; HDR matrix with -8 on missing FLOAT32_BLENDABLE/FILTERABLE.
2. No C-ABI changes: frozen 18 + 4 exports intact (git show; exports allowlist).
3. No weakened assertions or tolerance games — check the probe code against the spec's
   thresholds (±1/255, 0.5±1/255, max_channel_err vs CPU oracle).
4. src/cljc/, demo/, tools/earth-moon-app/, docs/, deps.edn untouched.
5. Spot-check one probe's math yourself (e.g. the non-sRGB blend expectation or the
   CPU light oracle) — do not just trust the report.

Verdict line first, then findings with file:line citations.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
