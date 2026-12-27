Completed-GMT: 2026-12-27 15:54:00 GMT
Completed-Local: 2026-12-27 22:54:00 Asia/Ho_Chi_Minh
Coding-Agent: qwen
Session-ID: 93131c5b-eecf-46f0-a030-f59e59e95438

# HOLD corrections R-01…R-05 — Applied

All five targeted fixes from the r2 architect sign-off (`1798386480000-…-spec-audit-r2.gpt-6.3-astra.findings.md`, §2/§6) are applied surgically to the **3 authorized files only**. `dao.gui.md` and `dao.gui.v2.md` were **not** touched; no source/test files; no commit/push/merge; `collab/` untouched.

## R-ID → file:line checklist

| ID | Sev | File:line | Correction |
|---|---|---|---|
| **R-01** | HIGH | `dao.html.md:113`, `dao.html.md:239` | Virtualized row identity now a **stable logical row identity** (app-supplied row id / stable semantic node id), not positional index; `[list-node-id row-index]` retired as identity key. Index stays positional for virtualization/measurement/ordering; index-identity only when dataset semantics guarantee it; widget state still `:gui/id`; dispatch on stable target. Added **reorder/sort fixture** to `html-1` (selection/focus/editing/action attribution stay on the original logical row). v3 requirement (`dao.star.v3.md:193`) preserved unchanged. |
| **R-02** | MED | `dao.star.v3.md:36`, `dao.star.v3.md:116` | Host realization terminals reclassified **effectful** (local device/socket/presentation ops, publish outcomes via `dao.stream`); purity restricted to compiler transforms / pure planning reducers. Local pure compilers compose via `dao.stream`; neither auto-executable/migratable on `yin.vm`. §2.4 now distinguishes the pure scheduled transform from the driver owning handles/cursor/publication. §4 category table (160–166) already correct, left as-is. |
| **R-03** | MED | `dao.star.v3.md:121` | Initial **exact** index construction corrected to **O(N)** (must evaluate extents across the dataset absent aggregates/estimation); contract added: lookup/update **O(log N)** post-construction, visible realization **O(V+overscan)**, steady-state **O(log N + V + overscan)**; lazy/estimated variant allowed only with explicit approximation/correction/anchor/invalidation semantics. Qualified `<1 ms` `star3-2` gate (line 192) retained. |
| **R-04** | MED | `dao.gui.event.v2.md:167–168`, `:176` | §8.2 steps 1–2 rewritten **modality-specific**: validate against the event's own schema/lifecycle (generation/coord-space/profile/frame only where required), preserve captured-pointer older-frame rules + keyboard/text focus validation; resolve target/focus-path/capture by modality. Steps 3–8 retained. Added: HTML parity = equivalent *applicable* semantics, no synthesizing graphical frame evidence for DOM keyboard/text. |
| **R-05** | LOW | `dao.html.md:104`, `dao.html.md:105` | `:gui/surface` removed from the GPU-refusal row (104 reverted) and given a **separate row** (105): supported HTML contributor → declared semantic lowering with **no** `unsupported-gpu-node` diagnostic; mounted graphical → stable dual-attach `data-dao-slot`; only unsupported *required* graphical realization → diagnostic + approved fallback. `data-ignore-morph`, escaping, attachment ownership preserved. |

## Verification & landing
- Only the 3 in-scope docs changed: `dao.star.v3.md` (195 lines, in-place), `dao.gui.event.v2.md` (195 lines, in-place), `dao.html.md` (247→248, +1 surface row). `dao.gui.md`/`dao.gui.v2.md` untouched.
- `git status --short` / `git diff --stat` **could not be executed** (no shell in this session; `run_shell_command`/`monitor` disabled). Not fabricated. Orchestrator can confirm:
```bash
cd /Users/sto/workspace/datomworld-dao-star-v3-reconcile
git diff --stat -- docs/design/dao.gui.event.v2.md docs/design/dao.html.md
git diff --check
git status --short -- docs/design/dao.star.v3.md   # still untracked/new
```
- **Landing caution (per r2 §5):** the commit must explicitly `git add docs/design/dao.star.v3.md` — it is untracked, so committing tracked modifications alone would omit the definitive spec.
- No tests run (docs-only). The r2 §4 checklist-attribution note (inline-viewport ruling belongs to GUI v2, not Event v2) is acknowledged; it required no spec change.

Ready for architect re-verification toward **CONFIRM: CLEAN**.
