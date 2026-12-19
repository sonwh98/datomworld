Created-GMT: 2026-12-19 07:09:11 GMT
Created-Local: 2026-12-19 14:09:11 +0700
Coding-Agent: qwen
Session-ID: pending (qwen CLI, 3% budget — HARD LIMIT: max 25 tool calls, answer <=120 lines total)
# Task: P3 scope digest (read-only; output is the deliverable)
Produce the raw scoping material for Phase P3 of docs/design/dao.postgraphics.v11.md ("Native proof and retirement") as a table-first digest.
Sources (read ONLY these, in order):
1. docs/design/dao.postgraphics.v11.md — the P3 phase row in the §7/§8 phase tables + every §9 gate row that mentions native/Jolt/codec/replay/retirement
2. docs/design/dao.nao.wgpu.md — §6 host seams (native ABI notes), §8.2/§9 the P3-deferred items (jolt seam, cross-host parity, W2 qualification, coverage audit as release gate)
3. docs/design/dao.nao.md — §2 claims P3 must honor (kernels as subordinate interpreters, KV-cache bytes)
4. git log --oneline -25 -- docs/design/dao.nao.wgpu.md (for amendment context)
Output sections, max 30 lines each:
A. P3 WORK INVENTORY: item | source line | depends-on (P2/anchors/none) | est effort S/M/L
B. OWNER-RATIFICATION ITEMS P3 must present (e.g. Flutter Android GPU retirement, workload disposition) with exact source quotes
C. RETIREMENT LIST (v10/frozen/baseline surfaces the §9 pre-deletion checklist names) — each with its falsification gate
D. OPEN RISKS/AMBIGUITIES you noticed while reading (max 8, each with path:line) — do NOT resolve them, just name precisely
Rules: read-only; no file writes at all (stdout is the whole deliverable); no opinions about priority; no re-derivation of settled contracts. Begin output with a 2-line scope statement.
