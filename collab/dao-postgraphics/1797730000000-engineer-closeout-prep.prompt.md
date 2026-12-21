Created-GMT: 2026-12-20 23:30:00 GMT
Created-Local: 2026-12-21 06:30:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (codex thread — owner-directed heavy quota burn before the weekly reset expires)

# Task: P3 close-out engineering — wgpu upgrade precondition verification + U7 retirement prep (build only, do not execute the retirement)

Role: Systems Engineer
Implementers:
- Model: gpt-6.2-sol (codex) | Status: active | Rationale: owner-directed heavy quota burn before the weekly window expires; codex built the kraken parity round and holds the context

## Context
P3's gate set is closed at the sign-off lineage (all units merged, §9.5 accepted, D3D12 column certified, chain12 evidence complete). Two engineering items remain before/at U7, both yours:

## Item 1 — wgpu upgrade precondition verification (§6.5 of dao.nao.wgpu.md)
The post-U7 upgrade roadmap (§6.5, architect disposition 1797725200000) requires: "Before cutting the PR, confirm #9551's exact diff and #9624's release tag in a local wgpu checkout — the research return is web-snippet-verified, not checkout-verified."
- Clone gfx-rs/wgpu locally (a scratch checkout outside the repo — e.g. /tmp/wgpu-check).
- Verify: #9551's exact diff (the DX12 multi-planar texture-copy fix — which files, which copy paths, whether it backported to 29.0.x or landed only in 30.0.0) and #9624's release tag (Metal NV12/P010 — 30.0.0 vs 31.0.0, the web research was uncertain).
- Also scan the 30.0.0→31.0.1 changelog deltas against the §6.5 migration list (queue.present(frame), @interpolate(flat), Features split, Queue::submit → Option<SubmissionIndex>, STRICT_WEBGPU_COMPLIANCE, Metal defaults #9922/#10649) — confirm or correct each.
- Deliver: a checkout-verified correction/confirmation table replacing the web-snippet claims, written into the findings.

## Item 2 — U7 retirement manifest + LOC-audit tooling (BUILD ONLY — DO NOT EXECUTE THE RETIREMENT)
U7 (delete the frozen baseline: v10 CLJS GPU path, native wire, duplicate shaders, 21 tests; V:498/V:528) is GATED on owner ratification — this round builds the manifest and tooling so the post-ratification execution is one command.
- The deletion manifest: enumerate the exact files/tests the retirement deletes per v11 §9/V:528 (the v10 CLJS GPU path, the native wire, duplicate shaders, the 21 tests) — file-by-file, with the gated-evidence pointer for each (which gate proves the replacement covers it).
- The LOC-audit script: before/after LOC accounting per V:528 ("audit actual LOC delta") — a script that computes the delta when the deletion runs.
- The in-repo pow-site ledger: the two flagged remaining WGSL pow sites (frozen browser baseline — exempt until retirement; baked legacy native .wgsl — deletion-class) cross-checked against the manifest so the retirement audit re-verifies them at deletion time.
- DO NOT delete anything. DO NOT run the retirement. Build the manifest + script + a dry-run mode that lists what WOULD be deleted with LOC counts.

## Worktree + branch
Create worktree /Users/sto/workspace/datomworld-closeout-prep, branch feat/p3-closeout-prep off origin/master current tip. The wgpu scratch checkout lives outside the repo. NO master ops.

## Constraints
- The retirement stays gated: nothing in this round deletes, moves, or disables any baseline file.
- The manifest must cite the gated evidence per file (which §9.5/§9 cell or accepted round proves the replacement).
- Findings must state plainly: this is PREP; execution requires owner ratification per V:498.

## Deliver
Commit(s) on feat/p3-closeout-prep; push; findings -> collab/dao-postgraphics/1797730000000-engineer-closeout-prep.gpt-6.2-sol.findings.md
(header Completed-GMT/Completed-Local/Coding-Agent: codex/Model: gpt-6.2-sol)
— include: the checkout-verified #9551/#9624 table, the 30→31 changelog confirmation table, the retirement manifest (file-by-file with evidence pointers), the LOC-audit script path + its dry-run output (file counts + LOC totals, nothing deleted), and the explicit "execution requires owner ratification" statement.
