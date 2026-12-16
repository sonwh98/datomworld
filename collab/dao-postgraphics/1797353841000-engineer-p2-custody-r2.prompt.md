Created-GMT: 2026-12-15 16:57:21 GMT
Created-Local: 2026-12-15 23:57:21 +07 (Indochina Time)
Coding-Agent: codex
Session-ID: 01a27a8a-4169-7831-9fca-8524b666c57c (resume of r1)
# Task: P2 Layer 3 pure `dao.nao.wgpu.*` custody core — r2 state recovery
Role: Stream & Network Engineer (Layer 3 contract implementation)
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-15 23:57:21 +07 | Status: active | Rationale: r1 (prompt 1797352138-engineer-p2-custody.prompt.md) was killed mid-turn at 16:37Z by parent-harness teardown, not by task failure; on-disk state intact; resume by state per delegate-recovery procedure

## Recovery context (verified by the orchestrator seat)

Your r1 run was cut off mid-turn when the dispatching harness died. Your full conversation context is intact in this thread, and your on-disk deliverables are present and uncommitted in this worktree (`/Users/sto/workspace/datomworld-pg-v11-p2-custody`, branch `feat/postgraphics-v11-p2-custody` @ `81c9a588`):
- `src/cljc/dao/nao/wgpu/word.cljc`
- `src/cljc/dao/nao/wgpu/schema.cljc`
- `src/cljc/dao/nao/wgpu/ledger.cljc`
- `src/cljc/dao/nao/wgpu/custody.cljc`

Do not redo work you already finished; re-derive current state from `git status`, these files, and your own transcript.

## Instructions

Complete your original brief (`collab/dao-postgraphics/1797352138-engineer-p2-custody.prompt.md` in this worktree — reread it if needed):
1. Finish any remaining deliverables it names beyond the four files above (mock/custodian completion, portable CLJ/CLJS/CLJD/Jolt test suites per its contract).
2. Run the targeted verifications it demands (single-namespace `clojure -M:test -n`, Node `--test=<ns>` after `bb build:yin-repl-node`, CLJD via `env -u ... bb src/dev/cljd_agg.clj --only <ns>`, Jolt where in scope). NEVER run full `bb test`. Do NOT commit, push, or merge.
3. Keep the Packet E BLAKE3 digest audit requirement from your original brief front and center; the cross-family reviewer will audit it specifically.
4. Honor `docs/design/dao.nao.wgpu.md` as the ratified device contract and v11 §6 invariants (single writer, u64 lo/hi pairs, interned descriptors, ledger-tracked control).

5. Write your complete findings to `collab/dao-postgraphics/1797353841000-engineer-p2-custody-r2.findings.md` (this worktree). Begin exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS +07>
Coding-Agent: codex
Session-ID: 01a27a8a-4169-7831-9fca-8524b666c57c
Then: what landed (file list with line counts), what was already done in r1 vs this r2, exact verification commands with assertion counts, unrun checks named, and any contract divergences you had to resolve (marked as such for the reviewer).
