Created-GMT: 2026-12-18 03:27:53 GMT
Created-Local: 2026-12-18 10:27:53 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (dispatch after D1 merge)
# Task: Wave D2 — browser terminal + peers + demos on the stream contract
Status: PREPARED — gate: D1 cutover merged.
Role: Frontend & Graphics Engineer
Implementers:
- Model: gpt-6.2-sol | Assigned: pending D1 | Status: pending | Rationale: continuity on the cut-over codebase

## Scope (ratified §2 row "D" re-scoped + OQ-5c browser-first; cross-host parity deferred to P3)
1. `dao.nao.wgpu.web` — Chrome WebGPU host seam: `append!` outcome table, same-task acquire/encode/submit WITHOUT RAF-provenance predicates (E4.1 as amended), swapchain-credit `full` + outdated-generation recovery (E4.2), post-submit validation facts (E1.1).
2. `dao.postgraphics.terminal` re-target to `:dao.nao.wgpu/*` fact identities + `:attempt` join; Canvas + Flutter peer migration onto the stream contract.
3. Custom material generator wiring on the new vocabulary; pinned contributor closure + scoped-lowerer asset adapters (demo gaps #4/#5 content-address convention — shared with D1 if surfaced there).
4. Responsiveness: owner-tested demo lag accepted-for-now → measure (Mode-1 relay hop, SSE patch path, per-action compile-world) and fix hot spots with before/after numbers (direction-grade OK; no §9 claims off quiet hosts).
5. Benchmarks `p2_*` incl. **W2 retargeted dual-bound encode (KEPT per OQ-5a: p95 ≤2 ms AND ≤1.10× matched baseline)**; semantic admission vs §9 rows 5–8/24 (CLJS absolute; Jolt anchor-relative — consumes P2-Pre r3 anchors).
6. `bb demo:p2-chrome` + `bb demo:p2-headless` — the P2 exit demo pair, three-workload probes with 2/255 SDR budget vs CPU oracle + peer equality.

## Gates
G1/G2 ladder per build-n-test; Node/Dart lanes local-scoped or jupiter; Chrome runs local with browser tooling; exit-demo artifacts (PNG/EDN/digests) pinned in findings. Review: cross-family + orchestrator-run demo check before owner P2 sign-off.

## Revisions
- 2026-12-18 10:45 +07: owner errata `1797564968315` — this brief IS Wave D Unit 2 (browser seam + terminal + 3-workload Chrome ≤2/255 spot-check + exit demos); cross-host §9 gate stays open until P3 `dao.nao.wgpu.jolt`; keywords per errata Fix 2 table.
