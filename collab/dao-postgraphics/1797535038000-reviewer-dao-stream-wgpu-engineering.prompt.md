Created-GMT: 2026-12-17 19:17:18 GMT
Created-Local: 2026-12-18 02:17:18 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (ZCode subagent, deepseek-v4-pro$high)
# Task: Cross-family engineering review — implementability of `docs/design/dao.stream.wgpu.md`
Role: Senior Code Reviewer (adversarial; engineering-feasibility lens, NOT design authority)
Implementers:
- Model: deepseek-v4-pro | Assigned: 2026-12-18 02:17 +07 | Status: dispatching | Rationale: owner noted the draft has had NO review of any kind; cross-family independence from the parallel qwen4-max architect ruling; deepseek via ZCode subagent channel

## Context
Owner is redirecting v11 Layer 3 from NWGP v1 + `dao.nao.wgpu.custodian` to a declarative `dao.stream.wgpu` command/fact stream (Option 2, 2026-12-18). Wave D (browser WGPU terminal) is HELD until this review pair closes and the owner ratifies. You are the ENGINEERING counterweight: the architect rules conformance; you rule "can this be built, on both hosts, against the merged codebase, without surprises" — the failure class that the A/C review cycles caught (real semantic defects, not design taste).

## Read-first
1. `docs/design/dao.stream.wgpu.md` (draft §§1–9)
2. `docs/design/dao.stream.md` + `docs/design/dao.stream.host-boundary.md` (the contract implementations must satisfy)
3. `docs/design/dao.postgraphics.v11.md` §§2–6, §9 (workloads the vocabulary must carry)
4. `src/cljc/dao/nao/wgpu/{word,schema,ledger,custodian,mock}.cljc` + `test/dao/nao/wgpu/*_test.cljc` (what exists today)
5. `src/cljc/yang/stage/cadence.cljc` (merged C composer — what would re-target)
6. `src/cljs/dao/stream/*.cljs`, `src/cljc/dao/stream/*.cljc` (existing stream machinery conventions your feasibility claims must match)

## Review scope (report by severity P0–P3, each with file:line and a concrete failure scenario)
1. **Implementability seams:** Chrome WebGPU async model (same-task `getCurrentTexture`, promise-based mapAsync) vs the draft's `append!` outcome table and no-blocking-`drain` rule — where does a real `dao.stream.wgpu.web` implementation need a host callback the draft doesn't name? Jolt (`wgpu-native` via foreign calls): per-crossing overhead is the known cost center (see perf track, Sparse 2.797→1.35 ms was won by CUTTING crossings) — does the command granularity INCREASE per-frame crossings vs the current batched closed plan? Quantify against the §9 per-runtime admission budgets.
2. **Vocabulary gaps against real workloads:** walk one concrete cadence each from merged C (UI plan) and v11 §3 workloads (skinned 3D frame, NV12 video frame, offscreen readback, surface present): can each be expressed in the five command kinds as drafted, in ONE submission, with the facts needed for §5.3-style bounded-stall accounting? List every command/fact you had to invent to make it work — those are missing spec requirements.
3. **Residency/retirement correctness:** if in-flight resource lifetime moves inside the boundary, which merged Slice B invariants have NO stated replacement in the draft (zero-effect refusal, epoch-monotone IDs, budget accounting, deterministic teardown order)? Which merged B/C tests would silently lose coverage if B retires before replacements exist?
4. **Determinism/parity:** the draft must still support the ratified 4-runtime differential story (JVM/CLJS/CLJD/Jolt + byte-identical encodings where pinned). Where does a stream-of-commands design risk runtime-divergent fact ORDERING (host-composed facts arriving in different sequences) and how should §9 gate it?
5. **Migration shock:** minimal-change cutover ordering for the merged tree (what can build against `dao.stream.wgpu` TODAY without touching A/C; what is genuinely blocked).

## Constraints
- Read-only: NO edits; findings file is your only write. Do not run full `bb test`; targeted probes of sources OK.
- Do not opine on whether dao.stream IS the right direction (owner decided); rule on execution against that decision.
- Do not wait for or reference the parallel architect review; rule independently.

## Deliverable
`collab/dao-postgraphics/1797535038000-reviewer-dao-stream-wgpu-engineering.deepseek-v4-pro.findings.md` with standard Completed header; opening verdict line:
`VERDICT: FEASIBLE` | `FEASIBLE-WITH-CHANGES` | `NOT-FEASIBLE-AS-DRAFTED`; findings as numbered table P0→P3 with file:line + failure scenario + suggested fix; close with `BUILD-ORDER-IF-RATIFIED` (3–6 ordered steps for Wave D against this contract).
