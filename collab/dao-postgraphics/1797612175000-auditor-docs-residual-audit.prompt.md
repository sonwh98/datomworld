Created-GMT: 2026-12-18 16:42:55 GMT
Created-Local: 2026-12-18 23:42:55 +0700
Coding-Agent: qwen
Session-ID: pending (qwen CLI -p run)
# Task: READ-ONLY post-fold cross-doc residual audit (tiny budget job — output ≤60 lines)
The WGPU stream reframing just rewrote docs/design/dao.nao.wgpu.md + dao.postgraphics.v11.md and stubbed dao.stream.wgpu.md. Find stale references elsewhere that would mislead the D2 browser-terminal implementer.
Scan ONLY: docs/design/*.md, src/dev/subsystems.edn, docs/agents/roles/*.md, docs/agents/known-gaps.md.
Patterns: "NWGP" · "dao.stream.wgpu" (outside the stub itself) · "dao.nao.wgpu.schema" / "dao.nao.wgpu.custodian" (outside history/retirement notes) · "580-line" · "55-opcode" · wgpu claims in docs/design/dao.nao.md · "59 record" / "57 record" occurrences.
For EACH hit output one row: file:line | ≤10-word quote | OK-HISTORY or STALE | one-line fix proposal (or "-").
Priority order: files D2 will read (dao.nao.wgpu.md, dao.postgraphics.v11.md, subsystems.edn) first.
Rules: read-only; NO file writes except your single answer; NO tests; keep tool calls ≤30; end with a 3-line summary: total hits, stale count, top-3 fixes.
