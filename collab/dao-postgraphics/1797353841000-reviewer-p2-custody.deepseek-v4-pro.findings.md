Completed-GMT: 2026-12-15 18:24:12 GMT
Completed-Local: 2026-12-16 01:24:12 +07
Coding-Agent: deepseek-v4-pro
Session-ID: pending (ZCode reviewer subagent)

# Task: P2-B custody core adversarial review (deepseek-v4-pro cross-family)

Role: Adversarial Code Reviewer and Security Auditor. Read-only review of the
uncommitted P2-B deliverable in `/Users/sto/workspace/datomworld-pg-v11-p2-custody`
(branch `feat/postgraphics-v11-p2-custody` @ `81c9a588`) against
`docs/design/dao.nao.wgpu.md` and `docs/design/dao.postgraphics.v11.md` §6.
Implementer findings treated as untrusted; every finding below is re-derived
from repository evidence.

## Verification performed

Targeted JVM single-namespace runs (never full `bb test`), from the custody worktree:

| Command | Result |
|---|---|
| `clj -M:test -n dao.nao.wgpu.schema-test` | 6 tests, 71 assertions, 0 failures |
| `clj -M:test -n dao.nao.wgpu.custody-test` | 14 tests, 100 assertions, 0 failures |
| `clj -M:test -n dao.nao.wgpu.dependency-test` | 1 test, 25 assertions, 0 failures |

These match the implementer's JVM claims. I did not re-run CLJS/CLJD/Jolt.

## Confirmed clean (no actionable finding)

1. **Packet E BLAKE3 slice.** Verified against `dao.nao.wgpu.md` §8, not the findings text. Blob start is 896; the first blob (the WGSL `override scale:f32; …`) is at section offset 0, length 256, i.e. absolute bytes `[896,1152)`. The shader-module record (op 5) starts at record offset 40; its inline `H` digest field occupies `[56,88)`. The digest is BLAKE3-256 of the WGSL content, so `digest[56,88) == BLAKE3(wire[896,1152))` is the correct relationship. `schema_test.cljc:126-133` asserts exactly this and passes.
2. **Dependency boundary.** The `ns` forms of `word/ledger/schema/custody/mock` import only `clojure.set`, `dao.host.{bytes,text,hash}`, `dao.nao.wgpu.*`, and the reader-conditional `jolt.scheme` (`:jolt`) / `dart:typed_data` (`:cljd`). No `dao.postgraphics.*`, `yang.*`, `yin.vm`, `dao.gui`, or `dao.nao.inference/vllm` symbol appears anywhere in the five files. `dependency_test.clj` recursively walks all four targets' closures and passes (25 assertions). The audit matches v11 §2 "zero direct or transitive dependency".
3. **u64 `[lo hi]` arithmetic** (`word.cljc`). Carry/borrow add/sub, 16-bit-limb schoolbook mul with upper-limb overflow rejection, and high-then-low compare are correct; `[4294967295 0]+[1 0]=[0 1]`, reverse sub restores, all-ones+one and zero-minus-one throw, and `mul [0 1] [0 1]` throws. Matches §2.
4. **Residency accounting** (`ledger.cljc`). 64 KiB round-backing, block table (BC 4×4×8/16, R8=1, RG8/R16=2, RGBA16/D24S8=8, else 4), per-mip `max(1,floor(side/2^i))` convolution, `prospective <= budget` via `fits?`, and phase machine reserved→pending-create→live→quarantined-destroy→removed all check out against §5.
5. **Eviction order.** `ledger/reclamation` sorts by `[last-used-frame alloc-seq]` ascending; `custody/reclaim-order` is post-order (children before parents); debit happens only on parent destroy success with no remaining children (`reclaim-result`/`destroyed`), and a drain-only reclaim path preserves charge on failure. Matches §5 bullets 1–4.
6. **Mock honesty.** No test asserts WebGPU hazard/interface or shader-reflection coverage the mock does not provide. The only interface check (`module-entry!`) runs against caller-supplied `:shader-interfaces` reflection, and the single test that exercises it (`standalone-compute-and-ledger-estimates`) supplies the reflection explicitly. The engineer's admission of the mock's limits is accurate; no false-coverage claim found.

