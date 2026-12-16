Created-GMT: 2026-12-15 18:40:00 GMT
Created-Local: 2026-12-16 01:40:00 +07 (Indochina Time)
Coding-Agent: codex
Session-ID: 01a27a8a-4169-7831-9fca-8524b666c57c (resume, r3 fix round)
# Task: P2-B custody r3 — cross-family review fix round
Role: Stream & Network Engineer (Layer 3 contract implementation)
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-16 01:40:00 +07 | Status: active | Rationale: accepted findings from independent deepseek-v4-pro cross-family review (sess_1bd5070d-3137-4b18-bcef-f1a3f7177752); orchestrator verified P1 against source independently

## Findings to fix (all accepted by the orchestrator; report at `collab/dao-postgraphics/1797353841000-reviewer-p2-custody.deepseek-v4-pro.findings.md`)

1. **P1 — duplicate-lease admission checks providerKey, not lease** (`custody.cljc:608`). Op 101 field order is `[:import id providerKey lease bytes w h format digest]`; the guard `(check! (not (contains? (:leases s) b)) ...)` tests index 2 (providerKey) while `on-ack` installs `[:leases (nth record 3)]` (lease) and `:release` resolves by lease. Effect: second import with same lease/different providerKey is admitted, the cap bypasses, and the first import's object + charge can never be released — violates §5 release-exactly-once and §6.3. **Fix**: test `c`. Add tests: same-lease double import → second rejected; same-lease release returns the import exactly once; cap holds under distinct-lease imports.
2. **P2 — namespace rename per ratified contract (blueprint R2)**: `custody.cljc` → `custodian.cljc`, `(ns dao.nao.wgpu.custody)` → `dao.nao.wgpu.custodian`, update `mock.cljc:3` require, `custody_test.cljc:5` (and its ns name → `dao.nao.wgpu.custodian-test` if the test ns mirrors; keep `dependency_test` regex coverage), `schema.cljc` if it references. Mechanical, no behavior change. Rename test file `custody_test.cljc` → `custodian_test.cljc`.
3. **P2 — `:requirements` tuple admission (blueprint R6, dao.nao.wgpu.md §1 :9, §4 :211)**: implement plan-admission validation of ordered 7-tuples `[symbol descriptor-key expected-revision next-revision-or-nil first-command last-command lease-or-nil]`: resolve symbols, validate the seven fields per interval, and check declared accesses against actual command references including transitive references, before issue/activate. Reject malformed tuples with typed refusal, zero effects. Add focused tests (valid tuple admitted; each malformed field class rejected; declared-vs-actual mismatch rejected).
4. **P2 (bookkeeping by orchestrator, not code)**: Native-boundary §9 rows stay open (P3) in the gate tracker — mention in findings that they remain unproven.

## Instructions

- Work in `/Users/sto/workspace/datomworld-pg-v11-p2-custody` (branch `feat/postgraphics-v11-p2-custody` @ `81c9a588`). Do NOT commit/push/merge; leave changes uncommitted for orchestrator verification.
- After fixes, re-run the full targeted verification set you used in r2 across ALL FOUR targets for the renamed namespaces (JVM `-n dao.nao.wgpu.custodian-test` etc.; Node `--test=`; CLJD `--only` with proxy env unset; Jolt runner), plus `cljstyle check` + `clj -M:kondo --lint`. Never full `bb test`.
- Write findings to `collab/dao-postgraphics/1797353841000-engineer-p2-custody-r3.findings.md`, beginning exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS +07>
Coding-Agent: codex
Session-ID: 01a27a8a-4169-7831-9fca-8524b666c57c
Then: per-finding disposition (fixed how, file:line), new/renamed file list, exact verification commands with counts, and any residual gaps.
