Created-GMT: 2026-12-15 17:32:00 GMT
Created-Local: 2026-12-16 00:32:00 +07 (Indochina Time)
Coding-Agent: deepseek
Session-ID: pending (provider-generated; ZCode reviewer subagent, model deepseek-v4-pro)
# Task: P2-B custody core adversarial review
Role: Adversarial Code Reviewer and Security Auditor
Implementers:
- Model: deepseek-v4-pro | Assigned: 2026-12-16 00:32:00 +07 | Status: active | Rationale: cross-family review of GPT-authored (gpt-6.2-sol, codex) Layer 3 custody implementation; team.md independence rule

## Scope

Read-only adversarial review of the uncommitted P2-B deliverable in `/Users/sto/workspace/datomworld-pg-v11-p2-custody` (branch `feat/postgraphics-v11-p2-custody` @ `81c9a588`):

- `src/cljc/dao/nao/wgpu/{word,schema,ledger,custody,mock}.cljc`
- `test/dao/nao/wgpu/{schema,custody}_test.cljc`, `test/dao/nao/wgpu/dependency_test.clj`
- Round reports (untrusted claims): `collab/dao-postgraphics/1797353841000-engineer-p2-custody-r2.findings.md` (and the r1/r2 prompts + stdout logs in the same dir)

Governing contracts: `docs/design/dao.nao.wgpu.md` (ratified device contract — §2 vocabulary, §3 op tables, §5 custody/ledger, §6 single-writer state machine, §8 goldens), `docs/design/dao.postgraphics.v11.md` §6, and the six datom.world invariants. The original implementation brief is `collab/dao-postgraphics/1797352138-engineer-p2-custody.prompt.md`.

## Mandate

1. Verify the implementation against the contract line-for-line where they touch: header layout and codec strictness (rejection classes), u64 `[lo hi]` pair arithmetic (carry/borrow/mul overflow), descriptor canonicalization/hashing inputs, residency budget arithmetic (`prospective <= budget`, rounding, charges through release), single-writer/epoch/surface fencing rules, eviction order (`[last-used-frame alloc-seq]`, child-before-parent, debit-after-children), transient/credit policy, readback event model.
2. Audit specifically (prior-round flags): **Packet E BLAKE3 digest claim** — re-verify the slice selection `[896,1152)` vs `[56,88)` reasoning against the packet bytes in `dao.nao.wgpu.md` §8, not the findings text; **dependency boundary** — `dao.nao.wgpu.*` must have zero imports of `dao.postgraphics.*`, `yang.*`, `yin.vm` (v11 §2 "zero direct or transitive dependency"); **mock honesty** — the findings admit no full WebGPU hazard/interface validation; confirm nothing in the test suite asserts coverage the mock does not provide.
3. Check test adequacy against §9 P2-binding rows (Cache and custody, Atlas and transients, Native boundary codec rows) — name gaps, do not fill them.
4. Do NOT edit any file; do NOT commit; targeted single-namespace test runs only (never full `bb test`).

Report to `collab/dao-postgraphics/1797353841000-reviewer-p2-custody.deepseek-v4-pro.findings.md` in the custody worktree, beginning exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS +07>

Findings format: `P0-P3 | file:line | evidence | concrete fix`; "No actionable findings" where true; end with an explicit READY / NOT READY statement for P2-B merge-readiness and the list of conditions.
