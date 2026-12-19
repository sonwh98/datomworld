Created-GMT: 2026-12-19 19:32:10 GMT
Created-Local: 2026-12-20 02:32:10 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (ZCode Start Plan subagent)

# Task: P3 U0 — capability probe re-target to the native batch ABI shape + pin decision

Role: Graphics Engineer (native seam precursor)
Implementers:
- Model: GLM-5.4 (Z.AI Start Plan) | Status: active | Rationale: unblocked by w0a fix green (verified both hosts 2026-12-20); Start Plan lane free

## Context
P3 Unit U0 per architect plan collab/dao-postgraphics/1797694210000-architect-p3-planning.qwen4-max.findings.md §3 (U0 row) and §4 (shiva prep — now DONE: w0a isolation fix verified green on shiva RTX 4070 + jupiter, zero Xid, branch fix/w0a-probe-isolation @ b107709dc). The master plan pins `wgpu = "=29.0.0"` for the native seam (docs/design/dao.postgraphics.v11.md §"Native", lines ~427-432). U0 validates the NEW ABI shape against real hardware BEFORE U2 implements the real seam.

Owner design law (binds this unit): P2 (web) and P3 (native/jolt) share common cljc; differences live ONLY at host boundaries as algebraic effects. For U0 this means: the probe must exercise the batch-ABI shape (batch-in → facts-out, dao.nao.wgpu.md §6) that U2's effect handlers will implement — no new portable-code divergence.

## Read-first
- ABI spec: docs/design/dao.nao.wgpu.md §6 (submit_batch/poll_facts: context, length, status, ownership; copy-in input; bounded caller-owned output; one submission crosses once; no unwind across FFI; no retained Chez pointers)
- Master plan: docs/design/dao.postgraphics.v11.md lines 427-440 (Native seam + codec requirements)
- Architect plan: 1797694210000 §3 U0 row, §4 shiva prep
- The probe you re-target: native/jolt-wgpu/probes/w0a_capability_matrix.rs (on master; the fixed version on branch fix/w0a-probe-isolation @ b107709dc — cherry-pick or read its fix shape: shared Instance+Device per feature set, serialized, poll-to-completion)
- wgpu-rs 29 audit: collab/dao-postgraphics/1797691298001-gemini-wgpu-rs29.gemini-4-neon.findings.md

## Worktree + branch
Create worktree /Users/sto/workspace/datomworld-p3-u0-probe, branch feat/p3-u0-abi-probe off origin/master current tip.

## Deliverables
1. Re-targeted capability probe (native/jolt-wgpu/probes/): each GPU capability exercise driven through the batch-ABI SHAPE — a batch descriptor in, fact records out — instead of per-call seam calls. The real FFI symbols stay U2's work; U0 models the shape in Rust (a thin in-crate batch façade the probe calls) so the ABI's ownership/copy-in/one-crossing assumptions are validated on hardware.
2. Capability matrix green in BOTH modes on shiva: isolated AND full-run (the w0a failure mode). Zero new NVRM/Xid kernel lines (capture dmesg/NVRM window before/after as the w0a legs did).
3. Metal leg on darkstar (this Mac): same probe, Metal backend, isolated+full-run green.
4. Pin decision recorded: confirm `wgpu = "=29.0.0"` with rationale from the audit findings (or recommend a specific 29.0.x patch pin with evidence).
5. Path choices recorded (design inputs for U2): plane-vs-external (planes chosen per audit — confirm via probe), depth-readback path (depth32float per §9 amendment — prove the readback workaround works on both backends).

## Verify
- shiva: ssh shiva.stigmergy.systems, PATH="$HOME/.cargo/bin:$PATH", cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features test-readback (both isolated and full-run invocations); capture adapter string (expect NVIDIA RTX 4070 SUPER / Vulkan / 580.196.07) and NVRM/Xid windows.
- darkstar: cargo test locally, Metal backend.
- Exact counts + adapter strings in findings.

## Deliver
Commit feat(p3): u0 capability probe re-targeted to batch ABI shape; push branch; findings -> collab/dao-postgraphics/1797708730377-engineer-p3-u0-abi-probe.glm-5.4-startplan.findings.md (header Completed-GMT / Completed-Local / Coding-Agent: glm-startplan-subagent / Model: GLM-5.4, include both hosts' adapter strings, both modes' test counts, NVRM/Xid evidence, pin decision, path choices). NO master ops.
