Created-GMT: $(date -u '+%F %T') GMT
Created-Local: $(date '+%F %T %z')
Coding-Agent: qwen
Session-ID: pending (codex)
# Task: D2 consolidation — close P1-1/P1-2/P1-3/P2-1 from the shared-core audit (owner design law)
Role: Frontend & Graphics Engineer
## Owner law (verbatim)
"the web implementation and the native implementation should share as much cljc code as possible... The difference between the web and the native version should be on the host boundary by algebraic effects"
## Inputs
Audit: collab/dao-postgraphics/1797694193000-reviewer-d2-shared-core-audit.gpt-6.2-sol.findings.md (findings + consolidation plan + effect-boundary section). Contract: docs/design/dao.nao.wgpu.md §5.1/§4. Worktree /Users/sto/workspace/datomworld-p2-wave-d2 @ eca755c58.
## Scope (pre-merge items only)
Fix P1-1 (staging charged until acknowledged destroy; release decision in shared reducer; web maps/copies/unmaps/destroys/reports; test: repeated readbacks return ledger+object table to baseline; unmap failure holds charge), P1-2 (admitted surface-use token independent of presentation credit; expiration settles it, releases reservation, emits result; canvas observation stays in web), P1-3 (resolved copy extents/backings/origins/byte offsets emitted by the admission plan; bind-group index bound vs portable device limit pre-expansion), P2-1 (shared cleanup progression with explicit per-step outcomes; failing destroy/canvas-cleanup tests; closure fence + unresolved residency stays charged). Adopt the audit's effect-boundary sketch where these fixes touch effect shapes (:dispatch carries resolved plan + correlation token; destroy/teardown carry scope + results) — minimal, no new protocol. P2-2/P2-3 explicitly OUT (fast-follow, listed in P3 pack).
## Verify + deliver
New probes become regression tests in dao.nao.wgpu.boundary-test (JVM/Node/Dart/Jolt portable) + a web-side CLJS test for staging lifecycle where expressible; focused lanes all four runtimes exact counts; kondo; audits. Commit (fix(nao-wgpu): consolidate browser lifecycle decisions into the shared core) + push. Findings -> collab/dao-postgraphics/${N}-engineer-d2-consolidate.gpt-6.2-sol.findings.md (WRITE ACCESS REQUIRED — if sandbox blocks writes to collab, put the full report in your final message AND say so).
