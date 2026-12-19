Created-GMT: $(date -u '+%F %T') GMT
Created-Local: $(date '+%F %T %z')
Coding-Agent: qwen
Session-ID: pending (codex thread)
# Task: Shared-core/divergence audit of the D2 browser seam (owner directive, verbatim)
Role: Senior Code Reviewer (architecture conformance)
## Owner requirement (verbatim, 2026-12-19)
"the web implementation and the native implementation should share as much cljc code as possible. make sure there isnt redundant divergent implementations for the same features/functionalities. The difference between the web and the native version should be on the host boundary by algebraic effects"
## Object
Branch feat/postgraphics-v11-p2-wave-d2 (tip eca755c58; worktree /Users/sto/workspace/datomworld-p2-wave-d2; do NOT push/modify anything). Web seam files: src/cljs/dao/nao/wgpu/web.cljs + web/ subdirectory. Reference shared core: src/cljc/dao/nao/wgpu/{command,boundary,mock,word,ledger}.cljc. P3 will add a jolt host — this audit defines the template both hosts follow.
## Method
For each capability — command construction/validation, canonical bytes/digest, descriptor encode, presentation credit accounting, readback correlation, surface-slot logic, teardown ordering, fact interpretation — classify the web-side code as:
- SHARED-OK: pure cljc reused by web via requires (cite)
- MARSHAL-ONLY: unavoidable js interop (property access, promises, clj->js, canvas/DOM) — legitimate host boundary
- DIVERGENT: logic in cljs that exists in or belongs in cljc (duplicate validation, re-derived decisions, host-side policy) — each one a P1/P2 finding with a concrete consolidation plan (what moves to cljc, what stays as effect interpretation)
Also check mock vs web: do they interpret the SAME cljc semantics, or did web re-implement mock logic? Quantify divergent LOC and propose the effect-algebra boundary: which js calls become handler operations the portable program describes (mirroring how boundary.cljc models effects already).
## Deliverable
Findings -> collab/dao-postgraphics/${N}-reviewer-d2-shared-core-audit.gpt-6.2-sol.findings.md: Completed header; capability table with classification + line cites; consolidation plan ordered by merge-risk (things to fix BEFORE D2 merge vs fast-follow vs P3-native-design rules); verdict: SAFE-TO-MERGE / CONSOLIDATE-FIRST(list). READ-ONLY; targeted JVM/Node focused runs allowed, no suites.
