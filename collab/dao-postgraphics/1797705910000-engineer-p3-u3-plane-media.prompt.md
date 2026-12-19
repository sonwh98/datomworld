Created-GMT: pending
Created-Local: pending
Coding-Agent: qwen
Session-ID: pending (codex thread)

# Task: P3 U3 — NV12/P010 plane media resources + WGSL color conversion
Role: Graphics Engineer
Implementers:
- Model: gpt-6.2-sol | Status: active | Rationale: graphics media path, codex pool free

## Context
P3 Unit U3 per architect plan 1797694210000 §3. Add NV12/P010 as plane resources (no zero-copy external on wgpu-rs 29 Vulkan — confirmed by audit) with WGSL color conversion in the shared Yang corpus. Offline-fixture reference data already on master (test/fixtures/postgraphics/v11/p3/).

## Read-first
- Architect plan: collab/dao-postgraphics/1797694210000-architect-p3-planning.qwen4-max.findings.md §1 (coherence map), §2 (effect boundary), §3 (U3 row)
- Contract: docs/design/dao.nao.wgpu.md §2 (command vocabulary, texture formats), §5.1 (invariants)
- Fixtures: test/fixtures/postgraphics/v11/p3/ (NV12 + P010 fixtures with validator, 2,935 checks green)
- Gemini audit: collab/dao-postgraphics/1797691298001-gemini-wgpu-rs29.gemini-4-neon.findings.md (multi-planar import status)
- Cross-backend parity: collab/dao-postgraphics/1797697445000-gemini-cross-backend-parity.gemini-4-neon.findings.md (NV12→RGB affine 0-2/255 achievable)

## Deliverables (branch feat/p3-u3-plane-media off origin/master)
1. WGSL compute/fragment shaders for NV12 (R8+RG8) and P010 (R16Uint) → RGB conversion in src/cljc/yang/postgraphics/wgpu/shaders/
2. Plane resource support in the command vocabulary (new texture kinds or usage flags for multi-planar)
3. Fixture-driven tests: decode NV12/P010 fixtures, upload planes, render, compare against CPU oracle (≤2/255 SDR)
4. Portable cljc plane-format definitions (shared across all runtimes)
5. NO FFI changes (U2 owns the native seam)
## Verify
Focused four-runtime lanes (exact counts); plane conversion vs CPU oracle ≤2/255; kondo; dependency audit.
## Deliver
Commit feat(p3): NV12/P010 plane media resources and WGSL conversion; push branch; findings -> collab/dao-postgraphics/<stem>-engineer-p3-u3-plane-media.gpt-6.2-sol.findings.md; NO master ops.
