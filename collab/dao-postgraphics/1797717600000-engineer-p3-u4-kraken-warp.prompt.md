Created-GMT: 2026-12-19 20:45:00 GMT
Created-Local: 2026-12-20 03:45:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (codex thread)

# Task: P3 U4 — D3D12/WARP correctness leg on kraken (Windows host)

Role: Graphics Engineer (cross-platform correctness)
Implementers:
- Model: gpt-6.2-sol | Status: active | Rationale: cross-platform Rust + wgpu DXC/HLSL path; codex lane free

## Context
The host matrix is now complete: Metal=darkstar, Vulkan=shiva(4070), D3D12=WARP on kraken.datom.world
(Win11 26300 VM, rustc/cargo 1.100.1, ssh via PowerShell — PowerShell syntax, not bash).
CORRECTNESS ONLY: kraken is a software rasterizer — timing numbers are NON-representative and
must NOT be cited in any W2/admission anchor (standing rule).

Gemini WARP ground-truth rules (bind this unit):
- kraken CAN certify: encoding paths, Naga→HLSL translation behavior, validation-layer checks,
  R16Uint/R32Uint bit-exact compute, plane-upload mechanics, teardown ordering — at ±1LSB
  float/sRGB tolerances.
- kraken may NOT certify: coherency completeness (wgpu-hal DX12 misses UAV barriers for
  write-only/atomic storage textures, upstream #10632 — AVOID back-to-back write-only
  storage-texture dispatches without an intervening transition/copy in every test you write),
  subgroups, bit-exact transcendentals, TDR/swapchain behavior, ANY timing.
- WARP live features surprise: f16-via-DXC, bindless, even mesh MAY be present — PROBE live,
  NEVER assert-absent.
- Single-device serialization on Win11 26300 (#11159) — serialize device access.

## Read-first
- Architect plan §3 U4 row: collab/dao-postgraphics/1797694210000-architect-p3-planning.qwen4-max.findings.md
- WARP findings: collab/dao-postgraphics/1797697447000-gemini-warp-and-nvidia-device-loss*.findings.md + 1797697704294000-gemini-chrome-nv12-import.prompt.md context
- Contract: docs/design/dao.nao.wgpu.md §2/§5.1/§6; parity gate: docs/design/dao.postgraphics.v11.md §9 tiered classes (Strict class ≤2/255 for axis-aligned + NV12→RGB)
- The seam to exercise: native/jolt-wgpu on master @ 5878c951d (8-symbol batch ABI, U1 reader, u64 feature words, loss injection hooks)
- U0 findings (path choices: planes, depth32float): collab/dao-postgraphics/1797708730377-…findings.md

## Worktree + branch
Create worktree /Users/sto/workspace/datomworld-p3-u4-warp, branch feat/p3-u4-warp-correctness
off origin/master current tip. NO master ops.

## Deliverables
1. Build native/jolt-wgpu on kraken for the dx12 backend (cargo 1.100.1 exceeds MSRV 1.87).
   Record every build fix needed (the crate has never compiled on Windows).
2. Run the batch-ABI test suite (ffi_tests + capability matrix, test-readback features) on
   WARP. Record the WARP adapter string from the ready fact verbatim.
3. WARP feature matrix from live probing: features/limits/dx12-specific caps via the u64
   ready words + adapter queries. Explicitly list present-but-surprising features (f16? bindless? mesh?).
4. Correctness suites on WARP: the batch dispatch/refusal/prefix/short-output/capacity-stall
   classes + NV12/P010 plane upload mechanics + depth32float readback + teardown ordering —
   all at the D3D12-correct tolerances (±1LSB float/sRGB; bit-exact R16Uint/R32Uint compute
   where applicable). Pixel comparisons use the §9 Strict class where the workload qualifies.
5. Device-loss injection test on WARP (the U2 hooks — simulate-loss path) if injectable on
   dx12; if not injectable, record exactly why.
6. Document in findings: every WARP-vs-Vulkan/Metal behavioral DIFFERENCE observed (encoder
   diagnostics wording, refusal classes, feature availability) — these become the §9 evidence
   rows for the D3D12 column.

## Verify
- cargo test on kraken (exact counts per suite in findings)
- NO timing claims of any kind
- Linux/macOS lanes unaffected: cargo check on darkstar still passes (no cross-platform breakage)

## Deliver
Commit feat(p3): u4 warp correctness leg; push branch; findings ->
collab/dao-postgraphics/1797717600000-engineer-p3-u4-warp-correctness.gpt-6.2-sol.findings.md
(header Completed-GMT/Completed-Local/Coding-Agent: codex/Model: gpt-6.2-sol; include the
WARP adapter string, feature matrix, per-suite counts, build-fix list, do-not-certify
compliance statement). NO master ops.
