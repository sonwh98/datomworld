Created-GMT: 2026-12-22 01:50:00 GMT
Coding-Agent: agy
Session-ID: pending (agy)

# Task: Cross-family review — Sobel M1-M9 mutation suite (merged 8879c7083; glm author, non-GLM review required)

Role: Independent Reviewer (Gemini family; author is GLM).

## Read-first
- Brief: collab/dao-postgraphics/1797728200000-engineer-sobel-mutations.prompt.md
- Findings: collab/dao-postgraphics/1797728200000-engineer-sobel-mutations.glm-5.4.findings.md
- Spec sources: collab/dao-postgraphics/1797724100002-gemini-desktop-skia-sobel-internals.gemini-4-neon.findings.md §RECOMMENDED SPECIFICATION; gate G1-G5 in collab/dao-postgraphics/1797725200000-architect-three-return-disposition.qwen4-max.findings.md (Block 3)
- Code: the diff of merge 8879c7083 (`git show 8879c7083` / `git diff 23aae43a0..8879c7083 -- tools/p3-replay.py`) — 382 lines added to tools/p3-replay.py's selftest, compare() unchanged, src/ untouched

## Review checklist
1. **Adoption-gate fidelity (CRITICAL)**: does each of the 13 mutants implement its M-row from the gemini spec and honor the architect's G1-G5 (ref-only mask + 1px dilation, two-population bounded tiers, NV12/flat never masked, strict cap never loosened)? Any mutant that passes only under a bound its row does not name?
2. **No adoption**: confirm compare() and production paths are untouched — the suite is selftest-only scaffolding; SOBEL_SCAFFOLD constants are not pins.
3. **Kill assertions**: are the kill criteria genuinely multi-constraint (row-named bound failure + clean populations pass + forbidden-derivation swallows), or could a partial pass count as killed?
4. **Honest disclosures**: the findings' two caveats (scaffold constants unpinned; ≤2px shifts not interior-reachable under the gate's own mask) — are they correct and complete? Any overclaim in the tables vs the code?
5. **Code quality**: p3-replay.py selftest additions — correctness of the Sobel kernel check, mask dilation, population split, Python 3.9 compatibility claims.

## Deliver
Severity-ranked findings (P0/P1/P2/P3), verdict READY or CHANGES-REQUIRED, to
collab/dao-postgraphics/1797734800000-reviewer-sobel-mutations.gemini-4-neon-high.findings.md
in the master checkout /Users/sto/workspace/datomworld. READ-ONLY apart from that file — no commits, no branch ops.
