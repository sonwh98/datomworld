Completed-GMT: 2026-12-15 19:21:24 GMT
Completed-Local: 2026-12-16 02:21:24 +07 (Indochina Time)
Coding-Agent: deepseek-v4-pro
Session-ID: fresh consensus follow-up (prior review resume failed harness-side)

# Task: P2-B custody consensus follow-up (r3 fix re-confirmation)

Role: Adversarial Code Reviewer and Security Auditor. Consensus follow-up on the
r3 engineer round against my prior verdict
(`1797353841000-reviewer-p2-custody.deepseek-v4-pro.findings.md`). I re-derived
every disposition from the changed sources and tests in
`/Users/sto/workspace/datomworld-pg-v11-p2-custody` @ `81c9a588`; nothing is
rubber-stamped. Read-only on sources; no commits; targeted JVM runs only.

## Verification performed (this round)

| Command | Result |
|---|---|
| `clj -M:test -n dao.nao.wgpu.custodian-test` | 19 tests, 195 assertions, 0 failures |
| `clj -M:test -n dao.nao.wgpu.schema-test` | 7 tests, 74 assertions, 0 failures |
| `clj -M:test -n dao.nao.wgpu.dependency-test` | 1 test, 25 assertions, 0 failures |

These match the engineer's r3 claims. I did not re-run CLJS/CLJD/Jolt (out of
scope for a targeted JVM re-confirmation) and did not run full `bb test`.

## Consensus table

### P1 | duplicate-lease admission | FIXED — VERIFIED AGAINST MY REPRO | AGREE

`custodian.cljc:750-753` now guards op 101 on the **lease** (`c`), not
providerKey:

```clojure
:import (let [pending-leases (into #{} (keep :import-lease) (vals (:pending s)))]
          (capacity! (not (or (contains? (:leases s) c) (contains? pending-leases c)))
                     "Lease already active or pending")
          (capacity! (< (+ (count (:leases s)) (count pending-leases)) 32) "Import limit exceeded"))
```

`c` is command index 3 (the `lease` field of
`101 [:import [:id] [:providerKey] [:lease] ...]`), and `:import-lease` in the
plan is `(when resource-control? c)` (`custodian.cljc:763`), so the active and
the append→acknowledgement windows are both covered and the 32-import cap counts
both. This is the correct, complete fix for my `custody.cljc:608` finding.

The new test `lease-identity-and-exactly-once-release`
(`custodian_test.cljc:397-419`) reproduces my repro *exactly* — same lease
`[8 0]`, distinct providerKeys `[1 0]` vs `[2 0]` — and asserts: second import
rejected `:capacity` while the first is pending (`:403-404`) **and** while the
first is active (`:405-406`); state unchanged in both (`:409`,`:411`); the
surviving import's object `[23 0]` is the lease's `:id` (`:412`); release
returns exactly once (`:414`); a second release is rejected `:validation`
(`:418`). `distinct-imports-hold-all-32-lease-credits` (`:422-441`) covers the
32-import cap under distinct leases, including the pending-vs-active boundary
and credit recovery after release. All pass. **No remaining action.**

### P2 | namespace rename → `dao.nao.wgpu.custodian` | FIXED — COMPLETE | AGREE

`custodian.cljc:1` defines `dao.nao.wgpu.custodian`;
`mock.cljc:3` requires it; `custodian_test.cljc:1` is
`dao.nao.wgpu.custodian-test`; the old `custody.cljc` file is gone. A grep for
`custody` across `src/cljc/dao/nao/wgpu/` and `test/dao/nao/wgpu/` returns only
the English noun (docstrings/comments, e.g. `schema.cljc:688`, `custodian.cljc:1338`)
and the `:custody` **data key** in mock/test state accessors — none is a
namespace symbol. `dependency_test.clj` discovers the renamed namespace via
file→ns mapping and passes (25 assertions; also re-verifies zero upward
dependencies and acyclicity). **No remaining action.**

### P2 | `:requirements` plan-admission | PARTIALLY RESOLVED — needs (b) architect deferral | PARTIALLY AGREE

The admission gate is real and materially implements the *validation* half of my
condition 3(a):

- Seven operands enforced per tuple, `[:symbol :descriptor :expected :next
  :first-command :last-command :lease]` (`custodian.cljc:621-622`).
