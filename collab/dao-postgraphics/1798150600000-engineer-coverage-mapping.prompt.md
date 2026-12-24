Created-GMT: 2026-12-24 15:50:00 GMT
Coding-Agent: codex

# Task: Deferred-verification analysis — P2-1 and P2-3 coverage correspondence mappings

Role: Test Coverage Auditor (read-only analysis; no code changes)

## Context
The U7 confirm review (collab/dao-postgraphics/1798144000000-reviewer-u7-final-confirm.gemini-4-neon-high.findings.md)
recorded two deferred P2 verification clauses. Both deleted files are fully retrievable from
git history (master ea2c05241 or earlier). The owner has ruled: platform evidence on the
emulator is sufficient; but THESE two items are coverage paperwork, independent of hardware.

## P2-1 — wgpu_renderer_test XR/external-texture/MSAA/target-lifecycle mapping
Deleted: test/dao/postgraphics/wgpu_renderer_test.cljc (4,148 lines, from master ea2c05241:
git show ea2c05241:test/dao/postgraphics/wgpu_renderer_test.cljc). The manifest row required
"audit each still-supported XR, external texture, MSAA and target lifecycle assertion before
retirement". Replacement: the 21-line batch_ownership_test plus the surviving suites.
Deliver: a table mapping EVERY deftest/assertion in those four categories (XR, external/
compressed textures, MSAA, target lifecycle) to one of: (a) surviving coverage — cite the
exact test file + deftest name on current master; (b) covered by history-only fixtures
(acceptable per the retirement ledger, cite the Yang/batch parity fixture); (c) LOST coverage.
For each (c), state the behavioral risk in one sentence and whether a replacement test should
be written.

## P2-3 — lowering_test full effect/XR refusal correspondence
Deleted: test/dao/postgraphics/lowering_test.cljc (1,232 lines) and
lowering_ordered_segments_test.cljc vs the 727-line transplant. Same deliverable shape for
the full-effect and XR-refusal categories.

## Deliver
One findings file: collab/dao-postgraphics/1798150600000-engineer-coverage-mapping.findings.md
with both tables and a summary (counts per disposition; total genuinely-lost cases). READ-ONLY:
do not modify any file outside collab/. Do not write replacement tests in this round — the
owner rules on any (c) rows.