## Findings

### P1 | src/cljc/dao/nao/wgpu/custody.cljc:608 | duplicate external-lease check tests providerKey, not lease

**Evidence.** `request-plan` destructures the import command as
`[op a b c d e f :as command]`; for op 101
(`101 [:import [:id :id :id :u64 :u32 :u32 :format :digest]]`, i.e. `id providerKey lease bytes width height format evidence`)
this binds `a`=id, `b`=providerKey, `c`=lease, `d`=bytes. The admission guard is:

```clojure
:import (do (capacity! (< (count (:leases s)) 32) "Import limit exceeded")
            (check! (not (contains? (:leases s) b)) "Lease already active"))
```

but `:leases` is keyed by **lease** — `on-ack` installs it via
`(assoc-in s [:leases (nth record 3)] …)` where `(nth record 3)` is the lease
field (record[3] = third `:id`), and `:release` resolves `(get-in s [:leases a :id])`
with `a` = the release command's lease argument. So the duplicate check consults
`providerKey` while the table is keyed by `lease`.

**Reproduction (JVM, read-only):**

```clojure
(def m (mock/open 4 {:features #{:external-texture}}))
(mock/execute m  (b 1 [:import [23 0] [1 0] [8 0] [65536 0] 16 16 :rgba8unorm evidence]))
;; leases = {[8 0] {:id [23 0] …}}
(mock/execute m1 (b 2 [:import [24 0] [2 0] [8 0] [65536 0] 16 16 :rgba8unorm evidence]))
;; ADMITTED: trace = [[:acknowledged 101 [24 0]]]; leases still = {[8 0] …}; external-leases = 1
```

Two imports share lease `[8 0]` but differ in providerKey (`[1 0]` vs `[2 0]`);
the second is admitted instead of rejected. The `:leases` map collapses to one
entry, the 32-import cap (`count (:leases s)`) is bypassed, and the first import
can never be released: a later `[:release [8 0]]` resolves to only the last
object, orphaning the first import's object and its `:import` residency charge
permanently. This violates §5 "Return exactly once … Release returns an import
by lease and removes its ID" and §6.3 external-import accounting.

**Concrete fix.** Change line 608 to test the lease field:
`(check! (not (contains? (:leases s) c)) "Lease already active")`.
Add a custody test that imports twice with the same lease and different
providerKeys and asserts the second is rejected (`:capacity`), and that a
same-lease release returns the surviving import exactly once.

### P2 | src/cljc/dao/nao/wgpu/custody.cljc:1 (and file/require names) | ratified namespace is `dao.nao.wgpu.custodian`, code ships `dao.nao.wgpu.custody`

**Evidence.** `dao.nao.wgpu.md` §4: "`dao.nao.wgpu.custodian/step` is total and pure."
`dao.postgraphics.v11.md` §6: "`dao.nao.wgpu.custodian` is the sole writer of
executable batches"; the §2 layer diagram labels the node
"`→ dao.nao.wgpu.custodian ← host facts`"; the §7 transplant ledger's destination
is `src/cljc/dao/nao/wgpu/{custodian,mock}.cljc`. The deliverable defines
`(ns dao.nao.wgpu.custody …)` in `custody.cljc` and every reference
(`mock.cljc:3`, `custody_test.cljc:5`) uses `dao.nao.wgpu.custody`. A grep for
"custodian" across `src/cljc/dao/nao/wgpu/` and `test/dao/nao/wgpu/` returns zero
hits — the rename is total but deviates from the ratified name. ("custody" is used
elsewhere only as the English noun for the Layer-3 domain, e.g. v11 §6 heading
"custody and terminals"; the namespace symbol is unambiguously `custodian`.)

