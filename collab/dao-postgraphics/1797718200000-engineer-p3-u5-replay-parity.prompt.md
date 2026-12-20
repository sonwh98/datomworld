Created-GMT: 2026-12-19 21:00:00 GMT
Created-Local: 2026-12-20 04:00:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (codex thread)

# Task: P3 U5 — replay + cross-host parity (the §9 gate-closing unit)

Role: Graphics Engineer (parity evidence)
Implementers:
- Model: gpt-6.2-sol | Status: active | Rationale: cross-host evidence harness; codex lane proven on this codebase

## Context
All prerequisites are now on master: the native batch seam (U2), plane media (U3), the WARP
evidence column (U4), and P2's browser leg (composer/fixtures, demo:p2-chrome). U5 CLOSES the
§9.5 gate: the SAME portable program output, replayed UNCHANGED across hosts, compared under
the TIERED parity classes. This is the last unit before U7's owner-gated retirement.

OWNER DESIGN LAW is the point of the whole unit: "P2 and P3 should share common cljc and use
algebraic effects for host differences." The replay MUST drive all hosts from the IDENTICAL
portable program text — if you find yourself writing a per-host variant of the workload or
executor, that is a defect. Host differences enter only as effect handlers (batch ABI on
native, WebGPU on web).

## Read-first
- Parity gate (TIERED classes — the amended §9): docs/design/dao.postgraphics.v11.md §9
  (Strict ≤2/255 max-delta: axis-aligned flat fills + NV12→RGB; Same-hardware cross-API
  ≤2/255 zero-outlier; Class A cross-hardware skinned-3D: Mean ≤1/255, p95 ≤2, p99 ≤2,
  outliers ≤0.5%, tile-mean ≤4; Class B/C UI+video: Mean ≤2, p95 ≤4, p99 ≤8, outliers ≤2%,
  tile-mean ≤8). Parity probes use depth32float.
- Architect plan §3 U5 row: collab/dao-postgraphics/1797694210000-architect-p3-planning.qwen4-max.findings.md
- The seam: native/jolt-wgpu batch ABI (master); the browser leg: dao.postgraphics.wgpu
  terminal + dao.nao.wgpu.web (master); P2 demo infra (bb demo:p2-chrome, demo:p2-headless)
- Workload classes A/B/C definitions: master plan §9 / V:525 references
- U4 findings (three-backend evidence rows): collab/dao-postgraphics/1797717600000-…findings.md

## Worktree + branch
Create worktree /Users/sto/workspace/datomworld-p3-u5-replay, branch feat/p3-u5-replay-parity
off origin/master current tip. NO master ops.

## Deliverables
1. The replay harness: ONE portable program per workload (A: skinned 3D PBR depth-tested;
   B: UI stencil compositing; C: NV12→RGB video plane — the U3 media path), emitted once,
   consumed by BOTH the native batch-ABI handler and the web/Chrome handler from the SAME
   serialized stream (the U1 codec bytes are the portable currency).
2. Execution matrix: darkstar Metal (native) + darkstar Chrome (web) + shiva Vulkan (native,
   ssh) + headless readback on both. Cross-hardware pairs (Metal↔Vulkan) use the tiered
   classes; same-hardware cross-API pairs (Dawn↔wgpu on darkstar) use Strict ≤2/255
   zero-outlier.
3. Comparison tooling: per-class metrics (Mean/percentiles/outlier%/tile-mean per the §9
   amendment; NOT blanket max-delta for 3D), plus CPU-oracle comparisons where a workload
   has one (workload C: the U3 binary64 oracle).
4. Verdict table: workload × host-pair × class → PASS/FAIL with the actual metric numbers.
   The §9.5 gate CLOSES only if every cell passes its declared class.
5. Peer honesty appendix: name every place a host needed a handler-only accommodation, and
   confirm zero executor/workload divergence (file list of the ONE program text per workload).

## Verify
- All cells green under their tiered classes; depth32float probes; kondo/rustfmt/clippy clean
- Chrome leg via the existing P2 demo path (no new browser infrastructure)
- shiva leg via ssh (PATH="$HOME/.cargo/bin:$PATH")

## Deliver
Commit feat(p3): u5 replay + cross-host parity - §9.5 gate evidence; push branch; findings ->
collab/dao-postgraphics/1797718200000-engineer-p3-u5-replay-parity.gpt-6.2-sol.findings.md
(header Completed-GMT/Completed-Local/Coding-Agent: codex/Model: gpt-6.2-sol; include the
full verdict table with metric numbers, adapter strings per host, the peer-honesty appendix,
and the explicit statement "§9.5 gate CLOSES" or the failing cells). NO master ops.
