Created-GMT: 2026-12-18 04:22:27 GMT
Created-Local: 2026-12-18 11:22:27 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (dispatch after D1 core namespaces verified on branch; may overlap D1 review/gates)
# Task: Wave D2 — EXIT-DEMO-MINIMAL browser terminal (owner-trimmed scope)
Status: PREPARED — gate: D1 `command`/`boundary`/`mock` verified on branch (scaffolding may start against D1 branch tip + ratified spec; rebase on D1 merge).
Role: Frontend & Graphics Engineer
Implementers:
- Status-Event: 2026-12-18 11:22 +07 | Model: gpt-6.2-sol | Status: superseded | Rationale: owner trimmed D2 to exit-demo-minimal (AskUserQuestion answer); full-scope brief 1797564473000 superseded by this one
- Model: pending (fresh engineer session; NOT the D2 reviewer) | Assigned: pending gate | Status: pending | Rationale: codex pool on D1; route per team.md at dispatch

## OWNER SCOPE DECISION (verbatim intent, 2026-12-18 11:22 +07)
"Trim to exit-demo-minimal." D2 delivers ONLY what the P2 exit demo + §9 admission need. The following are DEFERRED to post-sign-off hardening (tracked, not dropped): full Canvas peer migration, Flutter peer migration (P3-gated retirement anyway), full custom-material generator wiring, the demo-lag responsiveness fix, and `p2_*` benchmarks beyond W2 + admission.

## IN SCOPE (the exit surface)
1. `dao.nao.wgpu.web` — Chrome WebGPU host seam: `append!` outcome table, same-task acquire/encode/submit (E4.1 amended: lifetime-only, NO RAF-provenance refusal), swapchain-credit `full` + outdated-generation recovery (E4.2), post-submit validation facts (E1.1 `:dispatched`/`:execution-failed`/`:validation-failed`).
2. Portable `dao.postgraphics.wgpu` terminal adapter re-targeted to `:dao.nao.wgpu/*` fact identities + `:attempt` join (minimal adapter, not full peer migration).
3. **Three §9 workloads on Chrome at ≤2/255 SDR** vs CPU oracle + peer equality: (A) nested-stencil UI w/ outlined curved text, (B) animated skinned glTF PBR, (C) NV12+P010 planes w/ 3D + overlapping UI. Use the accepted P3 offline fixtures (`datomworld-pg-v11-p3-fixtures`, validator 2935/0).
4. **Headless parity leg**: mock-replay vs CPU oracle on the same three workloads.
5. **Peer-observability (axiom 2, testable design requirement)**: two independent interpreters (Chrome GPU peer + headless/mock peer) observe the SAME append-only command/fact stream and agree — the DaoStar shape, now on the ratified stream contract. Minimal second peer is sufficient; full Canvas/Flutter migration deferred.
6. **§9 admission rows** met vs P2-Pre r3 anchors (CLJS absolute; Jolt anchor-relative — consumes the r3 anchors).
7. **W2 retargeted dual-bound encode benchmark KEPT** (OQ-5a: p95 ≤2 ms AND ≤1.10× matched baseline) — this is a §9 gate, in scope.
8. `bb demo:p2-chrome` + `bb demo:p2-headless` — the exit-demo pair, artifacts (PNG/EDN/digests) pinned in findings.

## DEFERRED (post-sign-off hardening — record in tracker, do NOT build now)
Full Canvas peer migration · Flutter peer migration · full custom materials · responsiveness/demo-lag fix · remaining `p2_*` benchmarks. Cross-host §9 native parity stays OPEN until P3 `dao.nao.wgpu.jolt` (OQ-5c).

## Gates
G1/G2 ladder per build-n-test; Node lane local-scoped or jupiter; Chrome runs local with browser tooling. Review: cross-family (independent of implementer) + orchestrator-run demo check before owner P2 sign-off. Findings → `1797567747000-engineer-p2-wave-d2-exit-minimal.<model>.findings.md`.