**Concrete fix.** Rename `custody.cljc` → `custodian.cljc`, `(ns dao.nao.wgpu.custody)`
→ `(ns dao.nao.wgpu.custodian)`, and update `mock.cljc:3` and `custody_test.cljc:5`.
Mechanical, no behavior change.

### P2 | src/cljc/dao/nao/wgpu/custody.cljc:615 | plan-admission `:requirements` tuple validation is absent

**Evidence.** §1 defines a plan's requirements as ordered 7-tuples
`[symbol descriptor-key expected-revision next-revision-or-nil first-command last-command lease-or-nil]`
per use interval, "Resolve them and check declared accesses against actual uses
including transitive references before issue"; §4 lists "Plan admitted — Validate
all requirements" as a required transition. The reducer's command batch shape
(`definitions/passes/commands/blobs`) carries no `:requirements` field, and the only
requirement-derived validation is `revision-writes` (line 615), which reduces an
external `:claims` `[id expected next from to]` list and checks interval ordering,
successor consecutiveness and reader pins. There is no symbol resolution, no
`descriptor-key`/`lease`/`first-command`/`last-command` field validation, and no
cross-check of declared access intervals against actual command references. A grep
for `requirements`/`first-command`/`last-command`/`descriptor-key` across the five
source files finds only `:claims`. The engineer's findings concede this
("Symbolic-plan lowering and full per-command proof of declared access intervals
are absent"), which I confirm.

**Concrete fix.** Either (a) implement the full requirements-tuple admission —
resolve symbols, validate the seven fields per interval, and check declared
accesses against actual uses incl. transitive references before `activate` — or
(b) obtain Architect sign-off that symbolic-plan lowering and requirements
validation are explicitly deferred out of this P2 custody slice, with the
reduced `:claims` path documented as the interim contract. Either resolution
must land before merge.

### P2 | test/dao/nao/wgpu/dependency_test.clj:65 + custody_test.cljc | Native-boundary codec rows of §9 are unproven at this stage (gap to name, not fill)

**Evidence.** §9 "Native boundary" requires a Rust reader / Jolt
`wgpu_dispatch_check` replaying two-surface selection, stale generation, u64
carry/borrow, destroy rc, readback timeout, failed acquisition, and per-record-class
corruption against the wgpu-rs 29 ABI; §8 acceptance requires an independent
portable encoder **and Rust reader** comparing exact bytes. This deliverable
contains only the portable codec + deterministic mock; there is no Rust decoder,
no wgpu-rs 29 ABI exercise, and no W2 timing. The JVM/CLJS/CLJD/Jolt runs cited in
the implementer findings cover the portable reducer and mock, not the native
boundary. This is consistent with P3 scope, so it is a gap to name rather than a
defect — but the test suite must not be read as closing the "Native boundary" gate.

## Merge verdict

**NOT READY** for P2-B merge. Conditions:

1. Fix `custody.cljc:608` — duplicate-lease admission must test the lease (`c`),
   not providerKey (`b`); add a duplicate-lease rejection test. (P1)
2. Rename `dao.nao.wgpu.custody` → `dao.nao.wgpu.custodian` (file, `ns`, and the
   two require sites) to match the ratified contract. (P2)
3. Resolve the `:requirements`-tuple admission gap: implement §1/§4 requirements
   validation or obtain Architect sign-off deferring it with the reduced `:claims`
   contract documented. (P2)
4. Record the Native-boundary §9 rows as open (P3), not closed, in the gate
   tracker. (P2, documentation only)

No P0 correctness/security blocker was found. The u64 arithmetic, codec strictness
(all 17 §8-D rejection patches plus truncation/trailing-junk/strict-UTF-8 pass),
residency/eviction arithmetic, single-writer fencing, and Packet E digest reasoning
all verified correct.
