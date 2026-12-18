Created-GMT: 2026-12-15 19:44:18 GMT
Created-Local: 2026-12-16 02:44:18 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (provider-generated; ZCode qwen4-max architect session)
# Task: Architect ratification — P2-B interim `:requirements` contract (symbolic lowering deferral)
Role: Lead System Architect
Implementers:
- Model: qwen4-max | Assigned: 2026-12-16 02:44:18 +07 | Status: active | Rationale: you authored blueprint R6 (requirements-at-plan-admission is normative); the independent reviewer's sole remaining P2-B blocker is that r3 delivers custodian-side VALIDATION of a controller-resolved batch but not custodian-side SYMBOL LOWERING, and your R6 deferral boundary was never put on record

## Question (answer with a ruling, not an option menu)

`dao.nao.wgpu.md` §1 says the custodian shall "Resolve them and check declared accesses against actual uses including transitive references before issue"; §6 assigns "interning, reservation and ID assignment" to `dao.nao.wgpu.custodian`. The delivered P2-B contract (worktree `/Users/sto/workspace/datomworld-pg-v11-p2-custody`, files `src/cljc/dao/nao/wgpu/{custodian,schema,ledger,word,mock}.cljc`, tests under `test/dao/nao/wgpu/`, see `collab/dao-postgraphics/1797353841000-engineer-p2-custody-r3.findings.md`) instead: a caller/composer resolves symbolic plans to physical IDs and supplies `{:bindings {symbol id}}`; the custodian then fully validates the 7-tuple requirements (ordering, coverage of every actual use incl. transitive closure, descriptor-key equality, revision rules, lease rules) and refuses invalid plans with zero effects.

Is "controller resolves; custodian validates + proves" the ratified P2 interim contract for `dao.nao.wgpu.custodian`, with generic symbolic lowering/alias attribution explicitly deferred to the composition/lowering slice (Wave C's composer, which is the natural resolver anyway), provided (i) §1/§6 wording in `dao.nao.wgpu.md` gains an amendment line recording this split, and (ii) the deferral is recorded in the P2 gate tracker?

## Evidence you must read before ruling
1. Reviewer consensus (the blocker): `/Users/sto/workspace/datomworld-pg-v11-p2-custody/collab/dao-postgraphics/1797353841000-reviewer-p2-custody-r2-consensus.deepseek-v4-pro.findings.md`
2. Engineer r3 findings (what was built + why): same dir, `...engineer-p2-custody-r3.findings.md`
3. `docs/design/dao.nao.wgpu.md` §1 (requirements tuples), §4 (transition table), §6 (custody placement); your blueprint R6 and §2.0 Wave-B handoff gate (`collab/dao-postgraphics/1797353841000-architect-p2-blueprint-r2.qwen4-max.findings.md`); v11 §5.2 (composer "emits one closed generic plan"), §6 (custodian sole writer).
4. The code: `custodian.cljc` admission path (~:586-720) proving the validation is real.

## Deliverable
Write to `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1797363858000-architect-r-requirements-ratification.qwen4-max.findings.md`, beginning exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS +07>
Coding-Agent: qwen
Session-ID: <your session id>

Then: RULING (RATIFY-deferral or REQUIRE-custodian-resolution), §-level reasoning, the exact `dao.nao.wgpu.md` amendment line text you require (proposed, ≤5 lines, for the orchestrator to apply in a separate authorized commit), the gate-tracker entry, and any condition on Wave C (e.g., composer slice must own lowering + supply bindings with proof). Read-only otherwise; no file edits; cite file:line.
