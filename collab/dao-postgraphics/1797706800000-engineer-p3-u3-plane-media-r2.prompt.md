Created-GMT: 2026-12-19 18:20:00 GMT
Created-Local: 2026-12-20 01:20:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (codex thread)

# Task: P3 U3 R2 — NV12/P010 plane media resources + WGSL color conversion (RE-DISPATCH)

Role: Graphics Engineer
Implementers:
- Model: gpt-6.2-sol | Status: active | Rationale: graphics media path, codex pool free

## Why R2
The first round (1797705910000) returned WITHOUT delivering: worktree
`datomworld-p3-u3-media` branch `feat/p3-u3-plane-media` has ZERO commits on top of
master `ca7d8716f`, no findings file, branch never pushed. Treat all deliverables as
unstarted. Do the full unit now.

## Context (unchanged from round 1)
P3 Unit U3 per architect plan 1797694210000 §3. Add NV12/P010 as plane resources
(no zero-copy external texture on wgpu-rs 29 Vulkan — confirmed by audit) with WGSL
color conversion in the shared Yang corpus. Offline-fixture reference data on master
(test/fixtures/postgraphics/v11/p3/).

## Read-first
- Round-1 brief: collab/dao-postgraphics/1797705910000-engineer-p3-u3-plane-media.prompt.md
- Architect plan: collab/dao-postgraphics/1797694210000-architect-p3-planning.qwen4-max.findings.md §1-§3
- Contract: docs/design/dao.nao.wgpu.md §2 (command vocabulary, texture formats), §5.1 (invariants)
- Fixtures: test/fixtures/postgraphics/v11/p3/ (NV12 + P010 fixtures with validator, 2,935 checks green)
- Gemini audit: collab/dao-postgraphics/1797691298001-gemini-wgpu-rs29.gemini-4-neon.findings.md
- Parity evidence: collab/dao-postgraphics/1797697445000-gemini-cross-backend-parity.gemini-4-neon.findings.md (NV12→RGB affine 0-2/255 achievable)

## Worktree
`/Users/sto/workspace/datomworld-p3-u3-media` — branch `feat/p3-u3-plane-media` already
checked out at master tip. Work there.

## Deliverables (branch feat/p3-u3-plane-media off origin/master)
1. WGSL compute/fragment shaders for NV12 (R8+RG8) and P010 (R16Uint) → RGB conversion
   in src/cljc/yang/postgraphics/wgpu/shaders/
2. Plane resource support in the command vocabulary (multi-planar texture kinds/usage)
3. Fixture-driven tests: decode NV12/P010 fixtures, upload planes, render, compare vs
   CPU oracle (≤2/255 SDR per channel — achievable for this class per parity evidence)
4. Portable cljc plane-format definitions (shared across all runtimes)
5. NO FFI changes (U2 owns the native seam)

## GPU verification leg — RUN ON SHIVA (MANDATORY)
The render-vs-oracle leg MUST be verified on the real Vulkan adapter, not only local
Metal. Shiva is the designated Vulkan host (RTX 4070 Super):
- ssh shiva.stigmergy.systems  (cargo at ~/.cargo/bin — export PATH="$HOME/.cargo/bin:$PATH")
- Repo: ~/workspace/datomworld (create a worktree for your branch there, do NOT touch master)
- Build + run the render-vs-oracle test there, capture: adapter string (nvidia-smi),
  full test result lines, per-format max-delta table
- If the leg cannot run on shiva for an environmental reason, record the exact failure
  output in findings and run the leg on local Metal as fallback, flagging it as fallback.

## Verify
- Focused four-runtime lanes (JVM / CLJS-Node / CLJD / Jolt — exact counts)
- Render-vs-oracle ≤2/255 SDR on shiva Vulkan (or flagged Metal fallback)
- clj-kondo clean; dependency audit clean

## Deliver (all three are HARD gates — round 1 failed by skipping them)
1. Commit on feat/p3-u3-plane-media with message feat(p3): NV12/P010 plane media resources and WGSL conversion
2. PUSH the branch to origin
3. Findings file: collab/dao-postgraphics/1797706800000-engineer-p3-u3-plane-media-r2.gpt-6.2-sol.findings.md
   with header Completed-GMT / Completed-Local / Coding-Agent: codex / Model: gpt-6.2-sol,
   plus the shiva adapter string and per-format max-delta table
NO master ops.
