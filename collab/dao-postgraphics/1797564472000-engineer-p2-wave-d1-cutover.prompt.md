Created-GMT: 2026-12-18 03:27:52 GMT
Created-Local: 2026-12-18 10:27:52 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (dispatch on fold-landing; capture thread id)
# Task: Wave D1 — the ATOMIC stream cutover unit (in-place reframe of `dao.nao.wgpu`)
Status: PREPARED — dispatch gate: ratified fold docs merged to master (Wave D hold lifts then). Not dispatchable before.
Role: Frontend & Graphics Engineer (Layer-3 reframe)
Implementers:
- Model: gpt-6.2-sol | Assigned: pending gate | Status: pending | Rationale: codex pool proven on this codebase (perf r2/r3, wave C); single-pool sequencing after fold round

## Contract (all owner-ratified — implement, do not redesign)
Ratified Layer-3 contract = the folded `docs/design/dao.nao.wgpu.md` (post-merge, master). Governing plan references: packet v2 §9 items 3+7+8 (`1797537305000-…-shape-b-revision.qwen4-max.findings.md`), invariants E3.1 §5.1 (1–12) from `1797536356000-…` (A§RULING-3/ROUND-A), caller migration §4 (B identities), demo API-gap list (`1797385000000-…-gpt-6.2-sol.findings.md`).

## The single merge unit (coverage-before-deletion — NO deprecation window)
1. **New**: `dao.nao.wgpu.command` (five `:dao.nao.wgpu/*` command kinds + validation per folded §vocab), `dao.nao.wgpu.boundary` (pure reducer replacing custodian ceremony: admission predicate, epoch-monotone IDs, residency/budget, pin-through-completion, child-before-parent retirement, deterministic eviction — invariants 1–12 with the negative proofs incl. zero-effect refusal and acceptance-unknown states).
2. **Retain**: `word.cljc` + `ledger.cljc` (boundary internals; ledger policy re-pointed to invariants; keep u64 pair discipline `V:453`).
3. **Migrate**: `mock.cljc` → command/fact interpreter (plus the demo's readback-correlation gap closed: mock emits correlated `:readback-ready`/`:execution-failed`/`:validation-failed` facts with negotiated format/row-pitch — demo gap #1); old behavioral suites: `test/dao/nao/wgpu/custodian_test.cljc` (19) + `schema_test.cljc` (7) + ledger coverage ported to boundary/command equivalents with parity checklist in findings.
4. **Re-target composer** (`yang.postgraphics.wgpu.composer` + siblings per §4): emit closed `:dao.nao.wgpu/*` command sequences (ordered `:steps` E2.6; planar NV12-float/P010-R16Uint E2.3; storage access E2.4; full stencil E2.5; authored mips E2.1; NO indirect E2.2; no `:bindings`/7-tuples — epoch IDs resolved per ratified identity set).
5. **Delete**: `schema.cljc` (NWGP wire), `custodian.cljc`, `dao.nao.wgpu.headless/remote/stream` survivors + wire tests — IN THIS UNIT. Manifest validators → Layer-1 (`dao.postgraphics.profile`/`yang.frontend`) per §1. Re-point `test/yang/postgraphics/dependency_test.clj`; Rust probe `native/jolt-wgpu/probes/headless_readback.rs`: retarget to command path or gate-disable with tracker row (recommend retarget; pixel budget ±1/255 idiom preserved).
6. **Registry**: `dao.nao` shard unchanged; update its comment only.

## Verification (gates, per build-n-test ladder)
G1 `bb test:sub dao.nao` + `yang.postgraphics`; G2 escalated full JVM (jupiter, sharded recipe) + CLJS + CLJD; Jolt lane: migrated suites on pinned Jolt (8-suite parity precedent); dao.stream; cargo for probe change. Remote suites on jupiter (shiva parked), tracked waits, tmux+DONE. Fidelity: parity checklist (old-test-name → new-test-name map, every deletion matched by coverage) in findings.

## Rules
Worktree `datomworld-p2-wave-d1` off post-fold master; commits on branch only; no master pushes. Two failed rounds → stop + escalate. Findings → `1797564472000-engineer-p2-wave-d1-cutover.<model>.findings.md` with parity checklist + invariant-to-test matrix. Review after: cross-family pair (qwen4-max + deepseek consensus), gates on reviewed tip, then merge + hold-era rows close.

## Revisions
- 2026-12-18 10:45 +07: owner errata `1797564968315-orchestrator-shape-b-ratification-errata` applies — Unit-1 gate per Fix 1: 4-runtime mock custody parity (§5.1 invariants) + migrated B/C suites + Jolt 8-suite lane + CPU-oracle parity ONLY; NO browser-leg dependency; keyword table per Fix 2 (steps/uploads/dispatched/evicted/stencil-reference + G3 revision fields); command ns identities per Fix 3; u64 pairs per Fix 4.