- `symbol` is a plan-local key resolved against the epoch-local `:bindings` map,
  unresolved → `:validation` (`:626`); one binding per used physical object and
  no unused bindings (`:614-616`).
- `descriptor` must equal the object's canonical 32-byte `:descriptor-key`
  (`:586-589`,`:627`).
- `first-command`/`last-command` u32, ordered, in-range; each requirement's
  interval must start at the object's next actual use and end at an actual use
  (`interval-uses`, `:597-606`), and every actual use must be covered by some
  requirement (`:655-656`).
- Declared-vs-actual use including transitive references: `command-accesses`
  (`:488-519`) expands the dependency closure of everything each command touches
  (pipeline/groups/vertex/index/attachments) and marks writes; `:718-720`
  rejects inline definitions absent from the reference closure.
- Revision rules: expected-commit consistency, write⇒successor presence
  (`:647-651`), fresh allocations have no expected revision (`:640-646`).
- Import `lease` must match the record's lease field and the active/fresh lease
  id, not the provider (`:633-637`); non-import lease must be nil.

Tests cover each field class, missing transitive references, unreferenced inline
definitions, ordered successors, fresh dependencies, and provider/lease
confusion (`custodian_test.cljc:449-558`), and pass. The canonical import
descriptor now preserves provider/lease as local tokens and excludes the
assigned ID (`schema.cljc:535-548`; `schema_test.cljc:216-222`).

**The gap.** My condition 3(a) had three conjuncts: (1) *resolve symbols*,
(2) validate the seven fields, (3) check declared accesses against actual uses
incl. transitive references. r3 delivers (2) and (3) fully, but (1) only as a
*verification of a controller-supplied resolution*: the custodian does not
itself lower a symbolic plan to physical IDs or attribute aliases before
physical resolution — the controller supplies the resolved flat batch plus
`{:bindings {symbol id}}`. `dao.nao.wgpu.md` §1 still says the custodian is to
"Resolve them and check declared accesses against actual uses including
transitive references before issue", and §6 (Layer 3) assigns "interning,
reservation and ID assignment" to the custodian. No Architect sign-off for the
deferral exists in this worktree's collab directory (the only architect findings
present are the unrelated wgpu *feasibility* rounds).

**Remaining action.** Condition 3 offered two paths and neither is cleanly
closed: (a) is 2-of-3 conjuncts done, and (b) has not been obtained. The
blocker is a contract ratification, not a code defect — obtain Architect
sign-off that "controller supplies the resolved flat batch + epoch-local
`:bindings`; the custodian proves requirement coverage and conservative write
access" is the ratified P2 interim contract, with symbolic lowering/alias
attribution deferred to the composition/lowering slice (and that deferral
recorded in the design doc + gate tracker). Alternatively implement
custodian-internal symbol resolution. No further code change to the delivered
validation gate itself is required.

### P2 | Native-boundary §9 rows open | CORRECTLY RECORDED — gap to name, not fill | AGREE

The §6 "Native boundary" Rust-reader / wgpu-rs 29 ABI rows and the native Jolt
dispatch probe remain unproven at this stage; the focused suite exercises the
portable reducer, codec and mock only. The engineer left no gate tracker/native
source edit, consistent with P3 scope. **No remaining action** beyond keeping
the §9 rows open in the gate tracker (documentation only).

## Merge verdict

**NOT READY** for P2-B merge — narrowly.

P1 (duplicate-lease admission) and P2 (namespace rename) are fully fixed and
independently verified; there are no remaining correctness or security defects
in the changed code, and the `:requirements` validation gate is implemented and
well-tested. The single blocking item is the `:requirements` resolution
boundary: my prior condition 3 required *either* full requirements-tuple
admission including custodian-side symbol resolution *or* Architect sign-off
deferring symbolic lowering/alias attribution with the interim contract
documented. r3 delivered the validation but not custodian-side resolution, and
no Architect sign-off is on record. Until that Architect deferral (or
custodian-internal resolution) lands, P2-B is not mergeable under my original
conditions.

One-line summary for the orchestrator: **P1 closed, rename closed, native
boundary correctly open; `:requirements` is implemented-but-unratified — route
the symbolic-lowering/alias-attribution deferral to the Architect for sign-off,
then P2-B is READY.**
