Created-GMT: 2026-12-19 12:35:00 GMT
Created-Local: 2026-12-19 20:35:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (codex thread; capture JSONL)
# Task: Dual-role review — owner's new §1.2 (open-gpu!) in docs/design/dao.nao.wgpu.md
Role: Lead System Architect AND Senior Code Reviewer (two labeled sections, one session)
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-19 20:35 +07 | Status: active | Rationale: owner-requested codex review; cross-family vs the doc's authorship lanes; GPT gave the decisive OQ-5a/E1.3 analysis earlier on this thread

## Object
UNCOMMITTED owner edit in /Users/sto/workspace/datomworld (main checkout): +41 lines to docs/design/dao.nao.wgpu.md — §1.2 "Ergonomic entry point (dao.nao.wgpu/open-gpu!)" + §8.1 module-table row. Diff: `git diff HEAD -- docs/design/dao.nao.wgpu.md`. READ-ONLY; do not edit the doc; do not commit anything; the main checkout is shared.

## Section A — Architect conformance (rule each PASS / ISSUE+fix-text)
1. Cited-source truth: verify the "Creation and Attachment" claim against docs/design/dao.stream.md (quote it or flag phantom citation).
2. Cursor-before-create: consistency with §3 (creation/identity/descriptor) and §4 (outcome table): is :dao.stream/newest the ratified mint? Does "non-ok outcome map as plain data rather than throwing" conflict with any ratified outcome semantics? Does the success map's shape (:gpu handle/:facts/:cursor) conform to §3's handle/facade definitions and §1.1 axiom-2 (facade must not become a privileged reader)?
3. No-hidden-global-state: static :backend dispatch vs §1.1 hosts-only-direct-IO + §8.1 ns layout — is adding PARENT ns `dao.nao.wgpu` (facade) coherent with the ratified layout (command/boundary/mock/web/jolt/word/ledger)? Check `:backend :wgpu-rs` naming vs the ratified ns name `dao.nao.wgpu.jolt`/crate `native/jolt-wgpu` — misnomer or established synonym (§6)?
4. "Default bounded :local/wgpu-facts stream": what bounds? Compare §4 "Facts deposit stream retention" — does §1.2 contradict, or must it cite the same retention rule?
5. §9 verification gates: does §1.2 introduce behavior requiring a new gate (open-order race test: ready-before-cursor would drop facts — is a negative fixture mandated anywhere)?

## Section B — Engineering feasibility
1. Implement per-runtime: CLJS (web seam exists on D2 branch feat/postgraphics-v11-p2-wave-d2, tip dab86b174 — READ it: does demo/p2_server.mjs + dao.nao.wgpu.cljs?? wiring match §1.2's claimed composition? name divergences), CLJD/Jolt (no seam yet — P3), JVM-mock (available now: mock.cljc command-map path).
2. Effort estimate to implement §1.2 against ALREADY-MERGED D1 code (create! equivalents, cursor minting, outcome maps): files to add/change, ~LOC, and whether D2's existing harness would migrate cleanly onto open-gpu! as a post-merge follow-up.
3. Risks: async ready races, default-stream lifetime (GC/leak when caller ignores :facts), multi-open per device (two open-gpu! calls — two boundaries? one? doc must say; if silent, propose the sentence).

## Deliverable
Findings -> collab/dao-postgraphics/1797683700000-reviewer-dao-nao-wgpu-open-gpu.gpt-6.2-sol.findings.md: standard Completed header (capture thread id); Sections A/B numbered; final VERDICT: RATIFIABLE-AS-IS | RATIFIABLE-WITH-EDITS (apply-ready edit text per issue) | CONFLICTS-WITH-RATIFIED (which prior ruling, what resolution). Keep under 150 lines. Targeted repo reads only; NO tests, NO edits, NO commits.
