Created-GMT: $(date -u '+%F %T') GMT
Created-Local: $(date '+%F %T %z')
Coding-Agent: qwen
Session-ID: pending (codex)
# Task: open-gpu! law consolidation — move facade policy into the shared core (5 items)
Role: Frontend & Graphics Engineer
## Inputs
Review: collab/dao-postgraphics/1797695100000*-reviewer-open-gpu-law* /Users/sto/workspace/datomworld/collab/dao-postgraphics/ — locate the newest *-reviewer-open-gpu-law.qwen-cli.stdout.log (LAW-FIXES verdict; VERIFY line anchors against live code first — reviewer worked from an artifact reconstruction).
Worktree: /Users/sto/workspace/datomworld-open-gpu @ 0fe2efc38 (branch feat/postgraphics-v11-open-gpu).
Owner law (verbatim): web/native share max cljc; hosts = effect handlers only; no redundant divergent implementations.
## Fixes (confirm each against live code, then move policy INTO core)
1. fact-size/deposit! diagnostic bounding → shared boundary fact-deposition (boundary.cljc) — facade keeps none.
2. fits-correlation?/envelope-bytes/valid-facts? admission inequalities → boundary/admit-command path.
3. mock-handle phase fencing + release-append!/finish-mock! sequencing → one shared boundary-adapter composition (or mock.cljc constructor) used by facade AND any future host.
4. ready-fact minting + device/epoch init → public boundary/mock constructor; facade only composes arguments.
5. hand-rolled default-facts ring → reuse dao.stream.ringbuffer (extend with byte-ceiling middleware if needed — keep that generic, not wgpu-specific).
Preserve §1.2 semantics EXACTLY (cursor-before-create, outcome maps, close ownership); no contract changes; if a fix requires a boundary API addition, add it as a public cljc function with tests.
## Verify + deliver
Existing open_gpu_test must pass UNCHANGED (contract tests) plus new tests proving policy now lives in core (e.g., admission-inequality behavior identical when called via boundary directly); focused lanes all four runtimes exact counts; kondo. Commit (refactor(nao-wgpu): move open-gpu policy into shared core per design law), push. Findings -> collab/dao-postgraphics/${N}-engineer-open-gpu-lawfix.gpt-6.2-sol.findings.md: per-item before/after (file:line both sides) + counts. NO master ops.
