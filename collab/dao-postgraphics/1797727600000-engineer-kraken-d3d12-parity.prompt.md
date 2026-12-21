Created-GMT: 2026-12-19 22:55:00 GMT
Created-Local: 2026-12-21 05:55:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (codex thread — owner-directed quota burn before expiry)

# Task: kraken D3D12 — permanent debug-layer enablement + the workload-parity replay leg (closes the last OPEN parity surface)

Role: Windows Graphics Verification Engineer
Implementers:
- Model: gpt-6.2-sol (codex) | Status: active | Rationale: owner-directed quota burn before reset expiry; you built the U4 WARP leg and the D3D12 recipe follow-up — you hold every piece

## Context (all yours, all verified)
- Your U4 round: 142/0 on WARP, and the recipe round after it ACTIVATED the native debug layer on kraken (ID3D12InfoQueue S_OK via ID3D12SDKConfiguration1::CreateDeviceFactory; your suite 142/0 with validation active; 0 CORRUPTION/0 ERROR drained). Findings: collab/dao-postgraphics/1797724100000-…findings.md + 1797725500000-…findings.md.
- The U5 replay harness (merged to master, tools/p3-replay.py + src/dev/dao/postgraphics/p3_replay.clj) currently runs lanes metal/chrome/vulkan/jolt — 44/44 cells PASS at the sign-off tip. The D3D12 workload-parity leg is the one surface explicitly OPEN per owner item 3 / V:505 — this round may CLOSE it with real evidence (your ruling context: never silently skipped).
- The §9 rules for kraken bind: correctness-only, NO timing claims, never-assert-absent, no back-to-back write-only storage-texture dispatches without intervening transitions (#10632), WARP excluded from W2/admission anchors, single-device serialization.

## Worktree + branch
Create worktree /Users/sto/workspace/datomworld-kraken-parity, branch feat/p3-kraken-d3d12-parity off origin/master current tip. NO master ops.

## Deliverables
1. PERMANENT DEBUG-LAYER ENABLEMENT (mechanical, do first): in the kraken run path, make your proven recipe the default — stage .\D3D12\ (D3D12Core.dll + d3d12SDKLayers.dll from Agility 1.621.0, same-folder pairing) beside the test executables and set WGPU_VALIDATION=1 + the WGPU_DX12_AGILITY_SDK_* vars in whatever script/doc drives kraken runs (extend the U4 scratch tooling into a checked-in script under tools/ if the repo lacks one — name it tools/kraken-d3d12-validation.ps1 with a --validate/--no-validate flag). Disclose the Graphics Tools dependency in the script header.
2. THE PARITY LEG: extend the U5 replay harness with a WARP lane — the composed-C workload (yuv-3d-hud) and at least one workload-A-class probe replayed on WARP through the batch ABI (metal/chrome/vulkan/jolt lanes' exact command streams, tiered §9 bounds vs the CPU composite golden). PowerShell-adapted harness runner; captures + verdict rows labelled warp. The V:525 probes (asymmetric orientation, near-plane, shadow) replayed or explicitly listed as still-OPEN per the standing rule.
3. Evidence: verdict rows for the WARP cells with tiered-bound numbers (mean/p95/p99/outlier%/tile), sha256 stream identity vs the other lanes' batches, adapter string, and the debug-layer ACTIVE state logged (InfoQueue message count per run).

## Constraints (hard)
- Correctness-only. NO timing measurements of any kind. WARP results labelled warp-scoped.
- The harness's tiered comparator is the judge — no custom tolerances beyond §9.
- No repo production-code changes expected; harness/tools/docs only. If a production change seems needed, STOP and record it as a finding.
- NO master ops. Branch commits only.

## Verify
- WARP parity cells PASS their tiers vs the CPU golden
- Debug-layer active (InfoQueue count logged per run, 0 CORRUPTION expected)
- darkstar Metal lanes unaffected (cargo check)
- PowerShell script syntax clean

## Deliver
Commit(s) on feat/p3-kraken-d3d12-parity; push; findings -> collab/dao-postgraphics/1797727600000-engineer-kraken-d3d12-parity.gpt-6.2-sol.findings.md
(header Completed-GMT/Completed-Local/Coding-Agent: codex/Model: gpt-6.2-sol)
— include the WARP adapter string, per-cell verdict numbers, the InfoQueue counts, the debug-layer-permanence diff summary, and the explicit statement of what the D3D12 parity column now certifies vs what stays OPEN.
