Created-GMT: 2026-12-19 13:19:01 GMT
Created-Local: 2026-12-19 20:19:01 +0700
Coding-Agent: qwen
Session-ID: pending (qwen4-max session)
# Task: Cross-family review — feat/postgraphics-v11-open-gpu (4e331fb7e) vs §1.2 contract
Role: Senior Code Reviewer (adversarial)
Implementers:
- Model: qwen4-max | Assigned: 2026-12-19 20:19:01 +07 | Status: active | Rationale: cross-family vs GPT implementer; reviewer of the CONTRACT (1797683700000) is the same thread — conformance-to-spec is precisely its calibration
## Object
Branch feat/postgraphics-v11-open-gpu @ 4e331fb7e (worktree /Users/sto/workspace/datomworld-open-gpu): src/cljc/dao/nao/wgpu.cljc + test/dao/nao/wgpu/open_gpu_test.cljc (+455). Implementer findings: worktree collab/dao-postgraphics/1797685260000-*.findings.md.
## Read-first
docs/design/dao.nao.wgpu.md §1.2 (committed fc6cbe69 — YOUR edit texts) + §3/§4/§4.1/§9 gate 1; review 1797683700000 Sections A/B (what you required); D1 APIs (command/boundary/mock) for composition correctness.
## Focus (P0–P3, path:line + failure scenario)
1. Bullet-by-bullet conformance to §1.2: override triple, cursor-before-create (incl. reversed-order control actually FAILING to see the deposit), default-stream policy vs §4.1 retention (declared bounds real? enforced?), outcome maps exact, static dispatch incl. headless surface constraints + :not-found paths, fresh identity per open, close ownership (default closed after final owed deposits, caller streams untouched, gaps never release custody).
2. Test strength: fixtures assert CONTRACT not echo; eviction gap yields §4.1-observable behavior; no portable-lane violations (Dart/Jolt notes in findings); 7/68 across four — sufficient coverage of §9 gate-1's open-gpu additions or gap?
3. Composition hygiene: facade imports nothing forbidden; no registry/global state; no reach into boundary privates beyond documented constructors.
4. Divergences the implementer self-decided (findings may list; verify none silently invent contract).
## Constraints
READ-ONLY except findings; targeted test runs allowed (-n dao.nao.wgpu.open-gpu-test on JVM), NO suites. Verdict READY | FIX-ROUND with numbered items + apply-ready fixes.
## Deliverable
collab/dao-postgraphics/1797686341000-reviewer-open-gpu-impl.qwen4-max.findings.md — standard Completed header.
